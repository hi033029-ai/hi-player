package com.example.browser.gecko

import androidx.annotation.WorkerThread
import org.mozilla.geckoview.WebResponse
import android.net.Uri
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CountDownLatch

/**
 * Owns Gecko's authenticated response stream, not a URL to be re-fetched through another
 * client's cookie jar. Keep this in memory, never persist request URLs or response headers.
 * Until a user confirms a destination, call discard() if the prompt is closed.
 */
internal class GeckoDownloadOffer(response: WebResponse) : GeckoDownloadSource {
    private var body: InputStream? = response.body
    override val mimeType: String? = response.headers["content-type"]?.substringBefore(';')?.trim()
    override val contentDisposition: String? = response.headers["content-disposition"]
    override val responseUrl: String? = response.uri
    override val contentLength: Long? = response.headers["content-length"]?.toLongOrNull()?.takeIf { it >= 0 }
    override val statusCode: Int = response.statusCode
    override val contentRange: String? = response.headers["content-range"]
    // A strong ETag, else Last-Modified: lets a resumed request check the file is unchanged.
    override val resumeValidator: String? = response.headers["etag"]?.takeIf { !it.startsWith("W/") }
        ?: response.headers["last-modified"]

    init {
        // GeckoView ends a body read after 30 s without data, and a busy site or a weak signal
        // pauses that long mid-file. Wait a minute; a longer stall reconnects (GeckoDownloadRuntime).
        runCatching { response.setReadTimeoutMillis(STALL_TIMEOUT_MS) }
    }

    private companion object {
        const val STALL_TIMEOUT_MS = 60_000L
    }

    @Synchronized override fun takeBody(): InputStream? = body.also { body = null }
    @Synchronized override fun close() {
        val stream = body
        body = null
        stream?.close()
    }
}

/** Implement with a newly-created temporary destination; never overwrite an existing user file. */
internal interface GeckoDownloadDestination {
    fun open(): OutputStream
    fun commit()
    fun abort()
    /**
     * The connection dropped mid-file: keep the bytes received so far, unpublished, for a later
     * request to continue (see GeckoResumableDestination). False when nothing was kept; the
     * caller then aborts as usual.
     */
    fun suspend(): Boolean = false
}

/** A destination that can keep a stopped download's part and continue writing it later. */
internal interface GeckoResumableDestination : GeckoDownloadDestination {
    /** Bytes in the kept part, or -1 when nothing is kept. Call on an I/O worker. */
    fun keptBytes(): Long
    /** Opens the kept part again: appending to it, or emptied to start the file over. */
    fun reopen(append: Boolean): OutputStream
}

/** The kept part of a stopped download, written again: continued, or started over. */
internal class ReopenedDestination(val kept: GeckoResumableDestination, private val append: Boolean) :
    GeckoPublishedDestination, GeckoResumableDestination {
    override fun open(): OutputStream = kept.reopen(append)
    override fun commit() = kept.commit()
    override fun abort() = kept.abort()
    override fun suspend(): Boolean = kept.suspend()
    override fun keptBytes(): Long = kept.keptBytes()
    override fun reopen(append: Boolean): OutputStream = kept.reopen(append)
    override val publishedUri: Uri? get() = (kept as? GeckoPublishedDestination)?.publishedUri
    override val treeUri: Uri? get() = (kept as? GeckoPublishedDestination)?.treeUri
}

/** Metadata for a completed destination; never contains a website URL or credentials. */
internal interface GeckoPublishedDestination : GeckoDownloadDestination {
    val publishedUri: Uri?
    val treeUri: Uri?
}

internal sealed interface GeckoDownloadOutcome {
    data class Complete(val bytes: Long) : GeckoDownloadOutcome
    data object Cancelled : GeckoDownloadOutcome
    data object Failed : GeckoDownloadOutcome
}

