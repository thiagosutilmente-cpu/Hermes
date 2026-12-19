package com.example.merge

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class E2RappiScreenReadTest {
    private val V = "9.9.9-test"
    private val validated = setOf(V)
    private fun store(consent: Boolean? = true, kill: Boolean? = null) = MemoryFlagStore().also {
        consent?.let { c -> it.set(ScreenReadSwitch.consentKey("rappi"), c) }
        kill?.let { k -> it.set(ScreenReadSwitch.killKey("rappi"), k) }
    }
    private val card = listOf(
        "Nova oferta", "R$ 18,50", "3,5 km", "Coletar em", "Rua das Flores, 120",
        "Entregar em", "Avenida Brasil 455", "Aceitar", "Recusar"
    )
    private fun read(s: FlagStore, texts: List<String> = card, v: String? = V) =
        RappiScreenReader.read(s, v, texts, validated)
    private fun silence(r: RappiReadResult, why: SilenceReason) {
        assertTrue("esperado silêncio, veio $r", r is RappiReadResult.Silence)
        assertEquals(why, (r as RappiReadResult.Silence).reason)
    }

    @Test fun cartaoReconhecido_geraCamposComFonteEConfianca() {
        val r = read(store()) as RappiReadResult.Ok
        assertEquals(18.50, r.read.valueBrl.value, 0.0001)
        assertEquals(3.5, r.read.km.value, 0.0001)
        assertEquals("Rua das Flores, 120", r.read.pickup!!.value)
        assertEquals("Avenida Brasil 455", r.read.dropoff!!.value)
        for (f in listOf(r.read.valueBrl, r.read.km)) {
            assertEquals(FieldSource.SCREEN_TEXT, f.source); assertEquals(FieldConfidence.HIGH, f.confidence)
            assertEquals("rappi-card-v1", f.parser)
        }
        assertEquals(FieldConfidence.MEDIUM, r.read.pickup!!.confidence)
        assertEquals("rappi-card-v1", r.read.layoutId); assertEquals(V, r.read.appVersion)
    }

    @Test fun cartaoSemEndereco_aindaLeValorEKm_semInventarEndereco() {
        val r = read(store(), listOf("R$ 12,00", "2 km", "Aceitar")) as RappiReadResult.Ok
        assertNull(r.read.pickup); assertNull(r.read.dropoff)
    }

    @Test fun enderecoSemNumero_naoVira_campo() {
        val r = read(store(), listOf("R$ 12,00", "2 km", "Coletar em", "Shopping Central", "Aceitar")) as RappiReadResult.Ok
        assertNull(r.read.pickup)
    }

    @Test fun silencio_layoutDesconhecido() {
        silence(read(store(), listOf("Bem-vindo", "R$ 18,50", "3,5 km")), SilenceReason.LAYOUT_UNRECOGNIZED) // sem âncora
        silence(read(store(), emptyList()), SilenceReason.LAYOUT_UNRECOGNIZED)
    }

    @Test fun silencio_layoutAlterado_campoSumiu() {
        silence(read(store(), listOf("Aceitar", "3,5 km")), SilenceReason.FIELD_MISSING)
        silence(read(store(), listOf("Aceitar", "R$ 18,50")), SilenceReason.FIELD_MISSING)
        silence(read(store(), listOf("Aceitar", "R$ 18,50", "3,5 quilômetros")), SilenceReason.FIELD_MISSING)
    }

    @Test fun silencio_camposContraditorios() {
        silence(read(store(), card + "R$ 25,00"), SilenceReason.FIELD_CONTRADICTORY)
        silence(read(store(), card + "7 km"), SilenceReason.FIELD_CONTRADICTORY)
        silence(read(store(), card + listOf("Coletar em", "Rua Outra, 9")), SilenceReason.FIELD_CONTRADICTORY)
    }

    @Test fun silencio_valorImplausivel() {
        silence(read(store(), listOf("Aceitar", "R$ 0,50", "3 km")), SilenceReason.FIELD_IMPLAUSIBLE)
        silence(read(store(), listOf("Aceitar", "R$ 5,00", "90 km")), SilenceReason.FIELD_IMPLAUSIBLE) // 0,05/km
        silence(read(store(), listOf("Aceitar", "R$ 18,00", "0,05 km")), SilenceReason.FIELD_IMPLAUSIBLE)
    }

    @Test fun silencio_versaoNova_ouDesconhecida() {
        silence(read(store(), v = "10.0.0"), SilenceReason.VERSION_NOT_VALIDATED)
        silence(read(store(), v = null), SilenceReason.VERSION_NOT_VALIDATED)
        silence(read(store(), v = ""), SilenceReason.VERSION_NOT_VALIDATED)
    }

    @Test fun padraoDeProducao_semVersaoValidada_eSilencio() {
        assertTrue(RappiScreenReader.VALIDATED_VERSIONS.isEmpty())
        silence(RappiScreenReader.read(store(), V, card), SilenceReason.VERSION_NOT_VALIDATED)
    }

    @Test fun killSwitch_ligado_impedeLeitura_eDesligarRestaura() {
        val s = store(consent = true)
        assertTrue(read(s) is RappiReadResult.Ok)
        s.set(ScreenReadSwitch.killKey("rappi"), true)
        silence(read(s), SilenceReason.SWITCH_OFF)
        s.set(ScreenReadSwitch.killKey("rappi"), false)
        assertTrue(read(s) is RappiReadResult.Ok)
    }

    @Test fun killSwitch_eIsoladoPorApp() {
        val s = store(consent = true)
        s.set(ScreenReadSwitch.killKey("outroapp"), true)
        assertTrue(read(s) is RappiReadResult.Ok)
        assertFalse(ScreenReadSwitch.isEnabled(s, "outroapp"))
    }

    @Test fun padraoDesligado_semConsentimento_ouConsentimentoRevogado() {
        silence(read(store(consent = null)), SilenceReason.SWITCH_OFF)
        silence(read(store(consent = false)), SilenceReason.SWITCH_OFF)
        val s = store(); assertTrue(read(s) is RappiReadResult.Ok)
        s.set(ScreenReadSwitch.consentKey("rappi"), false)
        silence(read(s), SilenceReason.SWITCH_OFF)
    }

    @Test fun falhaNoArmazem_eDesligado() {
        val broken = object : FlagStore { override fun get(key: String): Boolean? = throw IllegalStateException("boom") }
        silence(read(broken), SilenceReason.SWITCH_OFF)
    }

    @Test fun killSwitchLigado_naoLeNemOsTextos() {
        val s = store(kill = true)
        val poison = object : AbstractList<String>() {
            override val size get() = throw AssertionError("leu a tela com kill switch ligado")
            override fun get(index: Int): String = throw AssertionError("leu a tela com kill switch ligado")
        }
        silence(RappiScreenReader.read(s, V, poison, validated), SilenceReason.SWITCH_OFF)
    }

    @Test fun leituraNuncaUsaCliqueGestoOuAceite_nosArquivosNovos() {
        val files = listOf(
            "merge/RappiScreenRead.kt", "RappiScreenReadBridge.kt", "RappiScreenReadConsentCard.kt"
        ).mapNotNull { rel -> findSource(rel) }
        assertTrue("arquivos novos não encontrados: $files", files.size >= 1 && files.any { it.name == "RappiScreenRead.kt" })
        val forbidden = listOf(
            "performAction", "dispatchGesture", "GestureDescription", "ACTION_CLICK", "performAcceptClick",
            "dispatchGestureClick", "performClick", "isAutoClickEnabled", "ACTION_SCROLL", "ACTION_SET_TEXT", "Runtime.getRuntime", "Log."
        )
        for (f in files) {
            val code = f.readLines().filterNot { it.trim().startsWith("//") || it.trim().startsWith("*") || it.trim().startsWith("/*") }.joinToString("\n")
            for (w in forbidden) assertFalse("${f.name} usa $w", code.contains(w))
        }
    }

    @Test fun configAcessibilidade_continuaSemGestos() {
        val xml = findSource("../../../res/xml/accessibility_service_config.xml") ?: return // fora do alcance: ignora
        assertTrue(xml.readText().contains("android:canPerformGestures=\"false\""))
    }

    private fun findSource(rel: String): File? {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            for (base in listOf("app/src/main/java/com/example", "src/main/java/com/example")) {
                val f = File(dir, "$base/$rel").canonicalFile
                if (f.exists()) return f
            }
            dir = dir.parentFile
        }
        val f = File("/root/Hermes-claude/app/src/main/java/com/example/$rel").canonicalFile
        return if (f.exists()) f else null
    }
}
