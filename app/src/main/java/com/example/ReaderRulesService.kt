package com.example

import android.content.Context
import android.content.SharedPreferences
import com.example.merge.ListScreenFacade
import com.example.merge.ListScreenRead99
import com.example.merge.ListScreenReadIfood
import com.example.merge.MiniJson
import com.example.merge.ReaderRulesCodec
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Regras remotas do leitor (build 3.2.5; multi-app no 3.2.6): baixa o
 * documento de regras de CADA app (99 e iFood) do servidor, valida com o
 * [ReaderRulesCodec] e aplica na fachada daquele app ([ListScreenRead99] /
 * [ListScreenReadIfood]). É a peça que transforma "o app de entrega mudou o
 * layout" em correção de minutos (regra nova no servidor) em vez de APK novo.
 *
 * Cada app tem cache e ciclo PRÓPRIOS: a regra de um app nunca encosta na
 * fachada do outro, e a falha de um não derruba o outro.
 *
 * Fallbacks, todos para a regra EMBUTIDA daquele app (comportamento
 * idêntico ao de hoje):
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
    private const val CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val FETCH_PERIOD_HOURS = 6L

    /** Um app servido pelo endpoint de regras, com sua fachada e seu cache. */
    private class Target(
        val appKey: String,
        val facade: ListScreenFacade,
        val responseKey: String,
        val fetchedAtKey: String
    )

    private val targets: List<Target> by lazy {
        listOf(
            // 99 mantém as chaves de cache originais da 3.2.5 (continuidade).
            Target(
                appKey = "99",
                facade = ListScreenRead99.facade,
                responseKey = "last_response_body",
                fetchedAtKey = "last_fetched_at_ms"
            ),
            Target(
                appKey = "ifood",
                facade = ListScreenReadIfood.facade,
                responseKey = "last_response_body_ifood",
                fetchedAtKey = "last_fetched_at_ms_ifood"
            )
        )
    }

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
        for (target in targets) {
            try {
                val body = prefs.getString(target.responseKey, null)
                val fetchedAt = prefs.getLong(target.fetchedAtKey, 0L)
                if (body != null && System.currentTimeMillis() - fetchedAt <= CACHE_TTL_MS) {
                    processResponse(target, body, fromCache = true)
                }
            } catch (_: Throwable) {}
        }
        // 2) Rede: primeira checagem logo após abrir; depois, periódica.
        executor.scheduleWithFixedDelay(
            { try { fetchAll() } catch (_: Throwable) {} },
            3, FETCH_PERIOD_HOURS * 3600, TimeUnit.SECONDS
        )
    }

    private fun fetchAll() {
        for (target in targets) {
            try { fetchNow(target) } catch (_: Throwable) {}
        }
    }

    private fun fetchNow(target: Target) {
        if (!started) return
        // Mesma identidade do diario: token de conta OU identidade do aparelho
        // (a regra remota tinha o mesmo defeito do diario: nunca era buscada
        // em aparelho trial/gratis, que nao tem token de conta).
        // Sem nenhuma das duas: fica na regra atual (embutida/cache).
        val identity = try { TechDiary.identityForUpload() } catch (_: Throwable) { DiaryIdentity.None }
        if (identity is DiaryIdentity.None) return
        val since = if (target.facade.source == ListScreenFacade.Source.REMOTE) {
            target.facade.activeRulesVersion()
        } else {
            ""
        }
        var url = "$BASE/api/v1/reader-rules?app=${target.appKey}&since=" +
            URLEncoder.encode(since, "UTF-8")
        if (identity is DiaryIdentity.Device) {
            url += "&deviceId=" + URLEncoder.encode(identity.deviceId, "UTF-8") +
                "&userUid=" + URLEncoder.encode(identity.userUid, "UTF-8")
        }
        val code: Int
        val body: String
        try {
            val reqBuilder = Request.Builder().url(url).get()
            if (identity is DiaryIdentity.Bearer) {
                reqBuilder.header("Authorization", "Bearer ${identity.token}")
            }
            val req = reqBuilder.build()
            http.newCall(req).execute().use { resp ->
                code = resp.code
                body = resp.body?.string() ?: ""
            }
        } catch (_: Exception) {
            return // sem rede/servidor: regra atual segue valendo
        }
        if (code !in 200..299 || body.isBlank()) return
        processResponse(target, body, fromCache = false)
    }

    /**
     * Aplica uma resposta do endpoint (rede ou cache) NA FACHADA DO APP CERTO.
     * Formatos:
     * - {"revoked": true, "version": ...} => kill switch: volta à embutida.
     * - {"unchanged": true, "version": ...} => nada muda; só renova o cache.
     * - {"doc": {...}} => valida e instala; inválido => rejeita e registra.
     */
    private fun processResponse(target: Target, body: String, fromCache: Boolean) {
        val root = MiniJson.parse(body) as? Map<*, *> ?: run {
            if (!fromCache) TechDiary.recordRulesRejected(TechDiaryCodes.REASON_RULES_RESPONSE)
            return
        }
        if (root["revoked"] == true) {
            target.facade.useBuiltin()
            prefs.edit().remove(target.responseKey)
                .putLong(target.fetchedAtKey, System.currentTimeMillis()).apply()
            TechDiary.recordRulesApplied("embutida")
            return
        }
        if (root["unchanged"] == true) {
            if (!fromCache) {
                prefs.edit().putLong(target.fetchedAtKey, System.currentTimeMillis()).apply()
            }
            return
        }
        val doc = root["doc"] ?: run {
            if (!fromCache) TechDiary.recordRulesRejected(TechDiaryCodes.REASON_RULES_RESPONSE)
            return
        }
        val rules = ReaderRulesCodec.fromValue(doc, expectedApp = target.appKey)
        if (rules == null) {
            // Documento fora do esquema: descarta por inteiro, registra e segue.
            TechDiary.recordRulesRejected(TechDiaryCodes.REASON_RULES_SCHEMA)
            return
        }
        if (rules.revoked) {
            target.facade.useBuiltin()
            prefs.edit().remove(target.responseKey)
                .putLong(target.fetchedAtKey, System.currentTimeMillis()).apply()
            TechDiary.recordRulesApplied("embutida")
            return
        }
        if (target.facade.installRemote(rules)) {
            prefs.edit()
                .putString(target.responseKey, body)
                .putLong(target.fetchedAtKey, System.currentTimeMillis())
                .apply()
            TechDiary.recordRulesApplied(rules.version)
        }
    }
}
