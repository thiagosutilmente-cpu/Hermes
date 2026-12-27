package com.example

import com.example.merge.BrazilianStreetAddress
import java.util.Locale

/**
 * Diário técnico do Radar (Fase 2 do build 3.2.4) — PRIVACIDADE POR DESENHO.
 *
 * O fluxo AUTOMÁTICO só carrega códigos, motivos, contadores e números (valor/km):
 * NADA de endereços, nomes de estabelecimentos ou conteúdo de telas dos outros apps.
 * A garantia é estrutural, não promessa: [TechDiaryEvent.toJsonOrNull] valida cada
 * campo contra padrões fechados e DESCARTA o evento inteiro se qualquer campo não
 * couber (endereço tem vírgula, espaços e sequência longa de dígitos — não passa).
 *
 * Os textos de tela só existem no pacote do botão "Reportar um problema"
 * ([ProblemReportBuilder]), montado exclusivamente sob ação do usuário.
 *
 * Este arquivo é puro (sem Android) para ser testável em JVM.
 */

object TechDiaryCodes {
    const val SCREEN_NOT_IDENTIFIED = "screen_not_identified"
    const val SCREEN_EXCLUDED = "screen_excluded"
    const val LIST_SCREEN_IDENTIFIED = "list_screen_identified"
    const val LIST_SCREEN_EMPTY = "list_screen_empty"
    const val LIST_OFFER_OBSERVED = "list_offer_observed"
    const val OFFER_DISCARDED = "offer_discarded"
    const val APP_ERROR = "app_error"
    const val APP_STARTED = "app_started"
    // Correcao de 27/12/2026: estado periodico do aparelho (so codigos/contadores).
    const val DEVICE_STATE = "device_state"
    const val STATE_MARKER = "estado_periodico"
    // Build 3.2.5: modo do cartão de lista (R1) e ciclo de vida das regras remotas.
    const val LIST_CARD_MODE = "list_card_mode"
    const val READER_RULES_APPLIED = "reader_rules_applied"
    const val READER_RULES_REJECTED = "reader_rules_rejected"

    // Motivos de descarte de oferta (códigos, nunca texto livre).
    const val REASON_PICKUP_NOT_FULL = "coleta_sem_endereco_completo"
    const val REASON_DROPOFF_NOT_FULL = "entrega_sem_endereco_completo"
    const val REASON_GEOCODE_PICKUP = "geocodificacao_falhou_coleta"
    const val REASON_GEOCODE_DROPOFF = "geocodificacao_falhou_entrega"
    const val REASON_INVALID_COORDS = "coordenada_resolvida_invalida"
    const val REASON_NO_POSITIVE_MARKER = "sem_marcador_positivo"
    const val REASON_CARDS_WITHOUT_GATE = "cartoes_sem_portao"
    // Motivos de rejeição de regra remota (3.2.5).
    const val REASON_RULES_SCHEMA = "esquema_invalido"
    const val REASON_RULES_RESPONSE = "resposta_invalida"
}

data class TechDiaryEvent(
    val id: String,
    val tsMs: Long,
    val code: String,
    val app: String? = null,
    val reason: String? = null,
    val marker: String? = null,
    val detail: String? = null,
    val valueBrl: Double? = null,
    val km: Double? = null
) {
    companion object {
        private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9\\-]{0,63}$")
        private val CODE = Regex("^[a-z0-9_]{1,48}$")
        private val APP = Regex("^[a-z0-9][a-z0-9._\\-]{0,79}$")
        private val REASON = Regex("^[a-z0-9_]{1,64}$")
        private val MARKER_CHARS = Regex("^[A-Za-zÀ-ÿ0-9][A-Za-zÀ-ÿ0-9 _\\-]{0,47}$")
        private val LONG_DIGITS = Regex("\\d{3,}")
        private val DETAIL = Regex("^[A-Za-z0-9_.$:]{1,120}$")

        /** Marcador só é código/frase conhecida: sem vírgula, sem R$, sem sequência longa de dígitos, sem cara de endereço. */
        fun isSafeMarker(m: String): Boolean {
            if (m.length > 48 || !MARKER_CHARS.matches(m)) return false
            if (m.contains(',') || m.contains("R$", ignoreCase = true)) return false
            if (LONG_DIGITS.containsMatchIn(m)) return false
            if (BrazilianStreetAddress.isFullAddress(m)) return false
            return true
        }

        fun esc(s: String): String = buildString {
            for (c in s) {
                when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (c.code < 0x20) append(String.format(Locale.US, "\\u%04x", c.code)) else append(c)
                }
            }
        }
    }

    /** JSON do evento; null se QUALQUER campo sair do contrato (o evento é descartado, nunca "meio limpo"). */
    fun toJsonOrNull(): String? {
        if (!ID.matches(id) || tsMs <= 0 || !CODE.matches(code)) return null
        if (app != null && !APP.matches(app)) return null
        if (reason != null && !REASON.matches(reason)) return null
        if (marker != null && !isSafeMarker(marker)) return null
        if (detail != null && !DETAIL.matches(detail)) return null
        val v = valueBrl?.takeIf { it.isFinite() && it in 0.0..5000.0 }
        if (valueBrl != null && v == null) return null
        val k = km?.takeIf { it.isFinite() && it in 0.0..500.0 }
        if (km != null && k == null) return null
        val parts = mutableListOf(
            "\"id\":\"${esc(id)}\"",
            "\"ts_ms\":$tsMs",
            "\"code\":\"${esc(code)}\""
        )
        app?.let { parts += "\"app\":\"${esc(it)}\"" }
        reason?.let { parts += "\"reason\":\"${esc(it)}\"" }
        marker?.let { parts += "\"marker\":\"${esc(it)}\"" }
        detail?.let { parts += "\"detail\":\"${esc(it)}\"" }
        v?.let { parts += "\"value_brl\":${String.format(Locale.US, "%.2f", it)}" }
        k?.let { parts += "\"km\":${String.format(Locale.US, "%.1f", it)}" }
        return "{" + parts.joinToString(",") + "}"
    }
}

