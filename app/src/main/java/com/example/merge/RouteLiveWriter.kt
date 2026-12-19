package com.example.merge

/** Converte um endereço lido (texto) em coordenada REAL. Devolve null se não souber — nunca chuta. */
fun interface AddressResolver { fun resolve(address: String): GeoPoint? }

/** Fix de GPS é real só se o rastreio está ligado, tem precisão medida e é recente. */
object GpsFix {
    const val MAX_AGE_MS: Long = 2 * 60 * 1000L
    fun isReal(isTracking: Boolean, accuracyMeters: Float, ageMs: Long): Boolean =
        isTracking && accuracyMeters > 0f && ageMs in 0..MAX_AGE_MS
}

enum class NavScreenKind { OFFER_CARD, DELIVERY_ENDED, NAV_STOPS, UNKNOWN }

data class ParsedStopText(val type: StopType, val address: String)

/** [ambiguous] = a tela tem paradas mas não dá para parear coleta/entrega com certeza. */
data class ParsedNavScreen(
    val kind: NavScreenKind,
    val stops: List<ParsedStopText> = emptyList(),
    val ambiguous: Boolean = false
)

/**
 * Lê SOMENTE texto já extraído da tela (lista de strings). Não conhece botões nem clica em nada.
 * Heurística conservadora: só aceita endereço com tipo de logradouro + número, logo após um rótulo
 * de coleta/entrega. Os rótulos dos apps NÃO foram validados em telas reais (ver relatório E1).
 */
object NavScreenParser {
    private val OFFER_ACTION = Regex("""\b(aceitar|recusar|rejeitar)\b""", RegexOption.IGNORE_CASE)
    private val ENDED = listOf(
        "entrega concluída", "entrega concluida", "pedido entregue", "entrega finalizada",
        "corrida finalizada", "entrega cancelada", "pedido cancelado", "cancelado pelo",
        "cancelada pelo", "coleta cancelada", "cancelamento de corrida", "nenhuma entrega",
        "sem entregas", "você está online", "voce esta online", "procurando corridas"
    )
    private val PICKUP_LABELS = listOf("coletar em", "coletar", "retirar em", "retirar", "buscar em", "coleta")
    private val DROP_LABELS = listOf("entregar em", "entregar para", "entregar", "entrega em", "destino", "entrega")
    private val ADDRESS = Regex(
        """^(rua|r\.|avenida|av\.?|alameda|al\.|travessa|tv\.|praça|praca|rodovia|estrada|largo|viela)\s.*\d""",
        RegexOption.IGNORE_CASE
    )

    fun parse(texts: List<String>): ParsedNavScreen {
        val clean = texts.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return ParsedNavScreen(NavScreenKind.UNKNOWN)
        val lower = clean.map { it.lowercase() }
        if (lower.any { t -> ENDED.any { t.contains(it) } }) return ParsedNavScreen(NavScreenKind.DELIVERY_ENDED)
        if (clean.any { OFFER_ACTION.containsMatchIn(it) }) return ParsedNavScreen(NavScreenKind.OFFER_CARD)

        val found = ArrayList<ParsedStopText>()
        for (i in clean.indices) {
            val type = labelType(lower[i]) ?: continue
            val address = addressAfterLabel(clean, lower, i) ?: continue
            found += ParsedStopText(type, address)
        }
        if (found.isEmpty()) return ParsedNavScreen(NavScreenKind.UNKNOWN)
        val distinct = found.distinct()
        return ParsedNavScreen(NavScreenKind.NAV_STOPS, distinct, ambiguous = !isPairable(distinct))
    }

    /** Sem coleta: cada entrega é um pedido. Com coleta: só o caso exato [coleta, entrega]. */
    private fun isPairable(stops: List<ParsedStopText>): Boolean {
        val pickups = stops.count { it.type == StopType.PICKUP }
        return when {
            pickups == 0 -> true
            pickups == 1 && stops.size == 2 -> stops[0].type == StopType.PICKUP && stops[1].type == StopType.DROPOFF
            else -> false
        }
    }

    private fun labelType(t: String): StopType? {
        // rótulo = nó que COMEÇA com o rótulo (evita casar "entrega" no meio de frases)
        if (PICKUP_LABELS.any { t.startsWith(it) }) return StopType.PICKUP
        if (DROP_LABELS.any { t.startsWith(it) }) return StopType.DROPOFF
        return null
    }

    private fun addressAfterLabel(clean: List<String>, lower: List<String>, i: Int): String? {
        val label = (PICKUP_LABELS + DROP_LABELS).filter { lower[i].startsWith(it) }.maxByOrNull { it.length } ?: return null
        val rest = clean[i].substring(label.length).trimStart(' ', ':', '-', '–', '•').trim()
        if (rest.isNotEmpty() && ADDRESS.containsMatchIn(rest)) return rest
        val next = clean.getOrNull(i + 1) ?: return null
        return if (ADDRESS.containsMatchIn(next)) next else null
    }
}

sealed class RouteWriteOutcome {
    data class Published(val stops: Int) : RouteWriteOutcome()
    data class Cleared(val reason: String) : RouteWriteOutcome()
    object NoChange : RouteWriteOutcome()
}

