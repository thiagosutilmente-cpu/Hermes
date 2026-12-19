package com.example.merge

/**
 * E2 - Leitura SOMENTE LEITURA do cartão de oferta do Rappi (único app desta etapa).
 * Recebe só uma lista de textos já extraídos da tela. Não conhece botões, cliques, gestos nem aceite.
 * Qualquer dúvida => [RappiReadResult.Silence] (nenhuma sugestão). Nunca chuta.
 * Nenhum texto lido é registrado em log por este arquivo (dado pessoal de oferta).
 */

enum class FieldSource { SCREEN_TEXT }
enum class FieldConfidence { HIGH, MEDIUM }

/** R4: todo campo lido nasce com fonte, confiança e a versão do parser que o produziu. */
data class ReadField<T>(
    val value: T,
    val source: FieldSource,
    val confidence: FieldConfidence,
    val parser: String
)

/** Sem coordenada de propósito (R5): endereço aqui é só texto; coordenada só pode vir de geocodificar texto endereçado, em etapa futura. */
data class RappiOfferRead(
    val layoutId: String,
    val appVersion: String,
    val valueBrl: ReadField<Double>,
    val km: ReadField<Double>,
    val pickup: ReadField<String>?,
    val dropoff: ReadField<String>?
)

enum class SilenceReason {
    SWITCH_OFF, SWITCH_ERROR, VERSION_NOT_VALIDATED, LAYOUT_UNRECOGNIZED,
    FIELD_MISSING, FIELD_CONTRADICTORY, FIELD_IMPLAUSIBLE, PARSER_ERROR
}

sealed class RappiReadResult {
    data class Ok(val read: RappiOfferRead) : RappiReadResult()
    data class Silence(val reason: SilenceReason) : RappiReadResult()
}

/** Armazém simples de chaves booleanas (SharedPreferences no Android, memória nos testes). */
interface FlagStore { fun get(key: String): Boolean? }

class MemoryFlagStore : FlagStore {
    private val m = HashMap<String, Boolean>()
    fun set(key: String, v: Boolean) { m[key] = v }
    override fun get(key: String): Boolean? = m[key]
}

/**
 * R9: kill switch POR APP. Leitura só é permitida se o entregador consentiu (padrão: não)
 * E a chave de desligamento (local ou remota, mesma chave) NÃO está ligada.
 * Ausente, ilegível ou com erro => DESLIGADO.
 */
object ScreenReadSwitch {
    fun consentKey(app: String) = "screen_read_consent_$app"
    fun killKey(app: String) = "screen_read_kill_$app"

    fun isEnabled(store: FlagStore, app: String): Boolean = try {
        store.get(consentKey(app)) == true && store.get(killKey(app)) != true
    } catch (_: Throwable) { false }
}

object RappiScreenReader {
    const val APP = "rappi"
    const val LAYOUT_ID = "rappi-card-v1"

    /**
     * Versões do app Rappi cujo layout foi conferido em aparelho real. VAZIO de propósito:
     * nenhuma versão foi validada ainda (E0/E1 não tiveram tela real). Enquanto vazio, a leitura é sempre SILENCIO.
     * Para liberar: capturar a tela real, conferir o v1 e acrescentar a versionName aqui.
     */
    val VALIDATED_VERSIONS: Set<String> = emptySet()

    private val MONEY = Regex("""R\$\s*([0-9]{1,3}(?:\.[0-9]{3})*,[0-9]{2}|[0-9]+,[0-9]{2}|[0-9]+)(?![0-9,])""")
    private val KM = Regex("""^\s*([0-9]+(?:[.,][0-9]+)?)\s*km\s*$""", RegexOption.IGNORE_CASE)
    private val ANCHOR = Regex("""^\s*aceitar\b""", RegexOption.IGNORE_CASE) // só LIDO como marca de layout; nunca acionado
    private val PICKUP_LABEL = Regex("""^\s*(coletar em|retirar em|coleta)\s*:?\s*$""", RegexOption.IGNORE_CASE)
    private val DROP_LABEL = Regex("""^\s*(entregar em|entrega em|destino)\s*:?\s*$""", RegexOption.IGNORE_CASE)
    private val ADDRESS = Regex(
        """^(rua|r\.|avenida|av\.?|alameda|al\.|travessa|tv\.|praça|praca|rodovia|estrada)\s.*\d""",
        RegexOption.IGNORE_CASE
    )

