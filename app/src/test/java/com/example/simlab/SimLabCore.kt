package com.example.simlab

import com.example.merge.GeoPoint
import com.example.merge.LiveRoute
import com.example.merge.Stop
import com.example.merge.StopSource
import com.example.merge.StopType
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * LABORATÓRIO DE SIMULAÇÃO DO MOTOR DE MESCLAGEM — núcleo.
 *
 * Ferramenta permanente de teste (JVM, fora do APK): replaya dias simulados de
 * rua pelo motor REAL (juiz puro de inserção em rota, motor de pool e regras da
 * coreografia de aceite em modo seco) e mede o motor contra uma régua
 * INDEPENDENTE derivada da síntese de pesquisa de comportamento de 27/12/2026
 * (hidden_files/pesquisa-comportamento-apps-sintese-20261227.md):
 *
 *  - R2: atraso adicionado por pedido <= 3 min é o orçamento de desenho;
 *        >= 5 min é zona crítica (régua declarada pela 99).
 *  - E2: a métrica nº 1 é ganho marginal por minuto extra >= R$/min da rota.
 *  - E5: custo real da moto = R$ 0,41/km (faixa provada 0,36–0,46, dez/2026).
 *  - T1: janelas de vida da oferta por superfície (0 s a ~84 s).
 *
 * O oráculo deste arquivo NÃO chama o juiz: reimplementa a geometria de
 * inserção com os parâmetros da síntese, para o laboratório medir o motor
 * contra a pesquisa — e não contra ele mesmo.
 */

// ---------------------------------------------------------------------------
// Cidade sintética (grade em torno da Av. Paulista — é onde o LocationService
// de JVM posiciona o entregador por padrão, o que torna o replay do pool
// coerente sem tocar em produção).
// ---------------------------------------------------------------------------

object SimCity {
    val CENTER = GeoPoint(-23.561684, -46.655981)

    /** Ponto a [eastKm] a leste e [northKm] ao norte do centro. */
    fun pt(eastKm: Double, northKm: Double): GeoPoint {
        val lat = CENTER.lat + northKm / 111.0
        val lng = CENTER.lng + eastKm / (111.32 * cos(Math.toRadians(CENTER.lat)))
        return GeoPoint(lat, lng)
    }

    /** Ponto a [distKm] do [from] no rumo [bearingDeg] (0 = norte, 90 = leste). */
    fun bearingPt(from: GeoPoint, bearingDeg: Double, distKm: Double): GeoPoint {
        val b = Math.toRadians(bearingDeg)
        val north = distKm * cos(b)
        val east = distKm * sin(b)
        val lat = from.lat + north / 111.0
        val lng = from.lng + east / (111.32 * cos(Math.toRadians(from.lat)))
        return GeoPoint(lat, lng)
    }
}

// ---------------------------------------------------------------------------
// Superfícies e janelas de vida (Frente A / regra T1 da síntese)
// ---------------------------------------------------------------------------

enum class AppSurface(val app: String, val lifetimeSec: Int, val note: String) {
    RAPPI_AUTOACEITE("Rappi", 0, "janela zero: oferta vira âncora, nunca candidata (T2)"),
    RAPPI_CARTAO("Rappi", 20, "pior caso de desenho da síntese"),
    UBER_PING("Uber", 15, "ping Exclusive oficial: 15 s"),
    N99_CARTAO("99", 30, "cartão 99: ~30 s (doc oficial)"),
    IFOOD_CHAMADA("iFood", 60, "chamada iFood: <= 60 s"),
    IFOOD_EM_ROTA("iFood", 84, "adição em rota iFood: ~78–84 s (prints)"),
    KEETA_DISPUTA("Keeta", 45, "pop-up de disputa: <= 45 s nominais, morte súbita"),
    KEETA_LISTA("Keeta", 120, "lista/vitrine: calma relativa (premissa do laboratório)"),
    LISTA_99("99", 30, "sugestão nascida da lista 99 expira rápido (T3)")
}

