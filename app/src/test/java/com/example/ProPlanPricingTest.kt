package com.example

import org.junit.Assert.assertEquals
import org.junit.Test

class ProPlanPricingTest {
    @Test
    fun fallbackEmbutidoUsaTabelaOficial() {
        assertEquals(9.90, ProPlanTier.SEMANAL.priceValue, 0.001)
        assertEquals(29.90, ProPlanTier.MENSAL.priceValue, 0.001)
        assertEquals(59.90, ProPlanTier.ANUAL.priceValue, 0.001)
    }

    @Test
    fun servidorTemPrioridadeSobreFallback() {
        val server = mapOf("PRO_MONTHLY" to ServerPlanPrice(31.90, "R$ 1,06", null))
        val r = ProPlanTier.MENSAL.resolve(server)
        assertEquals(31.90, r.priceValue, 0.001)
        assertEquals("R$ 31,90", r.totalChargeDisplay)
        assertEquals("R$ 9,90", ProPlanTier.SEMANAL.resolve(server).totalChargeDisplay)
    }
}
