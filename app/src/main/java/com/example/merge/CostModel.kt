package com.example.merge

/**
 * Modelo de custo ÚNICO da Mesclagem Viva (Kotlin puro, sem Android).
 *
 * Todo cálculo de "vale a pena" do núcleo de mesclagem deve passar por aqui,
 * em vez de constantes de custo espalhadas pelos engines.
 *
 * Os valores padrão são PREMISSAS (não medidas): o entregador deve poder ajustá-las.
 */
data class CostModel(
    val fuelPricePerLiter: Double = 6.0,   // R$/L (premissa)
    val kmPerLiter: Double = 35.0,         // km/L moto (premissa)
    val maintenancePerKm: Double = 0.10,   // óleo, pneu, corrente (premissa)
    val depreciationPerKm: Double = 0.05,  // desgaste do veículo (premissa)
    val timeValuePerHour: Double = 0.0     // custo de oportunidade; 0 = ignorar tempo
) {
    init {
        require(fuelPricePerLiter >= 0.0) { "fuelPricePerLiter < 0" }
        require(kmPerLiter > 0.0) { "kmPerLiter deve ser > 0" }
        require(maintenancePerKm >= 0.0) { "maintenancePerKm < 0" }
        require(depreciationPerKm >= 0.0) { "depreciationPerKm < 0" }
        require(timeValuePerHour >= 0.0) { "timeValuePerHour < 0" }
    }

    /** Custo por km rodado (combustível + manutenção + depreciação). */
    val costPerKm: Double
        get() = fuelPricePerLiter / kmPerLiter + maintenancePerKm + depreciationPerKm

    /** Custo total de rodar [km] quilômetros durante [minutes] minutos. */
    fun cost(km: Double, minutes: Double = 0.0): Double {
        require(km >= 0.0 && minutes >= 0.0) { "km/minutes não podem ser negativos" }
        return km * costPerKm + (minutes / 60.0) * timeValuePerHour
    }

    companion object {
        val DEFAULT = CostModel()
    }
}
