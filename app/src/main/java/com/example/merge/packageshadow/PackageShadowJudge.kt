package com.example.merge.packageshadow

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Radar — Mesclagem de PACOTES, trilha no app em SOMBRA (spec v2.1).
 *
 * Autorizacao: ordem do dono 30/12/2026 ~09:07, clausula gravada nos dois
 * guardas da VPS em 30/12/2026 (backup+sha256) ANTES desta escrita
 * (marcador "TRILHA NO APP EM SOMBRA (30/12 09:07)").
 *
 * Porte fiel do modulo revisado /root/seeding-tools/package_shadow_judge.py
 * (sha 7df7ee0e..., suites 14/14 + 16/16 + probes 7/7 na revisao tecnica
 * independente de 30/12/2026). SOMBRA ESTRITA: nenhum veredito daqui chega
 * a tela do entregador; o juiz de producao NAO importa este pacote; o unico
 * consumo autorizado e o registro no diario tecnico (codigos, sem endereco).
 * Ativacao de veredito na tela esta PROIBIDA ate o leitor ser validado
 * contra telas reais de pacote (capturas de campo C1/C2/C5).
 *
 * Regras (spec v2.1): carga de primeira classe; julgamento POS-ACEITE com
 * ancora como bloco inseparavel; teto provisorio coletas<=2, entregas<=3,
 * total<=5; ancora incerta = SILENCIO; 99 com chamado aceito NUNCA cruza
 * nesta fatia (clausula 3.4.2 conservadora, opt-in e so desenho, sem
 * codigo); passageiro fora; Keeta sem opiniao ("em breve"). O Radar julga
 * compatibilidade de rota/tempo; NUNCA afirma permissao de plataforma.
 */
object PackageShadow {
    const val SHADOW_ONLY: Boolean = true
}

enum class CargoType { FOOD, PACKAGE }

enum class PackageVerdict { SILENCE, COMPATIBLE, REJECTED }

data class PackageStop(val kind: String, val lat: Double, val lon: Double)

data class PackageRoute(
    val app: String,
    val product: String,
    val cargo: CargoType,
    val stops: List<PackageStop>,
    val certain: Boolean = true
)

data class PackageShadowConfig(
    val maxPickups: Int = 2,
    val maxDeliveries: Int = 3,
    val maxTotalStops: Int = 5,
    // Teto PROVISORIO da spec v2.1 — NAO e regra de plataforma.
    val capsOrigin: String = "provisorio_spec_v2.1_nao_e_regra_de_plataforma",
    val maxDeviationKm: Double = 2.0,
    val foodSlackMin: Double = 15.0,
    val packageSlackMin: Double = 60.0,
    val packageDoorMin: Double = 10.0,
    val foodDoorMin: Double = 5.0,
    val avgSpeedKmh: Double = 25.0
    // Clausula 3.4.2 da 99: nesta fatia NAO ha opt-in em codigo.
)

data class PackageShadowResult(
    val verdict: PackageVerdict,
    val reasons: List<String> = emptyList(),
    val detourKm: Double? = null,
    val addedMin: Double? = null,
    val order: List<Pair<String, Int>>? = null
)

object PackageShadowJudge {

    private val VALID_STOP_KINDS = setOf("pickup", "delivery")
    private val PASSENGER_MARKERS = listOf("passenger", "passageiro", "uberx", "uber_x", "moto_passenger")

    private fun havKm(a: PackageStop, b: PackageStop): Double {
        val r = 6371.0
        val p1 = Math.toRadians(a.lat)
        val p2 = Math.toRadians(b.lat)
        val dp = Math.toRadians(b.lat - a.lat)
        val dl = Math.toRadians(b.lon - a.lon)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * asin(sqrt(h))
    }

    private fun routeKm(stops: List<PackageStop>): Double {
        var total = 0.0
        for (i in 0 until stops.size - 1) total += havKm(stops[i], stops[i + 1])
        return total
    }

    private fun combinations(n: Int, k: Int): List<List<Int>> {
        if (k == 0) return listOf(emptyList())
        if (k > n) return emptyList()
        val out = mutableListOf<List<Int>>()
        val cur = IntArray(k)
        fun rec(start: Int, depth: Int) {
            if (depth == k) { out.add(cur.toList()); return }
            for (v in start..(n - (k - depth))) { cur[depth] = v; rec(v + 1, depth + 1) }
        }
        rec(0, 0)
        return out
    }

    /** Menor distancia mantendo a ordem da ancora e coleta<entrega da candidata. */
    private fun bestInterleave(anchor: PackageRoute, cand: PackageRoute): Pair<Double, List<Pair<String, Int>>>? {
        val a = anchor.stops
        val c = cand.stops
        val candPickups = c.indices.filter { c[it].kind == "pickup" }
        var best: Pair<Double, List<Pair<String, Int>>>? = null
        val n = a.size + c.size
        for (slots in combinations(n, c.size)) {
            val order = mutableListOf<Pair<String, Int>>()
            var ai = 0
            var ci = 0
            val slotSet = slots.toSet()
            for (pos in 0 until n) {
                if (pos in slotSet) { order.add("C" to ci); ci++ } else { order.add("A" to ai); ai++ }
            }
            val posOf = HashMap<Int, Int>()
            order.forEachIndexed { p, (src, idx) -> if (src == "C") posOf[idx] = p }
            var ok = true
            for (pi in candPickups) {
                for (di in c.indices) {
                    if (c[di].kind == "delivery" && posOf.getValue(pi) > posOf.getValue(di)) ok = false
                }
            }
            if (!ok) continue
            val stops = order.map { (src, i) -> if (src == "A") a[i] else c[i] }
            val km = routeKm(stops)
            if (best == null || km < best!!.first) best = km to order.toList()
        }
        return best
    }

