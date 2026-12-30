package com.example

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import kotlin.math.hypot

/**
 * OverlayWindowManager
 *
 * Gerenciador nativo de interface flutuante (Bolha tática & Mini-HUD Compacto)
 * utilizando o [WindowManager] do Android.
 *
 * Funcionalidades da Bolha Flutuante Tática Aprimorada (HUD sobre iFood/99/Uber):
 * 1. Bolha Flutuante Compacta persistente com indicador de rentabilidade em tempo real.
 * 2. Card Flutuante Compacto de Inspeção de Corridas com cálculo imediato de R$/km:
 *    - Ganho real por km (ex: R$ 7,20/km 🟢 BOA ou R$ 2,80/km 🔴 PREJUÍZO).
 *    - Indicador visual luminoso de Rota Dupla Compatível (sobreposição de pedidos).
 *    - Ações em 1 Toque: Botões gigantes táteis de ACEITAR ou DISPENSAR sem precisar alternar manualmente.
 * 3. Ancoragem magnética suave nas bordas laterais da tela (Snap-to-Edge).
 */
class OverlayWindowManager private constructor(private val context: Context) {

    data class JarvisOverlayStatus(
        val isOnline: Boolean = true,
        val headline: String = "RADAR OPERACIONAL",
        val activeApp: String = "Monitorando Apps",
        val profitPerKm: String = "",
        val blitzAlert: String = "Monitoramento Ativo",
        val latestOffer: String? = null,
        val alertLevel: AlertLevel = AlertLevel.NORMAL
    ) {
        enum class AlertLevel {
            NORMAL,      // Verde Neon
            OPPORTUNITY, // Azul / Ciano
            WARNING      // Laranja / Vermelho
        }
    }

    /**
     * Modelo da Corrida Detectada na Bolha Flutuante
     */
    data class FloatingTacticalOffer(
        val offerId: String = "",
        val appName: String = "iFood",
        val packageName: String = "com.ifood.driver",
        val value: Double = 28.50,
        val distanceKm: Double = 3.9,
        val pricePerKm: Double = 7.30,
        val isGoodDeal: Boolean = true,
        val dealLabel: String = "R$ 7,20/km 🟢 BOA",
        val destination: String = "Av. Rebouças, 1200",
        val pickup: String = "Shopping Eldorado",
        val hasDualRoute: Boolean = true,
        val dualRouteAppName: String = "99 Moto",
        val dualRouteExtraGain: Double = 16.50,
        val haversineDeviationMeters: Int = 0,
        val haversineExtraMinutes: Double = 0.0,
        val haversineExplanation: String = "",
        /**
         * Preenchido quando a "oferta" do HUD é na verdade um COMBO de
         * mesclagem: o botão principal vira "VER MESCLAGEM" (deep link pro
         * cartão de decisão daquele combo) e o RECUSAR dispensa o combo no
         * motor. Null = oferta única, comportamento clássico do HUD.
         */
        val mergeComboId: String? = null
    )

    private val windowManager: WindowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private val mainHandler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var overlayRootView: FrameLayout? = null
    private var bubbleContainer: FrameLayout? = null
    private var hudContainer: LinearLayout? = null

    // Componentes da Bolha Circular
    private var tvBubbleBadge: TextView? = null
    private var ivBubblePulse: View? = null

    // Componentes do Card Flutuante de Corrida
    private var offerCardBox: LinearLayout? = null
    private var tvOfferAppTag: TextView? = null
    private var tvOfferProfitMain: TextView? = null
    private var tvOfferProfitSub: TextView? = null
    private var tvOfferMetrics: TextView? = null
    private var tvOfferAddresses: TextView? = null
    private var dualRouteBox: LinearLayout? = null
    private var tvDualRouteText: TextView? = null

    // Componentes de Desvio Geodésico Haversine no HUD
    private var haversineBox: LinearLayout? = null
    private var tvHaversineTitle: TextView? = null
    private var tvHaversineBadge: TextView? = null
    private var tvHaversineDetails: TextView? = null

    private var btnAcceptRide: TextView? = null
    private var btnDeclineRide: TextView? = null
    private var btnSwitchApp: TextView? = null
    private var tvBubbleIcon: TextView? = null
    private var offerVoiceRow: LinearLayout? = null
    private var btnSplitOffer: TextView? = null

    // Componentes de Status Geral
    private var tvHudTitle: TextView? = null
    private var tvHudSubstatus: TextView? = null
    private var tvHudProfit: TextView? = null
    private var tvHudBlitz: TextView? = null
    private var defaultMetricsBox: LinearLayout? = null

    private var btnSpeakerHud: TextView? = null
    private var btnCloseHud: TextView? = null
    private var btnRouteRide: TextView? = null
    private var btnOpenAppHud: TextView? = null
    private var btnHideOverlayHud: TextView? = null
    private var dragPillView: View? = null

    private var layoutParams: WindowManager.LayoutParams? = null

    private var isExpanded = false
    private var isShowing = false
    private var isSplitScreenMode = false
    private var isSunlightMode = false
    private var splitDividerY: Int? = null
    private var currentStatus = JarvisOverlayStatus()
    private var currentOffer: FloatingTacticalOffer? = null

    // Variáveis para cálculo de arraste
    private var initialX = 0
    private var initialY = 0
    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var isDragging = false
    private var touchStartTime: Long = 0
    private var currentSnapAnimator: ValueAnimator? = null
    private val autoCollapseRunnable = Runnable {
        if (isExpanded && !isDragging) {
            setExpandedState(false)
        }
    }

    fun hasPermission(): Boolean = canDrawOverlays(context)

