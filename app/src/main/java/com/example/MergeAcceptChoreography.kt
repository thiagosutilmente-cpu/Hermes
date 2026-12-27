package com.example

/**
 * Coreografia de aceite da mesclagem (auditoria + correção de 27/12/2026,
 * pergunta do dono: "como vai funcionar essa comunicação de aceitar entre os
 * aplicativos? tá tudo certinho, programado certinho?").
 *
 * O que a auditoria encontrou no código até a 3.2.10: NÃO existia coreografia.
 * O toque em "Ver no app"/"ACEITAR MESCLAGEM" disparava TUDO na hora —
 * registro do combo no turno, sessão de pausa, sincronização com a nuvem e o
 * gatilho de cobrança da 1ª mesclagem no servidor — sem nenhuma confirmação de
 * que o entregador realmente aceitou a entrega no app de origem. Se ele
 * desistisse, errasse ou a oferta sumisse, o servidor já tinha registrado uma
 * "primeira mesclagem aceita" que nunca aconteceu.
 *
 * O desenho correto, agora implementado neste módulo (lógica pura) +
 * [MergeAcceptSession] (cola Android) + ganchos no RouteLiveBridge:
 * 1. Motor detecta o combo e alerta (já existia: voz + notificação + bolha).
 * 2. Toque em "Ver no app" = só INTENÇÃO: registra a espera e abre o app da
 *    entrega a aceitar. Nada mais dispara.
 * 3. O ENTREGADOR aceita com o dedo dele, parado, dentro do app de origem.
 *    O Radar nunca toca em botão de outro app (acessibilidade só leitura).
 * 4. O Radar CONFIRMA por leitura passiva: a tela de rota do app alvo é lida
 *    e publicada (RouteLiveWriter). Sem confirmação, nada avança.
 * 5. Confirmada a 2ª rota ativa: aí sim — registro no turno, sessão de pausa
 *    guiada dos DEMAIS apps, nuvem, rota mesclada (quando o fluxo pede) e o
 *    registro da 1ª mesclagem no servidor (gatilho da Jornada 4).
 * 6. Falhas (tempo esgotado, oferta encerrada no app alvo, espera substituída
 *    ou cancelada): NADA foi registrado; o combo volta a ser só um combo na
 *    lista, sem realerta de voz (política de alertar 1x segue valendo).
 */

/** Motivo de encerramento sem confirmação de uma espera de aceite. */
enum class MergeAcceptFailReason {
    /** A janela de confirmação passou e a leitura nunca confirmou. */
    TIMEOUT,

    /** O app alvo mostrou tela de fim/online DEPOIS da tela da oferta: a oferta se encerrou sem aceite. */
    TARGET_ROUTE_ENDED,

    /** Outra mesclagem tomou o lugar da espera (só existe uma espera por vez). */
    SUPERSEDED,

    /** O próprio entregador dispensou a mesclagem durante a espera. */
    CANCELLED
}

/**
 * Espera de aceite em andamento.
 *
 * @param baselineTargetStopIds assinaturas das paradas da rota que o app ALVO
 *   já mostrava quando a espera começou (vazio = nenhuma rota dele tinha sido
 *   lida). É o que separa "a rota que já existia" de "a rota que nasceu do
 *   aceite": com baseline, só confirma se aparecer parada NOVA.
 * @param sawTargetOfferCard a tela da oferta do app alvo foi lida durante a
 *   espera — sem isso, uma tela de "online/procurando" do app alvo é só a tela
 *   inicial dele, não prova de oferta perdida.
 */
data class PendingMergeAccept(
    val comboId: String,
    val targetPackage: String,
    val targetFamily: MonitoredApps.Family?,
    val anchorFamily: MonitoredApps.Family?,
    val baselineTargetStopIds: Set<String> = emptySet(),
    val startedAtMs: Long,
    val openRouteOnConfirm: Boolean = false,
    val sawTargetOfferCard: Boolean = false
)

/** Decisão ao iniciar uma nova espera de aceite. */
enum class MergeBeginDecision {
    /** Sem espera viva e sem mesclagem confirmada ativa: pode começar. */
    ALLOW,

    /** Já havia uma espera viva: ela é substituída por esta (a antiga morre sem registrar nada). */
    SUPERSEDE,

    /** Já existe mesclagem confirmada (2 rotas ativas): terceira rota não entra. */
    BLOCKED_TWO_ROUTES
}

