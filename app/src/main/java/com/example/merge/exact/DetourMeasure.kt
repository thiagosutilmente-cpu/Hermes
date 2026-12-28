package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType

/**
 * DESVIO DO ASSINANTE (correção de 28/12/2026): a grandeza comparada ao teto
 * [ExactJudgeParams.maxDetourKm] e a base do piso de custo/km.
 *
 * É o `addedKm` com a semântica do oráculo da síntese (Oracle.simulate do
 * laboratório): simulação GEOMÉTRICA própria (haversine × fator de malha),
 * independente do provedor de pernas (OSRM/estimativa), sobre a MELHOR
 * INSERÇÃO da candidata na rota, com a ordem de preferência da síntese:
 *  (1) não violar promessa; (2) MENOR atraso das paradas já existentes;
 *  (3) menor addedKm.
 *
 * Função pura, sem estado. Enumerador e verificador a CHAMAM cada um pelo seu
 * caminho (nenhum lê o resultado do outro). Medida POR CANDIDATA: cada uma é
 * inserida sozinha na rota ativa.
 */
object DetourMeasure {

    /** Parada na visão do avaliador (só o que a simulação geométrica usa). */
    data class DStop(
        val orderId: String,
        val type: StopType,
        val point: GeoPoint,
        val promisedBy: Double? = null,
        val readyIn: Double? = null
    )

    /** Tempos da régua da síntese (OracleParams): seco e chuva. */
    private data class Timing(val speedKmh: Double, val dwellMin: Double, val waitMin: Double)

    private const val ROAD_FACTOR = 1.3
    private val DRY = Timing(22.0, 2.0, 3.0)
    private val RAIN = Timing(14.0, 2.5, 6.0)

    private class Sim(val arrivals: DoubleArray, val km: Double, val totalMin: Double)

    private fun simulate(position: GeoPoint, seq: List<DStop>, t: Timing, newOrderId: String?): Sim {
        var km = 0.0
        var clock = 0.0
        var cur = position
        val arrivals = DoubleArray(seq.size)
        for ((i, s) in seq.withIndex()) {
            val leg = cur.distanceKmTo(s.point) * ROAD_FACTOR
            km += leg
            clock += leg / t.speedKmh * 60.0
            if (s.type == StopType.PICKUP) {
                val ready = s.readyIn
                if (ready != null) clock = maxOf(clock, ready)
                else if (s.orderId == newOrderId) clock += t.waitMin
            }
            arrivals[i] = clock
            clock += t.dwellMin
            cur = s.point
        }
        return Sim(arrivals, km, clock)
    }

    /**
     * addedKm da melhor inserção de ([pickup], [dropoff]) em [route] a partir
     * de [position]. [imposedBlock] = coleta e entrega coladas (Keeta).
     */
    fun addedKm(
        position: GeoPoint,
        route: List<DStop>,
        pickup: DStop,
        dropoff: DStop,
        rain: Boolean,
        imposedBlock: Boolean = false
    ): Double {
        val t = if (rain) RAIN else DRY
        val base = simulate(position, route, t, null)
        val n = route.size
        var bestViolates = true
        var bestDelay = Double.POSITIVE_INFINITY
        var bestKm = Double.POSITIVE_INFINITY
        var have = false
        for (i in 0..n) {
            val jMax = if (imposedBlock) i else n
            for (j in i..jMax) {
                val seq = ArrayList<DStop>(n + 2)
                seq.addAll(route.subList(0, i)); seq.add(pickup)
                seq.addAll(route.subList(i, j)); seq.add(dropoff)
                seq.addAll(route.subList(j, n))
                val est = simulate(position, seq, t, pickup.orderId)
                val km = maxOf(0.0, est.km - base.km)
                var worstDelay = 0.0
                var violates = false
                route.forEachIndexed { k, s ->
                    val idx = seq.indexOfFirst { it.orderId == s.orderId && it.type == s.type }
                    if (idx >= 0) {
                        worstDelay = maxOf(worstDelay, est.arrivals[idx] - base.arrivals[k])
                        val promised = s.promisedBy
                        if (promised != null && est.arrivals[idx] > promised && base.arrivals[k] <= promised) violates = true
                    }
                }
                val drIdx = seq.indexOfFirst { it.orderId == dropoff.orderId && it.type == StopType.DROPOFF }
                val ownPromise = dropoff.promisedBy
                if (ownPromise != null && drIdx >= 0 && est.arrivals[drIdx] > ownPromise) violates = true
                val better = !have ||
                    (!violates && bestViolates) ||
                    (violates == bestViolates && worstDelay < bestDelay) ||
                    (violates == bestViolates && worstDelay == bestDelay && km < bestKm)
                if (better) {
                    have = true; bestViolates = violates; bestDelay = worstDelay; bestKm = km
                }
            }
        }
        return bestKm
    }
}
