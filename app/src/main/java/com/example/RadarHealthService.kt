package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.merge.ListObservation
import com.example.merge.ListObservationPool
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Saúde do Radar — casca Android: persiste os contadores do dia
 * ([RadarDailyStatsCore]) em SharedPreferences (sobrevive a reinício, zera na
 * virada do dia) e monta o resumo em linguagem simples ([RadarHealthBuilder]).
 * Os registros são chamados dos MESMOS pontos que alimentam o diário técnico.
 */
object RadarDailyStats {
    private const val PREFS = "radar_daily_stats_v1"
    private const val K_DAY = "day"
    private const val K_BLOB = "blob"

    val core = RadarDailyStatsCore()

    @Volatile private var started = false
    private lateinit var prefs: SharedPreferences
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "radar-daily-stats").apply { isDaemon = true }
    }

    fun start(context: Context) {
        if (started) return
        started = true
        prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        try {
            if (prefs.getString(K_DAY, null) == todayKey()) {
                prefs.getString(K_BLOB, null)?.let { core.loadFrom(it) }
            } else {
                prefs.edit().putString(K_DAY, todayKey()).remove(K_BLOB).apply()
            }
        } catch (_: Throwable) {}
    }

    private fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** Virada do dia: os contadores de ontem não vazam para o resumo de hoje. */
    private fun rollDayIfNeeded() {
        if (!started) return
        if (prefs.getString(K_DAY, null) != todayKey()) {
            core.clear()
            prefs.edit().putString(K_DAY, todayKey()).remove(K_BLOB).apply()
        }
    }

    /** Ofertas de LISTA que apareceram na tela (prontas pra mesclar + observadas). */
    fun recordListOffers(
        packageName: String,
        mergeable: List<ScreenPoolOffer>,
        observed: List<ListObservation>
    ) {
        var changed = false
        val now = System.currentTimeMillis()
        for (m in mergeable) {
            val key = "M|${packageName}|${m.restaurantName}|${m.value}|${m.distanceKm}"
            if (core.recordOffer(key, packageName, mergeable = true, tsMs = now)) changed = true
        }
        for (o in observed) {
            if (core.recordOffer("V|${o.key}", packageName, mergeable = false, tsMs = o.timestamp)) {
                changed = true
            }
        }
        if (changed) persistAsync()
    }

    /** Tela de lista identificada (com ou sem cartões): o estado vazio conta como leitura. */
    fun recordListScreenSeen(packageName: String) {
        core.recordListScreenSeen(packageName)
        persistAsync()
    }

    /** Oferta individual detectada na tela (a impressão digital já deduplica a rajada). */
    fun recordIndividualOffer(packageName: String, fingerprint: String) {
        if (core.recordOffer("I|$fingerprint", packageName, mergeable = false, tsMs = System.currentTimeMillis())) {
            persistAsync()
        }
    }

    fun recordDiscard(packageName: String, reasonCode: String) {
        core.recordDiscard(packageName, reasonCode)
        persistAsync()
    }

    fun recordScreenNotIdentified(packageName: String) {
        core.recordScreenNotIdentified(packageName)
        persistAsync()
    }

    fun todayCounters(): Map<String, AppDayCounters> {
        rollDayIfNeeded()
        return core.snapshot()
    }

    private fun persistAsync() {
        if (!started) return
        executor.execute {
            try {
                prefs.edit()
                    .putString(K_DAY, todayKey())
                    .putString(K_BLOB, core.serialize())
                    .apply()
            } catch (_: Throwable) {}
        }
    }
}

/** Monta o resumo da Saúde a partir dos dados locais (diário/pool/permissões). */
fun buildRadarHealthSummary(context: Context): RadarHealthSummary {
    val counters = RadarDailyStats.todayCounters()
    val startOfDay = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val observedByPkg = ListObservationPool.snapshot()
        .filter { it.timestamp >= startOfDay }
        .groupingBy { it.packageName }
        .eachCount()
    val packages = (counters.keys + observedByPkg.keys)
        .sortedByDescending { counters[it]?.offersSeen ?: 0 }
    val inputs = packages.map { pkg ->
        AppHealthInput(
            label = MonitoredApps.familyOf(pkg)?.label ?: pkg.substringAfterLast('.'),
            counters = counters[pkg] ?: AppDayCounters(),
            listObservedToday = observedByPkg[pkg] ?: 0,
            emptyListText = when (NonOfferScreenFilter.appFor(pkg)) {
                NonOfferScreenFilter.App.IFOOD -> "Rotas Disponíveis aberta, nenhuma rota no momento"
                NonOfferScreenFilter.App.NOVE_NOVE -> "Solicitações aberta, nenhuma oferta no momento"
                else -> "lista aberta, nenhuma oferta no momento"
            }
        )
    }
    val status = try { readPermissionsChecklistStatus(context) } catch (_: Throwable) { null }
    val essentialLabels = listOf(
        ChecklistPermissionId.ACCESSIBILITY to "leitura de telas",
        ChecklistPermissionId.NOTIFICATION_LISTENER to "acesso às notificações",
        ChecklistPermissionId.OVERLAY to "bolha sobre outros apps"
    )
    val missing = essentialLabels
        .filter { (id, _) -> status?.states?.get(id) != ChecklistItemState.GRANTED }
        .map { it.second }
    return RadarHealthBuilder.build(
        apps = inputs,
        permissions = PermissionsLineInput(
            essentialsReady = status?.essentialsReady ?: false,
            missingLabels = missing
        )
    )
}

/**
 * Cartão "Saúde do Radar" no Perfil: o entregador VÊ o Radar trabalhando e
 * entende os silêncios (confiança, menos suporte). Sem jargão, sem códigos —
 * e com a ressalva honesta da virtualização (R4) sempre visível.
 */
@Composable
fun RadarHealthCard(onOpenGuide: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    var summary by remember { mutableStateOf<RadarHealthSummary?>(null) }
    LaunchedEffect(Unit) {
        summary = try { buildRadarHealthSummary(context) } catch (_: Throwable) { null }
    }
    val s = summary ?: return
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = palette.cardSurface),
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier.fillMaxWidth().testTag("radar_health_card")
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Saúde do Radar",
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            if (!s.hasAnyData) {
                Text(
                    text = RadarHealthWording.EMPTY_DAY,
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
            } else {
                s.lines.forEach { line ->
                    Text(
                        text = line,
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = s.permissionsLine,
                fontFamily = PlusJakartaFontFamily,
                color = if (s.permissionsOk) palette.emerald else palette.amber,
                fontWeight = FontWeight.Bold,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
            if (!s.permissionsOk) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = onOpenGuide,
                    modifier = Modifier.fillMaxWidth().testTag("radar_health_open_guide")
                ) {
                    Text(
                        text = "Abrir o guia de permissões",
                        fontFamily = PlusJakartaFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.textPrimary
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = s.footnote,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
            TextButton(
                onClick = { summary = try { buildRadarHealthSummary(context) } catch (_: Throwable) { summary } }
            ) {
                Text(
                    text = "Atualizar",
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 12.sp,
                    color = palette.textMuted
                )
            }
        }
    }
}
