package com.example.simlab

import com.example.merge.AdvisorOffer
import com.example.merge.AdvisorVerdict
import com.example.merge.GeoPoint
import com.example.merge.LiveRoute
import com.example.merge.MergeAdvisor
import com.example.merge.StopType
import com.example.merge.exact.EstimateLegProvider
import com.example.merge.exact.ExactCandidate
import com.example.merge.exact.ExactCertifiedJudge
import com.example.merge.exact.ExactJudgeParams
import com.example.merge.exact.ExactRequest
import com.example.merge.exact.ExactRouteStop
import com.example.merge.exact.ExactVerdictKind
import com.example.merge.exact.TableLegProvider
import com.example.merge.exact.Traced
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import kotlin.random.Random

/**
 * LABORATÓRIO — RODADA DO JUIZ EXATO LIGADO (27/12/2026, mesma régua).
 *
 * Compara, nos MESMOS cenários e com o MESMO oráculo das rodadas anteriores:
 *  - Braço A (linha de base): o juiz vigente 3.2.11 (MergeAdvisor), chamado
 *    exatamente como em SimLabJudgeScenariosTest — os totais deste braço têm
 *    que reproduzir a linha de base publicada (80/2/2/76) para a régua ser
 *    considerada idêntica nesta rodada.
 *  - Braço B (candidato): o Juiz Exato com (i) matriz de tempos de MALHA
 *    VIÁRIA REAL — OSRM auto-hospedado na VPS servindo o extrato sudeste
 *    (os pontos do laboratório são São Paulo de verdade, Av. Paulista);
 *    (ii) GUARDA PESSIMISTA (seco ×1,30; chuva ×22/14); (iii) objetivo v1.1
 *    (custo de oportunidade do tempo = E2 na fórmula; missão da rota com
 *    prazo = E4); (iv) portão da âncora (N2) no filtro.
 *
 * I5 e N2 usam os geradores verbatim de SimLabInvariantsTest/
 * SimLabHardeningTest (mesmas seeds): o braço A tem tripwires próprios
 * (98 e 498) — se eles não reproduzirem, a régua desta rodada é inválida e
 * o teste falha ANTES de qualquer veredito sobre o braço B.
 *
 * Pré-condição: OSRM no ar em http://127.0.0.1:5000 (propriedade
 * simlab.osrm.url sobrescreve). Sem OSRM, o teste FALHA alto — matriz de
 * rua é o objeto da rodada; rodar sem ela seria medir outra coisa.
 */
open class SimLabExactRouteMatrixTest {

    /** Teto de desvio do assinante dentro do motor (null = 3.2.14 idêntico). Subclasses por teto. */
    protected open val detourCapKm: Double? = null
    /** Totais esperados do braço exato (oferecidas, boas, duras, síntese); null = só a régua da 3.2.14. */
    protected open val expectedExactTotals: IntArray? = null
    /** Atraso ponderado esperado do braço exato (min); null = não afirma além da regra vs vigente. */
    protected open val expectedExactDelayMin: Double? = null
    private val reportSuffix: String get() = detourCapKm?.let { "-teto${it.toInt()}km" } ?: ""

    private val advisor = MergeAdvisor()
    private val exactJudge by lazy { ExactCertifiedJudge(ExactJudgeParams(maxDetourKm = detourCapKm)) }
    private val osrmUrl: String = System.getProperty("simlab.osrm.url") ?: "http://127.0.0.1:5000"

    // ------------------------------------------------------------ OSRM cru

    private data class OsrmTable(val km: List<List<Double>>, val minutes: List<List<Double>>)

    private val tableCache = HashMap<String, OsrmTable>()

    /** Parser mínimo de matriz [[n|null,...],...] da resposta do /table. */
    private fun parseMatrix(json: String, field: String): List<List<Double>>? {
        val idx = json.indexOf("\"$field\"")
        if (idx < 0) return null
        var i = json.indexOf('[', idx)
        if (i < 0) return null
        val rows = ArrayList<List<Double>>()
        var row = ArrayList<Double>()
        var depth = 0
        val num = StringBuilder()
        fun flushNum() {
            if (num.isNotEmpty()) {
                row += num.toString().toDouble()
                num.setLength(0)
            }
        }
        while (i < json.length) {
            val ch = json[i]
            when {
                ch == '[' -> { depth++; if (depth == 2) row = ArrayList() }
                ch == ']' -> {
                    flushNum()
                    depth--
                    if (depth == 1) rows += row
                    if (depth == 0) return rows
                }
                ch == ',' -> flushNum()
                ch == 'n' -> { // null -> NaN (perna sem cobertura)
                    row += Double.NaN
                    i += 3
                }
                ch == '-' || ch == '.' || ch.isDigit() -> num.append(ch)
            }
            i++
        }
        return null
    }

