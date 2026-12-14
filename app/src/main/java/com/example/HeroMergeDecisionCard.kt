package com.example

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/**
 * HeroMergeDecisionCard
 *
 * Card-Herói de decisão em 3 segundos para Mesclagem de Entregas (Fase 3 + Fase 4):
 * - Topo: Pill MESCLAGEM · 2 ENTREGAS + Apps + badge opcional VOLTA PARA ZONA QUENTE
 * - Valor em destaque tabular (JetBrains Mono 34sp) + R$/km + líquido estimado
 * - Custo em linguagem de rua ("Desvio de só 700 m" • "+9 min · mesmo sentido")
 * - Linha visual da rota (A Coleta 1 — B Coleta 2 — 1 Entrega 1 — 2 Entrega 2)
 * - Guardião de Reputação (aviso de prazo/atraso antes do aceite)
 * - Ação principal de 56dp ("ACEITAR MESCLAGEM") + secundária 48dp ("Recusar")
 * - Divulgação progressiva: "Por que essa mesclagem é boa?" -> explicação humana -> passos ->
 *   botão opcional "Ver detalhes técnicos" (esconde ângulo/espera/SLA para não poluir a decisão)
 */
@Composable
fun HeroMergeDecisionCard(
    combo: MergedDeliveryCombo,
    position: Int = 1,
    onAcceptCombo: () -> Unit,
    onDismissCombo: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val ttsEngine = remember { OfferTextToSpeechEngine.getInstance(context) }

    val insights = remember(combo.id, combo.slaSafetyScore, combo.extraDeviationMeters) {
        SmartMergeIntelligenceManager.analyzeCombo(context, combo)
    }

    var showWhyExpanded by remember { mutableStateOf(false) }
    var showTechnicalDetails by remember { mutableStateOf(false) }

    val ratePerKm = if (combo.combinedDistanceKm > 0.0) {
        combo.totalGrossRevenue / combo.combinedDistanceKm
    } else {
        0.0
    }

    val deviationText = if (combo.extraDeviationMeters <= 120) {
        "Quase sem desvio"
    } else if (combo.extraDeviationMeters >= 1000) {
        String.format(Locale("pt", "BR"), "Desvio de %.1f km", combo.extraDeviationMeters / 1000.0)
    } else {
        "Desvio de só ${combo.extraDeviationMeters} m"
    }

    val extraMinLabel = if (combo.estimatedExtraMinutes <= 1) {
        "+1 min · mesmo sentido"
    } else {
        "+${combo.estimatedExtraMinutes} min · mesmo sentido"
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(if (position == 1) 2.dp else palette.borderWidth, if (position == 1) palette.emerald else palette.border),
        elevation = CardDefaults.cardElevation(defaultElevation = if (palette.isNight) 6.dp else 2.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("hero_merge_decision_card_$position")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Cabeçalho: Pill MESCLAGEM + Apps + Botão Ouvir Voz (48dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            color = palette.emeraldTint,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Layers,
                                    contentDescription = null,
                                    tint = palette.emerald,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "MESCLAGEM · 2 ENTREGAS",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.emerald,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        if (insights.isReturnToHotZone) {
                            Surface(
                                color = palette.amberTint,
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Undo,
                                        contentDescription = null,
                                        tint = palette.amber,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "VOLTA",
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.amber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }

                    Text(
                        text = "${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName} • Mesmo corredor",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Botão ouvir voz-assinatura >= 48dp
                Surface(
                    onClick = {
                        ttsEngine.speakMergeSignature(
                            deliveriesCount = 2,
                            totalRevenueBrl = combo.totalGrossRevenue,
                            extraDeviationMeters = combo.extraDeviationMeters,
                            delayRiskMinutes = insights.estimatedDelayRiskMinutes,
                            isReturnToHotZone = insights.isReturnToHotZone
                        )
                    },
                    shape = CircleShape,
                    color = palette.cardSurface,
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("hero_merge_speak_button_$position")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Ouvir resumo da mesclagem",
                            tint = palette.emerald,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // 2. Valor Herói Tabular (34sp JetBrains Mono) + Contexto R$/km e Líquido Estimado
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = String.format(Locale("pt", "BR"), "R$ %.2f", combo.totalGrossRevenue),
                        fontFamily = JetBrainsMonoFontFamily,
                        color = palette.emerald,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = String.format(Locale("pt", "BR"), "R$ %.2f/km", ratePerKm),
                        fontFamily = JetBrainsMonoFontFamily,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 5.dp)
                    )
                }

                Text(
                    text = String.format(
                        Locale("pt", "BR"),
                        "nessa saída · %.1f km totais · líquido estimado R$ %.2f",
                        combo.combinedDistanceKm,
                        combo.netProfit
                    ),
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            // 3. Custo em linguagem de rua (Desvio + Tempo extra)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = palette.cardSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.AltRoute,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = deviationText,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    color = palette.cardSurface,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = palette.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = extraMinLabel,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 4. Linha Visual da Rota (A Coleta 1 — B Coleta 2 — 1 Entrega 1 — 2 Entrega 2)
            Surface(
                color = palette.cardSurface,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(palette.borderWidth, palette.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        RouteTimelineNode(badge = "A", label = "Coleta 1", highlight = true)
                        RouteTimelineConnector()
                        RouteTimelineNode(badge = "B", label = "Coleta 2", highlight = true)
                        RouteTimelineConnector()
                        RouteTimelineNode(badge = "1", label = "Entrega 1", highlight = false)
                        RouteTimelineConnector()
                        RouteTimelineNode(badge = "2", label = "Entrega 2", highlight = false)
                    }

                    HorizontalDivider(color = palette.border.copy(alpha = 0.6f))

                    Text(
                        text = "A: ${combo.primaryOffer.restaurantName} (${combo.primaryOffer.appName}) • B: ${combo.secondaryOffer.restaurantName} (${combo.secondaryOffer.appName})",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 5. Guardião de Reputação (Risco de prazo claro ANTES de aceitar)
            Surface(
                color = if (insights.hasHighDelayRisk) palette.amberTint else palette.emeraldTint,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (insights.hasHighDelayRisk) Icons.Default.Warning else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = if (insights.hasHighDelayRisk) palette.amber else palette.emerald,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = insights.reputationGuardMessage,
                        fontFamily = PlusJakartaFontFamily,
                        color = if (insights.hasHighDelayRisk) palette.amber else palette.emerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Destaque opcional da Fase 4 (Mesclagem da Volta / Memória de Corredores)
            insights.returnZoneHint?.let { returnHint ->
                Text(
                    text = returnHint,
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            insights.corridorMemoryHint?.let { memHint ->
                Text(
                    text = memHint,
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.emerald,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // 6. Ação Primária (56dp) + Secundária (48dp)
            Button(
                onClick = onAcceptCombo,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.emerald,
                    contentColor = palette.onPrimaryAction
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("hero_merge_accept_button_$position")
            ) {
                Text(
                    text = "ACEITAR MESCLAGEM",
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.5.sp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onDismissCombo,
                    border = BorderStroke(palette.borderWidth, palette.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("hero_merge_decline_button_$position")
                ) {
                    Text(
                        text = "Recusar",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = { showWhyExpanded = !showWhyExpanded },
                    border = BorderStroke(palette.borderWidth, palette.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.45f)
                        .height(48.dp)
                        .testTag("hero_merge_why_button_$position")
                ) {
                    Text(
                        text = if (showWhyExpanded) "Ocultar motivo" else "Por que é boa?",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = if (showWhyExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 7. Divulgação Progressiva: Explicação humana -> Passos -> Detalhes técnicos opcionais
            AnimatedVisibility(
                visible = showWhyExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HorizontalDivider(color = palette.border)

                    Text(
                        text = combo.recommendationReason.ifBlank {
                            "As duas coletas e entregas seguem no mesmo corredor, aumentando o ganho da saída com pouco desvio."
                        },
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )

                    Text(
                        text = insights.postAcceptPauseReminder,
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.amber,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    if (combo.executionSteps.isNotEmpty()) {
                        Surface(
                            color = palette.cardSurface,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "ORDEM SUGERIDA",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                combo.executionSteps.forEach { step ->
                                    Text(
                                        text = step,
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textPrimary,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )
                                }
                            }
                        }
                    }

                    TextButton(
                        onClick = { showTechnicalDetails = !showTechnicalDetails },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = if (showTechnicalDetails) "Ocultar detalhes técnicos" else "Ver detalhes técnicos",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    AnimatedVisibility(visible = showTechnicalDetails) {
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
                                    text = String.format(
                                        Locale("pt", "BR"),
                                        "Score SLA: %d%% • Alinhamento: %.0f° • Estimativa/h: R$ %.0f/h",
                                        combo.slaSafetyScore,
                                        combo.corridorAlignmentDeg,
                                        combo.netProfitPerHour
                                    ),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = palette.textSecondary,
                                    fontSize = 11.sp
                                )
                                Text(
                                    text = String.format(
                                        Locale("pt", "BR"),
                                        "Combustível estimado: R$ %.2f • Coleta +%dm • Entrega +%dm",
                                        combo.fuelCostEstimated,
                                        combo.pickupDeviationMeters,
                                        combo.dropoffDeviationMeters
                                    ),
                                    fontFamily = JetBrainsMonoFontFamily,
                                    color = palette.textMuted,
                                    fontSize = 11.sp
                                )
                                if (combo.categoryCompatibilityReason.isNotBlank()) {
                                    Text(
                                        text = combo.categoryCompatibilityReason,
                                        fontFamily = PlusJakartaFontFamily,
                                        color = palette.textSecondary,
                                        fontSize = 11.sp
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
private fun RouteTimelineNode(
    badge: String,
    label: String,
    highlight: Boolean
) {
    val palette = LocalCockpitPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(if (highlight) palette.emerald else palette.surface)
                .then(
                    if (!highlight) Modifier.background(palette.surface) else Modifier
                ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = badge,
                fontFamily = JetBrainsMonoFontFamily,
                color = if (highlight) palette.onPrimaryAction else palette.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = label,
            fontFamily = PlusJakartaFontFamily,
            color = palette.textMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun RowScope.RouteTimelineConnector() {
    val palette = LocalCockpitPalette.current
    Box(
        modifier = Modifier
            .weight(1f)
            .padding(horizontal = 4.dp, vertical = 12.dp)
            .height(2.dp)
            .background(palette.border)
    )
}
