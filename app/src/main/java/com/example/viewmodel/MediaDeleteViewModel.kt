package com.example.viewmodel

import android.app.Application
import android.net.Uri
import android.os.Environment
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PendingRemovals
import com.example.filemanager.LeftoverRecycleBin
import com.example.filemanager.MediaDeleter
import com.example.model.AudioItem
import com.example.model.VideoItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Permanently deletes the videos and songs someone picked and confirmed. */
class MediaDeleteViewModel(application: Application) : AndroidViewModel(application) {
    data class Progress(val done: Int, val total: Int)

    private val deleter = MediaDeleter(application)
    val consentRequests = deleter.requests
    fun finishConsent(approved: Boolean) = deleter.finishPrompt(approved)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress = _progress.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    private var job: Job? = null

    init {
        // The Recycle Bin is gone: put back whatever an earlier version left in it.
        viewModelScope.launch(Dispatchers.IO) {
            // Names of files the bin had handed to Android's own trash; nothing reads them now.
            application.deleteSharedPreferences("device_media_trash")
            val restored = LeftoverRecycleBin(Environment.getExternalStorageDirectory(), application.filesDir).putBack()
            if (restored.isEmpty()) return@launch
            deleter.scan(restored)
            _message.value = "The Recycle Bin has been removed. " +
                if (restored.size == 1) "The file in it was put back in its folder."
                else "The ${restored.size} files in it were put back in their folders."
        }
    }

    fun deleteVideos(videos: Collection<VideoItem>, onDeleted: (List<VideoItem>) -> Unit = {}) =
        delete(videos, { it.path }, { it.uri }, onDeleted)

    fun deleteAudio(tracks: Collection<AudioItem>, onDeleted: (List<AudioItem>) -> Unit = {}) =
        delete(tracks, { it.path }, { it.uri }, onDeleted)

    fun cancel() {
        // Android's own dialog has its own Cancel.
        if (!deleter.awaitingConsent) job?.cancel()
    }

    fun dismissMessage() {
        _message.value = null
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun <T> delete(
        items: Collection<T>,
        pathOf: (T) -> String,
        uriOf: (T) -> Uri,
        onDeleted: (List<T>) -> Unit,
    ) {
        if (job?.isCompleted == false) {
            _message.value = "Still deleting. Please wait."
            return
        }
        val requested = items.distinctBy { pathOf(it).ifBlank { uriOf(it).toString() } }
        if (requested.isEmpty()) return
        val paths = requested.map(pathOf).filter(String::isNotBlank).toSet()
        PendingRemovals.begin(paths)
        _progress.value = Progress(0, requested.size)
        // ATOMIC: the finally block must run even if Cancel arrives before the work starts.
        job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            val deleted = mutableListOf<T>()
            val removedDirectly = mutableListOf<String>()
            var refused = false
            var stopped = false
            try {
                // Files Android has to confirm are gathered into one request.
                val viaAndroid = LinkedHashMap<Uri, T>()
                for (item in requested) {
                    ensureActive()
                    val path = pathOf(item)
                    if (deleter.deleteFile(path)) {
                        deleted += item
                        removedDirectly += path
                        _progress.value = Progress(deleted.size, requested.size)
                    } else {
                        deleter.find(path, uriOf(item))?.let { viaAndroid[it] = item }
                    }
                }
                if (viaAndroid.isNotEmpty()) {
                    refused = !deleter.deleteWithConsent(viaAndroid.keys.toList()) { batch ->
                        batch.forEach { uri -> viaAndroid[uri]?.let { deleted += it } }
                        _progress.value = Progress(deleted.size, requested.size)
                    }
                }
            } catch (cancel: CancellationException) {
                stopped = true
                throw cancel
            } catch (_: Exception) {
                // The message below counts only what was really deleted.
            } finally {
                withContext(NonCancellable) {
                    deleter.scan(removedDirectly)
                    withContext(Dispatchers.Main) {
                        onDeleted(deleted)
                        PendingRemovals.finish(paths)
                        _progress.value = null
                        _message.value = resultMessage(requested.size, deleted.size, stopped, refused)
                    }
                }
            }
        }
    }

    private fun resultMessage(asked: Int, deleted: Int, stopped: Boolean, refused: Boolean): String = when {
        deleted == asked -> if (asked == 1) "Deleted" else "Deleted $asked items"
        stopped -> "Stopped. $deleted deleted; the rest were kept."
        deleted > 0 -> "Deleted $deleted of $asked. The others were kept."
        refused -> "Nothing was deleted."
        else -> "Couldn't delete. Check file access and try again."
    }
}
