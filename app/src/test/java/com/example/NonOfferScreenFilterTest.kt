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

    @Test fun keetaProgressoDePagamentosNumerico() =
        assertTrue(NonOfferScreenFilter.isNonOffer(keeta, listOf("Pagamentos", "3/12", "R$ 18,90")))

    @Test fun keetaOfertaComPromocaoEExtrasKm() {
        assertFalse(NonOfferScreenFilter.isNonOffer(keeta, listOf("Promoção R$ 2,00", "R$ 10,00", "5,0 km", "25 min")))
        // Correcao da spec (24/12/2026): 'promocao' NAO e marcador de oferta — afirmaria telas
        // de campanha como oferta; no cartao, a promo e parte do valor, nao o marcador.
        assertEquals(null, NonOfferScreenFilter.offerMarker(keeta, listOf("Promoção R$ 2,00")))
        // Correcao da spec: o extra real vem como '+1,3 km' (numero entre + e km);
        // o literal '+km' nunca casava com o texto real.
        assertEquals("+1,3 km", NonOfferScreenFilter.offerMarker(keeta, listOf("Extra +1,3 km", "R$ 3,00")))
        assertEquals(null, NonOfferScreenFilter.offerMarker(keeta, listOf("Extra +km", "R$ 3,00")))
    }

    @Test fun ifoodOfertaMapaRejeitarAceitar() {
        val t = listOf("Coleta", "Entrega", "R$ 11,40", "5,2 km", "18 min", "Rejeitar", "Aceitar")
        assertFalse(NonOfferScreenFilter.isNonOffer(ifood, t))
        assertEquals("rejeitar", NonOfferScreenFilter.offerMarker(ifood, t))
    }

    @Test fun nove99FoodTagEntregaFood() {
        val t = listOf("Entrega Food", "R$ 9,80", "2,4 km")
        assertFalse(NonOfferScreenFilter.isNonOffer(p99, t))
        assertEquals("entrega food", NonOfferScreenFilter.offerMarker(p99, t))
    }

    @Test fun uberFlashDirectEMesmaOfertaNaSegundaTela() {
        assertEquals("flash", NonOfferScreenFilter.offerMarker(uber, listOf("Flash", "R$ 12,00")))
        assertEquals("direct", NonOfferScreenFilter.offerMarker(uber, listOf("Direct", "R$ 12,00")))
        assertTrue(NonOfferScreenFilter.isNonOffer(uber, listOf("Aceitar a rota?", "0:59")))
    }

    @Test fun rappiNovoPedidoGorjetaEPainelInativo() {
        val t = listOf("NOVO PEDIDO", "R$ 8,00", "inclui gorjeta", "2 produtos", "1,8 km")
        assertFalse(NonOfferScreenFilter.isNonOffer(rappi, t))
        assertEquals("novo pedido", NonOfferScreenFilter.offerMarker(rappi, t))
        assertTrue(NonOfferScreenFilter.isNonOffer(rappi, listOf("Você está inativo", "Reserva ativa")))
    }

    // ---- Bateria de armadilhas: correcoes da spec codigo x pesquisa (24/12/2026) ----

    @Test fun nove99EtapasDaRotaEmAndamentoNaoSaoOferta() {
        // Rotulos oficiais da jornada 99Food: rota ja aceita em andamento, nunca oferta nova.
        // A tela de detalhes da rota exibe o ganho estimado em R$ — a armadilha mais grave da spec.
        val etapas = listOf(
            "Cheguei para coleta", "Estou com o pedido", "Concluir a coleta",
            "Cheguei para entrega", "Entreguei o pedido"
        )
        for (etapa in etapas) {
            assertTrue(etapa, NonOfferScreenFilter.isNonOffer(p99, listOf(etapa, "Pedido 1234", "R$ 8,09")))
        }
    }

    @Test fun nove99OfertaFoodVerdadeiraContinuaDetectada() {
        val t = listOf("Entrega Food", "R$ 9,80", "2,4 km", "Aceitar")
        assertFalse(NonOfferScreenFilter.isNonOffer(p99, t))
        assertEquals("entrega food", NonOfferScreenFilter.offerMarker(p99, t))
    }

    @Test fun ifoodColetaEntregaSozinhosNaoSaoMarcador() {
        // Tela de rota em andamento mostra 'Coleta'/'Entrega' sem ser oferta:
        // sozinhos, nao podem afirmar oferta.
        assertEquals(null, NonOfferScreenFilter.offerMarker(ifood, listOf("Coleta", "Entrega", "R$ 11,40", "5,2 km")))
    }

    @Test fun ifoodColetaEntregaNumeradosSaoPadraoDeOferta() {
        assertEquals("coleta 1", NonOfferScreenFilter.offerMarker(ifood, listOf("Coleta 1", "Entrega 1", "R$ 11,40", "5,2 km")))
        assertEquals("entrega 2", NonOfferScreenFilter.offerMarker(ifood, listOf("Entrega 2", "R$ 11,40")))
    }

    @Test fun uberDirectCartaoRealDeliveryPackage() {
        // Cartao real do Uber Direct diz 'Delivery - Package' (fonte oficial), nao 'Direct'.
        val t = listOf("Delivery - Package", "R$ 12,00", "3,0 km", "Aceitar")
        assertFalse(NonOfferScreenFilter.isNonOffer(uber, t))
        assertEquals("delivery - package", NonOfferScreenFilter.offerMarker(uber, t))
    }

    @Test fun keetaCampanhaNaoEhOferta() {
        // Tela de campanha ('Promocao Dia D', bonus) nao pode ser afirmada como oferta.
        assertEquals(null, NonOfferScreenFilter.offerMarker(keeta, listOf("Promoção Dia D Keeta", "Bônus de R$ 140,00")))
    }

    @Test fun keetaOfertaVerdadeiraContinuaDetectada() {
        val t = listOf("Novo pedido pra você", "R$ 64,16", "promo R$ 32,00", "+1,3 km")
        assertFalse(NonOfferScreenFilter.isNonOffer(keeta, t))
        assertEquals("novo pedido", NonOfferScreenFilter.offerMarker(keeta, t))
    }

    // ---- Tela de confirmacao do iFood (pesquisa de videos reais, 24/12/2026) ----

    @Test fun ifoodTelaConfirmacaoAceitarARotaNaoEhOferta() {
        // Segunda tela do fluxo de aceite do iFood (video brasileiro nov/2026): tela cheia de
        // CONFIRMACAO com relogio circular proprio, valor e botoes "Aceito"/"Voltar". E a MESMA
        // oferta ja aceita sendo confirmada — nao e oferta nova nem rota em andamento.
        val t = listOf("Aceitar a rota?", "R$ 12,04", "7,56 km · 29 min · 2 paradas", "Aceito", "Voltar")
        assertTrue(NonOfferScreenFilter.isNonOffer(ifood, t))
        assertEquals("aceitar a rota?", NonOfferScreenFilter.matchedMarker(ifood, t))
    }

    @Test fun ifoodConfirmacaoComTituloEmNosSeparados() {
        // Acessibilidade pode expor o titulo em nos separados ("Aceitar" + "a rota?");
        // o texto junto continua sendo a tela de confirmacao.
        val t = listOf("Aceitar", "a rota?", "R$ 12,04", "Aceito", "Voltar")
        assertTrue(NonOfferScreenFilter.isNonOffer(ifood, t))
    }

    @Test fun ifoodCartaoDeOfertaRealDoVideoContinuaLido() {
        // Cartao de oferta real do mesmo video (chamada direta): botao "Aceitar" com selo de
        // segundos e rotulo "Valor da rota" — NAO contem a frase da confirmacao e segue oferta.
        val t = listOf("Subway - Andradas", "R$ 12,04", "Valor da rota", "Distância 7,56 km", "Tempo 29 min", "Rejeitar", "Aceitar")
        assertFalse(NonOfferScreenFilter.isNonOffer(ifood, t))
        assertEquals("rejeitar", NonOfferScreenFilter.offerMarker(ifood, t))
    }
}
