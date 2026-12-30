package com.example.merge

import org.junit.Assert.*
import org.junit.Test

class E5RouteAndBillingTest {
    private val c1 = GeoPoint(-23.56, -46.65); private val c2 = GeoPoint(-23.561, -46.654)
    private val d1 = GeoPoint(-23.57, -46.67); private val d2 = GeoPoint(-23.565, -46.66)

    @Test fun fifoSequence() {
        val p = MergedRoutePlan.sequence(c1, "A", c2, "B", d1, d2, false)!!
        assertEquals(listOf("Coleta: A", "Coleta: B", "Entrega: A", "Entrega: B"), p.stops.map { it.label })
    }

    @Test fun lifoSequence() {
        val p = MergedRoutePlan.sequence(c1, "A", c2, "B", d1, d2, true)!!
        assertEquals(listOf("Coleta: A", "Coleta: B", "Entrega: B", "Entrega: A"), p.stops.map { it.label })
    }

    @Test fun urlHasDestinationLastStopAndOrderedWaypoints() {
        val u = MergedRoutePlan.sequence(c1, "A", c2, "B", d1, d2, false)!!.mapsUrl()
        assertTrue(u.contains("destination=-23.565%2C-46.66"))
        val way = u.substringAfter("waypoints=").split("|")
        assertEquals(3, way.size)
        assertEquals("-23.56%2C-46.65", way[0])
        assertEquals("-23.57%2C-46.67", way[2])
        assertFalse(u.contains("origin="))
    }

    @Test fun invalidCoordsGiveNull() {
        assertNull(MergedRoutePlan.sequence(c1, "A", null, "B", d1, d2, false))
        assertNull(MergedRoutePlan.sequence(c1, "A", GeoPoint(Double.NaN, 1.0), "B", d1, d2, false))
        assertNull(MergedRoutePlan.sequence(c1, "A", GeoPoint(0.0, 0.0), "B", d1, d2, false))
        assertNull(MergedRoutePlan.sequence(c1, "A", GeoPoint(95.0, 1.0), "B", d1, d2, false))
    }

    private fun client(code: Int, body: String, log: MutableList<String> = mutableListOf()) =
        FirstMergeBillingClient { m, path, b -> log += "$m $path ${b ?: ""}"; code to body }

    @Test fun statusKnown() {
        val r = client(200, """{"firstMergeAccepted":true,"acceptedAt":"2026-12-22T10:00:00Z","trialExpiresAt":null,"chargeDue":true}""").status("d", "u")
        val s = (r as FirstMergeResult.Known).state
        assertTrue(s.firstMergeAccepted); assertTrue(s.chargeDue)
        assertEquals("2026-12-22T10:00:00Z", s.acceptedAt); assertNull(s.trialExpiresAt)
    }

    @Test fun statusCarregaContagemDeUsoDoServidor() {
        // Build 3.2.21: o estado da 1a mesclagem carrega usageDays* do servidor.
        val r = client(200, """{"firstMergeAccepted":false,"acceptedAt":null,"trialExpiresAt":"2027-01-05T00:00:00Z","chargeDue":false,"usageDaysUsed":3,"usageDaysLimit":7,"usageRule":"usage7"}""").status("d", "u")
        val s = (r as FirstMergeResult.Known).state
        assertEquals(3, s.usageDaysUsed); assertEquals(7, s.usageDaysLimit); assertEquals("usage7", s.usageRule)
    }

    @Test fun statusSemCamposDeUsoSegueNull() {
        val r = client(200, """{"firstMergeAccepted":false,"chargeDue":false}""").status("d", "u")
        val s = (r as FirstMergeResult.Known).state
        assertNull(s.usageDaysUsed); assertNull(s.usageDaysLimit); assertNull(s.usageRule)
    }

    @Test fun missingEndpointIsUnknownNotAcceptedNotChargeDue() {
        assertTrue(client(404, "{}").status("d", "u") is FirstMergeResult.Unknown)
        assertTrue(client(500, "").registerAccepted("d", "u", "c") is FirstMergeResult.Unknown)
    }

    @Test fun invalidBodyAndTransportErrorAreUnknown() {
        assertTrue(client(200, "<html>").status("d", "u") is FirstMergeResult.Unknown)
        assertTrue(client(200, """{"ok":true}""").status("d", "u") is FirstMergeResult.Unknown)
        assertTrue(FirstMergeBillingClient { _, _, _ -> throw java.io.IOException("x") }.status("d", "u") is FirstMergeResult.Unknown)
    }

    @Test fun registerPostsContractBody() {
        val log = mutableListOf<String>()
        client(200, """{"firstMergeAccepted":true,"chargeDue":true}""", log).registerAccepted("dev", "uid", "combo1")
        assertTrue(log[0].startsWith("POST /api/v1/billing/first-merge/accept"))
        assertTrue(log[0].contains("\"comboId\":\"combo1\""))
    }
}
