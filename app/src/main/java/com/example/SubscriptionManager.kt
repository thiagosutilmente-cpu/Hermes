package com.example

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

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
    PRO_WEEKLY("Plano Semanal (Pix)", "R$ 9,90", "/semana (R$ 1,41/dia)", true, 9.90),
    PRO_MONTHLY("Plano Mensal PRO", "R$ 29,90", "/mês (R$ 1,00/dia)", true, 29.90),
    PRO_ANNUAL("Plano Anual VIP", "R$ 59,90", "/ano (R$ 0,16/dia • R$ 4,99/mês)", true, 59.90)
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
    val recurrentAmountFormatted: String = "",
    // Build 3.2.21 (REGRA-7-DIAS-USO): contagem vinda do servidor (null = legado/servidor antigo)
    val usageDaysUsed: Int? = null,
    val usageDaysLimit: Int? = null,
    val usageRule: String? = null
) {
    val canScanNewOffers: Boolean
        get() = isActive || (dailyScansUsed < dailyScansLimit)
}

/**
 * Gerenciador de Assinaturas e Paywall do Radar Coordinator
 * Valida assinaturas e período de teste grátis diretamente no servidor VPS,
 * evitando fraude de conta nova / reset diário de trial.
 */
object SubscriptionManager {

    private const val PREFS_NAME = "radar_subscription_prefs"
    private const val DEVICE_ANCHOR_PREFS_NAME = "radar_device_security_anchor"

    private const val KEY_TIER = "sub_tier"
    private const val KEY_EXPIRY_MS = "sub_expiry_ms"
    private const val KEY_TRIAL_START_MS = "sub_trial_start_ms"
    private const val KEY_TRIAL_EXPIRY_MS = "sub_trial_expiry_ms"
    // Build 3.2.21: espelho local da contagem de dias de uso do SERVIDOR (usage7)
    private const val KEY_TRIAL_USAGE_DAYS_USED = "sub_trial_usage_days_used"
    private const val KEY_TRIAL_USAGE_DAYS_LIMIT = "sub_trial_usage_days_limit"
    private const val KEY_TRIAL_USAGE_RULE = "sub_trial_usage_rule"
    private const val KEY_TRIAL_SERVER_ACTIVE = "sub_trial_server_active"
    private const val KEY_TRIAL_BLOCKED_ON_DEVICE = "sub_trial_blocked"
    private const val KEY_REFERRAL_BONUS_CLAIMED = "sub_referral_bonus_claimed"
    private const val KEY_SCANS_USED = "sub_scans_used"
    private const val KEY_LAST_SCAN_DATE = "sub_last_scan_date"
    private const val KEY_DEVICE_FALLBACK_UUID = "device_anchor_uuid"

    private lateinit var prefs: SharedPreferences
    private lateinit var anchorPrefs: SharedPreferences

