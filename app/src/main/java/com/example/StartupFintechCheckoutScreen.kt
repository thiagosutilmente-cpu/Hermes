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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

// -----------------------------------------------------------------------------
// CHECKOUT FINTECH PROFISSIONAL (MODO APK DIRETO FORA DA PLAY STORE / ASAAS PIX)
// -----------------------------------------------------------------------------
// Defina true para builds enviados à Google Play Store (sem links externos de cobrança digital);
// defina false para builds APK distribuídos diretamente fora da loja.
const val IS_PLAY_STORE_COMPLIANT_MODE = false

enum class ProPlanTier(
    val id: String,
    val backendPlanKey: String,
    val title: String,
    val priceDisplay: String,
    val priceValue: Double,
    val period: String,
    val savingsBadge: String?,
    val isPopular: Boolean
) {
    SEMANAL("weekly", "PRO_WEEKLY", "Semanal", "R$ 25,00", 25.00, "/ semana", "MAIS ESCOLHIDO", true),
    MENSAL("monthly", "PRO_MONTHLY", "Mensal", "R$ 99,90", 99.90, "/ mês", "FLEXÍVEL", false),
    ANUAL("annual", "PRO_ANNUAL", "Anual VIP", "R$ 650,00", 650.00, "/ ano", "MELHOR VALOR", false)
}

private tailrec fun Context.findCheckoutActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findCheckoutActivity()
    else -> null
}

