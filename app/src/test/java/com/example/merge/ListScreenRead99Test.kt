package com.example.merge

import com.example.PoolOfferCoordinateResolver
import com.example.ScreenPoolOffer
import com.example.TechDiaryCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec das listas (pacote 1 — 99): S2 (portão positivo), S4 (extração ancorada por
 * cartão, bônus nunca vira valor), S5 (tela de lista identificada => via individual
 * suprimida — aqui provada pela decisão do portão + separação dos cartões) e
 * Nível V (observação rotulada, fora da mesclagem).
 *
 * Árvores sintéticas reproduzem os cartões reais descritos no estudo
 * (prints de 2026 da "Solicitações/Entregas" e a variante "Pegar pedido").
 */
class ListScreenRead99Test {

    private val pkg99 = "com.taxis99.driver"

    private fun node(text: String? = null, vararg children: TextTreeNode) =
        TextTreeNode(text, children.toList())

    private fun card(vararg texts: String): TextTreeNode =
        node(null, *texts.map { node(it) }.toTypedArray())

    // ---------------- cartões reais do estudo ----------------

    private val classicCardA = arrayOf(
        "Entrega Food", "R$ 14,78", "inclui R$ 3,00 de bônus", "6,8 km",
        "Casa do tempero brasileiro", "Rua Engenheiro Guaracy Torres, 1143, Jardim Shangrilá",
        "Aceitar este pedido"
    )
    private val classicCardB = arrayOf(
        "Entrega Food", "R$ 10,34", "6,5 km",
        "L&D Lanches", "Rua Oscar Mariano da Silva, 137, Vila Robertina",
        "Aceitar este pedido"
    )

    private fun classicListTree(vararg cards: TextTreeNode): TextTreeNode =
        node(
            null,
            node("Solicitações"),
            node(null, node("Corridas"), node("Entregas")),
            *cards
        )

    private fun classicListTexts(vararg cards: Array<String>): List<String> =
        listOf("Solicitações", "Corridas", "Entregas") + cards.flatMap { it.toList() }

    // ---------------- S2: portão ----------------

