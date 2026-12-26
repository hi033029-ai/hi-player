package com.example.player

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** A bounded metadata probe. A slow provider never occupies the UI or spawns more threads. */
internal object LocalVideoProbe {
    private val executor = ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS,
        LinkedBlockingQueue<Runnable>(1), { task -> Thread(task, "HiPlayer-VideoProbe") }, ThreadPoolExecutor.AbortPolicy())
        .apply { allowCoreThreadTimeOut(true) }

    /** [keyFramesMs] is only known for Matroska files that list their key frames. */
    class Result(
        val useMedia3: Boolean = true,
        val displaySize: Pair<Int, Int> = 0 to 0,
        val keyFramesMs: LongArray = LongArray(0),
    )

    fun submit(context: Context, uri: Uri, result: (Result) -> Unit): Boolean = try {
        executor.execute {
            // The file's own first few bytes usually settle it. Most 4K films (HEVC, AV1, VP9) always
            // play with Media3, so neither LibVLC nor Android's extractor has to open them first.
            val header = MatroskaHeader.read(context, uri)
            val keyFramesMs = header?.keyFramesMs ?: LongArray(0)
            if (header?.alwaysMedia3 == true) {
                result(Result(true, header.videoTracks.first().displaySize, keyFramesMs))
                return@execute
            }
            // Load LibVLC's libraries here, off the main thread, before routing decides.
            VlcNativeLibraries.ensureLoaded()
            val extractor = MediaExtractor()
            val useMedia3 = try {
                extractor.setDataSource(context, uri, null)
                var video = Result(keyFramesMs = keyFramesMs)
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) {
                        val transfer = if (format.containsKey("color-transfer")) format.getInteger("color-transfer") else 0
                        fun dimension(key: String, fallback: Int) =
                            if (format.containsKey(key)) format.getInteger(key) else fallback
                        val sarWidth = dimension("sar-width", 1).coerceAtLeast(1)
                        val sarHeight = dimension("sar-height", 1).coerceAtLeast(1)
                        val width = Math.round(dimension(MediaFormat.KEY_WIDTH, 0) * sarWidth.toDouble() / sarHeight).toInt()
                        val height = dimension(MediaFormat.KEY_HEIGHT, 0)
                        val size = if (dimension("rotation-degrees", 0) % 180 != 0) height to width else width to height
                        video = Result(mime != "video/avc" || transfer == 6 || transfer == 7, size, keyFramesMs)
                        break
                    }
                }
                video
            } catch (_: Exception) { Result(keyFramesMs = keyFramesMs) }
              finally { extractor.release() }
            result(useMedia3)
        }
        true
    } catch (_: java.util.concurrent.RejectedExecutionException) { false }

    /** Runs [then] once LibVLC's libraries are loaded, or right away when the probe is busy. */
    fun afterVlcLoaded(then: () -> Unit) {
        try { executor.execute { VlcNativeLibraries.ensureLoaded(); then() } }
        catch (_: java.util.concurrent.RejectedExecutionException) { then() }
    }
}
