package com.example.browser.gecko

import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.downloads.DownloadFileResolver
import com.example.downloads.DownloadSpeedMeter
import java.net.URI
import java.net.URLDecoder
import java.io.Closeable
import java.io.InputStream
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal interface GeckoDownloadSource : Closeable {
    val mimeType: String?
    val contentDisposition: String?
    val responseUrl: String? get() = null
    val contentLength: Long?
    val statusCode: Int
    /** The Content-Range of a partial (206) answer. */
    val contentRange: String? get() = null
    /** ETag or Last-Modified, sent back as If-Range when the download is continued. */
    val resumeValidator: String? get() = null
    fun takeBody(): InputStream?
}
internal sealed interface GeckoDownloadState {
    data object Idle : GeckoDownloadState
    data class Offer(val name: String, val length: Long?, val mimeType: String? = null, val recordInHistory: Boolean = true) : GeckoDownloadState
    data class Active(val name: String, val bytes: Long, val length: Long?, val speedBytesPerSecond: Long = 0, val recordInHistory: Boolean = true, val mimeType: String? = null, val location: String = "Downloads", val paused: Boolean = false) : GeckoDownloadState
    /** [resume] is set when a recorded download stopped and can be asked for again. */
    data class Finished(val name: String, val outcome: GeckoDownloadOutcome, val location: String = "Downloads", val recorded: Boolean? = null, val inHistory: Boolean = true, val resume: GeckoDownloadResume? = null) : GeckoDownloadState
}

/**
 * What a stopped recorded download needs to continue: the file's address (memory only, never
 * saved) and the part already received when the destination kept it. The new request goes
 * through Gecko's own network stack, so no cookies or credentials leave the browser.
 */
internal class GeckoDownloadResume(
    val url: String,
    val name: String,
    val mimeType: String?,
    val length: Long?,
    val location: String,
    val validator: String?,
    val partial: GeckoResumableDestination?,
    val newDestination: (() -> GeckoDownloadDestination)?,
) {
    fun withoutPart() = GeckoDownloadResume(url, name, mimeType, length, location, validator, null, newDestination)
}
/**
 * Approved response ownership. A stopped recorded download is asked for again only when the
 * user taps Resume, through Gecko's own network stack; no persisted credentials or fake progress.
 */
