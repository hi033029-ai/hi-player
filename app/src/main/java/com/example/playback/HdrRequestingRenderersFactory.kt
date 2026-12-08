package com.example.playback

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * DefaultRenderersFactory whose platform video renderer asks the decoder to keep an HDR
 * video's own transfer (PQ or HLG) in its output (Android 13+, KEY_COLOR_TRANSFER_REQUEST).
 *
 * Without the request a decoder chooses by itself. Some (seen on MediaTek) hand an SDR copy
 * to a GPU consumer such as the picture pipeline's SurfaceTexture, so HiOne's HDR picture
 * modes could only start from an SDR picture. A decoder that can't honour the request keeps
 * its usual output; the pipeline still detects an SDR copy and shows it as SDR.
 */
@UnstableApi
open class HdrRequestingRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val built = ArrayList<Renderer>()
        super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, built)
        // Replace only the platform renderer; extension renderers keep their place and order.
        built.forEach { renderer ->
            out += if (renderer.javaClass == MediaCodecVideoRenderer::class.java) {
                HdrRequestingVideoRenderer(context, codecAdapterFactory, mediaCodecSelector,
                    allowedVideoJoiningTimeMs, enableDecoderFallback, eventHandler, eventListener)
            } else renderer
        }
    }
}

@UnstableApi
private class HdrRequestingVideoRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    mediaCodecSelector: MediaCodecSelector,
    allowedJoiningTimeMs: Long,
    enableDecoderFallback: Boolean,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
) : MediaCodecVideoRenderer(
    context, codecAdapterFactory, mediaCodecSelector, allowedJoiningTimeMs, enableDecoderFallback,
    eventHandler, eventListener, DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
) {
    override fun getMediaFormat(
        format: Format,
        codecMimeType: String,
        codecMaxValues: MediaCodecVideoRenderer.CodecMaxValues,
        codecOperatingRate: Float,
        deviceNeedsNoPostProcessWorkaround: Boolean,
        tunnelingAudioSessionId: Int,
    ): MediaFormat {
        val mediaFormat = super.getMediaFormat(format, codecMimeType, codecMaxValues, codecOperatingRate,
            deviceNeedsNoPostProcessWorkaround, tunnelingAudioSessionId)
        if (Build.VERSION.SDK_INT >= 33) {
            val keep = when (format.colorInfo?.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> MediaFormat.COLOR_TRANSFER_ST2084
                C.COLOR_TRANSFER_HLG -> MediaFormat.COLOR_TRANSFER_HLG
                else -> null
            }
            if (keep != null) mediaFormat.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, keep)
        }
        return mediaFormat
    }
}
