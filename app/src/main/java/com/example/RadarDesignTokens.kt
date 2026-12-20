package com.example

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

// =============================================================================
// FONTE ÚNICA DE VERDADE — DESIGN TOKENS RADAR COORDINATOR (APP + HUD + SITE)
// =============================================================================

val PlusJakartaFontFamily = FontFamily(
    Font(R.font.plus_jakarta_sans, FontWeight.Normal),
    Font(R.font.plus_jakarta_sans, FontWeight.Medium),
    Font(R.font.plus_jakarta_sans, FontWeight.SemiBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Bold),
    Font(R.font.plus_jakarta_sans, FontWeight.ExtraBold),
    Font(R.font.plus_jakarta_sans, FontWeight.Black)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.SemiBold),
    Font(R.font.jetbrains_mono, FontWeight.Bold),
    Font(R.font.jetbrains_mono, FontWeight.ExtraBold),
    Font(R.font.jetbrains_mono, FontWeight.Black)
)

// Cores Oficiais da Marca (Sistema Único) — semente verde-sinal 00D97E sobre grafite 0B0F14
// Pares de contraste WCAG conferidos (razão sobre RadarGraphiteBg):
//   RadarGreenPrimary 10,27:1 · texto primário 17,56:1 · secundário 12,94:1 · mudo 7,50:1
//   RadarTextFaint 5,25:1 · RadarAmber 8,95:1 · RadarDanger 5,91:1 · RadarInfo 8,97:1
//   RadarOnGreenPrimary sobre RadarGreenPrimary 10,10:1
val RadarGraphiteBg = Color(0xFF0B0F14)        // Grafite Radar · Fundo Noturno
val RadarSurfaceDark = Color(0xFF121820)       // Superfície · Cards Noturno
val RadarCardDark = Color(0xFF1A222C)          // Card Elevado Noturno
val RadarBorderDark = Color(0xFF2A3441)        // Borda Sutil Noturno
val RadarGreenPrimary = Color(0xFF00D97E)      // Verde-sinal (semente) · Ação Noturna
val RadarGreenDim = Color(0xFF00A862)          // Verde secundário (6,20:1 sobre o grafite)
val RadarOnGreenPrimary = Color(0xFF04140D)    // Texto escuro de alto contraste sobre Verde Radar
val RadarAmber = Color(0xFFF59E0B)             // Atenção / Risco moderado
val RadarDanger = Color(0xFFF25C5C)            // Perigo / SOS / Recusa
val RadarDangerSoft = Color(0xFFFCA5A5)        // Texto de erro suave sobre fundo escuro
val RadarInfo = Color(0xFF38BDF8)              // Informação neutra
val RadarTextPrimary = Color(0xFFF2F5F8)
val RadarTextSecondary = Color(0xFFCBD5E1)
val RadarTextMuted = Color(0xFF94A3B8)
val RadarTextFaint = Color(0xFF7B8794)

val RadarSunlightBg = Color(0xFFF4F6F8)        // Off-white · Fundo Modo Sol
val RadarSunlightSurface = Color(0xFFFFFFFF)   // Branco Puro · Cards Modo Sol
val RadarSunlightCard = Color(0xFFE8EEF5)      // Card Elevado Modo Sol
val RadarSunlightBorder = Color(0xFF111827)    // Borda Alto Contraste Modo Sol
val RadarSunlightGreen = Color(0xFF007A3D)     // Verde Radar WCAG AAA sobre fundo claro
val RadarSunlightAmber = Color(0xFFB45309)     // Âmbar Alto Contraste Modo Sol
val RadarSunlightDanger = Color(0xFFC81E1E)    // Vermelho Alto Contraste Modo Sol

/**
 * Constantes compartilhadas de negócio (fonte única para meta, combustível, versão e debug).
 */
object RadarAppConstants {
    const val DEFAULT_DAILY_GOAL_BRL: Double = 350.0
    const val ESTIMATED_FUEL_COST_PER_KM_BRL: Double = 0.17
    const val APP_VERSION_DISPLAY: String = "3.2.0"
    const val SUPPORT_EMAIL: String = "suporte@radar.coreclube333.com"
    const val PRIVACY_POLICY_URL: String = "https://radar.coreclube333.com/privacy.html"

    /**
     * Simulações ficam estritamente atrás da flag de debug em builds de produção.
     */
    val isSimulationEnabled: Boolean
        get() = BuildConfig.DEBUG
}

@Immutable
data class CockpitPalette(
    val isNight: Boolean,
    val background: Color,
    val surface: Color,
    val cardSurface: Color,
    val border: Color,
    val borderWidth: Dp,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val emerald: Color,
    val onPrimaryAction: Color,
    val emeraldTint: Color,
    val amber: Color,
    val amberTint: Color,
    val danger: Color,
    val dangerTint: Color,
    val pixTeal: Color,
    val uberBadgeBg: Color,
    val uberBadgeFg: Color,
    val toggleOfflineBg: Color
)