object MergeAcceptRules {

    /**
     * Janela de confirmação do aceite. As ofertas vivem de ~15s a ~84s nos
     * apps (pesquisa de comportamento de 27/12), mas quem decide é o relógio
     * do entregador: trocar de app, ler e aceitar leva minutos, não segundos.
     * 5 min é o teto da espera — passado isso, a leitura não confirmou e nada
     * foi registrado.
     */
    const val ACCEPT_WINDOW_MS: Long = 5 * 60 * 1000L

    /** Mesclagem confirmada vale como "2 rotas ativas" por até 2h (mesmo teto da sessão de pausa). */
    const val CONFIRMED_MERGE_MAX_AGE_MS: Long = 2 * 60 * 60 * 1000L

    fun isExpired(pending: PendingMergeAccept, nowMs: Long): Boolean =
        nowMs - pending.startedAtMs > ACCEPT_WINDOW_MS

    fun beginDecision(
        hasActiveConfirmedMerge: Boolean,
        current: PendingMergeAccept?,
        nowMs: Long
    ): MergeBeginDecision = when {
        hasActiveConfirmedMerge -> MergeBeginDecision.BLOCKED_TWO_ROUTES
        current != null && !isExpired(current, nowMs) -> MergeBeginDecision.SUPERSEDE
        else -> MergeBeginDecision.ALLOW
    }

    /**
     * A leitura passiva confirma o aceite?
     *
     * Só confirma rota publicada pelo app ALVO (a entrega a aceitar), e só com
     * paradas de verdade. Com baseline (o app alvo já tinha rota lida — inclui
     * o caso mesmo app, iFood×iFood, em que a âncora e o alvo são o mesmo app),
     * exige parada NOVA: é o pedido aceito entrando na rota. Sem baseline,
     * qualquer rota do app alvo confirma (ele não tinha rota ativa lida).
     */
    fun routeConfirms(
        pending: PendingMergeAccept,
        observedFamily: MonitoredApps.Family?,
        observedStopIds: Set<String>
    ): Boolean {
        if (observedFamily == null || pending.targetFamily == null) return false
        if (observedFamily != pending.targetFamily) return false
        if (observedStopIds.isEmpty()) return false
        return if (pending.baselineTargetStopIds.isEmpty()) {
            true
        } else {
            (observedStopIds - pending.baselineTargetStopIds).isNotEmpty()
        }
    }

    /**
     * A tela de fim/online do app alvo encerra a espera como não-aceite?
     * Só quando a tela da OFERTA dele foi lida durante a espera: oferta vista
     * e depois tela de fim/online = a oferta se encerrou sem virar rota.
     * Sem a tela da oferta, a tela de fim/online é só a tela inicial do app
     * (o entregador acabou de abri-lo) e NÃO encerra nada.
     */
    fun deliveryEndedFails(
        pending: PendingMergeAccept,
        endedFamily: MonitoredApps.Family?
    ): Boolean {
        if (!pending.sawTargetOfferCard) return false
        if (endedFamily == null || pending.targetFamily == null) return false
        return endedFamily == pending.targetFamily
    }
}

/** Textos curtos de voz da coreografia (o que o entregador ouve em cada transição). */
object MergeAcceptText {

    fun awaitingVoice(targetAppName: String): String =
        "Aceite a entrega no app da $targetAppName. O Radar confirma sozinho pela leitura e prepara o resto."

    fun confirmedVoice(): String = "Mesclagem confirmada. Boa entrega!"

    fun failedVoice(reason: MergeAcceptFailReason, targetAppName: String): String = when (reason) {
        MergeAcceptFailReason.TIMEOUT ->
            "Não confirmei o aceite no app da $targetAppName. Nada foi registrado; a mesclagem segue na lista."
        MergeAcceptFailReason.TARGET_ROUTE_ENDED ->
            "A oferta do app da $targetAppName se encerrou sem aceite. Nada foi registrado."
        MergeAcceptFailReason.SUPERSEDED ->
            "A espera da mesclagem anterior foi substituída. Nada foi registrado dela."
        MergeAcceptFailReason.CANCELLED ->
            "Espera da mesclagem cancelada. Nada foi registrado."
    }

    fun blockedTwoRoutesVoice(): String =
        "Você já está com duas rotas ativas. Uma terceira não entra."
}
