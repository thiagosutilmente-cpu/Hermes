package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import kotlin.math.abs

/** Sequência avaliada com seu objetivo e tempos. */
data class ScoredSequence(
    val stops: List<TimedStop>,
    val acceptedIds: Set<String>,
    val objectiveBrl: Double,
    val sim: SimResult,
    val delayByOrder: Map<String, Double>
)

/** Resultado bruto da enumeração (antes do verificador). */
data class EnumerationOutcome(
    val winner: ScoredSequence,
    val base: ScoredSequence,
    /** Maior objetivo entre as alternativas que NÃO são a vencedora. */
    val runnerUpObjectiveBrl: Double,
    /** Melhor objetivo solo por candidata e segunda melhor inserção solo (regret-2). */
    val soloBestBrl: Map<String, Double>,
    val soloSecondBrl: Map<String, Double>,
    val scenarioJudged: Boolean,
    /** false quando os cenários de bairro discordam no conjunto aceito → não mescla. */
    val scenarioUnanimous: Boolean = true,
    /** Nº de sequências completas avaliadas (auditoria de exaustão). */
    val sequencesEvaluated: Int
)

/**
 * ESTÁGIO B — Enumeração exata de inserções (Spec 1 §3.2, F1.1 + F1.2).
 *
 * Enumera TODAS as sequências de inserção válidas das candidatas na rota ativa
 * (ordem da rota preservada; precedência coleta→entrega; bloco imposto colado)
 * para cada subconjunto de candidatas — incluindo o conjunto vazio: "não mesclar"
 * compete de igual para igual. Objetivo único em R$; atraso sai da propagação de
 * tempos com Forward Time Slack, nunca de estimativa por km.
 */
class ExactEnumerator(private val params: ExactJudgeParams) {

    private data class OrderInfo(
        val app: String,
        val effectiveValueBrl: Double,
        val missionAtRiskBrl: Double,
        val isNew: Boolean
    )

    /** Contexto materializado de um cenário (pontos de entrega já resolvidos). */
    private inner class Ctx(
        val request: ExactRequest,
        val routeTimed: List<TimedStop>,
        val candStops: Map<String, Pair<TimedStop, TimedStop>>,
        val infos: Map<String, OrderInfo>,
        val defaultWaitIds: Set<String>,
        val imposedIds: Set<String>,
        val provider: LegProvider
    ) {
        /**
         * addedKm por candidata (semântica do oráculo da síntese, geométrico,
         * independente do provedor de pernas). Só calculado com teto presente.
         */
        val detourKm: Map<String, Double> by lazy {
            val route = routeTimed.map { DetourMeasure.DStop(it.orderId, it.type, it.point, it.promisedByMinute, it.readyInMinutes) }
            candStops.mapValues { (id, pd) ->
                val (p, d) = pd
                DetourMeasure.addedKm(
                    request.position, route,
                    DetourMeasure.DStop(p.orderId, p.type, p.point, null, p.readyInMinutes),
                    DetourMeasure.DStop(d.orderId, d.type, d.point, d.promisedByMinute, null),
                    request.rain, imposedBlock = id in imposedIds
                )
            }
        }
        val baseSim: SimResult = simulate(request.position, routeTimed, request.basePoint, defaultWaitIds, provider)
        val baseScored: ScoredSequence = score(request, routeTimed, baseSim, infos, null, routeTimed, baseSim)
    }

    fun evaluate(request: ExactRequest, survivors: List<ExactCandidate>): EnumerationOutcome {
        val neighborhood = survivors.filter { it.dropoffGranularity == DestinationGranularity.NEIGHBORHOOD }
        if (neighborhood.isEmpty()) {
            return evaluateScenario(request, survivors, emptyMap(), scenarioJudged = false)
        }
        // Destino só-bairro (F1.5): combinações centróide × pior caso de cada
        // destino-bairro. A mescla só vence se vencer em TODOS os cenários com o
        // MESMO conjunto aceito; reporta-se o pior caso.
        var combos: List<Map<String, GeoPoint>> = listOf(emptyMap())
        for (c in neighborhood) {
            val next = ArrayList<Map<String, GeoPoint>>()
            for (base in combos) {
                next += base + (c.orderId to c.dropoffPoint.value!!)
                next += base + (c.orderId to c.dropoffWorstCasePoint!!)
            }
            combos = next
        }
        val outcomes = combos.map { evaluateScenario(request, survivors, it, scenarioJudged = true) }
        val winnerSets = outcomes.map { it.winner.acceptedIds }.toSet()
        val unanimous = winnerSets.size == 1
        val worst = outcomes.minByOrNull { it.winner.objectiveBrl }!!
        return if (unanimous) {
            worst.copy(scenarioUnanimous = true)
        } else {
            // Cenários discordam → o veredito seguro é a rota sem mescla.
            worst.copy(winner = worst.base, scenarioUnanimous = false)
        }
    }

