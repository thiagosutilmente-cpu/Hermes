package com.example

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

private fun Context.findActivityForInsets(): Activity? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    return null
}

/**
 * Altura efetiva da barra de navegação do Android para conteúdo edge-to-edge
 * hospedado em janela de Dialog (ex.: onboarding em tela cheia).
 *
 * Causa raiz do defeito (campo, Galaxy S25 FE do dono, 25/12/2026): dentro de
 * um Dialog com decorFitsSystemWindows=false, os WindowInsets da janela do
 * diálogo podem vir ZERADOS em alguns aparelhos/builds — o
 * navigationBarsPadding() aplicado na coluna do onboarding valia zero e o
 * rodapé ("Próximo passo") ficou sob a barra de navegação do sistema, mesmo
 * com a correção anterior (6be6f6b) presente no código publicado.
 *
 * A janela da Activity, em enableEdgeToEdge, recebe os insets reais do
 * sistema. Esta função devolve o MAIOR entre o inset da janela atual
 * (diálogo) e o inset da janela da Activity: nunca soma os dois (sem
 * padding dobrado quando ambos funcionam) e nunca zera quando uma das
 * fontes falha. Só layout: nenhum comportamento muda.
 */
@Composable
fun rememberEffectiveNavigationBarBottomPadding(): Dp {
    val density = LocalDensity.current
    val dialogInsetBottomPx = WindowInsets.navigationBars.getBottom(density)

    val context = LocalContext.current
    val activity = remember(context) { context.findActivityForInsets() }
    val decorView = activity?.window?.decorView
    // Leitura a cada recomposição: o valor só muda com mudança de
    // configuração (rotação/modo de navegação), que sempre recompõe a tela.
    val activityInsetBottomPx = decorView?.let {
        ViewCompat.getRootWindowInsets(it)
            ?.getInsets(WindowInsetsCompat.Type.navigationBars())
            ?.bottom
    } ?: 0

    val effectivePx = maxOf(dialogInsetBottomPx, activityInsetBottomPx)
    return if (effectivePx > 0) with(density) { effectivePx.toDp() } else 0.dp
}
