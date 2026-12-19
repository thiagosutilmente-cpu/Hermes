package com.example

import android.content.Context
import com.example.merge.FlagStore
import com.example.merge.RappiOfferRead
import com.example.merge.RappiReadResult
import com.example.merge.RappiScreenReader
import com.example.merge.ScreenReadSwitch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * E2 - cola Android da leitura do Rappi. SOMENTE LEITURA de texto: sem clique, gesto ou aceite.
 * Consentimento e kill switch ficam em SharedPreferences; padrão DESLIGADO. Não registra nada em log.
 * Resultado fica só em memória; silêncio/desligado => null (nenhuma sugestão).
 */
object RappiScreenReadBridge {
    private const val PREFS = "screen_read_switches"
    const val APP = RappiScreenReader.APP

    private val RAPPI_PACKAGES = setOf(
        "com.grability.rappi", "com.grability.rappi.entregador", "com.rappi.courier", "com.rappi.driver"
    )

    private val _latest = MutableStateFlow<RappiOfferRead?>(null)
    val latest: StateFlow<RappiOfferRead?> = _latest.asStateFlow()

    fun isRappiPackage(pkg: String) = pkg in RAPPI_PACKAGES

    private fun store(context: Context): FlagStore {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return object : FlagStore {
            override fun get(key: String): Boolean? = if (sp.contains(key)) sp.getBoolean(key, false) else null
        }
    }

    fun isConsentGiven(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ScreenReadSwitch.consentKey(APP), false)
    } catch (_: Throwable) { false }

    fun isKilled(context: Context): Boolean = try {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(ScreenReadSwitch.killKey(APP), false)
    } catch (_: Throwable) { false }

    fun setConsent(context: Context, on: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(ScreenReadSwitch.consentKey(APP), on).apply()
        if (!on) _latest.value = null
    }

    /** Chave de desligamento local (e ponto de entrada para uma config remota futura). */
    fun setKill(context: Context, killed: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(ScreenReadSwitch.killKey(APP), killed).apply()
        if (killed) _latest.value = null
    }

    /** Chamado pelo serviço de acessibilidade, só para pacotes do Rappi. Qualquer falha => silêncio. */
    fun onScreenTexts(context: Context, packageName: String, texts: List<String>) {
        _latest.value = try {
            val version = context.packageManager.getPackageInfo(packageName, 0).versionName
            (RappiScreenReader.read(store(context), version, texts) as? RappiReadResult.Ok)?.read
        } catch (_: Throwable) { null }
    }

    fun clear() { _latest.value = null }
}
