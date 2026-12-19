package com.example.merge

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class E1RouteLiveTest {
    private val advisor = MergeAdvisor()
    private val here = GeoPoint(-23.5600, -46.6500)
    private val dropPoint = GeoPoint(-23.5800, -46.6700)
    private val resolver = AddressResolver { if (it.contains("Augusta", true)) dropPoint else null }
    private val compatible = AdvisorOffer("novo", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650))
    private val navScreen = listOf("Entregar em", "Rua Augusta 1500")

    @Before fun clean() { ActiveRouteHolder.clock = { System.currentTimeMillis() }; ActiveRouteHolder.clear("teste") }

    @Test fun holderFilledWithRealDestinationMakesMesclarReachable() {
        val out = RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        assertEquals(RouteWriteOutcome.Published(1), out)
        val route = ActiveRouteHolder.current
        assertNotNull(route)
        assertTrue(route!!.stops.all { it.source == StopSource.SCREEN_POST_ACCEPT })
        assertEquals(AdvisorVerdict.MESCLAR, advisor.advise(compatible, route).verdict)
    }

    @Test fun manualEntryFillsSameHolderWithManualSourceAndMesclarReachable() {
        val r = ManualRouteEntry.confirmDestination("Rua Augusta 1500", here, 0.0, resolver)
        assertEquals(ManualRouteEntry.Result.Ok, r)
        val route = ActiveRouteHolder.current!!
        assertTrue(route.stops.all { it.source == StopSource.MANUAL })
        assertEquals(AdvisorVerdict.MESCLAR, advisor.advise(compatible, route).verdict)
    }

    @Test fun manualEntryRefusedWhileMovingOrWithoutGps() {
        assertTrue(ManualRouteEntry.confirmDestination("Rua Augusta 1500", here, 30.0, resolver) is ManualRouteEntry.Result.Refused)
        assertTrue(ManualRouteEntry.confirmDestination("Rua Augusta 1500", null, 0.0, resolver) is ManualRouteEntry.Result.Refused)
        assertNull(ActiveRouteHolder.current)
    }

    @Test fun emptyHolderNeverProducesMesclar() {
        assertNull(ActiveRouteHolder.current)
        assertNotEquals(AdvisorVerdict.MESCLAR, advisor.advise(compatible, ActiveRouteHolder.current).verdict)
    }

    @Test fun clearedHolderNeverProducesMesclar() {
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        assertNotNull(ActiveRouteHolder.current)
        RouteLiveWriter.onScreen(NavScreenParser.parse(listOf("Entrega concluída")), here, resolver)
        assertNull(ActiveRouteHolder.current)
        assertNotEquals(AdvisorVerdict.MESCLAR, advisor.advise(compatible, ActiveRouteHolder.current).verdict)
    }

    @Test fun doubtClearsInsteadOfKeepingOldRoute() {
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        assertNotNull(ActiveRouteHolder.current)
        // sem GPS real
        assertTrue(RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), null, resolver) is RouteWriteOutcome.Cleared)
        assertNull(ActiveRouteHolder.current)
        // endereço não resolvido
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        RouteLiveWriter.onScreen(NavScreenParser.parse(listOf("Entregar em", "Rua Desconhecida 9")), here, resolver)
        assertNull(ActiveRouteHolder.current)
        // resolvido longe demais
        val far = AddressResolver { GeoPoint(-22.9, -43.2) }
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, far)
        assertNull(ActiveRouteHolder.current)
    }

    @Test fun staleRouteExpires() {
        var t = 1_000_000L
        ActiveRouteHolder.clock = { t }
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        assertNotNull(ActiveRouteHolder.current)
        t += ActiveRouteHolder.MAX_AGE_MS + 1
        assertNull(ActiveRouteHolder.current)
    }

    @Test fun offerScreenNeverChangesHolder() {
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        val out = RouteLiveWriter.onScreen(NavScreenParser.parse(listOf("R$ 9,00", "Rua Augusta 1500", "Aceitar")), here, resolver)
        assertEquals(RouteWriteOutcome.NoChange, out)
        assertNotNull(ActiveRouteHolder.current)
    }

    @Test fun offerWithoutRealCoordinatesNeverMesclarEvenWithRoute() {
        RouteLiveWriter.onScreen(NavScreenParser.parse(navScreen), here, resolver)
        val route = ActiveRouteHolder.current
        assertNotNull(route)
        for (o in listOf(
            AdvisorOffer("a", 30.0, 1.0),
            AdvisorOffer("a", 30.0, 1.0, pickup = GeoPoint(-23.5650, -46.6550)),
            AdvisorOffer("a", 30.0, 1.0, dropoff = GeoPoint(-23.5750, -46.6650))
        )) {
            val r = advisor.advise(o, route)
            assertNotEquals(AdvisorVerdict.MESCLAR, r.verdict)
            assertFalse(r.usedRoute)
        }
    }

    @Test fun unknownDistanceNeverBecomesFixedNumber() {
        val r = advisor.advise(AdvisorOffer("a", 30.0, null), null)
        assertEquals(AdvisorVerdict.RECUSAR, r.verdict)
        assertFalse(r.usedRoute)
        assertEquals(0.0, r.netGainBrl, 0.0)
        // Com 1,0 km o mesmo valor seria ACEITAR: provamos que null NÃO é tratado como 1,0.
        assertEquals(AdvisorVerdict.ACEITAR, advisor.advise(AdvisorOffer("a", 30.0, 1.0), null).verdict)
    }

    // ---- provas por busca no código-fonte ----
    private fun mainDir(): File {
        val cands = listOf(File("app/src/main/java/com/example"), File("/root/Hermes-claude/app/src/main/java/com/example"),
            File("src/main/java/com/example"))
        return cands.first { it.isDirectory }
    }

    @Test fun noSaoPauloSyntheticPointInDecisionPath() {
        val dir = mainDir()
        val files = listOf("JarvisAccessibilityService.kt", "AppNotificationListenerService.kt", "RouteLiveBridge.kt")
            .map { File(dir, it) } + File(dir, "merge").listFiles { f -> f.name.endsWith(".kt") }!!.toList()
        for (f in files) {
            assertTrue("falta ${f.path}", f.isFile)
            val t = f.readText()
            assertFalse("${f.name} ainda tem latitude sintética", t.contains("23.561684"))
            assertFalse("${f.name} ainda tem longitude sintética", t.contains("46.655981"))
        }
    }

    @Test fun noAssumedOneKmInNotificationPath() {
        val t = File(mainDir(), "AppNotificationListenerService.kt").readText()
        assertFalse(Regex("""distanceKm\s*(:\s*Double\??\s*)?=\s*1\.0""").containsMatchIn(t))
        assertFalse(t.contains("?: 1.0"))
        assertFalse(t.contains("?: \"1.0\""))
        assertTrue(t.contains("var distanceKm: Double? = null"))
    }

    @Test fun accessibilityStaysReadOnly() {
        val dir = mainDir()
        val svc = File(dir, "JarvisAccessibilityService.kt").readText()
        assertFalse(svc.contains("performAction("))
        assertFalse(svc.contains(".dispatchGesture("))
        assertTrue(svc.contains("RouteLiveBridge.onScreenTexts"))
        assertTrue(File(dir, "../../../res/xml/accessibility_service_config.xml").readText().contains("canPerformGestures=\"false\""))
    }
}
