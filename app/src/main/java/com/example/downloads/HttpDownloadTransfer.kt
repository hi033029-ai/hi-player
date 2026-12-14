package com.example.downloads

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.net.Uri

/** Optional direct destination mirror; implementations must fail closed without aborting the resumable spool. */
internal interface DownloadByteMirror : AutoCloseable {
    val isHealthy: Boolean
    fun reset()
    fun alignTo(spool: File)
    fun write(offset: Long, bytes: ByteArray, count: Int)
    fun updateMetadata(fileName: String, mimeType: String?)
    fun publish(): Uri?
}

/** Application-owned HTTP transport. Never delegates transfers to a system downloader. */
internal class HttpDownloadTransfer {
    private val stopped = AtomicBoolean(false)
    @Volatile private var call: okhttp3.Call? = null
    /** Parallel part requests of a split download, so Pause/Cancel stops every connection. */
    private val partCalls: MutableSet<okhttp3.Call> = ConcurrentHashMap.newKeySet()
    /** Set once a server refuses parts; later attempts of this download use one connection. */
    @Volatile private var partsUnsupported = false

    fun cancel() { stopped.set(true); call?.cancel(); partCalls.forEach { it.cancel() } }
    fun checkActive() { if (stopped.get()) throw InterruptedIOException("Transfer stopped") }

    data class Metadata(val total: Long, val etag: String?, val modified: String?, val mime: String?, val fileName: String? = null, val finalUrl: String? = null)

