package com.example

import java.util.Locale

/**
 * Mesclagem em poucos toques (ordem do dono, 27/12/2026: "100% prático as
 * mesclagens pro assinante, com poucos toques").
 *
 * Antes desta frente, uma mesclagem comum (não-diamante) NÃO gerava alerta
 * nenhum: sem voz, sem notificação, sem bolha — o combo só existia dentro do
 * app, e o entregador precisava abrir o Radar, caçar a aba Mesclagens, rolar
 * até o cartão e só então decidir (2–3 toques + caça). O aceite pelo HUD da
 * bolha (só diamante) tinha semântica de oferta única: não iniciava a sessão
 * de pausa, não registrava a 1ª mesclagem e não abria a rota mesclada.
 *
 * Este módulo é a lógica PURA (sem Android) do fluxo novo:
 * - contrato do deep link do alerta (notificação/bolha -> cartão da mesclagem);
 * - os 3 botões do cartão de decisão e o orçamento de toques do fluxo;
 * - o texto curto de voz e de notificação ("Mesclagem: iFood mais 99, ...");
 * - a política de alerta (toda mesclagem nova no topo avisa UMA vez; ignorada
 *   nunca repete; modo só-mesclagem respeitado).
 *
 * Segurança intocada: nada aqui toca em outros apps; a decisão continua sendo
 * do entregador, parado — quem suprime o alerta em movimento é a camada de
 * notificação/voz (trava de velocidade), como já era com as ofertas.
 */
object MergeAlertContract {
    const val ACTION_OPEN_MERGE_CARD = "com.example.radar.OPEN_MERGE_CARD"
    const val ACTION_DISMISS_MERGE = "com.example.radar.DISMISS_MERGE"
    const val EXTRA_COMBO_ID = "com.example.radar.EXTRA_COMBO_ID"
}

enum class MergeDeepLinkAction { OPEN_CARD, DISMISS }

/** Deep link do alerta de mesclagem: aponta para UM combo específico. */
data class MergeDeepLink(
    val comboId: String,
    val action: MergeDeepLinkAction
)

object MergeDeepLinkParser {

    /**
     * Interpreta (action, extras) de um Intent. Retorna null para qualquer
     * combinação desconhecida ou sem combo — deep link inválido é ignorado,
     * nunca abre tela errada.
     */
    fun parse(action: String?, extras: Map<String, String?>): MergeDeepLink? {
        val comboId = extras[MergeAlertContract.EXTRA_COMBO_ID]?.trim().orEmpty()
        if (comboId.isEmpty()) return null
        val linkAction = when (action) {
            MergeAlertContract.ACTION_OPEN_MERGE_CARD -> MergeDeepLinkAction.OPEN_CARD
            MergeAlertContract.ACTION_DISMISS_MERGE -> MergeDeepLinkAction.DISMISS
            else -> return null
        }
        return MergeDeepLink(comboId = comboId, action = linkAction)
    }

    fun actionFor(link: MergeDeepLink): String = when (link.action) {
        MergeDeepLinkAction.OPEN_CARD -> MergeAlertContract.ACTION_OPEN_MERGE_CARD
        MergeDeepLinkAction.DISMISS -> MergeAlertContract.ACTION_DISMISS_MERGE
    }

    fun extrasFor(link: MergeDeepLink): Map<String, String> =
        mapOf(MergeAlertContract.EXTRA_COMBO_ID to link.comboId)
}

/** Os 3 botões do cartão de decisão da mesclagem — um toque por ação. */
enum class MergeCardAction {
    /** Abre o app da entrega a aceitar (o aceite em si é do entregador, no app dele). */
    OPEN_APP,

    /** Inicia o fluxo guiado "Pausar outros apps" já existente. */
    START_PAUSE_GUIDE,

    /** Some com o alerta e o combo nunca volta a alertar. */
    IGNORE
}

/**
 * Orçamento de toques do fluxo novo, do alerta até a decisão.
 * Alvo do dono: alerta -> decisão em no máximo 2 toques.
 */
object MergeQuickFlowSpec {

    enum class AlertChannel { NOTIFICATION, BUBBLE }

    val cardActions: List<MergeCardAction> = listOf(
        MergeCardAction.OPEN_APP,
        MergeCardAction.START_PAUSE_GUIDE,
        MergeCardAction.IGNORE
    )

