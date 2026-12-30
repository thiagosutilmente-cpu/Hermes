package com.example

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.merge.packageshadow.PackageShadowDiaryEventFactory
import com.example.merge.packageshadow.PackageShadowResult
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.example.merge.ListScreenRead99
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Última tela lida: só memória, teto de textos/tamanho; nunca vai para disco. */
object LastScreenReadHolder {
    @Volatile
    var current: LastScreenRead? = null
        private set

    fun update(packageName: String, appName: String, texts: List<String>) {
        val capped = texts.take(120).map { it.take(200) }
        current = LastScreenRead(packageName, appName, capped, System.currentTimeMillis())
    }

    fun clear() {
        current = null
    }
}

/**
 * Diário técnico em operação: persiste o [TechDiaryCore] em arquivo privado do app
 * (sobrevive a reinício, com rotação) e envia lotes ao backend quando há conta logada.
 * Falha de rede NUNCA apaga evento local: o lote fica e tenta de novo depois.
 * Todos os métodos de registro são seguros antes do [start] (ficam em memória).
 */
object TechDiary {
    private const val BASE = "https://radar.coreclube333.com"
    private const val FILE_NAME = "tech_diary.jsonl"
    private const val PREFS = "tech_diary_prefs"
    private const val K_LAST_SENT_ID = "last_sent_event_id"
    private const val THROTTLE_MS = 30_000L