    private fun isPassenger(route: PackageRoute): Boolean {
        val p = route.product.lowercase()
        return PASSENGER_MARKERS.any { it in p }
    }

    private fun round3(v: Double): Double = Math.round(v * 1000.0) / 1000.0
    private fun round1(v: Double): Double = Math.round(v * 10.0) / 10.0

    fun judgePostAccept(
        anchor: PackageRoute,
        cand: PackageRoute,
        cfg: PackageShadowConfig = PackageShadowConfig()
    ): PackageShadowResult {
        if (anchor.stops.isEmpty()) {
            return PackageShadowResult(PackageVerdict.SILENCE, listOf("anchor_empty_unknown_state"))
        }
        if (anchor.stops.none { it.kind == "delivery" }) {
            return PackageShadowResult(PackageVerdict.SILENCE, listOf("anchor_shape_unknown_reread_required"))
        }
        if (!anchor.certain || !cand.certain) {
            return PackageShadowResult(PackageVerdict.SILENCE, listOf("anchor_uncertain_reread_required"))
        }
        if (anchor.app == "keeta" || cand.app == "keeta") {
            return PackageShadowResult(PackageVerdict.SILENCE, listOf("keeta_not_confirmed_no_opinion"))
        }
        for (r in listOf(anchor, cand)) {
            for (s in r.stops) {
                if (s.kind !in VALID_STOP_KINDS) {
                    return PackageShadowResult(PackageVerdict.REJECTED, listOf("invalid_stop_kind:${s.kind}"))
                }
            }
        }
        if (isPassenger(anchor) || isPassenger(cand)) {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("passenger_out_of_scope"))
        }
        val candKinds = cand.stops.map { it.kind }
        if ("pickup" !in candKinds || "delivery" !in candKinds) {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("invalid_candidate_shape"))
        }
        if (anchor.app == cand.app) {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("same_app_not_cross_app"))
        }
        if (anchor.app == "99" || cand.app == "99") {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("conservative_99_342_no_optin"))
        }
        val stops = anchor.stops + cand.stops
        val pickups = stops.count { it.kind == "pickup" }
        val deliveries = stops.count { it.kind == "delivery" }
        if (pickups > cfg.maxPickups) {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("cap_pickups:$pickups>${cfg.maxPickups}"))
        }
        if (deliveries > cfg.maxDeliveries) {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("cap_deliveries:$deliveries>${cfg.maxDeliveries}"))
        }
        if (stops.size > cfg.maxTotalStops) {
            return PackageShadowResult(PackageVerdict.REJECTED, listOf("cap_total:${stops.size}>${cfg.maxTotalStops}"))
        }
        val best = bestInterleave(anchor, cand)
            ?: return PackageShadowResult(PackageVerdict.REJECTED, listOf("no_valid_interleave"))
        val (combinedKm, order) = best
        val detour = combinedKm - routeKm(anchor.stops)
        if (detour > cfg.maxDeviationKm) {
            return PackageShadowResult(
                PackageVerdict.REJECTED,
                listOf("deviation:${String.format(java.util.Locale.US, "%.2f", detour)}km>${cfg.maxDeviationKm}km"),
                detourKm = round3(detour)
            )
        }
        val door = cand.stops.filter { it.kind == "pickup" }
            .sumOf { if (cand.cargo == CargoType.PACKAGE) cfg.packageDoorMin else cfg.foodDoorMin }
        val addedMin = detour / cfg.avgSpeedKmh * 60.0 + door
        val hasFood = anchor.cargo == CargoType.FOOD || cand.cargo == CargoType.FOOD
        val slack = if (hasFood) cfg.foodSlackMin else cfg.packageSlackMin
        if (addedMin > slack) {
            return PackageShadowResult(
                PackageVerdict.REJECTED,
                listOf("clock:${String.format(java.util.Locale.US, "%.1f", addedMin)}min>${slack}min (${if (hasFood) "food" else "package"})"),
                detourKm = round3(detour), addedMin = round1(addedMin)
            )
        }
        return PackageShadowResult(
            PackageVerdict.COMPATIBLE, listOf("within_caps_deviation_and_clock"),
            detourKm = round3(detour), addedMin = round1(addedMin), order = order
        )
    }

    private fun anchorSignature(route: PackageRoute): List<Triple<String, Double, Double>> =
        route.stops.map { Triple(it.kind, Math.round(it.lat * 1_000_000.0) / 1_000_000.0, Math.round(it.lon * 1_000_000.0) / 1_000_000.0) }

    /**
     * Julga sobre uma sequencia de re-leituras da mesma ancora/candidata:
     * nenhuma leitura, incerteza persistente ou ancora que muda entre
     * leituras = SILENCIO, sem veredito por timeout e sem melhor palpite.
     */
    fun judgeWithRereads(
        readings: List<Pair<PackageRoute, PackageRoute>>,
        cfg: PackageShadowConfig = PackageShadowConfig()
    ): PackageShadowResult {
        if (readings.isEmpty()) {
            return PackageShadowResult(PackageVerdict.SILENCE, listOf("no_readings"))
        }
        var sig: List<Triple<String, Double, Double>>? = null
        for ((anchor, cand) in readings) {
            if (anchor.stops.isEmpty() || !anchor.certain || !cand.certain) {
                return PackageShadowResult(PackageVerdict.SILENCE, listOf("uncertainty_persists_after_reread"))
            }
            val s = anchorSignature(anchor)
            if (sig == null) sig = s else if (s != sig) {
                return PackageShadowResult(PackageVerdict.SILENCE, listOf("anchor_changed_between_rereads"))
            }
        }
        val (anchor, cand) = readings.last()
        return judgePostAccept(anchor, cand, cfg)
    }
}
