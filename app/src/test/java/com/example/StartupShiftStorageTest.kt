package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupShiftStorageTest {

    @Test
    fun formatOnlineDurationHandlesMinutesAndHours() {
        assertEquals("0m", StartupShiftStorage.formatOnlineDuration(0L))
        assertEquals("59m", StartupShiftStorage.formatOnlineDuration(59 * 60L + 40L))
        assertEquals("1h 0m", StartupShiftStorage.formatOnlineDuration(3600L))
        assertEquals("2h 15m", StartupShiftStorage.formatOnlineDuration(2 * 3600L + 15 * 60L))
    }

    @Test
    fun averageRatePerKmAvoidsDivisionByZero() {
        val emptyShift = StartupShiftData()
        assertEquals(0.0, emptyShift.averageRatePerKm, 0.001)

        val activeShift = StartupShiftData(earningsBrl = 150.0, tripsCount = 6, distanceKm = 25.0)
        assertEquals(6.0, activeShift.averageRatePerKm, 0.001)
    }

    @Test
    fun cockpitPermissionStatusCountsMissingCorrectly() {
        val missingTwo = CockpitPermissionStatus(
            hasLocation = true,
            hasPostNotifications = true,
            hasNotificationListener = false,
            hasAccessibility = false,
            hasOverlay = true
        )
        assertEquals(2, missingTwo.missingCount)
        assertFalse(missingTwo.allCriticalReady)

        val ready = CockpitPermissionStatus(
            hasLocation = true,
            hasPostNotifications = true,
            hasNotificationListener = true,
            hasAccessibility = true,
            hasOverlay = true
        )
        assertEquals(0, ready.missingCount)
        assertTrue(ready.allCriticalReady)
    }
}
