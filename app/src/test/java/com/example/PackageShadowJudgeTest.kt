package com.example

import com.example.merge.packageshadow.CargoType
import com.example.merge.packageshadow.PackagePostAcceptContract
import com.example.merge.packageshadow.PackageRoute
import com.example.merge.packageshadow.PackageRouteReading
import com.example.merge.packageshadow.PackageShadowConfig
import com.example.merge.packageshadow.PackageShadowDiaryEventFactory
import com.example.merge.packageshadow.PackageShadowJudge
import com.example.merge.packageshadow.PackageStop
import com.example.merge.packageshadow.PackageStopReading
import com.example.merge.packageshadow.PackageVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Porte das suites aprovadas do modulo em sombra (Python, revisao tecnica
 * 30/12/2026: base 14/14, adversariais 16/16, probes 7/7) para a trilha de
 * pacotes DENTRO do app, em sombra. Coordenadas ficticias em grade.
 */
class PackageShadowJudgeTest {

    private fun p(lat: Double, lon: Double) = PackageStop("pickup", lat, lon)
    private fun d(lat: Double, lon: Double) = PackageStop("delivery", lat, lon)

    private val anchor = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.0, 0.0), d(0.04, 0.0)))
    private val cand = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.01, 0.001), d(0.03, 0.001)))
    private val anchorFood = PackageRoute("ifood", "food", CargoType.FOOD, listOf(p(0.0, 0.0), d(0.02, 0.0)))
    private val candPkg = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.005, 0.0005), d(0.015, 0.0005)))

    // ---- base (fixtures da fatia 1) ----
    @Test fun pkgXPkgCompativel() {
        assertEquals(PackageVerdict.COMPATIBLE, PackageShadowJudge.judgePostAccept(anchor, cand).verdict)
    }
    @Test fun pkgXFoodCompativel() {
        assertEquals(PackageVerdict.COMPATIBLE, PackageShadowJudge.judgePostAccept(anchorFood, candPkg).verdict)
    }
    @Test fun pkgXFoodEstouraRelogio() {
        val far = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.01, 0.016), d(0.02, 0.016)))
        val r = PackageShadowJudge.judgePostAccept(anchorFood, far)
        assertEquals(PackageVerdict.REJECTED, r.verdict)
        assertTrue(r.reasons.any { it.startsWith("clock") || it.startsWith("deviation") })
    }
    @Test fun ancoraIncertaSilencio() {
        val u = anchor.copy(certain = false)
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgePostAccept(u, cand).verdict)
    }
    @Test fun noveNoveSempreRejeitadoNestaFatia() {
        val a99 = PackageRoute("99", "99entrega", CargoType.PACKAGE, listOf(p(0.0, 0.0), d(0.04, 0.0)))
        val r = PackageShadowJudge.judgePostAccept(a99, cand)
        assertEquals(PackageVerdict.REJECTED, r.verdict)
        assertTrue("conservative_99_342_no_optin" in r.reasons)
        val c99 = PackageRoute("99", "99entrega", CargoType.PACKAGE, listOf(p(0.01, 0.001), d(0.03, 0.001)))
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, c99).verdict)
    }
    @Test fun semFlagDeOptInNoConfig() {
        val fields = PackageShadowConfig::class.java.declaredFields.map { it.name }
        assertTrue(fields.none { it.contains("opt", ignoreCase = true) })
    }
    @Test fun tetoTotal5() {
        val big = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.0, 0.0), d(0.01, 0.0), d(0.02, 0.0)))
        val bigC = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.005, 0.0), d(0.015, 0.0), d(0.025, 0.0)))
        val r = PackageShadowJudge.judgePostAccept(big, bigC)
        assertEquals(PackageVerdict.REJECTED, r.verdict)
        assertTrue(r.reasons.any { it.startsWith("cap_") })
    }
    @Test fun tetoColetas2() {
        val a2 = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.0, 0.0), p(0.01, 0.0), d(0.03, 0.0)))
        val c1 = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.015, 0.0), d(0.025, 0.0)))
        val r = PackageShadowJudge.judgePostAccept(a2, c1)
        assertEquals(PackageVerdict.REJECTED, r.verdict)
        assertTrue(r.reasons.any { it.startsWith("cap_pickups") })
    }
    @Test fun fronteiraTotal5Cabe() {
        val a = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.0, 0.0), d(0.02, 0.0), d(0.04, 0.0)))
        val c = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.01, 0.0005), d(0.03, 0.0005)))
        assertEquals(PackageVerdict.COMPATIBLE, PackageShadowJudge.judgePostAccept(a, c).verdict)
    }
    @Test fun desvioAcimaDoAssinante() {
        val dev = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.0, 0.05), d(0.04, 0.05)))
        val r = PackageShadowJudge.judgePostAccept(anchor, dev)
        assertEquals(PackageVerdict.REJECTED, r.verdict)
        assertTrue(r.reasons.any { it.startsWith("deviation") })
    }
    @Test fun mesmoAppFora() {
        val same = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.01, 0.0), d(0.03, 0.0)))
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, same).verdict)
    }
    @Test fun venenoLongeNuncaCabe() {
        val dev = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.0, 0.05), d(0.04, 0.05)))
        val cfg = PackageShadowConfig(packageSlackMin = 600.0)
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, dev, cfg).verdict)
    }
    @Test fun relogioPuroPortas() {
        val c2 = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.005, 0.0005), p(0.01, 0.0005), d(0.015, 0.0005)))
        val cfg = PackageShadowConfig(maxPickups = 3)
        val r = PackageShadowJudge.judgePostAccept(anchorFood, c2, cfg)
        assertEquals(PackageVerdict.REJECTED, r.verdict)
        assertTrue(r.reasons.any { it.startsWith("clock") })
    }

    // ---- adversariais (revisao tecnica) ----
    @Test fun candidataVaziaRejeita() {
        val empty = PackageRoute("ifood", "package", CargoType.PACKAGE, emptyList())
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, empty).verdict)
    }
    @Test fun candidataSoEntregaRejeita() {
        val only = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(d(0.02, 0.0)))
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, only).verdict)
    }
    @Test fun candidataSoColetaRejeita() {
        val only = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.02, 0.0)))
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, only).verdict)
    }
    @Test fun ancoraVaziaSilencio() {
        val empty = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, emptyList())
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgePostAccept(empty, cand).verdict)
    }
    @Test fun ancoraSemEntregaSilencio() {
        val noDelivery = PackageRoute("uber", "flash_moto", CargoType.PACKAGE, listOf(p(0.0, 0.0), p(0.01, 0.0)))
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgePostAccept(noDelivery, cand).verdict)
    }
    @Test fun passageiroFora() {
        val pass = PackageRoute("uber", "uberx_passenger", CargoType.PACKAGE, listOf(p(0.01, 0.001), d(0.03, 0.001)))
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, pass).verdict)
    }
    @Test fun keetaSilencio() {
        val k = PackageRoute("keeta", "package", CargoType.PACKAGE, listOf(p(0.01, 0.001), d(0.03, 0.001)))
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgePostAccept(anchor, k).verdict)
    }
    @Test fun paradaDesconhecidaRejeita() {
        val unk = PackageRoute("ifood", "package", CargoType.PACKAGE,
            listOf(PackageStop("passenger_pickup", 0.01, 0.001), d(0.03, 0.001)))
        assertEquals(PackageVerdict.REJECTED, PackageShadowJudge.judgePostAccept(anchor, unk).verdict)
    }

    // ---- re-leituras (correcao 3 do Claude) ----
    @Test fun semLeiturasSilencio() {
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgeWithRereads(emptyList()).verdict)
    }
    @Test fun incertezaPersistenteSilencio() {
        val u = anchor.copy(certain = false)
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgeWithRereads(listOf(anchor to cand, u to cand)).verdict)
    }
    @Test fun ancoraMudaEntreLeiturasSilencio() {
        val moved = anchor.copy(stops = listOf(p(0.0, 0.0), d(0.05, 0.0)))
        assertEquals(PackageVerdict.SILENCE, PackageShadowJudge.judgeWithRereads(listOf(anchor to cand, moved to cand)).verdict)
    }
    @Test fun leiturasEstaveisJulgam() {
        assertEquals(PackageVerdict.COMPATIBLE, PackageShadowJudge.judgeWithRereads(listOf(anchor to cand, anchor to cand)).verdict)
    }

    // ---- contrato do leitor + diario ----
    @Test fun contratoSemCoordenadaSilencio() {
        val reading = PackageRouteReading("uber", "flash_moto", CargoType.PACKAGE,
            listOf(PackageStopReading("pickup", null, null), PackageStopReading("delivery", 0.04, 0.0)), certain = true)
        val candR = PackageRouteReading("ifood", "package", CargoType.PACKAGE,
            listOf(PackageStopReading("pickup", 0.01, 0.001), PackageStopReading("delivery", 0.03, 0.001)), certain = true)
        assertEquals(PackageVerdict.SILENCE, PackagePostAcceptContract.judgeReadings(reading, candR).verdict)
    }
    @Test fun contratoCompletoJulga() {
        val a = PackageRouteReading("uber", "flash_moto", CargoType.PACKAGE,
            listOf(PackageStopReading("pickup", 0.0, 0.0), PackageStopReading("delivery", 0.04, 0.0)), certain = true)
        val c = PackageRouteReading("ifood", "package", CargoType.PACKAGE,
            listOf(PackageStopReading("pickup", 0.01, 0.001), PackageStopReading("delivery", 0.03, 0.001)), certain = true)
        assertEquals(PackageVerdict.COMPATIBLE, PackagePostAcceptContract.judgeReadings(a, c).verdict)
    }
    @Test fun contratoProdutoDesconhecidoSilencio() {
        val a = PackageRouteReading("uber", "produto_novo", CargoType.PACKAGE,
            listOf(PackageStopReading("pickup", 0.0, 0.0), PackageStopReading("delivery", 0.04, 0.0)), certain = true)
        val c = PackageRouteReading("ifood", "package", CargoType.PACKAGE,
            listOf(PackageStopReading("pickup", 0.01, 0.001), PackageStopReading("delivery", 0.03, 0.001)), certain = true)
        assertEquals(PackageVerdict.SILENCE, PackagePostAcceptContract.judgeReadings(a, c).verdict)
    }
    @Test fun diarioEventoValidoSoCodigos() {
        val r = PackageShadowJudge.judgePostAccept(anchor, cand)
        val ev = PackageShadowDiaryEventFactory.eventFor("pkg-shadow-1", 1_700_000_000_000L, "uber", r)
        assertNotNull(ev.toJsonOrNull())
        assertEquals("package_shadow_judged", ev.code)
        assertEquals("within_caps_deviation_and_clock", ev.reason)
    }
    @Test fun diarioSilencioCodigoProprio() {
        val r = PackageShadowJudge.judgePostAccept(anchor.copy(certain = false), cand)
        val ev = PackageShadowDiaryEventFactory.eventFor("pkg-shadow-2", 1_700_000_000_000L, "uber", r)
        assertNotNull(ev.toJsonOrNull())
        assertEquals("package_shadow_silence", ev.code)
    }
    @Test fun diarioMotivoComDoisPontosViraCodigo() {
        val dev = PackageRoute("ifood", "package", CargoType.PACKAGE, listOf(p(0.0, 0.05), d(0.04, 0.05)))
        val r = PackageShadowJudge.judgePostAccept(anchor, dev)
        val ev = PackageShadowDiaryEventFactory.eventFor("pkg-shadow-3", 1_700_000_000_000L, "uber", r)
        assertNotNull(ev.toJsonOrNull())
        assertEquals("deviation", ev.reason)
    }
}