    fun download(
        url: String, file: File, headers: Map<String, String>, etag: String?, modified: String?,
        onMetadata: (Metadata) -> Unit, onProgress: (Long, Long) -> Unit,
        mirror: DownloadByteMirror? = null,
    ) {
        var current = Request.Builder().url(url).build().url
        val origin = current
        var offset = file.length()
        // Without a server validator it is unsafe to append to an old representation.
        val validator = etag?.takeUnless { it.startsWith("W/") } ?: modified
        if (offset > 0 && validator.isNullOrBlank()) {
            RandomAccessFile(file, "rw").use { it.setLength(0) }
            runCatching { mirror?.reset() }
            offset = 0
        }
        var redirects = 0
        while (true) {
            checkActive()
            val request = Request.Builder().url(current).header("Accept-Encoding", "identity")
            headers.forEach { (name, value) ->
                val sensitive = name.equals("Cookie", true) || name.equals("Authorization", true) || name.equals("Referer", true)
                if (!sensitive || sameOrigin(origin, current)) request.header(name, value)
            }
            if (offset > 0) { request.header("Range", "bytes=$offset-"); request.header("If-Range", validator!!) }
            // Asking for "bytes=0-" shows whether the server can send parts in parallel.
            val probingParts = offset == 0L && !partsUnsupported
            if (probingParts) request.header("Range", "bytes=0-")
            val activeCall = client.newCall(request.build())
            call = activeCall
            checkActive()
            activeCall.execute().use { response ->
                if (response.code in setOf(301, 302, 303, 307, 308)) {
                    if (++redirects > 10) throw DownloadHttpException("This link keeps redirecting. Reopen the website and try a fresh download link.", false)
                    val next = response.header("Location")?.let { current.resolve(it) }
                        ?: throw DownloadHttpException("This download link is unavailable. Reopen the website and try a fresh link.", false)
                    if (current.isHttps && !next.isHttps) throw DownloadHttpException("This link isn't secure. Use a trusted secure download link.", false)
                    current = next
                } else {
                    // A changed resource or a server ignoring Range must restart, never append.
                    if (response.code == 416 && (offset > 0 || probingParts)) {
                        if (offset == 0L) partsUnsupported = true
                        RandomAccessFile(file, "rw").use { it.setLength(0) }
                        runCatching { mirror?.reset() }
                        offset = 0
                        if (++redirects > 10) throw DownloadHttpException("This download couldn't resume. Cancel it and start again from the website.", false)
                    } else {
                        if (!response.isSuccessful) {
                            val message = when (response.code) {
                                401, 403 -> "Access denied. Reopen the website to refresh the download link."
                                404, 410 -> "This file is no longer available at this link. Reopen the website and try a fresh link."
                                else -> "The download service is unavailable. Wait a moment and tap Retry."
                            }
                            throw DownloadHttpException(message, response.code == 408 || response.code == 429 || response.code >= 500)
                        }
                        val body = response.body ?: throw IOException("Empty download response")
                        var total = body.contentLength().coerceAtLeast(0)
                        if (response.code == 206) {
                            val range = parseContentRange(response.header("Content-Range"))
                                ?: throw DownloadHttpException("This download couldn't resume. Cancel it and start again from the website.", false)
                            if (range.first != offset) throw DownloadHttpException("This download couldn't resume. Cancel it and start again from the website.", false)
                            val newTag = response.header("ETag")
                            if (offset > 0 && !etag.isNullOrBlank() && newTag != null && etag != newTag) {
                                throw DownloadHttpException("The file changed. Cancel and download it again.", false)
                            }
                            total = range.second
                        } else {
                            if (offset > 0) runCatching { mirror?.reset() }
                            offset = 0
                        }
                        val metadata = Metadata(total, response.header("ETag"), response.header("Last-Modified"), response.header("Content-Type")?.substringBefore(';'), DownloadFileResolver.dispositionName(response.header("Content-Disposition")), current.toString())
                        runCatching { mirror?.updateMetadata(metadata.fileName.orEmpty(), metadata.mime) }
                        RandomAccessFile(file, "rw").use { output ->
                            output.setLength(offset)
                            output.seek(offset)
                            runCatching { mirror?.alignTo(file) }
                            onMetadata(metadata)
                            onProgress(offset, total)
                            var received = offset
                            var lastReport = System.nanoTime()
                            // One connection is often held to a low speed by the server. When it can
                            // send parts, fetch several at once and write them in order, so the saved
                            // file stays continuous and Pause/Resume works as before.
                            val partValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                                ?: response.header("Last-Modified")
                            if (response.code == 206 && !partsUnsupported && total - offset >= PARTS_MIN_BYTES) {
                                body.close()
                                received = downloadParts(current, origin, headers, partValidator, offset, total, output, mirror, onProgress)
                            } else body.byteStream().use { input ->
                                val buffer = ByteArray(256 * 1024)
                                while (true) {
                                    checkActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    runCatching { mirror?.write(received, buffer, count) }
                                    output.write(buffer, 0, count)
                                    received += count
                                    val now = System.nanoTime()
                                    if (now - lastReport >= 400_000_000L) { onProgress(received, total); lastReport = now }
                                }
                            }
                            // Closing flushes to the OS; publishing below performs the required destination write.
                            // Avoid a second full-device fsync stall for every large video.
                            if (total > 0 && received != total) throw IOException("Connection ended before the file was complete")
                            checkActive()
                            onProgress(received, if (total > 0) total else received)
                        }
                        return
                    }
                }
            }
        }
    }

    private fun requestFor(url: okhttp3.HttpUrl, origin: okhttp3.HttpUrl, headers: Map<String, String>): Request.Builder {
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
        headers.forEach { (name, value) ->
            val sensitive = name.equals("Cookie", true) || name.equals("Authorization", true) || name.equals("Referer", true)
            if (!sensitive || sameOrigin(origin, url)) request.header(name, value)
        }
        return request
    }

