package com.example.browser.gecko

import android.app.Application
import android.content.Context
import android.content.pm.ActivityInfo
import com.example.data.PlayerPreferencesRepository
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.content.ContextWrapper
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.auth.GoogleAccountViewModel
import com.example.downloads.BrowserDownloads
import com.example.model.StreamUrlClassifier
import com.example.model.StreamUrlKind
import com.example.player.WebVideoHeaders
import com.example.ui.WebVideoHandoff
import com.example.ui.components.BrowserPageSkeleton
import com.example.ui.components.BrowserSiteSkeleton
import com.example.ui.components.GoogleAccountDialog
import com.example.ui.screens.BrowserDownloadsPanel
import com.example.ui.screens.BrowserLoadingPolicy
import com.example.ui.screens.BrowserNavigationHost
import com.example.ui.screens.BrowserPlaceholderLayout
import com.example.ui.screens.BrowserSearchProvider
import com.example.ui.screens.BrowserTabBackPolicy
import com.example.ui.screens.GeckoBrowserArguments
import com.example.ui.screens.HiBrowserFilterEngine
import com.example.ui.screens.HiBrowserHome
import com.example.ui.screens.HiBrowserStore
import com.example.ui.screens.HiBrowserToolbar
import com.example.ui.screens.normalizeBrowserInput
import com.example.ui.theme.AppAlertDialog as AlertDialog
import com.example.ui.theme.LocalHiPalette

/** Application-only owner; Activities and result registries are rebound, never retained. */
internal class GeckoBrowserOwner(private val application: Application) : ViewModel() {
    val store = HiBrowserStore(application)
    private var owned: GeckoBrowserServices? = null
    var failed by mutableStateOf(false)
        private set
    /** False while the next [acquire] has the browser engine to start. */
    val started: Boolean get() = owned != null || failed
    fun acquire(): GeckoBrowserServices? {
        if (failed) return null
        owned?.let { return it }
        return try {
            lateinit var services: GeckoBrowserServices
            services = GeckoBrowserServices(application, null, store, onCloseRequested = { id -> services.coordinator.closeTab(id) })
            owned = services
            services
        } catch (_: Exception) { failed = true; null }
          catch (_: LinkageError) { failed = true; null }
    }
    fun release() { val services = owned; owned = null; failed = false; services?.close() }
    override fun onCleared() {
        if (Looper.myLooper() == Looper.getMainLooper()) release()
        else Handler(Looper.getMainLooper()).post { release() }
    }
}

private fun Context.browserActivity(): ComponentActivity? {
    var current = this
    val seen = java.util.IdentityHashMap<Context, Boolean>()
    while (seen.put(current, true) == null) {
        if (current is ComponentActivity) return current
        current = (current as? ContextWrapper)?.baseContext ?: return null
    }
    return null
}

