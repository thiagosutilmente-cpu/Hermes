package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import kotlin.math.max

/**
 * Oráculo INDEPENDENTE para os testes da Spec 1: terceira implementação da
 * fórmula (simulação e objetivo escritos só para o teste) e geração de
 * sequências por combinações de posições × permutações das paradas novas —
 * caminho de geração diferente do enumerador recursivo do juiz.
 */
object ExactTestKit {

    data class OStop(
        val orderId: String, val type: StopType, val point: GeoPoint, val app: String,
        val promisedBy: Double?, val readyIn: Double?, val isNew: Boolean, val defaultWait: Boolean
    )

    data class OSim(val km: Double, val totalMinutes: Double, val arrivals: List<Double>, val waits: List<Double>)

    fun sim(position: GeoPoint, stops: List<OStop>, basePoint: GeoPoint?, p: ExactJudgeParams): OSim {
        var km = 0.0
        var clock = 0.0
        var cur = position
        val arr = ArrayList<Double>()
        val wts = ArrayList<Double>()
        for (s in stops) {
            val leg = cur.distanceKmTo(s.point) * p.roadFactor
            km += leg
            clock += leg / p.avgSpeedKmh * 60.0
            arr += clock
            var w = 0.0
            if (s.type == StopType.PICKUP) {
                val ready = when {
                    s.readyIn != null -> s.readyIn
                    s.defaultWait -> clock + p.storeWaitDefaultMin
                    else -> null
                }
                if (ready != null && clock < ready) { w = ready - clock; clock = ready }
            }
            wts += w
            clock += p.dwellMinutesPerStop
            cur = s.point
        }
        if (basePoint != null && stops.isNotEmpty()) km += cur.distanceKmTo(basePoint) * p.roadFactor
        return OSim(km, clock, arr, wts)
    }

    /** Objetivo pela fórmula da spec, calculado pelo código do teste. −∞ se inviável. */
    fun objective(
        request: ExactRequest, stops: List<OStop>, p: ExactJudgeParams,
        dropoffPoints: Map<String, GeoPoint> = emptyMap()
    ): Double {
        val materialized = stops.map { s ->
            if (s.type == StopType.DROPOFF && dropoffPoints.containsKey(s.orderId)) {
                s.copy(point = dropoffPoints.getValue(s.orderId))
            } else s
        }
        val s = sim(request.position, materialized, request.basePoint, p)
        val baseStops = request.routeStops.map {
            OStop(it.orderId, it.type, it.point, it.app, it.promisedByMinute, it.readyInMinutes, false, false)
        }
        val bs = sim(request.position, baseStops, request.basePoint, p)
        val candById = request.candidates.associateBy { it.orderId }
        var v = request.routeStops.distinctBy { it.orderId }.sumOf { it.payoutBrl }
        val present = materialized.map { it.orderId }.toSet()
        for (oid in present) {
            val c = candById[oid] ?: continue
            v += c.payout.value!! - c.bonusPortionBrl * p.bonusRiskDiscount - c.missionAtRiskBrl
        }
        v -= p.costPerKmBrl * s.km
        for ((idx, st) in materialized.withIndex()) {
            if (st.type != StopType.DROPOFF) continue
            val arr = s.arrivals[idx]
            val delay = if (st.isNew) {
                if (st.promisedBy != null) max(0.0, arr - st.promisedBy) else 0.0
            } else {
                val bIdx = baseStops.indexOfFirst { it.orderId == st.orderId && it.type == StopType.DROPOFF }
                if (bIdx >= 0) arr - bs.arrivals[bIdx] else 0.0
            }
            val cap = p.hardCapFor(st.app)
            if (delay > cap + 1e-9) return Double.NEGATIVE_INFINITY
            if (delay > p.delayToleranceMin) v -= (delay - p.delayToleranceMin) * p.delayPenaltyPerMinuteBrl
        }
        // Objetivo v1.1 (mesma fórmula do enumerador e do verificador,
        // terceiro código): custo de oportunidade do tempo adicionado (E2)
        // e missão da rota com prazo (E4). Sem cobrança separada de espera.
        val routePayout = request.routeStops.distinctBy { it.orderId }.sumOf { it.payoutBrl }
        val addedMin = max(0.0, s.totalMinutes - bs.totalMinutes)
        val rate = if (routePayout > 0.0 && bs.totalMinutes > 0.0) {
            routePayout / bs.totalMinutes
        } else p.timeValuePerMinuteBrl
        v -= addedMin * rate
        val missionDeadline = request.missionDeadlineMin
        if (missionDeadline != null && s.totalMinutes > missionDeadline) {
            v -= request.missionAtRiskBrl
        }
        return v
    }

