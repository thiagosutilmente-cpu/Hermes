package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Coreografia de aceite da mesclagem (27/12/2026): a matriz de casos da
 * comunicação de aceitar entre os apps, no nível das regras puras.
 *
 * Desenho provado aqui: toque no Radar = intenção; quem aceita é o entregador
 * no app de origem; o Radar só avança (turno, pausa, nuvem, cobrança) com a
 * confirmação pela leitura passiva da tela de rota do app alvo.
 */
class MergeAcceptChoreographyTest {

    private fun pending(
        target: MonitoredApps.Family? = MonitoredApps.Family.IFOOD,
        anchor: MonitoredApps.Family? = MonitoredApps.Family.NOVE_NOVE,
        baseline: Set<String> = emptySet(),
        startedAt: Long = 1_000L,
        sawOffer: Boolean = false
    ) = PendingMergeAccept(
        comboId = "combo-1",
        targetPackage = "pkg.alvo",
        targetFamily = target,
        anchorFamily = anchor,
        baselineTargetStopIds = baseline,
        startedAtMs = startedAt,
        sawTargetOfferCard = sawOffer
    )

    // ---------------- confirmação pela leitura ----------------

    @Test
    fun confirmaAppsDiferentesSemBaseline() {
        // 99 em rota (âncora) + iFood a aceitar: qualquer rota lida do iFood confirma.
        val p = pending()
        assertTrue(
            MergeAcceptRules.routeConfirms(
                p, MonitoredApps.Family.IFOOD, setOf("PICKUP:rua a, 1", "DROPOFF:rua b, 2")
            )
        )
    }

    @Test
    fun naoConfirmaRotaDeOutroApp() {
        // A rota que apareceu é da 99 (âncora), não do app a aceitar: nada avança.
        val p = pending()
        assertFalse(
            MergeAcceptRules.routeConfirms(
                p, MonitoredApps.Family.NOVE_NOVE, setOf("DROPOFF:rua b, 2")
            )
        )
    }

    @Test
    fun naoConfirmaSemParadasNemFamilia() {
        val p = pending()
        assertFalse(MergeAcceptRules.routeConfirms(p, MonitoredApps.Family.IFOOD, emptySet()))
        assertFalse(MergeAcceptRules.routeConfirms(p, null, setOf("DROPOFF:rua b, 2")))
        assertFalse(
            MergeAcceptRules.routeConfirms(
                pending(target = null), MonitoredApps.Family.IFOOD, setOf("DROPOFF:rua b, 2")
            )
        )
    }

    @Test
    fun comBaselineExigeParadaNova() {
        // O app alvo já tinha rota lida quando a espera começou: republicar a
        // MESMA rota não confirma; parada nova (o aceite) confirma.
        val p = pending(baseline = setOf("PICKUP:rua a, 1", "DROPOFF:rua b, 2"))
        assertFalse(
            MergeAcceptRules.routeConfirms(
                p, MonitoredApps.Family.IFOOD, setOf("PICKUP:rua a, 1", "DROPOFF:rua b, 2")
            )
        )
        assertTrue(
            MergeAcceptRules.routeConfirms(
                p,
                MonitoredApps.Family.IFOOD,
                setOf("PICKUP:rua a, 1", "DROPOFF:rua b, 2", "PICKUP:rua c, 3", "DROPOFF:rua d, 4")
            )
        )
    }

    @Test
    fun mesmoAppExigeParadaNova() {
        // iFood x iFood (lista x rota, mesmo app): a âncora e o alvo são a mesma
        // família; a baseline é a rota atual e só a parada nova confirma.
        val p = pending(
            target = MonitoredApps.Family.IFOOD,
            anchor = MonitoredApps.Family.IFOOD,
            baseline = setOf("DROPOFF:rua b, 2")
        )
        assertFalse(
            MergeAcceptRules.routeConfirms(p, MonitoredApps.Family.IFOOD, setOf("DROPOFF:rua b, 2"))
        )
        assertTrue(
            MergeAcceptRules.routeConfirms(
                p, MonitoredApps.Family.IFOOD, setOf("DROPOFF:rua b, 2", "DROPOFF:rua e, 5")
            )
        )
    }

