package com.example.merge.exact

/**
 * ESTÁGIO A — Filtro duro (Spec 1 §3.2). Antes de qualquer otimização, reprova
 * sem custo a candidata que viola invariante. Binário e auditável: cada
 * reprovação registra o motivo. Campo decisivo sem leitura certa = fora —
 * o portão de procedência do Opus virado código.
 */
object ExactFilter {

    fun filter(
        request: ExactRequest,
        params: ExactJudgeParams
    ): Pair<List<ExactCandidate>, Map<String, FilterReason>> {
        val routeOrderIds = request.routeStops.map { it.orderId }.toSet()
        val activeOrders = routeOrderIds.size
        val seen = HashSet<String>()
        val survivors = ArrayList<ExactCandidate>()
        val filtered = LinkedHashMap<String, FilterReason>()
        // Portão da âncora (N2): rota de um pedido só, com valor CONHECIDO
        // abaixo do corte de R$/km, não recebe mesclagem — vale para todas
        // as candidatas, antes de qualquer outro motivo.
        val anchorBelow = anchorBelowCutoff(request, params)
        for (c in request.candidates) {
            val reason = if (anchorBelow) FilterReason.ANCHOR_BELOW_CUTOFF
                else firstViolation(c, routeOrderIds, seen, activeOrders, params)
            if (reason == null) {
                survivors += c
                seen += c.orderId
            } else {
                filtered[c.orderId] = reason
            }
        }
        return survivors to filtered
    }

    /**
     * Âncora abaixo do corte: a rota tem exatamente UM pedido, o valor dele é
     * conhecido (> 0) e o R$/km dele sozinho (posição → paradas → base, pela
     * estimativa geométrica — portão de política, não julgamento) fica abaixo
     * de [ExactJudgeParams.anchorMinValuePerKmBrl]. Sem valor conhecido, o
     * portão NÃO dispara: o juiz nunca inventa o dado que não tem.
     */
    private fun anchorBelowCutoff(request: ExactRequest, params: ExactJudgeParams): Boolean {
        val orders = request.routeStops.map { it.orderId }.distinct()
        if (orders.size != 1) return false
        val payout = request.routeStops.filter { it.orderId == orders[0] }
            .map { it.payoutBrl }.maxOrNull() ?: 0.0
        if (payout <= 0.0) return false
        var km = 0.0
        var cur = request.position
        for (s in request.routeStops) {
            km += cur.distanceKmTo(s.point) * params.roadFactor
            cur = s.point
        }
        if (request.basePoint != null && request.routeStops.isNotEmpty()) {
            km += cur.distanceKmTo(request.basePoint) * params.roadFactor
        }
        if (km <= 0.0) return false
        return payout / km < params.anchorMinValuePerKmBrl
    }

    private fun firstViolation(
        c: ExactCandidate,
        routeOrderIds: Set<String>,
        seenCandidateIds: Set<String>,
        activeOrders: Int,
        params: ExactJudgeParams
    ): FilterReason? {
        if (c.orderId in routeOrderIds || c.orderId in seenCandidateIds) return FilterReason.DUPLICATE_ORDER
        val payout = c.payout
        if (payout.provenance != Provenance.READ || payout.value == null ||
            !payout.value.isFinite() || payout.value < 0.0
        ) return FilterReason.PAYOUT_NOT_READ
        if (c.pickupPoint.provenance != Provenance.READ || c.pickupPoint.value == null) {
            return FilterReason.PICKUP_NOT_READ
        }
        if (c.dropoffPoint.provenance != Provenance.READ || c.dropoffPoint.value == null) {
            return FilterReason.DROPOFF_NOT_READ
        }
        if (c.dropoffGranularity == DestinationGranularity.NEIGHBORHOOD &&
            c.dropoffWorstCasePoint == null
        ) return FilterReason.NEIGHBORHOOD_WITHOUT_WORST_CASE
        if (c.app.uppercase() in params.zeroWindowApps) return FilterReason.ZERO_WINDOW_REGIME
        if (activeOrders >= params.maxActiveOrders) return FilterReason.THIRD_ROUTE
        return null
    }
}
