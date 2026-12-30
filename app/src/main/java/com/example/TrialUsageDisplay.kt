package com.example

/**
 * Build 3.2.21 — exibição dos dias de uso do teste grátis (REGRA-7-DIAS-USO).
 * Arquivo PURO (sem Android) para ser testável em JVM.
 *
 * A verdade da contagem é do SERVIDOR: para grants `usage7`, os dias restantes
 * vêm de usageDaysUsed/usageDaysLimit devolvidos pelo servidor e o relógio do
 * aparelho NÃO entra no cálculo. Para grants `legacy` (ou campos ausentes,
 * ex.: servidor antigo), vale o cálculo por data de sempre, sem mudar o texto.
 */
object TrialUsageDisplay {

    const val RULE_USAGE7 = "usage7"

    data class Result(
        /** true quando a exibição segue a regra usage7 do servidor. */
        val isUsageRule: Boolean,
        val remaining: Int,
        val isActive: Boolean,
        /** Texto completo do selo de trial; null = usar o texto legado por data. */
        val label: String?
    )

    /**
     * @param usageRule regra do grant ("usage7", "legacy" ou null)
     * @param usageDaysUsed dias de uso já contados PELO SERVIDOR
     * @param usageDaysLimit teto de dias de uso (servidor manda 7)
     * @param serverTrialActive flag isTrialActive do corpo do servidor
     * @param legacyRemaining dias restantes pelo cálculo por data (comportamento atual)
     * @param legacyActive trial ativo pelo cálculo por data (comportamento atual)
     * @param nowMs relógio do aparelho — propositalmente IGNORADO na regra usage7
     */
    fun compute(
        usageRule: String?,
        usageDaysUsed: Int?,
        usageDaysLimit: Int?,
        serverTrialActive: Boolean?,
        legacyRemaining: Int,
        legacyActive: Boolean,
        nowMs: Long = 0L
    ): Result {
        if (usageRule == RULE_USAGE7 && usageDaysUsed != null && usageDaysLimit != null) {
            val limit = usageDaysLimit.coerceIn(0, 7)
            val remaining = (limit - usageDaysUsed).coerceIn(0, limit)
            // Em conflito app x servidor, quem manda é o servidor: a flag dele.
            // Sem flag no corpo, cai para a contagem (remaining > 0).
            val active = serverTrialActive ?: (remaining > 0)
            val label = when {
                remaining == 1 -> "Teste Grátis (1 dia de uso restante)"
                else -> "Teste Grátis ($remaining dias de uso restantes)"
            }
            return Result(isUsageRule = true, remaining = remaining, isActive = active, label = label)
        }
        // legacy ou campos ausentes: comportamento atual por data, sem mudar texto.
        return Result(isUsageRule = false, remaining = legacyRemaining, isActive = legacyActive, label = null)
    }
}
