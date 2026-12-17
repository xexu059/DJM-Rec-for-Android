package com.audiopro.djmrec.ui.theme

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val DjmRecColorScheme = darkColorScheme(
    primary = AccentOrange,
    onPrimary = BackgroundDark,
    primaryContainer = SurfaceHighDark,
    onPrimaryContainer = TextPrimary,
    secondary = AccentBlue,
    onSecondary = BackgroundDark,
    // Selected chips and segmented controls: neutral graphite, not Material's default purple.
    secondaryContainer = SurfaceHighDark,
    onSecondaryContainer = TextPrimary,
    tertiary = AccentGreen,
    onTertiary = BackgroundDark,
    surfaceContainerLowest = BackgroundDark,
    surfaceContainerLow = SurfaceDark,
    surfaceContainer = SurfaceDark,
    surfaceContainerHigh = SurfaceVariantDark,
    surfaceContainerHighest = SurfaceHighDark,
    surfaceTint = AccentOrange,
    background = BackgroundDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    outline = OutlineSubtle,
    error = AccentRed,
    onError = BackgroundDark
)

/** Tight, hardware-like radii, as on the CDJ-3000 touch screen. */
private val DjmRecShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(8.dp),
    large = RoundedCornerShape(10.dp),
    extraLarge = RoundedCornerShape(14.dp)
)

/** A pro-audio, permanently-dark theme — matches the visual language of hardware DJ gear. */
@Composable
fun DjmRecTheme(content: @Composable () -> Unit) {
    // Intentionally ignore system light/dark mode: a VU meter and transport UI needs a
    // consistent, low-glare dark surface regardless of device theme, same as any DAW.
    MaterialTheme(
        colorScheme = DjmRecColorScheme,
        typography = DjmRecTypography,
        shapes = DjmRecShapes,
        content = content
    )
}

/**
 * Android's reduced-motion signal: the user disabled animations (animator duration scale = 0)
 * in Accessibility settings. Decorative motion (blinks, pulses) must respect this; functional
 * data animation (waveform scroll, VU smoothing) may continue.
 */
@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}
