package com.example.merge.exact

import com.example.merge.GeoPoint
import kotlin.math.roundToLong

/** Tempo e distância de UMA perna (de um ponto a outro), como o juiz os consome. */
data class LegEstimate(val km: Double, val minutes: Double)

/**
 * MATRIZ DE TEMPOS do Juiz Exato — a fronteira entre a busca (exata) e o
 * insumo (estimado ou medido). O juiz enumera sobre as pernas que ESTA fonte
 * entrega; trocar a fonte não muda a busca nem o certificado, muda a verdade
 * dos números. Implementações:
 *  - [EstimateLegProvider]: linha reta × fator de rua a velocidade presumida
 *    (o gargalo original da Spec 1 §3.7 — continua como fallback honesto);
 *  - [TableLegProvider]: tabela de pernas de malha viária real (OSRM
 *    auto-hospedado via backend /api/route-matrix), com fallback por perna;
 *  - [PessimisticLegProvider]: guarda pessimista — majora os minutos de
 *    qualquer fonte por um fator de incerteza (zona/horário/chuva).
 */
interface LegProvider {
    fun leg(from: GeoPoint, to: GeoPoint): LegEstimate

    /** Origem dos tempos, para o diário e para o veredito (nunca escondida). */
    val source: String
}

/** Estimativa geométrica: idêntica à fórmula original da Spec 1. */
class EstimateLegProvider(private val params: ExactJudgeParams) : LegProvider {
    override val source: String = "ESTIMATE"

    override fun leg(from: GeoPoint, to: GeoPoint): LegEstimate {
        val km = from.distanceKmTo(to) * params.roadFactor
        return LegEstimate(km, km / params.avgSpeedKmh * 60.0)
    }
}

/**
 * Tabela de pernas (malha viária). Par ausente na tabela cai para o [fallback]
 * — a tabela cobre os pontos do julgamento; perna fora da cobertura usa a
 * estimativa e o fato fica registrado em [missingLegs].
 */
class TableLegProvider(
    private val legs: Map<String, LegEstimate>,
    private val fallback: LegProvider,
    override val source: String = "ROUTE_TABLE"
) : LegProvider {

    @Volatile
    var missingLegs: Int = 0
        private set

    override fun leg(from: GeoPoint, to: GeoPoint): LegEstimate {
        val found = legs[key(from, to)]
        if (found != null) return found
        missingLegs++
        return fallback.leg(from, to)
    }

    companion object {
        /** Chave estável de perna: coordenadas em micrograus (mesma grade do backend). */
        fun key(from: GeoPoint, to: GeoPoint): String {
            fun c(v: Double) = (v * 1_000_000).roundToLong()
            return "${c(from.lat)},${c(from.lng)}>${c(to.lat)},${c(to.lng)}"
        }

        /**
         * Monta a tabela a partir das matrizes [km]/[minutes] indexadas pela
         * ordem de [points] (a mesma ordem enviada ao serviço de rotas).
         */
        fun fromMatrices(
            points: List<GeoPoint>,
            km: List<List<Double>>,
            minutes: List<List<Double>>,
            fallback: LegProvider,
            source: String = "ROUTE_TABLE"
        ): TableLegProvider {
            val map = HashMap<String, LegEstimate>()
            for (i in points.indices) {
                for (j in points.indices) {
                    if (i == j) continue
                    val k = km.getOrNull(i)?.getOrNull(j) ?: continue
                    val m = minutes.getOrNull(i)?.getOrNull(j) ?: continue
                    if (k.isFinite() && m.isFinite()) {
                        map[key(points[i], points[j])] = LegEstimate(k, m)
                    }
                }
            }
            return TableLegProvider(map, fallback, source)
        }
    }
}

/**
 * GUARDA PESSIMISTA: envolve outra fonte e majora os MINUTOS por [factor]
 * (o km — custo de desgaste — não muda; o que a incerteza corrói é o tempo).
 * O juiz só aprova a mesclagem que continua vencendo sob esta fonte.
 */
class PessimisticLegProvider(
    private val base: LegProvider,
    val factor: Double
) : LegProvider {
    override val source: String get() = "${base.source}+PESSIMISTIC"

    override fun leg(from: GeoPoint, to: GeoPoint): LegEstimate {
        val l = base.leg(from, to)
        return LegEstimate(l.km, l.minutes * factor)
    }
}
