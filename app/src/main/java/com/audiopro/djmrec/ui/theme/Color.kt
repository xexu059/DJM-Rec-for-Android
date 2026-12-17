package com.audiopro.djmrec.ui.theme

import androidx.compose.ui.graphics.Color

// ── Palette ──────────────────────────────────────────────────────────────────────
// Brand palette: every functional pair passes WCAG AA on dark surfaces (measured in
// UX-UI-AUDIT.md). Consume the SEMANTIC roles below or MaterialTheme.colorScheme,
// not these raw values, so meaning never drifts between screens.

// CDJ-3000 look: black screen, graphite panels, orange selection, blue information,
// LED-style status colours. White text, nothing decorative.
val BackgroundDark = Color(0xFF000000)
val SurfaceDark = Color(0xFF101113)
val SurfaceVariantDark = Color(0xFF1B1D21)
val SurfaceHighDark = Color(0xFF272A2F)
val TextPrimary = Color(0xFFF2F2F2)
val TextSecondary = Color(0xFF8A9099)

/** Selection and active controls, like the orange highlights on the CDJ-3000 screen. */
val AccentOrange = Color(0xFFFF7A1A)
/** Information and links, like the CDJ waveform blue. */
val AccentBlue = Color(0xFF2E9BFF)
/** Neutral silver for secondary controls. */
val AccentSilver = Color(0xFFD4D7DB)

// Green = armed / ready / connected. Amber = warning / attention.
// Red = on air & recording (and destructive). Keep the three roles separate.
val AccentGreen = Color(0xFF3CC48A)
val AccentAmber = Color(0xFFFFC233)
val AccentRed = Color(0xFFE8343B)

/** On-air / recording status color. */
val StatusLive = AccentRed

/** Hairlines, tile borders and dividers (white at 25%). */
val OutlineSubtle = Color(0x40F5F6FA)

// Waveform spectrum colors (data visualization only, not general accents).
val WaveformLow = Color(0xFFFF315E)
val WaveformMid = Color(0xFF29F19C)
val WaveformHigh = Color(0xFF25A7FF)

// CDJ-3000 "3Band" waveform: rekordbox's colour for each set of bands reaching a height.
val WaveformCdjLow = Color(0xFF0055E1)
val WaveformCdjMid = Color(0xFFFFA600)
val WaveformCdjHi = Color(0xFFFFFFFF)
val WaveformCdjLowMid = Color(0xFFB4690A)
val WaveformCdjLowHi = Color(0xFFD2DCFA)
val WaveformCdjMidHi = Color(0xFFFFF0D7)
val WaveformCdjAll = Color(0xFFF5EBD7)

// VU meter gradient stops (green -> amber -> red as level approaches 0 dBFS).
val MeterGreen = AccentGreen
val MeterAmber = AccentAmber
val MeterRed = AccentRed
