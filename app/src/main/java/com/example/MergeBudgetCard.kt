package com.example

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

/** Textos do card "Mesclagem" (puros, testáveis; zero emoji; números do laboratório rotulados como teste). */
object MergeBudgetText {
    val DETOUR_CHOICES_KM = listOf(1, 2, 3, 5)

    const val TITLE = "MESCLAGEM - SEU ORÇAMENTO"
    const val DETOUR_LABEL = "Desvio máximo por mesclagem"
    const val EXPLANATION =
        "O Radar só sugere juntar duas entregas se o desvio extra couber neste limite - " +
            "e se o pedido extra pagar pelo menos o seu custo por km nesse desvio."
    const val COST_LABEL = "Seu custo por km (R$)"
    const val COST_HINT = "Usado na conta do piso e no lucro da mesclagem."

    /** Consequência da escolha; números vêm do laboratório (teste/estimativa, sem promessa). */
    fun consequence(km: Int): String = when (km) {
        1 -> "Com 1 km: máxima precisão. Pode deixar passar mesclagem boa de desvio maior (estimativa do nosso teste)."
        2 -> "Com 2 km: sugestões mais certeiras - no nosso teste, o Radar deixou de oferecer 26 mesclagens fracas e não perdeu nenhuma boa."
        3 -> "Com 3 km: mais alcance, mais sugestões fracas junto (estimativa do nosso teste)."
        5 -> "Com 5 km: alcance máximo, bem mais sugestões fracas (estimativa do nosso teste)."
        else -> "Com $km km: desvio extra liberado até esse limite (estimativa)."
    }

    fun costFormatted(v: Double): String = String.format(Locale("pt", "BR"), "%.2f", v)
}

@Composable
fun MergeBudgetCard(modifier: Modifier = Modifier) {
    var detourKm by remember { mutableDoubleStateOf(MergeBudgetPreferences.maxDetourKm) }
    var cost by remember { mutableDoubleStateOf(MergeBudgetPreferences.costPerKmBrl) }

    fun saveCost(v: Double) {
        val c = (Math.round(v * 100.0) / 100.0)
            .coerceIn(MergeBudgetPreferences.MIN_COST_PER_KM_BRL, MergeBudgetPreferences.MAX_COST_PER_KM_BRL)
        cost = c
        MergeBudgetPreferences.setCostPerKmBrl(c)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, DarkBorder, RoundedCornerShape(16.dp))
            .testTag("merge_budget_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = DarkBg)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Text(
                text = MergeBudgetText.TITLE,
                color = TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.6.sp
            )
            Spacer(Modifier.height(10.dp))
            Text(MergeBudgetText.DETOUR_LABEL, color = TextLight, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(MergeBudgetText.EXPLANATION, color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (km in MergeBudgetText.DETOUR_CHOICES_KM) {
                    val selected = Math.round(detourKm).toInt() == km
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .width(72.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) NeonGreen else Color.Transparent)
                            .border(1.dp, if (selected) NeonGreen else DarkBorder, RoundedCornerShape(12.dp))
                            .clickable {
                                detourKm = km.toDouble()
                                MergeBudgetPreferences.setMaxDetourKm(km.toDouble())
                            }
                            .testTag("merge_budget_chip_$km"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "$km km",
                            color = if (selected) DarkBg else TextLight,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                MergeBudgetText.consequence(Math.round(detourKm).toInt()),
                color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp
            )
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(DarkBorder))
            Spacer(Modifier.height(14.dp))
            Text(MergeBudgetText.COST_LABEL, color = TextLight, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepBox("-", "merge_budget_cost_minus") { saveCost(cost - 0.01) }
                Text(
                    "R$ " + MergeBudgetText.costFormatted(cost),
                    color = NeonGreen, fontSize = 18.sp, fontWeight = FontWeight.Black,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                StepBox("+", "merge_budget_cost_plus") { saveCost(cost + 0.01) }
            }
            Slider(
                value = cost.toFloat(),
                onValueChange = { saveCost(it.toDouble()) },
                valueRange = MergeBudgetPreferences.MIN_COST_PER_KM_BRL.toFloat()..
                    MergeBudgetPreferences.MAX_COST_PER_KM_BRL.toFloat(),
                steps = 59,
                colors = SliderDefaults.colors(thumbColor = NeonGreen, activeTrackColor = NeonGreen)
            )
            Text(MergeBudgetText.COST_HINT, color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun StepBox(label: String, tag: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(BorderStroke(1.dp, NeonGreen), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = NeonGreen, fontSize = 20.sp, fontWeight = FontWeight.Black)
    }
}
