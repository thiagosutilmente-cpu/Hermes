package com.example.merge

/** Oferta candidata a ser inserida na rota viva. */
data class CandidateOffer(
    val orderId: String,
    val pickup: GeoPoint,
    val dropoff: GeoPoint,
    val payoutBrl: Double,
    val readyInMinutes: Double? = null,
    val promisedByMinute: Double? = null
) {
    init {
        require(payoutBrl >= 0.0) { "payoutBrl < 0" }
    }
}

enum class InsertionVerdict { ACCEPT, MARGINAL, REJECT }

/** Política de decisão (limiares ajustáveis; nada aqui é garantia de resultado). */
data class InsertionPolicy(
    val minNetPerKm: Double = 1.5,        // R$ líquido por km adicional para ACCEPT
    val minNetBrl: Double = 2.0,          // ganho líquido mínimo em R$
    val maxDelayExistingMin: Double = 5.0 // atraso máximo tolerado nas paradas já comprometidas
)

/**
 * Resultado: tudo são ESTIMATIVAS. [confidence] cai quando faltam dados de preparo/prazo.
 */
data class InsertionResult(
    val verdict: InsertionVerdict,
    val pickupIndex: Int,
    val dropoffIndex: Int,
    val addedKm: Double,
    val addedMinutes: Double,
    val addedCostBrl: Double,
    val netGainBrl: Double,
    val netPerAddedKm: Double?,
    val maxExistingDelayMin: Double,
    val violatesPromise: Boolean,
    /** 0.0..1.0 — qualidade dos dados de entrada, não probabilidade de sucesso. */
    val confidence: Double,
    val reasons: List<String>
)

/**
 * Avalia a melhor inserção de uma oferta numa [LiveRoute] (cheapest insertion com precedência).
 * Puro e determinístico.
 */
class InsertionEvaluator(
    private val cost: CostModel = CostModel.DEFAULT,
    private val travel: TravelModel = TravelModel(),
    private val policy: InsertionPolicy = InsertionPolicy()
) {

    fun evaluate(route: LiveRoute, offer: CandidateOffer): InsertionResult {
        require(route.stops.none { it.orderId == offer.orderId }) { "orderId já existe na rota" }
        val base = route.estimate(travel)
        val pickupStop = Stop(offer.orderId, StopType.PICKUP, offer.pickup, readyInMinutes = offer.readyInMinutes)
        val dropStop = Stop(offer.orderId, StopType.DROPOFF, offer.dropoff, promisedByMinute = offer.promisedByMinute)

        var best: Candidate? = null
        val n = route.stops.size
        for (i in 0..n) {
            for (j in i..n) {
                val seq = buildList {
                    addAll(route.stops.subList(0, i))
                    add(pickupStop)
                    addAll(route.stops.subList(i, j))
                    add(dropStop)
                    addAll(route.stops.subList(j, n))
                }
                val est = LiveRoute.estimateSequence(route.position, seq, travel)
                val addedKm = est.totalKm - base.totalKm
                val delay = maxDelayOnExisting(route, seq, est, base)
                val violates = violatesPromise(route, seq, est, base)
                val c = Candidate(i, j + 1, est, addedKm, delay, violates)
                if (best == null || c.isBetterThan(best)) best = c
            }
        }
        val b = best!!
        val addedMin = b.est.totalMinutes - base.totalMinutes
        val addedCost = cost.cost(b.addedKm.coerceAtLeast(0.0), addedMin.coerceAtLeast(0.0))
        val net = offer.payoutBrl - addedCost
        val perKm = if (b.addedKm > 0.05) net / b.addedKm else null

        val reasons = mutableListOf<String>()
        val verdict = when {
            b.violates -> { reasons += "Estimativa indica atraso além do prazo prometido"; InsertionVerdict.REJECT }
            b.delay > policy.maxDelayExistingMin -> {
                reasons += "Atrasa pedido já em rota em ~%.0f min (limite %.0f)".format(b.delay, policy.maxDelayExistingMin)
                InsertionVerdict.REJECT
            }
            net < 0.0 -> { reasons += "Ganho líquido estimado negativo"; InsertionVerdict.REJECT }
            net >= policy.minNetBrl && (perKm == null || perKm >= policy.minNetPerKm) -> {
                reasons += "Ganho líquido estimado positivo com pouco desvio"; InsertionVerdict.ACCEPT
            }
            else -> { reasons += "Ganho líquido estimado baixo"; InsertionVerdict.MARGINAL }
        }

        var conf = 1.0
        if (offer.readyInMinutes == null) { conf -= 0.2; reasons += "Tempo de preparo desconhecido" }
        if (offer.promisedByMinute == null) { conf -= 0.1; reasons += "Prazo do novo pedido desconhecido" }
        if (route.stops.any { it.type == StopType.DROPOFF && it.promisedByMinute == null }) {
            conf -= 0.1; reasons += "Há pedido em rota sem prazo conhecido"
        }

        return InsertionResult(
            verdict, b.pickupIdx, b.dropIdx, b.addedKm, addedMin, addedCost, net, perKm,
            b.delay, b.violates, conf.coerceIn(0.0, 1.0), reasons
        )
    }

    /**
     * E3: decisão em intervalos (3 zonas) com enumeração exaustiva do par coleta-entrega.
     * O [evaluate] acima continua igual (compatibilidade); este é o caminho que só diz MESCLAR em zona VERDE.
     */
    fun evaluateIntervals(
        route: LiveRoute, offer: IntervalOffer,
        engine: IntervalEngine = IntervalEngine(cost = cost)
    ): IntervalResult = engine.evaluate(route, offer)

    private class Candidate(
        val pickupIdx: Int, val dropIdx: Int, val est: RouteEstimate,
        val addedKm: Double, val delay: Double, val violates: Boolean
    ) {
        // Viável primeiro; depois menos km adicionais; empate -> menor atraso.
        fun isBetterThan(o: Candidate): Boolean {
            val feasible = !violates; val oFeasible = !o.violates
            if (feasible != oFeasible) return feasible
            if (addedKm != o.addedKm) return addedKm < o.addedKm
            return delay < o.delay
        }
    }

    private fun maxDelayOnExisting(route: LiveRoute, seq: List<Stop>, est: RouteEstimate, base: RouteEstimate): Double {
        var worst = 0.0
        route.stops.forEachIndexed { k, s ->
            val idx = seq.indexOfFirst { it.orderId == s.orderId && it.type == s.type }
            worst = maxOf(worst, est.arrivalMinutes[idx] - base.arrivalMinutes[k])
        }
        return worst
    }

    /** Só conta violação NOVA: parada que já estava atrasada na rota base não bloqueia a inserção por si só. */
    private fun violatesPromise(route: LiveRoute, seq: List<Stop>, est: RouteEstimate, base: RouteEstimate): Boolean =
        seq.indices.any { k ->
            val promised = seq[k].promisedByMinute ?: return@any false
            if (est.arrivalMinutes[k] <= promised) return@any false
            val baseIdx = route.stops.indexOfFirst { it.orderId == seq[k].orderId && it.type == seq[k].type }
            baseIdx < 0 || base.arrivalMinutes[baseIdx] <= promised
        }
}
