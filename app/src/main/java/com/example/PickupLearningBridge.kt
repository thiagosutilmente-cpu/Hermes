package com.example

import android.content.Context
import com.example.merge.learning.LearnedPointState
import com.example.merge.learning.PickupObservation
import com.example.merge.learning.PickupPointLearner
import com.example.merge.learning.PinKind
import java.io.File
import java.security.MessageDigest
import java.text.Normalizer
import java.util.UUID

/**
 * Fiacao do aprendizado em SOMBRA dos pontos de coleta (28/12/2026). SOMENTE LEITURA:
 * recebe o que a rota viva ja leu, nunca altera a rota e nunca lanca excecao para o chamador.
 * A saida vai SO para o diario (hash, zona, contagens, distancias). Nenhum veredito le isto.
 */
object PickupLearningBridge {
    private const val FILE_NAME = "pickup_learner.snap"
    private const val MEMO_TTL_MS = 15 * 60_000L
    private const val MEMO_MAX = 64

    private val learner = PickupPointLearner()
    private val lock = Any()
    @Volatile private var loaded = false
    @Volatile private var sessionNonce = UUID.randomUUID().toString()

    private class Card(val name: String, val ts: Long)
    private val cards = LinkedHashMap<String, Card>()

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

    private fun sha(s: String): String = MessageDigest.getInstance("SHA-256")
        .digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.substring(0, 24)

    /** Guarda nome do cartao por (pacote, endereco de coleta do cartao) para casar com a rota pos-aceite. */
    fun rememberCards(offers: List<ScreenPoolOffer>) {
        try {
            val now = System.currentTimeMillis()
            synchronized(lock) {
                for (o in offers) {
                    if (o.restaurantName.isBlank() || o.pickupAddress.isBlank()) continue
                    cards["${o.packageName}|${norm(o.pickupAddress)}"] = Card(o.restaurantName, now)
                }
                cards.entries.removeAll { now - it.value.ts > MEMO_TTL_MS }
                while (cards.size > MEMO_MAX) cards.remove(cards.keys.first())
            }
        } catch (_: Throwable) {}
    }

    /**
     * Uma coleta pos-aceite foi lida ([pickupAddress] completo) e resolvida em [lat]/[lng].
     * [routePinPublished] = o ponto e o da parada publicada na rota viva. Sem nome de cartao casado,
     * nao ha observacao (nunca aprender de nome solto).
     */
    fun onPickupResolved(
        context: Context, packageName: String, pickupAddress: String,
        lat: Double, lng: Double, routePinPublished: Boolean, routeGeneration: Int
    ) {
        try {
            val name = synchronized(lock) {
                cards["$packageName|${norm(pickupAddress)}"]?.name
            } ?: return
            ensureLoaded(context)
            val orderKey = sha("$packageName|${PickupPointLearner.normalizeName(name)}|${sha(norm(pickupAddress))}|$routeGeneration|$sessionNonce")
            val now = System.currentTimeMillis()
            val res = synchronized(lock) {
                val r = learner.record(
                    PickupObservation(
                        app = packageName, nameRaw = name, lat = lat, lng = lng,
                        pinKind = if (routePinPublished) PinKind.ROUTE_PIN else PinKind.GEOCODED,
                        orderKey = orderKey, tsMs = now
                    )
                ) ?: return
                val expired = learner.sweepExpired(now)
                persist(context)
                Pair(r, expired)
            }
            val (r, expired) = res
            val p = r.point
            r.shadowErrM?.let {
                TechDiary.recordLearnShadowCheck(
                    p.app, p.zoneKey, p.keyHash, it, p.confirmations, p.dispersionM
                )
            }
            if (r.stateChanged) emitState(p.app, p.zoneKey, p.keyHash, p.state, p.confirmations, p.distinctDays, p.dispersionM)
            for (e in expired) emitState(e.app, e.zoneKey, e.keyHash, e.state, e.confirmations, e.distinctDays, e.dispersionM)
        } catch (_: Throwable) { /* passageiro silencioso */ }
    }

    private fun emitState(app: String, zone: String, hash: String, st: LearnedPointState, c: Int, d: Int, disp: Double) {
        val reason = when (st) {
            LearnedPointState.CANDIDATE -> TechDiaryCodes.LEARN_CANDIDATE
            LearnedPointState.CONSOLIDATED -> TechDiaryCodes.LEARN_CONSOLIDATED
            LearnedPointState.QUARANTINED -> TechDiaryCodes.LEARN_QUARANTINED
            LearnedPointState.AMBIGUOUS -> TechDiaryCodes.LEARN_AMBIGUOUS
            LearnedPointState.EXPIRED -> TechDiaryCodes.LEARN_EXPIRED
        }
        TechDiary.recordLearnPointState(app, zone, hash, reason, c, d, disp)
    }

    private fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            try {
                val f = File(context.applicationContext.filesDir, FILE_NAME)
                if (f.exists()) learner.restore(f.readText())
            } catch (_: Throwable) {}
            loaded = true
        }
    }

    private fun persist(context: Context) {
        try {
            val dir = context.applicationContext.filesDir
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(learner.snapshot())
            tmp.renameTo(File(dir, FILE_NAME))
        } catch (_: Throwable) {}
    }
}
