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
    modifier: Modifier = Modifier,
) {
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
                        onFailed = { failed() })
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
            // The drawing buffer is decoupled from the on-screen size: Android scales it to
            // the view, so size-mode changes and pinch zoom don't rebuild the GL surface on
            // every step. A new buffer is made only when the shape changes or the size is
            // off by more than ~12%. Very large zoom levels don't need more than a 4K frame.
            val cap = minOf(1f, 3840f / displaySize.width.coerceAtLeast(1), 2160f / displaySize.height.coerceAtLeast(1))
            val want = IntSize((displaySize.width * cap).toInt().coerceAtLeast(1),
                (displaySize.height * cap).toInt().coerceAtLeast(1))
            val have = surfaceView.tag as? IntSize
            val keep = have != null &&
                kotlin.math.abs(have.width.toFloat() / have.height - want.width.toFloat() / want.height) < 0.01f &&
                kotlin.math.abs(want.width.toFloat() / have.width - 1f) < 0.12f
            if (!keep) {
                surfaceView.holder.setFixedSize(want.width, want.height)
                surfaceView.tag = want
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
