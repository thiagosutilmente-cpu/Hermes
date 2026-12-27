package com.example

import androidx.activity.compose.BackHandler
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.example.merge.FirstMergeResult

// Paleta Fintech Premium (Dark OLED + Neon Emerald + Gold VIP + Cyan Tech)
private val FintechDarkBg = Color(0xFF07080B)
private val FintechCardSurface = Color(0xFF10121A)
private val FintechCardBorder = Color(0xFF1E2230)
private val FintechTextLight = Color(0xFFF3F4F8)
private val FintechTextMuted = Color(0xFF8A90A2)
private val FintechEmerald = RadarGreenPrimary
private val FintechGold = Color(0xFFFFD700)
private val FintechCyan = Color(0xFF00E5FF)
private val FintechBlue = Color(0xFF4C82FB)
private val FintechDanger = Color(0xFFFF3366)

private fun Context.findActivity(): Activity? {
    var currentContext = this
    while (currentContext is ContextWrapper) {
        if (currentContext is Activity) return currentContext
        currentContext = currentContext.baseContext
    }
    return null
}

/**
 * Modelagem dos Planos Oferecidos
 */
enum class FintechPlanOption(
    val id: String,
    val title: String,
    val badge: String,
    val priceMain: String,
    val cadence: String,
    val dailyPrice: String,
    val description: String,
    val savingsBadge: String?,
    val priceValue: Double,
    val accentColor: Color
) {
    WEEKLY(
        id = "weekly",
        title = "Plano Semanal",
        badge = "⚡ PRA TESTAR SEM MEDO",
        priceMain = "R$ 1,41",
        cadence = "/ dia",
        dailyPrice = "Cobrança semanal de R$ 9,90 no PIX",
        description = "Acesso imediato ao Semáforo de R$/km, leitura passiva na tela e alertas por voz no capacete.",
        savingsBadge = "TESTE RÁPIDO",
        priceValue = 9.90,
        accentColor = FintechEmerald
    ),
    MONTHLY(
        id = "monthly",
        title = "Plano Mensal PRO",
        badge = "⭐ MAIS ESCOLHIDO",
        priceMain = "R$ 1,00",
        cadence = "/ dia",
        dailyPrice = "Cobrança mensal de R$ 29,90 no PIX • menos que meia corrida por dia",
        description = "Renovação mensal com nova cobrança Pix a cada ciclo, sem fidelidade. Cancele quando quiser.",
        savingsBadge = "MAIS ESCOLHIDO",
        priceValue = 29.90,
        accentColor = FintechCyan
    ),
    ANNUAL(
        id = "annual",
        title = "Plano Anual VIP",
        badge = "🔥 ECONOMIZE 83%",
        priceMain = "R$ 0,16",
        cadence = "/ dia",
        dailyPrice = "Equivale a R$ 4,99/mês • R$ 59,90 à vista no PIX",
        description = "Economize R$ 298,90 no ano em relação ao mensal! Acesso VIP o ano inteiro, mesclagem inteligente e suporte prioritário.",
        savingsBadge = "83% DE ECONOMIA",
        priceValue = 59.90,
        accentColor = FintechGold
    )
}

