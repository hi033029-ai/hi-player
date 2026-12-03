package com.example.player

import com.example.model.AspectRatioMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoGeometryTest {
    private fun aspect(g: VideoGeometry) = g.pictureWidth.toFloat() / g.pictureHeight

    @Test fun everyModeExceptStretchKeepsTheVideoShape() {
        val screens = listOf(2400 to 1080, 1080 to 2400, 2560 to 1600, 1920 to 1080, 3200 to 1440)
        val videos = listOf(3840 to 2160, 3840 to 1600, 1440 to 1080, 1080 to 1920)
        for ((sw, sh) in screens) for ((vw, vh) in videos) for (mode in AspectRatioMode.entries) {
            if (mode == AspectRatioMode.STRETCH) continue
            val g = VideoGeometryCalculator.compute(sw, sh, vw, vh, mode)!!
            assertEquals("$mode $sw x $sh / $vw x $vh", vw.toFloat() / vh, aspect(g), 0.01f)
        }
    }

    @Test fun fitTouchesTwoEdgesAndCropFillsTheScreen() {
        val fit = VideoGeometryCalculator.compute(2400, 1080, 3840, 2160, AspectRatioMode.FIT)!!
        assertEquals(1920, fit.pictureWidth); assertEquals(1080, fit.pictureHeight)
        val crop = VideoGeometryCalculator.compute(2400, 1080, 3840, 2160, AspectRatioMode.FILL_CROP)!!
        assertEquals(2400, crop.windowWidth); assertEquals(1080, crop.windowHeight)
        assertTrue(crop.pictureHeight >= 1080)
        assertFalse(crop.needsMattes(2400, 1080))
    }

    @Test fun imaxAndCinemaFramesKeepTheirShapeWithoutSquashingThePicture() {
        val frames = listOf(
            AspectRatioMode.IMAX_DIGITAL to 1.90f,
            AspectRatioMode.IMAX_ORIGINAL to 1.43f,
            AspectRatioMode.CINEMA_21_9 to (21f / 9f),
        )
        for ((mode, frameRatio) in frames) {
            val g = VideoGeometryCalculator.compute(2400, 1080, 3840, 2160, mode)!!
            assertEquals("$mode frame", frameRatio, g.windowWidth.toFloat() / g.windowHeight, 0.01f)
            assertEquals("$mode picture", 16f / 9f, aspect(g), 0.01f)
            if (mode == AspectRatioMode.CINEMA_21_9) assertTrue(g.needsMattes(2400, 1080))
        }
    }

    @Test fun rotatedAndAnamorphicVideosUseTheirShownShape() {
        val portrait = VideoGeometryCalculator.compute(2400, 1080, 1920, 1080, AspectRatioMode.FIT, rotationDegrees = 90)!!
        assertEquals(1080f / 1920f, aspect(portrait), 0.01f)
        val dvd = VideoGeometryCalculator.compute(2400, 1080, 720, 576, AspectRatioMode.FIT, pixelWidthHeightRatio = 64f / 45f)!!
        assertEquals(16f / 9f, aspect(dvd), 0.01f)
    }

    @Test fun unknownSizeIsNotStretched() {
        val g = VideoGeometryCalculator.compute(2400, 1080, 0, 0, AspectRatioMode.FIT)!!
        assertEquals(16f / 9f, aspect(g), 0.01f)
    }
}