    companion object {
        /** Teto de sanidade do R$/km exibido na bolha (acima disso e artefato de leitura). */
        const val MAX_SANE_GROSS_PER_KM: Double = 40.0

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var INSTANCE: OverlayWindowManager? = null

        @Volatile
        var isHostAppInForeground: Boolean = false

        /** Verdadeiro quando o usuario arrastou a bolha ate o X. Volta a falso ao reabrir o app. */
        @Volatile
        var bubbleDismissedByUser: Boolean = false

        /** Alvo X: faixa inferior central da tela. Funcao pura (testavel). */
        fun isOverDismissTarget(x: Float, y: Float, screenW: Int, screenH: Int, density: Float): Boolean {
            val halfW = 80f * density
            val topY = screenH - 150f * density
            return y >= topY && kotlin.math.abs(x - screenW / 2f) <= halfW
        }

        fun getInstance(context: Context): OverlayWindowManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: OverlayWindowManager(context.applicationContext).also { INSTANCE = it }
            }
        }

        fun canDrawOverlays(context: Context): Boolean {
            return Settings.canDrawOverlays(context)
        }

        fun requestOverlayPermission(context: Context) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    /**
     * Exibe ou atualiza a interface flutuante sobreposta aos outros apps.
     */
    fun show() {
        if (!canDrawOverlays(context)) return
        if (bubbleDismissedByUser) return
        if (!OverlayFocusGate.overlayAllowedNow()) return

        mainHandler.post {
            if (!OverlayFocusGate.overlayAllowedNow()) return@post
            val root = overlayRootView
            if (isShowing && root != null && root.isAttachedToWindow) {
                root.visibility = View.VISIBLE
                return@post
            }
            if (root != null && root.isAttachedToWindow) {
                try {
                    windowManager.removeViewImmediate(root)
                } catch (_: Exception) {}
            }
            createAndAttachOverlayView()
        }
    }

    /**
     * Oculta a interface flutuante.
     */
    fun hide() {
        mainHandler.post {
            overlayRootView?.visibility = View.GONE
        }
    }

    /**
     * Chamado quando o app e aberto: a bolha dispensada volta. A leitura nunca foi desligada
     * ao dispensar (so a bolha some), entao o estado real segue o do servico de acessibilidade.
     */
    fun restoreBubbleIfDismissed() {
        if (!bubbleDismissedByUser) return
        bubbleDismissedByUser = false
        if (!JarvisAccessibilityService.isServiceRunning) return
        // Sem atalho: reexibir a bolha exige o portao de foco aberto (app de entrega em foco).
        if (!OverlayFocusGate.overlayAllowedNow()) return
        show()
        mainHandler.post {
            if (OverlayFocusGate.overlayAllowedNow()) {
                overlayRootView?.visibility = View.VISIBLE
            }
        }
    }

    // ---------------- Alvo X (arrastar para dispensar) ----------------
    private var dismissTargetView: TextView? = null

    private fun showDismissTarget() {
        if (dismissTargetView != null) return
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val size = dpToPx(64)
        val tv = TextView(context).apply {
            text = "\u2715"
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            contentDescription = "Soltar aqui para ocultar a bolha"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC222222"))
            }
        }
        val lp = WindowManager.LayoutParams(
            size, size, windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dpToPx(48)
        }
        try {
            windowManager.addView(tv, lp)
            dismissTargetView = tv
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun highlightDismissTarget(active: Boolean) {
        dismissTargetView?.let {
            val s = if (active) 1.3f else 1f
            it.scaleX = s
            it.scaleY = s
            (it.background as? GradientDrawable)?.setColor(Color.parseColor(if (active) "#CCD32F2F" else "#CC222222"))
        }
    }

    private fun hideDismissTarget() {
        dismissTargetView?.let {
            try { windowManager.removeViewImmediate(it) } catch (_: Exception) {}
        }
        dismissTargetView = null
    }

    private fun isOverDismiss(event: MotionEvent): Boolean {
        val dm = context.resources.displayMetrics
        return isOverDismissTarget(event.rawX, event.rawY, dm.widthPixels, dm.heightPixels, dm.density)
    }

    private fun dismissBubbleByUser() {
        bubbleDismissedByUser = true
        overlayRootView?.visibility = View.GONE
        try {
            Toast.makeText(
                context,
                "Bolha oculta. A leitura continua ativa. Abra o app para a bolha voltar.",
                Toast.LENGTH_LONG
            ).show()
        } catch (_: Exception) {}
    }

    fun toggle() {
        if (isShowing && overlayRootView?.visibility == View.VISIBLE) {
            hide()
        } else {
            show()
        }
    }

    fun isShowing(): Boolean = isShowing && overlayRootView?.visibility == View.VISIBLE

    /**
     * Atualiza o estado geral exibido na bolha.
     */
    fun updateStatus(status: JarvisOverlayStatus) {
        this.currentStatus = status
        mainHandler.post {
            applyStatusToViews()
        }
    }

    /**
     * Sincroniza o HUD flutuante com o Modo Sol (Alto Contraste Diurno) ou Modo Noturno.
     */
    fun setSunlightMode(enabled: Boolean) {
        if (isSunlightMode == enabled) return
        isSunlightMode = enabled
        mainHandler.post {
            applyThemeToOverlayViews()
            applyStatusToViews()
            currentOffer?.let { applyOfferToViews(it) }
        }
    }

    private fun hudBgColor(): Int = Color.parseColor(if (isSunlightMode) "#F7F4F6F8" else "#F2070B12")
    private fun hudSurfaceColor(): Int = Color.parseColor(if (isSunlightMode) "#FFFFFF" else "#101826")
    private fun hudCardColor(): Int = Color.parseColor(if (isSunlightMode) "#E8EEF5" else "#172235")
    private fun hudBorderColor(): Int = Color.parseColor(if (isSunlightMode) "#111827" else "#283652")
    private fun hudTextPrimary(): Int = Color.parseColor(if (isSunlightMode) "#000000" else "#F9FAFB")
    private fun hudTextSecondary(): Int = Color.parseColor(if (isSunlightMode) "#1F2937" else "#CBD5E1")
    private fun hudPrimaryGreen(): Int = Color.parseColor(if (isSunlightMode) "#007A3D" else "#00E887")
    private fun hudOnPrimaryGreen(): Int = Color.parseColor(if (isSunlightMode) "#FFFFFF" else "#04140D")
    private fun hudDangerColor(): Int = Color.parseColor(if (isSunlightMode) "#C81E1E" else "#EF4444")
    private fun hudAmberColor(): Int = Color.parseColor(if (isSunlightMode) "#B45309" else "#F59E0B")

    private fun applyThemeToOverlayViews() {
        bubbleContainer?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(hudSurfaceColor())
            setStroke(dpToPx(2.2f), hudPrimaryGreen())
        }
        hudContainer?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(18).toFloat()
            setColor(hudBgColor())
            setStroke(dpToPx(if (isSunlightMode) 2f else 1.5f), hudPrimaryGreen())
        }
        dragPillView?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(4).toFloat()
            setColor(hudBorderColor())
        }
        tvHudTitle?.setTextColor(hudTextPrimary())
        btnSpeakerHud?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(hudCardColor())
            }
            setTextColor(hudTextPrimary())
        }
        btnCloseHud?.setTextColor(hudTextSecondary())
        offerCardBox?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(14).toFloat()
            setColor(hudSurfaceColor())
            setStroke(dpToPx(1.5f), hudPrimaryGreen())
        }
        tvOfferMetrics?.setTextColor(hudTextPrimary())
        tvOfferAddresses?.setTextColor(hudTextSecondary())
        btnAcceptRide?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(hudPrimaryGreen())
            }
            setTextColor(hudOnPrimaryGreen())
        }
        btnRouteRide?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1.2f), hudBorderColor())
            }
            setTextColor(hudTextPrimary())
        }
        btnDeclineRide?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(if (isSunlightMode) Color.parseColor("#FEE2E2") else Color.parseColor("#2A1218"))
                setStroke(dpToPx(1.2f), hudDangerColor())
            }
            setTextColor(hudDangerColor())
        }
        btnOpenAppHud?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(hudPrimaryGreen())
            }
            setTextColor(hudOnPrimaryGreen())
        }
        btnSwitchApp?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1f), hudBorderColor())
            }
            setTextColor(hudTextPrimary())
        }
        btnHideOverlayHud?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(if (isSunlightMode) Color.parseColor("#FEE2E2") else Color.parseColor("#2A1218"))
                setStroke(dpToPx(1f), hudDangerColor())
            }
            setTextColor(hudDangerColor())
        }
    }

    /**
     * Atualiza o modo compacto de Tela Dividida: recolhe o HUD gigante para uma pílula discreta
     * ancorada na borda da divisória para nunca cobrir os mapas/botões dos apps divididos.
     */
    fun setSplitScreenMode(active: Boolean, dividerY: Int? = null) {
        mainHandler.post {
            val changed = isSplitScreenMode != active
            isSplitScreenMode = active
            if (dividerY != null && dividerY > 0) {
                splitDividerY = dividerY
            }
            applyBubbleSplitAppearance()
            if (active && changed) {
                mainHandler.removeCallbacks(autoCollapseRunnable)
                if (currentOffer == null) {
                    setExpandedState(false)
                } else {
                    applyCompactSplitLayoutState()
                }
                if (!isExpanded) {
                    layoutParams?.let { dockBubbleForSplit(it) }
                }
            } else if (!active && changed) {
                mainHandler.removeCallbacks(autoCollapseRunnable)
                restoreNormalHudLayoutState()
            }
        }
    }

    /**
     * Força imediatamente o modo compacto na borda antes de abrir dois apps em tela dividida.
     */
    fun enterSplitScreenCompactMode() {
        mainHandler.post {
            val midY = context.resources.displayMetrics.heightPixels / 2
            isSplitScreenMode = true
            splitDividerY = splitDividerY ?: midY
            mainHandler.removeCallbacks(autoCollapseRunnable)
            applyBubbleSplitAppearance()
            setExpandedState(false)
            layoutParams?.let { dockBubbleForSplit(it) }
        }
    }

    /**
     * Recolhe o card expandido para a bolha discreta (ex: ao voltar para o app Radar Coordinator).
     */
    fun collapseIfExpanded() {
        mainHandler.post {
            if (isExpanded) {
                setExpandedState(false)
            }
        }
    }

    /**
     * Dispara o Card Flutuante Compacto de Inspeção de Corrida com cálculo de R$/km e Rota Dupla
     */
    fun showTacticalOffer(offer: FloatingTacticalOffer, forceExpand: Boolean = false) {
        if (!OverlayFocusGate.overlayAllowedNow()) return
        this.currentOffer = offer
        mainHandler.post {
            if (!OverlayFocusGate.overlayAllowedNow()) return@post
            mainHandler.removeCallbacks(autoCollapseRunnable)
            currentSnapAnimator?.cancel()
            currentSnapAnimator = null

            val root = overlayRootView
            if (!isShowing || root == null || !root.isAttachedToWindow) {
                if (!canDrawOverlays(context)) return@post
                createAndAttachOverlayView(autoCollapseToEdge = false)
            } else {
                root.visibility = View.VISIBLE
            }

            applyOfferToViews(offer)

            // Não expande card grande sobre o próprio Radar Coordinator (atualiza só a bolha discreta)
            if (isHostAppInForeground && !forceExpand) {
                setExpandedState(false)
            } else {
                setExpandedState(true)
                val collapseDelay = if (isSplitScreenMode) 9_000L else 12_000L
                mainHandler.postDelayed(autoCollapseRunnable, collapseDelay)
            }

            // Resposta tátil e sonora
            try {
                if (offer.isGoodDeal) {
                    HapticFeedbackHelper.vibrateSuccess(context)
                } else {
                    HapticFeedbackHelper.vibrateWarning(context)
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            // Leitura automática em voz alta do resumo da oferta (valor, distância e lucro/km)
            try {
                OfferTextToSpeechEngine.getInstance(context).speakTacticalOffer(offer)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    /**
     * Exibe alerta flutuante de cancelamento parcial em corrida mesclada sobre os apps de entrega
     */
    fun showCancellationAlert(event: StackCancellationEvent) {
        val tacticalOffer = FloatingTacticalOffer(
            appName = event.appName,
            packageName = "com.ifood.driver",
            value = event.remainingValue,
            distanceKm = event.remainingDistanceKm,
            pricePerKm = event.remainingGainPerKm,
            isGoodDeal = event.isViable,
            dealLabel = if (event.isViable) "⚠️ SUB-PEDIDO CANCELADO • RESTANTE VIÁVEL" else "🚨 ALERTA: RESTANTE PREJUDICIAL",
            destination = event.remainingRestaurants,
            pickup = "Cancelado: ${event.cancelledRestaurant} (-R$ ${String.format(java.util.Locale.ROOT, "%.2f", event.cancelledValue)})",
            hasDualRoute = false
        )
        showTacticalOffer(tacticalOffer)
    }

    /**
     * Limpa a oferta atual e recolhe o HUD
     */
    fun clearTacticalOffer() {
        this.currentOffer = null
        mainHandler.post {
            offerCardBox?.visibility = View.GONE
            defaultMetricsBox?.visibility = View.VISIBLE
            setExpandedState(false)
            applyStatusToViews()
        }
    }

    /**
     * Remove a sobreposição do WindowManager.
     */
    fun destroy() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoCollapseRunnable)
            currentSnapAnimator?.cancel()
            currentSnapAnimator = null
            overlayRootView?.let { view ->
                if (view.isAttachedToWindow) {
                    try {
                        windowManager.removeViewImmediate(view)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                }
            }
            overlayRootView = null
            bubbleContainer = null
            hudContainer = null
            isShowing = false
            isExpanded = false
            currentOffer = null
        }
    }

    // =========================================================================
    // CONSTRUÇÃO E ANCORAGEM DA VIEW NATIVA
    // =========================================================================

    @SuppressLint("ClickableViewAccessibility")
    private fun createAndAttachOverlayView(autoCollapseToEdge: Boolean = true) {
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val displayMetrics = context.resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels
        val startX = (screenWidth - dpToPx(64)).coerceAtLeast(dpToPx(8))
        val startY = dpToPx(160)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX
            y = startY
        }
        this.layoutParams = params

        val root = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val bubble = buildBubbleView()
        this.bubbleContainer = bubble

        val hud = buildHudView()
        this.hudContainer = hud

        root.addView(bubble)
        root.addView(hud)

        bubble.setOnTouchListener { _, event ->
            handleBubbleTouch(event)
        }

        this.overlayRootView = root

        try {
            windowManager.addView(root, params)
            isShowing = true
            isExpanded = false
            if (autoCollapseToEdge) {
                setExpandedState(false)
            } else {
                bubbleContainer?.visibility = View.VISIBLE
                hudContainer?.visibility = View.GONE
            }
            applyStatusToViews()
        } catch (e: Exception) {
            e.printStackTrace()
            isShowing = false
        }
    }

    /**
     * Container arrastável para o HUD expandido: permite mover a janela segurando em QUALQUER
     * parte do card, mantendo cliques normais nos botões (Aceitar, Rota, Dispensar, Fechar).
     */
    private inner class DraggableHudContainer(ctx: Context) : LinearLayout(ctx) {
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            val params = this@OverlayWindowManager.layoutParams ?: return super.onInterceptTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    currentSnapAnimator?.cancel()
                    mainHandler.removeCallbacks(autoCollapseRunnable)
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = ev.rawX
                    initialTouchY = ev.rawY
                    touchStartTime = System.currentTimeMillis()
                    isDragging = false
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (ev.rawX - initialTouchX).toInt()
                    val deltaY = (ev.rawY - initialTouchY).toInt()
                    if (hypot(deltaX.toDouble(), deltaY.toDouble()) > touchSlop) {
                        isDragging = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            return handleHudHeaderTouch(ev) || super.onTouchEvent(ev)
        }
    }

    /**
     * Monta a bolha circular compacta
     */
    private fun buildBubbleView(): FrameLayout {
        val bubbleSize = dpToPx(52)

        val container = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(bubbleSize, bubbleSize)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#10151E"))
                setStroke(dpToPx(2.2f), Color.parseColor("#00E676"))
            }
            elevation = dpToPx(10).toFloat()
        }

        val pulse = View(context).apply {
            val pulseSize = dpToPx(11)
            layoutParams = FrameLayout.LayoutParams(pulseSize, pulseSize).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dpToPx(5)
                rightMargin = dpToPx(5)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E676"))
            }
        }
        this.ivBubblePulse = pulse
        container.addView(pulse)

        val tvIcon = TextView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            gravity = Gravity.CENTER
            text = "⚡"
            textSize = 24f
        }
        this.tvBubbleIcon = tvIcon
        container.addView(tvIcon)

        val tvBadge = TextView(context).apply {
            val badgeHeight = dpToPx(18)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                badgeHeight
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dpToPx(2)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(9).toFloat()
                setColor(hudPrimaryGreen())
            }
            setPadding(dpToPx(6), 0, dpToPx(6), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dpToPx(48)
            text = "RADAR"
            setTextColor(hudOnPrimaryGreen())
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
        this.tvBubbleBadge = tvBadge
        container.addView(tvBadge)

        return container
    }

    /**
     * Monta o HUD tático compacto completo com a seção de inspeção de corridas
     */
    private fun buildHudView(): LinearLayout {
        val screenWidth = context.resources.displayMetrics.widthPixels
        val hudWidth = minOf(dpToPx(284), (screenWidth - dpToPx(20)).coerceAtLeast(dpToPx(236)))

        val container = DraggableHudContainer(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                hudWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(18).toFloat()
                setColor(hudBgColor())
                setStroke(dpToPx(1.5f), hudPrimaryGreen())
            }
            elevation = dpToPx(12).toFloat()
        }

        // Alça visual de arraste no topo
        val dragPill = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(36), dpToPx(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dpToPx(6)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(4).toFloat()
                setColor(hudBorderColor())
            }
        }
        this.dragPillView = dragPill
        container.addView(dragPill)

        // Cabeçalho: Título (arrastável) + Botões >= 44dp
        val headerRow = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "RADAR COORDINATOR"
            setTextColor(hudTextPrimary())
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        this.tvHudTitle = tvTitle
        headerRow.addView(tvTitle)

        // Botão de Áudio TTS (44dp x 44dp para toque seguro com luva)
        val btnSpeaker = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(44), dpToPx(44)).apply {
                rightMargin = dpToPx(6)
            }
            gravity = Gravity.CENTER
            text = "VOZ"
            setTextColor(hudTextPrimary())
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(hudCardColor())
            }
            setOnClickListener {
                val ttsEngine = OfferTextToSpeechEngine.getInstance(context)
                val offer = currentOffer
                if (offer != null) {
                    ttsEngine.speakTacticalOffer(offer)
                    Toast.makeText(context, "Lendo resumo da entrega em voz alta...", Toast.LENGTH_SHORT).show()
                } else {
                    val repeated = ttsEngine.repeatLastOffer()
                    if (!repeated) {
                        ttsEngine.speak("Nenhuma oferta recente para leitura.")
                    }
                }
            }
            setOnLongClickListener {
                val ttsEngine = OfferTextToSpeechEngine.getInstance(context)
                val isMuted = ttsEngine.toggleMute()
                text = if (isMuted) "MUDO" else "VOZ"
                Toast.makeText(
                    context,
                    if (isMuted) "Voz silenciada" else "Voz ativada",
                    Toast.LENGTH_SHORT
                ).show()
                true
            }
        }
        this.btnSpeakerHud = btnSpeaker
        headerRow.addView(btnSpeaker)

        val btnClose = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpToPx(44), dpToPx(44))
            gravity = Gravity.CENTER
            text = "✕"
            setTextColor(hudTextSecondary())
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                setExpandedState(false)
            }
        }
        this.btnCloseHud = btnClose
        headerRow.addView(btnClose)
        container.addView(headerRow)

        // Substatus / Aplicativos monitorados
        val tvSub = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(2)
                bottomMargin = dpToPx(8)
            }
            text = "● Monitorando: iFood • Uber • 99"
            setTextColor(hudPrimaryGreen())
            textSize = 11f
        }
        this.tvHudSubstatus = tvSub
        container.addView(tvSub)

        // =====================================================================
        // CARD FLUTUANTE COMPACTO DE OFERTA (CORRIDA DETECTADA)
        // =====================================================================
        val offerBox = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(10)
            }
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dpToPx(12), dpToPx(10), dpToPx(12), dpToPx(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(14).toFloat()
                setColor(Color.parseColor("#151B26"))
                setStroke(dpToPx(1.5f), Color.parseColor("#00E676"))
            }
        }
        this.offerCardBox = offerBox

        // Linha 1 do Card: Tag da Plataforma (ex: iFood 🔴) + Timer
        val tagRow = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tvAppTag = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(6).toFloat()
                setColor(Color.parseColor("#F25C5C"))
            }
            setPadding(dpToPx(8), dpToPx(3), dpToPx(8), dpToPx(3))
            text = "iFood"
            setTextColor(Color.WHITE)
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvOfferAppTag = tvAppTag
        tagRow.addView(tvAppTag)

        val spacerTag = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        tagRow.addView(spacerTag)

        val tvTimer = TextView(context).apply {
            text = "⏱ 15s p/ aceitar"
            setTextColor(Color.parseColor("#FFD700"))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
        }
        tagRow.addView(tvTimer)
        offerBox.addView(tagRow)

        // Linha 2 do Card: GANHO REAL POR KM (Destaque Principal)
        val profitBanner = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(8)
                bottomMargin = dpToPx(6)
            }
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(Color.parseColor("#122A1E"))
                setStroke(dpToPx(1.2f), Color.parseColor("#00E676"))
            }
        }

        // HUD DE RELANCE (excecao do dono 30/12, design B4): UM veredito dominante.
        // O R$/km e a maior informacao do card: fonte grande, algarismos tabulares
        // (tnum) para os numeros nao pularem de largura a cada oferta.
        val tvProfitMain = TextView(context).apply {
            text = "R$ 7,20/km 🟢 BOA"
            setTextColor(Color.parseColor("#00D97E"))
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
            setSingleLine(true)
        }
        this.tvOfferProfitMain = tvProfitMain
        profitBanner.addView(tvProfitMain)

        // Segundo nivel do veredito: SO o desvio em metros (quando ha mesclagem).
        // Nada de liquido/gasolina/margem aqui: um veredito por exibicao (B4).
        val tvProfitSub = TextView(context).apply {
            text = ""
            visibility = View.GONE
            setTextColor(Color.parseColor("#B0BEC5"))
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
        this.tvOfferProfitSub = tvProfitSub
        profitBanner.addView(tvProfitSub)
        offerBox.addView(profitBanner)

        // Linha 3 do Card: Métricas (Valor Total, Distância)
        val tvMetrics = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(4)
            }
            text = "💰 R$ 28,50 • 📏 3,9 km • ⏱ 12 min"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvOfferMetrics = tvMetrics
        offerBox.addView(tvMetrics)

        // Linha 4 do Card: Destino e Coleta
        val tvAddresses = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(8)
            }
            text = "📍 De: Shopping Eldorado ➔ Para: Av. Rebouças"
            setTextColor(Color.parseColor("#90A4AE"))
            textSize = 10.5f
            maxLines = 2
        }
        this.tvOfferAddresses = tvAddresses
        offerBox.addView(tvAddresses)

        // Linha 5: INDICADOR DE ROTA DUPLA COMPATÍVEL
        val dualBox = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(10)
            }
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(8).toFloat()
                setColor(Color.parseColor("#0C2030"))
                setStroke(dpToPx(1f), Color.parseColor("#00E5FF"))
            }
            gravity = Gravity.CENTER_VERTICAL
        }
        this.dualRouteBox = dualBox

        val tvDual = TextView(context).apply {
            text = "🔥 ROTA DUPLA COMPATÍVEL! (+R$ 16,50 c/ 99 Moto)"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvDualRouteText = tvDual
        dualBox.addView(tvDual)
        offerBox.addView(dualBox)

        // Linha 5.1: INDICADOR VISUAL DE DESVIO HAVERSINE (METROS + MINUTOS EXTRAS NO HUD)
        val hBox = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(8)
            }
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(8).toFloat()
                setColor(Color.parseColor("#0B132B"))
                setStroke(dpToPx(1f), Color.parseColor("#10B981"))
            }
        }
        this.haversineBox = hBox

        val hTitle = TextView(context).apply {
            text = "Desvio de só +380 m • +2 min no mesmo sentido"
            setTextColor(hudPrimaryGreen())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvHaversineTitle = hTitle
        hBox.addView(hTitle)

        val hBadge = TextView(context).apply {
            text = "Desvio seguro • Prazo folgado"
            setTextColor(hudPrimaryGreen())
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvHaversineBadge = hBadge
        hBox.addView(hBadge)

        val hDetails = TextView(context).apply {
            text = "Mesma direção sem comprometer a entrega."
            setTextColor(hudTextSecondary())
            textSize = 11f
        }
        this.tvHaversineDetails = hDetails
        hBox.addView(hDetails)

        offerBox.addView(hBox)

        // Banner Viva-Voz no HUD Flutuante
        val voiceRow = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpToPx(8)
            }
            orientation = LinearLayout.HORIZONTAL
            setPadding(dpToPx(8), dpToPx(6), dpToPx(8), dpToPx(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(8).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1f), hudPrimaryGreen())
            }
            gravity = Gravity.CENTER_VERTICAL
        }
        this.offerVoiceRow = voiceRow

        val tvVoiceStatus = TextView(context).apply {
            text = "VIVA-VOZ: Diga 'ACEITAR' ou 'RECUSAR'"
            setTextColor(hudPrimaryGreen())
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
        }
        voiceRow.addView(tvVoiceStatus)
        offerBox.addView(voiceRow)

        // =====================================================================
        // BOTÕES DE AÇÃO EM 1 TOQUE (>= 48dp PARA USO COM LUVA)
        // =====================================================================
        val oneTouchActionsRow = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.HORIZONTAL
        }

        // Botão 1: ACEITAR (48dp)
        val btnAccept = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dpToPx(48), 1.3f).apply {
                rightMargin = dpToPx(4)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(hudPrimaryGreen())
            }
            text = "ACEITAR"
            setTextColor(hudOnPrimaryGreen())
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                handleAcceptCurrentOffer()
            }
        }
        this.btnAcceptRide = btnAccept
        oneTouchActionsRow.addView(btnAccept)

        // Botão 2: ROTA (48dp)
        val btnRoute = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dpToPx(48), 0.85f).apply {
                leftMargin = dpToPx(3)
                rightMargin = dpToPx(3)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1.2f), hudBorderColor())
            }
            text = "ROTA"
            setTextColor(hudTextPrimary())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val offer = currentOffer
                val targetAddress = offer?.pickup ?: "Ponto de Coleta"
                NavigationQuickDispatcher.launchBestRoute(
                    context = context,
                    latitude = -23.5616,
                    longitude = -46.6559,
                    addressTitle = targetAddress,
                    preferWaze = true
                )
            }
        }
        this.btnRouteRide = btnRoute
        oneTouchActionsRow.addView(btnRoute)

        // Botão 3: RECUSAR (48dp)
        val btnDecline = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dpToPx(48), 1f).apply {
                leftMargin = dpToPx(4)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(if (isSunlightMode) Color.parseColor("#FEE2E2") else Color.parseColor("#2A1218"))
                setStroke(dpToPx(1.2f), hudDangerColor())
            }
            text = "RECUSAR"
            setTextColor(hudDangerColor())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                handleDeclineCurrentOffer()
            }
        }
        this.btnDeclineRide = btnDecline
        oneTouchActionsRow.addView(btnDecline)

        offerBox.addView(oneTouchActionsRow)

        // Botão Tático de Tela Dividida em 1 Toque (48dp)
        val btnSplitInOffer = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(48)
            ).apply {
                topMargin = dpToPx(8)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1.2f), hudBorderColor())
            }
            text = "TELA DIVIDIDA (iFood / 99)"
            setTextColor(hudTextPrimary())
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val coordinator = SplitScreenDualRadarCoordinator.getInstance(context)
                val pair = coordinator.selectedPair.value
                enterSplitScreenCompactMode()
                coordinator.launchSplitScreenPair(context, pair)
                Toast.makeText(context, "Abrindo Tela Dividida: ${pair.topAppName} + ${pair.bottomAppName}", Toast.LENGTH_LONG).show()
            }
        }
        this.btnSplitOffer = btnSplitInOffer
        offerBox.addView(btnSplitInOffer)
        container.addView(offerBox)

        // =====================================================================
        // MÉTRICAS PADRÃO QUANDO NÃO HÁ CORRIDA ATIVA
        // =====================================================================
        val defaultBox = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.VERTICAL
        }
        this.defaultMetricsBox = defaultBox

        val metricsRow = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            orientation = LinearLayout.HORIZONTAL
        }

        val profitBox = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            orientation = LinearLayout.VERTICAL
        }
        val lblProfit = TextView(context).apply {
            text = "PISO MÍNIMO"
            setTextColor(Color.parseColor("#90A4AE"))
            textSize = 9f
        }
        val valProfit = TextView(context).apply {
            text = realFloorLabel()
            setTextColor(Color.parseColor("#00E676"))
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvHudProfit = valProfit
        profitBox.addView(lblProfit)
        profitBox.addView(valProfit)
        metricsRow.addView(profitBox)

        val blitzBox = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f)
            orientation = LinearLayout.VERTICAL
        }
        val lblBlitz = TextView(context).apply {
            text = "RADAR / BLITZ"
            setTextColor(Color.parseColor("#90A4AE"))
            textSize = 9f
        }
        val valBlitz = TextView(context).apply {
            text = "Monitorando"
            setTextColor(Color.parseColor("#81C784"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }
        this.tvHudBlitz = valBlitz
        blitzBox.addView(lblBlitz)
        blitzBox.addView(valBlitz)
        metricsRow.addView(blitzBox)
        defaultBox.addView(metricsRow)

        // Botão de Ação Rápida no HUD: Abrir Tela Dividida em 1 Toque (48dp)
        val btnSplitDefault = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(48)
            ).apply {
                topMargin = dpToPx(10)
                bottomMargin = dpToPx(4)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(12).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1.5f), hudBorderColor())
            }
            text = "TELA DIVIDIDA (iFood / 99)"
            setTextColor(hudTextPrimary())
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val coordinator = SplitScreenDualRadarCoordinator.getInstance(context)
                val pair = coordinator.selectedPair.value
                enterSplitScreenCompactMode()
                coordinator.launchSplitScreenPair(context, pair)
                Toast.makeText(context, "Abrindo Tela Dividida: ${pair.topAppName} + ${pair.bottomAppName}", Toast.LENGTH_LONG).show()
            }
        }
        defaultBox.addView(btnSplitDefault)

        // Botões Padrão: Abrir Radar, Recolher e Ocultar (48dp)
        val defaultActionsRow = LinearLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(8)
            }
            orientation = LinearLayout.HORIZONTAL
        }

        val btnOpenApp = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dpToPx(48), 1.1f).apply {
                rightMargin = dpToPx(4)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(hudPrimaryGreen())
            }
            text = "Abrir Radar"
            setTextColor(hudOnPrimaryGreen())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                openJarvisMainActivity()
                setExpandedState(false)
            }
        }
        this.btnOpenAppHud = btnOpenApp
        defaultActionsRow.addView(btnOpenApp)

        val btnSwitch = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dpToPx(48), 0.9f).apply {
                leftMargin = dpToPx(3)
                rightMargin = dpToPx(3)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(hudCardColor())
                setStroke(dpToPx(1), hudBorderColor())
            }
            text = "Borda"
            setTextColor(hudTextPrimary())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                setExpandedState(false)
            }
        }
        this.btnSwitchApp = btnSwitch
        defaultActionsRow.addView(btnSwitch)

        val btnHideOverlay = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dpToPx(48), 0.9f).apply {
                leftMargin = dpToPx(3)
            }
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(10).toFloat()
                setColor(if (isSunlightMode) Color.parseColor("#FEE2E2") else Color.parseColor("#2A1218"))
                setStroke(dpToPx(1), hudDangerColor())
            }
            text = "Ocultar"
            setTextColor(hudDangerColor())
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                setExpandedState(false)
                hide()
                Toast.makeText(context, "Bolha ocultada. Reative no Radar.", Toast.LENGTH_SHORT).show()
            }
        }
        this.btnHideOverlayHud = btnHideOverlay
        defaultActionsRow.addView(btnHideOverlay)

        defaultBox.addView(defaultActionsRow)
        container.addView(defaultBox)

        return container
    }

    // =========================================================================
    // AÇÕES EM 1 TOQUE (ACEITAR OU DISPENSAR)
    // =========================================================================

    /**
     * Aciona o aceite da oferta atual via comando de voz (Speech-to-Text do Google)
     */
    fun acceptCurrentOfferByVoice(): Boolean {
        if (currentOffer == null) return false
        mainHandler.post {
            handleAcceptCurrentOffer()
        }
        return true
    }

    /**
     * Aciona a recusa da oferta atual via comando de voz (Speech-to-Text do Google)
     */
    fun declineCurrentOfferByVoice(): Boolean {
        if (currentOffer == null) return false
        mainHandler.post {
            handleDeclineCurrentOffer()
        }
        return true
    }

    private fun handleAcceptCurrentOffer() {
        val offer = currentOffer ?: return
        // Combo de mesclagem no HUD: o botão principal NÃO aceita como oferta
        // única — abre o cartão de decisão DESTE combo no app (deep link).
        val mergeComboId = offer.mergeComboId
        if (mergeComboId != null) {
            try {
                HapticFeedbackHelper.vibrateSuccess(context)
            } catch (_: Exception) {}
            openMergeCard(mergeComboId)
            clearTacticalOffer()
            return
        }
        try {
            HapticFeedbackHelper.vibrateSuccess(context)
            Toast.makeText(context, "✅ Corrida do ${offer.appName} Aceita!", Toast.LENGTH_SHORT).show()
            try {
                OfferTextToSpeechEngine.getInstance(context).speakAcceptance(offer.pickup, offer.value)
            } catch (_: Exception) {}

            // Registra os ganhos no Rastreador de Meta Diária
            try {
                val fuelCost = offer.distanceKm * 0.45
                DailyGoalTrackerManager.getInstance(context).recordDeliveryEarnings(offer.value, fuelCost)
            } catch (_: Exception) {}

            // Alterna para o app da entrega se o pacote estiver disponível
            if (offer.packageName.isNotBlank()) {
                AssistedQuickSwitchManager.switchToSecondaryApp(context, offer.packageName)
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            clearTacticalOffer()
        }
    }

    private fun handleDeclineCurrentOffer() {
        val offer = currentOffer
        // Combo de mesclagem no HUD: recusar dispensa o combo no motor
        // (antes só limpava o HUD e o combo voltava a alertar).
        val mergeComboId = offer?.mergeComboId
        if (mergeComboId != null) {
            try {
                HapticFeedbackHelper.vibrateWarning(context)
                DeepOrderPoolMergingEngine.getInstance(context).dismissCombo(mergeComboId)
                LocalNotificationManager(context).cancelMergeNotification(mergeComboId)
                Toast.makeText(context, "Mesclagem ignorada.", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {}
            clearTacticalOffer()
            return
        }
        try {
            HapticFeedbackHelper.vibrateWarning(context)
            val name = offer?.appName ?: "Corrida"
            Toast.makeText(context, "❌ $name Dispensada!", Toast.LENGTH_SHORT).show()
            try {
                OfferTextToSpeechEngine.getInstance(context).speakDecline()
            } catch (_: Exception) {}
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            clearTacticalOffer()
        }
    }

    // =========================================================================
    // TRATAMENTO DE TOUCH, ARRASTE E EXPANSÃO
    // =========================================================================

    private fun handleHudHeaderTouch(event: MotionEvent): Boolean {
        val params = layoutParams ?: return false
        val displayMetrics = context.resources.displayMetrics
        val hudW = (hudContainer?.width?.takeIf { it > 0 } ?: hudContainer?.layoutParams?.width ?: dpToPx(256))
        val hudH = (hudContainer?.height?.takeIf { it > 0 } ?: dpToPx(220))
        val margin = dpToPx(8)
        val maxX = (displayMetrics.widthPixels - hudW - margin).coerceAtLeast(margin)
        val maxY = (displayMetrics.heightPixels - hudH - dpToPx(40)).coerceAtLeast(margin)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                currentSnapAnimator?.cancel()
                mainHandler.removeCallbacks(autoCollapseRunnable)
                initialX = params.x
                initialY = params.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                touchStartTime = System.currentTimeMillis()
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val deltaX = (event.rawX - initialTouchX).toInt()
                val deltaY = (event.rawY - initialTouchY).toInt()
                if (!isDragging && hypot(deltaX.toDouble(), deltaY.toDouble()) > touchSlop) {
                    isDragging = true
                }
                if (isDragging) {
                    params.x = (initialX + deltaX).coerceIn(margin, maxX)
                    params.y = (initialY + deltaY).coerceIn(margin, maxY)
                    updateLayoutSafe(params)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                return true
            }
        }
        return false
    }

    private fun handleBubbleTouch(event: MotionEvent): Boolean {
        val params = layoutParams ?: return false
        val displayMetrics = context.resources.displayMetrics
        val bubbleSize = if (isSplitScreenMode) dpToPx(42) else dpToPx(52)
        val maxX = (displayMetrics.widthPixels - bubbleSize - dpToPx(4)).coerceAtLeast(dpToPx(4))
        val maxY = (displayMetrics.heightPixels - bubbleSize - dpToPx(48)).coerceAtLeast(dpToPx(24))

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                currentSnapAnimator?.cancel()
                initialX = params.x
                initialY = params.y
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                touchStartTime = System.currentTimeMillis()
                isDragging = false
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val deltaX = (event.rawX - initialTouchX).toInt()
                val deltaY = (event.rawY - initialTouchY).toInt()

                if (!isDragging && hypot(deltaX.toDouble(), deltaY.toDouble()) > touchSlop) {
                    isDragging = true
                }

                if (isDragging) {
                    params.x = (initialX + deltaX).coerceIn(dpToPx(4), maxX)
                    params.y = (initialY + deltaY).coerceIn(dpToPx(16), maxY)
                    updateLayoutSafe(params)
                    if (!isExpanded) {
                        showDismissTarget()
                        highlightDismissTarget(isOverDismiss(event))
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val droppedOnX = isDragging && !isExpanded &&
                    event.actionMasked == MotionEvent.ACTION_UP && isOverDismiss(event)
                hideDismissTarget()
                if (droppedOnX) {
                    isDragging = false
                    dismissBubbleByUser()
                    return true
                }
                val duration = System.currentTimeMillis() - touchStartTime
                val deltaX = (event.rawX - initialTouchX).toInt()
                val deltaY = (event.rawY - initialTouchY).toInt()
                val distance = hypot(deltaX.toDouble(), deltaY.toDouble())

                if (!isDragging && (duration < 300 || distance < touchSlop)) {
                    toggleExpandedState()
                } else if (isDragging && !isExpanded) {
                    snapBubbleToEdge(params)
                }
                isDragging = false
                return true
            }
        }
        return false
    }

    private fun toggleExpandedState() {
        setExpandedState(!isExpanded)
    }

    private fun setExpandedState(expanded: Boolean) {
        this.isExpanded = expanded
        mainHandler.post {
            // Cancela qualquer animação pendente da bolha para nunca arrastar o HUD expandido para fora da tela
            currentSnapAnimator?.cancel()
            currentSnapAnimator = null
            if (expanded) {
                bubbleContainer?.visibility = View.GONE
                hudContainer?.visibility = View.VISIBLE
                if (isSplitScreenMode) {
                    applyCompactSplitLayoutState()
                    positionCompactHudSafely()
                } else {
                    applyCompactHudLayoutState()
                    centerAndClampExpandedHud()
                }
                hudContainer?.post { keepExpandedHudInsideScreen() }
            } else {
                mainHandler.removeCallbacks(autoCollapseRunnable)
                hudContainer?.visibility = View.GONE
                bubbleContainer?.visibility = View.VISIBLE
                applyBubbleSplitAppearance()
                layoutParams?.let {
                    if (isSplitScreenMode) dockBubbleForSplit(it) else snapBubbleToEdge(it)
                }
            }
        }
    }

    private fun applyBubbleSplitAppearance() {
        val bubble = bubbleContainer ?: return
        val sizePx = if (isSplitScreenMode) dpToPx(42) else dpToPx(52)
        val lp = bubble.layoutParams as? FrameLayout.LayoutParams ?: FrameLayout.LayoutParams(sizePx, sizePx)
        lp.width = sizePx
        lp.height = sizePx
        bubble.layoutParams = lp
        bubble.alpha = if (isSplitScreenMode) 0.85f else 0.94f
        tvBubbleIcon?.textSize = if (isSplitScreenMode) 16f else 20f
        tvBubbleBadge?.visibility = if (isSplitScreenMode && currentOffer == null) View.GONE else View.VISIBLE
    }

    private fun applyCompactHudLayoutState() {
        val hud = hudContainer ?: return
        val screenWidth = context.resources.displayMetrics.widthPixels
        val compactW = minOf(dpToPx(256), (screenWidth - dpToPx(24)).coerceAtLeast(dpToPx(216)))
        val lp = hud.layoutParams as? FrameLayout.LayoutParams
        if (lp != null) {
            lp.width = compactW
            hud.layoutParams = lp
        }
        hud.setPadding(dpToPx(10), dpToPx(8), dpToPx(10), dpToPx(8))
        hud.alpha = if (isSplitScreenMode) 0.93f else 0.96f
        // Mantém o card flutuante enxuto e leve (sem empilhar blocos enormes sobre a tela)
        tvHudSubstatus?.visibility = View.GONE
        tvOfferAddresses?.visibility = View.GONE
        haversineBox?.visibility = View.GONE
        offerVoiceRow?.visibility = View.GONE
        btnSplitOffer?.visibility = View.GONE
    }

    private fun applyCompactSplitLayoutState() {
        applyCompactHudLayoutState()
        dualRouteBox?.visibility = View.GONE
    }

    private fun restoreNormalHudLayoutState() {
        applyCompactHudLayoutState()
    }

    private fun centerAndClampExpandedHud() {
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics
        val hudW = hudContainer?.layoutParams?.width ?: dpToPx(256)
        val margin = dpToPx(10)
        params.x = ((metrics.widthPixels - hudW) / 2).coerceAtLeast(margin)
        params.y = params.y.coerceIn(dpToPx(32), (metrics.heightPixels - dpToPx(280)).coerceAtLeast(dpToPx(32)))
        updateLayoutSafe(params)
    }

    private fun positionCompactHudSafely() {
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics
        val hudW = hudContainer?.layoutParams?.width ?: dpToPx(256)
        params.x = ((metrics.widthPixels - hudW) / 2).coerceAtLeast(dpToPx(10))
        val safeTopY = dpToPx(28)
        val dividerAnchorY = (splitDividerY ?: (metrics.heightPixels / 2)) - dpToPx(76)
        params.y = dividerAnchorY.coerceIn(safeTopY, (metrics.heightPixels - dpToPx(220)).coerceAtLeast(safeTopY))
        updateLayoutSafe(params)
    }

    private fun keepExpandedHudInsideScreen() {
        if (!isExpanded) return
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics
        val hudW = hudContainer?.width?.takeIf { it > 0 } ?: hudContainer?.layoutParams?.width ?: dpToPx(256)
        val hudH = hudContainer?.height?.takeIf { it > 0 } ?: dpToPx(220)
        val margin = dpToPx(8)
        val maxX = (metrics.widthPixels - hudW - margin).coerceAtLeast(margin)
        val maxY = (metrics.heightPixels - hudH - dpToPx(40)).coerceAtLeast(margin)
        params.x = params.x.coerceIn(margin, maxX)
        params.y = params.y.coerceIn(margin, maxY)
        updateLayoutSafe(params)
    }

    private fun dockBubbleForSplit(params: WindowManager.LayoutParams) {
        val metrics = context.resources.displayMetrics
        val bubbleSize = dpToPx(42)
        val edgePadding = dpToPx(4)
        val divY = splitDividerY ?: (metrics.heightPixels / 2)
        params.y = (divY - bubbleSize / 2).coerceIn(dpToPx(40), (metrics.heightPixels - bubbleSize - dpToPx(48)).coerceAtLeast(dpToPx(40)))
        val targetX = if (params.x + (bubbleSize / 2) < metrics.widthPixels / 2) {
            edgePadding
        } else {
            (metrics.widthPixels - bubbleSize - edgePadding).coerceAtLeast(edgePadding)
        }
        currentSnapAnimator?.cancel()
        params.x = targetX
        updateLayoutSafe(params)
    }

    private fun snapBubbleToEdge(params: WindowManager.LayoutParams) {
        if (isExpanded) return
        val displayMetrics = context.resources.displayMetrics
        val screenWidth = displayMetrics.widthPixels
        val bubbleWidth = if (isSplitScreenMode) dpToPx(42) else dpToPx(52)
        val edgePadding = if (isSplitScreenMode) dpToPx(4) else dpToPx(8)

        val targetX = if (params.x + (bubbleWidth / 2) < screenWidth / 2) {
            edgePadding
        } else {
            (screenWidth - bubbleWidth - edgePadding).coerceAtLeast(edgePadding)
        }

        currentSnapAnimator?.cancel()
        val animator = ValueAnimator.ofInt(params.x, targetX)
        animator.duration = 180
        animator.addUpdateListener { va ->
            if (isExpanded) {
                va.cancel()
                return@addUpdateListener
            }
            params.x = va.animatedValue as Int
            updateLayoutSafe(params)
        }
        currentSnapAnimator = animator
        animator.start()
    }

    private fun updateLayoutSafe(params: WindowManager.LayoutParams) {
        overlayRootView?.let { root ->
            if (root.isAttachedToWindow) {
                try {
                    windowManager.updateViewLayout(root, params)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }
    }

    /** Piso minimo real do usuario (mesma fonte do "minimo R$/km" da tela de Mesclagens). */
    private fun realFloorLabel(): String =
        String.format(Locale("pt", "BR"), "R$ %.2f/km",
            SmartMergeIntelligenceManager.prefsState.value.mergeOnlyMinRatePerKm)

    /** Faixa de sanidade do R$/km exibido: fora dela, nao ha veredito numerico (item 2). */
    private fun isSaneGrossPerKm(v: Double): Boolean =
        v.isFinite() && v > 0.0 && v <= MAX_SANE_GROSS_PER_KM

    private fun applyStatusToViews() {
        val alertColor = when (currentStatus.alertLevel) {
            JarvisOverlayStatus.AlertLevel.NORMAL -> Color.parseColor("#00E676")
            JarvisOverlayStatus.AlertLevel.OPPORTUNITY -> Color.parseColor("#00E5FF")
            JarvisOverlayStatus.AlertLevel.WARNING -> Color.parseColor("#FF5252")
        }

        ivBubblePulse?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(alertColor)
        }

        tvBubbleBadge?.apply {
            text = if (currentOffer != null) {
                if (currentOffer!!.isGoodDeal) "BOA" else "RUIM"
            } else {
                "RADAR"
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(9).toFloat()
                setColor(alertColor)
            }
        }

        tvHudTitle?.text = currentStatus.headline
        tvHudSubstatus?.apply {
            text = "● ${currentStatus.activeApp}"
            setTextColor(alertColor)
        }
        // PISO MINIMO mostra o piso real configurado pelo usuario (SmartMerge),
        // nunca o texto livre de status (comandos de voz gravavam palavras aqui).
        tvHudProfit?.text = realFloorLabel()
        tvHudBlitz?.apply {
            text = currentStatus.blitzAlert
            val isDanger = currentStatus.blitzAlert.contains("Blitz", ignoreCase = true) ||
                           currentStatus.blitzAlert.contains("Perigo", ignoreCase = true) ||
                           currentStatus.blitzAlert.contains("Atenção", ignoreCase = true)
            setTextColor(if (isDanger) Color.parseColor("#FF5252") else Color.parseColor("#81C784"))
        }

        if (currentOffer == null) {
            offerCardBox?.visibility = View.GONE
            defaultMetricsBox?.visibility = View.VISIBLE
        }
    }

    /**
     * Aplica os dados da oferta ativa no Card Flutuante Compacto
     */
    private fun applyOfferToViews(offer: FloatingTacticalOffer) {
        offerCardBox?.visibility = View.VISIBLE
        defaultMetricsBox?.visibility = View.GONE

        // 1. Tag do App
        val (appColor, appName) = when (offer.appName.lowercase()) {
            "uber" -> Pair(Color.parseColor("#000000"), "Uber")
            "99", "99 moto", "99moto" -> Pair(Color.parseColor("#FFB300"), "99 Moto")
            else -> Pair(Color.parseColor("#F25C5C"), "iFood")
        }
        tvOfferAppTag?.apply {
            text = appName
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(6).toFloat()
                setColor(appColor)
            }
        }

        // 2. Cálculo em Tempo Real de Rentabilidade e Combustível via RealTimeProfitEngine
        val metrics = RealTimeProfitEngine.calculateTripMetrics(
            fareValue = offer.value,
            distanceKm = offer.distanceKm
        )

        val profitColor = Color.parseColor(metrics.thresholdLevel.colorHex)
        val profitBgColor = Color.parseColor(metrics.thresholdLevel.bgHex)

        tvOfferProfitMain?.apply {
            text = if (isSaneGrossPerKm(metrics.grossPricePerKm)) {
                metrics.thresholdLabel
            } else {
                // Sem veredito por km fora da faixa de sanidade: mostra os fatos da oferta.
                "R$ %.2f • %.1f km".format(offer.value, offer.distanceKm)
            }
            setTextColor(profitColor)
        }
        // Segundo nivel: somente o desvio em metros da mesclagem (B4). Sem
        // desvio, o segundo nivel some — o veredito principal fica sozinho.
        tvOfferProfitSub?.apply {
            if (offer.haversineDeviationMeters > 0) {
                text = "desvio de +%d m".format(offer.haversineDeviationMeters)
                visibility = View.VISIBLE
            } else {
                text = ""
                visibility = View.GONE
            }
            setTextColor(Color.parseColor("#CFD8DC"))
        }

        (tvOfferProfitMain?.parent as? LinearLayout)?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(10).toFloat()
            setColor(profitBgColor)
            setStroke(dpToPx(1.5f), profitColor)
        }

        // 3. Métricas Compactas (Tarifa Bruta, Lucro Líquido, Distância)
        val estMinutes = (offer.distanceKm * 3.2).toInt().coerceAtLeast(6)
        tvOfferMetrics?.text = "💰 R$ %.2f (Líq %s) • %.1f km • %d min".format(
            offer.value,
            metrics.formattedNetProfit,
            offer.distanceKm,
            estMinutes
        )
        tvOfferAddresses?.visibility = View.GONE

        // 4. Indicador Compacto de Mesclagem Compatível (sem jargão técnico)
        if (offer.hasDualRoute && !isSplitScreenMode) {
            dualRouteBox?.visibility = View.VISIBLE
            // O desvio em metros vive so no segundo nivel do veredito (tvProfitSub);
            // aqui fica apenas o fato da mesclagem, sem numero concorrente.
            tvDualRouteText?.text = "MESCLAGEM: +R$ %.2f c/ %s".format(offer.dualRouteExtraGain, offer.dualRouteAppName)
        } else {
            dualRouteBox?.visibility = View.GONE
        }

        haversineBox?.visibility = View.GONE

        // Atualiza a bolha quando minimizada com contraste garantido.
        // Fora da faixa de sanidade (ex.: distancia lida de 0,1 km gerando R$ 250/km),
        // o selo mostra o veredito BOA/RUIM em vez do numero absurdo.
        tvBubbleBadge?.apply {
            text = if (isSaneGrossPerKm(metrics.grossPricePerKm)) {
                "R$ %.1f/k".format(metrics.grossPricePerKm)
            } else if (offer.isGoodDeal) {
                "BOA"
            } else {
                "RUIM"
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(9).toFloat()
                setColor(profitColor)
            }
            setTextColor(if (metrics.thresholdLevel == ProfitThresholdLevel.HIGH_PROFIT) Color.BLACK else Color.WHITE)
        }

        ivBubblePulse?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(profitColor)
        }

        // Combo de mesclagem: o botão principal do HUD vira "VER MESCLAGEM".
        btnAcceptRide?.text = if (offer.mergeComboId != null) "VER MESCLAGEM" else "ACEITAR"
    }

    /** Deep link da bolha para o cartão de decisão de um combo específico. */
    private fun openMergeCard(comboId: String) {
        try {
            val link = MergeDeepLink(comboId, MergeDeepLinkAction.OPEN_CARD)
            val intent = Intent(context, MainActivity::class.java).apply {
                action = MergeDeepLinkParser.actionFor(link)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MergeAlertContract.EXTRA_COMBO_ID, comboId)
            }
            context.startActivity(intent)
            setExpandedState(false)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun openJarvisMainActivity() {
        try {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            context.resources.displayMetrics
        ).toInt()
    }

    private fun Int.spToSp(): Float {
        return this.toFloat()
    }
}
