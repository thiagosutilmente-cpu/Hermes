package com.example

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

/**
 * Planos de Acesso do Radar Coordinator
 */
enum class SubscriptionTier(
    val title: String,
    val priceFormatted: String,
    val billingCycle: String,
    val isPaid: Boolean,
    val priceValue: Double
) {
    FREE("Plano Free", "R$ 0,00", "Gratuito com limites", false, 0.0),
    PRO_WEEKLY("Plano Semanal (Pix)", "R$ 25,00", "/semana", true, 25.0),
    PRO_MONTHLY("Plano Pro Mensal", "R$ 99,90", "/mês", true, 99.90),
    PRO_ANNUAL("Plano Pro Anual VIP", "R$ 650,00", "/ano (R$ 54,16/mês)", true, 650.0)
}

/**
 * Estado atual da assinatura do condutor
 */
data class SubscriptionState(
    val tier: SubscriptionTier = SubscriptionTier.FREE,
    val isActive: Boolean = false,
    val isTrialActive: Boolean = false,
    val trialDaysRemaining: Int = 0,
    val expiryDateFormatted: String = "Sem plano ativo",
    val dailyScansUsed: Int = 0,
    val dailyScansLimit: Int = 3, // Limite para Free
    val isVoiceEnabled: Boolean = false,
    val isAutoFilterBadRunsEnabled: Boolean = false,
    val isMultiStackEnabled: Boolean = false,
    val isBlitzVoiceAlertEnabled: Boolean = false,
    val isRecurrentPixActive: Boolean = false,
    val nextBillingCycle: String = "",
    val recurrentAmountFormatted: String = ""
) {
    val canScanNewOffers: Boolean
        get() = isActive || (dailyScansUsed < dailyScansLimit)
}

/**
 * Gerenciador de Assinaturas e Paywall do Radar Coordinator
 * Permite persistência local, simulação de pagamento PIX e ativação de teste de 7 dias.
 */
object SubscriptionManager {

    private const val PREFS_NAME = "radar_subscription_prefs"
    private const val KEY_TIER = "sub_tier"
    private const val KEY_EXPIRY_MS = "sub_expiry_ms"
    private const val KEY_TRIAL_START_MS = "sub_trial_start_ms"
    private const val KEY_SCANS_USED = "sub_scans_used"
    private const val KEY_LAST_SCAN_DATE = "sub_last_scan_date"

    private lateinit var prefs: SharedPreferences

    private val _subscriptionState = MutableStateFlow(SubscriptionState())
    val subscriptionState: StateFlow<SubscriptionState> = _subscriptionState.asStateFlow()

    fun initialize(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        loadSavedState()
    }

    private const val TRIAL_DURATION_MS = 7L * 24 * 60 * 60 * 1000

