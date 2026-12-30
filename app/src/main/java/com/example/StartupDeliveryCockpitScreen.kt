package com.example

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.merge.ManualRouteEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

// Cores de marca e paleta adaptativa (Night / Modo Sol) agora vivem na fonte única RadarDesignTokens.kt


enum class StartupTab(val label: String, val icon: ImageVector) {
    COCKPIT("Radar", Icons.Default.Navigation),
    COMBOS("Mesclagens", Icons.Default.AltRoute),
    FINANCE("Finanças", Icons.AutoMirrored.Filled.TrendingUp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartupDeliveryCockpitScreen(
    voiceManager: NeuralVoiceManager? = null,
    mergeDeepLink: MergeDeepLink? = null,
    onMergeDeepLinkConsumed: () -> Unit = {},
    onOpenEmergencyDialog: () -> Unit = {},
    isNightMode: Boolean = true,
    onToggleNightMode: () -> Unit = {},
    cloudViewModel: RiderCloudViewModel? = null,
    userEmail: String? = null,
    onSignOut: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val activePalette = if (isNightMode) NightCockpitPalette else SunlightHighContrastPalette

    CompositionLocalProvider(LocalCockpitPalette provides activePalette) {
        val palette = LocalCockpitPalette.current

        var selectedTab by remember { mutableStateOf(StartupTab.COCKPIT) }
        // Combo focado pelo deep link do alerta (notificação/bolha): a aba
        // Mesclagens abre com o cartão de decisão DESTE combo no topo.
        var focusedComboId by remember { mutableStateOf<String?>(null) }
        var isDriverOnline by remember { mutableStateOf(true) }
        var isVoiceActive by remember { mutableStateOf(voiceManager?.isMuted != true) }

        BackHandler(enabled = selectedTab != StartupTab.COCKPIT) {
            selectedTab = StartupTab.COCKPIT
        }

        // Modais ergonômicos (Tela cheia para Checkout, Conta/LGPD e Onboarding Guiado)
        var showFilterSheet by remember { mutableStateOf(false) }
        var showSosConfirmDialog by remember { mutableStateOf(false) }
        var showGlobalCheckoutModal by remember { mutableStateOf(false) }
        var showAccountModal by remember { mutableStateOf(false) }
        var showGuidedOnboarding by remember { mutableStateOf(false) }
        var showResetShiftDialog by remember { mutableStateOf(false) }
        var permissionStatus by remember { mutableStateOf(readCockpitPermissionStatus(context)) }

        val poolEngine = remember { DeepOrderPoolMergingEngine.getInstance(context) }
        val rankedCombos by poolEngine.rankedCombos.collectAsState()
        val smartPrefs by SmartMergeIntelligenceManager.prefsState.collectAsState()

        // Rota do alerta de mesclagem: abrir = aba Mesclagens com o cartão do
        // combo focado; ignorar (vindo de outro caminho) = dispensa no motor.
        LaunchedEffect(mergeDeepLink) {
            val link = mergeDeepLink ?: return@LaunchedEffect
            when (link.action) {
                MergeDeepLinkAction.OPEN_CARD -> {
                    selectedTab = StartupTab.COMBOS
                    focusedComboId = link.comboId
                }
                MergeDeepLinkAction.DISMISS -> {
                    poolEngine.dismissCombo(link.comboId)
                    LocalNotificationManager(context).cancelMergeNotification(link.comboId)
                }
            }
            onMergeDeepLinkConsumed()
        }

        // OTA Auto-Update, Smart Merge e Onboarding na primeira abertura
        val coroutineScope = rememberCoroutineScope()
        var availableUpdate by remember { mutableStateOf<AutoUpdateManager.UpdateInfo?>(null) }
        var isDownloadingUpdate by remember { mutableStateOf(false) }
        var downloadProgress by remember { mutableFloatStateOf(0f) }

        LaunchedEffect(Unit) {
            SmartMergeIntelligenceManager.initialize(context)
            SubscriptionManager.initialize(context)
            SubscriptionManager.verifySubscriptionWithServer(context)
            availableUpdate = AutoUpdateManager.checkForUpdate(context)
            val perms = readCockpitPermissionStatus(context)
            permissionStatus = perms
            if (!perms.allCriticalReady && !RadarOnboardingPrefs.hasSeenOnboarding(context)) {
                showGuidedOnboarding = true
            }
        }
        val subscriptionState by SubscriptionManager.subscriptionState.collectAsStateWithLifecycle()

        // Métricas financeiras reais persistidas por data do turno
        var shiftData by remember { mutableStateOf(StartupShiftStorage.loadTodayShift(context)) }

        LaunchedEffect(isDriverOnline) {
            while (isActive && isDriverOnline) {
                delay(1000L)
                val updatedSec = shiftData.onlineSeconds + 1L
                shiftData = shiftData.copy(onlineSeconds = updatedSec)
                if (updatedSec % 15L == 0L) {
                    StartupShiftStorage.persistOnlineSeconds(context, updatedSec)
                }
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                StartupShiftStorage.persistOnlineSeconds(context, shiftData.onlineSeconds)
            }
        }

        val todayEarnings = shiftData.earningsBrl
        val completedTrips = shiftData.tripsCount
        val onlineHours = StartupShiftStorage.formatOnlineDuration(shiftData.onlineSeconds)
        val currentRatePerKm = shiftData.averageRatePerKm

        // Critérios ativos de filtro de R$/km (sincronizados com Firestore quando autenticado)
        var minGainPerKm by remember { mutableFloatStateOf(4.50f) }
        var minOfferValue by remember { mutableFloatStateOf(15.0f) }
        var hideBelowThreshold by remember { mutableStateOf(false) }
        var autoAcceptEnabled by remember { mutableStateOf(false) }

        val cloudProfileState = cloudViewModel?.profileState?.collectAsStateWithLifecycle()?.value
        LaunchedEffect(cloudProfileState) {
            if (cloudProfileState is CloudUiState.Success) {
                cloudProfileState.data?.let { profile ->
                    minGainPerKm = profile.minGainPerKm.toFloat()
                    minOfferValue = profile.minOfferValue.toFloat()
                    if (profile.dailyGoalBrl >= 100.0) {
                        shiftData = StartupShiftStorage.saveDailyGoal(context, profile.dailyGoalBrl)
                    }
                }
            }
        }

        // Lista real de ofertas interceptadas pelo Radar (vazia no início até chegar chamada ou simular)
        val activeOffers = remember { mutableStateListOf<StartupOffer>() }

        val backgroundOffers by BackgroundOfferDispatcher.latestOffers.collectAsState()
        LaunchedEffect(backgroundOffers) {
            backgroundOffers.forEach { radarOffer ->
                if (activeOffers.none { it.id == radarOffer.id }) {
                    val appColor = when {
                        radarOffer.appName.contains("iFood", true) -> RadarTextMuted
                        radarOffer.appName.contains("99", true) -> RadarAmber
                        radarOffer.appName.contains("Uber", true) -> RadarGraphiteBg
                        else -> RadarTextMuted
                    }
                    activeOffers.add(
                        0,
                        StartupOffer(
                            id = radarOffer.id,
                            appName = radarOffer.appName,
                            appColor = appColor,
                            restaurant = radarOffer.restaurant,
                            pickupAddress = radarOffer.pickupAddress.ifEmpty {
                                "${radarOffer.restaurant}"
                            },
                            destinationAddress = "Destino do Cliente",
                            payout = radarOffer.value,
                            distanceKm = radarOffer.distanceKm,
                            estimatedMinutes = radarOffer.estimatedTimeMin,
                            ratePerKm = radarOffer.gainPerKm,
                            isChained = radarOffer.gainPerKm > 6.0,
                            chainedBonus = if (radarOffer.gainPerKm > 6.0) 16.00 else 0.0,
                            surgeActive = radarOffer.gainPerKm > 5.0
                        )
                    )
                }
            }
        }

        val displayedOffers by remember(hideBelowThreshold, minGainPerKm, minOfferValue) {
            derivedStateOf {
                if (!hideBelowThreshold) {
                    activeOffers.toList()
                } else {
                    activeOffers.filter {
                        it.ratePerKm >= minGainPerKm && it.payout >= minOfferValue
                    }
                }
            }
        }

        val acceptOfferAction: (StartupOffer) -> Unit = { offer ->
            val currentSpeed = LocationService.globalLocationState.value.currentSpeedKmh
            val isLocked =
                LocationService.globalLocationState.value.isSafetyLockActive || currentSpeed > 10.0
            if (isLocked) {
                HapticFeedbackHelper.vibrateDecline(context)
                Toast.makeText(
                    context,
                    "🚨 Toque bloqueado por segurança: moto em movimento (${String.format(Locale("pt", "BR"), "%.1f", currentSpeed)} km/h)",
                    Toast.LENGTH_SHORT
                ).show()
                if (isVoiceActive) voiceManager?.speak("Toque bloqueado por segurança. Moto em movimento.")
            } else {
                HapticFeedbackHelper.vibrateAccept(context)
                activeOffers.remove(offer)
                shiftData = StartupShiftStorage.recordAcceptedTrip(context, offer)
                try {
                    DailyGoalTrackerManager.getInstance(context)
                        .recordDeliveryEarnings(offer.payout, offer.distanceKm * 0.17)
                } catch (_: Exception) {
                }
                cloudViewModel?.syncAcceptedDelivery(
                    appSource = offer.appName,
                    restaurant = offer.restaurant,
                    payoutBrl = offer.payout,
                    distanceKm = offer.distanceKm,
                    merged = offer.isChained
                )
                Toast.makeText(
                    context,
                    "Corrida registrada no ${offer.appName} (+R$ ${String.format(Locale("pt", "BR"), "%.2f", offer.payout)})",
                    Toast.LENGTH_LONG
                ).show()
                if (isVoiceActive) {
                    voiceManager?.speak("Corrida aceita. Navegando para ${offer.restaurant}.")
                }
            }
        }

        availableUpdate?.let { update ->
            AutoUpdateDialog(
                updateInfo = update,
                onDismiss = { availableUpdate = null },
                onConfirmUpdate = {
                    coroutineScope.launch {
                        isDownloadingUpdate = true
                        AutoUpdateManager.downloadAndInstallApk(
                            context = context,
                            apkUrl = update.apkUrl,
                            onProgress = { downloadProgress = it },
                            onComplete = {
                                isDownloadingUpdate = false
                                availableUpdate = null
                            },
                            onError = { msg ->
                                isDownloadingUpdate = false
                                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            }
                        )
                    }
                },
                isDownloading = isDownloadingUpdate,
                downloadProgress = downloadProgress
            )
        }

        if (showResetShiftDialog) {
            AlertDialog(
                onDismissRequest = { showResetShiftDialog = false },
                containerColor = palette.surface,
                title = {
                    Text(
                        text = "Zerar turno de hoje?",
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Black,
                        fontSize = 17.sp
                    )
                },
                text = {
                    Text(
                        text = "Isso limpa o ganho, contagem de viagens, tempo online e histórico local do dia atual.",
                        color = palette.textSecondary,
                        fontSize = 13.sp
                    )
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showResetShiftDialog = false },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Cancelar", color = palette.textPrimary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showResetShiftDialog = false
                            shiftData = StartupShiftStorage.resetTodayShift(context)
                            Toast.makeText(context, "Turno zerado.", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Zerar Turno", color = Color.White, fontWeight = FontWeight.Black)
                    }
                }
            )
        }

        if (showGlobalCheckoutModal) {
            FullScreenCheckoutModal(
                onDismiss = { showGlobalCheckoutModal = false },
                onPaymentSuccess = { showGlobalCheckoutModal = false }
            )
        }

        if (showAccountModal) {
            RadarAccountScreenModal(
                dailyGoalBrl = shiftData.dailyGoalBrl,
                onDailyGoalChange = { newGoal ->
                    shiftData = StartupShiftStorage.saveDailyGoal(context, newGoal)
                    cloudViewModel?.saveFiltersToCloud(
                        dailyGoalBrl = newGoal,
                        minGainPerKm = minGainPerKm.toDouble(),
                        minOfferValue = minOfferValue.toDouble()
                    )
                },
                onOpenCheckout = { showGlobalCheckoutModal = true },
                onOpenGuidedOnboarding = { showGuidedOnboarding = true },
                onConfirmLogout = { onSignOut?.invoke() },
                onDismiss = { showAccountModal = false }
            )
        }

        if (showGuidedOnboarding) {
            RadarGuidedOnboardingModal(
                onDismiss = { showGuidedOnboarding = false },
                onPermissionsUpdated = { permissionStatus = it }
            )
        }

        // Diálogo de confirmação SOS (evita disparo acidental com luva/trepidação)
        if (showSosConfirmDialog) {
            AlertDialog(
                onDismissRequest = { showSosConfirmDialog = false },
                containerColor = palette.surface,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = palette.danger,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Confirmar SOS Emergência?",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.danger,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                    }
                },
                text = {
                    Text(
                        text = "Ao confirmar, o alerta de emergência será acionado com sua localização atual.",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 13.sp
                    )
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showSosConfirmDialog = false },
                        border = BorderStroke(palette.borderWidth, palette.border),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("sos_cancel_button")
                    ) {
                        Text("Cancelar", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showSosConfirmDialog = false
                            HapticFeedbackHelper.vibrateBlitzUrgent(context)
                            onOpenEmergencyDialog()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("sos_confirm_button")
                    ) {
                        Text("Acionar SOS", fontFamily = PlusJakartaFontFamily, color = Color.White, fontWeight = FontWeight.ExtraBold)
                    }
                }
            )
        }

