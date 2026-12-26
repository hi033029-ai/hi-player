package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.example.data.AppPlayerSettings
import com.example.data.AppThemeMode
import org.junit.Assert.*
import org.junit.Test

class SystemThemeContrastTest {
    @Test fun systemIsFirstAndDefault() {
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.entries.first())
        assertEquals(AppThemeMode.SYSTEM, AppPlayerSettings().themeMode)
        assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromId(null))
    }
    @Test fun systemResolvesBothModesAndRemovedMonoIdsFollowSystem() {
        assertEquals(MonochromeDarkPalette, getPaletteForTheme(AppThemeMode.SYSTEM, true))
        assertEquals(MonochromeLightPalette, getPaletteForTheme(AppThemeMode.SYSTEM, false))
        for (id in listOf("CYAN_NEON_DARK", "WARM_SUNSET_LIGHT", "MONOCHROME_DARK", "MONOCHROME_LIGHT"))
            assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromId(id))
        assertEquals(
            listOf("SYSTEM", "BLACK_GOLD", "DEEP_SEA", "WARM_NEUTRAL", "BOLD_BERRY", "SAGE_LINEN", "PORCELAIN_BLUE",
                "EMERALD_NIGHT", "OCEAN_TEAL", "SUNSET_EMBER", "CRIMSON_NOIR", "MOCHA", "MINT_FRESH", "SKY_CORAL", "CUSTOM"),
            AppThemeMode.selectableThemes.map { it.id },
        )
        AppThemeMode.selectableThemes.forEach { assertEquals(it, AppThemeMode.fromId(it.id)) }
        for (id in listOf("HI_PLAYER_BLUE", "OBSIDIAN", "MIDNIGHT", "JADE", "AMETHYST", "PORCELAIN", "SOFT_LAVENDER", "ROSE_PAPER"))
            assertEquals(AppThemeMode.SYSTEM, AppThemeMode.fromId(id))
    }
    @Test fun simpleOffersOnlySystemAndOneDarkTheme() {
        assertEquals(listOf(AppThemeMode.SYSTEM, AppThemeMode.CRIMSON_NOIR), AppThemeMode.simpleThemes)
        assertTrue(getPaletteForTheme(AppThemeMode.CRIMSON_NOIR).isDark)
    }
    @Test fun aColourfulThemeComesBackAfterSimple() {
        val dark = AppPlayerSettings(themeMode = AppThemeMode.DEEP_SEA)
        val light = AppPlayerSettings(themeMode = AppThemeMode.SAGE_LINEN)
        assertEquals(AppThemeMode.CRIMSON_NOIR, dark.shownTheme(colourful = false))
        assertEquals(AppThemeMode.SYSTEM, light.shownTheme(colourful = false))
        assertEquals(AppThemeMode.DEEP_SEA, dark.shownTheme(colourful = true))
        assertEquals(AppThemeMode.SAGE_LINEN, light.shownTheme(colourful = true))
        AppThemeMode.simpleThemes.forEach { assertEquals(it, AppPlayerSettings(themeMode = it).shownTheme(colourful = false)) }
    }
    @Test fun systemCardsAreTintedAndReadable() {
        val palette = getPaletteForTheme(AppThemeMode.SYSTEM, systemDark = false)
        assertNotEquals("Cards must not be plain white", Color.White, palette.surface)
        for (text in listOf(palette.textPrimary, palette.textSecondary, palette.textTertiary))
            for (fill in listOf(palette.background, palette.surface, palette.surfaceElevated)) {
                val a = text.luminance(); val b = fill.luminance()
                assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
            }
        assertEquals("Colourful keeps its own look", Color.White, getPaletteForTheme(AppThemeMode.SYSTEM, false, colourful = true).surface)
    }
    @Test fun labelsContrastWithActualFillIncludingTransparency() {
        assertEquals(Color.Black, contrastContentColor(Color.White, Color.Black))
        assertEquals(Color.White, contrastContentColor(Color.Black, Color.White))
        assertEquals(Color.White, contrastContentColor(Color.White.copy(alpha = 0.05f), Color.Black))
        assertEquals(Color.Black, contrastContentColor(Color.Black.copy(alpha = 0.05f), Color.White))
    }
}
