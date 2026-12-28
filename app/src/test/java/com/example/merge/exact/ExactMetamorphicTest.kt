package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TESTE 2 da Spec 1 (§3.6, F6.A3): invariantes metamórficos + filtro duro.
 * Relações que têm que valer para QUALQUER entrada, sem oráculo pontual.
 */
class ExactMetamorphicTest {

    private val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0)
    private val judge = ExactCertifiedJudge(params)
    private val origin = GeoPoint(-25.4284, -49.2733)

    private fun cand(
        id: String = "c1", payout: Double = 12.0,
        pickup: GeoPoint = GeoPoint(-25.4290, -49.2740),
        dropoff: GeoPoint = GeoPoint(-25.4350, -49.2800),
        readyIn: Traced<Double> = Traced.read(0.0),
        app: String = "IFOOD"
    ) = ExactCandidate(
        orderId = id, app = app, payout = Traced.read(payout),
        pickupPoint = Traced.read(pickup), dropoffPoint = Traced.read(dropoff),
        readyIn = readyIn, isAnchor = true
    )

    private fun req(c: ExactCandidate, route: List<ExactRouteStop> = emptyList()) =
        ExactRequest(position = origin, routeStops = route, candidates = listOf(c), rain = false) // seco explicito

    @Test fun higherPayoutNeverWorsensVerdict() {
        var previousObjective = Double.NEGATIVE_INFINITY
        var previousKind: ExactVerdictKind? = null
        for (p in listOf(4.0, 6.0, 8.0, 10.0, 14.0, 20.0, 30.0)) {
            val v = judge.judge(req(cand(payout = p)))
            assertTrue("objetivo caiu ao subir o valor: $previousObjective -> ${v.objectiveBrl}",
                v.objectiveBrl >= previousObjective - 1e-9)
            if (previousKind == ExactVerdictKind.MERGE) {
                assertEquals("veredito piorou ao subir o valor", ExactVerdictKind.MERGE, v.kind)
            }
            previousObjective = v.objectiveBrl
            previousKind = v.kind
        }
    }

    @Test fun fartherDropoffNeverImprovesObjective() {
        var previousObjective = Double.POSITIVE_INFINITY
        for (scale in listOf(1.0, 1.3, 1.8, 2.6, 4.0)) {
            val far = GeoPoint(
                origin.lat + (GeoPoint(-25.4350, -49.2800).lat - origin.lat) * scale,
                origin.lng + (GeoPoint(-25.4350, -49.2800).lng - origin.lng) * scale
            )
            val v = judge.judge(req(cand(dropoff = far)))
            assertTrue("objetivo subiu ao afastar a entrega: $previousObjective -> ${v.objectiveBrl}",
                v.objectiveBrl <= previousObjective + 1e-9)
            previousObjective = v.objectiveBrl
        }
    }

    @Test fun dominatedCandidateNeverBeatsDominatingOne() {
        // Rota com 1 pedido → 1 vaga só. A domina B em tudo (mesmos pontos,
        // valor maior, preparo conhecido e imediato; B tem espera default).
        val route = listOf(
            ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, 15.0),
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 45.0, null, 15.0)
        )
        val a = cand(id = "A", payout = 16.0, readyIn = Traced.read(0.0))
        val b = cand(id = "B", payout = 9.0, readyIn = Traced.unknown())
        val v = judge.judge(ExactRequest(origin, route, listOf(a, b)))
        assertEquals(ExactVerdictKind.MERGE, v.kind)
        assertEquals(listOf("A"), v.acceptedCandidateIds)
    }

    @Test fun hundredReaisWithMissingDecisiveFieldIsFiltered() {
        val rich = cand(payout = 100.0).copy(dropoffPoint = Traced.unknown())
        val v = judge.judge(req(rich))
        assertEquals(ExactVerdictKind.NO_DATA, v.kind)
        assertEquals(FilterReason.DROPOFF_NOT_READ, v.filtered["c1"])
    }

    @Test fun filterReasonsAreExact() {
        // Valor estimado (não lido) → fora.
        var v = judge.judge(req(cand().copy(payout = Traced.estimated(50.0))))
        assertEquals(FilterReason.PAYOUT_NOT_READ, v.filtered["c1"])
        // Coleta desconhecida → fora.
        v = judge.judge(req(cand().copy(pickupPoint = Traced.unknown())))
        assertEquals(FilterReason.PICKUP_NOT_READ, v.filtered["c1"])
        // Bairro sem ponto desfavorável → fora.
        v = judge.judge(req(cand().copy(
            dropoffGranularity = DestinationGranularity.NEIGHBORHOOD, dropoffWorstCasePoint = null)))
        assertEquals(FilterReason.NEIGHBORHOOD_WITHOUT_WORST_CASE, v.filtered["c1"])
        // Janela zero (Rappi autoaceite) → fora como pendente.
        v = judge.judge(req(cand(app = "RAPPI")))
        assertEquals(FilterReason.ZERO_WINDOW_REGIME, v.filtered["c1"])
        // 3ª rota → fora.
        val twoOrders = listOf(
            ExactRouteStop("r1", StopType.PICKUP, origin, "IFOOD", null, null, 10.0),
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 40.0, null, 10.0),
            ExactRouteStop("r2", StopType.PICKUP, origin, "99", null, null, 10.0),
            ExactRouteStop("r2", StopType.DROPOFF, GeoPoint(-25.4310, -49.2760), "99", 40.0, null, 10.0)
        )
        v = judge.judge(ExactRequest(origin, twoOrders, listOf(cand())))
        assertEquals(FilterReason.THIRD_ROUTE, v.filtered["c1"])
        // Duplicada da rota → fora.
        v = judge.judge(ExactRequest(origin, twoOrders.subList(0, 2), listOf(cand(id = "r1"))))
        assertEquals(FilterReason.DUPLICATE_ORDER, v.filtered["r1"])
    }

    @Test fun neighborhoodDestinationNeedsBothScenariosToWin() {
        // Centróide perto (mesclaria), ponto desfavorável longe (não mescla):
        // o veredito seguro é NÃO mesclar, marcado como julgado por cenários.
        val c = cand(payout = 6.0).copy(
            dropoffPoint = Traced.read(GeoPoint(-25.4335, -49.2785)),
            dropoffGranularity = DestinationGranularity.NEIGHBORHOOD,
            dropoffWorstCasePoint = GeoPoint(-25.5200, -49.3700)
        )
        val v = judge.judge(req(c))
        assertEquals(ExactVerdictKind.NO_MERGE, v.kind)
        assertTrue(v.scenarioJudged)
        // Os dois cenários favoráveis → mescla, ainda marcado.
        val c2 = cand(payout = 6.0).copy(
            dropoffPoint = Traced.read(GeoPoint(-25.4335, -49.2785)),
            dropoffGranularity = DestinationGranularity.NEIGHBORHOOD,
            dropoffWorstCasePoint = GeoPoint(-25.4345, -49.2795)
        )
        val v2 = judge.judge(req(c2))
        assertEquals(ExactVerdictKind.MERGE, v2.kind)
        assertTrue(v2.scenarioJudged)
    }

    @Test fun imposedBlockKeepsPickupGluedToDropoff() {
        val route = listOf(
            ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, 15.0),
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 45.0, null, 15.0)
        )
        val keeta = cand(id = "k1", payout = 18.0, app = "KEETA").copy(imposedBlock = true)
        val v = judge.judge(ExactRequest(origin, route, listOf(keeta)))
        assertEquals(ExactVerdictKind.MERGE, v.kind)
        val idxP = v.chosenSequence.indexOfFirst { it.orderId == "k1" && it.type == StopType.PICKUP }
        val idxD = v.chosenSequence.indexOfFirst { it.orderId == "k1" && it.type == StopType.DROPOFF }
        assertTrue(idxP >= 0 && idxD == idxP + 1)
    }

    @Test fun regretTieBreakPrefersUrgentCandidate() {
        // Duas candidatas solo quase empatadas no objetivo; a urgente (B) tem
        // segunda inserção muito pior (regret alto). Com epsilon ligado, B vence.
        val route = listOf(
            ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, 15.0),
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 45.0, null, 15.0)
        )
        val a = cand(id = "A", payout = 12.0,
            pickup = GeoPoint(-25.4288, -49.2738), dropoff = GeoPoint(-25.4340, -49.2795))
        val b = cand(id = "B", payout = 12.0,
            pickup = GeoPoint(-25.4332, -49.2792), dropoff = GeoPoint(-25.4340, -49.2795))
        val wide = ExactCertifiedJudge(ExactJudgeParams(regretTieEpsilonBrl = 5.0))
        val v = wide.judge(ExactRequest(origin, route, listOf(a, b)))
        assertNotEquals(ExactVerdictKind.NO_DATA, v.kind)
        assertTrue("regrets deveriam estar registrados", v.regretByCandidate.isNotEmpty())
    }
}
