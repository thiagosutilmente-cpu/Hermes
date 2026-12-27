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

enum class ListScreenKind { CLASSIC_99, VARIANT_99 }

enum class ListOfferLevel { V, M }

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
    val observed: List<ListObservation>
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
 * Regras da 99 para telas de lista — versionadas (padrão da E2/Rappi):
 * qualquer mudança de layout do app pede revisão desta versão, nunca chute silencioso.
 */
object ListScreenRead99 {

    const val RULES_VERSION = "list99-v1"

    /** Teto de textos por cartão: acima disso o "cartão" provavelmente engoliu a lista inteira. */
    private const val MAX_CARD_TEXTS = 30

    private val ANCHORS = listOf("aceitar este pedido", "pegar pedido", "aceitar pedido")
    private const val CLASSIC_ANCHOR = "aceitar este pedido"

    private val VALUE_REGEX = Regex(
        """(?:r\$|brl)\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)"""
    )
    private val KM_REGEX = Regex("""([0-9]+[.,]?[0-9]*)\s*(?:km|quilometros)""")
    private val METERS_REGEX = Regex("""([0-9]+)\s*(?:m|metros)(?!\w)""")

    // Bônus discriminado no cartão: "inclui R$ 3,00 de bônus" / "bônus de R$ 20".
    private val BONUS_REGEXES = listOf(
        Regex("""inclui\s+r\$\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)\s*de\s+bonus"""),
        Regex("""bonus\s+de\s+r\$\s*([0-9]{1,3}(?:\.[0-9]{3})*(?:,[0-9]{1,2})?|[0-9]+(?:[.,][0-9]{1,2})?)""")
    )

    private val NAME_KEYWORDS = listOf(
        "Restaurante", "Lanches", "Burger", "Shopping", "Pizzaria", "Mercado",
        "Pão de Açúcar", "Carrefour", "Farmácia", "Farmacia", "Drogaria", "Drogasil",
        "Raia", "Lalamove", "Flash", "Encomenda", "Passageiro", "Outback", "Madero", "Habib"
    )

    private val NON_NAME_NORM = setOf("solicitacoes", "corridas", "entregas", "entrega food", "99food")

    // ------------------------------------------------------------------
    // S2 — Portão positivo de tela (99)
    // ------------------------------------------------------------------
    fun classifyScreen(packageName: String, texts: List<String>): ListScreenGate {
        if (NonOfferScreenFilter.appFor(packageName) != NonOfferScreenFilter.App.NOVE_NOVE) {
            return ListScreenGate.NOT_LIST
        }
        // Tela de não-oferta (ganhos, resumo, saldo, rota em andamento...) nunca é lista.
        if (NonOfferScreenFilter.isNonOffer(packageName, texts)) return ListScreenGate.NOT_LIST

        val norm = texts.map { norm(it) }
        val blob = norm.joinToString(" ")
        val offerHit = NonOfferScreenFilter.offerMarker(packageName, texts)

        // Variante em teste (adendo da spec): âncora "Pegar pedido"/"Aceitar pedido" +
        // coleta e entrega endereçadas visíveis na mesma janela (o recorte por cartão
        // confirma na extração S4; sem cartão confirmado, nada nasce).
        val variantAnchor = norm.firstOrNull { it.contains("pegar pedido") || it.contains("aceitar pedido") }
        val fullAddresses = texts.count { BrazilianStreetAddress.isFullAddress(it) }
        if (variantAnchor != null && fullAddresses >= 2) {
            return ListScreenGate(ListScreenKind.VARIANT_99, variantAnchor)
        }

        // Lista clássica "Solicitações": cabeçalho + aba Entregas + (âncora do cartão ou selo).
        val hasHeader = blob.contains("solicitacoes") && norm.any { it == "entregas" }
        val hasClassicAnchor = norm.any { it.contains(CLASSIC_ANCHOR) }
        if (hasHeader && (hasClassicAnchor || offerHit != null)) {
            return ListScreenGate(
                ListScreenKind.CLASSIC_99,
                if (hasClassicAnchor) CLASSIC_ANCHOR else offerHit
            )
        }

        return ListScreenGate.NOT_LIST
    }

