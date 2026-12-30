package com.example

import com.example.merge.BrazilianStreetAddress
import java.util.Locale
import kotlin.math.floor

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

    // Schema propensity (27/12/2026, estudo do motor §6.1/F4.6): rastro completo
    // das leituras de oferta (admitida, expirada), veredito exibido com a
    // propensity da decisão e o desfecho ligado pelo mesmo ref_id. Sem estes
    // três, nenhuma calibração previsto x realizado se reconstrói depois.
    const val OFFER_OBSERVED = "offer_observed"
    const val OFFER_EXPIRED = "offer_expired"
    const val VERDICT_SHOWN = "verdict_shown"
    const val VERDICT_OUTCOME = "verdict_outcome"

    // Aprendizado em sombra dos pontos de coleta (28/12/2026): so hash, zona, contagens e distancias.
    // Trilha de pacotes em sombra (30/12/2026, spec v2.1): so codigos e numeros;
    // veredito de pacote NUNCA vai a tela nesta fatia.
    const val PACKAGE_SHADOW_JUDGED = "package_shadow_judged"
    const val PACKAGE_SHADOW_SILENCE = "package_shadow_silence"
    const val LEARN_POINT_STATE = "learn_point_state"
    const val LEARN_SHADOW_CHECK = "learn_shadow_check"
    const val LEARN_CANDIDATE = "candidato"
    const val LEARN_CONSOLIDATED = "consolidado"
    const val LEARN_QUARANTINED = "quarentena"
    const val LEARN_AMBIGUOUS = "ambiguo"
    const val LEARN_EXPIRED = "expirado"

    // Desfechos observáveis do conselho exibido (campo reason de verdict_outcome).
    const val OUTCOME_ACCEPTED = "aceite_confirmado"
    const val OUTCOME_IGNORED = "ignorado"
    const val OUTCOME_EXPIRED = "expirou"
    const val OUTCOME_OFFER_ENDED = "oferta_encerrada"
    const val OUTCOME_SUPERSEDED = "substituido"
    const val OUTCOME_CANCELLED = "cancelado"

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
    val km: Double? = null,
    // Schema propensity (§6.1): célula grosseira de coleta/entrega da leitura,
    // propensity e margem do veredito, e o elo exibido -> desfecho (refId).
    // Todos opcionais: eventos antigos seguem válidos sem eles (aditivo).
    val zonePickup: String? = null,
    val zoneDropoff: String? = null,
    val propensity: Double? = null,
    val marginBrl: Double? = null,
    val refId: String? = null,
    // Aprendizado em sombra (aditivos, opcionais).
    val confirmations: Int? = null,
    val distinctDays: Int? = null,
    val dispersionM: Double? = null,
    val shadowErrM: Double? = null,
    // Nome da loja da oferta (3.2.18): DADO de aprendizado (semeadura em sombra
    // dos pontos de coleta), nunca codigo. Sai limpo por cleanStoreName;
    // endereco de coleta/entrega NUNCA entra neste campo.
    val storeName: String? = null
) {
    companion object {
        private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9\\-]{0,63}$")
        private val CODE = Regex("^[a-z0-9_]{1,48}$")
        private val APP = Regex("^[a-z0-9][a-z0-9._\\-]{0,79}$")
        private val REASON = Regex("^[a-z0-9_]{1,64}$")
        private val MARKER_CHARS = Regex("^[A-Za-zÀ-ÿ0-9][A-Za-zÀ-ÿ0-9 _\\-]{0,47}$")
        private val LONG_DIGITS = Regex("\\d{3,}")
        private val DETAIL = Regex("^[A-Za-z0-9_.$:]{1,120}$")
        private val ZONE = Regex("^z\\d{1,5}x\\d{1,5}$")

        /** Marcador só é código/frase conhecida: sem vírgula, sem R$, sem sequência longa de dígitos, sem cara de endereço. */
        fun isSafeMarker(m: String): Boolean {
            if (m.length > 48 || !MARKER_CHARS.matches(m)) return false
            if (m.contains(',') || m.contains("R$", ignoreCase = true)) return false
            if (LONG_DIGITS.containsMatchIn(m)) return false
            if (BrazilianStreetAddress.isFullAddress(m)) return false
            return true
        }

        /**
         * Nome da loja e DADO, nao codigo: limpa (sem controles, espacos
         * colapsados, teto de 80) e devolve null se nao prestar — inclusive
         * se tiver cara de endereco. NUNCA derruba o evento: sem nome valido,
         * o evento segue sem o campo (spec captura-nome-loja 28/12/2026).
         */
        fun cleanStoreName(raw: String?): String? {
            if (raw == null) return null
            val cleaned = raw.filter { it.code >= 0x20 }
                .replace(Regex("\\s+"), " ").trim().take(80).trim()
            if (cleaned.isEmpty()) return null
            if (BrazilianStreetAddress.isFullAddress(cleaned)) return null
            return cleaned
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
        if (zonePickup != null && !ZONE.matches(zonePickup)) return null
        if (zoneDropoff != null && !ZONE.matches(zoneDropoff)) return null
        val p = propensity?.takeIf { it.isFinite() && it in 0.0..1.0 }
        if (propensity != null && p == null) return null
        val m = marginBrl?.takeIf { it.isFinite() && it in -5000.0..5000.0 }
        if (marginBrl != null && m == null) return null
        if (refId != null && !ID.matches(refId)) return null
        if (confirmations != null && confirmations !in 0..100000) return null
        if (distinctDays != null && distinctDays !in 0..100000) return null
        val dm = dispersionM?.takeIf { it.isFinite() && it in 0.0..100000.0 }
        if (dispersionM != null && dm == null) return null
        val se = shadowErrM?.takeIf { it.isFinite() && it in 0.0..100000.0 }
        if (shadowErrM != null && se == null) return null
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
        zonePickup?.let { parts += "\"zone_pickup\":\"${esc(it)}\"" }
        zoneDropoff?.let { parts += "\"zone_dropoff\":\"${esc(it)}\"" }
        p?.let { parts += "\"propensity\":${String.format(Locale.US, "%.4f", it)}" }
        m?.let { parts += "\"margin_brl\":${String.format(Locale.US, "%.2f", it)}" }
        refId?.let { parts += "\"ref_id\":\"${esc(it)}\"" }
        confirmations?.let { parts += "\"confirmations\":$it" }
        distinctDays?.let { parts += "\"distinct_days\":$it" }
        dm?.let { parts += "\"dispersion_m\":${String.format(Locale.US, "%.1f", it)}" }
        se?.let { parts += "\"shadow_err_m\":${String.format(Locale.US, "%.1f", it)}" }
        cleanStoreName(storeName)?.let { parts += "\"store_name\":\"${esc(it)}\"" }
        return "{" + parts.joinToString(",") + "}"
    }
}