    @Test
    fun classicListMatchesTheGate() {
        val gate = ListScreenRead99.classifyScreen(pkg99, classicListTexts(classicCardA))
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.CLASSIC_99, gate.kind)
    }

    @Test
    fun earningsScreenDoesNotMatchTheGate() {
        // Tela de ganhos da 99: tem R$, km e a palavra "Entregas" — e NÃO é lista.
        val earnings = listOf(
            "Resumo do dia", "Ganhos de hoje", "R$ 152,30", "Saldo atual",
            "Entregas", "12 entregas concluídas", "5,2 km"
        )
        val gate = ListScreenRead99.classifyScreen(pkg99, earnings)
        assertFalse(gate.isList)

        // Mesmo sem as frases clássicas de exclusão: sem âncora e sem selo, sem portão.
        val earnings2 = listOf("Meus ganhos da semana", "R$ 402,10", "Solicitações", "Entregas", "38,4 km")
        assertFalse(ListScreenRead99.classifyScreen(pkg99, earnings2).isList)
    }

    @Test
    fun otherAppPackageDoesNotMatchThe99Gate() {
        val gate = ListScreenRead99.classifyScreen("br.com.ifood.driver", classicListTexts(classicCardA))
        assertFalse(gate.isList)
    }

    @Test
    fun individualPushedCardIsNotAList() {
        // Cartão individual empurrado da 99 (botão "Aceitar pedido", sem rota completa
        // e sem cabeçalho da lista): a via individual continua dona desta tela.
        val pushed = listOf("Entrega Food", "R$ 18,50", "4,2 km", "Aceitar pedido", "Rejeitar")
        assertFalse(ListScreenRead99.classifyScreen(pkg99, pushed).isList)
    }

    // ---------------- S4 + Nível V: lista clássica ----------------

    @Test
    fun classicCardYieldsObservedOfferWithTotalValueNeverTheBonus() {
        val tree = classicListTree(card(*classicCardA))
        val result = ListScreenRead99.extract(tree, ListScreenKind.CLASSIC_99, pkg99, "99")

        assertTrue("lista clássica não nasce mesclável (coleta é nome)", result.mergeable.isEmpty())
        assertEquals(1, result.observed.size)
        val obs = result.observed.single()
        assertEquals(14.78, obs.value, 0.001)
        assertEquals(6.8, obs.distanceKm, 0.001)
        assertEquals("Rua Engenheiro Guaracy Torres, 1143, Jardim Shangrilá", obs.dropoffAddress)
        assertEquals("Casa do tempero brasileiro", obs.restaurantName)
        assertEquals("da lista, sem endereço completo", obs.label)
    }

    @Test
    fun twoCardsStaySeparateNoFrankenstein() {
        val gate = ListScreenRead99.classifyScreen(pkg99, classicListTexts(classicCardA, classicCardB))
        assertTrue("portão casado => a via individual é suprimida (S5)", gate.isList)

        val tree = classicListTree(card(*classicCardA), card(*classicCardB))
        val result = ListScreenRead99.extract(tree, ListScreenKind.CLASSIC_99, pkg99, "99")

        assertEquals(2, result.observed.size)
        val a = result.observed.first { it.restaurantName == "Casa do tempero brasileiro" }
        val b = result.observed.first { it.restaurantName == "L&D Lanches" }
        // Valor e distância de cada um vêm do PRÓPRIO cartão — nunca cruzados.
        assertEquals(14.78, a.value, 0.001)
        assertEquals(6.8, a.distanceKm, 0.001)
        assertEquals(10.34, b.value, 0.001)
        assertEquals(6.5, b.distanceKm, 0.001)
        assertTrue(result.observed.none { it.value == 3.0 }) // bônus nunca vira valor
    }

    @Test
    fun bonusOfTwentyNeverBecomesTheValue() {
        val richCard = arrayOf(
            "Entrega Food", "R$ 31,98", "inclui R$ 20,00 de bônus", "7,0 km",
            "Confeito de Alegria", "R. Heitor Penteado, 1512, Perdizes", "Aceitar este pedido"
        )
        val tree = classicListTree(card(*richCard))
        val result = ListScreenRead99.extract(tree, ListScreenKind.CLASSIC_99, pkg99, "99")
        assertEquals(1, result.observed.size)
        assertEquals(31.98, result.observed.single().value, 0.001)
        assertEquals(7.0, result.observed.single().distanceKm, 0.001)
    }

    @Test
    fun labeledTotalDistanceWinsOverPartialDistance() {
        val cardWithTwoDistances = arrayOf(
            "Entrega Food", "R$ 16,20", "2,1 km até a coleta", "6,8 km total",
            "Pizzaria Express Rainha", "Rua das Acácias, 90, Centro", "Aceitar este pedido"
        )
        val tree = classicListTree(card(*cardWithTwoDistances))
        val result = ListScreenRead99.extract(tree, ListScreenKind.CLASSIC_99, pkg99, "99")
        assertEquals(1, result.observed.size)
        assertEquals(6.8, result.observed.single().distanceKm, 0.001)
    }

    @Test
    fun ambiguousDistanceWithoutLabelSilencesTheCard() {
        val ambiguous = arrayOf(
            "Entrega Food", "R$ 16,20", "2,1 km", "6,8 km",
            "Pizzaria Express Rainha", "Rua das Acácias, 90, Centro", "Aceitar este pedido"
        )
        val tree = classicListTree(card(*ambiguous))
        val result = ListScreenRead99.extract(tree, ListScreenKind.CLASSIC_99, pkg99, "99")
        assertTrue(result.observed.isEmpty())
        assertTrue(result.mergeable.isEmpty())
    }

    // ---------------- Variante "Pegar pedido": nasce Nível M ----------------

    private val variantCard = arrayOf(
        "Entrega Food", "Marquês Burguer", "R$ 16,96", "10,8 km",
        "Rua das Palmeiras, 250, Centro", "Rua Vergueiro, 1800, Vila Mariana",
        "Pegar pedido"
    )

    @Test
    fun pegarPedidoVariantMatchesGateAndBecomesMergeable() {
        val texts = variantCard.toList()
        val gate = ListScreenRead99.classifyScreen(pkg99, texts)
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.VARIANT_99, gate.kind)

        val tree = node(null, card(*variantCard))
        val result = ListScreenRead99.extract(tree, ListScreenKind.VARIANT_99, pkg99, "99")

        assertTrue(result.observed.isEmpty())
        assertEquals(1, result.mergeable.size)
        val offer = result.mergeable.single()
        assertEquals(16.96, offer.value, 0.001)
        assertEquals(10.8, offer.distanceKm, 0.001)
        assertEquals("Rua das Palmeiras, 250, Centro", offer.pickupAddress)
        assertEquals("Rua Vergueiro, 1800, Vila Mariana", offer.dropoffAddress)
        assertEquals("Marquês Burguer", offer.restaurantName)
        // E o juiz final da Fase 1 aceita os dois endereços (completos):
        assertTrue(com.example.merge.BrazilianStreetAddress.isFullAddress(offer.pickupAddress))
        assertTrue(com.example.merge.BrazilianStreetAddress.isFullAddress(offer.dropoffAddress))
    }

    // ---------------- Nível V: pool de observação ----------------

    @Test
    fun observationPoolDedupesWithinWindowAndLabels() {
        ListObservationPool.clear()
        val base = ListObservation(
            appName = "99", packageName = pkg99, restaurantName = "L&D Lanches",
            value = 10.34, distanceKm = 6.5,
            dropoffAddress = "Rua Oscar Mariano da Silva, 137, Vila Robertina",
            screenKind = ListScreenKind.CLASSIC_99, timestamp = 1_000_000L
        )
        assertEquals(1, ListObservationPool.record(listOf(base)))
        // Mesma oferta relida 1 min depois: dedup (janela de 5 min), não conta de novo.
        assertEquals(0, ListObservationPool.record(listOf(base.copy(timestamp = 1_060_000L))))
        assertEquals(1, ListObservationPool.snapshot().size)
        assertEquals("da lista, sem endereço completo", ListObservationPool.snapshot().single().label)
        assertEquals(mapOf("99" to 1), ListObservationPool.countByApp())
        ListObservationPool.clear()
    }

    // ---------------- Diário: motivos de descarte no resolvedor ----------------

    @Test
    fun resolverDiagnosedReportsDiscardReasonCodes() {
        val offer = ScreenPoolOffer(
            appName = "99", packageName = pkg99,
            restaurantName = "Casa do tempero brasileiro",
            pickupAddress = "Casa do tempero brasileiro",
            dropoffAddress = "Rua Engenheiro Guaracy Torres, 1143, Jardim Shangrilá",
            value = 14.78, distanceKm = 6.8
        )
        val nothingResolves = AddressResolver { null }

        val byPickup = PoolOfferCoordinateResolver.resolveDiagnosed(offer, nothingResolves)
        assertTrue(byPickup is PoolOfferCoordinateResolver.ResolveOutcome.Discarded)
        assertEquals(
            TechDiaryCodes.REASON_PICKUP_NOT_FULL,
            (byPickup as PoolOfferCoordinateResolver.ResolveOutcome.Discarded).reasonCode
        )

        val withPickup = offer.copy(pickupAddress = "Rua das Palmeiras, 250, Centro")
        val byGeocode = PoolOfferCoordinateResolver.resolveDiagnosed(withPickup, nothingResolves)
        assertEquals(
            TechDiaryCodes.REASON_GEOCODE_PICKUP,
            (byGeocode as PoolOfferCoordinateResolver.ResolveOutcome.Discarded).reasonCode
        )

        // E o caminho antigo (resolve) segue com a mesma semântica: null no descarte.
        assertEquals(null, PoolOfferCoordinateResolver.resolve(offer, nothingResolves))
    }
}