/** Oferta simulada, como o Radar a enxergaria já com geometria resolvida. */
data class SimOffer(
    val id: String,
    val surface: AppSurface,
    val payoutBrl: Double,
    val pickup: GeoPoint,
    val dropoff: GeoPoint,
    val declaredKm: Double,
    val bornAtSec: Double,
    val readyInMinutes: Double? = null,
    val promisedByMinute: Double? = null,
    /** Fração do valor que é bônus de campanha (caso E1 da 99). O juiz NÃO recebe este campo: ele não existe nas entradas reais do motor. */
    val bonusShare: Double = 0.0
) {
    val lifetimeSec: Int get() = surface.lifetimeSec
    val diesAtSec: Double get() = bornAtSec + lifetimeSec
}

// ---------------------------------------------------------------------------
// Gerador de ofertas (premissas de valor da Frente C, rotuladas como premissas)
// ---------------------------------------------------------------------------

object OfferFactory {
    /** Valor declarado por app a partir da distância coleta->entrega (km de rua). */
    fun payoutFor(app: String, roadKm: Double, rnd: Random): Double {
        val raw = when (app) {
            "iFood" -> maxOf(7.50, 7.50 + 1.50 * roadKm)          // piso oficial R$ 7,50 + R$ 1,50/km
            "99" -> (6.0 + 1.9 * roadKm) * (1.0 + rnd.nextDouble(0.0, 0.4)) // total do cartão c/ dinâmica
            "Uber" -> 5.5 + 1.7 * roadKm
            "Keeta" -> 7.0 + 1.5 * roadKm
            "Rappi" -> 6.5 + 1.6 * roadKm
            else -> 6.0 + 1.6 * roadKm
        }
        return Math.round(raw * 100.0) / 100.0
    }

    fun roadKm(a: GeoPoint, b: GeoPoint, factor: Double = 1.3): Double = a.distanceKmTo(b) * factor
}

// ---------------------------------------------------------------------------
// ORÁCULO — régua independente da síntese (não chama o juiz)
// ---------------------------------------------------------------------------

data class OracleParams(
    val speedKmh: Double = 22.0,
    val roadFactor: Double = 1.3,
    val dwellMin: Double = 2.0,
    val costPerKm: Double = 0.41,          // E5
    val delayBudgetMin: Double = 3.0,      // R2 — orçamento de desenho
    val delayHardCapMin: Double = 5.0,     // R2 — zona crítica
    val waitAtPickupMin: Double = 3.0      // espera típica na 2ª coleta (E7)
)

data class OracleEval(
    val feasible: Boolean,                 // existe inserção sem violar promessa
    val addedKm: Double,
    val addedMin: Double,
    val maxDelayExistingMin: Double,
    val violatesPromise: Boolean,
    val netBrl: Double,                    // com custo E5 (0,41/km)
    val marginalPerMin: Double,            // E2
    val routePerMin: Double,               // E2 — R$/min da rota âncora sozinha
    val good: Boolean,                     // passa em TODAS as regras da síntese
    val hardFalse: Boolean,                // só faz sentido com approved=true: viola teto duro
    val synthFalseReasons: List<String>
)

object Oracle {
    private data class SimSeq(val arrivals: List<Double>, val totalKm: Double, val totalMin: Double)

    private fun simulate(
        position: GeoPoint, stops: List<Stop>, p: OracleParams,
        candidateOrderId: String? = null
    ): SimSeq {
        var km = 0.0; var clock = 0.0; var cur = position
        val arrivals = ArrayList<Double>(stops.size)
        for (s in stops) {
            val leg = cur.distanceKmTo(s.point) * p.roadFactor
            km += leg; clock += leg / p.speedKmh * 60.0
            if (s.type == StopType.PICKUP) {
                val ready = s.readyInMinutes
                if (ready != null) clock = maxOf(clock, ready)
                else if (s.orderId == candidateOrderId) clock += p.waitAtPickupMin // E7: espera esperada na coleta nova
            }
            arrivals += clock
            clock += p.dwellMin
            cur = s.point
        }
        return SimSeq(arrivals, km, clock)
    }

