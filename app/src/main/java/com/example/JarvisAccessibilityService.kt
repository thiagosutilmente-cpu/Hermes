package com.example

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.merge.ListExtractionResult
import com.example.merge.ListObservationPool
import com.example.merge.ListScreenGate
import com.example.merge.ListScreenKind
import com.example.merge.ListScreenRead99
import com.example.merge.ListScreenReadIfood
import com.example.merge.TextTreeNode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Serviço de Acessibilidade Tática (Somente Leitura) do Radar Coordinator.
 *
 * Responsável por:
 * 1. Ler em tempo real os cards exibidos nos aplicativos de entrega homologados (iFood, Uber, 99, Rappi, Lalamove).
 * 2. Varrer a árvore visual (AccessibilityNodeInfo) apenas para extrair valores em R$, quilometragem e pontos de coleta/destino.
 * 3. Calcular o lucro por km e anunciar por voz/HUD mantendo 100% do controle e clique nas mãos do condutor.
 *    Nenhuma ação de clique ou gesto automático é executada.
 */
class JarvisAccessibilityService : AccessibilityService() {

    data class DetectedScreenOffer(
        val appName: String,
        val packageName: String,
        val value: Double,
        val distanceKm: Double,
        val destinationAddress: String,
        val pickupLocation: String,
        val timestamp: Long = System.currentTimeMillis()
    )

    private var lastProcessTime: Long = 0
    private val debounceIntervalMs: Long = 300 // Evita processamento excessivo de CPU

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val packageName = event.packageName?.toString() ?: return

