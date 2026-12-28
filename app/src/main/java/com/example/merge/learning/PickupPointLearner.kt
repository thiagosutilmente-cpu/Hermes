package com.example.merge.learning

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Aprendizado EM SOMBRA dos pontos de coleta (spec 28/12/2026). Puro (sem Android, sem relogio).
 * A saida NUNCA alimenta veredito/pool/advisor nesta frente: so diario e testes.
 */
enum class PinKind { ROUTE_PIN, GEOCODED }
enum class LearnedPointState { CANDIDATE, CONSOLIDATED, QUARANTINED, AMBIGUOUS, EXPIRED }

data class PickupObservation(
    val app: String,
    val nameRaw: String,
    val lat: Double, val lng: Double,
    val pinKind: PinKind,
    val orderKey: String,
    val tsMs: Long
)

data class LearnedPoint(
    val keyHash: String,
    val app: String,
    val zoneKey: String,
    val lat: Double, val lng: Double,
    val confirmations: Int,
    val distinctDays: Int,
    val dispersionM: Double,
    val state: LearnedPointState,
    val firstSeenMs: Long, val lastSeenMs: Long
)

data class LearnRecordResult(
    val point: LearnedPoint,
    val stateChanged: Boolean,
    val shadowErrM: Double?,
    val isNewPoint: Boolean
)

class PickupPointLearner {

    private data class Obs(
        val orderKey: String, val lat: Double, val lng: Double,
        val pin: PinKind, var ts: Long
    )

    private class Stats(
        val lat: Double, val lng: Double, val confirmations: Int,
        val distinctDays: Int, val dispersionM: Double, val allGeocoded: Boolean
    )

    private class KeyState(val app: String, val name: String, val zone: String, val firstSeen: Long) {
        var a = ArrayList<Obs>()
        var b = ArrayList<Obs>()
        var state = LearnedPointState.CANDIDATE
        var oldFresh = 0
        var qHist = ArrayList<Long>()
    }

    private val keys = LinkedHashMap<String, KeyState>()

    @Synchronized
    fun record(obs: PickupObservation): LearnRecordResult? {
        if (obs.app.isBlank() || obs.orderKey.isBlank()) return null
        if (!obs.lat.isFinite() || !obs.lng.isFinite()) return null
        if (obs.lat !in -90.0..90.0 || obs.lng !in -180.0..180.0) return null
        if (obs.lat == 0.0 && obs.lng == 0.0) return null
        val zone = zoneOf(obs.lat, obs.lng) ?: return null
        val name = normalizeName(obs.nameRaw)
        if (name.isEmpty()) return null
        val mapKey = mapKey(obs.app, name, zone)
        var ks = keys[mapKey]
        var isNew = false
        if (ks != null) {
            refresh(ks, obs.tsMs)
            if (ks.state == LearnedPointState.EXPIRED) { keys.remove(mapKey); ks = null }
        }
        if (ks == null) {
            ks = KeyState(obs.app, name, zone, obs.tsMs)
            keys[mapKey] = ks
            isNew = true
        }
        val prev = if (isNew) null else ks.state
        val o = Obs(obs.orderKey, obs.lat, obs.lng, obs.pinKind, obs.tsMs)

        // Repeticao do mesmo pedido: so renova lastSeen; nao conta, nao move, sem amostra de erro.
        val dup = ks.a.firstOrNull { it.orderKey == o.orderKey } ?: ks.b.firstOrNull { it.orderKey == o.orderKey }
        if (dup != null) {
            dup.ts = max(dup.ts, o.ts)
            return LearnRecordResult(toPoint(ks), false, null, false)
        }

        var shadow: Double? = null
        if (prev == LearnedPointState.CONSOLIDATED) {
            val c = stats(ks.a)
            shadow = haversineM(c.lat, c.lng, o.lat, o.lng)
        }

        when (ks.state) {
            LearnedPointState.CANDIDATE -> applyCandidate(ks, o)
            LearnedPointState.CONSOLIDATED -> applyConsolidated(ks, o)
            LearnedPointState.QUARANTINED -> applyQuarantined(ks, o)
            LearnedPointState.AMBIGUOUS -> applyAmbiguous(ks, o)
            LearnedPointState.EXPIRED -> Unit
        }
        return LearnRecordResult(toPoint(ks), prev != ks.state, shadow, isNew)
    }