    @Test
    fun ordemInvertidaTambemConfirma() {
        // Par 99 x iFood (alvo 99, âncora iFood): a simetria vale para qualquer par.
        val p = pending(
            target = MonitoredApps.Family.NOVE_NOVE,
            anchor = MonitoredApps.Family.IFOOD
        )
        assertTrue(
            MergeAcceptRules.routeConfirms(
                p, MonitoredApps.Family.NOVE_NOVE, setOf("DROPOFF:rua x, 9")
            )
        )
        assertFalse(
            MergeAcceptRules.routeConfirms(
                p, MonitoredApps.Family.IFOOD, setOf("DROPOFF:rua x, 9")
            )
        )
    }

    // ---------------- expiração / oferta some ----------------

    @Test
    fun janelaDeAceiteExpira() {
        val p = pending(startedAt = 0L)
        assertFalse(MergeAcceptRules.isExpired(p, MergeAcceptRules.ACCEPT_WINDOW_MS))
        assertTrue(MergeAcceptRules.isExpired(p, MergeAcceptRules.ACCEPT_WINDOW_MS + 1))
    }

    @Test
    fun telaDeFimSoEncerraDepoisDaOfertaVista() {
        // Oferta do app alvo vista e depois tela de fim/online dele: encerrou sem aceite.
        val viuOferta = pending(sawOffer = true)
        assertTrue(
            MergeAcceptRules.deliveryEndedFails(viuOferta, MonitoredApps.Family.IFOOD)
        )
        // Sem ter visto a oferta, a tela de fim/online é só a tela inicial do app.
        val naoViu = pending(sawOffer = false)
        assertFalse(
            MergeAcceptRules.deliveryEndedFails(naoViu, MonitoredApps.Family.IFOOD)
        )
        // Tela de fim de OUTRO app não encerra a espera.
        assertFalse(
            MergeAcceptRules.deliveryEndedFails(viuOferta, MonitoredApps.Family.NOVE_NOVE)
        )
    }

    // ---------------- começo de espera / terceira rota ----------------

    @Test
    fun terceiraRotaNaoEntra() {
        assertEquals(
            MergeBeginDecision.BLOCKED_TWO_ROUTES,
            MergeAcceptRules.beginDecision(
                hasActiveConfirmedMerge = true, current = null, nowMs = 5_000L
            )
        )
        // Nem com espera viva por cima: o bloqueio das 2 rotas vence.
        assertEquals(
            MergeBeginDecision.BLOCKED_TWO_ROUTES,
            MergeAcceptRules.beginDecision(
                hasActiveConfirmedMerge = true, current = pending(), nowMs = 5_000L
            )
        )
    }

    @Test
    fun novaEsperaSubstituiAAnterior() {
        // Duas mesclagens concorrentes: o toque na segunda substitui a espera da
        // primeira (que morre sem registrar nada).
        assertEquals(
            MergeBeginDecision.SUPERSEDE,
            MergeAcceptRules.beginDecision(
                hasActiveConfirmedMerge = false, current = pending(startedAt = 1_000L), nowMs = 2_000L
            )
        )
    }

    @Test
    fun esperaExpiradaNaoBloqueiaNova() {
        assertEquals(
            MergeBeginDecision.ALLOW,
            MergeAcceptRules.beginDecision(
                hasActiveConfirmedMerge = false,
                current = pending(startedAt = 0L),
                nowMs = MergeAcceptRules.ACCEPT_WINDOW_MS + 10L
            )
        )
        assertEquals(
            MergeBeginDecision.ALLOW,
            MergeAcceptRules.beginDecision(
                hasActiveConfirmedMerge = false, current = null, nowMs = 0L
            )
        )
    }

    // ---------------- textos honestos ----------------

    @Test
    fun textosDaCoreografiaSaoExplicitos() {
        assertTrue(MergeAcceptText.awaitingVoice("iFood").contains("iFood"))
        assertTrue(MergeAcceptText.awaitingVoice("iFood").contains("confirma sozinho"))
        val timeout = MergeAcceptText.failedVoice(MergeAcceptFailReason.TIMEOUT, "99")
        assertTrue(timeout.contains("Não confirmei"))
        assertTrue(timeout.contains("Nada foi registrado"))
        val ended = MergeAcceptText.failedVoice(MergeAcceptFailReason.TARGET_ROUTE_ENDED, "Keeta")
        assertTrue(ended.contains("se encerrou sem aceite"))
        assertTrue(MergeAcceptText.blockedTwoRoutesVoice().contains("duas rotas"))
    }
}
