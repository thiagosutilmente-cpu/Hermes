package com.example

import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * GlobalCrashReporter
 * 
 * Interceptador global de falhas e exceções não tratadas (UncaughtExceptionHandler).
 * Grava o relatório de falha em arquivo local no aparelho e despacha via HTTP POST
 * para a VPS Hostinger (http://187.77.248.73/api/telemetry/crash) para análise em tempo real.
 */
object GlobalCrashReporter {

    private const val TAG = "GlobalCrashReporter"
    private const val VPS_CRASH_URL = "https://radar.coreclube333.com/api/telemetry/crash"
    private const val LOG_FILENAME = "radar_crash_history.log"
    private const val PENDING_DIR = "crash_pending"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    private var isInitialized = false

    fun initialize(context: Context) {
        if (isInitialized) return
        isInitialized = true

        val appContext = context.applicationContext
        val originalHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                handleUncaughtException(appContext, thread, throwable)
            } catch (e: Exception) {
                Log.e(TAG, "Erro interno ao processar crash: ${e.message}")
            } finally {
                // Encaminha para o tratador original do Android para encerrar de forma limpa
                originalHandler?.uncaughtException(thread, throwable)
            }
        }

        flushPending(appContext)
        Log.i(TAG, "🛡️ GlobalCrashReporter ativado com telemetria para VPS.")
    }

    private fun handleUncaughtException(context: Context, thread: Thread, throwable: Throwable) {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        val stackTraceString = sw.toString()

        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})"
        val errorMessage = throwable.message ?: throwable.javaClass.simpleName

        Log.e(TAG, "💥 CRASH CAPTURADO: $errorMessage em thread '${thread.name}'")

        // 1. Grava no armazenamento interno do app
        try {
            val logFile = File(context.filesDir, LOG_FILENAME)
            val logEntry = """
                ====================================================
                DATA: $timestamp
                DISPOSITIVO: $deviceModel
                THREAD: ${thread.name} (id: ${thread.id})
                MENSAGEM: $errorMessage
                PILHA DE ERRO:
                $stackTraceString
                ====================================================
            """.trimIndent() + "\n\n"

            logFile.appendText(logEntry)
        } catch (e: Exception) {
            Log.w(TAG, "Falha ao gravar crash local: ${e.message}")
        }

        // 2. Envia para a VPS. Em thread própria: no thread principal o Android proíbe rede
        //    (NetworkOnMainThreadException), que era o motivo dos relatórios não chegarem.
        val payload = JSONObject().apply {
            put("timestamp", timestamp)
            put("device", deviceModel)
            put("thread", thread.name)
            put("error_type", throwable.javaClass.name)
            put("message", errorMessage)
            put("stack_trace", stackTraceString.take(3900))
            put("app_version", appVersion(context))
        }
        // Grava pendente ANTES de enviar: se o processo morrer antes do POST, reenvia na próxima abertura.
        val pending = savePending(context, payload)
        val sender = Thread {
            if (postCrash(payload) && pending != null) pending.delete()
        }
        sender.isDaemon = true
        sender.start()
        try { sender.join(4000) } catch (_: InterruptedException) {}
    }

    private fun postCrash(payload: JSONObject): Boolean = try {
        val body = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url(VPS_CRASH_URL).post(body).build()
        httpClient.newCall(request).execute().use { it.isSuccessful }
    } catch (e: Exception) {
        Log.w(TAG, "VPS indisponível para envio de crash: ${e.message}")
        false
    }

    private fun appVersion(context: Context): String = try {
        val pi = context.packageManager.getPackageInfo(context.packageName, 0)
        val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        "${pi.versionName} (v$code)"
    } catch (_: Exception) { "desconhecida" }

    private fun savePending(context: Context, payload: JSONObject): File? = try {
        val dir = File(context.filesDir, PENDING_DIR).apply { mkdirs() }
        // mantém no máximo 5 pendentes
        dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(4)?.forEach { it.delete() }
        File(dir, "crash_${System.currentTimeMillis()}.json").also { it.writeText(payload.toString()) }
    } catch (_: Exception) { null }

    /** Reenvia, fora do thread principal, relatórios que não chegaram (processo morreu ou sem rede). */
    private fun flushPending(context: Context) {
        Thread {
            try {
                File(context.filesDir, PENDING_DIR).listFiles()?.take(5)?.forEach { f ->
                    val ok = try { postCrash(JSONObject(f.readText())) } catch (_: Exception) { f.delete(); false }
                    if (ok) f.delete()
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; name = "crash-flush" }.start()
    }

    /**
     * Retorna o histórico de erros gravados localmente no aparelho.
     */
    fun getLocalCrashLogs(context: Context): String {
        return try {
            val logFile = File(context.filesDir, LOG_FILENAME)
            if (logFile.exists()) logFile.readText() else "Nenhum erro registrado até o momento."
        } catch (e: Exception) {
            "Erro ao ler logs locais: ${e.message}"
        }
    }

    /**
     * Limpa o histórico de erros do aparelho.
     */
    fun clearLocalCrashLogs(context: Context) {
        try {
            val logFile = File(context.filesDir, LOG_FILENAME)
            if (logFile.exists()) logFile.delete()
        } catch (_: Exception) {}
    }
}
