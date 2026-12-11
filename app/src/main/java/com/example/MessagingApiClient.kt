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
 * Cliente de Integração com APIs de Mensageria (WhatsApp Gateway / Evolution API / VPS Webhook).
 * Responsável por despachar mensagens do funil de vendas direto para o WhatsApp do condutor.
 */
object MessagingApiClient {

    private const val VPS_MESSAGING_ENDPOINT = "https://radar.coreclube333.com/api/send-message"

    data class SendResult(
        val success: Boolean,
        val messageId: String?,
        val details: String,
        val isSimulated: Boolean = false
    )

    /**
     * Envia uma mensagem de marketing ou aviso tático via API de mensageria
     */
    suspend fun sendMessage(
        context: Context,
        phone: String,
        messageText: String,
        stage: String
    ): SendResult = withContext(Dispatchers.IO) {
        val cleanPhone = phone.replace("[^0-9]".toRegex(), "")
        if (cleanPhone.length < 10) {
            return@withContext SendResult(
                success = false,
                messageId = null,
                details = "Informe um WhatsApp válido com DDD antes de enviar.",
                isSimulated = false
            )
        }
        val targetPhone = cleanPhone

        try {
            val url = URL(VPS_MESSAGING_ENDPOINT)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                connectTimeout = 6000
                readTimeout = 6000
                doOutput = true
            }

            val referralCode = ViralMarketingShareManager.getReferralCode(context)
            val jsonPayload = JSONObject().apply {
                put("phone", targetPhone)
                put("message", messageText)
                put("stage", stage)
                put("referralCode", referralCode)
                put("timestamp", System.currentTimeMillis())
            }

            OutputStreamWriter(conn.outputStream).use { writer ->
                writer.write(jsonPayload.toString())
                writer.flush()
            }

            val responseCode = conn.responseCode
            val stream = if (responseCode in 200..299) conn.inputStream else conn.errorStream
            val responseBody = if (stream != null) BufferedReader(InputStreamReader(stream)).use { it.readText() } else ""

            if (responseCode in 200..299) {
                SendResult(
                    success = true,
                    messageId = "MSG_${System.currentTimeMillis()}",
                    details = "Mensagem enviada com sucesso via API: $responseBody",
                    isSimulated = false
                )
            } else {
                SendResult(
                    success = false,
                    messageId = null,
                    details = "Falha no servidor (HTTP $responseCode)",
                    isSimulated = false
                )
            }
        } catch (e: Exception) {
            SendResult(
                success = false,
                messageId = null,
                details = "Falha de conexão ao enviar mensagem: ${e.message}",
                isSimulated = false
            )
        }
    }
}
