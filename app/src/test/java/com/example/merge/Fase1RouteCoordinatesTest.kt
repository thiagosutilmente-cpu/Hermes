package com.example.merge

import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * Fase 1 (Via 2 das coordenadas): extração de endereços das telas de rota em andamento
 * (99 e iFood), cache do geocodificador e integração tela -> endereço -> ponto -> rota ativa.
 * Telas-modelo montadas a partir da pesquisa de 24/12/2026 (formatos documentados);
 * os textos literais das telas atuais NÃO foram validados em campo (lacuna registrada).
 */
class Fase1RouteCoordinatesTest {

    private val here = GeoPoint(-23.5600, -46.6500)
    private val pickupPoint = GeoPoint(-23.5550, -46.6450)
    private val dropPoint = GeoPoint(-23.5800, -46.6700)
    private val advisor = MergeAdvisor()
    private val compatible = AdvisorOffer("novo", 9.0, 1.0, GeoPoint(-23.5650, -46.6550), GeoPoint(-23.5750, -46.6650))

    @Before fun clean() {
        ActiveRouteHolder.clock = { System.currentTimeMillis() }
        ActiveRouteHolder.clear("teste")
    }

    // ---------------- BrazilianStreetAddress ----------------

    @Test fun fullAddressRequiresStreetTypeAndNumber() {
        assertTrue(BrazilianStreetAddress.isFullAddress("Rua Augusta, 1500"))
        assertTrue(BrazilianStreetAddress.isFullAddress("Rua Augusta 1500"))
        assertTrue(BrazilianStreetAddress.isFullAddress("Av. Paulista, 1000 - Bela Vista, São Paulo"))
        assertTrue(BrazilianStreetAddress.isFullAddress("Praça da Sé, 10"))
        assertFalse(BrazilianStreetAddress.isFullAddress("Rua Augusta - Consolação")) // sem número
        assertFalse(BrazilianStreetAddress.isFullAddress("Restaurante Bom Sabor"))     // nome, não endereço
        assertFalse(BrazilianStreetAddress.isFullAddress("R$ 8,09"))                   // valor
        assertFalse(BrazilianStreetAddress.isFullAddress("Fica a 2 km daqui"))         // distância
    }

    // ---------------- iFood ----------------

    private val ifoodRouteScreen = listOf(
        "Pedido #2702", "Coleta 1", "Restaurante Bom Sabor", "Rua das Flores, 123 - Centro",
        "chegar até 13:13", "Entrega 1", "Maria S.", "Rua Augusta, 1500 - Consolação", "Cheguei"
    )

    @Test fun ifoodExtractsPickupAndDropoffAddresses() {
        val x = InRouteAddressExtractor.extract(RouteApp.IFOOD, ifoodRouteScreen)
        assertTrue(x.inRoute)
        assertFalse(x.ambiguous)
        assertEquals("Rua das Flores, 123 - Centro", x.pickupAddress)
        assertEquals("Rua Augusta, 1500 - Consolação", x.dropoffAddress)
    }

    @Test fun ifoodGroupedRouteIsAmbiguous() {
        val screen = ifoodRouteScreen + listOf("Coleta 2", "Rua Outra, 50")
        val x = InRouteAddressExtractor.extract(RouteApp.IFOOD, screen)
        assertTrue(x.inRoute)
        assertTrue(x.ambiguous)
        assertNull(x.toParsedNavScreen())
    }

    @Test fun ifoodIncompleteAddressDoesNotBecomeCoordinate() {
        val screen = listOf(
            "Coleta 1", "Restaurante Bom Sabor", "Rua das Flores - Centro", "chegar até 13:13",
            "Entrega 1", "Rua Augusta, 1500 - Consolação", "Cheguei"
        )
        val x = InRouteAddressExtractor.extract(RouteApp.IFOOD, screen)
        assertTrue(x.inRoute)
        assertNull(x.pickupAddress) // sem número => incompleto => sem coordenada
        assertEquals("Rua Augusta, 1500 - Consolação", x.dropoffAddress)
    }

