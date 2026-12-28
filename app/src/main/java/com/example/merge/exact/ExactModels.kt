package com.example.merge.exact

import com.example.merge.GeoPoint
import com.example.merge.StopType

/**
 * SPEC 1 — Juiz Exato com Certificado (módulo CANDIDATO; não substitui o juiz vigente).
 *
 * Três estágios: (A) filtro duro por procedência/invariantes, (B) enumeração exata de
 * inserções com objetivo único em R$ e propagação de tempos com Forward Time Slack,
 * (C) verificador determinístico independente que pode CALAR o veredito.
 *
 * Tudo aqui é Kotlin puro, sem Android, sem solver externo. Nenhum veredito deste
 * módulo executa ação: quem decide e toca na tela é sempre o entregador.
 */

/** De onde veio um campo: lido da tela com certeza, estimado, ou desconhecido. */
enum class Provenance { READ, ESTIMATED, UNKNOWN }

/** Um campo com sua procedência. [value] null = não temos o dado. */
data class Traced<T>(val value: T?, val provenance: Provenance) {
    companion object {
        fun <T> read(v: T) = Traced(v, Provenance.READ)
        fun <T> estimated(v: T) = Traced(v, Provenance.ESTIMATED)
        fun <T> unknown() = Traced<T>(null, Provenance.UNKNOWN)
    }
}

/** Granularidade do destino da candidata. */
enum class DestinationGranularity { ADDRESS, NEIGHBORHOOD }

/** Parada da rota ativa como o Juiz Exato a enxerga (pedido já aceito pelo entregador). */
data class ExactRouteStop(
    val orderId: String,
    val type: StopType,
    val point: GeoPoint,
    /** App dono do pedido (para o teto de atraso por app). */
    val app: String,
    /** Prazo prometido em minutos a partir de agora; null = sem prazo conhecido. */
    val promisedByMinute: Double? = null,
    /** Minutos até o pedido ficar pronto (só PICKUP); null = desconhecido. */
    val readyInMinutes: Double? = null,
    /** Valor exibido do pedido já aceito (constante entre sequências; entra no objetivo). */
    val payoutBrl: Double = 0.0
)

/** Oferta candidata a mesclar, com procedência campo a campo. */
data class ExactCandidate(
    val orderId: String,
    val app: String,
    /** Valor total exibido no cartão. Campo DECISIVO: precisa ser READ. */
    val payout: Traced<Double>,
    /** Parcela do valor que é bônus/incentivo (sofre desconto de risco E1). */
    val bonusPortionBrl: Double = 0.0,
    /** Coleta. Campo DECISIVO: precisa ser READ. */
    val pickupPoint: Traced<GeoPoint>,
    /** Entrega. Campo DECISIVO: precisa ser READ (ou cenário de bairro completo). */
    val dropoffPoint: Traced<GeoPoint>,
    val dropoffGranularity: DestinationGranularity = DestinationGranularity.ADDRESS,
    /** Ponto desfavorável do bairro (obrigatório quando a granularidade é NEIGHBORHOOD). */
    val dropoffWorstCasePoint: GeoPoint? = null,
    val readyIn: Traced<Double> = Traced.unknown(),
    val promisedBy: Traced<Double> = Traced.unknown(),
    /** Valor esperado de missão/promoção posta em risco ao aceitar (E4). */
    val missionAtRiskBrl: Double = 0.0,
    /** Sequência imposta pela plataforma (Keeta): coleta e entrega coladas, nesta ordem. */
    val imposedBlock: Boolean = false,
    /** Âncora da coreografia (primeira lida / já aceita). Base da regra "A sozinho vale". */
    val isAnchor: Boolean = false,
    /** Instante da leitura (desempate da âncora e auditoria). */
    val readAtMs: Long = 0L
)

/** Regime de clima quando nao ha sinal confiavel: pessimista de chuva (INV-09). */
const val DEFAULT_RAIN_NO_SIGNAL: Boolean = true

/** Pedido completo de julgamento. */
data class ExactRequest(
    val position: GeoPoint,
    val routeStops: List<ExactRouteStop>,
    val candidates: List<ExactCandidate>,
    /** Ponto da zona-base para contar a volta no km total; null = não contar volta. */
    val basePoint: GeoPoint? = null,
    /** Latência ponta a ponta medida (leitor+juiz+voz), quando o chamador a conhece. */
    val endToEndLatencyMs: Long? = null,
    /**
     * Fonte da matriz de tempos deste julgamento (malha viária real quando o
     * serviço de rotas respondeu; null = estimativa geométrica da Spec 1).
     * É INSUMO do juiz, não parte da busca: enumerador e verificador leem a
     * mesma fonte, cada um pelo seu caminho de código.
     */
    val legProvider: LegProvider? = null,
    /**
     * Chuva no momento do julgamento (sinal do chamador). SEM SINAL CONFIAVEL
     * DE CLIMA = PESSIMISTA DE CHUVA (INV-09): nao existe fonte de clima em
     * producao, entao o default e [DEFAULT_RAIN_NO_SIGNAL] = true ate haver
     * fonte confiavel que alimente o campo. Nunca assumir seco por omissao.
     */
    val rain: Boolean = DEFAULT_RAIN_NO_SIGNAL,
    /**
     * Missão/promoção da ROTA posta em risco (E4, modelo de prazo): se a
     * sequência final passar de [missionDeadlineMin] minutos no total,
     * [missionAtRiskBrl] é subtraído do objetivo dessa sequência.
     */
    val missionAtRiskBrl: Double = 0.0,
    val missionDeadlineMin: Double? = null
)

