package com.example

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.DirectionsRun
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.MultipleStop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlin.math.roundToInt
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * DeepOrderPoolCockpitCard
 *
 * Painel no Cockpit para visualização e execução de mesclagens profundas
 * extraídas diretamente das abas de "Corridas Disponíveis / Sob Demanda"
 * dos aplicativos parceiros (iFood, 99Food, Rappi).
 */
@Composable
fun DeepOrderPoolCockpitCard(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val poolEngine = remember { DeepOrderPoolMergingEngine.getInstance(context) }

    val poolOffers by poolEngine.scannedPoolOffers.collectAsState()
    val rankedCombos by poolEngine.rankedCombos.collectAsState()
    val comboHistory by poolEngine.comboHistory.collectAsState()
    val isHoldMode by poolEngine.isHoldModeEnabled.collectAsState()
    val activeIncidentNotice by poolEngine.activeIncidentNotice.collectAsState()
    val lastScan by poolEngine.lastScanTimestamp.collectAsState()
    val appsCount by poolEngine.scannedAppsCount.collectAsState()
    val selectedCategories by poolEngine.selectedCategories.collectAsState()
    val mergingPolicy by poolEngine.mergingPolicy.collectAsState()
    val vehicleProfile by poolEngine.vehicleCargoProfile.collectAsState()

    var expandedComboId by remember { mutableStateOf<String?>(null) }
    var showHistorySection by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF0B1329)),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        modifier = modifier
            .fillMaxWidth()
            .border(
                1.5.dp,
                Brush.horizontalGradient(
                    listOf(Color(0xFF38BDF8), Color(0xFF818CF8), Color(0xFFEC4899))
                ),
                RoundedCornerShape(20.dp)
            )
            .testTag("card_deep_order_pool")
    ) {
        Column(modifier = Modifier.padding(16.dp)) {

            // ALERTA DE IMPREVISTO TÁTICO (RACE CONDITION OU ATRASO EM RESTAURANTE)
            activeIncidentNotice?.let { notice ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF7F1D1D).copy(alpha = 0.8f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFEF4444)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = notice,
                            color = Color(0xFFFEE2E2),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFDC2626),
                            modifier = Modifier.clickable { poolEngine.dismissIncidentNotice() }
                        ) {
                            Text(
                                text = "OK",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // CABEÇALHO DO AGREGADOR DE POOL
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(0xFF38BDF8), Color(0xFF6366F1))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.MultipleStop,
                            contentDescription = "Mesclador de Pool",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "MESCLADOR PROFUNDO DE CORRIDAS",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.5.sp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = if (rankedCombos.isNotEmpty()) Color(0xFF059669) else Color(0xFF475569)
                            ) {
                                Text(
                                    text = if (rankedCombos.isNotEmpty()) "${rankedCombos.size} COMBOS" else "MONITORANDO",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "Varredura contínua de listas e feeds abertos de pedidos",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // CHIP DE CONTROLE DA TRAVA DE RETENÇÃO (COMBOS NUNCA SOMEM SOZINHOS)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (isHoldMode) Color(0xFF065F46).copy(alpha = 0.6f) else Color(0xFF334155).copy(alpha = 0.6f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (isHoldMode) Color(0xFF10B981) else Color(0xFF64748B)),
                    modifier = Modifier.clickable { poolEngine.toggleHoldMode(!isHoldMode) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(if (isHoldMode) Color(0xFF34D399) else Color(0xFF94A3B8))
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isHoldMode) "🛡️ RETENÇÃO ATIVA: Combos Fixos" else "⚠️ RETENÇÃO OFF: Expirar Rápido",
                            color = if (isHoldMode) Color(0xFFA7F3D0) else Color(0xFFCBD5E1),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (comboHistory.isNotEmpty()) {
                    Text(
                        text = if (showHistorySection) "Ocultar Histórico" else "Ver Histórico (${comboHistory.size})",
                        color = Color(0xFF38BDF8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { showHistorySection = !showHistorySection }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // SEÇÃO DE POLÍTICA E FILTRO POR CATEGORIAS DE MESCLAGEM (APK DIRETO)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF1E293B).copy(alpha = 0.5f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "MESCLAGEM POR CATEGORIA:",
                            color = Color(0xFF94A3B8),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.5.sp
                        )
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF0EA5E9).copy(alpha = 0.22f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF38BDF8)),
                            modifier = Modifier
                                .clickable { poolEngine.cycleMergingPolicy() }
                                .testTag("btn_cycle_merging_policy")
                        ) {
                            Text(
                                text = "⚙️ ${mergingPolicy.label}",
                                color = Color(0xFF7DD3FC),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = mergingPolicy.subtitle,
                            color = Color(0xFFCBD5E1),
                            fontSize = 9.5.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFFEC4899).copy(alpha = 0.18f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFFEC4899).copy(alpha = 0.7f)),
                            modifier = Modifier
                                .clickable { poolEngine.cycleVehicleCargoProfile() }
                                .testTag("btn_cycle_vehicle_profile")
                        ) {
                            Text(
                                text = vehicleProfile.shortLabel,
                                color = Color(0xFFF9A8D4),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Text(
                        text = "Veículo Híbrido: ${vehicleProfile.description}",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        modifier = Modifier.padding(top = 3.dp)
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RideDeliveryCategory.entries.forEach { category ->
                            val isActive = selectedCategories.contains(category)
                            val catColor = Color(category.badgeColorHex)
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isActive) catColor.copy(alpha = 0.2f) else Color(0xFF0F172A),
                                border = androidx.compose.foundation.BorderStroke(
                                    1.dp,
                                    if (isActive) catColor else Color(0xFF334155)
                                ),
                                modifier = Modifier
                                    .clickable { poolEngine.toggleCategoryFilter(category) }
                                    .testTag("chip_pool_cat_${category.id}")
                            ) {
                                Text(
                                    text = "${category.emoji} ${category.shortLabel}",
                                    color = if (isActive) catColor else Color(0xFF64748B),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // BARRA DE TELEMETRIA DA VARREDURA
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF1E293B).copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "POOLS MONITORADOS",
                            color = Color(0xFF94A3B8),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$appsCount Apps • ${poolOffers.size} Corridas Ativas",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "ÚLTIMA VARREDURA",
                            color = Color(0xFF94A3B8),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (lastScan > 0) {
                                SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastScan))
                            } else "Aguardando feed...",
                            color = Color(0xFF38BDF8),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // LISTA DE COMBOS RANKED OU ESTADO VAZIO COM BOTÃO DE SIMULAÇÃO
            if (rankedCombos.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1E293B).copy(alpha = 0.3f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Abra a aba 'Disponíveis' do iFood, 99Food ou Rappi",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "O Radar lê notificações de corridas e calcula os combos de rota mais lucrativos.",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        // Botão de simulação rápida para demonstração imediata
                        OutlinedButton(
                            onClick = {
                                simulateDemoPoolOffers(poolEngine)
                                Toast.makeText(context, "⚡ 5 Corridas simuladas no pool! Combos gerados.", Toast.LENGTH_SHORT).show()
                            },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF38BDF8)),
                            border = ButtonDefaults.outlinedButtonBorder.copy(width = 1.dp)
                        ) {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Simular Varredura de Corridas Disponíveis", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                Text(
                    text = "MELHORES COMBOS ENCONTRADOS (LUCRO LÍQUIDO MÁXIMO):",
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    rankedCombos.forEachIndexed { index, combo ->
                        ComboItemView(
                            combo = combo,
                            position = index + 1,
                            isExpanded = expandedComboId == combo.id,
                            onToggleExpand = {
                                expandedComboId = if (expandedComboId == combo.id) null else combo.id
                            },
                            onAcceptCombo = {
                                executeComboQuickSwitch(context, combo)
                            },
                            onDismissCombo = {
                                poolEngine.dismissCombo(combo.id)
                                Toast.makeText(context, "Combo dispensado.", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }

                // SEÇÃO DE HISTÓRICO PERMANENTE DE COMBOS DO DIA (NUNCA SOME)
                if (showHistorySection && comboHistory.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "HISTÓRICO DE COMBOS DO DIA (${comboHistory.size} GRAVADOS):",
                        color = Color(0xFF38BDF8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.5.sp
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        comboHistory.take(10).forEachIndexed { hIdx, hCombo ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color(0xFF0F172A),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF1E293B)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column {
                                        Text(
                                            text = "${hCombo.primaryOffer.appName} + ${hCombo.secondaryOffer.appName}",
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${hCombo.primaryOffer.restaurantName} • ${hCombo.combinedDistanceKm} km",
                                            color = Color(0xFF94A3B8),
                                            fontSize = 9.sp
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "+R$ ${String.format(Locale.US, "%.2f", hCombo.totalGrossRevenue)}",
                                            color = Color(0xFF10B981),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                        Text(
                                            text = "Lucro R$ ${String.format(Locale.US, "%.2f", hCombo.netProfit)}",
                                            color = Color(0xFF38BDF8),
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Valores descontam custo de combustível",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp
                    )

                    OutlinedButton(
                        onClick = {
                            poolEngine.clearPool()
                            Toast.makeText(context, "Lista de pool resetada.", Toast.LENGTH_SHORT).show()
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF94A3B8)),
                        border = ButtonDefaults.outlinedButtonBorder.copy(width = 1.dp),
                        modifier = Modifier.height(28.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(12.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Limpar Pool", fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ComboItemView(
    combo: MergedDeliveryCombo,
    position: Int,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onAcceptCombo: () -> Unit,
    onDismissCombo: () -> Unit = {}
) {
    val borderColor = if (combo.isDiamondDeal) Color(0xFFEC4899) else Color(0xFF38BDF8).copy(alpha = 0.6f)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF131C35),
        border = androidx.compose.foundation.BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // CABEÇALHO DO COMBO
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    if (combo.isDiamondDeal) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFBE185D)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Diamond, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("DIAMANTE", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Black)
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFF0284C7)
                        ) {
                            Text(
                                text = "COMBO #$position",
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Text(
                        text = "${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "R$ ${String.format(Locale.US, "%.2f", combo.totalGrossRevenue)}",
                        color = Color(0xFF10B981),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Black
                    )
                    Text(
                        text = "Líquido: R$ ${String.format(Locale.US, "%.2f", combo.netProfit)}",
                        color = Color(0xFF38BDF8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // BADGES DE CATEGORIAS DA MESCLAGEM (EX: 🍔 Fast-Food + 💊 Farmácia)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(combo.primaryCategory.badgeColorHex).copy(alpha = 0.18f),
                    border = androidx.compose.foundation.BorderStroke(
                        0.8.dp,
                        Color(combo.primaryCategory.badgeColorHex).copy(alpha = 0.65f)
                    )
                ) {
                    Text(
                        text = "${combo.primaryCategory.emoji} ${combo.primaryCategory.shortLabel}",
                        color = Color(combo.primaryCategory.badgeColorHex),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(text = "+", color = Color(0xFF94A3B8), fontSize = 10.sp, fontWeight = FontWeight.Black)
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(combo.secondaryCategory.badgeColorHex).copy(alpha = 0.18f),
                    border = androidx.compose.foundation.BorderStroke(
                        0.8.dp,
                        Color(combo.secondaryCategory.badgeColorHex).copy(alpha = 0.65f)
                    )
                ) {
                    Text(
                        text = "${combo.secondaryCategory.emoji} ${combo.secondaryCategory.shortLabel}",
                        color = Color(combo.secondaryCategory.badgeColorHex),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (combo.isCrossCategoryMerge) Color(0xFF312E81).copy(alpha = 0.7f) else Color(0xFF064E3B).copy(alpha = 0.6f)
                ) {
                    Text(
                        text = combo.categoryBadge,
                        color = Color(0xFFE0E7FF),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (combo.categoryCompatibilityReason.isNotBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = combo.categoryCompatibilityReason,
                    color = Color(0xFFA5B4FC),
                    fontSize = 9.5.sp
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // IDENTIFICAÇÃO DO CORREDOR GEOGRÁFICO (VETOR DE DIREÇÃO & DESVIO)
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF1E293B),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Route,
                            contentDescription = null,
                            tint = if (combo.corridorAlignmentDeg <= 30f) Color(0xFF38BDF8) else Color(0xFFFBBF24),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = combo.corridorLabel,
                            color = Color(0xFFE2E8F0),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "Coleta +${combo.pickupDeviationMeters}m • Entrega +${combo.dropoffDeviationMeters}m",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // MÉTRICAS-CHAVE: DESVIO, SLA E RENDIMENTO POR HORA
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Route, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "${combo.combinedDistanceKm} km (+${combo.extraDeviationMeters}m desvio)",
                        color = Color(0xFFCBD5E1),
                        fontSize = 11.sp
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Speed, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "R$ ${String.format(Locale.US, "%.2f", combo.netProfitPerHour)}/h",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF10B981), modifier = Modifier.size(14.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "SLA ${combo.slaSafetyScore}%",
                        color = Color(0xFF10B981),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // EXPANSÃO DETALHADA COM PASSOS DA ROTA
            AnimatedVisibility(
                visible = isExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    HorizontalDivider(color = Color(0xFF334155))
                    Spacer(modifier = Modifier.height(8.dp))

                    combo.hybridChain?.let { hybrid ->
                        HybridMarketStrategyBadge(hybrid = hybrid)
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    combo.haversineResult?.let { hResult ->
                        HaversineDeviationBadge(result = hResult)
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    // BADGE DO OTIMIZADOR: PROXIMIDADE ANGULAR & PESO DE ESPERA DA COZINHA
                    AngularAndKitchenOptimizationBadge(combo = combo)
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = combo.recommendationReason,
                        color = Color(0xFFFDE68A),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "ROTA DE EXECUÇÃO OTIMIZADA:",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    combo.executionSteps.forEach { step ->
                        Text(
                            text = step,
                            color = Color(0xFFE2E8F0),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(vertical = 1.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Button(
                        onClick = onAcceptCombo,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (combo.isDiamondDeal) Color(0xFFBE185D) else Color(0xFF0284C7)
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Default.DirectionsRun, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Aceitar Combo e Alternar (${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName})",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Text(
                            text = "Dispensar este combo ✕",
                            color = Color(0xFFEF4444),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable { onDismissCombo() }
                                .padding(4.dp)
                        )
                    }
                }
            }

            // BOTÃO DE TOQUE PARA EXPANDIR / RECOLHER
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                    tint = Color(0xFF64748B),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * Componente visual Composable para exibição detalhada da Otimização de Proximidade Angular
 * e Fator de Peso de Espera de Cozinha / Degradação Térmica.
 */
@Composable
fun AngularAndKitchenOptimizationBadge(
    combo: MergedDeliveryCombo,
    modifier: Modifier = Modifier
) {
    val angular = combo.angularResult
    val kitchen = combo.kitchenResult

    val corridorColor = angular?.corridorClassification?.badgeColorHex?.let { Color(it) } ?: Color(0xFF38BDF8)
    val riskColor = kitchen?.riskLevel?.badgeColorHex?.let { Color(it) } ?: Color(0xFF10B981)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0F172A),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF334155)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {

            // CABEÇALHO DO OTIMIZADOR
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = Color(0xFFFBBF24),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "OTIMIZADOR MULTI-APP",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.2f)
                ) {
                    Text(
                        text = "SCORE ${combo.optimizationScore.roundToInt()}/100",
                        color = Color(0xFF34D399),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // 1. SEÇÃO DE PROXIMIDADE ANGULAR
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF1E293B).copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Route,
                                contentDescription = null,
                                tint = corridorColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "PROXIMIDADE ANGULAR",
                                color = Color(0xFF94A3B8),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Text(
                            text = angular?.corridorClassification?.label ?: "Alinhado",
                            color = corridorColor,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Divergência: ${String.format(Locale.US, "%.0f", angular?.corridorAngleDiffDeg ?: combo.corridorAlignmentDeg)}°",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Abertura Destinos: ${String.format(Locale.US, "%.0f", angular?.destinationApertureDeg ?: 0f)}°",
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Alinhamento: ${((angular?.angularProximityScore ?: 0.85f) * 100).roundToInt()}%",
                            color = Color(0xFF38BDF8),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    angular?.explanation?.let { exp ->
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = exp,
                            color = Color(0xFF94A3B8),
                            fontSize = 9.sp,
                            lineHeight = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // 2. SEÇÃO DE PESO DE ESPERA DE COZINHA & DEGRADAÇÃO TÉRMICA
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF1E293B).copy(alpha = 0.6f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Storefront,
                                contentDescription = null,
                                tint = riskColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "PESO DE ESPERA DA COZINHA",
                                color = Color(0xFF94A3B8),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Text(
                            text = kitchen?.riskLevel?.label ?: "Normal",
                            color = riskColor,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Espera P1: ~${kitchen?.waitMinutesPickup1 ?: 5}m | P2: ~${kitchen?.waitMinutesPickup2 ?: 5}m",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "Fator Peso: ${String.format(Locale.US, "%.2f", kitchen?.kitchenWaitWeightFactor ?: 0.85f)}",
                            color = Color(0xFFFBBF24),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "🎒 Pedido #1 na Mochila: ~${kitchen?.thermalBagTrapMinutes ?: 8} min",
                            color = if ((kitchen?.thermalBagTrapMinutes ?: 8) > 12) Color(0xFFF87171) else Color(0xFFA7F3D0),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )

                        Text(
                            text = if (kitchen?.peakHourSurgeApplied == true) "⚡ Horário de Pico (+35%)" else "Horário Normal",
                            color = Color(0xFF94A3B8),
                            fontSize = 9.sp
                        )
                    }

                    kitchen?.explanation?.let { kExp ->
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = kExp,
                            color = Color(0xFF94A3B8),
                            fontSize = 9.sp,
                            lineHeight = 12.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * Dispara a transição e aceite assistido do combo em tela dividida (50% superior / 50% inferior).
 */
private fun executeComboQuickSwitch(context: Context, combo: MergedDeliveryCombo) {
    try {
        HapticFeedbackHelper.vibrateSuccess(context)

        // Lança ambos os aplicativos em tela dividida através do coordenador multi-janela
        val coordinator = SplitScreenDualRadarCoordinator.getInstance(context)
        val pair = SplitScreenAppPair(
            id = "combo_pair_${combo.id.take(8)}",
            title = "${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName}",
            topPackage = combo.primaryOffer.packageName,
            topAppName = combo.primaryOffer.appName,
            bottomPackage = combo.secondaryOffer.packageName,
            bottomAppName = combo.secondaryOffer.appName,
            description = "Combo no mesmo corredor viário (+${combo.extraDeviationMeters}m)"
        )
        coordinator.launchSplitScreenPair(context, pair)
    } catch (e: Exception) {
        Toast.makeText(context, "Falha ao acionar tela dividida: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Simula ofertas realistas para teste do motoboy fora do horário de pico.
 */
private fun simulateDemoPoolOffers(engine: DeepOrderPoolMergingEngine) {
    val ifoodOffers = listOf(
        ScreenPoolOffer(
            appName = "iFood",
            packageName = "com.ifood.entregador",
            restaurantName = "Madero Container - Paulista",
            pickupAddress = "Av. Paulista, 1200",
            dropoffAddress = "Rua Augusta, 1800 - Consolação",
            value = 19.50,
            distanceKm = 3.2,
            pickupLat = -23.5615,
            pickupLng = -46.6558,
            dropoffLat = -23.5532,
            dropoffLng = -46.6612
        ),
        ScreenPoolOffer(
            appName = "iFood",
            packageName = "com.ifood.entregador",
            restaurantName = "Pão de Açúcar Express",
            pickupAddress = "Alameda Santos, 980",
            dropoffAddress = "Rua Haddock Lobo, 1300 - Jardins",
            value = 16.00,
            distanceKm = 2.8,
            pickupLat = -23.5650,
            pickupLng = -46.6520,
            dropoffLat = -23.5590,
            dropoffLng = -46.6650
        ),
        ScreenPoolOffer(
            appName = "iFood",
            packageName = "com.ifood.entregador",
            restaurantName = "Habib's Brigadeiro",
            pickupAddress = "Av. Brig. Luís Antônio, 2200",
            dropoffAddress = "Rua Tutóia, 400 - Paraíso",
            value = 14.50,
            distanceKm = 2.4,
            pickupLat = -23.5710,
            pickupLng = -46.6480,
            dropoffLat = -23.5760,
            dropoffLng = -46.6510
        )
    )

    val noventaOffers = listOf(
        ScreenPoolOffer(
            appName = "99Food",
            packageName = "com.didiglobal.driver",
            restaurantName = "Outback Steakhouse - Pátio Paulista",
            pickupAddress = "Rua Treze de Maio, 1947",
            dropoffAddress = "Rua Bela Cintra, 1100 - Consolação",
            value = 21.00,
            distanceKm = 3.6,
            pickupLat = -23.5618,
            pickupLng = -46.6552,
            dropoffLat = -23.5540,
            dropoffLng = -46.6620
        ),
        ScreenPoolOffer(
            appName = "99Food",
            packageName = "com.didiglobal.driver",
            restaurantName = "Drogaria São Paulo",
            pickupAddress = "Av. Paulista, 800",
            dropoffAddress = "Alameda Lorena, 1400 - Jardins",
            value = 17.50,
            distanceKm = 2.5,
            pickupLat = -23.5640,
            pickupLng = -46.6530,
            dropoffLat = -23.5600,
            dropoffLng = -46.6640
        )
    )

    val uberOffers = listOf(
        ScreenPoolOffer(
            appName = "Uber Driver",
            packageName = "com.ubercab.driver",
            restaurantName = "McDonald's Paulista Express",
            pickupAddress = "Av. Paulista, 2026",
            dropoffAddress = "Rua Oscar Freire, 1200 - Cerqueira César",
            value = 18.20,
            distanceKm = 2.7,
            pickupLat = -23.5595,
            pickupLng = -46.6590,
            dropoffLat = -23.5620,
            dropoffLng = -46.6690
        )
    )

    val lalamoveOffers = listOf(
        ScreenPoolOffer(
            appName = "Lalamove",
            packageName = "com.lalamove.driver",
            restaurantName = "Encomenda Express Documento",
            pickupAddress = "Av. Paulista, 900",
            dropoffAddress = "Alameda Lorena, 1380 - Jardins",
            value = 22.00,
            distanceKm = 2.6,
            pickupLat = -23.5635,
            pickupLng = -46.6535,
            dropoffLat = -23.5598,
            dropoffLng = -46.6645,
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        ),
        ScreenPoolOffer(
            appName = "99 Entrega",
            packageName = "com.didiglobal.driver",
            restaurantName = "Pacote 99 Entrega Lacrado",
            pickupAddress = "Av. Paulista, 920",
            dropoffAddress = "Alameda Lorena, 1410 - Jardins",
            value = 21.50,
            distanceKm = 2.7,
            pickupLat = -23.5633,
            pickupLng = -46.6537,
            dropoffLat = -23.5596,
            dropoffLng = -46.6648,
            category = RideDeliveryCategory.ENCOMENDA_FRETE
        )
    )

    val passengerOffers = listOf(
        ScreenPoolOffer(
            appName = "Uber Driver",
            packageName = "com.ubercab.driver",
            restaurantName = "Passageiro Consolação 5⭐",
            pickupAddress = "Av. Paulista, 1080",
            dropoffAddress = "Rua Bela Cintra, 1120 - Consolação",
            value = 19.80,
            distanceKm = 2.6,
            pickupLat = -23.5625,
            pickupLng = -46.6548,
            dropoffLat = -23.5588,
            dropoffLng = -46.6632,
            category = RideDeliveryCategory.PASSAGEIRO
        )
    )

    engine.ingestPoolOffers("iFood", ifoodOffers)
    engine.ingestPoolOffers("99Food", noventaOffers)
    engine.ingestPoolOffers("Uber Driver", uberOffers + passengerOffers)
    engine.ingestPoolOffers("Lalamove", lalamoveOffers)
}

@Composable
private fun HybridMarketStrategyBadge(hybrid: HybridChainEvaluation) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF0C1F38),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0xFF38BDF8).copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ESTRATÉGIA HÍBRIDA DE MERCADO",
                    color = Color(0xFF38BDF8),
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp
                )
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.22f)
                ) {
                    Text(
                        text = "NOTA PASS. ${hybrid.passengerRatingSafetyScore}%",
                        color = Color(0xFF34D399),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Pré-embarque: +${String.format(Locale.US, "%.1f", hybrid.passengerPrePickupDelayMin)}m",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Paradas c/ pass: 0",
                    color = Color(0xFFA7F3D0),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
                Text(
                    text = "Km vazio -${hybrid.deadheadSavedKm}km",
                    color = Color(0xFFFBBF24),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = hybrid.marketJustification,
                color = Color(0xFFCBD5E1),
                fontSize = 9.5.sp,
                lineHeight = 13.sp
            )
        }
    }
}
