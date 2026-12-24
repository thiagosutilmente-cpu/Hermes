package com.example

import org.junit.Assert.*
import org.junit.Test

class MonitoredAppsTest {
    @Test fun familiasReconhecidas() {
        assertEquals(MonitoredApps.Family.IFOOD, MonitoredApps.familyOf("com.ifood.driver"))
        assertEquals(MonitoredApps.Family.UBER, MonitoredApps.familyOf("com.ubercab.driver"))
        assertEquals(MonitoredApps.Family.NOVE_NOVE, MonitoredApps.familyOf("com.taxis99.driver"))
        assertEquals(MonitoredApps.Family.RAPPI, MonitoredApps.familyOf("com.rappi.courier"))
    }
    @Test fun keetaNaoEstaNaLista() {
        assertNull(MonitoredApps.familyOf("com.keeta.courier"))
        assertTrue(MonitoredApps.Family.values().none { it.label.contains("keeta", true) })
    }
    @Test fun desligadoIgnora() {
        val off = setOf("UBER")
        assertFalse(MonitoredApps.isAllowed(off, "com.ubercab.driver"))
        assertTrue(MonitoredApps.isAllowed(off, "com.ifood.driver"))
        assertTrue(MonitoredApps.isAllowed(emptySet(), "com.ubercab.driver"))
    }
    @Test fun pacoteDesconhecidoNaoEFiltrado() =
        assertTrue(MonitoredApps.isAllowed(setOf("UBER", "IFOOD"), "com.outro.app"))
    @Test fun todosPacotesDoLeitorCobertos() {
        listOf("br.com.brainweb.ifood.entregador","br.com.ifood.driver","com.ifood.driver","com.ifood.entregador","com.ubercab.driver",
            "com.taxis99","com.taxis99.driver","com.didiglobal.driver","com.grability.rappi","com.grability.rappi.entregador",
            "com.rappi.courier","com.rappi.driver","com.lalamove.driver","com.lalamove.global.driver","hk.easyvan.app.driver",
            "com.loggi.driver","com.borzodelivery.driver","com.tapps.driver").forEach { assertNotNull(it, MonitoredApps.familyOf(it)) }
    }
}
