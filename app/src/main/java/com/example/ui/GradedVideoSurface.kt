package com.example.ui

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.player.HdrOutputSupport
import com.example.player.HdrVideoRenderer
import com.example.player.PictureGrade
import com.example.player.VideoColorSpec

/**
 * Video surface for picture modes and brightness boost. The decoder renders into
 * [HdrVideoRenderer]'s input; only the surface changes when this appears or goes
 * away, so playback continues without rebuilding the decoder.
 * Recreate it (key) when [player] or [wantHdr] changes.
 */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun GradedVideoSurface(
    player: ExoPlayer,
    grade: PictureGrade,
    color: VideoColorSpec,
    videoSize: IntSize,
    displaySize: IntSize,
    wantHdr: Boolean,
    onOutputHdr: (Boolean) -> Unit,
    onFailed: () -> Unit,
    onAttached: () -> Unit = {},
    onFirstFrame: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val firstFrame by rememberUpdatedState(onFirstFrame)
    val attached by rememberUpdatedState(onAttached)
    val outputHdr by rememberUpdatedState(onOutputHdr)
    val failed by rememberUpdatedState(onFailed)
    AndroidView(
        factory = { context ->
            val caps = HdrOutputSupport.caps()
            val renderer = HdrVideoRenderer(caps)
            val surfaceView = SurfaceView(context)
            // Match the buffer format the renderer's EGL config will use: 10-bit only when the
            // picture leaves as HDR, the plain 8-bit surface for SDR output.
            surfaceView.holder.setFormat(
                if (wantHdr && caps.pqSurface && caps.es3 && caps.tenBit) PixelFormat.RGBA_1010102 else PixelFormat.RGBA_8888)
            val host = FrameLayout(context)
            host.addView(surfaceView, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
            val link = GradedSurfaceLink(player, renderer)
            host.tag = link
            surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    renderer.start(holder.surface, wantHdr,
                        onInput = { decoderSurface, hdr ->
                            link.attach(decoderSurface)
                            outputHdr(hdr)
                            attached()
                        },
                        onFailed = { failed() },
                        onFirstFrame = { firstFrame() })
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = renderer.redraw()
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    // Detach the decoder before the renderer frees its input surface.
                    link.detach()
                    renderer.stop()
                }
            })
            host
        },
        update = { host ->
            val link = host.tag as GradedSurfaceLink
            val surfaceView = host.getChildAt(0) as SurfaceView
            surfaceView.setVideoDisplaySize(displaySize, null)
            // The drawing buffer keeps the video's own shape, at most the screen's size, and
            // Android scales it into the view. A resize glide then never rebuilds it, and a
            // paused picture can't be left at an old size in the corner of the new one.
            val metrics = host.resources.displayMetrics
            val longSide = maxOf(metrics.widthPixels, metrics.heightPixels).toFloat()
            val shortSide = minOf(metrics.widthPixels, metrics.heightPixels).toFloat()
            val fixed = if (videoSize.width > 0 && videoSize.height > 0) {
                val landscape = videoSize.width >= videoSize.height
                val boxW = if (landscape) longSide else shortSide
                val boxH = if (landscape) shortSide else longSide
                val fit = minOf(1f, boxW / videoSize.width, boxH / videoSize.height)
                IntSize((videoSize.width * fit).toInt().coerceAtLeast(1), (videoSize.height * fit).toInt().coerceAtLeast(1))
            } else {
                // Size not known yet: follow the layout, capped at a 4K frame.
                val scale = minOf(1f, 3840f / displaySize.width.coerceAtLeast(1), 2160f / displaySize.height.coerceAtLeast(1))
                if (scale < 1f) IntSize((displaySize.width * scale).toInt().coerceAtLeast(1),
                    (displaySize.height * scale).toInt().coerceAtLeast(1)) else null
            }
            if (surfaceView.tag != fixed) {
                if (fixed != null) surfaceView.holder.setFixedSize(fixed.width, fixed.height)
                else surfaceView.holder.setSizeFromLayout()
                surfaceView.tag = fixed
            }
            link.renderer.update(grade, color, videoSize.width, videoSize.height)
        },
        onRelease = { host ->
            val link = host.tag as GradedSurfaceLink
            link.detach()
            link.renderer.release()
        },
        modifier = modifier,
    )
}

@androidx.annotation.OptIn(UnstableApi::class)
private class GradedSurfaceLink(private val player: ExoPlayer, val renderer: HdrVideoRenderer) {
    private var attached: Surface? = null
    fun attach(surface: Surface) {
        attached = surface
        player.setVideoSurface(surface)
    }
    fun detach() {
        // Clears only if this surface is still the player's output.
        attached?.let { player.clearVideoSurface(it) }
        attached = null
    }
}
