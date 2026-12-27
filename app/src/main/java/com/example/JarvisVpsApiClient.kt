package com.example

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cliente de Conexão com o Servidor VPS do Jarvis Neural Cockpit (187.77.248.73:8000)
 * Permite geração em tempo real do Pix de R$ 4,90 via Asaas e validação dos 7 dias grátis.
 */
object JarvisVpsApiClient {

    // Endereço público padrão da VPS com HTTPS
    private const val DEFAULT_SERVER_URL = "https://radar.coreclube333.com"

    private fun serverUrl(): String {
        return RadarBackendSyncManager.syncState.value.serverUrl
            .trim()
            .trimEnd('/')
            .ifBlank { DEFAULT_SERVER_URL }
    }

    private val checkoutTokensById = java.util.concurrent.ConcurrentHashMap<String, String>()

    data class PixResponse(
        val success: Boolean,
        val valor: String,
        val pixCopiaECola: String,
        val subscriptionId: String,
        val paymentId: String = "",
        val encodedImage: String = "",
        val invoiceUrl: String = "",
        val statusToken: String = "",
        val isRecurrentPix: Boolean = true,
        val recurrenceInterval: String = "WEEKLY",
        val errorMessage: String? = null
    )

    data class SubscriptionCheckResponse(
        val isPaid: Boolean,
        val isTrialActive: Boolean,
        val daysRemaining: Int,
        val message: String
    )

    /** Busca a tabela oficial em /api/pricing; vazio se offline (a tela usa o plano B embutido). */
    suspend fun fetchPricing(): Map<String, ServerPlanPrice> = withContext(Dispatchers.IO) {
        try {
            val conn = (URL("${serverUrl()}/api/pricing").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
            }
            if (conn.responseCode != 200) return@withContext emptyMap()
            val plans = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONObject("plans")
            val out = mutableMapOf<String, ServerPlanPrice>()
            for (k in plans.keys()) {
                val o = plans.getJSONObject(k)
                val price = o.optDouble("price", Double.NaN)
                if (price.isNaN() || price <= 0.0) continue
                out[k] = ServerPlanPrice(
                    price,
                    o.optString("daily_label", "").ifBlank { null },
                    if (o.isNull("monthly_equiv")) null else o.optDouble("monthly_equiv").takeIf { !it.isNaN() }
                )
            }
            out
        } catch (e: Exception) {
            emptyMap()
        }
    }

