package com.example

import java.util.Locale
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Perfil do veículo e capacidade de isolamento de carga para mesclagens híbridas (Pacote + Passageiro).
 */
enum class VehicleCargoProfile(
    val id: String,
    val label: String,
    val shortLabel: String,
    val description: String,
    val supportsCoCarry: Boolean,
    val maxParcelVolumeLiters: Int
) {
    MOTO_COM_BAU(
        id = "moto_bau",
        label = "Moto com Baú Fechado",
        shortLabel = "🏍️ Moto c/ Baú",
        description = "Baú isolado comporta pacotes secos sem ocupar a garupa do passageiro.",
        supportsCoCarry = true,
        maxParcelVolumeLiters = 45
    ),
    CARRO_PORTA_MALAS(
        id = "carro_porta_malas",
        label = "Carro (Porta-Malas)",
        shortLabel = "🚗 Porta-Malas",
        description = "Porta-malas isolado protege encomendas sem atrito visual com o passageiro.",
        supportsCoCarry = true,
        maxParcelVolumeLiters = 250
    ),
    MOTO_SEM_BAU(
        id = "moto_sem_bau",
        label = "Moto sem Baú (Só Encadeado)",
        shortLabel = "🛵 Sem Baú",
        description = "Permite apenas entrega antes do embarque ou coleta após desembarque do passageiro.",
        supportsCoCarry = false,
        maxParcelVolumeLiters = 0
    );

    companion object {
        fun fromId(id: String?): VehicleCargoProfile {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MOTO_COM_BAU
        }
    }
}

/**
 * Estratégia operacional estudada para mesclagem entre Entrega de Pacote/Farmácia e Corrida de Passageiro.
 */
enum class HybridChainStrategy(
    val id: String,
    val badgeLabel: String,
    val shortTitle: String
) {
    CO_CARRY_TRUNK_PASSENGER_FIRST(
        id = "co_carry_trunk",
        badgeLabel = "📦➔🏍️ Baú + Passageiro 5⭐",
        shortTitle = "Pega Pacote ➔ Busca Passageiro ➔ Desembarca ➔ Entrega Pacote"
    ),
    PARCEL_DROP_THEN_PASSENGER(
        id = "parcel_drop_first",
        badgeLabel = "📦✓➔🏍️ Entrega Antes + Passageiro",
        shortTitle = "Pega Pacote ➔ Entrega no Caminho ➔ Busca Passageiro"
    ),
    PASSENGER_FIRST_THEN_PARCEL(
        id = "passenger_first_chain",
        badgeLabel = "🏍️✓➔📦 Passageiro + Emenda Pacote",
        shortTitle = "Busca Passageiro ➔ Desembarca ➔ Coleta Pacote Próxima"
    ),
    REJECTED_UNSAFE(
        id = "rejected_unsafe",
        badgeLabel = "⛔ Híbrido Inviável",
        shortTitle = "Risco de cancelamento, atraso SLA ou carga incompatível"
    )
}

/**
 * Resultado completo da análise logística e de mercado para mesclagem híbrida Pacote + Passageiro.
 */
data class HybridChainEvaluation(
    val isApproved: Boolean,
    val strategy: HybridChainStrategy,
    val strategyLabel: String,
    val parcelOffer: ScreenPoolOffer,
    val passengerOffer: ScreenPoolOffer,
    val totalTourKm: Double,
    val routeFromFirstPickupKm: Double,
    val deadheadSavedKm: Double,
    val passengerPrePickupDelayMin: Double,
    val passengerDetourMinutes: Double,
    val parcelTotalWindowMinutes: Double,
    val cancellationRiskPercent: Int,
    val passengerRatingSafetyScore: Int,
    val executionSteps: List<String>,
    val marketJustification: String,
    val scoreMultiplier: Float
)

/**
 * HybridParcelPassengerEngine
 *
 * Motor logístico estudado para o mercado de aplicativos multi-app (99 Entrega / Uber Flash / Lalamove
 * combinados com 99Pop / 99Moto / UberX / Uber Moto).
 *
 * Princípios operacionais de mercado aplicados:
 * 1. Proteção Anti-Cancelamento do Passageiro: atraso extra antes de chegar ao ponto de embarque
 *    não pode exceder 4,8 min (co-transporte no baú) ou 7,2 min (entrega rápida antes).
 * 2. Viagem Direta 5 Estrelas (Zero-Stop Ride): depois que o passageiro embarca, nunca há parada
 *    intermediária de entrega; o próximo ponto é sempre o desembarque do passageiro.
 * 3. Isolamento Higiênico e Térmico: apenas pacotes secos (ENCOMENDA_FRETE) ou sacolas pequenas
 *    de farmácia (FARMACIA) podem ir no baú/porta-malas no modo Inteligente. Comida quente e
 *    mercado volumoso são vetados com passageiro.
 * 4. Eliminação de Km Vazio (Deadhead): aproveita o deslocamento já remunerado no corredor para
 *    emendar coleta/entrega sem rodar vazio.
 */
