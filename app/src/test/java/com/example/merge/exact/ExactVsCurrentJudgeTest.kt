package com.example.merge.exact

import com.example.merge.CandidateOffer
import com.example.merge.GeoPoint
import com.example.merge.InsertionEvaluator
import com.example.merge.InsertionVerdict
import com.example.merge.LiveRoute
import com.example.merge.Stop
import com.example.merge.StopType
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TESTE 4 da Spec 1 (§3.6): ΔR$/hora vs. juiz vigente em cenários-base
 * desenhados (replay de um turno sintético, evento a evento). O "mundo" do
 * cenário precifica km e dano pelos parâmetros da pesquisa (kit do teste);
 * cada juiz decide com o seu modelo interno. Premissa declarada: atraso
 * induzido >5 min num pedido conta −R$ 25 no placar (dano de atraso crítico).
 * NÃO é campo: é cenário-base para comparar desenhos.
 */
class ExactVsCurrentJudgeTest {

    private val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0)
    private val exactJudge = ExactCertifiedJudge(params)
    private val currentEvaluator = InsertionEvaluator()
    private val origin = GeoPoint(-25.4284, -49.2733)
    private val criticalDelayDamageBrl = 25.0

    private data class Event(
        val name: String,
        val route: List<ExactRouteStop>,
        val candidate: ExactCandidate
    )

    private fun r1(promised: Double? = 50.0) = listOf(
        ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, 15.0),
        ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", promised, null, 15.0)
    )

    private fun cand(
        id: String, payout: Double, pickup: GeoPoint, dropoff: GeoPoint,
        readyIn: Traced<Double> = Traced.read(0.0),
        promisedBy: Traced<Double> = Traced.unknown(),
        bonus: Double = 0.0, mission: Double = 0.0
    ) = ExactCandidate(
        orderId = id, app = "IFOOD", payout = Traced.read(payout), bonusPortionBrl = bonus,
        pickupPoint = Traced.read(pickup), dropoffPoint = Traced.read(dropoff),
        readyIn = readyIn, promisedBy = promisedBy, missionAtRiskBrl = mission, isAnchor = true
    )

    private fun events(): List<Event> = listOf(
        // E1 controle: mescla boa e óbvia — os dois aceitam.
        Event("E1-controle", r1(), cand("e1", 14.0,
            GeoPoint(-25.4288, -49.2738), GeoPoint(-25.4345, -49.2805))),
        // E2 bônus arriscado + cozinha lenta: o valor de face (7,0) engana;
        // líquido real (bônus descontado, espera paga) é negativo.
        Event("E2-bonus-espera", r1(), cand("e2", 7.0,
            GeoPoint(-25.4340, -49.2800), GeoPoint(-25.4380, -49.2840),
            readyIn = Traced.read(20.0), bonus = 4.0)),
        // E3 missão em risco: ganho pequeno não paga a promoção posta em risco.
        Event("E3-missao", r1(), cand("e3", 7.5,
            GeoPoint(-25.4310, -49.2765), GeoPoint(-25.4355, -49.2815), mission = 8.0)),
        // E4 líquido positivo mas R$/km abaixo do limiar fixo do juiz atual.
        Event("E4-limiar", r1(), cand("e4", 8.0,
            GeoPoint(-25.4120, -49.2560), GeoPoint(-25.4100, -49.2520))),
        // E5 zona de penalidade: a inserção barata em km atrasa o pedido em
        // rota ~4 min (penalidade no objetivo exato); a alternativa atrasa 0.
        Event("E5-penalidade", r1(promised = 30.0), cand("e5", 16.0,
            GeoPoint(-25.4240, -49.2700), GeoPoint(-25.4210, -49.2660))),
        // E6 cozinha muito lenta: esperar 25 min custa o valor do tempo;
        // no modelo do juiz atual, tempo parado não custa nada.
        Event("E6-cozinha", r1(promised = 90.0), cand("e6", 8.0,
            GeoPoint(-25.4340, -49.2800), GeoPoint(-25.4380, -49.2840),
            readyIn = Traced.read(25.0)))
    )

    private fun oStopsFor(req: ExactRequest, seq: List<StopRef>): List<ExactTestKit.OStop> {
        val routeByKey = req.routeStops.associateBy { "${it.orderId}:${it.type}" }
        val candById = req.candidates.associateBy { it.orderId }
        return seq.map { ref ->
            val key = "${ref.orderId}:${ref.type}"
            val rs = routeByKey[key]
            if (rs != null) {
                ExactTestKit.OStop(rs.orderId, rs.type, rs.point, rs.app,
                    rs.promisedByMinute, rs.readyInMinutes, false, false)
            } else {
                val c = candById.getValue(ref.orderId)
                if (ref.type == StopType.PICKUP) {
                    ExactTestKit.OStop(c.orderId, ref.type, c.pickupPoint.value!!, c.app,
                        null, c.readyIn.value, true, c.readyIn.value == null)
                } else {
                    ExactTestKit.OStop(c.orderId, ref.type, c.dropoffPoint.value!!, c.app,
                        c.promisedBy.value, null, true, false)
                }
            }
        }
    }

    /** Ganho realizado de uma decisão no mundo do cenário (objetivo − base). */
    private fun realizedGain(req: ExactRequest, seq: List<StopRef>?): Pair<Double, Double> {
        val baseSeq = req.routeStops.map { StopRef(it.orderId, it.type) }
        val baseObj = ExactTestKit.objective(req, oStopsFor(req, baseSeq), params)
        if (seq == null) return 0.0 to baseMinutes(req, baseSeq)
        val obj = ExactTestKit.objective(req, oStopsFor(req, seq), params)
        val minutes = baseMinutes(req, seq)
        if (obj == Double.NEGATIVE_INFINITY) {
            // Atraso crítico induzido: dano declarado do cenário.
            return -criticalDelayDamageBrl to minutes
        }
        return (obj - baseObj) to minutes
    }

    private fun baseMinutes(req: ExactRequest, seq: List<StopRef>): Double {
        val stops = oStopsFor(req, seq)
        // tempo total: simula relógio com esperas e atendimentos
        var clock = 0.0
        var cur = req.position
        for (s in stops) {
            val leg = cur.distanceKmTo(s.point) * params.roadFactor
            clock += leg / params.avgSpeedKmh * 60.0
            if (s.type == StopType.PICKUP) {
                val ready = when {
                    s.readyIn != null -> s.readyIn
                    s.defaultWait -> clock + params.storeWaitDefaultMin
                    else -> null
                }
                if (ready != null && clock < ready) clock = ready
            }
            clock += params.dwellMinutesPerStop
            cur = s.point
        }
        return clock
    }

    @Test fun exactJudgeBeatsCurrentJudgeOnBaseShift() {
        var exactNet = 0.0; var exactMin = 0.0
        var currentNet = 0.0; var currentMin = 0.0
        var currentCriticalDelays = 0
        var exactCriticalDelays = 0
        val lines = ArrayList<String>()
        for (e in events()) {
            val req = ExactRequest(origin, e.route, listOf(e.candidate))
            // Juiz exato
            val v = exactJudge.judge(req)
            val (eGain, eMin) = realizedGain(req, if (v.kind == ExactVerdictKind.MERGE) v.chosenSequence else null)
            exactNet += eGain; exactMin += eMin
            if (v.kind == ExactVerdictKind.MERGE &&
                v.delayByOrder.values.any { it > params.delayHardCapDefaultMin + 1e-9 }) exactCriticalDelays++
            // Juiz vigente (InsertionEvaluator, o motor do MergeAdvisor)
            val liveRoute = LiveRoute(origin, e.route.map { rs ->
                Stop(rs.orderId, rs.type, rs.point, rs.promisedByMinute, rs.readyInMinutes)
            })
            val offer = CandidateOffer(e.candidate.orderId, e.candidate.pickupPoint.value!!,
                e.candidate.dropoffPoint.value!!, e.candidate.payout.value!!,
                e.candidate.readyIn.value, e.candidate.promisedBy.value)
            val r = currentEvaluator.evaluate(liveRoute, offer)
            val cSeq = if (r.verdict == InsertionVerdict.ACCEPT) {
                val stops = ArrayList<StopRef>()
                val routeRefs = e.route.map { StopRef(it.orderId, it.type) }.toMutableList()
                routeRefs.add(r.pickupIndex, StopRef(e.candidate.orderId, StopType.PICKUP))
                routeRefs.add(r.dropoffIndex, StopRef(e.candidate.orderId, StopType.DROPOFF))
                stops += routeRefs
                stops
            } else null
            val (cGain, cMin) = realizedGain(req, cSeq)
            currentNet += cGain; currentMin += cMin
            if (cSeq != null) {
                val delays = ExactTestKit.objective(req, oStopsFor(req, cSeq), params)
                if (delays == Double.NEGATIVE_INFINITY) currentCriticalDelays++
            }
            lines += "${e.name}: exato=${"%.2f".format(eGain)} vigente=${"%.2f".format(cGain)}"
        }
        val exactPerHour = exactNet / (exactMin / 60.0)
        val currentPerHour = currentNet / (currentMin / 60.0)
        println("CENARIO-BASE: " + lines.joinToString(" | "))
        println("CENARIO-BASE: exato liquido=${"%.2f".format(exactNet)} R\$/h=${"%.2f".format(exactPerHour)} | " +
            "vigente liquido=${"%.2f".format(currentNet)} R\$/h=${"%.2f".format(currentPerHour)} | " +
            "delta R\$/h=${"%.2f".format(exactPerHour - currentPerHour)}")
        println("CENARIO-BASE: atrasos criticos induzidos — exato=$exactCriticalDelays vigente=$currentCriticalDelays")
        assertTrue("juiz exato deveria lucrar mais no cenário-base", exactNet > currentNet)
        assertTrue("ΔR$/h deveria ser positivo", exactPerHour > currentPerHour)
        assertTrue("juiz exato não pode induzir atraso crítico", exactCriticalDelays == 0)
    }
}
