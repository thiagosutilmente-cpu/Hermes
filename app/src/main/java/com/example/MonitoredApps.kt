package com.example

import android.content.Context
import java.util.Locale

/**
 * Selecao de apps de entrega observados pelo Radar (liga/desliga por app, persistida).
 * Lista = SOMENTE apps que o leitor realmente reconhece por pacote (JarvisAccessibilityService /
 * AppNotificationListenerService). App sem leitura real (ex.: Keeta) NAO entra aqui.
 * Padrao: todos ligados. App desligado => ofertas dele ignoradas por completo. So leitura.
 */
object MonitoredApps {
    enum class Family(val label: String, val packages: Set<String>) {
        IFOOD("iFood", setOf("br.com.brainweb.ifood.entregador", "br.com.ifood.driver", "com.ifood.driver", "com.ifood.entregador")),
        UBER("Uber", setOf("com.ubercab.driver")),
        NOVE_NOVE("99", setOf("com.taxis99", "com.taxis99.driver", "com.didiglobal.driver")),
        RAPPI("Rappi", setOf("com.grability.rappi", "com.grability.rappi.entregador", "com.rappi.courier", "com.rappi.driver")),
        LALAMOVE("Lalamove", setOf("com.lalamove.driver", "com.lalamove.global.driver", "hk.easyvan.app.driver")),
        LOGGI("Loggi", setOf("com.loggi.driver")),
        BORZO("Borzo", setOf("com.borzodelivery.driver")),
        TAPPS("Tapps", setOf("com.tapps.driver"))
    }

    private const val PREFS = "monitored_apps_v1"
    private const val KEY_DISABLED = "disabled_families"

    /** Familia reconhecida do pacote, ou null se o leitor nao conhece o pacote. */
    fun familyOf(packageName: String): Family? {
        val p = packageName.lowercase(Locale.ROOT)
        return Family.values().firstOrNull { p in it.packages }
    }

    /** Funcao pura: pacote conhecido e desligado => false. Pacote desconhecido => true (nao e filtrado aqui). */
    fun isAllowed(disabled: Set<String>, packageName: String): Boolean {
        val f = familyOf(packageName) ?: return true
        return f.name !in disabled
    }

    private fun disabledSet(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_DISABLED, emptySet())?.toSet() ?: emptySet()

    fun isEnabled(context: Context, family: Family): Boolean = family.name !in disabledSet(context)

    fun isPackageMonitored(context: Context, packageName: String): Boolean =
        try { isAllowed(disabledSet(context), packageName) } catch (_: Throwable) { true }

    /** Pacote de entrega reconhecido E selecionado pelo usuario (sem contexto: usa cache da ultima leitura). */
    @Volatile private var cachedDisabled: Set<String> = emptySet()
    fun refreshCache(context: Context) { cachedDisabled = try { disabledSet(context) } catch (_: Throwable) { emptySet() } }
    fun isPackageMonitored(packageName: String): Boolean = familyOf(packageName) != null && isAllowed(cachedDisabled, packageName)

    fun setEnabled(context: Context, family: Family, enabled: Boolean) {
        val next = disabledSet(context).toMutableSet()
        if (enabled) next.remove(family.name) else next.add(family.name)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY_DISABLED, next).apply()
        cachedDisabled = next
    }
}
