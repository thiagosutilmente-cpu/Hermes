package com.example.merge.exact

import com.example.merge.AdvisorOffer
import com.example.merge.AdvisorResult
import com.example.merge.AdvisorVerdict
import com.example.merge.LiveRoute
import com.example.merge.StopType

/**
 * Juiz Exato com Certificado — Spec 1 completa (filtro duro → enumeração exata
 * → verificador). Módulo CANDIDATO: roda ao lado do juiz vigente, com a mesma
 * interface de entrada, para o laboratório comparar os dois nos mesmos cenários.
 * Não substitui produção e nunca executa ação no aparelho de ninguém.
 */
class ExactCertifiedJudge(private val params: ExactJudgeParams = ExactJudgeParams()) {

    private val enumerator = ExactEnumerator(params)
    private val verifier = ExactVerifier(params)

    fun judge(request: ExactRequest): ExactVerdict {
        val v = judgeCore(request)
        return withDetourProvenance(request, v)
    }

    /**
     * Procedência do teto no veredito: teto vigente, desvio extra da
     * vencedora e se o teto vetou uma mescla que venceria sem ele (rejulgado
     * sem teto, só para auditoria — nunca muda o veredito).
     */
    private fun withDetourProvenance(request: ExactRequest, v: ExactVerdict): ExactVerdict {
        val cap = params.maxDetourKm ?: return v
        val (survivors, _) = ExactFilter.filter(request, params)
        if (survivors.isEmpty()) return v.copy(detourCapKm = cap)
        val capped = enumerator.evaluate(request, survivors)
        val free = ExactEnumerator(params.copy(maxDetourKm = null)).evaluate(request, survivors)
        val winnerPoints = capped.winner.stops.associate { "${it.orderId}:${it.type}" to it.point }
        val winnerDetour = survivors.filter { it.orderId in capped.winner.acceptedIds }
            .maxOfOrNull { verifier.candidateDetourKm(request, it, winnerPoints) } ?: 0.0
        val vetoed = free.winner.acceptedIds.isNotEmpty() &&
            free.winner.acceptedIds != capped.winner.acceptedIds
        return v.copy(detourCapKm = cap, winnerDetourKm = winnerDetour, detourCapVetoedMerge = vetoed)
    }

    private fun judgeCore(request: ExactRequest): ExactVerdict {
        val baseProvider = request.legProvider ?: EstimateLegProvider(params.effectiveFor(request.rain))
        val legSource = baseProvider.source
        if (request.candidates.isEmpty()) {
            return ExactVerdict(
                kind = ExactVerdictKind.NO_DATA,
                filtered = emptyMap(),
                legSource = legSource,
                reason = "sem candidatas"
            )
        }
        val (survivors, filtered) = ExactFilter.filter(request, params)
        if (survivors.isEmpty()) {
            return ExactVerdict(
                kind = ExactVerdictKind.NO_DATA,
                filtered = filtered,
                legSource = legSource,
                reason = "todas as candidatas reprovadas no filtro duro"
            )
        }
        val outcome = enumerator.evaluate(request, survivors)
        val winner = outcome.winner
        val regret = survivors.associate { c ->
            val b = outcome.soloBestBrl[c.orderId]
            val s = outcome.soloSecondBrl[c.orderId]
            c.orderId to when {
                b == null -> 0.0
                s == null || s == Double.NEGATIVE_INFINITY -> Double.POSITIVE_INFINITY
                else -> b - s
            }
        }
        val minSlack = winner.sim.forwardSlackByIndex.minOrNull() ?: Double.POSITIVE_INFINITY

        if (winner.acceptedIds.isEmpty()) {
            val cert = verifier.verify(request, survivors, outcome)
            return ExactVerdict(
                kind = ExactVerdictKind.NO_MERGE,
                objectiveBrl = winner.objectiveBrl,
                baseObjectiveBrl = outcome.base.objectiveBrl,
                marginBrl = winner.objectiveBrl - outcome.runnerUpObjectiveBrl,
                marginalGainBrl = 0.0,
                delayByOrder = winner.delayByOrder,
                minForwardSlackMin = minSlack,
                regretByCandidate = regret,
                filtered = filtered,
                scenarioJudged = outcome.scenarioJudged,
                legSource = legSource,
                certificate = cert,
                reason = if (!outcome.scenarioUnanimous) {
                    "cenários do destino-bairro discordam — não mescla"
                } else "não mesclar vence no objetivo"
            )
        }

        val cert = verifier.verify(request, survivors, outcome)
        if (!cert.passed) {
            // Verificador reprovou → silêncio (P4: calar é acerto), com o veto registrado.
            return ExactVerdict(
                kind = ExactVerdictKind.NO_DATA,
                objectiveBrl = winner.objectiveBrl,
                baseObjectiveBrl = outcome.base.objectiveBrl,
                marginBrl = winner.objectiveBrl - outcome.runnerUpObjectiveBrl,
                marginalGainBrl = winner.objectiveBrl - outcome.base.objectiveBrl,
                delayByOrder = winner.delayByOrder,
                minForwardSlackMin = minSlack,
                regretByCandidate = regret,
                filtered = filtered,
                scenarioJudged = outcome.scenarioJudged,
                legSource = legSource,
                certificate = cert,
                reason = "verificador vetou: ${cert.vetoes.joinToString(";")}"
            )
        }

        // GUARDA PESSIMISTA: a vencedora é REJULGADA com os minutos majorados
        // pelo fator do cenário (seco/chuva). Só é aprovada se o MESMO
        // conjunto continuar vencendo e certificado sob tempos piores —
        // aprovar com folga ou silenciar; combinação que só fecha na
        // estimativa otimista não é abençoada.
        var guardPassed: Boolean? = null
        var guardFactor = 1.0
        if (params.pessimisticGuardEnabled) {
            guardFactor = if (request.rain) params.pessimisticFactorRain
                else params.pessimisticFactorDry
            val pessRequest = request.copy(
                legProvider = PessimisticLegProvider(baseProvider, guardFactor)
            )
            val pessOutcome = enumerator.evaluate(pessRequest, survivors)
            val pessCert = verifier.verify(pessRequest, survivors, pessOutcome)
            guardPassed = pessCert.passed &&
                pessOutcome.winner.acceptedIds == winner.acceptedIds
            if (guardPassed != true) {
                return ExactVerdict(
                    kind = ExactVerdictKind.NO_DATA,
                    objectiveBrl = winner.objectiveBrl,
                    baseObjectiveBrl = outcome.base.objectiveBrl,
                    marginBrl = winner.objectiveBrl - outcome.runnerUpObjectiveBrl,
                    marginalGainBrl = winner.objectiveBrl - outcome.base.objectiveBrl,
                    delayByOrder = winner.delayByOrder,
                    minForwardSlackMin = minSlack,
                    regretByCandidate = regret,
                    filtered = filtered,
                    scenarioJudged = outcome.scenarioJudged,
                    legSource = legSource,
                    pessimisticGuardPassed = false,
                    pessimisticFactor = guardFactor,
                    certificate = cert,
                    reason = "guarda pessimista: com tempos majorados em " +
                        "${Math.round((guardFactor - 1.0) * 100)}% a mesclagem não se sustenta — silêncio"
                )
            }
        }
        return ExactVerdict(
            kind = ExactVerdictKind.MERGE,
            chosenSequence = winner.stops.map { StopRef(it.orderId, it.type) },
            acceptedCandidateIds = winner.acceptedIds.sorted(),
            objectiveBrl = winner.objectiveBrl,
            baseObjectiveBrl = outcome.base.objectiveBrl,
            marginBrl = winner.objectiveBrl - outcome.runnerUpObjectiveBrl,
            marginalGainBrl = winner.objectiveBrl - outcome.base.objectiveBrl,
            delayByOrder = winner.delayByOrder,
            minForwardSlackMin = minSlack,
            regretByCandidate = regret,
            filtered = filtered,
            scenarioJudged = outcome.scenarioJudged,
            legSource = legSource,
            pessimisticGuardPassed = guardPassed,
            pessimisticFactor = guardFactor,
            certificate = cert,
            reason = ""
        )
    }

