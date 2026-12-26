package com.example.ui.screens

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.ViewList
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import com.example.ui.theme.AppDropdownMenu as DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.filemanager.StoragePermission
import com.example.model.VideoItem
import com.example.ui.components.FolderItemRow
import com.example.ui.components.FolderGridCard
import com.example.ui.components.VideoGridCard
import com.example.ui.components.VideoInfoDialog
import com.example.ui.components.VideoItemCard
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.LocalHiUiMetrics
import com.example.viewmodel.LibraryNavMode
import com.example.viewmodel.LibraryViewMode
import com.example.viewmodel.LibraryViewModel
import com.example.viewmodel.VideoSortOption
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState

internal data class VideoSelectionToolbarState(
    val count: Int, val onClose: () -> Unit, val onSelectAll: () -> Unit,
    val onClear: () -> Unit, val onProperties: () -> Unit, val onDelete: () -> Unit,
)

@Composable
internal fun VideoSelectionToolbar(state: VideoSelectionToolbarState) {
    com.example.ui.components.InlineSelectionToolbar(
        count = state.count, onClose = state.onClose, onSelectAll = state.onSelectAll,
        onClear = state.onClear, onProperties = state.onProperties, onDelete = state.onDelete,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun VideoLibraryPage(
    libraryViewModel: LibraryViewModel,
    onOpenVideo: (VideoItem) -> Unit,
    onOpenFromStart: (VideoItem) -> Unit,
    onOpenSettings: () -> Unit,
    onDeleteVideos: (Collection<VideoItem>) -> Unit = {},
    modifier: Modifier = Modifier,
    includeHeader: Boolean = true,
    onSearchRequested: (() -> Unit)? = null,
    pageMode: LibraryNavMode,
    isActive: Boolean,
    mediaAccess: com.example.ui.components.LibraryMediaAccess,
    onSelectionChanged: (Boolean) -> Unit,
    onSelectionToolbarChanged: (VideoSelectionToolbarState?) -> Unit,
    onPlaybackQueueSelected: (List<VideoItem>) -> Unit,
    onPlayAsAudio: (VideoItem) -> Unit,
) {
    val context = LocalContext.current
    val availableVideos by libraryViewModel.allVideos.collectAsStateWithLifecycle()
    val pageVideos = remember(libraryViewModel, pageMode) { libraryViewModel.videosForMode(pageMode) }
    val libraryVideos by pageVideos.collectAsStateWithLifecycle()
    val availableFolders by libraryViewModel.folders.collectAsStateWithLifecycle()
    val navMode = pageMode
    val viewMode by libraryViewModel.viewMode.collectAsStateWithLifecycle()
    val gridMinSize by libraryViewModel.gridMinSize.collectAsStateWithLifecycle()
    val sortOption by libraryViewModel.sortOption.collectAsStateWithLifecycle()
    val sharedFolder by libraryViewModel.selectedFolder.collectAsStateWithLifecycle()
    val selectedFolder = sharedFolder.takeIf { pageMode == LibraryNavMode.FOLDERS }
    val searchQuery by libraryViewModel.searchQuery.collectAsStateWithLifecycle()
    val isLoading by libraryViewModel.isLoading.collectAsStateWithLifecycle()
    val scanStatus by libraryViewModel.scanStatus.collectAsStateWithLifecycle()
    val showScanFeedback by libraryViewModel.showScanFeedback.collectAsStateWithLifecycle()
    val canShowLibrary = mediaAccess.granted && !(mediaAccess.limited && scanStatus == com.example.ui.components.LibraryScanStatus.SCANNING)
    val allVideos = if (canShowLibrary) availableVideos else emptyList()
    val folders = if (canShowLibrary) availableFolders else emptyList()
    // The swipe guide is drawn once over the whole pager by HomeScreen.
    val historyRecords by libraryViewModel.historyRecords.collectAsStateWithLifecycle()
    val availableContinueWatching by libraryViewModel.continueWatchingVideos.collectAsStateWithLifecycle()
    val continueWatchingVideos = if (canShowLibrary) availableContinueWatching else emptyList()
    val playerSettings by libraryViewModel.playerSettings.collectAsStateWithLifecycle()
    val gridTransformState = androidx.compose.foundation.gestures.rememberTransformableState { zoomChange, _, _ ->
        if (viewMode == LibraryViewMode.GRADLE_GRID && zoomChange.isFinite() && kotlin.math.abs(zoomChange - 1f) > 0.005f) {
            libraryViewModel.setGridMinSize((gridMinSize / zoomChange).roundToInt())
        }
    }
    val pinchGridModifier = Modifier.transformable(
        state = gridTransformState,
        canPan = { false },
        enabled = viewMode == LibraryViewMode.GRADLE_GRID
    )
    val treeCurrentPath by libraryViewModel.treeCurrentPath.collectAsStateWithLifecycle()
    val currentTreeNode by libraryViewModel.currentTreeNode.collectAsStateWithLifecycle()

    var showFolders by rememberSaveable { mutableStateOf(false) }
    var inspectVideo by remember { mutableStateOf<VideoItem?>(null) }
    var selectedVideoPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedFolderKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var isVideoSelectionMode by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<VideoItem?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    // Overflow-menu deletion is independent from long-press multi-select.
    // A one-item delete must never turn on the library action bar.
    var pendingDeleteVideos by remember { mutableStateOf<List<VideoItem>?>(null) }
    var pendingPrivateVideo by remember { mutableStateOf<VideoItem?>(null) }
    var pendingMp3Video by remember { mutableStateOf<VideoItem?>(null) }
    var showPremiumPlans by remember { mutableStateOf(false) }
    var showSelectionProperties by remember { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    val selectionMode = isVideoSelectionMode
    // On a phone held sideways the folders stand beside the videos of the open one.
    val folderPanes = com.example.ui.components.isSidewaysPhone() && navMode == LibraryNavMode.FOLDERS && folders.isNotEmpty()
    // The first folder is open there until another is chosen. A search looks through all of them.
    val openFolder = selectedFolder ?: if (folderPanes && searchQuery.isBlank()) folders.first().key else null
    val filteredVideos = remember(libraryVideos, openFolder, folderPanes) {
        // Until the library has caught up with a newly chosen folder, the list stays as it was.
        if (!folderPanes || openFolder == null) libraryVideos
        else libraryVideos.filter { it.folderKey == openFolder }.ifEmpty { libraryVideos }
    }
    androidx.compose.runtime.SideEffect {
        if (isActive) {
            onSelectionChanged(selectionMode || inspectVideo != null || renameTarget != null || pendingDeleteVideos != null || showSelectionProperties)
        }
    }
    // Imported, SAF, and growing downloads can share a MediaStore ID of zero.
    // Use their path/URI as the key so Compose never reuses a visible row's
    // thumbnail or overflow state when the library list is scrolled.
    fun videoKey(video: VideoItem): String = video.path.ifBlank {
        video.uri.toString().takeIf { it.isNotBlank() && it != Uri.EMPTY.toString() }
            ?: "video:${video.id}:${video.title}"
    }
    val selectedVideos = remember(selectedVideoPaths, selectedFolderKeys, allVideos) {
        val treeKeys = selectedFolderKeys.filter { it.startsWith("path:") }
        allVideos.filter { video ->
            videoKey(video) in selectedVideoPaths || video.folderKey in selectedFolderKeys || treeKeys.any { key ->
                videoBelongsToSelectedFolder(key, video.path, video.folderName)
            }
        }
    }
    // Filtering, sorting and saved-order application already completed off-main.
    val orderedFilteredVideos = filteredVideos
    val currentOrderedVideos = rememberUpdatedState(orderedFilteredVideos)
    val displayedQueue = if (navMode == LibraryNavMode.TREE_FOLDERS)
        currentTreeNode?.directVideos.orEmpty() else orderedFilteredVideos
    val onVideoSelected: (VideoItem) -> Unit = { video ->
        onPlaybackQueueSelected(displayedQueue)
        onOpenVideo(video)
    }
    val onPlayFromStart: (VideoItem) -> Unit = { video ->
        onPlaybackQueueSelected(displayedQueue)
        onOpenFromStart(video)
    }
    val onAudioSelected: (VideoItem) -> Unit = { video ->
        onPlaybackQueueSelected(displayedQueue)
        onPlayAsAudio(video)
    }
    var hasFullDownloadAccess by remember { mutableStateOf(StoragePermission.isGranted()) }
    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        hasFullDownloadAccess = StoragePermission.isGranted()
        libraryViewModel.refreshVideos(silent = true)
    }
    val showContinueWatching = searchQuery.isBlank() &&
        openFolder == null &&
        (navMode != LibraryNavMode.TREE_FOLDERS || treeCurrentPath == null) &&
        continueWatchingVideos.isNotEmpty()
    // The controls item remains mounted during selection, keeping row indices stable.
    val currentVideoHeaderOffset = rememberUpdatedState(1 + if (showContinueWatching) 1 else 0)
    val videoListState = rememberLazyListState()
    val reorderableVideoListState = rememberReorderableLazyListState(videoListState) { from, to ->
        val items = currentOrderedVideos.value
        val fromIndex = from.index - currentVideoHeaderOffset.value
        val toIndex = to.index - currentVideoHeaderOffset.value
        if (fromIndex in items.indices && toIndex in items.indices) {
            libraryViewModel.moveVideoKeysInDisplayOrder(
                videoKey(items[fromIndex]),
                videoKey(items[toIndex])
            )
        }
    }
    val videoGridState = rememberLazyGridState()
    val reorderableVideoGridState = rememberReorderableLazyGridState(videoGridState) { from, to ->
        val items = currentOrderedVideos.value
        val fromIndex = from.index - currentVideoHeaderOffset.value
        val toIndex = to.index - currentVideoHeaderOffset.value
        if (fromIndex in items.indices && toIndex in items.indices) {
            libraryViewModel.moveVideoKeysInDisplayOrder(
                videoKey(items[fromIndex]),
                videoKey(items[toIndex])
            )
        }
    }
    val folderListState = rememberLazyListState()
    val folderGridState = rememberLazyGridState()
    val treeListState = rememberLazyListState()
    fun isTicked(video: VideoItem) = videoKey(video) in selectedVideoPaths || video.folderKey in selectedFolderKeys

    fun toggleVideoSelection(video: VideoItem) {
        val key = videoKey(video)
        if (video.folderKey in selectedFolderKeys) {
            // One video less than the whole folder: the others stay ticked, one by one.
            selectedVideoPaths = selectedVideoPaths + allVideos.filter { it.folderKey == video.folderKey }.map(::videoKey) - key
            selectedFolderKeys = selectedFolderKeys - video.folderKey
        } else {
            selectedVideoPaths = if (key in selectedVideoPaths) selectedVideoPaths - key else selectedVideoPaths + key
        }
        isVideoSelectionMode = true
    }

    fun toggleFolderSelection(key: String) {
        selectedFolderKeys = if (key in selectedFolderKeys) selectedFolderKeys - key else selectedFolderKeys + key
        isVideoSelectionMode = true
    }

    fun exitVideoSelectionMode() {
        selectedFolderKeys = emptySet()
        selectedVideoPaths = emptySet()
        isVideoSelectionMode = false
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let {
            libraryViewModel.addExternalVideo(it) { item ->
                onVideoSelected(item)
            }
        }
    }

    val historyMap = remember(historyRecords) {
        historyRecords.associateBy { it.uriString }
    }

    val palette = LocalHiPalette.current
    val uiMetrics = LocalHiUiMetrics.current

    // Beside the folder list, another folder is read from its first video.
    fun openBeside(key: String?) {
        if ((key ?: folders.firstOrNull()?.key) != openFolder) {
            videoListState.requestScrollToItem(0)
            videoGridState.requestScrollToItem(0)
        }
        libraryViewModel.selectFolder(key)
    }

    // Back handler to navigate back to folder directory when inside a folder. Beside the folder
    // list that is the first folder, where it started, and from there Back leaves as usual.
    BackHandler(enabled = isActive && selectedFolder != null && !(folderPanes && selectedFolder == folders.first().key)) {
        if (folderPanes) openBeside(null) else libraryViewModel.selectFolder(null)
    }

    // Back handler for Tree Folders: step up one directory level at a time
    // instead of exiting the tree entirely.
    BackHandler(enabled = isActive && navMode == LibraryNavMode.TREE_FOLDERS && treeCurrentPath != null) {
        libraryViewModel.navigateTreeUp()
    }

    // The last enabled handler wins: cancel selection before navigating a tree folder.
    BackHandler(enabled = isActive && selectionMode) { exitVideoSelectionMode() }

    val isVideoHome = selectedFolder == null &&
        (navMode != LibraryNavMode.TREE_FOLDERS || treeCurrentPath == null)
    LaunchedEffect(isVideoHome, isActive) {
        if (isActive && !isVideoHome) {
            libraryViewModel.setSearchQuery("")
        }
    }
    LaunchedEffect(folderPanes, folders, selectedFolder) {
        // Its last video was deleted or moved, so the open folder is gone from the list.
        if (folderPanes && isActive && selectedFolder != null && folders.none { it.key == selectedFolder }) libraryViewModel.selectFolder(null)
    }
    val selectionCandidates = if (navMode == LibraryNavMode.TREE_FOLDERS) currentTreeNode?.directVideos.orEmpty() else filteredVideos
    LaunchedEffect(selectedFolder, treeCurrentPath, navMode) { exitVideoSelectionMode() }
    val toolbarState = remember(selectionMode, selectedVideos, selectionCandidates, selectedFolderKeys, folders, currentTreeNode, selectedFolder, navMode, searchQuery, folderPanes) {
        if (!selectionMode) null else VideoSelectionToolbarState(
            count = selectedVideos.size,
            onClose = { exitVideoSelectionMode() },
            onSelectAll = if (folderPanes) ({
                // Everything in view, together with what is ticked in the folder list.
                selectedVideoPaths = selectedVideoPaths + selectionCandidates.map(::videoKey)
            }) else ({
                val folderOverview = navMode == LibraryNavMode.FOLDERS && selectedFolder == null && searchQuery.isBlank()
                selectedVideoPaths = if (folderOverview) emptySet() else selectionCandidates.map(::videoKey).toSet()
                selectedFolderKeys = when {
                    folderOverview -> folders.map { it.key }.toSet()
                    navMode == LibraryNavMode.TREE_FOLDERS -> currentTreeNode?.childFolders.orEmpty().map { "path:${it.dirPath}" }.toSet()
                    else -> emptySet()
                }
            }),
            onClear = { selectedVideoPaths = emptySet(); selectedFolderKeys = emptySet() },
            onProperties = { showSelectionProperties = true },
            onDelete = { pendingDeleteVideos = selectedVideos },
        )
    }
    androidx.compose.runtime.SideEffect { if (isActive) onSelectionToolbarChanged(toolbarState) }
    val videoSelectionActions: @Composable () -> Unit = { toolbarState?.let { VideoSelectionToolbar(it) } }

    // Folder breadcrumbs and contextual selection controls scroll with their
    // content. The shared search/category toolbar remains outside the pager.
    val libraryControls: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            if ((selectedFolder != null && !folderPanes) || (navMode == LibraryNavMode.TREE_FOLDERS && treeCurrentPath != null)) {
                Box(Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.CenterStart) {
                    run {
                        // 3. FOLDER NAVIGATION BREADCRUMB & STATUS BAR
                        if (selectedFolder != null) {
                            // Inside Folder Header Bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(palette.surfaceElevated)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { libraryViewModel.selectFolder(null) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back to Folders",
                                        tint = palette.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = folders.firstOrNull { it.key == selectedFolder }?.name.orEmpty(),
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = palette.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${filteredVideos.size} videos in folder",
                                            fontSize = 11.sp,
                                            color = palette.textSecondary
                                        )
                                    }
                                }

                                // Right: View Mode Toggle & Sort Dropdown
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    IconButton(
                                        onClick = { libraryViewModel.toggleViewMode() },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (viewMode == LibraryViewMode.LAYER_LIST) Icons.Default.GridView else Icons.Default.ViewList,
                                            contentDescription = "Toggle View",
                                            tint = palette.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    Box {
                                        IconButton(
                                            onClick = { sortMenuExpanded = true },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Sort,
                                                contentDescription = "Sort By",
                                                tint = palette.textSecondary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = sortMenuExpanded,
                                            onDismissRequest = { sortMenuExpanded = false },
                                            title = "Sort videos",
                                        ) {
                                            VideoSortOption.entries.forEach { option ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            option.displayName,
                                                            color = if (sortOption == option) palette.primary else palette.textPrimary,
                                                            fontWeight = if (sortOption == option) FontWeight.Bold else FontWeight.Normal,
                                                            fontSize = 14.sp
                                                        )
                                                    },
                                                    onClick = {
                                                        sortMenuExpanded = false
                                                        libraryViewModel.setSortOption(option)
                                                    }
                                                )
                                            }
                                        }
                                    }

                                }
                            }
                        } else if (navMode == LibraryNavMode.TREE_FOLDERS && treeCurrentPath != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable(onClickLabel = "Up one folder") { libraryViewModel.navigateTreeUp() }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Up one folder", tint = palette.primary,
                                    modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(treeCurrentPath?.substringAfterLast('/').orEmpty(), color = palette.textPrimary,
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = com.example.ui.theme.hiScreenContainerColor(),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (includeHeader) TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.example.ui.components.HiPlayerLogoBadge(size = uiMetrics.logoSize)
                        Spacer(Modifier.width(10.dp))
                        Text("HiOne", color = palette.textPrimary, fontWeight = FontWeight.Bold)
                    }
                },
                actions = {
                    IconButton(enabled = !isLoading, onClick = { libraryViewModel.refreshVideos() }, modifier = Modifier.testTag("refresh_videos_button")) {
                        if (isLoading) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = palette.primary)
                        else Icon(Icons.Default.Refresh, "Refresh", tint = palette.textPrimary)
                    }
                },
                windowInsets = TopAppBarDefaults.windowInsets,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = palette.surface),
            )
        },
        floatingActionButton = {}
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {

            // 4. PLAN SHEET CONTENT CANVAS
            // Keep branch-specific fillMaxSize() lists below the toolbar/header.
            // A weighted canvas prevents them from drawing underneath the controls.
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Match the adaptive grids using actual content width, padding, and gaps.
                val folderMinSize = com.example.ui.components.LibraryGrid.folderMin(gridMinSize, androidx.compose.ui.platform.LocalDensity.current.fontScale)
                val folderColumns = ((maxWidth.value - 24f + 10f) / (folderMinSize.value + 10f))
                    .toInt().coerceAtLeast(1)
            Column(Modifier.fillMaxSize()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !hasFullDownloadAccess && allVideos.any { it.isPartialDownload }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Allow all-files access to show unfinished browser downloads.",
                        modifier = Modifier.weight(1f),
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                    TextButton(
                        onClick = {
                            allFilesAccessLauncher.launch(StoragePermission.buildRequestIntent(context))
                        }
                    ) {
                        Text("Allow", color = palette.primary, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (mediaAccess.granted) {
                com.example.ui.components.LibraryAccessExplanation(audio = false)
                // Cached-content and periodic refreshes remain silent.
            }
            if (!mediaAccess.granted || (showScanFeedback && scanStatus == com.example.ui.components.LibraryScanStatus.SCANNING && allVideos.isEmpty())) {
                libraryControls()
            }
            com.example.ui.components.FolderPanes(
                rows = if (!folderPanes) null else folders.map { folder -> com.example.ui.components.FolderPaneRow(
                    key = folder.key, name = folder.name,
                    details = if (folder.videoCount == 1) "1 video" else "${folder.videoCount} videos",
                    icon = Icons.Default.Folder, isNew = folder.hasNewVideo, isTicked = folder.key in selectedFolderKeys,
                ) },
                // While folders are being ticked, only the ticked ones stand out.
                openKey = openFolder.takeIf { !selectionMode },
                onOpen = { key -> if (selectionMode) toggleFolderSelection(key) else openBeside(key) },
                onLongPress = { toggleFolderSelection(it) },
                modifier = Modifier.fillMaxSize(),
            ) {
            if (!mediaAccess.granted) {
                com.example.ui.components.LibraryPermissionPanel(audio = false, onOpenSettings = mediaAccess.openSettings, error = mediaAccess.error)
            } else if (showScanFeedback && scanStatus == com.example.ui.components.LibraryScanStatus.SCANNING && allVideos.isEmpty()) {
                com.example.ui.components.LibraryScanFeedback(scanStatus, 0, audio = false, centered = true)
            } else if (
                navMode == LibraryNavMode.FOLDERS &&
                    selectedFolder == null &&
                    searchQuery.isBlank() &&
                    !folderPanes
            ) {
                // CLEAN FOLDER SYSTEM VIEW (Matching User's Reference Image)
                if (folders.isEmpty()) {
                    EmptyState(onBrowse = { filePickerLauncher.launch(arrayOf("video/*")) }, onRefresh = { libraryViewModel.refreshVideos() })
                } else if (viewMode == LibraryViewMode.GRADLE_GRID) {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = folderMinSize),
                        state = folderGridState,
                        contentPadding = PaddingValues(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize().then(pinchGridModifier)
                    ) {
                        item(key = "library_controls", span = { GridItemSpan(maxLineSpan) }) { libraryControls() }
                        if (showContinueWatching) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                ContinueWatchingStrip(
                                    items = continueWatchingVideos,
                                    onVideoSelected = { video ->
                                        onPlaybackQueueSelected(continueWatchingVideos.map { it.video })
                                        onOpenVideo(video)
                                    },
                                    onRemove = { libraryViewModel.removeFromContinueWatching(it) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                        itemsIndexed(
                            items = folders,
                            key = { _, folder -> folder.key },
                            contentType = { _, _ -> "folder_card" }
                        ) { _, folder ->
                            FolderGridCard(
                                name = folder.name,
                                videoCount = folder.videoCount,
                                hasNewVideo = folder.hasNewVideo,
                                isSelected = folder.key in selectedFolderKeys,
                                onClick = { if (selectionMode) toggleFolderSelection(folder.key) else libraryViewModel.selectFolder(folder.key) },
                                onLongClick = { toggleFolderSelection(folder.key) }
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = folderListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        item(key = "library_controls") { libraryControls() }
                        if (showContinueWatching) {
                            item {
                                ContinueWatchingStrip(
                                    items = continueWatchingVideos,
                                    onVideoSelected = { video ->
                                        onPlaybackQueueSelected(continueWatchingVideos.map { it.video })
                                        onOpenVideo(video)
                                    },
                                    onRemove = { libraryViewModel.removeFromContinueWatching(it) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                        itemsIndexed(
                            items = folders,
                            key = { _, folder -> folder.key },
                            contentType = { _, _ -> "folder_item" }
                        ) { _, folder ->
                                    FolderItemRow(
                                        folder = folder,
                                        isSelected = folder.key in selectedFolderKeys,
                                onClick = { if (selectionMode) toggleFolderSelection(folder.key) else libraryViewModel.selectFolder(folder.key) },
                                onLongClick = { toggleFolderSelection(folder.key) }
                            )
                        }
                    }
                }
            } else if (navMode == LibraryNavMode.TREE_FOLDERS) {
                // REAL NESTED FOLDER TREE - browse actual on-disk subfolders,
                // descending into them, instead of a flat "Recent" list.
                val node = currentTreeNode
                if (node == null || (node.childFolders.isEmpty() && node.directVideos.isEmpty())) {
                    EmptyState(onBrowse = { filePickerLauncher.launch(arrayOf("video/*")) }, onRefresh = { libraryViewModel.refreshVideos() })
                } else {
                    LazyColumn(
                        state = treeListState,
                        contentPadding = PaddingValues(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize().then(pinchGridModifier)
                    ) {
                        item(key = "library_controls") { libraryControls() }
                        if (showContinueWatching) {
                            item {
                                ContinueWatchingStrip(
                                    items = continueWatchingVideos,
                                    onVideoSelected = { video ->
                                        onPlaybackQueueSelected(continueWatchingVideos.map { it.video })
                                        onOpenVideo(video)
                                    },
                                    onRemove = { libraryViewModel.removeFromContinueWatching(it) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (node.childFolders.isNotEmpty()) {
                            if (viewMode == LibraryViewMode.GRADLE_GRID) {
                                val columns = folderColumns
                                val rows = node.childFolders.chunked(columns)
                                items(rows, key = { row -> row.first().dirPath }) { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        row.forEach { child ->
                                            Box(modifier = Modifier.weight(1f)) {
                                                FolderGridCard(
                                                    name = child.name,
                                                    videoCount = child.totalVideoCount,
                                                    hasNewVideo = child.hasNewVideo,
                                                    isSelected = "path:${child.dirPath}" in selectedFolderKeys,
                                                    onClick = { if (selectionMode) toggleFolderSelection("path:${child.dirPath}") else libraryViewModel.navigateTreeInto(child.dirPath) },
                                                    onLongClick = { toggleFolderSelection("path:${child.dirPath}") }
                                                )
                                            }
                                        }
                                        repeat(columns - row.size) {
                                            Box(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            } else {
                                items(node.childFolders, key = { it.dirPath }) { child ->
                                    FolderItemRow(
                                        folder = com.example.viewmodel.VideoFolder(
                                            name = child.name,
                                            videoCount = child.totalVideoCount,
                                            sampleVideo = null,
                                            hasNewVideo = child.hasNewVideo
                                        ),
                                        isSelected = "path:${child.dirPath}" in selectedFolderKeys,
                                        onClick = { if (selectionMode) toggleFolderSelection("path:${child.dirPath}") else libraryViewModel.navigateTreeInto(child.dirPath) },
                                        onLongClick = { toggleFolderSelection("path:${child.dirPath}") }
                                    )
                                }
                            }
                        }

                        if (node.directVideos.isNotEmpty()) {
                            items(node.directVideos, key = { videoKey(it) }, contentType = { "video" }) { video ->
                                val record = historyMap[video.uri.toString()]
                                val progressFraction = if (record != null && record.durationMs > 0) {
                                    (record.lastPositionMs.toFloat() / record.durationMs.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                VideoItemCard(
                                    video = video.copy(isFavorite = record?.isFavorite ?: false),
                                    progressFraction = progressFraction,
                                    isSelected = isTicked(video),
                                    onClick = { if (selectionMode) toggleVideoSelection(video) else onVideoSelected(video) },
                                    onLongClick = { toggleVideoSelection(video) },
                                    onFavoriteToggle = { isFav ->
                                        libraryViewModel.toggleFavorite(video, isFav)
                                    },
                                    onPlayInBackground = { onAudioSelected(video) },
                                    onPlayFromStart = { onPlayFromStart(video) },
                                    onShowDetails = { inspectVideo = video }
                                )
                            }
                        }
                    }
                }
            } else if (filteredVideos.isEmpty()) {
                EmptyState(onBrowse = { filePickerLauncher.launch(arrayOf("video/*")) }, onRefresh = { libraryViewModel.refreshVideos() })
            } else {
                // Unified media items (List or Grid). Continue Watching is kept
                // above both layouts so it never disappears when switching modes.
                if (viewMode == LibraryViewMode.GRADLE_GRID) {
                    LazyVerticalGrid(
                        columns = com.example.ui.components.PictureGridCells(gridMinSize.dp),
                        state = videoGridState,
                        contentPadding = PaddingValues(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize().then(pinchGridModifier)
                    ) {
                        item(key = "library_controls", span = { GridItemSpan(maxLineSpan) }) { libraryControls() }
                        if (showContinueWatching) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                ContinueWatchingStrip(
                                    items = continueWatchingVideos,
                                    onVideoSelected = { video ->
                                        onPlaybackQueueSelected(continueWatchingVideos.map { it.video })
                                        onOpenVideo(video)
                                    },
                                    onRemove = { libraryViewModel.removeFromContinueWatching(it) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                        itemsIndexed(
                            items = orderedFilteredVideos,
                            key = { _, video -> videoKey(video) },
                            contentType = { _, _ -> "video_grid_item" }
                        ) { _, video ->
                            ReorderableItem(reorderableVideoGridState, key = videoKey(video)) { isDragging ->
                                val record = historyMap[video.uri.toString()]
                                val progressFraction = if (record != null && record.durationMs > 0) {
                                    (record.lastPositionMs.toFloat() / record.durationMs.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                VideoGridCard(
                                    video = video.copy(isFavorite = record?.isFavorite ?: false),
                                    progressFraction = progressFraction,
                                    isSelected = isTicked(video),
                                    onClick = { if (selectionMode) toggleVideoSelection(video) else onVideoSelected(video) },
                                    onLongClick = { toggleVideoSelection(video) },
                                    onFavoriteToggle = { isFav -> libraryViewModel.toggleFavorite(video, isFav) },
                                    onPlayInBackground = { onAudioSelected(video) },
                                    onPlayFromStart = { onPlayFromStart(video) },
                                    onShowDetails = { inspectVideo = video },
                                    onRename = {
                                        renameTarget = video
                                        renameText = video.title.substringBeforeLast('.', video.title)
                                    },
                                    onDelete = {
                                        exitVideoSelectionMode()
                                        pendingDeleteVideos = listOf(video)
                                    },
                                    onMoveToPrivate = {
                                        exitVideoSelectionMode()
                                        pendingPrivateVideo = video
                                    },
                                    onConvertToMp3 = {
                                        exitVideoSelectionMode()
                                        // MP3 converter is a Premium feature; test builds unlock it.
                                        if (com.example.billing.PremiumStore.premiumExtrasUnlocked()) pendingMp3Video = video
                                        else showPremiumPlans = true
                                    },
                                    reorderHandle = if (selectionMode) null else (@Composable {
                                        com.example.ui.components.GridDragHandle(
                                            "Hold to reorder video", with(this) { Modifier.longPressDraggableHandle() })
                                    }),
                                    modifier = with(this) {
                                        Modifier
                                            .graphicsLayer {
                                                scaleX = if (isDragging) 1.03f else 1f
                                                scaleY = if (isDragging) 1.03f else 1f
                                            }
                                    }
                                )
                            }
                        }
                    }
                } else {
                                            // Video rows

                    LazyColumn(
                        state = videoListState,
                        contentPadding = PaddingValues(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        item(key = "library_controls") { libraryControls() }
                        if (showContinueWatching) {
                            item {
                                ContinueWatchingStrip(
                                    items = continueWatchingVideos,
                                    onVideoSelected = { video ->
                                        onPlaybackQueueSelected(continueWatchingVideos.map { it.video })
                                        onOpenVideo(video)
                                    },
                                    onRemove = { libraryViewModel.removeFromContinueWatching(it) },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                            }
                        }
                        // Video item rows
                        itemsIndexed(
                            items = orderedFilteredVideos,
                            key = { _, video -> videoKey(video) },
                            contentType = { _, _ -> "video_item" }
                        ) { _, video ->
                            ReorderableItem(reorderableVideoListState, key = videoKey(video)) { isDragging ->
                                val record = historyMap[video.uri.toString()]
                                val progressFraction = if (record != null && record.durationMs > 0) {
                                    (record.lastPositionMs.toFloat() / record.durationMs.toFloat()).coerceIn(0f, 1f)
                                } else 0f
                                VideoItemCard(
                                    video = video.copy(isFavorite = record?.isFavorite ?: false),
                                    progressFraction = progressFraction,
                                    isSelected = isTicked(video),
                                    onClick = { if (selectionMode) toggleVideoSelection(video) else onVideoSelected(video) },
                                    onLongClick = { toggleVideoSelection(video) },
                                    onFavoriteToggle = { isFav -> libraryViewModel.toggleFavorite(video, isFav) },
                                    onPlayInBackground = { onAudioSelected(video) },
                                    onPlayFromStart = { onPlayFromStart(video) },
                                    onShowDetails = { inspectVideo = video },
                                    onRename = {
                                        renameTarget = video
                                        renameText = video.title.substringBeforeLast('.', video.title)
                                    },
                                    onDelete = {
                                        exitVideoSelectionMode()
                                        pendingDeleteVideos = listOf(video)
                                    },
                                    onMoveToPrivate = {
                                        exitVideoSelectionMode()
                                        pendingPrivateVideo = video
                                    },
                                    onConvertToMp3 = {
                                        exitVideoSelectionMode()
                                        // MP3 converter is a Premium feature; test builds unlock it.
                                        if (com.example.billing.PremiumStore.premiumExtrasUnlocked()) pendingMp3Video = video
                                        else showPremiumPlans = true
                                    },
                                    reorderHandle = {
                                        Icon(
                                            Icons.Default.DragHandle,
                                            contentDescription = "Hold to reorder video",
                                            tint = palette.textSecondary,
                                            modifier = with(this) {
                                                Modifier.size(32.dp).then(
                                                    if (!selectionMode) Modifier.longPressDraggableHandle() else Modifier
                                                )
                                            },
                                        )
                                    },
                                    modifier = with(this) {
                                        Modifier
                                            .graphicsLayer {
                                                scaleX = if (isDragging) 1.03f else 1f
                                                scaleY = if (isDragging) 1.03f else 1f
                                            }
                                    }
                                )
                            }
                        }
                    }
                }
            }
            }
            }
            if (selectionMode && ((selectedFolder != null && !folderPanes) || treeCurrentPath != null)) {
                Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().background(palette.surface)) {
                    videoSelectionActions()
                }
            }
            }
        }
    }

    if (isActive) {
    // Video Technical Telemetry Inspector Dialog
    inspectVideo?.let { video ->
        VideoInfoDialog(
            video = video,
            telemetry = com.example.player.DecoderTelemetry(
                codecName = video.codec,
                resolution = video.resolutionString,
                fps = if (video.frameRate > 0) video.frameRate else 60.0f,
                bitrateMbps = if (video.bitrate > 0) video.bitrate / 1_000_000f else 65.0f,
                colorSpace = if (video.isHdr) "BT.2020 / HDR10" else "Rec.709",
                audioFormat = "DTS-HD MA / TrueHD (${video.audioChannels} Ch)"
            ),
            onDismiss = { inspectVideo = null }
        )
    }

    renameTarget?.let { video ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename video") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("File name") },
                    supportingText = { Text("The original .${video.title.substringAfterLast('.', "video")} extension is kept") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    libraryViewModel.renameVideo(video, renameText)
                    renameTarget = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }

    if (showSelectionProperties) {
        val totalBytes = selectedVideos.sumOf { it.sizeBytes }
        AlertDialog(
            onDismissRequest = { showSelectionProperties = false },
            title = { Text("Video properties") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${selectedVideos.size} video${if (selectedVideos.size == 1) "" else "s"}")
                    Text("Total size: ${formatVideoBytes(totalBytes)}")
                    Text(selectedVideos.joinToString("\n") { it.title }.take(1200), maxLines = 12, overflow = TextOverflow.Ellipsis)
                }
            },
            confirmButton = { TextButton(onClick = { showSelectionProperties = false }) { Text("Close") } }
        )
    }

    pendingMp3Video?.let { video ->
        com.example.ui.components.Mp3ConvertConfirmDialog(
            title = video.title,
            onConfirm = {
                pendingMp3Video = null
                com.example.audio.Mp3Converter.start(context, video.uri, video.title)
            },
            onDismiss = { pendingMp3Video = null },
        )
    }
    com.example.ui.components.Mp3ConvertStatusDialog()
    if (showPremiumPlans) PremiumPlansScreen(onDismiss = { showPremiumPlans = false })

    pendingPrivateVideo?.let { videoToHide ->
        val canUsePrivate = com.example.billing.PremiumStore.privateFolderUnlocked()
        AlertDialog(
            onDismissRequest = { pendingPrivateVideo = null },
            title = { Text(if (canUsePrivate) "Move to private folder?" else "Private folder is Premium") },
            text = {
                Text(
                    if (canUsePrivate) "${videoToHide.title} will leave your video list and gallery. Android may ask you to allow this. Open it from Settings, Privacy & security, with your PIN or fingerprint."
                    else "The private folder is part of HiOne Premium. It hides videos behind your PIN or fingerprint."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (canUsePrivate) {
                        android.widget.Toast.makeText(context, "Moving to your private folder…", android.widget.Toast.LENGTH_SHORT).show()
                        com.example.privatevault.PrivateVault.add(context, listOf(videoToHide)) { moved ->
                            // Give Android's media list a moment to drop the old file first.
                            if (moved > 0) android.os.Handler(android.os.Looper.getMainLooper())
                                .postDelayed({ libraryViewModel.refreshVideos(silent = true) }, 1500L)
                        }
                    } else {
                        com.example.billing.PremiumStore.showPremium()
                    }
                    pendingPrivateVideo = null
                }) { Text(if (canUsePrivate) "Move" else "See Premium") }
            },
            dismissButton = { TextButton(onClick = { pendingPrivateVideo = null }) { Text(if (canUsePrivate) "Cancel" else "Not now") } }
        )
    }

    pendingDeleteVideos?.let { videosToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteVideos = null },
            title = { Text("Delete permanently?") },
            text = {
                Text(
                    if (videosToDelete.size == 1) "${videosToDelete.first().title} will be deleted from your phone. This can't be undone."
                    else "${videosToDelete.size} videos will be deleted from your phone. This can't be undone. Folders and other files remain."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteVideos(videosToDelete)
                    exitVideoSelectionMode()
                    pendingDeleteVideos = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteVideos = null }) { Text("Cancel") } }
        )
    }
}
}
