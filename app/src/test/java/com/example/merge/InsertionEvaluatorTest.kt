package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class InsertionEvaluatorTest {
    private val origin = GeoPoint(-23.5600, -46.6600)
    private fun east(km: Double) = GeoPoint(origin.lat, origin.lng + km / 102.0)

    // rota existente: coleta 1 km, entrega 4 km (tudo na mesma linha leste)
    private val route = LiveRoute(origin, listOf(
        Stop("e", StopType.PICKUP, east(1.0)),
        Stop("e", StopType.DROPOFF, east(4.0), promisedByMinute = 40.0)))
    private val ev = InsertionEvaluator()

    @Test fun onTheWayOfferIsAccepted() {
        val r = ev.evaluate(route, CandidateOffer("n", east(1.5), east(3.5), payoutBrl = 9.0,
            readyInMinutes = 1.0, promisedByMinute = 45.0))
        assertEquals(InsertionVerdict.ACCEPT, r.verdict)
        assertTrue("desvio pequeno", r.addedKm < 0.5)
        assertTrue(r.netGainBrl > 8.0)
    }
    @Test fun farOffOfferWithLowPayIsRejectedAsNegative() {
        val r = ev.evaluate(route, CandidateOffer("n", GeoPoint(origin.lat + 0.1, origin.lng), GeoPoint(origin.lat + 0.2, origin.lng),
            payoutBrl = 5.0))
        assertEquals(InsertionVerdict.REJECT, r.verdict)
        assertTrue(r.netGainBrl < 0)
    }
    @Test fun delayingExistingOrderBeyondLimitRejects() {
        val tight = InsertionEvaluator(policy = InsertionPolicy(maxDelayExistingMin = 1.0))
        // coleta 2 km ao norte força desvio antes da entrega existente
        val r = tight.evaluate(route, CandidateOffer("n", GeoPoint(origin.lat + 0.02, origin.lng + 0.01),
            GeoPoint(origin.lat + 0.02, origin.lng + 0.02), payoutBrl = 30.0))
        assertEquals(InsertionVerdict.REJECT, r.verdict)
        assertTrue(r.maxExistingDelayMin > 1.0 || r.violatesPromise)
    }
    @Test fun newPromiseViolationRejects() {
        val r = ev.evaluate(route, CandidateOffer("n", east(2.0), east(3.0), payoutBrl = 20.0, promisedByMinute = 0.5))
        assertTrue(r.violatesPromise); assertEquals(InsertionVerdict.REJECT, r.verdict)
    }
    @Test fun alreadyLateStopDoesNotBlockByItself() {
        val late = LiveRoute(origin, listOf(
            Stop("e", StopType.PICKUP, east(1.0)),
            Stop("e", StopType.DROPOFF, east(4.0), promisedByMinute = 1.0))) // já atrasada na base
        val r = ev.evaluate(late, CandidateOffer("n", east(1.5), east(3.5), payoutBrl = 9.0))
        assertTrue(!r.violatesPromise)
    }
    @Test fun insertionRespectsPrecedence() {
        val r = ev.evaluate(route, CandidateOffer("n", east(2.0), east(3.0), payoutBrl = 9.0))
        assertTrue(r.pickupIndex < r.dropoffIndex)
    }
    @Test fun emptyRouteInsertsAtStart() {
        val r = ev.evaluate(LiveRoute(origin), CandidateOffer("n", east(1.0), east(3.0), payoutBrl = 12.0))
        assertEquals(0, r.pickupIndex); assertEquals(1, r.dropoffIndex)
        assertTrue(r.addedKm > 2.0)
    }
    @Test fun missingDataLowersConfidenceAndNeverReaches100WithoutPrep() {
        val partial = ev.evaluate(route, CandidateOffer("n", east(1.5), east(3.5), payoutBrl = 9.0))
        assertTrue(partial.confidence < 1.0)
        val full = ev.evaluate(
            LiveRoute(origin, listOf(Stop("e", StopType.PICKUP, east(1.0)), Stop("e", StopType.DROPOFF, east(4.0), promisedByMinute = 40.0))),
            CandidateOffer("n", east(1.5), east(3.5), 9.0, readyInMinutes = 1.0, promisedByMinute = 45.0))
        assertEquals(1.0, full.confidence, 1e-9)
    }
    @Test fun marginalWhenNetPositiveButBelowThreshold() {
        val r = ev.evaluate(LiveRoute(origin), CandidateOffer("n", east(1.0), east(3.0), payoutBrl = 2.0))
        assertTrue(r.netGainBrl > 0.0 && r.netGainBrl < 2.0)
        assertEquals(InsertionVerdict.MARGINAL, r.verdict)
    }
    @Test fun duplicateOrderIdRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ev.evaluate(route, CandidateOffer("e", east(1.0), east(2.0), 5.0))
        }
    }
    @Test fun perKmIsNullWhenNoExtraDistance() {
        // oferta sobreposta exatamente à rota: sem km adicionais relevantes
        val r = ev.evaluate(route, CandidateOffer("n", east(1.0), east(4.0), payoutBrl = 6.0))
        assertNotNull(r)
        if (r.addedKm <= 0.05) assertNull(r.netPerAddedKm)
    }
    @Test fun customCostModelChangesNet() {
        val cheap = InsertionEvaluator(cost = CostModel(maintenancePerKm = 0.0, depreciationPerKm = 0.0))
        val pricey = InsertionEvaluator(cost = CostModel(maintenancePerKm = 1.0))
        val o = CandidateOffer("n", east(1.5), east(3.5), payoutBrl = 9.0)
        assertTrue(cheap.evaluate(route, o).netGainBrl > pricey.evaluate(route, o).netGainBrl)
    }
}
