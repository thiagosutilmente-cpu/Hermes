package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StartupShiftData(
    val dateKey: String = "",
    val earningsBrl: Double = 0.0,
    val tripsCount: Int = 0,
    val distanceKm: Double = 0.0,
    val onlineSeconds: Long = 0L,
    val mergedCount: Int = 0,
    val declinedCount: Int = 0,
    val returnTripsSavedCount: Int = 0,
    val dailyGoalBrl: Double = RadarAppConstants.DEFAULT_DAILY_GOAL_BRL,
    val history: List<HistoryItem> = emptyList()
) {
    val averageRatePerKm: Double
        get() = if (distanceKm > 0.0) earningsBrl / distanceKm else 0.0

    val estimatedFuelCostBrl: Double
        get() = distanceKm * RadarAppConstants.ESTIMATED_FUEL_COST_PER_KM_BRL

    val estimatedNetProfitBrl: Double
        get() = (earningsBrl - estimatedFuelCostBrl).coerceAtLeast(0.0)
}

object StartupShiftStorage {
    private const val PREFS_NAME = "radar_startup_turn_prefs"
    private const val KEY_DATE = "shift_date"
    private const val KEY_EARNINGS = "shift_earnings_brl"
    private const val KEY_TRIPS = "shift_trips_count"
    private const val KEY_DISTANCE = "shift_distance_km"
    private const val KEY_ONLINE_SECONDS = "shift_online_seconds"
    private const val KEY_MERGED_COUNT = "shift_merged_count"
    private const val KEY_DECLINED_COUNT = "shift_declined_count"
    private const val KEY_RETURN_TRIPS_SAVED = "shift_return_trips_saved"
    private const val KEY_DAILY_GOAL = "shift_daily_goal_brl"
    private const val KEY_HISTORY_JSON = "shift_history_json"
    private const val MAX_HISTORY_ITEMS = 50

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun loadTodayShift(context: Context): StartupShiftData {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        val savedGoal = Double.fromBits(
            prefs.getLong(KEY_DAILY_GOAL, RadarAppConstants.DEFAULT_DAILY_GOAL_BRL.toBits())
        ).coerceIn(100.0, 1500.0)
        val savedDate = prefs.getString(KEY_DATE, "") ?: ""
        if (savedDate != today) {
            val fresh = StartupShiftData(dateKey = today, dailyGoalBrl = savedGoal)
            saveShift(context, fresh)
            return fresh
        }

        val earnings = Double.fromBits(prefs.getLong(KEY_EARNINGS, 0.0.toBits()))
        val trips = prefs.getInt(KEY_TRIPS, 0)
        val distance = Double.fromBits(prefs.getLong(KEY_DISTANCE, 0.0.toBits()))
        val onlineSec = prefs.getLong(KEY_ONLINE_SECONDS, 0L).coerceAtLeast(0L)
        val mergedCount = prefs.getInt(KEY_MERGED_COUNT, 0).coerceAtLeast(0)
        val declinedCount = prefs.getInt(KEY_DECLINED_COUNT, 0).coerceAtLeast(0)
        val returnSaved = prefs.getInt(KEY_RETURN_TRIPS_SAVED, 0).coerceAtLeast(0)
        val history = parseHistory(prefs.getString(KEY_HISTORY_JSON, "[]") ?: "[]")

        return StartupShiftData(
            dateKey = today,
            earningsBrl = earnings.coerceAtLeast(0.0),
            tripsCount = trips.coerceAtLeast(0),
            distanceKm = distance.coerceAtLeast(0.0),
            onlineSeconds = onlineSec,
            mergedCount = mergedCount,
            declinedCount = declinedCount,
            returnTripsSavedCount = returnSaved,
            dailyGoalBrl = savedGoal,
            history = history
        )
    }

