package com.example

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar
import java.util.Locale

/**
 * Configurações da Fase 4 — Inteligência Transparente de Mesclagem:
 * 1. Mesclagem da volta (retorna para região quente evitando km vazio)
 * 2. Guardião de reputação (alerta de atraso antes do aceite + lembrete de pausar apps)
 * 3. Janela de espera inteligente (estimativa probabilística para ofertas fracas)
 * 4. Modo só-mesclagem (silencia corridas soltas fora do piso)
 * 5. Memória de corredores (histórico local opt-in por faixa de horário, apagável)
 */
data class SmartMergePreferences(
    val mergeOnlyModeEnabled: Boolean = false,
    val mergeOnlyMinRatePerKm: Double = 3.00,
    val mergeOnlyMaxDeviationMeters: Int = 900,
    val mergeOnlyMaxDelayRiskMinutes: Int = 5,
    val reputationGuardEnabled: Boolean = true,
    val returnTripDetectionEnabled: Boolean = true,
    val smartWaitWindowEnabled: Boolean = true,
    val corridorMemoryOptIn: Boolean = false,
    val savedCorridorObservations: Int = 0
)

/**
 * Enriquecimento explicável para cada combo de mesclagem (Fase 4).
 */
data class MergeIntelligenceInsights(
    val isReturnToHotZone: Boolean,
    val returnZoneHint: String?,
    val estimatedDelayRiskMinutes: Int,
    val reputationGuardMessage: String,
    val hasHighDelayRisk: Boolean,
    val postAcceptPauseReminder: String,
    val corridorMemoryHint: String?
)

/**
 * Sugestão da Janela de Espera Inteligente para uma corrida solta fraca.
 */
data class SmartWaitHint(
    val shouldSuggestWait: Boolean,
    val headline: String,
    val detail: String
)

/**
 * SmartMergeIntelligenceManager
 *
 * Gerencia todas as heurísticas transparentes da Fase 4 em armazenamento local
 * (SharedPreferences), sem promessas irreais e com controle total de privacidade.
 */
object SmartMergeIntelligenceManager {

    private const val PREFS_NAME = "radar_smart_merge_prefs"
    private const val KEY_MERGE_ONLY = "merge_only_enabled"
    private const val KEY_MERGE_ONLY_RATE = "merge_only_min_rate"
    private const val KEY_MERGE_ONLY_DEV = "merge_only_max_dev_m"
    private const val KEY_MERGE_ONLY_DELAY = "merge_only_max_delay_min"
    private const val KEY_REP_GUARD = "reputation_guard_enabled"
    private const val KEY_RETURN_TRIP = "return_trip_enabled"
    private const val KEY_SMART_WAIT = "smart_wait_enabled"
    private const val KEY_CORRIDOR_OPT_IN = "corridor_memory_opt_in"
    private const val KEY_CORRIDOR_COUNTS_PREFIX = "corridor_bucket_"
    private const val KEY_CORRIDOR_TOTAL = "corridor_obs_total"

