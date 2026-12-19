package com.example.merge

/**
 * Rota ativa do entregador (E1 - rota viva).
 *
 * Regras de segurança:
 * - Só aceita rota com paradas que tenham FONTE (tela pós-aceite ou manual) e confiança mínima.
 * - Qualquer dúvida => vazio. Rota com mais de [MAX_AGE_MS] sem ser reconfirmada também some.
 * - Só o escritor (RouteLiveWriter / entrada manual) chama [publish]; o Radar só lê [current].
 * Nunca executa ação no app de entrega.
 */
object ActiveRouteHolder {
    const val MAX_AGE_MS: Long = 30 * 60 * 1000L
    const val MIN_CONFIDENCE: Double = 0.5

    /** Relógio injetável (testes). */
    @Volatile var clock: () -> Long = { System.currentTimeMillis() }

    private class Snapshot(val route: LiveRoute, val writtenAtMs: Long)

    @Volatile private var snapshot: Snapshot? = null
    @Volatile var lastClearReason: String? = null
        private set

    /** Rota vigente, ou null se vazia, velha ou duvidosa. */
    val current: LiveRoute?
        get() {
            val s = snapshot ?: return null
            if (clock() - s.writtenAtMs > MAX_AGE_MS) {
                clear("rota expirada sem reconfirmação")
                return null
            }
            return s.route
        }

    /** true se publicou; false (e esvazia) se a rota não tem fonte/confiança/paradas. */
    @Synchronized
    fun publish(route: LiveRoute): Boolean {
        val ok = route.stops.isNotEmpty() &&
            route.stops.all { it.source != null && it.confidence >= MIN_CONFIDENCE && it.confidence <= 1.0 }
        if (!ok) {
            clear("rota recusada: sem paradas, sem fonte ou confiança baixa")
            return false
        }
        snapshot = Snapshot(route, clock())
        lastClearReason = null
        return true
    }

    @Synchronized
    fun clear(reason: String) {
        snapshot = null
        lastClearReason = reason
    }
}
