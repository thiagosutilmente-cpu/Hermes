package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

/** Alvo do guia de Configuracoes Restritas: qual acesso especial esta sendo destravado. */
enum class RestrictedGuideTarget { ACCESSIBILITY, NOTIFICATION_LISTENER }

/** Identidade de cada item do checklist de permissoes. */
enum class ChecklistPermissionId {
    LOCATION, POST_NOTIFICATIONS, MICROPHONE, NEARBY_DEVICES,
    ACCESSIBILITY, NOTIFICATION_LISTENER, OVERLAY
}

/** Estado vivo de um item do checklist. */
enum class ChecklistItemState { GRANTED, PENDING, BLOCKED }

/**
 * Decisao pura (testavel) do estado de cada item.
 *
 * BLOCKED so existe para Acessibilidade e Acesso as notificacoes quando a fase de
 * configuracoes restritas e NEED_ALLOW_RESTRICTED: e o momento em que o Android
 * mostra o servico cinza e o assinante trava sem explicacao.
 * Dispositivos por perto sem nenhuma permissao aplicavel declarada = GRANTED
 * (nada a pedir; botao morto e proibido).
 */
fun buildChecklistStates(
    hasLocation: Boolean,
    hasPostNotifications: Boolean,
    hasMicrophone: Boolean,
    nearbyApplicable: Boolean,
    hasNearbyDevices: Boolean,
    hasAccessibility: Boolean,
    hasNotificationListener: Boolean,
    hasOverlay: Boolean,
    restrictedPhase: RestrictedGuidePhase
): Map<ChecklistPermissionId, ChecklistItemState> {
    val blocked = restrictedPhase == RestrictedGuidePhase.NEED_ALLOW_RESTRICTED
    fun state(granted: Boolean, special: Boolean): ChecklistItemState = when {
        granted -> ChecklistItemState.GRANTED
        special && blocked -> ChecklistItemState.BLOCKED
        else -> ChecklistItemState.PENDING
    }
    return linkedMapOf(
        ChecklistPermissionId.LOCATION to state(hasLocation, special = false),
        ChecklistPermissionId.POST_NOTIFICATIONS to state(hasPostNotifications, special = false),
        ChecklistPermissionId.MICROPHONE to state(hasMicrophone, special = false),
        ChecklistPermissionId.NEARBY_DEVICES to
            if (!nearbyApplicable) ChecklistItemState.GRANTED else state(hasNearbyDevices, special = false),
        ChecklistPermissionId.ACCESSIBILITY to state(hasAccessibility, special = true),
        ChecklistPermissionId.NOTIFICATION_LISTENER to state(hasNotificationListener, special = true),
        ChecklistPermissionId.OVERLAY to state(hasOverlay, special = false)
    )
}

/** Fotografia completa do checklist: os 7 itens + progresso + essenciais. */
data class PermissionsChecklistStatus(
    val states: Map<ChecklistPermissionId, ChecklistItemState>,
    val restrictedPhase: RestrictedGuidePhase
) {
    val grantedCount: Int get() = states.values.count { it == ChecklistItemState.GRANTED }
    val totalCount: Int get() = states.size
    val hasBlockedItem: Boolean get() = states.values.any { it == ChecklistItemState.BLOCKED }

    /** Essenciais para o Radar funcionar: leitura de telas, notificacoes e bolha. */
    val essentialsReady: Boolean
        get() = states[ChecklistPermissionId.ACCESSIBILITY] == ChecklistItemState.GRANTED &&
            states[ChecklistPermissionId.NOTIFICATION_LISTENER] == ChecklistItemState.GRANTED &&
            states[ChecklistPermissionId.OVERLAY] == ChecklistItemState.GRANTED
}

/** Permissoes de "dispositivos por perto" que o app realmente declara (vazia = nao aplicavel). */
fun nearbyDeclaredPermissions(context: Context): List<String> {
    val candidates = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.NEARBY_WIFI_DEVICES)
    }
    if (candidates.isEmpty()) return emptyList()
    val requested = try {
        context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toList() ?: emptyList()
    } catch (_: Exception) {
        emptyList()
    }
    return candidates.filter { it in requested }
}

fun readPermissionsChecklistStatus(context: Context): PermissionsChecklistStatus {
    val cockpit = readCockpitPermissionStatus(context)
    val hasMicrophone = ContextCompat.checkSelfPermission(
        context, Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
    val nearby = nearbyDeclaredPermissions(context)
    val hasNearby = nearby.isNotEmpty() && nearby.any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }
    val phase = RestrictedSettingsGuide.currentPhase(context)
    return PermissionsChecklistStatus(
        states = buildChecklistStates(
            hasLocation = cockpit.hasLocation,
            hasPostNotifications = cockpit.hasPostNotifications,
            hasMicrophone = hasMicrophone,
            nearbyApplicable = nearby.isNotEmpty(),
            hasNearbyDevices = hasNearby,
            hasAccessibility = cockpit.hasAccessibility,
            hasNotificationListener = cockpit.hasNotificationListener,
            hasOverlay = cockpit.hasOverlay,
            restrictedPhase = phase
        ),
        restrictedPhase = phase
    )
}

