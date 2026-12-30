package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Correção de 27/12/2026 — o caminho de ENVIO do diário, que nunca foi testado
 * e por isso morreu em silêncio: a identidade exigida (token de conta) não é a
 * que o aparelho em trial/grátis tem. Estes testes cobrem a resolução de
 * identidade, a montagem do lote, o watermark, o backoff e o evento de estado.
 */
class DiaryUploadTest {

    private fun ev(id: String) = TechDiaryEvent(id = id, tsMs = 1_798_400_000_000L, code = "app_started")

    // ---------------- identidade ----------------

    @Test
    fun tokenDeContaTemPrioridade() {
        val id = DiaryIdentityResolver.resolve("  tok-conta  ", "deviceid123456", "uid-1")
        assertEquals(DiaryIdentity.Bearer("tok-conta", "deviceid123456", "uid-1"), id)
    }

    @Test
    fun semTokenCaiParaAparelho() {
        val id = DiaryIdentityResolver.resolve(null, "a1b2c3d4e5f60718293a4b5c6d7e8f90", "uid-1")
        assertEquals(DiaryIdentity.Device("a1b2c3d4e5f60718293a4b5c6d7e8f90", "uid-1"), id)
    }

    @Test
    fun tokenEmBrancoCaiParaAparelho() {
        val id = DiaryIdentityResolver.resolve("   ", "deviceid123456", "")
        assertTrue(id is DiaryIdentity.Device)
    }

    @Test
    fun semTokenEDeviceCurtoNaoTemIdentidade() {
        assertEquals(DiaryIdentity.None, DiaryIdentityResolver.resolve(null, "curto", "uid"))
        assertEquals(DiaryIdentity.None, DiaryIdentityResolver.resolve(null, null, null))
        assertEquals(DiaryIdentity.None, DiaryIdentityResolver.resolve("", "", ""))
    }

    @Test
    fun deviceSemUidSegueValido() {
        val id = DiaryIdentityResolver.resolve(null, "deviceid123456", null)
        assertEquals(DiaryIdentity.Device("deviceid123456", ""), id)
    }

    // ---------------- watermark / pendentes ----------------

    @Test
    fun pendentesSemWatermarkSaoTodos() {
        val all = listOf(ev("a"), ev("b"))
        assertEquals(all, DiaryBatch.pending(all, null))
    }

    @Test
    fun pendentesDepoisDoWatermark() {
        val all = listOf(ev("a"), ev("b"), ev("c"))
        assertEquals(listOf(ev("c")), DiaryBatch.pending(all, "b"))
        assertEquals(emptyList<TechDiaryEvent>(), DiaryBatch.pending(all, "c"))
    }

    @Test
    fun watermarkPerdidoNaRotacaoReenviaTudo() {
        val all = listOf(ev("x"), ev("y"))
        assertEquals(all, DiaryBatch.pending(all, "id-que-saiu-na-rotacao"))
    }

    // ---------------- backoff ----------------

    @Test
    fun backoffDobraEAtingeOTeto() {
        assertEquals(30_000L, DiaryBackoff.delayMs(0))
        assertEquals(60_000L, DiaryBackoff.delayMs(1))
        assertEquals(120_000L, DiaryBackoff.delayMs(2))
        assertEquals(1_800_000L, DiaryBackoff.delayMs(6))
        assertEquals(1_800_000L, DiaryBackoff.delayMs(50))
    }

    // ---------------- corpo do lote ----------------

    @Test
    fun loteBearerNaoCarregaDeviceId() {
        val json = DiaryBatch.buildJson(
            "3.2.7", 34, "14", listOf("{\"id\":\"a\"}"), DiaryIdentity.Bearer("tok")
        )
        assertFalse(json.contains("device_id"))
        assertTrue(json.contains("\"app_version\":\"3.2.7\""))
        assertTrue(json.contains("\"events\":[{\"id\":\"a\"}]"))
    }

    @Test
    fun loteBearerComAparelhoCarregaDeviceIdEUid() {
        // Build 3.2.21: mitigação da subcontagem — mesmo com token de conta, o
        // lote leva a identidade do aparelho (a mesma do trial) para o servidor
        // registrar o dia de uso do grant usage7 na ingestão do diário.
        val json = DiaryBatch.buildJson(
            "3.2.21", 34, "14", listOf("{\"id\":\"a\"}"),
            DiaryIdentity.Bearer("tok", "deviceid123456", "uid-9")
        )
        assertTrue(json.contains("\"device_id\":\"deviceid123456\""))
        assertTrue(json.contains("\"user_uid\":\"uid-9\""))
    }

    @Test
    fun loteAparelhoCarregaDeviceIdEUid() {
        val json = DiaryBatch.buildJson(
            "3.2.7", 34, "14", listOf("{\"id\":\"a\"}"),
            DiaryIdentity.Device("deviceid123456", "uid-9")
        )
        assertTrue(json.contains("\"device_id\":\"deviceid123456\""))
        assertTrue(json.contains("\"user_uid\":\"uid-9\""))
    }

    // ---------------- evento de estado ----------------

    @Test
    fun mascaraDeFamiliasNaOrdemDoEnum() {
        // IFOOD, UBER, 99, RAPPI, LALAMOVE, LOGGI, BORZO, TAPPS
        val mask = DeviceStateEvent.familiesMask(listOf(true, false, true, false, false, false, false, false))
        assertEquals("10100000", mask)
    }

    @Test
    fun detalheDeEstadoCabeNoContratoDoDiario() {
        val detail = DeviceStateEvent.detail(
            appsOn = 1, appsAll = 8, permOn = 6, permAll = 7,
            essentialsReady = false, familiesMask = "00100000"
        )
        assertEquals("apps_on:1.apps_all:8.perm_on:6.perm_all:7.ess:0.fam:00100000", detail)
        // O evento inteiro precisa passar no filtro de privacidade/contrato:
        val event = TechDiaryEvent(
            id = "evt-state-1", tsMs = 1_798_400_000_000L,
            code = TechDiaryCodes.DEVICE_STATE, marker = TechDiaryCodes.STATE_MARKER, detail = detail
        )
        assertNotNull(event.toJsonOrNull())
    }

    @Test
    fun detalheDeEstadoEssenciaisProntos() {
        val detail = DeviceStateEvent.detail(8, 8, 7, 7, true, "11111111")
        assertTrue(detail.contains(".ess:1."))
    }
}
