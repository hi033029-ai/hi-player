package com.example.browser.gecko

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import androidx.annotation.MainThread
import com.example.downloads.BrowserDownloadStatus
import com.example.downloads.BrowserDownloads
import com.example.downloads.ExternalBrowserDownloadControl
import com.example.player.DownloadingFilesRegistry
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import org.mozilla.geckoview.GeckoWebExecutor
import org.mozilla.geckoview.WebRequest
import org.mozilla.geckoview.WebResponse

/** Process-scoped owner for the authenticated response stream, independent of browser UI lifetime. */
internal object GeckoDownloadRuntime {
    private var current: Runtime? = null

    @MainThread
    fun attach(context: Context): Runtime = synchronized(this) {
        val runtime = current?.takeUnless { it.isReleased } ?: Runtime(context.applicationContext).also { current = it }
        runtime.addClient()
        runtime
    }

    @MainThread
    fun detach(runtime: Runtime) {
        runtime.removeClient()
        if (runtime.clientCount == 0) {
            when (val state = runtime.controller.state) {
                is GeckoDownloadState.Active -> if (!state.recordInHistory) runtime.controller.cancel()
                else Unit // Keep recorded transfers alive for notification controls.
                is GeckoDownloadState.Offer -> runtime.controller.reject()
                else -> dispose(runtime)
            }
        }
    }

    @MainThread
    private fun dispose(runtime: Runtime) = synchronized(this) {
        if (runtime.clientCount != 0 || runtime.isReleased || runtime.controller.state is GeckoDownloadState.Active ||
            runtime.hasResumable) return@synchronized
        runtime.shutdown()
        if (current === runtime) current = null
    }

