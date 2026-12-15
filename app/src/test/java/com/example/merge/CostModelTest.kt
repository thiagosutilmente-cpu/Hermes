package com.example.merge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CostModelTest {
    @Test fun costPerKmSumsComponents() {
        val m = CostModel(fuelPricePerLiter = 7.0, kmPerLiter = 35.0, maintenancePerKm = 0.1, depreciationPerKm = 0.05)
        assertEquals(0.35, m.costPerKm, 1e-9)
    }
    @Test fun costIncludesTimeValue() {
        val m = CostModel(fuelPricePerLiter = 0.0, maintenancePerKm = 0.0, depreciationPerKm = 0.0, timeValuePerHour = 30.0)
        assertEquals(15.0, m.cost(km = 10.0, minutes = 30.0), 1e-9)
    }
    @Test fun zeroKmZeroCostWhenNoTime() = assertEquals(0.0, CostModel.DEFAULT.cost(0.0), 1e-9)
    @Test fun rejectsInvalidInputs() {
        assertThrows(IllegalArgumentException::class.java) { CostModel(kmPerLiter = 0.0) }
        assertThrows(IllegalArgumentException::class.java) { CostModel.DEFAULT.cost(-1.0) }
    }
}