/** Closing the stream on cancel helps unblock an in-flight network read. */
internal class GeckoDownloadCancellation {
    private val lock = Any()
    private var cancelled = false
    private var pauseGate: CountDownLatch? = null
    private var committed = false
    private var input: InputStream? = null
    fun cancel() {
        val streams = synchronized(lock) {
            if (committed) null else {
                cancelled = true
                val gate = pauseGate
                pauseGate = null
                val source = input.also { input = null }
                gate to source
            }
        }
        streams?.first?.countDown()
        runCatching { streams?.second?.close() }
    }
    fun isCancelled(): Boolean = synchronized(lock) { cancelled }
    fun isPaused(): Boolean = synchronized(lock) { pauseGate != null }
    fun pause(): Boolean = synchronized(lock) {
        if (cancelled || committed || pauseGate != null) false
        else { pauseGate = CountDownLatch(1); true }
    }
    fun resume(): Boolean {
        val gate = synchronized(lock) {
            if (cancelled || committed) null
            else pauseGate.also { pauseGate = null }
        } ?: return false
        gate.countDown()
        return true
    }
    fun awaitActive(): Boolean {
        val gate = synchronized(lock) { if (cancelled) return false else pauseGate }
        try { gate?.await() } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return false }
        return !isCancelled()
    }
    internal fun register(stream: InputStream): Boolean = synchronized(lock) {
        if (cancelled) false else { input = stream; true }
    }
    internal fun clear() = synchronized(lock) { input = null }
    internal fun commitIfActive(commit: () -> Unit): Boolean = synchronized(lock) {
        if (cancelled || pauseGate != null) false else { commit(); committed = true; true }
    }
}

/**
 * Call on an I/O worker only, after user approval. The destination owns any temporary output;
 * commit must publish only the completed file and abort must remove the temporary file.
 * Progress reports actual bytes copied, never an invented percentage.
 */
@WorkerThread
internal fun transferGeckoDownload(
    input: InputStream?,
    destination: GeckoDownloadDestination,
    cancellation: GeckoDownloadCancellation,
    /** Keep the received part when the connection drops mid-file (see GeckoDownloadDestination.suspend). */
    keepOnFailure: Boolean = false,
    onProgress: (Long) -> Unit = {},
): GeckoDownloadOutcome {
    if (input == null) return GeckoDownloadOutcome.Failed
    var committed = false
    var bytes = 0L
    // Only a failure while bytes are copied leaves a part worth continuing; a failure to
    // open or publish the destination does not.
    var copying = false
    var droppedMidFile = false
    try {
        input.use { source ->
            if (!cancellation.register(source)) return GeckoDownloadOutcome.Cancelled
            try {
                destination.open().use { output ->
                    copying = true
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        if (!cancellation.awaitActive()) return GeckoDownloadOutcome.Cancelled
                        val read = source.read(buffer)
                        if (read < 0) break
                        if (!cancellation.awaitActive()) return GeckoDownloadOutcome.Cancelled
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        bytes += read
                        onProgress(bytes)
                    }
                    output.flush()
                    copying = false
                }
            } finally { cancellation.clear() }
        }
        while (true) {
            if (!cancellation.awaitActive()) return GeckoDownloadOutcome.Cancelled
            if (cancellation.commitIfActive { destination.commit() }) break
            if (cancellation.isCancelled()) return GeckoDownloadOutcome.Cancelled
        }
        committed = true
        return GeckoDownloadOutcome.Complete(bytes)
    } catch (_: Exception) {
        droppedMidFile = copying
        return if (cancellation.isCancelled()) GeckoDownloadOutcome.Cancelled else GeckoDownloadOutcome.Failed
    } finally {
        if (!committed) {
            val kept = keepOnFailure && droppedMidFile && bytes > 0 && !cancellation.isCancelled() &&
                runCatching { destination.suspend() }.getOrDefault(false)
            if (!kept) runCatching { destination.abort() }
        }
    }
}