val NightCockpitPalette = CockpitPalette(
    isNight = true,
    background = RadarGraphiteBg,
    surface = RadarSurfaceDark,
    cardSurface = RadarCardDark,
    border = RadarBorderDark,
    borderWidth = 1.dp,
    textPrimary = RadarTextPrimary,
    textSecondary = RadarTextSecondary,
    textMuted = RadarTextMuted,
    emerald = RadarGreenPrimary,
    onPrimaryAction = RadarOnGreenPrimary,
    emeraldTint = RadarGreenPrimary.copy(alpha = 0.14f),
    amber = RadarAmber,
    amberTint = RadarAmber.copy(alpha = 0.16f),
    danger = RadarDanger,
    dangerTint = RadarDanger.copy(alpha = 0.16f),
    pixTeal = RadarGreenPrimary,
    uberBadgeBg = Color(0xFF0F172A),
    uberBadgeFg = Color.White,
    toggleOfflineBg = Color(0xFF283652)
)

val SunlightHighContrastPalette = CockpitPalette(
    isNight = false,
    background = RadarSunlightBg,
    surface = RadarSunlightSurface,
    cardSurface = RadarSunlightCard,
    border = RadarSunlightBorder,
    borderWidth = 1.5.dp,
    textPrimary = Color(0xFF000000),
    textSecondary = Color(0xFF1F2937),
    textMuted = Color(0xFF374151),
    emerald = RadarSunlightGreen,
    onPrimaryAction = Color.White,
    emeraldTint = Color(0xFFD1FADF),
    amber = RadarSunlightAmber,
    amberTint = Color(0xFFFEF3C7),
    danger = RadarSunlightDanger,
    dangerTint = Color(0xFFFEE2E2),
    pixTeal = RadarSunlightGreen,
    uberBadgeBg = Color(0xFF000000),
    uberBadgeFg = Color.White,
    toggleOfflineBg = Color(0xFF374151)
)

val LocalCockpitPalette = staticCompositionLocalOf { NightCockpitPalette }

/**
 * Logo oficial do Radar Coordinator reutilizado no Login, Topo, Conta, Checkout e Onboarding.
 */
@Composable
fun RadarBrandLogoBadge(
    size: Dp = 44.dp,
    isOnline: Boolean = true,
    roundedCorner: Dp? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalCockpitPalette.current
    val shape = if (roundedCorner != null) RoundedCornerShape(roundedCorner) else CircleShape
    val borderColor = if (isOnline) palette.emerald else palette.border

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(RadarGraphiteBg)
            .border(BorderStroke(2.dp, borderColor), shape),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(id = R.drawable.radar_delivery_logo_1788290986448),
            contentDescription = "Logo Radar Coordinator",
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size)
        )
    }
}

/**
 * Voz-assinatura padronizada (App, HUD e Android Auto):
 * Curta, previsível, sem jargão técnico e com comando claro no final.
 */
object RadarVoiceSignature {

    fun formatMergeAnnouncement(
        deliveriesCount: Int,
        totalRevenueBrl: Double,
        extraDeviationMeters: Int,
        delayRiskMinutes: Int,
        isReturnToHotZone: Boolean = false
    ): String {
        val reais = totalRevenueBrl.toInt()
        val centavos = ((totalRevenueBrl - reais) * 100).toInt().coerceIn(0, 99)
        val valorFalado = if (centavos > 0) "$reais reais e $centavos" else "$reais reais"
        val desvioFalado = if (extraDeviationMeters <= 120) {
            "sem desvio relevante"
        } else if (extraDeviationMeters >= 1000) {
            String.format(Locale("pt", "BR"), "desvio de %.1f quilômetros", extraDeviationMeters / 1000.0)
        } else {
            "desvio de $extraDeviationMeters metros"
        }
        val voltaPrefix = if (isReturnToHotZone) "Mesclagem da volta: " else "Mesclagem boa: "
        val riscoTexto = if (delayRiskMinutes >= 3) {
            "Atenção: risco de $delayRiskMinutes minutos de atraso na segunda entrega. "
        } else {
            "Prazo folgado. "
        }
        return "$voltaPrefix$deliveriesCount entregas, $valorFalado, $desvioFalado. ${riscoTexto}Diga aceitar ou recusar."
    }

    fun formatSingleOfferAnnouncement(
        appName: String,
        payoutBrl: Double,
        distanceKm: Double,
        ratePerKm: Double,
        meetsFloor: Boolean
    ): String {
        val valorStr = String.format(Locale("pt", "BR"), "%.0f reais", payoutBrl)
        val kmStr = String.format(Locale("pt", "BR"), "%.1f quilômetros", distanceKm)
        val taxaStr = String.format(Locale("pt", "BR"), "%.2f por quilômetro", ratePerKm)
        val veredito = if (meetsFloor) "Oferta acima do piso." else "Oferta abaixo do seu piso."
        return "$appName: $valorStr em $kmStr, $taxaStr. $veredito Diga aceitar ou recusar."
    }
}
