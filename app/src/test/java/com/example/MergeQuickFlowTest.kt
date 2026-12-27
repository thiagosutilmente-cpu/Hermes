package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mesclagem em poucos toques (27/12/2026): cobre o deep link do alerta até o
 * cartão específico, os 3 botões do cartão, a contagem de toques do fluxo
 * novo, a política de alerta (sem repetição) e os textos de voz/notificação.
 */
class MergeQuickFlowTest {

    // ---------------- deep link ----------------

    @Test
    fun deepLinkAbrirCartaoFazRoundTrip() {
        val link = MergeDeepLink("combo-123", MergeDeepLinkAction.OPEN_CARD)
        val parsed = MergeDeepLinkParser.parse(
            action = MergeDeepLinkParser.actionFor(link),
            extras = MergeDeepLinkParser.extrasFor(link)
        )
        assertEquals(link, parsed)
    }

    @Test
    fun deepLinkIgnorarFazRoundTrip() {
        val link = MergeDeepLink("combo-9", MergeDeepLinkAction.DISMISS)
        val parsed = MergeDeepLinkParser.parse(
            action = MergeDeepLinkParser.actionFor(link),
            extras = MergeDeepLinkParser.extrasFor(link)
        )
        assertEquals(link, parsed)
    }

    @Test
    fun deepLinkSemComboEhIgnorado() {
        assertNull(
            MergeDeepLinkParser.parse(
                MergeAlertContract.ACTION_OPEN_MERGE_CARD,
                emptyMap()
            )
        )
        assertNull(
            MergeDeepLinkParser.parse(
                MergeAlertContract.ACTION_OPEN_MERGE_CARD,
                mapOf(MergeAlertContract.EXTRA_COMBO_ID to "   ")
            )
        )
    }

    @Test
    fun deepLinkAcaoDesconhecidaEhIgnorado() {
        assertNull(
            MergeDeepLinkParser.parse(
                "com.example.radar.QUALQUER_OUTRA",
                mapOf(MergeAlertContract.EXTRA_COMBO_ID to "combo-1")
            )
        )
        assertNull(
            MergeDeepLinkParser.parse(
                null,
                mapOf(MergeAlertContract.EXTRA_COMBO_ID to "combo-1")
            )
        )
    }

    @Test
    fun deepLinkApontaParaComboEspecifico() {
        val parsed = MergeDeepLinkParser.parse(
            MergeAlertContract.ACTION_OPEN_MERGE_CARD,
            mapOf(MergeAlertContract.EXTRA_COMBO_ID to " combo-xyz ")
        )
        assertEquals("combo-xyz", parsed?.comboId)
        assertEquals(MergeDeepLinkAction.OPEN_CARD, parsed?.action)
    }

    // ---------------- botões do cartão ----------------

    @Test
    fun cartaoTemExatamenteOsTresBotoesDoFluxo() {
        assertEquals(
            listOf(
                MergeCardAction.OPEN_APP,
                MergeCardAction.START_PAUSE_GUIDE,
                MergeCardAction.IGNORE
            ),
            MergeQuickFlowSpec.cardActions
        )
    }

    @Test
    fun cadaBotaoDoCartaoEhUmToqueSo() {
        MergeCardAction.values().forEach { action ->
            assertEquals(1, MergeQuickFlowSpec.tapsForCardAction(action))
        }
    }

    // ---------------- contagem de toques do fluxo novo ----------------

    @Test
    fun alertaAteDecisaoNoMaximoDoisToques() {
        assertEquals(
            1,
            MergeQuickFlowSpec.tapsToDecisionCard(MergeQuickFlowSpec.AlertChannel.NOTIFICATION)
        )
        assertEquals(
            2,
            MergeQuickFlowSpec.tapsToDecisionCard(MergeQuickFlowSpec.AlertChannel.BUBBLE)
        )
        MergeQuickFlowSpec.AlertChannel.values().forEach { channel ->
            assertTrue(
                MergeQuickFlowSpec.tapsToDecisionCard(channel) <=
                    MergeQuickFlowSpec.MAX_TAPS_TO_DECISION
            )
        }
    }

