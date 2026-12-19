package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class E3IntervalEngineTest {
    private val origin = GeoPoint(-23.5600, -46.6600)
    private fun east(km: Double) = GeoPoint(origin.lat, origin.lng + km / 102.0)
    private fun north(km: Double, e: Double = 0.0) = GeoPoint(origin.lat + km / 111.0, origin.lng + e / 102.0)

    private fun stat(vararg v: Double) = ServiceStat.fromSamples(v.toList())!!
    // Históricos confiáveis (>= 5 amostras)
    private val svc = ServiceTimeModel(
        storeWait = mapOf("S" to stat(1.0, 1.0, 2.0, 2.0, 3.0, 3.0)),
        dropoffByType = mapOf(DestinationType.HOUSE to stat(0.5, 0.5, 1.0, 1.0, 1.5, 2.0)),
        handoff = ServiceStat(0.3, 1.0, 1.5, 20)
    )
    private val engine = IntervalEngine(service = svc, storeOfOrder = mapOf("e" to "S"), destOfOrder = mapOf("e" to DestinationType.HOUSE))
    private val route = LiveRoute(origin, listOf(
        Stop("e", StopType.PICKUP, east(1.0), readyInMinutes = 0.0, source = StopSource.MANUAL, confidence = 0.9),
        Stop("e", StopType.DROPOFF, east(4.0), promisedByMinute = 60.0, source = StopSource.MANUAL, confidence = 0.9)))

    private fun offer(
        id: String = "n", pu: GeoPoint? = east(1.5), dr: GeoPoint? = east(3.5), pay: Double = 12.0,
        puQ: GeoQuality = GeoQuality.ADDRESS, drQ: GeoQuality = GeoQuality.ADDRESS,
        promised: Double? = 90.0, ready: Double? = 3.0
    ) = IntervalOffer(id, pu, dr, pay, puQ, drQ, ready, promised, storeId = "S", destType = DestinationType.HOUSE)

    // ---- cenários ----
    @Test fun compatibleIsGreenAndPassesPessimistic() {
        val r = engine.evaluate(route, offer())
        assertEquals(r.reasons.toString() + r.capReasons, Zone.GREEN, r.zone)
        assertTrue(r.mayAdviseMerge)
        assertTrue(r.pessimistic!!.passes && r.optimistic!!.passes && r.p50!!.passes)
        assertTrue("P50 entre otimista e pessimista", r.optimistic!!.addedKm <= r.p50!!.addedKm && r.p50!!.addedKm <= r.pessimistic!!.addedKm)
        assertTrue(r.pickupIndex < r.dropoffIndex)
    }

    @Test fun incompatibleIsRedBecauseEvenOptimisticFails() {
        val r = engine.evaluate(route, offer(pu = north(12.0), dr = north(20.0), pay = 6.0))
        assertEquals(Zone.RED, r.zone)
        assertFalse(r.optimistic!!.passes)
        assertFalse(r.mayAdviseMerge)
    }

    /** Acha um valor de oferta em que o otimista passa e o pessimista falha (zona amarela real). */
    private fun marginalOffer(): IntervalOffer {
        var pay = 0.5
        while (pay < 60.0) {
            val o = offer(pu = north(2.0, 1.0), dr = north(5.0, 3.0), pay = pay)
            val r = engine.evaluate(route, o)
            if (r.optimistic!!.passes && !r.pessimistic!!.passes) return o
            pay += 0.25
        }
        error("sem faixa marginal")
    }

    @Test fun marginalIsYellowExplicit() {
        val o = marginalOffer()
        val r = engine.evaluate(route, o)
        assertEquals(Zone.YELLOW, r.zone)
        assertFalse("amarela nao diz MESCLAR", r.mayAdviseMerge)
        assertTrue(r.reasons.any { it.contains("otimista") })
    }

    @Test fun yellowNeverBecomesGreen_sweep() {
        var green = 0; var yellow = 0; var red = 0
        var pay = 0.25
        while (pay <= 60.0) {
            for (shape in 0..2) {
                val o = when (shape) {
                    0 -> offer(pay = pay)
                    1 -> offer(pu = north(2.0, 1.0), dr = north(5.0, 3.0), pay = pay)
                    else -> offer(pay = pay, promised = null)
                }
                val r = engine.evaluate(route, o)
                when (r.zone) {
                    Zone.GREEN -> { green++; assertTrue(r.pessimistic!!.passes && r.optimistic!!.passes); assertTrue(r.capReasons.isEmpty()) }
                    Zone.YELLOW -> { yellow++; assertFalse(r.mayAdviseMerge); assertTrue(r.optimistic!!.passes) }
                    Zone.RED -> { red++; assertFalse(r.optimistic!!.passes) }
                    Zone.SILENT -> error("nao deveria ser silencio")
                }
            }
            pay += 0.25
        }
        assertTrue("varredura cobre as 3 zonas: g=$green y=$yellow r=$red", green > 0 && yellow > 0 && red > 0)
        println("E3 sweep: verde=$green amarela=$yellow vermelha=$red")
    }

    @Test fun missingDeadlineKeepsYellowEvenWithHugePay() {
        val r = engine.evaluate(route, offer(pay = 500.0, promised = null))
        assertEquals(Zone.YELLOW, r.zone)
        assertTrue(r.pessimistic!!.passes) // passaria, mas falta fonte => nunca verde
    }

    @Test fun centroidBlocksGreenEvenWithHugePay() {
        for (q in listOf(GeoQuality.CENTROID)) {
            val a = engine.evaluate(route, offer(pay = 500.0, puQ = q))
            val b = engine.evaluate(route, offer(pay = 500.0, drQ = q))
            assertNotEquals(Zone.GREEN, a.zone); assertNotEquals(Zone.GREEN, b.zone)
            assertTrue(a.capReasons.any { it.contains("centroide") }); assertTrue(b.capReasons.any { it.contains("centroide") })
        }
    }

    @Test fun lowConfidenceExistingStopBlocksGreen() {
        val weak = LiveRoute(origin, route.stops.map { it.copy(confidence = 0.3) })
        assertNotEquals(Zone.GREEN, engine.evaluate(weak, offer(pay = 500.0)).zone)
    }

    @Test fun unreliableServiceHistoryBlocksGreen() {
        val noHist = IntervalEngine() // sem histórico: tempos padrão não confiáveis
        val r = noHist.evaluate(route, offer(pay = 500.0))
        assertNotEquals(Zone.GREEN, r.zone)
        assertTrue(r.capReasons.any { it.contains("histórico") })
    }

    // ---- distância desconhecida nunca vira número ----
    @Test fun unknownDistanceStaysUnknown() {
        val r = engine.evaluate(route, offer(pu = null))
        assertEquals(Zone.SILENT, r.zone)
        assertNull(r.optimistic); assertNull(r.p50); assertNull(r.pessimistic)
        assertEquals(0, r.candidatesEvaluated)
        assertEquals(Zone.SILENT, engine.evaluate(route, offer(dr = null)).zone)
        assertEquals(Zone.SILENT, engine.evaluate(route, offer(puQ = GeoQuality.UNKNOWN)).zone)
        assertEquals(Zone.SILENT, engine.evaluate(route, offer(pay = Double.NaN)).zone)
    }

    @Test fun kmRulerNeverInventsNumbers() {
        val empty = AppKmRuler()
        assertNull(empty.realKm("rappi", null)); assertNull(empty.realKm("rappi", 0.0))
        assertNull(empty.realKm("rappi", Double.NaN)); assertNull(empty.realKm("rappi", -3.0))
        assertNull("sem calibração não converte", empty.realKm("rappi", 5.0))
        val few = AppKmRuler.calibrate(mapOf("rappi" to listOf(5.0 to 6.0, 4.0 to 5.0)))
        assertFalse(few.isCalibrated("rappi")); assertNull(few.realKm("rappi", 5.0))
        val ok = AppKmRuler.calibrate(mapOf("rappi" to listOf(5.0 to 6.0, 4.0 to 5.0, 6.0 to 7.0, 3.0 to 3.6, 8.0 to 9.6)))
        assertTrue(ok.isCalibrated("rappi")); assertNotNull(ok.realKm("rappi", 5.0))
        assertNull("outro app continua sem régua", ok.realKm("ifood", 5.0))
        assertNull("km nulo continua nulo mesmo calibrado", ok.realKm("rappi", null))
    }

    @Test fun calibratedRulerContradictingGeometryBlocksGreen() {
        val ruler = AppKmRuler.calibrate(mapOf("rappi" to List(5) { 5.0 to 5.5 }))
        val e = IntervalEngine(service = svc, ruler = ruler, storeOfOrder = mapOf("e" to "S"), destOfOrder = mapOf("e" to DestinationType.HOUSE))
        val consistent = offer().copy(app = "rappi", declaredKm = 2.0)   // geometria ~2 km
        val absurd = offer().copy(app = "rappi", declaredKm = 40.0)
        assertEquals(Zone.GREEN, e.evaluate(route, consistent).zone)
        assertNotEquals(Zone.GREEN, e.evaluate(route, absurd).zone)
    }

    // ---- P80 decide, P50 exibe ----
    @Test fun p80DecidesNotP50() {
        // espera na loja: p50 pequeno, p80 grande. Prazo do novo pedido entre os dois cenários.
        val skewed = ServiceTimeModel(
            storeWait = mapOf("S" to stat(1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 30.0, 30.0)),
            dropoffByType = mapOf(DestinationType.HOUSE to stat(1.0, 1.0, 1.0, 1.0, 1.0)))
        val e = IntervalEngine(service = skewed)
        val empty = LiveRoute(origin)
        val o = offer(ready = null, promised = 9.0, pu = east(1.0), dr = east(2.0), pay = 30.0)
        val r = e.evaluate(empty, o)
        assertTrue("no P50 passa", r.p50!!.passes)
        assertFalse("no P80 falha", r.pessimistic!!.passes)
        assertNotEquals(Zone.GREEN, r.zone)
    }

    // ---- oferta única / enumeração exaustiva / poda ----
    @Test fun singleOfferOnEmptyRouteEvaluatesOnePosition() {
        val r = engine.evaluate(LiveRoute(origin), offer(pu = east(1.0), dr = east(3.0), pay = 14.0))
        assertEquals(0, r.pickupIndex); assertEquals(1, r.dropoffIndex)
        assertEquals(1, r.candidatesEvaluated)
        assertEquals(Zone.GREEN, r.zone)
    }

    @Test fun enumerationIsExhaustiveForPickupDropPairs() {
        for (orders in listOf(1, 3, 8)) {
            val stops = (0 until orders).flatMap { k ->
                listOf(Stop("o$k", StopType.PICKUP, east(1.0 + k), readyInMinutes = 0.0, source = StopSource.MANUAL, confidence = 0.9),
                    Stop("o$k", StopType.DROPOFF, east(2.0 + k), source = StopSource.MANUAL, confidence = 0.9))
            }
            val n = stops.size
            val r = engine.evaluate(LiveRoute(origin, stops), offer(pay = 50.0))
            assertEquals((n + 1) * (n + 2) / 2, r.candidatesEvaluated)
        }
    }

    @Test fun hardCapOnThirdPartiesIsEnforcedInEveryScenarioOfGreen() {
        val r = engine.evaluate(route, offer(pay = 500.0))
        if (r.zone == Zone.GREEN) {
            assertTrue(r.pessimistic!!.maxThirdPartyDelayMin <= 5.0)
            assertTrue(r.optimistic!!.maxThirdPartyDelayMin <= 5.0)
        }
        // teto bem apertado: nenhuma inserção antes das paradas existentes cabe, mas depois cabe; não pode atrasar terceiros
        val tight = IntervalEngine(service = svc, policy = IntervalPolicy(hardCapThirdPartyDelayMin = 0.0),
            storeOfOrder = mapOf("e" to "S"), destOfOrder = mapOf("e" to DestinationType.HOUSE))
        val t = tight.evaluate(route, offer(pay = 500.0, pu = east(4.2), dr = east(4.4)))
        assertEquals(Zone.GREEN, t.zone)
        assertTrue("entra depois das paradas existentes", t.pickupIndex == 2)
        assertEquals(0.0, t.pessimistic!!.maxThirdPartyDelayMin, 1e-9)
    }

    @Test fun existingStopDeadlinePrunesInsertionBefore() {
        val urgent = LiveRoute(origin, listOf(
            Stop("e", StopType.PICKUP, east(1.0), readyInMinutes = 0.0, source = StopSource.MANUAL, confidence = 0.9),
            Stop("e", StopType.DROPOFF, east(4.0), promisedByMinute = 22.0, source = StopSource.MANUAL, confidence = 0.9)))
        val r = engine.evaluate(urgent, offer(pay = 500.0, pu = east(4.2), dr = east(4.4), promised = 120.0))
        assertTrue("só cabe depois da entrega urgente", r.pickupIndex == 2)
    }

    // ---- três ofertas ----
    @Test fun threeOffersAreEvaluatedAndOnlyGreenStepsCombine() {
        val a = offer("a", pu = east(1.5), dr = east(3.5), pay = 14.0)
        val b = offer("b", pu = east(2.0), dr = east(3.0), pay = 14.0)
        val c = offer("c", pu = east(2.5), dr = east(3.2), pay = 500.0, puQ = GeoQuality.CENTROID)
        val res = engine.evaluateOffers(route, listOf(a, b, c))
        assertEquals(3, res.single.size)
        assertNotEquals(Zone.GREEN, res.single.getValue("c").zone)
        assertFalse("centroide fora da combinação verde", "c" in res.bestGreenCombination)
        assertTrue(res.bestGreenCombination.isNotEmpty())
        assertTrue(res.pessimisticNetBrl > 0.0)
    }

    @Test fun threeOffersAllIncompatibleGiveNoGreenCombination() {
        val far = { id: String -> offer(id, pu = north(15.0), dr = north(25.0), pay = 5.0) }
        val res = engine.evaluateOffers(route, listOf(far("x"), far("y"), far("z")))
        assertTrue(res.bestGreenCombination.isEmpty())
        assertTrue(res.single.values.all { it.zone == Zone.RED })
    }

    // ---- compatibilidade com o motor antigo ----
    @Test fun oldEvaluatorEntryPointDelegatesToEngine() {
        val old = InsertionEvaluator()
        val viaOld = old.evaluateIntervals(route, offer(), engine)
        assertEquals(engine.evaluate(route, offer()).zone, viaOld.zone)
    }

    // ---- tempo da decisão completa ----
    @Test fun fullDecisionTimeWithUpTo16Stops() {
        val stops = (0 until 8).flatMap { k ->
            listOf(Stop("o$k", StopType.PICKUP, north(0.3 * k, 0.2 * k), readyInMinutes = 0.0, source = StopSource.MANUAL, confidence = 0.9),
                Stop("o$k", StopType.DROPOFF, north(0.3 * k + 0.5, 0.2 * k + 1.0), source = StopSource.MANUAL, confidence = 0.9))
        }
        val r16 = LiveRoute(origin, stops)
        assertEquals(16, r16.stops.size)
        val o = offer(pay = 20.0, pu = north(1.0, 0.5), dr = north(1.5, 1.5))
        repeat(300) { engine.evaluate(r16, o) } // aquecimento do JIT
        val times = DoubleArray(200) { val t0 = System.nanoTime(); engine.evaluate(r16, o); (System.nanoTime() - t0) / 1e6 }
        times.sort()
        val three = listOf(o.copy(orderId = "a"), o.copy(orderId = "b"), o.copy(orderId = "c"))
        val t0 = System.nanoTime(); engine.evaluateOffers(r16, three); val triple = (System.nanoTime() - t0) / 1e6
        println("E3 TEMPO 16 paradas (haversine direto, sem cache de matriz): mediana=%.3f ms p95=%.3f ms max=%.3f ms | 3 ofertas combinadas (1 execucao) = %.3f ms"
            .format(times[100], times[190], times[199], triple))
        assertTrue("mediana < 50 ms", times[100] < 50.0)
    }
}
