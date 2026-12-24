package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.merge.GeoPoint
import com.example.merge.MergedRoutePlan

/**
 * E5: após o entregador tocar ACEITAR MESCLAGEM (no Radar, parado), abre direto a rota mesclada sequenciada.
 * SOMENTE abre navegação; não lê nem toca em nenhum app de entrega. Falha/dúvida => false (cai no fluxo antigo).
 */
object MergedRouteLauncher {
    fun planFor(combo: MergedDeliveryCombo): MergedRoutePlan? {
        if (combo.hybridChain != null) return null // carga+passageiro: sequência própria, não é esta
        val a = combo.primaryOffer
        val b = combo.secondaryOffer
        if (!a.hasValidCoordinates() || !b.hasValidCoordinates()) return null
        return try {
            MergedRoutePlan.sequence(
                GeoPoint(a.pickupLat, a.pickupLng), a.restaurantName,
                GeoPoint(b.pickupLat, b.pickupLng), b.restaurantName,
                GeoPoint(a.dropoffLat, a.dropoffLng), GeoPoint(b.dropoffLat, b.dropoffLng),
                combo.dropoffSecondFirst
            )
        } catch (_: Exception) { null }
    }

    /** true se abriu a rota mesclada. */
    fun launch(context: Context, combo: MergedDeliveryCombo): Boolean {
        val plan = planFor(combo) ?: return false
        return try {
            val uri = Uri.parse(plan.mapsUrl())
            val maps = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (maps.resolveActivity(context.packageManager) != null) context.startActivity(maps)
            else context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) { false }
    }

    /**
     * Ponto único do aceite de mesclagem no Radar (toque do entregador): registra a aceitação no servidor
     * (gatilho de cobrança) e cai direto na rota mesclada; sem geometria real, mantém o fluxo antigo.
     */
    fun onComboAccepted(context: Context, combo: MergedDeliveryCombo) {
        try { FirstMergeBilling.registerAccepted(context, combo.id) } catch (_: Throwable) {}
        try { CalibrationTelemetry.recordMergeAccepted("merge") } catch (_: Throwable) {}
        if (!launch(context, combo)) executeComboQuickSwitch(context, combo)
    }
}
