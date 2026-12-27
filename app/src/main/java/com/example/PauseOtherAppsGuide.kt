package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale

/**
 * Fase 2 - Fluxo guiado "Pausar outros apps" (pos-mesclagem aceita).
 *
 * REGRA DE OURO (guardrail do dono): o Radar NAO toca dentro dos outros apps.
 * A acessibilidade e SO LEITURA e clique automatico em app de entrega e risco de
 * banimento da conta do entregador. Quem pausa e a mao do entregador, no app dele.
 * O Radar so: monta a listinha, abre o app certo, observa (leitura passiva das
 * telas que o servico ja le) e marca o que conseguiu confirmar - sem nunca
 * fingir confirmacao.
 */

/** Familias que entram no fluxo de pausa (desenho aprovado: 99, iFood, Uber, Rappi). */
val PAUSE_FLOW_FAMILIES: List<MonitoredApps.Family> = listOf(
    MonitoredApps.Family.IFOOD,
    MonitoredApps.Family.UBER,
    MonitoredApps.Family.NOVE_NOVE,
    MonitoredApps.Family.RAPPI
)

/** Familia de um appName exibido nas ofertas ("99 Moto", "Uber Direct", "iFood", "Rappi"). */
fun familyForAppName(appName: String): MonitoredApps.Family? {
    val n = appName.lowercase(Locale.ROOT)
    return when {
        n.contains("ifood") -> MonitoredApps.Family.IFOOD
        n.contains("uber") -> MonitoredApps.Family.UBER
        n.contains("rappi") -> MonitoredApps.Family.RAPPI
        n.contains("99") -> MonitoredApps.Family.NOVE_NOVE
        n.contains("lalamove") -> MonitoredApps.Family.LALAMOVE
        n.contains("loggi") -> MonitoredApps.Family.LOGGI
        n.contains("borzo") -> MonitoredApps.Family.BORZO
        n.contains("tapps") -> MonitoredApps.Family.TAPPS
        else -> null
    }
}

/**
 * Alvos da sessao de pausa (funcao pura): familias do fluxo que estao instaladas E
 * monitoradas, MENOS as familias da propria mesclagem aceita (essas sao a rota e
 * continuam online).
 */
fun computePauseTargets(
    installed: Set<MonitoredApps.Family>,
    monitored: Set<MonitoredApps.Family>,
    comboFamilies: Set<MonitoredApps.Family>
): List<MonitoredApps.Family> =
    PAUSE_FLOW_FAMILIES.filter { it in installed && it in monitored && it !in comboFamilies }

/** Estado de um item da listinha de pausa. */
enum class PauseItemState { PENDING, VISITED_UNCONFIRMED, CONFIRMED }

/** Decisao pura do estado do item: confirmado vence; visitado sem leitura = "confere la". */
fun derivePauseItemState(confirmed: Boolean, visited: Boolean): PauseItemState = when {
    confirmed -> PauseItemState.CONFIRMED
    visited -> PauseItemState.VISITED_UNCONFIRMED
    else -> PauseItemState.PENDING
}

/**
 * Leitura (so leitura) do estado pausado/offline de um app de entrega a partir dos
 * textos visiveis da tela dele. Marcadores conservadores: frases que so aparecem
 * na tela de quem ja esta offline/pausado. Sem marcador = NAO confirmado (a UI
 * mostra "confere la"; nunca fingimos).
 */
object PausedStateReader {
    private val MARKERS = listOf(
        "você está offline",
        "voce esta offline",
        "você está off-line",
        "voce esta off-line",
        "você está desconectado",
        "voce esta desconectado",
        "você está pausado",
        "voce esta pausado",
        "entregas pausadas",
        "ficar online",
        "ficar on-line"
    )

    fun detectPaused(texts: Collection<String>): Boolean {
        if (texts.isEmpty()) return false
        val blob = texts.joinToString(separator = "\n").lowercase(Locale.ROOT)
        return MARKERS.any { blob.contains(it) }
    }
}

