package com.example.util

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.luminance
import com.example.ui.theme.MonochromeDarkPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioArtworkColorTest {
    @Test fun greenArtworkProducesDarkGreenPlayerBackgroundAndReadablePalette() {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.rgb(12, 180, 60)) }
        val palette = AudioArtworkColor.palette(MonochromeDarkPalette, bitmap)

        assertTrue(palette != null)
        assertTrue(palette!!.isDark)
        assertTrue(palette.background.green > palette.background.red)
        assertTrue(palette.background.green > palette.background.blue)
        assertTrue(palette.background.green < 0.25f)
        assertTrue(palette.textPrimary.red > palette.background.red)
    }

    @Test fun thePlayerFadesDownIntoItsOwnBackgroundAndStaysReadable() {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.rgb(240, 210, 40)) }
        val palette = AudioArtworkColor.palette(MonochromeDarkPalette, bitmap)!!
        val shades = palette.backgroundGradient!!
        assertEquals(palette.background, shades.last())
        shades.forEach { shade ->
            assertTrue((palette.textPrimary.luminance() + 0.05f) / (shade.luminance() + 0.05f) >= 7f)
            assertTrue((palette.textSecondary.luminance() + 0.05f) / (shade.luminance() + 0.05f) >= 4.5f)
        }
    }

    @Test fun grayscaleArtworkUsesTheAppThemeInsteadOfInventingAHue() {
        val bitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.GRAY) }
        assertNull(AudioArtworkColor.palette(MonochromeDarkPalette, bitmap))
    }
}
