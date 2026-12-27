package com.example

import android.content.Context

/** Desfecho de uma espera de aceite, pronto para a UI consumir UMA vez. */
data class MergeAcceptOutcome(
    val comboId: String,
    val confirmed: Boolean,
    val failReason: MergeAcceptFailReason?,
    val targetAppName: String,
    val anchorAppName: String,
    val targetFamily: MonitoredApps.Family?,
    val anchorFamily: MonitoredApps.Family?,
    val openRouteOnConfirm: Boolean
)

/** Fotografia da coreografia para a UI. */
data class MergeAcceptSnapshot(
    val pending: PendingMergeAccept?,
    val hasActiveConfirmedMerge: Boolean,
    val confirmedComboId: String?
)

/**
 * Sessão da coreografia de aceite (cola Android de [MergeAcceptRules]).
 *
 * Persiste a espera e o desfecho (sobrevive ao entregador trocar de app e ao
 * processo ser reciclado durante o fluxo). Quem escreve o desfecho é a
 * OBSERVAÇÃO PASSIVA das telas (RouteLiveBridge): rota publicada pelo app
 * alvo confirma; tela de fim/online do app alvo depois da oferta encerra.
 * Nenhuma ação é executada aqui dentro — os efeitos (turno, pausa, nuvem,
 * cobrança) são da UI ao consumir o desfecho confirmado.
 *
 * Também guarda o registro, em memória, das últimas paradas de rota lidas
 * por pacote: é a baseline que separa "rota que já existia" de "rota que
 * nasceu do aceite" (e cobre o caso mesmo app, iFood×iFood).
 */
object MergeAcceptSession {
    private const val PREFS = "merge_accept_v1"
    private const val KEY_PENDING_ACTIVE = "pending_active"
    private const val KEY_COMBO_ID = "combo_id"
    private const val KEY_TARGET_PKG = "target_pkg"
    private const val KEY_TARGET_FAMILY = "target_family"
    private const val KEY_ANCHOR_FAMILY = "anchor_family"
    private const val KEY_TARGET_APP = "target_app"
    private const val KEY_ANCHOR_APP = "anchor_app"
    private const val KEY_BASELINE = "baseline_stops"
    private const val KEY_STARTED_AT = "started_at"
    private const val KEY_OPEN_ROUTE = "open_route_on_confirm"
    private const val KEY_SAW_OFFER = "saw_target_offer"
    private const val KEY_OUTCOME = "outcome" // "", "CONFIRMED", "FAILED"
    private const val KEY_OUTCOME_REASON = "outcome_reason"
    private const val KEY_OUTCOME_CONSUMED = "outcome_consumed"
    private const val KEY_CONFIRMED_ACTIVE = "confirmed_active"
    private const val KEY_CONFIRMED_COMBO = "confirmed_combo_id"
    private const val KEY_CONFIRMED_FAMILIES = "confirmed_families"
    private const val KEY_CONFIRMED_AT = "confirmed_at"

    /** Últimas assinaturas de paradas de rota publicadas, por pacote (só memória). */
    private val lastRouteStopsByPackage = HashMap<String, Set<String>>()

    /** Chamado quando um desfecho é gravado (a UI usa para reagir sem esperar polling). */
    @Volatile
    var outcomeListener: (() -> Unit)? = null

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun familyOfName(name: String?): MonitoredApps.Family? =
        name?.let { n -> MonitoredApps.Family.values().firstOrNull { it.name == n } }

