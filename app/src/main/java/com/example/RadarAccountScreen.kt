package com.example

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ExitToApp
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Tela de Conta, Configurações e Privacidade (LGPD) em modal de tela cheia.
 *
 * Centraliza:
 * - Identidade do motorista e status do plano (com atalho para o Checkout PRO)
 * - Meta diária sincronizada com o turno e a nuvem
 * - Controles da Fase 4 (Modo só-mesclagem, Guardião de reputação, Mesclagem da volta, Janela de espera, Memória de corredores)
 * - Reabertura do Guia de Permissões
 * - Política de Privacidade, Suporte, Logout COM confirmação e Exclusão permanente de conta e dados (LGPD)
 */
@Composable
fun RadarAccountScreenModal(
    dailyGoalBrl: Double,
    onDailyGoalChange: (Double) -> Unit,
    onOpenCheckout: () -> Unit,
    onOpenGuidedOnboarding: () -> Unit,
    onConfirmLogout: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val scope = rememberCoroutineScope()

    val currentUser = remember { Firebase.auth.currentUser }
    val driverEmail = currentUser?.email ?: "Entregador conectado"
    val driverName = currentUser?.displayName?.takeIf { it.isNotBlank() } ?: "Motorista Parceiro"

    val subscriptionStatus by SubscriptionManager.subscriptionState.collectAsState()
    val smartPrefs by SmartMergeIntelligenceManager.prefsState.collectAsState()

    var goalSliderValue by remember(dailyGoalBrl) { mutableStateOf(dailyGoalBrl.toFloat().coerceIn(100f, 800f)) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var deleteFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        SmartMergeIntelligenceManager.initialize(context)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        // Confirmação obrigatória de Logout (Fase 1 — evita desconexão acidental no guidão)
        if (showLogoutDialog) {
            AlertDialog(
                onDismissRequest = { showLogoutDialog = false },
                containerColor = palette.surface,
                title = {
                    Text(
                        text = "Sair da sua conta?",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 18.sp
                    )
                },
                text = {
                    Text(
                        text = "Seus dados salvos na nuvem continuarão seguros. Você precisará entrar com o Google novamente para voltar ao Radar.",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showLogoutDialog = false },
                        border = BorderStroke(palette.borderWidth, palette.border),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Cancelar", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            showLogoutDialog = false
                            onDismiss()
                            onConfirmLogout()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("confirm_logout_button")
                    ) {
                        Text(
                            text = "Sair da conta",
                            fontFamily = PlusJakartaFontFamily,
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )
        }

        // Confirmação LGPD de Exclusão Permanente de Conta e Dados
        if (showDeleteAccountDialog) {
            AlertDialog(
                onDismissRequest = { if (!isDeletingAccount) showDeleteAccountDialog = false },
                containerColor = palette.surface,
                title = {
                    Text(
                        text = "Excluir conta e dados permanentemente?",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.danger,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 17.sp
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Esta ação remove sua conta Firebase, histórico na nuvem, metas, filtros e dados locais neste celular (LGPD). Não é possível desfazer.",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                        if (isDeletingAccount) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = palette.danger,
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Removendo dados na nuvem e no aparelho...",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textPrimary,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                },
                dismissButton = {
                    OutlinedButton(
                        onClick = { showDeleteAccountDialog = false },
                        enabled = !isDeletingAccount,
                        border = BorderStroke(palette.borderWidth, palette.border),
                        modifier = Modifier.height(48.dp)
                    ) {
                        Text("Cancelar", fontFamily = PlusJakartaFontFamily, color = palette.textPrimary)
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            scope.launch {
                                isDeletingAccount = true
                                val result = AccountDeletionManager.deleteAccountAndData(context)
                                isDeletingAccount = false
                                showDeleteAccountDialog = false
                                when (result) {
                                    is AccountDeletionResult.Success -> {
                                        Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                        onDismiss()
                                    }
                                    is AccountDeletionResult.RequiresRecentLogin -> {
                                        deleteFeedback = result.message
                                    }
                                    is AccountDeletionResult.Error -> {
                                        deleteFeedback = result.message
                                    }
                                }
                            }
                        },
                        enabled = !isDeletingAccount,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("confirm_lgpd_delete_account_button")
                    ) {
                        Text(
                            text = "Excluir tudo",
                            fontFamily = PlusJakartaFontFamily,
                            color = Color.White,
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
                .testTag("radar_account_screen_modal")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Cabeçalho
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadarBrandLogoBadge(size = 40.dp, isOnline = true)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Conta e Configurações",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Versão ${RadarAppConstants.APP_VERSION_DISPLAY}",
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.textMuted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = palette.surface,
                        border = BorderStroke(palette.borderWidth, palette.border),
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("account_close_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Fechar conta",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentPadding = PaddingValues(top = 14.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // 1. Perfil e Plano
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = palette.surface),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = driverName,
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textPrimary,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = driverEmail,
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textSecondary,
                                    fontSize = 13.sp
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = if (subscriptionStatus.isActive && !subscriptionStatus.isTrialActive) palette.emeraldTint else palette.amberTint,
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = if (subscriptionStatus.isActive && !subscriptionStatus.isTrialActive) {
                                                "PLANO PRO ATIVO"
                                            } else if (subscriptionStatus.isTrialActive) {
                                                "TESTE GRÁTIS (${subscriptionStatus.trialDaysRemaining}d)"
                                            } else {
                                                "PLANO GRATUITO"
                                            },
                                            fontFamily = PlusJakartaFontFamily,
                                            color = if (subscriptionStatus.isActive && !subscriptionStatus.isTrialActive) palette.emerald else palette.amber,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }

                                    Button(
                                        onClick = {
                                            onDismiss()
                                            onOpenCheckout()
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.emerald,
                                            contentColor = palette.onPrimaryAction
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("account_open_checkout_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.WorkspacePremium,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (subscriptionStatus.isActive && !subscriptionStatus.isTrialActive) "Ver Planos" else "Assinar PRO",
                                            fontFamily = PlusJakartaFontFamily,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Meta Diária Sincronizada
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = palette.surface),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Meta diária do turno",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = String.format(Locale("pt", "BR"), "R$ %.0f", goalSliderValue),
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = palette.emerald,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                                Slider(
                                    value = goalSliderValue,
                                    onValueChange = { goalSliderValue = it },
                                    onValueChangeFinished = {
                                        val rounded = ((goalSliderValue / 10f).toInt() * 10).toDouble()
                                        onDailyGoalChange(rounded)
                                    },
                                    valueRange = 100f..800f,
                                    colors = SliderDefaults.colors(
                                        thumbColor = palette.emerald,
                                        activeTrackColor = palette.emerald
                                    )
                                )
                                Text(
                                    text = "Sincronizada com Finanças, filtros de rentabilidade e backup em nuvem.",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    // 3. Inteligência de Mesclagem (Fase 4 — Transparente e configurável)
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = palette.surface),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Tune,
                                        contentDescription = null,
                                        tint = palette.emerald,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Inteligência de Mesclagem",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }

                                AccountToggleRow(
                                    title = "Modo só-mesclagem",
                                    subtitle = "Destaca apenas combinações dentro do seu piso e silencia corridas soltas.",
                                    checked = smartPrefs.mergeOnlyModeEnabled,
                                    onCheckedChange = { enabled ->
                                        SmartMergeIntelligenceManager.updatePreferences(context) {
                                            it.copy(mergeOnlyModeEnabled = enabled)
                                        }
                                    }
                                )

                                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))

                                AccountToggleRow(
                                    title = "Guardião de reputação",
                                    subtitle = "Avisa risco de atraso antes do aceite e lembra de pausar outros apps.",
                                    checked = smartPrefs.reputationGuardEnabled,
                                    onCheckedChange = { enabled ->
                                        SmartMergeIntelligenceManager.updatePreferences(context) {
                                            it.copy(reputationGuardEnabled = enabled)
                                        }
                                    }
                                )

                                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))

                                AccountToggleRow(
                                    title = "Mesclagem da volta",
                                    subtitle = "Prioriza entregas que trazem você de volta para áreas movimentadas.",
                                    checked = smartPrefs.returnTripDetectionEnabled,
                                    onCheckedChange = { enabled ->
                                        SmartMergeIntelligenceManager.updatePreferences(context) {
                                            it.copy(returnTripDetectionEnabled = enabled)
                                        }
                                    }
                                )

                                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))

                                AccountToggleRow(
                                    title = "Janela de espera inteligente",
                                    subtitle = "Sugere aguardar alguns minutos em ofertas fracas (estimativa).",
                                    checked = smartPrefs.smartWaitWindowEnabled,
                                    onCheckedChange = { enabled ->
                                        SmartMergeIntelligenceManager.updatePreferences(context) {
                                            it.copy(smartWaitWindowEnabled = enabled)
                                        }
                                    }
                                )

                                HorizontalDivider(color = palette.border.copy(alpha = 0.5f))

                                AccountToggleRow(
                                    title = "Memória de corredores (opt-in)",
                                    subtitle = "Salva só neste aparelho quais horários tiveram melhores combinações (${smartPrefs.savedCorridorObservations} registros).",
                                    checked = smartPrefs.corridorMemoryOptIn,
                                    onCheckedChange = { enabled ->
                                        SmartMergeIntelligenceManager.updatePreferences(context) {
                                            it.copy(corridorMemoryOptIn = enabled)
                                        }
                                    }
                                )

                                if (smartPrefs.savedCorridorObservations > 0) {
                                    OutlinedButton(
                                        onClick = {
                                            SmartMergeIntelligenceManager.clearCorridorMemory(context)
                                            Toast.makeText(context, "Memória de corredores apagada.", Toast.LENGTH_SHORT).show()
                                        },
                                        border = BorderStroke(palette.borderWidth, palette.border),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                    ) {
                                        Text(
                                            text = "Apagar memória local de corredores",
                                            fontFamily = PlusJakartaFontFamily,
                                            color = palette.textSecondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Permissões, Privacidade e Suporte
                    item {
                        Card(
                            shape = RoundedCornerShape(18.dp),
                            colors = CardDefaults.cardColors(containerColor = palette.surface),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "Permissões, Privacidade & LGPD",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )

                                OutlinedButton(
                                    onClick = {
                                        onDismiss()
                                        onOpenGuidedOnboarding()
                                    },
                                    border = BorderStroke(palette.borderWidth, palette.border),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("account_reopen_onboarding_button")
                                ) {
                                    Icon(Icons.Default.Security, contentDescription = null, tint = palette.emerald, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Abrir Guia de Permissões",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(RadarAppConstants.PRIVACY_POLICY_URL)).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                            )
                                        } catch (_: Exception) {
                                            Toast.makeText(context, RadarAppConstants.PRIVACY_POLICY_URL, Toast.LENGTH_LONG).show()
                                        }
                                    },
                                    border = BorderStroke(palette.borderWidth, palette.border),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("account_privacy_policy_button")
                                ) {
                                    Icon(Icons.Default.OpenInNew, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Política de Privacidade",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                OutlinedButton(
                                    onClick = {
                                        try {
                                            val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                                data = Uri.parse("mailto:${RadarAppConstants.SUPPORT_EMAIL}")
                                                putExtra(Intent.EXTRA_SUBJECT, "Suporte Radar Coordinator v${RadarAppConstants.APP_VERSION_DISPLAY}")
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(mailIntent)
                                        } catch (_: Exception) {
                                            Toast.makeText(context, "Suporte: ${RadarAppConstants.SUPPORT_EMAIL}", Toast.LENGTH_LONG).show()
                                        }
                                    },
                                    border = BorderStroke(palette.borderWidth, palette.border),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                ) {
                                    Icon(Icons.Default.Email, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Falar com o Suporte",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                deleteFeedback?.let { feedback ->
                                    Surface(
                                        color = palette.dangerTint,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = feedback,
                                            fontFamily = PlusJakartaFontFamily,
                                            color = palette.danger,
                                            fontSize = 12.sp,
                                            modifier = Modifier.padding(10.dp)
                                        )
                                    }
                                }

                                HorizontalDivider(color = palette.border)

                                OutlinedButton(
                                    onClick = { showLogoutDialog = true },
                                    border = BorderStroke(palette.borderWidth, palette.border),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("account_logout_button")
                                ) {
                                    Icon(Icons.Default.ExitToApp, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Sair da conta Google",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                OutlinedButton(
                                    onClick = { showDeleteAccountDialog = true },
                                    border = BorderStroke(1.5.dp, palette.danger),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("account_lgpd_delete_button")
                                ) {
                                    Icon(Icons.Default.DeleteForever, contentDescription = null, tint = palette.danger, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Excluir Minha Conta e Dados (LGPD)",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.danger,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalCockpitPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = palette.onPrimaryAction,
                checkedTrackColor = palette.emerald
            )
        )
    }
}