@Composable
internal fun GeckoBrowserEntry(arguments: GeckoBrowserArguments) {
    val context = LocalContext.current
    val activity = context.browserActivity()
    if (activity == null) { BrowserUnavailable(arguments.onBack); return }
    val application = context.applicationContext as Application
    val factory = remember(application) { object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = GeckoBrowserOwner(application) as T
    } }
    val owner: GeckoBrowserOwner = viewModel(viewModelStoreOwner = activity, factory = factory)
    // Starting the engine holds the screen still for a moment. The start page is drawn first, and
    // the engine waits for the tab to finish sliding in, so opening the browser never looks stuck.
    var starting by remember(owner) { mutableStateOf(!owner.started) }
    var openFirst by remember(owner) { mutableStateOf<String?>(null) }
    // Text in the address bar while it is being typed in, "" when only tapped. Kept in memory only.
    val typing = remember(owner) { arrayOf<String?>(null) }
    var typedSoFar by remember(owner) { mutableStateOf<String?>(null) }
    if (starting) {
        GeckoBrowserStarting(arguments, owner.store, onVisit = { openFirst = it }, onTyping = { typing[0] = it })
        LaunchedEffect(owner) {
            // A link from another app opens the browser without the slide: one drawn frame is enough.
            if (arguments.externalUrl == null) kotlinx.coroutines.delay(TAB_SLIDE_MILLIS)
            else repeat(2) { androidx.compose.runtime.withFrameNanos {} }
            typedSoFar = typing[0]
            starting = false
        }
        return
    }
    val services = owner.acquire()
    if (services == null) { BrowserUnavailable { owner.release(); arguments.onBack() }; return }
    val coordinator = services.coordinator
    val latest by rememberUpdatedState(arguments)
    val downloads by BrowserDownloads.downloads.collectAsStateWithLifecycle()
    var provider by remember(owner) { mutableStateOf(BrowserSearchProvider.entries.firstOrNull { it.name == owner.store.searchProviderName } ?: BrowserSearchProvider.GOOGLE) }
    fun chooseSearchEngine(index: Int) {
        val chosen = BrowserSearchProvider.entries.getOrNull(index) ?: return
        provider = chosen
        owner.store.searchProviderName = chosen.name
    }
    var showSettings by remember { mutableStateOf(false) }
    var voiceUnavailable by remember { mutableStateOf(false) }
    val accountModel: GoogleAccountViewModel = viewModel(viewModelStoreOwner = activity)
    var showAccount by remember { mutableStateOf(false) }
    val accountHooks = remember(accountModel) {
        GeckoAccountHooks(signedIn = { accountModel.profile.value != null }, openAccount = { showAccount = true }, photoUrl = { accountModel.profile.value?.photoUrl })
    }
    val snapshot = coordinator.activeSnapshot
    val fullscreen = snapshot.fullscreen
    val activeSession = (coordinator.controller.activeSession() as? GeckoManagedTab)?.engine?.session
    // Extensions act on the selected tab (popups, buttons, tabs.query); tell Gecko which it is.
    LaunchedEffect(activeSession, snapshot.url, snapshot.loading) { GeckoAddons.setActiveTab(activeSession) }
    var mini by remember(activeSession, snapshot.url) { mutableStateOf(false) }
    // Back on a playing video keeps it playing in a floating window and opens the page before it
    // in a new tab. Each session's pages are remembered in memory only, to find that page and the
    // ones before it. Home gives a tab a new session, so pages from before it don't count.
    var floating by remember { mutableStateOf<GeckoManagedTab?>(null) }
    val trails = remember { java.util.WeakHashMap<org.mozilla.geckoview.GeckoSession, MutableList<Pair<String, Boolean>>>() }
    LaunchedEffect(activeSession, snapshot.url, snapshot.videoPlaying) {
        val url = snapshot.url
        if (url.isBlank() || activeSession == null) return@LaunchedEffect
        val trail = trails.getOrPut(activeSession) { mutableListOf() }
        // Going back removes the page that was left.
        if (trail.size > 1 && trail[trail.lastIndex - 1].first == url) trail.removeAt(trail.lastIndex)
        else if (trail.lastOrNull()?.first != url) { trail.add(url to false); if (trail.size > 20) trail.removeAt(0) }
        if (snapshot.videoPlaying) trail[trail.lastIndex] = url to true
    }
    fun closeFloating(tab: GeckoManagedTab) {
        if (floating === tab) floating = null
        GeckoFeatureBridge.mediaCommand(tab.engine.session, "media-pause")
        // The video's own tab goes with its window; the page before it is open in the new tab.
        if (coordinator.tabs.any { it.id == tab.tab.id } && coordinator.activeId != tab.tab.id) coordinator.closeTab(tab.tab.id)
    }
    fun floatVideo(): Boolean {
        val tab = coordinator.controller.activeSession() as? GeckoManagedTab ?: return false
        val trail = trails[tab.engine.session].orEmpty()
        val current = coordinator.activeSnapshot.url
        // Earlier pages that were not themselves videos, so the new tab doesn't start one.
        val pages = coordinator.inheritedPages + trail.dropLast(1).filter { (url, video) -> !video && url != current }.map { it.first }
        val opener = coordinator.openerOfPage
        floating?.let { old -> closeFloating(old) }
        // A video a page opened in its own tab: the page before it is still open in the other one.
        if (pages.isEmpty() && opener != null && coordinator.select(opener)) { floating = tab; return true }
        if (!coordinator.openBehindVideo(tab.tab.privateTab, pages)) return false
        floating = tab
        return true
    }
    DisposableEffect(activeSession, snapshot.url) {
        onDispose { activeSession?.let { GeckoFeatureBridge.mediaCommand(it, "mini-exit") } }
    }
    // The floating window goes with the browser; its tab stays, showing its normal page again.
    DisposableEffect(Unit) {
        onDispose { floating?.let { GeckoFeatureBridge.mediaCommand(it.engine.session, "float-exit") } }
    }
    val backgroundEnabled by remember(application) {
        PlayerPreferencesRepository(application).settingsFlow.map { it.backgroundPlayEnabled }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = false)
    DisposableEffect(activeSession, backgroundEnabled, snapshot.privateTab) {
        val binding = if (activeSession != null && backgroundEnabled && !snapshot.privateTab)
            BrowserMediaControls(application, activeSession) else null
        onDispose { binding?.close() }
    }
    // Leaving the app while this tab's video plays can open picture-in-picture (MainActivity).
    DisposableEffect(activeSession, snapshot.videoPlaying) {
        val session = activeSession
        com.example.ui.BrowserVideoPlayback.playing = session != null && snapshot.videoPlaying
        com.example.ui.BrowserVideoPlayback.togglePlayback = session?.let { { GeckoFeatureBridge.mediaCommand(it, "media-toggle") } }
        onDispose { com.example.ui.BrowserVideoPlayback.clear() }
    }
    DisposableEffect(activeSession, arguments.isInPictureInPicture) {
        val pip = arguments.isInPictureInPicture
        if (pip && activeSession != null) GeckoFeatureBridge.mediaCommand(activeSession, "pip-enter")
        onDispose { if (pip && activeSession != null) GeckoFeatureBridge.mediaCommand(activeSession, "pip-exit") }
    }
    LaunchedEffect(coordinator.activeId, coordinator.revision) {
        val tab = floating ?: return@LaunchedEffect
        if (tab.tab.id == coordinator.activeId) {
            floating = null
            GeckoFeatureBridge.mediaCommand(tab.engine.session, "float-exit")
        } else if (coordinator.tabs.none { it.id == tab.tab.id }) floating = null
    }
    fun navigate(raw: String) {
        val url = normalizeBrowserInput(raw, provider) ?: return
        val media = StreamUrlClassifier.classify(url)
        if (!com.example.ui.screens.isHiBrowserYoutube(url) && media.isPlayableInHiPlayer && !media.requiresWebResolution) latest.onPlayDirectMedia(url)
        else { services.secureRouting.leaveTab(coordinator.activeId); coordinator.load(url) }
    }
    /** Opens a video started on the open page in HiOne's player; false leaves it to the website. */
    fun playInHiOne(video: GeckoWebVideo): Boolean {
        val page = coordinator.activeSnapshot
        val play = latest.onPlayBrowserVideo ?: return false
        // HiOne remembers what it played, so a private tab's video stays in that tab.
        if (page.privateTab || latest.isInPictureInPicture || showSettings || showAccount || !WebVideoHandoff.allows(video.page)) return false
        val site = android.net.Uri.parse(page.url).host
        val source = video.playable { HiBrowserFilterEngine.shouldBlock(android.net.Uri.parse(it), true, site, mainFrame = false) } ?: return false
        val url = source.normalizedUrl ?: return false
        WebVideoHeaders.set(video.page, video.servers + url, video.userAgent, stream = source.kind != StreamUrlKind.PROGRESSIVE)
        WebVideoHandoff.begin(url, video.page, video.positionMs)
        // After the page has its answer and paused the video.
        Handler(Looper.getMainLooper()).post { play(url, source.mimeType, page.title.takeIf { it.isNotBlank() }) }
        return true
    }
    DisposableEffect(activeSession) {
        val handler = { session: org.mozilla.geckoview.GeckoSession, video: GeckoWebVideo -> session === activeSession && playInHiOne(video) }
        GeckoFeatureBridge.onWebVideo = handler
        onDispose { if (GeckoFeatureBridge.onWebVideo === handler) GeckoFeatureBridge.onWebVideo = null }
    }
    // Back from HiOne's player. A video it could not play goes on where it was, on its page.
    LaunchedEffect(Unit) {
        if (WebVideoHandoff.returnToPage()) activeSession?.let { GeckoFeatureBridge.mediaCommand(it, "video-return") }
    }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(::navigate)
    }
    DisposableEffect(services, activity) {
        val registry = activity.activityResultRegistry
        services.bind(activity, registry)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> coordinator.controller.setHostActive(true)
                Lifecycle.Event.ON_STOP -> coordinator.controller.setHostActive(latest.isInPictureInPicture)
                else -> Unit
            }
        }
        activity.lifecycle.addObserver(observer)
        coordinator.controller.setHostActive(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || latest.isInPictureInPicture)
        onDispose { activity.lifecycle.removeObserver(observer); coordinator.controller.setHostActive(false); services.unbind(registry) }
    }
    LaunchedEffect(arguments.isInPictureInPicture) { coordinator.controller.setHostActive(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || arguments.isInPictureInPicture) }
    // The controller only keeps its selected tab active; the floating tab follows the app too.
    DisposableEffect(floating, activity) {
        val tab = floating
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> tab?.engine?.setHostActive(true)
                Lifecycle.Event.ON_STOP -> tab?.engine?.setHostActive(activity.isInPictureInPictureMode)
                else -> Unit
            }
        }
        if (tab != null) activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(floating, arguments.isInPictureInPicture) {
        floating?.engine?.setHostActive(activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || arguments.isInPictureInPicture)
    }
    DisposableEffect(fullscreen, activity) {
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (fullscreen) controller.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { if (fullscreen) controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
    // A vertical video stays upright in fullscreen; others turn sideways. The page reports the
    // shape just after fullscreen starts, so wait briefly for it rather than rotate twice.
    val portraitVideo = GeckoFeatureBridge.fullscreenPortrait(activeSession)
    var shapeWaitOver by remember(fullscreen) { mutableStateOf(false) }
    LaunchedEffect(fullscreen) { if (fullscreen) { kotlinx.coroutines.delay(400); shapeWaitOver = true } }
    val fullscreenOrientation = when {
        !fullscreen -> null
        portraitVideo == true -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        portraitVideo == false || shapeWaitOver -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else -> null
    }
    DisposableEffect(fullscreenOrientation, activity) {
        val previous = activity.requestedOrientation
        if (fullscreenOrientation != null) activity.requestedOrientation = fullscreenOrientation
        onDispose { if (fullscreenOrientation != null) activity.requestedOrientation = previous }
    }
    LaunchedEffect(openFirst) { openFirst?.let { openFirst = null; navigate(it) } }
    // Used once: the address bar must not open again when the browser returns from picture-in-picture.
    LaunchedEffect(typedSoFar) { typedSoFar = null }
    LaunchedEffect(arguments.externalUrl) { arguments.externalUrl?.let { navigate(it); latest.onExternalUrlConsumed() } }
    BackHandler {
        val activeId = coordinator.activeId
        val snapshot = coordinator.activeSnapshot
        if (coordinator.canGoBack) {
            coordinator.back()
            return@BackHandler
        }
        when (BrowserTabBackPolicy.backAction(
            showingHome = snapshot.url.isBlank() && services.secureRouting.route(activeId) == null,
            canGoBack = coordinator.canGoBack,
        )) {
            BrowserTabBackPolicy.BackAction.PAGE_HISTORY -> coordinator.back()
            BrowserTabBackPolicy.BackAction.HOME -> {
                services.secureRouting.leaveTab(activeId)
                coordinator.home()
            }
            BrowserTabBackPolicy.BackAction.EXIT_BROWSER -> {
                // Leaving takes the floating window away, so its video doesn't play on unseen.
                if (!backgroundEnabled) floating?.let { GeckoFeatureBridge.mediaCommand(it.engine.session, "media-pause") }
                latest.onBack()
            }
        }
    }
    BrowserNavigationHost(modifier = arguments.modifier.fillMaxSize(), enabled = !fullscreen && !arguments.isInPictureInPicture, navigation = arguments.appNavigation,
        revealButtonBottom = { GeckoArrowRow.bottom }) {
        Box(Modifier.fillMaxSize().then(if (fullscreen || arguments.isInPictureInPicture) Modifier else Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)))) {
            GeckoBrowserChrome(
                coordinator = coordinator, store = owner.store,
                providerNames = BrowserSearchProvider.entries.map { it.displayName }, selectedProvider = provider.displayName,
                onProviderSelect = ::chooseSearchEngine,
                normalizeAddress = { normalizeBrowserInput(it, provider) },
                searchUrl = { provider.searchUrl(it) }, typedSoFar = typedSoFar,
                onVoiceSearch = {
                    try { voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)) }
                    catch (_: Exception) { voiceUnavailable = true }
                },
                onSettings = { showSettings = true }, onExit = { owner.release(); latest.onBack() },
                onNavigate = ::navigate, onVideoBack = {
                    // Fullscreen Back only leaves fullscreen. Otherwise the video keeps playing in a
                    // floating window while the page before it opens. With no room for another tab,
                    // other sites shrink the video in place; YouTube, with its own player, goes back.
                    if (mini || activeSession == null || fullscreen) false
                    else if (floatVideo()) true
                    else if (com.example.ui.screens.isHiBrowserYoutube(coordinator.activeSnapshot.url)) false
                    else {
                        mini = GeckoFeatureBridge.mediaCommand(activeSession, "mini-enter")
                        mini
                    }
                },
                downloadsContent = { query -> BrowserDownloadsPanel(downloads, query,
                    onPlay = { id -> BrowserDownloads.playInPlayer(context, id, latest.onPlayDirectMedia) },
                    onCancelGecko = services::cancelDownload,
                    onPauseGecko = services::pauseDownload,
                    onResumeGecko = services::resumeDownload,
                    onPlayFile = latest.onPlayDirectMedia,
                    onOpenFolder = latest.onOpenFolder) },
                appNavigation = arguments.appNavigation, services = services,
                account = accountHooks,
                openDownloads = arguments.openDownloads, onDownloadsConsumed = arguments.onDownloadsConsumed,
            )
            floating?.let { tab ->
                androidx.compose.runtime.key(tab) {
                    GeckoFloatingVideo(
                        tab = tab,
                        playing = coordinator.snapshots[tab.tab.id]?.videoPlaying == true,
                        onExpand = { coordinator.select(tab.tab.id) },
                        onClose = { closeFloating(tab) },
                        // Just above the bottom arrows, following them as the toolbar moves.
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomEnd).padding(end = 12.dp)
                            .offset { androidx.compose.ui.unit.IntOffset(0, -(GeckoArrowRow.bottom + 56.dp).roundToPx()) },
                    )
                }
            }
            if (mini && !arguments.isInPictureInPicture) TextButton(onClick = {
                activeSession?.let { GeckoFeatureBridge.mediaCommand(it, "mini-exit") }
                mini = false
            }) { Text("Expand video") }
        }
    }
    if (showSettings) GeckoSettingsPanel(
        services, owner.store,
        searchEngines = BrowserSearchProvider.entries.map { it.displayName }, searchEngine = provider.displayName,
        onSearchEngine = ::chooseSearchEngine,
        onAccount = { showAccount = true },
        onDismiss = { showSettings = false },
    )
    if (showAccount) GoogleAccountDialog(
        onDismiss = { showAccount = false },
        onPlayDriveMedia = { video -> showAccount = false; latest.onPlayAccountMedia(video) },
        model = accountModel,
    )
    if (voiceUnavailable) AlertDialog(onDismissRequest = { voiceUnavailable = false }, title = { Text("Voice search unavailable") },
        text = { Text("Type your search in the address bar instead.") }, confirmButton = { TextButton(onClick = { voiceUnavailable = false }) { Text("OK") } })
}

