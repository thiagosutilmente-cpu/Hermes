package com.example.merge

/**
 * E5 — gatilho de cobrança: grátis até a PRIMEIRA mesclagem ACEITA ou o teto de dias (o que vier primeiro).
 * O estado "primeira mesclagem aceita" vive NO SERVIDOR. Aqui só há cliente + contrato
 * (docs/E5_CONTRATO_PRIMEIRA_MESCLAGEM.md). Nenhuma flag local decide cobrança: sem resposta do servidor
 * o estado é DESCONHECIDO (nunca "aceita", nunca "cobrar"). Este módulo não bloqueia nem cobra nada.
 */
data class FirstMergeState(
    val firstMergeAccepted: Boolean,
    val acceptedAt: String?,
    val trialExpiresAt: String?,
    val chargeDue: Boolean,
    // Build 3.2.21 (REGRA-7-DIAS-USO): contagem do servidor; null = servidor antigo.
    val usageDaysUsed: Int? = null,
    val usageDaysLimit: Int? = null,
    val usageRule: String? = null
)

sealed class FirstMergeResult {
    data class Known(val state: FirstMergeState) : FirstMergeResult()
    /** Rede/servidor indisponível, endpoint ausente (404) ou resposta inválida. */
    data class Unknown(val reason: String) : FirstMergeResult()
}

/** Transporte HTTP injetável (testes). Retorna (status, corpo JSON). */
fun interface FirstMergeTransport { fun call(method: String, path: String, jsonBody: String?): Pair<Int, String> }

class FirstMergeBillingClient(private val transport: FirstMergeTransport) {
    fun status(deviceId: String, userUid: String): FirstMergeResult =
        run("GET", "/api/v1/billing/first-merge/status?deviceId=${enc(deviceId)}&userUid=${enc(userUid)}", null)

    /** Idempotente no servidor: a primeira aceitação vence; repetir devolve o mesmo estado. */
    fun registerAccepted(deviceId: String, userUid: String, comboId: String): FirstMergeResult {
        val body = """{"deviceId":${q(deviceId)},"userUid":${q(userUid)},"comboId":${q(comboId)}}"""
        return run("POST", "/api/v1/billing/first-merge/accept", body)
    }

    private fun run(method: String, path: String, body: String?): FirstMergeResult = try {
        val (code, text) = transport.call(method, path, body)
        if (code !in 200..299) FirstMergeResult.Unknown("http $code")
        else {
            val accepted = boolField(text, "firstMergeAccepted")
            val due = boolField(text, "chargeDue")
            if (accepted == null || due == null) FirstMergeResult.Unknown("resposta fora do contrato")
            else FirstMergeResult.Known(
                FirstMergeState(
                    accepted, strField(text, "acceptedAt"), strField(text, "trialExpiresAt"), due,
                    intField(text, "usageDaysUsed"), intField(text, "usageDaysLimit"), strField(text, "usageRule")
                )
            )
        }
    } catch (e: Exception) { FirstMergeResult.Unknown(e.javaClass.simpleName) }

    // Parser mínimo (sem org.json: o stub de teste do Android devolve vazio). Contrato só tem bool e string simples.
    private fun boolField(t: String, k: String): Boolean? =
        Regex("\"$k\"\\s*:\\s*(true|false)").find(t)?.groupValues?.get(1)?.toBooleanStrictOrNull()
    private fun strField(t: String, k: String): String? =
        Regex("\"$k\"\\s*:\\s*\"([^\"]*)\"").find(t)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
    private fun intField(t: String, k: String): Int? =
        Regex("\"$k\"\\s*:\\s*(\\d+)").find(t)?.groupValues?.get(1)?.toIntOrNull()
    private fun q(v: String) = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8")
}
