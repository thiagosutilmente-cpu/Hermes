package com.example.merge

import com.example.NonOfferScreenFilter
import com.example.OfferCategoryClassifier
import com.example.ScreenPoolOffer
import java.text.Normalizer
import java.util.IdentityHashMap
import java.util.Locale

/**
 * Leitura de TELAS DE LISTA de ofertas (spec estudo-telas-lista-ofertas-apps-20261227, Parte 3).
 *
 * Pacote 1 (S10.1): 99 primeiro.
 * - S2: portão POSITIVO de tela — liga os marcadores de [NonOfferScreenFilter.offerMarker]
 *   (divergência nº 12: estavam mortos) + marcadores de tela da 99 ("Solicitações" com aba
 *   "Entregas", selo "Entrega Food", botão "Aceitar este pedido") e a variante em teste
 *   ("Pegar pedido"/"Aceitar pedido" com coleta E entrega endereçadas no mesmo cartão).
 *   Sem portão casado => a via de lista fica em SILÊNCIO.
 * - S4: extração ANCORADA por cartão — o cartão é delimitado pela âncora textual e valor/
 *   distância saem do MESMO cartão (nada de achatar a janela). Bônus discriminado
 *   ("inclui R$ X de bônus") NUNCA vira o valor da oferta.
 * - S1 (mínimo): oferta de lista sem endereço completo de coleta entra só no pool de
 *   OBSERVAÇÃO (Nível V) — contagem/telemetria, sem mesclar e sem voz.
 *   Com coleta E entrega completas no cartão (variante 99), nasce Nível M e segue o
 *   caminho normal do pool (geocodificação da Fase 1 julga no fim).
 *
 * Build 3.2.6 — pacote iFood (S10.4): o MESMO desenho chega às
 * "Rotas Disponíveis" do iFood (regras ifoodlist-v1, portão pelo título +
 * âncora "escolher rota", modo duplo, Nível V/M). O leitor é dirigido pelo
 * app das regras ([ListReadRules.app]): 99 e iFood têm fachadas separadas
 * ([ListScreenRead99] / [ListScreenReadIfood]) sobre a [ListScreenFacade].
 *
 * Build 3.2.5 — duas evoluções:
 * - REGRAS COMO DADOS: o leitor é parametrizado por [ListReadRules] (embutidas
 *   list99-v1 ou remotas validadas pelo [ReaderRulesCodec]); corrigir layout da
 *   99 não exige mais APK novo. Ver ReaderRules.kt.
 * - MODO DUPLO de extração (pesquisa de certeza, risco R1): ninguém fora da DiDi
 *   sabe o framework da tela "Solicitações" — o cartão pode chegar como
 *   contêiner com filhos por campo (modo FILHOS_SEPARADOS) OU como um nó único
 *   de texto mesclado (modo NO_MESCLADO, padrão Flutter/RN/Compose com
 *   MergeSemantics). O extrator suporta os dois e registra QUAL casou
 *   ([ListExtractionResult.cardModes] -> diário técnico). Nenhum dos dois =>
 *   silêncio, como hoje.
 *
 * Funções puras sobre textos/árvore de textos: sem Android, sem toque, sem gesto.
 * Leitura passiva apenas — `canPerformGestures=false` intocado.
 */

/** Árvore de textos pura (espelho testável da árvore de acessibilidade). */
data class TextTreeNode(
    val text: String?,
    val children: List<TextTreeNode> = emptyList()
) {
    /** Textos próprios e dos descendentes, em ordem de documento. */
    fun flattenTexts(): List<String> {
        val out = ArrayList<String>()
        fun walk(n: TextTreeNode) {
            n.text?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
            n.children.forEach(::walk)
        }
        walk(this)
        return out
    }

    fun countTexts(): Int {
        var c = if (text.isNullOrBlank()) 0 else 1
        for (ch in children) c += ch.countTexts()
        return c
    }
}

