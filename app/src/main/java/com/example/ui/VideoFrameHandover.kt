package com.example.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup

/**
 * Copies the frame on screen just before the video moves to another surface (for
 * example onto the picture pipeline for brightness above 100%). The copy is drawn
 * over the video until the new surface has its own picture, so the change doesn't
 * flash black.
 */
internal object VideoFrameHandover {
    private const val MAX_SIDE = 1920

    /** The largest visible SurfaceView under [root]: the video. */
    private fun findVideoSurface(root: View): SurfaceView? {
        var best: SurfaceView? = null
        fun visit(view: View) {
            if (!view.isShown) return
            if (view is SurfaceView && view.width > 0 && view.height > 0) {
                val current = best
                if (current == null || view.width.toLong() * view.height > current.width.toLong() * current.height) best = view
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
        }
        visit(root)
        return best
    }

    /**
     * Calls [done] once on the main thread with the copied frame and where it sits in
     * the window, or nulls when the frame can't be copied (protected video, no surface).
     */
    fun capture(root: View, done: (Bitmap?, Rect?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish(bitmap: Bitmap?, rect: Rect?) {
            if (finished) return
            finished = true
            done(bitmap, rect)
        }
        val surface = findVideoSurface(root) ?: return finish(null, null)
        val location = IntArray(2)
        surface.getLocationInWindow(location)
        val rect = Rect(location[0], location[1], location[0] + surface.width, location[1] + surface.height)
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(surface.width, surface.height))
        val bitmap = try {
            Bitmap.createBitmap((surface.width * scale).toInt().coerceAtLeast(1),
                (surface.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            return finish(null, null)
        }
        // Never hold the brightness change back for long if the copy doesn't answer.
        main.postDelayed({ finish(null, null) }, 250)
        try {
            PixelCopy.request(surface, bitmap, { result ->
                finish(if (result == PixelCopy.SUCCESS) bitmap else null, rect)
            }, main)
        } catch (_: IllegalArgumentException) {
            finish(null, null)
        }
    }
}
