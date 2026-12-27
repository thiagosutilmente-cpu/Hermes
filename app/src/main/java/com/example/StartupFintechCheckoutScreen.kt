package com.example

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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.example.merge.FirstMergeResult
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

// -----------------------------------------------------------------------------
// CHECKOUT FINTECH PROFISSIONAL — TELA CHEIA + TRANSPARÊNCIA TOTAL PIX ASAAS
// -----------------------------------------------------------------------------
const val IS_PLAY_STORE_COMPLIANT_MODE = false

enum class ProPlanTier(
    val id: String,
    val backendPlanKey: String,
    val title: String,
    val priceDisplay: String,
    val totalChargeDisplay: String,
    val priceValue: Double,
    val period: String,
    val billingDetail: String,
    val savingsBadge: String?,
    val isPopular: Boolean
) {
    SEMANAL(
        id = "weekly",
        backendPlanKey = "PRO_WEEKLY",
        title = "Semanal",
        priceDisplay = "R$ 1,41",
        totalChargeDisplay = "R$ 9,90",
        priceValue = 9.90,
        period = "/ dia",
        billingDetail = "Cobrança semanal de R$ 9,90 no PIX",
        savingsBadge = "TESTAR SEM MEDO",
        isPopular = false
    ),
    MENSAL(
        id = "monthly",
        backendPlanKey = "PRO_MONTHLY",
        title = "Mensal PRO",
        priceDisplay = "R$ 1,00",
        totalChargeDisplay = "R$ 29,90",
        priceValue = 29.90,
        period = "/ dia",
        billingDetail = "Cobrança mensal de R$ 29,90 no PIX • menos que meia corrida/dia",
        savingsBadge = "MAIS ESCOLHIDO",
        isPopular = true
    ),
    ANUAL(
        id = "annual",
        backendPlanKey = "PRO_ANNUAL",
        title = "Anual VIP",
        priceDisplay = "R$ 0,16",
        totalChargeDisplay = "R$ 59,90",
        priceValue = 59.90,
        period = "/ dia",
        billingDetail = "Equivale a R$ 4,99/mês • R$ 59,90 à vista no PIX",
        savingsBadge = "ECONOMIZE 83%",
        isPopular = false
    )
}

/** Preço vindo de /api/pricing (fonte da verdade). Os valores do enum são só o plano B offline. */
data class ServerPlanPrice(val price: Double, val dailyLabel: String?, val monthlyEquiv: Double?)

data class ResolvedPlanPrice(
    val priceDisplay: String,
    val totalChargeDisplay: String,
    val priceValue: Double,
    val billingDetail: String
)

private fun brl(v: Double): String = String.format(java.util.Locale("pt", "BR"), "R$ %.2f", v)

/** Prefere SEMPRE o valor do servidor; cai no fallback embutido só se o servidor não respondeu. */
fun ProPlanTier.resolve(server: Map<String, ServerPlanPrice>): ResolvedPlanPrice {
    val sp = server[backendPlanKey]
        ?: return ResolvedPlanPrice(priceDisplay, totalChargeDisplay, priceValue, billingDetail)
    val total = brl(sp.price)
    val detail = when (this) {
        ProPlanTier.SEMANAL -> "Cobrança semanal de $total no PIX"
        ProPlanTier.MENSAL -> "Cobrança mensal de $total no PIX • menos que meia corrida/dia"
        ProPlanTier.ANUAL -> {
            val eq = sp.monthlyEquiv?.let { "Equivale a ${brl(it)}/mês • " } ?: ""
            "$eq$total à vista no PIX"
        }
    }
    return ResolvedPlanPrice(sp.dailyLabel ?: priceDisplay, total, sp.price, detail)
}

private tailrec fun Context.findCheckoutActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findCheckoutActivity()
    else -> null
}

/**
 * Modal de tela cheia para o Checkout PRO (substitui AlertDialog apertado de 460dp).
 */