/** How long the app takes to slide to a newly chosen tab (MainActivity's main_tab_transition). */
private const val TAB_SLIDE_MILLIS = 240L

/** The browser as it will look once the engine is running, drawn from saved data alone. */
@Composable
private fun GeckoBrowserStarting(arguments: GeckoBrowserArguments, store: HiBrowserStore, onVisit: (String) -> Unit,
    onTyping: (String?) -> Unit) {
    val tabs = remember(store) { store.savedTabs() }
    val lastTab = remember(store) { tabs.firstOrNull { it.id == store.savedActiveTabId }?.takeUnless { store.openStartPage } }
    val url = remember(lastTab, arguments.externalUrl) { arguments.externalUrl ?: GeckoTabPersistence.safeUrl(lastTab?.url.orEmpty()) }
    BrowserNavigationHost(modifier = arguments.modifier.fillMaxSize(), navigation = arguments.appNavigation,
        revealButtonBottom = { GeckoArrowRow.bottom }) {
        Box(Modifier.fillMaxSize().background(LocalHiPalette.current.background)
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))) {
            if (url.isBlank()) HiBrowserHome(
                isPrivate = false,
                shortcuts = remember(store) { store.shortcuts().map { it.title to it.url } },
                bookmarks = remember(store) { store.bookmarks().map { it.title to it.url } },
                onVisit = onVisit, onAddShortcut = { _, _ -> }, onRemoveShortcut = {},
                bottomInset = 116.dp,
                extensions = { GeckoExtensionsHomeSection() },
                frequentSites = remember(store) { store.frequentSites() },
            ) else {
                val layout = BrowserLoadingPolicy.placeholder(url, lastTab?.desktop == true)
                if (layout == BrowserPlaceholderLayout.NONE) BrowserPageSkeleton() else BrowserSiteSkeleton(layout)
            }
            HiBrowserToolbar(
                address = url, onAddressChange = onTyping, onFocusChange = { onTyping(if (it) "" else null) }, onSubmit = onVisit,
                isPrivate = false, isSecure = false, isLoading = url.isNotBlank(), showReload = url.isNotBlank(),
                tabCount = tabs.size.coerceAtLeast(1),
                providers = emptyList(),
                selectedProvider = (BrowserSearchProvider.entries.firstOrNull { it.name == store.searchProviderName }
                    ?: BrowserSearchProvider.GOOGLE).displayName,
                onProviderSelect = {}, onHome = {}, onVoiceSearch = {}, onReloadOrStop = {}, onShowTabs = {}, onMenu = {},
                modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
                onDownloads = {},
                extensionsButton = { GeckoExtensionsToolbarButton() },
            )
        }
    }
}

@Composable
private fun BrowserUnavailable(onBack: () -> Unit) {
    AlertDialog(onDismissRequest = onBack, title = { Text("HiBrowser could not start") },
        text = { Text("Close HiBrowser and reopen it to retry GeckoView.") },
        confirmButton = { TextButton(onClick = onBack) { Text("Back") } })
}