object HybridParcelPassengerEngine {

    private const val URBAN_CIRCUITY_FACTOR = 1.18
    private const val AVERAGE_URBAN_SPEED_KMH = 28.0
    private const val MAX_PRE_BOARD_DELAY_CO_CARRY_MIN = 4.8
    private const val MAX_PRE_BOARD_DELAY_DROP_FIRST_MIN = 7.2
    private const val MAX_PARCEL_WINDOW_MINUTES = 38.0
    private const val MAX_HANDOFF_GAP_KM = 2.2

    fun isHybridPair(o1: ScreenPoolOffer, o2: ScreenPoolOffer): Boolean {
        return o1.category.isPassengerTransport != o2.category.isPassengerTransport
    }

    fun isEligibleHybridCargo(category: RideDeliveryCategory, policy: CategoryMergingPolicy): Boolean {
        if (category.isPassengerTransport) return false
        return when (policy) {
            CategoryMergingPolicy.SMART_COMPATIBLE ->
                category == RideDeliveryCategory.ENCOMENDA_FRETE || category == RideDeliveryCategory.FARMACIA
            CategoryMergingPolicy.ALL_CROSS_CATEGORY -> true
            CategoryMergingPolicy.SAME_CATEGORY_ONLY -> false
        }
    }

    fun evaluateHybridMerge(
        o1: ScreenPoolOffer,
        o2: ScreenPoolOffer,
        vehicleProfile: VehicleCargoProfile = VehicleCargoProfile.MOTO_COM_BAU,
        policy: CategoryMergingPolicy = CategoryMergingPolicy.SMART_COMPATIBLE,
        costPerKm: Double = 0.20,
        driverLat: Double = -23.561684,
        driverLng: Double = -46.655981
    ): HybridChainEvaluation {
        val passengerOffer = if (o1.category.isPassengerTransport) o1 else o2
        val parcelOffer = if (o1.category.isPassengerTransport) o2 else o1

        if (!isHybridPair(o1, o2)) {
            return buildRejected(
                parcelOffer, passengerOffer,
                "Par não é híbrido (necessita 1 corrida de passageiro e 1 entrega)."
            )
        }

        if (policy == CategoryMergingPolicy.SAME_CATEGORY_ONLY) {
            return buildRejected(
                parcelOffer, passengerOffer,
                "Política Mesma Categoria exige corridas da mesma categoria."
            )
        }

        if (!isEligibleHybridCargo(parcelOffer.category, policy)) {
            return buildRejected(
                parcelOffer, passengerOffer,
                "Modo Inteligente veta ${parcelOffer.category.shortLabel} com passageiro por risco de odor, volume ou temperatura."
            )
        }

        val parcelGrabWaitMin = if (parcelOffer.category == RideDeliveryCategory.ENCOMENDA_FRETE ||
            parcelOffer.category == RideDeliveryCategory.FARMACIA
        ) {
            2.0
        } else {
            5.5
        }

        val parcelRideKm = max(
            parcelOffer.distanceKm,
            haversineKm(parcelOffer.pickupLat, parcelOffer.pickupLng, parcelOffer.dropoffLat, parcelOffer.dropoffLng) * URBAN_CIRCUITY_FACTOR
        )
        val passRideKm = max(
            passengerOffer.distanceKm,
            haversineKm(passengerOffer.pickupLat, passengerOffer.pickupLng, passengerOffer.dropoffLat, passengerOffer.dropoffLng) * URBAN_CIRCUITY_FACTOR
        )

        val distDriverToPParcel = haversineKm(driverLat, driverLng, parcelOffer.pickupLat, parcelOffer.pickupLng) * URBAN_CIRCUITY_FACTOR
        val distDriverToPPass = haversineKm(driverLat, driverLng, passengerOffer.pickupLat, passengerOffer.pickupLng) * URBAN_CIRCUITY_FACTOR
        val directTimeToPassMin = travelMinutes(distDriverToPPass)

        val candidates = mutableListOf<Pair<Double, HybridChainEvaluation>>()

        // =========================================================================
        // ESTRATÉGIA 1: CO-TRANSPORTE NO BAÚ/PORTA-MALAS
        // P_pacote (guarda no baú) -> P_passageiro -> D_passageiro -> D_pacote
        // =========================================================================
        if (vehicleProfile.supportsCoCarry && !parcelOffer.category.isThermalSensitive && parcelOffer.category != RideDeliveryCategory.MERCADO) {
            val legPParcelToPPass = haversineKm(parcelOffer.pickupLat, parcelOffer.pickupLng, passengerOffer.pickupLat, passengerOffer.pickupLng) * URBAN_CIRCUITY_FACTOR
            val legDPassToDParcel = haversineKm(passengerOffer.dropoffLat, passengerOffer.dropoffLng, parcelOffer.dropoffLat, parcelOffer.dropoffLng) * URBAN_CIRCUITY_FACTOR

            val arrivalAtPassMin = travelMinutes(distDriverToPParcel + legPParcelToPPass) + parcelGrabWaitMin
            val preBoardDelayMin = max(0.0, arrivalAtPassMin - directTimeToPassMin)
            val parcelWindowMin = travelMinutes(legPParcelToPPass + passRideKm + legDPassToDParcel) + parcelGrabWaitMin
            val fromFirstPickupKm = legPParcelToPPass + passRideKm + legDPassToDParcel
            val totalTourKm = distDriverToPParcel + fromFirstPickupKm
            val deadheadSaved = max(0.0, (parcelRideKm + passRideKm) - fromFirstPickupKm)

            val maxPreDelay = if (policy == CategoryMergingPolicy.ALL_CROSS_CATEGORY) 6.5 else MAX_PRE_BOARD_DELAY_CO_CARRY_MIN

            if (legPParcelToPPass <= 1.45 &&
                legDPassToDParcel <= MAX_HANDOFF_GAP_KM &&
                preBoardDelayMin <= maxPreDelay &&
                parcelWindowMin <= MAX_PARCEL_WINDOW_MINUTES
            ) {
                val totalRevenue = parcelOffer.value + passengerOffer.value
                val totalMin = travelMinutes(totalTourKm) + parcelGrabWaitMin + 1.0
                val netProfit = max(0.0, totalRevenue - (totalTourKm * costPerKm))
                val netPerHour = (netProfit / max(1.0, totalMin)) * 60.0
                val cancelRisk = ((preBoardDelayMin / maxPreDelay) * 24.0).roundToInt().coerceIn(3, 28)
                val ratingSafety = (100 - (preBoardDelayMin * 3.0).roundToInt()).coerceIn(84, 99)

                val steps = listOf(
                    "1. 📦 Coletar [${parcelOffer.category.shortLabel}] em ${parcelOffer.restaurantName} (${parcelOffer.appName}) • Guardar no ${vehicleProfile.shortLabel} (~${parcelGrabWaitMin.roundToInt()}m)",
                    "2. 🏍️ Buscar passageiro (${passengerOffer.appName}) a +${(legPParcelToPPass * 1000).roundToInt()}m • Atraso pré-embarque: +${String.format(Locale.US, "%.1f", preBoardDelayMin)}m",
                    "3. 🏁 Viagem DIRETA 5⭐ até ${passengerOffer.dropoffAddress} (0 paradas intermediárias)",
                    "4. 📬 Finalizar pacote em ${parcelOffer.dropoffAddress} (+${(legDPassToDParcel * 1000).roundToInt()}m após desembarque)"
                )

                val eval = HybridChainEvaluation(
                    isApproved = true,
                    strategy = HybridChainStrategy.CO_CARRY_TRUNK_PASSENGER_FIRST,
                    strategyLabel = HybridChainStrategy.CO_CARRY_TRUNK_PASSENGER_FIRST.badgeLabel,
                    parcelOffer = parcelOffer,
                    passengerOffer = passengerOffer,
                    totalTourKm = round1(totalTourKm),
                    routeFromFirstPickupKm = round1(fromFirstPickupKm),
                    deadheadSavedKm = round1(deadheadSaved),
                    passengerPrePickupDelayMin = round1(preBoardDelayMin),
                    passengerDetourMinutes = 0.0,
                    parcelTotalWindowMinutes = round1(parcelWindowMin),
                    cancellationRiskPercent = cancelRisk,
                    passengerRatingSafetyScore = ratingSafety,
                    executionSteps = steps,
                    marketJustification = "Pacote seco isolado no ${vehicleProfile.shortLabel.lowercase(Locale.ROOT)} antes do embarque (+${String.format(Locale.US, "%.1f", preBoardDelayMin)}m); passageiro viaja direto sem paradas e elimina ${round1(deadheadSaved)} km de deslocamento.",
                    scoreMultiplier = 1.15f
                )
                // Bônus leve por alta sinergia de encaixe simultâneo sem atrito
                candidates.add((netPerHour * 1.08 + deadheadSaved * 4.0) to eval)
            }
        }

        // =========================================================================
        // ESTRATÉGIA 2: ENTREGA PACOTE NO CAMINHO -> BUSCA PASSAGEIRO (ZERO CONFLITO)
        // P_pacote -> D_pacote -> P_passageiro -> D_passageiro
        // =========================================================================
        run {
            val legDParcelToPPass = haversineKm(parcelOffer.dropoffLat, parcelOffer.dropoffLng, passengerOffer.pickupLat, passengerOffer.pickupLng) * URBAN_CIRCUITY_FACTOR
            val arrivalAtPassMin = travelMinutes(distDriverToPParcel + parcelRideKm + legDParcelToPPass) + parcelGrabWaitMin + 1.0
            val preBoardDelayMin = max(0.0, arrivalAtPassMin - directTimeToPassMin)
            val fromFirstPickupKm = parcelRideKm + legDParcelToPPass + passRideKm
            val totalTourKm = distDriverToPParcel + fromFirstPickupKm
            val deadheadSaved = max(0.0, (parcelRideKm + passRideKm + 1.4) - fromFirstPickupKm)
            val parcelWindowMin = travelMinutes(parcelRideKm) + parcelGrabWaitMin

            val maxDropBeforeDelay = if (policy == CategoryMergingPolicy.ALL_CROSS_CATEGORY) 9.5 else MAX_PRE_BOARD_DELAY_DROP_FIRST_MIN

            if (legDParcelToPPass <= 1.25 && preBoardDelayMin <= maxDropBeforeDelay) {
                val totalRevenue = parcelOffer.value + passengerOffer.value
                val totalMin = travelMinutes(totalTourKm) + parcelGrabWaitMin + 1.0
                val netProfit = max(0.0, totalRevenue - (totalTourKm * costPerKm))
                val netPerHour = (netProfit / max(1.0, totalMin)) * 60.0
                val cancelRisk = ((preBoardDelayMin / maxDropBeforeDelay) * 26.0).roundToInt().coerceIn(4, 30)
                val ratingSafety = (100 - (preBoardDelayMin * 2.2).roundToInt()).coerceIn(85, 100)

                val steps = listOf(
                    "1. 📦 Coletar pacote em ${parcelOffer.restaurantName} (${parcelOffer.appName}) • Balcão rápido ~${parcelGrabWaitMin.roundToInt()}m",
                    "2. 📬 Entregar pacote em ${parcelOffer.dropoffAddress} antes do embarque (baú/mão livre)",
                    "3. 🏍️ Buscar passageiro (${passengerOffer.appName}) a apenas +${(legDParcelToPPass * 1000).roundToInt()}m da entrega",
                    "4. 🏁 Completar corrida até ${passengerOffer.dropoffAddress} com veículo 100% livre"
                )

                val eval = HybridChainEvaluation(
                    isApproved = true,
                    strategy = HybridChainStrategy.PARCEL_DROP_THEN_PASSENGER,
                    strategyLabel = HybridChainStrategy.PARCEL_DROP_THEN_PASSENGER.badgeLabel,
                    parcelOffer = parcelOffer,
                    passengerOffer = passengerOffer,
                    totalTourKm = round1(totalTourKm),
                    routeFromFirstPickupKm = round1(fromFirstPickupKm),
                    deadheadSavedKm = round1(deadheadSaved),
                    passengerPrePickupDelayMin = round1(preBoardDelayMin),
                    passengerDetourMinutes = 0.0,
                    parcelTotalWindowMinutes = round1(parcelWindowMin),
                    cancellationRiskPercent = cancelRisk,
                    passengerRatingSafetyScore = ratingSafety,
                    executionSteps = steps,
                    marketJustification = "Entrega expressa finalizada a ${(legDParcelToPPass * 1000).roundToInt()}m do embarque do passageiro: zero carga durante a viagem e proteção total da nota.",
                    scoreMultiplier = 1.12f
                )
                candidates.add(netPerHour to eval)
            }
        }

        // =========================================================================
        // ESTRATÉGIA 3: PASSAGEIRO PRIMEIRO -> EMENDA PACOTE AO DESEMBARCAR
        // P_passageiro -> D_passageiro -> P_pacote -> D_pacote
        // =========================================================================
        run {
            val legDPassToPParcel = haversineKm(passengerOffer.dropoffLat, passengerOffer.dropoffLng, parcelOffer.pickupLat, parcelOffer.pickupLng) * URBAN_CIRCUITY_FACTOR
            val arrivalAtParcelMin = travelMinutes(distDriverToPPass + passRideKm + legDPassToPParcel)
            val fromFirstPickupKm = passRideKm + legDPassToPParcel + parcelRideKm
            val totalTourKm = distDriverToPPass + fromFirstPickupKm
            val deadheadSaved = max(0.0, (parcelRideKm + passRideKm + 1.4) - fromFirstPickupKm)
            val parcelWindowMin = travelMinutes(passRideKm + legDPassToPParcel + parcelRideKm) + parcelGrabWaitMin

            if (legDPassToPParcel <= 1.35 && arrivalAtParcelMin <= 18.0 && parcelWindowMin <= MAX_PARCEL_WINDOW_MINUTES) {
                val totalRevenue = parcelOffer.value + passengerOffer.value
                val totalMin = travelMinutes(totalTourKm) + parcelGrabWaitMin
                val netProfit = max(0.0, totalRevenue - (totalTourKm * costPerKm))
                val netPerHour = (netProfit / max(1.0, totalMin)) * 60.0

                val steps = listOf(
                    "1. 🏍️ Embarcar passageiro (${passengerOffer.appName}) imediatamente (0m atraso)",
                    "2. 🏁 Desembarcar passageiro em ${passengerOffer.dropoffAddress} (nota 5⭐)",
                    "3. 📦 Emendar coleta de pacote a +${(legDPassToPParcel * 1000).roundToInt()}m em ${parcelOffer.restaurantName} (${parcelOffer.appName})",
                    "4. 📬 Entregar pacote em ${parcelOffer.dropoffAddress} sem retorno vazio"
                )

                val eval = HybridChainEvaluation(
                    isApproved = true,
                    strategy = HybridChainStrategy.PASSENGER_FIRST_THEN_PARCEL,
                    strategyLabel = HybridChainStrategy.PASSENGER_FIRST_THEN_PARCEL.badgeLabel,
                    parcelOffer = parcelOffer,
                    passengerOffer = passengerOffer,
                    totalTourKm = round1(totalTourKm),
                    routeFromFirstPickupKm = round1(fromFirstPickupKm),
                    deadheadSavedKm = round1(deadheadSaved),
                    passengerPrePickupDelayMin = 0.0,
                    passengerDetourMinutes = 0.0,
                    parcelTotalWindowMinutes = round1(parcelWindowMin),
                    cancellationRiskPercent = 2,
                    passengerRatingSafetyScore = 100,
                    executionSteps = steps,
                    marketJustification = "Passageiro viaja primeiro com atraso zero; ao desembarcar, o pacote a ${(legDPassToPParcel * 1000).roundToInt()}m elimina km vazio.",
                    scoreMultiplier = 1.10f
                )
                candidates.add(netPerHour to eval)
            }
        }

        return candidates.maxByOrNull { it.first }?.second ?: buildRejected(
            parcelOffer,
            passengerOffer,
            "Coletas/entregas distantes demais para encadeamento seguro: risco de cancelamento do passageiro (> ${MAX_PRE_BOARD_DELAY_CO_CARRY_MIN} min) ou perda de SLA."
        )
    }

