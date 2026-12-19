package com.example.merge

import kotlin.math.max
import kotlin.math.min

/**
 * E3 — Motor em INTERVALOS (Kotlin puro, sem Android, sem solver, sem rede).
 *
 * Decisão em 3 zonas sobre 3 cenários (otimista / P50 / pessimista):
 *  - VERDE  (MESCLAR): só se o cenário PESSIMISTA passar e nenhuma trava de fonte estiver ativa.
 *  - VERMELHA: se até o cenário OTIMISTA falhar.
 *  - AMARELA: o meio. NUNCA vira verde (nem por voto, nem por média).
 *  - SILENCIO: dado essencial desconhecido (geometria, valor). Nenhuma sugestão, nenhum número inventado.
 * Todos os números padrão são PREMISSAS conservadoras e ajustáveis, não medições.
 */

/** Intervalo com P50 no meio. lo <= p50 <= hi. */
data class Interval(val lo: Double, val p50: Double, val hi: Double) {
    init { require(lo <= p50 && p50 <= hi) { "Interval fora de ordem" } }
}

enum class Scenario { OPTIMISTIC, P50, PESSIMISTIC }

enum class Zone { GREEN, YELLOW, RED, SILENT }

/** Qualidade da coordenada. CENTROID (CEP/bairro) e UNKNOWN impedem verde. */
enum class GeoQuality(val radiusKm: Double?, val blocksGreen: Boolean) {
    ADDRESS(0.05, false),       // endereço de rua geocodificado ou digitado e confirmado
    CENTROID(1.0, true),        // centroide de CEP/bairro: erro grande
    UNKNOWN(null, true)         // sem coordenada confiável => silêncio
}

enum class DestinationType { HOUSE, APARTMENT, COMMERCIAL, UNKNOWN }

/** Estatística de tempo de serviço (min). Só é "confiável" com amostras suficientes. */
data class ServiceStat(val p20: Double, val p50: Double, val p80: Double, val samples: Int) {
    init { require(p20 >= 0 && p20 <= p50 && p50 <= p80) { "ServiceStat fora de ordem" } }
    val reliable: Boolean get() = samples >= MIN_SAMPLES

    fun at(s: Scenario): Double = when (s) {
        Scenario.OPTIMISTIC -> p20; Scenario.P50 -> p50; Scenario.PESSIMISTIC -> p80
    }

    companion object {
        const val MIN_SAMPLES = 5
        /** Premissa conservadora para quem não tem amostra: NÃO confiável (samples = 0). */
        val DEFAULT_WAIT = ServiceStat(1.0, 5.0, 12.0, 0)
        val DEFAULT_HANDOFF = ServiceStat(0.5, 1.5, 3.0, 0)
        val DEFAULT_DROPOFF = ServiceStat(1.0, 2.5, 6.0, 0)

        /** Percentis por posto mais próximo; null se não houver amostra válida. */
        fun fromSamples(samples: List<Double>): ServiceStat? {
            val v = samples.filter { it.isFinite() && it >= 0.0 }.sorted()
            if (v.isEmpty()) return null
            fun pct(p: Double) = v[(Math.ceil(p * v.size).toInt() - 1).coerceIn(0, v.size - 1)]
            return ServiceStat(pct(0.2), pct(0.5), pct(0.8), v.size)
        }
    }
}

/**
 * Tempo de serviço como entidade PRÓPRIA, separada do tempo de rodagem:
 * espera na coleta por loja e entrega por tipo de destino.
 */
class ServiceTimeModel(
    private val storeWait: Map<String, ServiceStat> = emptyMap(),
    private val dropoffByType: Map<DestinationType, ServiceStat> = emptyMap(),
    private val handoff: ServiceStat = ServiceStat.DEFAULT_HANDOFF
) {
    fun wait(storeId: String?): ServiceStat = storeId?.let { storeWait[it] } ?: ServiceStat.DEFAULT_WAIT
    fun handoff(): ServiceStat = handoff
    fun dropoff(t: DestinationType): ServiceStat = dropoffByType[t] ?: ServiceStat.DEFAULT_DROPOFF
}

