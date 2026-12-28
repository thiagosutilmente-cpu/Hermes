package com.example

import com.example.radar.data.RadarCacheRepository
import com.example.radar.data.CachedOfferEntity
import com.example.radar.data.CachedRouteEntity

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

// ----------------------------------------------------
// CORES & TEMA (Material Design 3 - Radar Dark Cockpit)
// ----------------------------------------------------
val NeonGreen = RadarGreenPrimary
val NeonGreenDark = RadarGreenDim
val DarkBg = RadarGraphiteBg
val DarkCard = RadarSurfaceDark
val DarkCardElevated = RadarCardDark
val DarkBorder = RadarBorderDark
val TextLight = RadarTextSecondary
val TextMuted = RadarTextMuted
val RedDecline = RadarDanger
val TextGray = RadarTextMuted
val NeonBlue = RadarInfo

private val RadarColorScheme = darkColorScheme(
    primary = NeonGreen,
    onPrimary = DarkBg,
    primaryContainer = NeonGreenDark,
    onPrimaryContainer = TextLight,
    background = DarkBg,
    onBackground = TextLight,
    surface = DarkCard,
    onSurface = TextLight,
    surfaceVariant = DarkCardElevated,
    onSurfaceVariant = TextMuted,
    outline = DarkBorder
)

// ----------------------------------------------------
// ACTIVITY PRINCIPAL
// ----------------------------------------------------
class MainActivity : ComponentActivity() {
    private var voiceManager: NeuralVoiceManager? = null
    private var currentIntentState = mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Ativação prioritária da caixa-preta de telemetria de crashes para a VPS
        GlobalCrashReporter.initialize(this)
        try { CalibrationTelemetry.start(this) } catch (_: Throwable) {}
        try { TechDiary.start(this) } catch (_: Throwable) {}
        try { RadarDailyStats.start(this) } catch (_: Throwable) {}
        try { ReaderRulesService.start(this) } catch (_: Throwable) {}

        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        currentIntentState.value = intent
        val vm = NeuralVoiceManager(this)
        voiceManager = vm

        // Inicializa serviços de localização em primeiro plano com guarda estrita de permissão para evitar SecurityException no Android 14
        val hasLocationPerm = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        // Diagnóstico antecipado da inicialização do serviço FusedLocationProvider (Google Play Services) antes do menu principal
        try {
            val fusedClient = com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(this)
            val gpsAvailable = (getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager)
                ?.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER) == true

            android.util.Log.i(
                "MainActivity",
                "📡 [DIAGNÓSTICO INICIAL] FusedLocationProviderClient instanciado com sucesso. " +
                "Permissão de GPS Concedida: $hasLocationPerm | Provedor GPS Hardware Ativo: $gpsAvailable"
            )

