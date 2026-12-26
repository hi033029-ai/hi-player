package com.example.ui.theme

import com.example.data.AppTextSize

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
import com.example.data.AppThemeMode
import com.example.ui.theme.getCustomPalette

/** Shared header geometry; dimensions scale with the persisted global text-size setting. */
data class HiUiMetrics(
    val headerHeight: Dp,
    val logoSize: Dp,
    val titleTextSize: androidx.compose.ui.unit.TextUnit
)


// Nested appearance themes use the same device density as the app root.
internal val LocalUnscaledDensity = compositionLocalOf<Density?> { null }

internal val LocalAppDensity = compositionLocalOf<Density?> { null }

val LocalHiUiMetrics = compositionLocalOf {
    HiUiMetrics(
        headerHeight = 56.dp,
        logoSize = 32.dp,
        titleTextSize = 18f.sp
    )
}

private fun createColorScheme(palette: HiThemePalette) = if (palette.isDark) {
    darkColorScheme(
        primary = palette.primary,
        onPrimary = contrastContentColor(palette.primary, palette.surface),
        primaryContainer = palette.selectionSurface,
        onPrimaryContainer = palette.textPrimary,
        secondary = palette.secondary,
        onSecondary = contrastContentColor(palette.secondary, palette.surface),
        secondaryContainer = palette.selectionSurface,
        onSecondaryContainer = palette.textPrimary,
        tertiary = palette.secondary,
        onTertiary = contrastContentColor(palette.secondary, palette.surface),
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.surfaceBorder,
        outlineVariant = palette.surfaceBorder.copy(alpha = 0.55f),
        surfaceContainerLowest = palette.background,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.surface,
        surfaceContainerHigh = palette.surfaceElevated,
        surfaceContainerHighest = palette.surfaceElevated,
        surfaceBright = palette.surfaceElevated,
        surfaceDim = palette.background,
    )
} else {
    lightColorScheme(
        primary = palette.primary,
        onPrimary = contrastContentColor(palette.primary, palette.surface),
        primaryContainer = palette.selectionSurface,
        onPrimaryContainer = palette.textPrimary,
        secondary = palette.secondary,
        onSecondary = contrastContentColor(palette.secondary, palette.surface),
        secondaryContainer = palette.selectionSurface,
        onSecondaryContainer = palette.textPrimary,
        tertiary = palette.secondary,
        onTertiary = contrastContentColor(palette.secondary, palette.surface),
        background = palette.background,
        onBackground = palette.textPrimary,
        surface = palette.surface,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.surfaceElevated,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.surfaceBorder,
        outlineVariant = palette.surfaceBorder.copy(alpha = 0.55f),
        surfaceContainerLowest = palette.background,
        surfaceContainerLow = palette.surface,
        surfaceContainer = palette.surface,
        surfaceContainerHigh = palette.surfaceElevated,
        surfaceContainerHighest = palette.surfaceElevated,
        surfaceBright = palette.surface,
        surfaceDim = palette.background,
    )
}

@Composable
fun HiPlayerTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    uiTextScale: Float = AppTextSize.scale(AppTextSize.DEFAULT),
    customPalette: HiThemePalette? = null,
    systemDarkOverride: Boolean? = null,
    colourful: Boolean = false,
    content: @Composable () -> Unit
) {
    val basePalette = if (themeMode == AppThemeMode.CUSTOM) {
        customPalette ?: IceBluePalette
    } else {
        getPaletteForTheme(themeMode, systemDarkOverride ?: isSystemInDarkTheme(), colourful)
    }
    val colourfulStyle = remember(basePalette, colourful) { if (colourful) colourfulStyleFor(basePalette) else null }
    val targetPalette = remember(basePalette, colourfulStyle) {
        colourfulStyle?.let { colourfulPalette(basePalette, it) } ?: basePalette
    }
    val palette = animatedThemePalette(targetPalette)
    // Notifications follow the app theme; services read this saved copy.
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    androidx.compose.runtime.LaunchedEffect(targetPalette) {
        com.example.notifications.NotificationTheme.save(appContext, targetPalette)
    }
    val colorScheme = remember(palette) { createColorScheme(palette) }
    val baseDensity = LocalUnscaledDensity.current ?: LocalDensity.current
    val scaledDensity = Density(
        density = baseDensity.density,
        fontScale = baseDensity.fontScale * uiTextScale
    )

    val uiMetrics = HiUiMetrics(
        headerHeight = (56.dp * uiTextScale).coerceIn(48.dp, 76.dp),
        logoSize = (32.dp * uiTextScale).coerceIn(28.dp, 46.dp),
        titleTextSize = 18.sp
    )

    CompositionLocalProvider(
        LocalHiPalette provides palette,
        LocalColourfulStyle provides colourfulStyle,
        LocalHiUiMetrics provides uiMetrics,
        LocalUnscaledDensity provides baseDensity,
        LocalAppDensity provides scaledDensity,
        LocalDensity provides scaledDensity
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = HiShapes,
            content = content
        )
    }
}

/** Pure-black palette that marks private (incognito) browser tabs. */
val PrivateBrowsingPalette = HiThemePalette(
    background = androidx.compose.ui.graphics.Color(0xFF000000),
    surface = androidx.compose.ui.graphics.Color(0xFF111114),
    surfaceElevated = androidx.compose.ui.graphics.Color(0xFF1B1B21),
    surfaceBorder = visibleThemeBorder(androidx.compose.ui.graphics.Color(0xFF111114), androidx.compose.ui.graphics.Color.White, true),
    primary = androidx.compose.ui.graphics.Color(0xFFC3B1FF),
    secondary = androidx.compose.ui.graphics.Color(0xFFD6CCFF),
    textPrimary = androidx.compose.ui.graphics.Color(0xFFF3F2F7),
    textSecondary = androidx.compose.ui.graphics.Color(0xFFB6B4C2),
    textTertiary = androidx.compose.ui.graphics.Color(0xFF928FA0),
    isDark = true
)

/**
 * Re-themes [content] with [palette] (colours only); density, text scale and
 * metrics stay those of the surrounding [HiPlayerTheme]. [content] is always
 * composed at the same place, so switching palettes keeps its state.
 */
@Composable
fun HiPaletteScope(palette: HiThemePalette, content: @Composable () -> Unit) {
    val colorScheme = remember(palette) { createColorScheme(palette) }
    CompositionLocalProvider(LocalHiPalette provides palette) {
        MaterialTheme(colorScheme = colorScheme, typography = Typography, shapes = HiShapes, content = content)
    }
}

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    HiPlayerTheme(
        themeMode = AppThemeMode.SYSTEM,
        systemDarkOverride = darkTheme,
        content = content
    )
}
