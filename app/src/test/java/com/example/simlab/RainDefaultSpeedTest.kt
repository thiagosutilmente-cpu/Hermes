package com.example.simlab

import com.example.merge.GeoPoint
import com.example.merge.exact.DEFAULT_RAIN_NO_SIGNAL
import com.example.merge.exact.EstimateLegProvider
import com.example.merge.exact.ExactJudgeParams
import com.example.merge.exact.ExactRequest
import com.example.merge.exact.effectiveFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** INV-09: regime default (sem sinal de clima) = chuva; estimativa geometrica a 14 km/h. */
class RainDefaultSpeedTest {
    private val a = GeoPoint(-25.4284, -49.2733)
    private val b = GeoPoint(-25.4400, -49.2900)
    private val params = ExactJudgeParams()

    private fun speedOf(p: EstimateLegProvider): Double {
        val l = p.leg(a, b)
        return l.km / l.minutes * 60.0
    }

    @Test
    fun semSinalOCampoRainNasceTrue() {
        val req = ExactRequest(a, emptyList(), emptyList())
        assertTrue(DEFAULT_RAIN_NO_SIGNAL)
        assertTrue("sem sinal = pessimista de chuva", req.rain)
    }

    @Test
    fun estimativaNoRegimeDefaultUsa14Kmh() {
        val req = ExactRequest(a, emptyList(), emptyList())
        assertEquals(14.0, speedOf(EstimateLegProvider(params.effectiveFor(req.rain))), 1e-9)
    }

    @Test
    fun secoExplicitoUsa22Kmh() {
        assertEquals(22.0, speedOf(EstimateLegProvider(params.effectiveFor(false))), 1e-9)
    }
}