    /**
     * Começa a espera de aceite de um combo. Retorna a decisão das regras:
     * BLOCKED_TWO_ROUTES não grava nada; ALLOW/SUPERSEDE gravam a espera nova
     * (na SUPERSEDE, a espera antiga morre sem desfecho nem registro).
     */
    fun begin(
        context: Context,
        combo: MergedDeliveryCombo,
        openRouteOnConfirm: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): MergeBeginDecision {
        val previous = readPending(context)
        val decision = MergeAcceptRules.beginDecision(
            hasActiveConfirmedMerge = hasActiveConfirmedMerge(context, nowMs),
            current = previous,
            nowMs = nowMs
        )
        if (decision == MergeBeginDecision.BLOCKED_TWO_ROUTES) return decision
        if (decision == MergeBeginDecision.SUPERSEDE) {
            // Diário (§6.1): a espera substituída morre sem desfecho de UI, mas
            // o conselho exibido dela ganha o desfecho "substituido" no rastro.
            val old = previous
            if (old != null && old.comboId.isNotBlank() && old.comboId != combo.id) {
                try {
                    TechDiary.recordVerdictOutcome(
                        DiaryLinkId.forCombo(old.comboId), TechDiaryCodes.OUTCOME_SUPERSEDED
                    )
                } catch (_: Throwable) {}
            }
        }
        val targetPkg = combo.secondaryOffer.packageName
        val baseline = synchronized(lastRouteStopsByPackage) {
            lastRouteStopsByPackage[targetPkg] ?: emptySet()
        }
        prefs(context).edit()
            .putBoolean(KEY_PENDING_ACTIVE, true)
            .putString(KEY_COMBO_ID, combo.id)
            .putString(KEY_TARGET_PKG, targetPkg)
            .putString(KEY_TARGET_FAMILY, familyForAppName(combo.secondaryOffer.appName)?.name ?: "")
            .putString(KEY_ANCHOR_FAMILY, familyForAppName(combo.primaryOffer.appName)?.name ?: "")
            .putString(KEY_TARGET_APP, combo.secondaryOffer.appName)
            .putString(KEY_ANCHOR_APP, combo.primaryOffer.appName)
            .putStringSet(KEY_BASELINE, baseline)
            .putLong(KEY_STARTED_AT, nowMs)
            .putBoolean(KEY_OPEN_ROUTE, openRouteOnConfirm)
            .putBoolean(KEY_SAW_OFFER, false)
            .putString(KEY_OUTCOME, "")
            .putString(KEY_OUTCOME_REASON, "")
            .putBoolean(KEY_OUTCOME_CONSUMED, true)
            .apply()
        return decision
    }

    private fun readPending(context: Context): PendingMergeAccept? {
        val p = prefs(context)
        if (!p.getBoolean(KEY_PENDING_ACTIVE, false)) return null
        val startedAt = p.getLong(KEY_STARTED_AT, 0L)
        if (startedAt == 0L) return null
        return PendingMergeAccept(
            comboId = p.getString(KEY_COMBO_ID, "") ?: "",
            targetPackage = p.getString(KEY_TARGET_PKG, "") ?: "",
            targetFamily = familyOfName(p.getString(KEY_TARGET_FAMILY, "")),
            anchorFamily = familyOfName(p.getString(KEY_ANCHOR_FAMILY, "")),
            baselineTargetStopIds = p.getStringSet(KEY_BASELINE, emptySet()) ?: emptySet(),
            startedAtMs = startedAt,
            openRouteOnConfirm = p.getBoolean(KEY_OPEN_ROUTE, false),
            sawTargetOfferCard = p.getBoolean(KEY_SAW_OFFER, false)
        )
    }

    /** Espera vigente, aplicando a expiração: venceu => grava desfecho TIMEOUT e limpa a espera. */
    fun pending(context: Context, nowMs: Long = System.currentTimeMillis()): PendingMergeAccept? {
        val current = readPending(context) ?: return null
        if (MergeAcceptRules.isExpired(current, nowMs)) {
            writeOutcome(context, confirmed = false, reason = MergeAcceptFailReason.TIMEOUT)
            clearPending(context)
            return null
        }
        return current
    }