private data class ChecklistRowSpec(
    val id: ChecklistPermissionId,
    val title: String,
    val subtitle: String,
    /** Frase unica do que o Radar NUNCA faz com esta liberacao (jornada, B5). */
    val neverDoes: String,
    val icon: ImageVector
)

/**
 * JORNADA DE PERMISSOES (excecao do dono 30/12, design B5): a lista abaixo esta
 * na ORDEM DE USO da jornada — uma liberacao por vez, a primeira pendente da
 * lista. As 5 primeiras sao as liberacoes sensiveis/essenciais do Radar (as
 * mesmas 5 do CockpitPermissionStatus); microfone e dispositivos por perto sao
 * complementos e so aparecem depois das 5. So apresentacao/fluxo: nenhuma
 * permissao nova, nenhum comportamento novo — a leitura de telas segue
 * SOMENTE LEITURA e o Radar nunca aceita entrega sozinho.
 */
private val checklistRowSpecs = listOf(
    ChecklistRowSpec(
        ChecklistPermissionId.ACCESSIBILITY, "Leitura de telas",
        "Radar Copiloto (Somente Leitura): lê valor e distância das ofertas.",
        "Ele nunca toca em botão: não aceita nem recusa entrega por você.",
        Icons.Default.AccessibilityNew
    ),
    ChecklistRowSpec(
        ChecklistPermissionId.NOTIFICATION_LISTENER, "Acesso às notificações",
        "Enxerga as chamadas dos apps de entrega na hora.",
        "Ele nunca responde nem apaga as notificações dos seus apps.",
        Icons.Default.NotificationsActive
    ),
    ChecklistRowSpec(
        ChecklistPermissionId.OVERLAY, "Bolha sobre outros apps",
        "Aviso de mesclagem sem trocar de janela.",
        "Ele nunca cobre o botão de aceitar dos apps de entrega.",
        Icons.Default.Layers
    ),
    ChecklistRowSpec(
        ChecklistPermissionId.POST_NOTIFICATIONS, "Notificações",
        "Alertas do turno em segundo plano.",
        "Ele nunca manda propaganda nem aviso fora do seu turno.",
        Icons.Default.Notifications
    ),
    ChecklistRowSpec(
        ChecklistPermissionId.LOCATION, "Localização",
        "Ganho por km e desvio de cada mesclagem.",
        "Ele nunca compartilha a sua localização com ninguém.",
        Icons.Default.GpsFixed
    ),
    ChecklistRowSpec(
        ChecklistPermissionId.MICROPHONE, "Microfone",
        "Comandos de voz com as mãos na moto.",
        "Ele nunca grava nem envia as suas conversas.",
        Icons.Default.Mic
    ),
    ChecklistRowSpec(
        ChecklistPermissionId.NEARBY_DEVICES, "Dispositivos por perto",
        "Fone e acessórios Bluetooth do turno.",
        "Ele nunca acessa arquivos nem contatos do seu celular.",
        Icons.Default.Bluetooth
    )
)

/** As 5 liberacoes sensiveis/essenciais que contam no progresso "n de 5". */
private val sensitivePermissionIds = listOf(
    ChecklistPermissionId.ACCESSIBILITY,
    ChecklistPermissionId.NOTIFICATION_LISTENER,
    ChecklistPermissionId.OVERLAY,
    ChecklistPermissionId.POST_NOTIFICATIONS,
    ChecklistPermissionId.LOCATION
)

/**
 * Jornada de permissoes (B5): UMA liberacao por vez — a primeira pendente na
 * ordem de uso — com motivo em 1 frase e a frase do que o Radar nunca faz com
 * ela. Progresso "n de 5" sobre as 5 liberacoes sensiveis. Item concedido some
 * da fila sozinho (quem chama re-verifica o status a cada retorno, ON_RESUME);
 * ao concluir tudo, entra o resumo curto. O cartao do bloqueio (configuracoes
 * restritas) continua aparecendo na hora em que o bloqueio e detectado.
 */