/**
 * Tela Principal de Seleção de Planos com Design Premium Estilo Fintech
 * e Integração de Pagamento via Pix Copia-e-Cola com Confirmação em Tempo Real.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FintechPlansSelectionScreen(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val subState by SubscriptionManager.subscriptionState.collectAsState()

    var selectedPlan by remember { mutableStateOf(FintechPlanOption.ANNUAL) }
    var isCheckoutModalVisible by remember { mutableStateOf(false) }
    var isGeneratingPix by remember { mutableStateOf(false) }

    val payerPrefs = remember { context.getSharedPreferences("radar_payer_profile_prefs", Context.MODE_PRIVATE) }
    var payerName by remember { mutableStateOf(payerPrefs.getString("payer_name", "") ?: "") }
    var payerWhatsapp by remember { mutableStateOf(payerPrefs.getString("payer_phone", "") ?: "") }
    var payerCpfCnpj by remember { mutableStateOf(payerPrefs.getString("payer_cpf", "") ?: "") }
    var payerFormError by remember { mutableStateOf<String?>(null) }

    // Dados do Pix gerado dinamicamente via VPS/Asaas
    var pixTransactionId by remember { mutableStateOf("") }
    var pixStatusToken by remember { mutableStateOf("") }
    var pixCopiaEColaCode by remember { mutableStateOf("") }
    var pixEncodedImage by remember { mutableStateOf("") }
    var pixInvoiceUrl by remember { mutableStateOf("") }
    var pixFormattedAmount by remember { mutableStateOf("") }

    // Ativação manual de chave recebida no site / WhatsApp
    var activationKeyInput by remember { mutableStateOf("") }
    var isActivatingKey by remember { mutableStateOf(false) }
    var isStartingTrial by remember { mutableStateOf(false) }
    var isTrialWhatsAppDialogVisible by remember { mutableStateOf(false) }
    var activationKeyError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        AsaasCheckoutManager.initialize(context)
        FirebaseAnalyticsManager.logScreenView("FintechPlansSelectionScreen", "FintechPlansSelection")
        FirebaseAnalyticsManager.logPaywallImpression("fintech_plans_screen", subState.tier.name)
    }

    BackHandler {
        if (isCheckoutModalVisible) {
            isCheckoutModalVisible = false
        } else {
            onDismiss()
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .testTag("fintech_plans_screen"),
        containerColor = FintechDarkBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "PLANOS RADAR PRO",
                            color = FintechTextLight,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = "RADAR COORDINATOR",
                            color = FintechCyan,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("btn_close_fintech_plans")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Fechar",
                            tint = FintechTextLight
                        )
                    }
                },
                actions = {
                    Box(
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(if (subState.isActive) FintechEmerald.copy(alpha = 0.2f) else FintechCardSurface)
                            .border(1.dp, if (subState.isActive) FintechEmerald else FintechCardBorder, RoundedCornerShape(20.dp))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = when {
                                subState.isTrialActive -> "TRIAL ${subState.trialDaysRemaining}D"
                                subState.isActive -> "PRO ATIVO 👑"
                                else -> "CONTA GRÁTIS"
                            },
                            color = if (subState.isActive) FintechEmerald else FintechTextMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = FintechDarkBg
                )
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Header Hero com Gradiente e Estilo Fintech
            FintechHeroHeader()

            Spacer(modifier = Modifier.height(18.dp))

            if (IS_PLAY_STORE_COMPLIANT_MODE) {
                GooglePlayVerifiedBadge()
            } else {
                // Selo do Banco Central / Pix Automático Recorrente
                FintechBacenBadge()
            }

            if (!subState.isActive && !SubscriptionManager.hasUsedTrial(context)) {
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        if (isStartingTrial) return@OutlinedButton
                        isTrialWhatsAppDialogVisible = true
                    },
                    enabled = !isStartingTrial,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("btn_activate_7_day_trial"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = FintechEmerald),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, FintechEmerald)
                ) {
                    Text(
                        text = if (isStartingTrial) {
                            "VALIDANDO APARELHO NO SERVIDOR..."
                        } else {
                            "ATIVAR GRÁTIS — ATÉ A 1ª MESCLAGEM OU 7 DIAS"
                        },
                        fontWeight = FontWeight.Black,
                        fontSize = 12.sp
                    )
                }
            }

            if (isTrialWhatsAppDialogVisible) {
                TrialOptionalWhatsAppDialog(
                    isLoading = isStartingTrial,
                    onDismiss = { isTrialWhatsAppDialogVisible = false },
                    onConfirmStartTrial = { optionalPhone ->
                        if (isStartingTrial) return@TrialOptionalWhatsAppDialog
                        if (optionalPhone.isNotBlank()) {
                            payerWhatsapp = optionalPhone
                        }
                        isStartingTrial = true
                        coroutineScope.launch {
                            val result = SubscriptionManager.startSevenDayTrialWithServer(
                                context = context,
                                optionalPhone = optionalPhone
                            )
                            isStartingTrial = false
                            isTrialWhatsAppDialogVisible = false
                            result.onSuccess { okMsg ->
                                HapticFeedbackHelper.vibrateSuccess(context)
                                Toast.makeText(context, okMsg, Toast.LENGTH_LONG).show()
                                onDismiss()
                            }.onFailure { err ->
                                HapticFeedbackHelper.vibrateDecline(context)
                                Toast.makeText(
                                    context,
                                    err.message ?: "Teste grátis já utilizado neste aparelho.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    }
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // =================================================================
            // SELEÇÃO DOS 3 PLANOS (SEMANAL, MENSAL, ANUAL)
            // =================================================================
            FintechPlanOption.values().forEach { planOption ->
                FintechPlanCard(
                    plan = planOption,
                    isSelected = selectedPlan == planOption,
                    onSelect = {
                        HapticFeedbackHelper.performClick(context)
                        selectedPlan = planOption
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (IS_PLAY_STORE_COMPLIANT_MODE) {
                Button(
                    onClick = {
                        val activity = context.findActivity()
                        val isAnnual = selectedPlan == FintechPlanOption.ANNUAL
                        val productId = if (isAnnual) PlayBillingManager.SUBSCRIPTION_ID_ANNUAL else PlayBillingManager.SUBSCRIPTION_ID_MONTHLY
                        if (activity != null) {
                            PlayBillingManager.launchSubscriptionPurchase(activity, productId) { success, msg ->
                                if (success) {
                                    HapticFeedbackHelper.vibrateSuccess(context)
                                    Toast.makeText(context, "🎉 Assinatura Google Play confirmada com sucesso!", Toast.LENGTH_LONG).show()
                                    onDismiss()
                                } else {
                                    Toast.makeText(context, msg ?: "Compra não concluída.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        } else {
                            Toast.makeText(context, "Não foi possível iniciar o Google Play neste contexto.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("btn_play_billing_subscribe"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = selectedPlan.accentColor,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(imageVector = Icons.Default.Lock, contentDescription = null, tint = Color.Black)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when (selectedPlan) {
                                FintechPlanOption.ANNUAL -> "ASSINAR ANUAL VIP NO GOOGLE PLAY"
                                FintechPlanOption.WEEKLY -> "ASSINAR PRO NO GOOGLE PLAY"
                                FintechPlanOption.MONTHLY -> "ASSINAR MENSAL NO GOOGLE PLAY"
                            },
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        PlayBillingManager.restorePurchases { count, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                            if (count > 0) {
                                HapticFeedbackHelper.vibrateSuccess(context)
                                onDismiss()
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_play_billing_restore"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = FintechCyan),
                    border = androidx.compose.foundation.BorderStroke(1.2.dp, FintechCyan.copy(alpha = 0.7f))
                ) {
                    Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = FintechCyan)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("JÁ SOU ASSINANTE • RESTAURAR COMPRA", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            } else {
                // Dados obrigatórios do pagador (exigidos pela API Asaas/BACEN)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = FintechCardSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, FintechCardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "DADOS PARA EMISSÃO DO PIX OFICIAL (ASAAS)",
                            color = FintechCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        OutlinedTextField(
                            value = payerName,
                            onValueChange = {
                                payerName = it
                                payerFormError = null
                            },
                            label = { Text("Nome completo", fontSize = 11.sp) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = FintechCyan,
                                unfocusedBorderColor = FintechCardBorder,
                                focusedTextColor = FintechTextLight,
                                unfocusedTextColor = FintechTextLight,
                                focusedLabelColor = FintechCyan,
                                unfocusedLabelColor = FintechTextMuted
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_fintech_payer_name")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = payerWhatsapp,
                                onValueChange = {
                                    payerWhatsapp = it
                                    payerFormError = null
                                },
                                label = { Text("WhatsApp (DDD)", fontSize = 11.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = FintechCyan,
                                    unfocusedBorderColor = FintechCardBorder,
                                    focusedTextColor = FintechTextLight,
                                    unfocusedTextColor = FintechTextLight,
                                    focusedLabelColor = FintechCyan,
                                    unfocusedLabelColor = FintechTextMuted
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_fintech_payer_phone")
                            )
                            OutlinedTextField(
                                value = payerCpfCnpj,
                                onValueChange = {
                                    payerCpfCnpj = it
                                    payerFormError = null
                                },
                                label = { Text("CPF / CNPJ", fontSize = 11.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = FintechCyan,
                                    unfocusedBorderColor = FintechCardBorder,
                                    focusedTextColor = FintechTextLight,
                                    unfocusedTextColor = FintechTextLight,
                                    focusedLabelColor = FintechCyan,
                                    unfocusedLabelColor = FintechTextMuted
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_fintech_payer_cpf")
                            )
                        }
                        payerFormError?.let { err ->
                            Text(
                                text = err,
                                color = FintechDanger,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Botão Principal: Ativar via Pix Copia-e-Cola (exclusivo para builds diretos fora da Play Store)
                Button(
                    onClick = {
                        val cleanName = payerName.trim()
                        val cleanPhone = payerWhatsapp.filter { it.isDigit() }
                        val cleanCpf = payerCpfCnpj.filter { it.isDigit() }

                        if (cleanName.length < 3) {
                            payerFormError = "Informe seu nome completo."
                            return@Button
                        }
                        if (cleanPhone.length < 10) {
                            payerFormError = "Informe WhatsApp com DDD (mín. 10 dígitos)."
                            return@Button
                        }
                        if (cleanCpf.length != 11 && cleanCpf.length != 14) {
                            payerFormError = "CPF (11 dígitos) ou CNPJ (14 dígitos) obrigatório para o PIX Asaas."
                            return@Button
                        }

                        payerPrefs.edit()
                            .putString("payer_name", cleanName)
                            .putString("payer_phone", payerWhatsapp.trim())
                            .putString("payer_cpf", payerCpfCnpj.trim())
                            .apply()

                        coroutineScope.launch {
                            isGeneratingPix = true
                            val planKey = when (selectedPlan) {
                                FintechPlanOption.ANNUAL -> "PRO_ANNUAL"
                                FintechPlanOption.MONTHLY -> "PRO_MONTHLY"
                                FintechPlanOption.WEEKLY -> "PRO_WEEKLY"
                            }
                            val gateState = FirstMergeBilling.statusAwait(context)
                            if (gateState is FirstMergeResult.Known && gateState.state.trialExpiresAt != null && !gateState.state.chargeDue) {
                                isGeneratingPix = false
                                payerFormError = "Você está no período grátis: nada é cobrado agora. A primeira cobrança só nasce na sua primeira mesclagem ou ao fim dos 7 dias — e é paga por você, por Pix."
                                return@launch
                            }
                            val res = JarvisVpsApiClient.requestRecurrentPix(
                                plan = planKey,
                                value = selectedPlan.priceValue,
                                phone = cleanPhone,
                                cpfCnpj = cleanCpf,
                                name = cleanName,
                                deviceId = SubscriptionManager.getStableDeviceFingerprint(context),
                                userUid = try { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty() } catch (_: Throwable) { "" }
                            )
                            isGeneratingPix = false
                            pixTransactionId = res.paymentId.ifBlank { res.subscriptionId }
                            pixStatusToken = res.statusToken
                            pixFormattedAmount = when (selectedPlan) {
                                FintechPlanOption.ANNUAL -> "R$ 59,90 (Anual VIP • R$ 0,16/dia)"
                                FintechPlanOption.MONTHLY -> "R$ 29,90 (Mensal PRO • R$ 1,00/dia)"
                                FintechPlanOption.WEEKLY -> "R$ 9,90 (Semanal • R$ 1,41/dia)"
                            }
                            pixCopiaEColaCode = res.pixCopiaECola
                            pixEncodedImage = res.encodedImage
                            pixInvoiceUrl = res.invoiceUrl
                            if (res.success && pixCopiaEColaCode.isNotBlank()) {
                                isCheckoutModalVisible = true
                            } else {
                                payerFormError = res.errorMessage ?: "Servidor de cobrança indisponível no momento."
                                Toast.makeText(
                                    context,
                                    payerFormError,
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    enabled = !isGeneratingPix,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .testTag("btn_proceed_fintech_pix"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = selectedPlan.accentColor,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    if (isGeneratingPix) {
                        CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "GERANDO PIX EM TEMPO REAL...",
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(imageVector = Icons.Default.Bolt, contentDescription = null, tint = Color.Black)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when (selectedPlan) {
                                    FintechPlanOption.ANNUAL -> "ATIVAR ANUAL VIP NO PIX (R$ 59,90) ⚡"
                                    FintechPlanOption.WEEKLY -> "PAGAR SEMANAL NO PIX (R$ 9,90) ⚡"
                                    FintechPlanOption.MONTHLY -> "PAGAR MENSAL NO PIX (R$ 29,90) ⚡"
                                },
                                fontWeight = FontWeight.Black,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Botão Checkout Oficial Asaas (Abre Fatura Gerada ou Link do Plano no Navegador)
                OutlinedButton(
                    onClick = {
                        if (pixInvoiceUrl.isNotBlank()) {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(pixInvoiceUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                AsaasCheckoutManager.openCheckout(context, selectedPlan.id, selectedPlan.title)
                            }
                        } else {
                            AsaasCheckoutManager.openCheckout(
                                context = context,
                                planId = selectedPlan.id,
                                planTitle = selectedPlan.title
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("btn_open_asaas_checkout_browser"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = FintechCyan
                    ),
                    border = androidx.compose.foundation.BorderStroke(1.5.dp, FintechCyan.copy(alpha = 0.85f))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = FintechCyan
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Pagar no Checkout Asaas (Cartão / Boleto / Pix) 🌐",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Black,
                            color = Color.White
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Ativação de Chave (Para quem pagou no site ou recebeu chave via WhatsApp)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = FintechCardSurface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, FintechEmerald.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "🔑 JÁ PAGUEI NO SITE • TENHO CHAVE DE ATIVAÇÃO",
                            color = FintechEmerald,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = activationKeyInput,
                                onValueChange = {
                                    activationKeyInput = it.uppercase()
                                    activationKeyError = null
                                },
                                label = { Text("Ex: JARVIS-PRO-XXXX", fontSize = 11.sp) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = FintechEmerald,
                                    unfocusedBorderColor = FintechCardBorder,
                                    focusedTextColor = FintechTextLight,
                                    unfocusedTextColor = FintechTextLight,
                                    focusedLabelColor = FintechEmerald,
                                    unfocusedLabelColor = FintechTextMuted
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_activation_key")
                            )
                            Button(
                                onClick = {
                                    val cleanKey = activationKeyInput.trim().uppercase()
                                    if (cleanKey.length < 6) {
                                        activationKeyError = "Informe a chave recebida após o pagamento."
                                        return@Button
                                    }
                                    coroutineScope.launch {
                                        isActivatingKey = true
                                        activationKeyError = null
                                        val res = SubscriptionManager.activateKeyWithServer(context, cleanKey)
                                        isActivatingKey = false
                                        res.onSuccess {
                                            HapticFeedbackHelper.vibrateSuccess(context)
                                            Toast.makeText(
                                                context,
                                                "🎉 Licença PRO ativada com sucesso!",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            onDismiss()
                                        }.onFailure { err ->
                                            activationKeyError = err.message ?: "Chave inválida ou expirada."
                                        }
                                    }
                                },
                                enabled = !isActivatingKey,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = FintechEmerald,
                                    contentColor = Color.Black
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .height(54.dp)
                                    .testTag("btn_activate_license_key")
                            ) {
                                if (isActivatingKey) {
                                    CircularProgressIndicator(
                                        color = Color.Black,
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Text("ATIVAR", fontWeight = FontWeight.Black, fontSize = 12.sp)
                                }
                            }
                        }
                        activationKeyError?.let { errMsg ->
                            Text(
                                text = errMsg,
                                color = FintechDanger,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // Tabela Visual de Benefícios Imediatos
            FintechFeaturesSummary()

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    // Modal de Checkout Pix com Confirmação em Tempo Real (somente builds diretos fora da Play Store)
    if (!IS_PLAY_STORE_COMPLIANT_MODE && isCheckoutModalVisible) {
        RealtimePixCheckoutModal(
            plan = selectedPlan,
            amountFormatted = pixFormattedAmount,
            pixCopiaECola = pixCopiaEColaCode,
            transactionId = pixTransactionId,
            statusToken = pixStatusToken,
            encodedImage = pixEncodedImage,
            invoiceUrl = pixInvoiceUrl,
            onDismiss = { isCheckoutModalVisible = false },
            onPaymentApproved = { authToken, activationKey ->
                when (selectedPlan) {
                    FintechPlanOption.WEEKLY -> SubscriptionManager.activateWeeklySubscription()
                    FintechPlanOption.MONTHLY -> SubscriptionManager.activateMonthlySubscription()
                    FintechPlanOption.ANNUAL -> SubscriptionManager.activateAnnualSubscription()
                }
                coroutineScope.launch {
                    if (authToken.isNotBlank()) {
                        SubscriptionManager.setAuthToken(authToken)
                        SubscriptionManager.verifySubscriptionWithServer(context)
                    } else if (activationKey.isNotBlank()) {
                        SubscriptionManager.activateKeyWithServer(context, activationKey)
                    }
                }
                HapticFeedbackHelper.vibrateSuccess(context)
                Toast.makeText(context, "🎉 Pagamento Pix Confirmado com Sucesso! Plano Pro Ativo!", Toast.LENGTH_LONG).show()
                isCheckoutModalVisible = false
                onDismiss()
            }
        )
    }
}

/**
 * Topo com Identidade Visual Estilo Fintech
 */