    /**
     * Adaptador com a MESMA assinatura do juiz vigente
     * (MergeAdvisor.advise) para o laboratório trocar um pelo outro.
     * Campos presentes na oferta legada entram como READ; ausentes, UNKNOWN —
     * e o filtro duro faz o resto. Sem geometria, o veredito é SEM DADO
     * (o Juiz Exato nunca diz MESCLAR sem geometria real).
     */
    fun advise(offer: AdvisorOffer, route: LiveRoute?): AdvisorResult {
        val routeStops = route?.stops?.map { s ->
            ExactRouteStop(
                orderId = s.orderId, type = s.type, point = s.point, app = "",
                promisedByMinute = s.promisedByMinute, readyInMinutes = s.readyInMinutes,
                payoutBrl = 0.0
            )
        } ?: emptyList()
        val candidate = ExactCandidate(
            orderId = offer.orderId,
            app = "",
            payout = Traced.read(offer.payoutBrl),
            pickupPoint = offer.pickup?.let { Traced.read(it) } ?: Traced.unknown(),
            dropoffPoint = offer.dropoff?.let { Traced.read(it) } ?: Traced.unknown(),
            readyIn = offer.readyInMinutes?.let { Traced.read(it) } ?: Traced.unknown(),
            promisedBy = offer.promisedByMinute?.let { Traced.read(it) } ?: Traced.unknown(),
            isAnchor = true
        )
        val request = ExactRequest(
            position = route?.position ?: offer.pickup ?: return AdvisorResult(
                AdvisorVerdict.RECUSAR,
                "Não consegui ler valor e distância direito, confira na tela.",
                0.0, 0.2, false
            ),
            routeStops = routeStops,
            candidates = listOf(candidate)
        )
        val v = judge(request)
        return when (v.kind) {
            ExactVerdictKind.MERGE -> AdvisorResult(
                AdvisorVerdict.MESCLAR,
                "Cabe na sua rota, ganho extra estimado de ${brl(v.marginalGainBrl)} com a melhor ordem de paradas.",
                v.marginalGainBrl, 0.9, true
            )
            ExactVerdictKind.NO_MERGE -> AdvisorResult(
                AdvisorVerdict.RECUSAR,
                "Na sua rota o ganho extra estimado não compensa o desvio.",
                v.marginalGainBrl, 0.7, routeStops.isNotEmpty()
            )
            ExactVerdictKind.NO_DATA -> AdvisorResult(
                AdvisorVerdict.RECUSAR,
                "Não consegui ler os dados dessa oferta direito, confira na tela.",
                0.0, 0.2, routeStops.isNotEmpty()
            )
        }
    }

    private fun brl(v: Double): String =
        "R$ " + String.format(java.util.Locale("pt", "BR"), "%.2f", v)
}