    fun hasUsedTrial(context: Context? = null): Boolean {
        if (!::prefs.isInitialized && context != null) {
            prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
        if (!::prefs.isInitialized) return false
        return prefs.getLong(KEY_TRIAL_START_MS, 0L) > 0L
    }

    private fun loadSavedState() {
        if (!::prefs.isInitialized) return

        val tierName = prefs.getString(KEY_TIER, SubscriptionTier.FREE.name) ?: SubscriptionTier.FREE.name
        val tier = try { SubscriptionTier.valueOf(tierName) } catch (e: Exception) { SubscriptionTier.FREE }
        val expiryMs = prefs.getLong(KEY_EXPIRY_MS, 0L)
        val trialStartMs = prefs.getLong(KEY_TRIAL_START_MS, 0L)
        val now = System.currentTimeMillis()

        // Verifica plano pago ativo
        val isPaidActive = tier.isPaid && expiryMs > now

        // Verifica período de teste grátis de 7 dias
        val trialEndMs = if (trialStartMs > 0L) trialStartMs + TRIAL_DURATION_MS else 0L
        val isTrialActive = !isPaidActive && trialEndMs > now
        val trialDaysRemaining = if (isTrialActive) {
            (((trialEndMs - now) / (24L * 60 * 60 * 1000)) + 1L).toInt().coerceIn(1, 7)
        } else {
            0
        }
        val isEffectivePro = isPaidActive || isTrialActive

        // Contador de scans diários
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val lastDate = prefs.getString(KEY_LAST_SCAN_DATE, "") ?: ""
        val scans = if (lastDate == todayStr) prefs.getInt(KEY_SCANS_USED, 0) else 0

        val expiryStr = when {
            isPaidActive -> SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(expiryMs))
            isTrialActive -> "Teste Grátis ($trialDaysRemaining d restantes)"
            else -> "Sem Plano Ativo (Limite 3 leituras/dia)"
        }

        val effectiveTier = when {
            isPaidActive -> tier
            isTrialActive -> SubscriptionTier.PRO_MONTHLY
            else -> SubscriptionTier.FREE
        }

        val newState = SubscriptionState(
            tier = effectiveTier,
            isActive = isEffectivePro,
            isTrialActive = isTrialActive,
            trialDaysRemaining = trialDaysRemaining,
            expiryDateFormatted = expiryStr,
            dailyScansUsed = scans,
            dailyScansLimit = 3,
            isVoiceEnabled = isEffectivePro,
            isAutoFilterBadRunsEnabled = isEffectivePro,
            isMultiStackEnabled = isEffectivePro,
            isBlitzVoiceAlertEnabled = isEffectivePro,
            isRecurrentPixActive = isPaidActive,
            nextBillingCycle = if (isPaidActive) tier.billingCycle else if (isTrialActive) "Teste 7 dias" else "",
            recurrentAmountFormatted = if (isPaidActive) tier.priceFormatted else if (isTrialActive) "Grátis (7d)" else ""
        )
        _subscriptionState.value = newState

        // Sincroniza User Properties no Firebase Analytics
        FirebaseAnalyticsManager.updateSubscriptionUserProperties(
            tierName = newState.tier.name,
            isActive = newState.isActive,
            isTrial = isTrialActive
        )
    }

    /**
     * Ativa o teste grátis de 7 dias do Plano Pro e agenda o funil de WorkManager
     */
    fun startSevenDayTrial(context: Context? = null) {
        if (!::prefs.isInitialized) return
        val now = System.currentTimeMillis()
        prefs.edit()
            .putLong(KEY_TRIAL_START_MS, now)
            .putString(KEY_TIER, SubscriptionTier.PRO_MONTHLY.name)
            .apply()
        loadSavedState()

        FirebaseAnalyticsManager.logTrialStarted(days = 7, source = "subscription_manager")

        // O funil de marketing e réguas de 7 dias são processados 100% externamente pela VPS / N8N / Claude,
        // mantendo o aplicativo do motorista leve e sem tarefas de segundo plano invasivas.
    }

    /**
     * Adiciona dias bônus de cortesia/indicação viral ao trial ou à assinatura
     */
    fun addBonusTrialDays(days: Int) {
        if (!::prefs.isInitialized) return
        val currentTrialStart = prefs.getLong(KEY_TRIAL_START_MS, 0L)
        val now = System.currentTimeMillis()
        val bonusMs = days * 24L * 60 * 60 * 1000

        if (currentTrialStart > 0L) {
            // Estende a janela de validade do trial adicionando dias
            val newTrialStart = currentTrialStart + bonusMs
            prefs.edit().putLong(KEY_TRIAL_START_MS, newTrialStart).apply()
        } else {
            prefs.edit()
                .putLong(KEY_TRIAL_START_MS, now)
                .putString(KEY_TIER, SubscriptionTier.PRO_MONTHLY.name)
                .apply()
        }

        val currentExpiry = prefs.getLong(KEY_EXPIRY_MS, 0L)
        if (currentExpiry > now) {
            prefs.edit().putLong(KEY_EXPIRY_MS, currentExpiry + bonusMs).apply()
        }

        loadSavedState()
    }

    /**
     * Ativa a assinatura Semanal via Pix Asaas (7 dias)
     */
    fun activateWeeklySubscription() {
        if (!::prefs.isInitialized) return
        val durationMs = 7L * 24 * 60 * 60 * 1000 // 7 dias
        val expiryMs = System.currentTimeMillis() + durationMs
        prefs.edit()
            .putString(KEY_TIER, SubscriptionTier.PRO_WEEKLY.name)
            .putLong(KEY_EXPIRY_MS, expiryMs)
            .apply()
        loadSavedState()
    }

