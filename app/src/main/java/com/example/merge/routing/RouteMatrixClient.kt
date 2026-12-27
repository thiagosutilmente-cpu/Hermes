package com.example.merge.routing

import com.example.DiaryIdentity
import com.example.TechDiary
import com.example.merge.GeoPoint
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Matriz buscada no backend: durações (min) e distâncias (km) entre os pontos. */
data class FetchedMatrix(
    val points: List<GeoPoint>,
    val km: List<List<Double>>,
    val minutes: List<List<Double>>,
    /** OSRM (malha viária) ou ESTIMATE_FALLBACK (estimativa do servidor). */
    val source: String,
    val region: String?,
    val calibrationFactor: Double
)

/**
 * Cliente da matriz de tempos de rua (backend /api/v1/route-matrix, OSRM
 * auto-hospedado na VPS — nenhuma API paga). BLOQUEANTE: chamar só de thread
 * de fundo. Qualquer falha devolve null e quem chamou cai para a estimativa —
 * a matriz melhora o juiz; a ausência dela nunca trava o veredito.
 * Identidade: a mesma do diário técnico (Bearer ou aparelho+uid).
 */
object RouteMatrixClient {

    private const val BASE = "https://radar.coreclube333.com"

    private val http = OkHttpClient.Builder()
        .connectTimeout(900, TimeUnit.MILLISECONDS)
        .readTimeout(1800, TimeUnit.MILLISECONDS)
        .writeTimeout(900, TimeUnit.MILLISECONDS)
        .build()

    fun fetch(points: List<GeoPoint>): FetchedMatrix? {
        if (points.size < 2 || points.size > 16) return null
        return try {
            val identity = TechDiary.identityForUpload()
            if (identity is DiaryIdentity.None) return null
            val pts = JSONArray()
            for (p in points) {
                pts.put(JSONObject().put("lat", p.lat).put("lng", p.lng))
            }
            val body = JSONObject().put("points", pts)
            val builder = Request.Builder().url("$BASE/api/v1/route-matrix")
            if (identity is DiaryIdentity.Bearer) {
                builder.header("Authorization", "Bearer ${identity.token}")
            } else if (identity is DiaryIdentity.Device) {
                body.put("device_id", identity.deviceId)
                body.put("user_uid", identity.userUid)
            }
            val req = builder
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) return null
                val text = resp.body?.string() ?: return null
                val json = JSONObject(text)
                val source = json.optString("source", "")
                if (source != "OSRM" && source != "ESTIMATE_FALLBACK") return null
                val durations = parseMatrix(json.optJSONArray("durations_min"), points.size)
                    ?: return null
                val distances = parseMatrix(json.optJSONArray("distances_km"), points.size)
                    ?: return null
                val calib = json.optJSONObject("calibration")
                FetchedMatrix(
                    points = points,
                    km = distances,
                    minutes = durations,
                    source = source,
                    region = json.optString("region", "").ifEmpty { null },
                    calibrationFactor = calib?.optDouble("factor", 1.0) ?: 1.0
                )
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseMatrix(arr: JSONArray?, n: Int): List<List<Double>>? {
        if (arr == null || arr.length() != n) return null
        val out = ArrayList<List<Double>>(n)
        for (i in 0 until n) {
            val row = arr.optJSONArray(i) ?: return null
            if (row.length() != n) return null
            val r = ArrayList<Double>(n)
            for (j in 0 until n) {
                val v = row.optDouble(j, Double.NaN)
                if (v.isNaN()) return null
                r += v
            }
            out += r
        }
        return out
    }
}