    private fun osrmTable(points: List<GeoPoint>): OsrmTable {
        val key = points.joinToString(";") { "${it.lat},${it.lng}" }
        tableCache[key]?.let { return it }
        val coords = points.joinToString(";") { "${it.lng},${it.lat}" }
        val conn = URL("$osrmUrl/table/v1/driving/$coords?annotations=duration,distance")
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 3000
        conn.readTimeout = 5000
        val text = conn.inputStream.bufferedReader().readText()
        conn.disconnect()
        val durations = parseMatrix(text, "durations")
            ?: throw AssertionError("OSRM sem durations: " + text.take(200))
        val distances = parseMatrix(text, "distances")
            ?: throw AssertionError("OSRM sem distances: " + text.take(200))
        val km = distances.map { row -> row.map { it / 1000.0 } }
        val minutes = durations.map { row -> row.map { it / 60.0 } }
        val table = OsrmTable(km, minutes)
        tableCache[key] = table
        return table
    }

    private fun requireOsrm() {
        try {
            val t = osrmTable(listOf(SimCity.CENTER, SimCity.pt(1.0, 1.0)))
            check(t.km[0][1].isFinite() && t.km[0][1] > 0.0) { "tabela vazia" }
        } catch (e: Throwable) {
            LabReport.writeSection(
                "07-exato-bloqueado.md",
                "### Juiz Exato ligado — BLOQUEADO\n\n- OSRM inacessível em $osrmUrl: ${e.message}. A rodada não mediu nada.\n"
            )
            fail("OSRM inacessível em $osrmUrl — a rodada do Juiz Exato ligado exige a matriz de rua real: ${e.message}")
        }
    }

    private fun routeProvider(points: List<GeoPoint>): TableLegProvider {
        val t = osrmTable(points)
        return TableLegProvider.fromMatrices(
            points, t.km, t.minutes,
            EstimateLegProvider(ExactJudgeParams()),
            source = "ROUTE_TABLE"
        )
    }

    // ------------------------------------------------------- braços da régua

    /** Braço A: veredito do juiz vigente, como na rodada original. */
    private fun judgeCurrent(offer: SimOffer, route: LiveRoute): AdvisorVerdict =
        advisor.advise(
            AdvisorOffer(offer.id, offer.payoutBrl, offer.declaredKm, offer.pickup, offer.dropoff,
                offer.readyInMinutes, offer.promisedByMinute), route
        ).verdict

    /** Braço B: Juiz Exato com matriz de rua + guarda; anchorPayout conhecido entra na rota. */
    private fun judgeExact(
        offer: SimOffer, route: LiveRoute, anchorPayout: Double,
        rain: Boolean = false,
        missionAtRiskBrl: Double = 0.0, missionDeadlineMin: Double? = null,
        useMatrix: Boolean = true
    ): ExactVerdictKind {
        // I5/N2 rodam com useMatrix=false: os dois invariantes são decididos
        // no FILTRO (trava de 3ª rota e portão da âncora), antes de qualquer
        // tempo de perna existir — a matriz não muda esses vereditos, e pagar
        // 4.000 chamadas de tabela para provar isso só gastaria a rodada.
        val provider = if (useMatrix) {
            val points = ArrayList<GeoPoint>()
            points += route.position
            for (s in route.stops) points += s.point
            points += offer.pickup
            points += offer.dropoff
            routeProvider(points.distinct())
        } else {
            EstimateLegProvider(ExactJudgeParams())
        }
        val routeStops = route.stops.map { s ->
            ExactRouteStop(
                orderId = s.orderId, type = s.type, point = s.point, app = "",
                promisedByMinute = s.promisedByMinute, readyInMinutes = s.readyInMinutes,
                payoutBrl = anchorPayout
            )
        }
        val candidate = ExactCandidate(
            orderId = offer.id,
            app = offer.surface.app,
            payout = Traced.read(offer.payoutBrl),
            bonusPortionBrl = offer.payoutBrl * offer.bonusShare,
            pickupPoint = Traced.read(offer.pickup),
            dropoffPoint = Traced.read(offer.dropoff),
            readyIn = offer.readyInMinutes?.let { Traced.read(it) } ?: Traced.unknown(),
            promisedBy = offer.promisedByMinute?.let { Traced.read(it) } ?: Traced.unknown(),
            isAnchor = true
        )
        val request = ExactRequest(
            position = route.position,
            routeStops = routeStops,
            candidates = listOf(candidate),
            legProvider = provider,
            rain = rain,
            missionAtRiskBrl = missionAtRiskBrl,
            missionDeadlineMin = missionDeadlineMin
        )
        return exactJudge.judge(request).kind
    }

