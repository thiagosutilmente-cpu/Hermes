package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pacote iFood (build 3.2.6): portão positivo da tela "Rotas Disponíveis",
 * extração em modo duplo (filhos separados x nó mesclado), Nível V/M e as
 * telas vizinhas do iFood que NÃO podem abrir o portão. Mesmo padrão da
 * suíte da 99 (ListScreenRead99Test).
 *
 * Árvores sintéticas no formato documentado pelo estudo das telas de lista
 * (Parte 1.2): a lista mostra valor/distância e endereço(s); a coleta costuma
 * vir como NOME do estabelecimento e os detalhes completos só após
 * "escolher rota" — por isso o cartão típico cai no Nível V (observação).
 */
class ListScreenReadIfoodTest {

    private val pkgIfood = "br.com.ifood.driver" // família IFOOD em MonitoredApps
    private val pkg99 = "com.taxis99.driver"
    private val appName = "iFood"

    // ------------------------------------------------------------------
    // Árvores sintéticas
    // ------------------------------------------------------------------

    private fun node(text: String? = null, vararg children: TextTreeNode) =
        TextTreeNode(text, children.toList())

    private fun flatten(root: TextTreeNode): List<String> {
        val out = ArrayList<String>()
        fun walk(n: TextTreeNode) {
            n.text?.let { out.add(it) }
            n.children.forEach { walk(it) }
        }
        walk(root)
        return out
    }

    private fun card(vararg texts: String): TextTreeNode =
        node(null, *texts.map { node(it) }.toTypedArray())

    /** Cartão típico: valor, distância, NOME da coleta e UM endereço (entrega). */
    private fun cardTypical() = card(
        "R$ 18,50", "3,2 km", "Pizzaria do Bairro",
        "Rua das Flores, 123, Centro", "Escolher rota"
    )

    /** Cartão completo: coleta E entrega com endereço cheio no próprio cartão. */
    private fun cardFull() = card(
        "R$ 27,90", "5,4 km", "Burger House",
        "Avenida Central, 800, Savassi", "Rua do Comércio, 45, Centro", "Escolher rota"
    )

    private fun rotasScreen(vararg cards: TextTreeNode): TextTreeNode = node(
        null,
        node("Rotas Disponíveis"),
        node(null, node("Lista"), node("Mapa")),
        *cards
    )

    // ------------------------------------------------------------------
    // Portão (S2 aplicado ao iFood)
    // ------------------------------------------------------------------