@Composable
fun PermissionsChecklistContent(
    status: PermissionsChecklistStatus,
    onAction: (ChecklistPermissionId) -> Unit,
    onOpenAppDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalCockpitPalette.current
    val sensitiveGranted = sensitivePermissionIds.count {
        status.states[it] == ChecklistItemState.GRANTED
    }
    val currentSpec = checklistRowSpecs.firstOrNull { spec ->
        (status.states[spec.id] ?: ChecklistItemState.PENDING) != ChecklistItemState.GRANTED
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .testTag("permissions_checklist"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Permissões do Radar",
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "$sensitiveGranted de ${sensitivePermissionIds.size} liberações essenciais",
                fontFamily = JetBrainsMonoFontFamily,
                color = palette.emerald,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("checklist_progress_label")
            )
        }
        LinearProgressIndicator(
            progress = {
                sensitiveGranted.toFloat() / sensitivePermissionIds.size.toFloat()
            },
            color = palette.emerald,
            trackColor = palette.cardSurface,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
        )

        if (currentSpec == null) {
            // Jornada concluida: resumo curto, sem fila.
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = palette.surface),
                border = BorderStroke(palette.borderWidth, palette.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("checklist_done_summary")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Tudo liberado ✓",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Text(
                        text = "O Radar já enxerga as ofertas e mostra a bolha de mesclagem. " +
                            "A leitura é só leitura: quem aceita a entrega é sempre você.",
                        fontFamily = PlusJakartaFontFamily,
                        color = palette.textSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp
                    )
                }
            }
        } else {
            val currentState = status.states[currentSpec.id] ?: ChecklistItemState.PENDING
            ChecklistRow(
                spec = currentSpec,
                state = currentState,
                onAction = { onAction(currentSpec.id) }
            )
            if (currentState == ChecklistItemState.BLOCKED) {
                RestrictedBlockedCard(onOpenAppDetails = onOpenAppDetails)
            }
            val remaining = checklistRowSpecs.count { spec ->
                (status.states[spec.id] ?: ChecklistItemState.PENDING) != ChecklistItemState.GRANTED
            }
            if (remaining > 1) {
                Text(
                    text = "Uma de cada vez: depois desta, faltam ${remaining - 1}.",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.testTag("checklist_remaining_label")
                )
            }
        }
    }
}

@Composable
private fun ChecklistRow(
    spec: ChecklistRowSpec,
    state: ChecklistItemState,
    onAction: () -> Unit
) {
    val palette = LocalCockpitPalette.current
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(
            palette.borderWidth,
            if (state == ChecklistItemState.BLOCKED) palette.amber else palette.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("checklist_item_${spec.id.name}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = if (state == ChecklistItemState.GRANTED) palette.emeraldTint else palette.cardSurface,
                shape = CircleShape,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (state == ChecklistItemState.GRANTED) Icons.Default.CheckCircle else spec.icon,
                        contentDescription = spec.title,
                        tint = palette.emerald,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = spec.title,
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = spec.subtitle,
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp
                )
                Text(
                    text = spec.neverDoes,
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            when (state) {
                ChecklistItemState.GRANTED -> Text(
                    text = "Ativa",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.emerald,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                ChecklistItemState.PENDING -> Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.emerald,
                        contentColor = palette.onPrimaryAction
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("checklist_action_${spec.id.name}")
                ) {
                    Text(
                        text = "Ativar",
                        fontFamily = PlusJakartaFontFamily,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                ChecklistItemState.BLOCKED -> Surface(
                    color = palette.cardSurface,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(palette.borderWidth, palette.amber)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = palette.amber,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Bloqueado\npelo Android",
                            fontFamily = PlusJakartaFontFamily,
                            color = palette.amber,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Cartao ilustrado do destrave: aparece na hora em que o bloqueio das configuracoes
 * restritas e detectado, com o passo dos 3 pontinhos explicado antes de sair do app.
 */
@Composable
private fun RestrictedBlockedCard(onOpenAppDetails: () -> Unit) {
    val palette = LocalCockpitPalette.current
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = palette.cardSurface),
        border = BorderStroke(palette.borderWidth, palette.amber),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("checklist_blocked_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "O Android bloqueou este acesso",
                fontFamily = PlusJakartaFontFamily,
                color = palette.textPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "Como o Radar foi instalado por fora da Play Store, o Android pede " +
                    "uma liberação sua antes de deixar ativar. É rápido e é feito uma vez só:\n\n" +
                    "1. Toque no botão abaixo para abrir as informações do app.\n" +
                    "2. Toque nos 3 pontinhos (⋮) no canto superior direito.\n" +
                    "3. Toque em \"Permitir configurações restritas\" e confirme com sua digital ou PIN.\n" +
                    "4. Volte aqui: o Radar detecta sozinho e o botão Ativar libera.",
                fontFamily = PlusJakartaFontFamily,
                color = palette.textSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )
            OutlinedButton(
                onClick = onOpenAppDetails,
                border = BorderStroke(palette.borderWidth, palette.amber),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .testTag("checklist_blocked_open_details")
            ) {
                Text(
                    text = "Abrir informações do app",
                    fontFamily = PlusJakartaFontFamily,
                    color = palette.amber,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}