/** Incerteza de deslocamento por cenário (premissas conservadoras). */
data class TravelUncertainty(
    val speedKmh: Interval = Interval(15.0, 22.0, 26.0),    // lo = pessimista
    val roadFactor: Interval = Interval(1.15, 1.3, 1.5),    // hi = pessimista
    val gpsRadiusKm: Double = 0.03
) {
    init { require(speedKmh.lo > 0.0 && roadFactor.lo >= 1.0) { "parâmetros de viagem inválidos" } }
    fun speed(s: Scenario) = when (s) { Scenario.OPTIMISTIC -> speedKmh.hi; Scenario.P50 -> speedKmh.p50; Scenario.PESSIMISTIC -> speedKmh.lo }
    fun factor(s: Scenario) = when (s) { Scenario.OPTIMISTIC -> roadFactor.lo; Scenario.P50 -> roadFactor.p50; Scenario.PESSIMISTIC -> roadFactor.hi }
}

/**
 * Régua de km por app (R1). Sem calibração NÃO existe conversão: o número do app fica "não verificado".
 * Distância desconhecida (null, <=0, NaN) continua desconhecida: nunca vira 1,0 km nem outro valor.
 */
class AppKmRuler(private val ratios: Map<String, Interval> = emptyMap()) {
    /** Intervalo de km REAL a partir do declarado; null se desconhecido ou app sem calibração. */
    fun realKm(app: String, declaredKm: Double?): Interval? {
        if (declaredKm == null || !declaredKm.isFinite() || declaredKm <= 0.0) return null
        val r = ratios[app] ?: return null
        return Interval(declaredKm * r.lo, declaredKm * r.p50, declaredKm * r.hi)
    }
    fun isCalibrated(app: String) = app in ratios

    companion object {
        const val MIN_PAIRS = 5
        /** Calibra com pares (km declarado, km medido). Menos de [MIN_PAIRS] válidos => sem calibração. */
        fun calibrate(pairs: Map<String, List<Pair<Double, Double>>>): AppKmRuler {
            val m = HashMap<String, Interval>()
            for ((app, p) in pairs) {
                val r = p.filter { it.first > 0 && it.second > 0 && it.first.isFinite() && it.second.isFinite() }
                    .map { it.second / it.first }.sorted()
                if (r.size >= MIN_PAIRS) m[app] = Interval(r.first(), r[(r.size - 1) / 2], r.last())
            }
            return AppKmRuler(m)
        }
    }
}

data class IntervalOffer(
    val orderId: String,
    val pickup: GeoPoint?,
    val dropoff: GeoPoint?,
    val payoutBrl: Double,
    val pickupGeo: GeoQuality = GeoQuality.UNKNOWN,
    val dropoffGeo: GeoQuality = GeoQuality.UNKNOWN,
    val readyInMinutes: Double? = null,
    val promisedByMinute: Double? = null,
    val storeId: String? = null,
    val destType: DestinationType = DestinationType.UNKNOWN,
    val app: String? = null,
    /** Distância coleta→entrega declarada pelo app; null = NÃO lida. */
    val declaredKm: Double? = null
)

data class IntervalPolicy(
    val minNetBrl: Double = 2.0,
    val minNetPerKm: Double = 1.5,
    /** Teto DURO de atraso imposto a paradas já comprometidas (terceiros), em cada cenário. */
    val hardCapThirdPartyDelayMin: Double = 5.0
)

data class ScenarioOutcome(
    val scenario: Scenario,
    val addedKm: Double,
    val addedMinutes: Double,
    val netGainBrl: Double,
    val maxThirdPartyDelayMin: Double,
    val violatesDeadline: Boolean,
    val passes: Boolean
)

data class IntervalResult(
    val zone: Zone,
    val pickupIndex: Int,
    val dropoffIndex: Int,
    /** null quando SILENT ou todas as inserções foram podadas sem simulação completa. */
    val optimistic: ScenarioOutcome?,
    /** P50 é o valor EXIBIDO. */
    val p50: ScenarioOutcome?,
    /** P80/pessimista é o que DECIDE. */
    val pessimistic: ScenarioOutcome?,
    val capReasons: List<String>,
    val reasons: List<String>,
    val candidatesEvaluated: Int,
    val candidatesPruned: Int
) {
    /** Só VERDE pode ser dito como MESCLAR. */
    val mayAdviseMerge: Boolean get() = zone == Zone.GREEN
    val silent: Boolean get() = zone == Zone.SILENT
}

