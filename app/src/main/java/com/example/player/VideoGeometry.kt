package com.example.player

import com.example.model.AspectRatioMode
import kotlin.math.roundToInt

/**
 * Where the video goes on the screen, for every picture size mode.
 *
 * [pictureWidth] x [pictureHeight] is the size the whole decoded frame is drawn at,
 * centered in the screen. It always keeps the video's real shape, except in
 * Stretch. [windowWidth] x [windowHeight] is the centered part of the screen that
 * shows video; anything of the picture outside it is covered black. Both may be
 * larger than the screen (the screen edge then crops).
 */
data class VideoGeometry(
    val pictureWidth: Int,
    val pictureHeight: Int,
    val windowWidth: Int,
    val windowHeight: Int,
) {
    /** True when part of the picture lies inside the screen but outside the window. */
    fun needsMattes(screenWidth: Int, screenHeight: Int): Boolean =
        (pictureWidth > windowWidth && windowWidth < screenWidth) ||
            (pictureHeight > windowHeight && windowHeight < screenHeight)
}

object VideoGeometryCalculator {
    /** Used until the stream reports its size, so the picture is never stretched. */
    private const val ASSUMED_ASPECT = 16f / 9f

    /**
     * @param videoWidth stored (pre-rotation) frame width; 0 when not known yet.
     * @param pixelWidthHeightRatio sample aspect ratio (anamorphic video), 1 for square pixels.
     * @param rotationDegrees rotation the decoder applies when it draws the frame.
     * @param zoom pinch zoom, 1 = no zoom.
     */
    fun compute(
        screenWidth: Int,
        screenHeight: Int,
        videoWidth: Int,
        videoHeight: Int,
        mode: AspectRatioMode,
        pixelWidthHeightRatio: Float = 1f,
        rotationDegrees: Int = 0,
        zoom: Float = 1f,
    ): VideoGeometry? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val pixelRatio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
        val known = videoWidth > 0 && videoHeight > 0
        val normalizedRotation = ((rotationDegrees % 360) + 360) % 360
        val rotated = normalizedRotation == 90 || normalizedRotation == 270
        // Shown frame size in square pixels, after rotation.
        val shownWidth = if (!known) 0f else if (rotated) videoHeight.toFloat() else videoWidth * pixelRatio
        val shownHeight = if (!known) 0f else if (rotated) videoWidth * pixelRatio else videoHeight.toFloat()
        val aspect = if (known) shownWidth / shownHeight else ASSUMED_ASPECT
        val screen = Size(screenWidth.toFloat(), screenHeight.toFloat())

        val (picture, window) = when (mode) {
            AspectRatioMode.STRETCH -> screen to screen
            AspectRatioMode.FILL_CROP -> cover(screen, aspect) to screen
            AspectRatioMode.ORIGINAL -> {
                val fit = contain(screen, aspect)
                val native = if (known && shownWidth <= fit.width && shownHeight <= fit.height) Size(shownWidth, shownHeight) else fit
                native to native
            }
            AspectRatioMode.IMAX_DIGITAL, AspectRatioMode.IMAX_ORIGINAL, AspectRatioMode.CINEMA_21_9 -> {
                // Show the film in that frame shape: the frame fits the screen and the
                // picture fills the frame at its own shape; extra edges are covered.
                val frame = contain(screen, requireNotNull(mode.targetRatio))
                cover(frame, aspect) to frame
            }
            AspectRatioMode.FIT -> contain(screen, aspect).let { it to it }
        }
        val scale = zoom.takeIf { it.isFinite() && it > 0f } ?: 1f
        // Pinch zoom grows the visible area with the picture, up to the screen.
        fun zoomed(length: Float, screenLength: Float) =
            if (scale >= 1f) minOf(length * scale, maxOf(screenLength, length)) else length * scale
        val zoomedWindow = Size(zoomed(window.width, screen.width), zoomed(window.height, screen.height))
        return VideoGeometry(
            pictureWidth = (picture.width * scale).roundToInt().coerceAtLeast(1),
            pictureHeight = (picture.height * scale).roundToInt().coerceAtLeast(1),
            windowWidth = zoomedWindow.width.roundToInt().coerceAtLeast(1),
            windowHeight = zoomedWindow.height.roundToInt().coerceAtLeast(1),
        )
    }

    private data class Size(val width: Float, val height: Float)

    /** Largest box of [aspect] inside [box]. */
    private fun contain(box: Size, aspect: Float): Size =
        if (box.width / box.height > aspect) Size(box.height * aspect, box.height) else Size(box.width, box.width / aspect)

    /** Smallest box of [aspect] covering [box]. */
    private fun cover(box: Size, aspect: Float): Size =
        if (box.width / box.height > aspect) Size(box.width, box.width / aspect) else Size(box.height * aspect, box.height)
}