    /**
     * Solicita à VPS a criação de cobrança/assinatura PIX real no Asaas (sem geração de código fictício offline)
     */
    suspend fun requestRecurrentPix(
        plan: String,
        value: Double,
        phone: String,
        cpfCnpj: String = "",
        name: String = "Cliente Radar Coordinator",
        email: String = "",
        deviceId: String = "",
        userUid: String = ""
    ): PixResponse = withContext(Dispatchers.IO) {
        val valueFormatted = String.format(java.util.Locale.GERMANY, "R$ %.2f", value)
        val recurrenceType = when (plan) {
            "PRO_ANNUAL" -> "ANNUALLY"
            "PRO_MONTHLY" -> "MONTHLY"
            else -> "WEEKLY"
        }
        try {
            val url = URL("${serverUrl()}/api/create-pix")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                connectTimeout = 10000
                readTimeout = 12000
                doOutput = true
            }

            val payload = JSONObject().apply {
                put("name", name.ifBlank { "Cliente Radar Coordinator" })
                put("email", email)
                put("phone", phone)
                put("cpfCnpj", cpfCnpj)
                put("plan", plan)
                put("recurrent", false)
                if (deviceId.isNotBlank()) put("deviceId", deviceId)
                if (userUid.isNotBlank()) put("userUid", userUid)
            }

            OutputStreamWriter(conn.outputStream).use { writer ->
                writer.write(payload.toString())
                writer.flush()
            }

            val responseCode = conn.responseCode
            val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
            val responseText = if (stream != null) BufferedReader(InputStreamReader(stream)).use { it.readText() } else "{}"

            if (responseCode in 200..299) {
                val json = JSONObject(responseText)
                val pixCode = json.optString("pixCopiaECola", "")
                val paymentIdVal = json.optString("paymentId", "")
                val subIdVal = json.optString("subscriptionId", paymentIdVal)
                val statusTok = json.optString("statusToken", "")
                if (statusTok.isNotBlank()) {
                    if (paymentIdVal.isNotBlank()) checkoutTokensById[paymentIdVal] = statusTok
                    if (subIdVal.isNotBlank()) checkoutTokensById[subIdVal] = statusTok
                }
                PixResponse(
                    success = pixCode.isNotBlank(),
                    valor = json.optString("valor", valueFormatted),
                    pixCopiaECola = pixCode,
                    subscriptionId = subIdVal,
                    paymentId = paymentIdVal,
                    encodedImage = json.optString("encodedImage", ""),
                    invoiceUrl = json.optString("invoiceUrl", ""),
                    statusToken = statusTok,
                    isRecurrentPix = true,
                    recurrenceInterval = recurrenceType,
                    errorMessage = if (pixCode.isBlank()) "Código PIX não retornado pelo servidor." else null
                )
            } else {
                val detail = try {
                    JSONObject(responseText).optString("detail", "Erro HTTP $responseCode ao gerar PIX.")
                } catch (_: Exception) {
                    "Erro HTTP $responseCode ao gerar PIX."
                }
                PixResponse(
                    success = false,
                    valor = valueFormatted,
                    pixCopiaECola = "",
                    subscriptionId = "",
                    isRecurrentPix = true,
                    recurrenceInterval = recurrenceType,
                    errorMessage = detail
                )
            }
        } catch (e: Exception) {
            PixResponse(
                success = false,
                valor = valueFormatted,
                pixCopiaECola = "",
                subscriptionId = "",
                isRecurrentPix = true,
                recurrenceInterval = recurrenceType,
                errorMessage = "Servidor indisponível para gerar PIX real: ${e.localizedMessage ?: "verifique sua conexão"}"
            )
        }
    }

    /**
     * Solicita à VPS a criação de uma cobrança de Assinatura Semanal via Pix Asaas (R$ 25,00)
     */
    suspend fun requestWeeklyPix(phone: String, value: Double = 25.00): PixResponse =
        requestRecurrentPix("PRO_WEEKLY", value, phone)

    /**
     * Verifica na VPS o status atual do assinante / trial de 7 dias
     */
    suspend fun checkSubscriptionStatus(phone: String): SubscriptionCheckResponse = withContext(Dispatchers.IO) {
        try {
            val encodedPhone = java.net.URLEncoder.encode(phone, "UTF-8")
            val url = URL("${serverUrl()}/api/check-subscription?phone=$encodedPhone")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                val bearer = SubscriptionManager.getAuthToken() ?: AdminSecurityManager.currentToken()
                if (!bearer.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearer")
                }
                connectTimeout = 6000
                readTimeout = 6000
            }

            if (conn.responseCode in 200..299) {
                val responseText = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val json = JSONObject(responseText)
                SubscriptionCheckResponse(
                    isPaid = json.optBoolean("isPaid", false),
                    isTrialActive = json.optBoolean("isTrialActive", false),
                    daysRemaining = json.optInt("daysRemaining", 0),
                    message = json.optString("message", "Status verificado")
                )
            } else {
                SubscriptionCheckResponse(
                    isPaid = false,
                    isTrialActive = false,
                    daysRemaining = 0,
                    message = "Servidor respondeu HTTP ${conn.responseCode}"
                )
            }
        } catch (e: Exception) {
            SubscriptionCheckResponse(
                isPaid = false,
                isTrialActive = false,
                daysRemaining = 0,
                message = "Conexão offline"
            )
        }
    }

    data class PixStatusResponse(
        val isConfirmed: Boolean,
        val status: String,
        val message: String,
        val activationKey: String = "",
        val authToken: String = ""
    )

    /**
     * Consulta o status em tempo real de liquidação do Pix no gateway / VPS
     */
    suspend fun checkPixStatus(subscriptionId: String, statusToken: String = ""): PixStatusResponse = withContext(Dispatchers.IO) {
        try {
            val resolvedToken = statusToken.ifBlank { checkoutTokensById[subscriptionId] ?: "" }
            val encodedId = java.net.URLEncoder.encode(subscriptionId, "UTF-8")
            val tokenParam = if (resolvedToken.isNotBlank()) {
                "&token=${java.net.URLEncoder.encode(resolvedToken, "UTF-8")}"
            } else {
                ""
            }
            val url = URL("${serverUrl()}/api/check-pix-status?id=$encodedId$tokenParam")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                if (resolvedToken.isNotBlank()) {
                    setRequestProperty("X-Checkout-Token", resolvedToken)
                }
                val bearer = SubscriptionManager.getAuthToken()
                if (!bearer.isNullOrBlank()) {
                    setRequestProperty("Authorization", "Bearer $bearer")
                }
                connectTimeout = 3000
                readTimeout = 3000
            }
            if (conn.responseCode in 200..299) {
                val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val json = JSONObject(text)
                PixStatusResponse(
                    isConfirmed = json.optBoolean("confirmed", false),
                    status = json.optString("status", "PENDING"),
                    message = json.optString("message", "Aguardando pagamento no banco..."),
                    activationKey = json.optString("activationKey", ""),
                    authToken = json.optString("authToken", "")
                )
            } else {
                PixStatusResponse(false, "PENDING", "Aguardando autorização bancária...")
            }
        } catch (e: Exception) {
            PixStatusResponse(false, "PENDING", "Aguardando autorização na rede Pix...")
        }
    }
}