/** Parâmetros do Juiz Exato. Defaults = premissas dos estudos de 27/12/2026 (não medidas). */
data class ExactJudgeParams(
    /** Custo pessoal por km (pesquisa: R$ 0,36–0,46/km; default 0,41, editável). */
    val costPerKmBrl: Double = 0.41,
    /** Atraso tolerado sem penalidade, em minutos (regra R: ≤3 min ok). */
    val delayToleranceMin: Double = 3.0,
    /** Teto duro de atraso por app, em minutos (≥5 min = crítico → sequência inviável). */
    val delayHardCapMinByApp: Map<String, Double> = emptyMap(),
    val delayHardCapDefaultMin: Double = 5.0,
    /** Penalidade em R$ por minuto de atraso entre a tolerância e o teto. Premissa. */
    val delayPenaltyPerMinuteBrl: Double = 0.50,
    /** Valor do minuto do entregador (régua pessoal F1.7; premissa R$ 30/h). */
    val timeValuePerHourBrl: Double = 30.0,
    /** Espera de loja default quando o tempo de preparo não foi lido (conservador; F4.1 calibra). */
    val storeWaitDefaultMin: Double = 4.0,
    /** Desconto de risco sobre a parcela de bônus do valor exibido (E1). Premissa. */
    val bonusRiskDiscount: Double = 0.5,
    /** Apps em regime de janela zero: candidata pendente não se julga (só âncora). */
    val zeroWindowApps: Set<String> = setOf("RAPPI"),
    /** Máximo de rotas simultâneas (regra dura: nada de 3ª rota). */
    val maxActiveOrders: Int = 2,
    /** Orçamento de latência ponta a ponta por app, em ms (janelas T dos estudos). */
    val latencyBudgetMsByApp: Map<String, Long> = mapOf(
        "UBER" to 15_000L, "99" to 30_000L, "IFOOD" to 60_000L,
        "KEETA" to 30_000L, "RAPPI" to 30_000L
    ),
    val latencyBudgetDefaultMs: Long = 30_000L,
    /** Empate econômico entre candidatas solo: decide o regret-2 (F1.3). */
    val regretTieEpsilonBrl: Double = 0.05,
    /** Velocidade média urbana e fator de rua sobre a linha reta (matriz de tempos). */
    val avgSpeedKmh: Double = 22.0,
    /** Velocidade de estimativa com chuva em efeito (rua medida no laboratorio: 14 km/h). */
    val rainAvgSpeedKmh: Double = 14.0,
    val roadFactor: Double = 1.3,
    val dwellMinutesPerStop: Double = 2.0,
    /**
     * GUARDA PESSIMISTA (27/12/2026): a mesclagem vencedora é rejulgada com os
     * minutos majorados pelo fator do cenário; só é aprovada se o MESMO
     * conjunto continuar vencendo e certificado no cenário pessimista.
     * Seco = 1,30 (incerteza típica de trânsito urbano sobre o tempo livre);
     * chuva = 22/14 ≈ 1,571 (defaults secos de 22 km/h × rua medida a 14 km/h
     * no laboratório). Aprovar com folga ou silenciar — nunca abençoar
     * combinação que só fecha na estimativa otimista.
     */
    val pessimisticGuardEnabled: Boolean = true,
    val pessimisticFactorDry: Double = 1.30,
    val pessimisticFactorRain: Double = 22.0 / 14.0,
    /**
     * Portão da âncora (N2 da régua de pesquisa): rota de UM pedido cujo valor
     * CONHECIDO rende menos que este R$/km sozinha não recebe mesclagem —
     * "A sozinho vale" aplicado à rota. Valor desconhecido (0) = portão não
     * dispara (o juiz nunca inventa o dado que não tem).
     */
    val anchorMinValuePerKmBrl: Double = 1.50,
    /**
     * TETO DE DESVIO DO ASSINANTE (27/12/2026): km total da sequência menos
     * km da rota sozinha. null = sem teto (comportamento 3.2.14 idêntico).
     * Com teto, vale também o PISO: valor marginal das aceitas tem que pagar
     * pelo menos [costPerKmBrl] × desvio extra. Enumerador e verificador
     * aplicam por caminhos independentes. A guarda pessimista segue por
     * cima: ela muda minutos, não km — o desvio é o mesmo nos dois julgamentos.
     */
    val maxDetourKm: Double? = null
) {
    fun hardCapFor(app: String): Double = delayHardCapMinByApp[app.uppercase()] ?: delayHardCapDefaultMin
    fun latencyBudgetFor(app: String): Long = latencyBudgetMsByApp[app.uppercase()] ?: latencyBudgetDefaultMs
    val timeValuePerMinuteBrl: Double get() = timeValuePerHourBrl / 60.0
}

