package com.example

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * FcmRealtimeOfferAlertCard
 *
 * Banners reativos de alertas em tempo real (Blitz, Mesclagem Multi-App e Oferta FCM),
 * 100% integrados ao Design System (Noturno + Modo Sol), com alvos >= 48dp e texto >= 11sp.
 */
@Composable
fun FcmRealtimeOfferAlertCard(
    onAcceptOffer: (RadarOffer) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val fcmAlert by RadarFirebaseMessagingService.latestPushOffer.collectAsState()
    var isDismissed by remember { mutableStateOf(false) }
    var currentOfferId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(fcmAlert?.offerId) {
        if (fcmAlert != null && fcmAlert?.offerId != currentOfferId) {
            currentOfferId = fcmAlert?.offerId
            isDismissed = false
        }
    }

    LaunchedEffect(fcmAlert?.offerId, isDismissed) {
        if (fcmAlert != null && !isDismissed) {
            delay(25000L)
            isDismissed = true
        }
    }

    val blitzAlert by RadarFirebaseMessagingService.latestBlitzAlert.collectAsState()
    val comboAlert by RadarFirebaseMessagingService.latestMergedComboPush.collectAsState()
    val ttsEngine = remember { OfferTextToSpeechEngine.getInstance(context) }
    val ttsState by ttsEngine.engineState.collectAsState()

    // 1. BANNER DE ALERTA CRÍTICO DE BLITZ / INTERDIÇÃO
    AnimatedVisibility(
        visible = blitzAlert != null,
        enter = fadeIn(tween(200)) + slideInVertically(tween(250)) { -it },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(200)) { -it },
        modifier = modifier
    ) {
        val currentBlitz = blitzAlert
        if (currentBlitz != null) {
            val infiniteTransition = rememberInfiniteTransition(label = "pulse_blitz")
            val pulseAlpha by infiniteTransition.animateFloat(
                initialValue = 0.55f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(650, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulse_blitz_border"
            )

            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .border(
                        width = 2.dp,
                        brush = Brush.horizontalGradient(
                            listOf(palette.danger.copy(alpha = pulseAlpha), palette.amber.copy(alpha = pulseAlpha))
                        ),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .testTag("fcm_critical_blitz_alert_banner")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = "Alerta crítico",
                                tint = palette.danger,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "ALERTA NA VIA: BLITZ CONFIRMADA",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.5.sp
                            )
                        }

                        Surface(
                            color = palette.dangerTint,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = currentBlitz.severity.uppercase(),
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.danger,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = currentBlitz.location,
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.ExtraBold
                    )

                    if (currentBlitz.direction.isNotEmpty()) {
                        Text(
                            text = "Sentido: ${currentBlitz.direction}",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.amber,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Text(
                        text = currentBlitz.details,
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                ttsEngine.speak(
                                    currentBlitz.voiceAlert,
                                    android.speech.tts.TextToSpeech.QUEUE_FLUSH
                                )
                                HapticFeedbackHelper.vibrateBlitzUrgent(context)
                            },
                            border = BorderStroke(palette.borderWidth, palette.amber),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.amber),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(50.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VolumeUp,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Ouvir",
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = { RadarFirebaseMessagingService.clearLatestBlitz() },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.2f)
                                .height(50.dp)
                        ) {
                            Text(
                                text = "Entendido",
                                fontFamily = PlusJakartaFontFamily,
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    // 2. BANNER DE NOVA MESCLAGEM MULTI-APP VIA FCM PUSH
    AnimatedVisibility(
        visible = comboAlert != null,
        enter = fadeIn(tween(200)) + slideInVertically(tween(250)) { -it },
        exit = fadeOut(tween(150)) + slideOutVertically(tween(200)) { -it },
        modifier = modifier
    ) {
        val currentCombo = comboAlert
        if (currentCombo != null) {
            val infiniteTransition = rememberInfiniteTransition(label = "pulse_combo")
            val pulseAlpha by infiniteTransition.animateFloat(
                initialValue = 0.55f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(800, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulse_combo_border"
            )

            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .border(
                        width = 2.dp,
                        color = palette.emerald.copy(alpha = pulseAlpha),
                        shape = RoundedCornerShape(20.dp)
                    )
                    .testTag("fcm_merged_combo_alert_banner")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = "Mesclagem compatível",
                                tint = palette.emerald,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "MESCLAGEM COMPATÍVEL · 2 ENTREGAS",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.emerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.5.sp
                            )
                        }

                        Surface(
                            color = palette.emeraldTint,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "${currentCombo.app1} + ${currentCombo.app2}".uppercase(),
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.emerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = "GANHO NA SAÍDA",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = String.format(Locale("pt", "BR"), "R$ %.2f", currentCombo.totalPayout),
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.emerald,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "ESTIMATIVA / HORA",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = String.format(Locale("pt", "BR"), "R$ %.0f/h", currentCombo.netProfitPerHour),
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.textPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        color = palette.cardSurface,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(palette.borderWidth, palette.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "1. ${currentCombo.app1}: ${currentCombo.restaurant1} (R$ ${String.format(Locale("pt", "BR"), "%.2f", currentCombo.payout1)})",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "2. ${currentCombo.app2}: ${currentCombo.restaurant2} (R$ ${String.format(Locale("pt", "BR"), "%.2f", currentCombo.payout2)})",
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.AltRoute,
                            contentDescription = null,
                            tint = palette.amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Desvio de só ${currentCombo.extraDeviationMeters} m • ${currentCombo.corridorLabel}",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { RadarFirebaseMessagingService.clearLatestCombo() },
                            border = BorderStroke(palette.borderWidth, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textSecondary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                        ) {
                            Text(
                                text = "Recusar",
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = {
                                AssistedQuickSwitchManager.getInstance(context).executeComboQuickSwitch(
                                    primaryApp = currentCombo.app1,
                                    primaryPackage = when (currentCombo.app1.lowercase()) {
                                        "ifood" -> AssistedQuickSwitchManager.PACKAGE_IFOOD
                                        "99", "99food", "99 moto" -> AssistedQuickSwitchManager.PACKAGE_99
                                        "rappi" -> AssistedQuickSwitchManager.PACKAGE_RAPPI
                                        else -> AssistedQuickSwitchManager.PACKAGE_UBER
                                    },
                                    secondaryApp = currentCombo.app2,
                                    secondaryPackage = when (currentCombo.app2.lowercase()) {
                                        "ifood" -> AssistedQuickSwitchManager.PACKAGE_IFOOD
                                        "99", "99food", "99 moto" -> AssistedQuickSwitchManager.PACKAGE_99
                                        "rappi" -> AssistedQuickSwitchManager.PACKAGE_RAPPI
                                        else -> AssistedQuickSwitchManager.PACKAGE_UBER
                                    }
                                )
                                RadarFirebaseMessagingService.clearLatestCombo()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.emerald,
                                contentColor = palette.onPrimaryAction
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.8f)
                                .height(54.dp)
                                .testTag("fcm_accept_combo_button")
                        ) {
                            Text(
                                text = "ACEITAR MESCLAGEM",
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }

    // 3. BANNER DE OFERTA INDIVIDUAL EM TEMPO REAL (FCM)
    val alert = fcmAlert

    AnimatedVisibility(
        visible = alert != null && !isDismissed,
        enter = fadeIn(tween(250)) + slideInVertically(tween(300)) { -it },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(250)) { -it },
        modifier = modifier
    ) {
        if (alert != null) {
            val isGoodDeal = alert.decision == "ACCEPT" || alert.gainPerKm >= 2.0
            val accentColor = if (isGoodDeal) palette.emerald else palette.danger

            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp)
                    .border(
                        width = 1.8.dp,
                        color = accentColor,
                        shape = RoundedCornerShape(20.dp)
                    )
                    .testTag("fcm_realtime_offer_alert_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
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
                                    .background(accentColor)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "NOVA OFERTA EM TEMPO REAL",
                                fontFamily = PlusJakartaFontFamily,
                                color = accentColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.5.sp
                            )
                        }

                        Surface(
                            color = palette.cardSurface,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(palette.borderWidth, palette.border)
                        ) {
                            Text(
                                text = alert.appName.uppercase(),
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = alert.restaurant,
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = palette.cardSurface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp)) {
                                Text(
                                    text = "VALOR",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = String.format(Locale("pt", "BR"), "R$ %.2f", alert.value),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = palette.emerald,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        Surface(
                            color = palette.cardSurface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp)) {
                                Text(
                                    text = "DISTÂNCIA",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = String.format(Locale("pt", "BR"), "%.1f km", alert.distanceKm),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = palette.textPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        Surface(
                            color = if (isGoodDeal) palette.emeraldTint else palette.dangerTint,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1.1f)
                        ) {
                            Column(modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp)) {
                                Text(
                                    text = "POR KM",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = String.format(Locale("pt", "BR"), "R$ %.2f", alert.gainPerKm),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = accentColor,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        color = palette.cardSurface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(10.dp)
                        ) {
                            Icon(
                                imageVector = if (isGoodDeal) Icons.Default.CheckCircle else Icons.Default.Warning,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = alert.voiceAlert,
                                fontFamily = PlusJakartaFontFamily,
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Barra de áudio TTS com botão Repetir Voz >= 48dp
                    Surface(
                        color = palette.cardSurface,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            palette.borderWidth,
                            if (ttsState.isSpeaking) palette.emerald else palette.border
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (ttsState.isSpeaking) Icons.Default.VolumeUp else Icons.Default.Headphones,
                                    contentDescription = null,
                                    tint = if (ttsState.isSpeaking) palette.emerald else palette.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = if (ttsState.isSpeaking) "Falando no capacete..." else "Áudio de voz ativo",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = if (ttsState.isSpeaking) palette.emerald else palette.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            OutlinedButton(
                                onClick = { ttsEngine.speakFcmOffer(alert) },
                                border = BorderStroke(palette.borderWidth, palette.amber),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.amber),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("fcm_replay_tts_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Repetir",
                                    fontFamily = PlusJakartaFontFamily,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                isDismissed = true
                                RadarFirebaseMessagingService.clearLatestOffer()
                            },
                            border = BorderStroke(palette.borderWidth, palette.border),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textSecondary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                        ) {
                            Text(
                                text = "Recusar",
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Button(
                            onClick = {
                                val radarOffer = RadarOffer(
                                    id = alert.offerId,
                                    appName = alert.appName,
                                    restaurant = alert.restaurant,
                                    value = alert.value,
                                    distanceKm = alert.distanceKm,
                                    timeMinutes = (alert.distanceKm * 3.0).toInt().coerceAtLeast(8),
                                    neuralDecision = NeuralDecision(
                                        decision = if (alert.decision == "ACCEPT") "accept" else "decline",
                                        confidence = 0.96,
                                        reason = alert.voiceAlert
                                    )
                                )
                                onAcceptOffer(radarOffer)
                                isDismissed = true
                                RadarFirebaseMessagingService.clearLatestOffer()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.emerald,
                                contentColor = palette.onPrimaryAction
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.6f)
                                .height(54.dp)
                                .testTag("fcm_accept_offer_button")
                        ) {
                            Text(
                                text = "ACEITAR ENTREGA",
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

/**
 * FcmStatusDiagnosticsCard
 *
 * Diagnóstico de conectividade FCM e voz TTS, 100% compatível com Modo Sol.
 * Botões de simulação ficam ocultos em builds de produção (BuildConfig.DEBUG).
 */
@Composable
fun FcmStatusDiagnosticsCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val fcmToken by RadarFirebaseMessagingService.fcmTokenState.collectAsState()
    val syncState by RadarBackendSyncManager.syncState.collectAsState()
    val ttsEngine = remember { OfferTextToSpeechEngine.getInstance(context) }
    val ttsState by ttsEngine.engineState.collectAsState()

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(palette.borderWidth, palette.border),
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = palette.emerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Alertas em Tempo Real & Voz",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Surface(
                    color = if (fcmToken.isNotEmpty()) palette.emeraldTint else palette.amberTint,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = if (fcmToken.isNotEmpty()) "ATIVO" else "CONECTANDO",
                        fontFamily = PlusJakartaFontFamily,
                        color = if (fcmToken.isNotEmpty()) palette.emerald else palette.amber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Surface(
                color = palette.cardSurface,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Headphones,
                            contentDescription = null,
                            tint = if (ttsState.isReady) palette.emerald else palette.amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Voz: ${if (ttsState.isReady) "Pronta (pt-BR)" else "Inicializando..."}",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Text(
                        text = String.format(Locale.US, "%.2fx", ttsState.speechRate),
                        fontFamily = JetBrainsMonoFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        ttsEngine.speak(
                            RadarVoiceSignature.formatMergeAnnouncement(
                                deliveriesCount = 2,
                                totalRevenueBrl = 41.50,
                                extraDeviationMeters = 700,
                                delayRiskMinutes = 0
                            ),
                            android.speech.tts.TextToSpeech.QUEUE_FLUSH
                        )
                    },
                    border = BorderStroke(palette.borderWidth, palette.border),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("test_tts_audio_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = null,
                        tint = palette.emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Testar Voz",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (RadarAppConstants.isSimulationEnabled) {
                    OutlinedButton(
                        onClick = {
                            RadarFirebaseMessagingService.simulateIncomingMergedCombo(
                                context = context,
                                app1 = "iFood",
                                restaurant1 = "Madero Paulista",
                                payout1 = 22.50,
                                app2 = "99Food",
                                restaurant2 = "Drogaria Augusta",
                                payout2 = 19.00
                            )
                        },
                        border = BorderStroke(palette.borderWidth, palette.emerald),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("simulate_fcm_combo_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Debug Combo",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.emerald,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (RadarAppConstants.isSimulationEnabled) {
                Text(
                    text = "Servidor: ${syncState.serverUrl}",
                    fontFamily = JetBrainsMonoFontFamily,
                    color = palette.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
