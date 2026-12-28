package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/**
 * TESTE 1 da Spec 1 (§3.6): otimalidade da enumeração contra oráculo
 * independente (força bruta por combinações × permutações, fórmula reescrita
 * no ExactTestKit). Divergência de objetivo exigida: 0 (a menos de empate).
 * Roda com regretTieEpsilonBrl = 0 — argmax puro; o desempate por regret é
 * política declarada e tem teste próprio.
 */
class ExactOptimalityOracleTest {

    private val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0, maxActiveOrders = 99)
    private val center = GeoPoint(-25.4284, -49.2733) // Curitiba (região do testador)

    private fun pt(rnd: Random, spread: Double = 0.030): GeoPoint =
        GeoPoint(center.lat + (rnd.nextDouble() - 0.5) * spread,
                 center.lng + (rnd.nextDouble() - 0.5) * spread)

    private fun randomRequest(rnd: Random): ExactRequest {
        val apps = listOf("99", "IFOOD", "UBER", "KEETA")
        val nOrders = rnd.nextInt(0, 3) // 0..2 pedidos na rota
        val route = ArrayList<ExactRouteStop>()
        for (o in 0 until nOrders) {
            val app = apps[rnd.nextInt(apps.size)]
            val payout = rnd.nextDouble(8.0, 22.0)
            route += ExactRouteStop("r$o", StopType.PICKUP, pt(rnd), app,
                promisedByMinute = null, readyInMinutes = null, payoutBrl = payout)
            route += ExactRouteStop("r$o", StopType.DROPOFF, pt(rnd), app,
                promisedByMinute = if (rnd.nextDouble() < 0.7) rnd.nextDouble(20.0, 55.0) else null,
                readyInMinutes = null, payoutBrl = payout)
        }
        val nCand = rnd.nextInt(1, 3)
        val cands = ArrayList<ExactCandidate>()
        for (c in 0 until nCand) {
            val payout = rnd.nextDouble(3.0, 26.0)
            val bonus = if (rnd.nextDouble() < 0.4) payout * rnd.nextDouble(0.0, 0.4) else 0.0
            cands += ExactCandidate(
                orderId = "c$c",
                app = apps[rnd.nextInt(apps.size)],
                payout = Traced.read(payout),
                bonusPortionBrl = bonus,
                pickupPoint = Traced.read(pt(rnd)),
                dropoffPoint = Traced.read(pt(rnd)),
                readyIn = if (rnd.nextDouble() < 0.5) Traced.read(rnd.nextDouble(0.0, 10.0)) else Traced.unknown(),
                promisedBy = if (rnd.nextDouble() < 0.6) Traced.read(rnd.nextDouble(25.0, 65.0)) else Traced.unknown(),
                missionAtRiskBrl = if (rnd.nextDouble() < 0.25) rnd.nextDouble(1.0, 6.0) else 0.0,
                imposedBlock = rnd.nextDouble() < 0.2,
                isAnchor = c == 0,
                readAtMs = c.toLong()
            )
        }
        return ExactRequest(
            position = pt(rnd),
            routeStops = route,
            candidates = cands,
            basePoint = if (rnd.nextDouble() < 0.5) pt(rnd, 0.05) else null,
            rain = false // regime SECO explicito: o brute force usa params.avgSpeedKmh (22 km/h)
        )
    }

    @Test fun enumerationMatchesIndependentBruteForce() {
        val rnd = Random(20261227)
        val enumerator = ExactEnumerator(params)
        val instances = 10_000
        var merges = 0
        var infeasibleWinner = 0
        repeat(instances) { i ->
            val req = randomRequest(rnd)
            // O oráculo e o juiz enxergam o mesmo mundo filtrado: candidatas de
            // janela zero não entram em nenhum dos dois.
            val survivors = req.candidates.filter { it.app.uppercase() !in params.zeroWindowApps }
            val filteredReq = req.copy(candidates = survivors)
            val outcome = enumerator.evaluate(filteredReq, survivors)
            val (oracleBest, oracleBase) = ExactTestKit.bruteForceBest(filteredReq, params)
            val judgeBest = outcome.winner.objectiveBrl
            val judgeBase = outcome.base.objectiveBrl
            if (judgeBest == Double.NEGATIVE_INFINITY || oracleBest == Double.NEGATIVE_INFINITY) {
                infeasibleWinner++
                assertTrue("instância $i: um lado inviável e o outro não (juiz=$judgeBest oráculo=$oracleBest)",
                    judgeBest == oracleBest)
            } else {
                assertEquals("instância $i: objetivo vencedor diverge", oracleBest, judgeBest, 1e-9)
                assertEquals("instância $i: objetivo base diverge", oracleBase, judgeBase, 1e-9)
            }
            if (outcome.winner.acceptedIds.isNotEmpty()) merges++
            // Invariante dura em TODAS as instâncias: atraso induzido ≤ teto.
            for ((oid, d) in outcome.winner.delayByOrder) {
                val app = (filteredReq.routeStops.firstOrNull { it.orderId == oid }?.app
                    ?: filteredReq.candidates.firstOrNull { it.orderId == oid }?.app ?: "")
                assertTrue("instância $i: atraso $d acima do teto no pedido $oid",
                    d <= params.hardCapFor(app) + 1e-9)
            }
        }
        println("ORACLE: $instances instâncias, $merges com mescla vencedora, $infeasibleWinner inviáveis")
        assertTrue("esperava uma fração relevante de mesclas vencedoras", merges > instances / 10)
    }
}
