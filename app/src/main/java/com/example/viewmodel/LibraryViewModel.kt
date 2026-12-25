package com.example.viewmodel

import android.app.Application
import com.example.downloads.BrowserDownloads
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.ContentValues
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.MediaScanner
import com.example.data.PlayerPreferencesRepository
import com.example.db.HiPlayerDatabase
import com.example.db.PlaylistEntity
import com.example.db.VideoEntity
import com.example.model.PendingDownloadFormat
import com.example.model.VideoItem
import com.example.model.VideoResolutionBadge
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class LibraryTab {
    ALL_VIDEOS,
    UHD_4K_REMUX,
    FOLDERS,
    HISTORY,
    FAVORITES
}

enum class LibraryViewMode {
    LAYER_LIST,   // Layer / List view
    GRADLE_GRID   // Gradle / Grid view
}

enum class VideoSortOption(val displayName: String) {
    DATE_DESC("Date (Newest)"),
    DATE_ASC("Date (Oldest)"),
    NAME_ASC("Name (A to Z)"),
    NAME_DESC("Name (Z to A)"),
    SIZE_DESC("Size (Largest)"),
    DURATION_DESC("Duration (Longest)"),
    QUALITY_DESC("Resolution (4K First)")
}

enum class LibraryNavMode(val displayName: String) {
    FOLDERS("Folders"),
    ALL_VIDEOS("All Videos"),
    RECENT("Recent"),
    FAVORITES("Favorites"),
    TREE_FOLDERS("Tree Folders"),
    ALL_FOLDERS("All Folders");

    companion object {
        val videoTabs = listOf(FOLDERS, ALL_VIDEOS, FAVORITES)
    }
}

data class VideoFolder(
    val name: String,
    val videoCount: Int,
    val sampleVideo: VideoItem?,
    val hasNewVideo: Boolean = false,
    val key: String = name,
    val location: String? = null,
)

/**
 * One directory in the real nested folder tree, built from each video's
 * absolute file [VideoItem.path]. [dirPath] is the full directory path this
 * node represents (used as a stable navigation key); [directVideos] are the
 * videos that live directly inside this directory (not in a subfolder).
 */