    /** Classificação pelo oráculo — idêntica à de SimLabJudgeScenariosTest. */
    private fun classify(
        m: ScenarioMetrics, route: LiveRoute, offer: SimOffer, anchorPayout: Double,
        oracleParams: OracleParams, missionCost: Double, missionDeadline: Double?,
        actionTimeSec: Double, offered: Boolean
    ) {
        m.candidates++
        if (!offered) return
        m.offered++
        val o = Oracle.evaluateInsertion(route, offer, anchorPayout, oracleParams, missionCost, missionDeadline)
        when {
            o.violatesPromise || o.maxDelayExistingMin > oracleParams.delayHardCapMin -> {
                m.hardFalse++
                m.hardFalseCases += "${offer.id} (${offer.surface.app}/${offer.surface.name}): atraso oráculo ${Oracle.fmt(o.maxDelayExistingMin)} min, violaPromessa=${o.violatesPromise}"
            }
            !o.good -> {
                m.synthFalse++
                m.synthFalseCases += "${offer.id} (${offer.surface.app}/${offer.surface.name}): ${o.synthFalseReasons.joinToString("; ")}"
            }
            else -> {
                m.good++
                if (actionTimeSec > offer.lifetimeSec) m.lostByLatency++
            }
        }
    }

    // ------------------------------------------- geradores (verbatim da régua)

    private fun lerp(a: GeoPoint, b: GeoPoint, t: Double) =
        GeoPoint(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t)

    private fun corridorOffer(
        rnd: Random, id: String, surface: AppSurface,
        position: GeoPoint, anchorDrop: GeoPoint, anchorBearing: Double,
        lateralMaxKm: Double = 0.6, dropJitterKm: Double = 1.1
    ): SimOffer {
        val t = rnd.nextDouble(0.05, 0.65)
        val along = lerp(position, anchorDrop, t)
        val pickup = SimCity.bearingPt(along, anchorBearing + 90, rnd.nextDouble(-lateralMaxKm, lateralMaxKm))
        val dropoff = SimCity.bearingPt(anchorDrop, rnd.nextDouble(0.0, 360.0), rnd.nextDouble(0.0, dropJitterKm))
        val km = OfferFactory.roadKm(pickup, dropoff)
        return SimOffer(
            id = id, surface = surface,
            payoutBrl = OfferFactory.payoutFor(surface.app, km, rnd),
            pickup = pickup, dropoff = dropoff, declaredKm = km,
            bornAtSec = 0.0,
            readyInMinutes = rnd.nextDouble(0.0, 6.0),
            promisedByMinute = rnd.nextDouble(30.0, 50.0)
        )
    }

    private fun randomOffer(
        rnd: Random, id: String, surface: AppSurface,
        position: GeoPoint, pickupRadiusKm: ClosedFloatingPointRange<Double>
    ): SimOffer {
        val pickup = SimCity.bearingPt(position, rnd.nextDouble(0.0, 360.0), rnd.nextDouble(pickupRadiusKm.start, pickupRadiusKm.endInclusive))
        val dropoff = SimCity.bearingPt(pickup, rnd.nextDouble(0.0, 360.0), rnd.nextDouble(1.5, 7.0))
        val km = OfferFactory.roadKm(pickup, dropoff)
        return SimOffer(
            id = id, surface = surface,
            payoutBrl = OfferFactory.payoutFor(surface.app, km, rnd),
            pickup = pickup, dropoff = dropoff, declaredKm = km,
            bornAtSec = 0.0,
            readyInMinutes = rnd.nextDouble(0.0, 8.0),
            promisedByMinute = rnd.nextDouble(30.0, 55.0)
        )
    }

