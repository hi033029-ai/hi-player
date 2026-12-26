package com.example.ui.screens

import com.example.ui.components.AudioLyricsPanel
import com.example.ui.components.GridCardText
import com.example.ui.components.GridDragHandle
import com.example.ui.components.GridPictureLabel
import com.example.ui.theme.hiContainerBorder

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Subtitles
import com.example.ui.components.WavyAudioWaveform
import com.example.ui.components.NeonSeekBar
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.LinearProgressIndicator
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import com.example.ui.theme.AppDropdownMenu as DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.model.AudioItem
import com.example.model.VideoItem
import com.example.ui.components.AudioTrackThumbnail
import com.example.ui.components.reorderableDrag
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.HiCardShape
import com.example.ui.theme.HiThumbnailShape
import com.example.viewmodel.LibraryViewModel
import com.example.viewmodel.MusicViewModel
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MusicScreen(
    musicViewModel: MusicViewModel,
    onPlayVideo: (android.net.Uri) -> Unit = {},
    modifier: Modifier = Modifier,
    includeHeader: Boolean = true,
    onSearchRequested: (() -> Unit)? = null,
    libraryViewModel: LibraryViewModel? = null,
    onDeleteAudio: (AudioItem) -> Unit = {},
    onDeleteAudioBatch: (Collection<AudioItem>) -> Unit = {},
    /** On a phone held sideways: the app's title and, when asked for, its buttons, in one row with the given controls. */
    titleBar: @Composable (showButtons: Boolean, controls: @Composable () -> Unit) -> Unit = { _, controls -> controls() },
) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    val availableAudio by musicViewModel.audioList.collectAsStateWithLifecycle()
    val scanStatus by musicViewModel.scanStatus.collectAsStateWithLifecycle()
    val showScanFeedback by musicViewModel.showScanFeedback.collectAsStateWithLifecycle()
    val mediaAccess = com.example.ui.components.rememberLibraryMediaAccess(audio = true) { musicViewModel.loadAudioTracks(showFeedback = true) }
    val audioList = if (mediaAccess.granted) availableAudio else emptyList()
    // One guide for the whole library (shared with Videos), not a new guide for every tab.
    val swipeTip = com.example.ui.components.rememberFirstUseTip("library_swipe_tabs_v2")
    val currentTrack by musicViewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by musicViewModel.isPlaying.collectAsStateWithLifecycle()
    val searchQuery by musicViewModel.searchQuery.collectAsStateWithLifecycle()
    val continueWatchingVideos by (libraryViewModel?.continueWatchingVideos
        ?: flowOf(emptyList<LibraryViewModel.ContinueWatchingItem>()))
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val equalizerState by musicViewModel.equalizerState.collectAsStateWithLifecycle()
    val expandedPlayer by musicViewModel.isFullScreenPlayerOpen.collectAsStateWithLifecycle()
    val lyricsEnabled by musicViewModel.lyricsEnabled.collectAsStateWithLifecycle()

    var showEqDialog by remember { mutableStateOf(false) }
    var showPremiumPlans by remember { mutableStateOf(false) }
    val toggleLyrics: () -> Unit = {
        val enabled = !lyricsEnabled
        musicViewModel.setLyricsEnabled(enabled)
    }
    val modes = remember { listOf("All Music", "Folders", "Playlists", "Albums", "Artists") }
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { modes.size })
    LaunchedEffect(pager) {
        // Swiping (or tapping a tab) shows the person has the idea; end the guide.
        androidx.compose.runtime.snapshotFlow { pager.settledPage }.collectIndexed { index, _ ->
            if (index > 0 && swipeTip.visible) swipeTip.dismiss()
        }
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val libraryMode = modes[pager.settledPage]
    var pendingDeleteTrack by remember { mutableStateOf<AudioItem?>(null) }
    var pendingDeleteTracks by remember { mutableStateOf<List<AudioItem>?>(null) }
    var pendingPrivateTracks by remember { mutableStateOf<List<AudioItem>?>(null) }
    var selectedAudioKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var audioSelectionMode by remember { mutableStateOf(false) }
    var selectionCandidates by remember { mutableStateOf<List<AudioItem>>(emptyList()) }
    var showAudioProperties by remember { mutableStateOf(false) }
    val selectedAudio = remember(selectedAudioKeys, audioList) {
        audioList.filter { audioLibraryKey(it) in selectedAudioKeys }
    }
    fun toggleAudioSelection(track: AudioItem) {
        val key = audioLibraryKey(track)
        selectedAudioKeys = if (key in selectedAudioKeys) selectedAudioKeys - key else selectedAudioKeys + key
        audioSelectionMode = true
    }
    fun exitAudioSelection() { selectedAudioKeys = emptySet(); audioSelectionMode = false }
    fun toggleAudioFolder(tracks: List<AudioItem>) {
        val keys = tracks.map(::audioLibraryKey).toSet()
        selectedAudioKeys = if (keys.all { it in selectedAudioKeys }) selectedAudioKeys - keys else selectedAudioKeys + keys
        audioSelectionMode = true
    }
    val musicPreferences = remember {
        context.getSharedPreferences("music_preferences", android.content.Context.MODE_PRIVATE)
    }
    var compactAudioView by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(musicPreferences.getBoolean("horizontal_view", false))
    }
    var audioGridMinSize by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(musicPreferences.getInt("grid_min_size_dp", 160).coerceIn(120, 240))
    }
    var audioSort by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(musicPreferences.getString("audio_sort", "Name")
            ?.takeIf { it in listOf("Custom", "Name", "Artist", "Duration", "Newest") } ?: "Name")
    }
    fun setAudioSort(value: String) {
        audioSort = value
        musicPreferences.edit().putString("audio_sort", value).apply()
    }
    val reorderThresholdPx = with(LocalDensity.current) { 96.dp.toPx() }

    val audioGridTransformState = rememberTransformableState { zoomChange, _, _ ->
        if (compactAudioView && zoomChange.isFinite() && kotlin.math.abs(zoomChange - 1f) > 0.005f) {
            val next = (audioGridMinSize / zoomChange).roundToInt().coerceIn(120, 240)
            audioGridMinSize = next
            musicPreferences.edit().putInt("grid_min_size_dp", next).apply()
        }
    }
    val audioGridGestureModifier = Modifier.transformable(
        state = audioGridTransformState,
        canPan = { false },
        enabled = compactAudioView
    )

    val playCounts by musicViewModel.playCounts.collectAsStateWithLifecycle()
    val presentations by androidx.compose.runtime.produceState<Map<String, AudioLibraryPresentation>>(
        emptyMap(), audioList, searchQuery, audioSort, playCounts,
    ) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            modes.associateWith { mode ->
                buildAudioLibraryPresentation(audioList, searchQuery, audioSort, mode, null, playCounts)
            }
        }
    }

    val sideways = com.example.ui.components.isSidewaysPhone()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(com.example.ui.theme.hiScreenContainerColor())
    ) {
        val audioToolbar: @Composable () -> Unit = {
            MusicLibraryToolbar(
                selected = libraryMode,
                onCategory = { category -> scope.launch { pager.animateScrollToPage(modes.indexOf(category),
                    animationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)) } },
                grid = compactAudioView,
                onGridChange = {
                    compactAudioView = it
                    musicPreferences.edit().putBoolean("horizontal_view", it).apply()
                },
                sort = audioSort,
                onSort = { setAudioSort(it) },
                drawsBar = !sideways,
            )

        }

        if (currentTrack == null || !expandedPlayer) {
        // Keep the toolbar outside the list so it remains available when a
        // library mode has no matching tracks (for example an empty playlist).
        val controls: @Composable () -> Unit = { if (audioSelectionMode) {
            com.example.ui.components.InlineSelectionToolbar(
                count = selectedAudio.size, height = 48.dp,
                onClose = { exitAudioSelection() },
                onSelectAll = { selectedAudioKeys = selectedAudioKeys + selectionCandidates.map(::audioLibraryKey) },
                onClear = { selectedAudioKeys = emptySet() },
                onProperties = { showAudioProperties = true },
                onDelete = { pendingDeleteTracks = selectedAudio },
                onMoveToPrivate = { pendingPrivateTracks = selectedAudio },
            )
        } else audioToolbar() }
        if (sideways) titleBar(!audioSelectionMode, controls) else controls()
        if (mediaAccess.granted) {
                com.example.ui.components.LibraryAccessExplanation(audio = true)
            // Background refreshes must not add a banner above the current library.
        }

        // Track List
        Box(Modifier.weight(1f).fillMaxWidth()) {
            androidx.compose.foundation.pager.HorizontalPager(
                state = pager, key = { modes[it] }, beyondViewportPageCount = 2,
                flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(pager,
                    snapAnimationSpec = androidx.compose.animation.core.tween(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)),
                userScrollEnabled = pendingDeleteTrack == null && pendingDeleteTracks == null && !audioSelectionMode,
                modifier = Modifier.fillMaxSize().testTag("music_library_pager"),
            ) { page ->
                val pageMode = modes[page]
                var selectedCollection by androidx.compose.runtime.saveable.rememberSaveable(pageMode) {
                    mutableStateOf<String?>(null)
                }
                val basePresentation = presentations[pageMode]
                // On a phone held sideways the folders, albums or artists stand beside the songs of the open one,
                // which is the first until another is chosen.
                val besideSongs = basePresentation?.groups?.takeIf { sideways && it.isNotEmpty() }
                val firstBeside = besideSongs?.keys?.first()
                androidx.activity.compose.BackHandler(enabled = pager.settledPage == page &&
                    selectedCollection != null && selectedCollection != firstBeside) {
                    selectedCollection = null
                }
                // Root snapshots already contain sorted group members; opening a
                // collection is a map lookup, not another scan/filter/loading pass.
                val collection = selectedCollection ?: firstBeside
                val presentation = if (collection == null) basePresentation else
                    basePresentation?.let { AudioLibraryPresentation(
                        tracks = it.groups[collection].orEmpty(), groups = emptyMap()) }
                val trackListState = androidx.compose.foundation.lazy.rememberLazyListState()
                val trackGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
                val collectionGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
                val collectionListState = androidx.compose.foundation.lazy.rememberLazyListState()
                val filteredList = presentation?.tracks.orEmpty()
                val groupedAudio = presentation?.groups.orEmpty()
                LaunchedEffect(besideSongs, collection) {
                    // Its last song was deleted or moved, so the open one is gone from the list.
                    if (besideSongs != null && collection != null && collection !in besideSongs) selectedCollection = null
                }
                val isCollectionTicked: (List<AudioItem>) -> Boolean = { tracks -> audioSelectionMode && pageMode == "Folders" &&
                    tracks.isNotEmpty() && tracks.all { audioLibraryKey(it) in selectedAudioKeys } }
                val playbackQueue = if (groupedAudio.isNotEmpty()) groupedAudio.values.flatten() else filteredList
                androidx.compose.runtime.SideEffect { if (pager.settledPage == page) selectionCandidates = playbackQueue }
                Column(Modifier.fillMaxSize()) {
                if (selectedCollection != null && besideSongs == null) {
                    TextButton(onClick = { selectedCollection = null }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("All ${pageMode.lowercase()}", color = palette.textPrimary)
                    }
                }
                com.example.ui.components.FolderPanes(
                    rows = besideSongs?.let { musicPaneRows(it, pageMode, audioSelectionMode, isCollectionTicked) },
                    // While folders are being ticked, only the ticked ones stand out.
                    openKey = collection.takeIf { !audioSelectionMode },
                    onOpen = { name ->
                        if (audioSelectionMode) {
                            if (pageMode == "Folders") besideSongs?.get(name)?.let { toggleAudioFolder(it) }
                        } else {
                            if (name != collection) {
                                // Another one is read from its first song.
                                trackListState.requestScrollToItem(0)
                                trackGridState.requestScrollToItem(0)
                            }
                            selectedCollection = name
                        }
                    },
                    onLongPress = if (pageMode == "Folders") ({ name -> besideSongs?.get(name)?.let { toggleAudioFolder(it) } }) else null,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                if (!mediaAccess.granted) {
                    com.example.ui.components.LibraryPermissionPanel(audio = true, onOpenSettings = mediaAccess.openSettings, error = mediaAccess.error)
                } else if (showScanFeedback && scanStatus == com.example.ui.components.LibraryScanStatus.SCANNING && audioList.isEmpty()) {
                    com.example.ui.components.LibraryScanFeedback(scanStatus, 0, audio = true, centered = true)
                } else if (presentation == null) {
                    com.example.ui.components.ContentSkeleton(label = "Preparing music…",
                        layout = com.example.ui.components.SkeletonLayout.MEDIA_LIST)
                } else if (filteredList.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = palette.textTertiary.copy(alpha = 0.4f),
                                modifier = Modifier.size(64.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = when (pageMode) {
                                    "Playlists" -> "No playlist tracks yet"
                                    "Folders" -> "No folder tracks found"
                                    "Albums" -> "No album tracks found"
                                    "Artists" -> "No artist tracks found"
                                    else -> "No audio tracks found"
                                },
                                color = palette.textSecondary,
                                fontSize = 14.sp
                            )
                            androidx.compose.material3.TextButton(onClick = {
                                musicViewModel.setSearchQuery("")
                                scope.launch { pager.animateScrollToPage(0) }
                                selectedCollection = null
                                musicViewModel.loadAudioTracks(showFeedback = true)
                            }) { Text(if (audioList.isEmpty()) "Scan music" else "Show all music") }
                        }
                    }
                } else if (groupedAudio.isNotEmpty() && selectedCollection == null && besideSongs == null) {
                    // Artists, albums, and folders are collections, not simply a
                    // flat track list sorted by one field. Open a collection to
                    // show only the tracks that belong to it.
                    MusicCollections(
                        groups = groupedAudio,
                        mode = pageMode,
                        grid = compactAudioView,
                        gridMinSize = audioGridMinSize,
                        gridState = collectionGridState,
                        listState = collectionListState,
                        isSelected = isCollectionTicked,
                        onClick = { name, tracks -> if (audioSelectionMode && pageMode == "Folders") toggleAudioFolder(tracks) else if (!audioSelectionMode) selectedCollection = name },
                        onLongClick = if (pageMode == "Folders") ({ tracks -> toggleAudioFolder(tracks) }) else null,
                    )
                } else {
                    if (compactAudioView) {
                        LazyVerticalGrid(
                            columns = com.example.ui.components.PictureGridCells(audioGridMinSize.dp),
                            state = trackGridState,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize().then(audioGridGestureModifier)
                        ) {
                            if (groupedAudio.isNotEmpty()) {
                                groupedAudio.forEach { (groupName, tracks) ->
                                    item(key = "audio_grid_group_$groupName", span = { GridItemSpan(maxLineSpan) }) {
                                        Text(
                                            text = groupName,
                                            color = palette.primary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                                        )
                                    }
                                    gridItems(tracks, key = { track -> "audio_grid_${groupName}_${audioLibraryKey(track)}" }, contentType = { "audio_track" }) { track ->
                                        val isSelected = currentTrack?.uri == track.uri
                                        AudioTrackCard(
                                            track = track,
                                            isSelected = isSelected,
                                            isMultiSelected = audioLibraryKey(track) in selectedAudioKeys,
                                            onLongClick = { toggleAudioSelection(track) },
                                            isPlaying = isSelected && isPlaying,
                                            onDelete = if (audioSelectionMode) null else ({ pendingDeleteTrack = track }),
                                        onClick = { if (audioSelectionMode) toggleAudioSelection(track) else musicViewModel.playTrack(track, tracks) },
                                            inGrid = true,
                                        )
                                    }
                                }
                            } else {
                                gridItemsIndexed(filteredList, key = { _, track -> audioLibraryKey(track) }, contentType = { _, _ -> "audio_track" }) { index, track ->
                                    val isSelected = currentTrack?.uri == track.uri
                                    AudioTrackCard(
                                        track = track,
                                        isSelected = isSelected,
                                            isMultiSelected = audioLibraryKey(track) in selectedAudioKeys,
                                            onLongClick = { toggleAudioSelection(track) },
                                        isPlaying = isSelected && isPlaying,
                                        onDelete = if (audioSelectionMode) null else ({ pendingDeleteTrack = track }),
                                        onClick = { if (audioSelectionMode) toggleAudioSelection(track) else musicViewModel.playTrack(track, playbackQueue) },
                                        inGrid = true,
                                        showReorderHandle = !audioSelectionMode,
                                        reorderModifier = Modifier.reorderableDrag(
                                                itemIndex = index,
                                                itemCount = filteredList.size,
                                                thresholdPx = reorderThresholdPx,
                                                onMove = { from, to ->
                                                    setAudioSort("Custom")
                                                    musicViewModel.moveTrackInDisplayOrder(
                                                        filteredList[from].path.ifBlank { filteredList[from].uri.toString() },
                                                        filteredList[to].path.ifBlank { filteredList[to].uri.toString() }
                                                    )
                                                }
                                            )
                                    )
                                }
                            }
                        }
                    } else if (groupedAudio.isNotEmpty()) {
                        LazyColumn(
                            state = trackListState,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            groupedAudio.forEach { (groupName, tracks) ->
                                item(key = "audio_group_$groupName") {
                                    Text(
                                        text = groupName,
                                        color = palette.primary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
                                    )
                                }
                                items(tracks, key = { track -> "audio_${groupName}_${audioLibraryKey(track)}" }, contentType = { "audio_track" }) { track ->
                                    val isSelected = currentTrack?.uri == track.uri
                                    AudioTrackCard(
                                        track = track,
                                        isSelected = isSelected,
                                            isMultiSelected = audioLibraryKey(track) in selectedAudioKeys,
                                            onLongClick = { toggleAudioSelection(track) },
                                        isPlaying = isSelected && isPlaying,
                                        onDelete = if (audioSelectionMode) null else ({ pendingDeleteTrack = track }),
                                        onClick = { if (audioSelectionMode) toggleAudioSelection(track) else musicViewModel.playTrack(track, tracks) }
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = trackListState,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(filteredList, key = { _, track -> audioLibraryKey(track) }, contentType = { _, _ -> "audio_track" }) { index, track ->
                                val isSelected = currentTrack?.uri == track.uri
                                AudioTrackCard(
                                    track = track,
                                    isSelected = isSelected,
                                            isMultiSelected = audioLibraryKey(track) in selectedAudioKeys,
                                            onLongClick = { toggleAudioSelection(track) },
                                    isPlaying = isSelected && isPlaying,
                                    onDelete = if (audioSelectionMode) null else ({ pendingDeleteTrack = track }),
                                    onClick = { if (audioSelectionMode) toggleAudioSelection(track) else musicViewModel.playTrack(track, playbackQueue) },
                                    showReorderHandle = !audioSelectionMode,
                                    reorderModifier = Modifier.reorderableDrag(
                                        itemIndex = index,
                                        itemCount = filteredList.size,
                                        thresholdPx = reorderThresholdPx,
                                        onMove = { from, to ->
                                            setAudioSort("Custom")
                                            musicViewModel.moveTrackInDisplayOrder(
                                                filteredList[from].path.ifBlank { filteredList[from].uri.toString() },
                                                filteredList[to].path.ifBlank { filteredList[to].uri.toString() }
                                            )
                                        }
                                    )
                                )
                            }
                        }
                    }
                }
                }
                }
            }
            // First use: a hand shows that swiping moves between the library tabs.
            if (mediaAccess.granted && !audioSelectionMode) {
                com.example.ui.components.LibrarySwipeCoach(swipeTip,
                    "Swipe left or right to move between Songs, Folders, Playlists, Albums and Artists")
            }
        }

        }
        MusicPlaybackSurface(
            musicViewModel = musicViewModel,
            onOpenEq = {
                // The music equalizer is a Premium feature; test builds unlock it.
                if (com.example.billing.PremiumStore.premiumExtrasUnlocked()) showEqDialog = true else showPremiumPlans = true
            },
            toggleLyrics = toggleLyrics,
        )
    }

    androidx.activity.compose.BackHandler(enabled = audioSelectionMode && pendingDeleteTracks == null && pendingPrivateTracks == null && !showAudioProperties) { exitAudioSelection() }

    if (showAudioProperties) {
        AlertDialog(onDismissRequest = { showAudioProperties = false },
            title = { Text("Audio properties") },
            text = { Text("${selectedAudio.size} track${if (selectedAudio.size == 1) "" else "s"}\n" +
                selectedAudio.joinToString("\n") { it.title }.take(1200), maxLines = 12, overflow = TextOverflow.Ellipsis) },
            confirmButton = { TextButton(onClick = { showAudioProperties = false }) { Text("Close") } })
    }
    pendingPrivateTracks?.let { tracks ->
        val canUsePrivate = com.example.billing.PremiumStore.privateFolderUnlocked()
        val count = "${tracks.size} song${if (tracks.size == 1) "" else "s"}"
        AlertDialog(onDismissRequest = { pendingPrivateTracks = null },
            title = { Text(if (canUsePrivate) "Move $count to private folder?" else "Private folder is Premium") },
            text = { Text(when {
                !canUsePrivate -> "The private folder is part of HiOne Premium. It hides videos and music behind your PIN or fingerprint."
                else -> "They will leave your music list and Android's music apps. Android may ask you to allow this. Open them from Settings, Privacy & security, with your PIN or fingerprint."
            }) },
            confirmButton = { TextButton(onClick = {
                when {
                    !canUsePrivate -> com.example.billing.PremiumStore.showPremium()
                    else -> {
                        if (tracks.any { it.uri == currentTrack?.uri }) musicViewModel.stopTrack()
                        android.widget.Toast.makeText(context, "Moving to your private folder…", android.widget.Toast.LENGTH_SHORT).show()
                        com.example.privatevault.PrivateVault.addAudio(context, tracks) { moved ->
                            // Give Android's media list a moment to drop the old files first.
                            if (moved > 0) android.os.Handler(android.os.Looper.getMainLooper())
                                .postDelayed({ musicViewModel.loadAudioTracks() }, 1500L)
                        }
                        exitAudioSelection()
                    }
                }
                pendingPrivateTracks = null
            }) { Text(if (canUsePrivate) "Move" else "See Premium") } },
            dismissButton = { TextButton(onClick = { pendingPrivateTracks = null }) { Text(if (canUsePrivate) "Cancel" else "Not now") } })
    }
    pendingDeleteTracks?.let { tracks ->
        AlertDialog(onDismissRequest = { pendingDeleteTracks = null },
            title = { Text("Delete permanently?") },
            text = {
                Text(
                    if (tracks.size == 1) "${tracks.first().title} will be deleted from your phone. This can't be undone."
                    else "${tracks.size} audio files will be deleted from your phone. This can't be undone. Folders and other files remain. " +
                        "Folder groups may include locations with the same name."
                )
            },
            confirmButton = { TextButton(onClick = {
                onDeleteAudioBatch(tracks)
                pendingDeleteTracks = null
                exitAudioSelection()
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { pendingDeleteTracks = null }) { Text("Cancel") } })
    }

    pendingDeleteTrack?.let { track ->
        AlertDialog(
            onDismissRequest = { pendingDeleteTrack = null },
            title = { Text("Delete permanently?") },
            text = { Text("${track.title} will be deleted from your phone. This can't be undone.") },
            confirmButton = { TextButton(onClick = {
                onDeleteAudio(track)
                pendingDeleteTrack = null
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { pendingDeleteTrack = null }) { Text("Cancel") } },
        )
    }

    if (showPremiumPlans) PremiumPlansScreen(onDismiss = { showPremiumPlans = false })
    if (showEqDialog) {
        com.example.ui.components.MusicEqualizerDialog(
            state = equalizerState,
            onEnabled = musicViewModel::setEqualizerEnabled,
            onPreset = musicViewModel::setEqualizerPreset,
            onBand = musicViewModel::setEqualizerBand,
            onBass = musicViewModel::setEqualizerBass,
            onSurround = musicViewModel::setEqualizerSurround,
            onReset = musicViewModel::resetEqualizer,
            onDismiss = { showEqDialog = false },
        )
    }

}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AudioTrackCard(
    track: AudioItem,
    isSelected: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onDelete: (() -> Unit)? = null,
    isMultiSelected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    showReorderHandle: Boolean = false,
    reorderModifier: Modifier = Modifier,
    /** Always the picture-on-top card, as tall as every other card in the grid. */
    inGrid: Boolean = false,
) {
    val palette = LocalHiPalette.current
    var menuExpanded by remember(track.id) { mutableStateOf(false) }
    val options: @Composable (Modifier) -> Unit = { buttonModifier ->
        if (onDelete != null && !isMultiSelected) {
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = buttonModifier) {
                    Icon(Icons.Default.MoreVert, "Audio options", tint = palette.textSecondary, modifier = Modifier.size(20.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }, title = track.title) {
                    DropdownMenuItem(text = { Text("Delete") }, onClick = {
                        menuExpanded = false
                        onDelete()
                    })
                }
            }
        }
    }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = inGrid || maxWidth < 240.dp
        val artworkSize = with(LocalDensity.current) { 48.sp.toDp().coerceIn(32.dp, 64.dp) }
        val highlighted = isSelected || isMultiSelected
        Column(
            modifier = Modifier.fillMaxWidth().clip(HiCardShape)
                .hiContainerBorder(HiCardShape, selected = highlighted)
                .background(if (highlighted) palette.selectionSurface else palette.surface)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .semantics { selected = highlighted }
                .testTag("audio_track_${track.id}"),
        ) {
            if (compact) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                    AudioCardArtwork(track, isPlaying, Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
                    if (track.audioFormat.isNotBlank()) GridPictureLabel(track.audioFormat, Modifier.align(Alignment.TopStart).padding(8.dp))
                    GridPictureLabel(track.durationFormatted, Modifier.align(Alignment.BottomEnd).padding(6.dp))
                    if (showReorderHandle) GridDragHandle("Hold to reorder audio", reorderModifier, Modifier.align(Alignment.BottomStart))
                }
                Row(Modifier.fillMaxWidth().padding(start = 10.dp, top = 7.dp, bottom = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    GridCardText(track.title, trackDetails(track), Modifier.weight(1f).padding(end = if (onDelete == null || isMultiSelected) 10.dp else 0.dp))
                    options(Modifier.size(width = 40.dp, height = 48.dp))
                }
            } else {
                Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AudioCardArtwork(track, isPlaying, Modifier.size(artworkSize))
                    Spacer(Modifier.width(12.dp))
                    AudioCardDetails(track, Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (showReorderHandle) {
                                Icon(Icons.Default.DragHandle, "Hold to reorder audio", tint = palette.textSecondary,
                                    modifier = Modifier.size(48.dp).then(reorderModifier).padding(12.dp))
                            }
                            options(Modifier.size(48.dp))
                        }
                        Text(track.durationFormatted, fontSize = 12.sp, color = palette.textSecondary)
                    }
                }
            }
        }
    }
}

