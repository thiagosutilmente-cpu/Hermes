package com.example

import androidx.compose.ui.graphics.Color
import java.util.UUID

/**
 * Modelo completo de Oferta Interceptada pelo Radar
 */
data class RadarOffer(
    val id: String,
    val appName: String,
    val appColor: Color = NeonGreen,
    val restaurant: String,
    val value: Double,
    val distanceKm: Double,
    val timeMinutes: Int = 15,
    val pickupAddress: String = "Ponto de Coleta",
    val destinationAddress: String = "Ponto de Entrega",
    val isMultiStack: Boolean = false,
    val neuralDecision: NeuralDecision = RadarDecisionEngine.evaluate(value, distanceKm, appName),
    val subOrders: List<SubDeliveryOrder> = emptyList(),
    val synergySavingsKm: Double = 0.0,
    val synergyBonusPercent: Int = 0,
    val waypointRoute: List<String> = emptyList(),
    val itemsCount: Int = 1,
    val quantumTelemetry: HyperQuantumTelemetry? = null,
    val highDemandZoneTag: String? = null,
    val surgeBonusPercent: Int = 0,
    val pickupLat: Double = -23.561684,
    val pickupLng: Double = -46.655981,
    val category: RideDeliveryCategory = OfferCategoryClassifier.classify(
        appName = appName,
        restaurantOrTitle = restaurant,
        pickupAddress = pickupAddress
    )
) {
    val gainPerKm: Double
        get() = if (distanceKm > 0) value / distanceKm else value

    val estimatedTimeMin: Int
        get() = timeMinutes

    val fuelCost: Double
        get() = distanceKm * 0.17

    val netProfit: Double
        get() = (value - fuelCost).coerceAtLeast(0.0)

    /**
     * Retorna a distância em km entre o piloto e o ponto de coleta usando a fórmula de Haversine.
     */
    fun distanceFromPilotKm(pilotLat: Double = -23.561684, pilotLng: Double = -46.655981): Double {
        val r = 6371.0
        val dLat = Math.toRadians(pickupLat - pilotLat)
        val dLon = Math.toRadians(pickupLng - pilotLng)
        val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(pilotLat)) * Math.cos(Math.toRadians(pickupLat)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2)
        val c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
        return Math.round(r * c * 100.0) / 100.0
    }
}

/**
 * Simulador Ativo de Despacho em Tempo Real (Dynamic Dispatch Loop)
 */
object LiveDispatchSimulator {

    private val restaurants = listOf(
        Pair("Burger King Jardins", "Av. Paulista, 1578"),
        Pair("Madero Container", "Av. Moema, 450"),
        Pair("Starbucks Coffee", "R. Augusta, 2100"),
        Pair("Outback Steakhouse", "Shopping Morumbi"),
        Pair("Bullguer Oscar Freire", "R. Oscar Freire, 800"),
        Pair("Fogo de Chão Itaim", "R. Moreira Guimarães, 340"),
        Pair("Pizza Hut Paulista", "Al. Santos, 120"),
        Pair("Coco Bambu Anália Franco", "R. Itapura, 990"),
        Pair("Bacio di Latte Pinheiros", "R. dos Pinheiros, 230"),
        Pair("Wendy's Faria Lima", "Av. Brig. Faria Lima, 1800"),
        Pair("Drogaria São Paulo Paulista", "Av. Paulista, 800"),
        Pair("Pão de Açúcar Express Jardins", "Al. Santos, 980"),
        Pair("Lalamove Encomenda Express", "R. da Consolação, 2100"),
        Pair("99 Entrega Pacote Express", "Av. Paulista, 900"),
        Pair("Corrida Passageiro 99Pop", "R. Bela Cintra, 920")
    )

    private val destinations = listOf(
        "R. Bela Cintra, 904 - Apto 82",
        "Av. Chucri Zaidan, 110 - Bloco B",
        "Al. Lorena, 450 - Condomínio Jardim",
        "R. Haddock Lobo, 1307",
        "Av. Rebouças, 2200 - Torre Norte",
        "R. Pamplona, 880 - Apto 141",
        "Al. Campinas, 620",
        "R. Teodoro Sampaio, 1420",
        "Av. Santo Amaro, 3200",
        "R. Pedroso Alvarenga, 700"
    )

    /**
     * Retorna a lista inicial com as principais ofertas ativas
     */
    fun getInitialOffers(): List<RadarOffer> {
        val curated = MergedDeliverySearchEngine.getCuratedMergedStacks()
        return listOf(
            curated[0], // Tri-Stack Quântico 4D (iFood + Rappi + Uber)
            curated.last(), // Híbrido Estudado: 99 Entrega + Uber Passageiro (Baú 5⭐)
            curated[1], // In-Flight Dynamic Intercept (Rappi + iFood)
            RadarOffer(
                id = "offer_102",
                appName = "iFood",
                appColor = RadarTextMuted,
                restaurant = "Madero Container",
                value = 22.50,
                distanceKm = 3.1,
                timeMinutes = 12,
                pickupAddress = "Shopping Ibirapuera",
                destinationAddress = "Av. Moema, 450",
                highDemandZoneTag = "Hub Pinheiros",
                surgeBonusPercent = 40
            ),
            RadarOffer(
                id = "offer_103",
                appName = "Rappi",
                appColor = RadarTextMuted,
                restaurant = "Starbucks Coffee",
                value = 18.00,
                distanceKm = 2.4,
                timeMinutes = 9,
                pickupAddress = "R. Augusta, 2100",
                destinationAddress = "Al. Santos, 120",
                highDemandZoneTag = "Gastronomia Jardins",
                surgeBonusPercent = 30
            ),
            RadarOffer(
                id = "offer_104",
                appName = "99 Food",
                appColor = RadarAmber,
                restaurant = "Outback Steakhouse",
                value = 29.80,
                distanceKm = 5.0,
                timeMinutes = 20,
                pickupAddress = "Shopping Morumbi",
                destinationAddress = "Av. Chucri Zaidan, 110",
                highDemandZoneTag = "Complexo Morumbi",
                surgeBonusPercent = 25
            )
        )
    }