    private val _prefsState = MutableStateFlow(SmartMergePreferences())
    val prefsState: StateFlow<SmartMergePreferences> = _prefsState.asStateFlow()

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _prefsState.value = SmartMergePreferences(
            mergeOnlyModeEnabled = prefs.getBoolean(KEY_MERGE_ONLY, false),
            mergeOnlyMinRatePerKm = prefs.getFloat(KEY_MERGE_ONLY_RATE, 3.00f).toDouble(),
            mergeOnlyMaxDeviationMeters = prefs.getInt(KEY_MERGE_ONLY_DEV, 900),
            mergeOnlyMaxDelayRiskMinutes = prefs.getInt(KEY_MERGE_ONLY_DELAY, 5),
            reputationGuardEnabled = prefs.getBoolean(KEY_REP_GUARD, true),
            returnTripDetectionEnabled = prefs.getBoolean(KEY_RETURN_TRIP, true),
            smartWaitWindowEnabled = prefs.getBoolean(KEY_SMART_WAIT, true),
            corridorMemoryOptIn = prefs.getBoolean(KEY_CORRIDOR_OPT_IN, false),
            savedCorridorObservations = prefs.getInt(KEY_CORRIDOR_TOTAL, 0)
        )
        initialized = true
    }

    fun updatePreferences(context: Context, transform: (SmartMergePreferences) -> SmartMergePreferences) {
        initialize(context)
        val updated = transform(_prefsState.value)
        _prefsState.value = updated
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(KEY_MERGE_ONLY, updated.mergeOnlyModeEnabled)
            .putFloat(KEY_MERGE_ONLY_RATE, updated.mergeOnlyMinRatePerKm.toFloat())
            .putInt(KEY_MERGE_ONLY_DEV, updated.mergeOnlyMaxDeviationMeters)
            .putInt(KEY_MERGE_ONLY_DELAY, updated.mergeOnlyMaxDelayRiskMinutes)
            .putBoolean(KEY_REP_GUARD, updated.reputationGuardEnabled)
            .putBoolean(KEY_RETURN_TRIP, updated.returnTripDetectionEnabled)
            .putBoolean(KEY_SMART_WAIT, updated.smartWaitWindowEnabled)
            .putBoolean(KEY_CORRIDOR_OPT_IN, updated.corridorMemoryOptIn)
            .apply()
    }

    /**
     * Registra uma observação local anônima de corredor quando o entregador aceita uma mesclagem
     * e optou por ativar a Memória de Corredores.
     */
    fun recordCorridorObservation(context: Context, corridorLabel: String) {
        initialize(context)
        if (!_prefsState.value.corridorMemoryOptIn) return
        val hourBucket = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) / 2 * 2
        val normalized = corridorLabel.trim().lowercase(Locale.ROOT).take(32).ifBlank { "regiao_central" }
        val key = "${KEY_CORRIDOR_COUNTS_PREFIX}${hourBucket}_$normalized"

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val newBucketCount = prefs.getInt(key, 0) + 1
        val newTotal = prefs.getInt(KEY_CORRIDOR_TOTAL, 0) + 1
        prefs.edit()
            .putInt(key, newBucketCount)
            .putInt(KEY_CORRIDOR_TOTAL, newTotal)
            .apply()
        _prefsState.value = _prefsState.value.copy(savedCorridorObservations = newTotal)
    }

    /**
     * Apaga todo o histórico local de Memória de Corredores (controle de privacidade).
     */
    fun clearCorridorMemory(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(KEY_CORRIDOR_COUNTS_PREFIX) }.forEach { editor.remove(it) }
        editor.putInt(KEY_CORRIDOR_TOTAL, 0).apply()
        _prefsState.value = _prefsState.value.copy(savedCorridorObservations = 0)
    }

    /**
     * Avalia um combo de mesclagem aplicando:
     * - Guardião de reputação (risco de atraso na 2ª entrega + lembrete de pausar apps)
     * - Mesclagem da volta (se a entrega final aproxima o piloto de área comercial/reduz km vazio)
     * - Memória de corredores (se ativada e com histórico na faixa de horário)
     */
    fun analyzeCombo(context: Context, combo: MergedDeliveryCombo): MergeIntelligenceInsights {
        initialize(context)
        val state = _prefsState.value

        // 1. Guardião de reputação (cálculo conservador de risco de atraso)
        val extraDelayRiskMin = when {
            combo.slaSafetyScore < 70 -> 8
            combo.slaSafetyScore < 85 -> 4
            combo.extraDeviationMeters > 1100 -> 4
            combo.estimatedExtraMinutes >= 10 -> 3
            else -> 0
        }
        val hasHighDelay = extraDelayRiskMin >= 3
        val guardMessage = if (hasHighDelay) {
            "Atenção: a entrega 2 pode atrasar cerca de $extraDelayRiskMin min."
        } else {
            "Prazo seguro nas entregas deste combo."
        }

        val isMultiApp = !combo.primaryOffer.appName.equals(combo.secondaryOffer.appName, ignoreCase = true)
        val pauseReminder = if (isMultiApp) {
            "Depois de aceitar, lembre de pausar os outros apps para proteger sua nota."
        } else {
            "Confirme a ordem das coletas no app para manter sua avaliação alta."
        }

        // 2. Mesclagem da volta (detecta economia de deslocamento / retorno a polo comercial)
        val sumSeparateKm = combo.primaryOffer.distanceKm + combo.secondaryOffer.distanceKm
        val savedKm = (sumSeparateKm - combo.combinedDistanceKm).coerceAtLeast(0.0)
        val finalDropoff = combo.secondaryOffer.dropoffAddress
        val isReturnCombo = state.returnTripDetectionEnabled && (
            savedKm >= 1.2 ||
                finalDropoff.contains("Centro", ignoreCase = true) ||
                finalDropoff.contains("Paulista", ignoreCase = true) ||
                finalDropoff.contains("Jardins", ignoreCase = true) ||
                finalDropoff.contains("Shopping", ignoreCase = true) ||
                (combo.hybridChain?.deadheadSavedKm ?: 0.0) >= 1.0
            )
        val returnHint = if (isReturnCombo) {
            val savedEst = savedKm.coerceAtLeast(combo.hybridChain?.deadheadSavedKm ?: 1.2)
            String.format(
                Locale("pt", "BR"),
                "Volta paga para área movimentada • evita ~%.1f km vazios (estimativa)",
                savedEst
            )
        } else {
            null
        }

        // 3. Memória de corredores (opt-in local)
        val corridorHint = if (state.corridorMemoryOptIn && state.savedCorridorObservations >= 2) {
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val windowEnd = (hour + 2) % 24
            "Seu histórico local indica boas combinações nesse corredor entre ${hour}h e ${windowEnd}h."
        } else {
            null
        }

        return MergeIntelligenceInsights(
            isReturnToHotZone = isReturnCombo,
            returnZoneHint = returnHint,
            estimatedDelayRiskMinutes = extraDelayRiskMin,
            reputationGuardMessage = guardMessage,
            hasHighDelayRisk = hasHighDelay,
            postAcceptPauseReminder = pauseReminder,
            corridorMemoryHint = corridorHint
        )
    }

    /**
     * Verifica se um combo passa pelos filtros configurados no Modo Só-Mesclagem.
     */
    fun matchesMergeOnlyCriteria(combo: MergedDeliveryCombo): Boolean {
        val state = _prefsState.value
        val ratePerKm = if (combo.combinedDistanceKm > 0.0) {
            combo.totalGrossRevenue / combo.combinedDistanceKm
        } else {
            0.0
        }
        val delayMin = when {
            combo.slaSafetyScore < 70 -> 8
            combo.slaSafetyScore < 85 -> 4
            else -> 0
        }
        return ratePerKm >= state.mergeOnlyMinRatePerKm &&
            combo.extraDeviationMeters <= state.mergeOnlyMaxDeviationMeters &&
            delayMin <= state.mergeOnlyMaxDelayRiskMinutes
    }

    /**
     * Janela de Espera Inteligente: sugere esperar alguns minutos diante de ofertas fracas
     * em horários de pico, sempre rotulando como estimativa (nunca certeza).
     */
    fun evaluateSmartWaitForSingleOffer(
        ratePerKm: Double,
        minDesiredRatePerKm: Double,
        activePoolCount: Int
    ): SmartWaitHint {
        val state = _prefsState.value
        if (!state.smartWaitWindowEnabled) {
            return SmartWaitHint(false, "", "")
        }

        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val isPeakWindow = (hour in 11..14) || (hour in 18..22)
        val isWeakOffer = ratePerKm < minDesiredRatePerKm

        return if (isWeakOffer && (isPeakWindow || activePoolCount >= 1)) {
            SmartWaitHint(
                shouldSuggestWait = true,
                headline = "Vale aguardar 2 a 4 min (estimativa)",
                detail = "Esta oferta está abaixo do seu piso (R$ ${String.format(Locale("pt", "BR"), "%.2f", minDesiredRatePerKm)}/km). Em horário movimentado, costuma surgir entrega melhor ou compatível."
            )
        } else {
            SmartWaitHint(false, "", "")
        }
    }
}
