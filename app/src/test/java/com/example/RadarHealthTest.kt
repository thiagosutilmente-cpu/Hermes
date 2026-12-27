package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Saúde do Radar (build 3.2.5): os três estados da tela (dia bom, dia com
 * descarte dominante, dia sem dados), a tradução dos motivos e a honestidade
 * do texto (R4: "apareceram na tela", nunca total da lista).
 */
class RadarHealthTest {

    private val pkg99 = "com.taxis99.driver"
    private val permsOk = PermissionsLineInput(essentialsReady = true, missingLabels = emptyList())

    @Test
    fun goodDayShowsOffersAndNormalReading() {
        val counters = AppDayCounters(offersSeen = 14, mergeable = 2)
        val summary = RadarHealthBuilder.build(
            apps = listOf(AppHealthInput("99", counters, listObservedToday = 3)),
            permissions = permsOk
        )
        assertTrue(summary.hasAnyData)
        assertEquals(1, summary.lines.size)
        val line = summary.lines[0]
        assertTrue(line.startsWith("99: 14 ofertas apareceram na tela hoje"))
        assertTrue(line.contains("3 vistas na lista"))
        assertTrue(line.contains("2 prontas pra mesclar"))
        assertTrue(line.contains("leitura normal"))
        assertTrue(summary.permissionsOk)
        assertTrue(summary.permissionsLine.contains("tudo ativo"))
    }

    @Test
    fun ifoodAppearsBeside99WithSameHonestWording() {
        // Pacote iFood (3.2.6): a Saúde mostra o iFood ao lado da 99, com a
        // mesma linguagem honesta ("apareceram na tela", "vistas na lista").
        val summary = RadarHealthBuilder.build(
            apps = listOf(
                AppHealthInput("99", AppDayCounters(offersSeen = 10, mergeable = 1), listObservedToday = 2),
                AppHealthInput("iFood", AppDayCounters(offersSeen = 6, mergeable = 0), listObservedToday = 4)
            ),
            permissions = permsOk
        )
        assertEquals(2, summary.lines.size)
        assertTrue(summary.lines[0].startsWith("99:"))
        assertTrue(summary.lines[1].startsWith("iFood: 6 ofertas apareceram na tela hoje"))
        assertTrue(summary.lines[1].contains("4 vistas na lista"))
        assertTrue(summary.lines[1].contains("leitura normal"))
    }

    @Test
    fun dominantDiscardDayExplainsTheMainReason() {
        val counters = AppDayCounters(
            offersSeen = 9,
            discardsByReason = mutableMapOf(
                TechDiaryCodes.REASON_PICKUP_NOT_FULL to 5,
                TechDiaryCodes.REASON_GEOCODE_DROPOFF to 1
            )
        )
        val summary = RadarHealthBuilder.build(
            apps = listOf(AppHealthInput("99", counters, listObservedToday = 0)),
            permissions = permsOk
        )
        assertTrue(summary.hasAnyData)
        val line = summary.lines.single()
        assertTrue(line.contains("9 ofertas apareceram na tela hoje"))
        assertTrue(line.contains("6 não aproveitadas — a maioria sem endereço de coleta completo"))
        assertFalse("motivo dominante dispensa o 'leitura normal'", line.contains("leitura normal"))
    }

    @Test
    fun emptyDayHasNoLinesAndShowsEmptyText() {
        val summary = RadarHealthBuilder.build(
            apps = listOf(AppHealthInput("99", AppDayCounters(), listObservedToday = 0)),
            permissions = permsOk
        )
        assertFalse(summary.hasAnyData)
        assertTrue(summary.lines.isEmpty())
        assertTrue(RadarHealthWording.EMPTY_DAY.contains("Ainda não acompanhei"))
        // R4: a ressalva da virtualização é permanente.
        assertTrue(summary.footnote.contains("só enxerga os cartões que aparecem na tela"))
    }

    @Test
    fun unidentifiedScreensExplainSilence() {
        val counters = AppDayCounters(offersSeen = 0, screensNotIdentified = 4)
        val summary = RadarHealthBuilder.build(
            apps = listOf(AppHealthInput("99", counters, listObservedToday = 0)),
            permissions = permsOk
        )
        val line = summary.lines.single()
        assertTrue(line.contains("dificuldade pra ler as telas dele hoje"))
        assertFalse(line.contains("leitura normal"))
    }

    @Test
    fun missingPermissionsAreNamedInPlainWords() {
        val summary = RadarHealthBuilder.build(
            apps = emptyList(),
            permissions = PermissionsLineInput(
                essentialsReady = false,
                missingLabels = listOf("leitura de telas", "bolha sobre outros apps")
            )
        )
        assertFalse(summary.permissionsOk)
        assertTrue(summary.permissionsLine.contains("falta ativar leitura de telas, bolha sobre outros apps"))
    }

