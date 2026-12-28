package com.example.simlab

import com.example.merge.GeoPoint
import com.example.merge.StopType
import com.example.merge.exact.EstimateLegProvider
import com.example.merge.exact.ExactCandidate
import com.example.merge.exact.ExactCertifiedJudge
import com.example.merge.exact.ExactJudgeParams
import com.example.merge.exact.ExactRequest
import com.example.merge.exact.ExactRouteStop
import com.example.merge.exact.ExactVerdictKind
import com.example.merge.exact.TableLegProvider
import com.example.merge.exact.Traced
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SONDA INV-09 (corrigida): sem sinal de clima (campo rain OMITIDO, como a
 * producao constroi) o regime e o PESSIMISTA DE CHUVA — fator 22/14 em 16/16
 * casos da grade de margem fina — e o veredito de producao e identico ao de
 * rain = true. O regime seco so existe com rain = false EXPLICITO.
 */
class InvariantProbeTest {

    private val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0)
    private val judge = ExactCertifiedJudge(params)
    private val origin = GeoPoint(-25.4284, -49.2733)

    private fun routeOneOrder(payout: Double = 15.0): List<ExactRouteStop> = listOf(
        ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, payout),
        ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 50.0, null, payout)
    )

    private fun candidate(payout: Double, promisedBy: Double) = ExactCandidate(
        orderId = "c1", app = "IFOOD", payout = Traced.read(payout),
        pickupPoint = Traced.read(GeoPoint(-25.4290, -49.2740)),
        dropoffPoint = Traced.read(GeoPoint(-25.4340, -49.2795)),
        readyIn = Traced.read(0.0),
        promisedBy = Traced.read(promisedBy),
        isAnchor = true
    )

    /** Tabela "em linha" idêntica à do ExactRouteMatrixGuardTest. */
    private fun lineTable(): TableLegProvider {
        val points = listOf(
            origin,
            GeoPoint(-25.4270, -49.2710), GeoPoint(-25.4330, -49.2790),
            GeoPoint(-25.4290, -49.2740), GeoPoint(-25.4340, -49.2795)
        )
        val pos = listOf(0.0, 1.0, 8.5, 0.5, 6.5)
        val n = points.size
        val minutes = List(n) { i -> List(n) { j -> kotlin.math.abs(pos[i] - pos[j]) } }
        val km = List(n) { i -> List(n) { j -> kotlin.math.abs(pos[i] - pos[j]) * 0.2 } }
        return TableLegProvider.fromMatrices(points, km, minutes, EstimateLegProvider(params))
    }

    @Test
    fun inv09SemSinalDeClima() {
        val sb = StringBuilder("### Sonda INV-09 — sem sinal de clima (grade de margem fina)\n\n")
        sb.appendLine("| payout | prazo (min) | sem sinal (produção): veredito/fator | com rain=true: veredito/fator | vira? |")
        sb.appendLine("|---|---|---|---|---|")
        var flips = 0
        var cases = 0
        for (payout in listOf(22.0, 17.0)) {
            for (promisedBy in listOf(7.0, 7.5, 8.0, 8.5, 9.0, 10.0, 11.0, 12.0)) {
                val req = ExactRequest(
                    origin, routeOneOrder(), listOf(candidate(payout, promisedBy)),
                    legProvider = lineTable()
                )
                val vProd = judge.judge(req) // rain omitido, como em produção
                val vRain = judge.judge(req.copy(rain = true))
                cases++
                val flip = vProd.kind != vRain.kind
                if (flip) flips++
                sb.appendLine(
                    "| $payout | $promisedBy | ${vProd.kind}/${vProd.pessimisticFactor} | " +
                        "${vRain.kind}/${vRain.pessimisticFactor} | ${if (flip) "SIM" else "não"} |"
                )
                // O fato central da INV-09, em TODOS os casos: sem sinal, o
                // fator aplicado é o do SECO (1,30), nunca o da chuva (22/14).
                assertEquals(
                    "sem sinal o fator tem que ser o de chuva 22/14 (payout=$payout, prazo=$promisedBy)",
                    params.pessimisticFactorRain, vProd.pessimisticFactor, 1e-9
                )
                assertEquals("sem sinal == rain=true (veredito)", vRain.kind, vProd.kind)
                val vDry = judge.judge(req.copy(rain = false))
                assertEquals("seco explicito segue 1,30", params.pessimisticFactorDry, vDry.pessimisticFactor, 1e-9)
                assertEquals(
                    "com sinal de chuva o fator é o de chuva (payout=$payout, prazo=$promisedBy)",
                    params.pessimisticFactorRain, vRain.pessimisticFactor, 1e-9
                )
            }
        }
        sb.appendLine()
        sb.appendLine("- Casos medidos: $cases; vereditos que viram entre o default de produção e a chuva: $flips.")
        sb.appendLine("- Leitura: sem sinal o default é chuva (fator 22/14, 14 km/h).")
        println(sb.toString())
        assertTrue("a grade precisava medir os casos", cases == 16)
        assertEquals("sem sinal == chuva em todos", 0, flips)
    }
}
