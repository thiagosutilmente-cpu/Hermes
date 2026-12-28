package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Schema propensity do diário (estudo do motor §6.1/F4.6, 27/12/2026):
 * timestamp + zona em toda leitura, propensity de cada veredito e o par
 * "conselho exibido -> resultado" ligado pelo ref_id. Campos novos são
 * ADITIVOS: evento antigo sem eles continua válido, e campo novo fora do
 * contrato derruba o evento inteiro (nunca "meio limpo"), como sempre.
 */
class DiaryPropensitySchemaTest {

    private fun reading(
        code: String = TechDiaryCodes.OFFER_OBSERVED,
        zonePickup: String? = "z6645x13351",
        zoneDropoff: String? = "z6646x13355"
    ) = TechDiaryEvent(
        id = "evt-read-1", tsMs = 1_700_000_000_000L, code = code,
        app = "com.taxis99.driver", valueBrl = 18.50, km = 7.2,
        zonePickup = zonePickup, zoneDropoff = zoneDropoff
    )

    // ------------------------- zona (célula grosseira) -------------------------

    @Test
    fun zoneCellEncodesCoarseCellFromRealCoordinates() {
        val z = ZoneCell.encode(-23.5505, -46.6333) // São Paulo
        assertNotNull(z)
        assertTrue(z!!.matches(Regex("^z\\d{1,5}x\\d{1,5}$")))
        // Mesma célula para pontos a poucas centenas de metros.
        assertEquals(z, ZoneCell.encode(-23.5510, -46.6340))
        // Célula diferente para ponto a ~5 km.
        assertFalse(z == ZoneCell.encode(-23.6000, -46.7000))
    }

    @Test
    fun zoneCellRefusesMissingOrFakeCoordinates() {
        assertNull(ZoneCell.encode(Double.NaN, -46.6333))
        assertNull(ZoneCell.encode(-23.5505, Double.NaN))
        assertNull(ZoneCell.encode(0.0, 0.0))
        assertNull(ZoneCell.encode(-91.0, 0.0))
        assertNull(ZoneCell.encode(0.0, 181.0))
    }

    @Test
    fun readingWithZonesSerializesZonesAndTimestamp() {
        val json = reading().toJsonOrNull()
        assertNotNull(json)
        json!!
        assertTrue(json.contains("\"ts_ms\":1700000000000"))
        assertTrue(json.contains("\"zone_pickup\":\"z6645x13351\""))
        assertTrue(json.contains("\"zone_dropoff\":\"z6646x13355\""))
    }

    @Test
    fun readingWithoutCoordinatesKeepsEventWithoutZones() {
        // Leitura sem coordenada real (ex.: lista) segue válida — sem zona,
        // nunca com zona inventada.
        val json = reading(zonePickup = null, zoneDropoff = null).toJsonOrNull()
        assertNotNull(json)
        assertFalse(json!!.contains("zone_"))
    }

    @Test
    fun malformedZoneDiscardsEventEntirely() {
        assertNull(reading(zonePickup = "Rua Augusta, 1500").toJsonOrNull())
        assertNull(reading(zoneDropoff = "z123456x1").toJsonOrNull()) // 6 dígitos: fora do contrato
        assertNull(reading(zonePickup = "-23.5505,-46.6333").toJsonOrNull()) // coordenada fina não é zona
    }

    // ------------------------- propensity do veredito -------------------------

    private fun shown(
        propensity: Double? = 0.82,
        margin: Double? = 12.30,
        refId: String? = DiaryLinkId.forCombo("combo_X")
    ) = TechDiaryEvent(
        id = DiaryLinkId.shownEventId(DiaryLinkId.forCombo("combo_X")),
        tsMs = 1_700_000_000_000L, code = TechDiaryCodes.VERDICT_SHOWN,
        app = "br.com.ifood.delivery", valueBrl = 45.00, km = 9.4,
        propensity = propensity, marginBrl = margin,
        detail = JudgePropensity.detail(85), refId = refId
    )

    @Test
    fun verdictShownSerializesPropensityMarginAndJudgeContext() {
        val json = shown().toJsonOrNull()
        assertNotNull(json)
        json!!
        assertTrue(json.contains("\"propensity\":0.8200"))
        assertTrue(json.contains("\"margin_brl\":12.30"))
        assertTrue(json.contains("\"ref_id\":\"${DiaryLinkId.forCombo("combo_X")}\""))
        assertTrue(json.contains("jv:score_legado_v1"))
        assertTrue(json.contains("sla_min:70"))
        assertTrue(json.contains("dev_max_m:2000"))
    }

    @Test
    fun propensityOutsideUnitIntervalDiscardsEvent() {
        assertNull(shown(propensity = 1.01).toJsonOrNull())
        assertNull(shown(propensity = -0.1).toJsonOrNull())
        assertNull(shown(propensity = Double.NaN).toJsonOrNull())
    }

    @Test
    fun judgePropensityNormalizesLegacyScore() {
        assertEquals(0.0, JudgePropensity.propensityFromScore(0.0), 1e-9)
        assertEquals(0.85, JudgePropensity.propensityFromScore(85.0), 1e-9)
        assertEquals(1.0, JudgePropensity.propensityFromScore(100.0), 1e-9)
        assertEquals(1.0, JudgePropensity.propensityFromScore(140.0), 1e-9) // teto
    }

