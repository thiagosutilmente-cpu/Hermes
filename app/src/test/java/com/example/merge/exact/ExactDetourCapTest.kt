package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Teto de desvio do assinante e piso custo/km no Juiz Exato (enumerador e verificador independentes). */
class ExactDetourCapTest {

    private val origin = GeoPoint(-23.5600, -46.6500)
    private fun north(km: Double) = GeoPoint(origin.lat + km / 111.0, origin.lng)
    private fun east(from: GeoPoint, km: Double) = GeoPoint(from.lat, from.lng + km / (111.0 * 0.918))

    /** Rota de 1 pedido: coleta perto, entrega 4 km ao norte. Candidata com coleta/entrega afastadas lateralmente. */
    private fun request(lateralKm: Double, payout: Double): ExactRequest {
        val pick = north(0.3)
        val drop = north(4.0)
        return ExactRequest(
            position = origin,
            routeStops = listOf(
                ExactRouteStop("A", StopType.PICKUP, pick, "IFOOD", null, null, 15.0),
                ExactRouteStop("A", StopType.DROPOFF, drop, "IFOOD", 60.0, null, 15.0)
            ),
            candidates = listOf(
                ExactCandidate(
                    orderId = "B", app = "99",
                    payout = Traced.read(payout),
                    pickupPoint = Traced.read(east(north(1.0), lateralKm)),
                    dropoffPoint = Traced.read(east(north(3.5), lateralKm)),
                    readyIn = Traced.read(1.0), promisedBy = Traced.read(60.0),
                    isAnchor = true
                )
            )
        )
    }

    private val noGuard = ExactJudgeParams(pessimisticGuardEnabled = false, delayHardCapDefaultMin = 60.0)

    @Test
    fun nullCapIsIdenticalTo3214() {
        val req = request(lateralKm = 1.2, payout = 25.0)
        val a = ExactCertifiedJudge(ExactJudgeParams()).judge(req)
        val b = ExactCertifiedJudge(ExactJudgeParams(maxDetourKm = null)).judge(req)
        assertEquals(a.kind, b.kind)
        assertEquals(a.objectiveBrl, b.objectiveBrl, 0.0)
        assertEquals(a.chosenSequence, b.chosenSequence)
        assertEquals(null, b.detourCapKm)
        assertFalse(b.detourCapVetoedMerge)
    }

    @Test
    fun capCutsMergeWhoseDetourExceedsCeilingAndRecordsProvenance() {
        val req = request(lateralKm = 1.2, payout = 40.0)
        val free = ExactCertifiedJudge(noGuard).judge(req)
        assertEquals("sem teto a mescla (boa) vence", ExactVerdictKind.MERGE, free.kind)
        val capped = ExactCertifiedJudge(noGuard.copy(maxDetourKm = 0.5)).judge(req)
        assertEquals("teto de 0,5 km corta", ExactVerdictKind.NO_MERGE, capped.kind)
        assertEquals(0.5, capped.detourCapKm!!, 1e-9)
        assertTrue("procedência: o teto vetou uma mescla que venceria sem ele", capped.detourCapVetoedMerge)
        val loose = ExactCertifiedJudge(noGuard.copy(maxDetourKm = 20.0)).judge(req)
        assertEquals(ExactVerdictKind.MERGE, loose.kind)
        assertFalse(loose.detourCapVetoedMerge)
        assertNotNull(loose.winnerDetourKm)
        assertTrue(loose.winnerDetourKm!! in 0.3..20.0)
    }

    @Test
    fun verifierVetoesWinnerOverCeilingAndBelowFloorIndependently() {
        // Vencedor FORJADO (como se o enumerador tivesse falhado): o verificador, por caminho próprio, tem que vetar.
        val req = request(lateralKm = 1.2, payout = 40.0)
        val free = noGuard
        val (survivors, _) = ExactFilter.filter(req, free)
        val outcome = ExactEnumerator(free).evaluate(req, survivors)
        assertTrue(outcome.winner.acceptedIds.isNotEmpty())
        // addedKm no sentido do oráculo da síntese (a grandeza que o teto compara).
        val winnerPoints = outcome.winner.stops.associate { "${it.orderId}:${it.type}" to it.point }
        val detour = ExactVerifier(free).candidateDetourKm(req, survivors.first { it.orderId in outcome.winner.acceptedIds }, winnerPoints)
        assertTrue(detour > 0.3)
        // teto abaixo do desvio real
        val capCert = ExactVerifier(free.copy(maxDetourKm = detour - 0.1)).verify(req, survivors, outcome)
        assertFalse(capCert.passed)
        assertTrue(capCert.vetoes.any { it.startsWith("teto-desvio") })
        // piso: custo/km tão alto que o valor marginal não paga o desvio
        val floorCert = ExactVerifier(free.copy(maxDetourKm = 10.0, costPerKmBrl = 40.0 / detour + 1.0)).verify(req, survivors, outcome)
        assertTrue(floorCert.vetoes.any { it.startsWith("piso-km") })
        // controle: teto folgado e custo padrão -> sem veto de desvio
        val okCert = ExactVerifier(free.copy(maxDetourKm = 10.0)).verify(req, survivors, outcome)
        assertTrue(okCert.vetoes.none { it.startsWith("teto-desvio") || it.startsWith("piso-km") })
    }

    @Test
    fun lowValueOfferWithBigDetourNeverMergesUnderCap() {
        // oferta de R$ 0,60 com desvio > 1 km: piso/objetivo cortam, com teto presente.
        val req = request(lateralKm = 1.2, payout = 0.60)
        val v = ExactCertifiedJudge(noGuard.copy(maxDetourKm = 2.0)).judge(req)
        assertEquals(ExactVerdictKind.NO_MERGE, v.kind)
    }
}
