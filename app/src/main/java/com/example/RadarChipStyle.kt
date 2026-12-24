package com.example

import androidx.compose.material3.FilterChipDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.SelectableChipColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Estilo unico de estado selecionado para chips alternaveis (so aparencia).
 * Selecionado = fundo verde da marca preenchido + texto/icone escuros.
 * Nao selecionado = fundo escuro com contorno.
 */
private val RadarChipOnGreen = Color(0xFF04140C)
private val RadarChipUnselectedBg = Color.White.copy(alpha = 0.05f)
private val RadarChipUnselectedBorder = Color.White.copy(alpha = 0.18f)

@Composable
fun radarChipColors(): SelectableChipColors = FilterChipDefaults.filterChipColors(
    containerColor = RadarChipUnselectedBg,
    labelColor = Color.LightGray,
    iconColor = Color.LightGray,
    selectedContainerColor = RadarGreenPrimary,
    selectedLabelColor = RadarChipOnGreen,
    selectedLeadingIconColor = RadarChipOnGreen,
    selectedTrailingIconColor = RadarChipOnGreen
)

@Composable
fun radarChipBorder(selected: Boolean): BorderStroke = FilterChipDefaults.filterChipBorder(
    enabled = true,
    selected = selected,
    borderColor = RadarChipUnselectedBorder,
    selectedBorderColor = RadarGreenPrimary
)
