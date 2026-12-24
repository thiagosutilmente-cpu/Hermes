package com.example

import org.junit.Assert.*
import org.junit.Test

class OverlayFocusGateTest {
    private val own = "com.example.radar"
    private val ifood = "br.com.brainweb.ifood.entregador"
    private val banco = "br.com.intermedium"
    private fun tracker(disabledPkgs: Set<String> = emptySet()) =
        FocusTracker { MonitoredApps.familyOf(it) != null && it !in disabledPkgs }

    @Test fun appDeEntregaMostraBolhaELeitura() {
        val t = tracker()
        assertEquals(FocusTracker.Transition.ENTER_DELIVERY, t.onWindowStateChanged(ifood, own))
        assertTrue(OverlayFocusGate.overlayAllowed(false, t.deliveryInFocus))
        assertTrue(OverlayFocusGate.readingAllowed(false, t.deliveryInFocus))
    }

    @Test fun foraDaListaOcultaBolhaEPausaLeitura() {
        val t = tracker()
        t.onWindowStateChanged(ifood, own)
        assertEquals(FocusTracker.Transition.LEAVE_DELIVERY, t.onWindowStateChanged(banco, own))
        assertFalse(OverlayFocusGate.overlayAllowed(false, t.deliveryInFocus))
        assertFalse(OverlayFocusGate.readingAllowed(false, t.deliveryInFocus))
    }

    @Test fun retornoAoAppDeEntregaVoltaSozinho() {
        val t = tracker()
        t.onWindowStateChanged(ifood, own)
        t.onWindowStateChanged(banco, own)
        assertEquals(FocusTracker.Transition.ENTER_DELIVERY, t.onWindowStateChanged(ifood, own))
        assertTrue(OverlayFocusGate.overlayAllowed(false, t.deliveryInFocus))
    }

    @Test fun tecladoSombraEProprioRadarNaoMudamOFoco() {
        val t = tracker()
        t.onWindowStateChanged(banco, own)
        assertEquals(FocusTracker.Transition.NONE, t.onWindowStateChanged("com.google.android.inputmethod.latin", own))
        assertEquals(FocusTracker.Transition.NONE, t.onWindowStateChanged("com.android.systemui", own))
        assertEquals(FocusTracker.Transition.NONE, t.onWindowStateChanged(own, own))
        assertFalse(t.deliveryInFocus)
        t.onWindowStateChanged(ifood, own)
        t.onWindowStateChanged("com.android.systemui", own)
        assertTrue(t.deliveryInFocus)
    }

    @Test fun appDeEntregaDesmarcadoPeloUsuarioContaComoForaDaLista() {
        val t = tracker(disabledPkgs = setOf(ifood))
        assertEquals(FocusTracker.Transition.NONE, t.onWindowStateChanged(ifood, own))
        assertFalse(t.deliveryInFocus)
    }

    @Test fun pausaRapidaSuspendeMesmoEmAppDeEntrega() {
        assertFalse(OverlayFocusGate.overlayAllowed(true, true))
        assertFalse(OverlayFocusGate.readingAllowed(true, true))
    }

    @Test fun focoDesconhecidoNaoMostraBolhaAteSemear() {
        val t = tracker()
        assertFalse(t.deliveryInFocus)
        assertTrue(t.seedIfUnknown(ifood, own))
        assertTrue(t.deliveryInFocus)
        assertFalse(tracker().seedIfUnknown(banco, own))
    }

    @Test fun textosDeTransparenciaEPausaSaoHonestos() {
        assertTrue(RadarPauseTexts.TRANSPARENCIA.contains("banco"))
        assertFalse(RadarPauseTexts.TRANSPARENCIA.contains("nunca aparece"))
        assertTrue(RadarPauseTexts.PAUSA_EXPLICA.contains("continua mostrando o servico como ativado"))
    }
}