    internal class Runtime(context: Context) {
        private val appContext = context.applicationContext
        private val main = Handler(Looper.getMainLooper())
        private val worker = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "gecko-download").apply { isDaemon = true } }
        private var privateTransferPaused = false
        private val activeHistoryId = AtomicReference<Long?>(null)
        // Stopped downloads that can continue, by Downloads row (main thread only, memory only).
        private val resumePoints = HashMap<Long, GeckoDownloadResume>()
        private val resumeControls = HashMap<Long, AutoCloseable>()
        private val fetching = HashSet<Long>()
        // Automatic reconnects: tries in a row, bytes at the last stop, the scheduled try.
        private val autoTries = HashMap<Long, Int>()
        private val lastStopBytes = HashMap<Long, Long>()
        private val pendingReconnects = HashMap<Long, Runnable>()
        val hasResumable: Boolean get() = resumePoints.isNotEmpty() || fetching.isNotEmpty()
        @Volatile var clientCount: Int = 0
            private set
        @Volatile var isReleased: Boolean = false
            private set
        val controller: GeckoDownloadController

        init {
            controller = GeckoDownloadController(worker, { action -> main.post(action) }, onPublished = { target, fallback, mime, bytes, location ->
                val uri = target.publishedUri
                if (uri == null) false else {
                    val name = runCatching {
                        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                            if (cursor.moveToFirst()) cursor.getString(0) else null
                        }
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallback
                    BrowserDownloads.recordPublishedStream(appContext, uri, target.treeUri, name, mime, bytes, location, activeHistoryId.get())
                }
            }) { name, mime ->
                check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                GeckoMediaStoreDestination(appContext, name, mime)
            }
            controller.onStateChanged = ::onStateChanged
            controller.wrapDestination = { target ->
                val id = activeHistoryId.get()
                val row = BrowserDownloads.downloads.value.firstOrNull { it.id == id }
                if (row?.isVideo == true) GrowingGeckoDestination(target, BrowserDownloads.geckoTransferPart(appContext, row.id))
                else target
            }
            controller.onTransferStarted = { cancelTransfer ->
                val id = activeHistoryId.get()
                if (id == null) GeckoTransferForegroundService.acquire(
                    appContext, cancelTransfer, controller::pause, controller::resume,
                    isPaused = { (controller.state as? GeckoDownloadState.Active)?.paused == true },
                )
                else BrowserDownloads.registerExternalTransfer(
                    appContext,
                    id,
                    ExternalBrowserDownloadControl(
                        pause = { main.post { controller.pause() } },
                        resume = { main.post { controller.resume() } },
                        cancel = { main.post { cancelTransfer() } },
                    ),
                )
            }
        }

        @MainThread
        fun addClient() { if (!isReleased) clientCount++ }

        @MainThread
        fun removeClient() { if (clientCount > 0) clientCount-- }

        private fun onStateChanged(state: GeckoDownloadState) {
            if (isReleased) return
            when (state) {
                is GeckoDownloadState.Active -> if (state.recordInHistory) {
                    val id = activeHistoryId.get() ?: synchronized(activeHistoryId) {
                        activeHistoryId.get() ?: BrowserDownloads.beginGeckoTransfer(
                            appContext, state.name, state.mimeType, state.length, state.location,
                        ).also(activeHistoryId::set)
                    }
                    if (state.paused) BrowserDownloads.pauseGeckoTransfer(id)
                    else BrowserDownloads.updateGeckoTransfer(
                        id, state.name, state.mimeType, state.bytes, state.length, state.speedBytesPerSecond,
                    )
                } else if (state.paused != privateTransferPaused) {
                    privateTransferPaused = state.paused
                    GeckoTransferForegroundService.refresh(appContext)
                }
                is GeckoDownloadState.Finished -> {
                    activeHistoryId.getAndSet(null)?.let { id ->
                        when {
                            state.outcome is GeckoDownloadOutcome.Complete && state.recorded == true -> forgetTries(id)
                            state.outcome is GeckoDownloadOutcome.Complete -> BrowserDownloads.finishGeckoTransfer(
                                id, BrowserDownloadStatus.FAILED, "Saved, but could not be added to download history.",
                            )
                            state.outcome == GeckoDownloadOutcome.Cancelled -> {
                                forgetTries(id)
                                BrowserDownloads.finishGeckoTransfer(id, BrowserDownloadStatus.CANCELLED)
                            }
                            state.resume != null -> stopped(id, state.resume)
                            else -> BrowserDownloads.finishGeckoTransfer(
                                id, BrowserDownloadStatus.FAILED, "Download failed. Try again from the website.",
                            )
                        }
                    }
                    if (clientCount == 0) main.post { GeckoDownloadRuntime.dispose(this) }
                }
                GeckoDownloadState.Idle -> {
                    activeHistoryId.getAndSet(null)?.let { id ->
                        BrowserDownloads.finishGeckoTransfer(
                            id, BrowserDownloadStatus.CANCELLED, "Browser closed before download finished.",
                        )
                    }
                    if (clientCount == 0) main.post { GeckoDownloadRuntime.dispose(this) }
                }
                is GeckoDownloadState.Offer -> Unit
            }
        }

        /**
         * A recorded download stopped mid-file. Connections drop and sites stall, so it first
         * reconnects by itself and continues where it stopped (AUTO_DELAYS_MS); only after those
         * tries fail in a row does it wait for the user's Resume. Progress resets the count.
         */
        @MainThread
        private fun stopped(id: Long, point: GeckoDownloadResume) {
            val bytes = BrowserDownloads.downloads.value.firstOrNull { it.id == id }?.downloadedBytes ?: 0L
            lastStopBytes[id]?.let { last -> if (bytes >= last + PROGRESS_RESETS_TRIES) autoTries[id] = 0 }
            lastStopBytes[id] = bytes
            val tries = autoTries[id] ?: 0
            if (point.partial == null || tries >= AUTO_DELAYS_MS.size) {
                offerResume(id, point, if (point.partial != null) "Download stopped. Tap Resume to continue."
                    else "Download failed. Tap Retry to start it again.")
                return
            }
            autoTries[id] = tries + 1
            resumePoints[id] = point
            pendingReconnects.remove(id)?.let(main::removeCallbacks)
            BrowserDownloads.reconnectGeckoTransfer(appContext, id, "Connection lost. Reconnecting…", startService = false)
            control(id, pause = { holdReconnect(id) })
            val task = Runnable { if (pendingReconnects.remove(id) != null) continueDownload(id, automatic = true) }
            pendingReconnects[id] = task
            main.postDelayed(task, AUTO_DELAYS_MS[tries])
        }

        /** Marks the row stopped and gives it a Resume control (Downloads row and notification). */
        @MainThread
        private fun offerResume(id: Long, point: GeckoDownloadResume, message: String) {
            pendingReconnects.remove(id)?.let(main::removeCallbacks)
            fetching -= id
            resumePoints[id] = point
            // Without a kept part a retry starts over, so the row doesn't claim received bytes.
            BrowserDownloads.finishGeckoTransfer(id, BrowserDownloadStatus.FAILED, message, resumable = true,
                nothingKept = point.partial == null)
            control(id, pause = {})
        }

        /** Row controls while no transfer runs: Resume asks again now, Cancel/Remove delete the part. */
        @MainThread
        private fun control(id: Long, pause: () -> Unit) {
            resumeControls.remove(id)?.close()
            // The download service, still running for this row, shows the change.
            resumeControls[id] = BrowserDownloads.registerExternalTransfer(appContext, id, ExternalBrowserDownloadControl(
                pause = { main.post { pause() } },
                resume = { main.post { pendingReconnects.remove(id)?.let(main::removeCallbacks); continueDownload(id, automatic = false) } },
                cancel = { main.post { discard(id) } },
            ), sync = false)
        }

        /** Pause while waiting to reconnect: stop trying until the user taps Resume. */
        @MainThread
        private fun holdReconnect(id: Long) {
            pendingReconnects.remove(id)?.let(main::removeCallbacks) ?: return
            resumePoints[id]?.let { offerResume(id, it, "Paused. Tap ${verb(it)} to continue.") }
        }

        private fun verb(point: GeckoDownloadResume) = if (point.partial != null) "Resume" else "Retry"

        private fun busyMessage(point: GeckoDownloadResume) = "Another download is running. Tap ${verb(point)} when it finishes."

        private fun noConnection(point: GeckoDownloadResume) =
            "Couldn't reach the website. Check your connection and tap ${verb(point)}."

        private fun busy() = activeHistoryId.get() != null ||
            controller.state is GeckoDownloadState.Active || controller.state is GeckoDownloadState.Offer

        private fun forgetTries(id: Long) {
            autoTries.remove(id)
            lastStopBytes.remove(id)
        }

        /** Asks the website for the rest of the file (or all of it) through Gecko's own network stack. */
        @MainThread
        private fun continueDownload(id: Long, automatic: Boolean) {
            if (isReleased || id in fetching) return
            val point = resumePoints[id] ?: return
            if (busy()) { offerResume(id, point, busyMessage(point)); return }
            fetching += id
            BrowserDownloads.reconnectGeckoTransfer(appContext, id)
            val partial = point.partial
            try {
                worker.execute {
                    val kept = partial?.let { runCatching { it.keptBytes() }.getOrDefault(-1L) } ?: -1L
                    // A part that can't be read back is removed; the file then starts over.
                    if (partial != null && kept <= 0) runCatching { partial.abort() }
                    val usable = if (kept > 0) point else point.withoutPart()
                    main.post {
                        if (resumePoints[id] === point) resumePoints[id] = usable
                        request(id, usable, kept, automatic)
                    }
                }
            } catch (_: Exception) {
                offerResume(id, point, noConnection(point))
            }
        }

        @MainThread
        private fun request(id: Long, point: GeckoDownloadResume, kept: Long, automatic: Boolean) {
            if (isReleased || resumePoints[id] == null) { fetching -= id; return }
            val result = runCatching {
                val request = WebRequest.Builder(point.url).apply {
                    if (kept > 0) {
                        header("Range", "bytes=$kept-")
                        point.validator?.let { header("If-Range", it) }
                    }
                }.build()
                GeckoWebExecutor(GeckoRuntimeHolder.get(appContext)).fetch(request)
            }.getOrNull()
            if (result == null) { unreachable(id, point, automatic); return }
            result.accept(
                { response -> main.post { answered(id, point, kept, automatic, response) } },
                { _ -> main.post { if (!isReleased && resumePoints[id] != null) unreachable(id, point, automatic) else fetching -= id } },
            )
        }

        /** No answer: an automatic try counts as another stop; a tapped Resume reports it. */
        @MainThread
        private fun unreachable(id: Long, point: GeckoDownloadResume, automatic: Boolean) {
            fetching -= id
            if (automatic) stopped(id, point) else offerResume(id, point, noConnection(point))
        }

        @MainThread
        private fun answered(id: Long, point: GeckoDownloadResume, kept: Long, automatic: Boolean, response: WebResponse?) {
            // Cancelled or removed while asking: nothing to continue.
            if (isReleased || resumePoints[id] == null) {
                fetching -= id
                response?.let { runCatching { GeckoDownloadOffer(it).close() } }
                return
            }
            if (response == null) { unreachable(id, point, automatic); return }
            fetching -= id
            val source = GeckoDownloadOffer(response)
            if (busy()) {
                runCatching { source.close() }
                offerResume(id, point, busyMessage(point))
                return
            }
            activeHistoryId.set(id)
            if (controller.resumeTransfer(point, kept, source, allowRestart = !automatic)) {
                // The transfer registers its own controls; this row's resume state is done.
                resumePoints.remove(id)
                resumeControls.remove(id)?.close()
                return
            }
            activeHistoryId.compareAndSet(id, null)
            val fullFile = source.statusCode == 200 &&
                com.example.downloads.DownloadFileResolver.normalizeMime(source.mimeType) != "text/html"
            when {
                busy() -> offerResume(id, point, busyMessage(point))
                automatic && fullFile -> {
                    // The site only sends the whole file: keep nothing, let the user choose to start over.
                    point.partial?.let { part -> runCatching { worker.execute { runCatching { part.abort() } } } }
                    offerResume(id, point.withoutPart(), "This website can't continue a stopped download. Tap Retry to start it again.")
                }
                else -> offerResume(id, point, "The website no longer gives this file. Open the website again to download it.")
            }
        }

        /** Cancel or Remove on a stopped row: delete the kept part. */
        @MainThread
        private fun discard(id: Long) {
            pendingReconnects.remove(id)?.let(main::removeCallbacks)
            fetching -= id
            forgetTries(id)
            resumeControls.remove(id)?.close()
            resumePoints.remove(id)?.partial?.let { part ->
                runCatching { worker.execute { runCatching { part.abort() } } }
            }
            BrowserDownloads.finishGeckoTransfer(id, BrowserDownloadStatus.CANCELLED)
            if (clientCount == 0) main.post { GeckoDownloadRuntime.dispose(this) }
        }

        @MainThread
        fun shutdown() {
            if (isReleased) return
            isReleased = true
            controller.close()
            worker.shutdown()
        }

        private companion object {
            // Waits before each automatic reconnect after a drop, in a row.
            val AUTO_DELAYS_MS = longArrayOf(3_000, 10_000, 30_000, 60_000, 120_000)
            // This much received since the previous stop starts the count again.
            const val PROGRESS_RESETS_TRIES = 8L * 1024 * 1024
        }
    }
}