    const val MAX_TAPS_TO_DECISION: Int = 2

    /**
     * Toques do alerta até o cartão de decisão aberto:
     * - Notificação: 1 (tocar no corpo ou em "Ver mesclagem" cai direto no cartão).
     * - Bolha: 2 (expandir o HUD + "VER MESCLAGEM"). Quando o HUD já chega
     *   expandido (alerta diamante fora do app), cai para 1 na prática.
     */
    fun tapsToDecisionCard(channel: AlertChannel): Int = when (channel) {
        AlertChannel.NOTIFICATION -> 1
        AlertChannel.BUBBLE -> 2
    }

    /** Cada ação do cartão é exatamente 1 toque, sem confirmação redundante. */
    fun tapsForCardAction(action: MergeCardAction): Int = 1
}

/** Textos curtos do alerta: voz na chegada + título/corpo da notificação. */
object MergeAlertText {

    private fun spokenValue(totalRevenueBrl: Double): String {
        val reais = totalRevenueBrl.toInt()
        val centavos = ((totalRevenueBrl - reais) * 100).toInt().coerceIn(0, 99)
        return if (centavos > 0) "$reais reais e $centavos" else "$reais reais"
    }

    private fun spokenDeviation(extraDeviationMeters: Int): String = when {
        extraDeviationMeters <= 120 -> "sem desvio relevante"
        extraDeviationMeters >= 1000 -> String.format(
            Locale("pt", "BR"), "desvio de %.1f quilômetros", extraDeviationMeters / 1000.0
        )
        else -> "desvio de $extraDeviationMeters metros"
    }

    private fun shortDeviation(extraDeviationMeters: Int): String = when {
        extraDeviationMeters <= 120 -> "sem desvio"
        extraDeviationMeters >= 1000 -> String.format(
            Locale("pt", "BR"), "desvio de %.1f km", extraDeviationMeters / 1000.0
        )
        else -> "desvio de $extraDeviationMeters m"
    }

    /**
     * Voz da chegada, no formato pedido: "Mesclagem: iFood mais 99, 45 reais,
     * desvio de 700 metros." Risco de atraso entra só quando é relevante.
     */
    fun voiceAnnouncement(
        primaryApp: String,
        secondaryApp: String,
        totalRevenueBrl: Double,
        extraDeviationMeters: Int,
        delayRiskMinutes: Int
    ): String {
        val base = "Mesclagem: $primaryApp mais $secondaryApp, " +
            "${spokenValue(totalRevenueBrl)}, ${spokenDeviation(extraDeviationMeters)}."
        return if (delayRiskMinutes >= 3) {
            "$base Atenção: risco de $delayRiskMinutes minutos de atraso na segunda entrega."
        } else {
            "$base Prazo folgado."
        }
    }

    fun notificationTitle(
        primaryApp: String,
        secondaryApp: String,
        totalRevenueBrl: Double
    ): String = String.format(
        Locale("pt", "BR"),
        "Mesclagem: %s + %s • R$ %.2f",
        primaryApp, secondaryApp, totalRevenueBrl
    )

    fun notificationBody(
        totalRevenueBrl: Double,
        combinedDistanceKm: Double,
        extraDeviationMeters: Int
    ): String {
        val perKm = if (combinedDistanceKm > 0.0) totalRevenueBrl / combinedDistanceKm else 0.0
        return String.format(
            Locale("pt", "BR"),
            "%s • R$ %.2f/km • toque para decidir",
            shortDeviation(extraDeviationMeters), perKm
        )
    }
}

/**
 * Política do alerta proativo de mesclagem:
 * - avisa UMA vez por combo (id já alertado não repete);
 * - combo ignorado (dispensado) nunca alerta;
 * - modo só-mesclagem ligado: só alerta quem passa nos critérios do modo.
 */
object MergeAlertPolicy {

    fun shouldAlert(
        comboId: String,
        alertedComboIds: Set<String>,
        dismissedComboIds: Set<String>,
        mergeOnlyEnabled: Boolean,
        matchesMergeOnly: Boolean
    ): Boolean {
        if (comboId.isBlank()) return false
        if (comboId in dismissedComboIds) return false
        if (comboId in alertedComboIds) return false
        if (mergeOnlyEnabled && !matchesMergeOnly) return false
        return true
    }
}
