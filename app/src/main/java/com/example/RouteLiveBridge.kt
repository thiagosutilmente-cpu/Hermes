package com.example

import android.content.Context
import android.location.Geocoder
import com.example.merge.ActiveRouteHolder
import com.example.merge.AddressResolver
import com.example.merge.CachingAddressResolver
import com.example.merge.GeoPoint
import com.example.merge.GpsFix
import com.example.merge.InRouteAddressExtractor
import com.example.merge.ManualRouteEntry
import com.example.merge.NavScreenKind
import com.example.merge.NavScreenParser
import com.example.merge.ParsedNavScreen
import com.example.merge.RouteApp
import com.example.merge.RouteLiveWriter
import com.example.merge.RouteWriteOutcome
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cola Android da rota viva (E1). SOMENTE LEITURA: recebe textos já lidos da tela, nunca toca em botão.
 * Tudo que é duvidoso esvazia o [ActiveRouteHolder] em vez de guardar rota velha.
 */
object RouteLiveBridge {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "route-live").apply { isDaemon = true } }
    private val generation = AtomicInteger(0)
    private const val RETRY_SAME_SCREEN_MS = 20_000L
    @Volatile private var lastKey: String? = null
    @Volatile private var lastAttemptMs: Long = 0L

    /** Posição só se o GPS é real (rastreio ligado, precisão medida, recente). Nunca o ponto padrão. */
    fun realPosition(): GeoPoint? {
        val s = LocationService.globalLocationState.value
        val real = GpsFix.isReal(s.isTracking, s.accuracyMeters, System.currentTimeMillis() - s.lastUpdateTimeMillis)
        if (!real || (s.latitude == 0.0 && s.longitude == 0.0)) return null
        return GeoPoint(s.latitude, s.longitude)
    }

    private fun geocoder(context: Context): AddressResolver {
        val app = context.applicationContext
        return AddressResolver { address ->
            try {
                if (!Geocoder.isPresent()) null else {
                    @Suppress("DEPRECATION")
                    val r = Geocoder(app, Locale("pt", "BR")).getFromLocationName(address, 1)
                    r?.firstOrNull()?.let { GeoPoint(it.latitude, it.longitude) }
                }
            } catch (_: Exception) { null }
        }
    }

    // Fase 1 (Via 2): o Geocoder do aparelho ganha cache por endereço (acerto fica;
    // falha só por alguns minutos — falha de geocodificação costuma ser transitória).
    @Volatile private var cachedResolver: AddressResolver? = null

    private fun resolver(context: Context): AddressResolver {
        cachedResolver?.let { return it }
        synchronized(this) {
            cachedResolver?.let { return it }
            val built = CachingAddressResolver(geocoder(context))
            cachedResolver = built
            return built
        }
    }

    /**
     * Resolvedor de endereços compartilhado da Fase 1: o MESMO cache + Geocoder da rota viva.
     * Outros consumidores (ex.: a ingestão do pool da tela Mesclagens) resolvem endereços
     * lidos da tela sem duplicar geocodificador nem cache.
     */
    fun sharedAddressResolver(context: Context): AddressResolver = resolver(context)

    private fun routeAppFor(packageName: String): RouteApp = when (NonOfferScreenFilter.appFor(packageName)) {
        NonOfferScreenFilter.App.IFOOD -> RouteApp.IFOOD
        NonOfferScreenFilter.App.NOVE_NOVE -> RouteApp.NOVE_NOVE
        NonOfferScreenFilter.App.UBER -> RouteApp.UBER
        NonOfferScreenFilter.App.RAPPI -> RouteApp.RAPPI
        else -> RouteApp.OTHER
    }

    /** Chamado pelo serviço de acessibilidade com os textos lidos da tela. */
    fun onScreenTexts(context: Context, texts: List<String>) = onScreenTexts(context, null, texts)

    fun onScreenTexts(context: Context, packageName: String?, texts: List<String>) {
        // Aprendizado em sombra (somente leitura): memoriza nomes de cartao para casar na rota pos-aceite.
        try {
            PickupLearningBridge.rememberCards(DeepOrderPoolMergingEngine.getInstance(context).scannedPoolOffers.value)
        } catch (_: Throwable) {}
        val parsed = NavScreenParser.parse(texts)
        when (parsed.kind) {
            NavScreenKind.DELIVERY_ENDED -> {
                generation.incrementAndGet()
                lastKey = null
                RouteLiveWriter.onScreen(parsed, null, { null })
                // Coreografia de aceite: tela de fim/online deste app pode encerrar uma espera.
                if (packageName != null) {
                    try { MergeAcceptSession.onDeliveryEnded(context, packageName) } catch (_: Throwable) {}
                }
            }
            NavScreenKind.NAV_STOPS -> handleNavStops(parsed, context, packageName)
            NavScreenKind.OFFER_CARD -> {
                // Tela de oferta: não mexe na rota; só anota para a coreografia de aceite
                // (oferta vista + tela de fim depois = oferta encerrada sem aceite).
                if (packageName != null) {
                    try { MergeAcceptSession.onOfferCardSeen(context, packageName) } catch (_: Throwable) {}
                }
            }
            NavScreenKind.UNKNOWN -> {
                // Fase 1 (Via 2): telas de ROTA EM ANDAMENTO da 99/iFood que o parser genérico
                // não reconhece (etapas da 99; Coleta N/Entrega N do iFood) — extrai os endereços
                // das paradas para geocodificar e alimentar a rota ativa. Sem endereço completo
                // e sem ambiguidade, não mexe na rota.
                val app = packageName?.let { routeAppFor(it) } ?: RouteApp.OTHER
                val extraction = InRouteAddressExtractor.extract(app, texts)
                when {
                    extraction.routeEnded -> {
                        generation.incrementAndGet()
                        lastKey = null
                        RouteLiveWriter.onScreen(ParsedNavScreen(NavScreenKind.DELIVERY_ENDED), null, { null })
                        if (packageName != null) {
                            try { MergeAcceptSession.onDeliveryEnded(context, packageName) } catch (_: Throwable) {}
                        }
                    }
                    else -> extraction.toParsedNavScreen()?.let { handleNavStops(it, context, packageName) }
                }
            }
        }
    }

    private fun handleNavStops(parsed: ParsedNavScreen, context: Context, packageName: String?) {
        val key = parsed.stops.joinToString("|") { "${it.type}:${it.address}" } + "|amb=${parsed.ambiguous}"
        val now = System.currentTimeMillis()
        if (key == lastKey && now - lastAttemptMs < RETRY_SAME_SCREEN_MS) return
        lastKey = key
        lastAttemptMs = now
        val gen = generation.get()
        val base = resolver(context)
        val position = realPosition()
        executor.execute {
            // Se a entrega mudou/encerrou enquanto geocodificava, o resolvedor devolve null => esvazia.
            val guarded = AddressResolver { a -> if (generation.get() != gen) null else base.resolve(a) }
            val outcome = try { RouteLiveWriter.onScreen(parsed, position, guarded) }
            catch (_: Exception) { ActiveRouteHolder.clear("erro ao gravar rota"); null }
            // Aprendizado em sombra: passageiro silencioso, nunca altera a rota nem lança.
            if (packageName != null && routeAppFor(packageName).let { it == RouteApp.IFOOD || it == RouteApp.NOVE_NOVE }) {
                try {
                    val pick = parsed.stops.firstOrNull { it.type == com.example.merge.StopType.PICKUP }
                    val pt = pick?.let { base.resolve(it.address) }
                    if (pick != null && pt != null) {
                        PickupLearningBridge.onPickupResolved(
                            context, packageName, pick.address, pt.lat, pt.lng,
                            outcome is RouteWriteOutcome.Published, gen
                        )
                    }
                } catch (_: Throwable) {}
            }
            // Coreografia de aceite: rota PUBLICADA a partir da tela deste app é a
            // confirmação passiva do aceite (a 2ª rota nasceu). Assinatura das paradas
            // = tipo + endereço lido, igual à chave de dedup acima.
            if (outcome is RouteWriteOutcome.Published && packageName != null) {
                try {
                    val signature = parsed.stops
                        .map { "${it.type}:${it.address.trim().lowercase()}" }.toSet()
                    MergeAcceptSession.onRoutePublished(context, packageName, signature)
                } catch (_: Throwable) {}
            }
        }
    }

    /** Esvazia a rota (serviço desligado, erro, troca de entrega). */
    fun reset(reason: String) {
        generation.incrementAndGet()
        lastKey = null
        ActiveRouteHolder.clear(reason)
    }

    /** Último destino lido que não virou rota, para o entregador confirmar parado. */
    fun suggestion(): String? = RouteLiveWriter.suggestion

    /**
     * Entrada manual assistida (reserva): entregador PARADO confirma o destino. Fonte MANUAL, mesmo holder.
     * Chamar fora da thread principal (geocodifica).
     */
    fun confirmManualDestination(context: Context, address: String): ManualRouteEntry.Result {
        val s = LocationService.globalLocationState.value
        return ManualRouteEntry.confirmDestination(address, realPosition(), s.currentSpeedKmh, resolver(context))
    }

    fun clearManual() = ManualRouteEntry.clear()
}
