package com.example.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi

internal fun isDolbyVisionFormat(format: Format?): Boolean {
    if (format == null) return false
    val mime = format.sampleMimeType.orEmpty()
    val codec = format.codecs.orEmpty().lowercase()
    return mime.contains("dolby-vision") || codec.split(',').any { value ->
        val part = value.trim()
        part.startsWith("dvhe") || part.startsWith("dvh1") || part.startsWith("dvav") || part.startsWith("dva1")
    }
}

internal fun isHdrVideoFormat(format: Format?): Boolean =
    format != null && (ColorInfo.isTransferHdr(format.colorInfo) || isDolbyVisionFormat(format))

private val gradedHdrOutputSupport = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()

/**
 * Whether Media3 keeps an HDR signal after a picture preset (video effect) is installed.
 * It tone-maps to SDR when the stream has no valid color data or the device's GL driver
 * cannot write this transfer (BT.2020 PQ/HLG EGL extensions). This mirrors Media3's own
 * output choice so the window is not left in HDR mode for SDR frames, which the display
 * dims and which made every preset look darker than Original.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal fun gradedOutputKeepsHdr(format: Format?): Boolean {
    val color = format?.colorInfo ?: return false
    if (!color.isDataSpaceValid || !ColorInfo.isTransferHdr(color)) return false
    val hlgAsPq = color.colorTransfer == C.COLOR_TRANSFER_HLG && Build.VERSION.SDK_INT < 34
    val key = if (hlgAsPq) -color.colorTransfer else color.colorTransfer
    return gradedHdrOutputSupport.getOrPut(key) {
        try {
            when (color.colorTransfer) {
                C.COLOR_TRANSFER_ST2084 -> GlUtil.isBt2020PqExtensionSupported()
                C.COLOR_TRANSFER_HLG -> (hlgAsPq && GlUtil.isBt2020PqExtensionSupported()) ||
                    GlUtil.isBt2020HlgExtensionSupported()
                else -> false
            }
        } catch (error: Exception) {
            Log.w("HiPlayerColor", "HDR output check failed: " + error.javaClass.simpleName)
            false
        }
    }
}

internal fun hasKnownVideoColorMetadata(format: Format?): Boolean =
    format != null && ((format.colorInfo?.colorTransfer ?: Format.NO_VALUE) != Format.NO_VALUE || isDolbyVisionFormat(format))

/** Owns the playback window's color mode and restores it when the player closes. */
@UnstableApi
class HdrColorModeManager(private val activity: Activity) {
    private val window = activity.window
    private val originalMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        window.colorMode
    } else ActivityInfo.COLOR_MODE_DEFAULT
    private val mainHandler = Handler(Looper.getMainLooper())

    var isSwitching by mutableStateOf(false)
        private set

    fun update(hdr: Boolean, wideGamut: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        mainHandler.removeCallbacksAndMessages(null)
        val desired = when {
            hdr && displaySupportsHdr() -> ActivityInfo.COLOR_MODE_HDR
            wideGamut && !hdr -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            else -> ActivityInfo.COLOR_MODE_DEFAULT
        }
        isSwitching = window.colorMode != desired
        if (isSwitching) mainHandler.post {
            window.colorMode = desired
            isSwitching = false
        }
    }

    private fun displaySupportsHdr(): Boolean = runCatching {
        activity.windowManager.defaultDisplay.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
    }.getOrDefault(false)

    fun release() {
        mainHandler.removeCallbacksAndMessages(null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) window.colorMode = originalMode
        isSwitching = false
    }
}

fun Context.findActivity(): Activity {
    var ctx = this
    while (ctx is ContextWrapper) {
        if (ctx is Activity) return ctx
        ctx = ctx.baseContext
    }
    throw IllegalStateException("Context is not an Activity and has no Activity in its chain")
}