    @Test fun ifoodTwoAddressesInOneSegmentIsAmbiguous() {
        val screen = listOf(
            "Coleta 1", "Rua das Flores, 123", "chegar até 13:13",
            "Entrega 1", "Rua Augusta, 1500", "Rua Vergueiro, 2000", "Cheguei"
        )
        val x = InRouteAddressExtractor.extract(RouteApp.IFOOD, screen)
        assertTrue(x.ambiguous)
        assertNull(x.toParsedNavScreen())
    }

    @Test fun ifoodOfferCardIsNotRoute() {
        val screen = listOf(
            "Coleta 1", "Rua das Flores, 123", "Entrega 1", "Rua Augusta, 1500",
            "R$ 13,50", "Rejeitar", "Aceitar"
        )
        assertFalse(InRouteAddressExtractor.extract(RouteApp.IFOOD, screen).inRoute)
    }

    @Test fun ifoodMarkersWithoutRouteContextAreNotRoute() {
        // "Coleta 1/Entrega 1" sem "chegar até" nem botão de etapa: pode ser lista/cartão.
        val screen = listOf("Coleta 1", "Rua das Flores, 123", "Entrega 1", "Rua Augusta, 1500")
        assertFalse(InRouteAddressExtractor.extract(RouteApp.IFOOD, screen).inRoute)
    }

    // ---------------- 99 ----------------

    private val n99RouteScreen = listOf(
        "Pedido nº 1234", "Cheguei para coleta", "Restaurante Bom Sabor",
        "Rua Vergueiro, 2000 - Vila Mariana", "Rua Augusta, 1500 - Consolação", "R$ 8,09"
    )

    @Test fun n99ExtractsPickupThenDropoffInReadingOrder() {
        val x = InRouteAddressExtractor.extract(RouteApp.NOVE_NOVE, n99RouteScreen)
        assertTrue(x.inRoute)
        assertFalse(x.ambiguous)
        assertEquals("Rua Vergueiro, 2000 - Vila Mariana", x.pickupAddress)
        assertEquals("Rua Augusta, 1500 - Consolação", x.dropoffAddress)
    }

    @Test fun n99AnyStepLabelMarksRoute() {
        for (label in listOf("Cheguei para coleta", "Estou com o pedido", "Concluir a coleta", "Cheguei para entrega")) {
            val x = InRouteAddressExtractor.extract(RouteApp.NOVE_NOVE, listOf(label, "Rua Vergueiro, 2000", "Rua Augusta, 1500"))
            assertTrue("etapa $label", x.inRoute)
            assertEquals("Rua Vergueiro, 2000", x.pickupAddress)
        }
    }

    @Test fun n99SingleAddressIsAmbiguous() {
        val x = InRouteAddressExtractor.extract(
            RouteApp.NOVE_NOVE, listOf("Cheguei para entrega", "Rua Augusta, 1500 - Consolação")
        )
        assertTrue(x.inRoute)
        assertTrue(x.ambiguous) // não dá para saber de qual parada é o endereço único
        assertNull(x.toParsedNavScreen())
    }

    @Test fun n99ThreeAddressesAreAmbiguous() {
        val x = InRouteAddressExtractor.extract(
            RouteApp.NOVE_NOVE,
            listOf("Estou com o pedido", "Rua A, 100", "Rua B, 200", "Rua C, 300")
        )
        assertTrue(x.ambiguous)
    }

    @Test fun n99DeliveredStepEndsRoute() {
        val x = InRouteAddressExtractor.extract(RouteApp.NOVE_NOVE, listOf("Entreguei o pedido"))
        assertTrue(x.inRoute)
        assertTrue(x.routeEnded)
        assertNull(x.toParsedNavScreen())
    }

    @Test fun n99NoStepLabelIsNotRoute() {
        val x = InRouteAddressExtractor.extract(
            RouteApp.NOVE_NOVE, listOf("Rua Vergueiro, 2000", "Rua Augusta, 1500")
        )
        assertFalse(x.inRoute)
    }