    private fun evaluateScenario(
        request: ExactRequest,
        survivors: List<ExactCandidate>,
        dropoffOverride: Map<String, GeoPoint>,
        scenarioJudged: Boolean
    ): EnumerationOutcome {
        val routeTimed = request.routeStops.map { rs ->
            TimedStop(rs.orderId, rs.type, rs.point, rs.app, rs.promisedByMinute, rs.readyInMinutes, isNewPickup = false)
        }
        val infos = HashMap<String, OrderInfo>()
        for (rs in request.routeStops) {
            infos.putIfAbsent(rs.orderId, OrderInfo(rs.app, rs.payoutBrl, 0.0, isNew = false))
        }
        val candStops = HashMap<String, Pair<TimedStop, TimedStop>>()
        val defaultWaitIds = HashSet<String>()
        for (c in survivors) {
            if (c.readyIn.value == null) defaultWaitIds += c.orderId
            val pickup = TimedStop(
                c.orderId, StopType.PICKUP, c.pickupPoint.value!!, c.app,
                promisedByMinute = null, readyInMinutes = c.readyIn.value, isNewPickup = true
            )
            val drop = TimedStop(
                c.orderId, StopType.DROPOFF,
                dropoffOverride[c.orderId] ?: c.dropoffPoint.value!!, c.app,
                promisedByMinute = c.promisedBy.value, readyInMinutes = null, isNewPickup = false
            )
            candStops[c.orderId] = pickup to drop
            infos[c.orderId] = OrderInfo(
                c.app,
                effectiveValueBrl = c.payout.value!! - c.bonusPortionBrl * params.bonusRiskDiscount,
                missionAtRiskBrl = c.missionAtRiskBrl,
                isNew = true
            )
        }
        val imposedIds = survivors.filter { it.imposedBlock }.map { it.orderId }.toSet()
        val routeOrderCount = request.routeStops.map { it.orderId }.toSet().size
        // Matriz de tempos DESTE julgamento: a fonte vem no pedido (malha
        // viária real quando disponível); sem fonte, a estimativa da Spec 1.
        val provider = request.legProvider ?: EstimateLegProvider(params.effectiveFor(request.rain))
        val ctx = Ctx(request, routeTimed, candStops, infos, defaultWaitIds, imposedIds, provider)

        var evaluated = 0
        var best: ScoredSequence = ctx.baseScored
        val allScored = ArrayList<ScoredSequence>()
        val soloObjectives = HashMap<String, MutableList<Double>>()

        fun consider(stops: List<TimedStop>) {
            evaluated++
            val sim = simulate(request.position, stops, request.basePoint, defaultWaitIds, provider)
            val scored = score(request, stops, sim, infos, ctx)
            // Teto de rotas simultâneas vale também para o conjunto: rota com 1
            // pedido + 2 candidatas NÃO pode virar 3 rotas (regra dura).
            if (routeOrderCount + scored.acceptedIds.size > params.maxActiveOrders) return
            allScored += scored
            if (scored.acceptedIds.size == 1) {
                soloObjectives.getOrPut(scored.acceptedIds.first()) { ArrayList() } += scored.objectiveBrl
            }
            val better = scored.objectiveBrl > best.objectiveBrl + 1e-9
            val tiePreferLess = abs(scored.objectiveBrl - best.objectiveBrl) <= 1e-9 &&
                (scored.acceptedIds.size < best.acceptedIds.size ||
                    (scored.acceptedIds.size == best.acceptedIds.size &&
                        seqKey(stops) < seqKey(best.stops)))
            if (better || tiePreferLess) best = scored
        }

        val newIds = survivors.map { it.orderId }
        val current = ArrayList<TimedStop>()
        fun recurse(routeIdx: Int, pickedUp: Set<String>, delivered: Set<String>, mustDropNext: String?) {
            if (mustDropNext != null) {
                current += candStops[mustDropNext]!!.second
                recurse(routeIdx, pickedUp, delivered + mustDropNext, null)
                current.removeAt(current.lastIndex)
                return
            }
            if (routeIdx == routeTimed.size && pickedUp == delivered) {
                consider(ArrayList(current))
            }
            if (routeIdx < routeTimed.size) {
                current += routeTimed[routeIdx]
                recurse(routeIdx + 1, pickedUp, delivered, null)
                current.removeAt(current.lastIndex)
            }
            for (id in newIds) {
                if (id !in pickedUp) {
                    current += candStops[id]!!.first
                    recurse(routeIdx, pickedUp + id, delivered, if (id in imposedIds) id else null)
                    current.removeAt(current.lastIndex)
                } else if (id !in delivered) {
                    current += candStops[id]!!.second
                    recurse(routeIdx, pickedUp, delivered + id, null)
                    current.removeAt(current.lastIndex)
                }
            }
        }
        recurse(0, emptySet(), emptySet(), null)

        val winnerKey = seqKey(best.stops)
        val runnerUp = allScored.filter { seqKey(it.stops) != winnerKey }
            .maxOfOrNull { it.objectiveBrl } ?: best.objectiveBrl

        val soloBest = HashMap<String, Double>()
        val soloSecond = HashMap<String, Double>()
        for ((id, objs) in soloObjectives) {
            val sorted = objs.sortedDescending()
            soloBest[id] = sorted[0]
            soloSecond[id] = if (sorted.size > 1) sorted[1] else Double.NEGATIVE_INFINITY
        }

        // Regret-2 (F1.3) como desempate declarado: conjuntos solo dentro do
        // epsilon → vence o de maior regret. Com epsilon = 0, argmax puro.
        var winner = best
        if (params.regretTieEpsilonBrl > 0.0 && winner.acceptedIds.size == 1) {
            val winnerId = winner.acceptedIds.first()
            for ((id, obj) in soloBest) {
                if (id == winnerId) continue
                if (abs(obj - winner.objectiveBrl) <= params.regretTieEpsilonBrl) {
                    val regretNew = regret(soloBest, soloSecond, id)
                    val regretWin = regret(soloBest, soloSecond, winnerId)
                    if (regretNew > regretWin) {
                        val alt = allScored.filter { it.acceptedIds == setOf(id) }
                            .maxByOrNull { it.objectiveBrl }
                        if (alt != null) winner = alt
                    }
                }
            }
        }

        return EnumerationOutcome(
            winner = winner,
            base = ctx.baseScored,
            runnerUpObjectiveBrl = runnerUp,
            soloBestBrl = soloBest,
            soloSecondBrl = soloSecond,
            scenarioJudged = scenarioJudged,
            scenarioUnanimous = true,
            sequencesEvaluated = evaluated
        )
    }