    private val _subscriptionState = MutableStateFlow(SubscriptionState())
    val subscriptionState: StateFlow<SubscriptionState> = _subscriptionState.asStateFlow()

    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        anchorPrefs = appCtx.getSharedPreferences(DEVICE_ANCHOR_PREFS_NAME, Context.MODE_PRIVATE)
        loadSavedState()
    }

    private fun ensurePrefs(context: Context?) {
        if ((!::prefs.isInitialized || !::anchorPrefs.isInitialized) && context != null) {
            val appCtx = context.applicationContext
            prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            anchorPrefs = appCtx.getSharedPreferences(DEVICE_ANCHOR_PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    private const val TRIAL_DURATION_MS = 7L * 24 * 60 * 60 * 1000

    /**
     * Gera identificador estável do aparelho (SHA-256 do ANDROID_ID, que sobrevive reinstalação
     * com a mesma assinatura e limpeza de dados do app) para impedir múltiplas contas grátis no mesmo celular.
     */
    @SuppressLint("HardwareIds")
    fun getStableDeviceFingerprint(context: Context): String {
        ensurePrefs(context)
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Exception) {
            null
        }?.trim().orEmpty()

        val rawSource = if (androidId.length >= 8 && androidId != "9774d56d682e549c") {
            "aid:$androidId"
        } else {
            val saved = if (::anchorPrefs.isInitialized) {
                anchorPrefs.getString(KEY_DEVICE_FALLBACK_UUID, null)
            } else {
                null
            }
            val uuid = saved ?: UUID.randomUUID().toString().also { generated ->
                if (::anchorPrefs.isInitialized) {
                    anchorPrefs.edit().putString(KEY_DEVICE_FALLBACK_UUID, generated).apply()
                }
            }
            "uuid:$uuid"
        }

        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(rawSource.toByteArray(Charsets.UTF_8))
            digest.joinToString("") { "%02x".format(it) }.take(32)
        } catch (_: Exception) {
            rawSource.take(32)
        }
    }

    fun hasUsedTrial(context: Context? = null): Boolean {
        ensurePrefs(context)
        if (!::prefs.isInitialized) return false
        val blockedInPrefs = prefs.getBoolean(KEY_TRIAL_BLOCKED_ON_DEVICE, false)
        val blockedInAnchor = ::anchorPrefs.isInitialized && anchorPrefs.getBoolean(KEY_TRIAL_BLOCKED_ON_DEVICE, false)
        val hasStart = prefs.getLong(KEY_TRIAL_START_MS, 0L) > 0L
        val hasExpiry = prefs.getLong(KEY_TRIAL_EXPIRY_MS, 0L) > 0L ||
            (::anchorPrefs.isInitialized && anchorPrefs.getLong(KEY_TRIAL_EXPIRY_MS, 0L) > 0L)
        return blockedInPrefs || blockedInAnchor || hasStart || hasExpiry
    }

    private fun markTrialUsed(expiryMs: Long) {
        if (::prefs.isInitialized) {
            prefs.edit()
                .putBoolean(KEY_TRIAL_BLOCKED_ON_DEVICE, true)
                .putLong(KEY_TRIAL_EXPIRY_MS, expiryMs)
                .apply()
        }
        if (::anchorPrefs.isInitialized) {
            anchorPrefs.edit()
                .putBoolean(KEY_TRIAL_BLOCKED_ON_DEVICE, true)
                .putLong(KEY_TRIAL_EXPIRY_MS, expiryMs)
                .apply()
        }
    }

    /**
     * Build 3.2.21: grava o espelho local da contagem de dias de uso devolvida
     * pelo servidor (campos ausentes = servidor antigo; nao apaga o que ja ha).
     */
    private fun persistServerUsage(body: com.example.network.TrialStatusResponse) {
        if (!::prefs.isInitialized) return
        val e = prefs.edit()
        body.usageDaysUsed?.let { e.putInt(KEY_TRIAL_USAGE_DAYS_USED, it) }
        body.usageDaysLimit?.let { e.putInt(KEY_TRIAL_USAGE_DAYS_LIMIT, it) }
        if (!body.usageRule.isNullOrBlank()) e.putString(KEY_TRIAL_USAGE_RULE, body.usageRule)
        e.putBoolean(KEY_TRIAL_SERVER_ACTIVE, body.isTrialActive)
        e.apply()
    }

    private fun loadSavedState() {
        if (!::prefs.isInitialized) return

        val tierName = prefs.getString(KEY_TIER, SubscriptionTier.FREE.name) ?: SubscriptionTier.FREE.name
        val tier = try { SubscriptionTier.valueOf(tierName) } catch (_: Exception) { SubscriptionTier.FREE }
        val expiryMs = prefs.getLong(KEY_EXPIRY_MS, 0L)
        val trialStartMs = prefs.getLong(KEY_TRIAL_START_MS, 0L)
        val serverTrialExpiryMs = maxOf(
            prefs.getLong(KEY_TRIAL_EXPIRY_MS, 0L),
            if (::anchorPrefs.isInitialized) anchorPrefs.getLong(KEY_TRIAL_EXPIRY_MS, 0L) else 0L
        )
        val now = System.currentTimeMillis()

        // Verifica plano pago ativo
        val isPaidActive = tier.isPaid && expiryMs > now

        // Verifica período de teste grátis de 7 dias controlado pelo servidor
        val trialEndMs = when {
            serverTrialExpiryMs > 0L -> serverTrialExpiryMs
            trialStartMs > 0L -> trialStartMs + TRIAL_DURATION_MS
            else -> 0L
        }
        val legacyTrialActive = !isPaidActive && trialEndMs > now
        val legacyDaysRemaining = if (legacyTrialActive) {
            (((trialEndMs - now) / (24L * 60 * 60 * 1000)) + 1L).toInt().coerceIn(1, 7)
        } else {
            0
        }
        // Build 3.2.21: grant usage7 exibe a contagem do SERVIDOR (dias de uso),
        // com a flag do servidor mandando no ativo/inativo; legacy segue por data.
        val persistedUsageUsed = if (prefs.contains(KEY_TRIAL_USAGE_DAYS_USED)) prefs.getInt(KEY_TRIAL_USAGE_DAYS_USED, 0) else null
        val persistedUsageLimit = if (prefs.contains(KEY_TRIAL_USAGE_DAYS_LIMIT)) prefs.getInt(KEY_TRIAL_USAGE_DAYS_LIMIT, 0) else null
        val persistedUsageRule = prefs.getString(KEY_TRIAL_USAGE_RULE, null)
        val persistedServerActive = if (prefs.contains(KEY_TRIAL_SERVER_ACTIVE)) prefs.getBoolean(KEY_TRIAL_SERVER_ACTIVE, false) else null
        val usageDisplay = TrialUsageDisplay.compute(
            usageRule = persistedUsageRule,
            usageDaysUsed = persistedUsageUsed,
            usageDaysLimit = persistedUsageLimit,
            serverTrialActive = persistedServerActive,
            legacyRemaining = legacyDaysRemaining,
            legacyActive = legacyTrialActive,
            nowMs = now
        )
        val isTrialActive = if (usageDisplay.isUsageRule) (!isPaidActive && usageDisplay.isActive) else legacyTrialActive
        val trialDaysRemaining = if (usageDisplay.isUsageRule) usageDisplay.remaining else legacyDaysRemaining
        val isEffectivePro = isPaidActive || isTrialActive

        // Contador de scans diários
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        val lastDate = prefs.getString(KEY_LAST_SCAN_DATE, "") ?: ""
        val scans = if (lastDate == todayStr) prefs.getInt(KEY_SCANS_USED, 0) else 0

        val expiryStr = when {
            isPaidActive -> SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(expiryMs))
            isTrialActive && usageDisplay.isUsageRule -> usageDisplay.label ?: "Teste Grátis ($trialDaysRemaining d restantes)"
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
            recurrentAmountFormatted = if (isPaidActive) tier.priceFormatted else if (isTrialActive) "Grátis (7d)" else "",
            usageDaysUsed = persistedUsageUsed,
            usageDaysLimit = persistedUsageLimit,
            usageRule = persistedUsageRule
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
     * Solicita e valida a liberação única do teste grátis de 7 dias diretamente no servidor VPS.
     * Impede fraude de criar novas contas todo dia ou limpar dados do app no mesmo aparelho.
     */
    suspend fun startSevenDayTrialWithServer(
        context: Context,
        optionalPhone: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        ensurePrefs(context)
        val deviceId = getStableDeviceFingerprint(context)
        val currentUser = try { Firebase.auth.currentUser } catch (_: Exception) { null }
        val userUid = currentUser?.uid.orEmpty()
        val email = currentUser?.email.orEmpty()
        val cleanPhone = optionalPhone.filter { it.isDigit() }.takeIf { it.length >= 10 }.orEmpty()
        if (cleanPhone.isNotBlank()) {
            try {
                context.applicationContext
                    .getSharedPreferences("radar_payer_profile_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("payer_phone", optionalPhone.trim())
                    .apply()
            } catch (_: Exception) {
                // Non-critical convenience persistence
            }
        }
        val apiService = com.example.network.NetworkModule.provideApiService()

        try {
            val response = apiService.startFreeTrial(
                com.example.network.TrialStartRequest(
                    deviceId = deviceId,
                    userUid = userUid,
                    email = email,
                    phone = cleanPhone
                )
            )

            val body = response.body()
            if (response.isSuccessful && body != null) {
                val expiresMs = if (!body.expiresAt.isNullOrBlank()) {
                    parseExpiryToMs(body.expiresAt)
                } else {
                    System.currentTimeMillis() + TRIAL_DURATION_MS
                }

                if (body.isTrialActive) {
                    val now = System.currentTimeMillis()
                    prefs.edit()
                        .putLong(KEY_TRIAL_START_MS, now)
                        .putLong(KEY_TRIAL_EXPIRY_MS, expiresMs)
                        .putBoolean(KEY_TRIAL_BLOCKED_ON_DEVICE, true)
                        .putString(KEY_TIER, SubscriptionTier.PRO_MONTHLY.name)
                        .apply()
                    markTrialUsed(expiresMs)
                    persistServerUsage(body)

                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                    if (body.granted) {
                        FirebaseAnalyticsManager.logTrialStarted(days = 7, source = "vps_trial_guard")
                    }
                    val okMsg = body.message?.takeIf { it.isNotBlank() }
                        ?: "🎁 Teste Grátis de 7 dias ativado! Recursos PRO liberados."
                    return@withContext Result.success(okMsg)
                } else {
                    markTrialUsed(1L)
                    persistServerUsage(body)
                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                    val deniedMsg = body.detail ?: body.message
                        ?: "Este aparelho ou conta já utilizou o teste grátis de 7 dias."
                    return@withContext Result.failure(Exception(deniedMsg))
                }
            } else {
                val rawErr = try { response.errorBody()?.string().orEmpty() } catch (_: Exception) { "" }
                val detail = try {
                    val json = JSONObject(rawErr)
                    json.optString("detail").ifBlank { json.optString("message") }
                } catch (_: Exception) {
                    ""
                }.ifBlank {
                    if (response.code() == 403) {
                        "Este aparelho ou conta já utilizou o teste grátis de 7 dias."
                    } else {
                        "Não foi possível liberar o teste grátis (código ${response.code()})."
                    }
                }

                if (response.code() == 403) {
                    markTrialUsed(1L)
                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                }
                return@withContext Result.failure(Exception(detail))
            }
        } catch (e: Exception) {
            return@withContext Result.failure(
                Exception("Conecte-se à internet para validar seu aparelho e liberar o teste grátis.")
            )
        }
    }

    /**
     * Consulta o servidor em segundo plano para sincronizar status do trial mesmo após reinstalação/limpeza de dados.
     */
    suspend fun syncTrialStatusWithServer(context: Context) = withContext(Dispatchers.IO) {
        ensurePrefs(context)
        val deviceId = getStableDeviceFingerprint(context)
        val currentUser = try { Firebase.auth.currentUser } catch (_: Exception) { null }
        val userUid = currentUser?.uid.orEmpty()
        val email = currentUser?.email.orEmpty()
        val apiService = com.example.network.NetworkModule.provideApiService()

        try {
            val response = apiService.getFreeTrialStatus(
                deviceId = deviceId,
                userUid = userUid,
                email = email
            )
            val body = response.body()
            if (response.isSuccessful && body != null) {
                if (body.alreadyUsed || body.usageRule != null) {
                    persistServerUsage(body)
                }
                if (body.alreadyUsed) {
                    val expiryMs = if (body.isTrialActive && !body.expiresAt.isNullOrBlank()) {
                        parseExpiryToMs(body.expiresAt)
                    } else {
                        1L
                    }
                    markTrialUsed(expiryMs)
                    if (body.isTrialActive && prefs.getLong(KEY_TRIAL_START_MS, 0L) == 0L) {
                        prefs.edit()
                            .putLong(KEY_TRIAL_START_MS, System.currentTimeMillis())
                            .apply()
                    }
                    withContext(Dispatchers.Main) {
                        loadSavedState()
                    }
                }
            }
        } catch (e: Exception) {
            android.util.Log.d("SubscriptionManager", "Sync silencioso de trial adiado: ${e.message}")
        }
    }

    /**
     * Adiciona bônus único de indicação (máximo 1 vez e somente se o plano/trial ainda estiver ativo,
     * sem ressuscitar teste grátis já expirado).
     */
    fun addBonusTrialDays(days: Int) {
        if (!::prefs.isInitialized) return
        val safeDays = days.coerceIn(1, 3)
        if (prefs.getBoolean(KEY_REFERRAL_BONUS_CLAIMED, false)) return

        val now = System.currentTimeMillis()
        val bonusMs = safeDays * 24L * 60 * 60 * 1000

        val currentPaidExpiry = prefs.getLong(KEY_EXPIRY_MS, 0L)
        if (currentPaidExpiry > now) {
            prefs.edit()
                .putLong(KEY_EXPIRY_MS, currentPaidExpiry + bonusMs)
                .putBoolean(KEY_REFERRAL_BONUS_CLAIMED, true)
                .apply()
            loadSavedState()
            return
        }

        val currentTrialExpiry = maxOf(
            prefs.getLong(KEY_TRIAL_EXPIRY_MS, 0L),
            if (::anchorPrefs.isInitialized) anchorPrefs.getLong(KEY_TRIAL_EXPIRY_MS, 0L) else 0L
        )
        if (currentTrialExpiry > now) {
            val updatedExpiry = (currentTrialExpiry + bonusMs).coerceAtMost(now + 10L * 24 * 60 * 60 * 1000)
            markTrialUsed(updatedExpiry)
            prefs.edit().putBoolean(KEY_REFERRAL_BONUS_CLAIMED, true).apply()
            loadSavedState()
        }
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
     * Reseta a assinatura paga para Free sem apagar o histórico anti-abuso de trial do dispositivo.
     */
    fun resetToFree() {
        if (!::prefs.isInitialized) return
        prefs.edit()
            .remove(KEY_TIER)
            .remove(KEY_EXPIRY_MS)
            .remove(KEY_AUTH_TOKEN)
            .remove(KEY_CUSTOMER_ID)
            .remove(KEY_SERVER_SIGNATURE)
            .apply()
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
     * Validação de assinatura Pro e sincronização de trial diretamente com o servidor via HTTPS.
     */
    suspend fun verifySubscriptionWithServer(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (!::prefs.isInitialized) initialize(context)
        syncTrialStatusWithServer(context)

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
                    deviceId = getStableDeviceFingerprint(context)
                )
            )

            val data = response.body()
            if (response.isSuccessful && data != null) {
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
                    // Limpa apenas credenciais pagas sem apagar eventual trial ativo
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
                    deviceId = getStableDeviceFingerprint(context)
                )
            )

            val data = response.body()
            if (response.isSuccessful && data != null) {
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
        if (expiresAt.isNullOrBlank()) return System.currentTimeMillis() + TRIAL_DURATION_MS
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
        return System.currentTimeMillis() + TRIAL_DURATION_MS
    }
}