    // ---------------- Uber/Rappi: sem padrão confiável documentado => fora da Fase 1 ----------------

    @Test fun uberAndRappiHaveNoExtractionInPhase1() {
        assertFalse(InRouteAddressExtractor.extract(RouteApp.UBER, n99RouteScreen).inRoute)
        assertFalse(InRouteAddressExtractor.extract(RouteApp.RAPPI, ifoodRouteScreen).inRoute)
        assertFalse(InRouteAddressExtractor.extract(RouteApp.OTHER, ifoodRouteScreen).inRoute)
    }

    // ---------------- CachingAddressResolver ----------------

    @Test fun cacheHitsDelegateOncePerAddress() {
        var calls = 0
        val caching = CachingAddressResolver(AddressResolver { calls++; dropPoint })
        assertEquals(dropPoint, caching.resolve("Rua Augusta, 1500"))
        assertEquals(dropPoint, caching.resolve("  rua   augusta, 1500 ")) // mesma chave normalizada
        assertEquals(dropPoint, caching.resolve("RUA AUGUSTA, 1500"))
        assertEquals(1, calls)
    }

    @Test fun cacheFailureExpiresAfterTtl() {
        var t = 0L
        var calls = 0
        val caching = CachingAddressResolver(
            AddressResolver { calls++; null },
            negativeTtlMs = 1_000L, clock = { t }
        )
        assertNull(caching.resolve("Rua Augusta, 1500"))
        assertNull(caching.resolve("Rua Augusta, 1500"))
        assertEquals(1, calls) // falha em cache dentro do TTL
        t += 1_001L
        assertNull(caching.resolve("Rua Augusta, 1500"))
        assertEquals(2, calls) // TTL venceu: tenta de novo
    }

    @Test fun cacheSuccessSurvivesTtlAndDelegateExceptionIsMiss() {
        var t = 0L
        var calls = 0
        val caching = CachingAddressResolver(
            AddressResolver { calls++; if (calls == 1) throw RuntimeException("geocoder caiu") else dropPoint },
            negativeTtlMs = 1_000L, clock = { t }
        )
        assertNull(caching.resolve("Rua Augusta, 1500")) // exceção vira falha, sem quebrar
        t += 2_000L
        assertEquals(dropPoint, caching.resolve("Rua Augusta, 1500"))
        t += 60_000L
        assertEquals(dropPoint, caching.resolve("Rua Augusta, 1500")) // acerto não expira com o TTL
        assertEquals(2, calls)
    }

    @Test fun cacheEvictsLeastRecentlyUsed() {
        var calls = 0
        val caching = CachingAddressResolver(AddressResolver { calls++; dropPoint }, maxEntries = 2)
        caching.resolve("Rua A, 1"); caching.resolve("Rua B, 2"); caching.resolve("Rua C, 3")
        assertEquals(2, caching.cachedEntries())
        caching.resolve("Rua A, 1") // foi expulso: chama o delegado de novo
        assertEquals(4, calls)
    }

    // ---------------- Integração: tela -> endereço -> ponto -> rota ativa ----------------

    private fun fakeGeocoder(): CachingAddressResolver {
        val base = AddressResolver { address ->
            when {
                address.contains("Augusta", ignoreCase = true) -> dropPoint
                address.contains("Flores", ignoreCase = true) -> pickupPoint
                address.contains("Vergueiro", ignoreCase = true) -> GeoPoint(-23.5700, -46.6400)
                address.contains("Paulista", ignoreCase = true) -> GeoPoint(-23.5650, -46.6550)
                else -> null
            }
        }
        return CachingAddressResolver(base)
    }

