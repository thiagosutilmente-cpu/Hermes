package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Build 3.2.21 — aceite da exibição "dias de uso restantes" (spec 30/12/2026).
 * A contagem usage7 é do servidor; o relógio do aparelho não pode mudá-la.
 */
class TrialUsageDisplayTest {

    @Test
    fun usage7SemUsoMostraSeteRestantes() {
        val r = TrialUsageDisplay.compute("usage7", 0, 7, true, legacyRemaining = 3, legacyActive = true)
        assertTrue(r.isUsageRule)
        assertEquals(7, r.remaining)
        assertTrue(r.isActive)
        assertEquals("Teste Grátis (7 dias de uso restantes)", r.label)
    }

    @Test
    fun usage7SeisUsadosMostraUmDiaSingular() {
        val r = TrialUsageDisplay.compute("usage7", 6, 7, true, legacyRemaining = 3, legacyActive = true)
        assertEquals(1, r.remaining)
        assertEquals("Teste Grátis (1 dia de uso restante)", r.label)
    }

    @Test
    fun usage7SeteUsadosZeraEInativaPelaFlagDoServidor() {
        val r = TrialUsageDisplay.compute("usage7", 7, 7, false, legacyRemaining = 5, legacyActive = true)
        assertEquals(0, r.remaining)
        assertFalse(r.isActive)
    }

    @Test
    fun usage7FlagDoServidorVenceDataLocal() {
        // Servidor diz inativo (ex.: 1a mesclagem aceita) mesmo com dias sobrando:
        // a exibição segue o servidor, não a data nem a contagem local.
        val r = TrialUsageDisplay.compute("usage7", 2, 7, false, legacyRemaining = 5, legacyActive = true)
        assertFalse(r.isActive)
        assertEquals(5, r.remaining)
    }

    @Test
    fun legacySeguePorDataSemMudarTexto() {
        val r = TrialUsageDisplay.compute("legacy", 2, 7, true, legacyRemaining = 4, legacyActive = true)
        assertFalse(r.isUsageRule)
        assertEquals(4, r.remaining)
        assertTrue(r.isActive)
        assertNull(r.label)
    }

    @Test
    fun camposNulosCaemParaData() {
        val r = TrialUsageDisplay.compute(null, null, null, null, legacyRemaining = 6, legacyActive = true)
        assertFalse(r.isUsageRule)
        assertEquals(6, r.remaining)
        assertNull(r.label)
        val r2 = TrialUsageDisplay.compute("usage7", null, null, null, legacyRemaining = 6, legacyActive = false)
        assertFalse(r2.isUsageRule)
        assertEquals(6, r2.remaining)
        assertFalse(r2.isActive)
    }

    @Test
    fun relogioDoAparelhoNaoMudaContagemUsage7() {
        val base = TrialUsageDisplay.compute("usage7", 3, 7, true, 0, false, nowMs = 1_700_000_000_000L)
        val adiantado = TrialUsageDisplay.compute("usage7", 3, 7, true, 0, false, nowMs = 1_900_000_000_000L)
        val atrasado = TrialUsageDisplay.compute("usage7", 3, 7, true, 0, false, nowMs = 1_000_000_000_000L)
        assertEquals(4, base.remaining)
        assertEquals(base, adiantado)
        assertEquals(base, atrasado)
    }
}
