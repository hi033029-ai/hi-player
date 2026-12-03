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
        private val reconnecting = HashSet<Long>()
        val hasResumable: Boolean get() = resumePoints.isNotEmpty() || reconnecting.isNotEmpty()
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
                            state.outcome is GeckoDownloadOutcome.Complete && state.recorded == true -> Unit
                            state.outcome is GeckoDownloadOutcome.Complete -> BrowserDownloads.finishGeckoTransfer(
                                id, BrowserDownloadStatus.FAILED, "Saved, but could not be added to download history.",
                            )
                            state.outcome == GeckoDownloadOutcome.Cancelled -> BrowserDownloads.finishGeckoTransfer(id, BrowserDownloadStatus.CANCELLED)
                            state.resume != null -> offerResume(id, state.resume,
                                if (state.resume.partial != null) "Download stopped. Tap Resume to continue."
                                else "Download failed. Tap Retry to start it again.")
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

        /** Marks the row stopped and gives it a Resume control (Downloads row and notification). */
        @MainThread
        private fun offerResume(id: Long, point: GeckoDownloadResume, message: String) {
            reconnecting -= id
            resumePoints[id] = point
            resumeControls.remove(id)?.close()
            // Without a kept part a retry starts over, so the row doesn't claim received bytes.
            BrowserDownloads.finishGeckoTransfer(id, BrowserDownloadStatus.FAILED, message, resumable = true,
                nothingKept = point.partial == null)
            // The download service, still running for this row, posts the Resume notification.
            resumeControls[id] = BrowserDownloads.registerExternalTransfer(appContext, id, ExternalBrowserDownloadControl(
                pause = {},
                resume = { main.post { continueDownload(id) } },
                cancel = { main.post { discard(id) } },
            ), sync = false)
        }

        private fun verb(point: GeckoDownloadResume) = if (point.partial != null) "Resume" else "Retry"

        /** Asks the website for the rest of the file (or all of it) through Gecko's own network stack. */
        @MainThread
        private fun continueDownload(id: Long) {
            if (isReleased) return
            val point = resumePoints[id] ?: return
            if (activeHistoryId.get() != null || controller.state is GeckoDownloadState.Active || controller.state is GeckoDownloadState.Offer) {
                offerResume(id, point, "Another download is running. Tap ${verb(point)} when it finishes.")
                return
            }
            resumePoints.remove(id)
            resumeControls.remove(id)?.close()
            reconnecting += id
            BrowserDownloads.reconnectGeckoTransfer(appContext, id)
            val partial = point.partial
            try {
                worker.execute {
                    val kept = partial?.let { runCatching { it.keptBytes() }.getOrDefault(-1L) } ?: -1L
                    // A part that can't be read back is removed; the file then starts over.
                    if (partial != null && kept <= 0) runCatching { partial.abort() }
                    val usable = if (kept > 0) point else point.withoutPart()
                    main.post { request(id, usable, kept) }
                }
            } catch (_: Exception) {
                offerResume(id, point, noConnection(point))
            }
        }

        private fun noConnection(point: GeckoDownloadResume) =
            "Couldn't reach the website. Check your connection and tap ${verb(point)}."

        @MainThread
        private fun request(id: Long, point: GeckoDownloadResume, kept: Long) {
            if (isReleased) return
            val result = runCatching {
                val request = WebRequest.Builder(point.url).apply {
                    if (kept > 0) {
                        header("Range", "bytes=$kept-")
                        point.validator?.let { header("If-Range", it) }
                    }
                }.build()
                GeckoWebExecutor(GeckoRuntimeHolder.get(appContext)).fetch(request)
            }.getOrNull()
            if (result == null) { offerResume(id, point, noConnection(point)); return }
            result.accept(
                { response -> main.post { answered(id, point, kept, response) } },
                { _ -> main.post { if (!isReleased) offerResume(id, point, noConnection(point)) } },
            )
        }

        @MainThread
        private fun answered(id: Long, point: GeckoDownloadResume, kept: Long, response: WebResponse?) {
            if (isReleased) { response?.let { runCatching { GeckoDownloadOffer(it).close() } }; return }
            if (response == null) { offerResume(id, point, noConnection(point)); return }
            val source = GeckoDownloadOffer(response)
            if (activeHistoryId.get() != null) {
                runCatching { source.close() }
                offerResume(id, point, "Another download is running. Tap ${verb(point)} when it finishes.")
                return
            }
            activeHistoryId.set(id)
            if (controller.resumeTransfer(point, kept, source)) {
                reconnecting -= id
            } else {
                activeHistoryId.compareAndSet(id, null)
                val busy = controller.state is GeckoDownloadState.Active || controller.state is GeckoDownloadState.Offer
                offerResume(id, point, if (busy) "Another download is running. Tap ${verb(point)} when it finishes."
                    else "The website no longer gives this file. Open the website again to download it.")
            }
        }

        /** Cancel or Remove on a stopped row: delete the kept part. */
        @MainThread
        private fun discard(id: Long) {
            reconnecting -= id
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
