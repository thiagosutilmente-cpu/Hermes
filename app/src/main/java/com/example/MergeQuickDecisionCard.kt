package com.example

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/**
 * MergeQuickDecisionCard — cartão de decisão da mesclagem em poucos toques.
 *
 * É a tela que o deep link do alerta (notificação/bolha) abre: a mesclagem
 * específica, com tudo que decide (A + B, valor somado, desvio, R$/km) e os
 * 3 botões de 1 toque definidos em [MergeCardAction]:
 * - "Ver no app": abre o app da entrega a aceitar (aceitar é do entregador);
 * - "Pausar outros apps": inicia o fluxo guiado já existente;
 * - "Ignorar": dispensa o combo e ele nunca volta a alertar.
 *
 * Segurança: com o veículo em movimento (trava de velocidade ativa ou
 * > 10 km/h), os botões de ação ficam desabilitados — o cartão espera o
 * entregador parar. "Ignorar" continua disponível (é descarte, não decisão
 * de rota). O Radar nunca toca nos outros apps.
 */
@Composable
fun MergeQuickDecisionCard(
    combo: MergedDeliveryCombo,
    onAction: (MergeCardAction) -> Unit,
    modifier: Modifier = Modifier,
    awaitingAccept: Boolean = false,
    targetAppName: String = ""
) {
    val palette = LocalCockpitPalette.current
    val locationState by LocationService.globalLocationState.collectAsState()
    val isMoving = locationState.isSafetyLockActive || locationState.currentSpeedKmh > 10.0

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

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(2.dp, palette.emerald),
        elevation = CardDefaults.cardElevation(defaultElevation = if (palette.isNight) 6.dp else 2.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("merge_quick_decision_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
                            text = "MESCLAGEM DO ALERTA",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.emerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName}",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = "A: ${combo.primaryOffer.restaurantName} • B: ${combo.secondaryOffer.restaurantName}",
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = String.format(Locale("pt", "BR"), "R$ %.2f", combo.totalGrossRevenue),
                    fontFamily = JetBrainsMonoFontFamily,
                    color = palette.emerald,
                    fontSize = 32.sp,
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
                            text = "+${combo.estimatedExtraMinutes} min · mesmo sentido",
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

            if (awaitingAccept) {
                // Coreografia de aceite: a intenção já foi registrada e o app alvo
                // aberto; falta o aceite do entregador LÁ e a confirmação da leitura.
                Surface(
                    color = palette.emeraldTint,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("merge_quick_awaiting")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = palette.emerald,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Aguardando você aceitar no app da $targetAppName — o Radar confirma sozinho pela leitura da tela.",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = 16.sp
                        )
                    }
                }
            }

            if (isMoving) {
                Text(
                    text = "Você está em movimento: pare para decidir com segurança. O cartão fica aqui esperando.",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("merge_quick_moving_notice")
                )
            }

            // Botão 1 (56dp): Ver no app — abre o app da entrega a aceitar.
            Button(
                onClick = { onAction(MergeCardAction.OPEN_APP) },
                enabled = !isMoving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.emerald,
                    contentColor = palette.onPrimaryAction
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .testTag("merge_quick_open_app")
            ) {
                Icon(
                    imageVector = Icons.Default.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Ver no app",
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
                // Botão 2 (48dp): Pausar outros apps — inicia o fluxo guiado.
                OutlinedButton(
                    onClick = { onAction(MergeCardAction.START_PAUSE_GUIDE) },
                    enabled = !isMoving,
                    border = BorderStroke(palette.borderWidth, palette.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.45f)
                        .height(48.dp)
                        .testTag("merge_quick_pause")
                ) {
                    Icon(
                        imageVector = Icons.Default.PauseCircle,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Pausar outros apps",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Botão 3 (48dp): Ignorar — some e não repete o alerta.
                OutlinedButton(
                    onClick = { onAction(MergeCardAction.IGNORE) },
                    border = BorderStroke(palette.borderWidth, palette.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("merge_quick_ignore")
                ) {
                    Text(
                        text = "Ignorar",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