enum class ListScreenKind { CLASSIC_99, VARIANT_99, LIST_IFOOD }

enum class ListOfferLevel { V, M }

/**
 * Como o cartão chegou na árvore (R1): filhos separados por campo ou um nó
 * único com o texto do cartão inteiro mesclado. [diaryMarker] é o código que
 * vai ao diário técnico — é o primeiro fato de calibração do campo.
 */
enum class CardMode(val diaryMarker: String) {
    SEPARATE_CHILDREN("filhos_separados"),
    MERGED_NODE("no_mesclado")
}

/** Resultado do portão S2. kind == null => NÃO é tela de lista (via de lista em silêncio). */
data class ListScreenGate(
    val kind: ListScreenKind?,
    val matchedSignal: String?
) {
    val isList: Boolean get() = kind != null
    companion object {
        val NOT_LIST = ListScreenGate(null, null)
    }
}

/** Oferta de lista em Nível V: observada e rotulada; NUNCA entra no pool de mesclagem. */
data class ListObservation(
    val appName: String,
    val packageName: String,
    val restaurantName: String,
    val value: Double,
    val distanceKm: Double,
    val dropoffAddress: String?,
    val screenKind: ListScreenKind,
    val mode: CardMode = CardMode.SEPARATE_CHILDREN,
    val label: String = LABEL,
    val timestamp: Long = System.currentTimeMillis()
) {
    val key: String get() = "${packageName}_${restaurantName}_${value}_${distanceKm}_${screenKind.name}"

    companion object {
        const val LABEL = "da lista, sem endereço completo"
    }
}

data class ListExtractionResult(
    val mergeable: List<ScreenPoolOffer>,
    val observed: List<ListObservation>,
    /** Modo de leitura de cada cartão parseado (mesma ordem de processamento). */
    val cardModes: List<CardMode> = emptyList()
)

/**
 * Pool de OBSERVAÇÃO do Nível V (S1): só contagem/telemetria estruturada.
 * Não mescla, não fala, não mostra cartão. Deduplicação por chave com janela curta
 * (S6: oferta de lista expira rápido sem releitura).
 */
object ListObservationPool {
    private const val MAX_ENTRIES = 200
    private const val DEDUP_WINDOW_MS = 5 * 60 * 1000L

    private val entries = ArrayDeque<ListObservation>()
    private val lastSeenByKey = HashMap<String, Long>()

    @Volatile
    var totalRecorded: Long = 0
        private set

    /** Registra as observações novas (fora da janela de dedup). Devolve quantas entraram. */
    @Synchronized
    fun record(observations: List<ListObservation>): Int {
        var added = 0
        for (obs in observations) {
            val last = lastSeenByKey[obs.key]
            if (last != null && obs.timestamp - last < DEDUP_WINDOW_MS) continue
            lastSeenByKey[obs.key] = obs.timestamp
            entries.addLast(obs)
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
            totalRecorded++
            added++
        }
        return added
    }

    @Synchronized
    fun snapshot(): List<ListObservation> = entries.toList()

    @Synchronized
    fun countByApp(): Map<String, Int> = entries.groupingBy { it.appName }.eachCount()

    @Synchronized
    fun clear() {
        entries.clear()
        lastSeenByKey.clear()
        totalRecorded = 0
    }
}

/**
 * O leitor de listas propriamente dito, dirigido por [rules] (dados).
 * Instâncias são imutáveis e trocáveis a quente pela fachada [ListScreenRead99].
 */
class ListScreenReader(val rules: ListReadRules) {

    private val valueRegex = Regex(rules.valuePattern)
    private val kmRegex = Regex(rules.kmPattern)
    private val metersRegex = Regex(rules.metersPattern)
    private val bonusRegexes = rules.bonusPatterns.map { Regex(it) }