    @Test fun ifoodScreenFillsActiveRouteAndMesclarBecomesReachable() {
        // Coleta com endereço incompleto (sem número) NÃO vira ponto; a entrega completa vira.
        val screen = listOf(
            "Coleta 1", "Restaurante Bom Sabor", "Rua das Flores - Centro", "chegar até 13:13",
            "Entrega 1", "Rua Augusta, 1500 - Consolação", "Cheguei"
        )
        val parsed = InRouteAddressExtractor.extract(RouteApp.IFOOD, screen).toParsedNavScreen()
        assertNotNull(parsed)
        val out = RouteLiveWriter.onScreen(parsed!!, here, fakeGeocoder())
        assertEquals(RouteWriteOutcome.Published(1), out)
        val route = ActiveRouteHolder.current
        assertNotNull(route)
        assertEquals(dropPoint, route!!.stops.single().point)
        assertEquals(StopSource.SCREEN_POST_ACCEPT, route.stops.single().source)
        assertEquals(AdvisorVerdict.MESCLAR, advisor.advise(compatible, route).verdict)
    }

    @Test fun n99ScreenFillsActiveRouteWithRealGeometry() {
        val parsed = InRouteAddressExtractor.extract(RouteApp.NOVE_NOVE, n99RouteScreen).toParsedNavScreen()
        assertNotNull(parsed)
        val out = RouteLiveWriter.onScreen(parsed!!, here, fakeGeocoder())
        assertEquals(RouteWriteOutcome.Published(2), out)
        val route = ActiveRouteHolder.current!!
        assertEquals(listOf(StopType.PICKUP, StopType.DROPOFF), route.stops.map { it.type })
        assertTrue(route.stops.all { it.source == StopSource.SCREEN_POST_ACCEPT })
        assertTrue(route.stops.all { it.confidence == RouteLiveWriter.SCREEN_CONFIDENCE })
        val estimate = route.estimate()
        assertTrue(estimate.totalKm > 0.0) // geometria real alimentando o cálculo
        assertEquals(2, estimate.arrivalMinutes.size)
    }

    @Test fun geocoderFailureKeepsRouteEmpty() {
        val parsed = InRouteAddressExtractor.extract(RouteApp.NOVE_NOVE, n99RouteScreen).toParsedNavScreen()!!
        val failing = CachingAddressResolver(AddressResolver { null })
        val out = RouteLiveWriter.onScreen(parsed, here, failing)
        assertTrue(out is RouteWriteOutcome.Cleared) // sem ponto = sem rota (comportamento de hoje)
        assertNull(ActiveRouteHolder.current)
        assertNotEquals(AdvisorVerdict.MESCLAR, advisor.advise(compatible, ActiveRouteHolder.current).verdict)
    }

    @Test fun incompleteScreenLeavesHolderUntouched() {
        // Nenhum endereço completo na tela: o extrator não produz tela de navegação,
        // e nada é gravado (a ponte nem chama o escritor nesses casos).
        val screen = listOf("Coleta 1", "Restaurante Bom Sabor", "chegar até 13:13", "Cheguei")
        val x = InRouteAddressExtractor.extract(RouteApp.IFOOD, screen)
        assertTrue(x.inRoute)
        assertNull(x.toParsedNavScreen())
        assertNull(ActiveRouteHolder.current)
    }

    // ---------------- iFood: tela de confirmacao "Aceitar a rota?" NAO e rota ----------------

    @Test fun ifoodConfirmationScreenIsNotARoute() {
        // Segunda tela do fluxo de aceite do iFood (video brasileiro nov/2026): confirmacao
        // com relogio circular proprio, botoes "Aceito"/"Voltar" e NENHUM endereco de parada.
        // O parser generico a classifica como cartao de oferta (no-op para a rota viva) e o
        // extrator da Fase 1 nao ve rota nela: nada alimenta a rota ativa a partir daqui.
        val screen = listOf("Aceitar a rota?", "R$ 12,04", "7,56 km · 29 min · 2 paradas", "Aceito", "Voltar")
        assertEquals(NavScreenKind.OFFER_CARD, NavScreenParser.parse(screen).kind)
        val x = InRouteAddressExtractor.extract(RouteApp.IFOOD, screen)
        assertFalse(x.inRoute)
        assertNull(x.toParsedNavScreen())
        assertNull(ActiveRouteHolder.current)
    }
}