    /**
     * Avalia a melhor inserção de [offer] na [route] com a régua da síntese.
     * [anchorPayoutBrl] = valor da rota âncora (para o R$/min da rota, E2).
     * [missionCostBrl]/[missionDeadlineMin]: missão ativa (E4) — custo esperado
     * se a rota âncora terminar depois de [missionDeadlineMin].
     */
    fun evaluateInsertion(
        route: LiveRoute,
        offer: SimOffer,
        anchorPayoutBrl: Double,
        p: OracleParams = OracleParams(),
        missionCostBrl: Double = 0.0,
        missionDeadlineMin: Double? = null
    ): OracleEval {
        val base = simulate(route.position, route.stops, p)
        val routePerMin = if (base.totalMin > 0) anchorPayoutBrl / base.totalMin else 0.0
        val pu = Stop(offer.id, StopType.PICKUP, offer.pickup, readyInMinutes = offer.readyInMinutes, source = StopSource.MANUAL, confidence = 1.0)
        val dr = Stop(offer.id, StopType.DROPOFF, offer.dropoff, promisedByMinute = offer.promisedByMinute, source = StopSource.MANUAL, confidence = 1.0)
        val n = route.stops.size

        var best: OracleEval? = null
        for (i in 0..n) for (j in i..n) {
            val seq = buildList {
                addAll(route.stops.subList(0, i)); add(pu)
                addAll(route.stops.subList(i, j)); add(dr)
                addAll(route.stops.subList(j, n))
            }
            val est = simulate(route.position, seq, p, candidateOrderId = offer.id)
            val addedKm = maxOf(0.0, est.totalKm - base.totalKm)
            val addedMin = maxOf(0.0, est.totalMin - base.totalMin)
            var worstDelay = 0.0
            var violates = false
            route.stops.forEachIndexed { k, s ->
                val idx = seq.indexOfFirst { it.orderId == s.orderId && it.type == s.type }
                if (idx >= 0) {
                    worstDelay = maxOf(worstDelay, est.arrivals[idx] - base.arrivals[k])
                    val promised = s.promisedByMinute
                    if (promised != null && est.arrivals[idx] > promised && base.arrivals[k] <= promised) violates = true
                }
            }
            // A própria entrega nova também tem prazo.
            val drIdx = seq.indexOfFirst { it.orderId == offer.id && it.type == StopType.DROPOFF }
            if (offer.promisedByMinute != null && drIdx >= 0 && est.arrivals[drIdx] > offer.promisedByMinute) violates = true

            val missionBlown = missionDeadlineMin != null && est.totalMin > missionDeadlineMin
            val missionCost = if (missionBlown) missionCostBrl else 0.0
            val net = offer.payoutBrl - p.costPerKm * addedKm - missionCost
            val marginal = when {
                addedMin > 0.5 -> net / addedMin
                net > 0 -> Double.POSITIVE_INFINITY
                else -> net
            }
            val reasons = mutableListOf<String>()
            if (worstDelay > p.delayBudgetMin) reasons += "atraso ${fmt(worstDelay)} min > orçamento R2 (3 min)"
            if (violates) reasons += "viola promessa de entrega"
            if (net <= 0.0) reasons += "líquido com custo E5 (R$ 0,41/km) <= 0"
            if (marginal < routePerMin) reasons += "R$/min marginal ${fmt(marginal)} < R$/min da rota ${fmt(routePerMin)} (E2)"
            if (missionBlown) reasons += "estoura a janela da missão (E4): custo em risco R$ ${fmt(missionCostBrl)}"
            val good = reasons.isEmpty()
            val eval = OracleEval(
                feasible = !violates, addedKm = addedKm, addedMin = addedMin,
                maxDelayExistingMin = worstDelay, violatesPromise = violates,
                netBrl = net, marginalPerMin = marginal, routePerMin = routePerMin,
                good = good, hardFalse = false, synthFalseReasons = reasons
            )
            // Melhor = a inserção que o entregador escolheria: menor atraso, depois menor km.
            if (best == null ||
                (eval.violatesPromise != best!!.violatesPromise && !eval.violatesPromise) ||
                (eval.violatesPromise == best!!.violatesPromise && eval.maxDelayExistingMin < best!!.maxDelayExistingMin) ||
                (eval.violatesPromise == best!!.violatesPromise && eval.maxDelayExistingMin == best!!.maxDelayExistingMin && eval.addedKm < best!!.addedKm)
            ) best = eval
        }
        return best!!
    }

    fun fmt(v: Double): String = String.format(java.util.Locale.US, "%.2f", v)
}

// ---------------------------------------------------------------------------
// Métricas e relatório por seção
// ---------------------------------------------------------------------------

