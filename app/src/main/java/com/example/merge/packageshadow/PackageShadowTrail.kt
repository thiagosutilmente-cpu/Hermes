package com.example.merge.packageshadow

import com.example.TechDiaryCodes
import com.example.TechDiaryEvent

/**
 * Trilha de pacotes em sombra — contrato do leitor pos-aceite e registro
 * no diario tecnico (spec de integracao leitor x juiz, 30/12/2026).
 *
 * O leitor de TELA especifico de pacote (99Entrega/Uber pos-aceite) NAO
 * existe ainda: ele depende das capturas de campo C1/C2/C5 (telas reais).
 * Este contrato e a fronteira: qualquer leitura que nao entregue paradas
 * completas, com coordenada e confianca, vira SILENCIO — coordenada nunca
 * e inventada, produto desconhecido/passageiro/Keeta nunca opina.
 *
 * O registro no diario carrega SO codigos e numeros (veredito, motivo em
 * codigo, desvio em km): nenhum endereco, nome ou texto de tela — o
 * contrato de privacidade do TechDiaryEvent descarta o evento se sair
 * do padrao fechado.
 */
data class PackageStopReading(
    val kind: String?,
    val lat: Double?,
    val lon: Double?
)

data class PackageRouteReading(
    val app: String,
    val product: String,
    val cargo: CargoType,
    val stops: List<PackageStopReading>,
    val certain: Boolean
)

object PackagePostAcceptContract {

    private val KNOWN_PACKAGE_PRODUCTS = setOf("99entrega", "flash_moto", "flash", "flash_economy", "package")

    /** Converte a leitura pos-aceite em rota julgavel; null = SILENCIO. */
    fun toRoute(reading: PackageRouteReading): PackageRoute? {
        if (reading.app == "keeta") return null
        if (reading.product.lowercase() !in KNOWN_PACKAGE_PRODUCTS) return null
        if (reading.stops.isEmpty()) return null
        val stops = mutableListOf<PackageStop>()
        for (s in reading.stops) {
            val kind = s.kind ?: return null
            if (kind != "pickup" && kind != "delivery") return null
            val lat = s.lat ?: return null
            val lon = s.lon ?: return null
            if (!lat.isFinite() || !lon.isFinite()) return null
            stops.add(PackageStop(kind, lat, lon))
        }
        return PackageRoute(reading.app, reading.product, reading.cargo, stops, reading.certain)
    }

    /** Julgamento completo da trilha sobre leituras: contrato + juiz em sombra. */
    fun judgeReadings(
        anchor: PackageRouteReading,
        cand: PackageRouteReading,
        cfg: PackageShadowConfig = PackageShadowConfig()
    ): PackageShadowResult {
        val a = toRoute(anchor) ?: return PackageShadowResult(PackageVerdict.SILENCE, listOf("reader_contract_silence"))
        val c = toRoute(cand) ?: return PackageShadowResult(PackageVerdict.SILENCE, listOf("reader_contract_silence"))
        return PackageShadowJudge.judgeWithRereads(listOf(a to c), cfg)
    }
}

/** Fabrica pura do evento de diario da trilha (testavel em JVM, sem Android). */
object PackageShadowDiaryEventFactory {

    /** Motivo em codigo fechado do diario: so o token antes de ':'/' '. */
    fun reasonCode(result: PackageShadowResult): String {
        val raw = result.reasons.firstOrNull() ?: "sem_motivo"
        val token = raw.substringBefore(':').substringBefore(' ').lowercase()
        return token.takeIf { it.matches(Regex("^[a-z0-9_]{1,64}$")) } ?: "motivo_invalido"
    }

    fun eventFor(id: String, tsMs: Long, anchorApp: String, result: PackageShadowResult): TechDiaryEvent {
        val code = if (result.verdict == PackageVerdict.SILENCE) {
            TechDiaryCodes.PACKAGE_SHADOW_SILENCE
        } else {
            TechDiaryCodes.PACKAGE_SHADOW_JUDGED
        }
        return TechDiaryEvent(
            id = id,
            tsMs = tsMs,
            code = code,
            app = anchorApp,
            reason = reasonCode(result),
            detail = "shadow_only:v_${result.verdict.name.lowercase()}",
            km = result.detourKm
        )
    }
}
