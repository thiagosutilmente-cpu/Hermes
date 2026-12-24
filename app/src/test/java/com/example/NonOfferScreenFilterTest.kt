package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NonOfferScreenFilterTest {
    private val p99 = "com.app99.driver"
    private val ifood = "br.com.ifood.driver"
    private val uber = "com.ubercab.driver"
    private val rappi = "com.rappi.courier"
    private val keeta = "com.keeta.courier"

    @Test fun corridaConcluida99DoPrintDoDono() =
        assertTrue(NonOfferScreenFilter.isNonOffer(p99, listOf("Corrida concluída", "R$ 30,65", "A pagar")))

    @Test fun popupPosEntrega99TotalARecolher() =
        assertTrue(NonOfferScreenFilter.isNonOffer(p99, listOf("Total a recolher", "R$ 62,40", "Inclui o valor da refeição")))

    @Test fun keetaPedidoConcluidoValorGrande() =
        assertTrue(NonOfferScreenFilter.isNonOffer(keeta, listOf("Pedido concluído!", "R$ 18,90", "Progresso de pagamentos")))

    @Test fun uberSegundaConfirmacaoDuplicada() =
        assertTrue(NonOfferScreenFilter.isNonOffer(uber, listOf("Aceitar a rota?", "R$ 14,00", "4,2 km", "0:07")))

    @Test fun ifoodResumoDeHoje() =
        assertTrue(NonOfferScreenFilter.isNonOffer(ifood, listOf("Resumo de hoje", "R$ 143,20", "12 entregas")))

    @Test fun ifoodPosEntregaRotaConcluida() =
        assertTrue(NonOfferScreenFilter.isNonOffer(ifood, listOf("Rota concluída", "R$ 9,50")))

    @Test fun rappiInativoSaldoReserva() {
        assertTrue(NonOfferScreenFilter.isNonOffer(rappi, listOf("Você está inativo", "Saldo atual", "R$ 40,00", "Reserva ativa")))
    }

    @Test fun ofertasReaisContinuamLidas() {
        assertFalse(NonOfferScreenFilter.isNonOffer(p99, listOf("Nova corrida", "R$ 12,50", "3,1 km", "Aceitar")))
        assertFalse(NonOfferScreenFilter.isNonOffer(ifood, listOf("Nova entrega", "R$ 8,90", "2,0 km", "Rua das Flores, 10")))
        assertFalse(NonOfferScreenFilter.isNonOffer(uber, listOf("Flash Moto", "R$ 14,00", "4,2 km", "Aceitar")))
        assertFalse(NonOfferScreenFilter.isNonOffer(rappi, listOf("Pedido disponível", "R$ 7,00", "1,5 km")))
        assertFalse(NonOfferScreenFilter.isNonOffer(keeta, listOf("Novo pedido", "R$ 10,00", "2,5 km")))
    }

    @Test fun aPagarNaoCasaPalavraParcial() =
        assertFalse(NonOfferScreenFilter.isNonOffer(p99, listOf("Cliente vai pagar em dinheiro", "R$ 12,00", "3 km")))

    @Test fun marcadorInformado() =
        assertEquals("corrida concluida", NonOfferScreenFilter.matchedMarker(p99, listOf("CORRIDA CONCLUÍDA")))

    @Test fun mapeamentoDePacotes() {
        assertEquals(NonOfferScreenFilter.App.NOVE_NOVE, NonOfferScreenFilter.appFor(p99))
        assertEquals(NonOfferScreenFilter.App.KEETA, NonOfferScreenFilter.appFor(keeta))
        assertEquals(NonOfferScreenFilter.App.IFOOD, NonOfferScreenFilter.appFor(ifood))
    }
}
