package com.example

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.TwoWheeler
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * DeepOrderPoolCockpitCard
 *
 * Painel principal de Mesclagens (Aba 2) — 100% compatível com Modo Sol,
 * utilizando o HeroMergeDecisionCard de decisão em 3 segundos, alvos >= 48dp,
 * texto >= 11sp, Inteligência da Fase 4 e simulações restritas a BuildConfig.DEBUG.
 */
@Composable
fun DeepOrderPoolCockpitCard(
    onComboAccepted: ((MergedDeliveryCombo) -> Unit)? = null,
    onComboDeclined: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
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
    val smartPrefs by SmartMergeIntelligenceManager.prefsState.collectAsState()

    var showHistorySection by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        SmartMergeIntelligenceManager.initialize(context)
    }

    val visibleCombos = remember(rankedCombos, smartPrefs) {
        if (smartPrefs.mergeOnlyModeEnabled) {
            rankedCombos.filter { SmartMergeIntelligenceManager.matchesMergeOnlyCriteria(it) }
        } else {
            rankedCombos
        }
    }

    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(palette.borderWidth, palette.border),
        elevation = CardDefaults.cardElevation(defaultElevation = if (palette.isNight) 4.dp else 1.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("card_deep_order_pool")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Alerta de imprevisto (atraso ou corrida expirada)
            activeIncidentNotice?.let { notice ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.dangerTint,
                    border = BorderStroke(1.5.dp, palette.danger),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = notice,
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.danger,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { poolEngine.dismissIncidentNotice() },
                            colors = ButtonDefaults.buttonColors(containerColor = palette.danger),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Text("OK", fontFamily = PlusJakartaFontFamily, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Cabeçalho limpo
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(palette.emeraldTint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = "Central de Mesclagens",
                            tint = palette.emerald,
                            modifier = Modifier.size(22.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = "Mesclagem Multi-App",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "$appsCount apps com ofertas • ${poolOffers.size} ofertas no radar",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (visibleCombos.isNotEmpty()) palette.emeraldTint else palette.cardSurface
                ) {
                    Text(
                        text = when {
                            visibleCombos.isNotEmpty() -> "${visibleCombos.size} COMBOS"
                            // Selo derivado do estado real do leitor (lastScanTimestamp):
                            // sem leitura ainda, buscando (leitura recente) ou ultima leitura.
                            lastScan <= 0L -> "SEM LEITURA AINDA"
                            System.currentTimeMillis() - lastScan <= 120_000L -> "BUSCANDO"
                            else -> "ÚLTIMA LEITURA ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastScan))}"
                        },
                        fontFamily = PlusJakartaFontFamily,
                        color = if (visibleCombos.isNotEmpty()) palette.emerald else palette.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }

            // Como funciona: so descreve o comportamento real do motor desta tela.
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.cardSurface,
                border = BorderStroke(palette.borderWidth, palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("como_funciona_mesclagens")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Como funciona",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "O Radar lê as telas e as notificações dos seus apps de entrega — só leitura, sem tocar em nenhum botão — procurando ofertas com valor e distância. " +
                            "Quando duas ofertas têm coleta e entrega com coordenadas reais, ele cruza as rotas e mede o desvio extra de juntar as duas. " +
                            "Só aparece aqui o par que combina de verdade, com os valores somados e o líquido estimado. " +
                            "Sem coordenada real ou com qualquer dúvida, o Radar fica em silêncio: não inventa mesclagem. " +
                            "Quem decide é você, no card de decisão. Nada é aceito sozinho.",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            // Banner de Modo Só-Mesclagem ativo (Fase 4)
            if (smartPrefs.mergeOnlyModeEnabled) {
                Surface(
                    color = palette.emeraldTint,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = String.format(
                            Locale("pt", "BR"),
                            "Modo só-mesclagem ativo: mínimo R$ %.2f/km • desvio até %d m",
                            smartPrefs.mergeOnlyMinRatePerKm,
                            smartPrefs.mergeOnlyMaxDeviationMeters
                        ),
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.emerald,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Controles rápidos (>= 48dp touch targets)
            Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = isHoldMode,
                    onClick = { poolEngine.toggleHoldMode(!isHoldMode) },
                    label = {
                        Text(
                            text = if (isHoldMode) "Combos fixos" else "Expirar rápido",
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = if (isHoldMode) Icons.Default.Lock else Icons.Default.LockOpen,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    colors = radarChipColors(),
                    border = radarChipBorder(isHoldMode),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("chip_hold_mode")
                )

                FilterChip(
                    selected = mergingPolicy != CategoryMergingPolicy.SMART_COMPATIBLE,
                    onClick = { poolEngine.cycleMergingPolicy() },
                    label = {
                        Text(
                            text = mergingPolicy.label,
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = radarChipColors(),
                    border = radarChipBorder(mergingPolicy != CategoryMergingPolicy.SMART_COMPATIBLE),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_cycle_merging_policy")
                )

                FilterChip(
                    selected = false,
                    onClick = { poolEngine.cycleVehicleCargoProfile() },
                    label = {
                        Text(
                            text = vehicleProfile.shortLabel,
                            fontFamily = PlusJakartaFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    leadingIcon = {
                        Icon(Icons.Default.TwoWheeler, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = radarChipColors(),
                    border = radarChipBorder(false),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_cycle_vehicle_profile")
                )

                if (comboHistory.isNotEmpty()) {
                    FilterChip(
                        selected = showHistorySection,
                        onClick = { showHistorySection = !showHistorySection },
                        label = {
                            Text(
                                text = "Histórico (${comboHistory.size})",
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        leadingIcon = {
                            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                        },
                        colors = radarChipColors(),
                        border = radarChipBorder(showHistorySection),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    )
                }
            }
                // Sinal de rolagem: degrade na borda direita indica que ha mais chips
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(28.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, palette.surface)
                            )
                        )
                )
            }

            // Chips de Categoria (>= 48dp touch targets, >= 11sp text)
            Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RideDeliveryCategory.entries.forEach { category ->
                    val isActive = selectedCategories.contains(category)
                    FilterChip(
                        selected = isActive,
                        onClick = { poolEngine.toggleCategoryFilter(category) },
                        label = {
                            Text(
                                text = category.shortLabel,
                                fontFamily = PlusJakartaFontFamily,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        colors = radarChipColors(),
                        border = radarChipBorder(isActive),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("chip_pool_cat_${category.id}")
                    )
                }
            }
                // Sinal de rolagem: degrade na borda direita indica que ha mais chips
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxHeight()
                        .width(28.dp)
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, palette.surface)
                            )
                        )
                )
            }

            // Lista de Combos usando o Card-Herói de 3 segundos ou Estado Vazio claro
            if (visibleCombos.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = palette.cardSurface,
                    border = BorderStroke(palette.borderWidth, palette.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (rankedCombos.isNotEmpty() && smartPrefs.mergeOnlyModeEnabled) {
                                "Nenhuma mesclagem atingiu seu filtro atual"
                            } else {
                                "Aguardando ofertas compatíveis no mesmo caminho"
                            },
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Fique online nos seus apps de entrega — iFood, 99, Uber, Rappi e os demais que você usa. Pode deixar em segundo plano: o Radar acompanha as ofertas que chegarem e avisa aqui e por áudio.",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center
                        )

                        if (lastScan > 0L) {
                            Text(
                                text = "Última leitura: ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(lastScan))}",
                                fontFamily = JetBrainsMonoFontFamily,
                                color = palette.textMuted,
                                fontSize = 11.sp
                            )
                        }

                        // Simulação estritamente restrita a builds DEBUG (Fase 1)
                        if (RadarAppConstants.isSimulationEnabled) {
                            Spacer(modifier = Modifier.height(4.dp))
                            OutlinedButton(
                                onClick = {
                                    simulateDemoPoolOffers(poolEngine)
                                    Toast.makeText(context, "Combos de demonstração carregados (DEBUG).", Toast.LENGTH_SHORT).show()
                                },
                                border = BorderStroke(palette.borderWidth, palette.emerald),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("btn_debug_simulate_pool")
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = palette.emerald, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Simular Ofertas (Debug)",
                                    fontFamily = PlusJakartaFontFamily,
                                    color = palette.emerald,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    visibleCombos.forEachIndexed { index, combo ->
                        HeroMergeDecisionCard(
                            combo = combo,
                            position = index + 1,
                            onAcceptCombo = {
                                // Só intenção: quem decide o resto é a coreografia de
                                // aceite (onComboAccepted -> espera + confirmação pela
                                // leitura). A chamada direta ao MergedRouteLauncher
                                // saiu daqui: ela registrava a 1ª mesclagem no servidor
                                // e abria a rota no Maps no TOQUE, antes do aceite real.
                                onComboAccepted?.invoke(combo)
                            },
                            onDismissCombo = {
                                poolEngine.dismissCombo(combo.id)
                                onComboDeclined?.invoke()
                                Toast.makeText(context, "Mesclagem recusada.", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }

                // Histórico do turno (quando expandido)
                if (showHistorySection && comboHistory.isNotEmpty()) {
                    HorizontalDivider(color = palette.border)
                    Text(
                        text = "MESCLAGENS REGISTRADAS HOJE (${comboHistory.size})",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        comboHistory.take(10).forEach { hCombo ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = palette.cardSurface,
                                border = BorderStroke(palette.borderWidth, palette.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${hCombo.primaryOffer.appName} + ${hCombo.secondaryOffer.appName}",
                                            fontFamily = PlusJakartaFontFamily,
                                            color = palette.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "${hCombo.primaryOffer.restaurantName} • ${String.format(Locale("pt", "BR"), "%.1f", hCombo.combinedDistanceKm)} km",
                                            fontFamily = PlusJakartaFontFamily,
                                            color = palette.textSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = String.format(Locale("pt", "BR"), "+R$ %.2f", hCombo.totalGrossRevenue),
                                            fontFamily = JetBrainsMonoFontFamily,
                                            color = palette.emerald,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                        Text(
                                            text = String.format(Locale("pt", "BR"), "líq. est. R$ %.2f", hCombo.netProfit),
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

                // Rodapé: estimativa + Limpar Pool (>= 48dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Valores líquidos são estimativas com combustível",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = {
                            poolEngine.clearPool()
                            Toast.makeText(context, "Lista de mesclagens limpa.", Toast.LENGTH_SHORT).show()
                        },
                        border = BorderStroke(palette.borderWidth, palette.border),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("btn_clear_pool")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "Limpar",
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
}

/**
 * Executa a alternância assistida entre os dois aplicativos do combo.
 */
fun executeComboQuickSwitch(context: Context, combo: MergedDeliveryCombo) {
    AssistedQuickSwitchManager.getInstance(context).executeComboQuickSwitch(
        primaryApp = combo.primaryOffer.appName,
        primaryPackage = combo.primaryOffer.packageName,
        secondaryApp = combo.secondaryOffer.appName,
        secondaryPackage = combo.secondaryOffer.packageName
    )
    Toast.makeText(
        context,
        "Abrindo ${combo.primaryOffer.appName} + ${combo.secondaryOffer.appName}. Lembre de pausar outros apps.",
        Toast.LENGTH_LONG
    ).show()
}

/**
 * Gera ofertas realistas no pool apenas para validação em builds DEBUG.
 */
fun simulateDemoPoolOffers(engine: DeepOrderPoolMergingEngine) {
    val ifoodOffers = listOf(
        ScreenPoolOffer(
            appName = "iFood",
            packageName = "com.ifood.driver",
            restaurantName = "Madero Paulista",
            pickupAddress = "Av. Paulista, 1230",
            dropoffAddress = "Rua Oscar Freire, 900 - Jardins",
            value = 23.00,
            distanceKm = 3.1,
            pickupLat = -23.5614,
            pickupLng = -46.6559,
            dropoffLat = -23.5630,
            dropoffLng = -46.6680
        )
    )

    val noventaOffers = listOf(
        ScreenPoolOffer(
            appName = "99Food",
            packageName = "com.didiglobal.driver",
            restaurantName = "Drogaria São Paulo",
            pickupAddress = "Av. Paulista, 1340",
            dropoffAddress = "Alameda Lorena, 1400 - Jardins",
            value = 18.50,
            distanceKm = 2.6,
            pickupLat = -23.5622,
            pickupLng = -46.6548,
            dropoffLat = -23.5610,
            dropoffLng = -46.6650
        )
    )

    engine.ingestPoolOffers("iFood", ifoodOffers)
    engine.ingestPoolOffers("99Food", noventaOffers)
}