@Composable
private fun FintechHeroHeader() {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(Brush.radialGradient(listOf(FintechCyan.copy(alpha = 0.25f), Color.Transparent)))
                .padding(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Bolt,
                contentDescription = null,
                tint = FintechCyan,
                modifier = Modifier.size(36.dp)
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "ESCOLHA SEU PLANO PRO",
            color = FintechTextLight,
            fontSize = 22.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.5.sp,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "R$ 9,90 por semana — cerca de R$ 1,41 por dia para ver o R$/km antes de aceitar.",
            color = FintechEmerald,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            lineHeight = 18.sp,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.height(4.dp))

        Text(
            text = "Veja o R$/km real antes de aceitar, mescle corridas no mesmo sentido e ouça tudo no fone.",
            color = FintechTextMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(modifier = Modifier.height(10.dp))

        // Synergy Chips das Grandes Startups (Uber, 99, iFood, Rappi)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF0F1420))
                .border(1.dp, Color(0xFF1E2638), RoundedCornerShape(20.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "iFood",
                color = FintechTextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(text = "•", color = Color.Gray, fontSize = 10.sp)
            Text(
                text = "99Food",
                color = FintechTextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(text = "•", color = Color.Gray, fontSize = 10.sp)
            Text(
                text = "Uber",
                color = FintechTextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(text = "•", color = Color.Gray, fontSize = 10.sp)
            Text(
                text = "Rappi",
                color = FintechTextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
        }
    }
}

/**
 * QR Code Vetorial com Visual Fintech Profissional
 */
@Composable
fun FintechPixQrCanvas(
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(145.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = size.width / 21f
            val dotColor = Color(0xFF0C1322)
            val pixTeal = Color(0xFF00B377)

            fun drawFinder(startX: Float, startY: Float) {
                drawRoundRect(
                    color = dotColor,
                    topLeft = Offset(startX, startY),
                    size = Size(step * 7, step * 7),
                    cornerRadius = CornerRadius(step, step)
                )
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(startX + step, startY + step),
                    size = Size(step * 5, step * 5),
                    cornerRadius = CornerRadius(step * 0.6f, step * 0.6f)
                )
                drawRoundRect(
                    color = pixTeal,
                    topLeft = Offset(startX + step * 2, startY + step * 2),
                    size = Size(step * 3, step * 3),
                    cornerRadius = CornerRadius(step * 0.5f, step * 0.5f)
                )
            }

            drawFinder(0f, 0f)
            drawFinder(step * 14, 0f)
            drawFinder(0f, step * 14)

            val pattern = listOf(
                Pair(8, 2), Pair(9, 2), Pair(11, 2), Pair(12, 2),
                Pair(8, 4), Pair(10, 4), Pair(12, 4),
                Pair(2, 8), Pair(4, 8), Pair(6, 8), Pair(8, 8), Pair(10, 8), Pair(12, 8), Pair(14, 8), Pair(16, 8),
                Pair(8, 10), Pair(10, 10), Pair(14, 10), Pair(16, 10),
                Pair(8, 12), Pair(11, 12), Pair(13, 12), Pair(15, 12),
                Pair(8, 14), Pair(10, 14), Pair(12, 14), Pair(14, 14), Pair(17, 14),
                Pair(8, 16), Pair(10, 16), Pair(13, 16), Pair(15, 16), Pair(18, 16)
            )

            for (p in pattern) {
                drawRoundRect(
                    color = dotColor,
                    topLeft = Offset(p.first * step, p.second * step),
                    size = Size(step * 0.9f, step * 0.9f),
                    cornerRadius = CornerRadius(step * 0.2f, step * 0.2f)
                )
            }

            drawCircle(
                color = pixTeal,
                radius = step * 1.5f,
                center = center
            )
            drawCircle(
                color = Color.White,
                radius = step * 0.75f,
                center = center
            )
        }
    }
}

@Composable
private fun GooglePlayVerifiedBadge() {
    Surface(
        color = Color(0xFF0C1322),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.2.dp, FintechEmerald.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Security,
                contentDescription = null,
                tint = FintechEmerald,
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = "ASSINATURA OFICIAL GOOGLE PLAY",
                    color = FintechEmerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Gerenciada diretamente pela sua conta Google Play com cancelamento simples a qualquer momento.",
                    color = Color.LightGray,
                    fontSize = 10.5.sp
                )
            }
        }
    }
}

