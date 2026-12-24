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
        // 99: rotulos oficiais de etapa da rota 99Food em andamento (jornada oficial, pesquisa 24/12/2026):
        // a tela de detalhes da rota aceita exibe o ganho estimado em R$ — sem estas exclusoes, a propria
        // rota em andamento era anunciada como oferta nova (divergencia mais grave da spec do leitor).
        App.NOVE_NOVE to listOf(
            "total a recolher", "valor a recolher", "recolher do cliente", "recolher em dinheiro", "cobrar do cliente",
            "cheguei para coleta", "estou com o pedido", "concluir a coleta", "cheguei para entrega", "entreguei o pedido"
        ),
        // Uber: segunda confirmacao 'Aceitar a rota?' com cronometro = mesma oferta lida de novo.
        App.UBER to listOf("aceitar a rota?", "aceitar a rota"),
        // iFood: cartao 'Resumo de hoje' e confirmacao pos-entrega com valor da rota concluida.
        // iFood: segunda tela do fluxo de aceite, "Aceitar a rota?" - tela cheia de CONFIRMACAO
        // com relogio circular proprio e botoes "Aceito"/"Voltar" (video brasileiro nov/2026,
        // pesquisa de videos 24/12/2026, que corrigiu a atribuicao dessa tela a Uber). E a MESMA
        // oferta ja aceita, exibindo o valor em R$ - sem a exclusao, o leitor a anunciava como
        // oferta nova. O cartao real nao contem a frase ("Valor da rota" e o botao "Aceitar"
        // sao nos separados), entao a exclusao nao apaga oferta verdadeira.
        App.IFOOD to listOf("resumo de hoje", "rota concluida", "entrega concluida", "aceitar a rota?", "aceitar a rota"),
        // Rappi: painel inativo com saldo/reserva.
        App.RAPPI to listOf("voce esta inativo", "saldo atual", "reserva ativa"),
        // Keeta: 'Pedido concluido!' com valor grande, saldo acumulado e progresso de pagamentos.
        App.KEETA to listOf("pedido concluido", "progresso de pagamentos", "saldo acumulado")
    )

    // Reconhecimento POSITIVO por app (somente leitura; nao decide aceite nem toca mesclagem).
    private val OFFER_MARKERS: Map<App, List<String>> = mapOf(
        // iFood: 'coleta'/'entrega' SOZINHOS nao sao marcador — aparecem tambem na tela da rota
        // em andamento. Padrao de oferta = Rejeitar/Aceitar ou Coleta N/Entrega N (regex abaixo).
        App.IFOOD to listOf("rejeitar", "aceitar"),
        App.NOVE_NOVE to listOf("entrega food", "99food"),
        // Uber: o cartao do Direct diz 'Delivery - Package' (fonte oficial); 'direct' fica por
        // ultimo, como variante fraca.
        App.UBER to listOf("flash moto", "flash", "delivery - package", "direct"),
        App.RAPPI to listOf("novo pedido", "inclui gorjeta", "produtos"),
        // Keeta: 'promocao' REMOVIDO — afirmaria telas de campanha como oferta (no cartao, a promo
        // e parte do valor, nao o marcador). O extra de km entra como regex (texto real: '+1,3 km').
        App.KEETA to listOf("novo pedido")
    )

    // Marcadores positivos em regex (padroes que substring nao expressa). offerMarker devolve
    // o trecho casado do texto normalizado.
    private val OFFER_MARKER_PATTERNS: Map<App, List<Regex>> = mapOf(
        // iFood: 'Coleta 1'/'Entrega 1' numerados = estrutura do cartao de oferta.
        App.IFOOD to listOf(Regex("\\bcoleta\\s+\\d+"), Regex("\\bentrega\\s+\\d+")),
        // Keeta: extra de distancia do cartao de adicao vem como '+1,3 km' (numero entre + e km);
        // o literal '+km' nunca casava com o texto real.
        App.KEETA to listOf(Regex("\\+\\s*\\d+(?:[.,]\\d+)?\\s*km"))
    )

    // Progresso de pagamentos da Keeta (ex.: 3/12) so conta junto da palavra 'pagamentos'.
    private val KEETA_PROGRESS = Regex("\\b\\d{1,2}\\s*/\\s*\\d{1,2}\\b")

    /** Marcador de oferta reconhecido para o app (ou null). Semantica de km da 99: posicao atual -> consumidor. */
    fun offerMarker(packageName: String, texts: List<String>): String? {
        val app = appFor(packageName)
        val blob = texts.joinToString(" ") { norm(it) }
        (OFFER_MARKERS[app] ?: emptyList()).firstOrNull { blob.contains(it) }?.let { return it }
        return (OFFER_MARKER_PATTERNS[app] ?: emptyList()).firstNotNullOfOrNull { it.find(blob)?.value }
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