    // ---------------- política de alerta ----------------

    @Test
    fun comboNovoAlerta() {
        assertTrue(
            MergeAlertPolicy.shouldAlert(
                comboId = "c1",
                alertedComboIds = emptySet(),
                dismissedComboIds = emptySet(),
                mergeOnlyEnabled = false,
                matchesMergeOnly = false
            )
        )
    }

    @Test
    fun comboJaAlertadoNaoRepete() {
        assertFalse(
            MergeAlertPolicy.shouldAlert(
                comboId = "c1",
                alertedComboIds = setOf("c1"),
                dismissedComboIds = emptySet(),
                mergeOnlyEnabled = false,
                matchesMergeOnly = true
            )
        )
    }

    @Test
    fun comboIgnoradoNuncaVoltaAAlertar() {
        assertFalse(
            MergeAlertPolicy.shouldAlert(
                comboId = "c1",
                alertedComboIds = emptySet(),
                dismissedComboIds = setOf("c1"),
                mergeOnlyEnabled = false,
                matchesMergeOnly = true
            )
        )
    }

    @Test
    fun modoSoMesclagemBloqueiaQuemNaoPassaNosCriterios() {
        assertFalse(
            MergeAlertPolicy.shouldAlert(
                comboId = "c1",
                alertedComboIds = emptySet(),
                dismissedComboIds = emptySet(),
                mergeOnlyEnabled = true,
                matchesMergeOnly = false
            )
        )
        assertTrue(
            MergeAlertPolicy.shouldAlert(
                comboId = "c1",
                alertedComboIds = emptySet(),
                dismissedComboIds = emptySet(),
                mergeOnlyEnabled = true,
                matchesMergeOnly = true
            )
        )
    }

    @Test
    fun comboSemIdNaoAlerta() {
        assertFalse(
            MergeAlertPolicy.shouldAlert(
                comboId = " ",
                alertedComboIds = emptySet(),
                dismissedComboIds = emptySet(),
                mergeOnlyEnabled = false,
                matchesMergeOnly = true
            )
        )
    }

    // ---------------- textos do alerta ----------------

    @Test
    fun vozAnunciaAppsValorEDesvio() {
        val text = MergeAlertText.voiceAnnouncement(
            primaryApp = "iFood",
            secondaryApp = "99",
            totalRevenueBrl = 45.0,
            extraDeviationMeters = 700,
            delayRiskMinutes = 0
        )
        assertEquals(
            "Mesclagem: iFood mais 99, 45 reais, desvio de 700 metros. Prazo folgado.",
            text
        )
    }

    @Test
    fun vozComCentavosERiscoDeAtraso() {
        val text = MergeAlertText.voiceAnnouncement(
            primaryApp = "Rappi",
            secondaryApp = "Uber",
            totalRevenueBrl = 32.5,
            extraDeviationMeters = 1500,
            delayRiskMinutes = 6
        )
        assertTrue(text.contains("32 reais e 50"))
        assertTrue(text.contains("desvio de 1,5 quilômetros"))
        assertTrue(text.contains("risco de 6 minutos de atraso"))
    }

    @Test
    fun vozSemDesvioRelevante() {
        val text = MergeAlertText.voiceAnnouncement(
            primaryApp = "iFood",
            secondaryApp = "99",
            totalRevenueBrl = 20.0,
            extraDeviationMeters = 80,
            delayRiskMinutes = 0
        )
        assertTrue(text.contains("sem desvio relevante"))
    }

    @Test
    fun notificacaoMostraAppsValorDesvioETaxa() {
        val title = MergeAlertText.notificationTitle("iFood", "99", 45.0)
        assertTrue(title.contains("iFood"))
        assertTrue(title.contains("99"))
        assertTrue(title.contains("45,00"))

        val body = MergeAlertText.notificationBody(
            totalRevenueBrl = 45.0,
            combinedDistanceKm = 7.0,
            extraDeviationMeters = 700
        )
        assertTrue(body.contains("desvio de 700 m"))
        assertTrue(body.contains("6,43/km"))
    }
}