/** Fotografia da sessao de pausa para a UI. */
data class PauseSessionSnapshot(
    val active: Boolean,
    val targets: List<MonitoredApps.Family>,
    val states: Map<MonitoredApps.Family, PauseItemState>,
    val endSpoken: Boolean
) {
    val allConfirmed: Boolean
        get() = active && targets.isNotEmpty() &&
            targets.all { states[it] == PauseItemState.CONFIRMED }

    companion object {
        val INACTIVE = PauseSessionSnapshot(false, emptyList(), emptyMap(), false)
    }
}

/**
 * Sessao de pausa pos-mesclagem, persistida (sobrevive a troca de apps durante o
 * fluxo). Expira em 2h. So guarda estado do fluxo; nenhuma acao e executada aqui.
 */
object PauseOtherAppsSession {
    private const val PREFS = "pause_other_apps_v1"
    private const val KEY_ACTIVE = "active"
    private const val KEY_STARTED_AT = "started_at"
    private const val KEY_TARGETS = "targets"
    private const val KEY_CONFIRMED = "confirmed"
    private const val KEY_VISITED = "visited"
    private const val KEY_END_SPOKEN = "end_spoken"
    const val MAX_AGE_MS: Long = 2 * 60 * 60 * 1000L

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun familiesOf(names: Set<String>): Set<MonitoredApps.Family> =
        names.mapNotNull { name ->
            MonitoredApps.Family.values().firstOrNull { it.name == name }
        }.toSet()

