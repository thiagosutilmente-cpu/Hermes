package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TESTES da ligação do Juiz Exato (27/12/2026): matriz de tempos de malha
 * viária (TableLegProvider), GUARDA PESSIMISTA e portão da âncora (N2) —
 * as três peças que tiram o juiz do papel. Geometria de Curitiba, como nos
 * demais testes do pacote.
 */
class ExactRouteMatrixGuardTest {

    private val params = ExactJudgeParams(regretTieEpsilonBrl = 0.0)
    private val judge = ExactCertifiedJudge(params)
    private val origin = GeoPoint(-25.4284, -49.2733)

    private fun routeOneOrder(payout: Double = 15.0): List<ExactRouteStop> = listOf(
        ExactRouteStop("r1", StopType.PICKUP, GeoPoint(-25.4270, -49.2710), "IFOOD", null, null, payout),
        ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4330, -49.2790), "IFOOD", 50.0, null, payout)
    )

    private fun candidate(
        id: String = "c1", payout: Double = 20.0,
        pickup: GeoPoint = GeoPoint(-25.4290, -49.2740),
        dropoff: GeoPoint = GeoPoint(-25.4340, -49.2795),
        promisedBy: Double? = null
    ) = ExactCandidate(
        orderId = id, app = "IFOOD", payout = Traced.read(payout),
        pickupPoint = Traced.read(pickup), dropoffPoint = Traced.read(dropoff),
        readyIn = Traced.read(0.0),
        promisedBy = promisedBy?.let { Traced.read(it) } ?: Traced.unknown(),
        isAnchor = true
    )

    @Test fun tableProviderUsesTableAndFallsBackPerLeg() {
        val a = GeoPoint(-25.4284, -49.2733)
        val b = GeoPoint(-25.4330, -49.2790)
        val c = GeoPoint(-25.5000, -49.3500)
        val table = TableLegProvider.fromMatrices(
            points = listOf(a, b),
            km = listOf(listOf(0.0, 2.0), listOf(2.1, 0.0)),
            minutes = listOf(listOf(0.0, 6.0), listOf(6.5, 0.0)),
            fallback = EstimateLegProvider(params)
        )
        val leg = table.leg(a, b)
        assertEquals(2.0, leg.km, 1e-9)
        assertEquals(6.0, leg.minutes, 1e-9)
        assertEquals("ROUTE_TABLE", table.source)
        // Perna fora da tabela: cai para a estimativa e o fato é contado.
        val fallbackLeg = table.leg(a, c)
        val estimate = EstimateLegProvider(params).leg(a, c)
        assertEquals(estimate.km, fallbackLeg.km, 1e-9)
        assertEquals(1, table.missingLegs)
    }

    @Test fun routeMatrixChangesTheVerdictBasis() {
        // Com a estimativa (22 km/h), a candidata cabe; com a matriz de rua
        // dizendo que a perna leva o triplo do tempo, o prazo dela estoura
        // no teto duro e o juiz cala — é a matriz mandando no veredito.
        val cand = candidate(promisedBy = 12.0)
        val reqEstimate = ExactRequest(origin, routeOneOrder(), listOf(cand), rain = false) // seco explicito
        val vEstimate = judge.judge(reqEstimate)
        assertEquals(ExactVerdictKind.MERGE, vEstimate.kind)
        assertEquals("ESTIMATE", vEstimate.legSource)

        val points = listOf(
            origin,
            GeoPoint(-25.4270, -49.2710), GeoPoint(-25.4330, -49.2790),
            GeoPoint(-25.4290, -49.2740), GeoPoint(-25.4340, -49.2795)
        )
        val n = points.size
        val km = List(n) { i -> List(n) { j -> if (i == j) 0.0 else 1.0 } }
        val slow = List(n) { i -> List(n) { j -> if (i == j) 0.0 else 25.0 } }
        val table = TableLegProvider.fromMatrices(points, km, slow, EstimateLegProvider(params))
        val vTable = judge.judge(reqEstimate.copy(legProvider = table))
        assertEquals("ROUTE_TABLE", vTable.legSource)
        assertTrue("esperado silêncio ou não-mescla, veio ${vTable.kind}",
            vTable.kind != ExactVerdictKind.MERGE)
    }

    /** Tabela sintética: toda perna = 1 km / 2 min entre os 5 pontos do teste. */
    private fun uniformTable(): TableLegProvider {
        val points = listOf(
            origin,
            GeoPoint(-25.4270, -49.2710), GeoPoint(-25.4330, -49.2790),
            GeoPoint(-25.4290, -49.2740), GeoPoint(-25.4340, -49.2795)
        )
        val n = points.size
        val km = List(n) { i -> List(n) { j -> if (i == j) 0.0 else 1.0 } }
        val min = List(n) { i -> List(n) { j -> if (i == j) 0.0 else 2.0 } }
        return TableLegProvider.fromMatrices(points, km, min, EstimateLegProvider(params))
    }

    /**
     * Tabela "em linha": os 5 pontos sobre um eixo, perna = distância no
     * eixo (min), km = min × 0,2. Posições: origem 0; coleta da rota 1,0;
     * entrega da rota 8,5; coleta da candidata 0,5; entrega da candidata 6,5.
     * Métrica consistente (sem atalho que viole a desigualdade triangular).
     */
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

    @Test fun pessimisticGuardSilencesThinMarginMerge() {
        // Na linha: a candidata é coletada quase de graça (0,5), mas a
        // entrega dela é uma perna de 6 min. No seco, servida no caminho da
        // rota, ela chega 1,5 min depois do prazo de 7 min — dentro do teto.
        // Com os minutos majorados pela chuva (×22/14 ≈ 1,571), a melhor
        // chegada possível vai a ~12,2 min → atraso 5,2 > teto de 5 em
        // QUALQUER ordem: inviável. A guarda cala o veredito em vez de
        // abençoar a estimativa otimista.
        val cand = candidate(payout = 22.0, promisedBy = 7.0)
        val req = ExactRequest(
            origin, routeOneOrder(), listOf(cand),
            legProvider = lineTable(), rain = true
        )
        val v = judge.judge(req)
        assertEquals(ExactVerdictKind.NO_DATA, v.kind)
        assertEquals(false, v.pessimisticGuardPassed)
        assertEquals(params.pessimisticFactorRain, v.pessimisticFactor, 1e-9)
        // A mesma candidata com a guarda desligada mesclaria (é ela o portão).
        val noGuard = ExactCertifiedJudge(params.copy(pessimisticGuardEnabled = false))
        assertEquals(ExactVerdictKind.MERGE, noGuard.judge(req).kind)
    }

    @Test fun pessimisticGuardKeepsFatMarginMerge() {
        // Margem gorda: nem majorada a mesclagem cai — a guarda aprova junto.
        val cand = candidate(payout = 26.0)
        val req = ExactRequest(origin, routeOneOrder(), listOf(cand), legProvider = uniformTable(), rain = false) // seco explicito
        val v = judge.judge(req)
        assertEquals(ExactVerdictKind.MERGE, v.kind)
        assertEquals(true, v.pessimisticGuardPassed)
        assertEquals(params.pessimisticFactorDry, v.pessimisticFactor, 1e-9)
    }

    @Test fun anchorBelowCutoffFiltersEverything() {
        // Âncora conhecida de R$ 3,00 numa rota de ~3,9 km de rua
        // (R$ 0,77/km < corte de R$ 1,50): N2 — nenhuma candidata é julgada.
        val weakRoute = listOf(
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4554, -49.2733), "IFOOD", 40.0, null, 3.0)
        )
        val v = judge.judge(ExactRequest(origin, weakRoute, listOf(candidate(payout = 30.0))))
        assertEquals(ExactVerdictKind.NO_DATA, v.kind)
        assertEquals(FilterReason.ANCHOR_BELOW_CUTOFF, v.filtered["c1"])
        // A mesma geometria com âncora que vale (R$ 18) julga normalmente.
        val strongRoute = listOf(
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4554, -49.2733), "IFOOD", 40.0, null, 18.0)
        )
        val v2 = judge.judge(ExactRequest(origin, strongRoute, listOf(candidate(payout = 30.0))))
        assertTrue("veio ${v2.kind} (${v2.reason})", v2.kind != ExactVerdictKind.NO_DATA ||
            v2.filtered["c1"] != FilterReason.ANCHOR_BELOW_CUTOFF)
    }

    @Test fun opportunityCostBlocksRouteDilutingMerge() {
        // E2 no objetivo: a rota rende ~R$ 3,60/min (R$ 20 em ~5,5 min). A
        // candidata paga R$ 12 mas adiciona ~15 min — lucro absoluto positivo,
        // R$/min marginal muito abaixo da rota. Sem o custo de oportunidade
        // (Spec 1) ela passava; no v1.1, não mescla.
        val richRoute = listOf(
            ExactRouteStop("r1", StopType.DROPOFF, GeoPoint(-25.4374, -49.2733), "IFOOD", 40.0, null, 20.0)
        )
        val far = candidate(
            payout = 12.0,
            pickup = GeoPoint(-25.4294, -49.2643),
            dropoff = GeoPoint(-25.4564, -49.2463)
        )
        val v = judge.judge(ExactRequest(origin, richRoute, listOf(far)))
        assertEquals(ExactVerdictKind.NO_MERGE, v.kind)
    }
}
