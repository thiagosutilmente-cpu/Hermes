package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Evento operacional ANONIMIZADO dos testes de rua (telemetria-calibracao-testes-v1).
 * Esquema fechado: só app de origem, valor/km/tempo lidos, veredito, decisão e marcador técnico de tela ignorada.
 * Não existe campo para nome, endereço, telefone ou qualquer dado de cliente final.
 */
data class CalibrationEvent(
    val ev: String,
    val sourceApp: String,
    val valueBrl: Double? = null,
    val km: Double? = null,
    val minutes: Int? = null,
    val verdict: String? = null,
    val isMerge: Boolean? = null,
    val decision: String? = null,
    val marker: String? = null,
    val tsMs: Long = System.currentTimeMillis()
) {
    companion object {
        val EVENTS = setOf("offer_detected", "card_shown", "decision", "merge_accepted", "screen_ignored")
        val DECISIONS = setOf("aceitou", "recusou", "ignorou", "leitura_errada")
        val VERDICTS = setOf("MESCLAR", "ACEITAR", "RECUSAR")
        private val SRC = Regex("^[a-z0-9][a-z0-9._\\- ]{0,29}$")
        private val TEXT = Regex("^[A-Za-zÀ-ÿ][A-Za-zÀ-ÿ \\-]{0,39}$")
    }

    /** JSON do evento; null se algo não couber no contrato (o evento é descartado, nunca enviado "meio limpo"). */
    fun toJsonOrNull(): String? {
        val src = sourceApp.lowercase().trim()
        if (ev !in EVENTS || !SRC.matches(src)) return null
        if (verdict != null && verdict !in VERDICTS) return null
        if (decision != null && decision !in DECISIONS) return null
        val mk = marker?.trim()?.takeIf { it.isNotEmpty() }
        if (mk != null && !TEXT.matches(mk)) return null // marcador com dígito/pontuação não vai (anti-PII)
        fun num(d: Double?) = d?.takeIf { it.isFinite() && it >= 0 }
        val parts = mutableListOf("\"ev\":\"$ev\"", "\"ts_ms\":$tsMs", "\"source_app\":\"$src\"")
        num(valueBrl)?.let { if (it <= 5000) parts += "\"value_brl\":${"%.2f".format(java.util.Locale.US, it)}" }
        num(km)?.let { if (it <= 500) parts += "\"km\":${"%.1f".format(java.util.Locale.US, it)}" }
        minutes?.takeIf { it in 0..1000 }?.let { parts += "\"minutes\":$it" }
        verdict?.let { parts += "\"verdict\":\"$it\"" }
        isMerge?.let { parts += "\"is_merge\":$it" }
        decision?.let { parts += "\"decision\":\"$it\"" }
        mk?.let { parts += "\"marker\":\"$it\"" }
        return "{" + parts.joinToString(",") + "}"
    }
}

/**
 * Registra e envia os eventos SÓ se a conta é testadora (servidor) E o testador aceitou o aviso na tela.
 * Só observa: não altera leitura, regras de mesclagem nem notificações. Sem consentimento => nada é guardado nem enviado.
 */
object CalibrationTelemetry {
    private const val BASE = "https://radar.coreclube333.com"
    private const val PREFS = "calibration_telemetry_prefs"
    private const val K_CONSENT = "consent_confirmed"   // só vira true depois do OK do servidor
    private const val MAX_QUEUE = 200
    private const val BATCH = 20
    private const val THROTTLE_MS = 30_000L

