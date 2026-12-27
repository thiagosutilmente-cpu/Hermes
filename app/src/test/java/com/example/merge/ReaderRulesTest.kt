package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regras remotas do leitor (build 3.2.5):
 * - equivalência: a regra remota v1 (documento-semente) se comporta IGUAL à
 *   embutida — mesma bateria de telas, mesmos resultados;
 * - juiz de endereço das regras == BrazilianStreetAddress da v1;
 * - rejeição: documento adulterado/malformado é descartado por inteiro;
 * - fallback: regra inválida/revogada nunca desbanca a embutida;
 * - R1 (modo duplo): cartão como nó único mesclado extrai igual ao cartão em
 *   filhos separados, e o modo fica registrado no resultado.
 */
class ReaderRulesTest {

    private val pkg99 = "com.taxis99.driver"
    private val appName = "99"

    private fun node(text: String? = null, vararg children: TextTreeNode) =
        TextTreeNode(text, children.toList())

    private fun card(vararg texts: String): TextTreeNode =
        node(null, *texts.map { node(it) }.toTypedArray())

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
    private val variantCard = arrayOf(
        "Entrega Food", "R$ 25,90", "4,2 km", "Padaria Pão Dourado",
        "Rua das Flores, 123, Centro", "Avenida Paulista, 1000, Bela Vista",
        "Pegar pedido"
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

    private val builtinReader = ListScreenReader(ReaderRules.builtin99())
    private val remoteReader = ListScreenReader(
        ReaderRulesCodec.parse(ReaderRules.SEED_JSON) ?: error("seed deveria parsear")
    )

    // ---------------- equivalência regra remota v1 x embutida ----------------

    @Test
    fun seedParsesAndEqualsBuiltin() {
        val parsed = ReaderRulesCodec.parse(ReaderRules.SEED_JSON)
        assertNotNull(parsed)
        assertEquals(ReaderRules.builtin99(), parsed)
    }

    @Test
    fun remoteV1ClassifiesIdenticalToBuiltin() {
        val screens: List<List<String>> = listOf(
            classicListTexts(classicCardA),
            classicListTexts(classicCardA, classicCardB),
            variantCard.toList(),
            listOf("Solicitações", "Corridas", "Entregas"),
            listOf("Ganhos de hoje", "R$ 152,40", "Saldo", "Extrato"),
            listOf("Entrega Food", "R$ 14,78", "6,8 km", "Aceitar este pedido")
        )
        for (texts in screens) {
            val a = builtinReader.classifyScreen(pkg99, texts)
            val b = remoteReader.classifyScreen(pkg99, texts)
            assertEquals("gate divergiu em $texts", a, b)
        }
    }

    @Test
    fun remoteV1ExtractsIdenticalToBuiltin() {
        val tree = classicListTree(card(*classicCardA), card(*classicCardB))
        val a = builtinReader.extract(tree, ListScreenKind.CLASSIC_99, pkg99, appName)
        val b = remoteReader.extract(tree, ListScreenKind.CLASSIC_99, pkg99, appName)
        // Projeções sem id/timestamp (únicos por instância): o resto tem que ser idêntico.
        fun obsProjection(r: ListExtractionResult) = r.observed.map {
            listOf(it.appName, it.restaurantName, it.value, it.distanceKm, it.dropoffAddress, it.screenKind, it.mode)
        }
        fun offerProjection(r: ListExtractionResult) = r.mergeable.map {
            listOf(it.appName, it.restaurantName, it.pickupAddress, it.dropoffAddress, it.value, it.distanceKm, it.actionText)
        }
        assertEquals(offerProjection(a), offerProjection(b))
        assertEquals(obsProjection(a), obsProjection(b))
        assertEquals(a.cardModes, b.cardModes)
        assertEquals(2, b.observed.size)
        assertEquals(14.78, b.observed[0].value, 0.001)
        assertEquals(10.34, b.observed[1].value, 0.001)
    }

    @Test
    fun addressJudgeMatchesLegacyBrazilianStreetAddress() {
        val cases = listOf(
            "Rua Engenheiro Guaracy Torres, 1143, Jardim Shangrilá",
            "R. Oscar Mariano da Silva, 137, Vila Robertina",
            "Avenida Paulista, 1000, Bela Vista",
            "Av. Jacú-Pêssego, 500, Itaquera",
            "Alameda Santos, 45, Cerqueira César",
            "Al. das Palmeiras, 900",
            "Travessa do Comércio, 12, Centro",
            "Tv. São Jorge, 33",
            "Praça da Sé, 100, Sé",
            "Rodovia Anhanguera, km 28",
            "Estrada do M'Boi Mirim, 4500",
            "Largo do Machado, 29",
            "Viela das Flores, 7",
            "Rua das Flores 123",
            "Casa do tempero brasileiro",
            "Pizzaria Express Rainha",
            "Rua Sem Número, Centro",
            "R$ 14,78",
            "6,8 km",
            "Entrega em 25 min",
            "Rua Curta, 1",
            ""
        )
        for (c in cases) {
            assertEquals(
                "juiz divergiu em '$c'",
                BrazilianStreetAddress.isFullAddress(c),
                builtinReader.isFullAddress(c)
            )
            assertEquals(
                "juiz remoto divergiu em '$c'",
                BrazilianStreetAddress.isFullAddress(c),
                remoteReader.isFullAddress(c)
            )
        }
    }

    // ---------------- rejeição de documento inválido ----------------

    private fun tampered(transform: (String) -> String): String =
        transform(ReaderRules.SEED_JSON)

    @Test
    fun rejectsExtraField() {
        val doc = tampered { it.replace("\"revoked\": false", "\"revoked\": false, \"extra\": 1") }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    @Test
    fun rejectsWrongType() {
        val doc = tampered { it.replace("\"max_texts\": 30", "\"max_texts\": \"30\"") }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    @Test
    fun rejectsGiantString() {
        val doc = tampered {
            it.replace("\"tab_marker\": \"entregas\"", "\"tab_marker\": \"" + "x".repeat(500) + "\"")
        }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    @Test
    fun rejectsOversizedDocument() {
        val doc = tampered { it + " ".repeat(ReaderRulesCodec.MAX_DOC_CHARS) }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    @Test
    fun rejectsBrokenRegex() {
        val doc = tampered { it.replace("([0-9]+[.,]?[0-9]*)", "([0-9]+[.,]?[0-9]*") }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    @Test
    fun rejectsWrongAppAndBadVersion() {
        assertNull(ReaderRulesCodec.parse(tampered { it.replace("\"app\": \"99\"", "\"app\": \"ifood\"") }))
        assertNull(ReaderRulesCodec.parse(tampered { it.replace("\"version\": \"list99-v1\"", "\"version\": \"v1\"") }))
        assertNull(ReaderRulesCodec.parse(tampered { it.replace("\"version\": \"list99-v1\"", "\"version\": \"list99-v1; drop\"") }))
    }

    @Test
    fun rejectsClassicAnchorOutsideAnchors() {
        val doc = tampered {
            it.replace(
                "\"anchors\": [\"aceitar este pedido\", \"pegar pedido\", \"aceitar pedido\"]",
                "\"anchors\": [\"pegar pedido\", \"aceitar pedido\"]"
            )
        }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    @Test
    fun rejectsUnknownValuePick() {
        val doc = tampered { it.replace("\"value_pick\": \"max_non_bonus\"", "\"value_pick\": \"first\"") }
        assertNull(ReaderRulesCodec.parse(doc))
    }

    // ---------------- fallback / kill switch ----------------

    @Test
    fun revokedRuleIsRefusedByFacade() {
        val doc = tampered { it.replace("\"revoked\": false", "\"revoked\": true") }
        val parsed = ReaderRulesCodec.parse(doc)
        assertNotNull(parsed) // o documento é válido; quem recusa é a fachada
        assertFalse(ListScreenRead99.installRemote(parsed!!))
        ListScreenRead99.useBuiltin()
        assertEquals("list99-v1", ListScreenRead99.activeRulesVersion())
        assertEquals(ListScreenRead99.Source.BUILTIN, ListScreenRead99.source)
    }

    @Test
    fun remoteRuleDrivesBehaviorAndBuiltinRestores() {
        // v2 fictícia: o marcador da aba muda ("Entregas" -> "Entregas Expressas").
        // Aba e cabeçalho vêm SÓ das regras (o offerMarker de código não os cobre),
        // então a tela antiga tem que parar de casar — prova de que a regra manda.
        val v2 = tampered {
            it.replace("\"version\": \"list99-v1\"", "\"version\": \"list99-v2\"")
                .replace("\"tab_marker\": \"entregas\"", "\"tab_marker\": \"entregas expressas\"")
                .replace(
                    "\"non_name_markers\": [\"solicitacoes\", \"corridas\", \"entregas\", \"entrega food\", \"99food\"]",
                    "\"non_name_markers\": [\"solicitacoes\", \"corridas\", \"entregas expressas\", \"entrega food\", \"99food\"]"
                )
        }
        val rulesV2 = ReaderRulesCodec.parse(v2)
        assertNotNull(rulesV2)
        assertTrue(ListScreenRead99.installRemote(rulesV2!!))
        try {
            assertEquals("list99-v2", ListScreenRead99.activeRulesVersion())
            val gateOld = ListScreenRead99.classifyScreen(pkg99, classicListTexts(classicCardA))
            assertFalse("com a aba renomeada pela regra, a tela antiga não pode casar", gateOld.isList)
            val newScreenTexts = listOf("Solicitações", "Corridas", "Entregas Expressas") +
                classicCardA.toList()
            val gateNew = ListScreenRead99.classifyScreen(pkg99, newScreenTexts)
            assertTrue("a tela com a aba nova casa pela regra remota", gateNew.isList)
        } finally {
            ListScreenRead99.useBuiltin()
        }
        val gateBack = ListScreenRead99.classifyScreen(pkg99, classicListTexts(classicCardA))
        assertTrue("voltando à embutida, a tela clássica casa de novo", gateBack.isList)
    }

    // ---------------- R1: modo duplo ----------------

    private val mergedBlobA =
        "Entrega Food R$ 14,78 inclui R$ 3,00 de bônus 6,8 km Casa do tempero brasileiro " +
            "Rua Engenheiro Guaracy Torres, 1143, Jardim Shangrilá Aceitar este pedido"

    private fun mergedListTree(blob: String): TextTreeNode =
        node(
            null,
            node("Solicitações"),
            node(null, node("Corridas"), node("Entregas")),
            node(blob)
        )

    @Test
    fun mergedNodeCardExtractsLikeSeparateChildren() {
        val texts = listOf("Solicitações", "Corridas", "Entregas", mergedBlobA)
        val gate = builtinReader.classifyScreen(pkg99, texts)
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.CLASSIC_99, gate.kind)

        val result = builtinReader.extract(mergedListTree(mergedBlobA), gate.kind!!, pkg99, appName)
        assertEquals(0, result.mergeable.size)
        assertEquals(1, result.observed.size)
        val obs = result.observed[0]
        assertEquals(14.78, obs.value, 0.001) // bônus de 3,00 NUNCA vira valor
        assertEquals(6.8, obs.distanceKm, 0.001)
        assertEquals("Casa do tempero brasileiro", obs.restaurantName)
        assertEquals("Rua Engenheiro Guaracy Torres, 1143, Jardim Shangrilá", obs.dropoffAddress)
        assertEquals(CardMode.MERGED_NODE, obs.mode)
        assertEquals(listOf(CardMode.MERGED_NODE), result.cardModes)
    }

    @Test
    fun mergedVariantCardWithTwoAddressesBecomesMergeable() {
        val blob = "Entrega Food R$ 25,90 4,2 km Padaria Pão Dourado " +
            "Rua das Flores, 123, Centro Avenida Paulista, 1000, Bela Vista Pegar pedido"
        val gate = builtinReader.classifyScreen(pkg99, listOf(blob))
        assertTrue(gate.isList)
        assertEquals(ListScreenKind.VARIANT_99, gate.kind)

        val tree = node(null, node(blob))
        val result = builtinReader.extract(tree, gate.kind!!, pkg99, appName)
        assertEquals(1, result.mergeable.size)
        assertEquals(0, result.observed.size)
        val offer = result.mergeable[0]
        assertEquals("Rua das Flores, 123, Centro", offer.pickupAddress)
        assertEquals("Avenida Paulista, 1000, Bela Vista", offer.dropoffAddress)
        assertEquals(25.90, offer.value, 0.001)
        assertEquals(listOf(CardMode.MERGED_NODE), result.cardModes)
    }

    @Test
    fun mixedTreeExtractsBothModesWithoutCrossContamination() {
        val tree = node(
            null,
            node("Solicitações"),
            node(null, node("Corridas"), node("Entregas")),
            card(*classicCardB),
            node(mergedBlobA)
        )
        val result = builtinReader.extract(tree, ListScreenKind.CLASSIC_99, pkg99, appName)
        assertEquals(2, result.observed.size)
        val byValue = result.observed.associateBy { it.value }
        assertEquals(CardMode.SEPARATE_CHILDREN, byValue[10.34]?.mode)
        assertEquals(CardMode.MERGED_NODE, byValue[14.78]?.mode)
        assertEquals(6.5, byValue[10.34]?.distanceKm ?: 0.0, 0.001)
        assertEquals(6.8, byValue[14.78]?.distanceKm ?: 0.0, 0.001)
        assertTrue(result.cardModes.contains(CardMode.SEPARATE_CHILDREN))
        assertTrue(result.cardModes.contains(CardMode.MERGED_NODE))
    }

    @Test
    fun mergedNodeWithoutGateStaysSilent() {
        // Cartão mesclado fora da tela de lista (sem cabeçalho): o portão manda.
        val texts = listOf(mergedBlobA)
        val gate = builtinReader.classifyScreen(pkg99, texts)
        assertFalse(gate.isList)
    }
}