    @Synchronized
    fun pointFor(app: String, nameRaw: String, zoneKey: String, nowMs: Long): LearnedPoint? {
        val ks = keys[mapKey(app, normalizeName(nameRaw), zoneKey)] ?: return null
        refresh(ks, nowMs)
        if (ks.state == LearnedPointState.EXPIRED) return null
        return toPoint(ks)
    }

    @Synchronized
    fun allPoints(nowMs: Long): List<LearnedPoint> =
        keys.values.map { refresh(it, nowMs); toPoint(it) }

    /**
     * Extra (fiacao do diario): pontos cuja expiracao ocorreu entre a ultima varredura e [nowMs].
     * Cada ponto e devolvido UMA vez (depois fica marcado EXPIRED ate uma leitura nova recria-lo).
     */
    @Synchronized
    fun sweepExpired(nowMs: Long): List<LearnedPoint> {
        val out = ArrayList<LearnedPoint>()
        for (ks in keys.values) {
            if (ks.state == LearnedPointState.EXPIRED) continue
            refresh(ks, nowMs)
            if (ks.state == LearnedPointState.EXPIRED) out += toPoint(ks)
        }
        return out
    }

    // ---------------------------------------------------------------- estados

    private fun applyCandidate(ks: KeyState, o: Obs) {
        if (ks.a.isEmpty()) ks.a.add(o)
        else {
            val c = stats(ks.a)
            if (haversineM(c.lat, c.lng, o.lat, o.lng) <= RIVAL_M) ks.a.add(o) else ks.b.add(o)
        }
        if (ks.b.isNotEmpty() && stats(ks.b).confirmations > stats(ks.a).confirmations) {
            val t = ks.a; ks.a = ks.b; ks.b = t
        }
        if (ks.b.isNotEmpty()) {
            val sa = stats(ks.a); val sb = stats(ks.b)
            if (sa.confirmations >= 2 && sb.confirmations >= 2 &&
                haversineM(sa.lat, sa.lng, sb.lat, sb.lng) > RIVAL_M
            ) { ks.state = LearnedPointState.AMBIGUOUS; return }
        }
        ks.state = if (consolidates(stats(ks.a))) LearnedPointState.CONSOLIDATED else LearnedPointState.CANDIDATE
    }

    private fun applyConsolidated(ks: KeyState, o: Obs) {
        val c = stats(ks.a)
        val d = haversineM(c.lat, c.lng, o.lat, o.lng)
        if (d > RIVAL_M) { enterQuarantine(ks, o.ts, listOf(o)); return }
        ks.a.add(o)
        if (ks.a.size >= 5) {
            val cc = c // centroide consolidado ANTES desta observacao (a mediana do cluster misto se desloca)
            val last5 = ks.a.takeLast(5)
            val dist = last5.map { haversineM(cc.lat, cc.lng, it.lat, it.lng) }
            if (median(dist) > DRIFT_M && dist.all { it <= RIVAL_M }) {
                val seeds = last5.filterIndexed { i, _ -> dist[i] > DRIFT_M }
                ks.a.removeAll(seeds.toSet())
                enterQuarantine(ks, o.ts, seeds)
                return
            }
        }
        ks.state = if (consolidates(stats(ks.a))) LearnedPointState.CONSOLIDATED else LearnedPointState.CANDIDATE
    }

    private fun enterQuarantine(ks: KeyState, ts: Long, seeds: List<Obs>) {
        val repeat = ks.qHist.any { ts - it <= THIRTY_DAYS_MS }
        ks.qHist.add(ts)
        ks.b = ArrayList(seeds)
        ks.oldFresh = 0
        ks.state = if (repeat) LearnedPointState.AMBIGUOUS else LearnedPointState.QUARANTINED
    }

    private fun applyQuarantined(ks: KeyState, o: Obs) {
        val c = stats(ks.a)
        if (haversineM(c.lat, c.lng, o.lat, o.lng) < FRESH_OLD_M) {
            ks.a.add(o)
            ks.oldFresh++
            if (ks.oldFresh >= 2) {
                ks.b = ArrayList(); ks.oldFresh = 0
                ks.state = LearnedPointState.CONSOLIDATED
            }
            return
        }
        ks.b.add(o)
        if (consolidates(stats(ks.b))) {
            ks.a = ks.b; ks.b = ArrayList(); ks.oldFresh = 0
            ks.state = LearnedPointState.CONSOLIDATED
        }
    }

