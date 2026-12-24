package com.example.merge

/**
 * Cache por endereço sobre um [AddressResolver] (Fase 1 — Via 2 das coordenadas).
 *
 * - Acerto (endereço resolvido) fica em cache até a evicção LRU: endereço de coleta/entrega
 *   de uma rota não muda no meio do turno.
 * - Falha (sem resultado) fica em cache só por [negativeTtlMs]: a falha do geocodificador
 *   costuma ser transitória (rede/backend do aparelho) e não pode envenenar o endereço
 *   para sempre. Depois do TTL, tenta de novo.
 * - Sem resultado continua sendo sem ponto: este cache nunca inventa coordenada.
 */
class CachingAddressResolver(
    private val delegate: AddressResolver,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val negativeTtlMs: Long = DEFAULT_NEGATIVE_TTL_MS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) : AddressResolver {

    private sealed class Entry {
        data class Hit(val point: GeoPoint) : Entry()
        data class Miss(val atMs: Long) : Entry()
    }

    // accessOrder = true: a iteração começa pelo menos recentemente usado (LRU).
    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)

    override fun resolve(address: String): GeoPoint? {
        val key = normalizeKey(address)
        if (key.isEmpty()) return null
        synchronized(cache) {
            when (val e = cache[key]) {
                is Entry.Hit -> return e.point
                is Entry.Miss -> if (clock() - e.atMs < negativeTtlMs) return null
                null -> Unit
            }
        }
        // Geocodificar fora da trava (pode demorar); duas threads podem resolver o mesmo
        // endereço em paralelo — inofensivo, o último resultado vence.
        val point = try { delegate.resolve(address) } catch (_: Exception) { null }
        synchronized(cache) {
            cache[key] = if (point != null) Entry.Hit(point) else Entry.Miss(clock())
            while (cache.size > maxEntries) {
                val eldest = cache.keys.firstOrNull() ?: break
                cache.remove(eldest)
            }
        }
        return point
    }

    fun cachedEntries(): Int = synchronized(cache) { cache.size }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 64
        const val DEFAULT_NEGATIVE_TTL_MS: Long = 5 * 60 * 1000L

        fun normalizeKey(address: String): String =
            address.trim().replace(Regex("\\s+"), " ").lowercase()
    }
}