internal class GeckoDownloadController(
    private val worker: Executor,
    private val dispatchMain: (() -> Unit) -> Unit,
    private val onPublished: ((GeckoPublishedDestination, String, String?, Long, String) -> Boolean)? = null,
    private val destination: (String, String?) -> GeckoDownloadDestination,
) : AutoCloseable {
    var state: GeckoDownloadState by mutableStateOf(GeckoDownloadState.Idle)
        private set
    var onStateChanged: ((GeckoDownloadState) -> Unit)? = null
    var onTransferStarted: ((() -> Unit) -> AutoCloseable)? = null
    var wrapDestination: ((GeckoDownloadDestination) -> GeckoDownloadDestination)? = null
    /** False while the download limit is reached: an approved recorded download is queued instead. */
    var canStart: () -> Boolean = { true }
    /** Receives a queued download, to be asked for again (like Retry) when a place frees up. */
    var onQueued: ((GeckoDownloadResume) -> Unit)? = null
    private val activeLease = AtomicReference<AutoCloseable?>(null)
    private var offer: GeckoDownloadSource? = null
    private var cancellation: GeckoDownloadCancellation? = null
    private val speedMeter = DownloadSpeedMeter()
    private var generation = 0L
    private var closed = false
    @MainThread fun offer(source: GeckoDownloadSource, recordInHistory: Boolean = true): Boolean {
        if (closed || offer != null || cancellation != null || source.statusCode !in 200..299) { runCatching { source.close() }; return false }
        val name = suggestedDownloadName(source)
        offer = source
        publishState(GeckoDownloadState.Offer(name, source.contentLength, source.mimeType, recordInHistory))
        return true
    }
    @MainThread fun reject() {
        offer?.let { runCatching { it.close() } }; offer = null
        if (!closed && cancellation == null) publishState(GeckoDownloadState.Idle)
    }
    @MainThread fun approve(fileName: String? = null, location: String = "Downloads", destinationOverride: (() -> GeckoDownloadDestination)? = null) {
        val source = offer ?: return
        val pending = state as? GeckoDownloadState.Offer ?: return
        offer = null
        val name = DownloadFileResolver.safeName(fileName ?: pending.name)
        // A recorded download keeps its address in memory, so Resume can ask for it again.
        val job = Job(name, location, pending.length, source.mimeType, pending.recordInHistory,
            source.responseUrl?.takeIf { pending.recordInHistory && isWebAddress(it) }, source.resumeValidator, destinationOverride)
        val queue = onQueued
        val queued = job.retry(null)
        if (queue != null && queued != null && !canStart()) {
            // The website's answer can't wait open: ask for the file again when it's this one's turn.
            runCatching { source.close() }
            publishState(GeckoDownloadState.Idle)
            queue(queued)
            return
        }
        val input = try { source.takeBody() } catch (_: Exception) { null }
        runCatching { source.close() }
        if (input == null) { publishState(job.finished(GeckoDownloadOutcome.Failed, null, job.retry(null))); return }
        launch(job, input, startBytes = 0, wrap = true) { destinationOverride?.invoke() ?: destination(name, source.mimeType) }
    }

    /**
     * Continues a stopped download with a new answer for the same address. A partial (206)
     * answer that starts where the kept part ends is appended to it; a full (200) answer for
     * the same file starts it over. Returns false, closing [source], for any other answer.
     */
    @MainThread fun resumeTransfer(point: GeckoDownloadResume, keptBytes: Long, source: GeckoDownloadSource,
                                   /** False for automatic reconnects: never start a big file over unasked. */
                                   allowRestart: Boolean = true): Boolean {
        if (closed || offer != null || cancellation != null) { runCatching { source.close() }; return false }
        val partial = point.partial?.takeIf { keptBytes > 0 }
        val range = contentRange(source.contentRange)
        val sameSize = { size: Long? -> point.length == null || size == null || size == point.length }
        // An expired link often answers 200 with a web page instead of the file.
        val page = DownloadFileResolver.normalizeMime(source.mimeType) == "text/html" &&
            DownloadFileResolver.normalizeMime(point.mimeType) != "text/html"
        val append = partial != null && source.statusCode == 206 && range?.first == keptBytes && sameSize(range?.second)
        val restart = allowRestart && source.statusCode == 200 && sameSize(source.contentLength)
        if (page || (!append && !restart)) { runCatching { source.close() }; return false }
        val input = try { source.takeBody() } catch (_: Exception) { null }
        runCatching { source.close() }
        if (input == null) return false
        val length = if (append) range?.second ?: point.length else source.contentLength ?: point.length
        val job = Job(point.name, point.location, length, point.mimeType, recordInHistory = true,
            url = point.url, validator = source.resumeValidator ?: point.validator, newDestination = point.newDestination)
        launch(job, input, startBytes = if (append) keptBytes else 0L, wrap = partial == null) {
            if (partial != null) ReopenedDestination(partial, append)
            else point.newDestination?.invoke() ?: destination(point.name, point.mimeType)
        }
        return true
    }

    private class Job(
        val name: String,
        val location: String,
        val length: Long?,
        val mimeType: String?,
        val recordInHistory: Boolean,
        val url: String?,
        val validator: String?,
        val newDestination: (() -> GeckoDownloadDestination)?,
    ) {
        fun retry(partial: GeckoResumableDestination?): GeckoDownloadResume? =
            url?.let { GeckoDownloadResume(it, name, mimeType, length, location, validator, partial, newDestination) }
        fun finished(outcome: GeckoDownloadOutcome, recorded: Boolean?, resume: GeckoDownloadResume?) =
            GeckoDownloadState.Finished(name, outcome, location, recorded, recordInHistory, resume)
    }

    private fun launch(job: Job, input: InputStream, startBytes: Long, wrap: Boolean, openTarget: () -> GeckoDownloadDestination) {
        val name = job.name
        val location = job.location
        val cancel = GeckoDownloadCancellation()
        cancel.register(input)
        cancellation = cancel
        val id = ++generation
        speedMeter.reset(startBytes, System.nanoTime())
        publishState(GeckoDownloadState.Active(name, startBytes, job.length,
            recordInHistory = job.recordInHistory, mimeType = job.mimeType, location = location))
        val rawLease = try { onTransferStarted?.invoke { cancel.cancel() } } catch (_: Exception) {
            cancel.cancel(); cancellation = null
            publishState(job.finished(GeckoDownloadOutcome.Failed, null, null)); return
        }
        val wrapper = if (wrap) wrapDestination else null
        val once = AtomicBoolean(false)
        val lease = rawLease?.let { value -> AutoCloseable { if (once.compareAndSet(false, true)) value.close() } }
        activeLease.set(lease)
        try {
            worker.execute {
                var recorded: Boolean? = null
                var target: GeckoDownloadDestination? = null
                val outcome = try {
                    val opened = openTarget()
                    target = opened
                    val output = wrapper?.invoke(opened) ?: opened
                    var lastUpdate: Long? = null
                    val transferred = transferGeckoDownload(input, output, cancel, keepOnFailure = job.url != null) { copied ->
                        val bytes = startBytes + copied
                        val now = System.nanoTime()
                        val previous = lastUpdate
                        if (previous != null && now - previous < 250_000_000L && bytes != job.length) return@transferGeckoDownload
                        lastUpdate = now
                        val speed = speedMeter.sample(bytes, now)
                        dispatchMain { if (!closed && generation == id && cancellation === cancel && !cancel.isPaused()) publishState(
                            GeckoDownloadState.Active(name, bytes, job.length, speed, job.recordInHistory, job.mimeType, location)) }
                    }
                    val total = if (transferred is GeckoDownloadOutcome.Complete) GeckoDownloadOutcome.Complete(startBytes + transferred.bytes) else transferred
                    val recorder = onPublished
                    if (job.recordInHistory && total is GeckoDownloadOutcome.Complete && opened is GeckoPublishedDestination && recorder != null) recorded = runCatching { recorder(opened, name, job.mimeType, total.bytes, location) }.getOrDefault(false)
                    total
                } catch (_: Exception) {
                    runCatching { input.close() }
                    if (cancel.isCancelled()) GeckoDownloadOutcome.Cancelled else GeckoDownloadOutcome.Failed
                } finally { runCatching { lease?.close() }; activeLease.compareAndSet(lease, null) }
                // A part kept by the destination (see transferGeckoDownload) is what Resume continues.
                val kept = if (outcome != GeckoDownloadOutcome.Failed) null else
                    ((target as? ReopenedDestination)?.kept ?: target as? GeckoResumableDestination)
                        ?.takeIf { runCatching { it.keptBytes() }.getOrDefault(-1L) > 0 }
                val resume = if (outcome == GeckoDownloadOutcome.Failed) job.retry(kept) else null
                dispatchMain {
                    if (!closed && generation == id && cancellation === cancel) { cancellation = null; publishState(job.finished(outcome, recorded, resume)) }
                    else kept?.let { part -> runCatching { worker.execute { runCatching { part.abort() } } } }
                }
            }
        } catch (_: Exception) {
            cancel.cancel(); runCatching { activeLease.getAndSet(null)?.close() }; cancellation = null
            publishState(job.finished(GeckoDownloadOutcome.Failed, null, job.retry(null)))
        }
    }

    /** "bytes START-END/TOTAL" -> START to TOTAL (null when the total is "*"). */
    private fun contentRange(value: String?): Pair<Long, Long?>? {
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE).find(value ?: return null) ?: return null
        val start = match.groupValues[1].toLongOrNull() ?: return null
        return start to match.groupValues[3].toLongOrNull()
    }

    private fun isWebAddress(value: String): Boolean = runCatching {
        val uri = URI(value)
        uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && !uri.host.isNullOrBlank()
    }.getOrDefault(false)
    @MainThread fun pause() {
        val current = state as? GeckoDownloadState.Active ?: return
        if (current.paused || cancellation?.pause() != true) return
        publishState(current.copy(speedBytesPerSecond = 0, paused = true))
    }
    @MainThread fun resume() {
        val current = state as? GeckoDownloadState.Active ?: return
        if (!current.paused || cancellation?.resume() != true) return
        speedMeter.reset(current.bytes, System.nanoTime())
        publishState(current.copy(speedBytesPerSecond = 0, paused = false))
    }
    @MainThread fun cancel() { cancellation?.cancel(); runCatching { activeLease.getAndSet(null)?.close() } }
    @MainThread fun dismissResult() { if (state is GeckoDownloadState.Finished) publishState(GeckoDownloadState.Idle) }
    @MainThread override fun close() {
        if (closed) return
        closed = true; generation++; reject(); cancel(); cancellation = null; publishState(GeckoDownloadState.Idle)
    }

    private fun publishState(next: GeckoDownloadState) {
        state = next
        runCatching { onStateChanged?.invoke(next) }
    }

    private fun suggestedDownloadName(source: GeckoDownloadSource): String {
        DownloadFileResolver.dispositionName(source.contentDisposition)?.let {
            return DownloadFileResolver.safeName(it)
        }
        val fromUrl = source.responseUrl?.let(::nameFromUrl)
            ?.takeIf { it.isNotBlank() && DownloadFileResolver.safeName(it) != "download" }
        if (fromUrl != null) return DownloadFileResolver.safeName(fromUrl)
        val extension = mimeExtension(source.mimeType)
        return DownloadFileResolver.safeName(if (extension == null) "download" else "download.$extension")
    }

    private fun nameFromUrl(value: String): String? = runCatching {
        val uri = URI(value)
        val queryName = uri.rawQuery?.split('&')?.mapNotNull { parameter ->
            val pair = parameter.split('=', limit = 2)
            if (pair.size == 2 && pair[0].lowercase(Locale.ROOT) in setOf("filename", "file", "name", "download")) {
                URLDecoder.decode(pair[1].replace("+", "%2B"), "UTF-8")
                    .takeIf { it.isNotBlank() && DownloadFileResolver.safeName(it) != "download" }
            } else null
        }?.firstOrNull()
        queryName ?: uri.rawPath?.substringAfterLast('/')?.takeIf(String::isNotBlank)
            ?.let { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }
    }.getOrNull()

    private fun mimeExtension(value: String?): String? = when (DownloadFileResolver.normalizeMime(value)) {
        "video/mp4", "application/mp4" -> "mp4"
        "video/webm", "audio/webm" -> "webm"
        "video/x-matroska" -> "mkv"
        "video/quicktime" -> "mov"
        "video/x-msvideo" -> "avi"
        "video/mpeg" -> "mpeg"
        "video/mp2t" -> "ts"
        "video/3gpp" -> "3gp"
        "audio/mpeg" -> "mp3"
        "audio/mp4" -> "m4a"
        "audio/wav" -> "wav"
        "audio/flac" -> "flac"
        "audio/ogg" -> "ogg"
        "audio/aac" -> "aac"
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/avif" -> "avif"
        "image/heic" -> "heic"
        "text/html" -> "html"
        "application/pdf" -> "pdf"
        "application/zip" -> "zip"
        else -> null
    }
}