        // Lista permitida de foco: bolha e leitura so com app de entrega selecionado em primeiro plano.
        OverlayFocusGate.load(applicationContext)
        val gate = OverlayFocusGate.tracker
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            when (gate.onWindowStateChanged(packageName, applicationContext.packageName)) {
                FocusTracker.Transition.LEAVE_DELIVERY ->
                    try { OverlayWindowManager.getInstance(this).destroy() } catch (_: Exception) {}
                FocusTracker.Transition.ENTER_DELIVERY ->
                    if (!OverlayFocusGate.paused && OverlayWindowManager.canDrawOverlays(this))
                        try { OverlayWindowManager.getInstance(this).show() } catch (_: Exception) {}
                else -> {}
            }
        } else if (gate.seedIfUnknown(packageName, applicationContext.packageName) && !OverlayFocusGate.paused &&
            OverlayWindowManager.canDrawOverlays(this)) {
            try { OverlayWindowManager.getInstance(this).show() } catch (_: Exception) {}
        }
        if (!OverlayFocusGate.readingAllowedNow()) return

        // Intercepta apenas eventos dos apps de motoristas/entregadores homologados
        if (!isSupportedDeliveryApp(packageName)) return
        // Selecao do usuario: app desligado => eventos ignorados por completo.
        if (!MonitoredApps.isPackageMonitored(applicationContext, packageName)) return

        val now = System.currentTimeMillis()
        if (now - lastProcessTime < debounceIntervalMs) return
        lastProcessTime = now

        val rootNode = rootInActiveWindow ?: return
        try {
            // Varredura simultânea de ambas as metades da tela se estiver em modo tela dividida
            try {
                val allWindows = windows
                SplitScreenDualRadarCoordinator.getInstance(applicationContext).processWindows(this, allWindows)
            } catch (_: Exception) {}

            processDeliveryScreen(packageName, rootNode)
        } catch (e: Exception) {
            try { TechDiary.recordError("accessibility_event", e) } catch (_: Throwable) {}
            e.printStackTrace()
        } finally {
            @Suppress("DEPRECATION")
            rootNode.recycle()
        }
    }

    /**
     * Varrer a tela do app em busca de cards de ofertas ativas
     */
    private fun processDeliveryScreen(packageName: String, rootNode: AccessibilityNodeInfo) {
        val appName = resolveAppName(packageName)
        val textNodes = mutableListOf<String>()

        extractNodesRecursively(rootNode, textNodes)

        if (textNodes.isEmpty()) return

        // Fase 2: retrato em memória da última tela lida (só sai do aparelho dentro
        // do relatório que o próprio usuário decide enviar).
        try { LastScreenReadHolder.update(packageName, appName, textNodes) } catch (_: Throwable) {}

        // Fase 2 - observacao passiva do fluxo "Pausar outros apps": usa SOMENTE os textos
        // ja extraidos acima; nao clica, nao escreve, nao muda a leitura. Erro = silencio.
        PauseOtherAppsSession.onScreenTexts(applicationContext, packageName, textNodes)

        // E1 - rota viva: SOMENTE leitura de texto. Nunca clica; qualquer erro/dúvida esvazia a rota.
        try {
            RouteLiveBridge.onScreenTexts(applicationContext, packageName, textNodes)
        } catch (_: Exception) {
            RouteLiveBridge.reset("erro ao ler tela de navegação")
        }

        // E2 - leitura versionada do cartão do Rappi: SOMENTE texto, com consentimento e kill switch. Falha => silêncio.
        // Tela que NAO e oferta (concluida, pagamento, pos-entrega, resumo, saldo, confirmacao duplicada): ignorar.
        val isNonOfferScreen = NonOfferScreenFilter.isNonOffer(packageName, textNodes)

        if (!isNonOfferScreen && RappiScreenReadBridge.isRappiPackage(packageName)) {
            try { RappiScreenReadBridge.onScreenTexts(applicationContext, packageName, textNodes) }
            catch (_: Throwable) { RappiScreenReadBridge.clear() }
        }

        // 0. Detecção Crítica de Cancelamento de Pedido na Tela do App Parceiro (Multi-Stack Dissolution)
        val cancellationKeywords = listOf(
            "pedido cancelado",
            "entrega cancelada",
            "cancelado pelo cliente",
            "cancelada pelo cliente",
            "cancelada pelo restaurante",
            "cancelamento de corrida",
            "coleta cancelada"
        )
        val isScreenCancellation = textNodes.any { text ->
            cancellationKeywords.any { kw -> text.contains(kw, ignoreCase = true) }
        }

        if (isScreenCancellation) {
            val restaurantTarget = textNodes.firstOrNull {
                it.contains("Restaurante", true) ||
                it.contains("Habib", true) ||
                it.contains("Burger", true) ||
                it.contains("Shopping", true) ||
                it.contains("Lanches", true)
            } ?: appName

            try {
                StackedOrderCancellationManager.processSubOrderCancellationByTarget(
                    context = applicationContext,
                    targetRestaurantOrApp = restaurantTarget,
                    offersList = emptyList(),
                    completedDeliveriesList = emptyList()
                )
            } catch (_: Exception) {}
            return
        }

        if (isNonOfferScreen) {
            try { CalibrationTelemetry.recordScreenIgnored(packageName, NonOfferScreenFilter.matchedMarker(packageName, textNodes)) } catch (_: Throwable) {}
            try { TechDiary.recordScreenExcluded(packageName, NonOfferScreenFilter.matchedMarker(packageName, textNodes)) } catch (_: Throwable) {}
            return
        }

        // S2/S4/S5 (spec das listas): portão POSITIVO de tela de lista, por app
        // (99 desde a 3.2.4; iFood "Rotas Disponíveis" na 3.2.6). Tela de lista
        // identificada => extração ancorada por cartão (S4); ofertas sem
        // endereço completo ficam no Nível V (observação, sem mesclar); e a via
        // individual é SUPRIMIDA nesta janela (S5 — mata a "oferta Frankenstein":
        // valor de um cartão com distância de outro).
        val gate99 = try { ListScreenRead99.classifyScreen(packageName, textNodes) } catch (_: Throwable) { ListScreenGate.NOT_LIST }
        if (gate99.isList) {
            processListScreen(packageName, appName, rootNode, gate99, ListScreenRead99.activeRulesVersion()) { tree, kind ->
                ListScreenRead99.extract(tree, kind, packageName, appName)
            }
            return
        }
        val gateIfood = try { ListScreenReadIfood.classifyScreen(packageName, textNodes) } catch (_: Throwable) { ListScreenGate.NOT_LIST }
        if (gateIfood.isList) {
            processListScreen(packageName, appName, rootNode, gateIfood, ListScreenReadIfood.activeRulesVersion()) { tree, kind ->
                ListScreenReadIfood.extract(tree, kind, packageName, appName)
            }
            return
        }

        // 0.B. Varredura Profunda de Múltiplas Corridas Disponíveis no Feed/Lista (Deep Order Pool)
        try {
            val poolOffers = extractMultiplePoolOffers(packageName, appName, rootNode)
            if (poolOffers.isNotEmpty()) {
                DeepOrderPoolMergingEngine.getInstance(applicationContext).ingestPoolOffers(appName, poolOffers)
                if (NonOfferScreenFilter.appFor(packageName) == NonOfferScreenFilter.App.NOVE_NOVE) {
                    // Havia cartões candidatos na 99, mas o portão positivo de lista NÃO casou:
                    // tela não identificada (diário técnico, só código do motivo).
                    try { TechDiary.recordScreenNotIdentified(packageName, TechDiaryCodes.REASON_CARDS_WITHOUT_GATE) } catch (_: Throwable) {}
                    try { RadarDailyStats.recordScreenNotIdentified(packageName) } catch (_: Throwable) {}
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // 1. Extração do Valor da Corrida (Ex: "R$ 18,50", "R$ 1.250,00", "R$ 22", "R$18", "BRL 15,00")
        val valueRegex = Regex("""(?:R\$|BRL)\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
        var extractedValue = 0.0

        for (text in textNodes) {
            val match = valueRegex.find(text)
            if (match != null) {
                val rawValue = match.groupValues[1].replace(".", "").replace(',', '.')
                extractedValue = rawValue.toDoubleOrNull() ?: 0.0
                if (extractedValue > 0) break
            }
        }

        // 2. Extração da Distância Total (Suporte a KM: "3,5 km", "4.2km" e METROS: "800 m", "500m", "350 metros")
        val kmRegex = Regex("""([0-9]+[.,]?[0-9]*)\s*(?:km|quil[oô]metros)""", RegexOption.IGNORE_CASE)
        val metersRegex = Regex("""([0-9]+)\s*(?:m|metros)(?!\w)""", RegexOption.IGNORE_CASE)
        var extractedDistanceKm = 0.0

        for (text in textNodes) {
            val kmMatch = kmRegex.find(text)
            if (kmMatch != null) {
                val rawDist = kmMatch.groupValues[1].replace(',', '.')
                extractedDistanceKm = rawDist.toDoubleOrNull() ?: 0.0
                if (extractedDistanceKm > 0) break
            } else {
                val metersMatch = metersRegex.find(text)
                if (metersMatch != null) {
                    val rawMeters = metersMatch.groupValues[1].toDoubleOrNull() ?: 0.0
                    if (rawMeters > 0) {
                        extractedDistanceKm = (rawMeters / 1000.0).coerceAtLeast(0.1)
                        break
                    }
                }
            }
        }

        // Se encontrou oferta válida na tela (somente leitura)
        if (extractedValue > 0.0) {
            val realDistance = if (extractedDistanceKm > 0.0) extractedDistanceKm else 0.0
            val fingerprint = "${packageName}_${(extractedValue * 100).toInt()}_${(realDistance * 10).toInt()}"
            if (isDuplicateScreenOffer(fingerprint)) return
            // Saúde do Radar: oferta individual que apareceu na tela.
            try { RadarDailyStats.recordIndividualOffer(packageName, fingerprint) } catch (_: Throwable) {}
            try { CalibrationTelemetry.record(CalibrationEvent("offer_detected", packageName, extractedValue, realDistance, null)) } catch (_: Throwable) {}
            try {
                if (NonOfferScreenFilter.offerMarker(packageName, textNodes) == null) {
                    // Oferta anunciada sem marcador positivo conhecido: tela não identificada.
                    TechDiary.recordScreenNotIdentified(packageName, TechDiaryCodes.REASON_NO_POSITIVE_MARKER)
                    try { RadarDailyStats.recordScreenNotIdentified(packageName) } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}

            val parsedDest = textNodes.firstOrNull {
                it.contains("Rua", true) ||
                it.contains("Av", true) ||
                it.contains("Alameda", true) ||
                it.contains("Travessa", true)
            } ?: "Destino a confirmar"

            val parsedPickup = textNodes.firstOrNull {
                it.contains("Shopping", true) ||
                it.contains("Restaurante", true) ||
                it.contains("Burg", true) ||
                it.contains("Pizza", true) ||
                it.contains("Lanches", true) ||
                it.contains("Farmácia", true) ||
                it.contains("Farmacia", true) ||
                it.contains("Drogaria", true) ||
                it.contains("Drogasil", true) ||
                it.contains("Raia", true) ||
                it.contains("Mercado", true) ||
                it.contains("Pão de Açúcar", true) ||
                it.contains("Carrefour", true) ||
                it.contains("Lalamove", true) ||
                it.contains("Flash", true) ||
                it.contains("Encomenda", true) ||
                it.contains("Passageiro", true) ||
                it.contains("Embarque", true)
            } ?: "Ponto de coleta a confirmar"

            val fullScreenText = textNodes.joinToString(" ")
            val detectedCategory = OfferCategoryClassifier.classify(
                packageName = packageName,
                appName = appName,
                restaurantOrTitle = parsedPickup,
                pickupAddress = parsedDest,
                extraContext = fullScreenText
            )

            val offer = DetectedScreenOffer(
                appName = appName,
                packageName = packageName,
                value = extractedValue,
                distanceKm = realDistance,
                destinationAddress = parsedDest,
                pickupLocation = parsedPickup
            )

            _latestDetectedOffer.value = offer

            // Rota Dupla real: somente ativada se houver oportunidade simultânea genuína registrada
            val pendingDual = _activeDualOpportunity.value
            val hasRealDualRoute = pendingDual != null && pendingDual.secondaryPackage != packageName

            // Cálculo tático profissional do R$/km com base nos filtros do condutor
            val savedCriteria = FilterPreferencesManager.getSavedCriteria(applicationContext)
            val minGainPerKm = savedCriteria.minGainPerKm.coerceAtLeast(1.0)
            val pricePerKm = if (realDistance > 0.0) offer.value / realDistance else 0.0
            val isGood = realDistance > 0.0 && pricePerKm >= minGainPerKm &&
                savedCriteria.enabledCategories.contains(detectedCategory)
            val label = when {
                realDistance <= 0.0 -> String.format(Locale.ROOT, "%s R$ %.2f (Distância não informada)", detectedCategory.emoji, offer.value)
                isGood -> String.format(Locale.ROOT, "%s %s • R$ %.2f/km 🟢 BOA", detectedCategory.emoji, detectedCategory.shortLabel, pricePerKm)
                else -> String.format(Locale.ROOT, "%s %s • R$ %.2f/km 🔴 PREJUÍZO", detectedCategory.emoji, detectedCategory.shortLabel, pricePerKm)
            }

            val tacticalOffer = OverlayWindowManager.FloatingTacticalOffer(
                appName = "$appName • ${detectedCategory.shortLabel}",
                packageName = packageName,
                value = offer.value,
                distanceKm = offer.distanceKm,
                pricePerKm = pricePerKm,
                isGoodDeal = isGood,
                dealLabel = label,
                destination = offer.destinationAddress,
                pickup = "${detectedCategory.emoji} ${offer.pickupLocation}",
                hasDualRoute = hasRealDualRoute,
                dualRouteAppName = if (hasRealDualRoute) (pendingDual?.secondaryApp ?: "") else "",
                dualRouteExtraGain = if (hasRealDualRoute) (pendingDual?.secondaryValue ?: 0.0) else 0.0
            )

            OverlayWindowManager.getInstance(this).showTacticalOffer(tacticalOffer)

            try {
                val spokenText = if (realDistance > 0.0) {
                    String.format(
                        Locale("pt", "BR"),
                        "%s %s: R$ %.2f, %.1f quilômetros, R$ %.2f por quilômetro. %s.",
                        appName, detectedCategory.shortLabel, offer.value, realDistance, pricePerKm,
                        if (isGood) "Corrida boa" else "Abaixo da sua meta"
                    )
                } else {
                    String.format(Locale("pt", "BR"), "%s %s: oferta de R$ %.2f detectada na tela.", appName, detectedCategory.shortLabel, offer.value)
                }
                OfferTextToSpeechEngine.getInstance(applicationContext).speak(
                    spokenText,
                    android.speech.tts.TextToSpeech.QUEUE_FLUSH
                )
            } catch (_: Exception) {}
        }
    }

    /**
     * Processa uma tela de LISTA já identificada pelo portão positivo (S2) de
     * um app: extração ancorada (S4) via fachada daquele app, diário técnico
     * (tela, modo do cartão R1, ofertas observadas — sempre com a versão da
     * regra em uso), Saúde do Radar, Nível M pro pool de mesclagem e Nível V
     * pro pool de observação. Somente leitura.
     */
    private fun processListScreen(
        packageName: String,
        appName: String,
        rootNode: AccessibilityNodeInfo,
        gate: ListScreenGate,
        rulesVersion: String,
        extract: (TextTreeNode, ListScreenKind) -> ListExtractionResult
    ) {
        try {
            TechDiary.recordListScreen(packageName, gate.kind!!.name, rulesVersion)
            try { RadarDailyStats.recordListScreenSeen(packageName) } catch (_: Throwable) {}
            val listResult = extract(buildTextTree(rootNode), gate.kind!!)
            // R1 (3.2.5): registra QUAL modo de extração casou (filhos x mesclado).
            listResult.cardModes.distinct().forEach { mode ->
                try { TechDiary.recordListCardMode(packageName, mode.diaryMarker) } catch (_: Throwable) {}
            }
            // Saúde do Radar: ofertas de lista que apareceram na tela.
            try { RadarDailyStats.recordListOffers(packageName, listResult.mergeable, listResult.observed) } catch (_: Throwable) {}
            if (listResult.mergeable.isEmpty() && listResult.observed.isEmpty()) {
                // Lista identificada com ZERO cartões (estado vazio): leitura
                // válida — nunca "tela não identificada".
                try { TechDiary.recordListScreenEmpty(packageName, gate.kind!!.name, rulesVersion) } catch (_: Throwable) {}
            }
            if (listResult.mergeable.isNotEmpty()) {
                DeepOrderPoolMergingEngine.getInstance(applicationContext).ingestPoolOffers(appName, listResult.mergeable)
            }
            if (listResult.observed.isNotEmpty()) {
                val addedObs = ListObservationPool.record(listResult.observed)
                if (addedObs > 0) {
                    Log.i("JarvisAccessibility", "Lista $appName: $addedObs oferta(s) em Nível V (observação, sem mesclar). Total: ${ListObservationPool.totalRecorded}")
                }
                listResult.observed.forEach { obs -> try { TechDiary.recordListObserved(obs) } catch (_: Throwable) {} }
            }
        } catch (e: Exception) {
            try { TechDiary.recordError("list_screen_read", e) } catch (_: Throwable) {}
            e.printStackTrace()
        }
    }

    /**
     * Espelha a árvore de acessibilidade numa árvore de textos pura (testável), com
     * teto de profundidade e de nós. Somente leitura; recicla os filhos como o resto
     * do serviço já faz.
     */
    private fun buildTextTree(root: AccessibilityNodeInfo): TextTreeNode {
        var budget = 600
        fun build(node: AccessibilityNodeInfo?, depth: Int): TextTreeNode {
            if (node == null || depth > 16 || budget <= 0) return TextTreeNode(null, emptyList())
            budget--
            val ownText = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            val kids = ArrayList<TextTreeNode>()
            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    kids.add(build(child, depth + 1))
                    try {
                        @Suppress("DEPRECATION")
                        child.recycle()
                    } catch (_: Exception) {}
                }
            }
            return TextTreeNode(ownText, kids)
        }
        return build(root, 0)
    }

    /**
     * Varre a árvore de acessibilidade buscando múltiplos cards de corridas abertas em listas/feeds.
     */
    private fun extractMultiplePoolOffers(
        packageName: String,
        appName: String,
        rootNode: AccessibilityNodeInfo
    ): List<ScreenPoolOffer> {
        val poolOffers = mutableListOf<ScreenPoolOffer>()
        val valueRegex = Regex("""(?:R\$|BRL)\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)""", RegexOption.IGNORE_CASE)
        val kmRegex = Regex("""([0-9]+[.,]?[0-9]*)\s*(?:km|quil[oô]metros)""", RegexOption.IGNORE_CASE)
        val metersRegex = Regex("""([0-9]+)\s*(?:m|metros)(?!\w)""", RegexOption.IGNORE_CASE)

        fun collectSubtreeTexts(n: AccessibilityNodeInfo?, targetList: MutableList<String>) {
            if (n == null) return
            val t = n.text?.toString()?.trim()
            val d = n.contentDescription?.toString()?.trim()
            if (!t.isNullOrEmpty()) targetList.add(t)
            else if (!d.isNullOrEmpty()) targetList.add(d)
            for (i in 0 until n.childCount) {
                val child = n.getChild(i)
                collectSubtreeTexts(child, targetList)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }

        fun inspectForCards(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 8) return

            // Nós que agrupam entre 2 e 20 elementos e contêm texto de valor e distância são cards potenciais
            if (node.childCount in 2..20) {
                val cardTexts = mutableListOf<String>()
                collectSubtreeTexts(node, cardTexts)
                val fullBlob = cardTexts.joinToString(" ")

                val matchValue = valueRegex.find(fullBlob)
                val matchKm = kmRegex.find(fullBlob)
                val matchMeters = if (matchKm == null) metersRegex.find(fullBlob) else null

                if (matchValue != null && (matchKm != null || matchMeters != null)) {
                    val rawVal = matchValue.groupValues[1].replace(".", "").replace(',', '.')
                    val valDouble = rawVal.toDoubleOrNull() ?: 0.0
                    val distDouble = if (matchKm != null) {
                        matchKm.groupValues[1].replace(',', '.').toDoubleOrNull() ?: 0.0
                    } else {
                        (matchMeters!!.groupValues[1].toDoubleOrNull() ?: 0.0) / 1000.0
                    }

                    if (valDouble > 0.0 && distDouble > 0.0) {
                        val rest = cardTexts.firstOrNull {
                            it.contains("Restaurante", true) ||
                            it.contains("Lanches", true) ||
                            it.contains("Burger", true) ||
                            it.contains("Shopping", true) ||
                            it.contains("Pizzaria", true) ||
                            it.contains("Mercado", true) ||
                            it.contains("Pão de Açúcar", true) ||
                            it.contains("Carrefour", true) ||
                            it.contains("Farmácia", true) ||
                            it.contains("Farmacia", true) ||
                            it.contains("Drogaria", true) ||
                            it.contains("Drogasil", true) ||
                            it.contains("Raia", true) ||
                            it.contains("Lalamove", true) ||
                            it.contains("Flash", true) ||
                            it.contains("Encomenda", true) ||
                            it.contains("Passageiro", true) ||
                            it.contains("Outback", true) ||
                            it.contains("Madero", true) ||
                            it.contains("Habib", true)
                        } ?: "Estabelecimento Parceiro"

                        val drop = cardTexts.firstOrNull {
                            it.contains("Rua", true) ||
                            it.contains("Av", true) ||
                            it.contains("Alameda", true) ||
                            it.contains("Bairro", true)
                        } ?: "Destino de Entrega"

                        // E1: o card só traz texto, nunca coordenada real. NÃO sintetizar ponto:
                        // pickup/dropoff ficam NaN (padrão de ScreenPoolOffer) e o motor descarta a mesclagem.

                        val offerCategory = OfferCategoryClassifier.classify(
                            packageName = packageName,
                            appName = appName,
                            restaurantOrTitle = rest,
                            pickupAddress = drop,
                            extraContext = fullBlob
                        )

                        poolOffers.add(
                            ScreenPoolOffer(
                                appName = appName,
                                packageName = packageName,
                                restaurantName = rest,
                                pickupAddress = rest,
                                dropoffAddress = drop,
                                value = valDouble,
                                distanceKm = distDouble,
                                category = offerCategory
                            )
                        )
                        return // Não entra nos nós internos deste card já consolidado
                    }
                }
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                inspectForCards(child, depth + 1)
                @Suppress("DEPRECATION")
                child?.recycle()
            }
        }

        inspectForCards(rootNode, 0)
        return poolOffers.distinctBy { "${it.restaurantName}_${it.value}_${it.distanceKm}_${it.category.id}" }
    }

    /**
     * Varredura recursiva somente leitura dos textos visíveis na tela com reciclagem segura
     */
    private fun extractNodesRecursively(
        node: AccessibilityNodeInfo?,
        textList: MutableList<String>
    ) {
        if (node == null) return

        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()

        if (!text.isNullOrEmpty()) textList.add(text)
        else if (!desc.isNullOrEmpty()) textList.add(desc)

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            extractNodesRecursively(child, textList)
            if (child != null) {
                try {
                    @Suppress("DEPRECATION")
                    child.recycle()
                } catch (_: Exception) {}
            }
        }
    }

    override fun onInterrupt() {
        // Interrupção graciosa do serviço pelo sistema
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        isServiceRunning = true
        try { TechDiary.start(applicationContext) } catch (_: Throwable) {}

        // Semeia o foco atual; a bolha so aparece se for app de entrega selecionado e nao estiver pausado.
        OverlayFocusGate.load(applicationContext)
        try {
            rootInActiveWindow?.packageName?.toString()?.let { OverlayFocusGate.tracker.seedIfUnknown(it, applicationContext.packageName) }
        } catch (_: Exception) {}
        if (OverlayWindowManager.canDrawOverlays(this) && OverlayFocusGate.overlayAllowedNow()) {
            OverlayWindowManager.getInstance(this).show()
        }

        // Se o usuário clicou em Aceitar Combo antes de ativar a Acessibilidade, abre a tela dividida automaticamente
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                SplitScreenDualRadarCoordinator.getInstance(applicationContext)
                    .resumePendingSplitScreenIfAny(applicationContext)
            } catch (_: Exception) {}
        }, 450L)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        RouteLiveBridge.reset("serviço de acessibilidade desligado")
        instance = null
        isServiceRunning = false
        _latestDetectedOffer.value = null
        _activeDualOpportunity.value = null
        try {
            OverlayWindowManager.getInstance(this).destroy()
        } catch (_: Exception) {}
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        RouteLiveBridge.reset("serviço de acessibilidade destruído")
        instance = null
        isServiceRunning = false
        _latestDetectedOffer.value = null
        _activeDualOpportunity.value = null
        try {
            OverlayWindowManager.getInstance(this).destroy()
        } catch (_: Exception) {}
    }

    companion object {
        var instance: JarvisAccessibilityService? = null
            private set

        var isServiceRunning: Boolean = false
            private set

        private val recentScreenOffers = mutableMapOf<String, Long>()
        private const val SCREEN_OFFER_COOLDOWN_MS = 10_000L

        @Synchronized
        private fun isDuplicateScreenOffer(fingerprint: String): Boolean {
            val now = System.currentTimeMillis()
            recentScreenOffers.entries.removeAll { now - it.value > 30_000L }
            val lastSeen = recentScreenOffers[fingerprint]
            if (lastSeen != null && (now - lastSeen) < SCREEN_OFFER_COOLDOWN_MS) {
                return true
            }
            recentScreenOffers[fingerprint] = now
            return false
        }

        private val _latestDetectedOffer = MutableStateFlow<DetectedScreenOffer?>(null)
        val latestDetectedOffer: StateFlow<DetectedScreenOffer?> = _latestDetectedOffer.asStateFlow()

        private val _activeDualOpportunity = MutableStateFlow<AssistedQuickSwitchManager.DualRouteOpportunity?>(null)
        val activeDualOpportunity: StateFlow<AssistedQuickSwitchManager.DualRouteOpportunity?> = _activeDualOpportunity.asStateFlow()

        /**
         * Flag de Segurança Anti-Ban (Human-in-the-Loop):
         * Por padrão, false. O Radar opera como Assistente Tático Puro (Copiloto HUD),
         * alertando por voz e tela flutuante, deixando o clique de aceite sempre para o condutor humano.
         */
        var isAutoClickEnabled: Boolean = false

        /**
         * Política Google Play (Human-in-the-Loop):
         * O aplicativo não realiza cliques automáticos nem gestos em aplicativos de terceiros.
         * O condutor humano sempre confirma a corrida diretamente no app de entrega.
         */
        fun performAcceptClick(): Boolean {
            return false
        }

        fun dispatchGestureClick(x: Float, y: Float): Boolean {
            return false
        }

        /**
         * Verifica se o serviço de acessibilidade está habilitado no sistema
         */
        fun isAccessibilityEnabled(context: Context): Boolean {
            if (instance != null) return true
            val fullName = "${context.packageName}/${JarvisAccessibilityService::class.java.canonicalName}"
            val shortName = "${context.packageName}/.JarvisAccessibilityService"
            val accessibilityEnabled = try {
                Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED)
            } catch (e: Exception) {
                0
            }

            if (accessibilityEnabled == 1) {
                val settingValue = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: ""
                val colonSplitter = TextUtils.SimpleStringSplitter(':')
                colonSplitter.setString(settingValue)
                while (colonSplitter.hasNext()) {
                    val componentName = colonSplitter.next()
                    if (componentName.equals(fullName, ignoreCase = true) ||
                        componentName.equals(shortName, ignoreCase = true) ||
                        componentName.contains(JarvisAccessibilityService::class.java.simpleName, ignoreCase = true)
                    ) {
                        return true
                    }
                }
            }
            return false
        }

        /**
         * Abre a tela de configurações de Acessibilidade do Android para o usuário ativar o Jarvis
         */
        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        private fun isSupportedDeliveryApp(packageName: String): Boolean {
            return packageName in setOf(
                "br.com.brainweb.ifood.entregador",
                "br.com.ifood.driver",
                AssistedQuickSwitchManager.PACKAGE_IFOOD,
                AssistedQuickSwitchManager.PACKAGE_IFOOD_ENTREGADOR,
                AssistedQuickSwitchManager.PACKAGE_UBER,
                AssistedQuickSwitchManager.PACKAGE_99,
                AssistedQuickSwitchManager.PACKAGE_99_DRIVER,
                "com.didiglobal.driver",
                AssistedQuickSwitchManager.PACKAGE_RAPPI,
                "com.grability.rappi.entregador",
                "com.rappi.courier",
                "com.rappi.driver",
                "com.lalamove.driver",
                "com.lalamove.global.driver",
                "hk.easyvan.app.driver",
                "com.loggi.driver",
                "com.borzodelivery.driver",
                "com.tapps.driver"
            )
        }

        private fun resolveAppName(packageName: String): String {
            return when (packageName) {
                "br.com.brainweb.ifood.entregador",
                "br.com.ifood.driver",
                AssistedQuickSwitchManager.PACKAGE_IFOOD,
                AssistedQuickSwitchManager.PACKAGE_IFOOD_ENTREGADOR -> "iFood"
                AssistedQuickSwitchManager.PACKAGE_UBER -> "Uber"
                AssistedQuickSwitchManager.PACKAGE_99,
                AssistedQuickSwitchManager.PACKAGE_99_DRIVER,
                "com.didiglobal.driver" -> "99"
                AssistedQuickSwitchManager.PACKAGE_RAPPI,
                "com.grability.rappi.entregador",
                "com.rappi.courier",
                "com.rappi.driver" -> "Rappi"
                "com.lalamove.driver",
                "com.lalamove.global.driver",
                "hk.easyvan.app.driver" -> "Lalamove"
                "com.loggi.driver" -> "Loggi"
                "com.borzodelivery.driver" -> "Borzo"
                "com.tapps.driver" -> "Tapps"
                else -> "App de Entrega"
            }
        }
    }
}
