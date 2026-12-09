package com.example.downloads

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.example.filemanager.ArchiveExtractResult
import com.example.filemanager.DownloadArchiveExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Extractions started from the downloads list. They keep going if the list is closed. */
internal object DownloadExtractions {
    sealed interface State {
        val name: String
        data class Running(override val name: String, val files: Int = 0, val current: String = "") : State
        data class Finished(override val name: String, val result: ArchiveExtractResult) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<Long, Job>()
    private val _state = MutableStateFlow<Map<Long, State>>(emptyMap())
    val state: StateFlow<Map<Long, State>> = _state

    fun start(context: Context, download: BrowserDownload) {
        if (_state.value[download.id] is State.Running) return
        val source = download.savedUri?.let(Uri::parse) ?: return
        val app = context.applicationContext
        // Shown at once, before any file is read.
        _state.update { it + (download.id to State.Running(download.fileName)) }
        jobs[download.id] = scope.launch {
            try {
                val result = DownloadArchiveExtractor.extract(app, source, download.fileName, download.mimeType) { files, current ->
                    _state.update { map ->
                        if (map[download.id] is State.Running) map + (download.id to State.Running(download.fileName, files, current)) else map
                    }
                }
                _state.update { it + (download.id to State.Finished(download.fileName, result)) }
            } catch (cancelled: CancellationException) {
                val done = (_state.value[download.id] as? State.Running)?.files ?: 0
                _state.update { it - download.id }
                // Stopping does not remove what was already written; say so.
                if (done > 0) Toast.makeText(app, "Extraction stopped. $done files already extracted stay in your Download folder.", Toast.LENGTH_LONG).show()
                throw cancelled
            } finally {
                jobs.remove(download.id)
            }
        }
    }

    fun cancel(id: Long) { jobs[id]?.cancel() }
    fun dismiss(id: Long) { if (_state.value[id] is State.Finished) _state.update { it - id } }
}
