package com.example

import android.content.Context

/**
 * Lista permitida de foco: a bolha (e qualquer sobreposicao do Radar) so existe quando o app em primeiro
 * plano e um app de entrega reconhecido e selecionado pelo usuario. Fora dele (banco, qualquer outro app)
 * a bolha e removida e a leitura pausa; ao voltar a um app de entrega, volta sozinha.
 * Tambem guarda a PAUSA RAPIDA do usuario (suspende leitura e remove a bolha).
 *
 * Deteccao do foco: evento TYPE_WINDOW_STATE_CHANGED do proprio servico de acessibilidade (sem permissao nova).
 * Isto NAO esconde o Radar do Android nem dos bancos: o servico segue ativado e visivel nas configuracoes.
 * Limitacoes conhecidas: tela dividida (vale a ultima janela que mudou de estado) e picture-in-picture.
 */
class FocusTracker(private val isMonitoredDelivery: (String) -> Boolean) {
    enum class Transition { ENTER_DELIVERY, LEAVE_DELIVERY, NONE }

    @Volatile var focusPackage: String? = null
        private set

    val deliveryInFocus: Boolean get() = focusPackage?.let(isMonitoredDelivery) == true

    /** Pacotes que nao mudam o foco logico: teclado, barra de status/sombra de notificacao e o proprio Radar. */
    private fun isNeutral(pkg: String, ownPackage: String): Boolean {
        val p = pkg.lowercase()
        return pkg == ownPackage || p == "android" || p == "com.android.systemui" ||
            p.contains("inputmethod") || p.contains("keyboard") || p.contains("swiftkey")
    }

    /** Chamar a cada TYPE_WINDOW_STATE_CHANGED. Retorna a transicao de visibilidade resultante. */
    @Synchronized
    fun onWindowStateChanged(pkg: String, ownPackage: String): Transition {
        if (isNeutral(pkg, ownPackage)) return Transition.NONE
        val before = deliveryInFocus
        focusPackage = pkg
        val after = deliveryInFocus
        return when {
            !before && after -> Transition.ENTER_DELIVERY
            before && !after -> Transition.LEAVE_DELIVERY
            else -> Transition.NONE
        }
    }

    /** Semente (conexao do servico ou 1o evento de um app de entrega sem foco conhecido). */
    @Synchronized
    fun seedIfUnknown(pkg: String, ownPackage: String): Boolean {
        if (focusPackage != null || isNeutral(pkg, ownPackage)) return false
        focusPackage = pkg
        return deliveryInFocus
    }
}

object OverlayFocusGate {
    private const val PREFS = "radar_pause_v1"
    private const val KEY_PAUSED = "paused"

    val tracker = FocusTracker { MonitoredApps.isPackageMonitored(it) }

    @Volatile var paused: Boolean = false
        private set
    @Volatile private var loaded = false
    @Volatile private var appContext: Context? = null

    fun load(context: Context) {
        if (loaded) return
        appContext = context.applicationContext
        MonitoredApps.refreshCache(context.applicationContext)
        paused = try { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_PAUSED, false) } catch (_: Throwable) { false }
        loaded = true
    }

    fun setPaused(context: Context, value: Boolean) {
        appContext = context.applicationContext
        paused = value
        loaded = true
        try { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_PAUSED, value).apply() } catch (_: Throwable) {}
        val overlay = OverlayWindowManager.getInstance(context)
        if (value) overlay.destroy() else if (tracker.deliveryInFocus) overlay.show()
    }

    /** Funcao pura: bolha/sobreposicao permitida? */
    fun overlayAllowed(paused: Boolean, deliveryInFocus: Boolean): Boolean = !paused && deliveryInFocus

    /** Funcao pura: leitura permitida? (mesma regra: pausa ou app fora da lista => nao le). */
    fun readingAllowed(paused: Boolean, deliveryInFocus: Boolean): Boolean = !paused && deliveryInFocus

    fun overlayAllowedNow(): Boolean = overlayAllowed(paused, tracker.deliveryInFocus)
    fun readingAllowedNow(): Boolean = readingAllowed(paused, tracker.deliveryInFocus)
}
