package com.example.merge

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

class E35ShadowTest {
    /** Executor síncrono só para tornar o teste determinístico. */
    private class Inline : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() {}
        override fun shutdownNow(): MutableList<Runnable> = mutableListOf()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private val here = GeoPoint(-23.5600, -46.6500)
    private val plain = MergeAdvisor()
    private val engine = IntervalEngine()

    private fun shadow(on: Boolean = true, eval: (LiveRoute, IntervalOffer) -> IntervalResult = engine::evaluate,
                       log: ShadowLog = ShadowLog(), budget: Long = 50, now: () -> Long = System::nanoTime) =
        ShadowedAdvisor(plain, eval, { on }, log, budget, Inline(), now)

    private val routeA = LiveRoute(here, listOf(
        Stop("x", StopType.PICKUP, GeoPoint(-23.5610, -46.6510), source = StopSource.MANUAL, confidence = 0.9),
        Stop("x", StopType.DROPOFF, GeoPoint(-23.5800, -46.6700), promisedByMinute = 60.0, source = StopSource.MANUAL, confidence = 0.9)))

    /** Mesmos cenários da suite MergeAdvisorTest + variações de valor/km/geometria. */
    private fun scenarios(): List<Pair<AdvisorOffer, LiveRoute?>> {
        val l = mutableListOf<Pair<AdvisorOffer, LiveRoute?>>()
        l += AdvisorOffer("a", 12.0, 3.0) to null
        l += AdvisorOffer("a", 6.0, 9.0) to null
        l += AdvisorOffer("a", 0.0, 3.0) to null
        l += AdvisorOffer("a", 10.0, 0.0) to null
        l += AdvisorOffer("a", 10.0, null) to null
        l += AdvisorOffer("a", 30.0, 2.0) to routeA
        l += AdvisorOffer("a", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650)) to routeA
        l += AdvisorOffer("x", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650)) to routeA
        for (pay in listOf(3.0, 6.0, 9.0, 15.0, 40.0)) for (km in listOf(0.5, 2.0, 8.0, null)) {
            l += AdvisorOffer("n", pay, km) to null
            l += AdvisorOffer("n", pay, km) to routeA
            l += AdvisorOffer("n", pay, km, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650), 3.0, 80.0) to routeA
            l += AdvisorOffer("n", pay, km, GeoPoint(-23.40, -46.30), GeoPoint(-23.20, -46.10), 3.0, 80.0) to routeA
        }
        return l
    }

    // a) veredito exibido idêntico ao caminho atual em todos os cenários, com sombra ligada
    @Test fun displayedVerdictUnchangedWithShadowOn() {
        val s = shadow(true)
        val all = scenarios()
        for ((o, r) in all) assertEquals(plain.advise(o, r), s.advise(o, r))   // verdict, reason (texto/voz), valores, usedRoute
        println("E35 cenarios comparados: ${all.size}")
    }

    // b) comparação registrada a cada decisão; registro sem dado pessoal/endereço/coordenada
    @Test fun recordedEveryDecisionWithoutSensitiveData() {
        val log = ShadowLog(capacity = 1000)
        val s = shadow(true, log = log)
        val all = scenarios()
        for ((o, r) in all) s.advise(o, r)
        assertEquals(all.size, log.counters().total)
        assertEquals(all.size, log.snapshot().size)
        val c = log.counters()
        assertEquals(c.total, c.compared + c.errors + c.overBudget + c.noGeometry)
        assertTrue("alguma comparação real", c.compared > 0)
        // Procura dado sensível em toda a representação textual do registro.
        val dump = log.snapshot().joinToString("\n") { it.toString() }
        val forbidden = listOf("-23.", "-46.", "lat", "lng", "GeoPoint", "orderId", "endere", "rua ", "avenida", "R$")
        for (f in forbidden) assertFalse("registro contém '$f'", dump.contains(f, ignoreCase = true))
        assertFalse(Regex("-?\\d+\\.\\d{3,}").containsMatchIn(dump)) // nenhum número com 3+ casas decimais
        // Só campos permitidos existem no tipo. Ignora campos estáticos: o compilador do Compose injeta
        // `static final int $stable` (metadado de estabilidade) que não é dado do registro.
        assertEquals(setOf("oldVerdict", "newZone", "status", "reason", "agrees"),
            ShadowRecord::class.java.declaredFields
                .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .map { it.name }.toSet())
    }

    // b2) VALORES gravados em cada decisão (não só o conjunto de campos): fecha o buraco achado na mutação A
    @Test fun recordedValuesMatchExpectedPerScenario() {
        val log = ShadowLog(capacity = 1000)
        val s = shadow(true, log = log)
        val all = scenarios()
        for ((o, r) in all) s.advise(o, r)
        val recs = log.snapshot()
        assertEquals(all.size, recs.size)
        var compared = 0
        val zonesSeen = mutableSetOf<Zone?>()
        all.forEachIndexed { i, (o, r) ->
            val rec = recs[i]
            val real = plain.advise(o, r)
            assertEquals("oldVerdict #$i", real.verdict, rec.oldVerdict)
            if (r == null || r.stops.isEmpty() || o.pickup == null || o.dropoff == null) {
                assertEquals("newZone #$i", Zone.SILENT, rec.newZone)
                assertEquals("status #$i", ShadowStatus.NO_ROUTE_OR_GEOMETRY, rec.status)
                assertEquals("reason #$i", "sem_rota_ou_geometria", rec.reason)
                assertNull("agrees #$i", rec.agrees)
            } else {
                compared++
                val io = IntervalOffer(o.orderId, o.pickup, o.dropoff, o.payoutBrl,
                    GeoQuality.ADDRESS, GeoQuality.ADDRESS, o.readyInMinutes, o.promisedByMinute)
                val exp = engine.evaluate(r, io)
                assertEquals("newZone #$i", exp.zone, rec.newZone)
                assertEquals("status #$i", ShadowStatus.COMPARED, rec.status)
                assertEquals("reason #$i", exp.reasons.firstOrNull() ?: "sem_motivo", rec.reason)
                assertEquals("agrees #$i", (real.verdict == AdvisorVerdict.MESCLAR) == (exp.zone == Zone.GREEN), rec.agrees)
                zonesSeen += rec.newZone
            }
        }
        assertTrue("cenário deve ter comparações reais", compared > 0)
        assertTrue("cenário deve cobrir mais de uma zona (senão valor fixo passaria)", zonesSeen.size > 1)
        // contadores por zona batem com os registros
        val c = log.counters()
        assertEquals(recs.count { it.newZone == Zone.RED }, c.red)
        assertEquals(recs.count { it.newZone == Zone.GREEN }, c.green)
    }

    // c) chave desligada: zero registro, comportamento idêntico, nenhum efeito
    @Test fun switchOffNoRecordAndIdentical() {
        val log = ShadowLog()
        var evalCalls = 0
        val s = shadow(false, eval = { r, o -> evalCalls++; engine.evaluate(r, o) }, log = log)
        for ((o, r) in scenarios()) assertEquals(plain.advise(o, r), s.advise(o, r))
        assertEquals(0, log.counters().total)
        assertTrue(log.snapshot().isEmpty())
        assertEquals(0, evalCalls)
    }

    @Test fun switchKeyIsOwnAndFailsClosed() {
        fun store(v: Boolean?) = object : FlagStore { override fun get(key: String) = if (key == ShadowSwitch.KILL_KEY) v else null }
        assertTrue(ShadowSwitch.isEnabled(store(null)))
        assertFalse(ShadowSwitch.isEnabled(store(true)))
        assertNotEquals(ShadowSwitch.KILL_KEY, ScreenReadSwitch.killKey("Rappi"))
        // matar a leitura da E2 não mexe na sombra e vice-versa
        val e2Killed = object : FlagStore { override fun get(key: String) = if (key == ScreenReadSwitch.killKey("Rappi")) true else null }
        assertTrue(ShadowSwitch.isEnabled(e2Killed))
    }

    // d) erro / atraso no motor novo não altera o exibido
    @Test fun engineErrorDoesNotChangeDisplayed() {
        val log = ShadowLog()
        val s = shadow(true, eval = { _, _ -> throw IllegalStateException("boom") }, log = log)
        for ((o, r) in scenarios()) assertEquals(plain.advise(o, r), s.advise(o, r))
        val c = log.counters()
        assertTrue(c.errors > 0)
        assertEquals(0, c.compared)
        assertTrue(log.snapshot().filter { it.status == ShadowStatus.ENGINE_ERROR }.all { it.newZone == null && it.agrees == null })
    }

    @Test fun errorEvenOfTypeErrorIsSwallowed() {
        val s = shadow(true, eval = { _, _ -> throw StackOverflowError() })
        val (o, r) = AdvisorOffer("n", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650)) to routeA
        assertEquals(plain.advise(o, r), s.advise(o, r))
    }

    @Test fun overBudgetIsSilentAndDoesNotChangeDisplayed() {
        var t = 0L
        val log = ShadowLog()
        val s = shadow(true, eval = { r, o -> t += 500_000_000L; engine.evaluate(r, o) }, log = log, budget = 50, now = { t })
        val o = AdvisorOffer("n", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650))
        assertEquals(plain.advise(o, routeA), s.advise(o, routeA))
        assertEquals(1, log.counters().overBudget)
        assertEquals(0, log.counters().compared)
    }

    @Test fun throwingSwitchOrExecutorDoesNotAffectDisplayed() {
        val s = ShadowedAdvisor(plain, engine::evaluate, { throw RuntimeException("x") }, ShadowLog(), 50, Inline())
        val o = AdvisorOffer("a", 12.0, 3.0)
        assertEquals(plain.advise(o, null), s.advise(o, null))
    }

    @Test fun displayedIsReturnedWithoutWaitingForShadow() {
        // executor que nunca roda a tarefa: o veredito real ainda sai, nada registrado
        val never = object : AbstractExecutorService() {
            override fun execute(command: Runnable) {}
            override fun shutdown() {}
            override fun shutdownNow(): MutableList<Runnable> = mutableListOf()
            override fun isShutdown() = false
            override fun isTerminated() = false
            override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
        }
        val log = ShadowLog()
        val s = ShadowedAdvisor(plain, engine::evaluate, { true }, log, 50, never)
        val o = AdvisorOffer("a", 12.0, 3.0)
        assertEquals(plain.advise(o, null), s.advise(o, null))
        assertEquals(0, log.counters().total)
    }

    @Test fun logRingIsBoundedButCountersKeepCounting() {
        val log = ShadowLog(capacity = 5)
        val s = shadow(true, log = log)
        repeat(20) { s.advise(AdvisorOffer("a", 12.0, 3.0), null) }
        assertEquals(5, log.snapshot().size)
        assertEquals(20, log.counters().total)
    }
}
