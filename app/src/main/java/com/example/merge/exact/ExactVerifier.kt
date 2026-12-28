package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import kotlin.math.abs
import kotlin.math.max

/**
 * ESTÁGIO C — Verificador determinístico (Spec 1 §3.2, F6.B6).
 *
 * Segundo caminho de código, deliberadamente simples e INDEPENDENTE do
 * otimizador: não chama o enumerador nem o motor de tempos dele — simula a
 * sequência final com laços próprios e recalcula o objetivo do zero.
 * Confere: (i) procedência dos campos decisivos; (ii) teto de atraso de cada
 * pedido; (iii) "A sozinho vale" (Opus 1d); (iv) latência ponta a ponta dentro
 * do orçamento da superfície; (v) certificado — o objetivo recalculado tem que
 * bater com o do otimizador. Qualquer veto → o veredito é calado.
 */
class ExactVerifier(private val params: ExactJudgeParams) {

    private data class VStop(
        val orderId: String, val type: StopType, val point: GeoPoint,
        val app: String, val promisedBy: Double?, val readyIn: Double?,
        val newPickup: Boolean, val defaultWait: Boolean
    )

    private data class VSim(
        val km: Double, val totalMinutes: Double,
        val arrivals: Map<String, Double>, val waits: Map<String, Double>
    )

    /**
     * Simulação própria (independente): chegada = relógio acumulado perna a
     * perna. As PERNAS vêm da fonte do pedido (insumo compartilhado — malha
     * viária ou estimativa); a propagação é deste código, não do enumerador.
     */
    private fun simulate(
        position: GeoPoint, stops: List<VStop>, basePoint: GeoPoint?, provider: LegProvider
    ): VSim {
        var km = 0.0
        var clock = 0.0
        var cur = position
        val arrivals = HashMap<String, Double>()
        val waits = HashMap<String, Double>()
        for (s in stops) {
            val leg = provider.leg(cur, s.point)
            km += leg.km
            clock += leg.minutes
            arrivals["${s.orderId}:${s.type}"] = clock
            var w = 0.0
            if (s.type == StopType.PICKUP) {
                val ready = when {
                    s.readyIn != null -> s.readyIn
                    s.defaultWait -> clock + params.storeWaitDefaultMin
                    else -> null
                }
                if (ready != null && clock < ready) {
                    w = ready - clock
                    clock = ready
                }
            }
            waits["${s.orderId}:${s.type}"] = w
            clock += params.dwellMinutesPerStop
            cur = s.point
        }
        if (basePoint != null && stops.isNotEmpty()) {
            km += provider.leg(cur, basePoint).km
        }
        return VSim(km, clock, arrivals, waits)
    }

    private fun toVStops(
        request: ExactRequest,
        accepted: List<ExactCandidate>,
        sequence: List<StopRef>?,
        pointOverride: Map<String, GeoPoint> = emptyMap()
    ): List<VStop> {
        val routeByKey = request.routeStops.associateBy { "${it.orderId}:${it.type}" }
        val candById = accepted.associateBy { it.orderId }
        val keys = sequence?.map { "${it.orderId}:${it.type}" }
            ?: (request.routeStops.map { "${it.orderId}:${it.type}" } +
                accepted.flatMap { listOf("${it.orderId}:${StopType.PICKUP}", "${it.orderId}:${StopType.DROPOFF}") })
        return keys.map { key ->
            val rs = routeByKey[key]
            if (rs != null) {
                VStop(rs.orderId, rs.type, rs.point, rs.app, rs.promisedByMinute, rs.readyInMinutes,
                    newPickup = false, defaultWait = false)
            } else {
                val oid = key.substringBefore(":")
                val type = StopType.valueOf(key.substringAfter(":"))
                val c = candById.getValue(oid)
                if (type == StopType.PICKUP) {
                    VStop(oid, type, pointOverride[key] ?: c.pickupPoint.value!!, c.app, null,
                        c.readyIn.value, newPickup = true, defaultWait = c.readyIn.value == null)
                } else {
                    // Sem override (ex.: solo da âncora), destino-bairro é conferido
                    // no pior caso; com override, usa o ponto da sequência vencedora.
                    val pt = pointOverride[key]
                        ?: if (c.dropoffGranularity == DestinationGranularity.NEIGHBORHOOD) {
                            c.dropoffWorstCasePoint!!
                        } else c.dropoffPoint.value!!
                    VStop(oid, type, pt, c.app, c.promisedBy.value, null,
                        newPickup = false, defaultWait = false)
                }
            }
        }
    }