private fun trackDetails(track: AudioItem): String =
    listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · ")

@Composable
private fun AudioCardDetails(track: AudioItem, modifier: Modifier = Modifier) {
    val palette = LocalHiPalette.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(track.title, color = palette.textPrimary, fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(trackDetails(track),
            color = palette.textSecondary, fontSize = 11.sp, lineHeight = 15.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (track.audioFormat.isNotBlank()) {
            Text(track.audioFormat, color = palette.primary, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.background(palette.selectionSurface, RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp))
        }
    }
}

@Composable
private fun AudioCardArtwork(
    track: AudioItem,
    playing: Boolean,
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape = HiThumbnailShape,
) {
    Box(modifier.clip(shape)) {
        AudioTrackThumbnail(track, Modifier.fillMaxSize(), shape = shape)
        if (playing) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.GraphicEq, "Playing", tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
fun WavyNowPlayingBottomSheet(
    track: AudioItem,
    isPlaying: Boolean,
    currentPos: Long,
    duration: Long,
    eqPreset: String,
    activeSubtitle: String?,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onOpenEq: () -> Unit,
    onOpenSubtitleSearch: () -> Unit,
    onLyricsTap: () -> Unit = {},
    onCancel: () -> Unit,
    onExpandFullScreen: () -> Unit = {},
    lyricsEnabled: Boolean = false,
    lyricsText: String? = null,
    activeLyricLineIndex: Int = -1,
    onLyricsToggle: () -> Unit = {},
    modifier: Modifier = Modifier,
    lyricsMessage: String? = null,
    lyricsLoading: Boolean = false,
    lyricsRetryable: Boolean = false,
    onRetryLyrics: () -> Unit = {},
) {
    val palette = LocalHiPalette.current
    val total = duration.takeIf { it > 0 } ?: track.durationMs.coerceAtLeast(0)
    val progress = if (total > 0) (currentPos.toFloat() / total).coerceIn(0f, 1f) else 0f
    Card(
        modifier = modifier.fillMaxWidth().testTag("now_playing_bottom_sheet"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surfaceElevated),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).testTag("expand_audio_body")
                .clickable(onClickLabel = "Expand music player", onClick = onExpandFullScreen),
                verticalAlignment = Alignment.CenterVertically) {
                AudioTrackThumbnail(track, Modifier.size(44.dp), shape = RoundedCornerShape(10.dp))
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = palette.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = palette.textSecondary, fontSize = 11.sp)
                }
            }
            IconButton(onClick = onTogglePlay) {
                Icon(if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (isPlaying) "Pause" else "Play", tint = palette.textPrimary)
            }
            IconButton(onClick = onNext) { Icon(Icons.Default.SkipNext, "Next Track", tint = palette.textPrimary) }
            IconButton(onClick = onExpandFullScreen, modifier = Modifier.testTag("expand_audio_sheet")) {
                Icon(Icons.Default.KeyboardArrowUp, "Expand music player", tint = palette.textPrimary)
            }
            IconButton(onClick = onCancel, modifier = Modifier.testTag("cancel_audio_sheet")) {
                Icon(Icons.Default.Close, "Cancel Playing", tint = palette.textSecondary)
            }
        }
        if (lyricsEnabled && activeLyricLineIndex >= 0 && !activeSubtitle.isNullOrBlank()) {
            Text(
                text = activeSubtitle,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).testTag("mini_player_lyric"),
                color = palette.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        NeonSeekBar(
            progress = progress,
            enabled = total > 0,
            startColor = palette.primary,
            endColor = palette.secondary,
            trackColor = palette.primary.copy(alpha = 0.24f),
            onSeekFraction = { fraction -> onSeek((fraction * total).toLong()) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        )
    }
}