    fun recordAcceptedTrip(context: Context, offer: StartupOffer): StartupShiftData {
        val current = loadTodayShift(context)
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val distanceStr = String.format(Locale("pt", "BR"), "%.1f km", offer.distanceKm)
        val newEntry = HistoryItem(
            app = offer.appName,
            color = offer.appColor,
            restaurant = offer.restaurant,
            amount = offer.payout,
            time = timeStr,
            distance = distanceStr
        )
        val updated = current.copy(
            earningsBrl = current.earningsBrl + offer.payout.coerceAtLeast(0.0),
            tripsCount = current.tripsCount + 1,
            distanceKm = current.distanceKm + offer.distanceKm.coerceAtLeast(0.0),
            mergedCount = current.mergedCount + if (offer.isChained) 1 else 0,
            history = (listOf(newEntry) + current.history).take(MAX_HISTORY_ITEMS)
        )
        saveShift(context, updated)
        return updated
    }

    fun recordMergedCombo(context: Context, combo: MergedDeliveryCombo, isReturnTrip: Boolean = false): StartupShiftData {
        val current = loadTodayShift(context)
        val timeStr = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val distanceStr = String.format(Locale("pt", "BR"), "%.1f km • 2 entregas", combo.combinedDistanceKm)
        val newEntry = HistoryItem(
            app = "Mesclagem",
            color = RadarGreenPrimary,
            restaurant = "${combo.primaryOffer.restaurantName} + ${combo.secondaryOffer.restaurantName}",
            amount = combo.totalGrossRevenue,
            time = timeStr,
            distance = distanceStr
        )
        val updated = current.copy(
            earningsBrl = current.earningsBrl + combo.totalGrossRevenue.coerceAtLeast(0.0),
            tripsCount = current.tripsCount + 2,
            distanceKm = current.distanceKm + combo.combinedDistanceKm.coerceAtLeast(0.0),
            mergedCount = current.mergedCount + 1,
            returnTripsSavedCount = current.returnTripsSavedCount + if (isReturnTrip) 1 else 0,
            history = (listOf(newEntry) + current.history).take(MAX_HISTORY_ITEMS)
        )
        saveShift(context, updated)
        return updated
    }

    fun recordDeclinedDecision(context: Context): StartupShiftData {
        val current = loadTodayShift(context)
        val updated = current.copy(declinedCount = current.declinedCount + 1)
        saveShift(context, updated)
        return updated
    }

    fun saveDailyGoal(context: Context, goalBrl: Double): StartupShiftData {
        val current = loadTodayShift(context)
        val safeGoal = goalBrl.coerceIn(100.0, 1500.0)
        val updated = current.copy(dailyGoalBrl = safeGoal)
        saveShift(context, updated)
        return updated
    }

