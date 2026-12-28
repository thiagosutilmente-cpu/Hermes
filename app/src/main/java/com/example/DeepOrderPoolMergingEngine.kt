package com.example

import android.content.Context
import android.location.Location
import android.util.Log
import com.example.merge.AddressResolver
import com.example.merge.GeoPoint
import com.example.merge.StopType
import com.example.merge.exact.ExactCandidate
import com.example.merge.exact.ExactRequest
import com.example.merge.exact.ExactRouteStop
import com.example.merge.exact.ExactVerdictKind
import com.example.merge.exact.Traced
import com.example.merge.routing.ExactJudgeGateway
import com.example.merge.BrazilianStreetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Oferta individual capturada de listas/feeds abertos de aplicativos de entrega parceiros.
 */
data class ScreenPoolOffer(
    val id: String = UUID.randomUUID().toString(),
    val appName: String,
    val packageName: String,
    val restaurantName: String,
    val pickupAddress: String,
    val dropoffAddress: String,
    val value: Double,
    val distanceKm: Double,
    val estimatedMinutes: Int = (distanceKm * 3.5).roundToInt().coerceAtLeast(8),
    val pickupLat: Double = Double.NaN,
    val pickupLng: Double = Double.NaN,
    val dropoffLat: Double = Double.NaN,
    val dropoffLng: Double = Double.NaN,
    val actionText: String = "Aceitar",
    val timestamp: Long = System.currentTimeMillis(),
    val category: RideDeliveryCategory = OfferCategoryClassifier.classify(
        packageName = packageName,
        appName = appName,
        restaurantOrTitle = restaurantName,
        pickupAddress = pickupAddress
    )
) {
    fun hasValidCoordinates(): Boolean {
        val coords = doubleArrayOf(pickupLat, pickupLng, dropoffLat, dropoffLng)
        for (c in coords) {
            if (!c.isFinite()) return false
        }
        if (pickupLat !in -90.0..90.0 || dropoffLat !in -90.0..90.0) return false
        if (pickupLng !in -180.0..180.0 || dropoffLng !in -180.0..180.0) return false
        if ((pickupLat == 0.0 && pickupLng == 0.0) || (dropoffLat == 0.0 && dropoffLng == 0.0)) return false
        return true
    }
}

/**
 * Resolução de coordenadas de oferta do pool a partir dos endereços lidos da tela (Fase 1 — Via 2).
 *
 * Regras (as mesmas da decisão de coordenadas):
 * - Oferta que JÁ tem coordenadas válidas passa intacta — o resolvedor nem é consultado.
 * - Sem coordenadas, só vira ponto se coleta E entrega forem endereços COMPLETOS
 *   ([BrazilianStreetAddress]: tipo de logradouro + número) e o resolvedor devolver
 *   ponto válido para os dois. Nome de restaurante, bairro solto ou destino de
 *   notificação ("Destino Push") NÃO é endereço: a oferta segue descartada.
 * - Falha de resolução devolve null (silêncio): coordenada nunca é inventada.
 */
object PoolOfferCoordinateResolver {

    /** Resultado com o MOTIVO do descarte em código (diário técnico — nunca o endereço). */
    sealed class ResolveOutcome {
        data class Resolved(val offer: ScreenPoolOffer) : ResolveOutcome()
        data class Discarded(val reasonCode: String) : ResolveOutcome()
    }

    fun resolveDiagnosed(offer: ScreenPoolOffer, resolver: AddressResolver): ResolveOutcome {
        if (offer.hasValidCoordinates()) return ResolveOutcome.Resolved(offer)
        val pickup = offer.pickupAddress.trim()
        val dropoff = offer.dropoffAddress.trim()
        if (!BrazilianStreetAddress.isFullAddress(pickup)) {
            return ResolveOutcome.Discarded(TechDiaryCodes.REASON_PICKUP_NOT_FULL)
        }
        if (!BrazilianStreetAddress.isFullAddress(dropoff)) {
            return ResolveOutcome.Discarded(TechDiaryCodes.REASON_DROPOFF_NOT_FULL)
        }
        val pickupPoint = try { resolver.resolve(pickup) } catch (_: Exception) { null }
            ?: return ResolveOutcome.Discarded(TechDiaryCodes.REASON_GEOCODE_PICKUP)
        val dropoffPoint = try { resolver.resolve(dropoff) } catch (_: Exception) { null }
            ?: return ResolveOutcome.Discarded(TechDiaryCodes.REASON_GEOCODE_DROPOFF)
        val resolved = offer.copy(
            pickupLat = pickupPoint.lat, pickupLng = pickupPoint.lng,
            dropoffLat = dropoffPoint.lat, dropoffLng = dropoffPoint.lng
        )
        return if (resolved.hasValidCoordinates()) {
            ResolveOutcome.Resolved(resolved)
        } else {
            ResolveOutcome.Discarded(TechDiaryCodes.REASON_INVALID_COORDS)
        }
    }

    fun resolve(offer: ScreenPoolOffer, resolver: AddressResolver): ScreenPoolOffer? {
        return when (val outcome = resolveDiagnosed(offer, resolver)) {
            is ResolveOutcome.Resolved -> outcome.offer
            is ResolveOutcome.Discarded -> null
        }
    }
}

/**
 * Combo de entrega resultante da mesclagem profunda entre pedidos compatíveis no mesmo corredor.
 */
data class MergedDeliveryCombo(
    val id: String = UUID.randomUUID().toString(),
    val primaryOffer: ScreenPoolOffer,
    val secondaryOffer: ScreenPoolOffer,
    val totalGrossRevenue: Double,
    val combinedDistanceKm: Double,
    val extraDeviationMeters: Int,
    val estimatedExtraMinutes: Int,
    val fuelCostEstimated: Double,
    val netProfit: Double,
    val netProfitPerHour: Double,
    val slaSafetyScore: Int,
    val executionSteps: List<String>,
    val recommendationReason: String,
    val isDiamondDeal: Boolean,
    val corridorAlignmentDeg: Float = 0f,
    val corridorLabel: String = "Mesmo Corredor Viário",
    val pickupDeviationMeters: Int = 0,
    val dropoffDeviationMeters: Int = 0,
    val haversineResult: HaversineDeviationResult? = null,
    val angularResult: AngularProximityResult? = null,
    val kitchenResult: KitchenWaitAnalysisResult? = null,
    val optimizationScore: Float = 0f,
    val categoryBadge: String = "🍽️+🍔 Multi-Cat",
    val categoryCompatibilityReason: String = "",
    val isCrossCategoryMerge: Boolean = false,
    val primaryCategory: RideDeliveryCategory = primaryOffer.category,
    val secondaryCategory: RideDeliveryCategory = secondaryOffer.category,
    val hybridChain: HybridChainEvaluation? = null,
    /** E5: true = sequência Coleta1, Coleta2, Entrega2, Entrega1 (LIFO); false = FIFO. */
    val dropoffSecondFirst: Boolean = false
)

