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
        for (c in request.candidates) {
            val reason = firstViolation(c, routeOrderIds, seen, activeOrders, params)
            if (reason == null) {
                survivors += c
                seen += c.orderId
            } else {
                filtered[c.orderId] = reason
            }
        }
        return survivors to filtered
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
