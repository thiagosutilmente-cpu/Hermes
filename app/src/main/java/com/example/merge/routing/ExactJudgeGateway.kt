package com.example.merge.routing

import com.example.merge.AdvisorOffer
import com.example.merge.GeoPoint
import com.example.merge.LiveRoute
import com.example.merge.exact.DEFAULT_RAIN_NO_SIGNAL
import com.example.merge.exact.EstimateLegProvider
import com.example.merge.exact.effectiveFor
import com.example.merge.exact.ExactCandidate
import com.example.merge.exact.ExactCertifiedJudge
import com.example.merge.exact.ExactJudgeParams
import com.example.merge.exact.ExactRequest
import com.example.merge.exact.ExactRouteStop
import com.example.merge.exact.ExactVerdict
import com.example.merge.exact.ExactVerdictKind
import com.example.merge.exact.LegProvider
import com.example.merge.exact.TableLegProvider
import com.example.merge.exact.Traced
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToLong

/**
 * PORTA DE ENTRADA do Juiz Exato em produção (27/12/2026).
 *
 * Resolve a matriz de tempos do julgamento nesta ordem:
 *  1. CACHE de matrizes de malha viária já buscadas (TTL 10 min) — o caminho
 *     do veredito NUNCA faz rede: quem busca é o [warmAsync], chamado de
 *     contextos de fundo (recálculo do pool) quando surgem pontos novos.
 *  2. Sem cache fresco, a ESTIMATIVA geométrica (o juiz segue exato + guarda
 *     pessimista; só o insumo é estimado, e o veredito registra a fonte).
 *
 * Falha fechada por desenho: exceção em qualquer ponto devolve NO_DATA e o
 * chamador mantém o comportamento anterior (o veredito antigo).
 */
object ExactJudgeGateway {

    private const val TTL_MS = 10 * 60_000L
    private const val MAX_CACHE = 64

    private data class Cached(val provider: TableLegProvider, val atMs: Long)

    private val cache = ConcurrentHashMap<String, Cached>()

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "route-matrix-warm").apply { isDaemon = true }
    }

    /** Pontos do julgamento, deduplicados: posição, paradas da rota, coletas/entregas das candidatas, base. */
    fun pointsOf(request: ExactRequest): List<GeoPoint> {
        val out = LinkedHashSet<GeoPoint>()
        out += request.position
        for (s in request.routeStops) out += s.point
        for (c in request.candidates) {
            c.pickupPoint.value?.let { out += it }
            c.dropoffPoint.value?.let { out += it }
            c.dropoffWorstCasePoint?.let { out += it }
        }
        request.basePoint?.let { out += it }
        return out.toList()
    }

    private fun cacheKey(points: List<GeoPoint>): String {
        fun c(v: Double) = (v * 100_000).roundToLong()
        return points.joinToString(";") { "${c(it.lat)},${c(it.lng)}" }
    }

    /**
     * Busca a matriz em segundo plano e guarda no cache. Idempotente e
     * barato de chamar: conjunto já fresco no cache não gera rede.
     */
    fun warmAsync(points: List<GeoPoint>) {
        if (points.size < 2 || points.size > 16) return
        val key = cacheKey(points)
        val hit = cache[key]
        if (hit != null && System.currentTimeMillis() - hit.atMs < TTL_MS) return
        try {
            executor.execute {
                val fetched = RouteMatrixClient.fetch(points) ?: return@execute
                val provider = TableLegProvider.fromMatrices(
                    fetched.points, fetched.km, fetched.minutes,
                    EstimateLegProvider(ExactJudgeParams().effectiveFor(DEFAULT_RAIN_NO_SIGNAL)),
                    source = if (fetched.source == "OSRM") "ROUTE_TABLE" else "ESTIMATE_FALLBACK"
                )
                if (cache.size >= MAX_CACHE) {
                    val oldest = cache.entries.minByOrNull { it.value.atMs }?.key
                    if (oldest != null) cache.remove(oldest)
                }
                cache[key] = Cached(provider, System.currentTimeMillis())
            }
        } catch (_: Throwable) {
            // Aquecimento é otimização; falhar em silêncio é o desenho.
        }
    }

    /** Provider vigente para um conjunto de pontos (cache fresco ou null). */
    fun cachedProvider(points: List<GeoPoint>): LegProvider? {
        val hit = cache[cacheKey(points)] ?: return null
        return if (System.currentTimeMillis() - hit.atMs < TTL_MS) hit.provider else null
    }

    /**
     * Params default do assinante (27/12/2026): teto de desvio e custo/km das
     * preferências. Chamadores com params explícitos (testes/laboratório) não passam por aqui.
     */
    fun subscriberParams(): ExactJudgeParams = ExactJudgeParams(
        costPerKmBrl = com.example.MergeBudgetPreferences.costPerKmBrl,
        maxDetourKm = com.example.MergeBudgetPreferences.maxDetourKm
    )

    /**
     * Julga com a melhor matriz disponível AGORA. Nunca bloqueia em rede.
     * Em MERGE, registra o lado estimado das pernas vencedoras no repórter de
     * calibração (o lado real entra quando o campo o produzir).
     */
    fun judge(request: ExactRequest, params: ExactJudgeParams = subscriberParams()): ExactVerdict {
        val provider = cachedProvider(pointsOf(request))
        val effective = if (provider != null) request.copy(legProvider = provider) else request
        val verdict = ExactCertifiedJudge(params).judge(effective)
        if (verdict.kind == ExactVerdictKind.MERGE && provider != null) {
            CalibrationReporter.recordEstimates(effective, verdict, provider)
        }
        return verdict
    }

    /**
     * Conversão AdvisorOffer + LiveRoute -> ExactRequest (a mesma do
     * adaptador do juiz, aqui com matriz): campos presentes entram como READ;
     * ausentes, UNKNOWN — e o filtro duro faz o resto. Sem posição, NO_DATA.
     */
    fun judgeOffer(
        offer: AdvisorOffer,
        route: LiveRoute?,
        params: ExactJudgeParams = subscriberParams()
    ): ExactVerdict {
        val position = route?.position ?: offer.pickup
            ?: return ExactVerdict(ExactVerdictKind.NO_DATA, reason = "sem posição")
        val routeStops = route?.stops?.map { s ->
            ExactRouteStop(
                orderId = s.orderId, type = s.type, point = s.point, app = "",
                promisedByMinute = s.promisedByMinute, readyInMinutes = s.readyInMinutes,
                payoutBrl = 0.0
            )
        } ?: emptyList()
        val candidate = ExactCandidate(
            orderId = offer.orderId,
            app = "",
            payout = Traced.read(offer.payoutBrl),
            pickupPoint = offer.pickup?.let { Traced.read(it) } ?: Traced.unknown(),
            dropoffPoint = offer.dropoff?.let { Traced.read(it) } ?: Traced.unknown(),
            readyIn = offer.readyInMinutes?.let { Traced.read(it) } ?: Traced.unknown(),
            promisedBy = offer.promisedByMinute?.let { Traced.read(it) } ?: Traced.unknown(),
            isAnchor = true
        )
        return judge(
            ExactRequest(position = position, routeStops = routeStops, candidates = listOf(candidate)),
            params
        )
    }
}
