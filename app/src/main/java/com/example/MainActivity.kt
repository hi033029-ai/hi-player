package com.example

import com.example.ui.theme.hiScreenBackground
import com.example.data.AppTextSize

import android.Manifest
import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.graphics.drawable.Icon
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.collect
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayCircle
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.content.ContextCompat
import com.example.model.PendingDownloadFormat
import com.example.model.PublicWebVideoResolver
import com.example.model.StreamUrlClassifier
import com.example.model.StreamUrlResult
import com.example.model.VideoItem
import com.example.player.DownloadingFilesRegistry
import com.example.ui.components.HiBottomNavigationBar
import com.example.ui.components.HiNavigationBottomSheet
import com.example.ui.components.NavTab
import com.example.ui.components.HiPlayerHeader
import com.example.ui.screens.FileManagerScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.MusicScreen
import com.example.ui.screens.PlayerScreen
import com.example.ui.screens.HiBrowserScreen
import com.example.ui.screens.HI_BROWSER_ACTION_OPEN_URL
import com.example.ui.screens.HI_BROWSER_EXTRA_URL
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.theme.HiPlayerTheme
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.getCustomPalette
import com.example.viewmodel.FileManagerViewModel
import com.example.viewmodel.DiscoverViewModel
import com.example.viewmodel.LibraryViewModel
import com.example.viewmodel.MusicViewModel
import com.example.viewmodel.PlayerViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed class AppScreen {
    object Main : AppScreen()
    object Player : AppScreen()
}

class MainActivity : FragmentActivity() {
    // Retained only to manage/remove existing personal media-source credentials.
    private val mediaSourceViewModel: DiscoverViewModel by viewModels()
    private val sessionDrafts: com.example.ui.feedback.SessionDraftsViewModel by viewModels()

    private companion object {
        const val PIP_ACTION_PLAY_PAUSE = "com.example.hiplayer.PIP_PLAY_PAUSE"
        const val PIP_ACTION_PREVIOUS = "com.example.hiplayer.PIP_PREVIOUS"
        const val PIP_ACTION_NEXT = "com.example.hiplayer.PIP_NEXT"
        const val PIP_ACTION_CANCEL = "com.example.hiplayer.PIP_CANCEL"
        val SUPPORTED_EXTERNAL_VIDEO_EXTENSIONS = setOf(
            "mp4", "m4v", "mkv", "webm", "mov", "avi", "ts", "mts",
            "m2ts", "3gp", "flv", "wmv", "vob"
        )
    }

    private val libraryViewModel: LibraryViewModel by viewModels()
    private val playerViewModel: PlayerViewModel by viewModels()
    private val musicViewModel: MusicViewModel by viewModels()
    private val fileManagerViewModel: FileManagerViewModel by viewModels()

    private val _isInPipMode = mutableStateOf(false)
    // Android VIEW/SEND intents can arrive before Compose is created or while
    // the library is visible. Keep the URI in Activity-owned state so Compose
    // can switch to the Player only after its screen state exists.
    private val pendingExternalVideoUri = mutableStateOf<Uri?>(null)
    private var pipTransitionRequested = false
    private var videoScreenVisible = false
    // True while Hi Browser (not the video player) owns the PiP window.
    private val _browserPipActive = mutableStateOf(false)
    // Web page opened from a home-screen shortcut created by Hi Browser.
    private val pendingBrowserUrl = mutableStateOf<String?>(null)
    private val pendingBrowserDownloads = mutableStateOf(false)
    /** Set by the music widget or the playback notification: which screen to open. */
    private val pendingOpenFromOutside = mutableStateOf<String?>(null)
    /** The id of a finished download to play from its notification. */
    private val pendingPlayDownload = mutableStateOf<Long?>(null)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        com.example.diagnostics.CrashSignature.install(this)
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        com.example.ui.screens.BrowserFilterUpdateWorker.schedule(applicationContext)

        handleIntent(intent)

