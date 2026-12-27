package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionsChecklistTest {

    private fun states(
        location: Boolean = true,
        postNotifications: Boolean = true,
        microphone: Boolean = true,
        nearbyApplicable: Boolean = true,
        nearby: Boolean = true,
        accessibility: Boolean = true,
        listener: Boolean = true,
        overlay: Boolean = true,
        phase: RestrictedGuidePhase = RestrictedGuidePhase.DONE
    ) = buildChecklistStates(
        hasLocation = location,
        hasPostNotifications = postNotifications,
        hasMicrophone = microphone,
        nearbyApplicable = nearbyApplicable,
        hasNearbyDevices = nearby,
        hasAccessibility = accessibility,
        hasNotificationListener = listener,
        hasOverlay = overlay,
        restrictedPhase = phase
    )

    @Test
    fun tudoConcedidoTudoVerde() {
        val s = states()
        assertEquals(7, s.size)
        assertTrue(s.values.all { it == ChecklistItemState.GRANTED })
    }

    @Test
    fun bloqueioMarcaAcessibilidadeEListenerComoBloqueados() {
        val s = states(
            accessibility = false,
            listener = false,
            phase = RestrictedGuidePhase.NEED_ALLOW_RESTRICTED
        )
        assertEquals(ChecklistItemState.BLOCKED, s[ChecklistPermissionId.ACCESSIBILITY])
        assertEquals(ChecklistItemState.BLOCKED, s[ChecklistPermissionId.NOTIFICATION_LISTENER])
    }

    @Test
    fun bloqueioNaoAfetaBolhaNemComuns() {
        val s = states(
            location = false,
            overlay = false,
            phase = RestrictedGuidePhase.NEED_ALLOW_RESTRICTED
        )
        assertEquals(ChecklistItemState.PENDING, s[ChecklistPermissionId.LOCATION])
        assertEquals(ChecklistItemState.PENDING, s[ChecklistPermissionId.OVERLAY])
    }

    @Test
    fun liberadoMasNaoLigadoFicaPendente() {
        val s = states(
            accessibility = false,
            listener = false,
            phase = RestrictedGuidePhase.NEED_ENABLE_SERVICE
        )
        assertEquals(ChecklistItemState.PENDING, s[ChecklistPermissionId.ACCESSIBILITY])
        assertEquals(ChecklistItemState.PENDING, s[ChecklistPermissionId.NOTIFICATION_LISTENER])
    }

    @Test
    fun concedidoNuncaApareceBloqueado() {
        val s = states(phase = RestrictedGuidePhase.NEED_ALLOW_RESTRICTED)
        assertEquals(ChecklistItemState.GRANTED, s[ChecklistPermissionId.ACCESSIBILITY])
        assertEquals(ChecklistItemState.GRANTED, s[ChecklistPermissionId.NOTIFICATION_LISTENER])
    }

    @Test
    fun nearbyNaoAplicavelContaComoAtivo() {
        val s = states(nearbyApplicable = false, nearby = false)
        assertEquals(ChecklistItemState.GRANTED, s[ChecklistPermissionId.NEARBY_DEVICES])
    }

    @Test
    fun essenciaisExigemAcessibilidadeListenerEBolha() {
        val pronto = PermissionsChecklistStatus(states(), RestrictedGuidePhase.DONE)
        assertTrue(pronto.essentialsReady)
        assertEquals(7, pronto.grantedCount)

        val semBolha = PermissionsChecklistStatus(
            states(overlay = false), RestrictedGuidePhase.NEED_ENABLE_SERVICE
        )
        assertFalse(semBolha.essentialsReady)

        val comunsFaltando = PermissionsChecklistStatus(
            states(location = false, microphone = false, postNotifications = false),
            RestrictedGuidePhase.DONE
        )
        assertTrue(comunsFaltando.essentialsReady)
        assertEquals(4, comunsFaltando.grantedCount)
    }

    @Test
    fun hasBlockedItemRefleteMapa() {
        val bloqueado = PermissionsChecklistStatus(
            states(accessibility = false, phase = RestrictedGuidePhase.NEED_ALLOW_RESTRICTED),
            RestrictedGuidePhase.NEED_ALLOW_RESTRICTED
        )
        assertTrue(bloqueado.hasBlockedItem)
        val livre = PermissionsChecklistStatus(states(), RestrictedGuidePhase.DONE)
        assertFalse(livre.hasBlockedItem)
    }
}