    private fun buildRejected(
        parcelOffer: ScreenPoolOffer,
        passengerOffer: ScreenPoolOffer,
        reason: String
    ): HybridChainEvaluation {
        return HybridChainEvaluation(
            isApproved = false,
            strategy = HybridChainStrategy.REJECTED_UNSAFE,
            strategyLabel = HybridChainStrategy.REJECTED_UNSAFE.badgeLabel,
            parcelOffer = parcelOffer,
            passengerOffer = passengerOffer,
            totalTourKm = parcelOffer.distanceKm + passengerOffer.distanceKm,
            routeFromFirstPickupKm = parcelOffer.distanceKm + passengerOffer.distanceKm,
            deadheadSavedKm = 0.0,
            passengerPrePickupDelayMin = 99.0,
            passengerDetourMinutes = 0.0,
            parcelTotalWindowMinutes = 99.0,
            cancellationRiskPercent = 90,
            passengerRatingSafetyScore = 20,
            executionSteps = emptyList(),
            marketJustification = reason,
            scoreMultiplier = 0f
        )
    }

    private fun travelMinutes(distanceKm: Double): Double {
        return (distanceKm / AVERAGE_URBAN_SPEED_KMH) * 60.0
    }

    private fun round1(value: Double): Double = (value * 10.0).roundToInt() / 10.0

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }
}
