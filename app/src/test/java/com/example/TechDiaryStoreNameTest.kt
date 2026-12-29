package com.example

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3.2.18 — nome da loja no evento de oferta (insumo da semeadura em sombra).
 * O nome e DADO: sai limpo no JSON; nome invalido e omitido SEM derrubar o
 * evento; endereco nunca viaja neste campo.
 */
class TechDiaryStoreNameTest {

    private fun offerEvent(storeName: String?) = TechDiaryEvent(
        id = "evt-loja-1", tsMs = 1_700_000_000_000L, code = TechDiaryCodes.OFFER_OBSERVED,
        app = "com.ifood.ifooddelivery", valueBrl = 12.5, km = 3.2, storeName = storeName
    )

    @Test
    fun accentedStoreNameSerializesCleaned() {
        val json = offerEvent("  Padaria   do Z\u00e9 \u2014 Unidade 99 ").toJsonOrNull()
        assertNotNull(json)
        assertTrue(json!!.contains("\"store_name\":\"Padaria do Z\u00e9 \u2014 Unidade 99\""))
    }

    @Test
    fun apostropheStoreNameSerializes() {
        val json = offerEvent("McDonald's Paulista").toJsonOrNull()
        assertNotNull(json)
        assertTrue(json!!.contains("\"store_name\":\"McDonald's Paulista\""))
    }

    @Test
    fun addressLikeStoreNameIsOmittedButEventSurvives() {
        val json = offerEvent("Rua Augusta, 1500 - Consola\u00e7\u00e3o").toJsonOrNull()
        assertNotNull(json)
        assertFalse(json!!.contains("store_name"))
    }

    @Test
    fun blankStoreNameIsOmittedButEventSurvives() {
        val json = offerEvent("   ").toJsonOrNull()
        assertNotNull(json)
        assertFalse(json!!.contains("store_name"))
    }

    @Test
    fun longStoreNameIsTruncatedTo80() {
        val json = offerEvent("A".repeat(120)).toJsonOrNull()
        assertNotNull(json)
        assertTrue(json!!.contains("\"store_name\":\"" + "A".repeat(80) + "\""))
    }

    @Test
    fun nullStoreNameKeepsEventUnchanged() {
        val json = offerEvent(null).toJsonOrNull()
        assertNotNull(json)
        assertFalse(json!!.contains("store_name"))
    }
}