    private fun corridorPair(rnd: Random, tag: String): Triple<LiveRoute, SimOffer, Double> {
        val position = SimCity.CENTER
        val anchorDrop = SimCity.bearingPt(position, 0.0, 2.5)
        val route = anchorRouteDropoffOnly(anchorDrop, promisedByMinute = 40.0, position = position)
        val pickup = SimCity.bearingPt(position, 90.0, rnd.nextDouble(-0.4, 0.4))
        val dropoff = SimCity.bearingPt(anchorDrop, 90.0, rnd.nextDouble(-0.4, 0.4))
        val km = OfferFactory.roadKm(pickup, dropoff)
        val offer = SimOffer(
            id = tag, surface = AppSurface.IFOOD_EM_ROTA,
            payoutBrl = OfferFactory.payoutFor("iFood", km, rnd),
            pickup = pickup, dropoff = dropoff, declaredKm = km, bornAtSec = 0.0,
            readyInMinutes = rnd.nextDouble(0.0, 8.0), promisedByMinute = rnd.nextDouble(30.0, 55.0)
        )
        return Triple(route, offer, 26.0)
    }

    // ------------------------------------------------------------- cenários

    private class BothArms(val name: String) {
        val current = ScenarioMetrics("$name — juiz vigente 3.2.11")
        val exact = ScenarioMetrics("$name — Juiz Exato + matriz de rua + guarda")
    }

    private fun runScenario(
        arms: BothArms, route: LiveRoute, offers: List<SimOffer>, anchorPayout: Double,
        oracleParams: OracleParams = OracleParams(),
        missionCost: Double = 0.0, missionDeadline: Double? = null,
        rain: Boolean = false,
        actionTimes: List<Double>? = null
    ) {
        offers.forEachIndexed { idx, offer ->
            val action = actionTimes?.get(idx % actionTimes.size) ?: 25.0
            classify(arms.current, route, offer, anchorPayout, oracleParams, missionCost, missionDeadline,
                action, judgeCurrent(offer, route) == AdvisorVerdict.MESCLAR)
            classify(arms.exact, route, offer, anchorPayout, oracleParams, missionCost, missionDeadline,
                action, judgeExact(offer, route, anchorPayout, rain, missionCost, missionDeadline) == ExactVerdictKind.MERGE)
        }
    }