    fun materialize(request: ExactRequest, subset: List<ExactCandidate>): List<OStop> {
        val out = ArrayList<OStop>()
        for (c in subset) {
            out += OStop(c.orderId, StopType.PICKUP, c.pickupPoint.value!!, c.app, null,
                c.readyIn.value, true, c.readyIn.value == null)
            out += OStop(c.orderId, StopType.DROPOFF, c.dropoffPoint.value!!, c.app,
                c.promisedBy.value, null, true, false)
        }
        return out
    }

    private fun permutations(items: List<OStop>): List<List<OStop>> {
        if (items.size <= 1) return listOf(items)
        val out = ArrayList<List<OStop>>()
        for (i in items.indices) {
            val rest = items.toMutableList().also { it.removeAt(i) }
            for (perm in permutations(rest)) out += listOf(items[i]) + perm
        }
        return out
    }

    private fun combinations(n: Int, k: Int): List<List<Int>> {
        if (k == 0) return listOf(emptyList())
        if (n < k) return emptyList()
        val out = ArrayList<List<Int>>()
        fun go(start: Int, acc: MutableList<Int>) {
            if (acc.size == k) { out += ArrayList(acc); return }
            for (i in start until n) { acc += i; go(i + 1, acc); acc.removeAt(acc.lastIndex) }
        }
        go(0, ArrayList())
        return out
    }

    /**
     * Melhor objetivo por força bruta independente: para cada subconjunto de
     * candidatas, combinações de posições × permutações das paradas novas,
     * filtrando precedência e bloco imposto. Retorna (melhor objetivo, base).
     */
    fun bruteForceBest(request: ExactRequest, p: ExactJudgeParams): Pair<Double, Double> {
        val routeO = request.routeStops.map {
            OStop(it.orderId, it.type, it.point, it.app, it.promisedByMinute, it.readyInMinutes, false, false)
        }
        val baseObj = objective(request, routeO, p)
        var best = baseObj
        val cands = request.candidates
        val subsets = ArrayList<List<ExactCandidate>>()
        for (mask in 1 until (1 shl cands.size)) {
            subsets += cands.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
        }
        for (subset in subsets) {
            val newStops = materialize(request, subset)
            val total = routeO.size + newStops.size
            for (positions in combinations(total, newStops.size)) {
                for (perm in permutations(newStops)) {
                    val seq = ArrayList<OStop>()
                    var ri = 0
                    var ni = 0
                    for (pos in 0 until total) {
                        if (pos in positions) seq += perm[ni++] else seq += routeO[ri++]
                    }
                    if (!validSequence(seq, subset)) continue
                    val obj = objective(request, seq, p)
                    if (obj > best) best = obj
                }
            }
        }
        return best to baseObj
    }

    private fun validSequence(seq: List<OStop>, subset: List<ExactCandidate>): Boolean {
        val pickIdx = HashMap<String, Int>()
        val dropIdx = HashMap<String, Int>()
        seq.forEachIndexed { i, s ->
            if (s.isNew) {
                if (s.type == StopType.PICKUP) pickIdx[s.orderId] = i else dropIdx[s.orderId] = i
            }
        }
        for (c in subset) {
            val pi = pickIdx[c.orderId] ?: return false
            val di = dropIdx[c.orderId] ?: return false
            if (pi >= di) return false
            if (c.imposedBlock && di != pi + 1) return false
        }
        return true
    }
}
