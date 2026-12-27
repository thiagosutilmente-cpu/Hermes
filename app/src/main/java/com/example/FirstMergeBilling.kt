package com.example

import android.content.Context
import com.example.merge.FirstMergeBillingClient
import com.example.merge.FirstMergeResult
import com.example.merge.FirstMergeTransport
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import java.util.concurrent.TimeUnit

/** Cola Android do gatilho de cobrança (E5). Tudo em thread de fundo; nunca bloqueia nem cobra. */
object FirstMergeBilling {
    private const val BASE = "https://radar.coreclube333.com"
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "first-merge").apply { isDaemon = true } }
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).writeTimeout(8, TimeUnit.SECONDS).build()

    private val transport = FirstMergeTransport { method, path, body ->
        val b = Request.Builder().url(BASE + path)
        if (method == "POST") b.post((body ?: "{}").toRequestBody("application/json; charset=utf-8".toMediaType()))
        http.newCall(b.build()).execute().use { it.code to (it.body?.string() ?: "") }
    }
    private val client = FirstMergeBillingClient(transport)

    private fun ids(context: Context): Pair<String, String> {
        val dev = SubscriptionManager.getStableDeviceFingerprint(context)
        val uid = try { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty() } catch (_: Throwable) { "" }
        return dev to uid
    }

    /** Registra no servidor que esta mesclagem foi aceita (no Radar, pelo entregador). Fire-and-forget. */
    fun registerAccepted(context: Context, comboId: String, onResult: (FirstMergeResult) -> Unit = {}) {
        val app = context.applicationContext
        executor.execute {
            val (dev, uid) = try { ids(app) } catch (_: Throwable) { onResult(FirstMergeResult.Unknown("sem id")); return@execute }
            onResult(client.registerAccepted(dev, uid, comboId))
        }
    }

    suspend fun statusAwait(context: Context): FirstMergeResult =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            status(context) { r -> if (cont.isActive) cont.resume(r) }
        }

    fun status(context: Context, onResult: (FirstMergeResult) -> Unit) {
        val app = context.applicationContext
        executor.execute {
            val (dev, uid) = try { ids(app) } catch (_: Throwable) { onResult(FirstMergeResult.Unknown("sem id")); return@execute }
            onResult(client.status(dev, uid))
        }
    }
}
