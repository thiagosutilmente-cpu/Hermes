package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TESTE 3 da Spec 1 (§3.6): latência da enumeração no pior caso desenhado
 * (rota de 4 paradas + 2 candidatas). Alvo: p99 ≤ 5 ms. Medido na JVM de
 * teste e registrado; a medida no aparelho-alvo (Galaxy do testador) fica
 * como passo de campo — aqui NÃO se finge medida de aparelho.
 * O teto de rotas é levantado (maxActiveOrders=99) para medir o MOTOR de
 * enumeração no pior caso da spec, não a política de teto.
 */
class ExactLatencyTest {

    @Test fun p99LatencyWorstCase() {
        val origin = GeoPoint(-25.4284, -49.2733)
        val route = listOf(
            ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, 15.0),
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 50.0, null, 15.0),
            ExactRouteStop("r2", StopType.PICKUP, GeoPoint(-25.4295, -49.2745), "99", null, null, 12.0),
            ExactRouteStop("r2", StopType.DROPOFF, GeoPoint(-25.4360, -49.2830), "99", 55.0, null, 12.0)
        )
        val cands = listOf(
            ExactCandidate("c1", "IFOOD", Traced.read(14.0),
                pickupPoint = Traced.read(GeoPoint(-25.4288, -49.2738)),
                dropoffPoint = Traced.read(GeoPoint(-25.4345, -49.2805)),
                readyIn = Traced.read(3.0), promisedBy = Traced.read(45.0), isAnchor = true),
            ExactCandidate("c2", "KEETA", Traced.read(13.0),
                pickupPoint = Traced.read(GeoPoint(-25.4305, -49.2760)),
                dropoffPoint = Traced.read(GeoPoint(-25.4375, -49.2845)),
                readyIn = Traced.unknown(), promisedBy = Traced.read(50.0), imposedBlock = true)
        )
        val req = ExactRequest(origin, route, cands, basePoint = GeoPoint(-25.4284, -49.2733))
        val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0, maxActiveOrders = 99)
        val enumerator = ExactEnumerator(params)
        val judge = ExactCertifiedJudge(params)

        // O alvo da spec (§3.6.3) é o p99 da ENUMERAÇÃO; o juiz completo
        // (filtro+enumeração+verificador) é medido junto e registrado.
        repeat(500) { enumerator.evaluate(req, cands) } // aquecimento do JIT
        val n = 5000
        val times = LongArray(n)
        repeat(n) { i ->
            val t0 = System.nanoTime()
            enumerator.evaluate(req, cands)
            times[i] = System.nanoTime() - t0
        }
        times.sort()
        val p50 = times[n / 2] / 1e6
        val p99 = times[(n * 0.99).toInt()] / 1e6
        val max = times[n - 1] / 1e6
        println("LATENCIA enumeracao (4 paradas + 2 candidatas): p50=${"%.3f".format(p50)}ms p99=${"%.3f".format(p99)}ms max=${"%.3f".format(max)}ms")
        assertTrue("p99 ${p99}ms acima do alvo de 5ms", p99 <= 5.0)

        repeat(200) { judge.judge(req) }
        val m = 1000
        val full = LongArray(m)
        repeat(m) { i ->
            val t0 = System.nanoTime()
            judge.judge(req)
            full[i] = System.nanoTime() - t0
        }
        full.sort()
        println("LATENCIA juiz completo: p50=${"%.3f".format(full[m / 2] / 1e6)}ms p99=${"%.3f".format(full[(m * 0.99).toInt()] / 1e6)}ms max=${"%.3f".format(full[m - 1] / 1e6)}ms")
    }
}