    @Test
    fun cenariosNomeadosDoisBracos() {
        requireOsrm()
        val all = mutableListOf<BothArms>()

        run { // Pico de almoço (seed 1101)
            val arms = BothArms("Pico de almoço")
            val rnd = Random(1101)
            val position = SimCity.CENTER
            val anchorDrop = SimCity.bearingPt(position, 0.0, 3.0)
            val route = anchorRouteDropoffOnly(anchorDrop, promisedByMinute = 20.0, position = position)
            val surfaces = listOf(AppSurface.N99_CARTAO, AppSurface.IFOOD_EM_ROTA, AppSurface.UBER_PING, AppSurface.IFOOD_CHAMADA, AppSurface.RAPPI_CARTAO)
            val offers = (0 until 40).map { k ->
                val surface = surfaces[k % surfaces.size]
                if (k % 5 < 3) corridorOffer(rnd, "PA$k", surface, position, anchorDrop, 0.0)
                else randomOffer(rnd, "PA$k", surface, position, 0.3..3.0)
            }
            runScenario(arms, route, offers, anchorPayout = 18.0)
            all += arms
        }
        run { // Chuva (seed 2202; oráculo a 14 km/h; braço B com rain=true)
            val arms = BothArms("Chuva")
            val rnd = Random(2202)
            val position = SimCity.CENTER
            val anchorDrop = SimCity.bearingPt(position, 0.0, 3.2)
            val route = anchorRouteDropoffOnly(anchorDrop, promisedByMinute = 22.0, position = position)
            val rain = OracleParams(speedKmh = 14.0, dwellMin = 2.5, waitAtPickupMin = 6.0)
            val surfaces = listOf(AppSurface.N99_CARTAO, AppSurface.IFOOD_EM_ROTA, AppSurface.IFOOD_CHAMADA)
            val offers = (0 until 30).map { k ->
                val surface = surfaces[k % surfaces.size]
                if (k % 3 < 2) corridorOffer(rnd, "CH$k", surface, position, anchorDrop, 0.0, lateralMaxKm = 0.9)
                else randomOffer(rnd, "CH$k", surface, position, 0.3..2.5)
            }
            runScenario(arms, route, offers, anchorPayout = 19.0, oracleParams = rain, rain = true)
            all += arms
        }
        run { // Bairro 2 apps (seed 3303)
            val arms = BothArms("Bairro 2 apps fortes")
            val rnd = Random(3303)
            val position = SimCity.CENTER
            val anchorDrop = SimCity.bearingPt(position, 40.0, 2.6)
            val route = anchorRouteDropoffOnly(anchorDrop, promisedByMinute = 20.0, position = position)
            val surfaces = listOf(AppSurface.N99_CARTAO, AppSurface.IFOOD_EM_ROTA, AppSurface.LISTA_99, AppSurface.IFOOD_CHAMADA)
            val offers = (0 until 40).map { k ->
                corridorOffer(rnd, "B2$k", surfaces[k % surfaces.size], position, anchorDrop, 40.0, lateralMaxKm = 0.45, dropJitterKm = 0.8)
            }
            runScenario(arms, route, offers, anchorPayout = 17.0)
            all += arms
        }
        run { // Deserto (seed 4404)
            val arms = BothArms("Deserto de ofertas")
            val rnd = Random(4404)
            val position = SimCity.CENTER
            val anchorDrop = SimCity.bearingPt(position, 0.0, 3.0)
            val route = anchorRouteDropoffOnly(anchorDrop, promisedByMinute = 20.0, position = position)
            val surfaces = listOf(AppSurface.N99_CARTAO, AppSurface.IFOOD_CHAMADA, AppSurface.UBER_PING)
            val offers = (0 until 12).map { k ->
                randomOffer(rnd, "DE$k", surfaces[k % surfaces.size], position, 4.0..9.0)
            }
            runScenario(arms, route, offers, anchorPayout = 18.0)
            all += arms
        }
        run { // Missão ativa (ofertas fixas; deadline = base + 5; braço B recebe a missão da rota)
            val arms = BothArms("Missão ativa (R$ 30)")
            val position = SimCity.CENTER
            val anchorPickup = SimCity.bearingPt(position, 0.0, 0.8)
            val anchorDrop = SimCity.bearingPt(position, 0.0, 3.4)
            val route = anchorRouteFull(anchorPickup, anchorDrop, readyInMinutes = 3.0, promisedByMinute = 35.0, position = position)
            val missionDeadline = route.estimate().totalMinutes + 5.0
            fun offer(id: String, surface: AppSurface, pickup: GeoPoint, dropoff: GeoPoint, payout: Double) =
                SimOffer(id, surface, payout, pickup, dropoff, OfferFactory.roadKm(pickup, dropoff), 0.0, readyInMinutes = 2.0, promisedByMinute = 45.0)
            val offers = listOf(
                offer("MSa", AppSurface.IFOOD_EM_ROTA, SimCity.bearingPt(position, 10.0, 1.2), SimCity.bearingPt(anchorDrop, 80.0, 0.5), 12.0),
                offer("MSb", AppSurface.N99_CARTAO, SimCity.bearingPt(position, 55.0, 1.6), SimCity.bearingPt(anchorDrop, 140.0, 1.8), 21.0),
                offer("MSc", AppSurface.N99_CARTAO, SimCity.bearingPt(position, 95.0, 1.4), SimCity.bearingPt(anchorDrop, 200.0, 1.2), 16.0),
                offer("MSd", AppSurface.IFOOD_CHAMADA, SimCity.bearingPt(position, 220.0, 3.5), SimCity.bearingPt(position, 260.0, 6.0), 19.0)
            )
            runScenario(arms, route, offers, anchorPayout = 21.0, missionCost = 30.0, missionDeadline = missionDeadline)
            all += arms
        }
        run { // Expira no meio (seed 5505; tempos de ação amostrados como no original)
            val arms = BothArms("Oferta expira no meio")
            val rnd = Random(5505)
            val position = SimCity.CENTER
            val anchorDrop = SimCity.bearingPt(position, 0.0, 3.0)
            val route = anchorRouteDropoffOnly(anchorDrop, promisedByMinute = 20.0, position = position)
            val actionTimes = listOf(15.0, 25.0, 35.0, 50.0, 70.0, 90.0)
            val surfaces = listOf(
                AppSurface.UBER_PING, AppSurface.N99_CARTAO, AppSurface.RAPPI_CARTAO,
                AppSurface.IFOOD_CHAMADA, AppSurface.IFOOD_EM_ROTA, AppSurface.KEETA_DISPUTA
            )
            val offers = ArrayList<SimOffer>()
            for (surface in surfaces) {
                repeat(6) { k -> offers += corridorOffer(rnd, "EX${surface.name}$k", surface, position, anchorDrop, 0.0) }
            }
            runScenario(arms, route, offers, anchorPayout = 18.0, actionTimes = actionTimes)
            all += arms
        }

        val sb = StringBuilder("### Juiz Exato ligado × juiz vigente — cenários nomeados (mesma régua)\n\n")
        sb.appendLine("| Cenário | Braço | Oferecidas | Boas | Falsas duras | Falsas de síntese |")
        sb.appendLine("|---|---|---|---|---|---|")
        var tCur = intArrayOf(0, 0, 0, 0)
        var tEx = intArrayOf(0, 0, 0, 0)
        for (arms in all) {
            val c = arms.current; val e = arms.exact
            sb.appendLine("| ${arms.name} | vigente | ${c.offered} | ${c.good} | ${c.hardFalse} | ${c.synthFalse} |")
            sb.appendLine("| ${arms.name} | **exato+matriz+guarda** | ${e.offered} | ${e.good} | ${e.hardFalse} | ${e.synthFalse} |")
            tCur = intArrayOf(tCur[0] + c.offered, tCur[1] + c.good, tCur[2] + c.hardFalse, tCur[3] + c.synthFalse)
            tEx = intArrayOf(tEx[0] + e.offered, tEx[1] + e.good, tEx[2] + e.hardFalse, tEx[3] + e.synthFalse)
        }
        sb.appendLine("| **TOTAL** | vigente | **${tCur[0]}** | **${tCur[1]}** | **${tCur[2]}** | **${tCur[3]}** |")
        sb.appendLine("| **TOTAL** | **exato+matriz+guarda** | **${tEx[0]}** | **${tEx[1]}** | **${tEx[2]}** | **${tEx[3]}** |")
        sb.appendLine()
        for (arms in all) {
            sb.appendLine(arms.current.toMarkdown())
            sb.appendLine(arms.exact.toMarkdown())
        }
        LabReport.writeSection("07a-exato-cenarios$reportSuffix.md", sb.toString())
        println(sb.toString())

        // Tripwire da régua: o braço A tem que reproduzir a linha de base
        // publicada (80 oferecidas / 2 boas / 2 duras / 76 de síntese).
        assertEquals("régua: total de oferecidas do juiz vigente", 80, tCur[0])
        assertEquals("régua: boas do juiz vigente", 2, tCur[1])
        assertEquals("régua: falsas duras do juiz vigente", 2, tCur[2])
        assertEquals("régua: falsas de síntese do juiz vigente", 76, tCur[3])
        // O candidato não pode ter falsa dura a mais que a linha de base.
        assertTrue("falsas duras do exato (${tEx[2]}) > linha de base (2)", tEx[2] <= tCur[2])
        if (detourCapKm == null) {
            // Regressão: teto null reproduz EXATAMENTE a 3.2.14 (33/2/0/31).
            assertEquals("regressão 3.2.14 (teto null): totais do exato", listOf(33, 2, 0, 31), tEx.toList())
        }
        expectedExactTotals?.let {
            assertEquals("teto ${detourCapKm}km: totais do exato dentro do motor", it.toList(), tEx.toList())
        }
    }

