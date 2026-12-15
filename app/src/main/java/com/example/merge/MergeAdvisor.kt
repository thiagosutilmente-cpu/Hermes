package com.example.merge

/** Veredito mostrado e falado ao entregador. Quem decide e toca na tela é sempre ele. */
enum class AdvisorVerdict(val spoken: String) { MESCLAR("Mesclar"), ACEITAR("Aceitar"), RECUSAR("Recusar") }

/**
 * Oferta como o Radar a enxerga. Coordenadas são opcionais: a notificação só traz valor e km.
 * Só passe [pickup]/[dropoff] se forem REAIS (nunca coordenadas sintetizadas).
 */
data class AdvisorOffer(
    val orderId: String,
    val payoutBrl: Double,
    val distanceKm: Double,
    val pickup: GeoPoint? = null,
    val dropoff: GeoPoint? = null,
    val readyInMinutes: Double? = null,
    val promisedByMinute: Double? = null
)

data class AdvisorResult(
    val verdict: AdvisorVerdict,
    /** Motivo em UMA frase, sempre como estimativa. */
    val reason: String,
    val netGainBrl: Double,
    /** Qualidade dos dados (não chance de sucesso). */
    val confidence: Double,
    val usedRoute: Boolean
) {
    /** Texto curto para o fone. */
    val voiceText: String get() = "${verdict.spoken}. $reason"
}

/**
 * Núcleo de decisão do Radar: puro, sem Android, nunca executa ação.
 * - Com rota ativa + geometria real -> [InsertionEvaluator]: ACCEPT = MESCLAR; MARGINAL/REJECT = RECUSAR.
 * - Sem isso -> oferta avulsa pelo [CostModel]: ACEITAR ou RECUSAR. (MESCLAR nunca é dito sem geometria real.)
 * Todos os valores são ESTIMATIVAS baseadas em premissas ajustáveis.
 */
class MergeAdvisor(
    private val cost: CostModel = CostModel.DEFAULT,
    private val travel: TravelModel = TravelModel(),
    private val policy: InsertionPolicy = InsertionPolicy()
) {
    fun advise(offer: AdvisorOffer, route: LiveRoute?): AdvisorResult {
        val canInsert = route != null && route.stops.isNotEmpty() &&
            offer.pickup != null && offer.dropoff != null &&
            route.stops.none { it.orderId == offer.orderId }
        return if (canInsert) insertion(offer, route!!) else standalone(offer, hadRoute = route?.stops?.isNotEmpty() == true)
    }

    private fun insertion(o: AdvisorOffer, route: LiveRoute): AdvisorResult {
        val r = InsertionEvaluator(cost, travel, policy).evaluate(
            route, CandidateOffer(o.orderId, o.pickup!!, o.dropoff!!, o.payoutBrl, o.readyInMinutes, o.promisedByMinute)
        )
        return when (r.verdict) {
            InsertionVerdict.ACCEPT -> AdvisorResult(
                AdvisorVerdict.MESCLAR,
                "Cabe na sua rota, ganho extra estimado de ${brl(r.netGainBrl)} com pouco desvio.",
                r.netGainBrl, r.confidence, true
            )
            InsertionVerdict.MARGINAL -> AdvisorResult(
                AdvisorVerdict.RECUSAR,
                "Na sua rota o ganho extra estimado é só ${brl(r.netGainBrl)}, não compensa o desvio.",
                r.netGainBrl, r.confidence, true
            )
            InsertionVerdict.REJECT -> AdvisorResult(
                AdvisorVerdict.RECUSAR, rejectReason(r), r.netGainBrl, r.confidence, true
            )
        }
    }

    private fun rejectReason(r: InsertionResult): String = when {
        r.violatesPromise -> "Estimativa indica que ela atrasa uma entrega sua além do prazo."
        r.maxExistingDelayMin > policy.maxDelayExistingMin ->
            "Estimativa indica que ela atrasa um pedido seu em ${r.maxExistingDelayMin.toInt()} min."
        else -> "Estimativa indica prejuízo de ${brl(-r.netGainBrl)} nessa corrida."
    }

    private fun standalone(o: AdvisorOffer, hadRoute: Boolean): AdvisorResult {
        if (o.payoutBrl <= 0.0 || o.distanceKm <= 0.0 || !o.distanceKm.isFinite()) {
            return AdvisorResult(AdvisorVerdict.RECUSAR, "Não consegui ler valor e distância direito, confira na tela.", 0.0, 0.2, false)
        }
        val minutes = o.distanceKm / travel.avgSpeedKmh * 60.0
        val net = o.payoutBrl - cost.cost(o.distanceKm, minutes)
        val perKm = net / o.distanceKm
        // Sem coordenadas não dá para provar mesclagem; confiança menor, e isso é dito.
        val conf = if (hadRoute) 0.5 else 0.6
        return if (net >= policy.minNetBrl && perKm >= policy.minNetPerKm) {
            AdvisorResult(AdvisorVerdict.ACEITAR,
                "Sobra cerca de ${brl(net)} depois do custo estimado, ${brl(perKm)} por km.", net, conf, false)
        } else if (net < 0.0) {
            AdvisorResult(AdvisorVerdict.RECUSAR,
                "Estimativa indica prejuízo de ${brl(-net)} depois do custo.", net, conf, false)
        } else {
            AdvisorResult(AdvisorVerdict.RECUSAR,
                "Sobra só cerca de ${brl(net)} depois do custo estimado, pouco pro desgaste.", net, conf, false)
        }
    }

    private fun brl(v: Double): String = "R$ " + String.format(java.util.Locale("pt", "BR"), "%.2f", v)
}

/**
 * Rota ativa do entregador. Hoje NINGUÉM a preenche (precisa de fonte real de pedidos aceitos com
 * coordenadas; ver docs/PROPOSTA_MESCLAGEM_VIVA.md). Enquanto null, o Radar nunca diz MESCLAR.
 */
object ActiveRouteHolder {
    @Volatile var current: LiveRoute? = null
}