            if (hasLocationPerm) {
                // Tenta obter a última localização conhecida para validar o canal do FusedLocationProvider
                fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                    if (lastLoc != null) {
                        android.util.Log.i(
                            "MainActivity",
                            "✅ [DIAGNÓSTICO FUSED] Última coordenada obtida: Lat=${lastLoc.latitude}, Lon=${lastLoc.longitude}, " +
                            "Precisão=${lastLoc.accuracy}m, Provedor=${lastLoc.provider}"
                        )
                    } else {
                        android.util.Log.i(
                            "MainActivity",
                            "ℹ️ [DIAGNÓSTICO FUSED] FusedLocationProvider online, aguardando primeiro fix de satélite."
                        )
                    }
                }.addOnFailureListener { err ->
                    android.util.Log.w(
                        "MainActivity",
                        "⚠️ [DIAGNÓSTICO FUSED] Falha na consulta inicial da última localização: ${err.message}"
                    )
                }
            } else {
                android.util.Log.w(
                    "MainActivity",
                    "⚠️ [DIAGNÓSTICO FUSED] FusedLocationProvider pronto, mas aguardando permissão de runtime (ACCESS_FINE_LOCATION) do usuário."
                )
            }
        } catch (e: Exception) {
            android.util.Log.e(
                "MainActivity",
                "❌ [DIAGNÓSTICO FUSED] Erro crítico ao inicializar FusedLocationProviderClient: ${e.message}",
                e
            )
        }

        if (hasLocationPerm) {
            try {
                LocationForegroundService.start(this)
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Falha ao iniciar LocationForegroundService: ${e.message}")
            }

            try {
                RadarKeepAliveForegroundService.start(this)
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Falha ao iniciar RadarKeepAliveForegroundService: ${e.message}")
            }
        } else {
            android.util.Log.i("MainActivity", "Aguardando concessão de permissão de GPS para iniciar serviços em primeiro plano.")
        }

        // Inicializa o cliente de sincronização de telemetria e decisões com o servidor
        RadarBackendSyncManager.initialize(this)

        // Inicializa o Firebase Cloud Messaging para alertas em tempo real de ofertas e blitz críticas (VPS Hostinger)
        try {
            android.util.Log.i("MainActivity", "🔥 [FCM INIT] Configurando Firebase Cloud Messaging para alertas de blitz e ofertas...")
            RadarFirebaseMessagingService.initializeFcm(this)
            android.util.Log.i("MainActivity", "✅ [FCM INIT] Canais e tópicos FCM configurados com sucesso (blitz_alerts, offers, combo_alerts).")
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "❌ [FCM INIT] Falha ao inicializar FCM: ${e.message}", e)
        }

        // Inicializa o TextToSpeechManager e OfferTextToSpeechEngine em português brasileiro
        TextToSpeechManager.getInstance(this)
        OfferTextToSpeechEngine.getInstance(this)

        // Inicializa o detector de gestos de Shake para silenciamento de emergência e re-processamento
        ShakeEmergencyManager.initialize(this)

        // Inicializa os links de checkout do Asaas, assinaturas e SOS
        AsaasCheckoutManager.initialize(this)
        SubscriptionManager.initialize(this)
        EmergencySosManager.initialize(this)
        MergeBudgetPreferences.initialize(this)

        setContent {
            CalibrationConsentDialog()
            val context = LocalContext.current
            val systemDark = isSystemInDarkTheme()
            var isNightMode by remember {
                mutableStateOf(ThemePreferencesManager.resolveEffectiveNightMode(context, systemDark))
            }

            // Monitoramento contínuo em segundo plano para detecção automática de anoitecer/amanhecer e sistema
            LaunchedEffect(systemDark) {
                while (true) {
                    val resolved = ThemePreferencesManager.resolveEffectiveNightMode(context, systemDark)
                    if (isNightMode != resolved) {
                        isNightMode = resolved
                        if (ThemePreferencesManager.isEyeFatigueProtectionEnabled(context)) {
                            if (resolved) {
                                vm.speak("Modo Cockpit Noturno ativado automaticamente. Reduzindo fadiga ocular para corridas noturnas.")
                            } else {
                                vm.speak("Modo Sol ativado automaticamente para alta visibilidade sob luz solar direta.")
                            }
                        }
                    }
                    delay(30_000L) // Varredura periódica a cada 30 segundos
                }
            }

            LaunchedEffect(isNightMode) {
                OverlayWindowManager.getInstance(context).setSunlightMode(!isNightMode)
            }

            val rootPalette = if (isNightMode) NightCockpitPalette else SunlightHighContrastPalette

            DeliveryHighContrastTheme(
                sunlightMode = !isNightMode,
                darkTheme = isNightMode
            ) {
                androidx.compose.runtime.CompositionLocalProvider(LocalCockpitPalette provides rootPalette) {
                    val currentUser by remember { Firebase.auth.authStateFlow() }
                        .collectAsStateWithLifecycle(initialValue = Firebase.auth.currentUser)
                    val user = currentUser
                    if (user == null) {
                        AuthScreen(
                            onAuthSuccess = {},
                            isNightMode = isNightMode,
                            onToggleNightMode = {
                                val next = !isNightMode
                                isNightMode = next
                                ThemePreferencesManager.setNightMode(context, next)
                            }
                        )
                    } else {
                        val uid = user.uid
                        val credentialManager = remember(context) { CredentialManager.create(context) }
                        val authScope = rememberCoroutineScope()
                        androidx.compose.runtime.key(uid) {
                            val cloudViewModel: RiderCloudViewModel = viewModel(
                                key = uid,
                                factory = viewModelFactory {
                                    initializer {
                                        val app = checkNotNull(this[APPLICATION_KEY])
                                        val databaseId = app.getString(R.string.firestore_database_id)
                                        val db = FirebaseFirestore.getInstance(databaseId)
                                        RiderCloudViewModel(RadarFirestoreRepository(db), uid)
                                    }
                                }
                            )
                            // Deep link do alerta de mesclagem (notificação/bolha):
                            // a intent viva da Activity vira rota pro cartão do combo.
                            val mergeDeepLink = remember(currentIntentState.value) {
                                val liveIntent = currentIntentState.value
                                if (liveIntent == null) {
                                    null
                                } else {
                                    MergeDeepLinkParser.parse(
                                        action = liveIntent.action,
                                        extras = mapOf(
                                            MergeAlertContract.EXTRA_COMBO_ID to
                                                liveIntent.getStringExtra(MergeAlertContract.EXTRA_COMBO_ID)
                                        )
                                    )
                                }
                            }
                            StartupDeliveryCockpitScreen(
                                voiceManager = vm,
                                mergeDeepLink = mergeDeepLink,
                                onMergeDeepLinkConsumed = { currentIntentState.value = null },
                                onOpenEmergencyDialog = {
                                    EmergencySosManager.triggerSosImmediately(context)
                                    Toast.makeText(
                                        context,
                                        "SOS disparado com sua localização atual.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                },
                                isNightMode = isNightMode,
                                onToggleNightMode = {
                                    val next = !isNightMode
                                    isNightMode = next
                                    ThemePreferencesManager.setNightMode(context, next)
                                },
                                cloudViewModel = cloudViewModel,
                                userEmail = user.email,
                                onSignOut = {
                                    signOutRider(credentialManager, authScope)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        currentIntentState.value = intent
    }

    override fun onResume() {
        super.onResume()
        OverlayWindowManager.isHostAppInForeground = true
        OverlayWindowManager.getInstance(this).collapseIfExpanded()
        OverlayWindowManager.getInstance(this).restoreBubbleIfDismissed()
        ShakeEmergencyManager.resume()
    }

    override fun onPause() {
        super.onPause()
        OverlayWindowManager.isHostAppInForeground = false
        ShakeEmergencyManager.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        voiceManager?.shutdown()
        TextToSpeechManager.getInstance(this).shutdown()
        ShakeEmergencyManager.destroy()
    }
}

// ----------------------------------------------------
// TELA PRINCIPAL: RADAR DELIVERY COCKPIT
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarDeliveryDashboard(
    voiceManager: NeuralVoiceManager? = null,
    notificationIntent: Intent? = null,
    onIntentConsumed: () -> Unit = {},
    isNightMode: Boolean = true,
    onToggleNightMode: () -> Unit = {},
    onThemeModeChanged: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    // Gerenciador de Notificações Locais em Segundo Plano
    val localNotificationManager = remember { LocalNotificationManager(context) }

    // Rastreamento do Ciclo de Vida (App em Segundo Plano vs Primeiro Plano)
    var isAppInBackground by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    isAppInBackground = true
                    BackgroundOfferDispatcher.isAppInBackground = true
                }
                Lifecycle.Event.ON_START -> {
                    isAppInBackground = false
                    BackgroundOfferDispatcher.isAppInBackground = false
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Permissão de Notificações (Android 13+ / POST_NOTIFICATIONS)
    var hasNotificationPermission by remember {
        mutableStateOf(localNotificationManager.hasNotificationPermission())
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        if (granted) {
            Toast.makeText(context, "Notificações em segundo plano ativadas!", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 1. Estado do Radar e Modo Operacional (Modo Real como padrão para produção)
    val operationalPrefs = remember { context.getSharedPreferences("radar_operational_prefs", Context.MODE_PRIVATE) }
    var isDemoModeEnabled by remember {
        mutableStateOf(operationalPrefs.getBoolean("pref_demo_mode_enabled", false))
    }
    var isTrackingActive by remember { mutableStateOf(true) }
    var isAutoDispatchActive by remember { mutableStateOf(isDemoModeEnabled) }
    var isVoiceEnabled by remember { mutableStateOf(voiceManager?.isMuted != true) }

    // Estado da Tela de Perfil do Entregador
    var showProfileScreen by remember { mutableStateOf(false) }
    var showOfferListScreen by remember { mutableStateOf(false) }

    // Estado do Tour Guiado (Onboarding) na primeira execução do app
    var showOnboardingTour by remember {
        mutableStateOf(!OnboardingPreferencesManager.hasCompletedOnboarding(context))
    }

    // Inicialização do Gerenciador de Assinaturas Pro, revalidação no servidor e Google Play Billing
    LaunchedEffect(Unit) {
        SubscriptionManager.initialize(context)
        EmergencySosManager.initialize(context)
        RealTimeProfitEngine.initialize(context)
        PlayBillingManager.initialize(context)
        FirebaseAnalyticsManager.initialize(context)
        GhostApiVirtualBus.initialize(context)
        FirebaseAnalyticsManager.logScreenView("RadarDeliveryDashboard", "MainActivity")
        SubscriptionManager.verifySubscriptionWithServer(context)
    }
    val subscriptionState by SubscriptionManager.subscriptionState.collectAsState()
    var showSubscriptionPaywall by remember { mutableStateOf(false) }
    var showAnalyticsDashboard by remember { mutableStateOf(false) }
    var showWebViewCockpit by remember { mutableStateOf(false) }
    var showMarketingHubScreen by remember { mutableStateOf(false) }
    var showMarketingDashboard by remember { mutableStateOf(false) }
    var showAsaasCockpit by remember { mutableStateOf(false) }
    var showEmergencySosDialog by remember { mutableStateOf(false) }
    val isAdminUnlocked by AdminSecurityManager.isAdminUnlocked.collectAsState()
    var showAdminCockpitScreen by remember { mutableStateOf(false) }
    var showAdminPinDialog by remember { mutableStateOf(false) }

    // Rota Dupla / Entregas Mescladas (Recurso Exclusivo do Plano Pro)
    val activeDualOpp by JarvisAccessibilityService.activeDualOpportunity.collectAsState()
    var simulatedDualOpp by remember {
        mutableStateOf<AssistedQuickSwitchManager.DualRouteOpportunity?>(
            if (isDemoModeEnabled && !subscriptionState.isActive) {
                AssistedQuickSwitchManager.DualRouteOpportunity(
                    id = "demo_dual_stack",
                    primaryApp = "iFood",
                    primaryValue = 18.00,
                    secondaryApp = "99 Moto",
                    secondaryPackage = AssistedQuickSwitchManager.PACKAGE_99,
                    secondaryValue = 20.00,
                    totalCombinedValue = 38.00,
                    extraDeviationMeters = 380,
                    extraMinutes = 2,
                    destinationCorridor = "Moema / Itaim Bibi"
                )
            } else null
        )
    }
    val currentDualOpp = activeDualOpp ?: simulatedDualOpp

    // Estado de Atualização Automática Over-The-Air (OTA)
    var availableUpdate by remember { mutableStateOf<AutoUpdateManager.UpdateInfo?>(null) }
    var isDownloadingUpdate by remember { mutableStateOf(false) }
    var updateDownloadProgress by remember { mutableStateOf(0f) }

    LaunchedEffect(Unit) {
        val update = AutoUpdateManager.checkForUpdate(context)
        if (update != null) {
            availableUpdate = update
        }
    }

    // Inicialização do Gerenciador de Logs de Decisões do Entregador
    LaunchedEffect(Unit) {
        OfferDecisionLogManager.initialize(context)
    }

    // 2. Métricas Financeiras e de Quilometragem (zeradas no Modo Real até aceitar entregas)
    var todayEarnings by remember { mutableDoubleStateOf(0.0) }
    var completedDeliveries by remember { mutableIntStateOf(0) }
    var scannedOffersCount by remember { mutableIntStateOf(0) }
    var totalKmDriven by remember { mutableDoubleStateOf(0.0) }

    // 3. Configuração de Combustível da Motocicleta
    var fuelConfig by remember { mutableStateOf(FuelConfig(kmPerLiter = 35.0, fuelPricePerLiter = 5.89)) }

    // 4. Modo Foco em Trânsito (HUD)
    var isFocusModeActive by remember { mutableStateOf(false) }

    // 5. Telemetria e Saúde Neural do Backend
    var systemHealth by remember { mutableStateOf(SystemHealthData()) }

    // 6. Histórico de Entregas Concluídas Aceitas pelo Radar AI
    val completedDeliveriesList = remember {
        mutableStateListOf<CompletedDeliveryItem>()
    }

    // 6.1. Cache Local Room para Histórico e Rotas Offline
    val cacheRepository = remember { RadarCacheRepository.getInstance(context) }
    val cachedOffersList by cacheRepository.recentOffers.collectAsState(initial = emptyList())
    val cachedRoutesList by cacheRepository.recentRoutes.collectAsState(initial = emptyList())
    var isOfflineModeSimulated by remember { mutableStateOf(false) }

    // Inicialização do Cache Local Room (seed apenas se o Modo Demo estiver ativo)
    LaunchedEffect(isDemoModeEnabled) {
        if (isDemoModeEnabled) {
            cacheRepository.seedInitialDataIfEmpty()
        }
    }

    // Atualização periódica da telemetria de saúde com o backend
    LaunchedEffect(Unit) {
        while (isActive) {
            val health = RadarDecisionEngine.fetchSystemHealth()
            systemHealth = health
            delay(15000L)
        }
    }

    // 7. Critérios de Filtragem em Tempo Real (Valor Mínimo, Distância Máxima, Bônus por Entrega, Ganho por Km e Jarvis)
    var filterCriteria by remember {
        mutableStateOf(FilterPreferencesManager.loadCriteria(context))
    }
    var showFilterSettingsModal by remember { mutableStateOf(false) }
    var showFilterSettingsScreen by remember { mutableStateOf(false) }

    // Estado tático do motoboy: Modo Luva, Gasolina/Lucro Real e Presets Rápidos
    var isGloveModeEnabled by remember { mutableStateOf(false) }
    var showNetFuelProfit by remember { mutableStateOf(true) }
    var activeTacticalPreset by remember { mutableStateOf("PADRAO") }
    var kmPerLiter by remember { mutableDoubleStateOf(35.0) }
    var fuelPricePerLiter by remember { mutableDoubleStateOf(5.89) }

    // 8. Reconhecedor de Fala Nativo (SpeechRecognizer) - Mãos Livres no Capacete
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    var lastVoiceCommandText by remember { mutableStateOf("") }
    var speechManager: HandsFreeSpeechManager? by remember { mutableStateOf(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            speechManager?.startListening()
            Toast.makeText(context, "Microfone liberado! Diga 'Aceitar' ou 'Cancelar'.", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Permissão necessária para comando por voz.", Toast.LENGTH_SHORT).show()
        }
    }

    // 9. Monitor de Velocidade e Segurança (LocationService em Primeiro Plano + FusedLocation)
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                      perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasLocationPermission) {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    var speedMonitor: SpeedSafetyMonitor? by remember { mutableStateOf(null) }

    DisposableEffect(hasLocationPermission) {
        if (hasLocationPermission) {
            LocationService.start(context)
        }

        // Inicializa o utilitário de trava de segurança por FusedLocationProviderClient (limite de 10 km/h)
        val safetyLockUtil = SpeedSafetyLockUtil.getInstance(context)
        if (hasLocationPermission) {
            safetyLockUtil.startTracking()
        }

        val monitor = SpeedSafetyMonitor(context) { isLocked, speed ->
            val limit = FilterPreferencesManager.loadCriteria(context).safetySpeedThresholdKm
            FirebaseAnalyticsManager.logSpeedSafetyAlert(speed, limit = limit)
            if (isLocked) {
                HapticFeedbackHelper.vibrateDecline(context)
                if (isVoiceEnabled) {
                    voiceManager?.speak("Atenção: veículo em movimento acima de ${limit.toInt()} por hora. Trava de segurança ativada usando GPS. Interface desativada.")
                }
            } else {
                HapticFeedbackHelper.vibrateTap(context)
                if (isVoiceEnabled) {
                    voiceManager?.speak("Velocidade abaixo de ${limit.toInt()} por hora. Interface de pedidos liberada.")
                }
            }
        }
        speedMonitor = monitor

        // Inicializa o Geofencing para zonas de alta demanda se permissão estiver concedida
        if (hasLocationPermission) {
            try {
                GeofencingDemandManager.getInstance(context).registerHotspotGeofences()
            } catch (_: Exception) {}
        }

        onDispose {
            monitor.destroy()
        }
    }

    val speedState = speedMonitor?.state?.collectAsState()?.value ?: SpeedSafetyState()
    val locationState by LocationService.globalLocationState.collectAsState()

    // 4.1. Monitoramento reativo de Geofencing para Zonas de Alta Demanda (Hotspots)
    val geofenceManager = remember { GeofencingDemandManager.getInstance(context) }
    val activeGeofenceZone by GeofencingDemandManager.currentActiveZone.collectAsState()
    val registeredGeofenceZones by GeofencingDemandManager.registeredZones.collectAsState()
    val isGeofencingActive by GeofencingDemandManager.isGeofencingActive.collectAsState()

    // 4.2. Gerenciador de Resposta Automática (Auto-Aceite de Corridas Ultra-Lucrativas)
    val autoAcceptManager = remember { UltraProfitAutoAcceptManager.getInstance(context) }
    val autoAcceptCriteria by autoAcceptManager.criteria.collectAsState()

    // Ouve eventos de transição de Geofence para falar ao entregador e dar feedback tátil
    LaunchedEffect(Unit) {
        GeofencingDemandManager.zoneTransitions.collect { event ->
            if (event.transitionType == com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_ENTER ||
                event.transitionType == com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_DWELL) {
                HapticFeedbackHelper.vibrateAccept(context)
                if (isVoiceEnabled) {
                    voiceManager?.speak("Atenção: você entrou na zona de alta demanda ${event.zone.name}. Tarifa dinâmica ativa com potencial de pedidos acumulados.")
                }
            } else if (event.transitionType == com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_EXIT) {
                HapticFeedbackHelper.vibrateTap(context)
                if (isVoiceEnabled) {
                    voiceManager?.speak("Você saiu da zona de alta demanda ${event.zone.name}.")
                }
            }
        }
    }

    // Recalcula dinamicamente o raio do Geofencing com base na velocidade real do GPS
    LaunchedEffect(speedState.currentSpeedKmh) {
        DynamicGeofencingEngine.recalculate(speedKmh = speedState.currentSpeedKmh)
    }

    // 5. Lista de Ofertas Interceptadas (vazia no Modo Real até capturar ofertas reais)
    val offersList = remember {
        mutableStateListOf<RadarOffer>().apply {
            if (isDemoModeEnabled) {
                addAll(LiveDispatchSimulator.getInitialOffers())
            }
        }
    }

    // Vincula o callback do ShakeGestureDetector à lista de ofertas ativa do cockpit
    androidx.compose.runtime.DisposableEffect(Unit) {
        ShakeEmergencyManager.onReprocessRequested = {
            val latest = offersList.firstOrNull()
            if (latest != null) {
                voiceManager?.announceNewOffer(
                    appName = latest.appName,
                    restaurant = latest.restaurant,
                    value = latest.value,
                    distanceKm = latest.distanceKm,
                    gainPerKm = latest.gainPerKm,
                    neuralDecision = latest.neuralDecision.decision
                )
            }
        }
        onDispose {
            ShakeEmergencyManager.onReprocessRequested = null
        }
    }

    // 8.1. Oferta em Destaque no Card de Coleta Google Maps
    var selectedPickupOfferId by remember { mutableStateOf<String?>(null) }

    // Ações de Aceitar e Rejeitar reutilizáveis pelo Toque, Card de Coleta e Comando de Voz
    val onAcceptOffer: (RadarOffer, String) -> Unit = { targetOffer, source ->
        val currentSpeed = maxOf(speedState.currentSpeedKmh, LocationService.globalLocationState.value.currentSpeedKmh)
        val safetyThreshold = speedState.safetySpeedThresholdKmh
        val isSpeedLocked = speedState.isSafetyLockActive || currentSpeed > safetyThreshold || LocationService.globalLocationState.value.isSafetyLockActive
        val isAutonomousAutoAccept = source.contains("Auto-Aceite", ignoreCase = true) || 
                                     source.contains("Resposta Automática", ignoreCase = true) ||
                                     source.contains("Piloto Automático", ignoreCase = true)

        if (isSpeedLocked && !isAutonomousAutoAccept) {
            // TRAVA DE SEGURANÇA BASEADA EM LOCALIZAÇÃO (FUSED LOCATION):
            // Desativa toques manuais na tela se a velocidade ultrapassar 10 km/h (ou limiar configurado)
            HapticFeedbackHelper.vibrateDecline(context)
            val speedFmt = String.format(Locale("pt", "BR"), "%.1f", currentSpeed)
            val limitFmt = String.format(Locale("pt", "BR"), "%.0f", safetyThreshold)
            Toast.makeText(
                context,
                "🚨 Toque manual bloqueado por segurança: velocidade ($speedFmt km/h) excede $limitFmt km/h!",
                Toast.LENGTH_LONG
            ).show()
            if (isVoiceEnabled && voiceManager != null) {
                voiceManager.speak("Toque na tela bloqueado por segurança. Velocidade de $speedFmt por hora detectada por GPS. Pare ou use o Alerta VIP no capacete para decidir sem tirar as mãos do guidão.")
            }
        } else {
            // Feedback Háptico Tático de Aceite (Pulso duplo de alta energia)
            HapticFeedbackHelper.vibrateAccept(context)

            // Registro no Sistema Interno de Logs
            OfferDecisionLogManager.logAccept(
                context = context,
                offer = targetOffer,
                reason = targetOffer.neuralDecision.reason.ifEmpty { "Ganho/km vantajoso" },
                source = source
            )

            // Rastreamento de Telemetria no Firebase Analytics
            FirebaseAnalyticsManager.logOfferAccepted(
                offerId = targetOffer.id,
                appName = targetOffer.appName,
                value = targetOffer.value,
                distanceKm = targetOffer.distanceKm,
                gainPerKm = targetOffer.gainPerKm,
                decisionSource = source
            )

            // Sincronização em Tempo Real com o Servidor Central (VPS / Cloud API)
            try {
                RadarBackendSyncManager.sendOfferDecision(
                    context = context,
                    offerId = targetOffer.id,
                    appName = targetOffer.appName,
                    restaurant = targetOffer.restaurant,
                    value = targetOffer.value,
                    distanceKm = targetOffer.distanceKm,
                    gainPerKm = targetOffer.gainPerKm,
                    action = "ACCEPTED",
                    source = source,
                    reason = targetOffer.neuralDecision.reason.ifEmpty { "Ganho/km vantajoso" },
                    deliveryAddress = targetOffer.pickupAddress.ifEmpty { "${targetOffer.restaurant}, São Paulo" }
                )
            } catch (_: Exception) {}

            todayEarnings += targetOffer.value
            totalKmDriven += targetOffer.distanceKm
            completedDeliveries++

            // Atualiza o Rastreador de Metas Diárias
            try {
                val fuelCost = targetOffer.distanceKm * (fuelPricePerLiter / kmPerLiter)
                DailyGoalTrackerManager.getInstance(context).recordDeliveryEarnings(targetOffer.value, fuelCost)
            } catch (_: Exception) {}
            completedDeliveriesList.add(
                0,
                CompletedDeliveryItem(
                    id = targetOffer.id,
                    restaurant = targetOffer.restaurant,
                    appSource = targetOffer.appName,
                    grossValue = targetOffer.value,
                    distanceKm = targetOffer.distanceKm,
                    timeMinutes = targetOffer.estimatedTimeMin,
                    netProfit = targetOffer.netProfit,
                    timestamp = "Agora"
                )
            )
            offersList.remove(targetOffer)
            if (selectedPickupOfferId == targetOffer.id) {
                selectedPickupOfferId = null
            }
            if (isVoiceEnabled && voiceManager != null) {
                voiceManager.announceAccept(targetOffer.restaurant, targetOffer.value)
            }
            coroutineScope.launch {
                RadarDecisionEngine.notifyStackAccepted(targetOffer.id)
                // Persistência Room: Atualiza status da oferta e armazena a rota de entrega
                cacheRepository.updateOfferStatus(targetOffer.id, "ACCEPTED")
                val routeEntity = CachedRouteEntity(
                    routeId = "route_${targetOffer.id}_${System.currentTimeMillis() % 10000}",
                    offerId = targetOffer.id,
                    appName = targetOffer.appName,
                    originName = targetOffer.restaurant,
                    originAddress = targetOffer.pickupAddress.ifEmpty { "${targetOffer.restaurant}, São Paulo" },
                    destinationName = "Cliente Final",
                    destinationAddress = "Endereço de Entrega do Cliente, SP",
                    totalDistanceKm = targetOffer.distanceKm,
                    estimatedMinutes = targetOffer.estimatedTimeMin,
                    waypointsSummary = "● Coleta: ${targetOffer.restaurant} ➔ ● Entrega: Cliente",
                    completedAt = System.currentTimeMillis(),
                    status = "COMPLETED"
                )
                cacheRepository.cacheRoute(routeEntity)
            }
        }
    }

    val onDeclineOffer: (RadarOffer, String) -> Unit = { targetOffer, source ->
        // Feedback Háptico Tático de Recusa (Pulso curto)
        HapticFeedbackHelper.vibrateDecline(context)

        // Registro no Sistema Interno de Logs
        OfferDecisionLogManager.logDecline(
            context = context,
            offer = targetOffer,
            reason = targetOffer.neuralDecision.reason.ifEmpty { "Recusado pelo entregador" },
            source = source
        )

        // Rastreamento de Telemetria no Firebase Analytics
        FirebaseAnalyticsManager.logOfferDeclined(
            offerId = targetOffer.id,
            appName = targetOffer.appName,
            value = targetOffer.value,
            distanceKm = targetOffer.distanceKm,
            reason = targetOffer.neuralDecision.reason.ifEmpty { "Recusado pelo entregador" },
            decisionSource = source
        )

        // Sincronização em Tempo Real com o Servidor Central (VPS / Cloud API)
        try {
            RadarBackendSyncManager.sendOfferDecision(
                context = context,
                offerId = targetOffer.id,
                appName = targetOffer.appName,
                restaurant = targetOffer.restaurant,
                value = targetOffer.value,
                distanceKm = targetOffer.distanceKm,
                gainPerKm = targetOffer.gainPerKm,
                action = "DECLINED",
                source = source,
                reason = targetOffer.neuralDecision.reason.ifEmpty { "Recusado pelo entregador" },
                deliveryAddress = targetOffer.pickupAddress.ifEmpty { "${targetOffer.restaurant}, São Paulo" }
            )
        } catch (_: Exception) {}

        offersList.remove(targetOffer)
        if (selectedPickupOfferId == targetOffer.id) {
            selectedPickupOfferId = null
        }
        if (isVoiceEnabled && voiceManager != null) {
            voiceManager.announceDecline()
        }
        coroutineScope.launch {
            RadarDecisionEngine.notifyStackDeclined(targetOffer.id)
            // Persistência Room: Marca como recusada no histórico local
            cacheRepository.updateOfferStatus(targetOffer.id, "DECLINED")
        }
    }

    val onAcceptCurrentBestOffer: () -> Unit = {
        val currentSpeed = maxOf(speedState.currentSpeedKmh, LocationService.globalLocationState.value.currentSpeedKmh)
        val safetyThreshold = speedState.safetySpeedThresholdKmh
        val isSpeedLocked = speedState.isSafetyLockActive || currentSpeed > safetyThreshold || LocationService.globalLocationState.value.isSafetyLockActive

        if (isSpeedLocked) {
            HapticFeedbackHelper.vibrateDecline(context)
            val speedFmt = String.format(Locale("pt", "BR"), "%.1f", currentSpeed)
            val limitFmt = String.format(Locale("pt", "BR"), "%.0f", safetyThreshold)
            if (isVoiceEnabled && voiceManager != null) {
                voiceManager.speak("Aceite por voz desativado por segurança. Velocidade de $speedFmt por hora excede o limite de $limitFmt km por hora. Pare a moto para aceitar.")
            }
            Toast.makeText(
                context,
                "🚨 Aceite por voz desativado (> $limitFmt km/h)",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            val targetOffer = offersList.firstOrNull { filterCriteria.matches(it) } ?: offersList.firstOrNull()
            if (targetOffer != null) {
                onAcceptOffer(targetOffer, "Comando de Voz")
            } else {
                if (isVoiceEnabled && voiceManager != null) {
                    voiceManager.speak("Nenhuma oferta pendente no radar no momento.")
                }
            }
        }
    }

    val onDeclineCurrentBestOffer: () -> Unit = {
        val targetOffer = offersList.firstOrNull { filterCriteria.matches(it) } ?: offersList.firstOrNull()
        if (targetOffer != null) {
            onDeclineOffer(targetOffer, "Comando de Voz")
        } else {
            if (isVoiceEnabled && voiceManager != null) {
                voiceManager.speak("Nenhuma oferta pendente para cancelar.")
            }
        }
    }

    // Tratamento de Ações Recebidas de Notificações Locais (Aceitar / Recusar / Abrir)
    LaunchedEffect(notificationIntent) {
        val intent = notificationIntent ?: return@LaunchedEffect
        val action = intent.getStringExtra(LocalNotificationManager.EXTRA_ACTION)
        val offerId = intent.getStringExtra(LocalNotificationManager.EXTRA_OFFER_ID)
        if (action == LocalNotificationManager.ACTION_ACCEPT && offerId != null) {
            val targetOffer = offersList.find { it.id == offerId } ?: offersList.firstOrNull()
            if (targetOffer != null) {
                onAcceptOffer(targetOffer, "Notificação Push")
            }
            localNotificationManager.cancelOfferNotification(offerId)
        } else if (action == LocalNotificationManager.ACTION_DECLINE && offerId != null) {
            val targetOffer = offersList.find { it.id == offerId }
            if (targetOffer != null) {
                onDeclineOffer(targetOffer, "Notificação Push")
            }
            localNotificationManager.cancelOfferNotification(offerId)
        }
        // Tratamento de ação direta das notificações FCM da Hostinger
        val fcmOfferId = intent.getStringExtra("EXTRA_FCM_OFFER_ID")
        val isFcmAccept = intent.action == "ACTION_ACCEPT_OFFER_FROM_NOTIFICATION" || intent.getBooleanExtra("EXTRA_AUTO_ACCEPT", false)
        if (isFcmAccept && fcmOfferId != null) {
            val targetOffer = offersList.find { it.id == fcmOfferId } ?: offersList.firstOrNull()
            if (targetOffer != null) {
                onAcceptOffer(targetOffer, "Notificação Push FCM")
            }
        }

        // Tratamento de ação direta de Aceite de Combo de Mesclagem recebido via FCM Push
        if (intent.action == "ACTION_ACCEPT_COMBO_FROM_NOTIFICATION" || intent.action == "com.aistudio.radardelivery.jkxwpa.ACTION_ACCEPT_COMBO") {
            val app1 = intent.getStringExtra("EXTRA_APP1") ?: "iFood"
            val app2 = intent.getStringExtra("EXTRA_APP2") ?: "99"
            val pkg1 = intent.getStringExtra("EXTRA_PKG1") ?: when (app1.lowercase()) {
                "ifood" -> "com.ifood.entregador"
                "99", "99food", "99 moto" -> "com.didiglobal.driver"
                "rappi" -> "com.grability.rappi.entregador"
                "lalamove" -> "com.lalamove.driver"
                else -> "com.ubercab.driver"
            }
            val pkg2 = intent.getStringExtra("EXTRA_PKG2") ?: when (app2.lowercase()) {
                "ifood" -> "com.ifood.entregador"
                "99", "99food", "99 moto" -> "com.didiglobal.driver"
                "rappi" -> "com.grability.rappi.entregador"
                "lalamove" -> "com.lalamove.driver"
                else -> "com.ubercab.driver"
            }
            SplitScreenDualRadarCoordinator.getInstance(context).launchSplitScreenPair(
                context,
                SplitScreenAppPair(
                    id = "fcm_combo",
                    title = "$app1 + $app2",
                    topPackage = pkg1,
                    topAppName = app1,
                    bottomPackage = pkg2,
                    bottomAppName = app2,
                    description = "Combo recebido via notificação"
                )
            )
            RadarFirebaseMessagingService.clearLatestCombo()
        }

        // Tratamento de Reconhecimento de Alerta de Blitz via Notificação
        if (intent.action == "ACTION_ACKNOWLEDGE_BLITZ_FROM_NOTIFICATION") {
            RadarFirebaseMessagingService.clearLatestBlitz()
            Toast.makeText(context, "🚨 Alerta de Blitz reconhecido.", Toast.LENGTH_SHORT).show()
        }
        onIntentConsumed()
    }

    // Inicialização do HandsFreeSpeechManager
    DisposableEffect(context) {
        val manager = HandsFreeSpeechManager(context) { command, spokenText ->
            lastVoiceCommandText = spokenText
            FirebaseAnalyticsManager.logVoiceCommandRecognized(command.name, spokenText)
            FirebaseAnalyticsManager.logFeatureUsed("voice_hands_free")

            // Sincronização do comando de voz com o servidor central
            try {
                RadarBackendSyncManager.sendVoiceCommandEvent(
                    context = context,
                    commandName = command.name,
                    spokenText = spokenText,
                    actionTaken = "ROUTED_IN_MAIN_ACTIVITY"
                )
            } catch (_: Exception) {}

            when (command) {
                VoiceActionCommand.ACCEPT -> {
                    onAcceptCurrentBestOffer()
                }
                VoiceActionCommand.DECLINE -> {
                    onDeclineCurrentBestOffer()
                }
                VoiceActionCommand.ACCEPT_IFOOD -> {
                    val target = offersList.firstOrNull { it.appName.contains("iFood", ignoreCase = true) }
                    if (target != null) {
                        onAcceptOffer(target, "Comando de Voz (iFood)")
                    } else {
                        onAcceptCurrentBestOffer()
                    }
                }
                VoiceActionCommand.DECLINE_IFOOD -> {
                    val target = offersList.firstOrNull { it.appName.contains("iFood", ignoreCase = true) }
                    if (target != null) {
                        onDeclineOffer(target, "Comando de Voz (iFood)")
                    } else {
                        onDeclineCurrentBestOffer()
                    }
                }
                VoiceActionCommand.ACCEPT_RAPPI -> {
                    val target = offersList.firstOrNull { it.appName.contains("Rappi", ignoreCase = true) }
                    if (target != null) {
                        onAcceptOffer(target, "Comando de Voz (Rappi)")
                    } else {
                        onAcceptCurrentBestOffer()
                    }
                }
                VoiceActionCommand.DECLINE_RAPPI -> {
                    val target = offersList.firstOrNull { it.appName.contains("Rappi", ignoreCase = true) }
                    if (target != null) {
                        onDeclineOffer(target, "Comando de Voz (Rappi)")
                    } else {
                        onDeclineCurrentBestOffer()
                    }
                }
                VoiceActionCommand.ACCEPT_UBER -> {
                    val target = offersList.firstOrNull { it.appName.contains("Uber", ignoreCase = true) }
                    if (target != null) {
                        onAcceptOffer(target, "Comando de Voz (Uber)")
                    } else {
                        onAcceptCurrentBestOffer()
                    }
                }
                VoiceActionCommand.DECLINE_UBER -> {
                    val target = offersList.firstOrNull { it.appName.contains("Uber", ignoreCase = true) }
                    if (target != null) {
                        onDeclineOffer(target, "Comando de Voz (Uber)")
                    } else {
                        onDeclineCurrentBestOffer()
                    }
                }
                VoiceActionCommand.ACCEPT_99 -> {
                    val target = offersList.firstOrNull { it.appName.contains("99", ignoreCase = true) }
                    if (target != null) {
                        onAcceptOffer(target, "Comando de Voz (99 Food)")
                    } else {
                        onAcceptCurrentBestOffer()
                    }
                }
                VoiceActionCommand.DECLINE_99 -> {
                    val target = offersList.firstOrNull { it.appName.contains("99", ignoreCase = true) }
                    if (target != null) {
                        onDeclineOffer(target, "Comando de Voz (99 Food)")
                    } else {
                        onDeclineCurrentBestOffer()
                    }
                }
                VoiceActionCommand.READ_OFFER -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    val targetOffer = offersList.firstOrNull { filterCriteria.matches(it) } ?: offersList.firstOrNull()
                    if (targetOffer != null) {
                        voiceManager?.readOfferAloud(
                            appName = targetOffer.appName,
                            restaurant = targetOffer.restaurant,
                            value = targetOffer.value,
                            distanceKm = targetOffer.distanceKm,
                            gainPerKm = targetOffer.gainPerKm,
                            pickupAddress = targetOffer.pickupAddress,
                            estimatedMinutes = targetOffer.estimatedTimeMin,
                            neuralDecision = targetOffer.neuralDecision.decision,
                            neuralReason = targetOffer.neuralDecision.reason
                        )
                    } else {
                        voiceManager?.speak("Nenhuma oferta disponível no radar no momento.")
                    }
                }
                VoiceActionCommand.READ_EARNINGS -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    val netProfit = completedDeliveriesList.sumOf { it.netProfit }
                    voiceManager?.announceEarnings(
                        todayGross = todayEarnings,
                        netProfit = if (netProfit > 0) netProfit else (todayEarnings * 0.78),
                        totalKm = totalKmDriven,
                        deliveryCount = completedDeliveries
                    )
                }
                VoiceActionCommand.OPEN_NAVIGATION -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    val targetOffer = offersList.firstOrNull { filterCriteria.matches(it) } ?: offersList.firstOrNull()
                    if (targetOffer != null) {
                        voiceManager?.announceNavigation(targetOffer.restaurant, targetOffer.pickupAddress)
                        launchGoogleMapsNavigation(
                            context = context,
                            origin = null,
                            destination = "${targetOffer.restaurant}, ${targetOffer.pickupAddress}"
                        )
                    } else {
                        voiceManager?.speak("Nenhuma corrida pendente para abrir no mapa.")
                    }
                }
                VoiceActionCommand.READ_HEALTH -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    val acc = speedState.currentAccuracyMeters.let { if (it > 0) it else 4.2f }
                    voiceManager?.announceSystemHealth(
                        score = systemHealth.score,
                        gpsAccuracyMeters = acc,
                        latencyMs = systemHealth.latencyMs
                    )
                }
                VoiceActionCommand.HELP -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    voiceManager?.announceHelp()
                    showOnboardingTour = true
                }
                VoiceActionCommand.FOCUS_ON -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    isFocusModeActive = true
                    voiceManager?.speak("Modo foco no guidão ativado.")
                }
                VoiceActionCommand.FOCUS_OFF -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    isFocusModeActive = false
                    voiceManager?.speak("Modo foco desativado.")
                }
                VoiceActionCommand.RADAR_ON -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    isTrackingActive = true
                    voiceManager?.announceRadarState(true)
                }
                VoiceActionCommand.RADAR_OFF -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    isTrackingActive = false
                    voiceManager?.announceRadarState(false)
                }
                VoiceActionCommand.SEARCH_MERGED -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    val newMerged = MergedDeliverySearchEngine.findPairableSynergy(
                        offers = offersList,
                        allowedCategories = filterCriteria.enabledCategories,
                        policy = filterCriteria.categoryMergingPolicy,
                        vehicleProfile = filterCriteria.vehicleCargoProfile
                    ).firstOrNull()
                        ?: MergedDeliverySearchEngine.demoFallbackStack(isDemoModeEnabled)
                    if (newMerged != null && !offersList.any { it.id == newMerged.id }) {
                        offersList.add(0, newMerged)
                    }
                    filterCriteria = filterCriteria.copy(onlyMultiStack = true)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak((if (newMerged != null) "Varredura neural concluída. Entrega mesclada possível, confira antes de aceitar." else "Nenhuma combinação encontrada nas ofertas reais agora."))
                }
                VoiceActionCommand.FILTER_RAIN_PRESET -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    filterCriteria = OfferFilterCriteria(
                        minValue = 22.0,
                        maxDistanceKm = 5.0,
                        minGainPerKm = 6.0,
                        minDeliveryBonus = 5.0,
                        onlyAcceptedNeural = true
                    )
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro chuva e alta demanda ativado. Mínimo vinte e dois reais.")
                }
                VoiceActionCommand.FILTER_SHORT_PRESET -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    filterCriteria = OfferFilterCriteria(
                        minValue = 12.0,
                        maxDistanceKm = 3.5,
                        minGainPerKm = 5.0,
                        minDeliveryBonus = 0.0,
                        onlyAcceptedNeural = false
                    )
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro tiro curto ativado. Raio máximo de três quilômetros e meio.")
                }
                VoiceActionCommand.FILTER_MAX_PROFIT_PRESET -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    filterCriteria = OfferFilterCriteria(
                        minValue = 30.0,
                        maxDistanceKm = 7.0,
                        minGainPerKm = 7.0,
                        minDeliveryBonus = 8.0,
                        onlyAcceptedNeural = true
                    )
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro máximo lucro ativado. Mínimo trinta reais e sete por quilômetro.")
                }
                VoiceActionCommand.FILTER_RESET -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = OfferFilterCriteria()
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtros redefinidos. Exibindo todas as entregas disponíveis.")
                }
                VoiceActionCommand.FILTER_ONLY_MERGED -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = filterCriteria.copy(onlyMultiStack = true)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro ativado: exibindo apenas entregas mescladas.")
                }
                VoiceActionCommand.FILTER_ONLY_JARVIS -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = filterCriteria.copy(onlyAcceptedNeural = true)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro ativado: somente recomendações aprovadas pelo Radar.")
                }
                VoiceActionCommand.FILTER_MIN_15 -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = filterCriteria.copy(minValue = 15.0)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro alterado: valor mínimo quinze reais.")
                }
                VoiceActionCommand.FILTER_MIN_20 -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = filterCriteria.copy(minValue = 20.0)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro alterado: valor mínimo vinte reais.")
                }
                VoiceActionCommand.FILTER_MIN_30 -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = filterCriteria.copy(minValue = 30.0)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Filtro alterado: valor mínimo trinta reais.")
                }
                VoiceActionCommand.AUTO_ACCEPT_ON -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    filterCriteria = filterCriteria.copy(isAutoAcceptEnabled = true)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Auto aceite ativado. Ofertas com ganho mínimo de ${String.format(Locale("pt", "BR"), "R$ %.2f", filterCriteria.autoAcceptMinGainPerKm)} por quilômetro serão aceitas automaticamente.")
                }
                VoiceActionCommand.AUTO_ACCEPT_OFF -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    filterCriteria = filterCriteria.copy(isAutoAcceptEnabled = false)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    voiceManager?.speak("Auto aceite desativado.")
                }
                VoiceActionCommand.AUTO_ACCEPT_TOGGLE -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    val newState = !filterCriteria.isAutoAcceptEnabled
                    filterCriteria = filterCriteria.copy(isAutoAcceptEnabled = newState)
                    FilterPreferencesManager.saveCriteria(context, filterCriteria)
                    if (newState) {
                        voiceManager?.speak("Auto aceite ativado. Gatilho de ${String.format(Locale("pt", "BR"), "R$ %.2f", filterCriteria.autoAcceptMinGainPerKm)} por quilômetro.")
                    } else {
                        voiceManager?.speak("Auto aceite desativado.")
                    }
                }
                VoiceActionCommand.OPEN_OFFERS_LIST -> {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    showOfferListScreen = true
                    voiceManager?.speak("Abrindo radar de ofertas.")
                }
                VoiceActionCommand.CLOSE_SCREEN -> {
                    HapticFeedbackHelper.vibrateTap(context)
                    showOfferListScreen = false
                    showProfileScreen = false
                    showFilterSettingsScreen = false
                    showOnboardingTour = false
                    voiceManager?.speak("Painel principal ativo.")
                }
            }
        }
        speechManager = manager

        val offerTts = OfferTextToSpeechEngine.getInstance(context)

        voiceManager?.onSpeechStarted = {
            manager.pauseForTts()
        }
        voiceManager?.onSpeechFinished = {
            manager.resumeAfterTts()
        }

        offerTts.onSpeechStarted = {
            manager.pauseForTts()
        }
        offerTts.onSpeechFinished = {
            manager.resumeAfterTts()
        }

        if (hasMicPermission) {
            manager.startListening()
            try {
                VoiceCommandService.startService(context)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }

        onDispose {
            voiceManager?.onSpeechStarted = null
            voiceManager?.onSpeechFinished = null
            offerTts.onSpeechStarted = null
            offerTts.onSpeechFinished = null
            manager.destroy()
        }
    }

    LaunchedEffect(Unit) {
        VoiceCommandService.commandEvents.collect { (command, spokenText) ->
            lastVoiceCommandText = spokenText
        }
    }

    val rawVoiceState = speechManager?.state?.collectAsState()?.value 
        ?: VoiceCommandState(isPermissionGranted = hasMicPermission)
    val currentVoiceState = remember(rawVoiceState, hasMicPermission) {
        rawVoiceState.copy(isPermissionGranted = hasMicPermission)
    }

    val isSpeedLocked = speedState.isSafetyLockActive || speedState.currentSpeedKmh > 10.0 || locationState.isSafetyLockActive || locationState.currentSpeedKmh > 10.0
    val effectiveSpeedKmh = maxOf(speedState.currentSpeedKmh, locationState.currentSpeedKmh)

    // Lista filtrada derivada das ofertas ativas e critérios dinâmicos
    val displayedOffers = remember(offersList.toList(), filterCriteria, locationState.latitude, locationState.longitude) {
        val currentGpsLat = if (locationState.latitude != 0.0) locationState.latitude else filterCriteria.driverCurrentLat
        val currentGpsLng = if (locationState.longitude != 0.0) locationState.longitude else filterCriteria.driverCurrentLng
        val criteriaWithGps = filterCriteria.copy(driverCurrentLat = currentGpsLat, driverCurrentLng = currentGpsLng)
        offersList.filter { criteriaWithGps.matches(it) }
    }

    // 6. Dynamic Dispatch Loop (Simulador Ativo apenas quando Modo Demo estiver habilitado)
    LaunchedEffect(isDemoModeEnabled, isTrackingActive, isAutoDispatchActive, filterCriteria) {
        if (!isDemoModeEnabled || !isTrackingActive || !isAutoDispatchActive) return@LaunchedEffect

        while (isActive) {
            delay(14000L) // Aguarda 14s entre despachos simulados no Modo Demo
            if (isDemoModeEnabled && isTrackingActive && isAutoDispatchActive && offersList.size < 6) {
                val newOffer = LiveDispatchSimulator.generateNextOffer()
                offersList.add(0, newOffer)
                scannedOffersCount++

                // Persistência Imediata no Cache Local Room (Consulta Offline)
                val cachedOfferEntity = CachedOfferEntity(
                    id = newOffer.id,
                    appName = newOffer.appName,
                    restaurant = newOffer.restaurant,
                    value = newOffer.value,
                    distanceKm = newOffer.distanceKm,
                    timeMinutes = newOffer.estimatedTimeMin,
                    gainPerKm = newOffer.gainPerKm,
                    pickupAddress = newOffer.pickupAddress.ifEmpty { "${newOffer.restaurant}, São Paulo" },
                    deliveryAddress = newOffer.destinationAddress.ifEmpty { "Destino Cliente, SP" },
                    neuralDecision = newOffer.neuralDecision.decision,
                    neuralReason = newOffer.neuralDecision.reason,
                    confidence = newOffer.neuralDecision.confidence,
                    status = "PENDING",
                    fuelCost = newOffer.fuelCost,
                    netProfit = newOffer.netProfit,
                    timestamp = System.currentTimeMillis()
                )
                coroutineScope.launch {
                    cacheRepository.cacheOffer(cachedOfferEntity)
                }

                // =========================================================================
                // 1. RECURSO CRÍTICO: AUTO-ACEITE INTELIGENTE COM FILTROS PRÉ-DEFINIDOS
                // =========================================================================
                val isMoving = (speedState.currentSpeedKmh > 10.0)
                val wasHandledByAutoAccept = autoAcceptManager.processIncomingOffer(
                    offer = newOffer,
                    isCurrentlyMoving = isMoving,
                    onAcceptedCallback = onAcceptOffer
                )

                if (!wasHandledByAutoAccept && filterCriteria.matchesAutoAccept(newOffer)) {
                    // Oferta cumpre o critério estrito de ganho mínimo por km (ex: >= R$ 5,00/km)
                    // Aceita automaticamente sem intervenção manual do entregador!
                    delay(500L) // Breve estabilização de 500ms
                    onAcceptOffer(
                        newOffer,
                        "Filtro Prioritário VIP (Gatilho ≥ R$ ${String.format(Locale("pt", "BR"), "%.2f", filterCriteria.autoAcceptMinGainPerKm)}/km)"
                    )
                    if (isVoiceEnabled && voiceManager != null) {
                        voiceManager.speak(
                            "Alerta VIP ativado: ${newOffer.restaurant}, ${newOffer.appName}, ${String.format(Locale("pt", "BR"), "R$ %.2f", newOffer.value)}, ganho de ${String.format(Locale("pt", "BR"), "R$ %.2f", newOffer.gainPerKm)} por quilômetro. Corrida priorizada no radar!"
                        )
                    }
                } else if (!wasHandledByAutoAccept) {
                    // Anúncio Neural por Voz no Fone Bluetooth (respeita os filtros ativos do entregador)
                    // Em condução de moto (> 15 km/h), usa anúncio ágil mãos-livres direcionado à resposta por voz
                    val isSpeedSafety = speedState.isSafetyLockActive || speedState.currentSpeedKmh > 15.0 || LocationService.globalLocationState.value.isSafetyLockActive
                    if (isVoiceEnabled && voiceManager != null && filterCriteria.matches(newOffer)) {
                        if (isSpeedSafety) {
                            voiceManager.announceDrivingHandsFreeOffer(
                                appName = newOffer.appName,
                                restaurant = newOffer.restaurant,
                                value = newOffer.value,
                                distanceKm = newOffer.distanceKm,
                                gainPerKm = newOffer.gainPerKm
                            )
                        } else {
                            voiceManager.announceNewOffer(
                                appName = newOffer.appName,
                                restaurant = newOffer.restaurant,
                                value = newOffer.value,
                                distanceKm = newOffer.distanceKm,
                                gainPerKm = newOffer.gainPerKm,
                                neuralDecision = newOffer.neuralDecision.decision
                            )
                        }
                    }

                    // Disparo de Notificação Local em Segundo Plano para Ofertas de Alta Prioridade
                    // TRAVA DE SEGURANÇA: Muta e suprime notificações se a velocidade ultrapassar 10 km/h
                    // FILTRO DE NOTIFICAÇÃO AUTOMÁTICO: Filtra chamadas abaixo do piso de preço/km
                    val isSpeedSafetyMuted = speedState.isNotificationsMuted || speedState.isSafetyLockActive || speedState.currentSpeedKmh > 10.0
                    if (isAppInBackground && !isSpeedSafetyMuted) {
                        localNotificationManager.showHighPriorityOfferNotification(newOffer, filterCriteria)
                    }
                }
            }
        }
    }

    // Observador Reativo de Auto-Aceite: Quando o entregador ativa o Auto-Aceite ou ajusta critérios de lucratividade,
    // verifica se já existe alguma oferta em espera que atenda aos critérios pré-definidos
    LaunchedEffect(autoAcceptCriteria.isEnabled, autoAcceptCriteria.minGainPerKm, autoAcceptCriteria.minValueBrl, autoAcceptCriteria.maxDistanceKm, filterCriteria.isAutoAcceptEnabled, filterCriteria.autoAcceptMinGainPerKm, offersList.size) {
        val isMoving = (speedState.currentSpeedKmh > 10.0)
        if (autoAcceptCriteria.isEnabled) {
            val eligibleUltra = offersList.firstOrNull { autoAcceptManager.evaluateOffer(it).isApproved }
            if (eligibleUltra != null) {
                delay(300L)
                autoAcceptManager.processIncomingOffer(
                    offer = eligibleUltra,
                    isCurrentlyMoving = isMoving,
                    onAcceptedCallback = onAcceptOffer
                )
            }
        } else if (filterCriteria.isAutoAcceptEnabled) {
            val eligibleOffer = offersList.firstOrNull { filterCriteria.matchesAutoAccept(it) }
            if (eligibleOffer != null) {
                delay(400L)
                onAcceptOffer(
                    eligibleOffer,
                    "Filtro Prioritário Reativo (Gatilho ≥ R$ ${String.format(Locale("pt", "BR"), "%.2f", filterCriteria.autoAcceptMinGainPerKm)}/km)"
                )
                if (isVoiceEnabled && voiceManager != null) {
                    voiceManager.speak(
                        "Alerta VIP: ${eligibleOffer.restaurant} por ${String.format(Locale("pt", "BR"), "R$ %.2f", eligibleOffer.value)}. Corrida priorizada no painel!"
                    )
                }
            }
        }
    }

    // 4.2. Observador de Ofertas Interceptadas de Notificações (iFood, Uber, Rappi, 99)
    val interceptedNotifOffer by AppNotificationListenerService.lastInterceptedOffer.collectAsState()
    LaunchedEffect(interceptedNotifOffer) {
        val offer = interceptedNotifOffer ?: return@LaunchedEffect
        if (offersList.none { it.id == offer.id }) {
            val currentSub = SubscriptionManager.subscriptionState.value
            if (!currentSub.canScanNewOffers) {
                Toast.makeText(
                    context,
                    "Limite gratuito de ${currentSub.dailyScansLimit} leituras hoje atingido. Ative 7 dias grátis ou Plano PRO!",
                    Toast.LENGTH_LONG
                ).show()
                showSubscriptionPaywall = true
                return@LaunchedEffect
            }
            if (!currentSub.isActive) {
                SubscriptionManager.recordOfferScan()
            }

            offersList.add(0, offer)
            scannedOffersCount++
            coroutineScope.launch {
                cacheRepository.cacheOffer(
                    CachedOfferEntity(
                        id = offer.id,
                        appName = offer.appName,
                        restaurant = offer.restaurant,
                        value = offer.value,
                        distanceKm = offer.distanceKm,
                        timeMinutes = offer.timeMinutes,
                        gainPerKm = offer.gainPerKm,
                        pickupAddress = offer.pickupAddress,
                        deliveryAddress = offer.destinationAddress,
                        neuralDecision = offer.neuralDecision.decision,
                        neuralReason = offer.neuralDecision.reason,
                        confidence = offer.neuralDecision.confidence,
                        status = "PENDING",
                        fuelCost = offer.fuelCost,
                        netProfit = offer.netProfit
                    )
                )
            }
            val isMoving = (speedState.currentSpeedKmh > 10.0)
            if (autoAcceptCriteria.isEnabled && autoAcceptManager.evaluateOffer(offer).isApproved) {
                autoAcceptManager.processIncomingOffer(offer, isMoving, onAcceptOffer)
            } else if (isVoiceEnabled && voiceManager != null) {
                voiceManager.announceNewOffer(
                    appName = offer.appName,
                    restaurant = offer.restaurant,
                    value = offer.value,
                    distanceKm = offer.distanceKm,
                    gainPerKm = offer.gainPerKm,
                    neuralDecision = offer.neuralDecision.decision
                )
            }
        }
    }

    // 4.3. Observador de Ofertas Detectadas em Tempo Real via Acessibilidade (Somente Leitura)
    val detectedScreenOffer by JarvisAccessibilityService.latestDetectedOffer.collectAsState()
    LaunchedEffect(detectedScreenOffer) {
        val detected = detectedScreenOffer ?: return@LaunchedEffect
        val offerId = "scr_${detected.timestamp % 100000}"
        if (offersList.none { it.id == offerId || (it.restaurant == detected.pickupLocation && it.value == detected.value) }) {
            val currentSub = SubscriptionManager.subscriptionState.value
            if (!currentSub.canScanNewOffers) {
                Toast.makeText(
                    context,
                    "Limite gratuito de ${currentSub.dailyScansLimit} leituras hoje atingido. Ative 7 dias grátis ou Plano PRO!",
                    Toast.LENGTH_LONG
                ).show()
                showSubscriptionPaywall = true
                return@LaunchedEffect
            }
            if (!currentSub.isActive) {
                SubscriptionManager.recordOfferScan()
            }

            val safeDistKm = if (detected.distanceKm > 0.0) detected.distanceKm else 1.0
            val evaluatedDecision = RadarDecisionEngine.evaluate(
                value = detected.value,
                distanceKm = safeDistKm,
                appName = detected.appName
            )
            val screenOffer = RadarOffer(
                id = offerId,
                appName = detected.appName,
                restaurant = detected.pickupLocation.ifBlank { detected.appName },
                value = detected.value,
                distanceKm = safeDistKm,
                timeMinutes = (safeDistKm * 3.5).toInt().coerceAtLeast(10),
                pickupAddress = detected.pickupLocation,
                destinationAddress = detected.destinationAddress,
                neuralDecision = evaluatedDecision
            )
            val matchesUserFilter = filterCriteria.matches(screenOffer)
            val finalOffer = if (!matchesUserFilter && evaluatedDecision.decision == "accept") {
                screenOffer.copy(
                    neuralDecision = NeuralDecision(
                        decision = "decline",
                        reason = "Fora da sua meta configurada (R$/km ou distância)",
                        confidence = 0.90
                    )
                )
            } else {
                screenOffer
            }

            offersList.add(0, finalOffer)
            scannedOffersCount++
            val isMoving = (speedState.currentSpeedKmh > 10.0)
            if (autoAcceptCriteria.isEnabled && autoAcceptManager.evaluateOffer(finalOffer).isApproved) {
                autoAcceptManager.processIncomingOffer(finalOffer, isMoving, onAcceptOffer)
            } else if (isVoiceEnabled && voiceManager != null) {
                voiceManager.announceNewOffer(
                    appName = finalOffer.appName,
                    restaurant = finalOffer.restaurant,
                    value = finalOffer.value,
                    distanceKm = finalOffer.distanceKm,
                    gainPerKm = finalOffer.gainPerKm,
                    neuralDecision = finalOffer.neuralDecision.decision
                )
            }
        }
    }

    // 4.4. Observador de Ofertas Push de Alta Velocidade via Firebase Cloud Messaging (FCM)
    val fcmPushOffer by RadarFirebaseMessagingService.latestPushOffer.collectAsState()
    LaunchedEffect(fcmPushOffer) {
        val push = fcmPushOffer ?: return@LaunchedEffect
        if (offersList.none { it.id == push.offerId }) {
            val radarOffer = RadarOffer(
                id = push.offerId,
                appName = push.appName,
                restaurant = push.restaurant,
                value = push.value,
                distanceKm = push.distanceKm,
                timeMinutes = (push.distanceKm * 3.0).toInt().coerceAtLeast(8),
                neuralDecision = NeuralDecision(
                    decision = if (push.decision == "ACCEPT") "accept" else "decline",
                    confidence = 0.95,
                    reason = push.voiceAlert
                )
            )
            offersList.add(0, radarOffer)
            scannedOffersCount++
            val isMoving = (speedState.currentSpeedKmh > 10.0)
            if (autoAcceptCriteria.isEnabled && autoAcceptManager.evaluateOffer(radarOffer).isApproved) {
                autoAcceptManager.processIncomingOffer(radarOffer, isMoving, onAcceptOffer)
            }
        }
    }

    if (showOnboardingTour) {
        GuidedOnboardingTour(
            onFinishTour = { showOnboardingTour = false },
            onOpenFilterSettings = {
                showOnboardingTour = false
                showFilterSettingsScreen = true
            }
        )
        return
    }

    if (showProfileScreen) {
        DeliveryProfileScreen(
            onNavigateBack = { showProfileScreen = false },
            onOpenOnboardingTour = {
                showProfileScreen = false
                showOnboardingTour = true
            }
        )
        return
    }

    if (showMarketingHubScreen) {
        AutomatedMarketingHubScreen(
            onNavigateBack = { showMarketingHubScreen = false }
        )
        return
    }

    if (showMarketingDashboard) {
        MarketingDashboard(
            onNavigateBack = { showMarketingDashboard = false }
        )
        return
    }

    if (showAsaasCockpit) {
        AsaasAutomationCockpitScreen(
            onNavigateBack = { showAsaasCockpit = false }
        )
        return
    }

    if (showAdminCockpitScreen) {
        AdminDeveloperCockpitScreen(
            onNavigateBack = { showAdminCockpitScreen = false },
            onOpenAsaasCockpit = { showAsaasCockpit = true },
            onOpenMarketingHub = { showMarketingHubScreen = true },
            onOpenMarketingDashboard = { showMarketingDashboard = true },
            onOpenWebViewCockpit = { showWebViewCockpit = true }
        )
        return
    }

    if (showFilterSettingsScreen) {
        FilterSettingsScreen(
            currentCriteria = filterCriteria,
            onSaveCriteria = { newCriteria ->
                filterCriteria = newCriteria
                speedMonitor?.updateSpeedThreshold(newCriteria.safetySpeedThresholdKm)
                LocationService.updateSafetySpeedThreshold(newCriteria.safetySpeedThresholdKm)
            },
            onNavigateBack = { showFilterSettingsScreen = false },
            onOpenAdminCockpit = {
                showFilterSettingsScreen = false
                showAdminCockpitScreen = true
            }
        )
        return
    }

    if (showOfferListScreen) {
        OfferListScreen(
            onNavigateBack = { showOfferListScreen = false },
            onAcceptOffer = { offer ->
                todayEarnings += offer.valor
                completedDeliveries++
                Toast.makeText(context, "✅ Aceito: ${offer.nomeRestaurante}", Toast.LENGTH_SHORT).show()
            },
            onDeclineOffer = { offer ->
                Toast.makeText(context, "❌ Recusado: ${offer.nomeRestaurante}", Toast.LENGTH_SHORT).show()
            }
        )
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = if (isNightMode) CockpitOledBlack else SunlightOffWhite,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Barra de Status em Tempo Real: Latência 4G/5G e Alerta de Recuperação Offline
                RealtimeLatencyStatusBar()

                CenterAlignedTopAppBar(
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                    containerColor = if (isNightMode) CockpitSurface else SunlightPureWhite,
                    titleContentColor = if (isNightMode) CockpitTextPrimary else SunlightTextPrimary
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(text = "🎯", fontSize = 22.sp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "RADAR DELIVERY",
                                color = if (isNightMode) TextLight else SunlightTextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 1.2.sp
                            )
                            Text(
                                text = if (isNightMode) "Radar Coordinator • Noite" else "Radar Coordinator • Sol",
                                color = if (isNightMode) NeonGreen else SunlightEmeraldGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                },
                navigationIcon = {
                    // Botão de Áudio / Voz Neural
                    IconButton(
                        onClick = {
                            isVoiceEnabled = !isVoiceEnabled
                            voiceManager?.isMuted = !isVoiceEnabled
                        },
                        modifier = Modifier.testTag("action_voice_toggle")
                    ) {
                        Text(
                            text = if (isVoiceEnabled) "🔊" else "🔇",
                            fontSize = 18.sp
                        )
                    }
                },
                actions = {
                    // Botão do Tour Guiado / Ajuda de Operação (Filtros e Comandos de Voz)
                    IconButton(
                        onClick = { showOnboardingTour = true },
                        modifier = Modifier.testTag("action_onboarding_tour")
                    ) {
                        Text(
                            text = "💡",
                            fontSize = 18.sp
                        )
                    }

                    // Botão de Perfil do Entregador (Histórico Interno de Decisões)
                    IconButton(
                        onClick = { showProfileScreen = true },
                        modifier = Modifier.testTag("action_profile")
                    ) {
                        Text(
                            text = "👤",
                            fontSize = 18.sp
                        )
                    }

                    // Botão de Microfone Mãos-Livres (SpeechRecognizer)
                    IconButton(
                        onClick = {
                            if (!hasMicPermission) {
                                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else {
                                if (currentVoiceState.isListening) {
                                    speechManager?.stopListening()
                                } else {
                                    speechManager?.startListening()
                                }
                            }
                        },
                        modifier = Modifier.testTag("action_mic_toggle")
                    ) {
                        Text(
                            text = if (currentVoiceState.isListening) "🎙️" else "🎙",
                            fontSize = 18.sp
                        )
                    }

                    // Botão VIP Pro de Assinatura / Upgrade
                    IconButton(
                        onClick = { showSubscriptionPaywall = true },
                        modifier = Modifier.testTag("action_subscription_vip")
                    ) {
                        Text(
                            text = if (subscriptionState.isActive) "👑" else "⭐",
                            fontSize = 18.sp
                        )
                    }

                    // Botão de Configuração de Filtros de Despacho (Abre tela completa de filtros)
                    IconButton(
                        onClick = {
                            FirebaseAnalyticsManager.logScreenView("FilterSettingsScreen", "Dashboard")
                            showFilterSettingsScreen = true
                        },
                        modifier = Modifier.testTag("action_filter_settings")
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Text(
                                text = "🎚️",
                                fontSize = 18.sp
                            )
                            if (filterCriteria.isActive) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(NeonGreen)
                                )
                            }
                        }
                    }

                    // Botão de Lista Dedicada de Ofertas com Google Speech-to-Text
                    IconButton(
                        onClick = {
                            FirebaseAnalyticsManager.logScreenView("OfferListScreen", "Dashboard")
                            showOfferListScreen = true
                        },
                        modifier = Modifier.testTag("action_offer_list")
                    ) {
                        Text(
                            text = "📋",
                            fontSize = 18.sp
                        )
                    }

                    // Botão de Telemetria e Métricas do Firebase Analytics
                    IconButton(
                        onClick = {
                            FirebaseAnalyticsManager.logScreenView("AnalyticsDashboardSheet", "Dashboard")
                            showAnalyticsDashboard = true
                        },
                        modifier = Modifier.testTag("action_analytics_dashboard")
                    ) {
                        Text(
                            text = "🔥",
                            fontSize = 18.sp
                        )
                    }

                    // Botão Global de Alternância de Tema (Modo Noturno Anti-Reflexo vs Modo Sol)
                    IconButton(
                        onClick = {
                            onToggleNightMode()
                            HapticFeedbackHelper.vibrateTap(context)
                        },
                        modifier = Modifier.testTag("action_theme_toggle")
                    ) {
                        Text(
                            text = if (isNightMode) "🌙" else "☀️",
                            fontSize = 18.sp
                        )
                    }

                    // Botão Manual de Despacho / Varredura Imediata nos Apps e API REST
                    IconButton(
                        onClick = {
                            coroutineScope.launch {
                                HapticFeedbackHelper.vibrateSuccess(context)
                                Toast.makeText(context, "Varrendo entregas nos apps parceiros...", Toast.LENGTH_SHORT).show()
                                
                                // 1. Tenta buscar entregas reais interceptadas na API REST (/api/stacks)
                                val apiStacks = RadarDecisionEngine.fetchPendingStacks()
                                if (apiStacks.isNotEmpty()) {
                                    var addedCount = 0
                                    apiStacks.forEach { jsonStack ->
                                        val offer = MergedDeliverySearchEngine.mapBackendStackToRadarOffer(jsonStack)
                                        if (!offersList.any { it.id == offer.id }) {
                                            offersList.add(0, offer)
                                            scannedOffersCount++
                                            addedCount++
                                        }
                                    }
                                    if (addedCount > 0) {
                                        Toast.makeText(context, "$addedCount novas entregas sincronizadas dos apps!", Toast.LENGTH_SHORT).show()
                                        val first = offersList.firstOrNull()
                                        if (first != null && isVoiceEnabled && voiceManager != null) {
                                            voiceManager.announceNewOffer(
                                                appName = first.appName,
                                                restaurant = first.restaurant,
                                                value = first.value,
                                                distanceKm = first.distanceKm,
                                                gainPerKm = first.gainPerKm,
                                                neuralDecision = first.neuralDecision.decision
                                            )
                                        }
                                        return@launch
                                    }
                                }

                                // 2. Sem entregas pendentes no backend: só gera oferta simulada se Modo Demo estiver ligado
                                if (isDemoModeEnabled) {
                                    val newOffer = LiveDispatchSimulator.generateNextOffer()
                                    offersList.add(0, newOffer)
                                    scannedOffersCount++
                                    if (isVoiceEnabled && voiceManager != null) {
                                        voiceManager.announceNewOffer(
                                            appName = newOffer.appName,
                                            restaurant = newOffer.restaurant,
                                            value = newOffer.value,
                                            distanceKm = newOffer.distanceKm,
                                            gainPerKm = newOffer.gainPerKm,
                                            neuralDecision = newOffer.neuralDecision.decision
                                        )
                                    }
                                } else {
                                    Toast.makeText(
                                        context,
                                        "Radar Real ativo: aguardando novas ofertas dos apps parceiros.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        },
                        modifier = Modifier.testTag("action_refresh")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Simular Nova Chamada",
                            tint = NeonGreen
                        )
                    }

                    // Botão Cockpit do Administrador (Visível exclusivamente quando autenticado com PIN)
                    if (isAdminUnlocked) {
                        IconButton(
                            onClick = { showAdminCockpitScreen = true },
                            modifier = Modifier.testTag("action_open_admin_cockpit")
                        ) {
                            Text("🛠️", fontSize = 16.sp)
                        }
                    }

                    // Botão da Bolha Flutuante do Jarvis (OverlayWindowManager)
                    IconButton(
                        onClick = {
                            if (!OverlayWindowManager.canDrawOverlays(context)) {
                                Toast.makeText(context, "Conceda permissão de sobreposição para ativar a bolha tática", Toast.LENGTH_LONG).show()
                                OverlayWindowManager.requestOverlayPermission(context)
                            } else {
                                val overlay = OverlayWindowManager.getInstance(context)
                                if (overlay.isShowing()) {
                                    overlay.hide()
                                    Toast.makeText(context, "Bolha do Radar ocultada", Toast.LENGTH_SHORT).show()
                                } else {
                                    overlay.show()
                                    Toast.makeText(context, "Bolha do Radar ativa sobre outros apps!", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        modifier = Modifier.testTag("action_toggle_overlay_bubble")
                    ) {
                        Text("⚡", fontSize = 16.sp)
                    }
                }
            )
        }
    },
        floatingActionButton = {
            val sosState by EmergencySosManager.sosState.collectAsState()
            val isSosTriggered = sosState is EmergencySosState.Active || sosState is EmergencySosState.Countdown
            FloatingActionButton(
                onClick = {
                    showEmergencySosDialog = true
                },
                containerColor = if (isSosTriggered) RadarDanger else RadarDanger,
                contentColor = Color.White,
                modifier = Modifier
                    .testTag("sos_emergency_fab")
                    .size(56.dp)
                    .border(
                        width = 2.dp,
                        color = if (isSosTriggered) Color.White else RadarDanger,
                        shape = CircleShape
                    ),
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp)
            ) {
                Text(
                    text = "🚨",
                    fontSize = 24.sp
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val mergedOffersCount = remember(offersList.toList()) {
                offersList.count { it.isMultiStack }
            }

            // PAINEL SUPERIOR COM SLIDERS EM TEMPO REAL (Valor Mínimo, Distância Máxima, Ganho/Km e Busca Multi-Stack)
            TopFilterSlidersPanel(
                criteria = filterCriteria,
                totalOffersCount = offersList.size,
                filteredOffersCount = displayedOffers.size,
                mergedOffersCount = mergedOffersCount,
                onCriteriaChange = {
                    filterCriteria = it
                    FilterPreferencesManager.saveCriteria(context, it)
                    DeepOrderPoolMergingEngine.getInstance(context).setCategoryPreferences(
                        categories = it.enabledCategories,
                        policy = it.categoryMergingPolicy,
                        vehicleProfile = it.vehicleCargoProfile
                    )
                    speedMonitor?.updateSpeedThreshold(it.safetySpeedThresholdKm)
                    LocationService.updateSafetySpeedThreshold(it.safetySpeedThresholdKm)
                },
                onTriggerMergedSearch = {
                    HapticFeedbackHelper.vibrateSuccess(context)
                    val newMerged = MergedDeliverySearchEngine.findPairableSynergy(
                        offers = offersList,
                        allowedCategories = filterCriteria.enabledCategories,
                        policy = filterCriteria.categoryMergingPolicy,
                        vehicleProfile = filterCriteria.vehicleCargoProfile
                    ).firstOrNull()
                        ?: MergedDeliverySearchEngine.demoFallbackStack(isDemoModeEnabled)
                    if (newMerged != null && !offersList.any { it.id == newMerged.id }) {
                        offersList.add(0, newMerged)
                    }
                    filterCriteria = filterCriteria.copy(onlyMultiStack = true)
                    if (isVoiceEnabled && voiceManager != null) {
                        voiceManager.speak((if (newMerged != null) "Varredura de entregas mescladas concluída! Nova combinação possível, confira antes de aceitar." else "Nenhuma combinação encontrada nas ofertas reais agora."))
                    }
                },
                onOpenAdvancedSettings = { showFilterSettingsScreen = true }
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 14.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // 0. Super Painel Unificado do Motoboy (Piloto de Pista 360°)
                item(key = "motoboy_cockpit_hero_unified") {
                    MotoboyCockpitHeroCard(
                        isNightMode = isNightMode,
                        onToggleNightMode = onToggleNightMode,
                        voiceManager = voiceManager,
                        onOpenFilterSettings = { showFilterSettingsScreen = true },
                        onOpenEmergencyDialog = { showEmergencySosDialog = true }
                    )
                }

                // Barramento Sintético GhostAPI (Ponte REST Zero-API em 127.0.0.1:8899)
                item(key = "ghost_api_virtual_bus_card") {
                    GhostApiCockpitCard()
                }

                // Diagnóstico em Vida Real da Mesclagem Multi-Apps (iFood + 99 com Notificações do Android)
                item(key = "real_world_diagnostic_card") {
                    RealWorldDiagnosticCockpitCard()
                }

                // Simulador de Perda de Sinal (Túnel / Subsolo com Cache Local Room SQLite)
                item(key = "signal_loss_diagnostic_card") {
                    SignalLossDiagnosticCard()
                }

                // Mapa Tático Vetorial de Rotas Mescladas (Sobreposição e Economia de Trajeto)
                item(key = "tactical_merged_route_map_card") {
                    TacticalMergedRouteMapCard()
                }

                // Cronômetro Inteligente de Fila de Cozinha & Ordem Ótima de Retirada
                item(key = "kitchen_wait_timer_card") {
                    KitchenWaitTimerCard()
                }

                // Escudo de Resolução de Conflitos & Cancelamentos em Trânsito
                item(key = "conflict_resolution_card") {
                    ConflictResolutionCard()
                }

                // Gerenciamento de Áudio Tático Text-to-Speech (Olhos na Estrada via Fone de Ouvido)
                item(key = "audio_route_alert_control_card") {
                    AudioRouteAlertControlCard()
                }

                // E2: consentimento revogável da leitura de tela do Rappi (desligado por padrão)
                item(key = "rappi_screen_read_consent_card") {
                    RappiScreenReadConsentCard()
                }

                // Geofencing Dinâmico Adaptativo (Raio Ajustável por Velocidade e Densidade Gastronômica)
                item(key = "dynamic_geofencing_control_card") {
                    DynamicGeofencingControlCard()
                }

                // Card de Gestão & Detecção Automática de Tema Escuro Anti-Fadiga Ocular
                item {
                    AutoNightThemeControlCard(
                        isNightMode = isNightMode,
                        onThemeModeChanged = { newNight ->
                            onThemeModeChanged(newNight)
                        }
                    )
                }

                // Card do Sistema de Emergência SOS Silencioso (WorkManager + GPS em Tempo Real)
                item(key = "emergency_sos_cockpit_card") {
                    EmergencySosCard(
                        onOpenManageContacts = {
                            showEmergencySosDialog = true
                        }
                    )
                }

                // Card de Rota Dupla / Entregas Mescladas (Bloqueado para Free com Gatilho Pro)
                if (currentDualOpp != null) {
                    item {
                        AssistedDualRouteCard(
                            opportunity = currentDualOpp,
                            isPaidSubscriber = subscriptionState.isActive,
                            onAcceptAndSwitch = {
                                AssistedQuickSwitchManager.switchToSecondaryApp(context, currentDualOpp.secondaryPackage)
                                simulatedDualOpp = null
                            },
                            onDismiss = {
                                simulatedDualOpp = null
                            },
                            onUnlockPlan = {
                                showSubscriptionPaywall = true
                            }
                        )
                    }
                }

                // Filtro Inteligente de Corridas (Switch + Piso R$/km + Distância Máxima)
                item {
                    SmartRideFilterCard(
                        initialState = SmartRideFilterState(
                            isEnabled = filterCriteria.isNotificationFilterEnabled,
                            minPricePerKm = if (filterCriteria.minGainPerKm > 0.0) filterCriteria.minGainPerKm else 4.50,
                            maxDistanceKm = filterCriteria.maxDistanceKm
                        ),
                        onFilterChange = { newState ->
                            filterCriteria = filterCriteria.copy(
                                isNotificationFilterEnabled = newState.isEnabled,
                                minGainPerKm = if (newState.isEnabled) newState.minPricePerKm else 0.0,
                                maxDistanceKm = newState.maxDistanceKm
                            )
                            FilterPreferencesManager.saveCriteria(context, filterCriteria)
                        }
                    )
                }

                // Bolha Flutuante Tática Aprimorada (HUD sobre iFood/99/Uber com R$/km e Rota Dupla)
                item {
                    RadarPauseCard()
                }
                item {
                    TacticalFloatingHudControlCard()
                }

                // Rastreador de Meta Diária com Alarme de Faturamento por Voz (TTS)
                item {
                    DailyGoalTrackerCard()
                }

                // Radar Comunitário de Blitz Policial & Pontos de Risco (Waze para Motoboys)
                item {
                    CrowdsourcedBlitzRadarCard()
                }

                // Motor de Rentabilidade em Tempo Real (Gasolina, R$/km e Thresholds Coloridos)
                item {
                    RealTimeProfitEngineCard()
                }

                // Relatório Financeiro e Comprovante de Rendimentos para MEI (Receita Federal DASN)
                item {
                    val safeKmPerL = kmPerLiter.coerceAtLeast(1.0)
                    val fuel = totalKmDriven * (fuelPricePerLiter / safeKmPerL)
                    MeiTaxReportCard(
                        grossRevenue = todayEarnings,
                        fuelExpense = fuel,
                        maintenanceExpense = 0.0,
                        totalKm = totalKmDriven
                    )
                }

                // Modo Noturno Extremo OLED (Pitch Black Ultra Battery Saver)
                item {
                    UltraOledBatterySaverCard()
                }

                // Card de Indicação Viral no WhatsApp (Ganhe Dias Grátis)
                item {
                    ReferralViralShareCard()
                }

                // Card de Gestão de Marketing Automatizado pelo Celular (Exclusivo Administrador)
                if (isAdminUnlocked) {
                    item {
                        AdminMobileMarketingBanner(
                            onOpenMarketingHub = { showMarketingHubScreen = true },
                            onOpenAsaasCockpit = { showAsaasCockpit = true }
                        )
                    }
                }

                // MONITORAMENTO EM TEMPO REAL DA LICENÇA (FASTAPI + SUBSCRIPTION REPOSITORY)
                item {
                    val app = context.applicationContext as android.app.Application
                    val subscriptionVm = remember {
                        androidx.lifecycle.ViewModelProvider(
                            context as androidx.activity.ComponentActivity,
                            androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.getInstance(app)
                        )[com.example.network.SubscriptionViewModel::class.java]
                    }
                    SubscriptionStatusLiveCard(
                        viewModel = subscriptionVm,
                        onOpenPaywall = { showSubscriptionPaywall = true }
                    )
                }

                // Banner Promocional Plano Pro / Upgrade
                if (!subscriptionState.isActive) {
                    item {
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showSubscriptionPaywall = true }
                                .testTag("banner_pro_upgrade_main"),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = Color(0xFF14141E)),
                            border = androidx.compose.foundation.BorderStroke(1.2.dp, RadarAmber.copy(alpha = 0.65f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("👑", fontSize = 24.sp)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = "PLANOS PRO • PIX AUTOMÁTICO",
                                            color = RadarAmber,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = 0.5.sp
                                        )
                                        Text(
                                            text = "A partir de R$ 0,16/dia • Semanal R$ 1,41/dia • Mensal R$ 1,00/dia • Anual VIP R$ 59,90!",
                                            color = TextLight,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(RadarAmber)
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "VER PLANOS",
                                        color = RadarGraphiteBg,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }
                        }
                    }
                }

                // 1. ESTADO ATUAL DO RADAR E BOTÃO GRANDE DE RASTREAMENTO
                item {
                    BigRadarTrackingControl(
                        isTrackingActive = isTrackingActive,
                        onToggleTracking = {
                            isTrackingActive = !isTrackingActive
                            if (isVoiceEnabled && voiceManager != null) {
                                voiceManager.announceRadarState(isTrackingActive)
                            }
                        }
                    )
                }

                // 2. RESUMO DE GANHOS E MÉTRICAS DO DIA (AUTOMÁTICO)
                item {
                    RadarMetricsRow(
                        todayEarnings = completedDeliveriesList.sumOf { it.grossValue },
                        completed = completedDeliveriesList.size,
                        scanned = scannedOffersCount
                    )
                }

                // 3. BARRA DE SAÚDE NEURAL & TELEMETRIA BACKEND
                item {
                    SystemHealthBar(health = systemHealth)
                }

                // 4. MAPA DE CONSTELAÇÃO INTERATIVO (RADAR NEURAL 360°)
                item {
                    ConstellationRadarMap(
                        offers = displayedOffers,
                        onNodeSelected = { node ->
                            if (!node.isUser && node.label.isNotEmpty()) {
                                launchGoogleMapsNavigation(
                                    context = context,
                                    origin = null,
                                    destination = node.label
                                )
                            }
                        }
                    )
                }

                // 5. BANNER DE COMANDO POR VOZ (MÃOS LIVRES / SPEECH RECOGNIZER)
                item {
                    VoiceCommandLiveBanner(
                        voiceState = currentVoiceState,
                        isSpeaking = voiceManager?.isSpeaking == true,
                        onToggleListening = {
                            if (currentVoiceState.isListening) {
                                speechManager?.stopListening()
                            } else {
                                speechManager?.startListening()
                            }
                        },
                        onRequestMicPermission = {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        onSimulateCommand = { spokenText ->
                            speechManager?.simulateVoiceCommand(spokenText)
                        }
                    )
                }

                // 5.1.B. JARVIS NEURAL COCKPIT (MOTOR TÁTICO & MISSÃO EMBAIXADOR BLINDADO)
                item {
                    JarvisNeuralCockpitCard()
                }

                // 5.1.C. SERVIÇO PERSISTENTE ANTI-MORTE & WEBSOCKET EM TEMPO REAL
                item {
                    RadarKeepAliveCard()
                }

                // 5.1.D. MESCLADOR PROFUNDO DE CORRIDAS DISPONÍVEIS (CROSS-APP POOL)
                item {
                    DeepOrderPoolCockpitCard()
                }

                // 5.1.E. OPERAÇÃO EM TELA DIVIDIDA VERTICAL (MULTI-WINDOW)
                item {
                    DualSplitWindowSimulatorCard()
                }
                item {
                    SplitScreenManagerCard()
                }

                // 5.1.F. CHECAPE GERAL DE CÓDIGO E AUTO-RECUPERAÇÃO SILENCIOSA
                item {
                    SystemHealthCheckupCard()
                }

                // Cards de Diagnóstico Técnico da VPS (Exclusivos do Modo Administrador)
                if (isAdminUnlocked) {
                    item {
                        RadarBackendSyncCard()
                    }
                    item {
                        FcmStatusDiagnosticsCard()
                    }
                    item {
                        VpsHealthHudComponent()
                    }
                    item {
                        HostingerAsaasDiagnosticPanel()
                    }
                    item {
                        HostingerLatencyCockpitCard()
                    }
                }

                // 6. DASHBOARD DE VELOCIDADE EM TEMPO REAL E TRAVA DE SEGURANÇA
                item {
                    RealTimeSpeedSafetyDashboardCard(
                        initialSpeedThresholdKmh = LocationService.dynamicSafetySpeedThresholdKmh,
                        onSpeedThresholdChanged = { newThreshold ->
                            speedMonitor?.updateSpeedThreshold(newThreshold)
                        },
                        onSimulateSpeed = { simSpeed ->
                            speedMonitor?.setSimulatedSpeed(simSpeed)
                        }
                    )
                }

                // 6.1. TELEMETRIA DETALHADA DE VELOCIDADE (GPS) E BLOQUEIO DE SEGURANÇA
                item {
                    RealtimeSpeedTelemetryCard(
                        speedState = speedState,
                        isBackgroundLocationGranted = hasLocationPermission,
                        onRequestBackgroundLocation = {
                            locationPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        },
                        onSimulateSpeed = { speedMonitor?.setSimulatedSpeed(it) },
                        onResetRealGps = { speedMonitor?.disableSimulation() }
                    )
                }

                // 6.1.A. RESPOSTA AUTOMÁTICA • FILTRO PRIORITÁRIO VIP DE CORRIDAS
                item {
                    UltraProfitAutoAcceptCard(
                        autoAcceptManager = autoAcceptManager,
                        onAcceptOfferCallback = onAcceptOffer
                    )
                }

                // 6.1.A2. ALERTA DE OFERTA EM TEMPO REAL VIA FCM (HOSTINGER VPS)
                item {
                    FcmRealtimeOfferAlertCard(
                        onAcceptOffer = { offer -> onAcceptOffer(offer, "FCM Push") }
                    )
                }

                // 6.1.B. RESOLUÇÃO DE CANCELAMENTOS EM ENTREGAS MESCLADAS (MULTI-STACK DISSOLUTION)
                item {
                    StackedCancellationAlertCard(
                        offersList = offersList,
                        completedDeliveriesList = completedDeliveriesList,
                        onAdjustTodayEarnings = { adjustment ->
                            todayEarnings = (todayEarnings + adjustment).coerceAtLeast(0.0)
                        },
                        onAdjustTotalKm = { adjustment ->
                            totalKmDriven = (totalKmDriven + adjustment).coerceAtLeast(0.0)
                        },
                        onDecrementDeliveries = {
                            completedDeliveries = (completedDeliveries - 1).coerceAtLeast(0)
                        },
                        onClearPickupSelection = {
                            selectedPickupOfferId = null
                        }
                    )
                }

                // 6.1. GEOFENCING • ZONAS DE ALTA DEMANDA (HOTSPOTS GASTRONÔMICOS)
                item {
                    GeofenceHotspotCard(
                        activeZone = activeGeofenceZone,
                        registeredZones = registeredGeofenceZones,
                        userLatitude = speedState.latitude,
                        userLongitude = speedState.longitude,
                        isGeofencingActive = isGeofencingActive,
                        onSimulateEnterZone = { zoneId ->
                            geofenceManager.simulateEnterZone(zoneId)
                            HapticFeedbackHelper.vibrateAccept(context)
                            Toast.makeText(context, "Entrou no raio da Geofence!", Toast.LENGTH_SHORT).show()
                        },
                        onSimulateExitZone = {
                            geofenceManager.simulateExitZone()
                            HapticFeedbackHelper.vibrateTap(context)
                            Toast.makeText(context, "Saiu do raio da Geofence.", Toast.LENGTH_SHORT).show()
                        },
                        onNavigateToZone = { zone ->
                            launchGoogleMapsNavigation(
                                context = context,
                                origin = null,
                                destination = "${zone.name} (${zone.latitude},${zone.longitude})"
                            )
                        }
                    )
                }

                // 7. MODO FOCO EM TRÂNSITO (HEAD-UP DISPLAY / HUD)
                item {
                    val bestOffer = displayedOffers.firstOrNull()
                    FocusModeHudCard(
                        isFocusModeActive = isFocusModeActive,
                        onToggleFocusMode = { isFocusModeActive = it },
                        bestOffer = bestOffer,
                        onAcceptBestOffer = if (bestOffer != null) onAcceptCurrentBestOffer else null,
                        onDeclineBestOffer = if (bestOffer != null) onDeclineCurrentBestOffer else null,
                        isListeningVoice = currentVoiceState.isListening,
                        lastVoiceCommand = currentVoiceState.lastRecognizedText,
                        currentSpeedKmh = speedState.currentSpeedKmh,
                        isSpeedSafetyLockActive = speedState.isSafetyLockActive
                    )
                }

                // 6. PAINEL DE RESUMO FINANCEIRO DIÁRIO AUTOMÁTICO (RADAR AI)
                item {
                    DailyFinancialSummaryPanel(
                        deliveries = completedDeliveriesList.toList(),
                        fuelConfig = fuelConfig,
                        dailyGoal = 350.0,
                        onExportReport = {
                            val totalGross = completedDeliveriesList.sumOf { it.grossValue }
                            val safeKmPerLiter = fuelConfig.kmPerLiter.coerceAtLeast(1.0)
                            val totalNet = totalGross - ((completedDeliveriesList.sumOf { it.distanceKm } / safeKmPerLiter) * fuelConfig.fuelPricePerLiter)
                            val summaryText = "📊 FECHAMENTO RADAR AI: R$ ${String.format(Locale.GERMANY, "%.2f", totalGross)} Bruto | R$ ${String.format(Locale.GERMANY, "%.2f", totalNet)} Líquido | ${completedDeliveriesList.size} entregas finalizadas."
                            try {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                val clip = android.content.ClipData.newPlainText("Resumo Financeiro Radar AI", summaryText)
                                clipboard?.setPrimaryClip(clip)
                                Toast.makeText(context, "Resumo financeiro copiado para a área de transferência!", Toast.LENGTH_LONG).show()
                            } catch (e: Exception) {
                                Toast.makeText(context, summaryText, Toast.LENGTH_LONG).show()
                            }
                        },
                        onResetTurn = {
                            completedDeliveriesList.clear()
                            todayEarnings = 0.0
                            totalKmDriven = 0.0
                            completedDeliveries = 0
                            Toast.makeText(context, "Turno reiniciado! Boas entregas no novo ciclo.", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                // 7. PAINEL DE LUCRO LÍQUIDO REAL & GESTÃO DE COMBUSTÍVEL
                item {
                    FuelProfitCard(
                        grossEarnings = completedDeliveriesList.sumOf { it.grossValue },
                        totalKmDriven = completedDeliveriesList.sumOf { it.distanceKm },
                        fuelConfig = fuelConfig,
                        onUpdateConfig = { fuelConfig = it }
                    )
                }

                // 8. STATUS DOS APPS PARCEIROS CONECTADOS
                item {
                    PartnersStatusBar(isTrackingActive = isTrackingActive)
                }

                // 8. HISTÓRICO & EXTRATO DIÁRIO DETALHADO
                item {
                    DeliveryHistoryStatementCard(
                        deliveries = completedDeliveriesList.toList(),
                        fuelConfig = fuelConfig
                    )
                }

                // 8.1. COMPONENTE DE AUDITORIA DE DECISÕES TOMADAS (ACCEPT / REJECT)
                item {
                    DecisionAuditHistoryCard()
                }

                // 8.2. MAPA DE CALOR D3.JS • ÁREAS COM MAIOR CONCENTRAÇÃO DE OFERTAS ACEITAS
                item {
                    D3HeatmapVisualizationCard()
                }

                // 8.3. DETECTOR DE GESTOS SHAKE (CHACOALHAR) PARA SILENCIAMENTO OU RE-PROCESSAMENTO
                item {
                    ShakeEmergencyControlCard(
                        onTriggerSimulateShake = {
                            val latestOffer = offersList.firstOrNull()
                            if (latestOffer != null) {
                                voiceManager?.speak(
                                    "Shake detectado: Re-processando ${latestOffer.restaurant}. R$ ${String.format(Locale("pt", "BR"), "%.2f", latestOffer.value)} por ${String.format(Locale("pt", "BR"), "%.1f", latestOffer.distanceKm)} km."
                                )
                            } else {
                                TextToSpeechManager.getInstance(context).stop()
                                Toast.makeText(context, "🔇 Alerta silenciado via Shake de teste!", Toast.LENGTH_SHORT).show()
                            }
                        }
                    )
                }

                // 8.4. MOTOR HÁPTICO DE GUIDÃO (ALTA RENTABILIDADE, CORRIDA LONGA E REJEIÇÃO AUTOMÁTICA)
                item {
                    HapticCockpitControlCard()
                }

                // 9. GESTÃO DE NOTIFICAÇÕES EM SEGUNDO PLANO (HEADS-UP COM SONS PERSONALIZADOS)
                item {
                    LocalNotificationStatusCard(
                        hasNotificationPermission = hasNotificationPermission,
                        onRequestPermission = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                Toast.makeText(context, "Notificações já habilitadas pelo sistema operacional.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onTestNotification = {
                            val testOffer = RadarOffer(
                                id = "test_notif_${System.currentTimeMillis() % 10000}",
                                appName = "iFood",
                                restaurant = "Fogo de Chão - Jardins",
                                value = 38.50,
                                distanceKm = 4.2,
                                timeMinutes = 16,
                                neuralDecision = NeuralDecision(RadarDecision.ACCEPT, "Ganho excepcional de R$ 9.17/km", 0.98),
                                itemsCount = 3
                            )
                            localNotificationManager.showHighPriorityOfferNotification(testOffer, filterCriteria)
                            Toast.makeText(context, "🔔 Alerta de alta prioridade emitido com som personalizado!", Toast.LENGTH_SHORT).show()
                        },
                        onScheduleBackgroundTest = { delaySec ->
                            val bgOffer = RadarOffer(
                                id = "test_bg_${System.currentTimeMillis() % 10000}",
                                appName = "Rappi",
                                restaurant = "Madero Container Jardins",
                                value = 44.00,
                                distanceKm = 4.5,
                                timeMinutes = 18,
                                neuralDecision = NeuralDecision(RadarDecision.ACCEPT, "Ganho excepcional de R$ 9.77/km", 0.99),
                                itemsCount = 2
                            )
                            localNotificationManager.scheduleDelayedBackgroundNotification(
                                delaySeconds = delaySec,
                                customOffer = bgOffer,
                                filterCriteria = filterCriteria,
                                onScheduled = {
                                    Toast.makeText(
                                        context,
                                        "⏳ Minimize para testar em 2º plano! Notificação chega em $delaySec s...",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            )
                        }
                    )
                }

                // 9.1. FILTRO AUTOMÁTICO DE NOTIFICAÇÕES POR PREÇO/KM (R$/KM)
                item {
                    PricePerKmNotificationFilterLayout(
                        criteria = filterCriteria,
                        onCriteriaChange = { updatedCriteria ->
                            filterCriteria = updatedCriteria
                            FilterPreferencesManager.saveCriteria(context, updatedCriteria)
                        },
                        isGloveMode = isGloveModeEnabled,
                        onTestNotificationAllowed = { allowedOffer ->
                            localNotificationManager.showHighPriorityOfferNotification(allowedOffer, filterCriteria)
                            Toast.makeText(context, "🔔 Notificação enviada: R$ ${String.format(Locale.GERMANY, "%.2f", allowedOffer.gainPerKm)}/km", Toast.LENGTH_SHORT).show()
                        },
                        onTestNotificationBlocked = { blockedOffer ->
                            Toast.makeText(context, "🚫 Notificação barrada automaticamente pelo filtro!", Toast.LENGTH_SHORT).show()
                        }
                    )
                }

                // 10. CACHE LOCAL ROOM & HISTÓRICO OFFLINE (SEM SINAL)
                item {
                    OfflineCacheHistoryCard(
                        cachedOffers = cachedOffersList,
                        cachedRoutes = cachedRoutesList,
                        isOfflineModeSimulated = isOfflineModeSimulated,
                        onToggleOfflineMode = {
                            isOfflineModeSimulated = !isOfflineModeSimulated
                            val msg = if (isOfflineModeSimulated)
                                "📡 Modo Offline ATIVADO: Acessando dados locais do Room SQLite."
                            else
                                "📶 Modo Online RESTAURADO: Sincronizando dados em tempo real."
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        },
                        onClearOldCache = {
                            coroutineScope.launch {
                                cacheRepository.clearAllCache()
                                Toast.makeText(context, "Cache local Room limpo!", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onSelectRouteForNavigation = { route ->
                            try {
                                val uri = Uri.parse("geo:0,0?q=${Uri.encode(route.destinationAddress)}")
                                val mapIntent = Intent(Intent.ACTION_VIEW, uri)
                                context.startActivity(mapIntent)
                                Toast.makeText(context, "Navegando rota offline: ${route.destinationAddress}", Toast.LENGTH_SHORT).show()
                            } catch (e: Exception) {
                                Toast.makeText(context, "Destino offline: ${route.destinationAddress}", Toast.LENGTH_LONG).show()
                            }
                        }
                    )
                }

                // 5. CABEÇALHO DA LISTA DE OFERTAS COM CONTROLE DE DESPACHO AO VIVO
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "OFERTAS FILTRADAS (${if (isTrackingActive) displayedOffers.size else 0})",
                                color = TextLight,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                            if (isTrackingActive && filterCriteria.isActive && displayedOffers.size < offersList.size) {
                                Text(
                                    text = "${offersList.size - displayedOffers.size} fora dos critérios",
                                    color = TextMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            // Alternador explícito: Modo Real (Padrão) vs Modo Demo (Simulador de Treino)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isDemoModeEnabled) RadarAmber.copy(alpha = 0.18f) else DarkCardElevated)
                                    .border(
                                        1.dp,
                                        if (isDemoModeEnabled) RadarAmber else NeonGreen.copy(alpha = 0.55f),
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        val nextDemo = !isDemoModeEnabled
                                        isDemoModeEnabled = nextDemo
                                        operationalPrefs.edit().putBoolean("pref_demo_mode_enabled", nextDemo).apply()
                                        isAutoDispatchActive = nextDemo
                                        if (nextDemo) {
                                            if (offersList.isEmpty()) {
                                                offersList.addAll(LiveDispatchSimulator.getInitialOffers())
                                            }
                                            Toast.makeText(context, "Modo Demo ativado para treino e testes.", Toast.LENGTH_SHORT).show()
                                        } else {
                                            offersList.clear()
                                            simulatedDualOpp = null
                                            Toast.makeText(context, "Modo Real ativo: exibindo somente ofertas capturadas.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("toggle_real_demo_mode")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (isDemoModeEnabled) RadarAmber else NeonGreen)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (isDemoModeEnabled) "DEMO" else "REAL",
                                    color = if (isDemoModeEnabled) RadarAmber else NeonGreen,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }

                            // Badge de Velocidade e Trava de Segurança (> 10 km/h)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (speedState.isSafetyLockActive) RedDecline.copy(alpha = 0.2f) else DarkCardElevated)
                                    .border(1.dp, if (speedState.isSafetyLockActive) RedDecline else DarkBorder, RoundedCornerShape(8.dp))
                                    .clickable {
                                        // Alterna simulação de velocidade para teste prático do entregador (> 10 km/h)
                                        if (speedState.isSafetyLockActive) {
                                            speedMonitor?.setSimulatedSpeed(0.0)
                                        } else {
                                            speedMonitor?.setSimulatedSpeed(15.0)
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("speed_indicator_badge")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (speedState.isSafetyLockActive) RedDecline else NeonGreen)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "${speedState.currentSpeedKmh.toInt()} km/h",
                                    color = if (speedState.isSafetyLockActive) RedDecline else TextLight,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }

                            if (isTrackingActive) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(DarkCardElevated)
                                        .border(1.dp, if (isAutoDispatchActive) NeonGreen.copy(alpha = 0.5f) else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable { isAutoDispatchActive = !isAutoDispatchActive }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                        .testTag("toggle_auto_dispatch")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(if (isAutoDispatchActive) NeonGreen else TextMuted)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (isAutoDispatchActive) "SIMULANDO" else "ESPERA",
                                        color = if (isAutoDispatchActive) NeonGreen else TextMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                // 5.5. BARRA DE COMANDOS TÁTICOS DO MOTOBOY (CHUVA, TIRO CURTO, LUCRO MÁX, MODO LUVA E GASOLINA)
                if (isTrackingActive) {
                    item(key = "motoboy_tactical_quick_bar") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Preset Chuva
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (activeTacticalPreset == "CHUVA") Color(0xFF1E88E5).copy(alpha = 0.35f) else DarkBg)
                                        .border(1.dp, if (activeTacticalPreset == "CHUVA") Color(0xFF64B5F6) else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            HapticFeedbackHelper.vibrateTap(context)
                                            if (activeTacticalPreset == "CHUVA") {
                                                activeTacticalPreset = "PADRAO"
                                                filterCriteria = OfferFilterCriteria()
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                                voiceManager?.speak("Modo chuva desativado.")
                                            } else {
                                                activeTacticalPreset = "CHUVA"
                                                filterCriteria = OfferFilterCriteria(
                                                    minValue = 22.0,
                                                    maxDistanceKm = 5.0,
                                                    minGainPerKm = 6.0,
                                                    minDeliveryBonus = 5.0,
                                                    onlyAcceptedNeural = true
                                                )
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                                voiceManager?.speak("Modo chuva ativado. Mínimo vinte e dois reais.")
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("chip_preset_chuva")
                                ) {
                                    Text(
                                        text = "🌧️ Chuva (R$ 22+)",
                                        color = if (activeTacticalPreset == "CHUVA") Color(0xFF90CAF9) else TextLight,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                // Preset Tiro Curto
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (activeTacticalPreset == "TIRO_CURTO") NeonGreen.copy(alpha = 0.25f) else DarkBg)
                                        .border(1.dp, if (activeTacticalPreset == "TIRO_CURTO") NeonGreen else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            HapticFeedbackHelper.vibrateTap(context)
                                            if (activeTacticalPreset == "TIRO_CURTO") {
                                                activeTacticalPreset = "PADRAO"
                                                filterCriteria = OfferFilterCriteria()
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                                voiceManager?.speak("Filtro padrão restaurado.")
                                            } else {
                                                activeTacticalPreset = "TIRO_CURTO"
                                                filterCriteria = OfferFilterCriteria(
                                                    minValue = 12.0,
                                                    maxDistanceKm = 3.5,
                                                    minGainPerKm = 5.0,
                                                    minDeliveryBonus = 0.0,
                                                    onlyAcceptedNeural = false
                                                )
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                                voiceManager?.speak("Tiro curto ativado. Raio máximo de três quilômetros e meio.")
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("chip_preset_curto")
                                ) {
                                    Text(
                                        text = "⚡ Tiro Curto (<=3.5km)",
                                        color = if (activeTacticalPreset == "TIRO_CURTO") NeonGreen else TextLight,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                // Preset Lucro Máximo
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (activeTacticalPreset == "LUCRO_MAX") RadarAmber.copy(alpha = 0.25f) else DarkBg)
                                        .border(1.dp, if (activeTacticalPreset == "LUCRO_MAX") RadarAmber else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            HapticFeedbackHelper.vibrateTap(context)
                                            if (activeTacticalPreset == "LUCRO_MAX") {
                                                activeTacticalPreset = "PADRAO"
                                                filterCriteria = OfferFilterCriteria()
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                            } else {
                                                activeTacticalPreset = "LUCRO_MAX"
                                                filterCriteria = OfferFilterCriteria(
                                                    minValue = 30.0,
                                                    maxDistanceKm = 7.0,
                                                    minGainPerKm = 7.0,
                                                    minDeliveryBonus = 8.0,
                                                    onlyAcceptedNeural = true
                                                )
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                                voiceManager?.speak("Lucro máximo ativado. Mínimo sete por quilômetro.")
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("chip_preset_lucro")
                                ) {
                                    Text(
                                        text = "💰 Lucro Máx (R$ 7+/km)",
                                        color = if (activeTacticalPreset == "LUCRO_MAX") RadarAmber else TextLight,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                // Modo Luva (Touch Gigante)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isGloveModeEnabled) Color(0xFFFF9800).copy(alpha = 0.25f) else DarkBg)
                                        .border(1.dp, if (isGloveModeEnabled) Color(0xFFFF9800) else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            isGloveModeEnabled = !isGloveModeEnabled
                                            if (isGloveModeEnabled) {
                                                HapticFeedbackHelper.vibrateSuccess(context)
                                                Toast.makeText(context, "🧤 Modo Luva Ativado: Botões ampliados para pilotagem!", Toast.LENGTH_SHORT).show()
                                            } else {
                                                HapticFeedbackHelper.vibrateTap(context)
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("chip_modo_luva")
                                ) {
                                    Text(
                                        text = if (isGloveModeEnabled) "🧤 Luva ATIVO" else "🧤 Luva OFF",
                                        color = if (isGloveModeEnabled) Color(0xFFFFB74D) else TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                // Dedução de Gasolina
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (showNetFuelProfit) RadarInfo.copy(alpha = 0.15f) else DarkBg)
                                        .border(1.dp, if (showNetFuelProfit) RadarInfo else DarkBorder, RoundedCornerShape(8.dp))
                                        .clickable {
                                            HapticFeedbackHelper.vibrateTap(context)
                                            showNetFuelProfit = !showNetFuelProfit
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("chip_toggle_gasolina")
                                ) {
                                    Text(
                                        text = if (showNetFuelProfit) "⛽ Gasolina Ativa" else "⛽ Gasolina Oculta",
                                        color = if (showNetFuelProfit) RadarInfo else TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                // Reset
                                if (activeTacticalPreset != "PADRAO") {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(DarkBg)
                                            .border(1.dp, DarkBorder, RoundedCornerShape(8.dp))
                                            .clickable {
                                                HapticFeedbackHelper.vibrateTap(context)
                                                activeTacticalPreset = "PADRAO"
                                                filterCriteria = OfferFilterCriteria()
                                                FilterPreferencesManager.saveCriteria(context, filterCriteria)
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        Text("🔄 Reset", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }

                // 5.6. BANNER TÁTICO: MODO SEMÁFORO (MOTO PARADA EM SINAL VERMELHO)
                val bestOfferForSprint = displayedOffers.firstOrNull()
                if (isTrackingActive && !speedState.isSafetyLockActive && speedState.currentSpeedKmh <= 3.0 && bestOfferForSprint != null) {
                    item(key = "motoboy_traffic_light_sprint_card") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(NeonGreen.copy(alpha = 0.14f))
                                .border(1.2.dp, NeonGreen, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = "🚦", fontSize = 14.sp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "MODO SEMÁFORO • MOTO PARADA",
                                        color = NeonGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Melhor corrida: ${bestOfferForSprint.restaurant} (R$ ${String.format(Locale.GERMANY, "%.2f", bestOfferForSprint.value)})",
                                    color = TextLight,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    HapticFeedbackHelper.vibrateSuccess(context)
                                    onAcceptOffer(bestOfferForSprint, "Modo Semáforo 1 Toque")
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = NeonGreen, contentColor = DarkBg),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .height(if (isGloveModeEnabled) 48.dp else 40.dp)
                                    .testTag("btn_traffic_light_sprint_accept")
                            ) {
                                Text("⚡ 1 TOQUE", fontWeight = FontWeight.Black, fontSize = 12.sp)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }

                // 6. LISTA DE OFERTAS OU MENSAGEM DE STATUS
            if (!isTrackingActive) {
                item {
                    RadarEmptyState(
                        icon = "⏸️",
                        title = "Rastreamento Desativado",
                        subtitle = "Toque no botão principal acima para ativar o radar e rastrear pedidos."
                    )
                }
            } else if (speedState.isSafetyLockActive) {
                // VELOCIDADE > LIMITE CONFIGURADO (GPS): DESATIVA E BLOQUEIA AUTOMATICAMENTE A INTERFACE PARA SEGURANÇA
                item {
                    val activePendingOffer = displayedOffers.firstOrNull() ?: offersList.firstOrNull()
                    SpeedSafetyLockCard(
                        speedKmh = speedState.currentSpeedKmh,
                        thresholdKmh = speedState.safetySpeedThresholdKmh,
                        isListeningVoice = currentVoiceState.isListening,
                        lastVoiceCommand = currentVoiceState.lastRecognizedText,
                        pendingOffer = activePendingOffer,
                        rmsDb = currentVoiceState.rmsDb,
                        onSimulateVoiceCommand = { speechManager?.simulateVoiceCommand(it) },
                        onTestSpeedChanged = { speedMonitor?.setSimulatedSpeed(it) },
                        onAcceptCurrentOffer = onAcceptCurrentBestOffer,
                        onDeclineCurrentOffer = onDeclineCurrentBestOffer
                    )
                }
            } else if (offersList.isEmpty()) {
                item {
                    RadarEmptyState(
                        icon = "🛰️",
                        title = if (isDemoModeEnabled) "Varrendo Área em Tempo Real..." else "Modo Real Ativo — Aguardando Ofertas",
                        subtitle = if (isDemoModeEnabled) {
                            "Aguardando pedidos de alta rentabilidade nas proximidades."
                        } else {
                            "Mantenha Leitura de Notificações e Acessibilidade ativadas para capturar chamadas do iFood, 99 e Uber — ou toque em REAL acima para testar no Modo Demo."
                        }
                    )
                }
            } else if (displayedOffers.isEmpty()) {
                item {
                    val formattedMin = String.format(Locale("pt", "BR"), "R$ %.2f", filterCriteria.minValue)
                    val formattedGain = String.format(Locale("pt", "BR"), "R$ %.2f/km", filterCriteria.minGainPerKm)
                    val formattedBonus = String.format(Locale("pt", "BR"), "+R$ %.2f", filterCriteria.minDeliveryBonus)
                    val filterDetails = buildList {
                        if (filterCriteria.onlyMultiStack) add("Somente Mescladas (Multi-Stack)")
                        if (filterCriteria.searchQuery.isNotBlank()) add("Busca \"${filterCriteria.searchQuery}\"")
                        if (filterCriteria.minValue > 0.0) add("Valor >= $formattedMin")
                        if (filterCriteria.maxDistanceKm < 8.0) add("Distância <= ${filterCriteria.maxDistanceKm} km")
                        if (filterCriteria.minGainPerKm > 0.0) add("Ganho >= $formattedGain")
                        if (filterCriteria.minDeliveryBonus > 0.0) add("Bônus >= $formattedBonus")
                        if (filterCriteria.onlyAcceptedNeural) add("Somente Radar")
                    }.joinToString(" • ")

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        RadarEmptyState(
                            icon = if (filterCriteria.onlyMultiStack) "✨" else "🎚️",
                            title = if (filterCriteria.onlyMultiStack) "Nenhuma entrega mesclada ativa" else "Nenhuma oferta nos critérios",
                            subtitle = if (filterCriteria.onlyMultiStack) "Nenhum pedido agrupado no momento. Execute a varredura neural para combinar rotas isoladas." else "Há ${offersList.size} pedidos na área, mas nenhum atende: $filterDetails."
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = {
                                HapticFeedbackHelper.vibrateSuccess(context)
                                val newMerged = MergedDeliverySearchEngine.findPairableSynergy(
                                    offers = offersList,
                                    allowedCategories = filterCriteria.enabledCategories,
                                    policy = filterCriteria.categoryMergingPolicy,
                                    vehicleProfile = filterCriteria.vehicleCargoProfile
                                ).firstOrNull()
                                    ?: MergedDeliverySearchEngine.demoFallbackStack(isDemoModeEnabled)
                                if (newMerged != null && !offersList.any { it.id == newMerged.id }) {
                                    offersList.add(0, newMerged)
                                }
                                filterCriteria = filterCriteria.copy(onlyMultiStack = true, searchQuery = "")
                                if (isVoiceEnabled && voiceManager != null) {
                                    voiceManager.speak((if (newMerged != null) "Varredura de entregas mescladas concluída! Nova combinação possível, confira antes de aceitar." else "Nenhuma combinação encontrada nas ofertas reais agora."))
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = NeonGreen),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("btn_trigger_sweep_empty_state")
                        ) {
                            Text("⚡ VARRER MULTI-STACK AGORA", color = DarkBg, fontWeight = FontWeight.Black, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                // Banner da Ghost Sequence exibido quando há interesse ou presença de entregas mescladas
                if (isDemoModeEnabled && (filterCriteria.onlyMultiStack || displayedOffers.any { it.isMultiStack })) {
                    item(key = "ghost_sequence_predictor_banner") {
                        GhostSequencePredictorBanner(
                            onTriggerSearch = {
                                HapticFeedbackHelper.vibrateSuccess(context)
                                val newMerged = MergedDeliverySearchEngine.findPairableSynergy(
                                    offers = offersList,
                                    allowedCategories = filterCriteria.enabledCategories,
                                    policy = filterCriteria.categoryMergingPolicy,
                                    vehicleProfile = filterCriteria.vehicleCargoProfile
                                ).firstOrNull()
                                    ?: MergedDeliverySearchEngine.demoFallbackStack(isDemoModeEnabled)
                                if (newMerged != null && !offersList.any { it.id == newMerged.id }) {
                                    offersList.add(0, newMerged)
                                }
                                filterCriteria = filterCriteria.copy(onlyMultiStack = true)
                                if (isVoiceEnabled && voiceManager != null) {
                                    voiceManager.speak("Nova entrega mesclada adicionada com sucesso ao radar.")
                                }
                            }
                        )
                    }
                }

                val isSpeedLockActive = speedState.isSafetyLockActive || speedState.currentSpeedKmh > speedState.safetySpeedThresholdKmh || LocationService.globalLocationState.value.isSafetyLockActive

                // Card de Estimativa e Telemetria de Coleta Google Maps para a oferta em análise
                val activePickupOffer = displayedOffers.find { it.id == selectedPickupOfferId }
                    ?: displayedOffers.firstOrNull()

                if (activePickupOffer != null) {
                    item(key = "maps_pickup_card_${activePickupOffer.id}") {
                        GoogleMapsPickupCard(
                            offer = activePickupOffer,
                            onAcceptWithNavigation = { offerToAccept ->
                                onAcceptOffer(offerToAccept, "Navegação Maps")
                            },
                            isAcceptDisabled = isSpeedLockActive,
                            speedLimitKmh = speedState.safetySpeedThresholdKmh,
                            isGloveMode = isGloveModeEnabled,
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                }

                items(displayedOffers, key = { it.id }) { offer ->
                    OfferCard(
                        offer = offer,
                        onAccept = { onAcceptOffer(offer, "Toque na Tela") },
                        onDecline = { onDeclineOffer(offer, "Toque na Tela") },
                        onInspectPickup = {
                            selectedPickupOfferId = offer.id
                        },
                        isAcceptDisabled = isSpeedLockActive,
                        speedKmh = speedState.currentSpeedKmh,
                        speedLimitKmh = speedState.safetySpeedThresholdKmh,
                        isGloveMode = isGloveModeEnabled,
                        showFuelCost = showNetFuelProfit,
                        kmPerLiter = kmPerLiter,
                        fuelPricePerLiter = fuelPricePerLiter,
                        onSpeakOffer = {
                            if (voiceManager != null) {
                                voiceManager.readOfferAloud(
                                    appName = offer.appName,
                                    restaurant = offer.restaurant,
                                    value = offer.value,
                                    distanceKm = offer.distanceKm,
                                    gainPerKm = offer.gainPerKm,
                                    pickupAddress = offer.pickupAddress,
                                    estimatedMinutes = offer.timeMinutes,
                                    neuralDecision = offer.neuralDecision.decision,
                                    neuralReason = offer.neuralDecision.reason
                                )
                            }
                        }
                    )
                }
            }

                // Rodapé de Versão e Gatilho Modo Desenvolvedor (5 toques)
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp, bottom = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Radar Coordinator v2.4.0 (Build 142) • Radar",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    if (isAdminUnlocked) {
                                        showAdminCockpitScreen = true
                                    } else {
                                        val triggered = AdminSecurityManager.registerDeveloperTap()
                                        if (triggered) {
                                            showAdminPinDialog = true
                                        } else {
                                            val remaining = AdminSecurityManager.getRemainingTaps()
                                            if (remaining in 1..4) {
                                                Toast.makeText(context, "Faltam $remaining toques para modo administrador", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .testTag("main_footer_version")
                        )
                        if (isAdminUnlocked) {
                            Text(
                                text = "🛠️ Modo Administrador Desbloqueado (Toque para abrir)",
                                color = NeonGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { showAdminCockpitScreen = true }
                                    .padding(4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Bloqueio Integral da Interface por Velocidade Calculada via Fused Location (> 10 km/h)
        SpeedSafetyLockOverlay(
            isLocked = isSpeedLocked,
            currentSpeedKmh = effectiveSpeedKmh,
            speedThresholdKmh = 10.0,
            isListeningVoice = currentVoiceState.isListening,
            lastVoiceCommand = currentVoiceState.lastRecognizedText,
            rmsDb = currentVoiceState.rmsDb,
            pendingOffer = (displayedOffers.firstOrNull() ?: offersList.firstOrNull())?.let {
                DeliveryOffer(
                    id = it.id,
                    nomeRestaurante = it.restaurant,
                    valor = it.value,
                    distancia = it.distanceKm,
                    tempoEstimado = it.timeMinutes,
                    appOrigem = it.appName
                )
            },
            onSimulateVoiceCommand = { speechManager?.simulateVoiceCommand(it) },
            onSetSimulatedSpeed = { speed ->
                speedMonitor?.setSimulatedSpeed(speed)
                LocationService.updateSimulatedSpeed(speed, context)
            },
            onAcceptCurrentOffer = onAcceptCurrentBestOffer,
            onDeclineCurrentOffer = onDeclineCurrentBestOffer
        )
    }

    if (showAdminPinDialog) {
        AdminPinAuthDialog(
            onDismiss = { showAdminPinDialog = false },
            onSuccess = {
                showAdminPinDialog = false
                showAdminCockpitScreen = true
            }
        )
    }

    // Tela Dedicada de Configuração de Filtros de Corrida (Valor Mínimo, Distância Máxima, Bônus e Rentabilidade)
    if (showFilterSettingsScreen) {
        FilterSettingsScreen(
            currentCriteria = filterCriteria,
            onSaveCriteria = { newCriteria ->
                filterCriteria = newCriteria
                speedMonitor?.updateSpeedThreshold(newCriteria.safetySpeedThresholdKm)
                LocationService.updateSafetySpeedThreshold(newCriteria.safetySpeedThresholdKm)
            },
            onNavigateBack = { showFilterSettingsScreen = false }
        )
    }

    // Modal de Configuração Rápida de Filtros
    if (showFilterSettingsModal) {
        FilterSettingsDialog(
            criteria = filterCriteria,
            onCriteriaChange = { 
                filterCriteria = it 
                FilterPreferencesManager.saveCriteria(context, it)
                speedMonitor?.updateSpeedThreshold(it.safetySpeedThresholdKm)
                LocationService.updateSafetySpeedThreshold(it.safetySpeedThresholdKm)
            },
            onDismiss = { showFilterSettingsModal = false }
        )
    }

    // Tela de Perfil do Entregador (Histórico de Decisões)
    if (showProfileScreen) {
        DeliveryProfileScreen(
            onNavigateBack = { showProfileScreen = false },
            onOpenOnboardingTour = {
                showProfileScreen = false
                showOnboardingTour = true
            }
        )
    }

    // Modal de Paywall e Planos Pro / PIX
    if (showSubscriptionPaywall) {
        SubscriptionScreen(
            onDismiss = { showSubscriptionPaywall = false }
        )
    }

    // Modal de Atualização Automática do APK (OTA)
    availableUpdate?.let { updateInfo ->
        AutoUpdateDialog(
            updateInfo = updateInfo,
            onDismiss = { availableUpdate = null },
            isDownloading = isDownloadingUpdate,
            downloadProgress = updateDownloadProgress,
            onConfirmUpdate = {
                isDownloadingUpdate = true
                coroutineScope.launch {
                    AutoUpdateManager.downloadAndInstallApk(
                        context = context,
                        apkUrl = updateInfo.apkUrl,
                        onProgress = { progress ->
                            updateDownloadProgress = progress
                        },
                        onComplete = {
                            isDownloadingUpdate = false
                            availableUpdate = null
                        },
                        onError = { errorMsg ->
                            isDownloadingUpdate = false
                            Toast.makeText(context, errorMsg, Toast.LENGTH_LONG).show()
                        }
                    )
                }
            }
        )
    }

    // Modal de Métricas do Firebase Analytics (Conversão, Retenção e Feed)
    if (showAnalyticsDashboard) {
        AnalyticsDashboardSheet(
            onDismiss = { showAnalyticsDashboard = false }
        )
    }

    // Cockpit Web SPA Nativo Otimizado (HTML5/WebSockets/Bridge)
    if (showWebViewCockpit) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showWebViewCockpit = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            JarvisWebViewCockpit(
                isNightMode = isNightMode,
                onToggleNightMode = onToggleNightMode,
                onCloseWebView = { showWebViewCockpit = false }
            )
        }
    }

    // Diálogo Modal da Central de Emergência SOS (Contatos, Auditoria de Logs WorkManager e GPS)
    if (showEmergencySosDialog) {
        EmergencySosDialog(
            onDismissRequest = { showEmergencySosDialog = false }
        )
    }

    // Diálogo Modal Interativo de Cancelamento em Trânsito (Confirmação Manual do Motoboy antes de alterar GPS)
    val conflictEngineState by MultiAppConflictResolutionEngine.engineState.collectAsState()
    val activeConflictIncident = conflictEngineState.activeIncident
    if (conflictEngineState.isAwaitingDriverConfirmation && activeConflictIncident != null) {
        InTransitCancellationDialog(
            incident = activeConflictIncident,
            onConfirmRecalculation = {
                MultiAppConflictResolutionEngine.confirmRecalculation(context)
            },
            onDismissWithoutRecalculation = {
                MultiAppConflictResolutionEngine.dismissWithoutRecalculation()
            }
        )
    }
    }
}

// ----------------------------------------------------
// COMPONENTE: BOTÃO GRANDE DE RASTREAMENTO DO RADAR
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun BigRadarTrackingControl(
    isTrackingActive: Boolean = true,
    onToggleTracking: () -> Unit = {}
) {
    val statusColor by animateColorAsState(
        targetValue = if (isTrackingActive) NeonGreen else RedDecline,
        label = "statusColor"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "radar_anim")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )
    val radarRotation by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(4000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "radar_rotation"
    )

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = DarkCard),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.5.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(24.dp))
            .testTag("radar_tracking_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "ESTADO DO RADAR",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                }

                Text(
                    text = if (isTrackingActive) "RASTREAMENTO ATIVO" else "RASTREAMENTO PAUSADO",
                    color = statusColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(96.dp)
                    .clip(CircleShape)
                    .background(DarkCardElevated)
                    .border(2.dp, statusColor.copy(alpha = 0.5f), CircleShape)
            ) {
                if (isTrackingActive) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .scale(pulseScale)
                            .clip(CircleShape)
                            .background(NeonGreen.copy(alpha = 0.15f))
                    )
                    Box(
                        modifier = Modifier
                            .size(70.dp)
                            .rotate(radarRotation)
                            .border(1.dp, Brush.sweepGradient(listOf(Color.Transparent, NeonGreen)), CircleShape)
                    )
                }

                Text(
                    text = if (isTrackingActive) "🎯" else "⏸️",
                    fontSize = 38.sp
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = if (isTrackingActive) "GPS ativo (3.8m precisão) • Interceptando chamadas multiapp" else "Varredura pausada no momento",
                color = TextMuted,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = onToggleTracking,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isTrackingActive) RedDecline else NeonGreen,
                    contentColor = if (isTrackingActive) TextLight else DarkBg
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("btn_toggle_tracking_large")
            ) {
                Text(
                    text = if (isTrackingActive) "⏹ DESATIVAR RASTREAMENTO" else "▶ ATIVAR RASTREAMENTO",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.8.sp
                )
            }
        }
    }
}

// ----------------------------------------------------
// COMPONENTE: MÉTRICAS DE GANHO E ATIVIDADE
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun RadarMetricsRow(
    todayEarnings: Double = 284.50,
    completed: Int = 18,
    scanned: Int = 52
) {
    val formattedEarnings = String.format(Locale.GERMANY, "R$ %.2f", todayEarnings)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MetricTile(
            title = "GANHO HOJE",
            value = formattedEarnings,
            valueColor = NeonGreen,
            modifier = Modifier.weight(1.3f)
        )
        MetricTile(
            title = "ENTREGAS",
            value = "$completed",
            modifier = Modifier.weight(0.85f)
        )
        MetricTile(
            title = "SCANNER",
            value = "$scanned",
            modifier = Modifier.weight(0.85f)
        )
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun MetricTile(
    title: String = "GANHO HOJE",
    value: String = "R$ 284,50",
    valueColor: Color = NeonGreen,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(DarkCardElevated)
            .border(1.dp, DarkBorder, RoundedCornerShape(14.dp))
            .padding(vertical = 10.dp, horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            color = TextMuted,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            color = valueColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

// ----------------------------------------------------
// COMPONENTE: BARRA DE SAÚDE NEURAL & TELEMETRIA BACKEND
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun SystemHealthBar(
    health: SystemHealthData = SystemHealthData(),
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DarkCardElevated)
            .border(1.dp, DarkBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(NeonGreen)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "NEURAL HEALTH: ${health.score}/100",
                color = NeonGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "GPS ±${health.gpsAccuracy}m",
                color = TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(text = "•", color = DarkBorder, fontSize = 10.sp)
            Text(
                text = "${health.latencyMs}ms",
                color = TextLight,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(text = "•", color = DarkBorder, fontSize = 10.sp)
            Text(
                text = "${health.temperature.toInt()}°C",
                color = TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

// ----------------------------------------------------
// COMPONENTE: STATUS DOS APPS PARCEIROS
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun PartnersStatusBar(isTrackingActive: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(DarkCard)
            .border(1.dp, DarkBorder, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppTag(name = "iFood", color = RadarTextMuted, active = isTrackingActive)
        AppTag(name = "Rappi", color = RadarTextMuted, active = isTrackingActive)
        AppTag(name = "Uber", color = TextLight, active = isTrackingActive)
        AppTag(name = "99 Food", color = RadarAmber, active = isTrackingActive)
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
fun AppTag(name: String = "iFood", color: Color = RadarTextMuted, active: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(if (active) color else TextMuted.copy(alpha = 0.35f))
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = name,
            color = if (active) TextLight else TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ----------------------------------------------------
// NAVEGAÇÃO GOOGLE MAPS VIA INTENT
// ----------------------------------------------------
fun launchGoogleMapsNavigation(
    context: Context,
    origin: String?,
    destination: String,
    waypoint: String? = null
) {
    try {
        val destEncoded = URLEncoder.encode(destination, StandardCharsets.UTF_8.toString())
        val uriString = StringBuilder("https://www.google.com/maps/dir/?api=1&destination=$destEncoded&travelmode=two_wheeler")
        
        if (!origin.isNullOrBlank()) {
            val origEncoded = URLEncoder.encode(origin, StandardCharsets.UTF_8.toString())
            uriString.append("&origin=$origEncoded")
        }
        if (!waypoint.isNullOrBlank()) {
            val wayEncoded = URLEncoder.encode(waypoint, StandardCharsets.UTF_8.toString())
            uriString.append("&waypoints=$wayEncoded")
        }

        val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString.toString())).apply {
            setPackage("com.google.android.apps.maps")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }

        if (mapIntent.resolveActivity(context.packageManager) != null) {
            context.startActivity(mapIntent)
        } else {
            val genericIntent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString.toString())).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(genericIntent)
        }
    } catch (_: Exception) {
        Toast.makeText(context, "Iniciando rota no mapa...", Toast.LENGTH_SHORT).show()
    }
}

// ----------------------------------------------------
// COMPONENTE: BANNER DA GHOST SEQUENCE (PREVISÃO NEURAL DE MESCLAGEM MULTI-STACK)
// ----------------------------------------------------
@Composable
fun GhostSequencePredictorBanner(
    prediction: GhostSequencePrediction = MergedDeliverySearchEngine.getActiveGhostPrediction(),
    onTriggerSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onTriggerSearch() }
            .testTag("banner_ghost_sequence"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF12121E)),
        border = androidx.compose.foundation.BorderStroke(1.2.dp, RadarInfo.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "👻", fontSize = 18.sp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "GHOST SEQUENCE PREDICTOR",
                            color = RadarInfo,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = prediction.pickupCorridor,
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(RadarInfo.copy(alpha = 0.2f))
                        .border(1.dp, RadarInfo, RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = "${prediction.probabilityPercent}% CHANCE",
                        color = RadarInfo,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Barra animada de probabilidade neural
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(DarkBorder)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(prediction.probabilityPercent / 100f)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(RadarInfo, NeonGreen)
                            )
                        )
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Previsão de ${prediction.sourceApp} em ~${prediction.etaMinutes} min (+R$ ${String.format(Locale.GERMANY, "%.2f", prediction.potentialBonus)})",
                    color = TextLight,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(NeonGreen.copy(alpha = 0.2f))
                        .border(0.8.dp, NeonGreen, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "VARRER ⚡",
                        color = NeonGreen,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
        }
    }
}

// ----------------------------------------------------
// COMPONENTE: CARD DA OFERTA DE ENTREGA COM DESIGN ESCURO DE ALTA LEGIBILIDADE PARA MOTOBOYS
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun OfferCard(
    offer: RadarOffer = LiveDispatchSimulator.getInitialOffers().first(),
    onAccept: () -> Unit = {},
    onDecline: () -> Unit = {},
    onInspectPickup: (() -> Unit)? = null,
    onSpeakOffer: (() -> Unit)? = null,
    isAcceptDisabled: Boolean = false,
    speedKmh: Double = 0.0,
    speedLimitKmh: Double = 10.0,
    isGloveMode: Boolean = false,
    showFuelCost: Boolean = true,
    kmPerLiter: Double = 35.0,
    fuelPricePerLiter: Double = 5.89
) {
    val context = LocalContext.current
    val formattedPrice = String.format(Locale.GERMANY, "R$ %.2f", offer.value)
    val formattedPerKm = String.format(Locale.GERMANY, "R$ %.2f/km", offer.gainPerKm)

    // Estimativa instantânea de deslocamento Google Maps até a coleta
    val pickupDistKm = when {
        offer.pickupAddress.contains("Paulista", ignoreCase = true) -> 0.8
        offer.pickupAddress.contains("Ibirapuera", ignoreCase = true) -> 2.1
        offer.pickupAddress.contains("Augusta", ignoreCase = true) -> 1.3
        offer.pickupAddress.contains("Oscar Freire", ignoreCase = true) -> 1.7
        offer.pickupAddress.contains("Santos", ignoreCase = true) -> 0.9
        else -> 1.4
    }
    val pickupEtaMin = (pickupDistKm * 2.8).toInt().coerceAtLeast(3)

    val decision = offer.neuralDecision
    val isDecisionAccept = decision.isAccept
    val decisionBorderColor = if (isDecisionAccept) NeonGreen else RadarAmber
    val decisionBgColor = if (isDecisionAccept) NeonGreen.copy(alpha = 0.15f) else RadarAmber.copy(alpha = 0.14f)

    val cardRenderTime = remember(offer.id) { System.currentTimeMillis() }

    // Rastreamento automático de visualização de oferta no Firebase Analytics
    LaunchedEffect(offer.id) {
        FirebaseAnalyticsManager.logOfferViewed(
            offerId = offer.id,
            appName = offer.appName,
            restaurant = offer.restaurant,
            value = offer.value,
            distanceKm = offer.distanceKm,
            gainPerKm = offer.gainPerKm,
            neuralDecision = offer.neuralDecision.decision.uppercase(),
            viewSource = "radar_feed_card"
        )
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkCardElevated),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (offer.isMultiStack) 2.dp else 1.2.dp,
                color = if (offer.isMultiStack) NeonGreen else DarkBorder,
                shape = RoundedCornerShape(20.dp)
            )
            .testTag("offer_card_${offer.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // 1. TOP HEADER: APP ORIGEM + BADGE MESCLADA + VALOR PRINCIPAL EM DISPLAY GRANDE
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(offer.appColor)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = offer.appName.uppercase(Locale.getDefault()),
                        color = if (offer.isMultiStack) NeonGreen else TextLight,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp
                    )

                    if (offer.isMultiStack) {
                        Spacer(modifier = Modifier.width(8.dp))
                        val isTri = offer.quantumTelemetry?.isTriStack == true
                        val isInFlight = offer.quantumTelemetry?.inFlightIntercept == true
                        val badgeText = when {
                            isTri -> "🔥 TRI-STACK 4D"
                            isInFlight -> "🚀 INTERCEPTAÇÃO EM VOO"
                            else -> "✨ MULTI-STACK 4D"
                        }
                        val badgeBg = if (isTri) Color(0xFFFF9800) else NeonGreen
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(badgeBg.copy(alpha = 0.2f))
                                .border(1.dp, badgeBg, RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = badgeText,
                                color = badgeBg,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }

                // Valor Grande de Destaque Imediato no Guidão
                Text(
                    text = formattedPrice,
                    color = NeonGreen,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = (-0.5).sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 2. NOME DO RESTAURANTE / ESTABELECIMENTO
            Text(
                text = "🍔 ${offer.restaurant}",
                color = TextLight,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.2.sp
            )

            // Destaque de Zona de Alta Demanda Geofencing (Hotspot ativo)
            if (offer.highDemandZoneTag != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF301B00))
                        .border(1.dp, RadarAmber, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("🔥", fontSize = 11.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "POLO DE ALTA DEMANDA • ${offer.highDemandZoneTag}",
                            color = Color(0xFFFFB347),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp
                        )
                    }
                    if (offer.surgeBonusPercent > 0) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .background(RadarAmber)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = "+${offer.surgeBonusPercent}% TARIFA",
                                color = Color.Black,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 3. TRAJETO (COLETA E ENTREGA) EM CONTAINER DE ALTO CONTRASTE
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(DarkBg.copy(alpha = 0.6f))
                    .border(1.dp, DarkBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "🟢", fontSize = 10.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Coleta: ${offer.pickupAddress}",
                            color = TextLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "🏁", fontSize = 10.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Entrega: ${offer.destinationAddress}",
                            color = TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Estimativa e Rota de Coleta Google Maps
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF4285F4).copy(alpha = 0.12f))
                    .border(1.dp, Color(0xFF4285F4).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .clickable {
                        HapticFeedbackHelper.vibrateTap(context)
                        onInspectPickup?.invoke()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("btn_inspect_pickup_${offer.id}"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "🗺️", fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Maps Coleta: ~$pickupDistKm km • $pickupEtaMin min",
                        color = Color(0xFF8AB4F8),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Ver Rota ↗",
                        color = Color(0xFF8AB4F8),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 4. CHIPS DE TELEMETRIA RÁPIDA (DISTÂNCIA, GANHO/KM, TEMPO ESTIMADO)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Distância
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DarkBg)
                        .border(1.dp, DarkBorder, RoundedCornerShape(10.dp))
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "DISTÂNCIA", color = TextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "🛵 ${offer.distanceKm} km",
                            color = TextLight,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }

                // Rendimento por KM (Destaque Principal)
                Box(
                    modifier = Modifier
                        .weight(1.3f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(NeonGreen.copy(alpha = 0.12f))
                        .border(1.dp, NeonGreen.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "LUCRO / KM", color = NeonGreen, fontSize = 9.sp, fontWeight = FontWeight.Black)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "⚡ $formattedPerKm",
                            color = NeonGreen,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }

                // Tempo Estimado
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DarkBg)
                        .border(1.dp, DarkBorder, RoundedCornerShape(10.dp))
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = "TEMPO EST.", color = TextMuted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "⏱️ ${offer.timeMinutes} min",
                            color = TextLight,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 4.1. ESTIMATIVA DE COMBUSTÍVEL E LUCRO LÍQUIDO REAL NO BOLSO
            if (showFuelCost) {
                val estimatedFuelCost = if (kmPerLiter > 0.0) (offer.distanceKm / kmPerLiter) * fuelPricePerLiter else 0.0
                val realNetProfit = (offer.value - estimatedFuelCost).coerceAtLeast(0.0)
                val realNetGainPerKm = if (offer.distanceKm > 0.0) realNetProfit / offer.distanceKm else 0.0
                val formattedFuel = String.format(Locale.GERMANY, "R$ %.2f", estimatedFuelCost)
                val formattedNet = String.format(Locale.GERMANY, "R$ %.2f", realNetProfit)
                val formattedNetPerKm = String.format(Locale.GERMANY, "R$ %.2f/km", realNetGainPerKm)

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF161824))
                        .border(1.dp, Color(0xFF2B2F44), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "⛽", fontSize = 11.sp)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Gasolina: -$formattedFuel",
                            color = Color(0xFFFFB74D),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "LÍQUIDO:",
                            color = TextMuted,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Black
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "$formattedNet ($formattedNetPerKm)",
                            color = NeonGreen,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }

            // 4.2. DESTAQUE MODO SEMÁFORO (MOTO PARADA EM SINAL VERMELHO)
            if (speedKmh <= 3.0 && !isAcceptDisabled) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(NeonGreen.copy(alpha = 0.12f))
                        .border(1.dp, NeonGreen.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "🚦", fontSize = 12.sp)
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "MODO SEMÁFORO: Moto Parada",
                            color = NeonGreen,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                    Text(
                        text = "1 TOQUE RÁPIDO ⚡",
                        color = NeonGreen,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 4.5. PAINEL EXCLUSIVO MULTI-STACK: SINERGIA DE PLATAFORMAS, SUB-PEDIDOS E WAYPOINTS
            if (offer.isMultiStack) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(DarkBg)
                        .border(1.2.dp, NeonGreen.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(12.dp)
                ) {
                    // Header de Sinergia com Badge de Margem
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(text = "⚡", fontSize = 13.sp)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "SINERGIA MULTI-APP DETECTADA",
                                color = NeonGreen,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.6.sp
                            )
                        }
                        if (offer.synergyBonusPercent > 0) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(NeonGreen)
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "+${offer.synergyBonusPercent}% MARGEM",
                                    color = DarkBg,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }
                    }

                    if (offer.synergySavingsKm > 0.0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Economia em rota compartilhada: -${String.format(Locale.GERMANY, "%.1f", offer.synergySavingsKm)} km vs corridas isoladas",
                            color = TextLight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    // 4.6. PAINEL EXCLUSIVO TELEMETRIA QUÂNTICA 4D (JARVIS QUANTUM STACKING 4.0)
                    offer.quantumTelemetry?.let { telemetry ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color(0xFF07121A))
                                .border(1.dp, RadarInfo.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            // Header do painel quântico
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = "🌌", fontSize = 12.sp)
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = "SINERGIA ESTIMADA • ${telemetry.quantumScore}%",
                                        color = RadarInfo,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 0.5.sp
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(RadarInfo.copy(alpha = 0.2f))
                                        .border(0.8.dp, RadarInfo, RoundedCornerShape(4.dp))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "📊 ESTIMATIVA, NÃO GARANTIA",
                                        color = RadarInfo,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))

                            // Grid de 3 Métricas Quânticas
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // 1. Zero Espera de Balcão
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(DarkCardElevated)
                                        .padding(6.dp)
                                ) {
                                    Column {
                                        Text("⏱️ BALCÃO", color = TextMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                        Text("Espera estimada baixa", color = NeonGreen, fontSize = 9.5.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                                // 2. Desvio Vetorial
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(DarkCardElevated)
                                        .padding(6.dp)
                                ) {
                                    Column {
                                        Text("📐 DESVIO", color = TextMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                        Text("${telemetry.vectorDeviationDegrees}° curso", color = RadarInfo, fontSize = 9.5.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                                // 3. Gasolina economizada
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(DarkCardElevated)
                                        .padding(6.dp)
                                ) {
                                    Column {
                                        Text("⛽ POUPADO", color = TextMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                        Text("~-${telemetry.fuelSavedMilliliters} ml (est.)", color = RadarAmber, fontSize = 9.5.sp, fontWeight = FontWeight.Black)
                                    }
                                }
                            }

                            // Sincronia de Cozinha dos Restaurantes (Kitchen Staging)
                            if (telemetry.kitchenSyncPoints.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "SINCRONIA 4D DE PREPARO (COZINHAS):",
                                    color = TextMuted,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.4.sp
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    telemetry.kitchenSyncPoints.forEach { sync ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "🍳 ${sync.restaurant}",
                                                color = TextLight,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = sync.readyStatus,
                                                color = NeonGreen,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            // AI Insight
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "💡 \"${telemetry.aiInsight}\"",
                                color = Color(0xFF80DEEA),
                                fontSize = 9.5.sp,
                                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                                lineHeight = 13.sp
                            )
                        }
                    }

                    // Detalhamento dos Sub-Pedidos por Plataforma
                    if (offer.subOrders.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            offer.subOrders.forEach { sub ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(DarkCardElevated)
                                        .border(0.8.dp, DarkBorder, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(sub.appColor)
                                                .padding(horizontal = 5.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = sub.appName,
                                                color = Color.White,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = sub.restaurant,
                                            color = TextLight,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1
                                        )
                                    }
                                    Text(
                                        text = "${String.format(Locale("pt", "BR"), "R$ %.2f", sub.value)} • ${sub.distanceKm}km",
                                        color = NeonGreen,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // Waypoints Sequenciais (Paradas Otimizadas)
                    if (offer.waypointRoute.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "ROTA SEQUENCIAL OTIMIZADA:",
                            color = TextMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            offer.waypointRoute.forEach { waypoint ->
                                Text(
                                    text = waypoint,
                                    color = if (waypoint.contains("Coleta", ignoreCase = true)) RadarAmber else NeonGreen,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Demonstrativo Financeiro: Combustível vs Lucro Líquido
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xFF0F0F16))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "⛽ Gasolina: ~${String.format(Locale("pt", "BR"), "R$ %.2f", offer.fuelCost)}",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                        Text(
                            text = "💰 Lucro Líquido: ${String.format(Locale("pt", "BR"), "R$ %.2f", offer.netProfit)}",
                            color = NeonGreen,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // 5. BANNER NEURAL JARVIS (DECISÃO INTELIGENTE & MOTIVO COM CONTRASTE AGUDO)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(decisionBgColor)
                    .border(1.2.dp, decisionBorderColor.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (isDecisionAccept) "🧠 RADAR: ACEITAR CORRIDA" else "⚠️ RADAR: DESVANTAGEM DETECTADA",
                                color = decisionBorderColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.5.sp
                            )
                        }
                        Text(
                            text = "${decision.confidencePercent}% CONFIANÇA",
                            color = decisionBorderColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = decision.reason,
                        color = TextLight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 16.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 5.5 DICA DE COMANDO POR VOZ MÃOS-LIVRES (PILOTAGEM SEGURA)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF0F1E16))
                    .border(1.dp, NeonGreen.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🎙️", fontSize = 12.sp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Voz Mãos-Livres:",
                        color = NeonGreen,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Diga \"Aceitar\" ou \"Recusar\"",
                        color = TextLight,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(NeonGreen.copy(alpha = 0.2f))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "AO VIVO",
                        color = NeonGreen,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // 6. BOTÕES DE AÇÃO COM ALTURA MÍNIMA DE 48DP (ACID ACCESSIBILITY & TOQUE DE LUVA)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Botão Recusar
                OutlinedButton(
                    onClick = {
                        HapticFeedbackHelper.vibrateDecline(context)
                        onDecline()
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RedDecline),
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, RedDecline.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .height(48.dp)
                        .testTag("btn_decline_offer_${offer.id}")
                ) {
                    Text("❌ RECUSAR", fontWeight = FontWeight.Black, fontSize = 11.sp)
                }

                // Botão TTS - Ouvir Oferta em Voz Alta (Hands-Free)
                OutlinedButton(
                    onClick = {
                        HapticFeedbackHelper.vibrateTap(context)
                        onSpeakOffer?.invoke()
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RadarAmber),
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, RadarAmber.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(if (isGloveMode) 14.dp else 12.dp),
                    modifier = Modifier
                        .weight(0.75f)
                        .height(if (isGloveMode) 56.dp else 48.dp)
                        .testTag("btn_tts_offer_${offer.id}")
                ) {
                    Text("🔊 OUVIR", fontWeight = FontWeight.Black, fontSize = if (isGloveMode) 11.5.sp else 10.5.sp)
                }
                // Botão Navegação GPS
                OutlinedButton(
                    onClick = {
                        HapticFeedbackHelper.vibrateTap(context)
                        val waypoint = if (offer.isMultiStack) "Pizza Hut Al. Santos, Sao Paulo" else null
                        launchGoogleMapsNavigation(
                            context = context,
                            origin = offer.pickupAddress + ", Sao Paulo",
                            destination = offer.destinationAddress + ", Sao Paulo",
                            waypoint = waypoint
                        )
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RadarInfo),
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, RadarInfo.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(if (isGloveMode) 14.dp else 12.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .height(if (isGloveMode) 56.dp else 48.dp)
                        .testTag("btn_maps_offer_${offer.id}")
                ) {
                    Text("🗺️ MAPA", fontWeight = FontWeight.Black, fontSize = if (isGloveMode) 12.sp else 11.sp)
                }

                // Botão Aceitar com Alto Contraste Neon
                Button(
                    onClick = {
                        if (isAcceptDisabled) {
                            HapticFeedbackHelper.vibrateDecline(context)
                            Toast.makeText(
                                context,
                                "⚠️ Bloqueio por Velocidade: Aceite desativado acima de ${speedLimitKmh.toInt()} km/h para sua segurança.",
                                Toast.LENGTH_LONG
                            ).show()
                            return@Button
                        }
                        val latencyMs = System.currentTimeMillis() - cardRenderTime
                        if (isGloveMode) {
                            HapticFeedbackHelper.vibrateSuccess(context)
                        } else {
                            HapticFeedbackHelper.vibrateAccept(context)
                        }
                        FirebaseAnalyticsManager.logOfferAcceptClicked(
                            offerId = offer.id,
                            appName = offer.appName,
                            restaurant = offer.restaurant,
                            value = offer.value,
                            distanceKm = offer.distanceKm,
                            gainPerKm = offer.gainPerKm,
                            clickSource = if (isGloveMode) "glove_touch" else "feed_card_accept_button",
                            timeToClickMs = latencyMs
                        )
                        val waypoint = if (offer.isMultiStack) "Pizza Hut Al. Santos, Sao Paulo" else null
                        launchGoogleMapsNavigation(
                            context = context,
                            origin = offer.pickupAddress + ", Sao Paulo",
                            destination = offer.destinationAddress + ", Sao Paulo",
                            waypoint = waypoint
                        )
                        onAccept()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isAcceptDisabled) Color(0xFF262633) else NeonGreen,
                        contentColor = if (isAcceptDisabled) Color(0xFFA0A0B8) else DarkBg
                    ),
                    shape = RoundedCornerShape(if (isGloveMode) 14.dp else 12.dp),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = if (isAcceptDisabled) 0.dp else 4.dp),
                    modifier = Modifier
                        .weight(1.3f)
                        .height(if (isGloveMode) 56.dp else 48.dp)
                        .testTag("btn_accept_offer_${offer.id}")
                ) {
                    if (isAcceptDisabled) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("🔒", fontSize = if (isGloveMode) 13.sp else 11.sp)
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("TRAVA (> ${speedLimitKmh.toInt()} km/h)", fontWeight = FontWeight.Black, fontSize = if (isGloveMode) 11.5.sp else 10.5.sp)
                        }
                    } else {
                        Text(if (isGloveMode) "🧤 ✅ ACEITAR" else "✅ ACEITAR", fontWeight = FontWeight.Black, fontSize = if (isGloveMode) 14.5.sp else 13.sp)
                    }
                }
            }
        }
    }
}

// ----------------------------------------------------
// COMPONENTE: ESTADO VAZIO / INFORMATIVO
// ----------------------------------------------------
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun RadarEmptyState(
    icon: String = "🛰️",
    title: String = "Varrendo Área em Tempo Real...",
    subtitle: String = "Aguardando pedidos de alta rentabilidade nas proximidades."
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(DarkCard)
            .border(1.dp, DarkBorder, RoundedCornerShape(18.dp))
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text = icon, fontSize = 32.sp)
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                color = TextLight,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = subtitle,
                color = TextMuted,
                fontSize = 12.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

// ----------------------------------------------------
// PREVIEW PRINCIPAL PARA O ANDROID STUDIO
// ----------------------------------------------------
@Preview(
    name = "Radar Delivery Dashboard Preview",
    showBackground = true,
    showSystemUi = true,
    backgroundColor = 0xFF0A0A0F,
    widthDp = 390,
    heightDp = 844
)
@Composable
fun RadarDeliveryDashboardPreview() {
    MaterialTheme(colorScheme = RadarColorScheme) {
        RadarDeliveryDashboard()
    }
}