        // Bottom Sheet de Filtros de Rentabilidade + Modo Só-Mesclagem (sincronizado com meta real)
        if (showFilterSheet) {
            ModalBottomSheet(
                onDismissRequest = { showFilterSheet = false },
                containerColor = palette.surface
            ) {
                ProfitabilityFiltersSheetContent(
                    minGainPerKm = minGainPerKm,
                    onMinGainChange = { minGainPerKm = it },
                    minOfferValue = minOfferValue,
                    onMinOfferValueChange = { minOfferValue = it },
                    hideBelowThreshold = hideBelowThreshold,
                    onToggleHideBelow = { hideBelowThreshold = it },
                    mergeOnlyEnabled = smartPrefs.mergeOnlyModeEnabled,
                    onToggleMergeOnly = { enabled ->
                        SmartMergeIntelligenceManager.updatePreferences(context) {
                            it.copy(
                                mergeOnlyModeEnabled = enabled,
                                mergeOnlyMinRatePerKm = minGainPerKm.toDouble()
                            )
                        }
                    },
                    onClose = {
                        showFilterSheet = false
                        SmartMergeIntelligenceManager.updatePreferences(context) {
                            it.copy(mergeOnlyMinRatePerKm = minGainPerKm.toDouble())
                        }
                        cloudViewModel?.saveFiltersToCloud(
                            dailyGoalBrl = shiftData.dailyGoalBrl,
                            minGainPerKm = minGainPerKm.toDouble(),
                            minOfferValue = minOfferValue.toDouble()
                        )
                    }
                )
            }
        }

