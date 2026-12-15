package com.example.merge

import org.junit.Assert.*
import org.junit.Test

class MergeAdvisorTest {
    private val advisor = MergeAdvisor()
    private val here = GeoPoint(-23.5600, -46.6500)

    @Test fun standaloneGoodOfferIsAceitar() {
        val r = advisor.advise(AdvisorOffer("a", 12.0, 3.0), null)
        assertEquals(AdvisorVerdict.ACEITAR, r.verdict); assertFalse(r.usedRoute)
    }

    @Test fun standaloneBadOfferIsRecusar() {
        val r = advisor.advise(AdvisorOffer("a", 6.0, 9.0), null)
        assertEquals(AdvisorVerdict.RECUSAR, r.verdict)
        assertTrue(r.reason.contains("estimad", ignoreCase = true))
    }

    @Test fun invalidDataIsRecusar() {
        assertEquals(AdvisorVerdict.RECUSAR, advisor.advise(AdvisorOffer("a", 0.0, 3.0), null).verdict)
        assertEquals(AdvisorVerdict.RECUSAR, advisor.advise(AdvisorOffer("a", 10.0, 0.0), null).verdict)
    }

    @Test fun neverMesclarWithoutRouteOrGeometry() {
        val route = LiveRoute(here, listOf(
            Stop("x", StopType.PICKUP, GeoPoint(-23.5610, -46.6510)),
            Stop("x", StopType.DROPOFF, GeoPoint(-23.5700, -46.6600))))
        assertNotEquals(AdvisorVerdict.MESCLAR, advisor.advise(AdvisorOffer("a", 30.0, 2.0), route).verdict)
        assertNotEquals(AdvisorVerdict.MESCLAR, advisor.advise(AdvisorOffer("a", 30.0, 2.0), null).verdict)
    }

    @Test fun onTheWayOfferIsMesclar() {
        val route = LiveRoute(here, listOf(
            Stop("x", StopType.PICKUP, GeoPoint(-23.5610, -46.6510)),
            Stop("x", StopType.DROPOFF, GeoPoint(-23.5800, -46.6700))))
        val o = AdvisorOffer("a", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650))
        val r = advisor.advise(o, route)
        assertEquals(AdvisorVerdict.MESCLAR, r.verdict); assertTrue(r.usedRoute)
    }

    @Test fun farOfferOnRouteIsRecusar() {
        val route = LiveRoute(here, listOf(
            Stop("x", StopType.PICKUP, GeoPoint(-23.5610, -46.6510)),
            Stop("x", StopType.DROPOFF, GeoPoint(-23.5800, -46.6700))))
        val o = AdvisorOffer("a", 6.0, 1.0, GeoPoint(-23.7000, -46.8000), GeoPoint(-23.4000, -46.4000))
        assertEquals(AdvisorVerdict.RECUSAR, advisor.advise(o, route).verdict)
    }

    @Test fun voiceTextStartsWithVerdictAndIsShort() {
        val r = advisor.advise(AdvisorOffer("a", 12.0, 3.0), null)
        assertTrue(r.voiceText.startsWith("Aceitar."))
        assertFalse(r.voiceText.contains("garant", ignoreCase = true))
    }
}
