package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TESTE do Estágio C (Spec 1 §3.2): o verificador independente cala vereditos —
 * "A sozinho vale", latência fora do orçamento e certificado divergente.
 */
class ExactVerifierTest {

    private val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0)
    private val judge = ExactCertifiedJudge(params)
    private val origin = GeoPoint(-25.4284, -49.2733)

    private fun routeOneOrder(): List<ExactRouteStop> = listOf(
        ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, 15.0),
        ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 50.0, null, 15.0)
    )

    @Test fun latencyOverBudgetSilencesVerdict() {
        val c = ExactCandidate(
            orderId = "c1", app = "UBER", payout = Traced.read(20.0),
            pickupPoint = Traced.read(GeoPoint(-25.4290, -49.2740)),
            dropoffPoint = Traced.read(GeoPoint(-25.4340, -49.2795)),
            readyIn = Traced.read(0.0), isAnchor = true
        )
        val okReq = ExactRequest(origin, routeOneOrder(), listOf(c), endToEndLatencyMs = 500L)
        assertEquals(ExactVerdictKind.MERGE, judge.judge(okReq).kind)
        // Uber: orçamento de 15 s. 20 s de latência → o veredito expira em silêncio.
        val slowReq = okReq.copy(endToEndLatencyMs = 20_000L)
        val v = judge.judge(slowReq)
        assertEquals(ExactVerdictKind.NO_DATA, v.kind)
        assertTrue(v.certificate.vetoes.any { it.startsWith("latencia") })
    }

    @Test fun anchorAloneMustBeWorthIt() {
        // Rota vazia: âncora A fraca sozinha (valor baixo, desvio real); B rica
        // colada em A. Juntas vencem; A sozinha, não → o verificador veta.
        val a = ExactCandidate(
            orderId = "A", app = "IFOOD", payout = Traced.read(0.8),
            pickupPoint = Traced.read(GeoPoint(-25.4180, -49.2620)),
            dropoffPoint = Traced.read(GeoPoint(-25.4160, -49.2600)),
            readyIn = Traced.read(0.0), isAnchor = true, readAtMs = 1L
        )
        val b = ExactCandidate(
            orderId = "B", app = "99", payout = Traced.read(30.0),
            pickupPoint = Traced.read(GeoPoint(-25.4175, -49.2615)),
            dropoffPoint = Traced.read(GeoPoint(-25.4155, -49.2595)),
            readyIn = Traced.read(0.0), isAnchor = false, readAtMs = 2L
        )
        val v = judge.judge(ExactRequest(origin, emptyList(), listOf(a, b)))
        assertEquals(ExactVerdictKind.NO_DATA, v.kind)
        assertTrue("vetos: ${v.certificate.vetoes}",
            v.certificate.vetoes.any { it.startsWith("a-sozinho-nao-vale") })
    }

    @Test fun divergentCertificateIsVetoed() {
        // Outcome fabricado: objetivo mentiroso para uma sequência real.
        val c = ExactCandidate(
            orderId = "c1", app = "IFOOD", payout = Traced.read(20.0),
            pickupPoint = Traced.read(GeoPoint(-25.4290, -49.2740)),
            dropoffPoint = Traced.read(GeoPoint(-25.4340, -49.2795)),
            readyIn = Traced.read(0.0), isAnchor = true
        )
        val req = ExactRequest(origin, routeOneOrder(), listOf(c))
        val real = ExactEnumerator(params).evaluate(req, listOf(c))
        val lying = real.copy(
            winner = real.winner.copy(objectiveBrl = real.winner.objectiveBrl + 50.0)
        )
        val cert = ExactVerifier(params).verify(req, listOf(c), lying)
        assertFalse(cert.passed)
        assertTrue(cert.vetoes.any { it.startsWith("certificado") })
    }

    @Test fun honestMergeCarriesValidCertificate() {
        val c = ExactCandidate(
            orderId = "c1", app = "IFOOD", payout = Traced.read(20.0),
            pickupPoint = Traced.read(GeoPoint(-25.4290, -49.2740)),
            dropoffPoint = Traced.read(GeoPoint(-25.4340, -49.2795)),
            readyIn = Traced.read(0.0), isAnchor = true
        )
        val v = judge.judge(ExactRequest(origin, routeOneOrder(), listOf(c)))
        assertEquals(ExactVerdictKind.MERGE, v.kind)
        assertTrue(v.certificate.passed)
        assertEquals(v.objectiveBrl, v.certificate.recomputedObjectiveBrl!!, 1e-6)
    }
}