    fun read(
        store: FlagStore,
        appVersion: String?,
        texts: List<String>,
        validatedVersions: Set<String> = VALIDATED_VERSIONS
    ): RappiReadResult {
        try {
            val enabled = try { ScreenReadSwitch.isEnabled(store, APP) } catch (_: Throwable) { false }
            if (!enabled) return RappiReadResult.Silence(SilenceReason.SWITCH_OFF)
            if (appVersion.isNullOrBlank() || appVersion !in validatedVersions)
                return RappiReadResult.Silence(SilenceReason.VERSION_NOT_VALIDATED)
            return parse(appVersion, texts)
        } catch (_: Throwable) {
            return RappiReadResult.Silence(SilenceReason.PARSER_ERROR)
        }
    }

    private fun parse(version: String, raw: List<String>): RappiReadResult {
        val t = raw.map { it.trim() }.filter { it.isNotEmpty() }
        if (t.isEmpty() || t.none { ANCHOR.containsMatchIn(it) })
            return RappiReadResult.Silence(SilenceReason.LAYOUT_UNRECOGNIZED)

        val values = t.flatMap { s -> MONEY.findAll(s).map { moneyToDouble(it.groupValues[1]) }.toList() }.distinct()
        val kms = t.mapNotNull { s -> KM.find(s)?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull() }.distinct()
        if (values.isEmpty() || kms.isEmpty()) return RappiReadResult.Silence(SilenceReason.FIELD_MISSING)
        if (values.size > 1 || kms.size > 1) return RappiReadResult.Silence(SilenceReason.FIELD_CONTRADICTORY)
        val value = values[0]; val km = kms[0]
        if (value.isNaN() || km.isNaN() || value !in 1.0..500.0 || km !in 0.1..100.0)
            return RappiReadResult.Silence(SilenceReason.FIELD_IMPLAUSIBLE)
        val perKm = value / km
        if (perKm !in 0.2..50.0) return RappiReadResult.Silence(SilenceReason.FIELD_IMPLAUSIBLE)

        val pickups = addressesAfter(t, PICKUP_LABEL)
        val drops = addressesAfter(t, DROP_LABEL)
        if (pickups.size > 1 || drops.size > 1) return RappiReadResult.Silence(SilenceReason.FIELD_CONTRADICTORY)

        fun <T> f(v: T, c: FieldConfidence) = ReadField(v, FieldSource.SCREEN_TEXT, c, LAYOUT_ID)
        return RappiReadResult.Ok(
            RappiOfferRead(
                layoutId = LAYOUT_ID,
                appVersion = version,
                valueBrl = f(value, FieldConfidence.HIGH),
                km = f(km, FieldConfidence.HIGH),
                pickup = pickups.firstOrNull()?.let { f(it, FieldConfidence.MEDIUM) },
                dropoff = drops.firstOrNull()?.let { f(it, FieldConfidence.MEDIUM) }
            )
        )
    }

    /** Endereço só vale se vier LOGO após o rótulo e tiver logradouro + número. */
    private fun addressesAfter(t: List<String>, label: Regex): List<String> =
        t.indices.filter { label.containsMatchIn(t[it]) }
            .mapNotNull { i -> t.getOrNull(i + 1)?.takeIf { ADDRESS.containsMatchIn(it) } }
            .distinct()

    private fun moneyToDouble(s: String): Double = s.replace(".", "").replace(',', '.').toDoubleOrNull() ?: Double.NaN
}