/**
 * DeepOrderPoolMergingEngine
 *
 * Motor de agregação combinatória e mesclagem profunda de corridas disponíveis nos apps de entrega.
 *
 * Em vez de depender apenas de popups isolados, este motor ingere listas inteiras
 * de corridas abertas capturadas na tela (iFood Sob Demanda, 99Food Radar, Rappi Hub, Lalamove),
 * cruzando com a localização GPS do condutor e quaisquer entregas já em transporte.
 */
class DeepOrderPoolMergingEngine private constructor(private val context: Context) {

    companion object {
        private const val TAG = "DeepOrderPoolEngine"

        @Volatile
        private var INSTANCE: DeepOrderPoolMergingEngine? = null

        fun getInstance(context: Context): DeepOrderPoolMergingEngine {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: DeepOrderPoolMergingEngine(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    // Lista de todas as ofertas ativas escaneadas dos feeds
    private val _scannedPoolOffers = MutableStateFlow<List<ScreenPoolOffer>>(emptyList())
    val scannedPoolOffers: StateFlow<List<ScreenPoolOffer>> = _scannedPoolOffers.asStateFlow()

    // Melhores combos rankeados de mesclagem profunda
    private val _rankedCombos = MutableStateFlow<List<MergedDeliveryCombo>>(emptyList())
    val rankedCombos: StateFlow<List<MergedDeliveryCombo>> = _rankedCombos.asStateFlow()

    // Histórico Permanente de Combos do Turno (Nunca somem sozinhos)
    private val _comboHistory = MutableStateFlow<List<MergedDeliveryCombo>>(emptyList())
    val comboHistory: StateFlow<List<MergedDeliveryCombo>> = _comboHistory.asStateFlow()

    // Trava de Retenção Tática: Mantém as mesclagens fixas na tela até decisão manual
    private val _isHoldModeEnabled = MutableStateFlow(true)
    val isHoldModeEnabled: StateFlow<Boolean> = _isHoldModeEnabled.asStateFlow()

    // Alerta de Imprevisto Ativo (Race condition, atraso em restaurante ou cancelamento)
    private val _activeIncidentNotice = MutableStateFlow<String?>(null)
    val activeIncidentNotice: StateFlow<String?> = _activeIncidentNotice.asStateFlow()

    // Estatísticas de varredura
    private val _lastScanTimestamp = MutableStateFlow(0L)
    val lastScanTimestamp: StateFlow<Long> = _lastScanTimestamp.asStateFlow()

    private val _scannedAppsCount = MutableStateFlow(0)
    val scannedAppsCount: StateFlow<Int> = _scannedAppsCount.asStateFlow()

    // Filtros e Política de Mesclagem por Categorias
    private val _selectedCategories = MutableStateFlow(RideDeliveryCategory.entries.toSet())
    val selectedCategories: StateFlow<Set<RideDeliveryCategory>> = _selectedCategories.asStateFlow()

    private val _mergingPolicy = MutableStateFlow(CategoryMergingPolicy.SMART_COMPATIBLE)
    val mergingPolicy: StateFlow<CategoryMergingPolicy> = _mergingPolicy.asStateFlow()

    private val _vehicleCargoProfile = MutableStateFlow(VehicleCargoProfile.MOTO_COM_BAU)
    val vehicleCargoProfile: StateFlow<VehicleCargoProfile> = _vehicleCargoProfile.asStateFlow()

    // Conjunto de IDs de combos dispensados manualmente pelo motoboy (evita reaparecimento cíclico)
    private val dismissedComboIds = mutableSetOf<String>()

    // Combos que já geraram o alerta proativo (voz + notificação): alertar 1x só.
    private val alertedComboIds = mutableSetOf<String>()
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var recalcJob: Job? = null

    init {
        syncPreferencesFromStorage()
    }

    fun syncPreferencesFromStorage() {
        try {
            val saved = FilterPreferencesManager.getSavedCriteria(context)
            _selectedCategories.value = saved.enabledCategories.ifEmpty { RideDeliveryCategory.entries.toSet() }
            _mergingPolicy.value = saved.categoryMergingPolicy
            _vehicleCargoProfile.value = saved.vehicleCargoProfile
        } catch (_: Exception) {}
    }

    fun setCategoryPreferences(
        categories: Set<RideDeliveryCategory>,
        policy: CategoryMergingPolicy,
        persist: Boolean = false,
        vehicleProfile: VehicleCargoProfile = _vehicleCargoProfile.value
    ) {
        val normalized = categories.ifEmpty { RideDeliveryCategory.entries.toSet() }
        val changed = (_selectedCategories.value != normalized) ||
            (_mergingPolicy.value != policy) ||
            (_vehicleCargoProfile.value != vehicleProfile)
        _selectedCategories.value = normalized
        _mergingPolicy.value = policy
        _vehicleCargoProfile.value = vehicleProfile

        if (persist) {
            try {
                val current = FilterPreferencesManager.getSavedCriteria(context)
                FilterPreferencesManager.saveCriteria(
                    context,
                    current.copy(
                        enabledCategories = normalized,
                        categoryMergingPolicy = policy,
                        vehicleCargoProfile = vehicleProfile
                    )
                )
            } catch (_: Exception) {}
        }

        if (changed) {
            recalculateOptimalCombos()
        }
    }

    fun toggleCategoryFilter(category: RideDeliveryCategory) {
        val current = _selectedCategories.value.toMutableSet()
        if (current.contains(category)) {
            if (current.size > 1) {
                current.remove(category)
            }
        } else {
            current.add(category)
        }
        setCategoryPreferences(current, _mergingPolicy.value, persist = true)
    }

    fun cycleMergingPolicy() {
        val policies = CategoryMergingPolicy.entries
        val nextIndex = (policies.indexOf(_mergingPolicy.value) + 1) % policies.size
        setCategoryPreferences(_selectedCategories.value, policies[nextIndex], persist = true)
    }

    fun setVehicleCargoProfile(profile: VehicleCargoProfile) {
        setCategoryPreferences(_selectedCategories.value, _mergingPolicy.value, persist = true, vehicleProfile = profile)
    }

    fun cycleVehicleCargoProfile() {
        val profiles = VehicleCargoProfile.entries
        val nextIndex = (profiles.indexOf(_vehicleCargoProfile.value) + 1) % profiles.size
        setVehicleCargoProfile(profiles[nextIndex])
    }

    fun toggleHoldMode(enabled: Boolean) {
        _isHoldModeEnabled.value = enabled
        Log.i(TAG, "🛡️ Trava de Retenção Tática: ${if (enabled) "ATIVADA (Combos Fixos)" else "DESATIVADA"}")
    }

    fun dismissCombo(comboId: String) {
        dismissedComboIds.add(comboId)
        // Diário (§6.1): dispensar um conselho exibido é o desfecho "ignorado".
        try {
            TechDiary.recordVerdictOutcome(
                DiaryLinkId.forCombo(comboId), TechDiaryCodes.OUTCOME_IGNORED
            )
        } catch (_: Throwable) {}
        if (dismissedComboIds.size > 200) {
            val toRemove = dismissedComboIds.take(50).toSet()
            dismissedComboIds.removeAll(toRemove)
        }
        _rankedCombos.value = _rankedCombos.value.filterNot { it.id == comboId }
    }

    fun dismissIncidentNotice() {
        _activeIncidentNotice.value = null
    }

    fun generateComboId(o1: ScreenPoolOffer, o2: ScreenPoolOffer): String {
        val k1 = "${o1.appName}_${o1.restaurantName}_${(o1.value * 100).toInt()}"
        val k2 = "${o2.appName}_${o2.restaurantName}_${(o2.value * 100).toInt()}"
        return if (k1 <= k2) "combo_${k1}__${k2}" else "combo_${k2}__${k1}"
    }

    /**
     * Resolução de Imprevisto 1: Outro motoboy aceitou uma das pontas do combo (Race Condition).
     * Desmonta suavemente sem pânico e preserva a corrida principal.
     */
    fun handleRaceConditionLost(lostAppName: String, remainingRestaurant: String, remainingGainPerKm: Double) {
        val notice = "⚠️ Oferta do $lostAppName foi aceita por outro motoboy. Mantendo rota solo para $remainingRestaurant (R$ ${String.format(Locale.US, "%.2f", remainingGainPerKm)}/km)."
        _activeIncidentNotice.value = notice
        try {
            TextToSpeechManager.getInstance(context).speakVoiceAlert(
                "Atenção: A corrida do $lostAppName expirou. Rota solo recalculada mantendo apenas $remainingRestaurant."
            )
            HapticFeedbackHelper.vibrateWarning(context)
        } catch (_: Exception) {}
    }

    /**
     * Resolução de Imprevisto 2: Restaurante com atraso excessivo (>8 min).
     */
    fun reportRestaurantDelay(restaurantName: String, minutesDelayed: Int) {
        val notice = "⏱️ Alerta de Atraso: $restaurantName demorando ${minutesDelayed} min. Risco de esfriar o 2º pedido do combo."
        _activeIncidentNotice.value = notice
        try {
            TextToSpeechManager.getInstance(context).speakVoiceAlert(
                "Alerta: Restaurante $restaurantName com atraso excessivo. Avalie cancelar a segunda coleta."
            )
        } catch (_: Exception) {}
    }

    /** Resolvedor de endereços injetável (testes); em produção, o compartilhado da Fase 1. */
    @Volatile
    var addressResolverOverride: AddressResolver? = null

    private fun poolAddressResolver(): AddressResolver =
        addressResolverOverride ?: RouteLiveBridge.sharedAddressResolver(context)

    /**
     * Atualiza a lista de ofertas escaneadas de um app específico e recalcula a matriz combinatória.
     */
    @Synchronized
    fun ingestPoolOffers(appName: String, offers: List<ScreenPoolOffer>) {
        if (offers.isEmpty()) return

        // Sanidade básica (valor/distância), como sempre — SEM o portão de coordenadas.
        val saneOffers = offers.filter {
            it.value > 0.0 && it.distanceKm > 0.05 && it.distanceKm.isFinite()
        }

        // Caminho de sempre, inalterado: oferta que já chega com coordenadas entra na hora.
        val validOffers = saneOffers.filter { it.hasValidCoordinates() }
        if (validOffers.isNotEmpty()) {
            admitOffers(appName, validOffers)
        }

        // Correção (25/12): oferta SEM coordenadas mas COM endereços completos de coleta e
        // entrega lidos da tela (99/iFood) não é mais descartada na entrada — os endereços
        // são resolvidos pela MESMA resolução da Fase 1 e a oferta entra no pool já com
        // coordenadas. Sem endereço completo ou sem resolução, segue descartada:
        // coordenada nunca é inventada.
        val addressOnly = saneOffers.filter { !it.hasValidCoordinates() }
        if (addressOnly.isNotEmpty()) {
            resolveAddressesAndAdmit(appName, addressOnly)
        } else if (validOffers.size < offers.size) {
            Log.d(TAG, "Ignoradas ${offers.size - validOffers.size} ofertas de $appName sem coordenadas geográficas reais.")
        }
    }

    /** Admissão no pool (retenção, dedup, estatísticas e recálculo) — trecho final da ingestão. */
    @Synchronized
    private fun admitOffers(appName: String, arrivingOffers: List<ScreenPoolOffer>) {
        val now = System.currentTimeMillis()
        val currentList = _scannedPoolOffers.value.toMutableList()
        // INV-22: a vida de uma oferta no pool e o TTL da sua superficie (Uber 15 s ...),
        // nao a retencao de 45/8 min. Poda as que morreram sentadas, com registro no diario.
        val expiredOffers = currentList.filter { PoolOfferTtl.isExpired(it, now) }
        currentList.removeAll { PoolOfferTtl.isExpired(it, now) }
        for (offer in expiredOffers) {
            try { TechDiary.recordOfferExpired(offer) } catch (_: Throwable) {}
        }
        // Recusa na entrada: oferta ja morta nao entra no pool (offer_expired registrado).
        val (deadOnArrival, aliveOffers) = arrivingOffers.partition { PoolOfferTtl.isExpired(it, now) }
        for (offer in deadOnArrival) {
            try { TechDiary.recordOfferExpired(offer) } catch (_: Throwable) {}
        }
        val validOffers = aliveOffers

        currentList.addAll(validOffers)
        _scannedPoolOffers.value = currentList.distinctBy { "${it.appName}_${it.restaurantName}_${it.category.id}_${it.value}" }
        // Diário (§6.1): toda leitura admitida sobe com timestamp + zonas.
        for (offer in validOffers) {
            try { TechDiary.recordOfferObserved(offer) } catch (_: Throwable) {}
        }
        _lastScanTimestamp.value = System.currentTimeMillis()
        _scannedAppsCount.value = _scannedPoolOffers.value.map { it.appName }.distinct().size

        Log.i(TAG, "📦 Ingestão de pool: ${validOffers.size} ofertas válidas de $appName. Total no banco: ${_scannedPoolOffers.value.size}")
        recalculateOptimalCombos()
    }

    /**
     * Resolve os endereços das ofertas sem coordenadas FORA da thread chamadora
     * (geocodificar bloqueia — mesmo cuidado da Fase 1) e admite as que resolverem
     * os DOIS endereços. As demais seguem fora do pool, sem coordenada inventada.
     */
    private fun resolveAddressesAndAdmit(appName: String, candidates: List<ScreenPoolOffer>) {
        val resolver = try { poolAddressResolver() } catch (_: Exception) { return }
        engineScope.launch {
            val resolved = ArrayList<ScreenPoolOffer>()
            for (candidate in candidates) {
                when (val outcome = PoolOfferCoordinateResolver.resolveDiagnosed(candidate, resolver)) {
                    is PoolOfferCoordinateResolver.ResolveOutcome.Resolved -> resolved.add(outcome.offer)
                    is PoolOfferCoordinateResolver.ResolveOutcome.Discarded -> {
                        // Diário técnico (Fase 2): registra só o MOTIVO em código.
                        try { TechDiary.recordOfferDiscarded(candidate, outcome.reasonCode) } catch (_: Throwable) {}
                        try { RadarDailyStats.recordDiscard(candidate.packageName, outcome.reasonCode) } catch (_: Throwable) {}
                    }
                }
            }
            if (resolved.isNotEmpty()) {
                Log.i(TAG, "📍 ${resolved.size} oferta(s) de $appName entraram no pool com coordenadas resolvidas dos endereços lidos da tela.")
                admitOffers(appName, resolved)
            }
        }
    }

    /**
     * Juiz Exato como portão do par (3.2.14): com geometria real dos dois
     * lados, o par é julgado como inserção (primária = rota, secundária =
     * candidata) com a melhor matriz disponível (cache de malha viária
     * aquecido em fundo; sem cache, a estimativa). Só o NÃO-MESCLAR
     * afirmativo do juiz derruba o par; silêncio (NO_DATA) ou erro mantêm o
     * veredito do pool — o portão é fechado para aprovar e aberto para
     * calar: o Juiz Exato nunca inventa um combo que o pool não viu.
     */
    private fun exactJudgeRejectsPair(o1: ScreenPoolOffer, o2: ScreenPoolOffer, loc: LocationSpeedState): Boolean {
        if (!o1.hasValidCoordinates() || !o2.hasValidCoordinates()) return false
        return try {
            val position = GeoPoint(loc.latitude, loc.longitude)
            val primaryPickup = GeoPoint(o1.pickupLat, o1.pickupLng)
            val primaryDropoff = GeoPoint(o1.dropoffLat, o1.dropoffLng)
            val secondaryPickup = GeoPoint(o2.pickupLat, o2.pickupLng)
            val secondaryDropoff = GeoPoint(o2.dropoffLat, o2.dropoffLng)
            ExactJudgeGateway.warmAsync(
                listOf(position, primaryPickup, primaryDropoff, secondaryPickup, secondaryDropoff)
            )
            val request = ExactRequest(
                position = position,
                routeStops = listOf(
                    ExactRouteStop(o1.id, StopType.PICKUP, primaryPickup, o1.appName, null, null, o1.value),
                    ExactRouteStop(o1.id, StopType.DROPOFF, primaryDropoff, o1.appName, null, null, o1.value)
                ),
                candidates = listOf(
                    ExactCandidate(
                        orderId = o2.id, app = o2.appName,
                        payout = Traced.read(o2.value),
                        pickupPoint = Traced.read(secondaryPickup),
                        dropoffPoint = Traced.read(secondaryDropoff),
                        readyIn = Traced.unknown(), promisedBy = Traced.unknown(),
                        isAnchor = false
                    )
                )
            )
            ExactJudgeGateway.judge(request).kind == ExactVerdictKind.NO_MERGE
        } catch (_: Throwable) { false }
    }

    /** Remove do pool as ofertas alem do TTL da superficie (offer_expired registrado). */
    @Synchronized
    private fun pruneExpiredPoolOffers() {
        val now = System.currentTimeMillis()
        val current = _scannedPoolOffers.value
        val expired = current.filter { PoolOfferTtl.isExpired(it, now) }
        if (expired.isEmpty()) return
        _scannedPoolOffers.value = current.filterNot { PoolOfferTtl.isExpired(it, now) }
        _scannedAppsCount.value = _scannedPoolOffers.value.map { it.appName }.distinct().size
        for (offer in expired) {
            try { TechDiary.recordOfferExpired(offer) } catch (_: Throwable) {}
        }
    }

    /**
     * Recalcula os melhores combos combinando pares de ofertas e calculando lucro líquido real.
     */
    fun recalculateOptimalCombos() {
        // INV-22: oferta que morreu no pool nunca pareia — poda por TTL de superficie
        // ANTES do pareamento, sem depender de nova ingestao.
        pruneExpiredPoolOffers()
        val pool = _scannedPoolOffers.value.toList()
        if (pool.size < 2) {
            // Se a Trava de Retenção estiver ativa, NÃO ZERA a tela bruscamente
            if (!_isHoldModeEnabled.value) {
                _rankedCombos.value = emptyList()
            }
            return
        }

        recalcJob?.cancel()
        recalcJob = engineScope.launch {
            val fuelPrice = FuelManager.currentFuelPrice.coerceAtLeast(1.0)
            val kmPerLiter = max(FuelManager.getEffectiveKmPerLiter(), 10.0)
            val costPerKm = (fuelPrice / kmPerLiter).coerceAtLeast(0.01)

            val currentLoc = LocationService.globalLocationState.value
            val combos = mutableListOf<MergedDeliveryCombo>()

            // Combina pares de ofertas (de apps diferentes ou do mesmo app se rota compatível)
            for (i in 0 until pool.size) {
                for (j in (i + 1) until pool.size) {
                    val o1 = pool[i]
                    val o2 = pool[j]
                    val expectedId = generateComboId(o1, o2)
                    if (dismissedComboIds.contains(expectedId)) {
                        continue
                    }

                    val combo = evaluatePair(o1, o2, costPerKm, currentLoc)
                    if (combo != null && combo.slaSafetyScore >= 70 &&
                        SubscriberBudgetGate.admits(
                            combo.extraDeviationMeters, combo.primaryOffer.value, combo.secondaryOffer.value,
                            MergeBudgetPreferences.maxDetourMeters, MergeBudgetPreferences.costPerKmBrl
                        ) &&
                        !exactJudgeRejectsPair(o1, o2, currentLoc)
                    ) {
                        combos.add(combo)
                    }
                }
            }

            // Ordena priorizando Combo Diamante, Maior Score de Otimização (Angular + Cozinha), Menor Desvio e Lucro/Hora
            val sortedCombos = combos.sortedWith(
                compareByDescending<MergedDeliveryCombo> { it.isDiamondDeal }
                    .thenByDescending { it.optimizationScore }
                    .thenBy { it.extraDeviationMeters }
                    .thenBy { it.corridorAlignmentDeg }
                    .thenByDescending { it.netProfitPerHour }
                    .thenByDescending { it.slaSafetyScore }
            ).take(8)

            // Se encontrou novos combos, atualiza o ranking e alimenta o histórico permanente
            if (sortedCombos.isNotEmpty()) {
                _rankedCombos.value = sortedCombos
                val updatedHistory = (sortedCombos + _comboHistory.value).distinctBy { it.id }.take(50)
                _comboHistory.value = updatedHistory
                Log.i(TAG, "⚡ Combos calculados: ${combos.size} válidos. Histórico: ${updatedHistory.size}")
            } else if (!_isHoldModeEnabled.value) {
                _rankedCombos.value = emptyList()
            }

        // Alerta proativo de mesclagem em poucos toques (27/12/2026): TODA
        // mesclagem nova no topo avisa uma única vez — voz curta com os apps
        // ("Mesclagem: iFood mais 99, ...") + notificação com deep link direto
        // pro cartão de decisão. Antes, só combo diamante avisava (e pelo HUD,
        // com semântica de oferta única); o combo comum ficava mudo dentro do
        // app. O HUD da bolha segue exclusivo do diamante, agora carregando o
        // id do combo: "VER MESCLAGEM" abre o cartão, "RECUSAR" dispensa o
        // combo no motor (não volta a alertar). Em movimento (trava de
        // velocidade), nada avisa — decisão é com o entregador parado.
        val top = sortedCombos.firstOrNull()
        if (top != null && !currentLoc.isSafetyLockActive) {
            try {
                SmartMergeIntelligenceManager.initialize(context)
                val mergeOnlyEnabled =
                    SmartMergeIntelligenceManager.prefsState.value.mergeOnlyModeEnabled
                val matchesMergeOnly = !mergeOnlyEnabled ||
                    SmartMergeIntelligenceManager.matchesMergeOnlyCriteria(top)
                val shouldAlert = MergeAlertPolicy.shouldAlert(
                    comboId = top.id,
                    alertedComboIds = alertedComboIds,
                    dismissedComboIds = dismissedComboIds,
                    mergeOnlyEnabled = mergeOnlyEnabled,
                    matchesMergeOnly = matchesMergeOnly
                )
                if (shouldAlert) {
                    alertedComboIds.add(top.id)
                    if (alertedComboIds.size > 200) {
                        alertedComboIds.removeAll(alertedComboIds.take(50).toSet())
                    }
                    val insights = SmartMergeIntelligenceManager.analyzeCombo(context, top)
                    val voiceText = MergeAlertText.voiceAnnouncement(
                        primaryApp = top.primaryOffer.appName,
                        secondaryApp = top.secondaryOffer.appName,
                        totalRevenueBrl = top.totalGrossRevenue,
                        extraDeviationMeters = top.extraDeviationMeters,
                        delayRiskMinutes = insights.estimatedDelayRiskMinutes
                    )
                    try {
                        TextToSpeechManager.getInstance(context).speakVoiceAlert(voiceText)
                    } catch (_: Exception) {}
                    try {
                        LocalNotificationManager(context).showMergeAlertNotification(top)
                    } catch (_: Exception) {}
                    // Diário (§6.1): conselho EXIBIDO com a propensity da
                    // decisão — o desfecho chega depois, ligado pelo ref_id.
                    try { TechDiary.recordVerdictShown(top) } catch (_: Throwable) {}
                }
            } catch (_: Exception) {}

            if (top.isDiamondDeal) {
                try {
                    if (OverlayWindowManager.canDrawOverlays(context)) {
                        val pricePerKm = if (top.combinedDistanceKm > 0) top.totalGrossRevenue / top.combinedDistanceKm else 0.0
                        OverlayWindowManager.getInstance(context).showTacticalOffer(
                            OverlayWindowManager.FloatingTacticalOffer(
                                offerId = top.id,
                                mergeComboId = top.id,
                                appName = "${top.primaryOffer.appName} + ${top.secondaryOffer.appName}",
                                packageName = top.primaryOffer.packageName,
                                value = top.totalGrossRevenue,
                                distanceKm = top.combinedDistanceKm,
                                pricePerKm = pricePerKm,
                                isGoodDeal = true,
                                dealLabel = String.format(Locale.US, "💎 %s +R$ %.2f (+%dm)", top.categoryBadge, top.netProfit, top.extraDeviationMeters),
                                destination = "${top.primaryOffer.dropoffAddress} • +${top.extraDeviationMeters}m",
                                pickup = "${top.primaryOffer.restaurantName} & ${top.secondaryOffer.restaurantName}",
                                hasDualRoute = true,
                                dualRouteAppName = top.secondaryOffer.appName,
                                dualRouteExtraGain = top.secondaryOffer.value,
                                haversineDeviationMeters = top.extraDeviationMeters,
                                haversineExtraMinutes = top.estimatedExtraMinutes.toDouble()
                            )
                        )
                    }
                } catch (_: Exception) {}
            }
        }
    }
}

    /**
     * Avalia a compatibilidade física e financeira de duas corridas simultâneas com foco no corredor geográfico.
     */
    private fun evaluatePair(
        o1: ScreenPoolOffer,
        o2: ScreenPoolOffer,
        costPerKm: Double,
        currentLoc: LocationSpeedState
    ): MergedDeliveryCombo? {
        if (!o1.hasValidCoordinates() || !o2.hasValidCoordinates()) {
            return null
        }
        val grossRev = o1.value + o2.value
        val hasDriverGps = currentLoc.latitude.isFinite() && currentLoc.longitude.isFinite() &&
            (currentLoc.latitude != 0.0 || currentLoc.longitude != 0.0)
        val driverLat = if (hasDriverGps) currentLoc.latitude else o1.pickupLat
        val driverLng = if (hasDriverGps) currentLoc.longitude else o1.pickupLng
        val driverSpeed = currentLoc.calculatedSpeedKmh

        // 1. Distância geodésica preliminar entre pontos de coleta, entrega e encadeamento
        val distBetweenPickups = calculateGeodeticKm(o1.pickupLat, o1.pickupLng, o2.pickupLat, o2.pickupLng)
        val distBetweenDropoffs = calculateGeodeticKm(o1.dropoffLat, o1.dropoffLng, o2.dropoffLat, o2.dropoffLng)
        val isHybridPair = HybridParcelPassengerEngine.isHybridPair(o1, o2)

        if (isHybridPair) {
            val distD1toP2 = calculateGeodeticKm(o1.dropoffLat, o1.dropoffLng, o2.pickupLat, o2.pickupLng)
            val distD2toP1 = calculateGeodeticKm(o2.dropoffLat, o2.dropoffLng, o1.pickupLat, o1.pickupLng)
            val minChainGapKm = minOf(distBetweenPickups, distD1toP2, distD2toP1)
            if (minChainGapKm > 2.2) {
                return null
            }
        } else if (distBetweenPickups > 2.8 || distBetweenDropoffs > 3.2) {
            return null
        }

        // 2. Executa o algoritmo de otimização especializada por categoria, proximidade angular, cozinha e híbrido:
        val activePolicy = _mergingPolicy.value
        val activeCategories = _selectedCategories.value
        val activeVehicle = _vehicleCargoProfile.value
        val optScore = AngularProximityKitchenMergingOptimizer.optimizeDeliveryMerge(
            o1 = o1,
            o2 = o2,
            costPerKm = costPerKm,
            mergingPolicy = activePolicy,
            allowedCategories = activeCategories,
            vehicleProfile = activeVehicle,
            driverLat = driverLat,
            driverLng = driverLng
        )
        if (!optScore.isApproved) {
            return null
        }

        val catCompat = optScore.categoryCompatibility
            ?: CategoryMergingRules.evaluateCompatibility(o1.category, o2.category, activePolicy, activeCategories)
        val hybridChain = optScore.hybridChain

        val angularResult = optScore.angularResult
        val kitchenResult = optScore.kitchenResult
        val angularDiff = angularResult.corridorAngleDiffDeg
        val kitchenDelay1 = kitchenResult.waitMinutesPickup1
        val kitchenDelay2 = kitchenResult.waitMinutesPickup2
        val totalKitchenWaitMinutes = kitchenResult.totalWaitMinutes
        val platformLabel = if (optScore.isCrossPlatform) "${o1.appName} + ${o2.appName} (Multi-App)" else o1.appName

        // Fluxo dedicado para Mesclagem Híbrida Estudada (Pacote/Farmácia + Passageiro)
        if (hybridChain != null && hybridChain.isApproved) {
            val totalKm = hybridChain.routeFromFirstPickupKm.coerceAtLeast(1.0)
            val maxDirect = max(o1.distanceKm, o2.distanceKm)
            val extraKm = (totalKm - maxDirect).coerceAtLeast(0.2)
            val deviationMeters = (extraKm * 1000).roundToInt()
            val pickupDevMeters = (distBetweenPickups * 1000).roundToInt()
            val dropoffDevMeters = (distBetweenDropoffs * 1000).roundToInt()
            val transitMinutes = ((totalKm / 28.0) * 60.0).roundToInt().coerceAtLeast(6)
            val extraMinutes = ((extraKm / 28.0) * 60.0).roundToInt().coerceAtLeast(2)
            val totalMinutes = transitMinutes + 3
            val fuelCost = hybridChain.totalTourKm * costPerKm
            val netProfit = (grossRev - fuelCost).let { if (it.isFinite()) it.coerceAtLeast(0.0) else 0.0 }
            val netProfitPerHour = if (totalMinutes > 0) ((netProfit / totalMinutes) * 60.0).coerceAtLeast(0.0) else 0.0

            val slaScore = (
                hybridChain.passengerRatingSafetyScore * 0.55f +
                (100 - hybridChain.cancellationRiskPercent) * 0.45f
            ).roundToInt().coerceIn(60, 100)

            val isDiamond = grossRev >= 25.0 &&
                netProfitPerHour >= 45.0 &&
                hybridChain.passengerPrePickupDelayMin <= 4.5 &&
                hybridChain.cancellationRiskPercent <= 20

            val corridorLabel = "${hybridChain.strategy.shortTitle} • Pré-embarque +${String.format(Locale.US, "%.1f", hybridChain.passengerPrePickupDelayMin)}m"
            val reason = if (isDiamond) {
                "💎 Combo Híbrido Diamante [${hybridChain.strategyLabel} • $platformLabel]: R$ ${String.format(Locale.US, "%.2f", netProfitPerHour)}/h e ${hybridChain.deadheadSavedKm} km vazios economizados. ${hybridChain.marketJustification}"
            } else {
                "⚡ Combo Híbrido [${hybridChain.strategyLabel} • $platformLabel]: R$ ${String.format(Locale.US, "%.2f", netProfitPerHour)}/h (Nota Pass. ${hybridChain.passengerRatingSafetyScore}%). ${hybridChain.marketJustification}"
            }

            return MergedDeliveryCombo(
                id = generateComboId(o1, o2),
                primaryOffer = hybridChain.parcelOffer,
                secondaryOffer = hybridChain.passengerOffer,
                totalGrossRevenue = grossRev,
                combinedDistanceKm = Math.round(totalKm * 10.0) / 10.0,
                extraDeviationMeters = deviationMeters,
                estimatedExtraMinutes = extraMinutes,
                fuelCostEstimated = Math.round(fuelCost * 100.0) / 100.0,
                netProfit = Math.round(netProfit * 100.0) / 100.0,
                netProfitPerHour = Math.round(netProfitPerHour * 100.0) / 100.0,
                slaSafetyScore = slaScore,
                executionSteps = hybridChain.executionSteps,
                recommendationReason = reason,
                isDiamondDeal = isDiamond,
                corridorAlignmentDeg = angularDiff,
                corridorLabel = corridorLabel,
                pickupDeviationMeters = pickupDevMeters,
                dropoffDeviationMeters = dropoffDevMeters,
                haversineResult = null,
                angularResult = angularResult,
                kitchenResult = kitchenResult,
                optimizationScore = optScore.overallScore,
                categoryBadge = hybridChain.strategyLabel,
                categoryCompatibilityReason = hybridChain.marketJustification,
                isCrossCategoryMerge = true,
                primaryCategory = hybridChain.parcelOffer.category,
                secondaryCategory = hybridChain.passengerOffer.category,
                hybridChain = hybridChain
            )
        }

        // 3. Rota combinada estimada com Otimização TSP de 4 Paradas (Traveling Salesperson):
        val maxDirect = max(o1.distanceKm, o2.distanceKm)

        // Sequência A (FIFO): Coleta 1 -> Coleta 2 -> Entrega 1 -> Entrega 2
        val distP2toD1 = calculateGeodeticKm(o2.pickupLat, o2.pickupLng, o1.dropoffLat, o1.dropoffLng)
        val routeDistA = distBetweenPickups + distP2toD1 + distBetweenDropoffs

        // Sequência B (LIFO / Dropoff Intermediário): Coleta 1 -> Coleta 2 -> Entrega 2 -> Entrega 1
        val distP2toD2 = o2.distanceKm
        val routeDistB = distBetweenPickups + distP2toD2 + distBetweenDropoffs

        // Seleciona a permutação com menor quilometragem e menor tempo de comida na bag
        val isSequenceBFaster = routeDistB < (routeDistA - 0.35)

        // Distância combinada calculada a partir da sequência ótima
        val baseTourKm = if (isSequenceBFaster) routeDistB else routeDistA
        val extraKm = baseTourKm * 1.18
        val totalKm = maxDirect + extraKm
        val deviationMeters = (extraKm * 1000).roundToInt()
        val pickupDevMeters = (distBetweenPickups * 1000).roundToInt()
        val dropoffDevMeters = (distBetweenDropoffs * 1000).roundToInt()

        // Estimativa de tempo total somando deslocamento em trânsito e espera ponderada de balcão
        val transitMinutes = ((totalKm / 28.0) * 60.0).roundToInt().coerceAtLeast(4)
        val extraMinutes = ((extraKm / 28.0) * 60.0).roundToInt().coerceAtLeast(3)
        val totalMinutes = transitMinutes + totalKitchenWaitMinutes

        // Lucro líquido: Receita bruta menos o custo de combustível
        val fuelCost = totalKm * costPerKm
        val netProfit = (grossRev - fuelCost).let { if (it.isFinite()) it else 0.0 }
        val rawNetPerHour = if (totalMinutes > 0) (netProfit / totalMinutes) * 60.0 else 0.0
        val netProfitPerHour = if (rawNetPerHour.isFinite()) rawNetPerHour.coerceAtLeast(0.0) else 0.0

        // Score de Segurança SLA: Combina desvio, segurança térmica da bag e peso de proximidade angular
        val baseSla = 100 - (extraMinutes * 3) - (deviationMeters / 90)
        val slaScore = (
            baseSla * 0.40f +
            kitchenResult.thermalBagSafetyScore * 0.35f +
            angularResult.angularProximityScore * 25f
        ).roundToInt().coerceIn(10, 100)

        // Combo Diamante: rentabilidade líquida alta, alinhamento angular forte e segurança térmica/operacional
        val hasThermalItem = o1.category.isThermalSensitive || o2.category.isThermalSensitive
        val kitchenOkForDiamond = if (hasThermalItem) {
            kitchenResult.riskLevel == KitchenRiskLevel.MINIMAL_QUICK_GRAB
        } else {
            kitchenResult.riskLevel != KitchenRiskLevel.CRITICAL_COLD_FOOD
        }
        val isDiamond = grossRev >= 26.0 &&
                netProfitPerHour >= 45.0 &&
                deviationMeters <= 1000 &&
                angularDiff <= 32f &&
                kitchenOkForDiamond

        val corridorLabel = "${angularResult.corridorClassification.label} • Balcão ~${kitchenDelay2}m (Peso ${String.format(Locale.US, "%.2f", kitchenResult.kitchenWaitWeightFactor)})"

        val steps = if (isSequenceBFaster) {
            listOf(
                "1. Coletar [${o1.category.emoji} ${o1.category.shortLabel}] em ${o1.restaurantName} (${o1.appName}) • Balcão: ~${kitchenDelay1}m",
                "2. Coletar [${o2.category.emoji} ${o2.category.shortLabel}] em ${o2.restaurantName} (${o2.appName}) • Desvio: +${pickupDevMeters}m (Balcão: ~${kitchenDelay2}m | Peso: ${String.format(Locale.US, "%.2f", kitchenResult.kitchenWaitWeightFactor)})",
                "3. Entregar em ${o2.dropoffAddress} (${o2.appName}) • Entrega intermediária no caminho",
                "4. Entregar em ${o1.dropoffAddress} (${o1.appName}) • Destino final do corredor (+${dropoffDevMeters}m | Bag: ~${kitchenResult.thermalBagTrapMinutes}m)"
            )
        } else {
            listOf(
                "1. Coletar [${o1.category.emoji} ${o1.category.shortLabel}] em ${o1.restaurantName} (${o1.appName}) • Balcão: ~${kitchenDelay1}m",
                "2. Coletar [${o2.category.emoji} ${o2.category.shortLabel}] em ${o2.restaurantName} (${o2.appName}) • Desvio: +${pickupDevMeters}m (Balcão: ~${kitchenDelay2}m | Peso: ${String.format(Locale.US, "%.2f", kitchenResult.kitchenWaitWeightFactor)})",
                "3. Entregar em ${o1.dropoffAddress} (${o1.appName}) • 1ª Entrega prioritária (Bag: ~${kitchenResult.thermalBagTrapMinutes}m)",
                "4. Entregar em ${o2.dropoffAddress} (${o2.appName}) • Desvio final: +${dropoffDevMeters}m"
            )
        }

        val reason = if (isDiamond) {
            "💎 Combo Diamante [${catCompat.badgeLabel} • $platformLabel]: $corridorLabel com ganho líquido de R$ ${String.format(Locale.US, "%.2f", netProfitPerHour)}/h. ${catCompat.reason}"
        } else {
            "⚡ Mesclagem [${catCompat.badgeLabel} • $platformLabel]: $corridorLabel com R$ ${String.format(Locale.US, "%.2f", netProfitPerHour)}/h (Score: ${optScore.overallScore.roundToInt()}/100). ${catCompat.reason}"
        }

        // Avaliação de desvio geodésico Haversine e limite dinâmico de SLA
        val haversineEval = HaversineGeoDeviationCalculator.evaluateMultiPointRouteDeviation(
            driverLat = driverLat,
            driverLng = driverLng,
            driverSpeedKmh = driverSpeed,
            o1 = o1,
            o2 = o2,
            slaMinutes = 25
        )

        // Se o desvio Haversine violar o limite dinâmico com risco de atraso (CRÍTICO), descarta
        if (haversineEval.statusLevel == DeviationStatusLevel.CRITICAL_EXCESSIVE && !haversineEval.isWithinDynamicTolerance) {
            return null
        }

        return MergedDeliveryCombo(
            id = generateComboId(o1, o2),
            primaryOffer = o1,
            secondaryOffer = o2,
            totalGrossRevenue = grossRev,
            combinedDistanceKm = Math.round(totalKm * 10.0) / 10.0,
            extraDeviationMeters = haversineEval.netDeviationMeters,
            estimatedExtraMinutes = haversineEval.estimatedExtraMinutes.roundToInt(),
            fuelCostEstimated = Math.round(fuelCost * 100.0) / 100.0,
            netProfit = Math.round(netProfit * 100.0) / 100.0,
            netProfitPerHour = Math.round(netProfitPerHour * 100.0) / 100.0,
            slaSafetyScore = slaScore,
            executionSteps = steps,
            dropoffSecondFirst = isSequenceBFaster,
            recommendationReason = reason,
            isDiamondDeal = isDiamond,
            corridorAlignmentDeg = angularDiff,
            corridorLabel = corridorLabel,
            pickupDeviationMeters = haversineEval.distancePickup1ToPickup2Meters,
            dropoffDeviationMeters = haversineEval.distanceDropoff1ToDropoff2Meters,
            haversineResult = haversineEval,
            angularResult = angularResult,
            kitchenResult = kitchenResult,
            optimizationScore = optScore.overallScore,
            categoryBadge = catCompat.badgeLabel,
            categoryCompatibilityReason = catCompat.reason,
            isCrossCategoryMerge = catCompat.isCrossCategory,
            primaryCategory = o1.category,
            secondaryCategory = o2.category,
            hybridChain = null
        )
    }

    private fun calculateBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val deltaLambda = Math.toRadians(lon2 - lon1)

        val y = Math.sin(deltaLambda) * Math.cos(phi2)
        val x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(deltaLambda)
        val theta = Math.atan2(y, x)
        val bearing = (Math.toDegrees(theta) + 360.0) % 360.0
        return bearing.toFloat()
    }

    private fun calculateAngularDifference(bearing1: Float, bearing2: Float): Float {
        val diff = Math.abs(bearing1 - bearing2) % 360f
        return if (diff > 180f) 360f - diff else diff
    }

    private fun calculateGeodeticKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return (results[0] / 1000.0)
    }

    /**
     * Estima o tempo de espera no balcão/cozinha com base no tipo de estabelecimento
     * e localização (Shoppings / Praças de Alimentação / Fast-Food).
     */
    fun estimateKitchenDelayMinutes(restaurantName: String, address: String): Int {
        val text = (restaurantName + " " + address).lowercase(Locale.ROOT)
        return when {
            // Shoppings e galerias: tempo de estacionar moto, subir até praça de alimentação
            text.contains("shopping") || text.contains("center") || text.contains("bourbon") ||
            text.contains("iguatemi") || text.contains("mall") || text.contains("eldorado") ||
            text.contains("morumbi") || text.contains("piazza") -> 10

            // Restaurantes lentos ou à la carte em horário de pico
            text.contains("pizzaria") || text.contains("churrascaria") || text.contains("barbecue") ||
            text.contains("restaurante") || text.contains("cantina") -> 8

            // Fast foods e conveniências rápidas
            text.contains("mcdonald") || text.contains("burger king") || text.contains("habib") ||
            text.contains("subway") || text.contains("drogasil") || text.contains("droga raia") ||
            text.contains("farmacia") || text.contains("conveniencia") -> 3

            // Padrão por categoria do estabelecimento
            else -> OfferCategoryClassifier.classify("", "", restaurantName, address).defaultPrepMinutes
        }
    }

    /**
     * Limpa ofertas antigas ou reinicia o scanner.
     */
    fun clearPool() {
        _scannedPoolOffers.value = emptyList()
        _rankedCombos.value = emptyList()
    }
}
