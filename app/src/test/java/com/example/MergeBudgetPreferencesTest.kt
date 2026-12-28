package com.example

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** SharedPreferences em memória (persiste entre attach/attach, como o arquivo real). */
class FakePrefs : SharedPreferences {
    val map = HashMap<String, Any?>()
    override fun getAll(): MutableMap<String, *> = map
    override fun getString(k: String?, d: String?) = (map[k] as String?) ?: d
    override fun getStringSet(k: String?, d: MutableSet<String>?) = d
    override fun getInt(k: String?, d: Int) = (map[k] as Int?) ?: d
    override fun getLong(k: String?, d: Long) = (map[k] as Long?) ?: d
    override fun getFloat(k: String?, d: Float) = (map[k] as Float?) ?: d
    override fun getBoolean(k: String?, d: Boolean) = (map[k] as Boolean?) ?: d
    override fun contains(k: String?) = map.containsKey(k)
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        val pending = HashMap<String, Any?>()
        override fun putString(k: String?, v: String?) = apply { pending[k!!] = v }
        override fun putStringSet(k: String?, v: MutableSet<String>?) = apply { pending[k!!] = v }
        override fun putInt(k: String?, v: Int) = apply { pending[k!!] = v }
        override fun putLong(k: String?, v: Long) = apply { pending[k!!] = v }
        override fun putFloat(k: String?, v: Float) = apply { pending[k!!] = v }
        override fun putBoolean(k: String?, v: Boolean) = apply { pending[k!!] = v }
        override fun remove(k: String?) = apply { pending.remove(k) }
        override fun clear() = apply { map.clear() }
        override fun commit(): Boolean { map.putAll(pending); return true }
        override fun apply() { map.putAll(pending) }
    }
}

class MergeBudgetPreferencesTest {

    @After fun tearDown() = MergeBudgetPreferences.resetForTest()

    @Test
    fun nothingSavedYieldsDefaults() {
        MergeBudgetPreferences.attach(FakePrefs())
        assertEquals(2.0, MergeBudgetPreferences.maxDetourKm, 1e-9)
        assertEquals(0.41, MergeBudgetPreferences.costPerKmBrl, 1e-9)
        assertEquals(2000, MergeBudgetPreferences.maxDetourMeters)
    }

    @Test
    fun saveThenReadBackAfterReattach() {
        val store = FakePrefs()
        MergeBudgetPreferences.attach(store)
        MergeBudgetPreferences.setMaxDetourKm(3.0)
        MergeBudgetPreferences.setCostPerKmBrl(0.55)
        // leitura imediata (cache) e persistido na SharedPreferences
        assertEquals(3.0, MergeBudgetPreferences.maxDetourKm, 1e-9)
        assertEquals(0.55, MergeBudgetPreferences.costPerKmBrl, 1e-6)
        assertTrue(store.contains(MergeBudgetPreferences.KEY_MAX_DETOUR_KM))
        assertTrue(store.contains(MergeBudgetPreferences.KEY_COST_PER_KM_BRL))
        // "reinício do app": zera memória e relê do mesmo armazenamento
        MergeBudgetPreferences.resetForTest()
        assertEquals(2.0, MergeBudgetPreferences.maxDetourKm, 1e-9)
        MergeBudgetPreferences.attach(store)
        assertEquals(3.0, MergeBudgetPreferences.maxDetourKm, 1e-9)
        assertEquals(0.55, MergeBudgetPreferences.costPerKmBrl, 1e-6)
    }

    @Test
    fun costIsClampedToSliderRange() {
        MergeBudgetPreferences.attach(FakePrefs())
        MergeBudgetPreferences.setCostPerKmBrl(5.0)
        assertEquals(0.80, MergeBudgetPreferences.costPerKmBrl, 1e-6)
        MergeBudgetPreferences.setCostPerKmBrl(0.01)
        assertEquals(0.20, MergeBudgetPreferences.costPerKmBrl, 1e-6)
    }

    @Test
    fun gatewayBuildsParamsFromSubscriberPreferences() {
        MergeBudgetPreferences.attach(FakePrefs())
        MergeBudgetPreferences.setMaxDetourKm(5.0)
        MergeBudgetPreferences.setCostPerKmBrl(0.60)
        val p = com.example.merge.routing.ExactJudgeGateway.subscriberParams()
        assertEquals(5.0, p.maxDetourKm!!, 1e-9)
        assertEquals(0.60, p.costPerKmBrl, 1e-6)
    }

    @Test
    fun diaryDetailUsesTheCurrentSubscriberCap() {
        MergeBudgetPreferences.attach(FakePrefs())
        MergeBudgetPreferences.setMaxDetourKm(3.0)
        assertTrue(JudgePropensity.detail(85).contains("dev_max_m:3000"))
        MergeBudgetPreferences.setMaxDetourKm(2.0)
        assertTrue(JudgePropensity.detail(85).contains("dev_max_m:2000"))
    }

    // ---- pool: teto corta e PISO CORTA (sintético, exigência do Claude) ----

    @Test
    fun poolCapCutsDeviationAboveCeiling() {
        assertTrue(SubscriberBudgetGate.admits(1900, 20.0, 20.0, 2000, 0.41))
        assertFalse(SubscriberBudgetGate.admits(2100, 20.0, 20.0, 2000, 0.41))
        assertTrue(SubscriberBudgetGate.admits(2100, 20.0, 20.0, 3000, 0.41)) // teto maior libera
    }

    @Test
    fun poolFloorCutsLowValuePairWithLargeDetour() {
        // desvio 1,9 km (cabe no teto de 2 km) x R$ 0,41 = R$ 0,78 de piso;
        // oferta extra de R$ 0,60 NÃO paga o desvio -> o piso CORTA o par.
        assertFalse(SubscriberBudgetGate.admits(1900, 18.0, 0.60, 2000, 0.41))
        // mesmo desvio, oferta que paga o piso -> admitido (controle)
        assertTrue(SubscriberBudgetGate.admits(1900, 18.0, 1.20, 2000, 0.41))
        // custo/km do assinante mais alto sobe o piso: 1,20 deixa de pagar a 0,80/km
        assertFalse(SubscriberBudgetGate.admits(1900, 18.0, 1.20, 2000, 0.80))
    }
}
