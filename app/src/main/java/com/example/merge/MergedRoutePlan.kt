package com.example.merge

import java.net.URLEncoder

/**
 * E5 — rota mesclada já sequenciada (puro, sem Android). Só monta a sequência e o link de navegação;
 * nunca toca em botão de app de entrega. Sem coordenada válida => null (quem chama cai no comportamento antigo).
 */
data class PlanStop(val label: String, val lat: Double, val lng: Double, val isPickup: Boolean)

data class MergedRoutePlan(val stops: List<PlanStop>) {
    init { require(stops.size >= 2) { "rota precisa de ao menos 2 paradas" } }

    /** Link de direções (Google Maps): origem = posição atual, última parada = destino, demais = waypoints em ordem. */
    fun mapsUrl(): String {
        fun pt(s: PlanStop) = "${s.lat},${s.lng}"
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        val sb = StringBuilder("https://www.google.com/maps/dir/?api=1&travelmode=two_wheeler")
        sb.append("&destination=").append(enc(pt(stops.last())))
        val way = stops.dropLast(1)
        if (way.isNotEmpty()) sb.append("&waypoints=").append(way.joinToString("|") { enc(pt(it)) })
        return sb.toString()
    }

    companion object {
        /**
         * FIFO: C1, C2, E1, E2. LIFO ([dropoffSecondFirst]): C1, C2, E2, E1.
         * Coordenadas inválidas (NaN, fora de faixa, 0,0) => null.
         */
        fun sequence(
            pickup1: GeoPoint?, label1: String,
            pickup2: GeoPoint?, label2: String,
            drop1: GeoPoint?, drop2: GeoPoint?,
            dropoffSecondFirst: Boolean
        ): MergedRoutePlan? {
            val pts = listOf(pickup1, pickup2, drop1, drop2)
            if (pts.any { it == null || !valid(it) }) return null
            val c1 = PlanStop("Coleta: $label1", pickup1!!.lat, pickup1.lng, true)
            val c2 = PlanStop("Coleta: $label2", pickup2!!.lat, pickup2.lng, true)
            val e1 = PlanStop("Entrega: $label1", drop1!!.lat, drop1.lng, false)
            val e2 = PlanStop("Entrega: $label2", drop2!!.lat, drop2.lng, false)
            return MergedRoutePlan(if (dropoffSecondFirst) listOf(c1, c2, e2, e1) else listOf(c1, c2, e1, e2))
        }

        private fun valid(p: GeoPoint) =
            p.lat.isFinite() && p.lng.isFinite() && p.lat in -90.0..90.0 && p.lng in -180.0..180.0 &&
                !(p.lat == 0.0 && p.lng == 0.0)
    }
}
