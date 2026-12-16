package com.example.playback

import android.content.Context
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener
import com.example.player.DolbyVisionSoftware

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
    // A download that is still growing is prepared again after each temporary end of file,
    // and its video track can then arrive without the colour data (HiPlayerEngine keeps its
    // known colours for the same reason). A decoder set up from that format would leave HDR
    // until the next complete format, switching the screen's mode while the file downloads.
    // Within one video, a format without transfer data keeps the HDR colours already seen.
    private var heldColor: ColorInfo? = null
    private var heldMime: String? = null
    private var heldWidth = Format.NO_VALUE
    private var heldGeneration = -1

    // Dolby Vision profile 5 on a phone without a Dolby Vision decoder: the phone's HEVC decoder
    // decodes it and DolbyVisionSoftware reads each frame's colour data (its RPU) on the way in.
    private var dolbyVisionAsHevc = false

    override fun supportsFormat(mediaCodecSelector: MediaCodecSelector, format: Format): Int =
        if (DolbyVisionSoftware.decodesAsHevc(format)) {
            super.supportsFormat(mediaCodecSelector, DolbyVisionSoftware.hevcFormat(format))
        } else {
            super.supportsFormat(mediaCodecSelector, format)
        }

    override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
        val original = formatHolder.format
        if (DolbyVisionSoftware.decodesAsHevc(original) && original != null) {
            if (!dolbyVisionAsHevc) DolbyVisionSoftware.clear()
            dolbyVisionAsHevc = true
            formatHolder.format = DolbyVisionSoftware.hevcFormat(original)
            return super.onInputFormatChanged(formatHolder)
        }
        dolbyVisionAsHevc = false
        val format = formatHolder.format
        if (format != null) {
            val generation = com.example.player.HdrOutputSupport.streamGeneration
            if (generation != heldGeneration) {
                heldGeneration = generation
                heldColor = null
            }
            val color = format.colorInfo
            val transfer = color?.colorTransfer ?: Format.NO_VALUE
            val held = heldColor
            if (transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG) {
                heldColor = color
                heldMime = format.sampleMimeType
                heldWidth = format.width
            } else if (transfer == Format.NO_VALUE && held != null && format.sampleMimeType == heldMime &&
                (format.width <= 0 || format.width == heldWidth)) {
                formatHolder.format = format.buildUpon().setColorInfo(held).build()
            }
        }
        return super.onInputFormatChanged(formatHolder)
    }

    override fun onQueueInputBuffer(buffer: DecoderInputBuffer) {
        super.onQueueInputBuffer(buffer)
        if (dolbyVisionAsHevc && !buffer.isEndOfStream) {
            runCatching { DolbyVisionSoftware.onSample(buffer.data, buffer.timeUs) }
        }
    }

    override fun renderOutputBufferV21(
        codec: MediaCodecAdapter,
        index: Int,
        presentationTimeUs: Long,
        releaseTimeNs: Long,
    ) {
        if (dolbyVisionAsHevc) DolbyVisionSoftware.onRender(presentationTimeUs + outputStreamOffsetUs, releaseTimeNs)
        super.renderOutputBufferV21(codec, index, presentationTimeUs, releaseTimeNs)
    }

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