enum class ExactVerdictKind { MERGE, NO_MERGE, NO_DATA }

/** Motivos de reprovação no filtro duro (Estágio A) — binário e auditável. */
enum class FilterReason {
    PAYOUT_NOT_READ, PICKUP_NOT_READ, DROPOFF_NOT_READ,
    NEIGHBORHOOD_WITHOUT_WORST_CASE, ZERO_WINDOW_REGIME, THIRD_ROUTE,
    DUPLICATE_ORDER, EMPTY_CANDIDATES,
    /** Âncora conhecida abaixo do corte de R$/km: a rota sozinha não vale (N2). */
    ANCHOR_BELOW_CUTOFF
}

/** Uma parada da sequência final, referenciada por pedido+tipo. */
data class StopRef(val orderId: String, val type: StopType)

/** Resultado do verificador (Estágio C). */
data class Certificate(
    val passed: Boolean,
    /** Objetivo recalculado pelo caminho independente; null se não houve sequência. */
    val recomputedObjectiveBrl: Double?,
    val checks: List<String>,
    val vetoes: List<String>
)

/** Veredito completo do Juiz Exato. */
data class ExactVerdict(
    val kind: ExactVerdictKind,
    /** Sequência ótima quando MERGE (inclui paradas da rota e das candidatas aceitas). */
    val chosenSequence: List<StopRef> = emptyList(),
    /** Pedidos candidatos aceitos no veredito. */
    val acceptedCandidateIds: List<String> = emptyList(),
    /** Objetivo em R$ da melhor alternativa e da rota sem mesclar. */
    val objectiveBrl: Double = 0.0,
    val baseObjectiveBrl: Double = 0.0,
    /** Margem sobre a segunda melhor alternativa avaliada. */
    val marginBrl: Double = 0.0,
    /** Ganho líquido marginal estimado da mescla (objetivo − base). */
    val marginalGainBrl: Double = 0.0,
    /** Atraso induzido por pedido (min) na sequência escolhida. */
    val delayByOrder: Map<String, Double> = emptyMap(),
    /** Folga mínima (Forward Time Slack) da sequência escolhida, em minutos. */
    val minForwardSlackMin: Double = Double.POSITIVE_INFINITY,
    /** Regret-2 por candidata (melhor inserção − segunda melhor inserção, em R$). */
    val regretByCandidate: Map<String, Double> = emptyMap(),
    /** Candidatas reprovadas no filtro, com o motivo. */
    val filtered: Map<String, FilterReason> = emptyMap(),
    /** true quando o destino só-bairro foi tratado por cenários (centróide + pior caso). */
    val scenarioJudged: Boolean = false,
    /** Fonte da matriz de tempos que julgou (ESTIMATE, ROUTE_TABLE, ...). */
    val legSource: String = "ESTIMATE",
    /** Guarda pessimista: true = a mescla venceu também majorada; null = não se aplicou. */
    val pessimisticGuardPassed: Boolean? = null,
    /** Fator de majoração usado pela guarda neste veredito (1,0 = guarda desligada). */
    val pessimisticFactor: Double = 1.0,
    /** Procedência do teto: vigente (null = sem teto), desvio da vencedora e se o teto vetou. */
    val detourCapKm: Double? = null,
    val winnerDetourKm: Double? = null,
    /** true = sem o teto/piso do assinante venceria outra mescla (o teto a vetou). */
    val detourCapVetoedMerge: Boolean = false,
    val certificate: Certificate = Certificate(true, null, emptyList(), emptyList()),
    /** Motivo textual curto (sempre estimativa; vazio quando o veredito é falar). */
    val reason: String = ""
)

/**
 * Params EFETIVOS do regime do pedido: com chuva em efeito a velocidade de
 * estimativa e [ExactJudgeParams.rainAvgSpeedKmh]. Enumerador, verificador e
 * juiz derivam daqui (cada um do proprio pedido), enxergando o mesmo regime.
 */
fun ExactJudgeParams.effectiveFor(rain: Boolean): ExactJudgeParams =
    if (rain) copy(avgSpeedKmh = rainAvgSpeedKmh) else this
