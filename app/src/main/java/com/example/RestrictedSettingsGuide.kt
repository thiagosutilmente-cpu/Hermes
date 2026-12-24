package com.example

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/**
 * Guia de "Configuracoes restritas" (Android 13+ para apps instalados fora da Play Store).
 *
 * So orientacao e navegacao: NAO ativa a acessibilidade sozinho nem contorna a protecao do
 * Android. O toque do usuario e a digital dele continuam sendo o minimo exigido pelo sistema.
 */
enum class RestrictedGuidePhase {
    /** Acessibilidade ja ligada: nada a fazer, onboarding segue. */
    DONE,
    /** Bloqueada por configuracao restrita: mostrar passo a passo (3 pontinhos + digital). */
    NEED_ALLOW_RESTRICTED,
    /** Restricao liberada, falta o usuario ligar o servico na tela de acessibilidade. */
    NEED_ENABLE_SERVICE
}

object RestrictedSettingsGuide {
    const val OPSTR_ACCESS_RESTRICTED_SETTINGS = "android:access_restricted_settings"

    /**
     * Decisao pura (testavel).
     * @param appOpMode modo do AppOps de configuracoes restritas, ou null se nao legivel.
     */
    fun decidePhase(
        sdkInt: Int,
        installedFromPlayStore: Boolean,
        accessibilityEnabled: Boolean,
        appOpMode: Int?
    ): RestrictedGuidePhase {
        if (accessibilityEnabled) return RestrictedGuidePhase.DONE
        if (sdkInt < 33) return RestrictedGuidePhase.NEED_ENABLE_SERVICE
        val restricted = when {
            appOpMode != null -> appOpMode != AppOpsManager.MODE_ALLOWED
            else -> !installedFromPlayStore // sem leitura do sistema: heuristica por origem da instalacao
        }
        return if (restricted) RestrictedGuidePhase.NEED_ALLOW_RESTRICTED
        else RestrictedGuidePhase.NEED_ENABLE_SERVICE
    }

    fun currentPhase(context: Context): RestrictedGuidePhase = decidePhase(
        sdkInt = Build.VERSION.SDK_INT,
        installedFromPlayStore = isInstalledFromPlayStore(context),
        accessibilityEnabled = JarvisAccessibilityService.isAccessibilityEnabled(context),
        appOpMode = readRestrictedAppOp(context)
    )

    private fun isInstalledFromPlayStore(context: Context): Boolean = try {
        val installer = if (Build.VERSION.SDK_INT >= 30) {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getInstallerPackageName(context.packageName)
        }
        installer == "com.android.vending"
    } catch (_: Exception) {
        false
    }

    private fun readRestrictedAppOp(context: Context): Int? {
        if (Build.VERSION.SDK_INT < 33) return null
        return try {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(OPSTR_ACCESS_RESTRICTED_SETTINGS, android.os.Process.myUid(), context.packageName)
        } catch (_: Throwable) {
            null
        }
    }

    /** Intent da pagina de detalhes do app (onde ficam os 3 pontinhos). */
    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Abre a pagina de detalhes do app. Retorna false se o aparelho nao suportar. */
    fun openAppDetails(context: Context): Boolean = try {
        context.startActivity(appDetailsIntent(context)); true
    } catch (_: Exception) { false }

    /** Abre a tela de acessibilidade ja no servico do Radar (API 34+), senao a lista geral. */
    fun openAccessibilityService(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                val component = ComponentName(context, JarvisAccessibilityService::class.java)
                context.startActivity(
                    Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                        .putExtra(Intent.EXTRA_COMPONENT_NAME, component.flattenToString())
                        .setData(Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return true
            } catch (_: Exception) { /* cai para a lista geral */ }
        }
        return try {
            JarvisAccessibilityService.openAccessibilitySettings(context); true
        } catch (_: Exception) { false }
    }
}