/**
 * Escritor da rota viva. Só lê o resultado do parser; decide publicar, esvaziar ou não mexer.
 * Dúvida (ambígua, sem GPS real, endereço não resolvido, resolvido longe demais) => esvazia.
 */
object RouteLiveWriter {
    const val SCREEN_CONFIDENCE = 0.7
    const val MAX_RESOLVE_KM = 60.0

    /** Último destino lido que não virou rota (para o entregador confirmar com um toque). */
    @Volatile var suggestion: String? = null
        private set

    fun onScreen(
        screen: ParsedNavScreen,
        position: GeoPoint?,
        resolver: AddressResolver,
        holder: ActiveRouteHolder = ActiveRouteHolder
    ): RouteWriteOutcome {
        when (screen.kind) {
            NavScreenKind.DELIVERY_ENDED -> return doubt(holder, "entrega encerrada/cancelada/concluída", clearSuggestion = true)
            NavScreenKind.OFFER_CARD, NavScreenKind.UNKNOWN -> return RouteWriteOutcome.NoChange
            NavScreenKind.NAV_STOPS -> Unit
        }
        suggestion = screen.stops.firstOrNull { it.type == StopType.DROPOFF }?.address
        if (screen.ambiguous || screen.stops.isEmpty()) return doubt(holder, "paradas ambíguas na tela")
        if (position == null) return doubt(holder, "sem GPS real para validar o destino")

        val stops = ArrayList<Stop>()
        val pickup = screen.stops.firstOrNull { it.type == StopType.PICKUP }
        val pickupPoint = pickup?.let { resolve(it.address, position, resolver) ?: return doubt(holder, "endereço de coleta não resolvido") }
        val drops = screen.stops.filter { it.type == StopType.DROPOFF }
        for (d in drops) {
            val point = resolve(d.address, position, resolver) ?: return doubt(holder, "endereço de entrega não resolvido")
            val id = orderId(pickup?.address, d.address)
            if (pickup != null && pickupPoint != null) {
                stops += Stop(id, StopType.PICKUP, pickupPoint, source = StopSource.SCREEN_POST_ACCEPT, confidence = SCREEN_CONFIDENCE)
            }
            stops += Stop(id, StopType.DROPOFF, point, source = StopSource.SCREEN_POST_ACCEPT, confidence = SCREEN_CONFIDENCE)
        }
        val route = try { LiveRoute(position, stops) } catch (e: IllegalArgumentException) {
            return doubt(holder, "sequência inválida")
        }
        return if (holder.publish(route)) {
            suggestion = null
            RouteWriteOutcome.Published(stops.size)
        } else doubt(holder, "holder recusou a rota")
    }

    private fun resolve(address: String, position: GeoPoint, resolver: AddressResolver): GeoPoint? {
        val p = resolver.resolve(address) ?: return null
        if (!p.lat.isFinite() || !p.lng.isFinite() || p.lat !in -90.0..90.0 || p.lng !in -180.0..180.0) return null
        if (p.lat == 0.0 && p.lng == 0.0) return null
        return if (position.distanceKmTo(p) <= MAX_RESOLVE_KM) p else null
    }

    private fun doubt(holder: ActiveRouteHolder, reason: String, clearSuggestion: Boolean = false): RouteWriteOutcome {
        holder.clear(reason)
        if (clearSuggestion) suggestion = null
        return RouteWriteOutcome.Cleared(reason)
    }

    internal fun orderId(pickup: String?, drop: String): String =
        "tela_" + Integer.toHexString((pickup.orEmpty().lowercase() + "|" + drop.lowercase()).hashCode())
}

/** Entrada manual assistida: só com o entregador parado. Grava no mesmo holder, fonte MANUAL. */
object ManualRouteEntry {
    const val MAX_SPEED_KMH = 5.0
    const val MANUAL_CONFIDENCE = 0.9

    sealed class Result {
        object Ok : Result()
        data class Refused(val reason: String) : Result()
    }

    fun confirmDestination(
        address: String,
        position: GeoPoint?,
        speedKmh: Double?,
        resolver: AddressResolver,
        holder: ActiveRouteHolder = ActiveRouteHolder
    ): Result {
        if (speedKmh == null || !speedKmh.isFinite() || speedKmh > MAX_SPEED_KMH)
            return Result.Refused("Pare a moto para informar o destino.")
        val a = address.trim()
        if (a.isEmpty()) return Result.Refused("Digite o destino.")
        if (position == null) return Result.Refused("Sem GPS real agora.")
        val p = resolver.resolve(a)
        if (p == null || !p.lat.isFinite() || !p.lng.isFinite() || (p.lat == 0.0 && p.lng == 0.0) ||
            position.distanceKmTo(p) > RouteLiveWriter.MAX_RESOLVE_KM
        ) return Result.Refused("Não achei esse endereço perto de você.")
        val stop = Stop(
            RouteLiveWriter.orderId(null, "manual:" + a), StopType.DROPOFF, p,
            source = StopSource.MANUAL, confidence = MANUAL_CONFIDENCE
        )
        return if (holder.publish(LiveRoute(position, listOf(stop)))) Result.Ok
        else Result.Refused("Não consegui gravar a rota.")
    }

    fun clear(holder: ActiveRouteHolder = ActiveRouteHolder) = holder.clear("limpada pelo entregador")
}
