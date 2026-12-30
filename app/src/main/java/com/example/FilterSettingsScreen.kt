package com.example

import androidx.activity.compose.BackHandler
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.CircularProgressIndicator
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import java.util.Locale

/**
 * TELA DEDICADA DE CONFIGURAÇÃO DE FILTROS DE RENTABILIDADE
 *
 * Permite ao entregador definir e calibrar com precisão cirúrgica:
 * 1. Valor mínimo por corrida (R$)
 * 2. Distância máxima de trajeto (km)
 * 3. Bônus por entrega / gorjeta estimada (R$)
 * 4. Multiplicador de ganho por quilômetro (R$/km)
 * 5. Somente recomendações positivas do Jarvis Neural
 * 6. Priorização de entregas mescladas (Multi-Stack)
 * 7. Presets rápidos de estratégia operacional (Chuva, Noturno, Tiro Curto, Centro Expandido)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Preview(showBackground = true, showSystemUi = true)
@Composable
fun FilterSettingsScreen(
    currentCriteria: OfferFilterCriteria = OfferFilterCriteria(),
    onSaveCriteria: (OfferFilterCriteria) -> Unit = {},
    onNavigateBack: () -> Unit = {},
    onOpenAdminCockpit: () -> Unit = {}
) {
    BackHandler { onNavigateBack() }

    val context = LocalContext.current
    var showAdminPinDialog by remember { mutableStateOf(false) }
    val isAdminUnlocked by AdminSecurityManager.isAdminUnlocked.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    var showCrashLogsDialog by remember { mutableStateOf(false) }
    var crashLogsContent by remember { mutableStateOf("") }
    var isCheckingVps by remember { mutableStateOf(false) }
    var vpsLatencyText by remember { mutableStateOf("Não testado") }
    var showDeleteAccountDialog by remember { mutableStateOf(false) }
    var isDeletingAccount by remember { mutableStateOf(false) }
    var deleteAccountFeedback by remember { mutableStateOf<String?>(null) }

    // Estados locais para edição dos sliders e controles
    var minValue by remember { mutableDoubleStateOf(currentCriteria.minValue) }
    var maxDistanceKm by remember { mutableDoubleStateOf(currentCriteria.maxDistanceKm) }
    var minDeliveryBonus by remember { mutableDoubleStateOf(currentCriteria.minDeliveryBonus) }
    var minGainPerKm by remember { mutableDoubleStateOf(currentCriteria.minGainPerKm) }
    var minHourlyMultiplier by remember { mutableDoubleStateOf(currentCriteria.minHourlyMultiplier) }
    var onlyAcceptedNeural by remember { mutableStateOf(currentCriteria.onlyAcceptedNeural) }
    var onlyMultiStack by remember { mutableStateOf(currentCriteria.onlyMultiStack) }
    var safetySpeedThresholdKm by remember { mutableDoubleStateOf(currentCriteria.safetySpeedThresholdKm) }
    var isAutoAcceptEnabled by remember { mutableStateOf(currentCriteria.isAutoAcceptEnabled) }
    var autoAcceptMinGainPerKm by remember { mutableDoubleStateOf(currentCriteria.autoAcceptMinGainPerKm) }
    var isNotificationFilterEnabled by remember { mutableStateOf(currentCriteria.isNotificationFilterEnabled) }
    var notificationMinGainPerKm by remember { mutableDoubleStateOf(currentCriteria.notificationMinGainPerKm) }
    var notificationAllowMultiStackBypass by remember { mutableStateOf(currentCriteria.notificationAllowMultiStackBypass) }
    var notificationOnlyJarvisApproved by remember { mutableStateOf(currentCriteria.notificationOnlyJarvisApproved) }
    var isGeoRadiusFilterActive by remember { mutableStateOf(currentCriteria.isGeoRadiusFilterActive) }
    var maxPickupRadiusKm by remember { mutableDoubleStateOf(currentCriteria.maxPickupRadiusKm) }

    val formattedMinVal = if (minValue > 0.0) String.format(Locale("pt", "BR"), "R$ %.2f", minValue) else "Sem Mínimo"
    val formattedMaxDist = if (maxDistanceKm < 15.0) String.format(Locale("pt", "BR"), "%.1f km", maxDistanceKm) else "Sem Limite"
    val formattedBonus = if (minDeliveryBonus > 0.0) String.format(Locale("pt", "BR"), "R$ %.2f", minDeliveryBonus) else "Sem Mínimo"
    val formattedGainKm = if (minGainPerKm > 0.0) String.format(Locale("pt", "BR"), "R$ %.2f/km", minGainPerKm) else "Sem Mínimo"
    val formattedHourlyMult = if (minHourlyMultiplier > 1.0) String.format(Locale("pt", "BR"), "%.1fx (~R$ %.0f/h)", minHourlyMultiplier, 35.0 * minHourlyMultiplier) else "1.0x (Padrão)"
    val formattedSpeedLimit = "${safetySpeedThresholdKm.toInt()} km/h"
    val formattedAutoAcceptGain = String.format(Locale("pt", "BR"), "R$ %.2f/km", autoAcceptMinGainPerKm)

    Scaffold(
        containerColor = DarkBg,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "🎯 FILTROS DE CORRIDA",
                                color = TextLight,
                                fontWeight = FontWeight.Black,
                                fontSize = 16.sp,
                                letterSpacing = 0.5.sp
                            )
                        }
                        Text(
                            text = "Cockpit de Rentabilidade & Automação",
                            color = NeonGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("btn_back_filter_settings")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Voltar ao Radar",
                            tint = TextLight
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            minValue = 0.0
                            maxDistanceKm = 8.0
                            minDeliveryBonus = 0.0
                            minGainPerKm = 0.0
                            minHourlyMultiplier = 1.0
                            onlyAcceptedNeural = false
                            onlyMultiStack = false
                            safetySpeedThresholdKm = 10.0
                            isAutoAcceptEnabled = false
                            autoAcceptMinGainPerKm = 5.0
                            isGeoRadiusFilterActive = false
                            maxPickupRadiusKm = 10.0
                            HapticFeedbackHelper.vibrateClick(context)
                            Toast.makeText(context, "Filtros redefinidos para padrão!", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.testTag("btn_reset_all_filters")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Redefinir Filtros",
                            tint = TextMuted
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DarkCardElevated
                )
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ==========================================
            // 1. CARD HERO INFORMATIVO DO RADAR NEURAL
            // ==========================================
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.horizontalGradient(
                                listOf(
                                    Color(0xFF0F1A15),
                                    Color(0xFF13221C)
                                )
                            )
                        )
                        .border(1.dp, NeonGreen.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(NeonGreen.copy(alpha = 0.15f))
                                .border(1.dp, NeonGreen.copy(alpha = 0.5f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(text = "🛡️", fontSize = 20.sp)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Proteção de Custo Operacional",
                                color = TextLight,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Black
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Corridas fora dos seus parâmetros são silenciadas no HUD para evitar distrações de pilotagem.",
                                color = TextMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }
            }

            // ==========================================
            // 2. FILTRO INTELIGENTE DE CORRIDAS (SWITCH + PISO R$/KM + DISTÂNCIA)
            // ==========================================
            item {
                SmartRideFilterCard(
                    initialState = SmartRideFilterState(
                        isEnabled = isNotificationFilterEnabled,
                        minPricePerKm = if (minGainPerKm > 0.0) minGainPerKm else 4.50,
                        maxDistanceKm = maxDistanceKm
                    ),
                    onFilterChange = { state ->
                        isNotificationFilterEnabled = state.isEnabled
                        minGainPerKm = if (state.isEnabled) state.minPricePerKm else 0.0
                        maxDistanceKm = state.maxDistanceKm
                    }
                )
            }

            // Mesclagem: orçamento do assinante (desvio máximo + custo por km)
            item { MergeBudgetCard() }

            // ==========================================
            // 3. PRESETS RÁPIDOS DE ESTRATÉGIA
            // ==========================================
            item {
                Column {
                    Text(
                        text = "PRESETS RÁPIDOS DE OPERAÇÃO",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        PresetStrategyCard(
                            icon = "🌧️",
                            title = "Chuva Forte",
                            details = "Min: R$ 25 • Máx: 4.5km • Mult: 1.5x (~R$52/h)",
                            badge = "TARIFA DINÂMICA",
                            badgeColor = Color(0xFF00D2FF),
                            isSelected = minValue == 25.0 && maxDistanceKm == 4.5 && minHourlyMultiplier == 1.5,
                            onClick = {
                                minValue = 25.0
                                maxDistanceKm = 4.5
                                minHourlyMultiplier = 1.5
                                minDeliveryBonus = 5.0
                                minGainPerKm = 5.5
                                onlyAcceptedNeural = true
                                HapticFeedbackHelper.vibrateSuccess(context)
                            }
                        )

                        PresetStrategyCard(
                            icon = "⚡",
                            title = "Tiro Curto",
                            details = "Min: R$ 14 • Máx: 3.0km • Mult: 1.25x (~R$44/h)",
                            badge = "ALTO GIRO",
                            badgeColor = Color(0xFFFFD700),
                            isSelected = minValue == 14.0 && maxDistanceKm == 3.0 && minHourlyMultiplier == 1.25,
                            onClick = {
                                minValue = 14.0
                                maxDistanceKm = 3.0
                                minHourlyMultiplier = 1.25
                                minDeliveryBonus = 0.0
                                minGainPerKm = 4.5
                                onlyAcceptedNeural = false
                                HapticFeedbackHelper.vibrateSuccess(context)
                            }
                        )

                        PresetStrategyCard(
                            icon = "💎",
                            title = "Máximo Lucro",
                            details = "Min: R$ 30 • Máx: 5.0km • Mult: 2.0x (~R$70/h)",
                            badge = "ELITE PRO",
                            badgeColor = NeonGreen,
                            isSelected = minValue == 30.0 && maxDistanceKm == 5.0 && minHourlyMultiplier == 2.0,
                            onClick = {
                                minValue = 30.0
                                maxDistanceKm = 5.0
                                minHourlyMultiplier = 2.0
                                minDeliveryBonus = 4.0
                                minGainPerKm = 6.0
                                onlyAcceptedNeural = true
                                HapticFeedbackHelper.vibrateSuccess(context)
                            }
                        )

                        PresetStrategyCard(
                            icon = "🌙",
                            title = "Noturno / Madrugada",
                            details = "Min: R$ 20 • Máx: 6.0km • Mult: 1.5x (~R$52/h)",
                            badge = "ALTA MARGEM",
                            badgeColor = Color(0xFFB388FF),
                            isSelected = minValue == 20.0 && maxDistanceKm == 6.0 && minHourlyMultiplier == 1.5,
                            onClick = {
                                minValue = 20.0
                                maxDistanceKm = 6.0
                                minHourlyMultiplier = 1.5
                                minDeliveryBonus = 3.0
                                minGainPerKm = 4.0
                                onlyAcceptedNeural = true
                                HapticFeedbackHelper.vibrateSuccess(context)
                            }
                        )
                    }
                }
            }

            // ==========================================
            // 3. CONTROLE: VALOR MÍNIMO DE CORRIDA (R$)
            // ==========================================
            item {
                FilterSettingCard(
                    icon = "💵",
                    title = "Valor Mínimo por Corrida",
                    description = "Oculta automaticamente qualquer chamado com remuneração bruta inferior",
                    valueDisplay = formattedMinVal,
                    valueColor = NeonGreen
                ) {
                    Slider(
                        value = minValue.toFloat(),
                        onValueChange = {
                            val rounded = (it.toDouble() * 2).toInt() / 2.0
                            minValue = rounded
                        },
                        valueRange = 0f..60f,
                        steps = 29,
                        colors = SliderDefaults.colors(
                            thumbColor = NeonGreen,
                            activeTrackColor = NeonGreen,
                            inactiveTrackColor = DarkBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_screen_min_value")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickChip(label = "Sem Mínimo", isSelected = minValue == 0.0) { minValue = 0.0 }
                        QuickChip(label = "R$ 15,00", isSelected = minValue == 15.0) { minValue = 15.0 }
                        QuickChip(label = "R$ 20,00", isSelected = minValue == 20.0) { minValue = 20.0 }
                        QuickChip(label = "R$ 25,00", isSelected = minValue == 25.0) { minValue = 25.0 }
                        QuickChip(label = "R$ 35,00", isSelected = minValue == 35.0) { minValue = 35.0 }
                    }
                }
            }

            // ==========================================
            // 4. CONTROLE: RAIO DE DISTÂNCIA MÁXIMO (KM)
            // ==========================================
            item {
                FilterSettingCard(
                    icon = "📍",
                    title = "Raio de Distância Máximo (km)",
                    description = "Raio viário acumulado a partir da sua localização para aceitar chamados",
                    valueDisplay = formattedMaxDist,
                    valueColor = Color(0xFF00D2FF)
                ) {
                    Slider(
                        value = maxDistanceKm.toFloat(),
                        onValueChange = {
                            val rounded = (it.toDouble() * 10).toInt() / 10.0
                            maxDistanceKm = rounded
                        },
                        valueRange = 1f..15f,
                        steps = 27,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF00D2FF),
                            activeTrackColor = Color(0xFF00D2FF),
                            inactiveTrackColor = DarkBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_screen_max_distance")
                    )

                    // Indicador Visual do Raio de Cobertura
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(DarkCardElevated)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "🎯 Cobertura: ${if (maxDistanceKm < 15.0) "Raio de $formattedMaxDist" else "Sem Restrição de Raio"}",
                                color = Color(0xFF00D2FF),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (maxDistanceKm < 15.0) {
                                Text(
                                    text = "~${String.format(Locale("pt", "BR"), "%.0f", Math.PI * maxDistanceKm * maxDistanceKm)} km² viários",
                                    color = TextMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickChip(label = "Até 3 km", isSelected = maxDistanceKm == 3.0) { maxDistanceKm = 3.0 }
                        QuickChip(label = "Até 5 km", isSelected = maxDistanceKm == 5.0) { maxDistanceKm = 5.0 }
                        QuickChip(label = "Até 8 km", isSelected = maxDistanceKm == 8.0) { maxDistanceKm = 8.0 }
                        QuickChip(label = "Até 12 km", isSelected = maxDistanceKm == 12.0) { maxDistanceKm = 12.0 }
                        QuickChip(label = "Sem Limite", isSelected = maxDistanceKm >= 15.0) { maxDistanceKm = 15.0 }
                    }
                }
            }

            // =========================================================================
            // SELECAO DE APPS MONITORADOS (so apps que o leitor realmente reconhece)
            // =========================================================================
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().testTag("card_monitored_apps"),
                    colors = CardDefaults.cardColors(containerColor = DarkCard),
                    border = BorderStroke(1.dp, DarkBorder),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                        Text("Apps que o Radar observa", color = TextLight, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Desligue um app para o Radar ignorar as ofertas dele por completo. O Radar so le a tela; voce decide.",
                            color = TextMuted, fontSize = 10.5.sp, lineHeight = 14.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        MonitoredApps.Family.values().forEach { fam ->
                            var on by remember { mutableStateOf(MonitoredApps.isEnabled(context, fam)) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(fam.label, color = TextLight, fontSize = 13.sp)
                                Switch(
                                    checked = on,
                                    onCheckedChange = {
                                        on = it
                                        MonitoredApps.setEnabled(context, fam, it)
                                        HapticFeedbackHelper.vibrateClick(context)
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color(0xFF00FFCC),
                                        checkedTrackColor = Color(0xFF00FFCC).copy(alpha = 0.35f),
                                        uncheckedThumbColor = TextMuted,
                                        uncheckedTrackColor = DarkBg
                                    ),
                                    modifier = Modifier.testTag("switch_monitored_" + fam.name)
                                )
                            }
                        }
                    }
                }
            }

            // =========================================================================
            // 4.1. CONTROLE: RAIO DE ALCANCE MÁXIMO DE RESTAURANTES (GPS DO PILOTO)
            // =========================================================================
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("card_geo_pickup_radius_filter"),
                    colors = CardDefaults.cardColors(containerColor = DarkCard),
                    border = BorderStroke(1.dp, if (isGeoRadiusFilterActive) Color(0xFF00FFCC).copy(alpha = 0.5f) else DarkBorder),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                    ) {
                        // Header com Ícone, Título, Descrição e Switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(text = "🛰️", fontSize = 18.sp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Raio de Alcance do Restaurante (GPS)",
                                        color = TextLight,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Ignora chamadas de restaurantes muito distantes da sua localização GPS atual",
                                        color = TextMuted,
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Switch(
                                checked = isGeoRadiusFilterActive,
                                onCheckedChange = {
                                    isGeoRadiusFilterActive = it
                                    HapticFeedbackHelper.vibrateClick(context)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFF00FFCC),
                                    checkedTrackColor = Color(0xFF00FFCC).copy(alpha = 0.35f),
                                    uncheckedThumbColor = TextMuted,
                                    uncheckedTrackColor = DarkBg
                                ),
                                modifier = Modifier.testTag("switch_geo_radius_filter")
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Status do Raio e Valor
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (isGeoRadiusFilterActive) "Filtro Ativo: bloqueando restaurantes distantes" else "Filtro Desativado (aceita qualquer distância)",
                                color = if (isGeoRadiusFilterActive) Color(0xFF00FFCC) else TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (isGeoRadiusFilterActive) "${maxPickupRadiusKm.toInt()} km (GPS)" else "Sem Limite",
                                color = if (isGeoRadiusFilterActive) Color(0xFF00FFCC) else TextMuted,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Black
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Controles: Botão Menos, Slider Contínuo e Botão Mais
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (!isGeoRadiusFilterActive) isGeoRadiusFilterActive = true
                                    val nextVal = (maxPickupRadiusKm - 1.0).coerceAtLeast(1.0)
                                    maxPickupRadiusKm = nextVal
                                    HapticFeedbackHelper.vibrateClick(context)
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("btn_decrement_pickup_radius"),
                                contentPadding = PaddingValues(0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, DarkBorder)
                            ) {
                                Text("−", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Slider(
                                value = maxPickupRadiusKm.toFloat(),
                                onValueChange = {
                                    if (!isGeoRadiusFilterActive) isGeoRadiusFilterActive = true
                                    val rounded = (it.toDouble() * 2).toInt() / 2.0
                                    maxPickupRadiusKm = rounded
                                },
                                valueRange = 1f..25f,
                                steps = 23,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFF00FFCC),
                                    activeTrackColor = Color(0xFF00FFCC),
                                    inactiveTrackColor = DarkBorder
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("slider_max_pickup_radius")
                            )

                            Spacer(modifier = Modifier.width(8.dp))

                            OutlinedButton(
                                onClick = {
                                    if (!isGeoRadiusFilterActive) isGeoRadiusFilterActive = true
                                    val nextVal = (maxPickupRadiusKm + 1.0).coerceAtMost(25.0)
                                    maxPickupRadiusKm = nextVal
                                    HapticFeedbackHelper.vibrateClick(context)
                                },
                                modifier = Modifier
                                    .size(36.dp)
                                    .testTag("btn_increment_pickup_radius"),
                                contentPadding = PaddingValues(0.dp),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, DarkBorder)
                            ) {
                                Text("+", color = Color(0xFF00FFCC), fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Box de Cobertura Geográfica e Estimativa de Deslocamento
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(DarkCardElevated)
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "🎯 Área Coberta: ~${(Math.PI * maxPickupRadiusKm * maxPickupRadiusKm).toInt()} km²",
                                    color = Color(0xFF00FFCC),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Deslocamento até coleta: ~${(maxPickupRadiusKm * 2.2).toInt()} a ${(maxPickupRadiusKm * 3.0).toInt()} min",
                                    color = TextMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Chips Pré-calibrados: 3km, 5km, 10km, 15km e 20km
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val radiusChips = listOf(3.0, 5.0, 10.0, 15.0, 20.0)
                            radiusChips.forEach { r ->
                                val isSelected = isGeoRadiusFilterActive && maxPickupRadiusKm == r
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) Color(0xFF00FFCC).copy(alpha = 0.2f) else DarkCardElevated)
                                        .border(
                                            1.dp,
                                            if (isSelected) Color(0xFF00FFCC) else DarkBorder,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .clickable {
                                            isGeoRadiusFilterActive = true
                                            maxPickupRadiusKm = r
                                            HapticFeedbackHelper.vibrateClick(context)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                        .testTag("chip_radius_${r.toInt()}km")
                                ) {
                                    Text(
                                        text = "${r.toInt()} km",
                                        color = if (isSelected) Color(0xFF00FFCC) else TextMuted,
                                        fontSize = 11.sp,
                                        fontWeight = if (isSelected) FontWeight.Black else FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 5. CONTROLE: MULTIPLICADOR DE GANHO POR HORA (R$/H)
            // ==========================================
            item {
                FilterSettingCard(
                    icon = "⏱️",
                    title = "Multiplicador de Ganho por Hora",
                    description = "Garante remuneração proporcional ao tempo: (Valor ÷ Minutos) × 60 min",
                    valueDisplay = formattedHourlyMult,
                    valueColor = Color(0xFF00E5FF)
                ) {
                    Slider(
                        value = minHourlyMultiplier.toFloat(),
                        onValueChange = {
                            val rounded = (it.toDouble() * 10).toInt() / 10.0
                            minHourlyMultiplier = rounded
                        },
                        valueRange = 1.0f..3.0f,
                        steps = 19,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF00E5FF),
                            activeTrackColor = Color(0xFF00E5FF),
                            inactiveTrackColor = DarkBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_screen_hourly_multiplier")
                    )

                    // Demonstrativo Dinâmico da Meta Horária
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(DarkCardElevated)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "⚡ Meta Horária Alvo:",
                                    color = TextLight,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = String.format(Locale("pt", "BR"), "R$ %.2f / hora", 35.0 * minHourlyMultiplier),
                                    color = Color(0xFF00E5FF),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = "Base padrão: R$ 35,00/h. Bloqueia chamados demorados cujo ritmo de remuneração fique abaixo deste patamar.",
                                color = TextMuted,
                                fontSize = 10.sp,
                                lineHeight = 13.5.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickChip(label = "1.0x (Padrão)", isSelected = minHourlyMultiplier == 1.0) { minHourlyMultiplier = 1.0 }
                        QuickChip(label = "1.25x (~R$44/h)", isSelected = minHourlyMultiplier == 1.25 || minHourlyMultiplier == 1.3) { minHourlyMultiplier = 1.25 }
                        QuickChip(label = "1.5x (~R$52/h)", isSelected = minHourlyMultiplier == 1.5) { minHourlyMultiplier = 1.5 }
                        QuickChip(label = "2.0x (~R$70/h)", isSelected = minHourlyMultiplier == 2.0) { minHourlyMultiplier = 2.0 }
                    }
                }
            }

            // ==========================================
            // 5. CONTROLE: BÔNUS POR ENTREGA (R$)
            // ==========================================
            item {
                FilterSettingCard(
                    icon = "🎁",
                    title = "Bônus por Entrega / Gorjeta Mínima",
                    description = "Prioriza corridas com incentivo de app, gorjeta declarada ou sinergia de Multi-Stack",
                    valueDisplay = formattedBonus,
                    valueColor = Color(0xFFFF80AB)
                ) {
                    Slider(
                        value = minDeliveryBonus.toFloat(),
                        onValueChange = {
                            val rounded = (it.toDouble() * 2).toInt() / 2.0
                            minDeliveryBonus = rounded
                        },
                        valueRange = 0f..20f,
                        steps = 19,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFF80AB),
                            activeTrackColor = Color(0xFFFF80AB),
                            inactiveTrackColor = DarkBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_screen_delivery_bonus")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickChip(label = "Qualquer Bônus", isSelected = minDeliveryBonus == 0.0) { minDeliveryBonus = 0.0 }
                        QuickChip(label = "+ R$ 3,00", isSelected = minDeliveryBonus == 3.0) { minDeliveryBonus = 3.0 }
                        QuickChip(label = "+ R$ 5,00", isSelected = minDeliveryBonus == 5.0) { minDeliveryBonus = 5.0 }
                        QuickChip(label = "+ R$ 10,00", isSelected = minDeliveryBonus == 10.0) { minDeliveryBonus = 10.0 }
                    }
                }
            }

            // ==========================================
            // 6. CONTROLE: GANHO POR QUILÔMETRO (R$/KM)
            // ==========================================
            item {
                FilterSettingCard(
                    icon = "⚡",
                    title = "Multiplicador Ganho por Km (R$/km)",
                    description = "Regra de ouro: garante que o valor bruto cubra gasolina, desgaste e tempo",
                    valueDisplay = formattedGainKm,
                    valueColor = Color(0xFFFFD700)
                ) {
                    Slider(
                        value = minGainPerKm.toFloat(),
                        onValueChange = {
                            val rounded = (it.toDouble() * 2).toInt() / 2.0
                            minGainPerKm = rounded
                        },
                        valueRange = 0f..10f,
                        steps = 19,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFFD700),
                            activeTrackColor = Color(0xFFFFD700),
                            inactiveTrackColor = DarkBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_screen_gain_per_km")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickChip(label = "Sem Regra", isSelected = minGainPerKm == 0.0) { minGainPerKm = 0.0 }
                        QuickChip(label = "R$ 4,00/km", isSelected = minGainPerKm == 4.0) { minGainPerKm = 4.0 }
                        QuickChip(label = "R$ 5,00/km", isSelected = minGainPerKm == 5.0) { minGainPerKm = 5.0 }
                        QuickChip(label = "R$ 6,00/km", isSelected = minGainPerKm == 6.0) { minGainPerKm = 6.0 }
                    }
                }
            }

            // =========================================================================
            // 6.5. FILTRO AUTOMÁTICO DE NOTIFICAÇÕES POR PISO DE PREÇO POR KM (R$/KM)
            // =========================================================================
            item {
                PricePerKmNotificationFilterLayout(
                    criteria = OfferFilterCriteria(
                        minValue = minValue,
                        maxDistanceKm = maxDistanceKm,
                        minDeliveryBonus = minDeliveryBonus,
                        minGainPerKm = minGainPerKm,
                        minHourlyMultiplier = minHourlyMultiplier,
                        onlyAcceptedNeural = onlyAcceptedNeural,
                        onlyMultiStack = onlyMultiStack,
                        safetySpeedThresholdKm = safetySpeedThresholdKm,
                        searchQuery = currentCriteria.searchQuery,
                        isAutoAcceptEnabled = isAutoAcceptEnabled,
                        autoAcceptMinGainPerKm = autoAcceptMinGainPerKm,
                        isNotificationFilterEnabled = isNotificationFilterEnabled,
                        notificationMinGainPerKm = notificationMinGainPerKm,
                        notificationAllowMultiStackBypass = notificationAllowMultiStackBypass,
                        notificationOnlyJarvisApproved = notificationOnlyJarvisApproved
                    ),
                    onCriteriaChange = { updated ->
                        isNotificationFilterEnabled = updated.isNotificationFilterEnabled
                        notificationMinGainPerKm = updated.notificationMinGainPerKm
                        notificationAllowMultiStackBypass = updated.notificationAllowMultiStackBypass
                        notificationOnlyJarvisApproved = updated.notificationOnlyJarvisApproved
                    }
                )
            }

            // ==========================================
            // 7. SWITCHES DE AUTOMAÇÃO INTELIGENTE
            // ==========================================
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = DarkCard),
                    border = BorderStroke(1.dp, DarkBorder),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            text = "AUTOMAÇÃO DO COPILOTO",
                            color = TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.6.sp
                        )

                        // Switch 1: Somente Jarvis Neural Aceitar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "🧠 Somente Radar Aceitar",
                                    color = TextLight,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Descarta chamadas classificadas como inviáveis pela IA",
                                    color = TextMuted,
                                    fontSize = 10.5.sp
                                )
                            }
                            Switch(
                                checked = onlyAcceptedNeural,
                                onCheckedChange = { onlyAcceptedNeural = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = NeonGreen,
                                    checkedTrackColor = NeonGreen.copy(alpha = 0.35f),
                                    uncheckedThumbColor = TextMuted,
                                    uncheckedTrackColor = DarkBorder
                                ),
                                modifier = Modifier.testTag("switch_screen_jarvis_filter")
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.8.dp)
                                .background(DarkBorder)
                        )

                        // Switch 2: Somente Entregas Mescladas
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "✨ Somente Entregas Mescladas (Multi-Stack)",
                                    color = TextLight,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Mostra apenas trajetos combinados de 2 ou mais apps com sinergia",
                                    color = TextMuted,
                                    fontSize = 10.5.sp
                                )
                            }
                            Switch(
                                checked = onlyMultiStack,
                                onCheckedChange = { onlyMultiStack = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = NeonGreen,
                                    checkedTrackColor = NeonGreen.copy(alpha = 0.35f),
                                    uncheckedThumbColor = TextMuted,
                                    uncheckedTrackColor = DarkBorder
                                ),
                                modifier = Modifier.testTag("switch_screen_multistack_filter")
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.8.dp)
                                .background(DarkBorder)
                        )

                        // Switch 3: Auto-Aceite Inteligente com Filtros Pré-definidos
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isAutoAcceptEnabled) NeonGreen.copy(alpha = 0.08f) else Color.Transparent)
                                .padding(if (isAutoAcceptEnabled) 8.dp else 0.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "⚡ Auto-Aceite Inteligente",
                                            color = if (isAutoAcceptEnabled) NeonGreen else TextLight,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(if (isAutoAcceptEnabled) NeonGreen else DarkBorder)
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = if (isAutoAcceptEnabled) "ATIVO" else "OFF",
                                                color = if (isAutoAcceptEnabled) DarkBg else TextMuted,
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Aceita automaticamente ofertas sem intervenção manual quando atingirem o ganho mínimo/km",
                                        color = TextMuted,
                                        fontSize = 10.5.sp
                                    )
                                }
                                Switch(
                                    checked = isAutoAcceptEnabled,
                                    onCheckedChange = { isAutoAcceptEnabled = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = NeonGreen,
                                        checkedTrackColor = NeonGreen.copy(alpha = 0.4f),
                                        uncheckedThumbColor = TextMuted,
                                        uncheckedTrackColor = DarkBorder
                                    ),
                                    modifier = Modifier.testTag("switch_screen_auto_accept")
                                )
                            }

                            if (isAutoAcceptEnabled) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Filtro pré-definido: Mínimo por Km",
                                        color = TextLight,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = formattedAutoAcceptGain,
                                        color = NeonGreen,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }

                                Slider(
                                    value = autoAcceptMinGainPerKm.toFloat(),
                                    onValueChange = {
                                        val rounded = (it.toDouble() * 2).toInt() / 2.0
                                        autoAcceptMinGainPerKm = rounded
                                    },
                                    valueRange = 3f..10f,
                                    steps = 13,
                                    colors = SliderDefaults.colors(
                                        thumbColor = NeonGreen,
                                        activeTrackColor = NeonGreen,
                                        inactiveTrackColor = DarkBorder
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("slider_screen_auto_accept_min_gain")
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    QuickChip(label = "R$ 4,00/km", isSelected = autoAcceptMinGainPerKm == 4.0) { autoAcceptMinGainPerKm = 4.0 }
                                    QuickChip(label = "R$ 5,00/km (Padrão)", isSelected = autoAcceptMinGainPerKm == 5.0) { autoAcceptMinGainPerKm = 5.0 }
                                    QuickChip(label = "R$ 6,50/km", isSelected = autoAcceptMinGainPerKm == 6.5) { autoAcceptMinGainPerKm = 6.5 }
                                    QuickChip(label = "R$ 8,00/km", isSelected = autoAcceptMinGainPerKm == 8.0) { autoAcceptMinGainPerKm = 8.0 }
                                }
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 8. CONTROLE: LIMITE DE VELOCIDADE PARA TRAVA DE SEGURANÇA (KM/H)
            // ==========================================
            item {
                FilterSettingCard(
                    icon = "🛡️",
                    title = "Trava de Segurança por Velocidade",
                    description = "Bloqueia toques e alertas durante pilotagem acima do limite configurado para evitar acidentes",
                    valueDisplay = formattedSpeedLimit,
                    valueColor = RedDecline
                ) {
                    Slider(
                        value = safetySpeedThresholdKm.toFloat(),
                        onValueChange = {
                            val rounded = it.toInt().toDouble()
                            safetySpeedThresholdKm = rounded
                        },
                        valueRange = 5f..35f,
                        steps = 29,
                        colors = SliderDefaults.colors(
                            thumbColor = RedDecline,
                            activeTrackColor = RedDecline,
                            inactiveTrackColor = DarkBorder
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("slider_screen_safety_speed_limit")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QuickChip(label = "10 km/h (Padrão)", isSelected = safetySpeedThresholdKm == 10.0) { safetySpeedThresholdKm = 10.0 }
                        QuickChip(label = "15 km/h", isSelected = safetySpeedThresholdKm == 15.0) { safetySpeedThresholdKm = 15.0 }
                        QuickChip(label = "20 km/h", isSelected = safetySpeedThresholdKm == 20.0) { safetySpeedThresholdKm = 20.0 }
                        QuickChip(label = "25 km/h", isSelected = safetySpeedThresholdKm == 25.0) { safetySpeedThresholdKm = 25.0 }
                    }
                }
            }

            // ==========================================
            // 8.5. SIMULADOR DE CALIBRAÇÃO EM TEMPO REAL
            // ==========================================
            item {
                val sampleValue = 24.00
                val sampleDistKm = 4.2
                val sampleTimeMin = 18
                val sampleGainKm = sampleValue / sampleDistKm // ~5.71
                val sampleHourlyRate = (sampleValue / sampleTimeMin) * 60.0 // 80.00/h
                val targetHourlyRate = 35.0 * minHourlyMultiplier

                val passesValue = sampleValue >= minValue
                val passesDist = sampleDistKm <= maxDistanceKm
                val passesGainKm = minGainPerKm == 0.0 || sampleGainKm >= minGainPerKm
                val passesHourly = sampleHourlyRate >= targetHourlyRate
                val allPasses = passesValue && passesDist && passesGainKm && passesHourly

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = DarkCard),
                    border = BorderStroke(1.2.dp, if (allPasses) NeonGreen.copy(alpha = 0.6f) else RedDecline.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(16.dp)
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
                                Text(text = "🧪", fontSize = 16.sp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "SIMULAÇÃO EM TEMPO REAL",
                                    color = TextLight,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.5.sp
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (allPasses) NeonGreen.copy(alpha = 0.15f) else RedDecline.copy(alpha = 0.15f))
                                    .border(0.8.dp, if (allPasses) NeonGreen else RedDecline, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = if (allPasses) "✅ PASSARIA NO FILTRO" else "❌ BLOQUEADA",
                                    color = if (allPasses) NeonGreen else RedDecline,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Black
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Dados da Corrida de Teste
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(DarkBg)
                                .border(1.dp, DarkBorder, RoundedCornerShape(10.dp))
                                .padding(10.dp)
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "🍔 Burger King • iFood + Rappi",
                                        color = TextLight,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "R$ 24,00",
                                        color = NeonGreen,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "📍 4.2 km • ⏱️ 18 min",
                                        color = TextMuted,
                                        fontSize = 11.sp
                                    )
                                    Text(
                                        text = "⚡ R$ 5,71/km • ⏱️ R$ 80,00/h",
                                        color = Color(0xFF00E5FF),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Status individual dos 3 critérios principais
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text = if (passesValue) "✔" else "✖", color = if (passesValue) NeonGreen else RedDecline, fontSize = 11.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Valor: R$ 24,00 ${if (passesValue) "≥" else "<"} Mínimo $formattedMinVal",
                                    color = if (passesValue) TextLight else RedDecline,
                                    fontSize = 11.sp
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text = if (passesDist) "✔" else "✖", color = if (passesDist) NeonGreen else RedDecline, fontSize = 11.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Distância: 4.2 km ${if (passesDist) "≤" else ">"} Raio Máximo $formattedMaxDist",
                                    color = if (passesDist) TextLight else RedDecline,
                                    fontSize = 11.sp
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text = if (passesHourly) "✔" else "✖", color = if (passesHourly) NeonGreen else RedDecline, fontSize = 11.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Ganho/Hora: R$ 80,00/h ${if (passesHourly) "≥" else "<"} Meta ${String.format(Locale("pt", "BR"), "R$ %.2f/h", targetHourlyRate)}",
                                    color = if (passesHourly) TextLight else RedDecline,
                                    fontSize = 11.sp
                                )
                            }
                            if (isAutoAcceptEnabled) {
                                val passesAuto = sampleGainKm >= autoAcceptMinGainPerKm
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(text = if (passesAuto) "⚡" else "⚠️", color = if (passesAuto) NeonGreen else RedDecline, fontSize = 11.sp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Auto-Aceite: R$ 5,71/km ${if (passesAuto) "≥" else "<"} Gatilho $formattedAutoAcceptGain (${if (passesAuto) "Aceite Automático Dispararia!" else "Requer toque manual"})",
                                        color = if (passesAuto) NeonGreen else RedDecline,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ==========================================
            // 9. BOTÕES DE SALVAMENTO E PERSISTÊNCIA
            // ==========================================
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp, bottom = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            minValue = 0.0
                            maxDistanceKm = 8.0
                            minDeliveryBonus = 0.0
                            minGainPerKm = 0.0
                            minHourlyMultiplier = 1.0
                            onlyAcceptedNeural = false
                            onlyMultiStack = false
                            safetySpeedThresholdKm = 10.0
                            isAutoAcceptEnabled = false
                            autoAcceptMinGainPerKm = 5.0
                            isNotificationFilterEnabled = true
                            notificationMinGainPerKm = 5.0
                            notificationAllowMultiStackBypass = true
                            notificationOnlyJarvisApproved = false
                            isGeoRadiusFilterActive = false
                            maxPickupRadiusKm = 10.0
                            HapticFeedbackHelper.vibrateClick(context)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RedDecline),
                        border = BorderStroke(1.dp, RedDecline.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = "LIMPAR",
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }

                    Button(
                        onClick = {
                            val newCriteria = OfferFilterCriteria(
                                minValue = minValue,
                                maxDistanceKm = maxDistanceKm,
                                minDeliveryBonus = minDeliveryBonus,
                                minGainPerKm = minGainPerKm,
                                minHourlyMultiplier = minHourlyMultiplier,
                                onlyAcceptedNeural = onlyAcceptedNeural,
                                onlyMultiStack = onlyMultiStack,
                                safetySpeedThresholdKm = safetySpeedThresholdKm,
                                searchQuery = currentCriteria.searchQuery,
                                isAutoAcceptEnabled = isAutoAcceptEnabled,
                                autoAcceptMinGainPerKm = autoAcceptMinGainPerKm,
                                isNotificationFilterEnabled = isNotificationFilterEnabled,
                                notificationMinGainPerKm = notificationMinGainPerKm,
                                notificationAllowMultiStackBypass = notificationAllowMultiStackBypass,
                                notificationOnlyJarvisApproved = notificationOnlyJarvisApproved,
                                isGeoRadiusFilterActive = isGeoRadiusFilterActive,
                                maxPickupRadiusKm = maxPickupRadiusKm,
                                enabledCategories = currentCriteria.enabledCategories,
                                categoryMergingPolicy = currentCriteria.categoryMergingPolicy,
                                vehicleCargoProfile = currentCriteria.vehicleCargoProfile
                            )
                            // Salva no SharedPreferences
                            FilterPreferencesManager.saveCriteria(context, newCriteria)
                            DeepOrderPoolMergingEngine.getInstance(context).setCategoryPreferences(
                                categories = newCriteria.enabledCategories,
                                policy = newCriteria.categoryMergingPolicy,
                                vehicleProfile = newCriteria.vehicleCargoProfile
                            )
                            onSaveCriteria(newCriteria)
                            HapticFeedbackHelper.vibrateSuccess(context)
                            Toast.makeText(context, "Filtros aplicados com sucesso!", Toast.LENGTH_SHORT).show()
                            onNavigateBack()
                        },
                        modifier = Modifier
                            .weight(1.6f)
                            .height(52.dp)
                            .testTag("btn_save_filter_settings"),
                        colors = ButtonDefaults.buttonColors(containerColor = NeonGreen),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = "💾 SALVAR E APLICAR",
                            color = DarkBg,
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp
                        )
                    }
                }
            }

            // 9.5. CENTRAL DE DIAGNÓSTICO & TESTES DE BANCADA (HUD, VOZ, VPS E LOGS)
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp, bottom = 6.dp)
                        .testTag("card_diagnostics_lab"),
                    colors = CardDefaults.cardColors(containerColor = DarkCard),
                    border = BorderStroke(1.dp, Color(0xFF00D2FF).copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFF00D2FF).copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("🧪", fontSize = 18.sp)
                            }
                            Column {
                                Text(
                                    text = "LAB DE DIAGNÓSTICO & BANCADA",
                                    color = Color(0xFF00D2FF),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.8.sp
                                )
                                Text(
                                    text = "Testes de campo, voz, sobreposição e telemetria",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        // 1. Status e Ping da VPS Hostinger
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(DarkBg, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "Servidor Radar (radar.coreclube333.com)",
                                    color = TextLight,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Latência: $vpsLatencyText",
                                    color = if (vpsLatencyText.contains("ms")) NeonGreen else TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Button(
                                onClick = {
                                    coroutineScope.launch {
                                        isCheckingVps = true
                                        vpsLatencyText = "Medindo..."
                                        val latency = withContext(Dispatchers.IO) {
                                            try {
                                                val start = System.currentTimeMillis()
                                                val url = URL("https://radar.coreclube333.com/api/ping")
                                                val conn = url.openConnection() as HttpURLConnection
                                                conn.connectTimeout = 4000
                                                conn.readTimeout = 4000
                                                conn.requestMethod = "GET"
                                                val code = conn.responseCode
                                                conn.disconnect()
                                                if (code == 200) "${System.currentTimeMillis() - start} ms (Online)" else "Erro $code"
                                            } catch (e: Exception) {
                                                "Offline (${e.message?.take(15)})"
                                            }
                                        }
                                        vpsLatencyText = latency
                                        isCheckingVps = false
                                        Toast.makeText(context, "VPS: $latency", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00D2FF).copy(alpha = 0.2f)),
                                border = BorderStroke(1.dp, Color(0xFF00D2FF)),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                enabled = !isCheckingVps
                            ) {
                                Text("Ping VPS", color = Color(0xFF00D2FF), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // 2. Botão Testar Bolha Flutuante sobre outros apps — SOMENTE debug
                        // (injeta oferta ficticia na bolha real; fora da build do assinante).
                        if (RadarAppConstants.isSimulationEnabled) {
                        OutlinedButton(
                            onClick = {
                                if (!OverlayWindowManager.canDrawOverlays(context)) {
                                    Toast.makeText(context, "Conceda permissão de sobrepor a outros apps", Toast.LENGTH_LONG).show()
                                    OverlayWindowManager.requestOverlayPermission(context)
                                } else {
                                    val overlay = OverlayWindowManager.getInstance(context)
                                    overlay.show()
                                    overlay.showTacticalOffer(
                                        OverlayWindowManager.FloatingTacticalOffer(
                                            appName = "iFood",
                                            packageName = "br.com.ifood.driver",
                                            value = 28.50,
                                            distanceKm = 3.9,
                                            pricePerKm = 7.30,
                                            isGoodDeal = true,
                                            dealLabel = "R$ 7,30/km 🟢 EXCELENTE",
                                            destination = "Av. Paulista, 1578 (Masp)",
                                            pickup = "Burger King Paulista",
                                            hasDualRoute = true,
                                            dualRouteAppName = "Rappi",
                                            dualRouteExtraGain = 16.50,
                                            haversineDeviationMeters = 280,
                                            haversineExtraMinutes = 3.5,
                                            haversineExplanation = "Coleta a 280m no mesmo sentido viário"
                                        )
                                    )
                                    Toast.makeText(context, "Bolha tática ativada! Minimize o app para ver.", Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, NeonGreen.copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("⚡ Testar Bolha Tática sobre outros Apps (HUD)", color = NeonGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        } // fim isSimulationEnabled (testar bolha)

                        Spacer(modifier = Modifier.height(8.dp))

                        // 3. Botão Testar Anúncio de Voz Jarvis no Fone
                        OutlinedButton(
                            onClick = {
                                OfferTextToSpeechEngine.getInstance(context).speak(
                                    "Atenção piloto: oferta iFood detectada. Vinte e oito reais e cinquenta centavos para três ponto nove quilômetros. Lucro de sete reais e trinta centavos por quilômetro. Região recomendada. Sugestão Radar: Aceitar."
                                )
                                Toast.makeText(context, "Anúncio de voz enviado ao fone/alto-falante!", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, Color(0xFFFFB800).copy(alpha = 0.6f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("🔊 Testar Voz Radar no Fone Bluetooth", color = Color(0xFFFFB800), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // 4. Ver Logs da Caixa-Preta (Crash Logs)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    crashLogsContent = GlobalCrashReporter.getLocalCrashLogs(context)
                                    showCrashLogsDialog = true
                                },
                                modifier = Modifier.weight(1f),
                                border = BorderStroke(1.dp, Color(0xFFFF5252).copy(alpha = 0.6f)),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("📋 Ver Logs de Erro", color = Color(0xFFFF5252), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }

                            OutlinedButton(
                                onClick = {
                                    GlobalCrashReporter.clearLocalCrashLogs(context)
                                    Toast.makeText(context, "Histórico de logs limpo com sucesso!", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(0.7f),
                                border = BorderStroke(1.dp, DarkBorder),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("🗑️ Limpar", color = TextMuted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }

            // 9.8. CONTA, PRIVACIDADE & EXCLUSÃO DE DADOS (LGPD / GOOGLE PLAY)
            item {
                val signedInEmail = remember { Firebase.auth.currentUser?.email }
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 6.dp)
                        .testTag("card_lgpd_account_privacy"),
                    colors = CardDefaults.cardColors(containerColor = DarkCard),
                    border = BorderStroke(1.dp, Color(0xFFFF5252).copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "🔐 CONTA, PRIVACIDADE & LGPD",
                            color = Color(0xFFFF8A80),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.8.sp
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (!signedInEmail.isNullOrBlank()) {
                                "Conta conectada: $signedInEmail"
                            } else {
                                "Modo local ativo (dados sincronizados apenas neste aparelho)."
                            },
                            color = TextLight,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Você pode remover permanentemente sua conta Google vinculada, registros na nuvem e cache local a qualquer momento.",
                            color = TextMuted,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                        if (!deleteAccountFeedback.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = deleteAccountFeedback ?: "",
                                color = Color(0xFFFFB800),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { showDeleteAccountDialog = true },
                            enabled = !isDeletingAccount,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_delete_account_and_data"),
                            border = BorderStroke(1.dp, Color(0xFFFF5252)),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = "Excluir Minha Conta e Dados",
                                color = Color(0xFFFF5252),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // 10. RODAPÉ DE VERSÃO E GATILHO MODO DESENVOLVEDOR (5 TOQUES)
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Radar Coordinator v2.4.0 (Build 142) • Radar",
                        color = TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                if (isAdminUnlocked) {
                                    onOpenAdminCockpit()
                                } else {
                                    val triggered = AdminSecurityManager.registerDeveloperTap()
                                    if (triggered) {
                                        showAdminPinDialog = true
                                    } else {
                                        val remaining = AdminSecurityManager.getRemainingTaps()
                                        if (remaining in 1..4) {
                                            Toast.makeText(context, "Faltam $remaining toques para modo administrador", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("footer_app_version")
                    )

                    if (isAdminUnlocked) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "🛠️ Modo Desenvolvedor Ativo • Toque para abrir Cockpit",
                            color = NeonGreen,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable { onOpenAdminCockpit() }
                                .padding(4.dp)
                        )
                    }
                }
            }
        }
    }

    if (showAdminPinDialog) {
        AdminPinAuthDialog(
            onDismiss = { showAdminPinDialog = false },
            onSuccess = {
                showAdminPinDialog = false
                onOpenAdminCockpit()
            }
        )
    }

    if (showCrashLogsDialog) {
        AlertDialog(
            onDismissRequest = { showCrashLogsDialog = false },
            containerColor = DarkCardElevated,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("🛡️ Logs de Diagnóstico & Falhas", color = TextLight, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 340.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = if (crashLogsContent.isNotBlank()) crashLogsContent else "Nenhuma falha registrada! O app está operando de forma estável e 100% segura.",
                        color = if (crashLogsContent.isNotBlank()) Color(0xFFFFB800) else NeonGreen,
                        fontSize = 11.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showCrashLogsDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = NeonGreen)
                ) {
                    Text("Fechar", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        GlobalCrashReporter.clearLocalCrashLogs(context)
                        crashLogsContent = ""
                        showCrashLogsDialog = false
                        Toast.makeText(context, "Logs limpos!", Toast.LENGTH_SHORT).show()
                    },
                    border = BorderStroke(1.dp, Color(0xFFFF5252))
                ) {
                    Text("Limpar Histórico", color = Color(0xFFFF5252))
                }
            }
        )
    }

    if (showDeleteAccountDialog) {
        AlertDialog(
            onDismissRequest = { if (!isDeletingAccount) showDeleteAccountDialog = false },
            containerColor = DarkCardElevated,
            title = {
                Text(
                    text = "Excluir conta e dados?",
                    color = Color(0xFFFF8A80),
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Esta ação é irreversível e apagará seu perfil na nuvem, histórico de entregas sincronizado, preferências locais, cache offline e o vínculo da sua conta Google com o Radar Coordinator.",
                        color = TextLight,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                    if (isDeletingAccount) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = Color(0xFFFF5252),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = "Excluindo conta e limpando dados...",
                                color = Color(0xFFFFB800),
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isDeletingAccount) return@Button
                        isDeletingAccount = true
                        coroutineScope.launch {
                            when (val result = AccountDeletionManager.deleteAccountAndData(context)) {
                                is AccountDeletionResult.Success -> {
                                    isDeletingAccount = false
                                    showDeleteAccountDialog = false
                                    deleteAccountFeedback = result.message
                                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                    onNavigateBack()
                                }
                                is AccountDeletionResult.RequiresRecentLogin -> {
                                    isDeletingAccount = false
                                    showDeleteAccountDialog = false
                                    deleteAccountFeedback = result.message
                                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                }
                                is AccountDeletionResult.Error -> {
                                    isDeletingAccount = false
                                    deleteAccountFeedback = result.message
                                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    },
                    enabled = !isDeletingAccount,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF5252)),
                    modifier = Modifier.testTag("btn_confirm_delete_account")
                ) {
                    Text(
                        text = if (isDeletingAccount) "Excluindo..." else "Confirmar Exclusão",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { if (!isDeletingAccount) showDeleteAccountDialog = false },
                    enabled = !isDeletingAccount
                ) {
                    Text("Cancelar", color = TextMuted)
                }
            }
        )
    }
}

// ----------------------------------------------------
// COMPONENTES AUXILIARES DE DESIGN
// ----------------------------------------------------

@Composable
private fun FilterSettingCard(
    icon: String,
    title: String,
    description: String,
    valueDisplay: String,
    valueColor: Color,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = DarkCard),
        border = BorderStroke(1.dp, DarkBorder),
        shape = RoundedCornerShape(16.dp)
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
                    Text(text = icon, fontSize = 18.sp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = title,
                            color = TextLight,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = description,
                            color = TextMuted,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = valueDisplay,
                    color = valueColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Black
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            content()
        }
    }
}

@Composable
private fun PresetStrategyCard(
    icon: String,
    title: String,
    details: String,
    badge: String,
    badgeColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .width(220.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (isSelected) DarkCardElevated else DarkCard)
            .border(
                1.2.dp,
                if (isSelected) NeonGreen else DarkBorder,
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = icon, fontSize = 20.sp)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(badgeColor.copy(alpha = 0.15f))
                        .border(0.8.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badge,
                        color = badgeColor,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = title,
                color = TextLight,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(2.dp))

            Text(
                text = details,
                color = TextMuted,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun QuickChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) NeonGreen else DarkCardElevated)
            .border(
                1.dp,
                if (isSelected) NeonGreen else DarkBorder,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            color = if (isSelected) Color(0xFF04140C) else TextMuted,
            fontSize = 10.5.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
        )
    }
}
