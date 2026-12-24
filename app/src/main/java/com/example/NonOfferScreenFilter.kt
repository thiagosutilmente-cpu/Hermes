package com.example

import java.text.Normalizer
import java.util.Locale

/**
 * Filtro de EXCLUSAO do leitor (somente leitura): reconhece telas que NAO sao oferta
 * (corrida/pedido concluido, pagamento, pos-entrega, resumo do dia, saldo, segunda
 * confirmacao duplicada) para que o leitor as ignore. Funcao pura, sem Android.
 * Nao decide aceite, nao toca regras de mesclagem. Marcadores: pesquisa de telas de 24/12/2026.
 */
object NonOfferScreenFilter {

    enum class App { IFOOD, UBER, NOVE_NOVE, RAPPI, KEETA, OUTRO }

    // Marcadores comuns a qualquer app (ja normalizados: minusculo, sem acento).
    private val GENERIC = listOf(
        "corrida concluida", "entrega concluida", "pedido concluido", "viagem concluida",
        "rota concluida", "corrida finalizada", "entrega finalizada", "pedido entregue",
        "entrega realizada", "voce concluiu", "pagamento confirmado", "pagamento concluido",
        "pagamento realizado", "resumo do dia", "resumo de hoje", "ganhos de hoje",
        "ganhos do dia", "saldo atual", "saldo disponivel", "saldo acumulado", "a pagar"
    )

    private val PER_APP: Map<App, List<String>> = mapOf(
        // 99: pop-up pos-entrega com total a recolher INCLUI o preco da refeicao (nao e ganho nem oferta).
        App.NOVE_NOVE to listOf("total a recolher", "valor a recolher", "recolher do cliente", "recolher em dinheiro", "cobrar do cliente"),
        // Uber: segunda confirmacao 'Aceitar a rota?' com cronometro = mesma oferta lida de novo.
        App.UBER to listOf("aceitar a rota?", "aceitar a rota"),
        // iFood: cartao 'Resumo de hoje' e confirmacao pos-entrega com valor da rota concluida.
        App.IFOOD to listOf("resumo de hoje", "rota concluida", "entrega concluida"),
        // Rappi: painel inativo com saldo/reserva.
        App.RAPPI to listOf("voce esta inativo", "saldo atual", "reserva ativa"),
        // Keeta: 'Pedido concluido!' com valor grande, saldo acumulado e progresso de pagamentos.
        App.KEETA to listOf("pedido concluido", "progresso de pagamentos", "saldo acumulado")
    )

    // Reconhecimento POSITIVO por app (somente leitura; nao decide aceite nem toca mesclagem).
    private val OFFER_MARKERS: Map<App, List<String>> = mapOf(
        App.IFOOD to listOf("rejeitar", "aceitar", "coleta", "entrega"),
        App.NOVE_NOVE to listOf("entrega food", "99food"),
        App.UBER to listOf("flash moto", "flash", "direct"),
        App.RAPPI to listOf("novo pedido", "inclui gorjeta", "produtos"),
        App.KEETA to listOf("promocao", "+km", "novo pedido")
    )

    // Progresso de pagamentos da Keeta (ex.: 3/12) so conta junto da palavra 'pagamentos'.
    private val KEETA_PROGRESS = Regex("\\b\\d{1,2}\\s*/\\s*\\d{1,2}\\b")

    /** Marcador de oferta reconhecido para o app (ou null). Semantica de km da 99: posicao atual -> consumidor. */
    fun offerMarker(packageName: String, texts: List<String>): String? {
        val blob = texts.joinToString(" ") { norm(it) }
        return (OFFER_MARKERS[appFor(packageName)] ?: emptyList()).firstOrNull { blob.contains(it) }
    }

    fun appFor(packageName: String): App {
        val p = packageName.lowercase(Locale.ROOT)
        return when {
            p.contains("ifood") -> App.IFOOD
            p.contains("uber") -> App.UBER
            p.contains("keeta") || p.contains("meituan") -> App.KEETA
            p.contains("rappi") || p.contains("grability") -> App.RAPPI
            p.contains("taxis99") || p.contains("didi") || p.contains("app99") || p.contains("99") -> App.NOVE_NOVE
            else -> App.OUTRO
        }
    }

    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Marcador que fez a tela ser excluida, ou null se a tela pode ser lida como oferta. */
    fun matchedMarker(packageName: String, texts: List<String>): String? {
        if (texts.isEmpty()) return null
        val normalized = texts.map { norm(it) }
        val blob = normalized.joinToString(" ")
        if (appFor(packageName) == App.KEETA && blob.contains("pagamentos") && KEETA_PROGRESS.containsMatchIn(blob)) return "progresso de pagamentos"
        val markers = GENERIC + (PER_APP[appFor(packageName)] ?: emptyList())
        return markers.firstOrNull { m ->
            if (m == "a pagar") normalized.any { it == m || it.startsWith("$m ") || it.endsWith(" $m") || it.contains(" $m ") }
            else blob.contains(m)
        }
    }

    fun isNonOffer(packageName: String, texts: List<String>): Boolean =
        matchedMarker(packageName, texts) != null
}