    fun persistOnlineSeconds(context: Context, totalOnlineSeconds: Long) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        if (prefs.getString(KEY_DATE, "") != today) {
            val savedGoal = Double.fromBits(
                prefs.getLong(KEY_DAILY_GOAL, RadarAppConstants.DEFAULT_DAILY_GOAL_BRL.toBits())
            ).coerceIn(100.0, 1500.0)
            saveShift(context, StartupShiftData(dateKey = today, onlineSeconds = totalOnlineSeconds, dailyGoalBrl = savedGoal))
        } else {
            prefs.edit().putLong(KEY_ONLINE_SECONDS, totalOnlineSeconds.coerceAtLeast(0L)).apply()
        }
    }

    fun resetTodayShift(context: Context): StartupShiftData {
        val currentGoal = loadTodayShift(context).dailyGoalBrl
        val fresh = StartupShiftData(dateKey = todayKey(), dailyGoalBrl = currentGoal)
        saveShift(context, fresh)
        return fresh
    }

    fun formatOnlineDuration(seconds: Long): String {
        val safeSec = seconds.coerceAtLeast(0L)
        val totalMin = safeSec / 60L
        val hours = totalMin / 60L
        val mins = totalMin % 60L
        return if (hours > 0L) {
            "${hours}h ${mins}m"
        } else {
            "${mins}m"
        }
    }

    private fun saveShift(context: Context, data: StartupShiftData) {
        val array = JSONArray()
        data.history.take(MAX_HISTORY_ITEMS).forEach { item ->
            array.put(
                JSONObject().apply {
                    put("app", item.app)
                    put("colorArgb", item.color.toArgb())
                    put("restaurant", item.restaurant)
                    put("amount", item.amount)
                    put("time", item.time)
                    put("distance", item.distance)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_DATE, data.dateKey.ifBlank { todayKey() })
            .putLong(KEY_EARNINGS, data.earningsBrl.toBits())
            .putInt(KEY_TRIPS, data.tripsCount)
            .putLong(KEY_DISTANCE, data.distanceKm.toBits())
            .putLong(KEY_ONLINE_SECONDS, data.onlineSeconds)
            .putInt(KEY_MERGED_COUNT, data.mergedCount)
            .putInt(KEY_DECLINED_COUNT, data.declinedCount)
            .putInt(KEY_RETURN_TRIPS_SAVED, data.returnTripsSavedCount)
            .putLong(KEY_DAILY_GOAL, data.dailyGoalBrl.toBits())
            .putString(KEY_HISTORY_JSON, array.toString())
            .apply()
    }

    private fun parseHistory(raw: String): List<HistoryItem> {
        return try {
            val array = JSONArray(raw)
            val list = ArrayList<HistoryItem>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                list.add(
                    HistoryItem(
                        app = obj.optString("app", "App"),
                        color = Color(obj.optInt("colorArgb", RadarGreenPrimary.toArgb())),
                        restaurant = obj.optString("restaurant", "Entrega"),
                        amount = obj.optDouble("amount", 0.0),
                        time = obj.optString("time", "--:--"),
                        distance = obj.optString("distance", "0,0 km")
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }
}

data class CockpitPermissionStatus(
    val hasLocation: Boolean,
    val hasPostNotifications: Boolean,
    val hasNotificationListener: Boolean,
    val hasAccessibility: Boolean,
    val hasOverlay: Boolean
) {
    val missingCount: Int
        get() = listOf(
            hasLocation,
            hasPostNotifications,
            hasNotificationListener,
            hasAccessibility,
            hasOverlay
        ).count { !it }

    val allCriticalReady: Boolean
        get() = missingCount == 0
}

fun readCockpitPermissionStatus(context: Context): CockpitPermissionStatus {
    val hasFine = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    val hasCoarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    val hasPostNotif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }

    val hasListener = try {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    } catch (_: Exception) {
        false
    }

    val hasAccessibility = JarvisAccessibilityService.instance != null ||
        JarvisAccessibilityService.isAccessibilityEnabled(context)

    val hasOverlay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        Settings.canDrawOverlays(context)
    } else {
        true
    }

    return CockpitPermissionStatus(
        hasLocation = hasFine || hasCoarse,
        hasPostNotifications = hasPostNotif,
        hasNotificationListener = hasListener,
        hasAccessibility = hasAccessibility,
        hasOverlay = hasOverlay
    )
}

@Composable
fun StartupPermissionsReadinessCard(
    onPermissionsUpdated: (CockpitPermissionStatus) -> Unit = {},
    onOpenGuidedOnboarding: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var status by remember { mutableStateOf(readCockpitPermissionStatus(context)) }
    var showAccessibilityDisclosure by remember { mutableStateOf(false) }

    val refreshStatus: () -> Unit = {
        val next = readCockpitPermissionStatus(context)
        status = next
        onPermissionsUpdated(next)
        if (next.hasLocation) {
            try {
                LocationForegroundService.start(context)
                RadarKeepAliveForegroundService.start(context)
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshStatus()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        refreshStatus()
    }

    if (status.allCriticalReady) return

    if (showAccessibilityDisclosure) {
        AlertDialog(
            onDismissRequest = { showAccessibilityDisclosure = false },
            containerColor = palette.surface,
            title = {
                Text(
                    text = "Acessibilidade (Somente Leitura)",
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "O Radar Coordinator usa a Acessibilidade apenas para ler o valor em R$, a distância em km das chamadas na tela e abrir apps em tela dividida.\n\n" +
                            "Nenhum clique ou toque automático é feito nos apps de entrega.\n\n" +
                            "No Android 13+: se a opção aparecer bloqueada ('Configuração restrita'), toque abaixo em 'Abrir Info do App', toque nos 3 pontinhos (⋮) > Permitir configurações restritas e depois volte para ativar.",
                        color = palette.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    OutlinedButton(
                        onClick = {
                            try {
                                val appInfoIntent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", context.packageName, null)
                                ).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(appInfoIntent)
                            } catch (_: Exception) {
                                Toast.makeText(context, "Abra Configurações > Aplicativos > Radar Coordinator.", Toast.LENGTH_LONG).show()
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                    ) {
                        Text(
                            text = "Abrir Info do App (⋮ Permitir Restritas)",
                            color = palette.amber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showAccessibilityDisclosure = false },
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Agora não", color = palette.textSecondary)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showAccessibilityDisclosure = false
                        try {
                            JarvisAccessibilityService.openAccessibilitySettings(context)
                        } catch (_: Exception) {
                            Toast.makeText(context, "Abra Configurações > Acessibilidade.", Toast.LENGTH_LONG).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.emerald),
                    modifier = Modifier.height(48.dp)
                ) {
                    Text("Continuar", color = Color.White, fontWeight = FontWeight.Black)
                }
            }
        )
    }

    Surface(
        color = palette.surface,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.5.dp, palette.amber.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("permissions_readiness_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(palette.amberTint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Configuração inicial do Radar",
                            tint = palette.amber,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Ative ${status.missingCount} permissão(ões) do Radar",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Necessário para ler chamadas e mesclar entregas.",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }

            if (onOpenGuidedOnboarding != null) {
                OutlinedButton(
                    onClick = onOpenGuidedOnboarding,
                    border = BorderStroke(palette.borderWidth, palette.emerald),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("open_guided_onboarding_from_card")
                ) {
                    Text(
                        text = "Abrir Guia Passo a Passo (1/5)",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.emerald,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }

            if (!status.hasLocation) {
                PermissionActionRow(
                    title = "GPS em Tempo Real",
                    subtitle = "Calcula velocidade, R$/km e trava de segurança.",
                    buttonLabel = "Permitir GPS",
                    onClick = {
                        locationLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                )
            }

            if (!status.hasPostNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                PermissionActionRow(
                    title = "Notificações e Alertas",
                    subtitle = "Exibe avisos de blitz e combos na barra superior.",
                    buttonLabel = "Permitir",
                    onClick = {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                )
            }

            if (!status.hasNotificationListener) {
                PermissionActionRow(
                    title = "Leitura de Notificações",
                    subtitle = "Captura chamadas do iFood, 99, Uber e Rappi.",
                    buttonLabel = "Ativar",
                    onClick = {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        } catch (_: Exception) {
                            Toast.makeText(context, "Abra Configurações > Acesso a notificações.", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }

            if (!status.hasAccessibility) {
                PermissionActionRow(
                    title = "Acessibilidade e Tela Dividida",
                    subtitle = "Lê o card na tela e divide 2 apps no combo.",
                    buttonLabel = "Ativar",
                    onClick = { showAccessibilityDisclosure = true }
                )
            }

            if (!status.hasOverlay && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                PermissionActionRow(
                    title = "Sobrepor Outros Apps (HUD)",
                    subtitle = "Mostra lucro/km flutuante sobre os apps de entrega.",
                    buttonLabel = "Ativar",
                    onClick = {
                        try {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        } catch (_: Exception) {
                            Toast.makeText(context, "Abra Configurações > Aparecer sobre outros apps.", Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun PermissionActionRow(
    title: String,
    subtitle: String,
    buttonLabel: String,
    onClick: () -> Unit
) {
    val palette = LocalCockpitPalette.current

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(palette.cardSurface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                color = palette.textPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = palette.textSecondary,
                fontSize = 11.sp
            )
        }
        Button(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.emerald,
                contentColor = palette.onPrimaryAction
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
        ) {
            Text(
                text = buttonLabel,
                fontFamily = PlusJakartaFontFamily,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}
