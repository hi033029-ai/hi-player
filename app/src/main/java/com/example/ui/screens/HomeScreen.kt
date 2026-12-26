package com.example.ui.screens

import com.example.ui.theme.hiContainerBorder

import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.AppThemeMode
import com.example.filemanager.StoragePermission
import com.example.model.VideoItem
import com.example.ui.components.FolderItemRow
import com.example.ui.components.FolderGridCard
import com.example.ui.components.HorizontalThemeSelector
import com.example.ui.components.VideoGridCard
import com.example.ui.components.VideoInfoDialog
import com.example.ui.components.VideoItemCard
import com.example.ui.components.VideoThumbnail
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.LocalHiUiMetrics
import com.example.ui.components.HiPlayerHeader
import com.example.viewmodel.LibraryNavMode
import com.example.viewmodel.LibraryViewMode
import com.example.viewmodel.LibraryViewModel
import com.example.viewmodel.VideoSortOption
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlinx.coroutines.flow.drop

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    libraryViewModel: LibraryViewModel,
    onVideoSelected: (VideoItem) -> Unit,
    onPlayFromStart: (VideoItem) -> Unit,
    onOpenSettings: () -> Unit,
    onDeleteVideos: (Collection<VideoItem>) -> Unit = {},
    modifier: Modifier = Modifier,
    includeHeader: Boolean = true,
    onSearchRequested: (() -> Unit)? = null,
    onPlaybackQueueSelected: (List<VideoItem>) -> Unit = {},
    onPlayAsAudio: (VideoItem) -> Unit = {},
    /** On a phone held sideways: the app's title and, when asked for, its buttons, in one row with the given controls. */
    titleBar: @Composable (showButtons: Boolean, controls: @Composable () -> Unit) -> Unit = { _, controls -> controls() },
) {
    val activeMode by libraryViewModel.navMode.collectAsStateWithLifecycle()
    val selectedFolder by libraryViewModel.selectedFolder.collectAsStateWithLifecycle()
    val treePath by libraryViewModel.treeCurrentPath.collectAsStateWithLifecycle()
    // Sideways, the folders stay in view beside the open one, and so does the search box.
    val sideways = com.example.ui.components.isSidewaysPhone()
    val insideFolder = treePath != null || (selectedFolder != null && !sideways)
    val modes = LibraryNavMode.videoTabs
    val pager = androidx.compose.foundation.pager.rememberPagerState(
        initialPage = modes.indexOf(activeMode).coerceAtLeast(0), pageCount = { modes.size })
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // Sideways there are no tabs, only the folders. Upright, the tab that was open comes back.
    var uprightTab by rememberSaveable { mutableStateOf(-1) }
    LaunchedEffect(sideways) {
        if (sideways) {
            if (uprightTab < 0) uprightTab = pager.currentPage
            pager.scrollToPage(modes.indexOf(LibraryNavMode.FOLDERS))
        } else if (uprightTab >= 0) {
            // A folder opened in the meantime is what is being looked at, so it stays open.
            if (libraryViewModel.selectedFolder.value == null) pager.scrollToPage(uprightTab)
            uprightTab = -1
        }
    }
    var selectionActive by remember { mutableStateOf(false) }
    // Warm the lightweight filtered snapshots, not players/WebViews/storage scans.
    remember(libraryViewModel) { modes.forEach { libraryViewModel.videosForMode(it) }; true }
    LaunchedEffect(pager.settledPage) {
        val mode = modes[pager.settledPage]
        if (libraryViewModel.navMode.value != mode) libraryViewModel.setNavMode(mode)
    }
    val availableVideos by libraryViewModel.allVideos.collectAsStateWithLifecycle()
    val availableFolders by libraryViewModel.folders.collectAsStateWithLifecycle()
    val searchQuery by libraryViewModel.searchQuery.collectAsStateWithLifecycle()
    val viewMode by libraryViewModel.viewMode.collectAsStateWithLifecycle()
    val scanStatus by libraryViewModel.scanStatus.collectAsStateWithLifecycle()
    val mediaAccess = com.example.ui.components.rememberLibraryMediaAccess(audio = false) { libraryViewModel.refreshVideos() }
    // Shared with MusicScreen: the swipe guide is shown once for the whole library.
    val swipeTip = com.example.ui.components.rememberFirstUseTip("library_swipe_tabs_v2")
    LaunchedEffect(pager) {
        // Swiping (or tapping a tab) shows the person has the idea; end the guide.
        snapshotFlow { pager.settledPage }.drop(1).collect { if (swipeTip.visible) swipeTip.dismiss() }
    }
    val canShow = mediaAccess.granted && !(mediaAccess.limited && scanStatus == com.example.ui.components.LibraryScanStatus.SCANNING)
    val visibleVideos = if (canShow) availableVideos else emptyList()
    val visibleFolders = if (canShow) availableFolders else emptyList()
    val favoriteCount = remember(visibleVideos) { visibleVideos.count { it.isFavorite } }
    var selectionToolbar by remember { mutableStateOf<VideoSelectionToolbarState?>(null) }
    val searchOpen = rememberSaveable { mutableStateOf(false) }
    // Opening a folder or ticking videos ends the typing.
    LaunchedEffect(selectedFolder, selectionToolbar != null) {
        if (selectedFolder != null || selectionToolbar != null) searchOpen.value = false
    }
    val controls: @Composable () -> Unit = {
        if (!insideFolder) {
            val activeSelection = selectionToolbar
            if (activeSelection != null) {
                Box(Modifier.fillMaxWidth().then(if (sideways) Modifier else Modifier.background(LocalHiPalette.current.surface))) {
                    VideoSelectionToolbar(activeSelection)
                }
            } else {
                VideoLibraryHeaderControls(
                    modes = modes, selected = modes[pager.currentPage], folderCount = visibleFolders.size,
                    videoCount = visibleVideos.size,
                    favoriteCount = favoriteCount, query = searchQuery,
                    onQueryChange = { if (!selectionActive) {
                        // A search looks through every folder.
                        if (it.isNotBlank()) libraryViewModel.selectFolder(null)
                        libraryViewModel.setSearchQuery(it)
                    } }, viewMode = viewMode,
                    onToggleView = { if (!selectionActive) libraryViewModel.toggleViewMode() },
                    onSort = { if (!selectionActive) libraryViewModel.setSortOption(it) },
                    onSelect = { mode -> if (!selectionActive) { libraryViewModel.selectFolder(null); scope.launch {
                        pager.animateScrollToPage(modes.indexOf(mode).coerceAtLeast(0),
                            animationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                    } } },
                    searchOpen = searchOpen, sideways = sideways,
                )
            }
        }
    }
    Column(modifier = modifier.fillMaxSize()) {
    // The search box takes the room of the title bar's buttons while it is being typed in.
    if (sideways) titleBar(selectionToolbar == null && !searchOpen.value, controls) else controls()
    Box(Modifier.weight(1f).fillMaxWidth()) {
        androidx.compose.foundation.pager.HorizontalPager(
            state = pager,
            key = { modes[it].name },
            beyondViewportPageCount = 2,
            flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(pager,
                snapAnimationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)),
            userScrollEnabled = !selectionActive && !insideFolder && !sideways,
            modifier = Modifier.fillMaxSize().testTag("video_library_pager"),
        ) { page ->
            VideoLibraryPage(
                libraryViewModel, onVideoSelected, onPlayFromStart, onOpenSettings,
                onDeleteVideos, Modifier.fillMaxSize(), includeHeader, onSearchRequested,
                pageMode = modes[page], isActive = pager.settledPage == page, mediaAccess = mediaAccess,
                onSelectionChanged = { if (pager.settledPage == page) selectionActive = it },
                onSelectionToolbarChanged = { if (pager.settledPage == page) selectionToolbar = it },
                onPlaybackQueueSelected = onPlaybackQueueSelected,
                onPlayAsAudio = onPlayAsAudio,
            )
        }
        // First use: a hand shows that swiping moves between Folders, Videos and Favorites.
        if (mediaAccess.granted && !insideFolder && !selectionActive && !sideways) {
            com.example.ui.components.LibrarySwipeCoach(swipeTip,
                "Swipe left or right to move between Folders, Videos and Favorites")
        }
    }
    }
}