    /**
     * Ativa a assinatura Pro (Simulação de confirmação de PIX / In-App Purchase)
     */
    fun activateProSubscription(annual: Boolean = false) {
        if (!::prefs.isInitialized) return
        val durationMs = if (annual) 365L * 24 * 60 * 60 * 1000 else 30L * 24 * 60 * 60 * 1000
        val expiryMs = System.currentTimeMillis() + durationMs
        val tier = if (annual) SubscriptionTier.PRO_ANNUAL else SubscriptionTier.PRO_MONTHLY

        prefs.edit()
            .putString(KEY_TIER, tier.name)
            .putLong(KEY_EXPIRY_MS, expiryMs)
            .apply()

        loadSavedState()
    }

    fun activateMonthlySubscription() {
        activateProSubscription(annual = false)
    }

    fun activateAnnualSubscription() {
        activateProSubscription(annual = true)
    }

    /**
     * Cancela o débito recorrente do Pix / Reseta para Free
     */
    fun cancelRecurrentPix() {
        resetToFree()
    }

    /**
     * Incrementa varredura para controle do plano Free
     */
    fun recordOfferScan() {
        if (!::prefs.isInitialized) return
        val now = System.currentTimeMillis()
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val currentScans = _subscriptionState.value.dailyScansUsed + 1
        prefs.edit()
            .putString(KEY_LAST_SCAN_DATE, todayStr)
            .putInt(KEY_SCANS_USED, currentScans)
            .apply()
        loadSavedState()
    }

    /**
     * Reseta a assinatura para Free (modo de teste)
     */
    fun resetToFree() {
        if (!::prefs.isInitialized) return
        prefs.edit().clear().apply()
        loadSavedState()
    }

    private const val KEY_AUTH_TOKEN = "sub_auth_token"
    private const val KEY_CUSTOMER_ID = "sub_customer_id"
    private const val KEY_SERVER_SIGNATURE = "sub_server_signature"

    fun getAuthToken(): String? {
        if (!::prefs.isInitialized) return null
        return prefs.getString(KEY_AUTH_TOKEN, null)
    }

    fun setAuthToken(token: String?) {
        if (!::prefs.isInitialized) return
        prefs.edit().putString(KEY_AUTH_TOKEN, token).apply()
    }

    fun getCustomerId(): String {
        if (!::prefs.isInitialized) return "cus_pilot_sp_01"
        return prefs.getString(KEY_CUSTOMER_ID, "cus_pilot_sp_01") ?: "cus_pilot_sp_01"
    }

    fun setCustomerId(customerId: String) {
        if (!::prefs.isInitialized) return
        prefs.edit().putString(KEY_CUSTOMER_ID, customerId).apply()
    }

    /**
     * Validação de assinatura Pro autenticada diretamente com o servidor via HTTPS.
     * Consulta o endpoint /api/v1/subscription/verify-token transmitindo o token/chave do motoboy.
     * Atualiza o estado PRO de acordo com a validação criptografada do servidor backend.
     */
    suspend fun verifySubscriptionWithServer(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!::prefs.isInitialized) initialize(context)
        val authToken = getAuthToken()?.trim()
        val custId = getCustomerId()
        if (authToken.isNullOrBlank()) {
            return@withContext _subscriptionState.value.isActive
        }

        val token = authToken
        val apiService = com.example.network.NetworkModule.provideApiService()