    @Test
    fun gateMatchesRotasDisponiveisClassic() {
        val tree = rotasScreen(cardTypical())
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.LIST_IFOOD, gate.kind)
    }

    @Test
    fun gateMatchesRotasDisponiveisWithFullCards() {
        val tree = rotasScreen(cardTypical(), cardFull())
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.LIST_IFOOD, gate.kind)
    }

    @Test
    fun gateDoesNotMatchOnOtherAppsPackages() {
        val tree = rotasScreen(cardTypical())
        // Mesmos textos, pacote da 99: o portão do iFood não abre.
        assertFalse(ListScreenReadIfood.classifyScreen(pkg99, flatten(tree)).isList)
        // E o portão da 99 não abre nos textos do iFood (pacote do iFood).
        assertFalse(
            ListScreenRead99.classifyScreen(
                pkgIfood,
                listOf("Solicitações", "Entregas", "Entrega Food", "R$ 18,50", "3,2 km")
            ).isList
        )
    }

    @Test
    fun gateRequiresExactTitleNode() {
        // Título fundido com outro texto num nó só ("Rotas Disponíveis (3)")
        // NÃO abre o portão na v1: silêncio honesto até a calibração de campo
        // dizer como o título chega de verdade no aparelho.
        val texts = listOf(
            "Rotas Disponíveis (3)", "Escolher rota",
            "R$ 18,50", "3,2 km", "Rua das Flores, 123, Centro"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    // ------------------------------------------------------------------
    // Calibração de campo (27/12/2026): prints REAIS do aparelho do dono
    // ------------------------------------------------------------------

    @Test
    fun gateMatchesUppercaseTitleFromRealDevice() {
        // Print real: o título da barra é "ROTAS DISPONÍVEIS" em CAIXA ALTA.
        // O casamento passa pelo norm() (minúsculas + sem acento) dos dois
        // lados — a v1 já casaria; este teste PINA o comportamento provado.
        val tree = node(
            null,
            node("ROTAS DISPONÍVEIS"),
            cardTypical()
        )
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.LIST_IFOOD, gate.kind)
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertEquals(1, result.observed.size)
    }

    @Test
    fun emptyStateIdentifiesScreenWithZeroCards() {
        // Print real do estado vazio: título em caixa alta + a frase
        // "Não há rotas disponíveis para você no momento" + o contador de
        // atualização. Tela certa com ZERO cartões: leitura válida
        // (ifoodlist-v2), nunca "tela não identificada".
        val texts = listOf(
            "ROTAS DISPONÍVEIS",
            "Não há rotas disponíveis para você no momento",
            "As rotas serão atualizadas em 00:25"
        )
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, texts)
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.LIST_IFOOD, gate.kind)
        val tree = node(null, *texts.map { node(it) }.toTypedArray())
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertTrue(result.mergeable.isEmpty())
        assertTrue(result.observed.isEmpty())
        assertTrue(result.cardModes.isEmpty())
    }

    @Test
    fun emptyStatePhraseAloneIdentifiesScreen() {
        // A frase do estado vazio identifica a tela mesmo sem o nó do título.
        val texts = listOf(
            "Não há rotas disponíveis para você no momento",
            "As rotas serão atualizadas em 00:25"
        )
        assertTrue(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    @Test
    fun homeInviteIsNotAList() {
        // Print real da home: "Vem conferir as Rotas Disponíveis" é CONVITE,
        // não a tela — sem nó exato do título, sem âncora, sem estado vazio.
        val texts = listOf(
            "Rotas pra entregar agora",
            "Vem conferir as Rotas Disponíveis",
            "R$ 0,00"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    // ------------------------------------------------------------------
    // Telas vizinhas do iFood: o portão NÃO pode casar
    // ------------------------------------------------------------------

    @Test
    fun earningsScreenIsNotAList() {
        val texts = listOf(
            "Resumo de hoje", "Ganhos", "R$ 320,40", "Saldo disponível",
            "Rotas concluídas", "12 entregas"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    @Test
    fun routeInProgressIsNotAList() {
        // Rota em andamento: coleta/entrega completos na tela, mas sem título
        // da lista e sem "escolher rota" — o portão fica fechado.
        val texts = listOf(
            "Coleta 1", "Pizzaria do Bairro", "Rua das Flores, 123, Centro",
            "Entrega 1", "Rua do Comércio, 45, Centro",
            "Chegou ao local de coleta", "R$ 18,50"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    @Test
    fun routeDetailsWithAcceptPromptIsNotAList() {
        val texts = listOf(
            "Aceitar a rota?", "R$ 18,50",
            "Coleta", "Rua das Flores, 123, Centro",
            "Entrega", "Rua do Comércio, 45, Centro"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    @Test
    fun routeDetailsWithoutPromptIsNotAList() {
        val texts = listOf(
            "Detalhes da rota", "R$ 18,50", "3,2 km",
            "Coleta 1", "Rua das Flores, 123, Centro",
            "Entrega 1", "Rua do Comércio, 45, Centro"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    @Test
    fun pushedIndividualOfferIsNotAList() {
        // O cartão individual empurrado segue da via individual (notificação/
        // acessibilidade): sem portão de lista, sem supressão indevida.
        val texts = listOf(
            "Novo pedido", "R$ 18,50", "3,2 km", "Pizzaria do Bairro",
            "Rua das Flores, 123, Centro", "Rejeitar", "Aceitar"
        )
        assertFalse(ListScreenReadIfood.classifyScreen(pkgIfood, texts).isList)
    }

    // ------------------------------------------------------------------
    // Extração — filhos separados (modo 1 do R1)
    // ------------------------------------------------------------------

    @Test
    fun typicalCardGoesToObservationLevelV() {
        val tree = rotasScreen(cardTypical())
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertTrue(result.mergeable.isEmpty())
        assertEquals(1, result.observed.size)
        val obs = result.observed.single()
        assertEquals("iFood", obs.appName)
        assertEquals(18.50, obs.value, 0.001)
        assertEquals(3.2, obs.distanceKm, 0.001)
        assertEquals("Pizzaria do Bairro", obs.restaurantName)
        assertEquals("Rua das Flores, 123, Centro", obs.dropoffAddress)
        assertEquals(ListScreenKind.LIST_IFOOD, obs.screenKind)
        assertEquals("da lista, sem endereço completo", obs.label)
        assertEquals(listOf(CardMode.SEPARATE_CHILDREN), result.cardModes)
    }

    @Test
    fun fullCardBecomesMergeableLevelM() {
        val tree = rotasScreen(cardFull())
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertEquals(1, result.mergeable.size)
        assertTrue(result.observed.isEmpty())
        val offer = result.mergeable.single()
        assertEquals("iFood", offer.appName)
        assertEquals(27.90, offer.value, 0.001)
        assertEquals(5.4, offer.distanceKm, 0.001)
        assertEquals("Avenida Central, 800, Savassi", offer.pickupAddress)
        assertEquals("Rua do Comércio, 45, Centro", offer.dropoffAddress)
        assertEquals("Burger House", offer.restaurantName)
        assertTrue(BrazilianStreetAddress.isFullAddress(offer.pickupAddress))
        assertTrue(BrazilianStreetAddress.isFullAddress(offer.dropoffAddress))
    }

    @Test
    fun twoCardsDoNotContaminateEachOther() {
        val tree = rotasScreen(cardTypical(), cardFull())
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertEquals(1, result.observed.size)
        assertEquals(1, result.mergeable.size)
        assertEquals(18.50, result.observed.single().value, 0.001)
        assertEquals(3.2, result.observed.single().distanceKm, 0.001)
        assertEquals(27.90, result.mergeable.single().value, 0.001)
        assertEquals(5.4, result.mergeable.single().distanceKm, 0.001)
    }

    @Test
    fun bonusNeverBecomesTheCardValue() {
        val tree = rotasScreen(
            card(
                "R$ 22,00", "inclui R$ 5,00 de bônus", "4,1 km", "Mercado Bom Preço",
                "Rua das Flores, 123, Centro", "Escolher rota"
            )
        )
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        assertTrue(gate.isList)
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertEquals(1, result.observed.size)
        assertEquals(22.00, result.observed.single().value, 0.001)
    }

    // ------------------------------------------------------------------
    // Extração — nó mesclado (modo 2 do R1)
    // ------------------------------------------------------------------

    @Test
    fun mergedNodeCardIsReadAsObservation() {
        val blob = "R$ 18,50 3,2 km Pizzaria do Bairro Rua das Flores, 123, Centro Escolher rota"
        val tree = node(null, node("Rotas Disponíveis"), node(blob))
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.LIST_IFOOD, gate.kind)
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertTrue(result.mergeable.isEmpty())
        assertEquals(1, result.observed.size)
        val obs = result.observed.single()
        assertEquals(18.50, obs.value, 0.001)
        assertEquals(3.2, obs.distanceKm, 0.001)
        assertEquals("Pizzaria do Bairro", obs.restaurantName)
        assertEquals("Rua das Flores, 123, Centro", obs.dropoffAddress)
        assertEquals(listOf(CardMode.MERGED_NODE), result.cardModes)
    }

    @Test
    fun mergedNodeWithBothAddressesBecomesMergeable() {
        val blob = "R$ 27,90 5,4 km Burger House Avenida Central, 800, Savassi Rua do Comércio, 45, Centro Escolher rota"
        val tree = node(null, node("Rotas Disponíveis"), node(blob))
        val gate = ListScreenReadIfood.classifyScreen(pkgIfood, flatten(tree))
        assertTrue(gate.isList)
        val result = ListScreenReadIfood.extract(tree, gate.kind!!, pkgIfood, appName)
        assertEquals(1, result.mergeable.size)
        val offer = result.mergeable.single()
        assertEquals("Avenida Central, 800, Savassi", offer.pickupAddress)
        assertEquals("Rua do Comércio, 45, Centro", offer.dropoffAddress)
        assertEquals(listOf(CardMode.MERGED_NODE), result.cardModes)
    }

    // ------------------------------------------------------------------
    // Equivalência: regra embutida x regra remota (seed) — mesmo comportamento
    // ------------------------------------------------------------------

    @Test
    fun builtinAndSeedReadersBehaveIdentically() {
        val seedRules = ReaderRulesCodec.parse(ReaderRules.SEED_JSON_IFOOD, expectedApp = "ifood")
            ?: error("seed do iFood deveria parsear")
        val builtin = ListScreenReader(ReaderRules.builtinIfood())
        val remote = ListScreenReader(seedRules)
        val screens = listOf(
            rotasScreen(cardTypical()),
            rotasScreen(cardTypical(), cardFull()),
            node(null, node("Rotas Disponíveis"), node("R$ 18,50 3,2 km Pizzaria do Bairro Rua das Flores, 123, Centro Escolher rota")),
            node(null, node("Resumo de hoje"), node("R$ 320,40")),
            node(null, node("ROTAS DISPONÍVEIS"), node("Não há rotas disponíveis para você no momento"), node("As rotas serão atualizadas em 00:25")),
            node(null, node("Coleta 1"), node("Rua das Flores, 123, Centro"), node("Entrega 1"), node("Rua do Comércio, 45, Centro"))
        )
        // Projeções sem id/timestamp (únicos por instância), padrão da casa.
        fun obsProjection(r: ListExtractionResult) = r.observed.map {
            listOf(it.appName, it.restaurantName, it.value, it.distanceKm, it.dropoffAddress, it.screenKind, it.mode)
        }
        fun offerProjection(r: ListExtractionResult) = r.mergeable.map {
            listOf(it.appName, it.restaurantName, it.pickupAddress, it.dropoffAddress, it.value, it.distanceKm, it.actionText)
        }
        for (tree in screens) {
            val texts = flatten(tree)
            val gB = builtin.classifyScreen(pkgIfood, texts)
            val gR = remote.classifyScreen(pkgIfood, texts)
            assertEquals(gB, gR)
            if (gB.isList) {
                val eB = builtin.extract(tree, gB.kind!!, pkgIfood, appName)
                val eR = remote.extract(tree, gR.kind!!, pkgIfood, appName)
                assertEquals(offerProjection(eB), offerProjection(eR))
                assertEquals(obsProjection(eB), obsProjection(eR))
                assertEquals(eB.cardModes, eR.cardModes)
            }
        }
    }
}