    private fun regret(best: Map<String, Double>, second: Map<String, Double>, id: String): Double {
        val b = best[id] ?: return Double.NEGATIVE_INFINITY
        val s = second[id] ?: Double.NEGATIVE_INFINITY
        return if (s == Double.NEGATIVE_INFINITY) Double.POSITIVE_INFINITY else b - s
    }

    /**
     * Propagação de tempos com a regra da espera default: coleta nova sem tempo
     * de preparo lido espera o default conservador a partir da chegada (F4.1 até
     * calibrar) — nunca zero fingido. Inclui o passe de Forward Time Slack.
     */
    private fun simulate(
        position: GeoPoint,
        stops: List<TimedStop>,
        basePoint: GeoPoint?,
        defaultWaitIds: Set<String>,
        provider: LegProvider
    ): SimResult {
        var km = 0.0
        var clock = 0.0
        var cur = position
        val arrivals = ArrayList<Double>(stops.size)
        val waits = ArrayList<Double>(stops.size)
        for (s in stops) {
            val leg = provider.leg(cur, s.point)
            km += leg.km
            clock += leg.minutes
            val arrival = clock
            var wait = 0.0
            if (s.type == StopType.PICKUP) {
                val ready = when {
                    s.readyInMinutes != null -> s.readyInMinutes
                    s.orderId in defaultWaitIds -> arrival + params.storeWaitDefaultMin
                    else -> null
                }
                if (ready != null && clock < ready) {
                    wait = ready - clock
                    clock = ready
                }
            }
            arrivals += arrival
            waits += wait
            clock += params.dwellMinutesPerStop
            cur = s.point
        }
        if (basePoint != null && stops.isNotEmpty()) {
            km += provider.leg(cur, basePoint).km
        }
        val fts = MutableList(stops.size) { Double.POSITIVE_INFINITY }
        var slackAhead = Double.POSITIVE_INFINITY
        for (i in stops.indices.reversed()) {
            val deadline = if (stops[i].type == StopType.DROPOFF) stops[i].promisedByMinute else null
            val own = if (deadline != null) deadline - arrivals[i] else Double.POSITIVE_INFINITY
            val via = if (i + 1 < stops.size) slackAhead + waits[i + 1] else Double.POSITIVE_INFINITY
            val f = minOf(own, via)
            fts[i] = f
            slackAhead = f
        }
        return SimResult(km, clock, arrivals, waits, fts)
    }