    private fun applyAmbiguous(ks: KeyState, o: Obs) {
        val c = stats(ks.a)
        if (ks.a.isEmpty() || haversineM(c.lat, c.lng, o.lat, o.lng) <= RIVAL_M) ks.a.add(o) else ks.b.add(o)
    }

    /** Janela de 90 dias, morte de cluster e expiracao, avaliadas em [nowMs]. */
    private fun refresh(ks: KeyState, nowMs: Long) {
        if (ks.state == LearnedPointState.EXPIRED) return
        ks.a.removeAll { nowMs - it.ts > WINDOW_MS }
        ks.b.removeAll { nowMs - it.ts > WINDOW_MS }
        if (ks.a.isEmpty() && ks.b.isEmpty()) { ks.state = LearnedPointState.EXPIRED; return }
        if (ks.a.isEmpty()) { ks.a = ks.b; ks.b = ArrayList(); renormal(ks); return }
        if (ks.b.isEmpty() && (ks.state == LearnedPointState.AMBIGUOUS || ks.state == LearnedPointState.QUARANTINED)) {
            ks.oldFresh = 0
            renormal(ks)
            return
        }
        if (ks.state == LearnedPointState.CONSOLIDATED && !consolidates(stats(ks.a))) {
            ks.state = LearnedPointState.CANDIDATE
        }
    }

    private fun renormal(ks: KeyState) {
        ks.state = if (consolidates(stats(ks.a))) LearnedPointState.CONSOLIDATED else LearnedPointState.CANDIDATE
    }

    // ---------------------------------------------------------------- estatistica

    private fun consolidates(s: Stats): Boolean {
        val need = if (s.allGeocoded) 5 else 3
        return s.confirmations >= need && s.distinctDays >= 2 && s.dispersionM <= MAX_DISPERSION_M
    }

    private fun stats(list: List<Obs>): Stats {
        if (list.isEmpty()) return Stats(0.0, 0.0, 0, 0, 0.0, false)
        val mLat = median(list.map { it.lat }); val mLng = median(list.map { it.lng })
        val d = list.map { haversineM(mLat, mLng, it.lat, it.lng) }
        val mad = median(d)
        val thr = min(MAX_DISPERSION_M, max(3.0 * 1.4826 * mad, 50.0))
        var inl = list.filterIndexed { i, _ -> d[i] <= thr }
        if (inl.isEmpty()) inl = list
        val cLat = median(inl.map { it.lat }); val cLng = median(inl.map { it.lng })
        val disp = inl.maxOf { haversineM(cLat, cLng, it.lat, it.lng) }
        val days = inl.map { Math.floorDiv(it.ts - BRT_OFFSET_MS, DAY_MS) }.toSet().size
        return Stats(cLat, cLng, inl.map { it.orderKey }.toSet().size, days, disp, inl.none { it.pin == PinKind.ROUTE_PIN })
    }

    private fun toPoint(ks: KeyState): LearnedPoint {
        val s = stats(ks.a)
        val last = (ks.a + ks.b).maxOfOrNull { it.ts } ?: ks.firstSeen
        return LearnedPoint(
            keyHash = keyHash(ks.app, ks.name, ks.zone), app = ks.app, zoneKey = ks.zone,
            lat = s.lat, lng = s.lng, confirmations = s.confirmations, distinctDays = s.distinctDays,
            dispersionM = s.dispersionM, state = ks.state,
            firstSeenMs = ks.firstSeen, lastSeenMs = last
        )
    }

    // ---------------------------------------------------------------- persistencia

    @Synchronized
    fun snapshot(): String {
        val sb = StringBuilder("V1\n")
        for (ks in keys.values) {
            sb.append("K\t").append(hex(ks.app)).append('\t').append(hex(ks.name)).append('\t')
                .append(ks.zone).append('\t').append(ks.state.name).append('\t')
                .append(ks.firstSeen).append('\t').append(ks.oldFresh).append('\t')
                .append(ks.qHist.joinToString(",")).append('\n')
            for (o in ks.a) obsLine(sb, 'A', o)
            for (o in ks.b) obsLine(sb, 'B', o)
        }
        return sb.toString()
    }