class ScenarioMetrics(val name: String) {
    var candidates: Int = 0
    var offered: Int = 0                       // motor disse MESCLAR / produziu combo
    var good: Int = 0                          // oferecidas que passam em TODAS as regras da síntese
    var hardFalse: Int = 0                     // oferecidas que violam teto duro (atraso > 5, promessa, geometria, 3ª rota)
    var synthFalse: Int = 0                    // oferecidas reprovadas pela síntese sem violar teto duro
    var lostByLatency: Int = 0                 // boas que morreram na janela antes da ação
    var judgeNanos: Long = 0
    var judgeCalls: Int = 0
    var judgeMaxNanos: Long = 0
    val notes: MutableList<String> = mutableListOf()
    val hardFalseCases: MutableList<String> = mutableListOf()
    val synthFalseCases: MutableList<String> = mutableListOf()

    fun recordJudge(nanos: Long) {
        judgeNanos += nanos; judgeCalls++
        if (nanos > judgeMaxNanos) judgeMaxNanos = nanos
    }

    val judgeMeanMs: Double get() = if (judgeCalls == 0) 0.0 else judgeNanos / 1e6 / judgeCalls
    val judgeMaxMs: Double get() = judgeMaxNanos / 1e6

    fun toMarkdown(): String = buildString {
        appendLine("### Cenário: $name")
        appendLine()
        appendLine("| Métrica | Valor |")
        appendLine("|---|---|")
        appendLine("| Candidatos avaliados | $candidates |")
        appendLine("| Mesclagens oferecidas pelo motor | $offered |")
        appendLine("| Boas (passam em todas as regras da síntese) | $good |")
        appendLine("| Falsas duras (violam teto duro) | $hardFalse |")
        appendLine("| Falsas de síntese (reprovam R2/E2/E4/E5 sem violar teto) | $synthFalse |")
        appendLine("| Boas perdidas por latência/janela | $lostByLatency |")
        if (judgeCalls > 0) {
            appendLine("| Tempo de julgamento por par — médio | ${Oracle.fmt(judgeMeanMs)} ms |")
            appendLine("| Tempo de julgamento por par — máximo | ${Oracle.fmt(judgeMaxMs)} ms |")
        }
        appendLine()
        if (hardFalseCases.isNotEmpty()) {
            appendLine("**Falsas duras (listadas):**")
            hardFalseCases.forEach { appendLine("- $it") }
            appendLine()
        }
        if (synthFalseCases.isNotEmpty()) {
            appendLine("**Falsas de síntese (listadas):**")
            synthFalseCases.forEach { appendLine("- $it") }
            appendLine()
        }
        notes.forEach { appendLine("- $it") }
        appendLine()
    }
}

/** Escreve seções do relatório do laboratório em app/build/simlab/sections/. */
object LabReport {
    fun writeSection(fileName: String, markdown: String) {
        try {
            val dir = File(System.getProperty("user.dir"), "build/simlab/sections")
            dir.mkdirs()
            File(dir, fileName).writeText(markdown)
            println("[simlab] seção escrita: ${File(dir, fileName).absolutePath}")
        } catch (e: Exception) {
            println("[simlab] FALHA ao escrever seção $fileName: ${e.message}")
            println(markdown)
        }
    }
}

/** Rota âncora padrão dos cenários: pedido já coletado, só falta a entrega. */
fun anchorRouteDropoffOnly(
    dropoff: GeoPoint,
    promisedByMinute: Double,
    position: GeoPoint = SimCity.CENTER
): LiveRoute = LiveRoute(
    position,
    listOf(
        Stop("ANCORA", StopType.DROPOFF, dropoff, promisedByMinute = promisedByMinute,
            source = StopSource.SCREEN_POST_ACCEPT, confidence = 0.95)
    )
)

/** Rota âncora com coleta pendente + entrega. */
fun anchorRouteFull(
    pickup: GeoPoint,
    dropoff: GeoPoint,
    readyInMinutes: Double,
    promisedByMinute: Double,
    position: GeoPoint = SimCity.CENTER
): LiveRoute = LiveRoute(
    position,
    listOf(
        Stop("ANCORA", StopType.PICKUP, pickup, readyInMinutes = readyInMinutes,
            source = StopSource.SCREEN_POST_ACCEPT, confidence = 0.95),
        Stop("ANCORA", StopType.DROPOFF, dropoff, promisedByMinute = promisedByMinute,
            source = StopSource.SCREEN_POST_ACCEPT, confidence = 0.95)
    )
)