    /**
     * addedKm da candidata (oráculo da síntese) a partir do pedido; pontos de
     * coleta/entrega vêm da sequência vencedora (cenário de bairro incluído).
     */
    internal fun candidateDetourKm(
        request: ExactRequest, c: ExactCandidate, points: Map<String, GeoPoint>
    ): Double {
        val route = request.routeStops.map {
            DetourMeasure.DStop(it.orderId, it.type, it.point, it.promisedByMinute, it.readyInMinutes)
        }
        val pu = points["${c.orderId}:${StopType.PICKUP}"] ?: c.pickupPoint.value!!
        val dr = points["${c.orderId}:${StopType.DROPOFF}"] ?: c.dropoffPoint.value!!
        return DetourMeasure.addedKm(
            request.position, route,
            DetourMeasure.DStop(c.orderId, StopType.PICKUP, pu, null, c.readyIn.value),
            DetourMeasure.DStop(c.orderId, StopType.DROPOFF, dr, c.promisedBy.value, null),
            request.rain, imposedBlock = c.imposedBlock
        )
    }

    /** Objetivo recalculado do zero para uma sequência (mesma fórmula, outro código). */
    private fun objective(
        request: ExactRequest,
        accepted: List<ExactCandidate>,
        sequence: List<StopRef>?,
        pointOverride: Map<String, GeoPoint> = emptyMap(),
        provider: LegProvider
    ): Double {
        val stops = toVStops(request, accepted, sequence, pointOverride)
        val sim = simulate(request.position, stops, request.basePoint, provider)
        val baseStops = toVStops(request, emptyList(), null)
        val baseSim = simulate(request.position, baseStops, request.basePoint, provider)
        val candById = accepted.associateBy { it.orderId }
        val routePayout = request.routeStops.distinctBy { it.orderId }.sumOf { it.payoutBrl }
        var v = routePayout
        for (c in accepted) v += c.payout.value!! - c.bonusPortionBrl * params.bonusRiskDiscount
        v -= params.costPerKmBrl * sim.km
        // Atrasos e penalidades, recalculados parada a parada.
        val orderIds = stops.map { it.orderId }.toSet()
        for (oid in orderIds) {
            val arr = sim.arrivals["$oid:${StopType.DROPOFF}"] ?: continue
            val isNew = oid in candById
            val delay = if (isNew) {
                val promised = candById.getValue(oid).promisedBy.value
                if (promised != null) max(0.0, arr - promised) else 0.0
            } else {
                val baseArr = baseSim.arrivals["$oid:${StopType.DROPOFF}"]
                if (baseArr != null) arr - baseArr else 0.0
            }
            val app = candById[oid]?.app
                ?: request.routeStops.firstOrNull { it.orderId == oid }?.app ?: ""
            val cap = params.hardCapFor(app)
            if (delay > cap + 1e-9) return Double.NEGATIVE_INFINITY
            if (delay > params.delayToleranceMin) {
                v -= (delay - params.delayToleranceMin) * params.delayPenaltyPerMinuteBrl
            }
        }
        // Objetivo v1.1 (espelho independente): custo de oportunidade do
        // tempo adicionado à rota (E2) — taxa = valor da rota ÷ duração dela
        // sozinha; sem valor conhecido, o valor pessoal do minuto. Esperas
        // estão dentro do relógio (sem cobrança separada, como no enumerador).
        val addedMin = max(0.0, sim.totalMinutes - baseSim.totalMinutes)
        val rate = if (routePayout > 0.0 && baseSim.totalMinutes > 0.0) {
            routePayout / baseSim.totalMinutes
        } else params.timeValuePerMinuteBrl
        v -= addedMin * rate
        // Missão da rota (E4 com prazo): estourou o relógio, perde o valor.
        val missionDeadline = request.missionDeadlineMin
        if (missionDeadline != null && sim.totalMinutes > missionDeadline) {
            v -= request.missionAtRiskBrl
        }
        for (c in accepted) {
            v -= c.missionAtRiskBrl
        }
        return v
    }

