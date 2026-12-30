package com.example

/**
 * Envio do diário técnico — identidade, lote, retry e evento de estado.
 * Arquivo PURO (sem Android) para ser testável em JVM.
 *
 * CORREÇÃO DE 27/12/2026 (defeito real em produção): o diário nunca enviou nada
 * porque o envio exigia o token de conta (tabela users do backend), que só nasce
 * nos fluxos de checkout/ativação paga. A identidade que o aparelho em trial/grátis
 * REALMENTE tem é o device_id estável + UID da sessão (a mesma do trial/start).
 * A resolução abaixo reflete isso: token de conta quando existe; senão, a
 * identidade do aparelho; senão, nada (o lote fica local e tenta de novo depois).
 */
sealed class DiaryIdentity {
    /**
     * Build 3.2.21: o Bearer passa a carregar TAMBÉM a identidade do aparelho
     * (deviceId/UID crus, os mesmos dos endpoints de trial — o servidor hasheia).
     * Sem isso, aparelho com token de conta enviava o diário sem device_id e o
     * servidor não conseguia registrar o dia de uso do grant usage7.
     */
    data class Bearer(val token: String, val deviceId: String = "", val userUid: String = "") : DiaryIdentity()
    data class Device(val deviceId: String, val userUid: String) : DiaryIdentity()
    object None : DiaryIdentity()
}

object DiaryIdentityResolver {
    /** Token de conta tem prioridade; device_id precisa do tamanho mínimo do trial (8). */
    fun resolve(token: String?, deviceId: String?, userUid: String?): DiaryIdentity {
        val d = deviceId?.trim().orEmpty()
        val u = userUid?.trim().orEmpty()
        val t = token?.trim().orEmpty()
        if (t.isNotEmpty()) return DiaryIdentity.Bearer(t, if (d.length >= 8) d else "", u)
        if (d.length >= 8) return DiaryIdentity.Device(d, u)
        return DiaryIdentity.None
    }
}

/** Backoff do retry de envio: 30s, 1min, 2min, 4min... com teto de 30min. */
object DiaryBackoff {
    const val BASE_MS = 30_000L
    const val MAX_MS = 1_800_000L

    fun delayMs(consecutiveFailures: Int): Long {
        val n = consecutiveFailures.coerceIn(0, 10)
        return minOf(BASE_MS shl n, MAX_MS)
    }
}

object DiaryBatch {
    /**
     * Eventos ainda não confirmados, dado o watermark (id do último aceito).
     * Watermark perdido na rotação => reenvia tudo; a dedupe é do servidor (por id).
     */
    fun pending(all: List<TechDiaryEvent>, lastSentId: String?): List<TechDiaryEvent> {
        if (lastSentId == null) return all
        val idx = all.indexOfFirst { it.id == lastSentId }
        return if (idx >= 0) all.drop(idx + 1) else all
    }

    /** Corpo do POST /tech-diary/events. device_id/user_uid vão quando a identidade os tem. */
    fun buildJson(
        appVersion: String,
        androidSdk: Int,
        androidRelease: String,
        eventsJson: List<String>,
        identity: DiaryIdentity
    ): String {
        val parts = mutableListOf(
            "\"app_version\":\"${TechDiaryEvent.esc(appVersion)}\"",
            "\"android_sdk\":$androidSdk",
            "\"android_release\":\"${TechDiaryEvent.esc(androidRelease)}\""
        )
        // Build 3.2.21: device_id/user_uid vão SEMPRE que existirem (Bearer ou
        // Device) — é a mesma identidade dos endpoints de trial, para o servidor
        // registrar o dia de uso na ingestão do diário (mitigação da subcontagem).
        val devId = when (identity) {
            is DiaryIdentity.Device -> identity.deviceId
            is DiaryIdentity.Bearer -> identity.deviceId
            DiaryIdentity.None -> ""
        }
        val uid = when (identity) {
            is DiaryIdentity.Device -> identity.userUid
            is DiaryIdentity.Bearer -> identity.userUid
            DiaryIdentity.None -> ""
        }
        if (devId.isNotBlank()) {
            parts += "\"device_id\":\"${TechDiaryEvent.esc(devId)}\""
            parts += "\"user_uid\":\"${TechDiaryEvent.esc(uid)}\""
        }
        parts += "\"events\":[${eventsJson.joinToString(",")}]"
        return "{" + parts.joinToString(",") + "}"
    }
}

/**
 * Evento periódico de estado do aparelho (código device_state): só códigos e
 * contadores — apps monitorados ligados e estado das permissões. É o que torna
 * visível ao servidor o que hoje só existe na tela do aparelho (ex.: "0 apps").
 * A máscara fam segue a ordem de MonitoredApps.Family (IFOOD, UBER, 99, RAPPI,
 * LALAMOVE, LOGGI, BORZO, TAPPS): 1 = ligado, 0 = desligado.
 */
object DeviceStateEvent {
    fun familiesMask(enabledInOrder: List<Boolean>): String =
        enabledInOrder.joinToString("") { if (it) "1" else "0" }

    fun detail(
        appsOn: Int,
        appsAll: Int,
        permOn: Int,
        permAll: Int,
        essentialsReady: Boolean,
        familiesMask: String
    ): String =
        "apps_on:$appsOn.apps_all:$appsAll" +
            ".perm_on:$permOn.perm_all:$permAll" +
            ".ess:${if (essentialsReady) 1 else 0}" +
            ".fam:$familiesMask"
}
