package com.example.merge.routing

import com.example.DiaryIdentity
import com.example.TechDiary
import com.example.merge.GeoPoint
import com.example.merge.StopType
import com.example.merge.exact.ExactRequest
import com.example.merge.exact.ExactVerdict
import com.example.merge.exact.LegProvider
import com.example.merge.exact.TableLegProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * CALIBRAÇÃO DA MATRIZ (parte 3): pares tempo-estimado × tempo-real.
 *
 * O lado ESTIMADO nasce aqui: a cada MERGE julgado com matriz, as pernas da
 * sequência vencedora guardam (ref_id, de, para, segundos estimados, hora).
 * O lado REAL entra por [recordRealized] quando o campo produzir a duração
 * realizada da mesma perna (leitura de tela da chegada / confirmação da
 * coreografia); com os dois lados, o par sobe para o backend
 * (POST /api/v1/calibration/pairs), que corrige a matriz por zona/hora.
 *
 * Estado honesto: hoje NENHUM produtor de tempo real chama [recordRealized]
 * — ele nasce com a Fase 2 (GPS) e com os timestamps de chegada das leituras
 * de lista. A ingestão no servidor está pronta e testada; o fator só se move
 * com volume real (mínimo de amostras por escopo, no servidor).
 */
object CalibrationReporter {

    private data class Estimate(val estSeconds: Double, val hourBucket: Int, val atMs: Long)

    private val estimates = ConcurrentHashMap<String, Estimate>()
    private const val MAX_ESTIMATES = 512
    private const val ESTIMATE_TTL_MS = 6 * 60 * 60_000L

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "calibration-report").apply { isDaemon = true }
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .build()

    private fun legKey(refId: String, from: GeoPoint, to: GeoPoint): String =
        "$refId|${TableLegProvider.key(from, to)}"

    /** Guarda o lado estimado das pernas da sequência vencedora de um MERGE. */
    fun recordEstimates(request: ExactRequest, verdict: ExactVerdict, provider: LegProvider) {
        try {
            val refId = verdict.acceptedCandidateIds.firstOrNull() ?: return
            val points = HashMap<String, GeoPoint>()
            for (s in request.routeStops) points["${s.orderId}:${s.type}"] = s.point
            for (c in request.candidates) {
                c.pickupPoint.value?.let { points["${c.orderId}:${StopType.PICKUP}"] = it }
                c.dropoffPoint.value?.let { points["${c.orderId}:${StopType.DROPOFF}"] = it }
            }
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            var cur = request.position
            val now = System.currentTimeMillis()
            for (ref in verdict.chosenSequence) {
                val next = points["${ref.orderId}:${ref.type}"] ?: continue
                val estSec = provider.leg(cur, next).minutes * 60.0
                if (estSec.isFinite() && estSec > 0.0) {
                    if (estimates.size >= MAX_ESTIMATES) estimates.clear()
                    estimates[legKey(refId, cur, next)] = Estimate(estSec, hour, now)
                }
                cur = next
            }
        } catch (_: Throwable) {
            // Calibração nunca pode derrubar o veredito.
        }
    }

    /**
     * Lado real de uma perna: se houver estimado guardado para o mesmo
     * (ref_id, de, para), o par é enviado ao backend e o estimado é consumido.
     * Devolve true quando um par foi de fato formado e enfileirado.
     */
    fun recordRealized(refId: String, from: GeoPoint, to: GeoPoint, realSeconds: Double): Boolean {
        val key = legKey(refId, from, to)
        val est = estimates.remove(key) ?: return false
        if (System.currentTimeMillis() - est.atMs > ESTIMATE_TTL_MS) return false
        if (!realSeconds.isFinite() || realSeconds <= 0.0) return false
        val pair = JSONObject()
            .put("ref_id", refId)
            .put("from_lat", from.lat).put("from_lng", from.lng)
            .put("to_lat", to.lat).put("to_lng", to.lng)
            .put("est_seconds", est.estSeconds)
            .put("real_seconds", realSeconds)
            .put("hour_bucket", est.hourBucket)
            .put("ts_ms", System.currentTimeMillis())
        try {
            executor.execute { upload(pair) }
        } catch (_: Throwable) {
            return false
        }
        return true
    }

    private fun upload(pair: JSONObject) {
        try {
            val identity = TechDiary.identityForUpload()
            if (identity is DiaryIdentity.None) return
            val body = JSONObject().put("pairs", JSONArray().put(pair))
            val builder = Request.Builder()
                .url("https://radar.coreclube333.com/api/v1/calibration/pairs")
            if (identity is DiaryIdentity.Bearer) {
                builder.header("Authorization", "Bearer ${identity.token}")
            } else if (identity is DiaryIdentity.Device) {
                body.put("device_id", identity.deviceId)
                body.put("user_uid", identity.userUid)
            }
            val req = builder
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp -> resp.body?.string() }
        } catch (_: Throwable) {
            // Sem rede, o par se perde: calibração é estatística, não transação.
        }
    }
}