@Composable
fun FullScreenCheckoutModal(
    onDismiss: () -> Unit,
    onPaymentSuccess: () -> Unit
) {
    val palette = LocalCockpitPalette.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        BackHandler(onBack = onDismiss)

        Surface(
            color = palette.background,
            modifier = Modifier
                .fillMaxSize()
                .testTag("fullscreen_checkout_modal")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // Top bar limpa com logo oficial + botão fechar >= 48dp
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadarBrandLogoBadge(size = 38.dp, isOnline = true)
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Assinatura PRO",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = "Ativação imediata após pagamento",
                                fontFamily = PlusJakartaFontFamily,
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
                            .testTag("checkout_close_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Fechar checkout",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = palette.border)

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 560.dp)
                    ) {
                        StartupFintechCheckoutScreen(
                            onPaymentSuccess = {
                                onPaymentSuccess()
                                onDismiss()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StartupFintechCheckoutScreen(
    onPaymentSuccess: () -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val coroutineScope = rememberCoroutineScope()

    val payerPrefs = remember { context.getSharedPreferences("radar_payer_profile_prefs", Context.MODE_PRIVATE) }
    var selectedPlan by remember { mutableStateOf(ProPlanTier.MENSAL) }
    var serverPrices by remember { mutableStateOf<Map<String, ServerPlanPrice>>(emptyMap()) }
    LaunchedEffect(Unit) { serverPrices = JarvisVpsApiClient.fetchPricing() }
    val resolvedSelected = selectedPlan.resolve(serverPrices)
    var payerName by remember { mutableStateOf(payerPrefs.getString("payer_name", "") ?: "") }
    var payerPhone by remember { mutableStateOf(payerPrefs.getString("payer_phone", "") ?: "") }
    var payerCpfCnpj by remember { mutableStateOf(payerPrefs.getString("payer_cpf", "") ?: "") }

    var isGeneratingPix by remember { mutableStateOf(false) }
    var isCheckingStatus by remember { mutableStateOf(false) }
    var checkoutError by remember { mutableStateOf<String?>(null) }
    var isCopied by remember { mutableStateOf(false) }

    var activeTransactionId by remember { mutableStateOf("") }
    var activePixCode by remember { mutableStateOf("") }
    var activeEncodedQr by remember { mutableStateOf("") }
    var activeInvoiceUrl by remember { mutableStateOf("") }
    var statusBannerText by remember {
        mutableStateOf("Preencha seus dados para gerar o PIX oficial com o valor total do plano selecionado.")
    }

    val qrBitmap = remember(activeEncodedQr) {
        try {
            val cleaned = activeEncodedQr.substringAfter("base64,", activeEncodedQr).trim()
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

    LaunchedEffect(activeTransactionId) {
        if (activeTransactionId.isBlank()) return@LaunchedEffect
        while (isActive) {
            delay(4000)
            val statusRes = JarvisVpsApiClient.checkPixStatus(activeTransactionId)
            if (statusRes.isConfirmed) {
                val resolvedTok = statusRes.authToken.ifBlank { statusRes.activationKey }
                if (resolvedTok.isNotBlank()) {
                    SubscriptionManager.setAuthToken(resolvedTok)
                }
                when (selectedPlan) {
                    ProPlanTier.SEMANAL -> SubscriptionManager.activateWeeklySubscription()
                    ProPlanTier.MENSAL -> SubscriptionManager.activateMonthlySubscription()
                    ProPlanTier.ANUAL -> SubscriptionManager.activateAnnualSubscription()
                }
                HapticFeedbackHelper.vibrateSuccess(context)
                Toast.makeText(context, "PIX confirmado! Plano PRO ativado.", Toast.LENGTH_LONG).show()
                onPaymentSuccess()
                break
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // 1. Cabeçalho
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = palette.emeraldTint,
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (IS_PLAY_STORE_COMPLIANT_MODE) {
                                "ASSINATURA PRO • GOOGLE PLAY"
                            } else {
                                "CHECKOUT OFICIAL • PIX ASAAS"
                            },
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.emerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Text(
                    text = "Escolha seu plano PRO",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textPrimary,
                    fontSize = 24.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = "Uma única corrida ruim evitada na semana já paga o Radar inteiro.",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            }
        }

        // 2. Seletor de Planos (valor/dia como contexto + total transparente)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ProPlanTier.values().forEach { plan ->
                    val isSelected = selectedPlan == plan
                    Surface(
                        onClick = {
                            selectedPlan = plan
                            activePixCode = ""
                            activeEncodedQr = ""
                            activeTransactionId = ""
                            activeInvoiceUrl = ""
                            isCopied = false
                            checkoutError = null
                        },
                        color = if (isSelected) palette.cardSurface else palette.surface,
                        shape = RoundedCornerShape(18.dp),
                        shadowElevation = if (isSelected) 4.dp else 0.dp,
                        border = BorderStroke(
                            if (isSelected) 2.dp else palette.borderWidth,
                            if (isSelected) palette.emerald else palette.border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plan_tier_${plan.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedPlan = plan },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = palette.emerald,
                                        unselectedColor = palette.textMuted
                                    )
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = plan.title,
                                            fontFamily = PlusJakartaFontFamily,
                                            color = palette.textPrimary,
                                            fontSize = 16.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        if (plan.savingsBadge != null) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                color = if (plan.isPopular) palette.emerald else palette.emeraldTint,
                                                shape = RoundedCornerShape(8.dp)
                                            ) {
                                                Text(
                                                    text = plan.savingsBadge,
                                                    fontFamily = PlusJakartaFontFamily,
                                                    color = if (plan.isPopular) palette.onPrimaryAction else palette.emerald,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = plan.resolve(serverPrices).billingDetail,
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textSecondary,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = plan.resolve(serverPrices).priceDisplay,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = palette.textPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = plan.period,
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Bloco de Ativação (Google Play Billing vs PIX Real Asaas)
        if (IS_PLAY_STORE_COMPLIANT_MODE) {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = palette.surface),
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Button(
                            onClick = {
                                val activity = context.findCheckoutActivity()
                                val productId = if (selectedPlan == ProPlanTier.ANUAL) {
                                    PlayBillingManager.SUBSCRIPTION_ID_ANNUAL
                                } else {
                                    PlayBillingManager.SUBSCRIPTION_ID_MONTHLY
                                }
                                if (activity != null) {
                                    PlayBillingManager.launchSubscriptionPurchase(activity, productId) { success, msg ->
                                        if (success) {
                                            HapticFeedbackHelper.vibrateSuccess(context)
                                            onPaymentSuccess()
                                        } else {
                                            Toast.makeText(context, msg ?: "Compra não concluída.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.emerald,
                                contentColor = palette.onPrimaryAction
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .testTag("play_billing_subscribe_button")
                        ) {
                            Text(
                                text = "ASSINAR POR ${resolvedSelected.totalChargeDisplay} NO GOOGLE PLAY",
                                fontFamily = PlusJakartaFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        } else {
            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = palette.surface),
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "Pagamento Instantâneo via PIX",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = statusBannerText,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center
                        )

                        OutlinedTextField(
                            value = payerName,
                            shape = RoundedCornerShape(12.dp),
                            onValueChange = { payerName = it; checkoutError = null },
                            label = { Text("Nome completo", fontFamily = PlusJakartaFontFamily, fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("input_startup_payer_name")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = payerPhone,
                                onValueChange = { payerPhone = it; checkoutError = null },
                                label = { Text("WhatsApp (DDD)", fontFamily = PlusJakartaFontFamily, fontSize = 12.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_startup_payer_phone")
                            )
                            OutlinedTextField(
                                value = payerCpfCnpj,
                                onValueChange = { payerCpfCnpj = it; checkoutError = null },
                                label = { Text("CPF / CNPJ", fontFamily = PlusJakartaFontFamily, fontSize = 12.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_startup_payer_cpf")
                            )
                        }

                        checkoutError?.let { err ->
                            Surface(
                                color = palette.dangerTint,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = err,
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.danger,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        if (activePixCode.isBlank()) {
                            Button(
                                onClick = {
                                    val cleanName = payerName.trim()
                                    val cleanPhone = payerPhone.filter { it.isDigit() }
                                    val cleanCpf = payerCpfCnpj.filter { it.isDigit() }

                                    if (cleanName.length < 3) {
                                        checkoutError = "Informe seu nome completo."
                                        return@Button
                                    }
                                    if (cleanPhone.length < 10) {
                                        checkoutError = "Informe um WhatsApp válido com DDD."
                                        return@Button
                                    }
                                    if (cleanCpf.length != 11 && cleanCpf.length != 14) {
                                        checkoutError = "CPF (11 dígitos) ou CNPJ (14 dígitos) obrigatório para emissão PIX."
                                        return@Button
                                    }

                                    payerPrefs.edit()
                                        .putString("payer_name", cleanName)
                                        .putString("payer_phone", payerPhone.trim())
                                        .putString("payer_cpf", payerCpfCnpj.trim())
                                        .apply()

                                    coroutineScope.launch {
                                        isGeneratingPix = true
                                        checkoutError = null
                                        val gateState = FirstMergeBilling.statusAwait(context)
                                        if (gateState is FirstMergeResult.Known && gateState.state.trialExpiresAt != null && !gateState.state.chargeDue) {
                                            isGeneratingPix = false
                                            checkoutError = "Você está no período grátis: nada é cobrado agora. A primeira cobrança só nasce na sua primeira mesclagem ou ao fim dos 7 dias — e é paga por você, por Pix."
                                            return@launch
                                        }
                                        val res = JarvisVpsApiClient.requestRecurrentPix(
                                            plan = selectedPlan.backendPlanKey,
                                            value = resolvedSelected.priceValue,
                                            phone = cleanPhone,
                                            cpfCnpj = cleanCpf,
                                            name = cleanName,
                                            deviceId = SubscriptionManager.getStableDeviceFingerprint(context),
                                            userUid = try { com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty() } catch (_: Throwable) { "" }
                                        )
                                        isGeneratingPix = false
                                        if (res.success && res.pixCopiaECola.isNotBlank()) {
                                            activeTransactionId = res.paymentId.ifBlank { res.subscriptionId }
                                            activePixCode = res.pixCopiaECola
                                            activeEncodedQr = res.encodedImage
                                            activeInvoiceUrl = res.invoiceUrl
                                            statusBannerText = "PIX oficial gerado no valor de ${resolvedSelected.totalChargeDisplay} (${selectedPlan.title}). Pague no app do seu banco."
                                        } else {
                                            checkoutError = res.errorMessage ?: "Falha ao conectar com o gateway Asaas."
                                        }
                                    }
                                },
                                enabled = !isGeneratingPix,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.emerald,
                                    contentColor = palette.onPrimaryAction
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .testTag("btn_generate_startup_pix")
                            ) {
                                if (isGeneratingPix) {
                                    CircularProgressIndicator(
                                        color = palette.onPrimaryAction,
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.5.dp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "GERANDO PIX OFICIAL...",
                                        fontFamily = PlusJakartaFontFamily,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 13.sp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Bolt,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "GERAR PIX DE ${resolvedSelected.totalChargeDisplay}",
                                        fontFamily = PlusJakartaFontFamily,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        } else {
                            qrBitmap?.let { bmp ->
                                Box(
                                    modifier = Modifier
                                        .size(180.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White)
                                        .padding(10.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Image(
                                        bitmap = bmp,
                                        contentDescription = "QR Code PIX Oficial Asaas",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }

                            Surface(
                                color = palette.cardSurface,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(palette.borderWidth, palette.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = activePixCode,
                                    color = palette.textPrimary,
                                    fontSize = 11.sp,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }

                            Button(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    val clip = ClipData.newPlainText("PIX Radar Coordinator", activePixCode)
                                    clipboard.setPrimaryClip(clip)
                                    isCopied = true
                                    HapticFeedbackHelper.vibrateSuccess(context)
                                    Toast.makeText(context, "Código PIX Copia-e-Cola copiado!", Toast.LENGTH_SHORT).show()
                                },
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = palette.emerald,
                                    contentColor = palette.onPrimaryAction
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp)
                                    .testTag("copy_pix_button")
                            ) {
                                Icon(
                                    imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isCopied) "CÓDIGO PIX COPIADO" else "COPIAR PIX COPIA E COLA",
                                    fontFamily = PlusJakartaFontFamily,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    coroutineScope.launch {
                                        isCheckingStatus = true
                                        val statusRes = JarvisVpsApiClient.checkPixStatus(activeTransactionId)
                                        isCheckingStatus = false
                                        if (statusRes.isConfirmed) {
                                            val resolvedTok = statusRes.authToken.ifBlank { statusRes.activationKey }
                                            if (resolvedTok.isNotBlank()) {
                                                SubscriptionManager.setAuthToken(resolvedTok)
                                            }
                                            when (selectedPlan) {
                                                ProPlanTier.SEMANAL -> SubscriptionManager.activateWeeklySubscription()
                                                ProPlanTier.MENSAL -> SubscriptionManager.activateMonthlySubscription()
                                                ProPlanTier.ANUAL -> SubscriptionManager.activateAnnualSubscription()
                                            }
                                            HapticFeedbackHelper.vibrateSuccess(context)
                                            Toast.makeText(context, "Pagamento confirmado!", Toast.LENGTH_LONG).show()
                                            onPaymentSuccess()
                                        } else {
                                            Toast.makeText(context, statusRes.message, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                enabled = !isCheckingStatus,
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(palette.borderWidth, palette.emerald),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(54.dp)
                                    .testTag("btn_confirm_startup_pix")
                            ) {
                                Text(
                                    text = if (isCheckingStatus) "VERIFICANDO NO BANCO..." else "JÁ PAGUEI • CONFIRMAR AGORA",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.emerald,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val targetUrl = activeInvoiceUrl.ifBlank {
                                    AsaasCheckoutManager.getCheckoutUrl(selectedPlan.id)
                                }
                                try {
                                    val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(browserIntent)
                                } catch (_: Exception) {
                                    AsaasCheckoutManager.openCheckout(context, selectedPlan.id, selectedPlan.title)
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(palette.borderWidth, palette.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("asaas_card_checkout_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = palette.textSecondary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Abrir Fatura Oficial (PIX / Cartão / Boleto)",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // 4. Selos de Confiança, Expiração e Suporte
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = palette.emerald,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (IS_PLAY_STORE_COMPLIANT_MODE) {
                        "Cancelamento a qualquer momento • Assinatura Google Play"
                    } else {
                        "Processado via Asaas / BACEN • Suporte: ${RadarAppConstants.SUPPORT_EMAIL}"
                    },
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