/**
 * Núcleo do diário: fila com teto de eventos E de bytes, rotação (sai o mais antigo),
 * throttle por chave e serialização JSONL para persistir em arquivo privado do app.
 */
class TechDiaryCore(
    private val maxEvents: Int = 400,
    private val maxSerializedBytes: Int = 256 * 1024
) {
    private val events = ArrayDeque<TechDiaryEvent>()
    private val throttleLast = HashMap<String, Long>()

    @Synchronized
    fun add(e: TechDiaryEvent): Boolean {
        if (e.toJsonOrNull() == null) return false
        events.addLast(e)
        trim()
        return true
    }

    /** Igual ao [add], mas suprime repetições da mesma chave (código+app+motivo+marcador) dentro da janela. */
    @Synchronized
    fun recordThrottled(e: TechDiaryEvent, windowMs: Long): Boolean {
        val key = "${e.code}|${e.app}|${e.reason}|${e.marker}"
        val last = throttleLast[key]
        if (last != null && e.tsMs - last < windowMs) return false
        if (!add(e)) return false
        throttleLast[key] = e.tsMs
        return true
    }

    @Synchronized
    fun snapshot(limit: Int = Int.MAX_VALUE): List<TechDiaryEvent> =
        if (events.size <= limit) events.toList() else events.takeLast(limit)

    @Synchronized
    fun size(): Int = events.size

    @Synchronized
    fun countsByCode(): Map<String, Int> = events.groupingBy { it.code }.eachCount()

    @Synchronized
    fun serialize(): String = events.mapNotNull { it.toJsonOrNull() }.joinToString("\n")

    /** Recarrega eventos serializados (sobrevive a reinício do app). Devolve quantos voltaram. */
    @Synchronized
    fun loadFrom(text: String): Int {
        var loaded = 0
        for (line in text.lineSequence()) {
            val e = parseLine(line.trim()) ?: continue
            if (e.toJsonOrNull() == null) continue
            events.addLast(e)
            loaded++
        }
        trim()
        return loaded
    }

    @Synchronized
    fun clear() {
        events.clear()
        throttleLast.clear()
    }

    private fun trim() {
        while (events.size > maxEvents) events.removeFirst()
        while (events.size > 1 && serialize().toByteArray(Charsets.UTF_8).size > maxSerializedBytes) {
            events.removeFirst()
        }
    }

    private fun parseLine(line: String): TechDiaryEvent? {
        if (!line.startsWith("{")) return null
        fun strField(name: String): String? =
            Regex("\"$name\"\\s*:\\s*\"([^\"]*)\"").find(line)?.groupValues?.get(1)
        fun numField(name: String): String? =
            Regex("\"$name\"\\s*:\\s*([0-9]+(?:\\.[0-9]+)?)").find(line)?.groupValues?.get(1)
        val id = strField("id") ?: return null
        val ts = numField("ts_ms")?.toLongOrNull() ?: return null
        val code = strField("code") ?: return null
        return TechDiaryEvent(
            id = id,
            tsMs = ts,
            code = code,
            app = strField("app"),
            reason = strField("reason"),
            marker = strField("marker"),
            detail = strField("detail"),
            valueBrl = numField("value_brl")?.toDoubleOrNull(),
            km = numField("km")?.toDoubleOrNull()
        )
    }
}

