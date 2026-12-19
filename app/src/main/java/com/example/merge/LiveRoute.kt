package com.example.merge

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoPoint(val lat: Double, val lng: Double) {
    /** Distância em linha reta (Haversine), em km. */
    fun distanceKmTo(other: GeoPoint): Double {
        val r = 6371.0088
        val dLat = Math.toRadians(other.lat - lat)
        val dLng = Math.toRadians(other.lng - lng)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat)) * cos(Math.toRadians(other.lat)) * sin(dLng / 2) * sin(dLng / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}

enum class StopType { PICKUP, DROPOFF }

/** De onde veio a parada da rota viva. null = desconhecido (o [ActiveRouteHolder] recusa). */
enum class StopSource { SCREEN_POST_ACCEPT, MANUAL }

/**
 * Parada da rota viva.
 * @param promisedByMinute prazo prometido ao cliente, em minutos a partir de agora (null = desconhecido).
 * @param readyInMinutes   minutos até o pedido ficar pronto (só para PICKUP; null = desconhecido).
 * @param source     origem da parada (leitura de tela pós-aceite ou manual).
 * @param confidence 0.0..1.0 — qualidade do dado (leitura+geocodificação ou digitação), não chance de sucesso.
 */
data class Stop(
    val orderId: String,
    val type: StopType,
    val point: GeoPoint,
    val promisedByMinute: Double? = null,
    val readyInMinutes: Double? = null,
    val source: StopSource? = null,
    val confidence: Double = 0.0
)

/** Parâmetros de deslocamento: velocidade média e fator de rua sobre a linha reta. */
data class TravelModel(
    val avgSpeedKmh: Double = 22.0,    // premissa urbana de moto
    val roadFactor: Double = 1.3,      // linha reta -> distância de rua (premissa)
    val dwellMinutesPerStop: Double = 2.0
) {
    init {
        require(avgSpeedKmh > 0.0) { "avgSpeedKmh deve ser > 0" }
        require(roadFactor >= 1.0) { "roadFactor deve ser >= 1" }
        require(dwellMinutesPerStop >= 0.0) { "dwellMinutesPerStop < 0" }
    }

    fun legKm(a: GeoPoint, b: GeoPoint): Double = a.distanceKmTo(b) * roadFactor
    fun legMinutes(km: Double): Double = km / avgSpeedKmh * 60.0
}

/** Estimativa de percurso de uma sequência de paradas. */
data class RouteEstimate(
    val totalKm: Double,
    val totalMinutes: Double,
    /** Minuto estimado de chegada em cada parada (mesma ordem de [LiveRoute.stops]). */
    val arrivalMinutes: List<Double>
)

/**
 * Rota viva: posição atual + paradas já comprometidas, em ordem.
 * Imutável; a validade (coleta antes da entrega do mesmo pedido) é checada em [isValidSequence].
 */
data class LiveRoute(
    val position: GeoPoint,
    val stops: List<Stop> = emptyList()
) {
    init {
        require(isValidSequence(stops)) { "Sequência inválida: entrega antes da coleta, ou coleta sem entrega" }
    }

    fun estimate(travel: TravelModel = TravelModel()): RouteEstimate = estimateSequence(position, stops, travel)

    companion object {
        /**
         * Válida se, para cada pedido, existe no máximo 1 coleta e 1 entrega e a coleta vem antes.
         * Entrega sem coleta é aceita (pedido já coletado, em trânsito).
         */
        fun isValidSequence(stops: List<Stop>): Boolean {
            val picked = mutableSetOf<String>()
            val dropped = mutableSetOf<String>()
            for (s in stops) {
                when (s.type) {
                    StopType.PICKUP -> {
                        if (s.orderId in picked || s.orderId in dropped) return false
                        picked += s.orderId
                    }
                    StopType.DROPOFF -> {
                        if (s.orderId in dropped) return false
                        dropped += s.orderId
                    }
                }
            }
            // coleta sem entrega correspondente é inválida
            return picked.all { it in dropped }
        }

        fun estimateSequence(start: GeoPoint, stops: List<Stop>, travel: TravelModel): RouteEstimate {
            var km = 0.0
            var clock = 0.0
            var cur = start
            val arrivals = ArrayList<Double>(stops.size)
            for (s in stops) {
                val leg = travel.legKm(cur, s.point)
                km += leg
                clock += travel.legMinutes(leg)
                // Espera no balcão se o pedido ainda não está pronto
                if (s.type == StopType.PICKUP && s.readyInMinutes != null) clock = max(clock, s.readyInMinutes)
                arrivals += clock
                clock += travel.dwellMinutesPerStop
                cur = s.point
            }
            return RouteEstimate(km, clock, arrivals)
        }
    }
}
