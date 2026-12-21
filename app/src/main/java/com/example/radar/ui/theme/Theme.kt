package com.example.radar.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import com.example.RadarBorderDark
import com.example.RadarCardDark
import com.example.RadarGraphiteBg
import com.example.RadarGreenDim
import com.example.RadarGreenPrimary
import com.example.RadarOnGreenPrimary
import com.example.RadarSurfaceDark
import com.example.RadarTextPrimary
import com.example.RadarTextSecondary

// Tema delegando aos tokens oficiais de RadarDesignTokens.kt (fonte unica; sem paleta propria).
private val DarkColorScheme = darkColorScheme(
    primary = RadarGreenPrimary,
    onPrimary = RadarOnGreenPrimary,
    primaryContainer = RadarGreenDim,
    onPrimaryContainer = RadarTextPrimary,
    secondary = RadarTextSecondary,
    onSecondary = RadarTextPrimary,
    background = RadarGraphiteBg,
    onBackground = RadarTextPrimary,
    surface = RadarSurfaceDark,
    onSurface = RadarTextPrimary,
    surfaceVariant = RadarCardDark,
    onSurfaceVariant = RadarTextSecondary,
    outline = RadarBorderDark
)

@Composable
fun RadarCockpitTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        content = content
    )
}
