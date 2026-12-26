package com.example.ui.theme

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb

/**
 * "Colourful" theme style. Simple (the default) leaves every theme exactly as it was.
 * Colourful tints each preset with its own colours and paints a matching wallpaper
 * behind the main screens. Text colours are never changed, so contrast stays as tuned.
 */
data class ColourfulStyle(val first: Color, val second: Color, val third: Color)

/** Null in Simple style. */
val LocalColourfulStyle = compositionLocalOf<ColourfulStyle?> { null }

private fun saturation(c: Color): Float {
    val max = maxOf(c.red, c.green, c.blue)
    val min = minOf(c.red, c.green, c.blue)
    return if (max <= 0f) 0f else (max - min) / max
}

private fun shiftHue(c: Color, degrees: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(c.toArgb(), hsv)
    hsv[0] = (hsv[0] + degrees + 360f) % 360f
    hsv[1] = hsv[1].coerceAtLeast(0.45f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** The three wallpaper colours for a theme; grey themes borrow teal. */
fun colourfulStyleFor(palette: HiThemePalette): ColourfulStyle {
    val first = if (saturation(palette.primary) >= 0.25f) palette.primary
        else if (palette.isDark) Color(0xFF4DD0E1) else Color(0xFF00838F)
    val second = if (saturation(palette.secondary) >= 0.25f && palette.secondary != palette.primary) palette.secondary
        else shiftHue(first, 150f)
    return ColourfulStyle(first, second, shiftHue(first, -45f))
}

/** The same theme with its background, cards and borders tinted by its own colours. */
fun colourfulPalette(palette: HiThemePalette, style: ColourfulStyle = colourfulStyleFor(palette)): HiThemePalette {
    val dark = palette.isDark
    val background = lerp(palette.background, style.first, if (dark) 0.14f else 0.10f)
    return palette.copy(
        background = background,
        backgroundGradient = listOf(
            lerp(palette.background, style.first, if (dark) 0.20f else 0.16f),
            lerp(palette.background, style.second, if (dark) 0.18f else 0.14f),
        ),
        surface = lerp(palette.surface, style.first, if (dark) 0.08f else 0.05f),
        surfaceElevated = lerp(palette.surfaceElevated, style.second, if (dark) 0.14f else 0.10f),
        surfaceBorder = lerp(palette.surfaceBorder, style.first, 0.35f),
        primary = if (saturation(palette.primary) >= 0.25f) palette.primary else style.first,
    )
}

/** Main screen backgrounds: the theme's colour in Simple, the theme's wallpaper in Colourful. */
@Composable
fun Modifier.hiScreenBackground(): Modifier {
    val palette = LocalHiPalette.current
    val style = LocalColourfulStyle.current ?: return this.background(palette.background)
    val glow = if (palette.isDark) 0.32f else 0.24f
    val gradient = palette.backgroundGradient ?: listOf(palette.background, palette.background)
    return this.drawBehind {
        drawRect(Brush.verticalGradient(gradient))
        fun blob(color: Color, x: Float, y: Float, scale: Float) {
            val center = Offset(size.width * x, size.height * y)
            val radius = size.maxDimension * scale
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = glow), Color.Transparent), center, radius), radius, center)
        }
        blob(style.first, 0.95f, 0.05f, 0.55f)
        blob(style.second, 0.0f, 0.55f, 0.50f)
        blob(style.third, 0.85f, 1.0f, 0.50f)
    }
}

/** For screens drawn over [hiScreenBackground]: see-through in Colourful so the wallpaper shows. */
@Composable
fun hiScreenContainerColor(): Color =
    if (LocalColourfulStyle.current != null) Color.Transparent else LocalHiPalette.current.background

/** Fill for bars that also take [hiBarBackground]: the plain surface in Simple, see-through in Colourful. */
@Composable
fun hiBarSurfaceColor(): Color =
    if (LocalColourfulStyle.current != null) Color.Transparent else LocalHiPalette.current.surface

/** A bar's colours from left to right: the plain surface in Simple, a band of the theme's own colours in Colourful. */
@Composable
fun hiBarColors(): List<Color> {
    val palette = LocalHiPalette.current
    val style = LocalColourfulStyle.current ?: return listOf(palette.surface, palette.surface)
    val mix = if (palette.isDark) 0.30f else 0.22f
    return listOf(
        lerp(palette.surface, style.first, mix).copy(alpha = 0.85f),
        lerp(palette.surface, style.second, mix).copy(alpha = 0.85f),
    )
}

/** Header and tab strip: nothing added in Simple; the bar's colours in Colourful. */
@Composable
fun Modifier.hiBarBackground(shape: Shape = RectangleShape): Modifier =
    if (LocalColourfulStyle.current == null) this else background(Brush.horizontalGradient(hiBarColors()), shape)

/** Unselected tabs and the search box: the raised surface in Simple, tinted with the theme in Colourful. */
@Composable
fun hiChipColor(): Color {
    val palette = LocalHiPalette.current
    val style = LocalColourfulStyle.current ?: return palette.surfaceElevated
    return lerp(palette.surfaceElevated, style.second, if (palette.isDark) 0.28f else 0.20f)
}