    private val streetStartRegex = Regex(
        "^(" + rules.streetTypes.joinToString("|") { Regex.escape(it) } + ")\\b",
        RegexOption.IGNORE_CASE
    )
    private val streetSpanRegex = Regex(
        "(" + rules.streetTypes.joinToString("|") { Regex.escape(it) } + ")\\b",
        RegexOption.IGNORE_CASE
    )
    private val numberAfterCommaRegex = Regex(rules.numberAfterCommaPattern)
    private val numberAtEndRegex = Regex(rules.numberAtEndPattern)
    private val notAddressRegex = Regex(rules.notAddressPattern, RegexOption.IGNORE_CASE)

    /**
     * Juiz de endereço completo parametrizado pelas regras — réplica fiel de
     * [BrazilianStreetAddress.isFullAddress] quando as regras são a list99-v1
     * (a equivalência é provada por teste, incluindo cada tipo de logradouro).
     */
    fun isFullAddress(raw: String): Boolean {
        val t = raw.trim()
        if (t.length !in rules.addressMinLength..rules.addressMaxLength) return false
        if (notAddressRegex.containsMatchIn(t)) return false
        if (!streetStartRegex.containsMatchIn(t)) return false
        return numberAfterCommaRegex.containsMatchIn(t) || numberAtEndRegex.containsMatchIn(t)
    }

    /**
     * App de entrega que estas regras servem ("99" -> NOVE_NOVE,
     * "ifood" -> IFOOD). Regra de app desconhecido => o portão nunca casa
     * (o leitor fica em silêncio, como em qualquer tela não identificada).
     */
    private val expectedApp: NonOfferScreenFilter.App? = when (rules.app) {
        "99" -> NonOfferScreenFilter.App.NOVE_NOVE
        "ifood" -> NonOfferScreenFilter.App.IFOOD
        else -> null
    }

    /** Rótulo da tela de lista clássica deste app. */
    private fun classicKind(): ListScreenKind =
        if (rules.app == "ifood") ListScreenKind.LIST_IFOOD else ListScreenKind.CLASSIC_99

    /** Rótulo da variante (coleta+entrega no cartão) deste app. */
    private fun variantKind(): ListScreenKind =
        if (rules.app == "ifood") ListScreenKind.LIST_IFOOD else ListScreenKind.VARIANT_99

    // ------------------------------------------------------------------
    // S2 — Portão positivo de tela (por app, dirigido pelas regras)
    // ------------------------------------------------------------------
    fun classifyScreen(packageName: String, texts: List<String>): ListScreenGate {
        val expected = expectedApp ?: return ListScreenGate.NOT_LIST
        if (NonOfferScreenFilter.appFor(packageName) != expected) {
            return ListScreenGate.NOT_LIST
        }
        // Tela de não-oferta (ganhos, resumo, saldo, rota em andamento...) nunca é lista.
        if (NonOfferScreenFilter.isNonOffer(packageName, texts)) return ListScreenGate.NOT_LIST

        val norm = texts.map { norm(it) }
        val blob = norm.joinToString(" ")
        val offerHit = NonOfferScreenFilter.offerMarker(packageName, texts)

        // Variante em teste (adendo da spec): âncora da variante +
        // coleta e entrega endereçadas visíveis na mesma janela (o recorte por cartão
        // confirma na extração S4; sem cartão confirmado, nada nasce).
        // No modo mesclado (R1), os endereços moram DENTRO do texto do cartão:
        // a contagem soma os trechos endereçados recortáveis de cada texto.
        val variantAnchor = norm.firstOrNull { t -> rules.gateVariantAnchors.any { t.contains(it) } }
        val fullAddresses = texts.sumOf { t ->
            if (isFullAddress(t)) 1 else extractAddressSpans(t).size
        }
        if (variantAnchor != null && fullAddresses >= rules.variantMinFullAddresses) {
            return ListScreenGate(variantKind(), variantAnchor)
        }

        // Estado vazio da lista (calibração de campo — prints reais do iFood,
        // 27/12/2026): a tela certa aberta com ZERO cartões é leitura VÁLIDA.
        // A frase do estado vazio identifica a tela sozinha, sem âncora de
        // cartão (que não existe quando não há rotas) — nunca "não identificada".
        val emptyHit = rules.gateEmptyStateMarkers.firstOrNull { m -> norm.any { it.contains(m) } }
        if (emptyHit != null) {
            return ListScreenGate(classicKind(), emptyHit)
        }

        // Lista clássica: cabeçalho + marcador secundário (99: aba "Entregas";
        // iFood: o próprio título "Rotas Disponíveis" como nó exato) +
        // (âncora do cartão ou marcador positivo do app).
        val hasHeader = blob.contains(rules.gateHeaderMarker) && norm.any { it == rules.gateTabMarker }
        val hasClassicAnchor = norm.any { it.contains(rules.gateClassicAnchor) }
        if (hasHeader && (hasClassicAnchor || offerHit != null)) {
            return ListScreenGate(
                classicKind(),
                if (hasClassicAnchor) rules.gateClassicAnchor else offerHit
            )
        }

        return ListScreenGate.NOT_LIST
    }