    private fun score(
        request: ExactRequest,
        stops: List<TimedStop>,
        sim: SimResult,
        infos: Map<String, OrderInfo>,
        ctx: Ctx? = null,
        baseStops: List<TimedStop>? = null,
        baseSim: SimResult? = null
    ): ScoredSequence {
        val bStops = baseStops ?: ctx!!.routeTimed
        val bSim = baseSim ?: ctx!!.baseSim
        val acceptedIds = stops.filter { infos[it.orderId]?.isNew == true }.map { it.orderId }.toSet()
        val newIds = infos.filterValues { it.isNew }.keys
        val delays = ExactTimeEngine.delaysByOrder(bStops, bSim, stops, sim, newIds)
        // Teto de desvio do assinante + piso de custo/km (só com teto presente
        // e alguma candidata aceita; a base nunca é cortada).
        val detourCap = params.maxDetourKm
        if (detourCap != null && acceptedIds.isNotEmpty() && ctx != null) {
            // Grandeza = addedKm POR CANDIDATA (DetourMeasure), não o km da sequência.
            for (id in acceptedIds) {
                val detourKm = ctx.detourKm.getValue(id)
                val value = infos[id]?.effectiveValueBrl ?: 0.0
                if (detourKm > detourCap + 1e-9 ||
                    value < params.costPerKmBrl * maxOf(0.0, detourKm) - 1e-9
                ) {
                    return ScoredSequence(stops, acceptedIds, Double.NEGATIVE_INFINITY, sim, delays)
                }
            }
        }
        var penalty = 0.0
        for ((oid, d) in delays) {
            val cap = params.hardCapFor(infos[oid]?.app ?: "")
            when {
                d > cap + 1e-9 ->
                    return ScoredSequence(stops, acceptedIds, Double.NEGATIVE_INFINITY, sim, delays)
                d > params.delayToleranceMin ->
                    penalty += (d - params.delayToleranceMin) * params.delayPenaltyPerMinuteBrl
            }
        }
        var v = 0.0
        for (oid in stops.map { it.orderId }.toSet()) v += infos[oid]?.effectiveValueBrl ?: 0.0
        v -= params.costPerKmBrl * sim.totalKm
        v -= penalty
        // OBJETIVO v1.1 (27/12/2026, régua do laboratório virada fórmula):
        // custo de oportunidade do tempo ADICIONADO à rota (E2). Cada minuto a
        // mais no relógio custa a taxa que a própria rota rende por minuto —
        // ou, sem valor de rota conhecido, o valor pessoal do minuto. As
        // esperas em coleta nova entram aqui dentro (são minutos do relógio),
        // sem a cobrança separada da Spec 1: cobrar duas vezes o mesmo minuto
        // era dupla contagem. Uma mesclagem só vence se render por minuto
        // adicionado MAIS que a rota rende — é o E2 como desigualdade.
        val addedMin = maxOf(0.0, sim.totalMinutes - bSim.totalMinutes)
        v -= addedMin * opportunityRatePerMinute(infos, bSim)
        // Missão da ROTA (E4 com prazo, modelo do oráculo): sequência cujo
        // relógio total estoura o prazo perde o valor em risco — inclusive a
        // base, se ela sozinha já estoura (aí a missão já era, para todos).
        val missionDeadline = request.missionDeadlineMin
        if (missionDeadline != null && sim.totalMinutes > missionDeadline) {
            v -= request.missionAtRiskBrl
        }
        for (oid in acceptedIds) v -= infos[oid]?.missionAtRiskBrl ?: 0.0
        return ScoredSequence(stops, acceptedIds, v, sim, delays)
    }

    /**
     * Taxa de oportunidade (R$/min): valor conhecido da rota ÷ duração da
     * rota sozinha. Sem valor de rota conhecido, o valor pessoal do minuto
     * dos parâmetros. Derivação de INSUMO (não é busca): o verificador a
     * reimplementa com as mesmas três linhas, de propósito.
     */
    private fun opportunityRatePerMinute(infos: Map<String, OrderInfo>, baseSim: SimResult): Double {
        val routePayout = infos.values.filter { !it.isNew }.sumOf { it.effectiveValueBrl }
        return if (routePayout > 0.0 && baseSim.totalMinutes > 0.0) {
            routePayout / baseSim.totalMinutes
        } else params.timeValuePerMinuteBrl
    }

    private fun seqKey(stops: List<TimedStop>): String =
        stops.joinToString(",") { "${it.orderId}:${it.type}" }
}
