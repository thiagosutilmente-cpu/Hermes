package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PauseOtherAppsGuideTest {

    // ---------- PausedStateReader: confirmacao so com marcador explicito ----------

    @Test
    fun detectaOfflineExplicito() {
        assertTrue(PausedStateReader.detectPaused(listOf("Você está offline", "Ganhos de hoje")))
        assertTrue(PausedStateReader.detectPaused(listOf("Toque para ficar online")))
        assertTrue(PausedStateReader.detectPaused(listOf("Ficar on-line")))
        assertTrue(PausedStateReader.detectPaused(listOf("Entregas pausadas")))
        assertTrue(PausedStateReader.detectPaused(listOf("Você está desconectado")))
    }

    @Test
    fun naoConfirmaTelaOnlineNemVazia() {
        assertFalse(PausedStateReader.detectPaused(listOf("Você está online", "Procurando pedidos")))
        assertFalse(PausedStateReader.detectPaused(listOf("Nova entrega disponível", "R$ 25,00")))
        assertFalse(PausedStateReader.detectPaused(emptyList()))
    }

    // ---------- familyForAppName ----------

    @Test
    fun mapeiaNomesDeExibicaoParaFamilias() {
        assertEquals(MonitoredApps.Family.IFOOD, familyForAppName("iFood"))
        assertEquals(MonitoredApps.Family.NOVE_NOVE, familyForAppName("99 Moto"))
        assertEquals(MonitoredApps.Family.UBER, familyForAppName("Uber Direct"))
        assertEquals(MonitoredApps.Family.RAPPI, familyForAppName("Rappi"))
        assertEquals(null, familyForAppName("App Desconhecido"))
    }

    // ---------- computePauseTargets ----------

    @Test
    fun alvosExcluemAppsDaMesclagemENaoInstalados() {
        val targets = computePauseTargets(
            installed = setOf(
                MonitoredApps.Family.IFOOD, MonitoredApps.Family.UBER,
                MonitoredApps.Family.NOVE_NOVE, MonitoredApps.Family.RAPPI
            ),
            monitored = setOf(
                MonitoredApps.Family.IFOOD, MonitoredApps.Family.UBER,
                MonitoredApps.Family.NOVE_NOVE, MonitoredApps.Family.RAPPI
            ),
            comboFamilies = setOf(MonitoredApps.Family.IFOOD, MonitoredApps.Family.NOVE_NOVE)
        )
        assertEquals(
            listOf(MonitoredApps.Family.UBER, MonitoredApps.Family.RAPPI),
            targets
        )
    }

    @Test
    fun alvosRespeitamMonitoramentoEInstalacao() {
        val targets = computePauseTargets(
            installed = setOf(MonitoredApps.Family.IFOOD, MonitoredApps.Family.UBER),
            monitored = setOf(MonitoredApps.Family.IFOOD),
            comboFamilies = emptySet()
        )
        assertEquals(listOf(MonitoredApps.Family.IFOOD), targets)
    }

    @Test
    fun semOutrosAppsSemAlvos() {
        val targets = computePauseTargets(
            installed = setOf(MonitoredApps.Family.IFOOD),
            monitored = setOf(MonitoredApps.Family.IFOOD),
            comboFamilies = setOf(MonitoredApps.Family.IFOOD)
        )
        assertTrue(targets.isEmpty())
    }

    // ---------- derivePauseItemState / snapshot ----------

    @Test
    fun estadosDoItem() {
        assertEquals(PauseItemState.CONFIRMED, derivePauseItemState(confirmed = true, visited = true))
        assertEquals(PauseItemState.CONFIRMED, derivePauseItemState(confirmed = true, visited = false))
        assertEquals(PauseItemState.VISITED_UNCONFIRMED, derivePauseItemState(confirmed = false, visited = true))
        assertEquals(PauseItemState.PENDING, derivePauseItemState(confirmed = false, visited = false))
    }

    @Test
    fun allConfirmedSoComTodosConfirmados() {
        val targets = listOf(MonitoredApps.Family.UBER, MonitoredApps.Family.RAPPI)
        val parcial = PauseSessionSnapshot(
            active = true,
            targets = targets,
            states = mapOf(
                MonitoredApps.Family.UBER to PauseItemState.CONFIRMED,
                MonitoredApps.Family.RAPPI to PauseItemState.VISITED_UNCONFIRMED
            ),
            endSpoken = false
        )
        assertFalse(parcial.allConfirmed)

        val completo = parcial.copy(
            states = mapOf(
                MonitoredApps.Family.UBER to PauseItemState.CONFIRMED,
                MonitoredApps.Family.RAPPI to PauseItemState.CONFIRMED
            )
        )
        assertTrue(completo.allConfirmed)
        assertFalse(PauseSessionSnapshot.INACTIVE.allConfirmed)
    }
}