        try {
            val response = apiService.verifySubscriptionToken(
                com.example.network.TokenVerifyRequest(
                    token = token,
                    deviceId = android.os.Build.MODEL
                )
            )

            if (response.isSuccessful && response.body() != null) {
                val data = response.body()!!
                if (data.isValid && data.isActive) {
                    val tier = when (data.planType?.uppercase()) {
                        "PRO_ANNUAL", "PLANO_ANUAL_VIP" -> SubscriptionTier.PRO_ANNUAL
                        "PRO_MONTHLY", "PLANO_MENSAL" -> SubscriptionTier.PRO_MONTHLY
                        else -> SubscriptionTier.PRO_WEEKLY
                    }
                    val expiryMs = parseExpiryToMs(data.expiresAt)
                    prefs.edit()
                        .putString(KEY_TIER, tier.name)
                        .putLong(KEY_EXPIRY_MS, expiryMs)
                        .putString(KEY_AUTH_TOKEN, data.authToken ?: token)
                        .putString(KEY_CUSTOMER_ID, data.customerId ?: custId)
                        .putString(KEY_SERVER_SIGNATURE, data.serverSignature ?: "")
                        .apply()

                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                    android.util.Log.i("SubscriptionManager", "✅ Assinatura validada com sucesso pelo servidor: ${tier.title}")
                    return@withContext true
                } else {
                    android.util.Log.w("SubscriptionManager", "⚠️ Servidor informou licença inativa/expirada: ${data.status}")
                    // Limpa apenas credenciais pagas sem apagar eventual trial local ativo
                    prefs.edit()
                        .remove(KEY_EXPIRY_MS)
                        .remove(KEY_AUTH_TOKEN)
                        .remove(KEY_SERVER_SIGNATURE)
                        .apply()
                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                    return@withContext _subscriptionState.value.isActive
                }
            } else {
                android.util.Log.e("SubscriptionManager", "Falha HTTP ao validar licença com o servidor: ${response.code()}")
                return@withContext _subscriptionState.value.isActive
            }
        } catch (e: Exception) {
            android.util.Log.e("SubscriptionManager", "Erro de rede ao validar licença com servidor: ${e.message}")
            return@withContext _subscriptionState.value.isActive
        }
    }

    /**
     * Ativa chave de licença oficial no servidor via HTTPS
     */
    suspend fun activateKeyWithServer(context: Context, key: String): Result<Boolean> = withContext(Dispatchers.IO) {
        if (!::prefs.isInitialized) initialize(context)
        val apiService = com.example.network.NetworkModule.provideApiService()

        try {
            val response = apiService.activateLicenseKey(
                com.example.network.KeyActivationRequest(
                    activationKey = key,
                    deviceId = android.os.Build.MODEL
                )
            )

            if (response.isSuccessful && response.body() != null) {
                val data = response.body()!!
                if (data.isActive) {
                    val tier = when (data.planType?.uppercase()) {
                        "PRO_ANNUAL", "PLANO_ANUAL_VIP" -> SubscriptionTier.PRO_ANNUAL
                        "PRO_MONTHLY", "PLANO_MENSAL" -> SubscriptionTier.PRO_MONTHLY
                        else -> SubscriptionTier.PRO_WEEKLY
                    }
                    val expiryMs = parseExpiryToMs(data.expiresAt)
                    prefs.edit()
                        .putString(KEY_TIER, tier.name)
                        .putLong(KEY_EXPIRY_MS, expiryMs)
                        .putString(KEY_AUTH_TOKEN, data.token ?: key)
                        .putString(KEY_CUSTOMER_ID, data.customerId ?: getCustomerId())
                        .putString(KEY_SERVER_SIGNATURE, data.serverSignature ?: "")
                        .apply()

                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                    Result.success(true)
                } else {
                    Result.failure(Exception("Chave inativa ou recusada pelo servidor."))
                }
            } else {
                val rawErr = try { response.errorBody()?.string().orEmpty() } catch (_: Exception) { "" }
                val detail = try {
                    val json = JSONObject(rawErr)
                    json.optString("detail").ifBlank { json.optString("message") }
                } catch (_: Exception) {
                    ""
                }.ifBlank { "Erro no servidor: código HTTP ${response.code()}" }
                Result.failure(Exception(detail))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun isSubscriptionActive(context: Context): Boolean {
        if (!::prefs.isInitialized) initialize(context)
        return _subscriptionState.value.isActive
    }

    private fun parseExpiryToMs(expiresAt: String?): Long {
        if (expiresAt.isNullOrBlank()) return System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000
        val clean = expiresAt.trim()
        val formats = listOf(
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (pattern in formats) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(clean)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {}
        }
        return System.currentTimeMillis() + 7L * 24 * 60 * 60 * 1000
    }
}