    // ------------------------------------------------------------------
    // S4 — Extração ancorada por cartão
    // ------------------------------------------------------------------
    fun extract(
        root: TextTreeNode,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ListExtractionResult {
        val containers = ArrayList<TextTreeNode>()
        val seenContainers = IdentityHashMap<TextTreeNode, Boolean>()

        fun isAnchor(node: TextTreeNode): Boolean {
            val t = node.text?.let { norm(it) } ?: return false
            return ANCHORS.any { t.contains(it) }
        }

        fun countAnchors(node: TextTreeNode): Int {
            var c = if (isAnchor(node)) 1 else 0
            for (ch in node.children) c += countAnchors(ch)
            return c
        }

        fun walk(node: TextTreeNode, ancestors: List<TextTreeNode>) {
            if (isAnchor(node)) {
                // Sobe do nó-âncora até o maior ancestral que ainda é SÓ deste cartão:
                // para ao encontrar outro cartão (2ª âncora) ou ao estourar o teto de textos.
                var container = node
                for (anc in ancestors.asReversed()) {
                    if (countAnchors(anc) > 1) break
                    if (anc.countTexts() > MAX_CARD_TEXTS) break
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
        for (card in containers) {
            val parsed = parseCard(card.flattenTexts(), kind, packageName, appName) ?: continue
            when (parsed.level) {
                ListOfferLevel.M -> mergeable.add(parsed.offer!!)
                ListOfferLevel.V -> observed.add(parsed.observation!!)
            }
        }
        return ListExtractionResult(
            mergeable = mergeable.distinctBy { "${it.restaurantName}_${it.value}_${it.distanceKm}_${it.category.id}" },
            observed = observed.distinctBy { it.key }
        )
    }

    private data class ParsedCard(
        val level: ListOfferLevel,
        val offer: ScreenPoolOffer?,
        val observation: ListObservation?
    )

    private fun parseCard(
        cardTexts: List<String>,
        kind: ListScreenKind,
        packageName: String,
        appName: String
    ): ParsedCard? {
        if (cardTexts.isEmpty()) return null
        val normTexts = cardTexts.map { norm(it) }

        // ---- Valor: TODOS os R$ do cartão, menos os de bônus discriminado. ----
        val bonusCents = HashSet<Long>()
        for (t in normTexts) {
            for (rx in BONUS_REGEXES) {
                for (m in rx.findAll(t)) parseAmount(m.groupValues[1])?.let { bonusCents.add(toCents(it)) }
            }
        }
        val candidateCents = ArrayList<Long>()
        for (t in normTexts) {
            for (m in VALUE_REGEX.findAll(t)) {
                parseAmount(m.groupValues[1])?.let { candidateCents.add(toCents(it)) }
            }
        }
        // Regra list99-v1: o valor da oferta é o MAIOR R$ do cartão que não seja bônus
        // discriminado (nos prints reais da 99 o total é o primeiro e maior R$ do cartão;
        // o bônus vem discriminado à parte e nunca pode virar valor).
        val valueCents = candidateCents.filter { it !in bonusCents }.maxOrNull() ?: return null
        val value = valueCents / 100.0
        if (value <= 0.0) return null

        // ---- Distância: a do MESMO cartão; ambígua sem rótulo "total" => cartão inválido. ----
        val kmValues = ArrayList<Pair<Double, String>>()
        for (t in normTexts) {
            for (m in KM_REGEX.findAll(t)) {
                m.groupValues[1].replace(',', '.').toDoubleOrNull()?.let { kmValues.add(it to t) }
            }
        }
        val distanceKm: Double = if (kmValues.isNotEmpty()) {
            val distinct = kmValues.map { round2(it.first) }.distinct()
            when {
                distinct.size == 1 -> distinct[0]
                else -> {
                    val labeled = kmValues.filter { it.second.contains("total") }
                        .map { round2(it.first) }.distinct()
                    if (labeled.size == 1) labeled[0] else return null
                }
            }
        } else {
            val meterValues = ArrayList<Double>()
            for (t in normTexts) {
                for (m in METERS_REGEX.findAll(t)) {
                    m.groupValues[1].toDoubleOrNull()?.let { meterValues.add(it / 1000.0) }
                }
            }
            val distinct = meterValues.map { round2(it) }.distinct()
            if (distinct.size == 1) distinct[0] else return null
        }
        if (distanceKm <= 0.0) return null

        // ---- Endereços: o juiz final é o BrazilianStreetAddress.isFullAddress. ----
        val addresses = cardTexts.filter { BrazilianStreetAddress.isFullAddress(it) }.distinct()
        val name = extractName(cardTexts, normTexts)
        val anchorText = cardTexts.firstOrNull { raw ->
            val n = norm(raw)
            ANCHORS.any { n.contains(it) }
        } ?: "Aceitar"

        return if (addresses.size >= 2) {
            // Coleta endereçada no cartão (variante "Pegar pedido" ou cartão rico):
            // convenção 99 já usada no InRouteAddressExtractor — coleta antes da entrega.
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
            ParsedCard(
                level = ListOfferLevel.V,
                offer = null,
                observation = ListObservation(
                    appName = appName,
                    packageName = packageName,
                    restaurantName = name,
                    value = value,
                    distanceKm = distanceKm,
                    dropoffAddress = addresses.firstOrNull(),
                    screenKind = kind
                )
            )
        }
    }

    private fun extractName(cardTexts: List<String>, normTexts: List<String>): String {
        cardTexts.firstOrNull { raw -> NAME_KEYWORDS.any { raw.contains(it, ignoreCase = true) } }
            ?.let { return it }
        // Fallback: primeiro texto que não é valor/km/endereço/âncora/selo/cabeçalho.
        for ((raw, n) in cardTexts.zip(normTexts)) {
            if (raw.length !in 3..60) continue
            if (n in NON_NAME_NORM) continue
            if (n.contains("r$") || n.contains("km") || n.contains("bonus")) continue
            if (ANCHORS.any { n.contains(it) }) continue
            if (BrazilianStreetAddress.isFullAddress(raw)) continue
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