    val core = TechDiaryCore()

    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "tech-diary").apply { isDaemon = true }
    }
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .build()

    @Volatile private var started = false
    @Volatile private var flushScheduled = false
    @Volatile private var flushFailures = 0
    @Volatile private var retryScheduled = false
    private lateinit var appCtx: Context
    private lateinit var prefs: SharedPreferences
    @Volatile private var appVersion: String = ""

    fun start(context: Context) {
        if (started) return
        started = true
        appCtx = context.applicationContext
        prefs = appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        appVersion = try {
            appCtx.packageManager.getPackageInfo(appCtx.packageName, 0).versionName ?: ""
        } catch (_: Exception) { "" }
        try {
            val f = File(appCtx.filesDir, FILE_NAME)
            if (f.exists()) core.loadFrom(f.readText())
        } catch (_: Exception) {}
        installUncaughtHandler()
        recordAppStarted()
        scheduleFlush(2_000)
        // Estado periodico do aparelho: garante evento (e tentativa de envio)
        // mesmo sem oferta/tela nova - e o servidor passa a enxergar os apps
        // monitorados e as permissoes de cada aparelho.
        executor.scheduleWithFixedDelay(
            { try { recordDeviceState() } catch (_: Throwable) {} },
            60, 30 * 60, TimeUnit.SECONDS
        )
    }

    /**
     * Identidade de envio: token de conta quando existe; senao, a identidade do
     * aparelho (fingerprint estavel + UID da sessao) - a mesma do trial/start.
     * Sem nenhuma das duas, DiaryIdentity.None (o lote fica local e tenta depois).
     * A leitura do fingerprint vem primeiro porque ela inicializa as prefs.
     */
    fun identityForUpload(): DiaryIdentity {
        if (!started) return DiaryIdentity.None
        val deviceId = try { SubscriptionManager.getStableDeviceFingerprint(appCtx) } catch (_: Throwable) { null }
        val token = try { SubscriptionManager.getAuthToken() } catch (_: Throwable) { null }
        val uid = try { Firebase.auth.currentUser?.uid } catch (_: Throwable) { null }
        return DiaryIdentityResolver.resolve(token, deviceId, uid)
    }

    /** Estado do aparelho em codigos/contadores (apps monitorados + permissoes). */
    fun recordDeviceState() {
        if (!started) return
        val detail = buildDeviceStateDetail(appCtx) ?: return
        throttled(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.DEVICE_STATE,
                marker = TechDiaryCodes.STATE_MARKER, detail = detail
            ),
            windowMs = 25 * 60_000L
        )
    }

    private fun buildDeviceStateDetail(context: Context): String? = try {
        val families = MonitoredApps.Family.values()
        val enabled = families.map { MonitoredApps.isEnabled(context, it) }
        val perm = readPermissionsChecklistStatus(context)
        DeviceStateEvent.detail(
            appsOn = enabled.count { it },
            appsAll = families.size,
            permOn = perm.grantedCount,
            permAll = perm.totalCount,
            essentialsReady = perm.essentialsReady,
            familiesMask = DeviceStateEvent.familiesMask(enabled)
        )
    } catch (_: Throwable) { null }

    fun snapshot(limit: Int): List<TechDiaryEvent> = core.snapshot(limit)

    // ------------------------- registros (hooks) -------------------------

    fun recordAppStarted() {
        add(TechDiaryEvent(newId(), now(), TechDiaryCodes.APP_STARTED, detail = appVersion.ifBlank { null }))
    }

    fun recordScreenExcluded(packageName: String, marker: String?) {
        throttled(
            TechDiaryEvent(newId(), now(), TechDiaryCodes.SCREEN_EXCLUDED, app = packageName, marker = marker)
        )
    }

    fun recordScreenNotIdentified(packageName: String, reason: String) {
        throttled(
            TechDiaryEvent(newId(), now(), TechDiaryCodes.SCREEN_NOT_IDENTIFIED, app = packageName, reason = reason)
        )
    }

    fun recordListScreen(packageName: String, kindName: String, rulesVersion: String) {
        // O marcador carrega TAMBÉM a versão da regra em uso nesta leitura
        // (3.2.5): é assim que o campo diz qual regra leu cada tela.
        // A versão vem da fachada do app lido (99 ou iFood, build 3.2.6).
        throttled(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.LIST_SCREEN_IDENTIFIED,
                app = packageName, marker = "$kindName $rulesVersion"
            )
        )
    }

    /** Lista identificada com ZERO cartões (estado vazio): leitura válida. */
    fun recordListScreenEmpty(packageName: String, kindName: String, rulesVersion: String) {
        throttled(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.LIST_SCREEN_EMPTY,
                app = packageName, marker = "$kindName $rulesVersion"
            )
        )
    }

    /** R1: qual modo de extração casou nesta leitura (filhos separados x nó mesclado). */
    fun recordListCardMode(packageName: String, modeMarker: String) {
        throttled(
            TechDiaryEvent(newId(), now(), TechDiaryCodes.LIST_CARD_MODE, app = packageName, marker = modeMarker),
            windowMs = 5_000
        )
    }

    /** Regra remota aplicada (ou "embutida", no kill switch/fallback). */
    fun recordRulesApplied(versionMarker: String) {
        add(TechDiaryEvent(newId(), now(), TechDiaryCodes.READER_RULES_APPLIED, marker = versionMarker))
    }

    /** Documento de regra remota rejeitado (só o motivo em código). */
    fun recordRulesRejected(reasonCode: String) {
        throttled(
            TechDiaryEvent(newId(), now(), TechDiaryCodes.READER_RULES_REJECTED, reason = reasonCode),
            windowMs = 60_000
        )
    }

    fun recordListObserved(obs: ListObservation) {
        throttled(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.LIST_OFFER_OBSERVED,
                app = obs.packageName, marker = obs.screenKind.name,
                valueBrl = obs.value, km = obs.distanceKm,
                storeName = obs.restaurantName
            ),
            windowMs = 5_000
        )
    }

    fun recordOfferDiscarded(offer: ScreenPoolOffer, reasonCode: String) {
        throttled(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.OFFER_DISCARDED,
                app = offer.packageName, reason = reasonCode,
                valueBrl = offer.value, km = offer.distanceKm,
                storeName = offer.restaurantName,
                zonePickup = ZoneCell.encode(offer.pickupLat, offer.pickupLng),
                zoneDropoff = ZoneCell.encode(offer.dropoffLat, offer.dropoffLng)
            )
        )
    }

    // ------------- schema propensity (§6.1): leituras, vereditos, desfechos -------------

    /** Elos de veredito já exibidos / já com desfecho nesta vida do processo. */
    private val shownVerdictLinks = HashSet<String>()
    private val outcomeVerdictLinks = HashSet<String>()

    /**
     * Leitura de oferta ADMITIDA no pool, com timestamp e células de coleta e
     * entrega (§6.1 item 1): junto das descartadas e expiradas, fecha o rastro
     * completo das leituras — inclusive as que o juiz nunca promoveu a combo.
     * A chave de throttle é local (nunca sai do aparelho) e segura repetições
     * da mesma leitura por 10 min.
     */
    fun recordOfferObserved(offer: ScreenPoolOffer) {
        val e = TechDiaryEvent(
            newId(), now(), TechDiaryCodes.OFFER_OBSERVED,
            app = offer.packageName,
            valueBrl = offer.value, km = offer.distanceKm,
            storeName = offer.restaurantName,
            zonePickup = ZoneCell.encode(offer.pickupLat, offer.pickupLng),
            zoneDropoff = ZoneCell.encode(offer.dropoffLat, offer.dropoffLng)
        )
        if (core.recordThrottled(
                e, 10 * 60_000L,
                keyOverride = "offer_observed|${offer.packageName}|${offer.restaurantName}|${offer.value}|${e.zonePickup}|${e.zoneDropoff}"
            )
        ) afterRecord()
    }

    /** Oferta que saiu do pool pela retenção (expirou sem virar combo nem aceite). */
    fun recordOfferExpired(offer: ScreenPoolOffer) {
        val e = TechDiaryEvent(
            newId(), now(), TechDiaryCodes.OFFER_EXPIRED,
            app = offer.packageName,
            valueBrl = offer.value, km = offer.distanceKm,
            storeName = offer.restaurantName,
            zonePickup = ZoneCell.encode(offer.pickupLat, offer.pickupLng),
            zoneDropoff = ZoneCell.encode(offer.dropoffLat, offer.dropoffLng)
        )
        if (core.recordThrottled(
                e, 10 * 60_000L,
                keyOverride = "offer_expired|${offer.packageName}|${offer.restaurantName}|${offer.value}|${e.zonePickup}|${e.zoneDropoff}"
            )
        ) afterRecord()
    }

    /**
     * Conselho EXIBIDO (§6.1 itens 2 e 3): o alerta proativo de mesclagem saiu
     * (voz + notificação). O evento carrega a propensity da decisão (score do
     * juiz normalizado), a margem calculada (lucro líquido previsto), os
     * limiares em vigor (detail) e o valor/km PREVISTOS — a metade "previsto"
     * do par previsto x realizado. Id determinístico: um exibido por combo,
     * com dedupe do servidor por id mesmo se o lote for reenviado.
     */
    fun recordVerdictShown(combo: MergedDeliveryCombo) {
        val link = DiaryLinkId.forCombo(combo.id)
        synchronized(shownVerdictLinks) { if (!shownVerdictLinks.add(link)) return }
        add(
            TechDiaryEvent(
                id = DiaryLinkId.shownEventId(link),
                tsMs = now(),
                code = TechDiaryCodes.VERDICT_SHOWN,
                app = combo.primaryOffer.packageName,
                valueBrl = combo.totalGrossRevenue,
                km = combo.combinedDistanceKm,
                zonePickup = ZoneCell.encode(combo.secondaryOffer.pickupLat, combo.secondaryOffer.pickupLng),
                zoneDropoff = ZoneCell.encode(combo.secondaryOffer.dropoffLat, combo.secondaryOffer.dropoffLng),
                propensity = JudgePropensity.propensityFromScore(combo.optimizationScore.toDouble()),
                marginBrl = combo.netProfit,
                detail = JudgePropensity.detail(combo.slaSafetyScore),
                refId = link
            )
        )
    }

    /** O conselho [link] chegou a ser exibido? (memória do processo ou fila persistida). */
    fun wasVerdictShown(link: String): Boolean {
        synchronized(shownVerdictLinks) { if (link in shownVerdictLinks) return true }
        val shownId = DiaryLinkId.shownEventId(link)
        return core.snapshot().any { it.id == shownId }
    }

    /**
     * Desfecho observável do conselho exibido (§6.1 item 3): aceite confirmado
     * pela coreografia, ignorado, expirado, oferta encerrada, substituído ou
     * cancelado — ligado ao exibido pelo mesmo ref_id. Sem exibido, não há
     * desfecho (conselho que nunca foi exibido fica fora deste rastro).
     */
    fun recordVerdictOutcome(link: String, outcomeCode: String) {
        if (!wasVerdictShown(link)) return
        synchronized(outcomeVerdictLinks) { if (!outcomeVerdictLinks.add(link)) return }
        add(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.VERDICT_OUTCOME,
                reason = outcomeCode, refId = link
            )
        )
    }

    /** Aprendizado em sombra: transicao de estado de um ponto (sem nome/endereco/coordenada). */
    fun recordLearnPointState(app: String, zoneKey: String, keyHash: String, reasonCode: String,
                              confirmations: Int, distinctDays: Int, dispersionM: Double) {
        add(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.LEARN_POINT_STATE,
                app = app, reason = reasonCode, zonePickup = zoneKey, refId = keyHash,
                confirmations = confirmations, distinctDays = distinctDays, dispersionM = dispersionM
            )
        )
    }

    /** Aprendizado em sombra: amostra de erro (m) do ponto consolidado antes da atualizacao. */
    fun recordLearnShadowCheck(app: String, zoneKey: String, keyHash: String, shadowErrM: Double,
                               confirmationsBefore: Int, dispersionBeforeM: Double) {
        add(
            TechDiaryEvent(
                newId(), now(), TechDiaryCodes.LEARN_SHADOW_CHECK,
                app = app, zonePickup = zoneKey, refId = keyHash,
                confirmations = confirmationsBefore, dispersionM = dispersionBeforeM, shadowErrM = shadowErrM
            )
        )
    }

    /** Trilha de pacotes em sombra: julgamento registrado SO como codigos/numeros; nada vai a tela. */
    fun recordPackageShadow(anchorApp: String, result: PackageShadowResult) {
        try {
            add(PackageShadowDiaryEventFactory.eventFor(newId(), now(), anchorApp, result))
        } catch (_: Throwable) {}
    }

    fun recordError(component: String, throwable: Throwable) {
        try {
            throttled(
                TechDiaryEvent(
                    newId(), now(), TechDiaryCodes.APP_ERROR,
                    marker = component, detail = throwable.javaClass.name
                ),
                windowMs = 10_000
            )
        } catch (_: Throwable) {}
    }

    // ------------------------- núcleo -------------------------

    private fun newId(): String = UUID.randomUUID().toString()
    private fun now(): Long = System.currentTimeMillis()

    private fun add(e: TechDiaryEvent) {
        if (core.add(e)) afterRecord()
    }

    private fun throttled(e: TechDiaryEvent, windowMs: Long = THROTTLE_MS) {
        if (core.recordThrottled(e, windowMs)) afterRecord()
    }

    private fun afterRecord() {
        if (!started) return
        persistAsync()
        scheduleFlush(20_000)
    }

    private fun persistAsync() {
        executor.execute { persistNow() }
    }

    private fun persistNow() {
        if (!started) return
        try {
            val dir = appCtx.filesDir
            val tmp = File(dir, "$FILE_NAME.tmp")
            tmp.writeText(core.serialize())
            tmp.renameTo(File(dir, FILE_NAME))
        } catch (_: Exception) {}
    }

    private fun installUncaughtHandler() {
        try {
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                try {
                    core.add(
                        TechDiaryEvent(
                            newId(), now(), TechDiaryCodes.APP_ERROR,
                            marker = "uncaught", detail = error.javaClass.name
                        )
                    )
                    persistNow()
                } catch (_: Throwable) {}
                previous?.uncaughtException(thread, error)
            }
        } catch (_: Throwable) {}
    }

    private fun scheduleFlush(delayMs: Long) {
        if (!started || flushScheduled) return
        flushScheduled = true
        executor.schedule({ flushScheduled = false; flushNow() }, delayMs, TimeUnit.MILLISECONDS)
    }

    /**
     * Envia os eventos ainda não confirmados pelo servidor.
     * Identidade: token de conta OU identidade do aparelho (trial/gratis).
     * Falha (sem identidade, sem rede ou HTTP fora de 2xx): o watermark nao anda,
     * nada se perde e um retry com backoff e agendado. Antes desta correcao a
     * falha era engolida e o lote so tentava de novo se um evento novo chegasse -
     * e sem token de conta o envio nem era tentado (diario morto em trial).
     */
    private fun flushNow() {
        if (!started) return
        val identity = identityForUpload()
        if (identity is DiaryIdentity.None) {
            onFlushFailed()
            return
        }
        val all = core.snapshot()
        if (all.isEmpty()) {
            flushFailures = 0
            return
        }
        val pending = DiaryBatch.pending(all, prefs.getString(K_LAST_SENT_ID, null))
        if (pending.isEmpty()) {
            flushFailures = 0
            return
        }
        val eventsJson = pending.mapNotNull { it.toJsonOrNull() }
        if (eventsJson.isEmpty()) {
            // Eventos que jamais serializam nao podem travar a fila para sempre.
            prefs.edit().putString(K_LAST_SENT_ID, pending.last().id).apply()
            flushFailures = 0
            return
        }
        val body = DiaryBatch.buildJson(
            appVersion, Build.VERSION.SDK_INT, Build.VERSION.RELEASE ?: "", eventsJson, identity
        )
        val code = try {
            val builder = Request.Builder()
                .url("$BASE/api/v1/tech-diary/events")
                .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (identity is DiaryIdentity.Bearer) {
                builder.header("Authorization", "Bearer ${identity.token}")
            }
            http.newCall(builder.build()).execute().use { it.code }
        } catch (_: Exception) { null }
        if (code != null && code in 200..299) {
            prefs.edit().putString(K_LAST_SENT_ID, pending.last().id).apply()
            flushFailures = 0
        } else {
            onFlushFailed()
        }
    }

    /** Agenda o retry do envio com backoff (30s -> 30min). Um por vez. */
    private fun onFlushFailed() {
        if (!started) return
        flushFailures++
        if (retryScheduled) return
        retryScheduled = true
        executor.schedule(
            { retryScheduled = false; flushNow() },
            DiaryBackoff.delayMs(flushFailures - 1),
            TimeUnit.MILLISECONDS
        )
    }
}

