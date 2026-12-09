package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.system.Os
import android.system.OsConstants
import android.os.Environment
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.model.ArchiveEntryInfo
import com.example.model.FileItem
import com.example.model.FileType
import com.example.model.PendingDownloadFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.NonCancellable
import com.example.data.RecycleBinVisibility
import com.example.filemanager.ArchiveExtractResult
import com.example.filemanager.ArchiveFormats
import com.example.filemanager.DeviceMediaTrash
import com.example.filemanager.DownloadArchiveExtractor
import com.example.filemanager.userMessage
import com.example.downloads.ExtractionJobs
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale
import java.util.Properties
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.concurrent.atomic.AtomicLong

class FileManagerViewModel internal constructor(application: Application, val rootDir: File) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, Environment.getExternalStorageDirectory() ?: File("/storage/emulated/0"))


    data class DeleteProgress(
        val total: Int,
        val completed: Int,
        val failed: Int,
        val currentItemName: String? = null,
        val totalBytes: Long = 0L,
        val processedBytes: Long = 0L,
    )

    data class ExtractionProgress(
        val total: Int,
        val completed: Int,
        val currentItemName: String? = null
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

    private var periodicRefreshJob: Job? = null
    private var deleteJob: Job? = null
    private var libraryScanJob: Job? = null

    private val deviceTrash = DeviceMediaTrash(application)
    val mediaTrashRequests = deviceTrash.requests
    fun finishMediaTrashRequest(approved: Boolean) = deviceTrash.finishPrompt(approved)
    private val _binAction = MutableStateFlow<String?>(null)
    val binAction = _binAction.asStateFlow()

    private val fileManagerPrefs = application.getSharedPreferences("file_manager_preferences", Context.MODE_PRIVATE)

    private val _currentDirectory = MutableStateFlow<File>(rootDir)
    val currentDirectory = _currentDirectory.asStateFlow()

    val preferredFileTab: String
        get() = fileManagerPrefs.getString("preferred_file_tab", "FOLDERS_BROWSER") ?: "FOLDERS_BROWSER"

    fun setPreferredFileTab(tab: String) {
        fileManagerPrefs.edit().putString("preferred_file_tab", tab).apply()
    }

    private val _folderFiles = MutableStateFlow<List<FileItem>>(emptyList())
    val folderFiles = combine(_folderFiles, RecycleBinVisibility.hiddenPaths) { items, hidden ->
        items.filterNot { RecycleBinVisibility.isHidden(it.path, hidden) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _newFolderPaths = MutableStateFlow<Set<String>>(emptySet())
    val newFolderPaths = _newFolderPaths.asStateFlow()

    private val _allArchives = MutableStateFlow<List<FileItem>>(emptyList())
    val allArchives = combine(_allArchives, RecycleBinVisibility.hiddenPaths) { items, hidden ->
        items.filterNot { RecycleBinVisibility.isHidden(it.path, hidden) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _allDocuments = MutableStateFlow<List<FileItem>>(emptyList())
    val allDocuments = combine(_allDocuments, RecycleBinVisibility.hiddenPaths) { items, hidden ->
        items.filterNot { RecycleBinVisibility.isHidden(it.path, hidden) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _storageUsedBytes = MutableStateFlow(0L)
    val storageUsedBytes = _storageUsedBytes.asStateFlow()

    private val _storageTotalBytes = MutableStateFlow(0L)
    val storageTotalBytes = _storageTotalBytes.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()
    private val _isRenaming = MutableStateFlow(false)
    val isRenaming = _isRenaming.asStateFlow()

    private val _activeArchiveEntries = MutableStateFlow<List<ArchiveEntryInfo>?>(null)
    val activeArchiveEntries = _activeArchiveEntries.asStateFlow()

    private val _selectedArchive = MutableStateFlow<FileItem?>(null)
    val selectedArchive = _selectedArchive.asStateFlow()

    private val _extractingProgress = MutableStateFlow<ExtractionProgress?>(null)
    val extractingProgress = _extractingProgress.asStateFlow()

    private val _archiveAwaitingDestination = MutableStateFlow<FileItem?>(null)
    val archiveAwaitingDestination = _archiveAwaitingDestination.asStateFlow()

    private val _extractionDestinationDirectory = MutableStateFlow<File?>(null)
    val extractionDestinationDirectory = _extractionDestinationDirectory.asStateFlow()

    private val _extractionDestinationFolders = MutableStateFlow<List<FileItem>>(emptyList())
    val extractionDestinationFolders = _extractionDestinationFolders.asStateFlow()

    private val _selectedDocumentText = MutableStateFlow<Pair<String, String>?>(null) // (title, content)
    val selectedDocumentText = _selectedDocumentText.asStateFlow()

    // ---- Selection mode: long-press to select, multi-select, delete, details ----
    private val _isSelectionMode = MutableStateFlow(false)
    val isSelectionMode = _isSelectionMode.asStateFlow()

    private val _selectedPaths = MutableStateFlow<Set<String>>(emptySet())
    val selectedPaths = _selectedPaths.asStateFlow()

    private val _detailsItem = MutableStateFlow<FileItem?>(null)
    val detailsItem = _detailsItem.asStateFlow()

    private val _deleteConfirmItems = MutableStateFlow<List<FileItem>?>(null)
    val deleteConfirmItems = _deleteConfirmItems.asStateFlow()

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
    private val _selectedRecycleBinIds = MutableStateFlow<Set<String>>(emptySet())
    val selectedRecycleBinIds = _selectedRecycleBinIds.asStateFlow()

    // Every directory/archive scan gets a monotonically increasing token. A
    // slower scan started before a deletion must never publish stale entries.
    private val directoryScanGeneration = AtomicLong(0L)
    private val libraryScanGeneration = AtomicLong(0L)
    private val recycleBinScanGeneration = AtomicLong(0L)

    fun enterSelectionMode(item: FileItem) {
        _isSelectionMode.value = true
        _selectedPaths.value = setOf(item.path)
    }

    fun toggleSelection(item: FileItem) {
        val current = _selectedPaths.value
        _selectedPaths.value = if (current.contains(item.path)) {
            current - item.path
        } else {
            current + item.path
        }
    }

    fun clearSelection() {
        _isSelectionMode.value = false
        _selectedPaths.value = emptySet()
    }

    fun selectAllInCurrentFolder() {
        val paths = _folderFiles.value
            .filter { isDirectChildOfCurrentDirectory(it.file) }
            .map { it.path }
            .toSet()
        _selectedPaths.value = paths
        _isSelectionMode.value = true
    }

    fun selectAll(paths: Set<String>) {
        _selectedPaths.value = paths
            .asSequence()
            .map { path -> path to File(path) }
            .filter { (_, file) -> isListedStorageItem(file) }
            .map { (path, _) -> path }
            .toSet()
        _isSelectionMode.value = true
    }

    fun deselectAll() {
        _selectedPaths.value = emptySet()
        _isSelectionMode.value = true
    }

    fun showDetails(item: FileItem) {
        _detailsItem.value = item
    }

    fun dismissDetails() {
        _detailsItem.value = null
    }

    /** Opens a confirmation prompt before deleting; nothing is deleted until [confirmDelete]. */
    fun requestDelete(items: List<FileItem>) {
        val safeItems = items
            .filter { isListedStorageItem(it.file) }
            .distinctBy { it.file.absolutePath }
        if (safeItems.isNotEmpty()) {
            if (safeItems.size > 1 && safeItems.any { it.isDirectory }) {
                _deleteResultMessage.value = "For safety, delete folders one at a time"
                return
            }
            _deleteConfirmItems.value = safeItems
        }
    }

    fun dismissDeleteConfirm() {
        _deleteConfirmItems.value = null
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

    fun confirmDelete() {
        val items = (_deleteConfirmItems.value ?: return)
            .filter { isListedStorageItem(it.file) }
            .distinctBy { it.file.absolutePath }
        _deleteConfirmItems.value = null
        if (items.isEmpty()) return
        if (items.size > 1 && items.any { it.isDirectory }) {
            _deleteResultMessage.value = "For safety, delete folders one at a time"
            return
        }
        moveToRecycleBin(items)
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
        clearSelection()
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
                    refreshCurrentDirectory(silent = true)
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

    fun restoreRecycleBinItems() = changeSelectedBinItems(_selectedRecycleBinIds.value.toSet(), restore = true)
    fun permanentlyDeleteRecycleBinItems(ids: Set<String>) = changeSelectedBinItems(ids.toSet(), restore = false)

    private fun changeSelectedBinItems(ids: Set<String>, restore: Boolean) {
        if (ids.isEmpty() || _binAction.value != null || deleteJob?.isCompleted == false) return
        _binAction.value = if (restore) "Restoring items…" else "Deleting selected items…"
        viewModelScope.launch(Dispatchers.IO) {
            val changed = mutableSetOf<String>()
            try {
                val items = readRecycleBinItems().filter { it.id in ids }
                val system = items.mapNotNull { item ->
                    item.mediaUri?.let { DeviceMediaTrash.Entry(it, item.name, item.originalPath, item.sizeBytes, item.deletedAt) }
                }
                if (Build.VERSION.SDK_INT >= 30 && system.isNotEmpty()) {
                    deviceTrash.change(system, if (restore) DeviceMediaTrash.Action.RESTORE else DeviceMediaTrash.Action.ERASE) { batch ->
                        changed.addAll(batch.map { it.uri.toString() })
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
                                    android.media.MediaScannerConnection.scanFile(getApplication(), arrayOf(target.path), null, null)
                                }
                                target != null
                            } else permanentlyDeleteRecycleBinItem(item)
                        }.getOrDefault(false)
                        if (done) changed += item.id
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // The result below counts only completed operations.
            } finally {
                withContext(NonCancellable + Dispatchers.Main) {
                    _selectedRecycleBinIds.value -= changed
                    val verb = if (restore) "Restored" else "Permanently deleted"
                    _deleteResultMessage.value = "$verb ${changed.size} of ${ids.size} selected items."
                    _binAction.value = null
                    refreshRecycleBin()
                    refreshCurrentDirectory(silent = true)
                }
            }
        }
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

    private fun isDirectChildOfCurrentDirectory(file: File): Boolean {
        val current = runCatching { _currentDirectory.value.canonicalFile }.getOrNull() ?: return false
        val candidate = runCatching { file.canonicalFile }.getOrNull() ?: return false
        return candidate.parentFile?.canonicalFile == current && candidate != current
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

    fun dismissDeleteResult() {
        _deleteResultMessage.value = null
    }

    fun renameItem(item: FileItem, requestedName: String) {
        if (_isRenaming.value) return
        val newName = requestedName.trim()
        if (newName.isBlank() || newName == "." || newName == ".." || newName.contains('/') || newName.contains('\\')) {
            _deleteResultMessage.value = "Enter a valid file name"
            return
        }
        if (newName == item.name) return

        _isRenaming.value = true
        viewModelScope.launch(Dispatchers.IO) {
            val extension = item.file.extension
            val finalName = if (extension.isNotBlank() && !newName.endsWith(".$extension", ignoreCase = true)) {
                "$newName.$extension"
            } else newName
            val target = File(item.file.parentFile ?: return@launch, finalName)
            val renamed = try {
                !target.exists() && item.file.renameTo(target)
            } catch (_: Exception) {
                false
            }
            withContext(Dispatchers.Main) {
                _deleteResultMessage.value = if (renamed) {
                    "Renamed to $finalName"
                } else {
                    "Couldn't rename this file. Check its name and storage access, then try again."
                }
                if (renamed) refreshCurrentDirectory(silent = true)
            }
        }.invokeOnCompletion { _isRenaming.value = false }
    }

    init {
        refreshAll()
        periodicRefreshJob = viewModelScope.launch {
            while (isActive) {
                delay(5_000L)
                // Keep downloaded and growing files visible without repeatedly
                // walking the whole device for archives and documents.
                refreshCurrentDirectory(silent = true)
            }
        }
    }

    override fun onCleared() {
        periodicRefreshJob?.cancel()
        periodicRefreshJob = null
        libraryScanJob?.cancel()
        libraryScanJob = null
        super.onCleared()
    }

    /** Reloads only the active directory. Safe for periodic and post-operation use. */
    fun refreshCurrentDirectory(silent: Boolean = false) {
        calculateStorageInfo()
        loadDirectory(_currentDirectory.value, showLoading = !silent)
    }

    /** Explicit full refresh for archive/document discovery and storage state. */
    fun refreshAll(silent: Boolean = false) {
        refreshRecycleBin()
        refreshCurrentDirectory(silent)
        scanDeviceArchivesAndDocuments()
    }

    private fun isVideoFile(file: File): Boolean = determineFileType(file) == FileType.VIDEO

    private fun folderSignature(dir: File): String {
        val children = dir.listFiles()?.asSequence()
            ?.filter { !it.isDirectory && isVideoFile(it) }
            ?.sortedBy { it.name }
            ?.joinToString(";") { child ->
                "${child.name}|${child.length()}|${child.lastModified()}|${child.isDirectory}"
            }
            ?: ""
        return children.hashCode().toString()
    }

    private fun observeFolder(dir: File): Boolean {
        val key = "video_folder_signature_v2_${dir.absolutePath}"
        val current = folderSignature(dir)
        val previous = fileManagerPrefs.getString(key, null)
        fileManagerPrefs.edit().putString(key, current).apply()
        return previous != null && previous != current
    }

    private fun markFolderSeen(dir: File) {
        fileManagerPrefs.edit()
            .putString("video_folder_signature_v2_${dir.absolutePath}", folderSignature(dir))
            .apply()
        _newFolderPaths.value = _newFolderPaths.value - dir.absolutePath
    }

    fun loadDirectory(dir: File, showLoading: Boolean = true) {
        if (!dir.exists() || !dir.isDirectory) return
        _currentDirectory.value = dir
        if (showLoading) _isLoading.value = true
        val generation = directoryScanGeneration.incrementAndGet()

        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) {
                try {
                    val rawFiles = dir.listFiles()
                        ?.filterNot { file ->
                            file.canonicalPathOrAbsolute() == recycleBinRoot.canonicalPathOrAbsolute() ||
                                file.canonicalPathOrAbsolute() == legacyRecycleBinRoot.canonicalPathOrAbsolute() ||
                                // Media another app moved to Android's trash belongs in the Recycle Bin, not here.
                                PendingDownloadFormat.isTrashed(file.name)
                        }
                        ?: emptyList()
                    rawFiles
                        .map { file ->
                            val isDir = file.isDirectory
                            val count = if (isDir) {
                                file.listFiles()?.size ?: 0
                            } else 0
                            FileItem(
                                file = file,
                                name = file.name,
                                path = file.absolutePath,
                                isDirectory = isDir,
                                sizeBytes = if (isDir) 0L else file.length(),
                                lastModified = file.lastModified(),
                                childCount = count,
                                fileType = determineFileType(file),
                                hasNewVideo = isDir && observeFolder(file)
                            )
                        }
                        .sortedWith(
                            compareByDescending<FileItem> { it.isDirectory }
                                .thenBy { it.name.lowercase(Locale.ROOT) }
                        )
                        .let { applySavedDirectoryOrder(dir, it) }
                } catch (e: Exception) {
                    emptyList()
                }
            }
            if (generation == directoryScanGeneration.get() && _currentDirectory.value == dir) {
                _folderFiles.value = items
                _newFolderPaths.value = _newFolderPaths.value + items.filter { it.hasNewVideo }.map { it.path }
                _isLoading.value = false
            }
        }
    }

    private fun directoryOrderKey(dir: File): String = "display_order_${dir.absolutePath}"

    private fun applySavedDirectoryOrder(dir: File, items: List<FileItem>): List<FileItem> {
        val positions = fileManagerPrefs.getString(directoryOrderKey(dir), "")
            .orEmpty().split("\u0001").filter(String::isNotBlank)
            .withIndex().associate { it.value to it.index }
        if (positions.isEmpty()) return items
        return items.sortedWith(compareBy<FileItem> { positions[it.path] ?: Int.MAX_VALUE }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    private fun categoryOrderKey(category: String): String = "display_order_category_$category"

    private fun applySavedCategoryOrder(category: String, items: List<FileItem>): List<FileItem> {
        val positions = fileManagerPrefs.getString(categoryOrderKey(category), "")
            .orEmpty().split("\u0001").filter(String::isNotBlank)
            .withIndex().associate { it.value to it.index }
        if (positions.isEmpty()) return items
        return items.sortedWith(compareBy<FileItem> { positions[it.path] ?: Int.MAX_VALUE }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    fun moveMergedItem(fromPath: String, toPath: String) {
        val category = when {
            _folderFiles.value.any { it.path == fromPath || it.path == toPath } -> "folders_${_currentDirectory.value.absolutePath}"
            _allArchives.value.any { it.path == fromPath || it.path == toPath } -> "archives"
            _allDocuments.value.any { it.path == fromPath || it.path == toPath } -> "documents"
            else -> return
        }
        val source = when (category.substringBefore('_')) {
            "folders" -> _folderFiles.value
            "archives" -> _allArchives.value
            else -> _allDocuments.value
        }.toMutableList()
        val from = source.indexOfFirst { it.path == fromPath }
        val to = source.indexOfFirst { it.path == toPath }
        if (from < 0 || to < 0 || from == to) return
        source.add(to, source.removeAt(from))
        when (category.substringBefore('_')) {
            "folders" -> _folderFiles.value = source
            "archives" -> _allArchives.value = source
            else -> _allDocuments.value = source
        }
        fileManagerPrefs.edit().putString(categoryOrderKey(category), source.joinToString("\u0001") { it.path }).apply()
    }

    fun moveCurrentDirectoryItem(fromPath: String, toPath: String) {
        val current = _folderFiles.value.toMutableList()
        val from = current.indexOfFirst { it.path == fromPath }
        val to = current.indexOfFirst { it.path == toPath }
        if (from < 0 || to < 0 || from == to) return
        val item = current.removeAt(from)
        current.add(to, item)
        _folderFiles.value = current
        fileManagerPrefs.edit()
            .putString(directoryOrderKey(_currentDirectory.value), current.joinToString("\u0001") { it.path })
            .apply()
    }

    fun navigateTo(item: FileItem) {
        if (item.isDirectory) {
            clearSelection()
            markFolderSeen(item.file)
            // Any leftover archive-inspector / menu state from the previous
            // folder must not carry into the new one, or it can silently
            // reappear the next time selectedArchive is read (e.g. on back).
            dismissArchiveViewer()
            loadDirectory(item.file)
        }
    }

    fun navigateUp(): Boolean {
        val current = _currentDirectory.value
        val parent = current.parentFile
        if (parent != null && parent.canRead() && current.absolutePath != rootDir.absolutePath) {
            clearSelection()
            dismissArchiveViewer()
            loadDirectory(parent)
            return true
        }
        return false
    }

    fun navigateToBreadcrumb(path: String) {
        val target = File(path)
        if (target.exists() && target.isDirectory) {
            loadDirectory(target)
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    private fun normalizedDownloadName(file: File): String {
        return PendingDownloadFormat.originalName(file.name).lowercase(Locale.ROOT)
    }

    private fun isVideoOrAudio(file: File): Boolean {
        val name = normalizedDownloadName(file)
        return name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".webm") ||
                name.endsWith(".mov") || name.endsWith(".avi") || name.endsWith(".ts") ||
                name.endsWith(".m4v") || name.endsWith(".3gp") || name.endsWith(".flv") ||
                name.endsWith(".mp3") || name.endsWith(".flac") || name.endsWith(".wav") ||
                name.endsWith(".m4a") || name.endsWith(".aac") || name.endsWith(".ogg") ||
                name.endsWith(".opus") || name.endsWith(".wma")
    }

    private fun determineFileType(file: File): FileType {
        if (file.isDirectory) return FileType.DIRECTORY
        val name = normalizedDownloadName(file)
        return when {
            name.endsWith(".mp4") || name.endsWith(".mkv") || name.endsWith(".webm") ||
                    name.endsWith(".mov") || name.endsWith(".avi") || name.endsWith(".ts") ||
                    name.endsWith(".m4v") || name.endsWith(".3gp") || name.endsWith(".flv") ||
                    name.endsWith(".wmv") || name.endsWith(".vob") -> FileType.VIDEO

            name.endsWith(".mp3") || name.endsWith(".flac") || name.endsWith(".wav") ||
                    name.endsWith(".m4a") || name.endsWith(".aac") || name.endsWith(".ogg") ||
                    name.endsWith(".opus") || name.endsWith(".wma") || name.endsWith(".alac") -> FileType.AUDIO

            name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png") ||
                    name.endsWith(".webp") || name.endsWith(".gif") || name.endsWith(".bmp") -> FileType.IMAGE

            name.endsWith(".zip") || name.endsWith(".rar") || name.endsWith(".7z") ||
                    name.endsWith(".tar") || name.endsWith(".gz") || name.endsWith(".bz2") ||
                    name.endsWith(".xz") || name.endsWith(".apk") || name.endsWith(".iso") ||
                    name.endsWith(".tgz") -> FileType.ARCHIVE

            name.endsWith(".pdf") || name.endsWith(".doc") || name.endsWith(".docx") ||
                    name.endsWith(".txt") || name.endsWith(".srt") || name.endsWith(".vtt") ||
                    name.endsWith(".ass") || name.endsWith(".sub") || name.endsWith(".epub") ||
                    name.endsWith(".xls") || name.endsWith(".xlsx") || name.endsWith(".ppt") ||
                    name.endsWith(".pptx") || name.endsWith(".json") || name.endsWith(".xml") ||
                    name.endsWith(".csv") || name.endsWith(".log") || name.endsWith(".md") -> FileType.DOCUMENT

            else -> FileType.OTHER
        }
    }

    private fun scanDeviceArchivesAndDocuments() {
        val generation = libraryScanGeneration.incrementAndGet()
        libraryScanJob?.cancel()
        libraryScanJob = viewModelScope.launch(Dispatchers.IO) {
            val archives = mutableListOf<FileItem>()
            val docs = mutableListOf<FileItem>()

            // Scan the locations people use for archives and documents. Avoid a
            // recursive root-storage crawl: it overlaps these paths and makes a
            // full scan disproportionately expensive on large phones.
            val searchDirs = listOf(
                File(rootDir, "Download"),
                File(rootDir, "Documents"),
                File(rootDir, "DCIM"),
                File(rootDir, "Pictures"),
                File(rootDir, "WhatsApp/Media/WhatsApp Documents"),
                File(rootDir, "Telegram/Telegram Documents")
            ).filter { it.exists() && it.isDirectory }

            fun scanDir(dir: File, depth: Int = 0) {
                if (depth > 5) return
                try {
                    val files = dir.listFiles() ?: return
                    for (file in files) {
                        if (file.isDirectory) {
                            if (!file.name.startsWith(".") && file.name != "Android") {
                                scanDir(file, depth + 1)
                            }
                        } else if (!PendingDownloadFormat.isTrashed(file.name)) {
                            val type = determineFileType(file)
                            if (type == FileType.ARCHIVE) {
                                archives.add(
                                    FileItem(
                                        file = file,
                                        name = file.name,
                                        path = file.absolutePath,
                                        isDirectory = false,
                                        sizeBytes = file.length(),
                                        lastModified = file.lastModified(),
                                        fileType = FileType.ARCHIVE
                                    )
                                )
                            } else if (type == FileType.DOCUMENT) {
                                docs.add(
                                    FileItem(
                                        file = file,
                                        name = file.name,
                                        path = file.absolutePath,
                                        isDirectory = false,
                                        sizeBytes = file.length(),
                                        lastModified = file.lastModified(),
                                        fileType = FileType.DOCUMENT
                                    )
                                )
                            }
                        }
                    }
                } catch (e: Exception) {
                    // ignore inaccessible dirs
                }
            }

            for (dir in searchDirs) {
                scanDir(dir, depth = 0)
            }

            // Deduplicate by absolute path and sort by recent
            val distinctArchives = applySavedCategoryOrder("archives", archives.distinctBy { it.path }
                .sortedByDescending { it.lastModified })
            val distinctDocs = applySavedCategoryOrder("documents", docs.distinctBy { it.path }
                .sortedByDescending { it.lastModified })

            withContext(Dispatchers.Main) {
                if (generation == libraryScanGeneration.get()) {
                    _allArchives.value = distinctArchives
                    _allDocuments.value = distinctDocs
                }
            }
        }
    }

    private fun calculateStorageInfo() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val total = rootDir.totalSpace
                val free = rootDir.freeSpace
                val used = total - free
                _storageTotalBytes.value = if (total > 0) total else 128L * 1024 * 1024 * 1024
                _storageUsedBytes.value = if (used > 0) used else 48L * 1024 * 1024 * 1024
            } catch (e: Exception) {
                _storageTotalBytes.value = 128L * 1024 * 1024 * 1024
                _storageUsedBytes.value = 48L * 1024 * 1024 * 1024
            }
        }
    }

    fun inspectArchive(item: FileItem) {
        _selectedArchive.value = item
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val entries = mutableListOf<ArchiveEntryInfo>()
                if (item.name.lowercase(Locale.ROOT).endsWith(".zip") || item.name.lowercase(Locale.ROOT).endsWith(".apk")) {
                    ZipFile(item.file).use { zip ->
                        val enumEntries = zip.entries()
                        while (enumEntries.hasMoreElements()) {
                            val entry = enumEntries.nextElement()
                            entries.add(
                                ArchiveEntryInfo(
                                    name = entry.name,
                                    sizeBytes = entry.size,
                                    compressedSizeBytes = entry.compressedSize,
                                    isDirectory = entry.isDirectory,
                                    time = entry.time
                                )
                            )
                        }
                    }
                }
                // RAR, 7z and TAR contents aren't listed; the sheet says so rather than showing the archive as its own entry.
                _activeArchiveEntries.value = entries.sortedWith(
                    compareByDescending<ArchiveEntryInfo> { it.isDirectory }.thenBy { it.name }
                )
            } catch (e: Exception) {
                _activeArchiveEntries.value = emptyList()
            }
        }
    }

    fun dismissArchiveViewer() {
        _selectedArchive.value = null
        _activeArchiveEntries.value = null
        // An extraction keeps running (and keeps its progress) after the sheet closes.
    }

    fun beginExtractTo(item: FileItem) {
        _archiveAwaitingDestination.value = item
        setExtractionDestination(rootDir)
    }

    private fun setExtractionDestination(directory: File) {
        if (!directory.exists() || !directory.isDirectory || !directory.canRead()) return
        _extractionDestinationDirectory.value = directory
        _extractionDestinationFolders.value = try {
            directory.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedBy { it.name.lowercase(Locale.ROOT) }
                ?.map { folder ->
                    FileItem(
                        file = folder,
                        name = folder.name,
                        path = folder.absolutePath,
                        isDirectory = true,
                        childCount = folder.listFiles()?.size ?: 0,
                        fileType = FileType.DIRECTORY
                    )
                } ?: emptyList()
        } catch (_: Exception) { emptyList() }
    }

    fun chooseExtractionDestination(folder: FileItem) {
        if (folder.isDirectory) setExtractionDestination(folder.file)
    }

    fun navigateExtractionDestinationUp() {
        val current = _extractionDestinationDirectory.value ?: return
        val parent = current.parentFile
        if (parent != null && parent.canRead() && current.absolutePath != rootDir.absolutePath) {
            setExtractionDestination(parent)
        }
    }

    fun cancelExtractTo() {
        _archiveAwaitingDestination.value = null
        _extractionDestinationDirectory.value = null
        _extractionDestinationFolders.value = emptyList()
    }

    fun confirmExtractTo(context: Context) {
        val archive = _archiveAwaitingDestination.value ?: return
        val destination = _extractionDestinationDirectory.value ?: return
        cancelExtractTo()
        extractArchiveInternal(archive, context, targetDir = destination)
    }

    fun extractArchive(item: FileItem, context: Context) {
        extractArchiveInternal(item, context, targetDir = item.file.parentFile ?: rootDir)
    }

    /** "Extract To" - extracts into a predictable shared location (Downloads)
     * instead of alongside the original archive, without needing a full
     * folder-picker UI. */
    fun extractArchiveToDownloads(item: FileItem, context: Context) {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        extractArchiveInternal(item, context, targetDir = downloadsDir)
    }

    private fun extractArchiveInternal(item: FileItem, context: Context, targetDir: File) {
        val app = context.applicationContext
        // Say plainly when a type can't be extracted instead of making an empty folder and calling it done.
        val lowerName = item.name.lowercase(Locale.ROOT)
        val isZip = lowerName.endsWith(".zip") || lowerName.endsWith(".apk")
        if (!isZip && !ArchiveFormats.canExtract(item.name)) {
            val spanned = Regex(".*\\.z\\d{2}$").matches(lowerName)
            Toast.makeText(app, (if (spanned) ArchiveExtractResult.Reason.MULTIPART else ArchiveExtractResult.Reason.UNSUPPORTED).userMessage(), Toast.LENGTH_LONG).show()
            return
        }
        if (_extractingProgress.value != null) {
            Toast.makeText(app, "Another archive is being extracted. Try again when it's done.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!isZip) {
            extractWithLibraries(item, app, targetDir, password = null)
            return
        }
        // Shown at once, before the archive is read.
        _extractingProgress.value = ExtractionProgress(total = 0, completed = 0, currentItemName = item.name)
        // Runs in the app process with a notification, so it continues if HiOne is closed.
        val started = ExtractionJobs.launch(app, "files-${item.path}", item.name) {
            val totalFiles = withContext(Dispatchers.IO) { countArchiveFiles(item.file) }
            _extractingProgress.value = ExtractionProgress(
                total = totalFiles,
                completed = 0,
                currentItemName = item.name
            )
            var failure: String? = null
            var needsPassword = false
            var destination: File? = null
            var written = 0
            val success = try {
                withContext(Dispatchers.IO) {
                    try {
                        val destDir = uniqueExtractionDirectory(targetDir, item.name.substringBeforeLast("."))
                        destination = destDir
                        if (!destDir.exists()) destDir.mkdirs()
                        val buffer = ByteArray(8192)
                        var completed = 0
                        val destinationRoot = destDir.canonicalFile
                        // Names without the UTF-8 flag use the classic ZIP code page, so they never fail to decode.
                        val names = runCatching { java.nio.charset.Charset.forName("IBM437") }.getOrDefault(Charsets.UTF_8)
                        ZipInputStream(BufferedInputStream(FileInputStream(item.file)), names).use { zis ->
                            var entry: ZipEntry? = zis.nextEntry
                            while (entry != null) {
                                currentCoroutineContext().ensureActive()
                                val outFile = File(destDir, entry.name)
                                val canonicalOutput = outFile.canonicalFile
                                if (!canonicalOutput.path.startsWith(destinationRoot.path + File.separator)) {
                                    throw SecurityException("Archive entry escapes destination")
                                }
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    _extractingProgress.value = ExtractionProgress(
                                        total = totalFiles,
                                        completed = completed,
                                        currentItemName = entry.name
                                    )
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        BufferedOutputStream(fos).use { bos ->
                                            var len: Int
                                            while (zis.read(buffer).also { len = it } > 0) {
                                                currentCoroutineContext().ensureActive()
                                                bos.write(buffer, 0, len)
                                            }
                                        }
                                    }
                                    completed++
                                    written = completed
                                    ExtractionJobs.progress("files-${item.path}", completed)
                                    _extractingProgress.value = ExtractionProgress(
                                        total = totalFiles,
                                        completed = completed,
                                        currentItemName = entry.name
                                    )
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Only the kind of problem is kept; no names or paths are logged.
                        failure = when {
                            e is java.util.zip.ZipException && e.message.orEmpty().contains("encrypt", true) -> {
                                // Java's ZIP reader can't decrypt: ask for the password and use libarchive.
                                needsPassword = true
                                null
                            }
                            e.message.orEmpty().contains("ENOSPC") || e.message.orEmpty().contains("No space", true) ->
                                "Your phone ran out of storage. Free up some space, then try again."
                            e is SecurityException && e.message == "Archive entry escapes destination" ->
                                "This ZIP tried to save files outside its folder, so HiOne stopped."
                            e is SecurityException || e is java.io.FileNotFoundException ->
                                "HiOne couldn't save here. Check storage access, then try again."
                            else -> "The file looks incomplete or damaged. Try downloading it again."
                        }
                        false
                    }
                }
            } catch (cancelled: CancellationException) {
                _extractingProgress.value = null
                if (written > 0) Toast.makeText(app, "Extraction stopped. $written ${if (written == 1) "file" else "files"} already extracted stay in “${destination?.name}”.", Toast.LENGTH_LONG).show()
                else destination?.let(::removeEmptyFolders)
                refreshCurrentDirectory(silent = true)
                throw cancelled
            }

            _extractingProgress.value = null
            val folder = destination
            if (!success && written == 0 && folder != null) withContext(Dispatchers.IO) { removeEmptyFolders(folder) }
            refreshCurrentDirectory(silent = true)
            when {
                success && folder != null -> {
                    _extractionFinished.value = ExtractionFinished(item.name, folder, written, 0, listOf(Uri.fromFile(item.file).toString()))
                    ExtractionJobs.notifyFinished(app, "files-${item.path}", "Extracted $written ${if (written == 1) "file" else "files"}",
                        "${item.name} · saved in “${folder.name}”", openDownloads = false)
                }
                needsPassword && written == 0 -> _archivePassword.value = ArchivePasswordRequest(item, targetDir, wrong = false)
                else -> {
                    val kept = if (written > 0) " $written ${if (written == 1) "file was" else "files were"} already extracted to “${folder?.name}”." else ""
                    val message = "Couldn't extract. ${failure ?: ArchiveExtractResult.Reason.NEEDS_PASSWORD.userMessage()}$kept"
                    Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                    ExtractionJobs.notifyFinished(app, "files-${item.path}", "Couldn't extract ${item.name}", message, openDownloads = false)
                }
            }
        }
        if (!started) _extractingProgress.value = null
    }

    /**
     * RAR, 7z, TAR, split sets and locked ZIPs. The file count isn't known up front, so progress
     * shows files done only. [password] is used for this run only and wiped afterwards.
     */
    private fun extractWithLibraries(item: FileItem, context: Context, targetDir: File, password: CharArray?) {
        val app = context.applicationContext
        if (_extractingProgress.value != null) {
            password?.fill('\u0000')
            Toast.makeText(app, "Another archive is being extracted. Try again when it's done.", Toast.LENGTH_SHORT).show()
            return
        }
        val key = "files-${item.path}"
        _extractingProgress.value = ExtractionProgress(total = 0, completed = 0, currentItemName = item.name)
        val started = ExtractionJobs.launch(app, key, item.name) {
            var destDir: File? = null
            try {
                destDir = withContext(Dispatchers.IO) {
                    uniqueExtractionDirectory(targetDir, ArchiveFormats.baseName(item.name)).takeIf { it.mkdirs() }
                }
                val folder = destDir
                val result = if (folder == null) {
                    ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.STORAGE, 0, null)
                } else {
                    DownloadArchiveExtractor.extract(
                        app, Uri.fromFile(item.file), item.name,
                        destination = DownloadArchiveExtractor.folderDestination(app, folder),
                        password = password,
                    ) { files, current ->
                        ExtractionJobs.progress(key, files)
                        _extractingProgress.value = ExtractionProgress(total = 0, completed = files, currentItemName = current)
                    }
                }
                _extractingProgress.value = null
                when (result) {
                    is ArchiveExtractResult.Done -> {
                        _extractionFinished.value = ExtractionFinished(item.name, folder!!, result.files, result.skipped, result.archives)
                        ExtractionJobs.notifyFinished(app, key, "Extracted ${result.files} ${if (result.files == 1) "file" else "files"}",
                            "${item.name} · saved in “${folder.name}”", openDownloads = false)
                    }
                    is ArchiveExtractResult.Failed -> {
                        // Don't leave an empty folder behind for a failure.
                        if (result.filesWritten == 0 && folder != null) withContext(Dispatchers.IO) { removeEmptyFolders(folder) }
                        if (result.filesWritten == 0 && (result.reason == ArchiveExtractResult.Reason.NEEDS_PASSWORD ||
                                result.reason == ArchiveExtractResult.Reason.WRONG_PASSWORD)) {
                            _archivePassword.value = ArchivePasswordRequest(item, targetDir, wrong = result.reason == ArchiveExtractResult.Reason.WRONG_PASSWORD)
                        } else {
                            val kept = if (result.filesWritten > 0) " ${result.filesWritten} ${if (result.filesWritten == 1) "file was" else "files were"} already extracted to “${folder?.name}”." else ""
                            val message = "Couldn't extract. ${result.reason.userMessage()}$kept"
                            Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                            ExtractionJobs.notifyFinished(app, key, "Couldn't extract ${item.name}", message, openDownloads = false)
                        }
                    }
                }
                refreshCurrentDirectory(silent = true)
            } catch (cancelled: CancellationException) {
                val done = _extractingProgress.value?.completed ?: 0
                _extractingProgress.value = null
                if (done > 0) Toast.makeText(app, "Extraction stopped. $done ${if (done == 1) "file" else "files"} already extracted stay in “${destDir?.name}”.", Toast.LENGTH_LONG).show()
                else destDir?.let(::removeEmptyFolders)
                refreshCurrentDirectory(silent = true)
                throw cancelled
            } finally {
                password?.fill('\u0000')
            }
        }
        if (!started) { password?.fill('\u0000'); _extractingProgress.value = null }
    }

    private fun removeEmptyFolders(folder: File) {
        runCatching { folder.walkBottomUp().forEach { if (it.isDirectory && it.list().isNullOrEmpty()) it.delete() } }
    }

    /** Stops the extraction shown in the archive sheet; files already written stay. */
    fun stopExtraction() {
        // The file manager runs one extraction at a time.
        ExtractionJobs.running.value.keys.filter { it.startsWith("files-") }.forEach(ExtractionJobs::cancel)
    }

    data class ArchivePasswordRequest(val item: FileItem, val targetDir: File, val wrong: Boolean)
    private val _archivePassword = MutableStateFlow<ArchivePasswordRequest?>(null)
    val archivePassword = _archivePassword.asStateFlow()

    fun submitArchivePassword(context: Context, password: CharArray) {
        val request = _archivePassword.value ?: run { password.fill('\u0000'); return }
        _archivePassword.value = null
        extractWithLibraries(request.item, context, request.targetDir, password)
    }

    fun cancelArchivePassword() { _archivePassword.value = null }

    /** A finished extraction, offered with Open folder and Delete archive. [archives] are Uri strings. */
    data class ExtractionFinished(val archiveName: String, val folder: File, val files: Int, val skipped: Int, val archives: List<String>)
    private val _extractionFinished = MutableStateFlow<ExtractionFinished?>(null)
    val extractionFinished = _extractionFinished.asStateFlow()
    private val _deletingArchive = MutableStateFlow(false)
    val deletingArchive = _deletingArchive.asStateFlow()

    fun dismissExtractionFinished() { _extractionFinished.value = null }

    fun openExtractedFolder() {
        val finished = _extractionFinished.value ?: return
        _extractionFinished.value = null
        dismissArchiveViewer()
        loadDirectory(finished.folder)
    }

    /** Deletes the archive (every part) after the person confirmed it. */
    fun deleteExtractedArchive(context: Context) {
        val finished = _extractionFinished.value ?: return
        if (_deletingArchive.value) return
        _deletingArchive.value = true
        val app = context.applicationContext
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) { com.example.downloads.ArchiveCleanup.delete(app, finished.archives) }
            _deletingArchive.value = false
            if (deleted > 0) {
                _extractionFinished.value = null
                dismissArchiveViewer()
            }
            refreshCurrentDirectory(silent = true)
            Toast.makeText(app, when {
                deleted == finished.archives.size -> if (deleted > 1) "Archive parts deleted." else "Archive deleted."
                deleted == 0 -> "Couldn't delete the archive. Check storage access, then try again."
                else -> "Deleted $deleted of ${finished.archives.size} parts."
            }, Toast.LENGTH_SHORT).show()
        }
    }

    private fun countArchiveFiles(file: File): Int = runCatching {
        if (!file.name.endsWith(".zip", ignoreCase = true) && !file.name.endsWith(".apk", ignoreCase = true)) {
            1
        } else {
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                var count = 0
                while (entries.hasMoreElements()) {
                    if (!entries.nextElement().isDirectory) count++
                }
                count
            }
        }
    }.getOrDefault(0)

    private fun uniqueExtractionDirectory(parent: File, baseName: String): File {
        val cleanBaseName = baseName.ifBlank { "Extracted files" }
        var candidate = File(parent, cleanBaseName)
        var index = 2
        while (candidate.exists()) {
            candidate = File(parent, "$cleanBaseName ($index)")
            index++
        }
        return candidate
    }

    fun openDocument(item: FileItem, context: Context) {
        val name = item.name.lowercase(Locale.ROOT)
        // If text, srt, vtt, log, json, markdown -> can preview inside app
        if (name.endsWith(".txt") || name.endsWith(".srt") || name.endsWith(".vtt") ||
            name.endsWith(".log") || name.endsWith(".json") || name.endsWith(".csv") ||
            name.endsWith(".md")
        ) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val preview = item.file.readLines().take(200).joinToString("\n")
                    _selectedDocumentText.value = Pair(item.name, preview)
                } catch (e: Exception) {
                    openWithExternalApp(item, context)
                }
            }
        } else {
            openWithExternalApp(item, context)
        }
    }

    fun dismissDocumentPreview() {
        _selectedDocumentText.value = null
    }

    fun installApk(item: FileItem, context: Context) {
        if (!item.isApk || !item.file.exists()) {
            Toast.makeText(context, "APK file is unavailable", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                item.file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "No package installer found for ${item.name}", Toast.LENGTH_SHORT).show()
        }
    }

    fun openWithExternalApp(item: FileItem, context: Context) {
        try {
            val uri: Uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.provider",
                item.file
            )
            val mime = when (item.extension) {
                "pdf" -> "application/pdf"
                "doc", "docx" -> "application/msword"
                "xls", "xlsx" -> "application/vnd.ms-excel"
                "ppt", "pptx" -> "application/vnd.ms-powerpoint"
                "txt", "srt", "vtt", "log", "md" -> "text/plain"
                "zip" -> "application/zip"
                "rar" -> "application/x-rar-compressed"
                "7z" -> "application/x-7z-compressed"
                "tar", "gz" -> "application/x-tar"
                "apk" -> "application/vnd.android.package-archive"
                else -> "*/*"
            }
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "Open with"))
        } catch (e: Exception) {
            Toast.makeText(context, "No app found to open ${item.name}", Toast.LENGTH_SHORT).show()
        }
    }
}
