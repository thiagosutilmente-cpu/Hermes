package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class LiveRouteTest {
    private val origin = GeoPoint(-23.5600, -46.6600)
    private fun east(km: Double) = GeoPoint(origin.lat, origin.lng + km / 102.0) // ~102 km por grau a -23.5°

    @Test fun haversineOneDegreeLatIsAbout111km() {
        assertEquals(111.19, GeoPoint(0.0, 0.0).distanceKmTo(GeoPoint(1.0, 0.0)), 0.1)
    }
    @Test fun emptyRouteIsZero() {
        val e = LiveRoute(origin).estimate()
        assertEquals(0.0, e.totalKm, 1e-9); assertEquals(0.0, e.totalMinutes, 1e-9)
    }
    @Test fun estimateAppliesRoadFactorAndDwell() {
        val tm = TravelModel(avgSpeedKmh = 30.0, roadFactor = 1.0, dwellMinutesPerStop = 0.0)
        val p = GeoPoint(0.0, 0.0); val d = GeoPoint(0.0, 0.0).let { GeoPoint(0.0, 0.1) }
        val r = LiveRoute(p, listOf(Stop("a", StopType.PICKUP, p), Stop("a", StopType.DROPOFF, d)))
        val e = r.estimate(tm)
        val km = p.distanceKmTo(d)
        assertEquals(km, e.totalKm, 1e-9); assertEquals(km / 30.0 * 60, e.totalMinutes, 1e-9)
    }
    @Test fun waitsForKitchenWhenNotReady() {
        val tm = TravelModel(avgSpeedKmh = 60.0, roadFactor = 1.0, dwellMinutesPerStop = 0.0)
        val r = LiveRoute(origin, listOf(
            Stop("a", StopType.PICKUP, east(0.1), readyInMinutes = 10.0),
            Stop("a", StopType.DROPOFF, east(0.2))))
        assertEquals(10.0, r.estimate(tm).arrivalMinutes[0], 1e-9)
    }
    @Test fun dropoffBeforePickupIsInvalid() {
        assertFalse(LiveRoute.isValidSequence(listOf(
            Stop("a", StopType.DROPOFF, origin), Stop("a", StopType.PICKUP, origin))))
    }
    @Test fun pickupWithoutDropoffIsInvalid() {
        assertFalse(LiveRoute.isValidSequence(listOf(Stop("a", StopType.PICKUP, origin))))
        assertThrows(IllegalArgumentException::class.java) { LiveRoute(origin, listOf(Stop("a", StopType.PICKUP, origin))) }
    }
    @Test fun inTransitDropoffOnlyIsValid() {
        assertTrue(LiveRoute.isValidSequence(listOf(Stop("a", StopType.DROPOFF, origin))))
    }
    @Test fun invalidTravelModelRejected() {
        assertThrows(IllegalArgumentException::class.java) { TravelModel(avgSpeedKmh = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { TravelModel(roadFactor = 0.9) }
    }
}