    /** Familias instaladas (com intent de abertura) entre as familias conhecidas. */
    fun installedFamilies(context: Context): Set<MonitoredApps.Family> =
        MonitoredApps.Family.values().filter { family ->
            family.packages.any { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg) != null
            }
        }.toSet()

    fun launchablePackage(context: Context, family: MonitoredApps.Family): String? =
        family.packages.firstOrNull { pkg ->
            context.packageManager.getLaunchIntentForPackage(pkg) != null
        }

    /**
     * Comeca a sessao a partir das familias da mesclagem aceita.
     * Retorna os alvos; lista vazia = nada a pausar (sessao nao nasce).
     */
    fun start(context: Context, comboFamilies: Set<MonitoredApps.Family>): List<MonitoredApps.Family> {
        val monitored = MonitoredApps.Family.values()
            .filter { MonitoredApps.isEnabled(context, it) }.toSet()
        val targets = computePauseTargets(installedFamilies(context), monitored, comboFamilies)
        if (targets.isEmpty()) {
            clear(context)
            return emptyList()
        }
        prefs(context).edit()
            .putBoolean(KEY_ACTIVE, true)
            .putLong(KEY_STARTED_AT, System.currentTimeMillis())
            .putStringSet(KEY_TARGETS, targets.map { it.name }.toSet())
            .putStringSet(KEY_CONFIRMED, emptySet())
            .putStringSet(KEY_VISITED, emptySet())
            .putBoolean(KEY_END_SPOKEN, false)
            .apply()
        return targets
    }

    fun snapshot(context: Context): PauseSessionSnapshot {
        val p = prefs(context)
        if (!p.getBoolean(KEY_ACTIVE, false)) return PauseSessionSnapshot.INACTIVE
        val startedAt = p.getLong(KEY_STARTED_AT, 0L)
        if (startedAt == 0L || System.currentTimeMillis() - startedAt > MAX_AGE_MS) {
            clear(context)
            return PauseSessionSnapshot.INACTIVE
        }
        val targets = familiesOf(p.getStringSet(KEY_TARGETS, emptySet()) ?: emptySet())
        if (targets.isEmpty()) return PauseSessionSnapshot.INACTIVE
        val confirmed = familiesOf(p.getStringSet(KEY_CONFIRMED, emptySet()) ?: emptySet())
        val visited = familiesOf(p.getStringSet(KEY_VISITED, emptySet()) ?: emptySet())
        val ordered = PAUSE_FLOW_FAMILIES.filter { it in targets }
        val states = ordered.associateWith { family ->
            derivePauseItemState(confirmed = family in confirmed, visited = family in visited)
        }
        return PauseSessionSnapshot(
            active = true,
            targets = ordered,
            states = states,
            endSpoken = p.getBoolean(KEY_END_SPOKEN, false)
        )
    }

    fun markVisited(context: Context, family: MonitoredApps.Family) {
        val p = prefs(context)
        if (!p.getBoolean(KEY_ACTIVE, false)) return
        val visited = (p.getStringSet(KEY_VISITED, emptySet()) ?: emptySet()).toMutableSet()
        if (visited.add(family.name)) {
            p.edit().putStringSet(KEY_VISITED, visited).apply()
        }
    }

    fun markEndSpoken(context: Context) {
        prefs(context).edit().putBoolean(KEY_END_SPOKEN, true).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /**
     * Observacao passiva chamada pelo servico de acessibilidade com os textos que
     * ele JA extraiu da tela de um app de entrega. Se a tela mostra o app pausado/
     * offline, marca o item como confirmado. Nunca clica, nunca escreve no app.
     */
    fun onScreenTexts(context: Context, packageName: String, texts: List<String>) {
        try {
            val p = prefs(context)
            if (!p.getBoolean(KEY_ACTIVE, false)) return
            val family = MonitoredApps.familyOf(packageName) ?: return
            val targets = familiesOf(p.getStringSet(KEY_TARGETS, emptySet()) ?: emptySet())
            if (family !in targets) return
            val confirmed = (p.getStringSet(KEY_CONFIRMED, emptySet()) ?: emptySet()).toMutableSet()
            if (family.name in confirmed) return
            if (PausedStateReader.detectPaused(texts)) {
                confirmed.add(family.name)
                val visited = (p.getStringSet(KEY_VISITED, emptySet()) ?: emptySet()).toMutableSet()
                visited.add(family.name)
                p.edit()
                    .putStringSet(KEY_CONFIRMED, confirmed)
                    .putStringSet(KEY_VISITED, visited)
                    .apply()
            }
        } catch (_: Throwable) {
            // Observacao passiva: qualquer erro = silencio, nunca quebra o servico.
        }
    }

    /** Abre o app da familia (intent de abertura padrao). Quem pausa e o entregador. */
    fun openApp(context: Context, family: MonitoredApps.Family): Boolean {
        val pkg = launchablePackage(context, family) ?: return false
        val intent = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            markVisited(context, family)
            true
        } catch (_: Exception) {
            false
        }
    }
}

/**
 * Secao viva do fluxo na aba Mesclagens: re-le a sessao a cada retorno ao app
 * (e assim que a leitura confirma um app, o item marca sozinho) e fala a
 * confirmacao do fim uma unica vez quando todos os itens fecham.
 */
@Composable
fun PauseOtherAppsSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var snapshot by remember { mutableStateOf(PauseOtherAppsSession.snapshot(context)) }

    val refresh: () -> Unit = { snapshot = PauseOtherAppsSession.snapshot(context) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(snapshot.allConfirmed, snapshot.endSpoken) {
        if (snapshot.allConfirmed && !snapshot.endSpoken) {
            try {
                OfferTextToSpeechEngine.getInstance(context)
                    .speak("Todos os outros apps pausados. Boa entrega!")
            } catch (_: Exception) {}
            PauseOtherAppsSession.markEndSpoken(context)
            refresh()
        }
    }

    if (snapshot.active) {
        PauseOtherAppsCard(
            snapshot = snapshot,
            onOpenApp = { family ->
                PauseOtherAppsSession.openApp(context, family)
                refresh()
            },
            onFinish = {
                PauseOtherAppsSession.clear(context)
                refresh()
            },
            onDismiss = {
                PauseOtherAppsSession.clear(context)
                refresh()
            },
            modifier = modifier
        )
    }
}

