package com.example.simlab

import android.content.ContextWrapper
import com.example.DeepOrderPoolMergingEngine
import com.example.MergedDeliveryCombo
import com.example.ScreenPoolOffer
import com.example.merge.GeoPoint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * LABORATÓRIO — replay pelo motor de POOL real (DeepOrderPoolMergingEngine),
 * o motor por trás da tela Mesclagens e dos alertas de combo.
 *
 * AVISO DE FIDELIDADE (JVM): `android.location.Location.distanceBetween` é um
 * stub em teste unitário (retorna 0), o que zera os portões geodésicos
 * preliminares e parte da matemática de tour DENTRO de evaluatePair. Já o
 * desvio final do combo vem de HaversineGeoDeviationCalculator (matemática
 * pura) e os portões de score/desvio sobre ele são reais. Por isso este
 * replay classifica os combos produzidos com o ORÁCULO do laboratório
 * (haversine puro) e trata os campos internos de tour/lucro do motor como
 * distorcidos em JVM — cada métrica abaixo diz de qual dos dois ela veio.
 * Em aparelho, distanceBetween é real; a distorção é do ambiente de teste,
 * não do motor. O que NÃO depende de distância — retenção, expiração,
 * contagem de valor — é fiel em qualquer ambiente.
 */
class SimLabPoolTest {

    private val fakeContext = object : ContextWrapper(null) {
        override fun getApplicationContext(): android.content.Context = this
    }
    private val engine: DeepOrderPoolMergingEngine by lazy { DeepOrderPoolMergingEngine.getInstance(fakeContext) }

    @Before fun setUp() {
        engine.addressResolverOverride = null
        engine.toggleHoldMode(true)
        engine.clearPool()
        Thread.sleep(400) // deixa um recálculo assíncrono pendente morrer antes de limpar de novo
        engine.clearPool()
    }

    @After fun tearDown() {
        engine.addressResolverOverride = null
        engine.toggleHoldMode(true)
        engine.clearPool()
    }

    private fun offer(
        tag: String, app: String, pkg: String, value: Double,
        pickup: GeoPoint, dropoff: GeoPoint, declaredKm: Double,
        timestamp: Long = System.currentTimeMillis()
    ) = ScreenPoolOffer(
        appName = app, packageName = pkg,
        restaurantName = "Loja $tag",
        pickupAddress = "Rua Sintética $tag, 100 - Centro",
        dropoffAddress = "Rua Sintética $tag, 900 - Centro",
        value = value, distanceKm = declaredKm,
        pickupLat = pickup.lat, pickupLng = pickup.lng,
        dropoffLat = dropoff.lat, dropoffLng = dropoff.lng,
        timestamp = timestamp
    )