    private val executor = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "calib-telemetry").apply { isDaemon = true } }
    @Volatile private var flushScheduled = false
    private val http = OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS).writeTimeout(8, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queue = ArrayDeque<String>()
    private val lastSeen = HashMap<String, Long>()
    @Volatile private var started = false
    private lateinit var appCtx: Context
    private lateinit var prefs: SharedPreferences

    /** true => mostrar o aviso (conta testadora que ainda não aceitou). */
    var needsPrompt by mutableStateOf(false)
        private set

    private fun enabled() = ::prefs.isInitialized && prefs.getBoolean(K_CONSENT, false)

    /** Chamar uma vez (MainActivity). Observa os fluxos que o app já publica; não altera nenhum deles. */
    fun start(context: Context) {
        if (started) return
        started = true
        appCtx = context.applicationContext
        prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        refreshStatus()
        scope.launch {
            AppNotificationListenerService.lastInterceptedOffer.filterNotNull().collect { o ->
                record(CalibrationEvent("offer_detected", o.appName, o.value, o.distanceKm, o.timeMinutes))
            }
        }
        scope.launch {
            AppNotificationListenerService.lastVerdict.filterNotNull().collect { v ->
                val o = AppNotificationListenerService.lastInterceptedOffer.value
                record(CalibrationEvent("card_shown", o?.appName ?: "radar", o?.value, o?.distanceKm, o?.timeMinutes,
                    verdict = v.verdict.name, isMerge = v.verdict == com.example.merge.AdvisorVerdict.MESCLAR))
            }
        }
    }

    fun record(e: CalibrationEvent) {
        if (!enabled()) return
        val json = e.toJsonOrNull() ?: return
        executor.execute {
            queue.addLast(json)
            while (queue.size > MAX_QUEUE) queue.removeFirst()
            if (queue.size >= BATCH || e.ev == "merge_accepted" || e.ev == "decision") flushNow()
        }
        // lote parcial sai em até 20 s (um único agendamento pendente por vez)
        if (!flushScheduled) {
            flushScheduled = true
            executor.schedule({ flushScheduled = false; flushNow() }, 20, TimeUnit.SECONDS)
        }
    }

    /** Tela ignorada vem em rajada; no máximo 1 por app+marcador a cada 30 s. */
    fun recordScreenIgnored(packageName: String, marker: String?) {
        if (!enabled()) return
        val key = "$packageName|$marker"
        val now = System.currentTimeMillis()
        synchronized(lastSeen) {
            if (now - (lastSeen[key] ?: 0L) < THROTTLE_MS) return
            lastSeen[key] = now
        }
        record(CalibrationEvent("screen_ignored", packageName, marker = marker))
    }

    /** Decisão do entregador. "ignorou"/"leitura_errada" só existem quando a tela oferecer esse gesto. */
    fun recordDecision(offerApp: String, decision: String, value: Double? = null, km: Double? = null,
                       isMerge: Boolean? = null, verdict: String? = null) =
        record(CalibrationEvent("decision", offerApp, value, km, null, verdict, isMerge, decision))

    fun recordMergeAccepted(sourceApps: String) = record(CalibrationEvent("merge_accepted", sourceApps, isMerge = true))

    private fun bearer(): String? = SubscriptionManager.getAuthToken()?.trim()?.takeIf { it.isNotEmpty() }

    private fun call(method: String, path: String, body: String?): Pair<Int, String>? {
        val tok = bearer() ?: return null
        return try {
            val b = Request.Builder().url(BASE + path).header("Authorization", "Bearer $tok")
            if (method == "POST") b.post((body ?: "{}").toRequestBody("application/json; charset=utf-8".toMediaType()))
            http.newCall(b.build()).execute().use { it.code to (it.body?.string() ?: "") }
        } catch (_: Exception) { null }
    }

    private fun flushNow() {
        if (!enabled() || queue.isEmpty()) return
        val batch = ArrayList<String>()
        while (batch.size < 50 && queue.isNotEmpty()) batch += queue.removeFirst()
        val res = call("POST", "/api/v1/calibration/events", "{\"events\":[${batch.joinToString(",")}]}")
        when {
            res == null -> batch.reversed().forEach { queue.addFirst(it) }          // sem rede/sessão: tenta depois
            res.first == 403 -> prefs.edit().putBoolean(K_CONSENT, false).apply()   // consentimento revogado no servidor
            res.first in 500..599 || res.first == 429 -> batch.reversed().forEach { queue.addFirst(it) }
            // 2xx enviado; 4xx (422 etc.): lote inválido é descartado, nunca reenviado
        }
        while (queue.size > MAX_QUEUE) queue.removeFirst()
    }

    /** Pergunta ao servidor se a conta é testadora e se já consentiu. Conta comum: nada acontece. */
    fun refreshStatus() {
        executor.execute {
            val r = call("GET", "/api/v1/calibration/status", null) ?: return@execute
            if (r.first != 200) return@execute
            val tester = Regex("\"tester\"\\s*:\\s*true").containsMatchIn(r.second)
            val consented = Regex("\"consented\"\\s*:\\s*true").containsMatchIn(r.second)
            prefs.edit().putBoolean(K_CONSENT, tester && consented).apply()
            needsPrompt = tester && !consented
        }
    }

    fun answerConsent(accepted: Boolean) {
        needsPrompt = false
        executor.execute {
            val r = call("POST", "/api/v1/calibration/consent", "{\"accepted\":$accepted}") ?: return@execute
            prefs.edit().putBoolean(K_CONSENT, r.first == 200 && accepted).apply()
            if (!accepted) queue.clear()
        }
    }
}

/** Aviso simples (pt-BR) exibido só para conta testadora que ainda não decidiu. */
@Composable
fun CalibrationConsentDialog() {
    if (!CalibrationTelemetry.needsPrompt) return
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Ajudar nos testes do Radar?") },
        text = {
            Column {
                Text("Sua conta está no grupo de testadores. Se você aceitar, o app envia ao Radar o que acontece nas suas corridas, para a equipe ajustar o app com casos reais.")
                Text("\nO que é enviado: o app de origem, o valor, os km e o tempo lidos na tela, o que o Radar sugeriu (inclusive mesclar), o que você fez (aceitou, recusou ou ignorou) e as telas que o app ignorou por não serem oferta.")
                Text("\nO que NÃO é enviado: nome, endereço ou telefone de cliente, nem o conteúdo das telas. Você é identificado só pelo código da sua conta.")
                Text("\nVocê pode recusar e continuar usando o app normalmente.")
            }
        },
        confirmButton = { TextButton(onClick = { CalibrationTelemetry.answerConsent(true) }) { Text("Aceito ajudar") } },
        dismissButton = { TextButton(onClick = { CalibrationTelemetry.answerConsent(false) }) { Text("Agora não") } }
    )
}