@Composable
fun StartupFintechCheckoutScreen(
    onPaymentSuccess: () -> Unit = {}
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val coroutineScope = rememberCoroutineScope()

    val payerPrefs = remember { context.getSharedPreferences("radar_payer_profile_prefs", Context.MODE_PRIVATE) }
    var selectedPlan by remember { mutableStateOf(ProPlanTier.SEMANAL) }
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
    var statusBannerText by remember { mutableStateOf("Preencha seus dados e gere o PIX real no gateway Asaas.") }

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

    // Polling automático após gerar uma cobrança PIX real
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
                Toast.makeText(context, "🎉 PIX confirmado! Plano PRO ativado.", Toast.LENGTH_LONG).show()
                onPaymentSuccess()
                break
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Cabeçalho Seguro
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    color = palette.pixTeal.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = palette.pixTeal,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (IS_PLAY_STORE_COMPLIANT_MODE) {
                                "ASSINATURA PRO • GOOGLE PLAY & LICENÇA"
                            } else {
                                "APK DIRETO • PIX ASAAS TEMPO REAL"
                            },
                            color = palette.pixTeal,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "Turbine Seus Ganhos com o PRO",
                    color = palette.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = "Mesclagem profunda por categorias, leitura na tela, voz no capacete e filtro anti-prejuízo.",
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp)
                )
            }
        }

        // 2. Seletor de Planos
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ProPlanTier.values().forEach { plan ->
                    val isSelected = selectedPlan == plan
                    Surface(
                        onClick = {
                            selectedPlan = plan
                            // Ao trocar o plano, limpa QR anterior para evitar pagar código de valor diferente
                            activePixCode = ""
                            activeEncodedQr = ""
                            activeTransactionId = ""
                            activeInvoiceUrl = ""
                            isCopied = false
                            checkoutError = null
                        },
                        color = if (isSelected) palette.cardSurface else palette.surface,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(
                            if (isSelected) 2.dp else palette.borderWidth,
                            if (isSelected) palette.pixTeal else palette.border
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("plan_tier_${plan.id}")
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
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedPlan = plan },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = palette.pixTeal,
                                        unselectedColor = palette.textMuted
                                    )
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = plan.title,
                                            color = palette.textPrimary,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (plan.savingsBadge != null) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                color = if (plan.isPopular) palette.emerald else palette.pixTeal,
                                                shape = RoundedCornerShape(6.dp)
                                            ) {
                                                Text(
                                                    text = plan.savingsBadge,
                                                    color = Color.White,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Black,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = if (IS_PLAY_STORE_COMPLIANT_MODE) {
                                            "Ativação segura via conta ou Google Play"
                                        } else {
                                            "Liberação automática via PIX Asaas"
                                        },
                                        color = palette.textSecondary,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = plan.priceDisplay,
                                    color = palette.textPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = plan.period,
                                    color = palette.textSecondary,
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
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("play_billing_subscribe_button")
                        ) {
                            Text("ASSINAR VIA GOOGLE PLAY", color = Color.White, fontWeight = FontWeight.Black)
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
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Pagamento Instantâneo via PIX (Asaas)",
                            color = palette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = statusBannerText,
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )

                        // Formulário real de emissão BACEN/Asaas
                        OutlinedTextField(
                            value = payerName,
                            onValueChange = { payerName = it; checkoutError = null },
                            label = { Text("Nome completo", fontSize = 11.sp) },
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
                                label = { Text("WhatsApp (DDD)", fontSize = 11.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_startup_payer_phone")
                            )
                            OutlinedTextField(
                                value = payerCpfCnpj,
                                onValueChange = { payerCpfCnpj = it; checkoutError = null },
                                label = { Text("CPF / CNPJ", fontSize = 11.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("input_startup_payer_cpf")
                            )
                        }

                        checkoutError?.let { err ->
                            Text(
                                text = err,
                                color = Color(0xFFFF4D4D),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center
                            )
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
                                        val res = JarvisVpsApiClient.requestRecurrentPix(
                                            plan = selectedPlan.backendPlanKey,
                                            value = selectedPlan.priceValue,
                                            phone = cleanPhone,
                                            cpfCnpj = cleanCpf,
                                            name = cleanName
                                        )
                                        isGeneratingPix = false
                                        if (res.success && res.pixCopiaECola.isNotBlank()) {
                                            activeTransactionId = res.paymentId.ifBlank { res.subscriptionId }
                                            activePixCode = res.pixCopiaECola
                                            activeEncodedQr = res.encodedImage
                                            activeInvoiceUrl = res.invoiceUrl
                                            statusBannerText = "PIX oficial gerado para ${selectedPlan.title} (${selectedPlan.priceDisplay}). Pague no app do seu banco."
                                        } else {
                                            checkoutError = res.errorMessage ?: "Falha ao conectar com o gateway Asaas."
                                        }
                                    }
                                },
                                enabled = !isGeneratingPix,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.pixTeal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("btn_generate_startup_pix")
                            ) {
                                if (isGeneratingPix) {
                                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("GERANDO PIX OFICIAL...", color = Color.White, fontWeight = FontWeight.Black, fontSize = 12.sp)
                                } else {
                                    Icon(imageVector = Icons.Default.Bolt, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("GERAR PIX ASAAS (${selectedPlan.priceDisplay})", color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp)
                                }
                            }
                        } else {
                            // Exibe QR Code real retornado em Base64 pelo gateway Asaas
                            qrBitmap?.let { bmp ->
                                Box(
                                    modifier = Modifier
                                        .size(170.dp)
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
                                color = Color(0xFF0A0F1A),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = activePixCode,
                                    color = Color(0xFF94A3B8),
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(10.dp)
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
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isCopied) palette.emerald else palette.pixTeal
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                                    .testTag("copy_pix_button")
                            ) {
                                Icon(
                                    imageVector = if (isCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (isCopied) "CÓDIGO PIX COPIADO!" else "COPIAR PIX COPIA E COLA",
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }

                            Button(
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
                                            Toast.makeText(context, "🎉 Pagamento confirmado!", Toast.LENGTH_LONG).show()
                                            onPaymentSuccess()
                                        } else {
                                            Toast.makeText(context, statusRes.message, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                enabled = !isCheckingStatus,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("btn_confirm_startup_pix")
                            ) {
                                Text(
                                    text = if (isCheckingStatus) "VERIFICANDO NO BANCO..." else "JÁ PAGUEI / CONFIRMAR AGORA ✅",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Black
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
                            Icon(imageVector = Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp), tint = palette.textSecondary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Abrir Fatura Oficial (PIX / Cartão / Boleto)",
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // 4. Selos de Confiança e Garantia
        item {
            Text(
                text = if (IS_PLAY_STORE_COMPLIANT_MODE) {
                    "🛡️ Cancelamento fácil a qualquer momento • Assinatura Google Play"
                } else {
                    "🛡️ APK Direto Oficial • Processado em tempo real via Asaas / BACEN"
                },
                color = palette.textMuted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
            )
        }
    }
}
