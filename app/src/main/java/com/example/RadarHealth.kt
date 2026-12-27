package com.example

/**
 * Saúde do Radar (build 3.2.5) — núcleo PURO (sem Android), testável em JVM.
 *
 * Duas peças:
 * 1) [RadarDailyStatsCore]: contadores do DIA por app, alimentados pelos
 *    mesmos pontos onde o diário técnico registra (ofertas que apareceram na
 *    tela, ofertas de lista prontas pra mesclar, descartes com motivo em
 *    código, telas não identificadas). Dedup de 5 min por oferta — olhar a
 *    mesma tela dez vezes não conta dez ofertas.
 * 2) [RadarHealthBuilder]: traduz os contadores (mais o pool de observação e
 *    o estado das permissões) para frases simples, sem jargão e sem códigos.
 *
 * HONESTIDADE (pesquisa de certeza, R4): a leitura só enxerga os cartões que
 * APARECEM na tela (~2 por vez na lista da 99 — virtualização). Por isso os
 * textos dizem "apareceram na tela", nunca "total de ofertas da lista", e a
 * tela carrega a ressalva permanente dessa limitação.
 */

data class AppDayCounters(
    var offersSeen: Int = 0,
    var mergeable: Int = 0,
    var screensNotIdentified: Int = 0,
    val discardsByReason: MutableMap<String, Int> = mutableMapOf(),
    /** Listas identificadas no dia (com ou sem cartões) — o estado vazio conta. */
    var listScreensSeen: Int = 0
) {
    val totalDiscards: Int get() = discardsByReason.values.sum()

    /** Motivo de descarte dominante (maior contagem); null se não houve descarte. */
    fun dominantDiscardReason(): String? =
        discardsByReason.entries.maxByOrNull { it.value }?.key

    fun copyCounters(): AppDayCounters =
        AppDayCounters(offersSeen, mergeable, screensNotIdentified, discardsByReason.toMutableMap(), listScreensSeen)
}

class RadarDailyStatsCore(
    private val dedupWindowMs: Long = 5 * 60 * 1000L
) {
    private val byApp = HashMap<String, AppDayCounters>()
    private val lastSeenByKey = HashMap<String, Long>()

    /** Oferta que apareceu na tela (lista ou individual). Dedup por chave. true se contou. */
    @Synchronized
    fun recordOffer(key: String, packageName: String, mergeable: Boolean, tsMs: Long): Boolean {
        val last = lastSeenByKey[key]
        if (last != null && tsMs - last < dedupWindowMs) return false
        lastSeenByKey[key] = tsMs
        val c = byApp.getOrPut(packageName) { AppDayCounters() }
        c.offersSeen++
        if (mergeable) c.mergeable++
        return true
    }

    @Synchronized
    fun recordDiscard(packageName: String, reasonCode: String) {
        val c = byApp.getOrPut(packageName) { AppDayCounters() }
        c.discardsByReason[reasonCode] = (c.discardsByReason[reasonCode] ?: 0) + 1
    }

    @Synchronized
    fun recordScreenNotIdentified(packageName: String) {
        byApp.getOrPut(packageName) { AppDayCounters() }.screensNotIdentified++
    }

    @Synchronized
    fun recordListScreenSeen(packageName: String) {
        byApp.getOrPut(packageName) { AppDayCounters() }.listScreensSeen++
    }

    @Synchronized
    fun snapshot(): Map<String, AppDayCounters> =
        byApp.mapValues { it.value.copyCounters() }

    @Synchronized
    fun clear() {
        byApp.clear()
        lastSeenByKey.clear()
    }

    /** Serialização compacta de uma linha por app (persistência do dia). */
    @Synchronized
    fun serialize(): String = byApp.entries.joinToString("\n") { (pkg, c) ->
        val reasons = c.discardsByReason.entries.joinToString(",") { "${it.key}:${it.value}" }
        "$pkg\t${c.offersSeen}\t${c.mergeable}\t${c.screensNotIdentified}\t$reasons\t${c.listScreensSeen}"
    }

    @Synchronized
    fun loadFrom(text: String) {
        clear()
        for (line in text.lineSequence()) {
            val parts = line.split("\t")
            if (parts.size < 5) continue
            val pkg = parts[0].trim()
            if (pkg.isEmpty()) continue
            val c = AppDayCounters(
                offersSeen = parts[1].toIntOrNull() ?: 0,
                mergeable = parts[2].toIntOrNull() ?: 0,
                screensNotIdentified = parts[3].toIntOrNull() ?: 0,
                // 6º campo (calibração iFood, 27/12): blob antigo não tem = 0.
                listScreensSeen = parts.getOrNull(5)?.toIntOrNull() ?: 0
            )
            val reasonsRaw = parts[4].trim()
            if (reasonsRaw.isNotEmpty()) {
                for (pair in reasonsRaw.split(",")) {
                    val kv = pair.split(":")
                    if (kv.size == 2) {
                        val n = kv[1].toIntOrNull() ?: continue
                        if (n > 0) c.discardsByReason[kv[0]] = n
                    }
                }
            }
            byApp[pkg] = c
        }
    }
}

