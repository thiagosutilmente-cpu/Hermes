package com.example

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.merge.AdvisorVerdict

/**
 * HUD mínimo do veredito do Radar: palavra grande + motivo em 1 frase + aviso de estimativa.
 * Só mostra; não tem botão de aceitar (quem decide é o entregador, no app da plataforma).
 */
@Composable
fun MergeVerdictBanner(modifier: Modifier = Modifier) {
    val result by AppNotificationListenerService.lastVerdict.collectAsStateWithLifecycle()
    val r = result ?: return
    val palette = LocalCockpitPalette.current
    val accent = when (r.verdict) {
        AdvisorVerdict.MESCLAR -> palette.emerald
        AdvisorVerdict.ACEITAR -> palette.emerald
        AdvisorVerdict.RECUSAR -> palette.danger
    }
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surface),
        border = BorderStroke(2.dp, accent),
        modifier = modifier.fillMaxWidth().testTag("merge_verdict_banner")
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = r.verdict.spoken.uppercase(),
                color = accent,
                fontSize = 28.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(text = r.reason, color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Estimativa, não garantia. Você decide.",
                color = palette.textMuted,
                fontSize = 12.sp
            )
        }
    }
}