/**
 * Selo FinTech de Segurança BACEN
 */
@Composable
private fun FintechBacenBadge() {
    Surface(
        color = Color(0xFF0C1322),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.2.dp, FintechCyan.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "PIX AUTOMÁTICO RECORRENTE",
                        color = FintechCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.5.sp
                    )
                }
                Text(
                    text = "Cobrança por Pix, paga por você a cada ciclo. Sem cartão de crédito.",
                    color = Color.LightGray,
                    fontSize = 10.5.sp
                )
            }
        }
    }
}

/**
 * Card de Seleção de Cada Plano com Feedback Háptico e Visual
 */
@Composable
private fun FintechPlanCard(
    plan: FintechPlanOption,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    val borderAnimColor by animateColorAsState(
        targetValue = if (isSelected) plan.accentColor else FintechCardBorder,
        animationSpec = tween(250),
        label = "borderAnim"
    )
    val bgAnimColor by animateColorAsState(
        targetValue = if (isSelected) FintechCardSurface.copy(alpha = 0.95f) else Color(0xFF0D0F17),
        animationSpec = tween(250),
        label = "bgAnim"
    )

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .border(
                width = if (isSelected) 1.8.dp else 1.dp,
                color = borderAnimColor,
                shape = RoundedCornerShape(16.dp)
            )
            .testTag("plan_card_${plan.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = bgAnimColor)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Badge de Categoria
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(plan.accentColor.copy(alpha = 0.15f))
                        .border(1.dp, plan.accentColor.copy(alpha = 0.4f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = plan.badge,
                        color = plan.accentColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.5.sp
                    )
                }

                // Radio Button Circular
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .border(1.5.dp, if (isSelected) plan.accentColor else FintechCardBorder, CircleShape)
                        .background(if (isSelected) plan.accentColor else Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Selecionado",
                            tint = Color.Black,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Título
            Text(
                text = plan.title,
                color = FintechTextLight,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(4.dp))

            // Preço Grande
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = plan.priceMain,
                    color = if (isSelected) plan.accentColor else FintechTextLight,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Black
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = plan.cadence,
                    color = FintechTextMuted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }

            // Equivalência Diária
            Text(
                text = plan.dailyPrice,
                color = if (isSelected) plan.accentColor else FintechEmerald,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(6.dp))

            // Descrição
            Text(
                text = plan.description,
                color = FintechTextMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

/**
 * Resumo dos Benefícios Imediatos
 */
@Composable
private fun FintechFeaturesSummary() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = FintechCardSurface),
        border = androidx.compose.foundation.BorderStroke(1.dp, FintechCardBorder)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "SUPERPODERES DO RADAR PRO",
                color = FintechTextLight,
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.5.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            FeatureBullet(
                icon = "🚀",
                title = "Entregas Mescladas (Rota Dupla iFood + 99)",
                desc = "Combine duas entregas na mesma rota e dobre o faturamento da viagem."
            )
            Spacer(modifier = Modifier.height(10.dp))
            FeatureBullet(
                icon = "🚨",
                title = "Alerta Tático de Blitz no Fone Bluetooth",
                desc = "Avisos por voz antecipados direto no fone para você rodar seguro."
            )
            Spacer(modifier = Modifier.height(10.dp))
            FeatureBullet(
                icon = "🛡️",
                title = "Filtro Anti-Corrida Ruim (< R$ 4,50/km)",
                desc = "Recusa instantânea de pedidos com prejuízo no piloto automático."
            )
            Spacer(modifier = Modifier.height(10.dp))
            FeatureBullet(
                icon = "⛽",
                title = "Lucro Líquido Real Calculado",
                desc = "Desconto automático de combustível e manutenção por km rodado."
            )
        }
    }
}