/** Tradução dos códigos internos para a linguagem do entregador. */
object RadarHealthWording {
    fun discardReason(code: String?): String = when (code) {
        TechDiaryCodes.REASON_PICKUP_NOT_FULL -> "sem endereço de coleta completo"
        TechDiaryCodes.REASON_DROPOFF_NOT_FULL -> "sem endereço de entrega completo"
        TechDiaryCodes.REASON_GEOCODE_PICKUP -> "não consegui achar a coleta no mapa"
        TechDiaryCodes.REASON_GEOCODE_DROPOFF -> "não consegui achar a entrega no mapa"
        TechDiaryCodes.REASON_INVALID_COORDS -> "o endereço apontou pra um lugar inválido"
        TechDiaryCodes.REASON_NO_POSITIVE_MARKER -> "não reconheci a tela da oferta"
        TechDiaryCodes.REASON_CARDS_WITHOUT_GATE -> "não reconheci a tela da lista"
        else -> "não deu pra aproveitar"
    }

    const val FOOTNOTE =
        "O Radar só enxerga os cartões que aparecem na tela — o que está fora dela, ele não vê."

    const val EMPTY_DAY =
        "Ainda não acompanhei seus apps hoje. Fique online neles que eu começo a ler as ofertas que aparecerem na tela."
}

data class AppHealthInput(
    val label: String,
    val counters: AppDayCounters,
    /** Ofertas observadas na lista hoje (pool de observação do Nível V). */
    val listObservedToday: Int,
    /** Frase do estado vazio da lista deste app (sem o rótulo do app). */
    val emptyListText: String = "lista aberta, nenhuma oferta no momento"
)

data class PermissionsLineInput(
    val essentialsReady: Boolean,
    /** Rótulos legíveis do que falta (só essenciais), ex.: "leitura de telas". */
    val missingLabels: List<String>
)

data class RadarHealthSummary(
    val lines: List<String>,
    val permissionsLine: String,
    val permissionsOk: Boolean,
    val footnote: String,
    val hasAnyData: Boolean
)

object RadarHealthBuilder {

    fun build(apps: List<AppHealthInput>, permissions: PermissionsLineInput): RadarHealthSummary {
        val lines = ArrayList<String>()
        var anyData = false
        for (app in apps) {
            val c = app.counters
            val has = c.offersSeen > 0 || c.totalDiscards > 0 || c.screensNotIdentified > 0 ||
                app.listObservedToday > 0 || c.listScreensSeen > 0
            if (!has) continue
            anyData = true
            lines.add(buildAppLine(app))
        }
        val (permLine, permOk) = if (permissions.essentialsReady) {
            "Permissões: tudo ativo — leitura completa." to true
        } else {
            val missing = permissions.missingLabels.joinToString(", ")
            "Permissões: falta ativar $missing — sem isso, parte da leitura fica cega." to false
        }
        return RadarHealthSummary(
            lines = lines,
            permissionsLine = permLine,
            permissionsOk = permOk,
            footnote = RadarHealthWording.FOOTNOTE,
            hasAnyData = anyData
        )
    }

    private fun buildAppLine(app: AppHealthInput): String {
        val c = app.counters
        val parts = ArrayList<String>()
        val seen = c.offersSeen
        if (c.listScreensSeen > 0 && seen == 0) {
            // A lista abriu e estava VAZIA (ex.: Rotas Disponíveis sem rotas):
            // leitura saudável, dita com a frase do estado vazio — não é
            // silêncio nem "0 ofertas" seco.
            parts.add("${app.label}: ${app.emptyListText}")
        } else {
            parts.add(
                "${app.label}: $seen ${if (seen == 1) "oferta apareceu" else "ofertas apareceram"} na tela hoje"
            )
        }
        if (app.listObservedToday > 0) {
            parts.add("${app.listObservedToday} ${if (app.listObservedToday == 1) "vista" else "vistas"} na lista")
        }
        if (c.mergeable > 0) {
            parts.add("${c.mergeable} ${if (c.mergeable == 1) "pronta" else "prontas"} pra mesclar")
        }
        val discards = c.totalDiscards
        var explained = false
        if (discards > 0) {
            val dominant = c.dominantDiscardReason()
            val dominantCount = dominant?.let { c.discardsByReason[it] } ?: 0
            if (dominant != null && dominantCount * 2 >= discards) {
                parts.add(
                    "$discards não ${if (discards == 1) "aproveitada" else "aproveitadas"} — a maioria ${RadarHealthWording.discardReason(dominant)}"
                )
                explained = true
            } else {
                parts.add("$discards não ${if (discards == 1) "aproveitada" else "aproveitadas"}")
            }
        }
        when {
            // Nada lido mas telas não reconhecidas: o silêncio tem explicação.
            seen == 0 && c.screensNotIdentified > 0 ->
                parts.add("estou com dificuldade pra ler as telas dele hoje")
            explained -> Unit // o motivo dominante já explica o dia
            else -> parts.add("leitura normal")
        }
        return parts.joinToString(" · ")
    }
}