@Composable
private fun MusicPlaybackSurface(
    musicViewModel: MusicViewModel,
    onOpenEq: () -> Unit,
    toggleLyrics: () -> Unit,
) {
    val currentTrack by musicViewModel.currentTrack.collectAsStateWithLifecycle()
    val isPlaying by musicViewModel.isPlaying.collectAsStateWithLifecycle()
    val currentPos by musicViewModel.currentPositionMs.collectAsStateWithLifecycle()
    val duration by musicViewModel.durationMs.collectAsStateWithLifecycle()
    val equalizerPreset by musicViewModel.equalizerPreset.collectAsStateWithLifecycle()
    val activeSubtitle by musicViewModel.activeSubtitle.collectAsStateWithLifecycle()
    val lyricsText by musicViewModel.lyricsText.collectAsStateWithLifecycle()
    val lyricsMessage by musicViewModel.lyricsMessage.collectAsStateWithLifecycle()
    val lyricsLoading by musicViewModel.lyricsLoading.collectAsStateWithLifecycle()
    val lyricsRetryable by musicViewModel.lyricsRetryable.collectAsStateWithLifecycle()
    val lyricsEnabled by musicViewModel.lyricsEnabled.collectAsStateWithLifecycle()
    val currentLyricLineIndex by musicViewModel.currentLyricLineIndex.collectAsStateWithLifecycle()
    val lyricsOffsetMs by musicViewModel.lyricsOffsetMs.collectAsStateWithLifecycle()
    val isFullScreenPlayerOpen by musicViewModel.isFullScreenPlayerOpen.collectAsStateWithLifecycle()
    val eqState by musicViewModel.equalizerState.collectAsStateWithLifecycle()
    val shuffleEnabled by musicViewModel.shuffleEnabled.collectAsStateWithLifecycle()
    val repeatMode by musicViewModel.repeatMode.collectAsStateWithLifecycle()
        // Full Screen Audio Player or Wavy Now Playing Sheet
        if (currentTrack != null) {
            if (isFullScreenPlayerOpen) {
                FullScreenAudioPlayerScreen(
                    track = currentTrack!!,
                    isPlaying = isPlaying,
                    currentPos = currentPos,
                    duration = duration,
                    eqPreset = if (eqState.enabled) equalizerPreset else "Off",
                    activeSubtitle = activeSubtitle,
                    shuffleEnabled = shuffleEnabled,
                    repeatMode = repeatMode,
                    onToggleShuffle = musicViewModel::toggleShuffle,
                    onCycleRepeat = musicViewModel::cycleRepeatMode,
                    lyricsEnabled = lyricsEnabled,
                    lyricsText = lyricsText,
                    lyricsMessage = lyricsMessage,
                    lyricsLoading = lyricsLoading,
                    lyricsRetryable = lyricsRetryable,
                    onRetryLyrics = { currentTrack?.let(musicViewModel::fetchAndSyncLyrics) },
                    activeLyricLineIndex = currentLyricLineIndex,
                    lyricsOffsetMs = lyricsOffsetMs,
                    onLyricsOffsetChange = musicViewModel::setLyricsOffset,
                    onTogglePlay = { musicViewModel.togglePlayPause() },
                    onNext = { musicViewModel.playNext() },
                    onPrevious = { musicViewModel.playPrevious() },
                    onSeek = { musicViewModel.seekTo(it) },
                    onOpenEq = onOpenEq,
                    onOpenSubtitleSearch = toggleLyrics,
                    onBack = { musicViewModel.closeFullScreenPlayer() },
                    onLyricsTap = toggleLyrics,
                    onCancel = { musicViewModel.stopTrack() }
                )
            } else {
                WavyNowPlayingBottomSheet(
                    track = currentTrack!!,
                    isPlaying = isPlaying,
                    currentPos = currentPos,
                    duration = if (duration > 0) duration else currentTrack!!.durationMs,
                    eqPreset = equalizerPreset,
                    activeSubtitle = activeSubtitle,
                    onTogglePlay = { musicViewModel.togglePlayPause() },
                    onNext = { musicViewModel.playNext() },
                    onPrevious = { musicViewModel.playPrevious() },
                    onSeek = { musicViewModel.seekTo(it) },
                    onOpenEq = onOpenEq,
                    onOpenSubtitleSearch = toggleLyrics,
                    onLyricsTap = toggleLyrics,
                    onCancel = { musicViewModel.stopTrack() },
                    onExpandFullScreen = { musicViewModel.openFullScreenPlayer() },
                    lyricsEnabled = lyricsEnabled,
                    lyricsText = lyricsText,
                    lyricsMessage = lyricsMessage,
                    lyricsLoading = lyricsLoading,
                    lyricsRetryable = lyricsRetryable,
                    onRetryLyrics = { currentTrack?.let(musicViewModel::fetchAndSyncLyrics) },
                    activeLyricLineIndex = currentLyricLineIndex,
                    onLyricsToggle = toggleLyrics
                )
            }
        }
}
