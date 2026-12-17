package com.audiopro.djmrec.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.audiopro.djmrec.R

/**
 * IBM Plex Sans (SIL Open Font License): a sober, engineered grotesque. Every style uses
 * tabular figures, so timers, levels and readouts keep their width while they change.
 */
val AppFont = FontFamily(
    Font(R.font.plex_sans_regular, FontWeight.Normal),
    Font(R.font.plex_sans_medium, FontWeight.Medium),
    Font(R.font.plex_sans_semibold, FontWeight.SemiBold),
    Font(R.font.plex_sans_bold, FontWeight.Bold)
)

private fun style(weight: FontWeight, size: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = AppFont,
    fontWeight = weight,
    fontSize = size.sp,
    letterSpacing = tracking.em,
    fontFeatureSettings = "tnum"
)

/**
 * Quiet hierarchy: few weights, titles at Medium rather than Bold, small labels slightly
 * tracked like hardware legends.
 */
val DjmRecTypography = Typography(
    displaySmall = style(FontWeight.Normal, 36, -0.01),
    headlineLarge = style(FontWeight.Normal, 30, -0.01),
    headlineSmall = style(FontWeight.Medium, 22),
    titleLarge = style(FontWeight.Medium, 18),
    titleMedium = style(FontWeight.Medium, 16),
    titleSmall = style(FontWeight.Medium, 14),
    bodyLarge = style(FontWeight.Normal, 16),
    bodyMedium = style(FontWeight.Normal, 14),
    bodySmall = style(FontWeight.Normal, 12),
    labelLarge = style(FontWeight.Medium, 14, 0.01),
    labelMedium = style(FontWeight.Medium, 12, 0.02),
    labelSmall = style(FontWeight.Medium, 11, 0.04)
)
