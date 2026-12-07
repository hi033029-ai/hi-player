package com.example.player

import android.content.Context
import android.media.MediaFormat
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Many HDR10/HLG files (MKV especially) signal a PQ/HLG transfer but omit the
 * colour range or primaries. Media3's effects pipeline treats any ColorInfo
 * without a complete data space as SDR BT.709, so a graded HDR stream was
 * decoded as if PQ code values were SDR gamma: the picture went dark and flat
 * the moment a picture mode was enabled. Direct output is unaffected because
 * MediaCodec interprets the stream itself.
 *
 * Fill only the missing fields with the values HDR10/HLG require (BT.2020,
 * limited range). Complete metadata, SDR and HDR static info pass unchanged.
 */
@UnstableApi
internal fun completeHdrColorInfo(format: Format): Format {
    val info = format.colorInfo ?: return format
    if (!ColorInfo.isTransferHdr(info) || info.isDataSpaceValid) return format
    val completed = info.buildUpon()
        .setColorSpace(info.colorSpace.takeIf { it != Format.NO_VALUE } ?: C.COLOR_SPACE_BT2020)
        .setColorRange(info.colorRange.takeIf { it != Format.NO_VALUE } ?: C.COLOR_RANGE_LIMITED)
        .build()
    return format.buildUpon().setColorInfo(completed).build()
}

@UnstableApi
internal class HdrColorInfoVideoRenderer(
    context: Context,
    codecAdapterFactory: MediaCodecAdapter.Factory,
    mediaCodecSelector: MediaCodecSelector,
    allowedJoiningTimeMs: Long,
    enableDecoderFallback: Boolean,
    eventHandler: Handler?,
    eventListener: VideoRendererEventListener?,
    maxDroppedFramesToNotify: Int,
) : MediaCodecVideoRenderer(context, codecAdapterFactory, mediaCodecSelector, allowedJoiningTimeMs,
    enableDecoderFallback, eventHandler, eventListener, maxDroppedFramesToNotify) {
    // This is the format handed to the video effects sink; codec configuration is untouched.
    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        super.onOutputFormatChanged(completeHdrColorInfo(format), mediaFormat)
    }
}

/** DefaultRenderersFactory whose platform video renderer keeps HDR colour metadata usable by grading. */
@UnstableApi
internal open class HdrAwareRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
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
        val start = out.size
        super.buildVideoRenderers(context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, allowedVideoJoiningTimeMs, out)
        // Keep extension renderers and their order; replace only the platform renderer.
        for (index in start until out.size) {
            if (out[index].javaClass == MediaCodecVideoRenderer::class.java) {
                out[index] = HdrColorInfoVideoRenderer(context, codecAdapterFactory, mediaCodecSelector,
                    allowedVideoJoiningTimeMs, enableDecoderFallback, eventHandler, eventListener,
                    DefaultRenderersFactory.MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY)
            }
        }
    }
}
