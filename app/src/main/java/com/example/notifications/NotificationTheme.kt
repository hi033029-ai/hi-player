package com.example.notifications

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.example.ui.theme.HiThemePalette

/**
 * The app theme's colors, saved for notifications. Services can't read the Compose
 * theme, so HiPlayerTheme stores an opaque copy each time the theme changes.
 */
object NotificationTheme {
    data class Colors(
        val surface: Int,
        val accent: Int,
        val onAccent: Int,
        val text: Int,
        val textSecondary: Int,
        val isDark: Boolean,
    )

    private const val PREFS = "notification_theme"

    // Monochrome dark, the app's default look, until the theme has been saved once.
    private val DEFAULT = Colors(
        surface = 0xFF171A20.toInt(),
        accent = 0xFFF2F4F8.toInt(),
        onAccent = 0xFF0C0E12.toInt(),
        text = 0xFFF2F4F8.toInt(),
        textSecondary = 0xFFB1BAC8.toInt(),
        isDark = true,
    )

    fun save(context: Context, palette: HiThemePalette) {
        val base = palette.background.copy(alpha = 1f)
        val surface = palette.surface.compositeOver(base)
        val accent = palette.primary.compositeOver(surface)
        val onAccent = if (accent.luminance() > 0.45f) Color(0xFF0C0E12) else Color.White
        val colors = Colors(
            surface = surface.toArgb(),
            accent = accent.toArgb(),
            onAccent = onAccent.toArgb(),
            text = palette.textPrimary.compositeOver(surface).toArgb(),
            textSecondary = palette.textSecondary.compositeOver(surface).toArgb(),
            isDark = surface.luminance() < 0.5f,
        )
        if (colors == load(context)) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("surface", colors.surface).putInt("accent", colors.accent).putInt("onAccent", colors.onAccent)
            .putInt("text", colors.text).putInt("textSecondary", colors.textSecondary).putBoolean("dark", colors.isDark)
            .apply()
    }

    fun load(context: Context): Colors {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains("surface")) return DEFAULT
        return Colors(
            surface = prefs.getInt("surface", DEFAULT.surface),
            accent = prefs.getInt("accent", DEFAULT.accent),
            onAccent = prefs.getInt("onAccent", DEFAULT.onAccent),
            text = prefs.getInt("text", DEFAULT.text),
            textSecondary = prefs.getInt("textSecondary", DEFAULT.textSecondary),
            isDark = prefs.getBoolean("dark", DEFAULT.isDark),
        )
    }
}
