package com.example.merge.learning

import com.example.TechDiaryCodes
import com.example.TechDiaryCore
import com.example.TechDiaryEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PickupPointLearnerTest {
    private val DAY = 86_400_000L
    private val T0 = 1_700_000_000_000L // 14/11/2023 19:13 BRT
    private val LAT = -23.5550
    private val LNG = -46.6350
    private val NAME = "Pizzaria do Zé"

    private fun dLat(m: Double) = m / 111_320.0
    private fun dLng(m: Double) = m / (111_320.0 * Math.cos(Math.toRadians(23.555)))

    private fun obs(
        order: String, day: Int, northM: Double = 0.0, eastM: Double = 0.0,
        pin: PinKind = PinKind.ROUTE_PIN, name: String = NAME, app: String = "ifood"
    ) = PickupObservation(app, name, LAT + dLat(northM), LNG + dLng(eastM), pin, order, T0 + day * DAY)

    private fun consolidated(l: PickupPointLearner, name: String = NAME) {
        l.record(obs("c1", 0, name = name)); l.record(obs("c2", 0, name = name)); l.record(obs("c3", 1, name = name))
    }

    private fun point(l: PickupPointLearner, day: Int = 5, name: String = NAME): LearnedPoint? {
        val z = com.example.ZoneCell.encode(LAT, LNG)!!
        return l.pointFor("ifood", name, z, T0 + day * DAY)
    }

    @Test fun dedupeMesmoPedidoNaoContaDuasVezes() {
        val l = PickupPointLearner()
        repeat(5) { l.record(obs("same", 0)) }
        val p = point(l)!!
        assertEquals(1, p.confirmations)
        assertEquals(LearnedPointState.CANDIDATE, p.state)
    }

    @Test fun tresConfirmacoesDoisDiasConsolida() {
        val l = PickupPointLearner(); consolidated(l)
        val p = point(l)!!
        assertEquals(LearnedPointState.CONSOLIDATED, p.state)
        assertEquals(3, p.confirmations); assertEquals(2, p.distinctDays)
    }

    @Test fun duasConfirmacoesNaoConsolida() {
        val l = PickupPointLearner()
        l.record(obs("a", 0)); l.record(obs("b", 1))
        assertEquals(LearnedPointState.CANDIDATE, point(l)!!.state)
        // 3 confirmacoes mas no mesmo dia tambem nao
        val l2 = PickupPointLearner()
        l2.record(obs("a", 0)); l2.record(obs("b", 0)); l2.record(obs("c", 0))
        assertEquals(LearnedPointState.CANDIDATE, point(l2)!!.state)
    }

    @Test fun geocodificadoPuroExigeCinco() {
        val l = PickupPointLearner()
        for (i in 1..4) l.record(obs("g$i", i % 2, pin = PinKind.GEOCODED))
        assertEquals(LearnedPointState.CANDIDATE, point(l)!!.state)
        l.record(obs("g5", 1, pin = PinKind.GEOCODED))
        assertEquals(LearnedPointState.CONSOLIDATED, point(l)!!.state)
        val m = PickupPointLearner()
        m.record(obs("m1", 0, pin = PinKind.GEOCODED, name = "Outra")); m.record(obs("m2", 0, pin = PinKind.GEOCODED, name = "Outra"))
        m.record(obs("m3", 1, pin = PinKind.ROUTE_PIN, name = "Outra"))
        assertEquals(LearnedPointState.CONSOLIDATED, point(m, name = "Outra")!!.state)
    }

    @Test fun dispersaoAcimaDe150NaoConsolida() {
        val l = PickupPointLearner()
        l.record(obs("a", 0, northM = -200.0)); l.record(obs("b", 0)); l.record(obs("c", 1, northM = 200.0))
        val p = point(l)!!
        assertEquals(LearnedPointState.CANDIDATE, p.state)
    }

    @Test fun outlierUnicoNaoMoveOCentroide() {
        val l = PickupPointLearner()
        l.record(obs("a", 0)); l.record(obs("b", 0, northM = 10.0)); l.record(obs("c", 1, northM = 5.0))
        val before = point(l)!!
        l.record(obs("out", 1, northM = 250.0))
        val after = point(l)!!
        val moved = PickupPointLearner.haversineM(before.lat, before.lng, after.lat, after.lng)
        assertTrue("moveu $moved", moved < 50.0)
        assertEquals(3, after.confirmations)
        // outlier a ~1 km cai noutra celula (chave propria): o ponto original fica intacto
        l.record(obs("far", 1, northM = 1000.0))
        assertEquals(3, point(l)!!.confirmations)
    }

    @Test fun homonimoDoisClustersViraAmbiguo() {
        val l = PickupPointLearner()
        l.record(obs("a", 0)); l.record(obs("b", 1))
        l.record(obs("c", 1, northM = 450.0)); l.record(obs("d", 2, northM = 450.0))
        assertEquals(LearnedPointState.AMBIGUOUS, point(l)!!.state)
    }

    @Test fun contradicao300mQuarentenaImediata() {
        val l = PickupPointLearner(); consolidated(l)
        val r = l.record(obs("x", 2, northM = 400.0))!!
        assertEquals(LearnedPointState.QUARANTINED, r.point.state)
        assertTrue(r.stateChanged)
        assertEquals(400.0, r.shadowErrM!!, 15.0)
    }

    @Test fun requalificacaoAposQuarentena() {
        val l = PickupPointLearner(); consolidated(l)
        l.record(obs("n1", 2, northM = 400.0))
        l.record(obs("n2", 3, northM = 400.0))
        val r = l.record(obs("n3", 3, northM = 400.0))!!
        assertEquals(LearnedPointState.CONSOLIDATED, r.point.state)
        assertEquals(400.0, PickupPointLearner.haversineM(LAT, LNG, r.point.lat, r.point.lng), 15.0)
    }

    @Test fun quarentenaRuidoDuasLeiturasVelhasRestauram() {
        val l = PickupPointLearner(); consolidated(l)
        l.record(obs("x", 2, northM = 400.0))
        l.record(obs("o1", 3, northM = 5.0))
        val r = l.record(obs("o2", 3, northM = 0.0))!!
        assertEquals(LearnedPointState.CONSOLIDATED, r.point.state)
        assertEquals(0.0, PickupPointLearner.haversineM(LAT, LNG, r.point.lat, r.point.lng), 20.0)
    }

    @Test fun vaiEVoltaDuasQuarentenasViraAmbiguo() {
        val l = PickupPointLearner(); consolidated(l)
        l.record(obs("x1", 2, northM = 400.0))
        l.record(obs("o1", 3)); l.record(obs("o2", 3, northM = 5.0))
        assertEquals(LearnedPointState.CONSOLIDATED, point(l)!!.state)
        val r = l.record(obs("x2", 4, northM = 400.0))!!
        assertEquals(LearnedPointState.AMBIGUOUS, r.point.state)
    }

    @Test fun derivaLentaRequalifica() {
        val l = PickupPointLearner(); consolidated(l)
        l.record(obs("d1", 2, northM = 170.0)); l.record(obs("d2", 2, northM = 170.0))
        val r3 = l.record(obs("d3", 3, northM = 170.0))!!
        assertEquals(LearnedPointState.QUARANTINED, r3.point.state)
        l.record(obs("d4", 3, northM = 170.0))
        val r5 = l.record(obs("d5", 3, northM = 170.0))!!
        assertEquals(LearnedPointState.CONSOLIDATED, r5.point.state)
        assertEquals(170.0, PickupPointLearner.haversineM(LAT, LNG, r5.point.lat, r5.point.lng), 15.0)
    }

    @Test fun expira90Dias() {
        val l = PickupPointLearner(); consolidated(l)
        assertNotNull(point(l, day = 80))
        assertNull(point(l, day = 92))
        assertEquals(LearnedPointState.EXPIRED, l.allPoints(T0 + 92 * DAY).single().state)
        val r = l.record(obs("new", 92))!!
        assertEquals(LearnedPointState.CANDIDATE, r.point.state)
        assertEquals(1, r.point.confirmations)
        assertTrue(r.isNewPoint)
    }

    @Test fun erroSombraMedidoAntesDaAtualizacao() {
        val l = PickupPointLearner(); consolidated(l)
        val before = point(l)!!
        val r = l.record(obs("e1", 2, northM = 60.0))!!
        assertEquals(PickupPointLearner.haversineM(before.lat, before.lng, LAT + dLat(60.0), LNG), r.shadowErrM!!, 0.5)
        assertNull(l.record(obs("e1", 2, northM = 60.0))!!.shadowErrM) // repeticao nao gera amostra
        assertNull(PickupPointLearner().record(obs("n", 0))!!.shadowErrM)
    }

    @Test fun snapshotRestauraPontos() {
        val l = PickupPointLearner(); consolidated(l); l.record(obs("q", 2, northM = 400.0))
        consolidated(l, name = "Outro Lugar")
        val snap = l.snapshot()
        val r = PickupPointLearner(); r.restore(snap)
        assertEquals(l.allPoints(T0 + 3 * DAY), r.allPoints(T0 + 3 * DAY))
        assertEquals(snap, r.snapshot())
        val bad = PickupPointLearner(); bad.record(obs("z", 0)); bad.restore("lixo\n\u0000K\tzz")
        assertTrue(bad.allPoints(T0).isEmpty())
    }

    @Test fun observacaoInvalidaNaoAprende() {
        val l = PickupPointLearner()
        assertNull(l.record(PickupObservation("ifood", NAME, 0.0, 0.0, PinKind.ROUTE_PIN, "o", T0)))
        assertNull(l.record(PickupObservation("ifood", NAME, Double.NaN, 1.0, PinKind.ROUTE_PIN, "o", T0)))
        assertNull(l.record(PickupObservation("ifood", NAME, 95.0, 1.0, PinKind.ROUTE_PIN, "o", T0)))
        assertNull(l.record(PickupObservation("ifood", "   ", LAT, LNG, PinKind.ROUTE_PIN, "o", T0)))
        assertNull(l.record(PickupObservation("ifood", NAME, LAT, LNG, PinKind.ROUTE_PIN, "", T0)))
        assertTrue(l.allPoints(T0).isEmpty())
    }

    @Test fun eventoDeAprendizadoSemNomeEnderecoCoordenada() {
        val l = PickupPointLearner(); consolidated(l)
        val r = l.record(obs("e1", 2, northM = 60.0))!!
        val p = r.point
        val st = TechDiaryEvent("e-1", T0, TechDiaryCodes.LEARN_POINT_STATE, app = p.app, reason = "consolidado",
            zonePickup = p.zoneKey, refId = p.keyHash, confirmations = p.confirmations,
            distinctDays = p.distinctDays, dispersionM = p.dispersionM).toJsonOrNull()!!
        val sh = TechDiaryEvent("e-2", T0, TechDiaryCodes.LEARN_SHADOW_CHECK, app = p.app,
            zonePickup = p.zoneKey, refId = p.keyHash, confirmations = p.confirmations,
            dispersionM = p.dispersionM, shadowErrM = r.shadowErrM).toJsonOrNull()!!
        for (j in listOf(st, sh)) {
            assertFalse(j, j.contains("lat", ignoreCase = true)); assertFalse(j, j.contains("lng", ignoreCase = true))
            assertFalse(j, j.contains("pizzaria", ignoreCase = true)); assertFalse(j, j.contains("rua", ignoreCase = true))
            assertFalse(j, j.contains("-23.5")); assertFalse(j, j.contains("-46.6"))
            val keys = Regex("\"([a-z_]+)\":").findAll(j).map { it.groupValues[1] }.toSet()
            assertTrue(keys.toString(), keys.all { it in setOf("id", "ts_ms", "code", "app", "reason", "zone_pickup",
                "ref_id", "confirmations", "distinct_days", "dispersion_m", "shadow_err_m") })
        }
        assertTrue(p.keyHash.matches(Regex("^[0-9a-f]{24}$")))
        // nome no campo de marcador/detalhe e rejeitado pelo contrato (evento descartado inteiro)
        assertNull(TechDiaryEvent("e-3", T0, TechDiaryCodes.LEARN_POINT_STATE, detail = "Pizzaria do Ze").toJsonOrNull())
    }

    @Test fun camposNovosDoDiarioValidamFaixa() {
        fun ev(c: Int? = 3, d: Int? = 2, disp: Double? = 12.5, se: Double? = 40.0) =
            TechDiaryEvent("e-1", T0, TechDiaryCodes.LEARN_SHADOW_CHECK, zonePickup = "z6644x13336", refId = "abc123",
                confirmations = c, distinctDays = d, dispersionM = disp, shadowErrM = se)
        assertNull(ev(c = -1).toJsonOrNull()); assertNull(ev(c = 100001).toJsonOrNull())
        assertNull(ev(d = -1).toJsonOrNull()); assertNull(ev(disp = -0.1).toJsonOrNull())
        assertNull(ev(disp = 100000.5).toJsonOrNull()); assertNull(ev(se = Double.NaN).toJsonOrNull())
        assertNull(ev(se = Double.POSITIVE_INFINITY).toJsonOrNull()); assertNull(ev(se = -5.0).toJsonOrNull())
        val ok = ev().toJsonOrNull()!!
        val core = TechDiaryCore(); assertTrue(core.add(ev()))
        val back = TechDiaryCore(); back.loadFrom(core.serialize())
        val e = back.snapshot().single()
        assertEquals(3, e.confirmations); assertEquals(2, e.distinctDays)
        assertEquals(12.5, e.dispersionM!!, 0.001); assertEquals(40.0, e.shadowErrM!!, 0.001)
        assertEquals(ok, e.toJsonOrNull())
        // evento antigo (schema velho) segue valido
        assertNotNull(TechDiaryEvent("old-1", T0, TechDiaryCodes.OFFER_OBSERVED, app = "ifood", valueBrl = 10.0).toJsonOrNull())
    }
}