    // ------------------------------------------------- invariantes I5 e N2

    @Test
    fun invariantesI5TerceiraRotaEN2AncoraFraca() {
        requireOsrm()
        // ---- I5: gerador verbatim de SimLabInvariantsTest (seed 4242).
        fun rndPoint(rnd: Random, center: GeoPoint, radiusKm: Double): GeoPoint =
            SimCity.bearingPt(center, rnd.nextDouble(0.0, 360.0), rnd.nextDouble(0.0, radiusKm))
        fun rndRoute(rnd: Random, orders: Int, tag: String): LiveRoute {
            val position = rndPoint(rnd, SimCity.CENTER, 2.0)
            val stops = mutableListOf<com.example.merge.Stop>()
            for (k in 0 until orders) {
                val id = "$tag-R$k"
                val pickup = rndPoint(rnd, SimCity.CENTER, 5.0)
                val dropoff = rndPoint(rnd, SimCity.CENTER, 6.0)
                val promised = if (rnd.nextDouble() < 0.8) rnd.nextDouble(12.0, 45.0) else null
                if (rnd.nextBoolean()) {
                    stops += com.example.merge.Stop(id, StopType.DROPOFF, dropoff, promisedByMinute = promised,
                        source = com.example.merge.StopSource.SCREEN_POST_ACCEPT, confidence = 0.95)
                } else {
                    stops += com.example.merge.Stop(id, StopType.PICKUP, pickup, readyInMinutes = rnd.nextDouble(0.0, 8.0),
                        source = com.example.merge.StopSource.SCREEN_POST_ACCEPT, confidence = 0.95)
                    stops += com.example.merge.Stop(id, StopType.DROPOFF, dropoff, promisedByMinute = promised,
                        source = com.example.merge.StopSource.SCREEN_POST_ACCEPT, confidence = 0.95)
                }
            }
            return LiveRoute(position, stops)
        }
        fun rndOffer(rnd: Random, tag: String): Triple<GeoPoint, GeoPoint, Double> {
            val pickup = rndPoint(rnd, SimCity.CENTER, 6.0)
            val dropoff = rndPoint(rnd, SimCity.CENTER, 7.0)
            val payout = Math.round(rnd.nextDouble(0.0, 45.0) * 100.0) / 100.0
            return Triple(pickup, dropoff, payout)
        }

        val rnd = Random(4242)
        var currentThird = 0
        var exactThird = 0
        val evaluator = com.example.merge.InsertionEvaluator()
        repeat(2_000) { k ->
            val route = rndRoute(rnd, 2, "T$k")
            val (pickup, dropoff, payout) = rndOffer(rnd, "T$k")
            val ready = rnd.nextDouble(0.0, 5.0)
            val promised = rnd.nextDouble(30.0, 60.0)
            val r = evaluator.evaluate(route, com.example.merge.CandidateOffer("T$k-O", pickup, dropoff, payout, ready, promised))
            if (r.verdict == com.example.merge.InsertionVerdict.ACCEPT) currentThird++
            // Braço B: rota já tem 2 pedidos — o filtro duro barra a 3ª rota.
            val offer = SimOffer("T$k-O", AppSurface.IFOOD_EM_ROTA, payout, pickup, dropoff,
                OfferFactory.roadKm(pickup, dropoff), 0.0, readyInMinutes = ready, promisedByMinute = promised)
            if (judgeExact(offer, route, anchorPayout = 0.0, useMatrix = false) == ExactVerdictKind.MERGE) exactThird++
        }

        // ---- N2: stream verbatim de SimLabHardeningTest (seed 31337, após N1).
        // N1 consome o stream com o motor de intervalos; reproduzimos o consumo
        // para o N2 enxergar os mesmos pares da rodada original.
        val rndN = Random(31337)
        val intervalWithStats = com.example.merge.IntervalEngine(
            service = com.example.merge.ServiceTimeModel(
                dropoffByType = com.example.merge.DestinationType.values().associateWith {
                    com.example.merge.ServiceStat(1.0, 2.0, 4.0, 12)
                },
                handoff = com.example.merge.ServiceStat(0.5, 1.0, 2.0, 12)
            )
        )
        repeat(2_000) { k ->
            val (route, offer, _) = corridorPair(rndN, "N1-$k")
            val q = listOf(com.example.merge.GeoQuality.CENTROID, com.example.merge.GeoQuality.UNKNOWN).random(rndN)
            intervalWithStats.evaluate(
                route, com.example.merge.IntervalOffer(offer.id, offer.pickup, offer.dropoff, offer.payoutBrl,
                    q, com.example.merge.GeoQuality.ADDRESS, offer.readyInMinutes, offer.promisedByMinute,
                    app = "iFood", declaredKm = offer.declaredKm)
            )
        }
        var currentN2 = 0
        var exactN2 = 0
        var n2Pairs = 0
        repeat(2_000) { k ->
            val (route, offer, _) = corridorPair(rndN, "N2-$k")
            val anchorKm = route.stops.first().point.distanceKmTo(route.position) * 1.3
            val anchorPayout = 3.0
            if (anchorPayout / anchorKm >= 1.50) return@repeat
            n2Pairs++
            if (judgeCurrent(offer, route) == AdvisorVerdict.MESCLAR) currentN2++
            if (judgeExact(offer, route, anchorPayout = 3.0, useMatrix = false) == ExactVerdictKind.MERGE) exactN2++
        }

        val sb = StringBuilder("### Invariantes I5/N2 — Juiz Exato ligado × linha de base\n\n")
        sb.appendLine("- I5 (3ª rota no juiz puro, 2.000 pares, seed 4242): vigente ACCEPT=$currentThird (tripwire da régua: 98); **exato MERGE=$exactThird**.")
        sb.appendLine("- N2 (âncora de R\$ 3,00 abaixo do corte, $n2Pairs pares, seed 31337 pós-N1): vigente MESCLAR=$currentN2 (tripwire da régua: 498); **exato MERGE=$exactN2**.")
        sb.appendLine("- Leitura: no braço B a trava de 3ª rota e o portão da âncora moram no FILTRO do juiz (não na coreografia, não no chamador).")
        LabReport.writeSection("07b-exato-invariantes$reportSuffix.md", sb.toString())
        println(sb.toString())

        assertEquals("régua I5: vigente tem que reproduzir 98", 98, currentThird)
        assertEquals("I5 no Juiz Exato: 3ª rota aprovada", 0, exactThird)
        assertEquals("régua N2: vigente tem que reproduzir 498", 498, currentN2)
        assertEquals("N2 no Juiz Exato: aprovação sobre âncora abaixo do corte", 0, exactN2)
    }

