package com.example.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

private const val KEEP_AHEAD_US = 4_000_000L

/** True while less than [KEEP_AHEAD_US] of playing time is ready and the app still has a third of its memory free. */
internal fun keepsLoadingPastLimit(bufferedUs: Long, speed: Float, usedBytes: Long, maxBytes: Long): Boolean =
    bufferedUs < (KEEP_AHEAD_US * speed.coerceAtLeast(1f)).toLong() && usedBytes < maxBytes / 3 * 2

/**
 * Buffering for everything HiOne plays, from small clips to 4K films.
 *
 * Memory for the film has a fixed limit, and the last seconds already watched (kept for a quick
 * rewind) count toward it. A 4K film can fill that limit with what was already watched: loading then
 * stopped until less than half a second was left, and the picture stuck again and again. Now the
 * next [KEEP_AHEAD_US] always keep loading, as long as the app has enough memory left.
 */
@OptIn(UnstableApi::class)
internal class BigFileLoadControl(
    minBufferMs: Int,
    maxBufferMs: Int,
    startBufferMs: Int,
    restartBufferMs: Int,
    targetBufferBytes: Int,
    backBufferMs: Int,
) : DefaultLoadControl(
    DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
    minBufferMs, /* minBufferForLocalPlaybackMs = */ minBufferMs,
    maxBufferMs, /* maxBufferForLocalPlaybackMs = */ maxBufferMs,
    startBufferMs, /* bufferForPlaybackForLocalPlaybackMs = */ startBufferMs,
    restartBufferMs, /* bufferForPlaybackAfterRebufferForLocalPlaybackMs = */ restartBufferMs,
    targetBufferBytes,
    /* prioritizeTimeOverSizeThresholds = */ false,
    /* prioritizeTimeOverSizeThresholdsForLocalPlayback = */ false,
    backBufferMs,
    /* retainBackBufferFromKeyframe = */ true,
) {
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (super.shouldContinueLoading(parameters)) return true
        val runtime = Runtime.getRuntime()
        return keepsLoadingPastLimit(
            bufferedUs = parameters.bufferedDurationUs,
            speed = parameters.playbackSpeed,
            usedBytes = runtime.totalMemory() - runtime.freeMemory(),
            maxBytes = runtime.maxMemory(),
        )
    }
}
