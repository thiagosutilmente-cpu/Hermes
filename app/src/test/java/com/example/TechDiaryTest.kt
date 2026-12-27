package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fase 2 (3.2.4) — Diário técnico com privacidade por desenho:
 * o fluxo AUTOMÁTICO só serializa códigos/motivos/contadores; conteúdo de tela
 * (endereço, nome) NÃO passa na validação estrutural do evento. Os textos de tela
 * só existem no pacote do relatório, montado sob ação do usuário.
 */
class TechDiaryTest {

    private fun event(
        code: String = TechDiaryCodes.OFFER_DISCARDED,
        marker: String? = null,
        detail: String? = null,
        reason: String? = TechDiaryCodes.REASON_PICKUP_NOT_FULL,
        tsMs: Long = 1_700_000_000_000L,
        id: String = "evt-1"
    ) = TechDiaryEvent(
        id = id, tsMs = tsMs, code = code,
        app = "com.taxis99.driver", reason = reason, marker = marker, detail = detail,
        valueBrl = 14.78, km = 6.8
    )

    // ---------------- privacidade estrutural do fluxo automático ----------------

    @Test
    fun eventWithAddressInMarkerIsDiscardedEntirely() {
        val e = event(marker = "Rua Augusta, 1500 - Consolação")
        assertNull(e.toJsonOrNull())
    }

    @Test
    fun eventWithAddressInDetailOrReasonIsDiscardedEntirely() {
        assertNull(event(detail = "Rua Augusta, 1500").toJsonOrNull())
        assertNull(event(reason = "endereco da rua augusta").toJsonOrNull())
        assertNull(event(marker = "Rua Augusta 1500").toJsonOrNull()) // sequência longa de dígitos
    }

    @Test
    fun validEventSerializesOnlyCodeFields() {
        val json = event(marker = "entrega food").toJsonOrNull()
        assertNotNull(json)
        json!!
        assertTrue(json.contains("\"code\":\"offer_discarded\""))
        assertTrue(json.contains("\"reason\":\"coleta_sem_endereco_completo\""))
        assertTrue(json.contains("\"marker\":\"entrega food\""))
        assertFalse(json.contains("Rua"))
        assertFalse(json.contains("Augusta"))
    }

    @Test
    fun errorEventCarriesOnlyExceptionClassName() {
        val e = TechDiaryEvent(
            id = "evt-err", tsMs = 1_700_000_000_000L, code = TechDiaryCodes.APP_ERROR,
            marker = "list_screen_read", detail = "java.lang.IllegalStateException"
        )
        val json = e.toJsonOrNull()
        assertNotNull(json)
        assertTrue(json!!.contains("java.lang.IllegalStateException"))
    }

    // ---------------- núcleo: teto, rotação, persistência, throttle ----------------

    @Test
    fun coreRotatesAtMaxEvents() {
        val core = TechDiaryCore(maxEvents = 10)
        repeat(15) { i ->
            assertTrue(core.add(event(id = "evt-$i", tsMs = 1_700_000_000_000L + i)))
        }
        assertEquals(10, core.size())
        // Os 5 mais antigos saíram; o primeiro restante é o evt-5.
        assertEquals("evt-5", core.snapshot().first().id)
        assertEquals("evt-14", core.snapshot().last().id)
    }

    @Test
    fun coreSerializeLoadRoundTripSurvivesRestart() {
        val core = TechDiaryCore()
        core.add(event(id = "evt-a", code = TechDiaryCodes.SCREEN_EXCLUDED, marker = "resumo do dia"))
        core.add(event(id = "evt-b", code = TechDiaryCodes.LIST_OFFER_OBSERVED, marker = "CLASSIC_99"))
        val saved = core.serialize()

        val restored = TechDiaryCore()
        val loaded = restored.loadFrom(saved)
        assertEquals(2, loaded)
        assertEquals(listOf("evt-a", "evt-b"), restored.snapshot().map { it.id })
        assertEquals(
            mapOf(TechDiaryCodes.SCREEN_EXCLUDED to 1, TechDiaryCodes.LIST_OFFER_OBSERVED to 1),
            restored.countsByCode()
        )
    }

    @Test
    fun coreRejectsInvalidEventsOnAdd() {
        val core = TechDiaryCore()
        assertFalse(core.add(event(marker = "Rua Augusta, 1500 - Consolação")))
        assertEquals(0, core.size())
    }

    @Test
    fun throttledRecordSuppressesRepeatsWithinWindow() {
        val core = TechDiaryCore()
        val t0 = 1_700_000_000_000L
        assertTrue(core.recordThrottled(event(id = "e1", tsMs = t0), windowMs = 30_000))
        assertFalse(core.recordThrottled(event(id = "e2", tsMs = t0 + 5_000), windowMs = 30_000))
        assertTrue(core.recordThrottled(event(id = "e3", tsMs = t0 + 31_000), windowMs = 30_000))
        assertEquals(2, core.size())
    }

    // ---------------- relatório do usuário: única rota com textos de tela ----------------

    private val permissions = PermissionsSnapshot(
        items = mapOf("Leitura de telas" to true, "Acesso às notificações" to false, "Bolha sobre outros apps" to true),
        essentialsReady = false
    )

    @Test
    fun reportIncludesLastReadTextsOnlyInTheUserReport() {
        val core = TechDiaryCore()
        core.add(event(id = "evt-a"))
        val lastRead = LastScreenRead(
            packageName = "com.taxis99.driver", appName = "99",
            texts = listOf("Entrega Food", "Rua Augusta, 1500 - Consolação", "Aceitar este pedido"),
            tsMs = 1_700_000_100_000L
        )
        val pkg = ProblemReportBuilder.build(
            diaryEvents = core.snapshot(),
            lastRead = lastRead,
            permissions = permissions,
            appVersion = "3.2.4", androidRelease = "14", androidSdk = 34,
            generatedAtMs = 1_700_000_200_000L
        )
        // No pacote do relatório (ação do usuário), o texto da tela ESTÁ lá:
        assertTrue(pkg.json.contains("Rua Augusta, 1500"))
        assertTrue(pkg.plainText.contains("Rua Augusta, 1500"))
        assertTrue(pkg.summaryLines.any { it.contains("Última tela lida") })
        // No fluxo automático (diário serializado), o mesmo endereço NÃO existe:
        assertFalse(core.serialize().contains("Rua Augusta"))
    }

    @Test
    fun reportWithoutLastReadIsExplicit() {
        val pkg = ProblemReportBuilder.build(
            diaryEvents = emptyList(),
            lastRead = null,
            permissions = permissions,
            appVersion = "3.2.4", androidRelease = "14", androidSdk = 34,
            generatedAtMs = 1_700_000_200_000L
        )
        assertTrue(pkg.json.contains("\"last_read\":null"))
        assertTrue(pkg.summaryLines.any { it.contains("Nenhuma tela lida") })
        assertTrue(pkg.summaryLines.any { it.contains("Permissões: 2 de 3 ativas") })
    }

    @Test
    fun reportSummaryDisclosesDiaryContentNature() {
        val core = TechDiaryCore()
        core.add(event(id = "evt-a"))
        val pkg = ProblemReportBuilder.build(
            diaryEvents = core.snapshot(),
            lastRead = null,
            permissions = permissions,
            appVersion = "3.2.4", androidRelease = "14", androidSdk = 34,
            generatedAtMs = 1_700_000_200_000L
        )
        // A prévia diz, em texto claro, o que o diário contém (e o que não contém):
        assertTrue(pkg.summaryLines.any { it.contains("só códigos, motivos e contadores") })
    }
}
