package com.example.downloads

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.example.filemanager.ArchiveExtractResult
import com.example.filemanager.DownloadArchiveExtractor
import com.example.filemanager.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** Extractions started from the downloads list. They keep going if the list or HiOne is closed. */
internal object DownloadExtractions {
    sealed interface State {
        val name: String
        data class Running(override val name: String, val files: Int = 0, val current: String = "") : State
        data class Finished(override val name: String, val result: ArchiveExtractResult) : State
    }

    private val _state = MutableStateFlow<Map<Long, State>>(emptyMap())
    val state: StateFlow<Map<Long, State>> = _state

    private fun key(id: Long) = "download-$id"

    /** [password] is used for this run only, then wiped; it is never saved. */
    fun start(context: Context, download: BrowserDownload, password: CharArray? = null) {
        if (_state.value[download.id] is State.Running || ExtractionJobs.isRunning(key(download.id))) { password?.fill('\u0000'); return }
        val source = download.savedUri?.let(Uri::parse) ?: run { password?.fill('\u0000'); return }
        val app = context.applicationContext
        // Shown at once, before any file is read.
        _state.update { it + (download.id to State.Running(download.fileName)) }
        ExtractionJobs.launch(app, key(download.id), download.fileName) {
            try {
                val result = DownloadArchiveExtractor.extract(app, source, download.fileName, download.mimeType, password = password) { files, current ->
                    ExtractionJobs.progress(key(download.id), files)
                    _state.update { map ->
                        if (map[download.id] is State.Running) map + (download.id to State.Running(download.fileName, files, current)) else map
                    }
                }
                _state.update { it + (download.id to State.Finished(download.fileName, result)) }
                when (result) {
                    is ArchiveExtractResult.Done -> ExtractionJobs.notifyFinished(app, key(download.id),
                        "Extracted ${result.files} ${if (result.files == 1) "file" else "files"}",
                        "${download.fileName} · saved in ${result.folder}", openDownloads = true)
                    is ArchiveExtractResult.Failed -> ExtractionJobs.notifyFinished(app, key(download.id),
                        "Couldn't extract ${download.fileName}", result.reason.userMessage(), openDownloads = true)
                }
            } catch (cancelled: CancellationException) {
                val done = (_state.value[download.id] as? State.Running)?.files ?: 0
                _state.update { it - download.id }
                // Stopping does not remove what was already written; say so.
                if (done > 0) Toast.makeText(app, "Extraction stopped. $done ${if (done == 1) "file" else "files"} already extracted stay in your Download folder.", Toast.LENGTH_LONG).show()
                throw cancelled
            } finally {
                password?.fill('\u0000')
            }
        }
    }

    fun cancel(id: Long) = ExtractionJobs.cancel(key(id))
    fun dismiss(id: Long) { if (_state.value[id] is State.Finished) _state.update { it - id } }
}
