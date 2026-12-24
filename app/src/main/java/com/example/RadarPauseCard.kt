package com.example

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Textos do aviso de transparencia e da pausa rapida (pt-BR, curtos, sem juridiques). */
object RadarPauseTexts {
    const val TRANSPARENCIA =
        "Aviso: apps de banco podem mostrar um alerta de seguranca enquanto a leitura de tela do Radar " +
            "estiver ativa, porque golpes usam as mesmas permissoes. Isso e esperado. " +
            "O Radar so le a tela, nunca aceita corridas e so aparece sobre apps de entrega."
    const val PAUSA_EXPLICA =
        "Pausar suspende a leitura e remove a bolha. O Android continua mostrando o servico como ativado " +
            "e o alerta do banco pode aparecer mesmo assim. Toque em Retomar para voltar."
}

private val PauseCardSurface = Color(0xFF10141D)
private val PauseText = Color(0xFFE6EAF2)
private val PauseMuted = Color(0xFF9AA5B8)
private val PauseAccent = RadarGreenPrimary

/** Card na tela principal: pausa rapida em 1 toque (botao direto) + transparencia. */
@Composable
fun RadarPauseCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    OverlayFocusGate.load(context)
    var paused by remember { mutableStateOf(OverlayFocusGate.paused) }
    Card(
        modifier = modifier.fillMaxWidth().testTag("card_radar_pause"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = PauseCardSurface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = if (paused) "RADAR PAUSADO" else "PAUSA RAPIDA (ANTES DO BANCO)",
                color = if (paused) PauseAccent else PauseText, fontSize = 13.sp, fontWeight = FontWeight.Black
            )
            Text(RadarPauseTexts.PAUSA_EXPLICA, color = PauseMuted, fontSize = 12.sp)
            Button(
                onClick = { paused = !paused; OverlayFocusGate.setPaused(context, paused) },
                modifier = Modifier.fillMaxWidth().testTag("btn_radar_pause")
            ) { Text(if (paused) "Retomar Radar" else "Pausar Radar") }
            Spacer(Modifier.height(2.dp))
            Text(RadarPauseTexts.TRANSPARENCIA, color = PauseMuted, fontSize = 11.sp)
        }
    }
}
