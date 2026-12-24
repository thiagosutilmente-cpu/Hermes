package com.example.merge

import java.text.Normalizer

/** Apps com perfil de extração de endereços da rota em andamento (Fase 1 — Via 2 das coordenadas). */
enum class RouteApp { IFOOD, NOVE_NOVE, UBER, RAPPI, OTHER }

/**
 * Endereço brasileiro COMPLETO o bastante para geocodificar: tipo de logradouro + número.
 * Sem número, com valor/distância/tempo, ou fora do padrão => NÃO é endereço completo
 * (endereço incompleto nunca vira coordenada — decisão das coordenadas, Fase 1).
 */
object BrazilianStreetAddress {
    private val STREET = Regex(
        """^(rua|r\.|avenida|av\.?|alameda|al\.|travessa|tv\.|praça|praca|rodovia|estrada|largo|viela)\b""",
        RegexOption.IGNORE_CASE
    )
    private val NUMBER_AFTER_COMMA = Regex(""",\s*\d{1,6}\b""")
    private val NUMBER_AT_END = Regex("""\s\d{1,6}\s*$""")
    private val NOT_ADDRESS = Regex("""(r\$|\bkm\b|\bmin\b|%)""", RegexOption.IGNORE_CASE)

    fun isFullAddress(raw: String): Boolean {
        val t = raw.trim()
        if (t.length !in 8..140) return false
        if (NOT_ADDRESS.containsMatchIn(t)) return false
        if (!STREET.containsMatchIn(t)) return false
        return NUMBER_AFTER_COMMA.containsMatchIn(t) || NUMBER_AT_END.containsMatchIn(t)
    }
}

/** Resultado da extração por app. [ambiguous] = há endereço, mas não dá para atribuir com certeza. */
data class InRouteExtraction(
    val inRoute: Boolean,
    val routeEnded: Boolean = false,
    val pickupAddress: String? = null,
    val dropoffAddress: String? = null,
    val ambiguous: Boolean = false
) {
    /**
     * Converte para o formato que o [RouteLiveWriter] já consome. null = nada a gravar
     * (não é rota, rota encerrada, ambíguo ou nenhum endereço completo): o chamador não mexe na rota.
     */
    fun toParsedNavScreen(): ParsedNavScreen? {
        if (!inRoute || routeEnded || ambiguous) return null
        val stops = ArrayList<ParsedStopText>()
        pickupAddress?.let { stops += ParsedStopText(StopType.PICKUP, it) }
        dropoffAddress?.let { stops += ParsedStopText(StopType.DROPOFF, it) }
        if (stops.isEmpty()) return null
        return ParsedNavScreen(NavScreenKind.NAV_STOPS, stops.distinct(), ambiguous = false)
    }
}

/**
 * Extrator de endereços das telas de ROTA EM ANDAMENTO (pós-aceite), por app — Fase 1 (Via 2).
 *
 * Só lê texto já capturado pela acessibilidade (somente leitura). Conservador por desenho:
 * endereço ambíguo ou incompleto NÃO vira coordenada ("na dúvida, silêncio").
 *
 * Formatos de referência: pesquisa de telas de 24/12/2026 (referencia-telas-apps +
 * comportamento-apps-profundo) e spec-leitor-codigo-x-pesquisa-20261224. Os textos literais
 * das telas atuais NÃO foram validados em campo — lacuna registrada; por isso cada perfil
 * exige sinais redundantes de "rota em andamento" antes de extrair qualquer endereço.
 *
 * Perfis nesta fase: iFood e 99. Uber e Rappi ficam de fora: a pesquisa não documenta um
 * padrão de endereço confiável nas telas de rota deles (Uber: endereço exato pode só aparecer
 * pós-coleta; Rappi: telas de etapa têm endereço "às vezes", sem estrutura validada).
 */
object InRouteAddressExtractor {

    private val OFFER_ACTION = Regex("""\b(aceitar|recusar|rejeitar)\b""")

    // iFood: paradas numeradas "Coleta 1"/"Entrega 1" na tela da rota em andamento.
    private val IFOOD_PICKUP_MARKER = Regex("""^coleta\s*(\d+)\b""")
    private val IFOOD_DROP_MARKER = Regex("""^entrega\s*(\d+)\b""")

    // 99 (99Food): rótulos oficiais de etapa da jornada (fonte oficial 99, pesquisa 24/12/2026).
    private const val N99_ENDED = "entreguei o pedido"
    private val N99_STEPS = listOf(
        "cheguei para coleta", "estou com o pedido", "concluir a coleta", "cheguei para entrega"
    )

