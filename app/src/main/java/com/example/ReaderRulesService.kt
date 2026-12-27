package com.example

import android.content.Context
import android.content.SharedPreferences
import com.example.merge.ListScreenRead99
import com.example.merge.MiniJson
import com.example.merge.ReaderRulesCodec
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Regras remotas do leitor (build 3.2.5): baixa o documento de regras da 99 do
 * servidor, valida com o [ReaderRulesCodec] e aplica na fachada
 * [ListScreenRead99]. É a peça que transforma "a 99 mudou o layout" em
 * correção de minutos (regra nova no servidor) em vez de APK novo.
 *
 * Fallbacks, todos para a regra EMBUTIDA (comportamento idêntico ao de hoje):
 * - sem conta logada, sem rede, servidor fora, resposta inválida, documento
 *   fora do esquema, cache vencido;
 * - kill switch: servidor marca a regra vigente como revogada => o app
 *   descarta a remota e volta à embutida na mesma checagem.
 *
 * O conteúdo da regra NUNCA é executado: são só textos e padrões comparados
 * pelo leitor. Cada aplicação/rejeição relevante vai ao diário técnico.
 */
object ReaderRulesService {
    private const val BASE = "https://radar.coreclube333.com"
    private const val PREFS = "reader_rules_prefs"
    private const val K_RESPONSE = "last_response_body"
    private const val K_FETCHED_AT = "last_fetched_at_ms"
    private const val CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val FETCH_PERIOD_HOURS = 6L

    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "reader-rules").apply { isDaemon = true }
    }
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    @Volatile private var started = false
    private lateinit var prefs: SharedPreferences

    fun start(context: Context) {
        if (started) return
        started = true
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // 1) Cache local dentro da validade: aplica já, antes de qualquer rede.
        try {
            val body = prefs.getString(K_RESPONSE, null)
            val fetchedAt = prefs.getLong(K_FETCHED_AT, 0L)
            if (body != null && System.currentTimeMillis() - fetchedAt <= CACHE_TTL_MS) {
                processResponse(body, fromCache = true)
            }
        } catch (_: Throwable) {}
        // 2) Rede: primeira checagem logo após abrir; depois, periódica.
        executor.scheduleWithFixedDelay(
            { try { fetchNow() } catch (_: Throwable) {} },
            3, FETCH_PERIOD_HOURS * 3600, TimeUnit.SECONDS
        )
    }

    private fun fetchNow() {
        if (!started) return
        val token = try {
            SubscriptionManager.getAuthToken()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Throwable) { null } ?: return // sem sessão: fica na regra atual
        val since = if (ListScreenRead99.source == ListScreenRead99.Source.REMOTE) {
            ListScreenRead99.activeRulesVersion()
        } else {
            ""
        }
        val url = "$BASE/api/v1/reader-rules?app=99&since=" +
            URLEncoder.encode(since, "UTF-8")
        val code: Int
        val body: String
        try {
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { resp ->
                code = resp.code
                body = resp.body?.string() ?: ""
            }
        } catch (_: Exception) {
            return // sem rede/servidor: regra atual segue valendo
        }
        if (code !in 200..299 || body.isBlank()) return
        processResponse(body, fromCache = false)
    }

    /**
     * Aplica uma resposta do endpoint (rede ou cache). Formatos:
     * - {"revoked": true, "version": ...} => kill switch: volta à embutida.
     * - {"unchanged": true, "version": ...} => nada muda; só renova o cache.
     * - {"doc": {...}} => valida e instala; inválido => rejeita e registra.
     */
    private fun processResponse(body: String, fromCache: Boolean) {
        val root = MiniJson.parse(body) as? Map<*, *> ?: run {
            if (!fromCache) TechDiary.recordRulesRejected(TechDiaryCodes.REASON_RULES_RESPONSE)
            return
        }
        if (root["revoked"] == true) {
            ListScreenRead99.useBuiltin()
            prefs.edit().remove(K_RESPONSE).putLong(K_FETCHED_AT, System.currentTimeMillis()).apply()
            TechDiary.recordRulesApplied("embutida")
            return
        }
        if (root["unchanged"] == true) {
            if (!fromCache) {
                prefs.edit().putLong(K_FETCHED_AT, System.currentTimeMillis()).apply()
            }
            return
        }
        val doc = root["doc"] ?: run {
            if (!fromCache) TechDiary.recordRulesRejected(TechDiaryCodes.REASON_RULES_RESPONSE)
            return
        }
        val rules = ReaderRulesCodec.fromValue(doc, expectedApp = "99")
        if (rules == null) {
            // Documento fora do esquema: descarta por inteiro, registra e segue.
            TechDiary.recordRulesRejected(TechDiaryCodes.REASON_RULES_SCHEMA)
            return
        }
        if (rules.revoked) {
            ListScreenRead99.useBuiltin()
            prefs.edit().remove(K_RESPONSE).putLong(K_FETCHED_AT, System.currentTimeMillis()).apply()
            TechDiary.recordRulesApplied("embutida")
            return
        }
        if (ListScreenRead99.installRemote(rules)) {
            prefs.edit()
                .putString(K_RESPONSE, body)
                .putLong(K_FETCHED_AT, System.currentTimeMillis())
                .apply()
            TechDiary.recordRulesApplied(rules.version)
        }
    }
}
