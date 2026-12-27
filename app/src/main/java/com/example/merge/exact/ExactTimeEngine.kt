package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import kotlin.math.max
import kotlin.math.min

/** Parada interna do motor de tempos (rota ou candidata já materializada). */
data class TimedStop(
    val orderId: String,
    val type: StopType,
    val point: GeoPoint,
    val app: String,
    val promisedByMinute: Double? = null,
    val readyInMinutes: Double? = null,
    /** Coleta NOVA (de candidata): a espera nela tem custo próprio no objetivo. */
    val isNewPickup: Boolean = false
)

/** Resultado da propagação de tempos de uma sequência. */
data class SimResult(
    val totalKm: Double,
    val totalMinutes: Double,
    /** Minuto de chegada em cada parada (antes da espera/atendimento). */
    val arrivalByIndex: List<Double>,
    /** Espera em cada parada (pedido ainda não pronto), em minutos. */
    val waitByIndex: List<Double>,
    /** Forward Time Slack por parada: quanto atraso cabe ali sem violar prazos à frente. */
    val forwardSlackByIndex: List<Double>
) {
    fun arrivalOf(orderId: String, type: StopType, stops: List<TimedStop>): Double? {
        val idx = stops.indexOfFirst { it.orderId == orderId && it.type == type }
        return if (idx >= 0) arrivalByIndex[idx] else null
    }
}

/**
 * Propagação de tempos + Forward Time Slack (esquema de Masson/Savelsbergh).
 *
 * Passe para frente: chegadas com espera de preparo e tempo de atendimento.
 * Passe para trás: a folga de cada parada até o prazo mais apertado à frente —
 * testar uma inserção vira checagem O(1) por posição contra a folga, e o atraso
 * final de cada pedido sai da própria propagação, nunca de estimativa por km.
 *
 * A matriz de tempos é distância de malha viária aproximada (linha reta × fator
 * de rua) — o gargalo conhecido da Spec 1 (§3.7): a enumeração é exata sobre os
 * tempos que esta matriz entrega.
 */
object ExactTimeEngine {

    fun legKm(a: GeoPoint, b: GeoPoint, params: ExactJudgeParams): Double =
        a.distanceKmTo(b) * params.roadFactor

    fun legMinutes(km: Double, params: ExactJudgeParams): Double =
        km / params.avgSpeedKmh * 60.0

    fun simulate(
        position: GeoPoint,
        stops: List<TimedStop>,
        params: ExactJudgeParams,
        basePoint: GeoPoint? = null
    ): SimResult {
        var km = 0.0
        var clock = 0.0
        var cur = position
        val arrivals = ArrayList<Double>(stops.size)
        val waits = ArrayList<Double>(stops.size)
        for (s in stops) {
            val leg = legKm(cur, s.point, params)
            km += leg
            clock += legMinutes(leg, params)
            val arrival = clock
            var wait = 0.0
            if (s.type == StopType.PICKUP && s.readyInMinutes != null && clock < s.readyInMinutes) {
                wait = s.readyInMinutes - clock
                clock = s.readyInMinutes
            }
            arrivals += arrival
            waits += wait
            clock += params.dwellMinutesPerStop
            cur = s.point
        }
        if (basePoint != null && stops.isNotEmpty()) {
            km += legKm(cur, basePoint, params) // volta à zona-base conta no km (E6)
        }
        // Forward Time Slack (para trás): folga até o prazo mais apertado à frente.
        val fts = MutableList(stops.size) { Double.POSITIVE_INFINITY }
        var slackAhead = Double.POSITIVE_INFINITY
        for (i in stops.indices.reversed()) {
            val deadline = if (stops[i].type == StopType.DROPOFF) stops[i].promisedByMinute else null
            val ownSlack = if (deadline != null) deadline - arrivals[i] else Double.POSITIVE_INFINITY
            val viaAhead = if (i + 1 < stops.size) slackAhead + waits[i + 1] else Double.POSITIVE_INFINITY
            val f = min(ownSlack, viaAhead)
            fts[i] = f
            slackAhead = f
        }
        return SimResult(km, clock, arrivals, waits, fts)
    }

    /**
     * Atraso de cada pedido numa sequência, contra a sequência-base.
     * Pedido existente: deslocamento da chegada na entrega. Pedido novo: atraso
     * contra o prazo prometido lido (0 quando não há prazo conhecido).
     */
    fun delaysByOrder(
        baseStops: List<TimedStop>, baseSim: SimResult,
        seqStops: List<TimedStop>, seqSim: SimResult,
        newOrderIds: Set<String>
    ): Map<String, Double> {
        val out = LinkedHashMap<String, Double>()
        val seen = LinkedHashSet<String>()
        for (s in seqStops) if (s.type == StopType.DROPOFF) seen += s.orderId
        for (oid in seen) {
            val arr = seqSim.arrivalOf(oid, StopType.DROPOFF, seqStops) ?: continue
            val d = if (oid in newOrderIds) {
                val promised = seqStops.first { it.orderId == oid && it.type == StopType.DROPOFF }.promisedByMinute
                if (promised != null) max(0.0, arr - promised) else 0.0
            } else {
                val baseArr = baseSim.arrivalOf(oid, StopType.DROPOFF, baseStops)
                if (baseArr != null) arr - baseArr else 0.0
            }
            out[oid] = d
        }
        return out
    }
}