class IntervalEngine(
    private val cost: CostModel = CostModel.DEFAULT,
    private val travel: TravelUncertainty = TravelUncertainty(),
    private val policy: IntervalPolicy = IntervalPolicy(),
    private val service: ServiceTimeModel = ServiceTimeModel(),
    private val ruler: AppKmRuler = AppKmRuler(),
    /** Metadados opcionais das paradas já comprometidas. */
    private val storeOfOrder: Map<String, String> = emptyMap(),
    private val destOfOrder: Map<String, DestinationType> = emptyMap()
) {
    // Parada normalizada para simulação.
    private class P(
        val orderId: String, val type: StopType, val point: GeoPoint, val radius: Double,
        val ready: Double?, val promised: Double?, val svc: ServiceStat, val isNew: Boolean
    )

    private class Sim(val km: Double, val minutes: Double, val arrivals: DoubleArray)

    fun evaluate(route: LiveRoute, offer: IntervalOffer): IntervalResult {
        silentReason(route, offer)?.let { return silent(it) }
        val caps = mutableListOf<String>()
        val existing = route.stops.map { toP(it, caps) }
        val startR = travel.gpsRadiusKm

        val pu = P(offer.orderId, StopType.PICKUP, offer.pickup!!, offer.pickupGeo.radiusKm!!, offer.readyInMinutes, null,
            if (offer.readyInMinutes == null) service.wait(offer.storeId) else service.handoff(), true)
        val dr = P(offer.orderId, StopType.DROPOFF, offer.dropoff!!, offer.dropoffGeo.radiusKm!!, null, offer.promisedByMinute,
            service.dropoff(offer.destType), true)

        // Travas de fonte (cada uma limita a VERDE: no máximo AMARELA)
        if (offer.pickupGeo.blocksGreen) caps += "Coleta localizada só por CEP/bairro (centroide)"
        if (offer.dropoffGeo.blocksGreen) caps += "Entrega localizada só por CEP/bairro (centroide)"
        if (offer.promisedByMinute == null) caps += "Prazo do novo pedido desconhecido"
        if (offer.readyInMinutes == null && !pu.svc.reliable) caps += "Espera na loja sem histórico confiável"
        if (!dr.svc.reliable) caps += "Tempo de entrega desse tipo de destino sem histórico confiável"
        val app = offer.app
        if (app != null) {
            val km = ruler.realKm(app, offer.declaredKm)
            if (km != null) {
                val straight = offer.pickup.distanceKmTo(offer.dropoff)
                val lo = max(0.0, straight - pu.radius - dr.radius) * travel.roadFactor.lo
                val hi = (straight + pu.radius + dr.radius) * travel.roadFactor.hi
                if (km.hi < lo || km.lo > hi) caps += "Distância do app contradiz a geometria"
            }
        }

        val n = existing.size
        val baseSims = Scenario.values().associateWith { simulate(route.position, startR, existing, it) }
                fun base(s: Scenario) = baseSims.getValue(s)

        var best: Cand? = null
        var evaluated = 0
        var pruned = 0
        for (i in 0..n) for (j in i..n) {
            evaluated++
            val seq = buildList(n + 2) {
                addAll(existing.subList(0, i)); add(pu); addAll(existing.subList(i, j)); add(dr); addAll(existing.subList(j, n))
            }
            val c = Cand(i, j + 1)
            // 1) Otimista com poda por prazo de cada parada e teto duro; se falha, VERMELHO e nada mais é simulado.
            c.opt = outcome(route, seq, Scenario.OPTIMISTIC, offer, base(Scenario.OPTIMISTIC), true)
            if (c.opt?.passes == true) {
                c.pess = outcome(route, seq, Scenario.PESSIMISTIC, offer, base(Scenario.PESSIMISTIC), true)
                c.zone = if (c.pess?.passes == true && caps.isEmpty()) Zone.GREEN else Zone.YELLOW
            } else {
                c.zone = Zone.RED; pruned++
            }
            if (best == null || c.betterThan(best)) best = c
        }
        val b = best!!
        // Resultado completo (sem poda) só para a inserção escolhida; P50 é o exibido.
        val bSeq = buildList(n + 2) {
            addAll(existing.subList(0, b.pi)); add(pu); addAll(existing.subList(b.pi, b.di - 1)); add(dr); addAll(existing.subList(b.di - 1, n))
        }
        val o = outcome(route, bSeq, Scenario.OPTIMISTIC, offer, base(Scenario.OPTIMISTIC), false)!!
        val m = outcome(route, bSeq, Scenario.P50, offer, base(Scenario.P50), false)!!
        val p = outcome(route, bSeq, Scenario.PESSIMISTIC, offer, base(Scenario.PESSIMISTIC), false)!!
        // Zona final recalculada só a partir dos resultados completos: amarela nunca promove.
        val zone = when {
            !o.passes -> Zone.RED
            p.passes && caps.isEmpty() -> Zone.GREEN
            else -> Zone.YELLOW
        }
        val reasons = mutableListOf<String>()
        when (zone) {
            Zone.GREEN -> reasons += "Passa até no cenário pessimista (P80)"
            Zone.RED -> reasons += "Falha até no cenário otimista"
            else -> reasons += if (!p.passes) "Passa no otimista, mas falha no pessimista" else "Passaria, mas faltam fontes confiáveis"
        }
        if (p.violatesDeadline || o.violatesDeadline) reasons += "Prazo de alguma parada estourado"
        if (p.maxThirdPartyDelayMin > policy.hardCapThirdPartyDelayMin) reasons += "Atrasa terceiros acima do teto duro no pior caso"
        return IntervalResult(zone, b.pi, b.di, o, m, p, caps, reasons, evaluated, pruned)
    }

    /** Até 3 ofertas: avalia cada uma isolada e a melhor combinação (inserções sequenciais, só passos VERDES). */
    fun evaluateOffers(route: LiveRoute, offers: List<IntervalOffer>): BatchResult {
        require(offers.size in 1..3) { "1 a 3 ofertas" }
        val single = offers.associate { it.orderId to evaluate(route, it) }
        var bestIds: List<String> = emptyList()
        var bestScore = 0.0
        fun rec(cur: LiveRoute, used: List<String>, score: Double) {
            if (used.isNotEmpty() && score > bestScore) { bestScore = score; bestIds = used }
            for (o in offers) {
                if (o.orderId in used) continue
                val r = evaluate(cur, o)
                if (r.zone != Zone.GREEN) continue
                val p = r.pessimistic!!
                val next = insertInto(cur, o, r)
                rec(next, used + o.orderId, score + p.netGainBrl)
            }
        }
        rec(route, emptyList(), 0.0)
        return BatchResult(single, bestIds, bestScore)
    }

    data class BatchResult(val single: Map<String, IntervalResult>, val bestGreenCombination: List<String>, val pessimisticNetBrl: Double)

    private fun insertInto(route: LiveRoute, o: IntervalOffer, r: IntervalResult): LiveRoute {
        val ps = Stop(o.orderId, StopType.PICKUP, o.pickup!!, readyInMinutes = o.readyInMinutes, source = StopSource.MANUAL, confidence = 0.9)
        val ds = Stop(o.orderId, StopType.DROPOFF, o.dropoff!!, promisedByMinute = o.promisedByMinute, source = StopSource.MANUAL, confidence = 0.9)
        val s = route.stops
        val list = buildList {
            addAll(s.subList(0, r.pickupIndex)); add(ps); addAll(s.subList(r.pickupIndex, r.dropoffIndex - 1)); add(ds); addAll(s.subList(r.dropoffIndex - 1, s.size))
        }
        return LiveRoute(route.position, list)
    }

    private class Cand(val pi: Int, val di: Int) {
        var zone = Zone.RED
        var opt: ScenarioOutcome? = null
        var pess: ScenarioOutcome? = null
        private fun rank() = when (zone) { Zone.GREEN -> 2; Zone.YELLOW -> 1; else -> 0 }
        private fun key(): Double = (if (zone == Zone.RED) opt?.netGainBrl else pess?.netGainBrl) ?: Double.NEGATIVE_INFINITY
        fun betterThan(o: Cand): Boolean {
            if (rank() != o.rank()) return rank() > o.rank()
            return key() > o.key()
        }
    }

    private fun silentReason(route: LiveRoute, o: IntervalOffer): String? {
        fun ok(p: GeoPoint?) = p != null && p.lat.isFinite() && p.lng.isFinite() && p.lat in -90.0..90.0 && p.lng in -180.0..180.0
        return when {
            !ok(o.pickup) || !ok(o.dropoff) -> "Sem coordenada real de coleta/entrega: distância desconhecida"
            o.pickupGeo == GeoQuality.UNKNOWN || o.dropoffGeo == GeoQuality.UNKNOWN -> "Fonte da coordenada desconhecida"
            !o.payoutBrl.isFinite() || o.payoutBrl <= 0.0 -> "Valor da oferta não lido"
            route.stops.any { it.orderId == o.orderId } -> "Pedido já está na rota"
            else -> null
        }
    }

    private fun silent(r: String) = IntervalResult(Zone.SILENT, -1, -1, null, null, null, emptyList(), listOf(r), 0, 0)

    private fun toP(s: Stop, caps: MutableList<String>): P {
        val good = s.source != null && s.confidence >= 0.5
        if (!good && "Parada da rota com localização pouco confiável" !in caps) caps += "Parada da rota com localização pouco confiável"
        val radius = if (good) GeoQuality.ADDRESS.radiusKm!! else GeoQuality.CENTROID.radiusKm!!
        val svc = if (s.type == StopType.PICKUP) {
            if (s.readyInMinutes == null) service.wait(storeOfOrder[s.orderId]) else service.handoff()
        } else service.dropoff(destOfOrder[s.orderId] ?: DestinationType.UNKNOWN)
        return P(s.orderId, s.type, s.point, radius, s.readyInMinutes, s.promisedByMinute, svc, false)
    }

    /** Simula a sequência num cenário (a poda por prazo de cada parada fica em [outcome]). */
    private fun simulate(start: GeoPoint, startR: Double, seq: List<P>, sc: Scenario): Sim {
        val f = travel.factor(sc); val v = travel.speed(sc)
        var km = 0.0; var clock = 0.0; var cur = start; var curR = startR
        val arr = DoubleArray(seq.size)
        for ((k, s) in seq.withIndex()) {
            val d = cur.distanceKmTo(s.point)
            val err = curR + s.radius
            val eff = when (sc) { Scenario.OPTIMISTIC -> max(0.0, d - err); Scenario.P50 -> d; Scenario.PESSIMISTIC -> d + err }
            val leg = eff * f
            km += leg; clock += leg / v * 60.0
            if (s.type == StopType.PICKUP) {
                if (s.ready != null) clock = max(clock, s.ready)
                else clock += s.svc.at(sc)        // espera estimada quando o preparo é desconhecido
            }
            arr[k] = clock
            clock += if (s.type == StopType.PICKUP) (if (s.ready != null) s.svc.at(sc) else 0.0) else s.svc.at(sc)
            cur = s.point; curR = s.radius
        }
        return Sim(km, clock, arr)
    }

    private fun outcome(
        route: LiveRoute, seq: List<P>, sc: Scenario, offer: IntervalOffer, base: Sim, prune: Boolean
    ): ScenarioOutcome? {
        val sim = simulate(route.position, travel.gpsRadiusKm, seq, sc)
        // índice da base por (orderId,type)
        var worstDelay = 0.0
        var violates = false
        val baseIdx = HashMap<String, Int>()
        route.stops.forEachIndexed { k, s -> baseIdx["${s.orderId}|${s.type}"] = k }
        for ((k, s) in seq.withIndex()) {
            val bi = baseIdx["${s.orderId}|${s.type}"]
            if (bi != null) {
                // parada de terceiros: atraso contra a MESMA parada na base, no mesmo cenário
                worstDelay = max(worstDelay, sim.arrivals[k] - base.arrivals[bi])
                val p = s.promised
                if (p != null && sim.arrivals[k] > p && base.arrivals[bi] <= p) violates = true
            } else {
                val p = s.promised
                if (p != null && sim.arrivals[k] > p) violates = true
            }
            // poda por prazo/teto duro: nada além disso precisa ser calculado
            if (prune && (violates || worstDelay > policy.hardCapThirdPartyDelayMin)) {
                return ScenarioOutcome(sc, Double.NaN, Double.NaN, Double.NEGATIVE_INFINITY, worstDelay, violates, false)
            }
        }
        val addedKm = max(0.0, sim.km - base.km)
        val addedMin = max(0.0, sim.minutes - base.minutes)
        val net = offer.payoutBrl - cost.cost(addedKm, addedMin)
        val perKmOk = addedKm <= 0.05 || net / addedKm >= policy.minNetPerKm
        val passes = !violates && worstDelay <= policy.hardCapThirdPartyDelayMin && net >= policy.minNetBrl && perKmOk
        return ScenarioOutcome(sc, addedKm, addedMin, net, worstDelay, violates, passes)
    }
}