    fun verify(
        request: ExactRequest,
        survivors: List<ExactCandidate>,
        outcome: EnumerationOutcome
    ): Certificate {
        val checks = ArrayList<String>()
        val vetoes = ArrayList<String>()
        val winner = outcome.winner
        val accepted = survivors.filter { it.orderId in winner.acceptedIds }
        val seqRefs = winner.stops.map { StopRef(it.orderId, it.type) }
        // Fonte de pernas do pedido (insumo): a mesma que o enumerador leu.
        val provider = request.legProvider ?: EstimateLegProvider(params.effectiveFor(request.rain))

        // (i) Procedência dos campos decisivos das candidatas aceitas.
        for (c in accepted) {
            if (c.payout.provenance != Provenance.READ || c.pickupPoint.provenance != Provenance.READ ||
                c.dropoffPoint.provenance != Provenance.READ
            ) vetoes += "procedencia:${c.orderId}"
            if (c.dropoffGranularity == DestinationGranularity.NEIGHBORHOOD && c.dropoffWorstCasePoint == null) {
                vetoes += "bairro-sem-pior-caso:${c.orderId}"
            }
        }
        checks += "procedencia"

        // (v) Certificado: objetivo recalculado bate com o do otimizador
        // (nos pontos exatos da sequência vencedora, incl. cenário de bairro).
        val winnerPoints = winner.stops.associate { "${it.orderId}:${it.type}" to it.point }
        val recomputed = objective(request, accepted, seqRefs, winnerPoints, provider)
        val tol = 1e-6 * max(1.0, abs(winner.objectiveBrl))
        if (recomputed == Double.NEGATIVE_INFINITY || abs(recomputed - winner.objectiveBrl) > tol) {
            vetoes += "certificado:objetivo-diverge"
        }
        checks += "certificado"

        // (ii) Teto de atraso por pedido, na simulação independente.
        val stops = toVStops(request, accepted, seqRefs, winnerPoints)
        val sim = simulate(request.position, stops, request.basePoint, provider)
        val baseStops = toVStops(request, emptyList(), null)
        val baseSim = simulate(request.position, baseStops, request.basePoint, provider)
        val candById = accepted.associateBy { it.orderId }
        for (oid in stops.map { it.orderId }.toSet()) {
            val arr = sim.arrivals["$oid:${StopType.DROPOFF}"] ?: continue
            val delay = if (oid in candById) {
                val promised = candById.getValue(oid).promisedBy.value
                if (promised != null) max(0.0, arr - promised) else 0.0
            } else {
                val baseArr = baseSim.arrivals["$oid:${StopType.DROPOFF}"]
                if (baseArr != null) arr - baseArr else 0.0
            }
            val app = candById[oid]?.app
                ?: request.routeStops.firstOrNull { it.orderId == oid }?.app ?: ""
            if (delay > params.hardCapFor(app) + 1e-9) vetoes += "teto-atraso:$oid"
        }
        checks += "teto-atraso"

        // (ii-b) Teto de desvio e piso de custo/km do assinante, na simulação
        // independente (km próprios deste verificador, não os do enumerador).
        val detourCap = params.maxDetourKm
        if (detourCap != null && accepted.isNotEmpty()) {
            // addedKm POR CANDIDATA (DetourMeasure), calculado aqui a partir do
            // pedido e dos pontos da vencedora — não lê nada do enumerador.
            for (c in accepted) {
                val detourKm = candidateDetourKm(request, c, winnerPoints)
                if (detourKm > detourCap + 1e-9) vetoes += "teto-desvio:${c.orderId}:${"%.2f".format(java.util.Locale.US, detourKm)}km>${detourCap}km"
                val marginal = c.payout.value!! - c.bonusPortionBrl * params.bonusRiskDiscount
                if (marginal < params.costPerKmBrl * max(0.0, detourKm) - 1e-9) vetoes += "piso-km:${c.orderId}:${"%.2f".format(java.util.Locale.US, marginal)}<${"%.2f".format(java.util.Locale.US, params.costPerKmBrl * max(0.0, detourKm))}"
            }
            checks += "teto-desvio-piso"
        }

        // (iii) "A sozinho vale": com 2+ aceitas e a âncora entre elas, a rota só
        // com a âncora (melhor inserção dela, por enumeração própria) tem que
        // vencer a rota sem mescla.
        val anchor = survivors.filter { it.isAnchor }.minByOrNull { it.readAtMs }
            ?: survivors.minByOrNull { it.readAtMs }
        if (anchor != null && anchor.orderId in winner.acceptedIds && winner.acceptedIds.size >= 2) {
            val soloObj = bestSoloObjective(request, anchor, provider)
            val baseObj = objective(request, emptyList(), null, provider = provider)
            if (!(soloObj > baseObj + 1e-9)) vetoes += "a-sozinho-nao-vale:${anchor.orderId}"
            checks += "a-sozinho-vale"
        }

        // (iv) Latência ponta a ponta dentro do orçamento da superfície mais apertada.
        val latency = request.endToEndLatencyMs
        if (latency != null && accepted.isNotEmpty()) {
            val budget = accepted.minOf { params.latencyBudgetFor(it.app) }
            if (latency > budget) vetoes += "latencia:${latency}ms>${budget}ms"
            checks += "latencia"
        } else {
            checks += "latencia-nao-medida"
        }

        return Certificate(
            passed = vetoes.isEmpty(),
            recomputedObjectiveBrl = recomputed,
            checks = checks,
            vetoes = vetoes
        )
    }

    /** Melhor objetivo inserindo só a âncora (enumeração própria, posições i≤j). */
    private fun bestSoloObjective(request: ExactRequest, anchor: ExactCandidate, provider: LegProvider): Double {
        val routeKeys = request.routeStops.map { "${it.orderId}:${it.type}" }
        val pickKey = "${anchor.orderId}:${StopType.PICKUP}"
        val dropKey = "${anchor.orderId}:${StopType.DROPOFF}"
        var best = Double.NEGATIVE_INFINITY
        val n = routeKeys.size
        for (i in 0..n) {
            for (j in i..n) {
                val keys = ArrayList<String>()
                keys += routeKeys.subList(0, i)
                keys += pickKey
                keys += routeKeys.subList(i, j)
                keys += dropKey
                keys += routeKeys.subList(j, n)
                if (anchor.imposedBlock && j != i) continue
                val refs = keys.map {
                    StopRef(it.substringBefore(":"), StopType.valueOf(it.substringAfter(":")))
                }
                val obj = objective(request, listOf(anchor), refs, provider = provider)
                if (obj > best) best = obj
            }
        }
        return best
    }
}