    /**
     * Gera uma nova oferta aleatória realista em tempo real calculando a distância viária real
     */
    fun generateNextOffer(): RadarOffer {
        val isMulti = (1..4).random() == 1
        if (isMulti) {
            return MergedDeliverySearchEngine.generateRealtimeMergedStack()
        }

        val (restName, pickup) = restaurants.random()
        val dest = destinations.random()

        val appConfig = when ((1..4).random()) {
            1 -> Triple("iFood", RadarTextMuted, false)
            2 -> Triple("Rappi", RadarTextMuted, false)
            3 -> Triple("Uber Eats", TextLight, false)
            else -> Triple("99 Food", RadarAmber, false)
        }

        // Identifica automaticamente se a coleta está em uma Zona de Alta Demanda (Geofence Hotspot)
        val matchedZone = GeofencingDemandManager.matchZoneByAddress(pickup)
            ?: GeofencingDemandManager.currentActiveZone.value
        val demandTag = matchedZone?.name?.split("•")?.firstOrNull()?.trim()
        val surgeBonus = matchedZone?.surgeBonusPercent ?: 0

        // Simula pequenos deslocamentos de coordenadas em torno de São Paulo
        val baseLat = -23.561684
        val baseLng = -46.655981
        val pickupOffsetLat = ((-25..25).random()) / 1000.0
        val pickupOffsetLng = ((-25..25).random()) / 1000.0
        val destOffsetLat = ((-35..35).random()) / 1000.0
        val destOffsetLng = ((-35..35).random()) / 1000.0

        val pickupLat = baseLat + pickupOffsetLat
        val pickupLng = baseLng + pickupOffsetLng
        val destLat = baseLat + destOffsetLat
        val destLng = baseLng + destOffsetLng

        // Cálculo viário realista usando Haversine + Fator de circuidade urbana (1.28x)
        val calculatedDistance = LocationService.estimateUrbanRouteKm(pickupLat, pickupLng, destLat, destLng)
        val distance = if (isMulti) {
            (calculatedDistance * 1.35).let { Math.round(it * 10.0) / 10.0 }.coerceIn(3.2, 7.5)
        } else {
            calculatedDistance.coerceIn(1.5, 6.5)
        }

        // Gera valores proporcionais com alguns casos excelentes (>= R$ 5/km) e outros médios
        val valuePerKmFactor = when ((1..4).random()) {
            1 -> (52..78).random() / 10.0 // Excelente (R$ 5,20 a 7,80 / km)
            2 -> (40..50).random() / 10.0 // Médio-Bom
            3 -> (32..39).random() / 10.0 // Razoável
            else -> (22..30).random() / 10.0 // Desvantajoso
        }

        val baseComputedValue = (distance * valuePerKmFactor).let { Math.round(it * 2) / 2.0 }.coerceAtLeast(14.0)
        // Aplica o bônus de tarifa dinâmica da zona de alta demanda se detectado
        val computedValue = if (surgeBonus > 0) {
            val boosted = baseComputedValue * (1.0 + (surgeBonus / 100.0))
            Math.round(boosted * 2) / 2.0
        } else {
            baseComputedValue
        }
        val timeMins = (distance * 3.5).toInt().coerceIn(8, 30)

        val id = "offer_${System.currentTimeMillis() % 100000}"

        return RadarOffer(
            id = id,
            appName = appConfig.first,
            appColor = appConfig.second,
            restaurant = if (isMulti) "$restName & Pizza Hut" else restName,
            value = computedValue,
            distanceKm = distance,
            timeMinutes = timeMins,
            pickupAddress = pickup,
            destinationAddress = dest,
            isMultiStack = appConfig.third,
            neuralDecision = RadarDecisionEngine.evaluate(computedValue, distance, appConfig.first),
            subOrders = if (isMulti) {
                listOf(
                    SubDeliveryOrder("iFood", RadarTextMuted, restName, computedValue * 0.48, distance * 0.65, pickup, dest),
                    SubDeliveryOrder("Rappi", RadarTextMuted, "Pizza Hut Paulista", computedValue * 0.52, distance * 0.55, "Al. Santos, 120", "Al. Lorena, 450")
                )
            } else emptyList(),
            synergySavingsKm = if (isMulti) Math.round((0.8 + Math.random() * 0.8) * 10.0) / 10.0 else 0.0,
            synergyBonusPercent = if (isMulti) (40..70).random() else 0,
            waypointRoute = if (isMulti) {
                listOf(
                    "● Coleta 1: $restName",
                    "● Coleta 2: Pizza Hut Paulista",
                    "🏠 Entrega 1: $dest",
                    "🏢 Entrega 2: Al. Lorena, 450"
                )
            } else emptyList(),
            highDemandZoneTag = demandTag,
            surgeBonusPercent = surgeBonus
        )
    }
}