        Scaffold(
            containerColor = palette.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                StartupTopHeader(
                    isOnline = isDriverOnline,
                    onToggleOnline = {
                        isDriverOnline = !isDriverOnline
                        HapticFeedbackHelper.vibrateSuccess(context)
                        if (isDriverOnline) {
                            Toast.makeText(
                                context,
                                "Radar Ativo: monitoramento ligado!",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (isVoiceActive) {
                                voiceManager?.speak("Radar ativado. Buscando as melhores corridas.")
                            }
                        } else {
                            Toast.makeText(
                                context,
                                "Radar em pausa: Você está offline.",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (isVoiceActive) voiceManager?.speak("Radar em pausa.")
                        }
                    },
                    isVoiceActive = isVoiceActive,
                    onToggleVoice = {
                        isVoiceActive = !isVoiceActive
                        voiceManager?.isMuted = !isVoiceActive
                        HapticFeedbackHelper.vibrateTap(context)
                    },
                    isNightMode = isNightMode,
                    onToggleNightMode = {
                        HapticFeedbackHelper.vibrateTap(context)
                        onToggleNightMode()
                    },
                    onOpenEmergency = { showSosConfirmDialog = true },
                    subscriptionState = subscriptionState,
                    onOpenProPlan = { showGlobalCheckoutModal = true },
                    onOpenAccount = { showAccountModal = true }
                )
            },
            bottomBar = {
                StartupBottomNavigationBar(
                    currentTab = selectedTab,
                    onSelectTab = { selectedTab = it }
                )
            }
        ) { paddingValues ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
            ) {
                // ------------------------------------------------------------------
                // Coreografia de aceite (auditoria de 27/12/2026): o toque NO RADAR
                // é só INTENÇÃO. Antes desta frente, tocar em aceitar disparava TUDO
                // na hora — registro no turno, sessão de pausa, nuvem e o gatilho de
                // cobrança da 1ª mesclagem no servidor — sem confirmar que o
                // entregador aceitou a entrega no app de origem. Agora o toque abre
                // a espera (MergeAcceptSession) e o app alvo; os efeitos abaixo só
                // rodam quando a leitura passiva CONFIRMA a 2ª rota ativa. Sem
                // confirmação, nada é registrado (ver MergeAcceptChoreography).
                // ------------------------------------------------------------------

                /** Efeitos do aceite confirmado — turno, cobrança, pausa, nuvem, rota. */
                val applyConfirmedMergeEffects: (MergedDeliveryCombo, Boolean) -> Unit =
                    { combo, openRouteOnConfirm ->
                        val insights = SmartMergeIntelligenceManager.analyzeCombo(context, combo)
                        SmartMergeIntelligenceManager.recordCorridorObservation(context, combo.corridorLabel)
                        shiftData = StartupShiftStorage.recordMergedCombo(
                            context = context,
                            combo = combo,
                            isReturnTrip = insights.isReturnToHotZone
                        )
                        // Gatilho da 1ª mesclagem (Jornada 4): só com aceite CONFIRMADO.
                        try { FirstMergeBilling.registerAccepted(context, combo.id) } catch (_: Throwable) {}
                        try { CalibrationTelemetry.recordMergeAccepted("merge") } catch (_: Throwable) {}
                        // Fase 2: nasce a sessao "Pausar outros apps" e a voz guia o comeco.
                        // Quem pausa e o entregador, no app dele; o Radar so abre e confere.
                        val comboFamilies = setOfNotNull(
                            familyForAppName(combo.primaryOffer.appName),
                            familyForAppName(combo.secondaryOffer.appName)
                        )
                        val pauseTargets = PauseOtherAppsSession.start(context, comboFamilies)
                        if (isVoiceActive) {
                            voiceManager?.speak(
                                if (pauseTargets.isNotEmpty()) {
                                    "Mesclagem confirmada. Pause os outros apps pra proteger sua nota."
                                } else {
                                    MergeAcceptText.confirmedVoice()
                                }
                            )
                        }
                        cloudViewModel?.syncAcceptedDelivery(
                            appSource = "${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName}",
                            restaurant = combo.primaryOffer.restaurantName,
                            payoutBrl = combo.totalGrossRevenue,
                            distanceKm = combo.combinedDistanceKm,
                            merged = true
                        )
                        if (openRouteOnConfirm) {
                            // Rota mesclada no Maps só depois do aceite confirmado.
                            MergedRouteLauncher.launch(context, combo)
                        }
                    }

                /** Abre o app da entrega a aceitar (quem aceita é o entregador, lá dentro). */
                val openComboTargetApp: (MergedDeliveryCombo) -> Unit = { combo ->
                    val pkg = combo.secondaryOffer.packageName
                    val launched = try {
                        val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                        if (launchIntent != null) {
                            context.startActivity(
                                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                            true
                        } else {
                            false
                        }
                    } catch (_: Exception) {
                        false
                    }
                    if (!launched) {
                        executeComboQuickSwitch(context, combo)
                    }
                }

                /**
                 * Começa a espera de aceite: registra a intenção, abre o app alvo e
                 * avisa que a confirmação é automática pela leitura. NENHUM efeito
                 * de aceite acontece aqui.
                 */
                val beginMergeAccept: (MergedDeliveryCombo, Boolean) -> Unit =
                    { combo, openRouteOnConfirm ->
                        when (MergeAcceptSession.begin(context, combo, openRouteOnConfirm)) {
                            MergeBeginDecision.BLOCKED_TWO_ROUTES -> {
                                if (isVoiceActive) {
                                    voiceManager?.speak(MergeAcceptText.blockedTwoRoutesVoice())
                                }
                                Toast.makeText(
                                    context,
                                    "Você já está com duas rotas ativas. Uma terceira não entra.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            else -> {
                                LocalNotificationManager(context).cancelMergeNotification(combo.id)
                                focusedComboId = null
                                openComboTargetApp(combo)
                                if (isVoiceActive) {
                                    voiceManager?.speak(
                                        MergeAcceptText.awaitingVoice(combo.secondaryOffer.appName)
                                    )
                                }
                                Toast.makeText(
                                    context,
                                    "Aceite a entrega no app da ${combo.secondaryOffer.appName} — o Radar confirma sozinho pela leitura.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }

                // Consome o desfecho da coreografia assim que a leitura o grava:
                // confirmado => efeitos do aceite; falhou => aviso honesto e nada registrado.
                LaunchedEffect(Unit) {
                    while (isActive) {
                        val outcome = MergeAcceptSession.peekOutcome(context)
                        if (outcome != null) {
                            MergeAcceptSession.markOutcomeConsumed(context)
                            if (outcome.confirmed) {
                                val combo = poolEngine.comboHistory.value
                                    .firstOrNull { it.id == outcome.comboId }
                                    ?: poolEngine.rankedCombos.value
                                        .firstOrNull { it.id == outcome.comboId }
                                if (combo != null) {
                                    applyConfirmedMergeEffects(combo, outcome.openRouteOnConfirm)
                                } else {
                                    // Sem o objeto do combo (processo reciclado durante o
                                    // fluxo): ainda valem o gatilho da 1ª mesclagem e a
                                    // sessão de pausa, pelas famílias gravadas no desfecho.
                                    try {
                                        FirstMergeBilling.registerAccepted(context, outcome.comboId)
                                    } catch (_: Throwable) {}
                                    val fams = setOfNotNull(outcome.anchorFamily, outcome.targetFamily)
                                    if (fams.isNotEmpty()) {
                                        PauseOtherAppsSession.start(context, fams)
                                    }
                                    if (isVoiceActive) {
                                        voiceManager?.speak(MergeAcceptText.confirmedVoice())
                                    }
                                }
                            } else {
                                val reason = outcome.failReason ?: MergeAcceptFailReason.TIMEOUT
                                val message = MergeAcceptText.failedVoice(reason, outcome.targetAppName)
                                if (isVoiceActive) voiceManager?.speak(message)
                                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                            }
                        }
                        delay(1500)
                    }
                }

                val handleDeclineDecision: () -> Unit = {
                    shiftData = StartupShiftStorage.recordDeclinedDecision(context)
                }

                // Ações de 1 toque do cartão rápido de decisão (deep link do alerta).
                val handleQuickMergeAction: (MergedDeliveryCombo, MergeCardAction) -> Unit =
                    { combo, action ->
                        when (action) {
                            MergeCardAction.OPEN_APP -> {
                                // Só intenção: abre a espera e o app da entrega a
                                // aceitar. Turno, pausa, nuvem e cobrança só depois
                                // da confirmação pela leitura.
                                beginMergeAccept(combo, false)
                            }

                            MergeCardAction.START_PAUSE_GUIDE -> {
                                val acceptSnap = MergeAcceptSession.snapshot(context)
                                when {
                                    acceptSnap.pending?.comboId == combo.id -> {
                                        // Ainda falta o aceite no app: a pausa só
                                        // nasce quando a leitura confirmar.
                                        openComboTargetApp(combo)
                                        Toast.makeText(
                                            context,
                                            "Primeiro aceite a entrega no app da ${combo.secondaryOffer.appName} — a pausa começa sozinha quando o Radar confirmar.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    acceptSnap.hasActiveConfirmedMerge &&
                                        acceptSnap.confirmedComboId == combo.id -> {
                                        // Mesclagem já confirmada: (re)abre o fluxo
                                        // guiado; o cartão mora no topo desta aba.
                                        val comboFamilies = setOfNotNull(
                                            familyForAppName(combo.primaryOffer.appName),
                                            familyForAppName(combo.secondaryOffer.appName)
                                        )
                                        val pauseTargets = PauseOtherAppsSession.start(context, comboFamilies)
                                        if (pauseTargets.isNotEmpty() && isVoiceActive) {
                                            voiceManager?.speak(
                                                "Fluxo de pausa aberto. Abra cada app e pause — o Radar confere pela leitura."
                                            )
                                        }
                                        Toast.makeText(
                                            context,
                                            "Fluxo de pausa no topo da aba Mesclagens.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                    else -> {
                                        // Sem espera nem confirmação: primeiro a
                                        // intenção + aceite no app; a pausa vem depois.
                                        beginMergeAccept(combo, false)
                                        Toast.makeText(
                                            context,
                                            "A pausa dos outros apps começa quando o aceite for confirmado.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }

                            MergeCardAction.IGNORE -> {
                                MergeAcceptSession.cancelPending(context, combo.id)
                                poolEngine.dismissCombo(combo.id)
                                LocalNotificationManager(context).cancelMergeNotification(combo.id)
                                handleDeclineDecision()
                                focusedComboId = null
                                Toast.makeText(context, "Mesclagem ignorada.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                when (selectedTab) {
                    StartupTab.COCKPIT -> {
                        val topHeroCombo = rankedCombos.firstOrNull {
                            !smartPrefs.mergeOnlyModeEnabled || SmartMergeIntelligenceManager.matchesMergeOnlyCriteria(it)
                        }
                        StartupCockpitTab(
                            isOnline = isDriverOnline,
                            permissionStatus = permissionStatus,
                            onPermissionsUpdated = { permissionStatus = it },
                            onOpenGuidedOnboarding = { showGuidedOnboarding = true },
                            topHeroCombo = topHeroCombo,
                            onAcceptHeroCombo = { combo ->
                                // Intenção apenas: a rota mesclada, o registro e a
                                // cobrança só acontecem após a confirmação do aceite.
                                beginMergeAccept(combo, true)
                            },
                            onDismissHeroCombo = { combo ->
                                poolEngine.dismissCombo(combo.id)
                                handleDeclineDecision()
                                Toast.makeText(context, "Mesclagem recusada.", Toast.LENGTH_SHORT).show()
                            },
                            onOpenAllMerges = { selectedTab = StartupTab.COMBOS },
                            todayEarnings = todayEarnings,
                            dailyGoalBrl = shiftData.dailyGoalBrl,
                            completedTrips = completedTrips,
                            onlineHours = onlineHours,
                            ratePerKm = currentRatePerKm,
                            minGainPerKm = minGainPerKm,
                            hideBelowThreshold = hideBelowThreshold,
                            offers = displayedOffers,
                            totalUnfilteredCount = activeOffers.size,
                            onOpenFilters = { showFilterSheet = true },
                            onAcceptFcmOffer = { radarOffer ->
                                val offer = StartupOffer(
                                    id = radarOffer.id,
                                    appName = radarOffer.appName,
                                    appColor = when {
                                        radarOffer.appName.contains("iFood", true) -> RadarTextMuted
                                        radarOffer.appName.contains("99", true) -> RadarAmber
                                        radarOffer.appName.contains("Uber", true) -> RadarGraphiteBg
                                        else -> RadarTextMuted
                                    },
                                    restaurant = radarOffer.restaurant,
                                    pickupAddress = radarOffer.restaurant,
                                    destinationAddress = "Destino do Cliente",
                                    payout = radarOffer.value,
                                    distanceKm = radarOffer.distanceKm,
                                    estimatedMinutes = radarOffer.estimatedTimeMin,
                                    ratePerKm = radarOffer.gainPerKm
                                )
                                acceptOfferAction(offer)
                            },
                            onAcceptOffer = acceptOfferAction,
                            onDeclineOffer = { offer ->
                                HapticFeedbackHelper.vibrateDecline(context)
                                activeOffers.remove(offer)
                                handleDeclineDecision()
                                Toast.makeText(context, "Oferta recusada.", Toast.LENGTH_SHORT).show()
                            },
                            onSimulateNewOffer = {
                                val newOffer = StartupOffer(
                                    id = "sim_${System.currentTimeMillis() % 10000}",
                                    appName = listOf("iFood", "99 Moto", "Uber Direct", "Rappi").random(),
                                    appColor = listOf(
                                        RadarTextMuted,
                                        RadarAmber,
                                        RadarGraphiteBg,
                                        RadarTextMuted
                                    ).random(),
                                    restaurant = listOf(
                                        "Outback Steakhouse",
                                        "McDonald's Berrini",
                                        "Coco Bambu",
                                        "Habib's Rebouças"
                                    ).random(),
                                    pickupAddress = "Av. Eng. Luís Carlos Berrini, 1200",
                                    destinationAddress = "Rua Gomes de Carvalho, 1500 (Vila Olímpia)",
                                    payout = (18..45).random().toDouble(),
                                    distanceKm = (20..65).random() / 10.0,
                                    estimatedMinutes = (10..25).random(),
                                    ratePerKm = (42..85).random() / 10.0,
                                    isChained = (1..2).random() == 1,
                                    chainedBonus = 16.00,
                                    surgeActive = true
                                )
                                activeOffers.add(0, newOffer)
                                HapticFeedbackHelper.vibrateSuccess(context)
                                if (isVoiceActive) {
                                    voiceManager?.speak("Nova corrida de R$ ${newOffer.payout.toInt()} no ${newOffer.appName}.")
                                }
                            }
                        )
                    }

                    StartupTab.COMBOS -> {
                        StartupCombosTab(
                            onComboAccepted = { combo -> beginMergeAccept(combo, true) },
                            onComboDeclined = handleDeclineDecision,
                            focusedComboId = focusedComboId,
                            onQuickMergeAction = handleQuickMergeAction,
                            onClearComboFocus = { focusedComboId = null }
                        )
                    }

                    StartupTab.FINANCE -> {
                        StartupFinanceAndProTab(
                            shiftData = shiftData,
                            subscriptionState = subscriptionState,
                            onResetShift = { showResetShiftDialog = true },
                            onOpenCheckout = { showGlobalCheckoutModal = true }
                        )
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// TOP HEADER ESTILO COCKPIT TÁTICO (48dp+ TOUCH TARGETS & TOGGLE MODO SOL)
// -----------------------------------------------------------------------------
@Composable
private fun StartupTopHeader(
    isOnline: Boolean,
    onToggleOnline: () -> Unit,
    isVoiceActive: Boolean,
    onToggleVoice: () -> Unit,
    isNightMode: Boolean,
    onToggleNightMode: () -> Unit,
    onOpenEmergency: () -> Unit,
    subscriptionState: SubscriptionState,
    onOpenProPlan: () -> Unit,
    onOpenAccount: () -> Unit
) {
    val palette = LocalCockpitPalette.current

    Surface(
        color = palette.surface,
        modifier = Modifier.fillMaxWidth(),
        shadowElevation = if (palette.isNight) 6.dp else 2.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // Logo Oficial + Status GPS
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        RadarBrandLogoBadge(size = 44.dp, isOnline = isOnline)
                        Box(
                            modifier = Modifier
                                .size(13.dp)
                                .clip(CircleShape)
                                .background(if (isOnline) palette.emerald else palette.danger)
                                .border(2.dp, palette.surface, CircleShape)
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(
                        modifier = Modifier.clickable(onClick = onOpenProPlan)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Radar",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            val badgeLabel = when {
                                subscriptionState.isActive && !subscriptionState.isTrialActive -> "PRO"
                                subscriptionState.isTrialActive -> "TESTE"
                                else -> "GRÁTIS"
                            }
                            val badgeBg = when {
                                subscriptionState.isActive && !subscriptionState.isTrialActive -> palette.emeraldTint
                                subscriptionState.isTrialActive -> palette.amberTint
                                else -> palette.cardSurface
                            }
                            val badgeFg = when {
                                subscriptionState.isActive && !subscriptionState.isTrialActive -> palette.emerald
                                subscriptionState.isTrialActive -> palette.amber
                                else -> palette.textSecondary
                            }
                            Surface(
                                color = badgeBg,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = badgeLabel,
                                    fontFamily = PlusJakartaFontFamily,
                                    color = badgeFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        val locState by LocationService.globalLocationState.collectAsState()
                        val gpsSubtitle = if (!isOnline) {
                            "Modo Pausado"
                        } else if (locState.isSafetyLockActive) {
                            "Trava ${String.format(Locale("pt", "BR"), "%.0f", locState.currentSpeedKmh)} km/h"
                        } else if (locState.isTracking) {
                            "GPS ±${String.format(Locale("pt", "BR"), "%.0f", locState.accuracyMeters.coerceAtLeast(1.0f))}m"
                        } else {
                            "GPS Pronto"
                        }
                        Text(
                            text = gpsSubtitle,
                            fontFamily = PlusJakartaFontFamily,
                            color = if (locState.isSafetyLockActive && isOnline) palette.danger else palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (locState.isSafetyLockActive && isOnline) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Ações do Topo (>= 48dp): Modo Sol, Voz, SOS, Conta/Configurações
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onToggleNightMode,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (isNightMode) palette.cardSurface else palette.amberTint)
                            .border(palette.borderWidth, palette.border, CircleShape)
                            .testTag("sunlight_mode_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isNightMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = if (isNightMode) "Ativar Modo Sol Alto Contraste" else "Ativar Modo Noturno",
                            tint = if (isNightMode) palette.amber else palette.textPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    IconButton(
                        onClick = onToggleVoice,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(palette.cardSurface)
                            .border(palette.borderWidth, palette.border, CircleShape)
                            .testTag("voice_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (isVoiceActive) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                            contentDescription = if (isVoiceActive) "Silenciar Voz" else "Ativar Voz",
                            tint = if (isVoiceActive) palette.emerald else palette.textMuted,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    IconButton(
                        onClick = onOpenEmergency,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(palette.cardSurface)
                            .border(palette.borderWidth, palette.border, CircleShape)
                            .testTag("emergency_sos_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "SOS Emergência",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    IconButton(
                        onClick = onOpenAccount,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(palette.cardSurface)
                            .border(palette.borderWidth, palette.border, CircleShape)
                            .testTag("open_account_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Person,
                            contentDescription = "Conta e Configurações",
                            tint = palette.textPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            val toggleBgColor by animateColorAsState(
                targetValue = if (isOnline) palette.emerald else palette.toggleOfflineBg,
                animationSpec = tween(250),
                label = "onlineToggleColor"
            )
            val toggleFgColor = if (isOnline) palette.onPrimaryAction else Color.White

            Surface(
                onClick = onToggleOnline,
                color = toggleBgColor,
                shape = RoundedCornerShape(14.dp),
                border = if (!palette.isNight) BorderStroke(1.5.dp, palette.border) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("driver_online_toggle_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(toggleFgColor)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = if (isOnline) "VOCÊ ESTÁ ONLINE" else "VOCÊ ESTÁ OFFLINE",
                            fontFamily = PlusJakartaFontFamily,
                            color = toggleFgColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.6.sp
                        )
                    }

                    Text(
                        text = if (isOnline) "Toque para Pausar" else "Toque para Conectar",
                        fontFamily = PlusJakartaFontFamily,
                        color = toggleFgColor.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// ABA 1: RADAR COCKPIT (SEM BANNERS DUPLICADOS + FCM VIVO + FILTROS R$/KM)
// -----------------------------------------------------------------------------
@Composable
private fun StartupCockpitTab(
    isOnline: Boolean,
    permissionStatus: CockpitPermissionStatus,
    onPermissionsUpdated: (CockpitPermissionStatus) -> Unit,
    onOpenGuidedOnboarding: () -> Unit,
    topHeroCombo: MergedDeliveryCombo?,
    onAcceptHeroCombo: (MergedDeliveryCombo) -> Unit,
    onDismissHeroCombo: (MergedDeliveryCombo) -> Unit,
    onOpenAllMerges: () -> Unit,
    todayEarnings: Double,
    dailyGoalBrl: Double,
    completedTrips: Int,
    onlineHours: String,
    ratePerKm: Double,
    minGainPerKm: Float,
    hideBelowThreshold: Boolean,
    offers: List<StartupOffer>,
    totalUnfilteredCount: Int,
    onOpenFilters: () -> Unit,
    onAcceptFcmOffer: (RadarOffer) -> Unit,
    onAcceptOffer: (StartupOffer) -> Unit,
    onDeclineOffer: (StartupOffer) -> Unit,
    onSimulateNewOffer: () -> Unit
) {
    val palette = LocalCockpitPalette.current
    val context = LocalContext.current
    val manualScope = rememberCoroutineScope()
    var showManualDestDialog by remember { mutableStateOf(false) }
    var manualAddressText by remember { mutableStateOf("") }
    var isConfirmingManualDest by remember { mutableStateOf(false) }

    if (showManualDestDialog) {
        AlertDialog(
            onDismissRequest = { if (!isConfirmingManualDest) showManualDestDialog = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Confirmar destino desta entrega",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                OutlinedTextField(
                    value = manualAddressText,
                    onValueChange = { manualAddressText = it },
                    label = { Text("Endereço de destino (somente parado)") },
                    singleLine = true,
                    enabled = !isConfirmingManualDest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_destination_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isConfirmingManualDest) return@Button
                        isConfirmingManualDest = true
                        val addr = manualAddressText
                        manualScope.launch {
                            val res = withContext(Dispatchers.IO) {
                                RouteLiveBridge.confirmManualDestination(context, addr)
                            }
                            isConfirmingManualDest = false
                            when (res) {
                                is ManualRouteEntry.Result.Ok -> {
                                    showManualDestDialog = false
                                    Toast.makeText(context, "Destino confirmado na rota ativa.", Toast.LENGTH_SHORT).show()
                                }
                                is ManualRouteEntry.Result.Refused -> {
                                    Toast.makeText(context, res.reason, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    enabled = !isConfirmingManualDest,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.emerald,
                        contentColor = palette.onPrimaryAction
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("manual_destination_confirm_button")
                ) {
                    Text(if (isConfirmingManualDest) "Confirmando..." else "Confirmar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showManualDestDialog = false },
                    enabled = !isConfirmingManualDest,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Cancelar", color = palette.textSecondary)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 14.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 0. Alertas em Tempo Real do FCM (Blitz, Mesclagem Push, Oferta Push)
        item {
            FcmRealtimeOfferAlertCard(onAcceptOffer = onAcceptFcmOffer)
        }

        // 0.2 Veredito do Radar (MESCLAR/ACEITAR/RECUSAR) — só informa, não aceita nada
        item { MergeVerdictBanner() }

        // 0.3 Entrada manual assistida do destino da entrega ativa (E1)
        item {
            OutlinedButton(
                onClick = {
                    manualAddressText = RouteLiveBridge.suggestion().orEmpty()
                    showManualDestDialog = true
                },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(palette.borderWidth, palette.emerald),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.emerald),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("confirm_manual_destination_button")
            ) {
                Text(
                    text = "Confirmar destino desta entrega",
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 0.5 CARD-HERÓI DE MESCLAGEM DIRETO NA HOME (Fase 3: Mesclagem comanda o Radar)
        if (topHeroCombo != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Melhor Mesclagem Agora",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        TextButton(
                            onClick = onOpenAllMerges,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Ver todas",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.emerald,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    HeroMergeDecisionCard(
                        combo = topHeroCombo,
                        position = 1,
                        onAcceptCombo = { onAcceptHeroCombo(topHeroCombo) },
                        onDismissCombo = { onDismissHeroCombo(topHeroCombo) }
                    )
                }
            }
        }

        // 1. Resumo Financeiro Compacto no Topo
        item {
            StartupDailySummaryCard(
                todayEarnings = todayEarnings,
                dailyGoalBrl = dailyGoalBrl,
                completedTrips = completedTrips,
                onlineHours = onlineHours,
                ratePerKm = ratePerKm
            )
        }

        // 2. Barramento dos 4 Apps com Status Real (Online + Permissões de Captura)
        item {
            StartupMultiAppStatusBar(
                isOnline = isOnline,
                permissionStatus = permissionStatus
            )
        }

        // 2.5 Assistente Rápido de Permissões Essenciais
        item {
            StartupPermissionsReadinessCard(
                onPermissionsUpdated = onPermissionsUpdated,
                onOpenGuidedOnboarding = onOpenGuidedOnboarding
            )
        }

        // 3. Cabeçalho de Chamadas + Filtro Ativo (+ Debug Simulador apenas em DEBUG)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Chamadas",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = palette.cardSurface,
                        shape = CircleShape,
                        border = BorderStroke(palette.borderWidth, palette.border)
                    ) {
                        Text(
                            text = "${offers.size}",
                            fontFamily = JetBrainsMonoFontFamily,
                            color = palette.emerald,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = onOpenFilters,
                        color = if (hideBelowThreshold) palette.emeraldTint else palette.surface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            palette.borderWidth,
                            if (hideBelowThreshold) palette.emerald else palette.border
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("filter_cockpit_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Configurar Filtros de Rentabilidade",
                                tint = palette.emerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = String.format(Locale("pt", "BR"), "≥ R$ %.1f/km", minGainPerKm),
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (RadarAppConstants.isSimulationEnabled) {
                        OutlinedButton(
                            onClick = onSimulateNewOffer,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("simulate_offer_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Simular Nova Oferta (Debug)",
                                tint = palette.emerald,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // 4. Lista de Ofertas Interceptadas
        if (offers.isEmpty()) {
            item {
                StartupEmptyStateCard(
                    isOnline = isOnline,
                    hiddenByFilterCount = if (hideBelowThreshold) totalUnfilteredCount else 0,
                    onOpenFilters = onOpenFilters,
                    onSimulate = onSimulateNewOffer
                )
            }
        } else {
            items(offers, key = { it.id }) { offer ->
                StartupDeliveryOfferCard(
                    offer = offer,
                    minGainPerKm = minGainPerKm,
                    activePoolCount = offers.size,
                    onAccept = { onAcceptOffer(offer) },
                    onDecline = { onDeclineOffer(offer) }
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------
// CARD DE RESUMO FINANCEIRO (GANHOS DE HOJE)
// -----------------------------------------------------------------------------
@Composable
private fun StartupDailySummaryCard(
    todayEarnings: Double,
    dailyGoalBrl: Double,
    completedTrips: Int,
    onlineHours: String,
    ratePerKm: Double
) {
    val palette = LocalCockpitPalette.current

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("earnings_summary_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(palette.borderWidth, palette.border),
        elevation = CardDefaults.cardElevation(defaultElevation = if (palette.isNight) 2.dp else 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "GANHO DE HOJE",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                val safeGoal = dailyGoalBrl.coerceAtLeast(1.0)
                val goalPct = ((todayEarnings / safeGoal) * 100.0).toInt().coerceIn(0, 999)
                Surface(
                    color = palette.emeraldTint,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (completedTrips == 0) "Meta R$ ${safeGoal.toInt()}" else "Meta $goalPct%",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.emerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = String.format(Locale("pt", "BR"), "R$ %.2f", todayEarnings),
                color = palette.textPrimary,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = JetBrainsMonoFontFamily
            )

            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = palette.border.copy(alpha = 0.4f), thickness = 1.dp)
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                StartupMetricItem(
                    label = "Entregas",
                    value = "$completedTrips",
                    icon = Icons.Default.CheckCircle
                )
                StartupMetricItem(
                    label = "Tempo Online",
                    value = onlineHours,
                    icon = Icons.Default.Schedule
                )
                StartupMetricItem(
                    label = "Média / km",
                    value = String.format(Locale("pt", "BR"), "R$ %.2f", ratePerKm),
                    icon = Icons.Default.Speed
                )
            }
        }
    }
}

@Composable
private fun StartupMetricItem(
    label: String,
    value: String,
    icon: ImageVector
) {
    val palette = LocalCockpitPalette.current

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(palette.cardSurface),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Column {
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = label,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 11.sp
            )
        }
    }
}

// -----------------------------------------------------------------------------
// STATUS REAL DOS 4 APPS MONITORADOS (REFLETE ONLINE + PERMISSÕES)
// -----------------------------------------------------------------------------
@Composable
private fun StartupMultiAppStatusBar(
    isOnline: Boolean,
    permissionStatus: CockpitPermissionStatus
) {
    val palette = LocalCockpitPalette.current
    val context = LocalContext.current
    val captureReady = permissionStatus.hasNotificationListener || permissionStatus.hasAccessibility
    // Ponto por app a partir do estado real: instalado no aparelho + selecionado
    // pelo usuario (MonitoredApps). App nao instalado ou desligado = ponto apagado;
    // verde so com Radar online e leitura pronta (permissao concedida).
    fun appDotColor(family: MonitoredApps.Family): Color {
        val installed = family.packages.any { pkg ->
            try {
                context.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        }
        val selected = MonitoredApps.isEnabled(context, family)
        return when {
            !isOnline -> palette.textMuted
            !installed || !selected -> palette.textMuted
            captureReady -> palette.emerald
            else -> palette.amber
        }
    }
    val statusHeaderLabel = when {
        !isOnline -> "MONITORAMENTO PAUSADO"
        captureReady -> "MONITORAMENTO ATIVO"
        else -> "LEITURA DE APPS PENDENTE DE PERMISSÃO"
    }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(palette.borderWidth, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = statusHeaderLabel,
                fontFamily = PlusJakartaFontFamily,
                color = if (!isOnline) palette.textMuted else if (captureReady) palette.textSecondary else palette.amber,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.5.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // LISTA DE EXIBICAO da fileira: separada das familias monitoradas
                // (MonitoredApps.Family). A Keeta aparece aqui como "em breve"
                // (ordem do dono 29/12) SEM ponto de monitoramento e SEM entrar
                // em MonitoredApps.Family — a leitura dela ainda nao existe.
                // Quando o leitor da Keeta existir e provar leitura, ela ganha
                // uma Family propria e troca este chip pelo badge com ponto.
                StartupAppBadge(name = "iFood", accentColor = RadarTextMuted, dotColor = appDotColor(MonitoredApps.Family.IFOOD))
                StartupAppBadge(name = "99", accentColor = RadarAmber, dotColor = appDotColor(MonitoredApps.Family.NOVE_NOVE))
                StartupAppBadge(name = "Uber", accentColor = palette.textPrimary, dotColor = appDotColor(MonitoredApps.Family.UBER))
                StartupAppBadge(name = "Rappi", accentColor = RadarTextMuted, dotColor = appDotColor(MonitoredApps.Family.RAPPI))
                StartupComingSoonAppBadge(name = "Keeta")
            }
        }
    }
}

/**
 * Chip de app AINDA SEM LEITURA (hoje: Keeta). Visivel na fileira com o selo
 * "EM BREVE", propositalmente SEM o ponto de status dos apps monitorados:
 * ponto aqui significaria leitura acontecendo, e ela nao acontece.
 */
@Composable
private fun StartupComingSoonAppBadge(name: String) {
    val palette = LocalCockpitPalette.current

    Surface(
        color = palette.cardSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, palette.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = name,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "EM BREVE",
                fontFamily = PlusJakartaFontFamily,
                color = palette.amber,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.5.sp
            )
        }
    }
}

@Composable
private fun StartupAppBadge(name: String, accentColor: Color, dotColor: Color) {
    val palette = LocalCockpitPalette.current

    Surface(
        color = palette.cardSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = name,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// -----------------------------------------------------------------------------
// CARD DE CORRIDA (BOTÕES LUVA 56dp + BADGE R$/KM DE LEITURA PERIFÉRICA)
// -----------------------------------------------------------------------------
data class StartupOffer(
    val id: String,
    val appName: String,
    val appColor: Color,
    val restaurant: String,
    val pickupAddress: String,
    val destinationAddress: String,
    val payout: Double,
    val distanceKm: Double,
    val estimatedMinutes: Int,
    val ratePerKm: Double,
    val isChained: Boolean = false,
    val chainedBonus: Double = 0.0,
    val surgeActive: Boolean = false
)

@Composable
private fun StartupDeliveryOfferCard(
    offer: StartupOffer,
    minGainPerKm: Float,
    activePoolCount: Int = 1,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val palette = LocalCockpitPalette.current
    val meetsTarget = offer.ratePerKm >= minGainPerKm
    val rateColor = if (meetsTarget) palette.emerald else palette.amber
    val rateTint = if (meetsTarget) palette.emeraldTint else palette.amberTint
    val smartWaitHint = remember(offer.ratePerKm, minGainPerKm, activePoolCount) {
        SmartMergeIntelligenceManager.evaluateSmartWaitForSingleOffer(
            ratePerKm = offer.ratePerKm,
            minDesiredRatePerKm = minGainPerKm.toDouble(),
            activePoolCount = activePoolCount
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("delivery_offer_card_${offer.id}"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(
            if (offer.isChained || !palette.isNight) 2.dp else 1.dp,
            if (offer.isChained) palette.emerald else palette.border
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // Cabeçalho: App de Origem + Valor & R$/km em destaque absoluto
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val badgeBg =
                        if (offer.appName.contains("Uber", true)) palette.uberBadgeBg else offer.appColor
                    val badgeFg =
                        if (offer.appName.contains("99", true)) Color.Black else Color.White

                    Surface(
                        color = badgeBg,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = offer.appName,
                            color = badgeFg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }

                    if (offer.surgeActive) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = palette.amberTint,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "Tarifa Alta",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.amber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = String.format(Locale("pt", "BR"), "R$ %.2f", offer.payout),
                        color = palette.emerald,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = JetBrainsMonoFontFamily
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Surface(
                        color = rateTint,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, rateColor.copy(alpha = 0.8f))
                    ) {
                        Text(
                            text = String.format(Locale("pt", "BR"), "R$ %.2f/km", offer.ratePerKm),
                            color = rateColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = JetBrainsMonoFontFamily,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (offer.isChained) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = palette.emeraldTint,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.emerald.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Compatível para mesclagem: +R$ ${String.format(Locale("pt", "BR"), "%.2f", offer.chainedBonus)} no mesmo caminho",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.emerald,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (smartWaitHint.shouldSuggestWait) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    color = palette.amberTint,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, palette.amber.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = smartWaitHint.headline,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.amber,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = smartWaitHint.detail,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Timeline Coleta -> Entrega
            Row(modifier = Modifier.fillMaxWidth()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(palette.emerald)
                    )
                    Box(
                        modifier = Modifier
                            .width(2.dp)
                            .height(34.dp)
                            .background(palette.border.copy(alpha = 0.6f))
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(palette.danger)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = offer.restaurant,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = offer.pickupAddress,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Destino do Cliente",
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = offer.destinationAddress,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Distância & Tempo
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.cardSurface, RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Distância total: ${offer.distanceKm} km",
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "~${offer.estimatedMinutes} minutos",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Botões Padrão Luva (56.dp): Recusar à esquerda, Aceitar gigante na zona do polegar direito
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDecline,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.danger),
                    border = BorderStroke(1.5.dp, palette.danger.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .testTag("decline_offer_button_${offer.id}")
                ) {
                    Text(
                        text = "Recusar",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Button(
                    onClick = onAccept,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.emerald,
                        contentColor = palette.onPrimaryAction
                    ),
                    modifier = Modifier
                        .weight(2.2f)
                        .height(56.dp)
                        .testTag("accept_offer_button_${offer.id}")
                ) {
                    Text(
                        text = "ACEITAR ENTREGA",
                        fontFamily = PlusJakartaFontFamily,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.5.sp
                    )
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// ESTADO VAZIO (INCLUI AVISO QUANDO OFERTAS ESTÃO OCULTAS PELO FILTRO)
// -----------------------------------------------------------------------------
@Composable
private fun StartupEmptyStateCard(
    isOnline: Boolean,
    hiddenByFilterCount: Int,
    onOpenFilters: () -> Unit,
    onSimulate: () -> Unit
) {
    val palette = LocalCockpitPalette.current

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(palette.borderWidth, palette.border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(palette.emeraldTint),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (hiddenByFilterCount > 0) Icons.Default.Shield else Icons.Default.Radar,
                    contentDescription = null,
                    tint = palette.emerald,
                    modifier = Modifier.size(28.dp)
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = when {
                    hiddenByFilterCount > 0 -> "$hiddenByFilterCount oferta(s) abaixo do seu piso"
                    isOnline -> "Buscando entregas que combinam"
                    else -> "Radar em Pausa"
                },
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = when {
                    hiddenByFilterCount > 0 -> "Seu filtro automático está protegendo o R$/km. Toque em Filtros se quiser ajustar."
                    isOnline -> "Fique online nos seus apps de entrega — iFood, 99 e Uber ligados, o Radar acompanha as ofertas que chegarem neles. Keeta: em breve. Pode deixar em segundo plano: o Radar avisa aqui e por áudio."
                    else -> "Ative o botão online acima para começar a monitorar as chamadas."
                },
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hiddenByFilterCount > 0) {
                    OutlinedButton(
                        onClick = onOpenFilters,
                        border = BorderStroke(palette.borderWidth, palette.emerald),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Ajustar Filtros", fontFamily = PlusJakartaFontFamily, color = palette.emerald, fontWeight = FontWeight.Bold)
                    }
                }
                if (RadarAppConstants.isSimulationEnabled) {
                    Button(
                        onClick = onSimulate,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = palette.cardSurface),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Simular (Debug)", fontFamily = PlusJakartaFontFamily, color = palette.emerald, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// MODAL SHEET: FILTROS DE RENTABILIDADE R$/KM + MODO SÓ-MESCLAGEM
// -----------------------------------------------------------------------------
@Composable
private fun ProfitabilityFiltersSheetContent(
    minGainPerKm: Float,
    onMinGainChange: (Float) -> Unit,
    minOfferValue: Float,
    onMinOfferValueChange: (Float) -> Unit,
    hideBelowThreshold: Boolean,
    onToggleHideBelow: (Boolean) -> Unit,
    mergeOnlyEnabled: Boolean,
    onToggleMergeOnly: (Boolean) -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalCockpitPalette.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Filtros de Rentabilidade",
            fontFamily = PlusJakartaFontFamily,
            color = palette.textPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold
        )
        Text(
            text = "Defina seu piso mínimo de R$/km para priorizar entregas e mesclagens que valem a pena.",
            fontFamily = PlusJakartaFontFamily,
            color = palette.textSecondary,
            fontSize = 12.5.sp
        )

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = palette.cardSurface),
            border = BorderStroke(palette.borderWidth, palette.border)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Ganho Mínimo por Km", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                    Text(
                        text = String.format(Locale("pt", "BR"), "R$ %.2f / km", minGainPerKm),
                        fontFamily = JetBrainsMonoFontFamily,
                        color = palette.emerald,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Slider(
                    value = minGainPerKm,
                    onValueChange = onMinGainChange,
                    valueRange = 2.0f..10.0f,
                    steps = 15,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.emerald,
                        activeTrackColor = palette.emerald
                    )
                )

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Valor Mínimo da Entrega", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary, fontWeight = FontWeight.Bold)
                    Text(
                        text = String.format(Locale("pt", "BR"), "R$ %.2f", minOfferValue),
                        fontFamily = JetBrainsMonoFontFamily,
                        color = palette.emerald,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                Slider(
                    value = minOfferValue,
                    onValueChange = onMinOfferValueChange,
                    valueRange = 8.0f..40.0f,
                    steps = 15,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.emerald,
                        activeTrackColor = palette.emerald
                    )
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.cardSurface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Ocultar entregas abaixo do piso", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Mostra apenas chamadas que batem seu R$/km.", fontFamily = PlusJakartaFontFamily, color = palette.textSecondary, fontSize = 11.5.sp)
            }
            Switch(
                checked = hideBelowThreshold,
                onCheckedChange = onToggleHideBelow,
                colors = SwitchDefaults.colors(checkedThumbColor = palette.onPrimaryAction, checkedTrackColor = palette.emerald)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(palette.cardSurface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text("Modo só-mesclagem", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text("Destaca apenas combinações que cumprem seu piso e desvio máximo.", fontFamily = PlusJakartaFontFamily, color = palette.textSecondary, fontSize = 11.5.sp)
            }
            Switch(
                checked = mergeOnlyEnabled,
                onCheckedChange = onToggleMergeOnly,
                colors = SwitchDefaults.colors(checkedThumbColor = palette.onPrimaryAction, checkedTrackColor = palette.emerald)
            )
        }

        Button(
            onClick = onClose,
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.emerald,
                contentColor = palette.onPrimaryAction
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            Text("Aplicar Filtros", fontFamily = PlusJakartaFontFamily, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
        }
    }
}

// -----------------------------------------------------------------------------
// ABA 2: MESCLAGENS & ROTAS TÁTICAS
// -----------------------------------------------------------------------------
@Composable
private fun StartupCombosTab(
    onComboAccepted: (MergedDeliveryCombo) -> Unit,
    onComboDeclined: () -> Unit,
    focusedComboId: String? = null,
    onQuickMergeAction: (MergedDeliveryCombo, MergeCardAction) -> Unit = { _, _ -> },
    onClearComboFocus: () -> Unit = {}
) {
    val palette = LocalCockpitPalette.current
    val tabContext = LocalContext.current
    val tabPoolEngine = remember { DeepOrderPoolMergingEngine.getInstance(tabContext) }
    val tabRankedCombos by tabPoolEngine.rankedCombos.collectAsState()
    val focusedCombo = focusedComboId?.let { id -> tabRankedCombos.firstOrNull { it.id == id } }

    // Coreografia de aceite: o cartão do alerta mostra a espera enquanto o
    // aceite no app alvo não é confirmado pela leitura (relê a cada retorno).
    var acceptSnapshot by remember { mutableStateOf(MergeAcceptSession.snapshot(tabContext)) }
    val tabLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(tabLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                acceptSnapshot = MergeAcceptSession.snapshot(tabContext)
            }
        }
        tabLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { tabLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            // Fase 2: fluxo "Pausar outros apps" no topo enquanto houver sessao ativa.
            PauseOtherAppsSection()
        }

        if (focusedComboId != null) {
            item {
                if (focusedCombo != null) {
                    // Cartão de decisão do alerta (deep link): a mesclagem
                    // específica, com os 3 botões de 1 toque.
                    MergeQuickDecisionCard(
                        combo = focusedCombo,
                        onAction = { action -> onQuickMergeAction(focusedCombo, action) },
                        modifier = Modifier.testTag("merge_quick_focused_card"),
                        awaitingAccept = acceptSnapshot.pending?.comboId == focusedCombo.id,
                        targetAppName = focusedCombo.secondaryOffer.appName
                    )
                } else {
                    // O combo do alerta saiu do ranking (expirou/foi resolvido):
                    // avisa e deixa limpar o foco com 1 toque, sem caça.
                    Surface(
                        color = palette.surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(palette.borderWidth, palette.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("merge_quick_focus_missing")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "A mesclagem do alerta não está mais disponível.",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Ela expirou ou já foi resolvida. As mesclagens atuais estão logo abaixo.",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                            OutlinedButton(
                                onClick = onClearComboFocus,
                                border = BorderStroke(palette.borderWidth, palette.border),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(
                                    text = "Ok, ver as atuais",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textPrimary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            DeepOrderPoolCockpitCard(
                onComboAccepted = onComboAccepted,
                onComboDeclined = onComboDeclined
            )
        }

        item {
            Surface(
                color = palette.surface,
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(palette.borderWidth, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Lightbulb,
                        contentDescription = null,
                        tint = palette.amber,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "Como a mesclagem protege sua nota",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Priorize combinações no mesmo corredor com baixo desvio e lembre de pausar os outros apps após aceitar.",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------
// ABA 3: FINANÇAS, RELATÓRIO DO TURNO & PLANO PRO
// -----------------------------------------------------------------------------
@Composable
private fun StartupFinanceAndProTab(
    shiftData: StartupShiftData,
    subscriptionState: SubscriptionState,
    onResetShift: () -> Unit,
    onOpenCheckout: () -> Unit
) {
    val palette = LocalCockpitPalette.current
    val context = LocalContext.current
    val tabCoroutineScope = rememberCoroutineScope()
    var isStartingTrial by remember { mutableStateOf(false) }
    var showTrialWhatsAppDialog by remember { mutableStateOf(false) }

    val todayEarnings = shiftData.earningsBrl
    val historyItems = shiftData.history
    val fuelCostEstimate = shiftData.estimatedFuelCostBrl
    val netProfitReal = shiftData.estimatedNetProfitBrl
    val dailyGoal = shiftData.dailyGoalBrl.coerceAtLeast(1.0)

    if (showTrialWhatsAppDialog) {
        TrialOptionalWhatsAppDialog(
            isLoading = isStartingTrial,
            onDismiss = { showTrialWhatsAppDialog = false },
            onConfirmStartTrial = { optionalPhone ->
                if (isStartingTrial) return@TrialOptionalWhatsAppDialog
                isStartingTrial = true
                tabCoroutineScope.launch {
                    val result = SubscriptionManager.startSevenDayTrialWithServer(
                        context = context,
                        optionalPhone = optionalPhone
                    )
                    isStartingTrial = false
                    showTrialWhatsAppDialog = false
                    result.onSuccess { okMsg ->
                        HapticFeedbackHelper.vibrateSuccess(context)
                        Toast.makeText(context, okMsg, Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        HapticFeedbackHelper.vibrateDecline(context)
                        Toast.makeText(
                            context,
                            err.message ?: "Este aparelho ou conta já utilizou o teste grátis.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            StartupProFeatureBanner(
                subscriptionState = subscriptionState,
                onUpgrade = onOpenCheckout,
                onStartTrial = {
                    if (isStartingTrial) return@StartupProFeatureBanner
                    showTrialWhatsAppDialog = true
                }
            )
        }

        // Card 1: Faturamento e Lucro Líquido Estimado (baseado na distância real do turno)
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                border = BorderStroke(palette.borderWidth, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "FATURAMENTO & LUCRO ESTIMADO",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        TextButton(
                            onClick = onResetShift,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = "Zerar Turno",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Text(
                        text = String.format(Locale("pt", "BR"), "R$ %.2f", todayEarnings),
                        color = palette.textPrimary,
                        fontSize = 32.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = JetBrainsMonoFontFamily
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Lucro Líquido (estimativa)", fontFamily = PlusJakartaFontFamily, color = palette.textSecondary, fontSize = 11.5.sp)
                            Text(
                                String.format(Locale("pt", "BR"), "R$ %.2f", netProfitReal),
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.emerald,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = String.format(Locale("pt", "BR"), "Combustível (%.1f km est.)", shiftData.distanceKm),
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textSecondary,
                                fontSize = 11.5.sp
                            )
                            Text(
                                String.format(Locale("pt", "BR"), "-R$ %.2f", fuelCostEstimate),
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.danger,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = palette.border.copy(alpha = 0.4f), thickness = 1.dp)
                    Spacer(modifier = Modifier.height(14.dp))

                    Text(
                        text = String.format(
                            Locale("pt", "BR"),
                            "Meta Diária: R$ %.2f de R$ %.0f",
                            todayEarnings,
                            dailyGoal
                        ),
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { (todayEarnings / dailyGoal).toFloat().coerceIn(0f, 1f) },
                        color = palette.emerald,
                        trackColor = palette.cardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = String.format(
                            Locale("pt", "BR"),
                            "Premissa: R$ %.2f/km de combustível estimado. Ajuste sua meta no menu Conta.",
                            RadarAppConstants.ESTIMATED_FUEL_COST_PER_KM_BRL
                        ),
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Card 2: Relatório do Turno (Fase 3 — Mesclagens, Voltas evitadas, Recusas)
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                border = BorderStroke(palette.borderWidth, palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shift_report_card")
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "RELATÓRIO DO TURNO",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ShiftReportStatTile(
                            label = "Mesclagens aceitas",
                            value = "${shiftData.mergedCount}",
                            accent = palette.emerald,
                            modifier = Modifier.weight(1f)
                        )
                        ShiftReportStatTile(
                            label = "Voltas vazias evitadas",
                            value = "${shiftData.returnTripsSavedCount}",
                            accent = palette.amber,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ShiftReportStatTile(
                            label = "Distância estimada",
                            value = String.format(Locale("pt", "BR"), "%.1f km", shiftData.distanceKm),
                            accent = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        ShiftReportStatTile(
                            label = "Ofertas recusadas",
                            value = "${shiftData.declinedCount}",
                            accent = palette.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "Histórico de Entregas de Hoje (${historyItems.size})",
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }

        if (historyItems.isEmpty()) {
            item {
                Surface(
                    color = palette.surface,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Nenhuma entrega registrada hoje ainda. Aceite entregas ou mesclagens na aba Radar para acompanhar seu turno.",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(historyItems) { item ->
                StartupHistoryDeliveryRow(item)
            }
        }
    }
}

@Composable
private fun ShiftReportStatTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalCockpitPalette.current
    Surface(
        color = palette.cardSurface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(palette.borderWidth, palette.border),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = value,
                fontFamily = JetBrainsMonoFontFamily,
                color = accent,
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = label,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 11.5.sp
            )
        }
    }
}

@Composable
private fun StartupProFeatureBanner(
    subscriptionState: SubscriptionState,
    onUpgrade: () -> Unit,
    onStartTrial: () -> Unit
) {
    val palette = LocalCockpitPalette.current
    val context = LocalContext.current
    val canStartTrial = !subscriptionState.isActive && !SubscriptionManager.hasUsedTrial(context)

    Surface(
        onClick = onUpgrade,
        color = palette.cardSurface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.5.dp,
            if (subscriptionState.isActive) palette.emerald.copy(alpha = 0.8f) else palette.emerald.copy(alpha = 0.5f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("upgrade_pro_banner")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(palette.emeraldTint),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (subscriptionState.isActive) Icons.Default.Verified else Icons.Default.WorkspacePremium,
                        contentDescription = null,
                        tint = palette.emerald,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            subscriptionState.isActive && !subscriptionState.isTrialActive ->
                                "${subscriptionState.tier.title} Ativo"
                            subscriptionState.isTrialActive ->
                                "Teste Grátis PRO (${subscriptionState.trialDaysRemaining}d restantes)"
                            else -> "Acesso Completo ao Plano PRO"
                        },
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = when {
                            subscriptionState.isActive && !subscriptionState.isTrialActive ->
                                "Válido até ${subscriptionState.expiryDateFormatted} • Toque para ver planos"
                            subscriptionState.isTrialActive ->
                                "Todos os recursos liberados. Toque para assinar e manter o acesso."
                            else -> "Mesclagem multi-app, voz no capacete e filtro de R$/km."
                        },
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 11.5.sp
                    )
                }
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Abrir Planos PRO",
                    tint = palette.emerald
                )
            }
            if (canStartTrial) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onStartTrial,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.2.dp, palette.emerald),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text(
                        text = "Ativar 7 Dias Grátis Agora",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.emerald,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.5.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun StartupHistoryDeliveryRow(item: HistoryItem) {
    val palette = LocalCockpitPalette.current

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(palette.borderWidth, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = item.color,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = item.app.take(1),
                            color = if (item.color == RadarAmber) Color.Black else Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = item.restaurant,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.time} • ${item.distance}",
                        color = palette.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }

            Text(
                text = String.format(Locale("pt", "BR"), "+R$ %.2f", item.amount),
                color = palette.emerald,
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

data class HistoryItem(
    val app: String,
    val color: Color,
    val restaurant: String,
    val amount: Double,
    val time: String,
    val distance: String
)

// -----------------------------------------------------------------------------
// BARRA DE NAVEGAÇÃO INFERIOR (3 ABAS COM RESPEITO A WINDOW INSETS)
// -----------------------------------------------------------------------------
@Composable
private fun StartupBottomNavigationBar(
    currentTab: StartupTab,
    onSelectTab: (StartupTab) -> Unit
) {
    val palette = LocalCockpitPalette.current

    NavigationBar(
        containerColor = palette.surface,
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
    ) {
        StartupTab.values().forEach { tab ->
            val isSelected = currentTab == tab
            NavigationBarItem(
                selected = isSelected,
                onClick = { onSelectTab(tab) },
                modifier = Modifier.testTag("bottom_tab_${tab.name.lowercase()}"),
                icon = {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        modifier = Modifier.size(22.dp)
                    )
                },
                label = {
                    Text(
                        text = tab.label,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = palette.emerald,
                    selectedTextColor = palette.emerald,
                    unselectedIconColor = palette.textSecondary,
                    unselectedTextColor = palette.textSecondary,
                    indicatorColor = palette.emeraldTint
                )
            )
        }
    }
}