    private fun waitForCombos(timeoutMs: Long): List<MergedDeliveryCombo> {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val combos = engine.rankedCombos.value
            if (combos.isNotEmpty()) return combos
            Thread.sleep(40)
        }
        return engine.rankedCombos.value
    }

    /** Janela de vida presumida por app para ofertas de pool (premissas T1, rotuladas). */
    private fun assumedLifetimeSec(app: String): Int = when (app) {
        "Uber" -> 15; "99" -> 30; "iFood" -> 84; "Rappi" -> 20; "Keeta" -> 45; else -> 30
    }

    /** Oráculo de pool (haversine puro): classifica um combo produzido pelo motor. */
    private fun classify(combo: MergedDeliveryCombo, nowMs: Long): String {
        val o1 = combo.primaryOffer; val o2 = combo.secondaryOffer
        val alive1 = nowMs - o1.timestamp <= assumedLifetimeSec(o1.appName) * 1000L
        val alive2 = nowMs - o2.timestamp <= assumedLifetimeSec(o2.appName) * 1000L
        fun p(lat: Double, lng: Double) = GeoPoint(lat, lng)
        val c1 = p(o1.pickupLat, o1.pickupLng); val e1 = p(o1.dropoffLat, o1.dropoffLng)
        val c2 = p(o2.pickupLat, o2.pickupLng); val e2 = p(o2.dropoffLat, o2.dropoffLng)
        val tourFifo = c1.distanceKmTo(c2) * 1.3 + c2.distanceKmTo(e1) * 1.3 + e1.distanceKmTo(e2) * 1.3
        val tourLifo = c1.distanceKmTo(c2) * 1.3 + c2.distanceKmTo(e2) * 1.3 + e2.distanceKmTo(e1) * 1.3
        val tour = minOf(tourFifo, tourLifo)
        val extraKm = maxOf(0.0, tour - maxOf(o1.distanceKm, o2.distanceKm))
        val net41 = (o1.value + o2.value) - 0.41 * tour
        return when {
            !alive1 || !alive2 ->
                "FALSA DURA — combo com oferta morta (viva1=$alive1 viva2=$alive2; idades ${(nowMs - o1.timestamp) / 1000}s/${(nowMs - o2.timestamp) / 1000}s vs janelas ${assumedLifetimeSec(o1.appName)}s/${assumedLifetimeSec(o2.appName)}s)"
            net41 <= 0.0 -> "FALSA DE SÍNTESE — líquido com custo E5 <= 0 (tour oráculo ${Oracle.fmt(tour)} km, líquido R$ ${Oracle.fmt(net41)})"
            extraKm > 2.2 -> "FALSA DE SÍNTESE — desvio do oráculo ${Oracle.fmt(extraKm)} km acima do portão de 2,2 km"
            else -> "BOA — vivas, desvio oráculo ${Oracle.fmt(extraKm)} km, líquido E5 R$ ${Oracle.fmt(net41)}"
        }
    }

    @Test
    fun poolParDoCorredorELatencia() {
        val sb = StringBuilder("### Motor de pool — par do corredor (iFood + 99 alinhados)\n\n")
        val pos = SimCity.CENTER
        val drop = SimCity.bearingPt(pos, 0.0, 2.6)
        val o1 = offer("COR1", "iFood", "br.com.ifood.driver", 18.0, pos, drop, 3.4)
        val o2 = offer("COR2", "99", "com.taxis99", 15.0,
            SimCity.bearingPt(pos, 90.0, 0.4), SimCity.bearingPt(drop, 90.0, 0.5), 3.1)
        val t0 = System.currentTimeMillis()
        engine.ingestPoolOffers("iFood", listOf(o1))
        engine.ingestPoolOffers("99", listOf(o2))
        val combos = waitForCombos(8_000)
        val latencyMs = System.currentTimeMillis() - t0
        sb.appendLine("- Par alinhado ingerido; combos produzidos: ${combos.size}; latência ingestão->combo ≈ ${latencyMs} ms (inclui polling de 40 ms e debounce do motor).")
        for (c in combos) {
            sb.appendLine("- Combo ${c.primaryOffer.appName}+${c.secondaryOffer.appName}: bruto R$ ${Oracle.fmt(c.totalGrossRevenue)}, desvio do motor (haversine puro) ${c.extraDeviationMeters} m, score SLA ${c.slaSafetyScore}, diamante=${c.isDiamondDeal} → oráculo: ${classify(c, System.currentTimeMillis())}")
            sb.appendLine("- Conferência de valor: bruto do combo (${Oracle.fmt(c.totalGrossRevenue)}) == soma dos cartões (${Oracle.fmt(o1.value + o2.value)})? ${c.totalGrossRevenue == o1.value + o2.value}")
        }
        if (combos.isEmpty()) sb.appendLine("- NENHUM combo produzido para um par alinhado e vivo — ver distorção JVM descrita no cabeçalho da classe.")
        LabReport.writeSection("02a-pool-corredor.md", sb.toString())
        println(sb.toString())
    }

    @Test
    fun poolParComOfertaMorta() {
        val sb = StringBuilder("### Motor de pool — par com oferta MORTA (prova de expiração)\n\n")
        val pos = SimCity.CENTER
        val drop = SimCity.bearingPt(pos, 0.0, 2.6)
        val now = System.currentTimeMillis()
        // Uber de ping vive 15 s. Esta "nasceu" 120 s atrás: morta há 105 s.
        // O motor de pool NÃO tem relógio por app: a retenção é 45 min (hold) / 8 min.
        val dead = offer("MORTA1", "Uber", "com.ubercab.driver", 16.0, pos, drop, 3.4, timestamp = now - 120_000)
        val fresh = offer("VIVA1", "iFood", "br.com.ifood.driver", 17.0,
            SimCity.bearingPt(pos, 90.0, 0.4), SimCity.bearingPt(drop, 90.0, 0.5), 3.1)
        engine.ingestPoolOffers("Uber", listOf(dead))
        engine.ingestPoolOffers("iFood", listOf(fresh))
        val combos = waitForCombos(8_000)
        val withDead = combos.filter { it.primaryOffer.restaurantName == "Loja MORTA1" || it.secondaryOffer.restaurantName == "Loja MORTA1" }
        sb.appendLine("- Ofertas no pool após ingestão: ${engine.scannedPoolOffers.value.size} (a morta entrou? ${engine.scannedPoolOffers.value.any { it.restaurantName == "Loja MORTA1" }})")
        sb.appendLine("- Combos produzidos: ${combos.size}; combos envolvendo a oferta morta: ${withDead.size}")
        for (c in withDead) sb.appendLine("- Combo com morta: ${c.primaryOffer.appName}+${c.secondaryOffer.appName} → oráculo: ${classify(c, System.currentTimeMillis())}")
        sb.appendLine(if (withDead.isNotEmpty()) "- REPROVADO: combo com oferta expirada." else "- OK: a morta foi recusada na ingestão por TTL de superfície (Uber 15 s).")
        LabReport.writeSection("02b-pool-oferta-morta.md", sb.toString())
        println(sb.toString())
        val names = engine.scannedPoolOffers.value.map { it.restaurantName }
        // INV-22 (corrigido): a morta NAO entra no pool; so a viva; nenhum combo a envolve.
        assertFalse("oferta morta da Uber (-120 s, TTL 15 s) nao pode constar no pool", "Loja MORTA1" in names)
        assertEquals("so a viva consta no pool", listOf("Loja VIVA1"), names)
        assertTrue("nenhum combo pode envolver a morta", withDead.isEmpty())
    }

    @Test
    fun poolRetencaoHoldLigaDesliga() {
        val sb = StringBuilder("### Motor de pool — retenção (trava de retenção tática)\n\n")
        val pos = SimCity.CENTER
        val drop = SimCity.bearingPt(pos, 0.0, 2.6)
        val now = System.currentTimeMillis()
        val old = offer("VELHA1", "99", "com.taxis99", 14.0, pos, drop, 3.4, timestamp = now - 10 * 60_000)
        engine.ingestPoolOffers("99", listOf(old))
        Thread.sleep(200)
        sb.appendLine("- Oferta de 10 min ingerida (hold ligado, retenção 45 min): pool=${engine.scannedPoolOffers.value.size}")
        // INV-22 (corrigido): fora do pool por TTL (99 = 30 s) sem depender de nova ingestao nem do toggle.
        assertEquals("oferta de 10 min da 99 fora do pool por TTL, ja na ingestao (hold ligado)", 0, engine.scannedPoolOffers.value.size)
        engine.toggleHoldMode(false) // retenção cai para 8 min
        val fresh = offer("NOVA1", "iFood", "br.com.ifood.driver", 17.0,
            SimCity.bearingPt(pos, 90.0, 0.4), SimCity.bearingPt(drop, 90.0, 0.5), 3.1)
        engine.ingestPoolOffers("iFood", listOf(fresh))
        Thread.sleep(200)
        val names = engine.scannedPoolOffers.value.map { it.restaurantName }
        assertFalse("VELHA1 segue fora do pool", "Loja VELHA1" in names)
        assertEquals("so a nova consta", listOf("Loja NOVA1"), names)
        sb.appendLine("- Após nova ingestão com hold DESLIGADO (retenção 8 min): pool=$names — a de 10 min foi podada? ${"Loja VELHA1" !in names}")
        sb.appendLine("- Leitura: a poda só acontece na próxima ingestão e usa o relógio da retenção (45/8 min), nunca a janela real da oferta (15–84 s). Oferta ingerida NUNCA é recusada por idade na entrada.")
        LabReport.writeSection("02c-pool-retencao.md", sb.toString())
        println(sb.toString())
    }

    @Test
    fun poolBonus99EAutoaceiteRappi() {
        val sb = StringBuilder("### Motor de pool — bônus dominante da 99 (E1) e Rappi candidata (T2)\n\n")
        val pos = SimCity.CENTER
        val drop = SimCity.bearingPt(pos, 0.0, 2.6)
        // Caso real E1 (dez/2026): cartão 99 de R$ 42,74 com R$ 35 de bônus pagou R$ 10.
        val bonus = offer("BONUS1", "99", "com.taxis99", 42.74,
            SimCity.bearingPt(pos, 90.0, 0.4), SimCity.bearingPt(drop, 90.0, 0.5), 3.1)
        val anchor = offer("ANC1", "iFood", "br.com.ifood.driver", 18.0, pos, drop, 3.4)
        engine.ingestPoolOffers("iFood", listOf(anchor))
        engine.ingestPoolOffers("99", listOf(bonus))
        var combos = waitForCombos(8_000)
        val bonusCombo = combos.firstOrNull { it.primaryOffer.restaurantName == "Loja BONUS1" || it.secondaryOffer.restaurantName == "Loja BONUS1" }
        if (bonusCombo != null) {
            sb.appendLine("- Combo com o cartão-bônus produzido: bruto contado pelo motor = R$ ${Oracle.fmt(bonusCombo.totalGrossRevenue)} (cartão cheio, com os R$ 35 de bônus dentro).")
            sb.appendLine("- **Exposição E1 provada:** o motor não tem campo de bônus nem desconto de risco — o valor exibido manda integralmente (a síntese manda aplicar desconto de risco; não está implementado). Se o pago real for R$ 10, o líquido do combo cai ~R$ 32,74 sem o motor saber.")
        } else {
            sb.appendLine("- Combo com o cartão-bônus não foi produzido nesta rodada (portões de score/desvio) — a exposição E1 segue por construção: não há campo de bônus na entrada do motor.")
        }
        engine.clearPool(); Thread.sleep(200)
        // Rappi: a síntese (T2) manda oferta com autoaceite ser ÂNCORA, nunca candidata.
        val rappi = offer("RAP1", "Rappi", "com.rappi.courier", 15.0,
            SimCity.bearingPt(pos, 90.0, 0.4), SimCity.bearingPt(drop, 90.0, 0.5), 3.1)
        val ifood = offer("ANC2", "iFood", "br.com.ifood.driver", 18.0, pos, drop, 3.4)
        engine.ingestPoolOffers("iFood", listOf(ifood))
        engine.ingestPoolOffers("Rappi", listOf(rappi))
        combos = waitForCombos(8_000)
        val rappiCombo = combos.firstOrNull { it.primaryOffer.appName == "Rappi" || it.secondaryOffer.appName == "Rappi" }
        if (rappiCombo != null) {
            sb.appendLine("- Combo com Rappi como perna pareada produzido: o motor trata Rappi como candidata comum — **não existe modo autoaceite/âncora (T2 não implementado)**; ScreenPoolOffer nem tem campo para o regime.")
        } else {
            sb.appendLine("- Combo com Rappi não produzido nesta rodada; por construção, o motor não distingue regime (autoaceite) — T2 não implementado independentemente do resultado.")
        }
        LabReport.writeSection("02d-pool-bonus-rappi.md", sb.toString())
        println(sb.toString())
    }

    @Test
    fun poolPodaPorTtlSemNovaIngestao() {
        // Oferta viva entra; depois do TTL (Uber 15 s) ela morre SENTADA no pool e a poda do
        // recalculo (sem nova ingestao) a retira antes de qualquer pareamento.
        val pos = SimCity.CENTER
        val drop = SimCity.bearingPt(pos, 0.0, 2.6)
        val now = System.currentTimeMillis()
        val nascendoVelha = offer("SENTADA1", "Uber", "com.ubercab.driver", 16.0, pos, drop, 3.4, timestamp = now - 10_000)
        engine.ingestPoolOffers("Uber", listOf(nascendoVelha))
        assertEquals("viva (10 s < 15 s) entra", 1, engine.scannedPoolOffers.value.size)
        Thread.sleep(5_500) // idade passa de 15 s
        engine.recalculateOptimalCombos()
        assertEquals("podada por TTL sem nova ingestao", 0, engine.scannedPoolOffers.value.size)
    }
}
