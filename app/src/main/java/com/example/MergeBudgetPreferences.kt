package com.example

import android.content.Context
import android.content.SharedPreferences

/**
 * Orçamento de mesclagem do assinante (27/12/2026): desvio extra máximo por
 * mesclagem e custo por km. Fonte ÚNICA do teto: pool, Juiz Exato (via
 * gateway) e diário leem daqui.
 *
 * Leitura nunca bloqueia (cache em memória); escrita é imediata (cache +
 * SharedPreferences própria).
 */
object MergeBudgetPreferences {

    const val PREFS_NAME = "radar_merge_budget_prefs"
    const val KEY_MAX_DETOUR_KM = "max_detour_km"
    const val KEY_COST_PER_KM_BRL = "cost_per_km_brl"

    const val DEFAULT_MAX_DETOUR_KM = 2.0
    const val DEFAULT_COST_PER_KM_BRL = 0.41
    const val MIN_COST_PER_KM_BRL = 0.20
    const val MAX_COST_PER_KM_BRL = 0.80
    const val MIN_DETOUR_KM = 0.5
    const val MAX_DETOUR_KM = 10.0

    @Volatile private var cachedMaxDetourKm: Double = DEFAULT_MAX_DETOUR_KM
    @Volatile private var cachedCostPerKmBrl: Double = DEFAULT_COST_PER_KM_BRL
    @Volatile private var store: SharedPreferences? = null

    /** Teto vigente de desvio extra, em km. */
    val maxDetourKm: Double get() = cachedMaxDetourKm

    /** Teto vigente em metros (unidade do pool). */
    val maxDetourMeters: Int get() = Math.round(cachedMaxDetourKm * 1000.0).toInt()

    /** Custo por km vigente, em R$. */
    val costPerKmBrl: Double get() = cachedCostPerKmBrl

    /** Padrão da casa: chamado no MainActivity. Idempotente por contexto/store. */
    fun initialize(context: Context) {
        attach(context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }

    /** Liga um armazenamento e relê os valores (nada salvo = defaults 2,0 / 0,41). */
    fun attach(prefs: SharedPreferences) {
        store = prefs
        cachedMaxDetourKm = sanitizeDetour(
            prefs.getFloat(KEY_MAX_DETOUR_KM, DEFAULT_MAX_DETOUR_KM.toFloat()).toDouble()
        )
        cachedCostPerKmBrl = sanitizeCost(
            prefs.getFloat(KEY_COST_PER_KM_BRL, DEFAULT_COST_PER_KM_BRL.toFloat()).toDouble()
        )
    }

    fun setMaxDetourKm(km: Double) {
        val v = sanitizeDetour(km)
        cachedMaxDetourKm = v
        store?.edit()?.putFloat(KEY_MAX_DETOUR_KM, v.toFloat())?.apply()
    }

    fun setCostPerKmBrl(brl: Double) {
        val v = sanitizeCost(brl)
        cachedCostPerKmBrl = v
        store?.edit()?.putFloat(KEY_COST_PER_KM_BRL, v.toFloat())?.apply()
    }

    /** Volta aos defaults em memória (testes); não apaga o armazenamento. */
    fun resetForTest() {
        store = null
        cachedMaxDetourKm = DEFAULT_MAX_DETOUR_KM
        cachedCostPerKmBrl = DEFAULT_COST_PER_KM_BRL
    }

    private fun sanitizeDetour(v: Double): Double =
        if (v.isFinite()) (Math.round(v * 100.0) / 100.0).coerceIn(MIN_DETOUR_KM, MAX_DETOUR_KM)
        else DEFAULT_MAX_DETOUR_KM

    private fun sanitizeCost(v: Double): Double =
        if (v.isFinite()) (Math.round(v * 100.0) / 100.0).coerceIn(MIN_COST_PER_KM_BRL, MAX_COST_PER_KM_BRL)
        else DEFAULT_COST_PER_KM_BRL
}

/**
 * Admissão de combos do pool pelo orçamento do assinante (27/12/2026): o
 * desvio extra cabe no teto (metros) E o menor valor do par — o ganho
 * marginal da mesclagem vs a melhor oferta sozinha — paga pelo menos
 * custo/km x desvio extra.
 */
object SubscriberBudgetGate {
    fun admits(
        extraDeviationMeters: Int,
        primaryValueBrl: Double,
        secondaryValueBrl: Double,
        maxDetourMeters: Int,
        costPerKmBrl: Double
    ): Boolean {
        if (extraDeviationMeters > maxDetourMeters) return false
        val marginal = minOf(primaryValueBrl, secondaryValueBrl)
        return marginal >= costPerKmBrl * (extraDeviationMeters / 1000.0) - 1e-9
    }
}