/** Envio do relatório do usuário ao backend; devolve o ID criado no servidor. */
object ProblemReportSender {
    private const val BASE = "https://radar.coreclube333.com"
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "problem-report").apply { isDaemon = true }
    }
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun send(packageJson: String, callback: (Result<Int>) -> Unit) {
        executor.execute {
            val result: Result<Int> = try {
                val identity = TechDiary.identityForUpload()
                if (identity is DiaryIdentity.None) throw IllegalStateException("sem sessao")
                val builder = Request.Builder().url("$BASE/api/v1/problem-reports")
                val bodyJson = if (identity is DiaryIdentity.Device) {
                    // Sem token de conta: a identidade do aparelho vai no corpo.
                    org.json.JSONObject(packageJson)
                        .put("device_id", identity.deviceId)
                        .put("user_uid", identity.userUid)
                        .toString()
                } else {
                    builder.header("Authorization", "Bearer ${(identity as DiaryIdentity.Bearer).token}")
                    packageJson
                }
                val req = builder
                    .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val bodyText = resp.body?.string() ?: ""
                    if (resp.code !in 200..299) throw IllegalStateException("http_${resp.code}")
                    val id = Regex("\"id\"\\s*:\\s*(\\d+)").find(bodyText)?.groupValues?.get(1)?.toIntOrNull()
                        ?: throw IllegalStateException("sem_id")
                    Result.success(id)
                }
            } catch (e: Exception) {
                Result.failure(e)
            }
            mainHandler.post { callback(result) }
        }
    }
}