/**
 * Célula grosseira de zona (~1,1 km) a partir de coordenadas REAIS.
 * É o máximo de localização que o diário carrega: célula, nunca endereço nem
 * coordenada fina. Coordenada ausente/inválida/(0,0) => null (a leitura fica
 * sem zona; zona nunca é inventada).
 */
object ZoneCell {
    fun encode(lat: Double, lng: Double): String? {
        if (!lat.isFinite() || !lng.isFinite()) return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
        if (lat == 0.0 && lng == 0.0) return null
        val ix = floor((lat + 90.0) * 100.0).toInt().coerceIn(0, 17999)
        val iy = floor((lng + 180.0) * 100.0).toInt().coerceIn(0, 35999)
        return "z${ix}x${iy}"
    }
}

/**
 * Elo exibido -> desfecho: hash estável do id do combo. O id do combo carrega
 * nome de restaurante (não pode ir ao diário); o hash liga os dois eventos sem
 * expor nada e sobrevive ao processo morrer (recomputável dos dois lados).
 */
object DiaryLinkId {
    fun forCombo(comboId: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(comboId.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.substring(0, 24)
    }

    /** Id determinístico do evento verdict_shown (dedupe do servidor por id). */
    fun shownEventId(linkId: String): String = "adv-$linkId"
}

/**
 * Propensity do juiz vigente nesta base (score legado do motor de pool):
 * a recomendação nasce quando slaSafetyScore >= [SLA_MIN] e desvio <=
 * [DEV_MAX_M]; a propensity registrada é o score de otimização (0..100)
 * normalizado — é o "com que força" a recomendação foi emitida, junto dos
 * limiares em vigor, para a avaliação off-policy futura (F4.6).
 */
object JudgePropensity {
    const val JUDGE_VERSION = "score_legado_v1"
    const val SLA_MIN = 70
    /** Teto legado (3.2.14); hoje o registro usa o teto vigente do assinante. */
    const val DEV_MAX_M_LEGACY = 2200

    fun propensityFromScore(optimizationScore: Double): Double =
        (optimizationScore / 100.0).coerceIn(0.0, 1.0)

    /** Fonte única: o teto vigente do assinante (metros). */
    fun detail(slaSafetyScore: Int, devMaxM: Int = MergeBudgetPreferences.maxDetourMeters): String =
        "jv:$JUDGE_VERSION.sla_min:$SLA_MIN.dev_max_m:$devMaxM.sla:$slaSafetyScore"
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
    fun recordThrottled(e: TechDiaryEvent, windowMs: Long, keyOverride: String? = null): Boolean {
        val key = keyOverride ?: "${e.code}|${e.app}|${e.reason}|${e.marker}"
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
        fun numFieldSigned(name: String): String? =
            Regex("\"$name\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)").find(line)?.groupValues?.get(1)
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
            km = numField("km")?.toDoubleOrNull(),
            zonePickup = strField("zone_pickup"),
            zoneDropoff = strField("zone_dropoff"),
            propensity = numField("propensity")?.toDoubleOrNull(),
            marginBrl = numFieldSigned("margin_brl")?.toDoubleOrNull(),
            refId = strField("ref_id"),
            confirmations = numField("confirmations")?.toIntOrNull(),
            distinctDays = numField("distinct_days")?.toIntOrNull(),
            dispersionM = numField("dispersion_m")?.toDoubleOrNull(),
            shadowErrM = numField("shadow_err_m")?.toDoubleOrNull(),
            storeName = strField("store_name")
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