/** Última tela lida pelo Radar — SÓ em memória; só sai do aparelho dentro do relatório que o usuário manda. */
data class LastScreenRead(
    val packageName: String,
    val appName: String,
    val texts: List<String>,
    val tsMs: Long
)

/** Fotografia das permissões para o relatório (nomes legíveis -> ativa?). */
data class PermissionsSnapshot(
    val items: Map<String, Boolean>,
    val essentialsReady: Boolean
)

data class ProblemReportPackage(
    val json: String,
    val plainText: String,
    val summaryLines: List<String>
)

/**
 * Monta o pacote do botão "Reportar um problema". É a ÚNICA rota em que textos de
 * tela saem do aparelho — e só é chamada a partir do toque do usuário, com a prévia
 * ([ProblemReportPackage.summaryLines]) mostrada antes da confirmação.
 */
object ProblemReportBuilder {

    fun build(
        diaryEvents: List<TechDiaryEvent>,
        lastRead: LastScreenRead?,
        permissions: PermissionsSnapshot,
        appVersion: String,
        androidRelease: String,
        androidSdk: Int,
        generatedAtMs: Long
    ): ProblemReportPackage {
        val diaryJson = diaryEvents.mapNotNull { it.toJsonOrNull() }
        val lastReadJson = lastRead?.let {
            val texts = it.texts.joinToString(",") { t -> "\"${TechDiaryEvent.esc(t)}\"" }
            "{\"package\":\"${TechDiaryEvent.esc(it.packageName)}\",\"app\":\"${TechDiaryEvent.esc(it.appName)}\"," +
                "\"ts_ms\":${it.tsMs},\"texts\":[$texts]}"
        } ?: "null"
        val permItems = permissions.items.entries.joinToString(",") { (k, v) -> "\"${TechDiaryEvent.esc(k)}\":$v" }
        val json = "{" +
            "\"app_version\":\"${TechDiaryEvent.esc(appVersion)}\"," +
            "\"android_release\":\"${TechDiaryEvent.esc(androidRelease)}\"," +
            "\"android_sdk\":$androidSdk," +
            "\"generated_at_ms\":$generatedAtMs," +
            "\"diary_events\":[${diaryJson.joinToString(",")}]," +
            "\"last_read\":$lastReadJson," +
            "\"permissions\":{\"items\":{$permItems},\"essentials_ready\":${permissions.essentialsReady}}" +
            "}"

        val granted = permissions.items.values.count { it }
        val summary = mutableListOf(
            "Diário técnico: ${diaryJson.size} eventos recentes — só códigos, motivos e contadores (sem endereços e sem nomes).",
            if (lastRead != null) {
                "Última tela lida pelo Radar (${lastRead.appName}): ${lastRead.texts.size} textos — entram SÓ porque você tocou em reportar."
            } else {
                "Nenhuma tela lida nesta sessão."
            },
            "Permissões: $granted de ${permissions.items.size} ativas.",
            "Versões: Radar $appVersion • Android $androidRelease."
        )

        val plain = buildString {
            appendLine("RADAR COORDINATOR — RELATÓRIO DE PROBLEMA (enviado pelo usuário)")
            appendLine("Gerado em (ms): $generatedAtMs")
            appendLine("App: $appVersion • Android: $androidRelease (SDK $androidSdk)")
            appendLine()
            appendLine("== PERMISSÕES ==")
            permissions.items.forEach { (k, v) -> appendLine("- $k: ${if (v) "ativa" else "inativa"}") }
            appendLine("- Essenciais prontas: ${if (permissions.essentialsReady) "sim" else "não"}")
            appendLine()
            appendLine("== DIÁRIO TÉCNICO (${diaryJson.size} eventos, só códigos e motivos) ==")
            diaryJson.forEach { appendLine(it) }
            appendLine()
            appendLine("== ÚLTIMA TELA LIDA (o usuário autorizou ao reportar) ==")
            if (lastRead == null) {
                appendLine("(nenhuma tela lida nesta sessão)")
            } else {
                appendLine("App: ${lastRead.appName} (${lastRead.packageName})")
                lastRead.texts.forEach { appendLine("- $it") }
            }
        }

        return ProblemReportPackage(json = json, plainText = plain, summaryLines = summary)
    }
}