        setContent {
            val settings by libraryViewModel.playerSettings.collectAsStateWithLifecycle()
            val settingsLoaded by libraryViewModel.isSettingsLoaded.collectAsStateWithLifecycle()
            var isShowingSplash by rememberSaveable { mutableStateOf(true) }
            val premiumOwned by com.example.billing.PremiumStore.isPremium.collectAsStateWithLifecycle()

            Box(Modifier.fillMaxSize()) {
            HiPlayerTheme(
                themeMode = settings.themeMode,
                uiTextScale = AppTextSize.scale(settings.uiTextSizeSp),
                customPalette = getCustomPalette(settings),
                // Colourful is a Premium feature (test builds unlock it); without Premium the theme stays Simple.
                colourful = settings.colourfulUi &&
                    (premiumOwned || com.example.billing.PremiumStore.premiumExtrasUnlocked()),
            ) {
                val palette = LocalHiPalette.current
                val libraryRefreshing by libraryViewModel.isLoading.collectAsStateWithLifecycle()
                val fileMoveProgress by fileManagerViewModel.deleteProgress.collectAsStateWithLifecycle()
                val trashConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                    fileManagerViewModel.finishMediaTrashRequest(result.resultCode == android.app.Activity.RESULT_OK)
                }
                LaunchedEffect(fileManagerViewModel) {
                    fileManagerViewModel.mediaTrashRequests.collect { request ->
                        try {
                            trashConsent.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
                        } catch (_: android.content.ActivityNotFoundException) {
                            fileManagerViewModel.finishMediaTrashRequest(false)
                        } catch (_: android.content.IntentSender.SendIntentException) {
                            fileManagerViewModel.finishMediaTrashRequest(false)
                        }
                    }
                }
                // Android's own "Allow HiOne to delete?" prompt for files moved into the private folder.
                val privateDeleteConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
                    com.example.privatevault.PrivateVault.finishDeleteRequest(result.resultCode == android.app.Activity.RESULT_OK)
                }
                LaunchedEffect(Unit) {
                    com.example.privatevault.PrivateVault.deleteRequests.collect { request ->
                        try {
                            privateDeleteConsent.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
                        } catch (_: android.content.ActivityNotFoundException) {
                            com.example.privatevault.PrivateVault.finishDeleteRequest(false)
                        } catch (_: android.content.IntentSender.SendIntentException) {
                            com.example.privatevault.PrivateVault.finishDeleteRequest(false)
                        }
                    }
                }
                // Private folder results show wherever the move was started, not only inside the folder.
                val privateFolderMessage by com.example.privatevault.PrivateVault.message.collectAsStateWithLifecycle()
                LaunchedEffect(privateFolderMessage) {
                    privateFolderMessage?.let {
                        android.widget.Toast.makeText(this@MainActivity, it, android.widget.Toast.LENGTH_LONG).show()
                        com.example.privatevault.PrivateVault.clearMessage()
                    }
                }
                val fileActionMessage by fileManagerViewModel.deleteResultMessage.collectAsStateWithLifecycle()
                LaunchedEffect(fileActionMessage) {
                    fileActionMessage?.let {
                        android.widget.Toast.makeText(this@MainActivity, it, android.widget.Toast.LENGTH_LONG).show()
                        fileManagerViewModel.dismissDeleteResult()
                        libraryViewModel.refreshVideos(silent = true)
                        musicViewModel.loadAudioTracks()
                    }
                }

                var currentScreen by rememberSaveable(stateSaver = Saver<AppScreen, String>(
                    save = { if (it == AppScreen.Player) "player" else "main" },
                    restore = { if (it == "player" && playerViewModel.currentVideo.value != null) AppScreen.Player else AppScreen.Main },
                )) { mutableStateOf<AppScreen>(AppScreen.Main) }
                var tabHistory by rememberSaveable { mutableStateOf(arrayListOf(NavTab.VIDEOS.name)) }
                val currentTab = NavTab.valueOf(tabHistory.last())
                // Set when a downloaded file is played from the browser, so returning shows the downloads list again.
                var reopenDownloadsOnReturn by remember { mutableStateOf(false) }
                fun navigateTab(tab: NavTab) {
                    if (tab != NavTab.BROWSER) reopenDownloadsOnReturn = false
                    tabHistory = ArrayList(com.example.ui.navigation.TabHistory.open(tabHistory, tab.name))
                }
                fun backToPreviousTab() {
                    tabHistory = ArrayList(com.example.ui.navigation.TabHistory.back(tabHistory))
                }
                // The music widget opens Music; the playback notification opens what is playing.
                val openFromOutside = pendingOpenFromOutside.value
                LaunchedEffect(openFromOutside) {
                    when (openFromOutside) {
                        // An open video stays on screen; its own Back decides what happens to it.
                        com.example.player.MusicWidgetProvider.ACTION_OPEN_MUSIC -> navigateTab(NavTab.MUSIC)
                        com.example.player.HiMediaSessionService.ACTION_OPEN_NOW_PLAYING -> {
                            if (com.example.player.HiMediaSessionService.sessionIsVideo() && playerViewModel.currentVideo.value != null) {
                                currentScreen = AppScreen.Player
                            } else if (musicViewModel.currentTrack.value != null && currentScreen != AppScreen.Player) {
                                navigateTab(NavTab.MUSIC)
                                musicViewModel.openFullScreenPlayer()
                            }
                        }
                    }
                    if (openFromOutside != null) pendingOpenFromOutside.value = null
                }
                // A Premium feature was tapped without Premium: show the Premium section in Settings.
                val premiumRequested by com.example.billing.PremiumStore.premiumRequested.collectAsStateWithLifecycle()
                LaunchedEffect(premiumRequested) {
                    if (premiumRequested) {
                        currentScreen = AppScreen.Main
                        navigateTab(NavTab.SETTINGS)
                    }
                }
                androidx.activity.compose.BackHandler(enabled = currentScreen == AppScreen.Main && tabHistory.size > 1) {
                    backToPreviousTab()
                }
                var showHubBottomSheet by remember { mutableStateOf(false) }
                var showGlobalSearchDialog by rememberSaveable { mutableStateOf(false) }
                var showStreamUrlDialog by rememberSaveable { mutableStateOf(false) }
                var recycleBinOpenRequest by remember { mutableStateOf(0) }
                var globalSearchQuery by rememberSaveable { mutableStateOf("") }
                var streamUrl by sessionDrafts.streamUrl
                var streamUrlError by remember { mutableStateOf<String?>(null) }
                var isResolvingStreamUrl by remember { mutableStateOf(false) }
                var streamResolutionJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val scope = rememberCoroutineScope()
                val mainTabStateHolder = rememberSaveableStateHolder()
                val isPip = _isInPipMode.value
                val externalVideoUri = pendingExternalVideoUri.value
                val browserPip = _browserPipActive.value
                val browserVideoPlaying = com.example.ui.BrowserVideoPlayback.playing
                LaunchedEffect(isPip, browserPip, browserVideoPlaying) { if (isPip && browserPip) refreshBrowserPipActions() }
                DisposableEffect(Unit) {
                    val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                            libraryViewModel.refreshVideos(silent = true)
                            musicViewModel.loadAudioTracks()
                            com.example.data.MediaLibraryScanService.schedule(this@MainActivity)
                        }
                    }
                    lifecycle.addObserver(observer)
                    onDispose { lifecycle.removeObserver(observer) }
                }
                val externalBrowserUrl = pendingBrowserUrl.value
                val openBrowserDownloads = pendingBrowserDownloads.value
                val openResolvedStream: (StreamUrlResult) -> Unit = { result ->
                    val candidate = checkNotNull(result.normalizedUrl)
                    val parsed = Uri.parse(candidate)
                    playerViewModel.playVideo(
                        VideoItem(
                            uri = parsed,
                            title = result.displayTitle
                                ?: parsed.lastPathSegment
                                ?: "Stream",
                            path = candidate,
                            mimeType = result.mimeType ?: "video/*",
                            folderName = "Online streams"
                        )
                    )
                    currentScreen = AppScreen.Player
                    streamUrlError = null
                    isResolvingStreamUrl = false
                    showStreamUrlDialog = false
                    streamUrl = ""
                }

                // A downloaded or extracted file. With a list offered by the extraction dialog,
                // next/previous go through the rest of that archive.
                val playLocalMedia: (Uri) -> Unit = { uri ->
                    val url = uri.toString()
                    val queue = com.example.downloads.LocalPlayQueue.take(url)
                    val localDownload = com.example.downloads.BrowserDownloads.playbackItem(this@MainActivity, uri)
                    val mimeType = localDownload?.mimeType ?: runCatching { contentResolver.getType(uri) }.getOrNull() ?: "video/*"
                    val audioTrack = com.example.downloads.BrowserDownloads.audioItem(this@MainActivity, uri)
                    if (audioTrack != null) {
                        // A song opens in the music player; Back returns to where it was played from.
                        val tracks = queue?.map { (item, name) -> if (item == url) audioTrack else com.example.downloads.LocalPlayQueue.audioItem(item, name) }
                        musicViewModel.playTrack(audioTrack, tracks ?: listOf(audioTrack))
                        musicViewModel.openFullScreenPlayer()
                        navigateTab(NavTab.MUSIC)
                    } else {
                        val video = localDownload ?: VideoItem(
                            uri = uri,
                            title = com.example.downloads.BrowserDownloads.displayName(this@MainActivity, uri) ?: "Downloaded video",
                            path = url,
                            mimeType = mimeType,
                            folderName = "Downloads",
                        )
                        queue?.let { items ->
                            playerViewModel.setPlaybackQueue(items.map { (item, name) -> if (item == url) video else com.example.downloads.LocalPlayQueue.videoItem(item, name) })
                        }
                        playerViewModel.playVideo(video)
                        currentScreen = AppScreen.Player
                    }
                }
                // "Play" on a finished download's notification. Only a file in HiOne's own
                // downloads list plays; the list may still be loading after a cold start.
                val downloadToPlay = pendingPlayDownload.value
                val downloadList by com.example.downloads.BrowserDownloads.downloads.collectAsStateWithLifecycle()
                LaunchedEffect(downloadToPlay, downloadList, settingsLoaded, isShowingSplash) {
                    val id = downloadToPlay ?: return@LaunchedEffect
                    if (!settingsLoaded || isShowingSplash) return@LaunchedEffect
                    val saved = downloadList.firstOrNull { it.id == id && it.status == com.example.downloads.BrowserDownloadStatus.COMPLETED }
                        ?.savedUri ?: return@LaunchedEffect
                    pendingPlayDownload.value = null
                    playLocalMedia(Uri.parse(saved))
                }
                LaunchedEffect(downloadToPlay, settingsLoaded, isShowingSplash) {
                    downloadToPlay ?: return@LaunchedEffect
                    if (!settingsLoaded || isShowingSplash) return@LaunchedEffect
                    // Counted from when the app is ready, so a slow start doesn't trigger it.
                    kotlinx.coroutines.delay(5_000)
                    if (pendingPlayDownload.value == downloadToPlay) {
                        pendingPlayDownload.value = null
                        android.widget.Toast.makeText(this@MainActivity, "This download is no longer in your downloads list.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }

                // File managers, browsers, and share sheets route here through
                // ACTION_VIEW/ACTION_SEND. Consume the URI only once the app has
                // finished its startup gate, then navigate directly into Player.
                LaunchedEffect(externalVideoUri, settingsLoaded, isShowingSplash) {
                    val uri = externalVideoUri ?: return@LaunchedEffect
                    if (!settingsLoaded || isShowingSplash) return@LaunchedEffect
                    pendingExternalVideoUri.value = null
                    libraryViewModel.addExternalVideo(uri) { video ->
                        libraryViewModel.markVideoOpened(video)
                        // Next/Previous go through the rest of its folder when the library has it.
                        playerViewModel.setPlaybackQueue(libraryViewModel.folderQueueFor(video))
                        playerViewModel.playVideo(video)
                        currentScreen = AppScreen.Player
                    }
                }

                LaunchedEffect(externalBrowserUrl, openBrowserDownloads, settingsLoaded, isShowingSplash) {
                    if ((externalBrowserUrl == null && !openBrowserDownloads) || !settingsLoaded || isShowingSplash) return@LaunchedEffect
                    if (currentScreen == AppScreen.Player) {
                        playerViewModel.saveCurrentProgress()
                        playerViewModel.stopForNavigation()
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        currentScreen = AppScreen.Main
                    }
                    musicViewModel.closeFullScreenPlayer()
                    navigateTab(NavTab.BROWSER)
                }

                val videos by libraryViewModel.allVideos.collectAsStateWithLifecycle()
                val audios by musicViewModel.audioList.collectAsStateWithLifecycle()
                val currentAudioTrack by musicViewModel.currentTrack.collectAsStateWithLifecycle()
                val isAudioPlaying by musicViewModel.isPlaying.collectAsStateWithLifecycle()
                val isAudioFullScreenOpen by musicViewModel.isFullScreenPlayerOpen.collectAsStateWithLifecycle()

                LaunchedEffect(settingsLoaded, settings.isFirstLaunch) {
                    if (settingsLoaded && !settings.isFirstLaunch) isShowingSplash = false
                }

                if (!settingsLoaded) {
                    // Hold on the bare logo/background until the real persisted
                    // isFirstLaunch value has loaded from disk, so we never briefly
                    // show onboarding on a normal (non-first) launch.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(palette.background)
                    )
                } else if (isShowingSplash && settings.isFirstLaunch) {
                    SplashScreen(
                        isFirstLaunch = settings.isFirstLaunch,
                        initialTheme = settings.themeMode,
                        onThemeChanged = libraryViewModel::setThemeMode,
                        onFinish = { selectedTheme, textSizeSp ->
                            if (settings.isFirstLaunch) {
                                libraryViewModel.setThemeMode(selectedTheme)
                                libraryViewModel.setUiTextSize(textSizeSp)
                                libraryViewModel.setFirstLaunchCompleted()
                            }
                            isShowingSplash = false
                            libraryViewModel.refreshVideos()
                            musicViewModel.loadAudioTracks()
                        },
                        onSkip = {
                            libraryViewModel.setFirstLaunchCompleted()
                            isShowingSplash = false
                            libraryViewModel.refreshVideos()
                            musicViewModel.loadAudioTracks()
                        }
                    )
                } else {
                    // Handle system back press
                    androidx.activity.compose.BackHandler(enabled = currentScreen != AppScreen.Main && !isPip) {
                        if (currentScreen == AppScreen.Player) {
                            playerViewModel.saveCurrentProgress()
                            when {
                                settings.autoPipEnabled && !playerViewModel.engine.isBackgroundPlayActive.value && playerViewModel.engine.isPlaying.value -> {
                                    enterPipMode()
                                }
                                playerViewModel.engine.isBackgroundPlayActive.value -> {
                                    // The player utility action explicitly opted into audio-only playback.
                                }
                                else -> playerViewModel.stopForNavigation()
                            }
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            currentScreen = AppScreen.Main
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .hiScreenBackground()
                    ) {
                        when {
                            (isPip && !browserPip) || currentScreen == AppScreen.Player -> {
                                DisposableEffect(isPip) {
                                    videoScreenVisible = !isPip
                                    onDispose { videoScreenVisible = false }
                                }
                                PlayerScreen(
                                    playerViewModel = playerViewModel,
                                    videoQueue = videos,
                                    onPlayAsAudio = {
                                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                        currentScreen = AppScreen.Main
                                    },
                                    currentThemeMode = settings.themeMode,
                                    onThemeSelected = { mode ->
                                        libraryViewModel.setThemeMode(mode)
                                    },
                                    onBack = {
                                        playerViewModel.saveCurrentProgress()
                                        val settings = libraryViewModel.playerSettings.value
                                        // In-app "back" (returning to the library) previously
                                        // just switched screens and left ExoPlayer running with
                                        // no visible Surface underneath - same silent
                                        // audio-only bug as the system back/home case, just
                                        // reachable without ever leaving the app. Stop playback
                                        // here unless the user opted into PiP or background audio.
                                        when {
                                            settings.autoPipEnabled && !playerViewModel.engine.isBackgroundPlayActive.value && playerViewModel.engine.isPlaying.value -> {
                                                enterPipMode()
                                            }
                                            playerViewModel.engine.isBackgroundPlayActive.value -> {
                                                // Intentionally left playing (audio-only is the point).
                                            }
                                            else -> {
                                                playerViewModel.stopForNavigation()
                                            }
                                        }
                                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                                        currentScreen = AppScreen.Main
                                    },
                                    onEnterPip = {
                                        enterPipMode()
                                    }
                                )
                            }
                            else -> {
                                Scaffold(
                                    modifier = Modifier.fillMaxSize(),
                                    containerColor = com.example.ui.theme.hiScreenContainerColor(),
                                    topBar = {
                                        if (currentTab != NavTab.BROWSER) {
                                            HiPlayerHeader(
                                                refreshing = libraryRefreshing,
                                                onAccountClick = { navigateTab(NavTab.SETTINGS) },
                                                showSearch = false,
                                                onSearchClick = null,
                                                onRefreshClick = {
                                                    libraryViewModel.refreshVideos()
                                                    musicViewModel.loadAudioTracks()
                                                    fileManagerViewModel.refreshAll()
                                                },
                                                onStreamClick = if (currentTab == NavTab.FILE_MANAGER) null else ({ showStreamUrlDialog = true }),
                                                extraActions = {
                                                    if (currentTab == NavTab.FILE_MANAGER) {
                                                        IconButton(onClick = { recycleBinOpenRequest++ }) {
                                                            Icon(Icons.Default.DeleteSweep, contentDescription = "Recycle bin", tint = palette.textPrimary)
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    },
                                    bottomBar = {
                                        if (!browserPip && currentTab != NavTab.BROWSER) Column(
                                            modifier = Modifier.windowInsetsPadding(
                                                WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
                                            )
                                        ) {
                                            fileMoveProgress?.let { progress ->
                                                androidx.compose.foundation.layout.Row(
                                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                                ) {
                                                    androidx.compose.material3.Text(
                                                        "Moving to Recycle Bin · ${progress.completed} of ${progress.total}",
                                                        modifier = Modifier.weight(1f), color = palette.textSecondary,
                                                    )
                                                    androidx.compose.material3.TextButton(onClick = { fileManagerViewModel.cancelDelete() }) {
                                                        androidx.compose.material3.Text("Cancel")
                                                    }
                                                }
                                            }
                                            if (currentTab != com.example.ui.components.NavTab.MUSIC && currentTab != NavTab.BROWSER && currentAudioTrack != null && !isAudioFullScreenOpen) {
                                                com.example.ui.components.AudioMiniPlayerHost(
                                                    musicViewModel = musicViewModel,
                                                    onOpenMusic = { navigateTab(NavTab.MUSIC) },
                                                )
                                            }
                                            if (currentTab != NavTab.BROWSER) HiBottomNavigationBar(
                                                currentTab = currentTab,
                                                onTabSelected = { tab ->
                                                    if (tab != NavTab.MUSIC) musicViewModel.closeFullScreenPlayer()
                                                    navigateTab(tab)
                                                },
                                                onOpenHubSheet = {
                                                    showHubBottomSheet = true
                                                }
                                            )
                                        }
                                    }
                                ) { paddingValues ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                                            // Browser mode draws its own bottom bar above the keyboard / system bar.
                                            .padding(
                                                top = paddingValues.calculateTopPadding(),
                                                bottom = if (currentTab == NavTab.BROWSER) 0.dp else paddingValues.calculateBottomPadding(),
                                            )
                                    ) {
                                        AnimatedContent(
                                            targetState = currentTab,
                                            transitionSpec = {
                                                val forward = targetState.ordinal > initialState.ordinal
                                                (slideInHorizontally(tween(220)) { if (forward) it / 12 else -it / 12 } + fadeIn(tween(180))) togetherWith
                                                    (slideOutHorizontally(tween(220)) { if (forward) -it / 12 else it / 12 } + fadeOut(tween(180)))
                                            },
                                            label = "main_tab_transition",
                                        ) { shownTab ->
                                        mainTabStateHolder.SaveableStateProvider(shownTab.name) {
                                        when (shownTab) {
                                            NavTab.VIDEOS -> {
                                                HomeScreen(
                                                    libraryViewModel = libraryViewModel,
                                                    onPlaybackQueueSelected = { playerViewModel.setPlaybackQueue(it) },
                                                    onPlayAsAudio = { video ->
                                                        libraryViewModel.markVideoOpened(video)
                                                        playerViewModel.playVideo(video, asAudio = true)
                                                    },
                                                    onVideoSelected = { video ->
                                                        libraryViewModel.markVideoOpened(video)
                                                        playerViewModel.playVideo(video)
                                                        currentScreen = AppScreen.Player
                                                    },
                                                    onPlayFromStart = { video ->
                                                        libraryViewModel.markVideoOpened(video)
                                                        playerViewModel.playVideo(video, startPositionOverride = 0L)
                                                        currentScreen = AppScreen.Player
                                                    },
                                                    onOpenSettings = {
                                                        navigateTab(NavTab.SETTINGS)
                                                    },
                                                    onMoveVideosToRecycleBin = { selectedVideos ->
                                                        // Library overflow deletion must not inherit a stale
                                                        // Files multi-select toolbar while the recycle-bin move runs.
                                                        fileManagerViewModel.clearSelection()
                                                        fileManagerViewModel.moveVideosToRecycleBin(selectedVideos) { movedKeys ->
                                                            val moved = selectedVideos.filter { it.path.ifBlank { it.uri.toString() } in movedKeys }
                                                            libraryViewModel.removeVideoRecords(moved)
                                                        }
                                                    },
                                                    includeHeader = false
                                                )
                                            }
                                            NavTab.MUSIC -> {
                                                MusicScreen(
                                                    musicViewModel = musicViewModel,
                                                    onPlayVideo = { uri ->
                                                        libraryViewModel.viewModelScope.launch {
                                                            val video = com.example.data.MediaScanner.createVideoItemFromUri(
                                                                libraryViewModel.getApplication(), uri
                                                            )
                                                            libraryViewModel.markVideoOpened(video)
                                                            playerViewModel.playVideo(video)
                                                            currentScreen = AppScreen.Player
                                                        }
                                                    },
                                                    includeHeader = false,
                                                    libraryViewModel = libraryViewModel,
                                                    onMoveAudioToRecycleBin = { fileManagerViewModel.moveAudioToRecycleBin(it) },
                                                    onMoveAudioBatchToRecycleBin = { fileManagerViewModel.moveAudioToRecycleBin(it) }
                                                )
                                            }
                                            NavTab.BROWSER -> {
                                                Box(Modifier.fillMaxSize()) {
                                                    HiBrowserScreen(
                                                        appTextSizeSp = settings.uiTextSizeSp,
                                                        onAppTextSizeChange = libraryViewModel::setUiTextSize,
                                                        onPlayAccountMedia = { video ->
                                                            playerViewModel.playVideo(video)
                                                            currentScreen = AppScreen.Player
                                                        },
                                                        modifier = Modifier.fillMaxSize(),
                                                        isInPictureInPicture = isPip && browserPip,
                                                        onEnterPictureInPicture = { enterBrowserPipMode() },
                                                        externalUrl = externalBrowserUrl,
                                                        openDownloads = openBrowserDownloads || reopenDownloadsOnReturn,
                                                        onDownloadsConsumed = {
                                                            pendingBrowserDownloads.value = false
                                                            reopenDownloadsOnReturn = false
                                                        },
                                                        onOpenFolder = { path ->
                                                            fileManagerViewModel.loadDirectory(java.io.File(path))
                                                            navigateTab(NavTab.FILE_MANAGER)
                                                        },
                                                        onExternalUrlConsumed = { pendingBrowserUrl.value = null },
                                                        onBack = { backToPreviousTab() },
                                                        appNavigation = {
                                                            HiBottomNavigationBar(
                                                                currentTab = NavTab.BROWSER,
                                                                onTabSelected = { tab ->
                                                                    if (tab != NavTab.MUSIC) musicViewModel.closeFullScreenPlayer()
                                                                    navigateTab(tab)
                                                                },
                                                                onOpenHubSheet = { showHubBottomSheet = true },
                                                            )
                                                        },
                                                        onPlayBrowserVideo = { url, mimeType, title ->
                                                            // The page already proved this is media: play it directly.
                                                            val result = StreamUrlClassifier.classifyResolvedMediaUrl(
                                                                url,
                                                                suppliedMimeType = mimeType,
                                                                displayTitle = title,
                                                                trustAsDirectSource = true,
                                                            )
                                                            if (result.isPlayableInHiPlayer && result.normalizedUrl != null) {
                                                                openResolvedStream(result)
                                                            } else {
                                                                android.widget.Toast.makeText(
                                                                    this@MainActivity,
                                                                    result.errorMessage ?: "This video can't be played in HiOne.",
                                                                    android.widget.Toast.LENGTH_SHORT,
                                                                ).show()
                                                            }
                                                        },
                                                        onPlayDirectMedia = { url ->
                                                            val uri = Uri.parse(url)
                                                            if (uri.scheme == "content" || uri.scheme == "file") {
                                                                playLocalMedia(uri)
                                                                // Back from the player shows the downloads list again.
                                                                reopenDownloadsOnReturn = true
                                                            } else {
                                                                val result = StreamUrlClassifier.classify(url)
                                                                when {
                                                                    result.isPlayableInHiPlayer && !result.requiresWebResolution -> openResolvedStream(result)
                                                                    result.isPlayableInHiPlayer && result.requiresWebResolution -> {
                                                                        android.widget.Toast.makeText(
                                                                            this@MainActivity,
                                                                            "Checking this page for a public video stream…",
                                                                            android.widget.Toast.LENGTH_SHORT,
                                                                        ).show()
                                                                        scope.launch {
                                                                            val resolution = withContext(Dispatchers.IO) {
                                                                                PublicWebVideoResolver.resolve(url)
                                                                            }
                                                                            val stream = resolution.stream
                                                                            if (stream != null) {
                                                                                openResolvedStream(stream)
                                                                            } else {
                                                                                android.widget.Toast.makeText(
                                                                                    this@MainActivity,
                                                                                    resolution.errorMessage ?: "No public video stream was found on this page.",
                                                                                    android.widget.Toast.LENGTH_LONG,
                                                                                ).show()
                                                                            }
                                                                        }
                                                                    }
                                                                    else -> android.widget.Toast.makeText(
                                                                        this@MainActivity,
                                                                        result.errorMessage ?: "This page does not expose a video stream that HiOne can play.",
                                                                        android.widget.Toast.LENGTH_LONG,
                                                                    ).show()
                                                                }
                                                            }
                                                        },
                                                    )
                                                }
                                            }
                                            NavTab.FILE_MANAGER -> {
                                                FileManagerScreen(
                                                    fileManagerViewModel = fileManagerViewModel,
                                                    includeHeader = false,
                                                    onOpenVideo = { file ->
                                                        fun fileVideo(item: com.example.model.FileItem): VideoItem {
                                                            val isPartial = PendingDownloadFormat.isPending(item.name)
                                                        val title = PendingDownloadFormat.originalName(item.name)
                                                        val extension = title.substringAfterLast('.', "mp4").lowercase()
                                                        val mimeType = when (extension) {
                                                            "mkv" -> "video/x-matroska"
                                                            "webm" -> "video/webm"
                                                            "mov" -> "video/quicktime"
                                                            "avi" -> "video/x-msvideo"
                                                            "ts" -> "video/mp2t"
                                                            else -> "video/mp4"
                                                        }
                                                        return VideoItem(
                                                                id = item.path.hashCode().toLong(),
                                                                uri = Uri.fromFile(item.file),
                                                                title = title,
                                                                durationMs = 0L,
                                                                sizeBytes = item.sizeBytes,
                                                                width = if (isPartial) 0 else 1920,
                                                                height = if (isPartial) 0 else 1080,
                                                                mimeType = mimeType,
                                                                codec = if (isPartial) "Downloading" else "HEVC/H.264",
                                                                path = item.path,
                                                                folderName = item.file.parentFile?.name ?: "Files",
                                                                isPartialDownload = isPartial
                                                            )
                                                        }
                                                        val isPartial = PendingDownloadFormat.isPending(file.name)
                                                        if (isPartial) {
                                                            DownloadingFilesRegistry.markDownloading(file.path, file.sizeBytes)
                                                        }
                                                        val video = fileVideo(file)
                                                        // Next/Previous go through the other videos in this folder, in the order shown.
                                                        val parent = file.file.parentFile
                                                        val siblings = fileManagerViewModel.folderFiles.value
                                                            .filter { it.isVideo && it.file.parentFile == parent && (!it.isPendingDownload || it.path == file.path) }
                                                        if (siblings.any { it.path == file.path }) {
                                                            playerViewModel.setPlaybackQueue(siblings.map { if (it.path == file.path) video else fileVideo(it) })
                                                        }
                                                        libraryViewModel.markVideoOpened(video)
                                                        playerViewModel.playVideo(video)
                                                        currentScreen = AppScreen.Player
                                                    },
                                                    onFilesChanged = { libraryViewModel.refreshVideos() },
                                                    recycleBinOpenRequest = recycleBinOpenRequest,
                                                    onRecycleBinRequestConsumed = { recycleBinOpenRequest = 0 }
                                                )
                                            }
                                            NavTab.SETTINGS -> {
                                                SettingsScreen(
                                                    libraryViewModel = libraryViewModel,
                                                    discoverViewModel = mediaSourceViewModel,
                                                    onBack = { backToPreviousTab() },
                                                    onPlayDriveMedia = { video ->
                                                        playerViewModel.playVideo(video)
                                                        currentScreen = AppScreen.Player
                                                    },
                                                    onPlayPrivateAudio = { track ->
                                                        musicViewModel.playTrack(track, listOf(track))
                                                        navigateTab(NavTab.MUSIC)
                                                        musicViewModel.openFullScreenPlayer()
                                                    },
                                                    includeHeader = false
                                                )
                                            }
                                        }
                                        }
                                        }
                                    }
                                }

                                if (showGlobalSearchDialog) {
                                    AlertDialog(
                                        onDismissRequest = { showGlobalSearchDialog = false },
                                        title = { Text("Search HiOne") },
                                        text = {
                                            OutlinedTextField(
                                                value = globalSearchQuery,
                                                onValueChange = { globalSearchQuery = it },
                                                singleLine = true,
                                                label = { Text("Search videos, music, and files") }
                                            )
                                        },
                                        confirmButton = {
                                            Button(onClick = {
                                                libraryViewModel.setSearchQuery(globalSearchQuery)
                                                musicViewModel.setSearchQuery(globalSearchQuery)
                                                fileManagerViewModel.setSearchQuery(globalSearchQuery)
                                                showGlobalSearchDialog = false
                                            }) { Text("Search") }
                                        },
                                        dismissButton = {
                                            Button(onClick = { showGlobalSearchDialog = false }) { Text("Cancel") }
                                        }
                                    )
                                }

                                if (showStreamUrlDialog) {
                                    com.example.ui.components.StreamWindow(
                                        url = streamUrl,
                                        onUrlChange = { streamUrl = it; streamUrlError = null },
                                        error = streamUrlError,
                                        resolving = isResolvingStreamUrl,
                                        onDismiss = {
                                            streamResolutionJob?.cancel()
                                            isResolvingStreamUrl = false
                                            streamUrlError = null
                                            streamUrl = ""
                                            showStreamUrlDialog = false
                                        },
                                        onCastStarted = { if (isAudioPlaying) musicViewModel.togglePlayPause() },
                                        onPlay = {
                                            val result = StreamUrlClassifier.classify(streamUrl)
                                            if (!result.isPlayableInHiPlayer) {
                                                streamUrlError = result.errorMessage
                                            } else if (!result.requiresWebResolution) {
                                                openResolvedStream(result)
                                            } else {
                                                val requestedUrl = streamUrl
                                                isResolvingStreamUrl = true
                                                streamUrlError = null
                                                streamResolutionJob = scope.launch {
                                                    try {
                                                        val resolution = withContext(Dispatchers.IO) { PublicWebVideoResolver.resolve(requestedUrl) }
                                                        if (!showStreamUrlDialog) return@launch
                                                        resolution.stream?.let(openResolvedStream) ?: run { streamUrlError = resolution.errorMessage }
                                                    } finally { isResolvingStreamUrl = false }
                                                }
                                            }
                                        },
                                    )
                                }

                                 // Modal Navigation Hub Bottom Sheet
                                if (showHubBottomSheet) {
                                    HiNavigationBottomSheet(
                                        sheetState = sheetState,
                                        currentTab = currentTab,
                                        videoCount = videos.size,
                                        audioCount = audios.size,
                                        onTabSelected = { tab ->
                                            if (tab != NavTab.MUSIC) musicViewModel.closeFullScreenPlayer()
                                            navigateTab(tab)
                                            showHubBottomSheet = false
                                        },
                                        onDismiss = {
                                            showHubBottomSheet = false
                                        },
                                        onRefreshStorage = {
                                            libraryViewModel.refreshVideos()
                                            musicViewModel.loadAudioTracks()
                                            showHubBottomSheet = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (videoScreenVisible && playerViewModel.handleVideoVolumeKey(event)) return true
        if (videoScreenVisible && com.example.player.TvRemote.isRemoteKey(event.keyCode) &&
            com.example.player.TvRemote.playerKeys?.invoke(event) == true) return true
        val handled = super.dispatchKeyEvent(event)
        if (event.action == android.view.KeyEvent.ACTION_UP && event.keyCode in listOf(
                android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
                android.view.KeyEvent.KEYCODE_VOLUME_MUTE) &&
            (playerViewModel.currentVideo.value != null || musicViewModel.currentTrack.value != null)) {
            // Let Android handle the button and its safety limits first, then remember the actual level.
            window.decorView.postDelayed({ com.example.data.PlaybackLoudness.capture(applicationContext) }, 150L)
        }
        return handled
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        when (intent.action) {
            PIP_ACTION_PLAY_PAUSE -> if (_browserPipActive.value) {
                com.example.ui.BrowserVideoPlayback.togglePlayback?.invoke()
            } else playerViewModel.togglePlayPause()
            PIP_ACTION_PREVIOUS -> playerViewModel.playAdjacentVideo(-1)
            PIP_ACTION_NEXT -> playerViewModel.playAdjacentVideo(1)
            PIP_ACTION_CANCEL -> finishAndRemoveTask()
            else -> handleIntent(intent)
        }
    }

    private fun handleIntent(intent: Intent?) {
        val incoming = intent ?: return
        if (incoming.action == com.example.player.MusicWidgetProvider.ACTION_OPEN_MUSIC ||
            incoming.action == com.example.player.HiMediaSessionService.ACTION_OPEN_NOW_PLAYING) {
            pendingOpenFromOutside.value = incoming.action
            return
        }
        if (incoming.action == "com.example.OPEN_BROWSER_DOWNLOADS") {
            pendingBrowserDownloads.value = true
            return
        }
        if (incoming.action == com.example.downloads.BrowserDownloads.ACTION_PLAY_DOWNLOAD) {
            // Only an id: the file played is looked up in HiOne's own downloads list.
            incoming.getLongExtra("id", -1L).takeIf { it >= 0 }?.let { pendingPlayDownload.value = it }
            com.example.downloads.BrowserDownloadService.dismissCompletion(this)
            return
        }
        if (incoming.action == HI_BROWSER_ACTION_OPEN_URL) {
            incoming.getStringExtra(HI_BROWSER_EXTRA_URL)
                ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                ?.let { pendingBrowserUrl.value = it }
            return
        }
        val uri = when (incoming.action) {
            Intent.ACTION_VIEW -> incoming.data
            Intent.ACTION_SEND -> incoming.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                ?: incoming.clipData?.getItemAt(0)?.uri
            else -> null
        } ?: return

        if (isSupportedExternalVideo(incoming, uri)) {
            pendingExternalVideoUri.value = uri
        } else if (incoming.action == Intent.ACTION_VIEW && uri.scheme in setOf("http", "https")) {
            pendingBrowserUrl.value = uri.toString()
        }
    }

    private fun isSupportedExternalVideo(intent: Intent, uri: Uri): Boolean {
        val mimeType = intent.type ?: contentResolver.getType(uri)
        if (mimeType?.startsWith("video/", ignoreCase = true) == true) return true
        if (mimeType.equals("application/octet-stream", ignoreCase = true)) return true

        val extension = uri.lastPathSegment
            ?.substringBefore('?')
            ?.substringAfterLast('.', "")
            ?.lowercase()
            .orEmpty()
        return extension in SUPPORTED_EXTERNAL_VIDEO_EXTENSIONS
    }

    fun enterPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            pipTransitionRequested = true
            val aspectRatio = Rational(16, 9)
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(aspectRatio)
                .setActions(buildPipActions())
                .build()
            // Some launchers (e.g. MIUI Recents) refuse PiP. A flag left set here
            // made onStop skip the background pause, so audio kept playing.
            val entered = runCatching { enterPictureInPictureMode(params) }.getOrDefault(false)
            if (!entered) pipTransitionRequested = false
        }
    }

    /** Shows the current Hi Browser page in a picture-in-picture window. */
    fun enterBrowserPipMode(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return false
        _browserPipActive.value = true
        pipTransitionRequested = true
        val entered = runCatching { enterPictureInPictureMode(browserPipParams()) }.getOrDefault(false)
        if (!entered) {
            _browserPipActive.value = false
            pipTransitionRequested = false
        }
        return entered
    }

    /** The browser window shows the page's video; Play/Pause reaches the page when it has one. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.O)
    private fun browserPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (com.example.ui.BrowserVideoPlayback.togglePlayback != null) {
            val playing = com.example.ui.BrowserVideoPlayback.playing
            val title = if (playing) "Pause" else "Play"
            builder.setActions(listOf(RemoteAction(
                Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                title, title,
                PendingIntent.getActivity(this, 25, Intent(this, MainActivity::class.java).setAction(PIP_ACTION_PLAY_PAUSE),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )))
        }
        return builder.build()
    }

    /** Keeps the browser window's Play/Pause button in step with the page. */
    fun refreshBrowserPipActions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode && _browserPipActive.value) {
            runCatching { setPictureInPictureParams(browserPipParams()) }
        }
    }

    private fun buildPipActions(): List<RemoteAction> {
        fun action(icon: Int, title: String, command: String, requestCode: Int) = RemoteAction(
            Icon.createWithResource(this, icon), title, title,
            PendingIntent.getActivity(
                this, requestCode,
                Intent(this, MainActivity::class.java).setAction(command),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        val playing = playerViewModel.engine.isPlaying.value
        return listOf(
            action(android.R.drawable.ic_media_previous, "Previous", PIP_ACTION_PREVIOUS, 21),
            action(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) "Pause" else "Play", PIP_ACTION_PLAY_PAUSE, 22),
            action(android.R.drawable.ic_media_next, "Next", PIP_ACTION_NEXT, 23),
            action(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", PIP_ACTION_CANCEL, 24),
        )
    }

    // onUserLeaveHint previously entered PiP any time video was playing,
    // regardless of the user's "Auto Picture-in-Picture" toggle. It now
    // respects the persisted setting: PiP only auto-triggers when the user
    // has actually turned it on.
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val settings = libraryViewModel.playerSettings.value
        if (playerViewModel.engine.isPlaying.value && !playerViewModel.engine.isBackgroundPlayActive.value && settings.autoPipEnabled) {
            enterPipMode()
        } else if (settings.autoPipEnabled && com.example.ui.BrowserVideoPlayback.playing && !isInPictureInPictureMode) {
            // A video playing in the browser (YouTube and other sites) follows the same setting.
            enterBrowserPipMode()
        }
    }

    // Neither Auto-PiP nor Background Play were previously wired to any
    // lifecycle callback, so leaving the app while a video was playing (and
    // PiP not entering, e.g. dismissed via the PiP window's own close/cancel
    // control) left ExoPlayer running with no visible Surface: audio kept
    // playing with nothing on screen. Pause playback on backgrounding unless
    // the user has explicitly enabled PiP or background audio playback.
    override fun onStop() {
        // Persist normal WebView cookies without changing website expiry rules.
        runCatching { android.webkit.CookieManager.getInstance().flush() }
        super.onStop()
        if (isInPictureInPictureMode || pipTransitionRequested) return
        // Persist the current resume position and aspect mode before the app is
        // backgrounded. Do not reset requestedOrientation here: changing it
        // while entering Recents can recreate the activity and leave the GL
        // surface with a mismatched aspect transform when the app returns.
        // Rotation/theme recreation is not "leaving the app"; keep playing.
        if (isChangingConfigurations) return
        playerViewModel.saveCurrentProgress()
        // Back to Home (Android 12+ keeps the task in Recents), Home, Recents or
        // screen lock: only the Settings "Background Audio Playback" option may
        // keep sound going. Otherwise pause both players, keep their track,
        // position and queue, and wait for an explicit Play (app or notification).
        if (!libraryViewModel.playerSettings.value.backgroundPlayEnabled) {
            playerViewModel.pauseForAppBackground()
            musicViewModel.pauseForAppBackground()
        } else if (playerViewModel.engine.isPlaying.value) {
            // The option may have been switched on after the video started.
            playerViewModel.attachVideoSessionForBackground()
        }
    }

    override fun onStart() {
        super.onStart()
        if (!isInPictureInPictureMode) pipTransitionRequested = false
        // Deliberately no auto-resume: returning to the app shows the saved,
        // paused state; playback restarts only when the user taps Play.
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        _isInPipMode.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            pipTransitionRequested = false
        } else if (_browserPipActive.value) {
            _browserPipActive.value = false
            pipTransitionRequested = false
        } else if (!(playerViewModel.engine.isBackgroundPlayActive.value)) {
            pipTransitionRequested = false
            // Leaving PiP happens two ways: expanding back to the app (activity
            // still started) or closing the window (already stopped). Only a
            // closed window ends the video; expanding previously stopped the
            // player too, leaving a frozen screen that ignored Play.
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                playerViewModel.stopForNavigation()
            }
        }
        // Tapping the PiP window's own close/"cancel" control finishes the
        // activity, which triggers onStop() above and pauses playback there
        // if the user hasn't opted into background audio. Nothing further
        // needed here beyond keeping the mode flag in sync.
    }
}