    @Test
    fun wordingNeverPromisesFullListCoverage() {
        // R4: nenhum texto da Saúde pode sugerir a lista inteira.
        val counters = AppDayCounters(offersSeen = 30, mergeable = 5)
        val summary = RadarHealthBuilder.build(
            apps = listOf(AppHealthInput("99", counters, listObservedToday = 30)),
            permissions = permsOk
        )
        val allText = (summary.lines + summary.footnote + RadarHealthWording.EMPTY_DAY).joinToString(" ")
        assertFalse(allText.contains("total de ofertas"))
        assertFalse(allText.contains("lista inteira"))
        assertTrue(allText.contains("apareceram na tela"))
    }

    // ---------------- núcleo de contadores ----------------

    @Test
    fun statsCoreDeduplicatesSameOfferWithinWindow() {
        val core = RadarDailyStatsCore(dedupWindowMs = 5 * 60 * 1000L)
        val t0 = 1_000_000L
        assertTrue(core.recordOffer("k1", pkg99, mergeable = false, tsMs = t0))
        assertFalse(core.recordOffer("k1", pkg99, mergeable = false, tsMs = t0 + 60_000))
        assertTrue(core.recordOffer("k1", pkg99, mergeable = false, tsMs = t0 + 6 * 60_000))
        val snap = core.snapshot()
        assertEquals(2, snap[pkg99]?.offersSeen)
    }

    @Test
    fun statsCoreCountsMergeableAndDiscardsByReason() {
        val core = RadarDailyStatsCore()
        core.recordOffer("a", pkg99, mergeable = true, tsMs = 1)
        core.recordOffer("b", pkg99, mergeable = false, tsMs = 2)
        core.recordDiscard(pkg99, TechDiaryCodes.REASON_PICKUP_NOT_FULL)
        core.recordDiscard(pkg99, TechDiaryCodes.REASON_PICKUP_NOT_FULL)
        core.recordDiscard(pkg99, TechDiaryCodes.REASON_GEOCODE_PICKUP)
        core.recordScreenNotIdentified(pkg99)
        val c = core.snapshot()[pkg99]!!
        assertEquals(2, c.offersSeen)
        assertEquals(1, c.mergeable)
        assertEquals(3, c.totalDiscards)
        assertEquals(TechDiaryCodes.REASON_PICKUP_NOT_FULL, c.dominantDiscardReason())
        assertEquals(1, c.screensNotIdentified)
    }

    @Test
    fun statsCoreSurvivesSerializeRoundTrip() {
        val core = RadarDailyStatsCore()
        core.recordOffer("a", pkg99, mergeable = true, tsMs = 1)
        core.recordDiscard(pkg99, TechDiaryCodes.REASON_DROPOFF_NOT_FULL)
        val text = core.serialize()
        val restored = RadarDailyStatsCore()
        restored.loadFrom(text)
        val c = restored.snapshot()[pkg99]!!
        assertEquals(1, c.offersSeen)
        assertEquals(1, c.mergeable)
        assertEquals(1, c.discardsByReason[TechDiaryCodes.REASON_DROPOFF_NOT_FULL])
    }

    @Test
    fun emptyListScreenCountsAsHealthyReading() {
        // Calibração iFood (27/12): a lista abriu VAZIA — leitura saudável,
        // com a frase do estado vazio; sem "0 ofertas" seco e sem "dificuldade".
        val counters = AppDayCounters(listScreensSeen = 2)
        val summary = RadarHealthBuilder.build(
            apps = listOf(
                AppHealthInput(
                    "iFood", counters, listObservedToday = 0,
                    emptyListText = "Rotas Disponíveis aberta, nenhuma rota no momento"
                )
            ),
            permissions = permsOk
        )
        assertTrue(summary.hasAnyData)
        val line = summary.lines.single()
        assertTrue(line.contains("iFood: Rotas Disponíveis aberta, nenhuma rota no momento"))
        assertTrue(line.contains("leitura normal"))
        assertFalse(line.contains("0 ofertas apareceram"))
        assertFalse(line.contains("dificuldade"))
    }

    @Test
    fun statsCoreCountsListScreensSeenAndRoundTrips() {
        val core = RadarDailyStatsCore()
        core.recordListScreenSeen(pkg99)
        core.recordListScreenSeen(pkg99)
        val restored = RadarDailyStatsCore()
        restored.loadFrom(core.serialize())
        assertEquals(2, restored.snapshot()[pkg99]?.listScreensSeen)
        // Blob antigo (sem o 6º campo) carrega com zero, sem perder o resto.
        val legacy = RadarDailyStatsCore()
        legacy.loadFrom("$pkg99\t3\t1\t0\t")
        assertEquals(0, legacy.snapshot()[pkg99]?.listScreensSeen)
        assertEquals(3, legacy.snapshot()[pkg99]?.offersSeen)
    }
}