/**
 * Cartao do fluxo "Pausar outros apps": aparece na aba Mesclagens enquanto houver
 * sessao ativa. Um botao por app abre o app; a confirmacao vem da leitura.
 */
@Composable
fun PauseOtherAppsCard(
    snapshot: PauseSessionSnapshot,
    onOpenApp: (MonitoredApps.Family) -> Unit,
    onFinish: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCockpitPalette.current
    if (!snapshot.active) return
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(palette.borderWidth, palette.amber),
        modifier = modifier
            .fillMaxWidth()
            .testTag("pause_apps_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.PauseCircle,
                    contentDescription = null,
                    tint = palette.amber,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mesclagem aceita: pause os outros apps",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "Quem pausa é você, no seu app — o Radar só abre e confere pela leitura.",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            snapshot.targets.forEach { family ->
                val state = snapshot.states[family] ?: PauseItemState.PENDING
                PauseAppRow(
                    family = family,
                    state = state,
                    onOpenApp = { onOpenApp(family) }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    border = BorderStroke(palette.borderWidth, palette.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp)
                ) {
                    Text(
                        text = "Agora não",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                Button(
                    onClick = onFinish,
                    enabled = snapshot.allConfirmed,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.emerald,
                        contentColor = palette.onPrimaryAction
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(46.dp)
                        .testTag("pause_apps_finish")
                ) {
                    Text(
                        text = "Tudo pausado",
                        fontFamily = PlusJakartaFontFamily,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
            if (!snapshot.allConfirmed) {
                Text(
                    text = "O botão libera quando a leitura confirmar cada app pausado — ou toque em Agora não e siga a rota.",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }
}

@Composable
private fun PauseAppRow(
    family: MonitoredApps.Family,
    state: PauseItemState,
    onOpenApp: () -> Unit
) {
    val palette = LocalCockpitPalette.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pause_apps_item_${family.name}"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = if (state == PauseItemState.CONFIRMED) palette.emeraldTint else palette.cardSurface,
            shape = CircleShape,
            modifier = Modifier.size(38.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = when (state) {
                        PauseItemState.CONFIRMED -> Icons.Default.CheckCircle
                        PauseItemState.VISITED_UNCONFIRMED -> Icons.Default.Visibility
                        PauseItemState.PENDING -> Icons.Default.PlayArrow
                    },
                    contentDescription = family.label,
                    tint = when (state) {
                        PauseItemState.CONFIRMED -> palette.emerald
                        PauseItemState.VISITED_UNCONFIRMED -> palette.amber
                        PauseItemState.PENDING -> palette.textSecondary
                    },
                    modifier = Modifier.size(21.dp)
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = family.label,
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = when (state) {
                    PauseItemState.CONFIRMED -> "Pausado — confirmado pela leitura"
                    PauseItemState.VISITED_UNCONFIRMED -> "Confere lá: não consegui confirmar"
                    PauseItemState.PENDING -> "Ainda online"
                },
                fontFamily = PlusJakartaFontFamily,
                color = when (state) {
                    PauseItemState.CONFIRMED -> palette.emerald
                    PauseItemState.VISITED_UNCONFIRMED -> palette.amber
                    PauseItemState.PENDING -> palette.textSecondary
                },
                fontSize = 11.5.sp,
                fontWeight = if (state == PauseItemState.PENDING) FontWeight.Normal else FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        if (state != PauseItemState.CONFIRMED) {
            Button(
                onClick = onOpenApp,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.emerald,
                    contentColor = palette.onPrimaryAction
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .height(40.dp)
                    .testTag("pause_apps_open_${family.name}")
            ) {
                Text(
                    text = if (state == PauseItemState.VISITED_UNCONFIRMED) "Abrir de novo" else "Abrir e pausar",
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}
