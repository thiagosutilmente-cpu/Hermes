package com.example

/**
 * INV-22 — TTL por superficie das ofertas do pool (tabela T1 do inventario de invariantes).
 * A vida de uma oferta no pool e a janela real da sua superficie; a retencao de 45/8 min
 * (hold) e apenas teto de exibicao de combo ja formado, nunca vida de oferta.
 */
object PoolOfferTtl {
    const val DEFAULT_TTL_MS = 30_000L

    fun ttlMillis(appName: String): Long = when (appName.trim().lowercase()) {
        "uber" -> 15_000L
        "99" -> 30_000L
        "ifood" -> 84_000L
        "rappi" -> 20_000L
        "keeta" -> 45_000L
        else -> DEFAULT_TTL_MS
    }

    fun isExpired(offer: ScreenPoolOffer, nowMs: Long): Boolean =
        nowMs - offer.timestamp > ttlMillis(offer.appName)
}