    fun snapshot(context: Context, nowMs: Long = System.currentTimeMillis()): MergeAcceptSnapshot =
        MergeAcceptSnapshot(
            pending = pending(context, nowMs),
            hasActiveConfirmedMerge = hasActiveConfirmedMerge(context, nowMs),
            confirmedComboId = if (hasActiveConfirmedMerge(context, nowMs)) {
                prefs(context).getString(KEY_CONFIRMED_COMBO, null)
            } else null
        )

    /** Mesclagem confirmada ativa (2 rotas): nasce na confirmação; morre no fim de uma das rotas ou em 2h. */
    fun hasActiveConfirmedMerge(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_CONFIRMED_ACTIVE, false)) return false
        val at = p.getLong(KEY_CONFIRMED_AT, 0L)
        if (at == 0L || nowMs - at > MergeAcceptRules.CONFIRMED_MERGE_MAX_AGE_MS) {
            p.edit().putBoolean(KEY_CONFIRMED_ACTIVE, false).apply()
            return false
        }
        return true
    }

    /** O entregador dispensou o combo durante a espera (botão Ignorar): a espera morre em silêncio. */
    fun cancelPending(context: Context, comboId: String) {
        val current = readPending(context) ?: return
        if (current.comboId != comboId) return
        // Diário (§6.1): na UI a espera morre em silêncio; no rastro, é o
        // desfecho "ignorado" do conselho exibido.
        try {
            TechDiary.recordVerdictOutcome(
                DiaryLinkId.forCombo(comboId), TechDiaryCodes.OUTCOME_IGNORED
            )
        } catch (_: Throwable) {}
        clearPending(context)
    }

    /** Desfecho ainda não consumido, ou null. Consumir é da UI (efeitos + voz). */
    fun peekOutcome(context: Context): MergeAcceptOutcome? {
        val p = prefs(context)
        pending(context) // aplica expiração preguiçosa antes de ler o desfecho
        val kind = p.getString(KEY_OUTCOME, "") ?: ""
        if (kind.isEmpty() || p.getBoolean(KEY_OUTCOME_CONSUMED, true)) return null
        val confirmed = kind == "CONFIRMED"
        return MergeAcceptOutcome(
            comboId = p.getString(KEY_COMBO_ID, "") ?: "",
            confirmed = confirmed,
            failReason = if (confirmed) null else runCatching {
                MergeAcceptFailReason.valueOf(p.getString(KEY_OUTCOME_REASON, "") ?: "")
            }.getOrNull(),
            targetAppName = p.getString(KEY_TARGET_APP, "") ?: "",
            anchorAppName = p.getString(KEY_ANCHOR_APP, "") ?: "",
            targetFamily = familyOfName(p.getString(KEY_TARGET_FAMILY, "")),
            anchorFamily = familyOfName(p.getString(KEY_ANCHOR_FAMILY, "")),
            openRouteOnConfirm = p.getBoolean(KEY_OPEN_ROUTE, false)
        )
    }

    fun markOutcomeConsumed(context: Context) {
        prefs(context).edit().putBoolean(KEY_OUTCOME_CONSUMED, true).apply()
    }

    // ------------------------------------------------------------------
    // Observação passiva (chamada pelo RouteLiveBridge com o que ele já leu)
    // ------------------------------------------------------------------

    /** A tela da oferta do app alvo foi lida durante a espera. */
    fun onOfferCardSeen(context: Context, packageName: String) {
        try {
            val current = readPending(context) ?: return
            if (packageName != current.targetPackage || current.sawTargetOfferCard) return
            prefs(context).edit().putBoolean(KEY_SAW_OFFER, true).apply()
        } catch (_: Throwable) { /* observação passiva: erro = silêncio */ }
    }

    /** Uma rota foi publicada a partir da tela do app [packageName], com as assinaturas [stopIds]. */
    fun onRoutePublished(context: Context, packageName: String, stopIds: Set<String>) {
        try {
            synchronized(lastRouteStopsByPackage) {
                lastRouteStopsByPackage[packageName] = stopIds
            }
            val current = pending(context) ?: return
            if (packageName != current.targetPackage) return
            val family = MonitoredApps.familyOf(packageName)
            if (!MergeAcceptRules.routeConfirms(current, family, stopIds)) return
            // CONFIRMOU: grava desfecho, marca a mesclagem como ativa (2 rotas) e encerra a espera.
            val families = setOfNotNull(current.anchorFamily, current.targetFamily)
                .map { it.name }.toSet()
            prefs(context).edit()
                .putBoolean(KEY_CONFIRMED_ACTIVE, true)
                .putString(KEY_CONFIRMED_COMBO, current.comboId)
                .putStringSet(KEY_CONFIRMED_FAMILIES, families)
                .putLong(KEY_CONFIRMED_AT, System.currentTimeMillis())
                .apply()
            writeOutcome(context, confirmed = true, reason = null)
            clearPending(context)
            notifyOutcome()
        } catch (_: Throwable) { /* observação passiva: erro = silêncio */ }
    }

    /** O app [packageName] mostrou tela de fim/online (entrega encerrada/cancelada ou busca). */
    fun onDeliveryEnded(context: Context, packageName: String) {
        try {
            val family = MonitoredApps.familyOf(packageName) ?: return
            val current = pending(context)
            if (current != null && packageName == current.targetPackage &&
                MergeAcceptRules.deliveryEndedFails(current, family)
            ) {
                writeOutcome(context, confirmed = false, reason = MergeAcceptFailReason.TARGET_ROUTE_ENDED)
                clearPending(context)
                notifyOutcome()
            }
            // Fim de rota de um dos apps da mesclagem confirmada: a mesclagem se desfez.
            val p = prefs(context)
            if (p.getBoolean(KEY_CONFIRMED_ACTIVE, false)) {
                val families = p.getStringSet(KEY_CONFIRMED_FAMILIES, emptySet()) ?: emptySet()
                if (family.name in families) {
                    p.edit().putBoolean(KEY_CONFIRMED_ACTIVE, false).apply()
                }
            }
        } catch (_: Throwable) { /* observação passiva: erro = silêncio */ }
    }

    private fun writeOutcome(context: Context, confirmed: Boolean, reason: MergeAcceptFailReason?) {
        prefs(context).edit()
            .putString(KEY_OUTCOME, if (confirmed) "CONFIRMED" else "FAILED")
            .putString(KEY_OUTCOME_REASON, reason?.name ?: "")
            .putBoolean(KEY_OUTCOME_CONSUMED, false)
            .apply()
        // Diário (§6.1): o desfecho da coreografia é o "resultado" do conselho
        // exibido — aceite confirmado, expiração, oferta encerrada etc. ligados
        // ao evento verdict_shown pelo ref_id derivado do id do combo.
        try {
            val comboId = prefs(context).getString(KEY_COMBO_ID, "") ?: ""
            if (comboId.isNotBlank()) {
                val outcomeCode = when {
                    confirmed -> TechDiaryCodes.OUTCOME_ACCEPTED
                    reason == MergeAcceptFailReason.TIMEOUT -> TechDiaryCodes.OUTCOME_EXPIRED
                    reason == MergeAcceptFailReason.TARGET_ROUTE_ENDED -> TechDiaryCodes.OUTCOME_OFFER_ENDED
                    reason == MergeAcceptFailReason.SUPERSEDED -> TechDiaryCodes.OUTCOME_SUPERSEDED
                    else -> TechDiaryCodes.OUTCOME_CANCELLED
                }
                TechDiary.recordVerdictOutcome(DiaryLinkId.forCombo(comboId), outcomeCode)
            }
        } catch (_: Throwable) {}
    }

    private fun clearPending(context: Context) {
        prefs(context).edit().putBoolean(KEY_PENDING_ACTIVE, false).apply()
    }

    private fun notifyOutcome() {
        try { outcomeListener?.invoke() } catch (_: Throwable) {}
    }
}