    // ------------------------------------------------------------------
    // S4 — Extração ancorada por cartão, em MODO DUPLO (R1)
    // ------------------------------------------------------------------
    fun extract(
        root: TextTreeNode,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ListExtractionResult {
        // ---- Modo B (NO_MESCLADO): nó único com o texto do cartão inteiro. ----
        // É terminal: se o nó é um cartão mesclado, seus filhos (se houver) são
        // parte dele — não viram cartões separados nem alimentam o modo A.
        val mergedNodes = ArrayList<TextTreeNode>()
        val mergedSet = IdentityHashMap<TextTreeNode, Boolean>()
        val mergedAncestors = IdentityHashMap<TextTreeNode, Boolean>()

        fun isMergedCard(node: TextTreeNode): Boolean {
            val t = node.text ?: return false
            val n = norm(t)
            if (rules.anchors.none { n.contains(it) }) return false
            if (!valueRegex.containsMatchIn(n)) return false
            if (!kmRegex.containsMatchIn(n) && !metersRegex.containsMatchIn(n)) return false
            return true
        }

        fun walkMerged(node: TextTreeNode, ancestors: List<TextTreeNode>) {
            if (isMergedCard(node)) {
                mergedNodes.add(node)
                mergedSet[node] = true
                ancestors.forEach { mergedAncestors[it] = true }
                return
            }
            for (ch in node.children) walkMerged(ch, ancestors + node)
        }
        walkMerged(root, emptyList())

        // ---- Modo A (FILHOS_SEPARADOS): contêiner por cartão, como na v1. ----
        val containers = ArrayList<TextTreeNode>()
        val seenContainers = IdentityHashMap<TextTreeNode, Boolean>()

        fun isAnchor(node: TextTreeNode): Boolean {
            val t = node.text?.let { norm(it) } ?: return false
            return rules.anchors.any { t.contains(it) }
        }

        fun countAnchors(node: TextTreeNode): Int {
            if (mergedSet.containsKey(node)) return 0
            var c = if (isAnchor(node)) 1 else 0
            for (ch in node.children) c += countAnchors(ch)
            return c
        }

        fun walk(node: TextTreeNode, ancestors: List<TextTreeNode>) {
            if (mergedSet.containsKey(node)) return
            if (isAnchor(node)) {
                // Sobe do nó-âncora até o maior ancestral que ainda é SÓ deste cartão:
                // para ao encontrar outro cartão (2ª âncora), ao estourar o teto de
                // textos ou ao encostar num ancestral que contém cartão mesclado.
                var container = node
                for (anc in ancestors.asReversed()) {
                    if (mergedAncestors.containsKey(anc)) break
                    if (countAnchors(anc) > 1) break
                    if (anc.countTexts() > rules.maxCardTexts) break
                    container = anc
                }
                if (!seenContainers.containsKey(container)) {
                    seenContainers[container] = true
                    containers.add(container)
                }
            }
            for (ch in node.children) walk(ch, ancestors + node)
        }
        walk(root, emptyList())

        val mergeable = ArrayList<ScreenPoolOffer>()
        val observed = ArrayList<ListObservation>()
        val modes = ArrayList<CardMode>()
        for (card in containers) {
            val parsed = parseCard(card.flattenTexts(), kind, packageName, appName) ?: continue
            modes.add(CardMode.SEPARATE_CHILDREN)
            when (parsed.level) {
                ListOfferLevel.M -> mergeable.add(parsed.offer!!)
                ListOfferLevel.V -> observed.add(parsed.observation!!)
            }
        }
        for (node in mergedNodes) {
            val parsed = parseMergedCard(node.text ?: continue, kind, packageName, appName) ?: continue
            modes.add(CardMode.MERGED_NODE)
            when (parsed.level) {
                ListOfferLevel.M -> mergeable.add(parsed.offer!!)
                ListOfferLevel.V -> observed.add(parsed.observation!!)
            }
        }
        return ListExtractionResult(
            mergeable = mergeable.distinctBy { "${it.restaurantName}_${it.value}_${it.distanceKm}_${it.category.id}" },
            observed = observed.distinctBy { it.key },
            cardModes = modes
        )
    }

    private data class ParsedCard(
        val level: ListOfferLevel,
        val offer: ScreenPoolOffer?,
        val observation: ListObservation?
    )

    // ---- Valor: TODOS os R$ do cartão, menos os de bônus discriminado. ----
    // Regra list99-v1 (value_pick = max_non_bonus): o valor da oferta é o MAIOR
    // R$ que não seja bônus discriminado (nos prints reais da 99 o total é o
    // primeiro e maior R$ do cartão; o bônus nunca pode virar valor).
    private fun pickValueCents(normTexts: List<String>): Long? {
        val bonusCents = HashSet<Long>()
        for (t in normTexts) {
            for (rx in bonusRegexes) {
                for (m in rx.findAll(t)) parseAmount(m.groupValues[1])?.let { bonusCents.add(toCents(it)) }
            }
        }
        val candidateCents = ArrayList<Long>()
        for (t in normTexts) {
            for (m in valueRegex.findAll(t)) {
                parseAmount(m.groupValues[1])?.let { candidateCents.add(toCents(it)) }
            }
        }
        val valueCents = candidateCents.filter { it !in bonusCents }.maxOrNull() ?: return null
        return if (valueCents > 0) valueCents else null
    }

    // ---- Distância: a do MESMO cartão; ambígua sem rótulo "total" => inválida. ----
    private fun pickDistanceKm(normTexts: List<String>): Double? {
        val kmValues = ArrayList<Pair<Double, String>>()
        for (t in normTexts) {
            for (m in kmRegex.findAll(t)) {
                m.groupValues[1].replace(',', '.').toDoubleOrNull()?.let { kmValues.add(it to t) }
            }
        }
        val distanceKm: Double = if (kmValues.isNotEmpty()) {
            val distinct = kmValues.map { round2(it.first) }.distinct()
            when {
                distinct.size == 1 -> distinct[0]
                else -> {
                    val labeled = kmValues.filter { it.second.contains(rules.distanceTotalLabel) }
                        .map { round2(it.first) }.distinct()
                    if (labeled.size == 1) labeled[0] else return null
                }
            }
        } else {
            val meterValues = ArrayList<Double>()
            for (t in normTexts) {
                for (m in metersRegex.findAll(t)) {
                    m.groupValues[1].toDoubleOrNull()?.let { meterValues.add(it / 1000.0) }
                }
            }
            val distinct = meterValues.map { round2(it) }.distinct()
            if (distinct.size == 1) distinct[0] else return null
        }
        return if (distanceKm > 0.0) distanceKm else null
    }

    /** Monta o Nível V (observação rotulada) — o Nível M é montado por cada modo. */
    private fun observedParsed(
        name: String,
        addresses: List<String>,
        value: Double,
        distanceKm: Double,
        kind: ListScreenKind,
        packageName: String,
        appName: String,
        mode: CardMode
    ): ParsedCard = ParsedCard(
        level = ListOfferLevel.V,
        offer = null,
        observation = ListObservation(
            appName = appName,
            packageName = packageName,
            restaurantName = name,
            value = value,
            distanceKm = distanceKm,
            dropoffAddress = addresses.firstOrNull(),
            screenKind = kind,
            mode = mode
        )
    )

    /** Modo A: cartão = contêiner com textos por campo (flatten já feito pelo chamador interno). */
    private fun parseCard(
        cardTexts: List<String>,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ParsedCard? {
        if (cardTexts.isEmpty()) return null
        val normTexts = cardTexts.map { norm(it) }

        val valueCents = pickValueCents(normTexts) ?: return null
        val value = valueCents / 100.0
        val distanceKm = pickDistanceKm(normTexts) ?: return null

        // Endereços: o juiz final é o isFullAddress (das regras ativas).
        val addresses = cardTexts.filter { isFullAddress(it) }.distinct()
        val name = extractName(cardTexts, normTexts)
        val anchorText = cardTexts.firstOrNull { raw ->
            val n = norm(raw)
            rules.anchors.any { n.contains(it) }
        } ?: "Aceitar"

        return if (addresses.size >= 2) {
            // Mantém o contexto completo do cartão na classificação de categoria,
            // como na v1 (extraContext = textos do cartão).
            val category = OfferCategoryClassifier.classify(
                packageName = packageName,
                appName = appName,
                restaurantOrTitle = name,
                pickupAddress = addresses[0],
                extraContext = cardTexts.joinToString(" ")
            )
            ParsedCard(
                level = ListOfferLevel.M,
                offer = ScreenPoolOffer(
                    appName = appName,
                    packageName = packageName,
                    restaurantName = name,
                    pickupAddress = addresses[0],
                    dropoffAddress = addresses[1],
                    value = value,
                    distanceKm = distanceKm,
                    actionText = anchorText,
                    category = category
                ),
                observation = null
            )
        } else {
            observedParsed(
                name = name,
                addresses = addresses,
                value = value,
                distanceKm = distanceKm,
                kind = kind,
                packageName = packageName,
                appName = appName,
                mode = CardMode.SEPARATE_CHILDREN
            )
        }
    }

    /** Modo B: cartão = UM nó com o texto inteiro mesclado (Flutter/RN/Compose). */
    private fun parseMergedCard(
        rawText: String,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ParsedCard? {
        val normBlob = norm(rawText)
        val valueCents = pickValueCents(listOf(normBlob)) ?: return null
        val value = valueCents / 100.0
        val distanceKm = pickDistanceKm(listOf(normBlob)) ?: return null

        val addresses = extractAddressSpans(rawText)
        val name = extractNameFromBlob(rawText)
        val anchorText = findAnchorText(rawText) ?: "Aceitar"

        return if (addresses.size >= 2) {
            val category = OfferCategoryClassifier.classify(
                packageName = packageName,
                appName = appName,
                restaurantOrTitle = name,
                pickupAddress = addresses[0],
                extraContext = rawText
            )
            ParsedCard(
                level = ListOfferLevel.M,
                offer = ScreenPoolOffer(
                    appName = appName,
                    packageName = packageName,
                    restaurantName = name,
                    pickupAddress = addresses[0],
                    dropoffAddress = addresses[1],
                    value = value,
                    distanceKm = distanceKm,
                    actionText = anchorText,
                    category = category
                ),
                observation = null
            )
        } else {
            observedParsed(
                name = name,
                addresses = addresses,
                value = value,
                distanceKm = distanceKm,
                kind = kind,
                packageName = packageName,
                appName = appName,
                mode = CardMode.MERGED_NODE
            )
        }
    }

    /**
     * Recorta os endereços de dentro do texto mesclado: cada ocorrência de tipo
     * de logradouro abre um trecho que vai até o próximo logradouro, até uma
     * âncora ou até o fim — e o juiz [isFullAddress] decide o que presta.
     */
    private fun extractAddressSpans(rawBlob: String): List<String> {
        val starts = streetSpanRegex.findAll(rawBlob).map { it.range.first }.toList()
        if (starts.isEmpty()) return emptyList()
        val anchorPositions = ArrayList<Int>()
        for (a in rules.anchors) {
            val rx = Regex(Regex.escape(a), RegexOption.IGNORE_CASE)
            for (m in rx.findAll(rawBlob)) anchorPositions.add(m.range.first)
        }
        val spans = ArrayList<String>()
        for ((idx, start) in starts.withIndex()) {
            var end = rawBlob.length
            if (idx + 1 < starts.size) end = minOf(end, starts[idx + 1])
            for (ap in anchorPositions) if (ap > start) end = minOf(end, ap)
            end = minOf(end, start + rules.addressMaxLength + 60)
            if (end <= start) continue
            val span = rawBlob.substring(start, end).trim().trim(',', ';', '•', '|').trim()
            if (isFullAddress(span)) spans.add(span)
        }
        return spans.distinct()
    }

    /**
     * Nome do estabelecimento no texto mesclado: heurística v1 — o trecho entre
     * a distância e o primeiro endereço (é onde o nome mora nos cartões reais).
     * Sem trecho aproveitável, cai no genérico: o nome alimenta exibição/dedup,
     * NUNCA coordenada — errar o nome não inventa mesclagem.
     */
    private fun extractNameFromBlob(rawBlob: String): String {
        val kmMatch = Regex(rules.kmPattern, RegexOption.IGNORE_CASE).find(rawBlob)
            ?: Regex(rules.metersPattern, RegexOption.IGNORE_CASE).find(rawBlob)
        val streetMatch = streetSpanRegex.find(rawBlob)
        if (kmMatch != null && streetMatch != null && streetMatch.range.first > kmMatch.range.last) {
            var segment = rawBlob.substring(kmMatch.range.last + 1, streetMatch.range.first)
                .replace(Regex("[•|·;]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('-', '—', ',')
                .trim()
            // Remove selos/cabeçalhos conhecidos do segmento.
            for (marker in rules.nonNameMarkers) {
                segment = segment.replace(marker, "", ignoreCase = true)
                    .replace(Regex("\\s+"), " ").trim()
            }
            if (segment.length in 3..60 && !segment.contains("R$", ignoreCase = true)) {
                return segment
            }
        }
        return "Estabelecimento Parceiro"
    }

    private fun findAnchorText(rawText: String): String? {
        for (a in rules.anchors) {
            val m = Regex(Regex.escape(a), RegexOption.IGNORE_CASE).find(rawText)
            if (m != null) return m.value
        }
        return null
    }

    private fun extractName(cardTexts: List<String>, normTexts: List<String>): String {
        cardTexts.firstOrNull { raw -> rules.nameKeywords.any { raw.contains(it, ignoreCase = true) } }
            ?.let { return it }
        // Fallback: primeiro texto que não é valor/km/endereço/âncora/selo/cabeçalho.
        for ((raw, n) in cardTexts.zip(normTexts)) {
            if (raw.length !in 3..60) continue
            if (n in rules.nonNameMarkers) continue
            if (n.contains("r$") || n.contains("km") || n.contains("bonus")) continue
            if (rules.anchors.any { n.contains(it) }) continue
            if (isFullAddress(raw)) continue
            return raw
        }
        return "Estabelecimento Parceiro"
    }

    private fun parseAmount(raw: String): Double? =
        raw.replace(".", "").replace(',', '.').toDoubleOrNull()

    private fun toCents(v: Double): Long = Math.round(v * 100.0)

    private fun round2(v: Double): Double = Math.round(v * 100.0) / 100.0

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
}

/**
 * Fachada de UM app sobre o leitor de listas: segura o [ListScreenReader]
 * ATIVO daquele app — começa na regra embutida e pode ser trocado a quente
 * por uma regra remota validada do MESMO app (ou de volta à embutida, no
 * kill switch). Qualquer falha no caminho remoto = embutida, sempre.
 * Um app nunca instala a regra do outro.
 */
class ListScreenFacade(
    val appKey: String,
    private val builtinProvider: () -> ListReadRules
) {
    enum class Source { BUILTIN, REMOTE }

    @Volatile
    private var reader: ListScreenReader = ListScreenReader(builtinProvider())

    @Volatile
    var source: Source = Source.BUILTIN
        private set

    fun activeRulesVersion(): String = reader.rules.version

    /** Instala uma regra remota JÁ validada pelo codec. Revogada ou de outro app: recusa. */
    fun installRemote(rules: ListReadRules): Boolean {
        if (rules.app != appKey || rules.revoked) return false
        reader = ListScreenReader(rules)
        source = Source.REMOTE
        return true
    }

    /** Kill switch / fallback: volta à regra embutida no APK. */
    fun useBuiltin() {
        reader = ListScreenReader(builtinProvider())
        source = Source.BUILTIN
    }

    fun classifyScreen(packageName: String, texts: List<String>): ListScreenGate =
        reader.classifyScreen(packageName, texts)

    fun extract(
        root: TextTreeNode,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ListExtractionResult = reader.extract(root, kind, packageName, appName)
}

/**
 * Fachada estável do leitor da 99 (assinaturas da v1 preservadas).
 * Delega para a [ListScreenFacade] da 99 — ver a classe para o desenho.
 */
object ListScreenRead99 {

    const val RULES_VERSION = ReaderRules.BUILTIN_VERSION

    enum class Source { BUILTIN, REMOTE }

    val facade = ListScreenFacade("99") { ReaderRules.builtin99() }

    val source: Source
        get() = when (facade.source) {
            ListScreenFacade.Source.REMOTE -> Source.REMOTE
            ListScreenFacade.Source.BUILTIN -> Source.BUILTIN
        }

    fun activeRulesVersion(): String = facade.activeRulesVersion()

    /** Instala uma regra remota JÁ validada pelo codec. Revogada ou de outro app: recusa. */
    fun installRemote(rules: ListReadRules): Boolean = facade.installRemote(rules)

    /** Kill switch / fallback: volta à regra embutida no APK. */
    fun useBuiltin() = facade.useBuiltin()

    fun classifyScreen(packageName: String, texts: List<String>): ListScreenGate =
        facade.classifyScreen(packageName, texts)

    fun extract(
        root: TextTreeNode,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ListExtractionResult = facade.extract(root, kind, packageName, appName)
}

/**
 * Fachada do leitor de listas do iFood ("Rotas Disponíveis", build 3.2.6).
 * Mesmo desenho da 99: regra embutida ifoodlist-v1, remota validada pelo
 * codec, kill switch de volta à embutida. Ver [ListScreenFacade].
 */
object ListScreenReadIfood {

    const val RULES_VERSION = ReaderRules.BUILTIN_VERSION_IFOOD

    val facade = ListScreenFacade("ifood") { ReaderRules.builtinIfood() }

    val source: ListScreenFacade.Source get() = facade.source

    fun activeRulesVersion(): String = facade.activeRulesVersion()

    /** Instala uma regra remota JÁ validada pelo codec. Revogada ou de outro app: recusa. */
    fun installRemote(rules: ListReadRules): Boolean = facade.installRemote(rules)

    /** Kill switch / fallback: volta à regra embutida no APK. */
    fun useBuiltin() = facade.useBuiltin()

    fun classifyScreen(packageName: String, texts: List<String>): ListScreenGate =
        facade.classifyScreen(packageName, texts)

    fun extract(
        root: TextTreeNode,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ListExtractionResult = facade.extract(root, kind, packageName, appName)
}