    private fun obsLine(sb: StringBuilder, tag: Char, o: Obs) {
        sb.append(tag).append('\t').append(hex(o.orderKey)).append('\t')
            .append(o.lat.toRawBits()).append('\t').append(o.lng.toRawBits()).append('\t')
            .append(o.pin.name).append('\t').append(o.ts).append('\n')
    }

    @Synchronized
    fun restore(snapshot: String) {
        keys.clear()
        try {
            val lines = snapshot.lines().filter { it.isNotEmpty() }
            if (lines.isEmpty() || lines[0] != "V1") return
            val parsed = LinkedHashMap<String, KeyState>()
            var cur: KeyState? = null
            for (line in lines.drop(1)) {
                val f = line.split('\t')
                when (f[0]) {
                    "K" -> {
                        val ks = KeyState(unhex(f[1]), unhex(f[2]), f[3], f[5].toLong())
                        ks.state = LearnedPointState.valueOf(f[4])
                        ks.oldFresh = f[6].toInt()
                        ks.qHist = ArrayList(if (f.size > 7 && f[7].isNotEmpty()) f[7].split(',').map { it.toLong() } else emptyList())
                        parsed[mapKey(ks.app, ks.name, ks.zone)] = ks
                        cur = ks
                    }
                    "A", "B" -> {
                        val ks = cur ?: throw IllegalStateException("obs sem chave")
                        val o = Obs(
                            unhex(f[1]), Double.fromBits(f[2].toLong()), Double.fromBits(f[3].toLong()),
                            PinKind.valueOf(f[4]), f[5].toLong()
                        )
                        if (!o.lat.isFinite() || !o.lng.isFinite()) throw IllegalStateException("coord")
                        if (f[0] == "A") ks.a.add(o) else ks.b.add(o)
                    }
                    else -> throw IllegalStateException("linha")
                }
            }
            keys.putAll(parsed)
        } catch (_: Throwable) {
            keys.clear()
        }
    }

    companion object {
        private const val RIVAL_M = 300.0
        private const val DRIFT_M = 100.0
        private const val FRESH_OLD_M = 150.0
        private const val MAX_DISPERSION_M = 150.0
        private const val DAY_MS = 86_400_000L
        private const val WINDOW_MS = 90 * DAY_MS
        private const val THIRTY_DAYS_MS = 30 * DAY_MS
        // America/Sao_Paulo sem horario de verao desde 2019: UTC-3 fixo.
        private const val BRT_OFFSET_MS = -3 * 3_600_000L

        fun normalizeName(raw: String): String =
            Normalizer.normalize(raw.trim().replace(Regex("\\s+"), " "), Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .lowercase(Locale.ROOT)
                .trim()

        /** Zona grossa da chave (0,05 grau, ~5,5 km). Independente do ZoneCell fino do diario. */
        fun zoneOf(lat: Double, lng: Double): String? {
            if (!lat.isFinite() || !lng.isFinite()) return null
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
            if (lat == 0.0 && lng == 0.0) return null
            val ix = Math.floor((lat + 90.0) * 20.0).toInt()
            val iy = Math.floor((lng + 180.0) * 20.0).toInt()
            return "z${ix}x${iy}"
        }

        private fun mapKey(app: String, name: String, zone: String) = "$app|$name|$zone"

        fun keyHash(app: String, nameNorm: String, zoneKey: String): String {
            val d = MessageDigest.getInstance("SHA-256")
                .digest("$app|$nameNorm|$zoneKey".toByteArray(Charsets.UTF_8))
            return d.joinToString("") { "%02x".format(it) }.substring(0, 24)
        }

        fun haversineM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6_371_000.0
            val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
            val dp = p2 - p1; val dl = Math.toRadians(lng2 - lng1)
            val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
            return 2 * r * asin(min(1.0, sqrt(h)))
        }

        private fun median(v: List<Double>): Double {
            val s = v.sorted(); val n = s.size
            return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
        }

        private fun hex(s: String) = s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
        private fun unhex(h: String): String {
            val b = ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            return String(b, Charsets.UTF_8)
        }
    }
}
