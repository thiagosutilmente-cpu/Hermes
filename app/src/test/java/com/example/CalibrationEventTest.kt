package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationEventTest {
    @Test fun ofertaDetectadaVaiSoComCamposOperacionais() {
        val j = CalibrationEvent("offer_detected", "br.com.ifood.driver", 12.5, 3.24, 14, tsMs = 1766577600000).toJsonOrNull()!!
        assertEquals("{\"ev\":\"offer_detected\",\"ts_ms\":1766577600000,\"source_app\":\"br.com.ifood.driver\",\"value_brl\":12.50,\"km\":3.2,\"minutes\":14}", j)
    }
    @Test fun cardMesclarETemDecisao() {
        val j = CalibrationEvent("card_shown", "iFood", verdict = "MESCLAR", isMerge = true, tsMs = 1766577600000).toJsonOrNull()!!
        assertTrue(j.contains("\"verdict\":\"MESCLAR\"") && j.contains("\"is_merge\":true") && j.contains("\"source_app\":\"ifood\""))
        assertTrue(CalibrationEvent("decision", "99", decision = "leitura_errada").toJsonOrNull()!!.contains("leitura_errada"))
    }
    @Test fun semCampoParaDadoPessoal() {
        val nomes = CalibrationEvent::class.java.declaredFields.map { it.name.lowercase() }
        listOf("nome", "name", "address", "endereco", "phone", "telefone", "cpf", "email").forEach { bad ->
            assertFalse("campo proibido: $bad", nomes.any { it.contains(bad) })
        }
    }
    @Test fun descartaEventoForaDoContrato() {
        assertNull(CalibrationEvent("outro", "ifood").toJsonOrNull())
        assertNull(CalibrationEvent("decision", "ifood", decision = "xpto").toJsonOrNull())
        assertNull(CalibrationEvent("card_shown", "ifood", verdict = "TALVEZ").toJsonOrNull())
        assertNull(CalibrationEvent("offer_detected", "Rua das Flores, 10").toJsonOrNull())
    }
    @Test fun marcadorComDigitoOuPontuacaoNaoVai() {
        assertNull(CalibrationEvent("screen_ignored", "ifood", marker = "tel 11999998888").toJsonOrNull())
        assertNull(CalibrationEvent("screen_ignored", "ifood", marker = "a@b.com").toJsonOrNull())
        assertNotNull(CalibrationEvent("screen_ignored", "com.app99.driver", marker = "corrida concluida").toJsonOrNull())
    }
    @Test fun numerosForaDaFaixaSaemDoJson() {
        val j = CalibrationEvent("offer_detected", "uber", valueBrl = 9999.0, km = Double.NaN, minutes = 5000, tsMs = 1766577600000).toJsonOrNull()!!
        assertFalse(j.contains("value_brl") || j.contains("\"km\"") || j.contains("minutes"))
    }
}
