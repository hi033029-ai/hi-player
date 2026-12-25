package com.example.viewmodel

import android.app.Application
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.system.Os
import android.system.OsConstants
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.RecycleBinVisibility
import com.example.filemanager.DeviceMediaTrash
import com.example.model.FileItem
import com.example.model.FileType
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Moves videos and songs to the Recycle Bin, and restores or permanently deletes them there. */
class RecycleBinViewModel internal constructor(application: Application, val rootDir: File) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, Environment.getExternalStorageDirectory() ?: File("/storage/emulated/0"))

    data class DeleteProgress(
        val total: Int,
        val completed: Int,
        val failed: Int,
        val currentItemName: String? = null,
        val totalBytes: Long = 0L,
        val processedBytes: Long = 0L,
    )

    data class RecycleBinItem(
        val id: String,
        val name: String,
        val originalPath: String,
        val sizeBytes: Long,
        val isDirectory: Boolean,
        val deletedAt: Long,
        /** Actual entry location; supports safe reading of legacy app-private items. */
        val entryPath: String,
        val mediaUri: Uri? = null,
    )

    private var deleteJob: Job? = null

    private val deviceTrash = DeviceMediaTrash(application)
    val mediaTrashRequests = deviceTrash.requests
    fun finishMediaTrashRequest(approved: Boolean) = deviceTrash.finishPrompt(approved)
    private val _binAction = MutableStateFlow<String?>(null)
    val binAction = _binAction.asStateFlow()

    private val _deleteResultMessage = MutableStateFlow<String?>(null)
    val deleteResultMessage = _deleteResultMessage.asStateFlow()

    private val _deleteProgress = MutableStateFlow<DeleteProgress?>(null)
    val deleteProgress = _deleteProgress.asStateFlow()

    // The old app-private bin forced every device video to cross storage volumes,
    // turning a fast rename into a multi-GB copy. New entries live on the same
    // shared volume as media so moves are immediate. Keep the old root readable
    // for files already stored there, rather than risking data loss.
    private val recycleBinRoot = File(rootDir, ".hi_player_recycle_bin")
    private val legacyRecycleBinRoot = File(application.filesDir, "recycle_bin")
    private val recycleBinRoots: List<File>
        get() = listOf(recycleBinRoot, legacyRecycleBinRoot).distinctBy { it.absolutePath }
    private val _recycleBinItems = MutableStateFlow<List<RecycleBinItem>>(emptyList())
    val recycleBinItems = _recycleBinItems.asStateFlow()
    private val _recycleBinLoaded = MutableStateFlow(false)
    val recycleBinLoaded = _recycleBinLoaded.asStateFlow()
    private val _selectedRecycleBinIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedRecycleBinIds = _selectedRecycleBinIds.asStateFlow()

    // A slower scan started before a move must never publish stale entries.
    private val recycleBinScanGeneration = AtomicLong(0L)

    init {
        // Also hides moved files from the libraries again after a restart.
        refreshRecycleBin()
    }

    fun refreshRecycleBin() {
        val generation = recycleBinScanGeneration.incrementAndGet()
        viewModelScope.launch(Dispatchers.IO) {
            val items = readRecycleBinItems()
            val removedPaths = items.filter { it.originalPath.isNotBlank() && !File(it.originalPath).exists() }.map { it.originalPath }.toSet()
            withContext(Dispatchers.Main) {
                if (generation != recycleBinScanGeneration.get()) return@withContext
                RecycleBinVisibility.loadCommitted(removedPaths)
                _recycleBinItems.value = items
                _recycleBinLoaded.value = true
                _selectedRecycleBinIds.value = _selectedRecycleBinIds.value.intersect(items.map { it.id }.toSet())
            }
        }
    }

    fun selectAllRecycleBin() {
        _selectedRecycleBinIds.value = _recycleBinItems.value.map { it.id }.toSet()
    }

    fun toggleRecycleBinSelection(id: String) {
        _selectedRecycleBinIds.value = if (id in _selectedRecycleBinIds.value) {
            _selectedRecycleBinIds.value - id
        } else {
            _selectedRecycleBinIds.value + id
        }
    }

    fun clearRecycleBinSelection() {
        _selectedRecycleBinIds.value = emptySet()
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun moveToRecycleBin(items: List<FileItem>, onComplete: (Set<String>) -> Unit = {}) {
        // Never cancel an already-started move to start another operation.
        if (deleteJob?.isCompleted == false || _binAction.value != null) {
            _deleteResultMessage.value = "A move is already running. Please wait or cancel it first."
            return
        }
        fun key(item: FileItem) = item.path.ifBlank { item.mediaUri?.toString().orEmpty() }
        val requestedItems = items.distinctBy(::key)
        if (requestedItems.isEmpty()) { onComplete(emptySet()); return }
        val requestedPaths = requestedItems.map { it.path }.filter(String::isNotBlank).toSet()
        RecycleBinVisibility.begin(requestedPaths)
        _deleteProgress.value = DeleteProgress(requestedItems.size, 0, 0)
        deleteJob = viewModelScope.launch(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
            val movedPaths = mutableSetOf<String>()
            val completedKeys = mutableSetOf<String>()
            val systemItems = mutableMapOf<Uri, Pair<FileItem, DeviceMediaTrash.Entry>>()
            var completed = 0
            var failed = 0
            var cancelled = false
            try {
                currentCoroutineContext().ensureActive()
                val privateMoveAvailable = runCatching {
                    (recycleBinRoot.isDirectory || recycleBinRoot.mkdirs()) &&
                        File(recycleBinRoot, ".nomedia").let { it.exists() || it.createNewFile() }
                }.getOrDefault(false)
                val totalBytes = requestedItems.sumOf { if (it.isDirectory) 0L else it.file.length().coerceAtLeast(0L) }
                var processedBytes = 0L
                var lastProgressUpdateAt = 0L
                suspend fun publish(name: String?, force: Boolean = false) {
                    val now = System.currentTimeMillis()
                    if (!force && now - lastProgressUpdateAt < 100L) return
                    lastProgressUpdateAt = now
                    _deleteProgress.value = DeleteProgress(requestedItems.size, completed, failed, name,
                        totalBytes, processedBytes.coerceAtMost(totalBytes))
                }
                requestedItems.forEach { item ->
                    currentCoroutineContext().ensureActive()
                    publish(item.name, true)
                    var itemCopied = 0L
                    val bytes = if (item.isDirectory) 0L else item.file.length().coerceAtLeast(0L)
                    val moved = try {
                        privateMoveAvailable && isSafeStorageItem(item.file) &&
                            item.file.isDirectory == item.isDirectory && moveItemToRecycleBin(item) { copied ->
                            itemCopied += copied
                            processedBytes += copied
                            publish(item.name)
                        }
                    } catch (error: CancellationException) { throw error
                    } catch (_: Exception) { false }
                    if (moved) {
                        movedPaths += item.path
                        completedKeys += key(item)
                        completed++
                        // Ask the media provider to reconcile the old location; never
                        // call resolver.delete() as a substitute for a recoverable move.
                        runCatching { android.media.MediaScannerConnection.scanFile(
                            getApplication(), arrayOf(item.path), null, null
                        ) }
                    } else {
                        val entry = if (Build.VERSION.SDK_INT >= 30)
                            runCatching { deviceTrash.resolve(item) }.getOrNull() else null
                        if (entry != null) systemItems[entry.uri] = item to entry else failed++
                    }
                    processedBytes += (bytes - itemCopied).coerceAtLeast(0L)
                    publish(item.name, true)
                }
                if (Build.VERSION.SDK_INT >= 30 && systemItems.isNotEmpty()) {
                    deviceTrash.change(systemItems.values.map { it.second }, DeviceMediaTrash.Action.MOVE) { batch ->
                        batch.forEach { entry ->
                            val item = systemItems.getValue(entry.uri).first
                            completedKeys += key(item)
                            if (item.path.isNotBlank()) movedPaths += item.path
                        }
                        completed += batch.size
                    }
                    failed = requestedItems.size - completed
                }
            } catch (error: CancellationException) {
                cancelled = true
                throw error
            } catch (_: Exception) {
                failed = requestedItems.size - completed
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    // Confirmed moves remain hidden; every failed/unprocessed item
                    // reappears from the untouched cached library without a rescan wait.
                    RecycleBinVisibility.finish(requestedPaths, movedPaths)
                    _deleteProgress.value = null
                    _deleteResultMessage.value = when {
                        cancelled -> "Move stopped. $completed moved to Recycle Bin; remaining items kept."
                        failed == 0 -> "Moved $completed item${if (completed == 1) "" else "s"} to Recycle Bin"
                        completed == 0 -> "Couldn't move items. Check file access in Settings and try again."
                        else -> "Moved $completed to Recycle Bin; $failed couldn't be moved and were kept."
                    }
                    refreshRecycleBin()
                    onComplete(completedKeys)
                }
            }
        }
    }

    fun moveAudioToRecycleBin(track: com.example.model.AudioItem) = moveAudioToRecycleBin(listOf(track))

    fun moveAudioToRecycleBin(tracks: Collection<com.example.model.AudioItem>) {
        moveToRecycleBin(tracks.map { track ->
            FileItem(File(track.path), track.title, track.path, false, sizeBytes = track.sizeBytes,
                fileType = FileType.AUDIO, mediaUri = track.uri)
        })
    }

    fun moveVideosToRecycleBin(videos: Collection<com.example.model.VideoItem>, onComplete: (Set<String>) -> Unit = {}) {
        moveToRecycleBin(videos.map { video ->
            FileItem(File(video.path), video.title, video.path, false, sizeBytes = video.sizeBytes,
                fileType = FileType.VIDEO, mediaUri = video.uri)
        }, onComplete)
    }

    fun restoreRecycleBinItems(ids: Set<String> = _selectedRecycleBinIds.value) =
        changeBinItems(ids.toSet(), restore = true)
    fun permanentlyDeleteRecycleBinItems(ids: Set<String>) = changeBinItems(ids.toSet(), restore = false)

    private fun changeBinItems(ids: Set<String>, restore: Boolean) {
        if (ids.isEmpty() || _binAction.value != null || deleteJob?.isCompleted == false) return
        _binAction.value = if (restore) "Restoring…" else "Deleting…"
        viewModelScope.launch(Dispatchers.IO) {
            val changed = mutableSetOf<String>()
            // Where each restored item went back to: (the path it came from, the path it has now).
            val restored = mutableListOf<Pair<String, String>>()
            try {
                val items = readRecycleBinItems().filter { it.id in ids }
                val system = items.mapNotNull { item ->
                    item.mediaUri?.let { DeviceMediaTrash.Entry(it, item.name, item.originalPath, item.sizeBytes, item.deletedAt) }
                }
                if (Build.VERSION.SDK_INT >= 30 && system.isNotEmpty()) {
                    deviceTrash.change(system, if (restore) DeviceMediaTrash.Action.RESTORE else DeviceMediaTrash.Action.ERASE) { batch ->
                        changed.addAll(batch.map { it.uri.toString() })
                        if (restore) batch.forEach {
                            RecycleBinVisibility.restored(it.path)
                            restored += it.path to it.path
                        }
                    }
                }
                // A cancelled Android confirmation must not continue a mixed batch.
                if (changed.size == system.size) {
                    items.filter { it.mediaUri == null }.forEach { item ->
                        currentCoroutineContext().ensureActive()
                        val done = runCatching {
                            if (restore) {
                                val target = restoreRecycleBinItem(item)
                                if (target != null) {
                                    RecycleBinVisibility.restored(item.originalPath)
                                    restored += item.originalPath to target.path
                                }
                                target != null
                            } else permanentlyDeleteRecycleBinItem(item)
                        }.getOrDefault(false)
                        if (done) changed += item.id
                    }
                }
                // The libraries reload when the result is shown, so let Android index first.
                if (restored.isNotEmpty()) scanAndWait(restored.map { it.second })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The result below counts only completed operations.
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    _selectedRecycleBinIds.value -= changed
                    _deleteResultMessage.value =
                        if (restore) restoreMessage(ids.size, changed.size, restored) else deleteMessage(ids.size, changed.size)
                    _binAction.value = null
                    refreshRecycleBin()
                }
            }
        }
    }

    private suspend fun scanAndWait(paths: List<String>) {
        withTimeoutOrNull(3_000) {
            suspendCancellableCoroutine<Unit> { done ->
                val left = AtomicInteger(paths.size)
                MediaScannerConnection.scanFile(getApplication(), paths.toTypedArray(), null) { _, _ ->
                    if (left.decrementAndGet() == 0 && done.isActive) done.resume(Unit)
                }
            }
        }
    }

    private fun restoreMessage(asked: Int, done: Int, restored: List<Pair<String, String>>): String {
        if (done == 0) return "Nothing was restored. The files are still in the Recycle Bin."
        if (done < asked) return "Restored $done of $asked. The others are still in the Recycle Bin."
        val (from, to) = restored.singleOrNull() ?: return "Restored $done items to their original folders."
        val folder = RecycleBinText.folder(to)
        return if (from == to) "Restored to $folder"
        else "Restored to $folder as ${File(to).name}, because a file with the old name is there now."
    }

    private fun deleteMessage(asked: Int, done: Int): String = when {
        done == 0 -> "Nothing was deleted."
        done < asked -> "Permanently deleted $done of $asked. The others are still in the Recycle Bin."
        else -> "Permanently deleted $done item${if (done == 1) "" else "s"}"
    }

    private suspend fun moveItemToRecycleBin(item: FileItem, onBytesCopied: suspend (Long) -> Unit): Boolean {
        val id = UUID.randomUUID().toString()
        val entryDir = File(recycleBinRoot, id)
        val payload = File(entryDir, "payload")
        if (!entryDir.mkdirs()) return false
        // Metadata must be durable BEFORE removing the source. If the process
        // stops immediately after rename, the item is still discoverable/restorable.
        try { writeRecycleBinMetadata(entryDir, item, id) }
        catch (_: Exception) { removeEntryTree(entryDir); return false }
        if (item.file.renameTo(payload)) return true
        // Recursive copy+delete may partially delete a folder on failure. Refuse
        // that fallback rather than risking an incomplete recoverable copy.
        if (item.isDirectory || !item.file.canWrite()) { removeEntryTree(entryDir); return false }
        try {
            val staging = File(entryDir, "copying")
            copyRecursivelyWithProgress(item.file, staging, onBytesCopied)
            currentCoroutineContext().ensureActive()
            if (staging.renameTo(payload) && item.file.delete()) return true
        } catch (error: CancellationException) {
            removeEntryTree(entryDir) // Original is still intact.
            throw error
        } catch (_: Exception) { /* Original remains; remove incomplete copy only. */ }
        removeEntryTree(entryDir)
        return false
    }

    private suspend fun copyRecursivelyWithProgress(
        source: File,
        destination: File,
        onBytesCopied: suspend (Long) -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        if (OsConstants.S_ISLNK(Os.lstat(source.path).st_mode)) throw java.io.IOException("Cannot copy a file link")
        if (source.isDirectory) {
            if (!destination.exists() && !destination.mkdirs()) {
                throw IllegalStateException("Couldn't create recycle-bin folder")
            }
            val children = source.listFiles() ?: throw java.io.IOException("Cannot read this folder")
            children.forEach { child ->
                copyRecursivelyWithProgress(child, File(destination, child.name), onBytesCopied)
            }
            return
        }

        destination.parentFile?.mkdirs()
        val buffer = ByteArray(128 * 1024)
        FileInputStream(source).use { input ->
            FileOutputStream(destination).use { output ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    onBytesCopied(read.toLong())
                }
                output.fd.sync()
            }
        }
        destination.setLastModified(source.lastModified())
    }

    private fun writeRecycleBinMetadata(entryDir: File, item: FileItem, id: String) {
        val props = Properties().apply {
            setProperty("id", id)
            setProperty("name", item.name)
            setProperty("originalPath", item.file.canonicalPathOrAbsolute())
            setProperty("sizeBytes", item.sizeBytes.toString())
            setProperty("isDirectory", item.isDirectory.toString())
            setProperty("deletedAt", System.currentTimeMillis().toString())
        }
        FileOutputStream(File(entryDir, "metadata.properties")).use {
            props.store(it, "HiOne Recycle Bin")
            it.fd.sync()
        }
    }

    private fun readRecycleBinItems(): List<RecycleBinItem> {
        val local = recycleBinRoots
            .asSequence()
            .flatMap { root -> root.listFiles()?.asSequence() ?: emptySequence() }
            .filter { entry ->
                runCatching { OsConstants.S_ISDIR(Os.lstat(entry.path).st_mode) && File(entry, "payload").exists() }.getOrDefault(false)
            }
            .mapNotNull { entry ->
                val props = Properties()
                runCatching { FileInputStream(File(entry, "metadata.properties")).use { props.load(it) } }.getOrNull()
                    ?: return@mapNotNull null
                RecycleBinItem(
                    id = props.getProperty("id") ?: entry.name,
                    name = props.getProperty("name") ?: File(props.getProperty("originalPath") ?: "").name,
                    originalPath = props.getProperty("originalPath") ?: return@mapNotNull null,
                    sizeBytes = props.getProperty("sizeBytes")?.toLongOrNull() ?: 0L,
                    isDirectory = props.getProperty("isDirectory") == "true",
                    deletedAt = props.getProperty("deletedAt")?.toLongOrNull() ?: entry.lastModified(),
                    entryPath = entry.absolutePath,
                )
            }
            .toList()
        val system = deviceTrash.visibleEntries().map {
            RecycleBinItem(it.uri.toString(), it.name, it.path, it.bytes, false, it.added, "", it.uri)
        }
        return (local + system).sortedByDescending { it.deletedAt }
    }

    private fun recycleBinPayload(item: RecycleBinItem): File = File(item.entryPath, "payload")

    private suspend fun restoreRecycleBinItem(item: RecycleBinItem): File? {
        val payload = recycleBinPayload(item)
        if (!payload.exists()) return null
        val original = File(item.originalPath)
        if (!isListedStorageItem(original.canonicalFile)) return null
        val target = if (!original.exists()) original else uniqueRestoreTarget(original)
        target.parentFile?.mkdirs()
        if (!payload.renameTo(target)) {
            val parent = target.parentFile ?: return null
            val stage = File(parent, ".hi-restore-${UUID.randomUUID()}")
            try {
                copyRecursivelyWithProgress(payload, stage) { }
                currentCoroutineContext().ensureActive()
                if (target.exists() || !stage.renameTo(target)) return null
            } finally {
                if (stage.exists()) removeEntryTree(stage)
            }
        }
        removeEntryTree(File(item.entryPath))
        return target
    }

    private fun uniqueRestoreTarget(original: File): File {
        var index = 1
        var candidate: File
        do {
            candidate = File(original.parentFile, "${original.nameWithoutExtension} ($index)${if (original.extension.isBlank()) "" else ".${original.extension}"}")
            index++
        } while (candidate.exists())
        return candidate
    }

    // A moved directory may contain a link to a file or folder outside the bin.
    // Remove links as entries and never traverse their targets.
    private fun removeEntryTree(file: File): Boolean {
        val mode = runCatching { Os.lstat(file.path).st_mode }.getOrNull() ?: return false
        if (OsConstants.S_ISDIR(mode)) {
            val children = file.listFiles() ?: return false
            if (!children.all(::removeEntryTree)) return false
        }
        return file.delete()
    }

    private fun permanentlyDeleteRecycleBinItem(item: RecycleBinItem): Boolean =
        removeEntryTree(File(item.entryPath))

    fun cancelDelete() {
        if (deviceTrash.awaitingConsent) return
        deleteJob?.cancel()
        // The move's finally block reconciles actual successes and restores
        // unprocessed rows. Keep busy until that reconciliation has finished.
        _deleteResultMessage.value = "Stopping move…"
    }

    fun dismissDeleteResult() {
        _deleteResultMessage.value = null
    }

    private fun isListedStorageItem(file: File): Boolean {
        val path = file.absoluteFile.normalize().path
        val bin = recycleBinRoot.absolutePath
        return file.isAbsolute && path.startsWith(rootDir.absolutePath + File.separator) &&
            path != bin && !path.startsWith(bin + File.separator)
    }

    private fun isSafeStorageItem(file: File): Boolean =
        runCatching { isListedStorageItem(file.canonicalFile) && !OsConstants.S_ISLNK(Os.lstat(file.path).st_mode) }.getOrDefault(false)

    private fun File.canonicalPathOrAbsolute(): String =
        runCatching { canonicalPath }.getOrElse { absolutePath }
}

/** Wording shared by the Recycle Bin screen and its result messages. */
object RecycleBinText {
    /** The folder a file came from, named the way a person would look for it. */
    fun folder(path: String): String {
        val parent = File(path).parent ?: return "its original folder"
        val internal = "/storage/emulated/0"
        return when {
            parent == internal -> "Internal storage"
            parent.startsWith("$internal/") -> parent.removePrefix("$internal/")
            parent.startsWith("/storage/") -> {
                val inside = parent.removePrefix("/storage/").substringAfter('/', "")
                if (inside.isEmpty()) "SD card" else "SD card/$inside"
            }
            else -> File(parent).name.ifEmpty { "its original folder" }
        }
    }
}