    @Test
    fun judgeDetailFitsDiaryDetailContract() {
        val d = JudgePropensity.detail(100)
        assertTrue(d.matches(Regex("^[A-Za-z0-9_.$:]{1,120}$")))
    }

    // ------------------------- elo exibido -> desfecho -------------------------

    @Test
    fun linkIdIsDeterministicPrivateAndStable() {
        val comboId = "combo_99Food_Padaria do Bairro_1578__iFood_Restaurante X_3200"
        val a = DiaryLinkId.forCombo(comboId)
        val b = DiaryLinkId.forCombo(comboId)
        assertEquals(a, b)
        assertEquals(24, a.length)
        assertTrue(a.matches(Regex("^[0-9a-f]{24}$")))
        assertFalse(a.contains("Padaria"))
        assertFalse(a == DiaryLinkId.forCombo("combo_outro"))
    }

    @Test
    fun outcomeEventLinksToShownByRefId() {
        val link = DiaryLinkId.forCombo("combo_X")
        val outcome = TechDiaryEvent(
            id = "evt-out-1", tsMs = 1_700_000_060_000L,
            code = TechDiaryCodes.VERDICT_OUTCOME,
            reason = TechDiaryCodes.OUTCOME_ACCEPTED, refId = link
        )
        val json = outcome.toJsonOrNull()
        assertNotNull(json)
        json!!
        assertTrue(json.contains("\"code\":\"verdict_outcome\""))
        assertTrue(json.contains("\"reason\":\"aceite_confirmado\""))
        assertTrue(json.contains("\"ref_id\":\"$link\""))
    }

    @Test
    fun outcomeReasonCodesAreClosedSet() {
        val codes = listOf(
            TechDiaryCodes.OUTCOME_ACCEPTED, TechDiaryCodes.OUTCOME_IGNORED,
            TechDiaryCodes.OUTCOME_EXPIRED, TechDiaryCodes.OUTCOME_OFFER_ENDED,
            TechDiaryCodes.OUTCOME_SUPERSEDED, TechDiaryCodes.OUTCOME_CANCELLED
        )
        for (c in codes) assertTrue(c.matches(Regex("^[a-z0-9_]{1,64}$")))
    }

    // ------------------------- persistência (JSONL) -------------------------

    @Test
    fun newFieldsSurviveSerializeAndReload() {
        val core = TechDiaryCore()
        assertTrue(core.add(shown(margin = -3.25))) // margem negativa: par reprovado não, mas o tipo admite
        assertTrue(core.add(reading()))
        val text = core.serialize()
        val reloaded = TechDiaryCore()
        assertEquals(2, reloaded.loadFrom(text))
        val back = reloaded.snapshot().first { it.code == TechDiaryCodes.VERDICT_SHOWN }
        assertEquals(0.82, back.propensity!!, 1e-9)
        assertEquals(-3.25, back.marginBrl!!, 1e-9)
        assertEquals(DiaryLinkId.forCombo("combo_X"), back.refId)
        val backReading = reloaded.snapshot().first { it.code == TechDiaryCodes.OFFER_OBSERVED }
        assertEquals("z6645x13351", backReading.zonePickup)
        assertEquals("z6646x13355", backReading.zoneDropoff)
    }

    @Test
    fun legacyEventWithoutNewFieldsStillValid() {
        val legacy = TechDiaryEvent(
            id = "evt-old", tsMs = 1_700_000_000_000L,
            code = TechDiaryCodes.OFFER_DISCARDED,
            app = "com.taxis99.driver", reason = TechDiaryCodes.REASON_PICKUP_NOT_FULL,
            valueBrl = 10.0, km = 3.0
        )
        val json = legacy.toJsonOrNull()
        assertNotNull(json)
        assertFalse(json!!.contains("zone_"))
        assertFalse(json.contains("propensity"))
        assertFalse(json.contains("ref_id"))
    }

    // ------------------------- throttle com chave explícita -------------------------

    @Test
    fun throttledWithExplicitKeySuppressesSameReadingOnly() {
        val core = TechDiaryCore()
        fun ev(id: String, ts: Long) = TechDiaryEvent(
            id = id, tsMs = ts, code = TechDiaryCodes.OFFER_OBSERVED,
            app = "com.taxis99.driver", valueBrl = 10.0, km = 2.0,
            zonePickup = "z6645x13351", zoneDropoff = "z6646x13355"
        )
        assertTrue(core.recordThrottled(ev("e1", 1_000_000L), 600_000L, keyOverride = "offer|A"))
        assertFalse(core.recordThrottled(ev("e2", 1_100_000L), 600_000L, keyOverride = "offer|A"))
        assertTrue(core.recordThrottled(ev("e3", 1_100_000L), 600_000L, keyOverride = "offer|B"))
        assertTrue(core.recordThrottled(ev("e4", 1_700_000L), 600_000L, keyOverride = "offer|A"))
        assertEquals(3, core.size())
    }
}
