package com.example

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Consentimento claro e revogável da leitura de tela do Rappi. Desligado por padrão. */
@Composable
fun RappiScreenReadConsentCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(RappiScreenReadBridge.isConsentGiven(context)) }
    Card(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Ler a tela do Rappi", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Switch(checked = on, onCheckedChange = { on = it; RappiScreenReadBridge.setConsent(context, it) })
            }
            Text(
                "Se você ligar, o app apenas LÊ o texto do cartão de oferta do Rappi (valor, distância e endereços) " +
                    "para ajudar na sua decisão. Ele nunca toca em botão, nunca aceita nem recusa por você, e não guarda " +
                    "o que leu. Você pode desligar a qualquer momento. Desligado por padrão.",
                fontSize = 11.sp
            )
        }
    }
}