/** A local playable prefix for recorded video streams, with the original Gecko response as the only source. */
internal class GrowingGeckoDestination(
    private val target: GeckoDownloadDestination,
    private val part: File,
) : GeckoDownloadDestination {
    override fun open(): OutputStream {
        val output = target.open()
        val mirror = runCatching { part.parentFile?.mkdirs(); part.outputStream() }.getOrNull() ?: return output
        return object : OutputStream() {
            private var growing: OutputStream? = mirror
            private var mirroredBytes = 0L

            override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                output.write(bytes, offset, length)
                growing?.let { prefix ->
                    runCatching {
                        prefix.write(bytes, offset, length)
                        mirroredBytes += length
                        DownloadingFilesRegistry.markOwnedDownloading(part.absolutePath, mirroredBytes)
                    }.onFailure {
                        growing = null
                        runCatching { prefix.close() }
                        cleanUp()
                    }
                }
            }

            override fun flush() { output.flush() }
            override fun close() {
                try { output.close() } finally { runCatching { growing?.close() } }
            }
        }
    }

    override fun commit() {
        target.commit()
        cleanUp((target as? GeckoPublishedDestination)?.publishedUri?.toString())
    }

    override fun abort() {
        try { target.abort() } finally { cleanUp() }
    }

    // The play-while-downloading copy ends here; Resume continues the kept file itself.
    override fun suspend(): Boolean = try { target.suspend() } finally { cleanUp() }

    private fun cleanUp(publishedUri: String? = null) {
        DownloadingFilesRegistry.completeOwned(part.absolutePath, publishedUri)
        part.delete()
    }
}
