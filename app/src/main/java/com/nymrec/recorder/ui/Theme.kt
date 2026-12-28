package com.nymrec.recorder.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.core.ThemeMode

val PresetAccents = listOf(
    0xFFFF3D6E.toInt(), // NymRec rose-red
    0xFF7C5CFF.toInt(), // Nym violet
    0xFF2F7BFF.toInt(), // azure
    0xFF00B3A4.toInt(), // teal
    0xFF2EAD5B.toInt(), // green
    0xFFFF8A00.toInt(), // amber
    0xFFE040FB.toInt(), // magenta
    0xFF6B7A8F.toInt(), // graphite
)

data class GlassConfig(val intensity: Float, val radius: Int, val dark: Boolean)
val LocalGlass = staticCompositionLocalOf { GlassConfig(0.6f, 24, true) }

private fun schemeFromAccent(accent: Color, dark: Boolean, amoled: Boolean): ColorScheme {
    return if (dark) {
        val bg = if (amoled) Color.Black else Color(0xFF0E1020)
        darkColorScheme(
            primary = lerp(accent, Color.White, 0.25f),
            onPrimary = Color(0xFF10101A),
            primaryContainer = lerp(accent, Color.Black, 0.55f),
            onPrimaryContainer = lerp(accent, Color.White, 0.8f),
            secondary = lerp(accent, Color.White, 0.45f),
            secondaryContainer = lerp(accent, bg, 0.75f),
            onSecondaryContainer = Color(0xFFE6E3F5),
            tertiary = lerp(accent, Color(0xFF00E5FF), 0.5f),
            background = bg,
            surface = bg,
            surfaceContainerLowest = if (amoled) Color.Black else Color(0xFF0A0B16),
            surfaceContainerLow = if (amoled) Color(0xFF070707) else Color(0xFF141628),
            surfaceContainer = if (amoled) Color(0xFF0E0E0E) else Color(0xFF191B2E),
            surfaceContainerHigh = if (amoled) Color(0xFF161616) else Color(0xFF212338),
            surfaceContainerHighest = if (amoled) Color(0xFF1E1E1E) else Color(0xFF2A2C42),
            surfaceVariant = if (amoled) Color(0xFF1A1A1A) else Color(0xFF26283D),
            onSurface = Color(0xFFE8E6F2),
            onSurfaceVariant = Color(0xFFB4B1C6),
            outline = Color(0xFF5C5A70),
            outlineVariant = Color(0xFF34344A),
        )
    } else {
        lightColorScheme(
            primary = lerp(accent, Color.Black, 0.1f),
            onPrimary = Color.White,
            primaryContainer = lerp(accent, Color.White, 0.8f),
            onPrimaryContainer = lerp(accent, Color.Black, 0.6f),
            secondary = lerp(accent, Color.Gray, 0.4f),
            secondaryContainer = lerp(accent, Color.White, 0.86f),
            onSecondaryContainer = lerp(accent, Color.Black, 0.7f),
            tertiary = lerp(accent, Color(0xFF00A3C4), 0.5f),
            background = Color(0xFFF6F5FB),
            surface = Color(0xFFF6F5FB),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFF1F0F8),
            surfaceContainer = Color(0xFFEBEAF3),
            surfaceContainerHigh = Color(0xFFE5E4EE),
            surfaceContainerHighest = Color(0xFFDFDEE9),
            surfaceVariant = Color(0xFFE4E2EE),
            onSurface = Color(0xFF1A1A24),
            onSurfaceVariant = Color(0xFF55536A),
            outline = Color(0xFF8E8BA3),
            outlineVariant = Color(0xFFCFCDDC),
        )
    }
}

@Composable
fun isDark(settings: Prefs): Boolean = when (settings.themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
}

@Composable
fun NymTheme(settings: Prefs, forceDark: Boolean = false, content: @Composable () -> Unit) {
    val dark = forceDark || isDark(settings)
    val ctx = LocalContext.current
    var scheme = if (settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else schemeFromAccent(Color(settings.accentColor), dark, settings.amoled)
    if (dark && settings.amoled && settings.dynamicColor) {
        scheme = scheme.copy(background = Color.Black, surface = Color.Black, surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color(0xFF070707), surfaceContainer = Color(0xFF0E0E0E))
    }
    val r = 24
    val shapes = Shapes(
        extraSmall = RoundedCornerShape((r / 4).dp),
        small = RoundedCornerShape((r / 2).dp),
        medium = RoundedCornerShape((r * 3 / 4).dp),
        large = RoundedCornerShape(r.dp),
        extraLarge = RoundedCornerShape((r * 4 / 3).dp),
    )
    CompositionLocalProvider(LocalGlass provides GlassConfig(settings.glassIntensity, r, dark)) {
        MaterialTheme(colorScheme = scheme, shapes = shapes) {
            CompositionLocalProvider(LocalContentColor provides scheme.onBackground, content = content)
        }
    }
}