private fun buildProblemReportPackage(context: Context): ProblemReportPackage {
    val status = try { readPermissionsChecklistStatus(context) } catch (_: Throwable) { null }
    val titles = mapOf(
        ChecklistPermissionId.LOCATION to "Localização",
        ChecklistPermissionId.POST_NOTIFICATIONS to "Notificações",
        ChecklistPermissionId.MICROPHONE to "Microfone",
        ChecklistPermissionId.NEARBY_DEVICES to "Dispositivos por perto",
        ChecklistPermissionId.ACCESSIBILITY to "Leitura de telas",
        ChecklistPermissionId.NOTIFICATION_LISTENER to "Acesso às notificações",
        ChecklistPermissionId.OVERLAY to "Bolha sobre outros apps"
    )
    val items: Map<String, Boolean> = status?.states
        ?.mapKeys { (id, _) -> titles[id] ?: id.name }
        ?.mapValues { (_, state) -> state == ChecklistItemState.GRANTED }
        ?: emptyMap()
    return ProblemReportBuilder.build(
        diaryEvents = TechDiary.snapshot(100),
        lastRead = LastScreenReadHolder.current,
        permissions = PermissionsSnapshot(items, status?.essentialsReady ?: false),
        appVersion = BuildConfig.VERSION_NAME,
        androidRelease = Build.VERSION.RELEASE ?: "",
        androidSdk = Build.VERSION.SDK_INT,
        generatedAtMs = System.currentTimeMillis()
    )
}