data class TreeFolderNode(
    val name: String,
    val dirPath: String,
    val childFolders: List<TreeFolderNode>,
    val directVideos: List<VideoItem>,
    val totalVideoCount: Int,
    val hasNewVideo: Boolean = false
)

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private var downloadsObserver: FileObserver? = null
    private var periodicRefreshJob: Job? = null
    // Fast polling only runs while files are still being written; otherwise the
    // MediaStore and Downloads observers report changes and a slow safety scan
    // runs. Re-scanning the whole library every 5 s made lists stutter.
    @Volatile private var fastPollUntilMs = 0L
    private fun requestFastPolling() {
        fastPollUntilMs = System.currentTimeMillis() + 120_000L
    }
    private val mediaStoreObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            requestFastPolling()
            refreshVideos(silent = true)
        }
    }
    private val database = HiPlayerDatabase.getInstance(application)
    private val videoDao = database.videoDao()
    private val preferencesRepo = PlayerPreferencesRepository(application)
    private val libraryPrefs = application.getSharedPreferences("library_preferences", android.content.Context.MODE_PRIVATE)

    private fun readHiddenContinueUris(): Set<String> = libraryPrefs
        .getStringSet("hidden_continue_watching_uris", emptySet())
        .orEmpty()

    private fun persistHiddenContinueUris(uris: Set<String>) {
        libraryPrefs.edit().putStringSet("hidden_continue_watching_uris", uris).apply()
    }

    private fun readVideoOrder(): List<String> = libraryPrefs
        .getString("video_display_order", "")
        .orEmpty()
        .split("\u0001")
        .filter(String::isNotBlank)

    fun applySavedVideoOrder(videos: List<VideoItem>): List<VideoItem> {
        val positions = readVideoOrder().withIndex().associate { it.value to it.index }
        if (positions.isEmpty()) return videos
        return videos.sortedWith(
            compareBy<VideoItem> { positions[it.path.ifBlank { it.uri.toString() }] ?: Int.MAX_VALUE }
                .thenBy { it.title.lowercase() }
        )
    }

    fun saveVideoOrder(videos: List<VideoItem>) {
        libraryPrefs.edit()
            .putString("video_display_order", videos.map { it.path.ifBlank { it.uri.toString() } }.joinToString("\u0001"))
            .putBoolean("video_custom_order_enabled", true)
            .apply()
        _customVideoOrderEnabled.value = true
    }

    fun moveVideoInDisplayOrder(from: Int, to: Int) {
        val current = _allVideos.value.toMutableList()
        if (from !in current.indices || to !in current.indices || from == to) return
        val item = current.removeAt(from)
        current.add(to, item)
        _allVideos.value = current
        saveVideoOrder(current)
    }

    fun moveVideoKeysInDisplayOrder(fromKey: String, toKey: String) {
        val current = _allVideos.value.toMutableList()
        val from = current.indexOfFirst { it.path.ifBlank { it.uri.toString() } == fromKey }
        val to = current.indexOfFirst { it.path.ifBlank { it.uri.toString() } == toKey }
        if (from < 0 || to < 0 || from == to) return
        val item = current.removeAt(from)
        current.add(to, item)
        _allVideos.value = current
        saveVideoOrder(current)
    }

    private val _allVideos = MutableStateFlow<List<VideoItem>>(emptyList())
    val allVideos = combine(_allVideos, com.example.data.PendingRemovals.hiddenPaths) { videos, hidden ->
        videos.filterNot { com.example.data.PendingRemovals.isHidden(it.path, hidden) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val _hiddenContinueUris = MutableStateFlow(readHiddenContinueUris())

    private val _isLoading = MutableStateFlow(true)
    val isLoading = _isLoading.asStateFlow()
    private val _scanStatus = MutableStateFlow(com.example.ui.components.LibraryScanStatus.IDLE)
    val scanStatus = _scanStatus.asStateFlow()
    private val refreshFeedback = LibraryRefreshFeedback()
    val showScanFeedback = refreshFeedback.visible

    private val cacheReady = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val refreshCoordinator = CoalescingRefresh(viewModelScope) { performRefresh() }

    private val _navMode = MutableStateFlow(
        LibraryNavMode.videoTabs.firstOrNull { it.name == libraryPrefs.getString("nav_mode", null) }
            ?: LibraryNavMode.FOLDERS
    )
    val navMode = _navMode.asStateFlow()

    private val _viewMode = MutableStateFlow(
        runCatching { LibraryViewMode.valueOf(libraryPrefs.getString("view_mode", LibraryViewMode.LAYER_LIST.name)!!) }
            .getOrDefault(LibraryViewMode.LAYER_LIST)
    )
    val viewMode = _viewMode.asStateFlow()

    private val _gridMinSize = MutableStateFlow(
        libraryPrefs.getInt("grid_min_size_dp", 160).coerceIn(110, 240)
    )
    val gridMinSize = _gridMinSize.asStateFlow()

    private val _sortOption = MutableStateFlow(
        runCatching { VideoSortOption.valueOf(libraryPrefs.getString("video_sort_option", null) ?: "DATE_DESC") }
            .getOrDefault(VideoSortOption.DATE_DESC)
    )
    private val _customVideoOrderEnabled = MutableStateFlow(
        libraryPrefs.getBoolean("video_custom_order_enabled", !libraryPrefs.contains("video_sort_option"))
    )
    val sortOption = _sortOption.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private val _selectedFolder = MutableStateFlow<String?>(null)
    val selectedFolder = _selectedFolder.asStateFlow()

    // Current directory being browsed in Tree Folders mode. Null = tree root
    // (shows every top-level directory that actually contains videos).
    private val _treeCurrentPath = MutableStateFlow<String?>(null)
    val treeCurrentPath = _treeCurrentPath.asStateFlow()

    val historyRecords = videoDao.getRecentHistory()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    data class ContinueWatchingItem(
        val video: VideoItem,
        val lastPositionMs: Long,
        val durationMs: Long,
        val progressFraction: Float,
        val progressText: String
    )

    val continueWatchingVideos = combine(
        allVideos,
        historyRecords,
        _hiddenContinueUris
    ) { allVideos, history, hiddenUris ->
        val videoMap = allVideos.associateBy { it.uri.toString() }
        history
            .filterNot { it.uriString in hiddenUris }
            .filter { videoMap.containsKey(it.uriString) }
            .filter {
                it.lastPositionMs > 0L &&
                    (it.durationMs <= 0L || it.lastPositionMs < it.durationMs - 5_000L)
            }
            .sortedByDescending { it.lastWatchedTimestamp }
            .mapNotNull { entity ->
            val baseVideo = videoMap[entity.uriString] ?: return@mapNotNull null
            val duration = if (entity.durationMs > 0) entity.durationMs else baseVideo.durationMs
            val position = entity.lastPositionMs
            val fraction = if (duration > 0) {
                (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else 0f

            val formatTime: (Long) -> String = { ms ->
                val totalSeconds = ms / 1000
                val hr = totalSeconds / 3600
                val min = (totalSeconds % 3600) / 60
                val sec = totalSeconds % 60
                if (hr > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", hr, min, sec)
                else String.format(java.util.Locale.US, "%02d:%02d", min, sec)
            }

            val progressText = if (duration > 0 && position > 0) {
                "${formatTime(position)} / ${formatTime(duration)}"
            } else if (duration > 0) {
                formatTime(duration)
            } else {
                "Resume"
            }

            ContinueWatchingItem(
                video = baseVideo.copy(isFavorite = entity.isFavorite),
                lastPositionMs = position,
                durationMs = duration,
                progressFraction = fraction,
                progressText = progressText
            )
            }.take(5)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val favoriteRecords = videoDao.getFavorites()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val playlists = videoDao.getAllPlaylists()
        .stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    val playerSettings = preferencesRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.example.data.AppPlayerSettings())

    // True only once the real persisted settings have been read from disk at least once.
    // Prevents the onboarding flow (welcome/theme/permissions) from flashing on every
    // cold start due to the StateFlow's placeholder default (isFirstLaunch = true)
    // being briefly visible before the actual DataStore value arrives.
    val isSettingsLoaded = preferencesRepo.settingsFlow
        .map { true }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private data class FilterCriteria(
        val navMode: LibraryNavMode,
        val query: String,
        val folder: String?,
        val sort: VideoSortOption,
        val customOrder: Boolean
    )

    private val historyAndFavFlow = combine(historyRecords, favoriteRecords) { history, favorites ->
        Pair(history, favorites)
    }

    private val modeVideos = mutableMapOf<LibraryNavMode, kotlinx.coroutines.flow.StateFlow<List<VideoItem>>>()

    /** Each pager page observes its own precomputed snapshot; swiping never scans storage. */
    fun videosForMode(mode: LibraryNavMode): kotlinx.coroutines.flow.StateFlow<List<VideoItem>> =
        modeVideos.getOrPut(mode) { createModeVideos(mode) }

    private fun createModeVideos(mode: LibraryNavMode) = combine(
        allVideos,
        combine(_searchQuery, _selectedFolder, _sortOption, _customVideoOrderEnabled) { query, folder, sort, customOrder ->
            FilterCriteria(mode, query, if (mode == LibraryNavMode.FOLDERS) folder else null, sort, customOrder)
        },
        historyAndFavFlow
    ) { videos: List<VideoItem>, criteria: FilterCriteria, historyFav: Pair<List<VideoEntity>, List<VideoEntity>> ->
        val (nav, query, folder, sort, customOrder) = criteria
        val (history, favorites) = historyFav
        var list = videos

        if (query.isNotBlank()) {
            list = list.filter {
                it.title.contains(query, ignoreCase = true) ||
                        it.folderName.contains(query, ignoreCase = true) ||
                        it.codec.contains(query, ignoreCase = true)
            }
        }

        if (folder != null) list = list.filter { it.folderKey == folder }
        list = when (nav) {
            LibraryNavMode.RECENT -> {
                val uris = history.map { it.uriString }.toSet()
                list.filter { it.uri.toString() in uris }
            }
            LibraryNavMode.FAVORITES -> {
                val uris = favorites.map { it.uriString }.toSet()
                list.filter { it.uri.toString() in uris }
            }
            else -> list
        }

        // Apply Sorting
        val sorted = when (sort) {
            VideoSortOption.NAME_ASC -> list.sortedBy { it.title.lowercase() }
            VideoSortOption.NAME_DESC -> list.sortedByDescending { it.title.lowercase() }
            VideoSortOption.DATE_DESC -> list.sortedByDescending { it.id }
            VideoSortOption.DATE_ASC -> list.sortedBy { it.id }
            VideoSortOption.SIZE_DESC -> list.sortedByDescending { it.sizeBytes }
            VideoSortOption.DURATION_DESC -> list.sortedWith(
                compareByDescending<VideoItem> { !it.isPartialDownload }
                    .thenByDescending { it.durationMs }
            )
            VideoSortOption.QUALITY_DESC -> list.sortedWith(
                compareByDescending<VideoItem> { it.width * it.height }
                    .thenByDescending { it.isHdr }
                    .thenByDescending { it.sizeBytes }
            )
        }
        if (customOrder) applySavedVideoOrder(sorted) else sorted
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val filteredVideos = _navMode.flatMapLatest { videosForMode(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val folders = allVideos.map { videos ->
        val groups = videos.groupBy { it.folderKey }
        fun displayName(key: String, group: List<VideoItem>) =
            if (key == com.example.model.DOWNLOAD_FOLDER_KEY) "Download" else group.first().folderName
        val nameCounts = groups.entries.groupingBy { (key, group) -> displayName(key, group) }.eachCount()
        groups.map { (key, group) ->
            val first = group.first()
            val name = displayName(key, group)
            VideoFolder(
                name = name,
                videoCount = group.size,
                sampleVideo = first,
                hasNewVideo = group.any { it.isNewVideo },
                key = key,
                location = if (nameCounts[name] == 1) null
                    else if (key.startsWith("dir:")) key.removePrefix("dir:") else "Imported media",
            )
        }.sortedWith(compareBy({ it.name.lowercase() }, { it.key }))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    init {
        viewModelScope.launch {
            try {
                val cached = withContext(Dispatchers.IO) { com.example.data.MediaLibraryCache.readVideos(application) }
                if (cached != null) {
                    _allVideos.value = withContext(Dispatchers.Default) { applySavedVideoOrder(cached) }
                    _isLoading.value = false
                }
            } finally { cacheReady.complete(Unit) }
            refreshVideos(silent = true)
        }
        viewModelScope.launch {
            BrowserDownloads.downloads.map { list ->
                list.filter { it.isVideo && it.status != com.example.downloads.BrowserDownloadStatus.CANCELLED }
                    .map { listOf(it.id, it.fileName, it.savedUri, it.status, it.downloadedBytes / 1_048_576L) }
            }.distinctUntilChanged().collect { refreshVideos(silent = true); delay(1_500L) }
        }
        startDownloadsObserver()
        // Make every video's thumbnail ahead of time, so the library shows them at once.
        viewModelScope.launch(Dispatchers.IO) {
            // Only finished videos count: a download's size changes every few seconds and
            // would restart the work each time.
            _allVideos.map { list -> list.filter { !it.isPartialDownload } }
                .distinctUntilChanged { old, new -> old.map(com.example.util.VideoThumbnailCache::keyFor) == new.map(com.example.util.VideoThumbnailCache::keyFor) }
                .collectLatest { videos ->
                if (videos.isEmpty()) return@collectLatest
                delay(2_000L)
                com.example.util.VideoThumbnailCache.prefetch(application, videos)
            }
        }
        periodicRefreshJob = viewModelScope.launch {
            var idleTicks = 0
            while (isActive) {
                delay(5_000L)
                val writing = BrowserDownloads.downloads.value.any { it.needsService } || System.currentTimeMillis() < fastPollUntilMs ||
                    _allVideos.value.any { it.isPartialDownload }
                idleTicks = if (writing) 0 else idleTicks + 1
                if (writing || idleTicks >= 12) {
                    idleTicks = 0
                    refreshVideos(silent = true)
                }
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        application.contentResolver.registerContentObserver(collection, true, mediaStoreObserver)
    }

    private fun startDownloadsObserver() {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloads.isDirectory) return
        // The File-taking constructor is API 29+. The path overload watches the same
        // directory and also exists on the Android 7–9 versions we support.
        @Suppress("DEPRECATION")
        downloadsObserver = object : FileObserver(
            downloads.absolutePath,
            FileObserver.CREATE or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE
        ) {
            override fun onEvent(event: Int, path: String?) {
                val name = path?.lowercase() ?: return
                if (name.endsWith(".mp4") || name.endsWith(".mkv") ||
                    name.endsWith(".webm") || name.endsWith(".mov") ||
                    name.endsWith(".avi") || name.endsWith(".ts") ||
                    name.endsWith(".m4v") || name.endsWith(".3gp") ||
                    PendingDownloadFormat.isPending(name)
                ) {
                    requestFastPolling()
                    refreshVideos(silent = true)
                }
            }
        }.also { it.startWatching() }
    }

    fun refreshVideos(silent: Boolean = false) {
        refreshFeedback.request(userInitiated = !silent)
        // Clear revoked / narrowed access synchronously, before a coalesced scan waits.
        val access = com.example.data.LibraryAccessPolicy.scope(getApplication(), false)
        if (access != com.example.data.LibraryAccessPolicy.Scope.FULL) {
            _allVideos.value = emptyList()
            _scanStatus.value = if (access == com.example.data.LibraryAccessPolicy.Scope.NONE)
                com.example.ui.components.LibraryScanStatus.IDLE else com.example.ui.components.LibraryScanStatus.SCANNING
        }
        if (!silent) _isLoading.value = true
        refreshCoordinator.request()
    }

    private suspend fun performRefresh() {
        cacheReady.await()
        val access = com.example.data.LibraryAccessPolicy.scope(getApplication(), audio = false)
        if (access == com.example.data.LibraryAccessPolicy.Scope.NONE) {
            _allVideos.value = emptyList()
            _scanStatus.value = com.example.ui.components.LibraryScanStatus.IDLE
            _isLoading.value = false
            refreshFeedback.finish()
            withContext(Dispatchers.IO) { com.example.data.MediaLibraryCache.clear(getApplication(), false) }
            return
        }
        if (access == com.example.data.LibraryAccessPolicy.Scope.SELECTED) _allVideos.value = emptyList()
        _scanStatus.value = com.example.ui.components.LibraryScanStatus.SCANNING
        refreshFeedback.begin(hasContent = _allVideos.value.isNotEmpty())
        try {
            val snapshot = MediaScanner.scanLocalVideos(getApplication())
            if (com.example.data.LibraryAccessPolicy.scope(getApplication(), false) != access) {
                _allVideos.value = emptyList()
                _scanStatus.value = com.example.ui.components.LibraryScanStatus.IDLE
                withContext(Dispatchers.IO) { com.example.data.MediaLibraryCache.clear(getApplication(), false) }
                return
            }
            val resolvedVideos = withContext(Dispatchers.Default) {
                // Provider failures are not proof that existing files disappeared.
                val scanned = if (snapshot.complete || access != com.example.data.LibraryAccessPolicy.Scope.FULL) snapshot.videos else
                    (snapshot.videos + _allVideos.value.filterNot { it.isPartialDownload }).distinctBy { it.path.ifBlank { it.uri.toString() } }
                val seen = libraryPrefs.getStringSet("seen_video_new_paths", emptySet()).orEmpty()
                applySavedVideoOrder(scanned.map { video ->
                    if (video.isNewVideo && seen.contains(video.path.ifBlank { video.uri.toString() })) video.copy(isNewVideo = false) else video
                })
            }
            _allVideos.value = resolvedVideos
            _scanStatus.value = if (snapshot.complete) com.example.ui.components.LibraryScanStatus.COMPLETE
                else com.example.ui.components.LibraryScanStatus.INCOMPLETE
            if (snapshot.complete) withContext(Dispatchers.IO) { com.example.data.MediaLibraryCache.saveVideos(getApplication(), resolvedVideos) }
            // coroutine/network lookup for every file in a large library.
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _scanStatus.value = com.example.ui.components.LibraryScanStatus.INCOMPLETE
            android.util.Log.w("HiLibrary", "Video refresh unavailable; keeping last successful library", error)
        } finally { _isLoading.value = false; refreshFeedback.finish() }
    }

    fun setNavMode(mode: LibraryNavMode) {
        libraryPrefs.edit().putString("nav_mode", mode.name).apply()
        _navMode.value = mode
        _selectedFolder.value = null
        _treeCurrentPath.value = null
    }

    val treeRoot: kotlinx.coroutines.flow.StateFlow<TreeFolderNode?> = allVideos
        .map { videos -> buildFolderTree(videos) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    /** The tree node currently being browsed (root when [treeCurrentPath] is null). */
    val currentTreeNode: kotlinx.coroutines.flow.StateFlow<TreeFolderNode?> = combine(
        treeRoot, _treeCurrentPath
    ) { root, path -> findTreeNode(root, path) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Lazily, null)

    private fun buildFolderTree(videos: List<VideoItem>): TreeFolderNode? {
        if (videos.isEmpty()) return null

        class MutableNode(val name: String, val dirPath: String) {
            val children = linkedMapOf<String, MutableNode>()
            val directVideos = mutableListOf<VideoItem>()
        }

        val entries = videos.mapNotNull { video ->
            val dir = video.path.substringBeforeLast('/', missingDelimiterValue = "")
            if (dir.isBlank()) null else dir to video
        }
        if (entries.isEmpty()) return null

        val segmentLists = entries.map { (dir, _) -> dir.split('/').filter { it.isNotBlank() } }
        val minLen = segmentLists.minOf { it.size }
        var commonPrefixLen = 0
        outer@ while (commonPrefixLen < minLen) {
            val candidate = segmentLists[0][commonPrefixLen]
            for (segs in segmentLists) {
                if (segs[commonPrefixLen] != candidate) break@outer
            }
            commonPrefixLen++
        }

        val root = MutableNode(name = "Storage", dirPath = "")
        for ((dir, video) in entries) {
            val segments = dir.split('/').filter { it.isNotBlank() }.drop(commonPrefixLen)
            var current = root
            var pathAcc = ""
            for (segment in segments) {
                pathAcc = if (pathAcc.isEmpty()) segment else "$pathAcc/$segment"
                current = current.children.getOrPut(segment) { MutableNode(segment, pathAcc) }
            }
            current.directVideos.add(video)
        }

        fun freeze(node: MutableNode): TreeFolderNode {
            val children = node.children.values.map { freeze(it) }.sortedBy { it.name.lowercase() }
            val total = node.directVideos.size + children.sumOf { it.totalVideoCount }
            return TreeFolderNode(
                name = node.name,
                dirPath = node.dirPath,
                childFolders = children,
                directVideos = node.directVideos.sortedBy { it.title.lowercase() },
                totalVideoCount = total,
                hasNewVideo = node.directVideos.any { it.isNewVideo } || children.any { it.hasNewVideo }
            )
        }

        return freeze(root)
    }

    private fun findTreeNode(root: TreeFolderNode?, dirPath: String?): TreeFolderNode? {
        if (root == null) return null
        if (dirPath.isNullOrBlank()) return root
        var current: TreeFolderNode = root
        for (segment in dirPath.split('/').filter { it.isNotBlank() }) {
            val next = current.childFolders.find { it.name == segment } ?: return null
            current = next
        }
        return current
    }

    fun navigateTreeInto(dirPath: String) {
        _treeCurrentPath.value = dirPath
    }

    /** Moves up one directory level. Returns false if already at the tree root. */
    fun navigateTreeUp(): Boolean {
        val current = _treeCurrentPath.value ?: return false
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
        _treeCurrentPath.value = parent.ifBlank { null }
        return true
    }

        fun toggleViewMode() {
        setViewMode(if (_viewMode.value == LibraryViewMode.LAYER_LIST) LibraryViewMode.GRADLE_GRID else LibraryViewMode.LAYER_LIST)
    }
    fun setViewMode(mode: LibraryViewMode) {
        libraryPrefs.edit().putString("view_mode", mode.name).apply()
        _viewMode.value = mode
    }

    fun setGridMinSize(sizeDp: Int) {
        val clamped = sizeDp.coerceIn(110, 240)
        libraryPrefs.edit().putInt("grid_min_size_dp", clamped).apply()
        _gridMinSize.value = clamped
    }

    fun setSortOption(option: VideoSortOption) {
        libraryPrefs.edit().putString("video_sort_option", option.name)
            .putBoolean("video_custom_order_enabled", false).apply()
        _customVideoOrderEnabled.value = false
        _sortOption.value = option
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun selectFolder(key: String?) {
        _selectedFolder.value = key
    }

    fun toggleFavorite(video: VideoItem, isFavorite: Boolean) {
        viewModelScope.launch {
            val record = videoDao.getVideoRecord(video.uri.toString())
            if (record != null) {
                videoDao.updateFavorite(video.uri.toString(), !isFavorite)
            } else {
                videoDao.insertOrUpdate(
                    VideoEntity(
                        uriString = video.uri.toString(),
                        title = video.title,
                        durationMs = video.durationMs,
                        isFavorite = true
                    )
                )
            }
        }
    }

    fun addExternalVideo(uri: Uri, onReady: (VideoItem) -> Unit) {
        viewModelScope.launch {
            val item = MediaScanner.createVideoItemFromUri(getApplication(), uri)
            _allVideos.value = listOf(item) + _allVideos.value.filter { it.uri != uri }
            onReady(item)
        }
    }

    /**
     * The videos of the folder [video] is in, for Next/Previous, when the library has that file.
     * A video another app opened is matched by its link, or by its name and size; it keeps its
     * own link in the list. Without a match, only [video] itself.
     */
    fun folderQueueFor(video: VideoItem): List<VideoItem> {
        val library = allVideos.value.filter { it.path.startsWith("/") }
        val match = library.firstOrNull { it.uri == video.uri }
            ?: library.firstOrNull { it.path == video.path }
            ?: video.title.takeIf { it.isNotBlank() && video.sizeBytes > 0 }?.let { name ->
                library.filter { it.sizeBytes == video.sizeBytes && it.path.substringAfterLast('/') == name }
                    .singleOrNull()
            }
            ?: return listOf(video)
        val folder = match.path.substringBeforeLast('/')
        return library.filter { it.path.substringBeforeLast('/') == folder && !it.isPartialDownload }
            .distinctBy { it.path }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.path.substringAfterLast('/') })
            .map { if (it.path == match.path) video else it }
            .ifEmpty { listOf(video) }
    }

    fun createPlaylist(name: String) {
        viewModelScope.launch {
            if (name.isNotBlank()) {
                videoDao.insertPlaylist(PlaylistEntity(name = name.trim()))
            }
        }
    }

    fun clearAllHistory() {
        viewModelScope.launch {
            videoDao.clearHistory()
        }
    }

    fun removeFromContinueWatching(uriString: String) {
        val updated = _hiddenContinueUris.value + uriString
        _hiddenContinueUris.value = updated
        persistHiddenContinueUris(updated)
        // Removing an item from this strip only hides it from Continue Watching.
        // Keep its VideoEntity so opening it from the Videos library can resume
        // from the saved position.
    }

    fun markVideoOpened(video: VideoItem) {
        val key = video.path.ifBlank { video.uri.toString() }
        val seen = libraryPrefs.getStringSet("seen_video_new_paths", emptySet()).orEmpty().toMutableSet()
        if (seen.add(key)) {
            libraryPrefs.edit().putStringSet("seen_video_new_paths", seen).apply()
            _allVideos.value = _allVideos.value.map {
                if (it.path.ifBlank { it.uri.toString() } == key) it.copy(isNewVideo = false) else it
            }
        }
        val updatedHidden = _hiddenContinueUris.value - video.uri.toString()
        _hiddenContinueUris.value = updatedHidden
        persistHiddenContinueUris(updatedHidden)
    }

    fun setThemeMode(mode: com.example.data.AppThemeMode) {
        viewModelScope.launch {
            preferencesRepo.setThemeMode(mode)
        }
    }

    fun setColourfulUi(enabled: Boolean) {
        viewModelScope.launch { preferencesRepo.setColourfulUi(enabled) }
    }

    fun setCustomThemeColors(
        textHex: String,
        backgroundHex: String,
        primaryHex: String,
        surfaceHex: String,
        textOpacity: Int,
        backgroundOpacity: Int,
        primaryOpacity: Int,
        surfaceOpacity: Int,
    ) {
        viewModelScope.launch {
            preferencesRepo.setCustomThemeColors(
                textHex, backgroundHex, primaryHex, surfaceHex,
                textOpacity, backgroundOpacity, primaryOpacity, surfaceOpacity,
            )
        }
    }

    fun setFirstLaunchCompleted() {
        viewModelScope.launch {
            preferencesRepo.setFirstLaunchCompleted()
        }
    }

    fun setHwAccelerationMode(mode: com.example.data.HwAccelerationMode) {
        viewModelScope.launch {
            preferencesRepo.setHwAccelerationMode(mode)
        }
    }

    fun setWideColorGamut(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setWideColorGamut(enabled)
        }
    }

    fun setHdrEnhance(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setHdrEnhance(enabled)
        }
    }

    fun setRemuxUltraBufferMode(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setRemuxUltraBufferMode(enabled)
        }
    }

    fun setBackgroundPlay(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setBackgroundPlay(enabled)
        }
    }

    fun setAutoPip(enabled: Boolean) {
        viewModelScope.launch {
            preferencesRepo.setAutoPip(enabled)
        }
    }

    fun setUiTextSize(sizeSp: Int) {
        viewModelScope.launch {
            preferencesRepo.setUiTextSize(sizeSp)
        }
    }

    fun removeVideoRecords(videos: Collection<VideoItem>) {
        if (videos.isEmpty()) return
        // Drop them from the list at once; the rescan below confirms it.
        val gone = videos.mapTo(HashSet()) { it.uri }
        _allVideos.value = _allVideos.value.filterNot { it.uri in gone }
        viewModelScope.launch(Dispatchers.IO) {
            videos.forEach { video ->
                videoDao.deleteRecord(video.uri.toString())
            }
            withContext(Dispatchers.Main) {
                refreshVideos(silent = true)
            }
        }
    }

    fun renameVideo(video: VideoItem, requestedName: String) {
        val cleanName = requestedName.trim()
        if (cleanName.isBlank() || cleanName.contains('/') || cleanName.contains('\\')) return
        viewModelScope.launch(Dispatchers.IO) {
            val originalExtension = File(video.title).extension.ifBlank { File(video.path).extension }
            val finalName = if (originalExtension.isNotBlank() && !cleanName.endsWith(".$originalExtension", ignoreCase = true)) {
                "$cleanName.$originalExtension"
            } else cleanName
            runCatching {
                if (video.path.isNotBlank() && File(video.path).exists()) {
                    val parent = File(video.path).parentFile ?: return@runCatching
                    val target = File(parent, finalName)
                    if (!target.exists()) File(video.path).renameTo(target)
                } else if (video.uri != Uri.EMPTY) {
                    getApplication<Application>().contentResolver.update(
                        video.uri,
                        ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, finalName) },
                        null,
                        null
                    )
                }
            }
            refreshVideos()
        }
    }

    override fun onCleared() {
        refreshCoordinator.close()
        periodicRefreshJob?.cancel()
        periodicRefreshJob = null
        downloadsObserver?.stopWatching()
        downloadsObserver = null
        getApplication<Application>().contentResolver.unregisterContentObserver(mediaStoreObserver)
        super.onCleared()
    }
}
