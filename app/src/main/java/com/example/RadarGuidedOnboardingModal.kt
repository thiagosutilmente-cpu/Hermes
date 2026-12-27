package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

object RadarOnboardingPrefs {
    private const val PREFS = "radar_guided_onboarding_prefs"
    private const val KEY_COMPLETED = "guided_onboarding_completed"

    fun hasSeenOnboarding(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_COMPLETED, false)

    fun markOnboardingSeen(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_COMPLETED, true)
            .apply()
    }
}

/**
 * Onboarding Guiado de Permissões (Passo 1/5 até 5/5).
 *
 * Explica em linguagem simples por que cada permissão existe, o que o Radar faz
 * (e o que NÃO faz) e como desfazer, preservando integralmente o Prominent Disclosure
 * da Acessibilidade para conformidade com a Google Play.
 */
@Composable
fun RadarGuidedOnboardingModal(
    onDismiss: () -> Unit,
    onPermissionsUpdated: (CockpitPermissionStatus) -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var status by remember { mutableStateOf(readCockpitPermissionStatus(context)) }
    var checklistStatus by remember { mutableStateOf(readPermissionsChecklistStatus(context)) }
    var stepIndex by remember { mutableIntStateOf(0) } // 0..4 (5 etapas)
    var inChecklist by remember { mutableStateOf(false) } // revisao final: checklist vivo
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }
    var showRestrictedGuide by remember { mutableStateOf(false) }
    var guidePhase by remember { mutableStateOf(RestrictedGuidePhase.NEED_ALLOW_RESTRICTED) }
    var guideTarget by remember { mutableStateOf(RestrictedGuideTarget.ACCESSIBILITY) }

    val refreshStatus: () -> Unit = {
        val next = readCockpitPermissionStatus(context)
        status = next
        checklistStatus = readPermissionsChecklistStatus(context)
        onPermissionsUpdated(next)
        if (showRestrictedGuide) {
            // Retorno das Configuracoes: detecta sozinho o que mudou e continua de onde parou.
            val phase = RestrictedSettingsGuide.currentPhase(context)
            guidePhase = phase
            val guideDone = when (guideTarget) {
                RestrictedGuideTarget.ACCESSIBILITY -> phase == RestrictedGuidePhase.DONE
                RestrictedGuideTarget.NOTIFICATION_LISTENER -> next.hasNotificationListener
            }
            if (guideDone) {
                showRestrictedGuide = false
                if (guideTarget == RestrictedGuideTarget.ACCESSIBILITY && stepIndex == 3) stepIndex = 4
            }
        }
        if (next.hasLocation) {
            try {
                LocationForegroundService.start(context)
                RadarKeepAliveForegroundService.start(context)
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStatus() }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { refreshStatus() }

    // Microfone e dispositivos por perto (checklist): mesmo padrao dos demais launchers.
    val extraPermsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStatus() }

    // Leitura de notificacoes: se o Android bloqueou (configuracoes restritas), mostra o
    // cartao do destrave na hora em vez de mandar o usuario para uma chave cinza.
    val openNotificationListenerStep: () -> Unit = {
        val phase = RestrictedSettingsGuide.currentPhase(context)
        if (phase == RestrictedGuidePhase.NEED_ALLOW_RESTRICTED) {
            guideTarget = RestrictedGuideTarget.NOTIFICATION_LISTENER
            guidePhase = phase
            showRestrictedGuide = true
        } else {
            try {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                )
            } catch (_: Exception) {
                Toast.makeText(context, "Abra Configurações > Acesso a notificações.", Toast.LENGTH_LONG).show()
            }
        }
    }

    val openOverlaySettings: () -> Unit = {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(context, "Abra Configurações > Aparecer sobre outros apps.", Toast.LENGTH_LONG).show()
        }
    }

    data class OnboardingStepSpec(
        val title: String,
        val icon: ImageVector,
        val whyText: String,
        val privacyGuarantee: String,
        val isGranted: Boolean,
        val actionLabel: String,
        val onAction: () -> Unit
    )

    val steps = listOf(
        OnboardingStepSpec(
            title = "GPS em Tempo Real",
            icon = Icons.Default.GpsFixed,
            whyText = "Calcula seu ganho real por km, mede o desvio de uma mesclagem em metros e trava telas pesadas acima de 10 km/h.",
            privacyGuarantee = "Usado apenas enquanto o turno está ativo. Pode desativar quando quiser nas configurações do Android.",
            isGranted = status.hasLocation,
            actionLabel = "Permitir GPS",
            onAction = {
                locationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }
        ),
        OnboardingStepSpec(
            title = "Notificações do Turno",
            icon = Icons.Default.Notifications,
            whyText = "Mantém o monitoramento estável em segundo plano e exibe alertas de segurança sem interromper sua navegação.",
            privacyGuarantee = "Zero spam promocional. Você pode silenciar canais individuais a qualquer momento.",
            isGranted = status.hasPostNotifications,
            actionLabel = "Permitir Notificações",
            onAction = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    refreshStatus()
                }
            }
        ),
        OnboardingStepSpec(
            title = "Leitura de Ofertas (Notificações)",
            icon = Icons.Default.NotificationsActive,
            whyText = "Captura novas chamadas do iFood, 99, Uber e Rappi para avisar na hora quando duas entregas combinam no mesmo caminho.",
            privacyGuarantee = "Lê apenas alertas de aplicativos de entrega. Mensagens pessoais nunca são armazenadas.",
            isGranted = status.hasNotificationListener,
            actionLabel = "Ativar Leitura de Notificações",
            onAction = openNotificationListenerStep
        ),
        OnboardingStepSpec(
            title = "Acessibilidade (Somente Leitura)",
            icon = Icons.Default.AccessibilityNew,
            whyText = "Lê o valor em R$ e a distância em km exibidos na tela das ofertas para calcular mesclagens e abrir 2 apps lado a lado.",
            privacyGuarantee = "Somente leitura: o Radar NUNCA faz cliques automáticos nem aceita corridas sem você tocar ou falar.",
            isGranted = status.hasAccessibility,
            actionLabel = "Ler Aviso e Ativar",
            onAction = { showAccessibilityDisclosure = true }
        ),
        OnboardingStepSpec(
            title = "Bolha Flutuante (HUD)",
            icon = Icons.Default.Layers,
            whyText = "Mostra o ganho por km e o aviso de mesclagem sobre o app de entrega sem você precisar trocar de janela.",
            privacyGuarantee = "Você pode recolher para a borda ou ocultar a bolha com 1 toque.",
            isGranted = status.hasOverlay,
            actionLabel = "Ativar Bolha Flutuante",
            onAction = openOverlaySettings
        )
    )

    val currentStep = steps[stepIndex.coerceIn(0, steps.lastIndex)]

    Dialog(
        onDismissRequest = {
            RadarOnboardingPrefs.markOnboardingSeen(context)
            onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            // Sem isto, a janela do Dialog consome os insets e o
            // navigationBarsPadding() da coluna principal vale zero:
            // o rodape (botao Proximo passo) fica sob a barra de navegacao.
            // Em campo (Galaxy S25 FE, 25/12/2026) os insets DESTA janela
            // vieram zerados mesmo com decorFits=false; por isso a coluna
            // usa rememberEffectiveNavigationBarBottomPadding(), que cruza
            // o inset desta janela com o da janela da Activity (ver
            // SystemBarInsets.kt).
            decorFitsSystemWindows = false
        )
    ) {
        BackHandler {
            if (inChecklist) {
                inChecklist = false
            } else if (stepIndex > 0) {
                stepIndex -= 1
            } else {
                RadarOnboardingPrefs.markOnboardingSeen(context)
                onDismiss()
            }
        }

        // Prominent Disclosure oficial exigido para Acessibilidade
        if (showAccessibilityDisclosure) {
            AlertDialog(
                onDismissRequest = { showAccessibilityDisclosure = false },
                containerColor = palette.surface,
                title = {
                    Text(
                        text = "Acessibilidade (Somente Leitura)",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "O Radar Coordinator usa a Acessibilidade apenas para ler o valor em R$, a distância em km das chamadas na tela e abrir apps em tela dividida.\n\n" +
                                "Nenhum clique ou toque automático é feito nos apps de entrega.\n\n" +
                                "No Android 13+: se a opção aparecer bloqueada ('Configuração restrita'), toque abaixo em 'Abrir Info do App', toque nos 3 pontinhos (⋮) > Permitir configurações restritas e volte para ativar.",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.fromParts("package", context.packageName, null)
                                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                    )
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Abra Configurações > Aplicativos > Radar Coordinator.", Toast.LENGTH_LONG).show()
                                }
                            },
                            border = BorderStroke(palette.borderWidth, palette.amber),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                        ) {
                            Text(
                                text = "Abrir Info do App (⋮ Permitir Restritas)",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.amber,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showAccessibilityDisclosure = false },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Agora não", fontFamily = PlusJakartaFontFamily, color = palette.textSecondary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showAccessibilityDisclosure = false
                            guideTarget = RestrictedGuideTarget.ACCESSIBILITY
                            val phase = RestrictedSettingsGuide.currentPhase(context)
                            guidePhase = phase
                            when (phase) {
                                RestrictedGuidePhase.DONE -> if (stepIndex == 3) stepIndex = 4
                                RestrictedGuidePhase.NEED_ALLOW_RESTRICTED,
                                RestrictedGuidePhase.NEED_ENABLE_SERVICE -> showRestrictedGuide = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.emerald,
                            contentColor = palette.onPrimaryAction
                        ),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Continuar", fontFamily = PlusJakartaFontFamily, fontWeight = FontWeight.ExtraBold)
                    }
                }
            )
        }

        // Guia de Configuracoes Restritas: so orienta e abre as telas; toque e digital sao do usuario.
        if (showRestrictedGuide) {
            val allowStep = guidePhase == RestrictedGuidePhase.NEED_ALLOW_RESTRICTED
            AlertDialog(
                onDismissRequest = { showRestrictedGuide = false },
                containerColor = palette.surface,
                modifier = Modifier.testTag("restricted_settings_guide"),
                title = {
                    Text(
                        text = if (allowStep) {
                            if (guideTarget == RestrictedGuideTarget.NOTIFICATION_LISTENER) "O Android bloqueou o acesso às notificações"
                            else "O Android bloqueou a Acessibilidade"
                        } else {
                            if (guideTarget == RestrictedGuideTarget.NOTIFICATION_LISTENER) "Agora libere o acesso às notificações"
                            else "Agora ligue a Acessibilidade"
                        },
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    )
                },
                text = {
                    Text(
                        text = if (allowStep) {
                            "Como o app foi instalado fora da Play Store, o Android pede uma liberação sua (Configurações restritas). Faça assim:\n\n" +
                                "1. Toque no botão abaixo para abrir as informações do Radar Coordinator.\n" +
                                "2. Toque nos 3 pontinhos (⋮) no canto superior direito.\n" +
                                "3. Toque em \"Permitir configurações restritas\".\n" +
                                "4. Confirme com a sua digital (ou PIN).\n" +
                                "5. Volte para o Radar: eu detecto sozinho e continuo daqui."
                        } else if (guideTarget == RestrictedGuideTarget.NOTIFICATION_LISTENER) {
                            "Liberado! Falta só ligar o acesso:\n\n" +
                                "1. Toque no botão abaixo.\n" +
                                "2. Toque em Radar Coordinator e ligue a chave.\n" +
                                "3. Confirme o aviso do Android.\n" +
                                "4. Volte para o Radar: eu continuo daqui."
                        } else {
                            "Liberado! Falta só ligar o serviço:\n\n" +
                                "1. Toque no botão abaixo.\n" +
                                "2. Toque em Radar Copiloto (Somente Leitura) e ligue a chave.\n" +
                                "3. Confirme o aviso do Android.\n" +
                                "4. Volte para o Radar: eu continuo daqui."
                        },
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showRestrictedGuide = false },
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Agora não", fontFamily = PlusJakartaFontFamily, color = palette.textSecondary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val opened = when {
                                allowStep -> RestrictedSettingsGuide.openAppDetails(context)
                                guideTarget == RestrictedGuideTarget.NOTIFICATION_LISTENER -> {
                                    showRestrictedGuide = false
                                    openNotificationListenerStep()
                                    true
                                }
                                else -> RestrictedSettingsGuide.openAccessibilityService(context)
                            }
                            if (!opened) {
                                Toast.makeText(
                                    context,
                                    if (allowStep) "Abra Configurações > Aplicativos > Radar Coordinator." else "Abra Configurações > Acessibilidade.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.emerald,
                            contentColor = palette.onPrimaryAction
                        ),
                        modifier = Modifier.height(48.dp).testTag("restricted_guide_open_button")
                    ) {
                        Text(
                            text = if (allowStep) "Abrir Info do App"
                            else if (guideTarget == RestrictedGuideTarget.NOTIFICATION_LISTENER) "Abrir Acesso a Notificações"
                            else "Abrir Acessibilidade",
                            fontFamily = PlusJakartaFontFamily,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            )
        }

        Surface(
            color = palette.background,
            modifier = Modifier
                .fillMaxSize()
                .testTag("guided_onboarding_modal")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(bottom = rememberEffectiveNavigationBarBottomPadding())
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // Topo: Progresso + Fechar
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadarBrandLogoBadge(size = 36.dp, isOnline = true)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (inChecklist) "Revisão final" else "Passo ${stepIndex + 1} de ${steps.size}",
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.emerald,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Surface(
                            onClick = {
                                RadarOnboardingPrefs.markOnboardingSeen(context)
                                onDismiss()
                            },
                            shape = CircleShape,
                            color = palette.surface,
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("onboarding_skip_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Pular guia",
                                    tint = palette.textPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    LinearProgressIndicator(
                        progress = {
                            if (inChecklist) {
                                if (checklistStatus.totalCount == 0) 0f
                                else checklistStatus.grantedCount.toFloat() / checklistStatus.totalCount.toFloat()
                            } else {
                                (stepIndex + 1).toFloat() / steps.size.toFloat()
                            }
                        },
                        color = palette.emerald,
                        trackColor = palette.cardSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                }

                // Corpo central: etapas do passo a passo ou, no fim, o checklist vivo.
                if (inChecklist) {
                    PermissionsChecklistContent(
                        status = checklistStatus,
                        onAction = { id ->
                            when (id) {
                                ChecklistPermissionId.LOCATION -> locationLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                                ChecklistPermissionId.POST_NOTIFICATIONS -> {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        refreshStatus()
                                    }
                                }
                                ChecklistPermissionId.MICROPHONE -> extraPermsLauncher.launch(
                                    arrayOf(Manifest.permission.RECORD_AUDIO)
                                )
                                ChecklistPermissionId.NEARBY_DEVICES -> {
                                    val perms = nearbyDeclaredPermissions(context)
                                    if (perms.isNotEmpty()) {
                                        extraPermsLauncher.launch(perms.toTypedArray())
                                    }
                                }
                                ChecklistPermissionId.ACCESSIBILITY -> showAccessibilityDisclosure = true
                                ChecklistPermissionId.NOTIFICATION_LISTENER -> openNotificationListenerStep()
                                ChecklistPermissionId.OVERLAY -> openOverlaySettings()
                            }
                        },
                        onOpenAppDetails = { RestrictedSettingsGuide.openAppDetails(context) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                Card(
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = palette.surface),
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 520.dp)
                        .align(Alignment.CenterHorizontally)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            color = if (currentStep.isGranted) palette.emeraldTint else palette.cardSurface,
                            shape = CircleShape,
                            modifier = Modifier.size(64.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (currentStep.isGranted) Icons.Default.CheckCircle else currentStep.icon,
                                    contentDescription = currentStep.title,
                                    tint = palette.emerald,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        }

                        Text(
                            text = currentStep.title,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = currentStep.whyText,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            textAlign = TextAlign.Center
                        )

                        Surface(
                            color = palette.cardSurface,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = currentStep.privacyGuarantee,
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(12.dp)
                            )
                        }

                        if (currentStep.isGranted) {
                            Surface(
                                color = palette.emeraldTint,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        tint = palette.emerald,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Permissão já ativada!",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.emerald,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        } else {
                            Button(
                                onClick = currentStep.onAction,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.emerald,
                                    contentColor = palette.onPrimaryAction
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("onboarding_action_button")
                            ) {
                                Text(
                                    text = currentStep.actionLabel,
                                    fontFamily = PlusJakartaFontFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
                }

                // Rodapé: Anterior / Próximo ou Concluir
                if (inChecklist) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { inChecklist = false },
                                border = BorderStroke(palette.borderWidth, palette.border),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                            ) {
                                Text(
                                    text = "Voltar",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Button(
                                onClick = {
                                    RadarOnboardingPrefs.markOnboardingSeen(context)
                                    onDismiss()
                                },
                                enabled = checklistStatus.essentialsReady,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.emerald,
                                    contentColor = palette.onPrimaryAction
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1.4f)
                                    .height(52.dp)
                                    .testTag("checklist_finish_button")
                            ) {
                                Text(
                                    text = "Concluir e ir pro Radar",
                                    fontFamily = PlusJakartaFontFamily,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                        if (!checklistStatus.essentialsReady) {
                            Text(
                                text = "Faltam os acessos essenciais: leitura de telas, acesso às notificações e bolha.",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedButton(
                                onClick = {
                                    RadarOnboardingPrefs.markOnboardingSeen(context)
                                    onDismiss()
                                },
                                border = BorderStroke(palette.borderWidth, palette.border),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .testTag("checklist_finish_anyway_button")
                            ) {
                                Text(
                                    text = "Concluir mesmo assim",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                        ProblemReportButton()
                    }
                } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (stepIndex > 0) {
                        OutlinedButton(
                            onClick = { stepIndex -= 1 },
                            border = BorderStroke(palette.borderWidth, palette.border),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(52.dp)
                        ) {
                            Text(
                                text = "Anterior",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (stepIndex < steps.lastIndex) {
                                stepIndex += 1
                            } else {
                                inChecklist = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (currentStep.isGranted || stepIndex == steps.lastIndex) palette.emerald else palette.surface,
                            contentColor = if (currentStep.isGranted || stepIndex == steps.lastIndex) palette.onPrimaryAction else palette.textPrimary
                        ),
                        border = if (currentStep.isGranted || stepIndex == steps.lastIndex) null else BorderStroke(palette.borderWidth, palette.border),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(52.dp)
                            .testTag("onboarding_next_button")
                    ) {
                        Text(
                            text = if (stepIndex < steps.lastIndex) {
                                if (currentStep.isGranted) "Próximo passo" else "Fazer depois"
                            } else {
                                "Ver revisão final"
                            },
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                }
            }
        }
    }
}