    /** Downloads [start, total) as parallel parts and writes them to [output] in order. Returns bytes saved. */
    private fun downloadParts(
        url: okhttp3.HttpUrl, origin: okhttp3.HttpUrl, headers: Map<String, String>, validator: String?,
        start: Long, total: Long, output: RandomAccessFile, mirror: DownloadByteMirror?,
        onProgress: (Long, Long) -> Unit,
    ): Long {
        val partCount = ((total - start + PART_BYTES - 1) / PART_BYTES).toInt()
        val workers = minOf(PART_CONNECTIONS, partCount)
        val gate = java.lang.Object()
        val ready = HashMap<Int, ByteArray>()
        var nextPart = 0
        var nextWrite = 0
        var failure: Throwable? = null
        var finished = false
        val pool = Executors.newFixedThreadPool(workers) { task -> Thread(task, "HiBrowser-Part").apply { isDaemon = true } }
        try {
            repeat(workers) {
                pool.execute {
                    try {
                        while (true) {
                            val index = synchronized(gate) {
                                // Stay a few parts ahead of the writer so memory use stays small.
                                while (failure == null && !finished && !stopped.get() && nextPart < partCount &&
                                    nextPart >= nextWrite + PARTS_AHEAD) gate.wait(250)
                                if (failure != null || finished || stopped.get() || nextPart >= partCount) -1 else nextPart++
                            }
                            if (index < 0) break
                            val from = start + index.toLong() * PART_BYTES
                            val to = minOf(from + PART_BYTES, total) - 1
                            val bytes = fetchPart(url, origin, headers, validator, from, to, total)
                            synchronized(gate) { ready[index] = bytes; gate.notifyAll() }
                        }
                    } catch (error: Throwable) {
                        synchronized(gate) { if (failure == null) failure = error; gate.notifyAll() }
                        partCalls.forEach { it.cancel() }
                    }
                }
            }
            var received = start
            var lastReport = System.nanoTime()
            while (nextWrite < partCount) {
                val bytes = synchronized(gate) {
                    while (ready[nextWrite] == null && failure == null && !stopped.get()) gate.wait(250)
                    checkActive()
                    ready.remove(nextWrite) ?: failure.let { error ->
                        throw error as? IOException ?: IOException("Download part failed", error)
                    }
                }
                runCatching { mirror?.write(received, bytes, bytes.size) }
                output.write(bytes)
                received += bytes.size
                synchronized(gate) { nextWrite++; gate.notifyAll() }
                val now = System.nanoTime()
                if (now - lastReport >= 400_000_000L) { onProgress(received, total); lastReport = now }
            }
            return received
        } finally {
            synchronized(gate) { finished = true; gate.notifyAll() }
            partCalls.forEach { it.cancel() }
            pool.shutdownNow()
        }
    }

    private fun fetchPart(
        url: okhttp3.HttpUrl, origin: okhttp3.HttpUrl, headers: Map<String, String>, validator: String?,
        from: Long, to: Long, total: Long,
    ): ByteArray {
        checkActive()
        val request = requestFor(url, origin, headers).header("Range", "bytes=$from-$to")
        validator?.let { request.header("If-Range", it) }
        val partCall = client.newCall(request.build())
        partCalls.add(partCall)
        try {
            checkActive()
            partCall.execute().use { response ->
                val range = parseContentRange(response.header("Content-Range"))
                if (response.code != 206 || range == null || range.first != from || range.second != total) {
                    // Busy, refused or changed: finish this download on one connection instead.
                    partsUnsupported = true
                    throw IOException("The server stopped sending parts")
                }
                val expected = (to - from + 1).toInt()
                val bytes = ByteArray(expected)
                var filled = 0
                val body = response.body ?: throw IOException("Empty download response")
                body.byteStream().use { input ->
                    while (filled < expected) {
                        checkActive()
                        val count = input.read(bytes, filled, expected - filled)
                        if (count < 0) break
                        filled += count
                    }
                }
                if (filled != expected) throw IOException("Connection ended before the file was complete")
                return bytes
            }
        } finally {
            partCalls.remove(partCall)
        }
    }

    companion object {
        /** Parallel parts: several connections, each part 2 MB, at most 8 parts held in memory. */
        private const val PART_CONNECTIONS = 6
        private const val PART_BYTES = 2L * 1024 * 1024
        private const val PARTS_AHEAD = 8
        private const val PARTS_MIN_BYTES = 8L * 1024 * 1024
        // HTTP/1.1 only: with HTTP/2 every download from one site shared a single connection,
        // so a second download slowed the first, and parts would not run in parallel.
        private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        internal fun sameOrigin(a: okhttp3.HttpUrl, b: okhttp3.HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
        internal fun parseContentRange(value: String?): Pair<Long, Long>? {
            val match = Regex("bytes (\\d+)-(\\d+)/(\\d+)").matchEntire(value.orEmpty()) ?: return null
            val (start, end, total) = match.destructured
            val s = start.toLongOrNull() ?: return null
            val e = end.toLongOrNull() ?: return null
            val t = total.toLongOrNull() ?: return null
            return if (s <= e && e < t) s to t else null
        }
    }
}

internal class DownloadHttpException(message: String, val retryable: Boolean) : IOException(message)