    fun extract(app: RouteApp, texts: List<String>): InRouteExtraction {
        val clean = texts.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return InRouteExtraction(inRoute = false)
        val norm = clean.map { normalize(it) }
        // Cartão de oferta (mesmo sobreposto à rota) nunca é rota ativa: quem decide é o aceite.
        if (norm.any { OFFER_ACTION.containsMatchIn(it) }) return InRouteExtraction(inRoute = false)
        return when (app) {
            RouteApp.IFOOD -> extractIfood(clean, norm)
            RouteApp.NOVE_NOVE -> extract99(clean, norm)
            RouteApp.UBER, RouteApp.RAPPI, RouteApp.OTHER -> InRouteExtraction(inRoute = false)
        }
    }

    // ---------------- iFood ----------------

    private fun extractIfood(clean: List<String>, norm: List<String>): InRouteExtraction {
        val pickupIdx = norm.indexOfFirst { IFOOD_PICKUP_MARKER.containsMatchIn(it) }
        val dropIdx = norm.indexOfFirst { IFOOD_DROP_MARKER.containsMatchIn(it) }
        if (pickupIdx < 0 && dropIdx < 0) return InRouteExtraction(inRoute = false)

        // Sinais redundantes de rota em andamento (pesquisa P1 §1.2): prazo "chegar até" ou
        // botão de etapa. Sem eles, "Coleta 1/Entrega 1" pode ser o cartão de oferta/lista.
        val hasRouteContext = norm.any {
            it.contains("chegar ate") || it.startsWith("cheguei") || it.contains("sair da coleta")
        }
        if (!hasRouteContext) return InRouteExtraction(inRoute = false)

        // Rota agrupada (Coleta 2/Entrega 2): parear endereços por pedido sem tela validada
        // é chute => ambíguo, silêncio.
        val numbers = norm.mapNotNull {
            IFOOD_PICKUP_MARKER.find(it)?.groupValues?.get(1) ?: IFOOD_DROP_MARKER.find(it)?.groupValues?.get(1)
        }
        if (numbers.any { it != "1" }) return InRouteExtraction(inRoute = true, ambiguous = true)

        val pickupSegment = segment(clean, pickupIdx, dropIdx)
        val dropSegment = segment(clean, dropIdx, if (dropIdx >= 0 && pickupIdx > dropIdx) pickupIdx else -1)
        val (pickup, pickupAmb) = singleAddress(pickupSegment)
        val (drop, dropAmb) = singleAddress(dropSegment)
        return InRouteExtraction(
            inRoute = true,
            pickupAddress = pickup,
            dropoffAddress = drop,
            ambiguous = pickupAmb || dropAmb
        )
    }

    /** Nós depois do marcador [from] até o marcador [until] (ou o fim). Vazio se [from] < 0. */
    private fun segment(clean: List<String>, from: Int, until: Int): List<String> {
        if (from < 0) return emptyList()
        val end = if (until > from) until else clean.size
        return clean.subList(from + 1, end)
    }

    /** Exatamente 1 endereço completo distinto => (endereço, false). 0 => (null, false). 2+ => (null, true). */
    private fun singleAddress(nodes: List<String>): Pair<String?, Boolean> {
        val found = nodes.filter { BrazilianStreetAddress.isFullAddress(it) }.distinct()
        return when (found.size) {
            0 -> null to false
            1 -> found[0] to false
            else -> null to true
        }
    }

    // ---------------- 99 ----------------

    private fun extract99(clean: List<String>, norm: List<String>): InRouteExtraction {
        if (norm.any { it.contains(N99_ENDED) }) return InRouteExtraction(inRoute = true, routeEnded = true)
        val inRoute = norm.any { t -> N99_STEPS.any { t.contains(it) } }
        if (!inRoute) return InRouteExtraction(inRoute = false)

        // Premissa documentada: nos detalhes da rota 99, a coleta aparece antes da entrega
        // (mesma convenção do cartão: restaurante de coleta -> endereço de entrega).
        // Só atribuímos com EXATAMENTE 2 endereços completos distintos, nessa ordem.
        // 1 endereço só (não dá para saber de qual parada é) ou 3+ => ambíguo, silêncio.
        val addresses = clean.filter { BrazilianStreetAddress.isFullAddress(it) }.distinct()
        return when (addresses.size) {
            0 -> InRouteExtraction(inRoute = true)
            2 -> InRouteExtraction(inRoute = true, pickupAddress = addresses[0], dropoffAddress = addresses[1])
            else -> InRouteExtraction(inRoute = true, ambiguous = true)
        }
    }

    private fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .trim()
}