@Composable
private fun FeatureBullet(icon: String, title: String, desc: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(text = icon, fontSize = 16.sp)
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = FintechTextLight,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = desc,
                color = FintechTextMuted,
                fontSize = 10.5.sp,
                lineHeight = 14.sp
            )
        }
    }
}

/**
 * Modal de Checkout Pix com Confirmação em Tempo Real
 * Inclui: Cronômetro regressivo, código Pix copia e cola, QR Code,
 * status pulsante em tempo real e simulação/confirmação imediata.
 */
@Composable
fun RealtimePixCheckoutModal(
    plan: FintechPlanOption,
    amountFormatted: String,
    pixCopiaECola: String,
    transactionId: String,
    statusToken: String = "",
    encodedImage: String = "",
    invoiceUrl: String = "",
    onDismiss: () -> Unit,
    onPaymentApproved: (String, String) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var isCopied by remember { mutableStateOf(false) }
    var secondsRemaining by remember { mutableIntStateOf(900) } // 15 minutos
    var paymentStatus by remember { mutableStateOf("PENDING") } // "PENDING", "PROCESSING", "APPROVED"
    var statusMessage by remember { mutableStateOf("Aguardando confirmação bancária...") }
    var isCheckingManual by remember { mutableStateOf(false) }

    val qrBitmap = remember(encodedImage) {
        try {
            val cleaned = encodedImage.substringAfter("base64,", encodedImage).trim()
            if (cleaned.isNotBlank()) {
                val bytes = Base64.decode(cleaned, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    // Efeito de pulsação suave para o radar em tempo real
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.95f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    // Timer regressivo de 15 minutos
    LaunchedEffect(Unit) {
        while (isActive && secondsRemaining > 0 && paymentStatus != "APPROVED") {
            delay(1000)
            secondsRemaining--
        }
    }

    // Polling contínuo em tempo real para verificar confirmação via VPS
    LaunchedEffect(transactionId, statusToken) {
        while (isActive && paymentStatus != "APPROVED") {
            delay(3500) // Verifica a cada 3.5 segundos
            val statusRes = JarvisVpsApiClient.checkPixStatus(transactionId, statusToken)
            if (statusRes.isConfirmed) {
                paymentStatus = "APPROVED"
                statusMessage = "🎉 Pagamento Pix aprovado!"
                delay(1200)
                onPaymentApproved(statusRes.authToken, statusRes.activationKey)
                break
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnBackPress = true, dismissOnClickOutside = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.5.dp, plan.accentColor, RoundedCornerShape(22.dp))
                .testTag("modal_pix_realtime_checkout"),
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = FintechCardSurface)
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Topo com Título e Fechar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("⚡", fontSize = 18.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "CHECKOUT PIX COPIA E COLA",
                            color = plan.accentColor,
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            letterSpacing = 0.5.sp
                        )
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Fechar", tint = FintechTextLight)
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Valor a Pagar
                Text(
                    text = amountFormatted,
                    color = FintechTextLight,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black
                )

                Text(
                    text = plan.title,
                    color = plan.accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(12.dp))

                // STATUS EM TEMPO REAL (Pulsando)
                Surface(
                    color = when (paymentStatus) {
                        "APPROVED" -> FintechEmerald.copy(alpha = 0.15f)
                        "PROCESSING" -> FintechCyan.copy(alpha = 0.15f)
                        else -> Color(0xFF1B1F2D)
                    },
                    shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        when (paymentStatus) {
                            "APPROVED" -> FintechEmerald
                            "PROCESSING" -> FintechCyan
                            else -> FintechCardBorder
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .scale(if (paymentStatus == "PENDING") pulseScale else 1f)
                                .clip(CircleShape)
                                .background(
                                    when (paymentStatus) {
                                        "APPROVED" -> FintechEmerald
                                        "PROCESSING" -> FintechCyan
                                        else -> FintechGold
                                    }
                                )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = statusMessage,
                            color = when (paymentStatus) {
                                "APPROVED" -> FintechEmerald
                                "PROCESSING" -> FintechCyan
                                else -> Color.LightGray
                            },
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // QR Code Oficial Asaas (Base64 real da cobrança) ou fallback visual se ausente
                if (qrBitmap != null) {
                    Box(
                        modifier = Modifier
                            .size(160.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            bitmap = qrBitmap,
                            contentDescription = "QR Code PIX Oficial Asaas",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                } else {
                    FintechPixQrCanvas(modifier = Modifier.padding(vertical = 4.dp))
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Contador de Validade com Destaque
                val minutes = secondsRemaining / 60
                val seconds = secondsRemaining % 60
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "Válido por: ",
                        color = FintechTextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "%02d:%02d".format(minutes, seconds),
                        color = FintechGold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Black
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Badge de Garantia e Segurança
                Text(
                    text = "🔒 SSL 256-bit • 🛡️ Garantia de 7 Dias • Asaas / BACEN",
                    color = Color(0xFF6B7280),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Prévia do Código PIX em fonte monoespaçada clicável
                Surface(
                    color = Color(0xFF07090E),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(0.8.dp, Color(0xFF1B2232)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            PixCopyManager.copyPixToClipboard(context, pixCopiaECola)
                            isCopied = true
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pixCopiaECola,
                            color = Color(0xFF8899B0),
                            fontSize = 9.sp,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copiar Código",
                            tint = plan.accentColor,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // BOTÃO COPIAR CÓDIGO PIX COPIA E COLA
                CopyPixCodeButton(
                    pixCode = pixCopiaECola,
                    amount = plan.priceValue,
                    planName = plan.title,
                    primaryColor = plan.accentColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                )

                Spacer(modifier = Modifier.height(8.dp))

                // BOTÃO ABRIR APP DO BANCO
                OutlinedButton(
                    onClick = {
                        try {
                            val bankIntent = Intent(Intent.ACTION_VIEW).apply {
                                data = Uri.parse("pix://")
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                            context.startActivity(bankIntent)
                        } catch (e: Exception) {
                            Toast.makeText(context, "Abra o aplicativo do seu banco para colar o código Pix.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_open_bank_app"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.LightGray)
                ) {
                    Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Abrir App do Meu Banco 🏦", fontSize = 11.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))

                // BOTÃO ALTERNATIVO: CHECKOUT WEB OFICIAL ASAAS
                OutlinedButton(
                    onClick = {
                        if (invoiceUrl.isNotBlank()) {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(invoiceUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            } catch (_: Exception) {
                                AsaasCheckoutManager.openCheckout(context, plan.id, plan.title)
                            }
                        } else {
                            AsaasCheckoutManager.openCheckout(
                                context = context,
                                planId = plan.id,
                                planTitle = plan.title
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_modal_open_asaas_web"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = FintechCyan),
                    border = androidx.compose.foundation.BorderStroke(1.dp, FintechCyan.copy(alpha = 0.6f))
                ) {
                    Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp), tint = FintechCyan)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Pagar no Checkout Web Oficial do Asaas 🌐", fontSize = 10.5.sp, color = FintechCyan, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(14.dp))

                // BOTÃO VERIFICAR / JÁ PAGUEI NO BANCO
                Button(
                    onClick = {
                        coroutineScope.launch {
                            isCheckingManual = true
                            paymentStatus = "PROCESSING"
                            statusMessage = "Consultando liquidação real no servidor..."
                            val statusRes = JarvisVpsApiClient.checkPixStatus(transactionId, statusToken)
                            isCheckingManual = false
                            if (statusRes.isConfirmed) {
                                paymentStatus = "APPROVED"
                                statusMessage = "🎉 Pagamento Confirmado com Sucesso!"
                                delay(800)
                                onPaymentApproved(statusRes.authToken, statusRes.activationKey)
                            } else {
                                paymentStatus = "PENDING"
                                statusMessage = statusRes.message.ifBlank { "Aguardando compensação do Pix..." }
                                Toast.makeText(context, statusMessage, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    enabled = !isCheckingManual && paymentStatus != "APPROVED",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("btn_confirm_pix_paid"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = FintechEmerald,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    if (isCheckingManual) {
                        CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("CONSULTANDO REDE BACEN...", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Text("JÁ PAGUEI / CONFIRMAR AGORA ✅", fontSize = 11.5.sp, fontWeight = FontWeight.Black)
                    }
                }
            }
        }
    }
}
