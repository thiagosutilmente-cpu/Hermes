package com.example.merge

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * E3.5 - MODO SOMBRA do [IntervalEngine].
 * Observa e registra; NUNCA decide nem aparece. O resultado devolvido ao chamador é sempre o do [MergeAdvisor] atual.
 * O registro guarda só enums, motivo curto genérico e contadores: sem endereço, nome, coordenada ou valor de oferta.
 */

/** Chave PRÓPRIA da sombra (separada da leitura da E2). Padrão: ligada; "kill" = true desliga tudo. Erro ao ler = desligada. */
object ShadowSwitch {
    const val KILL_KEY = "shadow_engine_kill"
    fun isEnabled(store: FlagStore): Boolean = store.get(KILL_KEY) != true
}

enum class ShadowStatus { COMPARED, NO_ROUTE_OR_GEOMETRY, ENGINE_ERROR, OVER_BUDGET }

/** Uma linha do registro. Só categorias; nada que identifique pessoa, lugar ou oferta. */
data class ShadowRecord(
    val oldVerdict: AdvisorVerdict,
    val newZone: Zone?,
    val status: ShadowStatus,
    /** Motivo curto e genérico (texto fixo do motor ou código); nunca dado da oferta. */
    val reason: String,
    val agrees: Boolean?
)

data class ShadowCounters(
    val total: Int, val compared: Int, val agree: Int, val disagree: Int,
    val errors: Int, val overBudget: Int, val noGeometry: Int,
    val green: Int, val yellow: Int, val red: Int, val silent: Int
)

/** Registro local em memória (anel limitado) + contadores. Troque o [sink] para persistir no aparelho depois. */
class ShadowLog(private val capacity: Int = 200, private val sink: ((ShadowRecord) -> Unit)? = null) {
    private val records = ArrayDeque<ShadowRecord>()
    private var c = IntArray(11)

    @Synchronized fun add(r: ShadowRecord) {
        if (records.size >= capacity) records.removeFirst()
        records.addLast(r)
        c[0]++
        when (r.status) {
            ShadowStatus.COMPARED -> { c[1]++; if (r.agrees == true) c[2]++ else c[3]++ }
            ShadowStatus.ENGINE_ERROR -> c[4]++
            ShadowStatus.OVER_BUDGET -> c[5]++
            ShadowStatus.NO_ROUTE_OR_GEOMETRY -> c[6]++
        }
        when (r.newZone) { Zone.GREEN -> c[7]++; Zone.YELLOW -> c[8]++; Zone.RED -> c[9]++; Zone.SILENT -> c[10]++; null -> {} }
        try { sink?.invoke(r) } catch (_: Throwable) {}
    }

    @Synchronized fun snapshot(): List<ShadowRecord> = records.toList()
    @Synchronized fun counters() = ShadowCounters(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8], c[9], c[10])
}

/**
 * Envolve o [MergeAdvisor]: o resultado exibido é SEMPRE o dele, calculado primeiro e devolvido sem esperar a sombra.
 * A sombra roda em fila própria (limitada, descarta se cheia); qualquer erro/atraso vira registro de silêncio.
 */
class ShadowedAdvisor(
    private val advisor: MergeAdvisor,
    private val eval: (LiveRoute, IntervalOffer) -> IntervalResult,
    private val switch: () -> Boolean,
    val log: ShadowLog = ShadowLog(),
    private val budgetMs: Long = 50,
    private val executor: ExecutorService = defaultExecutor(),
    private val nowNanos: () -> Long = System::nanoTime
) {
    fun advise(offer: AdvisorOffer, route: LiveRoute?): AdvisorResult {
        val real = advisor.advise(offer, route)   // caminho atual, intocado
        try {
            if (switch()) executor.execute { observe(offer, route, real) }
        } catch (_: Throwable) { /* sombra nunca afeta o veredito */ }
        return real
    }

    private fun observe(offer: AdvisorOffer, route: LiveRoute?, real: AdvisorResult) {
        try {
            val rec = compute(offer, route, real)
            log.add(rec)
        } catch (_: Throwable) {
            try { log.add(ShadowRecord(real.verdict, null, ShadowStatus.ENGINE_ERROR, "erro_no_motor", null)) } catch (_: Throwable) {}
        }
    }

    private fun compute(offer: AdvisorOffer, route: LiveRoute?, real: AdvisorResult): ShadowRecord {
        if (route == null || route.stops.isEmpty() || offer.pickup == null || offer.dropoff == null) {
            return ShadowRecord(real.verdict, Zone.SILENT, ShadowStatus.NO_ROUTE_OR_GEOMETRY, "sem_rota_ou_geometria", null)
        }
        // Coordenadas de AdvisorOffer são, por contrato, reais; endereço/centroide não é distinguido aqui.
        val io = IntervalOffer(
            offer.orderId, offer.pickup, offer.dropoff, offer.payoutBrl,
            GeoQuality.ADDRESS, GeoQuality.ADDRESS, offer.readyInMinutes, offer.promisedByMinute
        )
        val t0 = nowNanos()
        val r = eval(route, io)
        val ms = (nowNanos() - t0) / 1_000_000
        if (ms > budgetMs) return ShadowRecord(real.verdict, null, ShadowStatus.OVER_BUDGET, "acima_do_orcamento", null)
        // Concordância: MESCLAR <=> VERDE; ACEITAR/RECUSAR com rota não é comparável 1:1, então RECUSAR <=> não-verde.
        val agrees = (real.verdict == AdvisorVerdict.MESCLAR) == (r.zone == Zone.GREEN)
        val reason = r.reasons.firstOrNull() ?: "sem_motivo"
        return ShadowRecord(real.verdict, r.zone, ShadowStatus.COMPARED, reason, agrees)
    }

    companion object {
        fun defaultExecutor(): ExecutorService = ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue(8),
            { r -> Thread(r, "shadow-engine").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } },
            ThreadPoolExecutor.DiscardPolicy()
        )
    }
}