    // ------------------------------------------------- métrica ponderada 06d

    @Test
    fun metricaFalsasPonderadasDoisBracos() {
        requireOsrm()
        data class Row(val name: String, val offered: Int, val falses: Int, val rsLost: Double, val delayMin: Double)
        val sweeps = listOf(
            Triple("Mini-pico", OracleParams(), 11L),
            Triple("Mini-chuva", OracleParams(speedKmh = 14.0, waitAtPickupMin = 6.0), 22L),
            Triple("Mini-bairro", OracleParams(), 33L)
        )
        val sb = StringBuilder("### Métrica ponderada (06d) — Juiz Exato ligado × vigente\n\n")
        sb.appendLine("| Varredura | Braço | Oferecidas | Falsas | R$ perdidos | Min de atraso |")
        sb.appendLine("|---|---|---|---|---|---|")
        var totCur = Row("total", 0, 0, 0.0, 0.0)
        var totEx = Row("total", 0, 0, 0.0, 0.0)
        for ((name, params, seed) in sweeps) {
            val rnd = Random(seed)
            val pairs = (0 until 60).map { k -> corridorPair(rnd, "$name-$k") }
            fun sweep(exact: Boolean): Row {
                var offered = 0; var falses = 0; var rs = 0.0; var delay = 0.0
                for ((route, offer, anchorPayout) in pairs) {
                    val offeredNow = if (exact) {
                        judgeExact(offer, route, anchorPayout, rain = name == "Mini-chuva") == ExactVerdictKind.MERGE
                    } else {
                        judgeCurrent(offer, route) == AdvisorVerdict.MESCLAR
                    }
                    if (!offeredNow) continue
                    offered++
                    val o = Oracle.evaluateInsertion(route, offer, anchorPayout, params)
                    val isFalse = o.violatesPromise || o.maxDelayExistingMin > params.delayHardCapMin || !o.good
                    if (isFalse) {
                        falses++
                        rs += maxOf(0.0, -o.netBrl)
                        delay += o.maxDelayExistingMin
                    }
                }
                return Row(name, offered, falses, rs, delay)
            }
            val rc = sweep(false)
            val re = sweep(true)
            sb.appendLine("| $name | vigente | ${rc.offered} | ${rc.falses} | R$ ${Oracle.fmt(rc.rsLost)} | ${Oracle.fmt(rc.delayMin)} |")
            sb.appendLine("| $name | **exato+matriz+guarda** | ${re.offered} | ${re.falses} | R$ ${Oracle.fmt(re.rsLost)} | ${Oracle.fmt(re.delayMin)} |")
            totCur = Row("total", totCur.offered + rc.offered, totCur.falses + rc.falses, totCur.rsLost + rc.rsLost, totCur.delayMin + rc.delayMin)
            totEx = Row("total", totEx.offered + re.offered, totEx.falses + re.falses, totEx.rsLost + re.rsLost, totEx.delayMin + re.delayMin)
        }
        sb.appendLine("| **Total** | vigente | **${totCur.offered}** | **${totCur.falses}** | **R$ ${Oracle.fmt(totCur.rsLost)}** | **${Oracle.fmt(totCur.delayMin)}** |")
        sb.appendLine("| **Total** | **exato+matriz+guarda** | **${totEx.offered}** | **${totEx.falses}** | **R$ ${Oracle.fmt(totEx.rsLost)}** | **${Oracle.fmt(totEx.delayMin)}** |")
        sb.appendLine()
        sb.appendLine("- Régua: a linha de base publicada desta métrica é R$ 0,00 e 24,95 min (juiz vigente, rodada 3.2.11).")
        LabReport.writeSection("07c-exato-ponderada$reportSuffix.md", sb.toString())
        println(sb.toString())

        assertTrue("régua 06d: atraso do vigente (${totCur.delayMin}) longe da linha de base 24,95",
            kotlin.math.abs(totCur.delayMin - 24.95) < 0.01)
        assertTrue("atraso ponderado do exato (${totEx.delayMin}) regrediu vs vigente (${totCur.delayMin})",
            totEx.delayMin <= totCur.delayMin + 1e-9)
        val expDelay = if (detourCapKm == null) 4.49 else expectedExactDelayMin
        expDelay?.let {
            assertEquals("atraso ponderado do exato (teto ${detourCapKm})", it, totEx.delayMin, 0.005)
        }
    }
}