/**
 * Botão "Reportar um problema": monta o retrato do momento SÓ sob o toque do usuário,
 * mostra ANTES o que será enviado e, se o servidor falhar, oferece o mesmo pacote
 * pelo e-mail de suporte.
 */
@Composable
fun ProblemReportButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val palette = LocalCockpitPalette.current
    var showPreview by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var resultId by remember { mutableStateOf<Int?>(null) }
    var sendFailed by remember { mutableStateOf(false) }
    var pendingPackage by remember { mutableStateOf<ProblemReportPackage?>(null) }

    OutlinedButton(
        onClick = {
            resultId = null
            sendFailed = false
            pendingPackage = buildProblemReportPackage(context)
            showPreview = true
        },
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("report_problem_button")
    ) {
        Text(
            text = "Reportar um problema",
            fontFamily = PlusJakartaFontFamily,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 13.5.sp
        )
    }

    if (showPreview) {
        val pkg = pendingPackage
        AlertDialog(
            onDismissRequest = { if (!sending) showPreview = false },
            title = {
                Text(
                    text = when {
                        resultId != null -> "Relatório enviado"
                        sendFailed -> "Não consegui enviar pelo servidor"
                        else -> "Reportar um problema"
                    },
                    fontFamily = PlusJakartaFontFamily,
                    fontWeight = FontWeight.ExtraBold
                )
            },
            text = {
                Text(
                    text = when {
                        resultId != null ->
                            "Recebido. Código do relatório: #$resultId\n\nCite esse código ao falar com o suporte — é com ele que a equipe encontra o seu caso."
                        sendFailed ->
                            "A conexão com o servidor falhou e nada foi enviado. Você pode mandar o mesmo pacote pelo seu e-mail para coreclube333@gmail.com."
                        sending -> "Enviando o relatório..."
                        else -> "Isto é o que será enviado, vinculado à sua conta:\n\n" +
                            (pkg?.summaryLines?.joinToString("\n") { "• $it" } ?: "")
                    },
                    fontFamily = PlusJakartaFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            dismissButton = {
                TextButton(
                    onClick = { showPreview = false },
                    enabled = !sending
                ) { Text(if (resultId != null || sendFailed) "Fechar" else "Cancelar") }
            },
            confirmButton = {
                when {
                    resultId != null -> {}
                    sendFailed -> {
                        Button(
                            onClick = {
                                val p = pendingPackage
                                if (p != null) {
                                    val intent = Intent(Intent.ACTION_SENDTO).apply {
                                        data = Uri.parse("mailto:coreclube333@gmail.com")
                                        putExtra(Intent.EXTRA_SUBJECT, "Radar Coordinator — relatório de problema")
                                        putExtra(Intent.EXTRA_TEXT, p.plainText.take(30_000))
                                    }
                                    try {
                                        context.startActivity(intent)
                                        showPreview = false
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "Nenhum app de e-mail encontrado.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.emerald,
                                contentColor = palette.onPrimaryAction
                            )
                        ) { Text("Enviar por e-mail", fontFamily = PlusJakartaFontFamily, fontWeight = FontWeight.ExtraBold) }
                    }
                    else -> {
                        Button(
                            onClick = {
                                val p = pendingPackage ?: return@Button
                                sending = true
                                ProblemReportSender.send(p.json) { result ->
                                    sending = false
                                    result.fold(
                                        onSuccess = { id -> resultId = id },
                                        onFailure = { sendFailed = true }
                                    )
                                }
                            },
                            enabled = !sending && pkg != null,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.emerald,
                                contentColor = palette.onPrimaryAction
                            )
                        ) { Text("Enviar relatório", fontFamily = PlusJakartaFontFamily, fontWeight = FontWeight.ExtraBold) }
                    }
                }
            }
        )
    }
}
