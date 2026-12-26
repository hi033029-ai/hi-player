package com.example.browser.gecko

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import com.example.ui.theme.AppAlertDialog as AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.unit.dp
import com.example.ui.components.BrowserPageSkeleton
import com.example.ui.screens.BrowserFindBar
import com.example.ui.screens.BrowserPredictions
import com.example.ui.screens.BrowserQuickAnswer
import com.example.ui.screens.BrowserSuggestion
import com.example.ui.screens.BrowserSuggestions
import com.example.ui.screens.BrowserSuggestionsPanel
import com.example.ui.screens.HiBrowserHome
import com.example.ui.screens.HiBrowserTabCard
import com.example.ui.screens.HiBrowserTabSwitcher
import com.example.ui.screens.HiBrowserToolbar
import com.example.ui.screens.HiBrowserEntry
import com.example.ui.screens.HiBrowserStore
import com.example.ui.screens.HiMenuAction
import com.example.ui.screens.hiLeaveAddressBar
import com.example.ui.theme.LocalHiPalette
import org.mozilla.geckoview.GeckoView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Experimental browser chrome connected to Gecko. The host supplies search normalization,
 * the settings/menu and voice actions. Not a complete browser or a production entry point.
 */
@Composable
internal fun GeckoBrowserShell(
    coordinator: GeckoBrowserCoordinator<GeckoView>,
    store: HiBrowserStore,
    providerNames: List<String>,
    selectedProvider: String,
    onProviderSelect: (Int) -> Unit,
    normalizeAddress: (String) -> String?,
    onVoiceSearch: () -> Unit,
    onMenu: () -> Unit,
    onNavigate: ((String) -> Unit)? = null,
    onVideoBack: (() -> Boolean)? = null,
    onDownloads: (() -> Unit)? = null,
    find: GeckoFindController? = null,
    modifier: Modifier = Modifier,
    permissionUi: GeckoPermissionUi? = null,
    historyRevision: Int = 0,
    bookmarks: List<Pair<String, String>>? = null,
    secureRouting: GeckoSecureRouting? = null,
    /** The results page for some words, even when they look like an address. */
    searchUrl: ((String) -> String)? = null,
    /** Predicted searches for (search engine, typed words). Absent: only what is on this phone is suggested. */
    predict: (suspend (String, String) -> List<String>)? = null,
    /** What was in the address bar when the engine took over from the start page; null when nobody was typing. */
    typedSoFar: String? = null,
    pageContent: @Composable (GeckoTabController<GeckoView>) -> Unit = { GeckoBrowserSurface(it, Modifier.fillMaxSize()) },
) {
    // Observe tab structure and current snapshots independently.
    @Suppress("UNUSED_VARIABLE") val revision = coordinator.revision
    val activeId = coordinator.activeId
    val activeTab = coordinator.tabs.single { it.id == activeId }
    val snapshot = coordinator.activeSnapshot
    fun capturePage() = GeckoTabPreviews.capture(coordinator.controller, snapshot.url) { coordinator.snapshots[it]?.url }
    LaunchedEffect(activeId, snapshot.url, snapshot.loading, snapshot.awaitingFirstPaint) {
        // Some pages never finish loading; what they show is worth a picture as soon as it is drawn.
        if (!snapshot.awaitingFirstPaint && snapshot.error == null && !activeTab.privateTab) {
            kotlinx.coroutines.delay(350)
            capturePage()
            // Pages keep drawing (images, fonts) after load; refresh the tab card once more.
            kotlinx.coroutines.delay(2_000)
            capturePage()
        }
    }
    val secureUrl = secureRouting?.route(activeId)
    val home = snapshot.url.isBlank() && secureUrl == null
    var address by remember(activeId) { mutableStateOf(snapshot.url) }
    var focused by remember(activeId) { mutableStateOf(false) }
    var showTabs by remember { mutableStateOf(false) }
    var shortcutRevision by remember { mutableIntStateOf(0) }
    var history by remember { mutableStateOf(emptyList<HiBrowserEntry>()) }
    val focusManager = LocalFocusManager.current
    val shortcuts = remember(shortcutRevision) { store.shortcuts().map { it.title to it.url } }
    val displayedBookmarks = bookmarks ?: remember(historyRevision) {
        store.bookmarks().map { it.title to it.url }
    }
    val scrollChrome = coordinator.controller.scrollChrome
    var barHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val navBottomPx = WindowInsets.navigationBars.getBottom(density)
    var toolbarReveal by remember(activeId, snapshot.url) { mutableIntStateOf(0) }
    var toolbarIdle by remember(activeId, snapshot.url) { mutableStateOf(false) }
    val editing = focused || find?.visible == true
    LaunchedEffect(activeId, snapshot.url, editing, toolbarReveal) {
        toolbarIdle = false
        if (!editing) {
            kotlinx.coroutines.delay(3_000)
            toolbarIdle = true
        }
    }
    val manuallyRevealed = toolbarReveal > 0 && !toolbarIdle
    val showBrowserBar = home || secureUrl != null || editing || manuallyRevealed ||
        (!snapshot.videoPlaying && !toolbarIdle && !scrollChrome.hidden)
    val barHiddenFraction by animateFloatAsState(
        targetValue = if (showBrowserBar) 0f else 1f,
        animationSpec = tween(durationMillis = 220),
        label = "gecko-browser-bar",
    )
    LaunchedEffect(activeId, snapshot.url, secureUrl) { scrollChrome.show() }
    LaunchedEffect(snapshot.url, secureUrl, focused) { if (!focused) address = secureUrl ?: snapshot.url }
    LaunchedEffect(focused, activeTab.privateTab, historyRevision) {
        history = if (focused && !activeTab.privateTab) withContext(Dispatchers.IO) { store.history() } else emptyList()
    }
    BackHandler(enabled = find?.visible == true) { find?.dismiss() }
    BackHandler(enabled = find?.visible != true && secureUrl != null) { secureRouting?.leaveTab(activeId) }
    // Back: the page before this one, then the page that opened this tab, else the start page.
    // On a start page with nothing before it, the caller leaves the browser and the tabs stay open.
    BackHandler(enabled = find?.visible != true && secureUrl == null && (!home || coordinator.canGoBack)) {
        if (snapshot.videoPlaying && onVideoBack?.invoke() == true) return@BackHandler
        if (snapshot.fullscreen) coordinator.exitFullScreen() else coordinator.back()
    }

    // Editing is the topmost local state, before page history or browser exit.
    val besideAddress = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    fun stopTyping() {
        // The address bar isn't on screen while a video fills it.
        if (snapshot.fullscreen) focusManager.clearFocus(force = true)
        else hiLeaveAddressBar(inputMode, focusManager, besideAddress)
        focused = false
    }
    BackHandler(enabled = focused && find?.visible != true) { stopTyping() }

    fun navigate(text: String) {
        val url = normalizeAddress(text) ?: return
        stopTyping()
        address = url
        secureRouting?.leaveTab(activeId)
        if (onNavigate != null) onNavigate(url) else coordinator.load(url)
    }

    fun search(text: String) = navigate(searchUrl?.invoke(text) ?: text)

    // What the address bar suggests while it is being typed in. Private tabs suggest nothing.
    val suggesting = focused && !activeTab.privateTab
    val pageAddress = secureUrl ?: snapshot.url
    val typed = if (address == pageAddress) "" else address.trim()
    var addressFills by remember { mutableIntStateOf(0) }
    // The address bar was tapped before the engine was ready: typing goes on where it was.
    val addressFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (typedSoFar != null && !snapshot.fullscreen) {
            // The bar is built while it is measured, so it can't take the cursor before it has a size.
            snapshotFlow { barHeightPx }.first { it > 0 }
            addressFocus.requestFocus()
            if (typedSoFar.isNotEmpty()) { address = typedSoFar; addressFills++ }
        }
    }
    var predictions by remember(activeId) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(suggesting, typed, selectedProvider) {
        if (!suggesting || predict == null || !store.searchPredictions || !BrowserPredictions.mayAsk(typed, activeTab.privateTab)) {
            predictions = emptyList()
            return@LaunchedEffect
        }
        // Wait for a short pause in typing. The last predictions stay up until new ones arrive.
        kotlinx.coroutines.delay(150)
        predictions = predict(selectedProvider, typed)
    }
    val suggestions: List<BrowserSuggestion> = if (!suggesting) emptyList() else remember(typed, history, displayedBookmarks, predictions, revision) {
        BrowserSuggestions.build(
            typed,
            tabs = coordinator.tabs.filter { !it.privateTab && it.id != activeId }.mapNotNull { tab ->
                coordinator.snapshots[tab.id]?.let { BrowserSuggestions.OpenTab(tab.id, it.title, it.url) }
            },
            bookmarks = displayedBookmarks.map { HiBrowserEntry(it.first, it.second) },
            history = history, predictions = predictions,
        )
    }
    val haptics = LocalHapticFeedback.current
    fun swipeTab(direction: Int) {
        val group = coordinator.tabs.filter { it.privateTab == activeTab.privateTab }
        val next = group.getOrNull(group.indexOfFirst { it.id == activeId } + direction) ?: return
        capturePage()
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        coordinator.select(next.id)
    }
    val full = if (coordinator.tabs.size < GeckoTabRegistry.MAX_TABS) null
        else "${GeckoTabRegistry.MAX_TABS} tabs are open. Close one first."
    val reopenHere = home && !activeTab.privateTab
    val tabActions = listOf(
        HiMenuAction("New tab", Icons.Default.Add, enabled = full == null, disabledReason = full) { capturePage(); coordinator.open(false) },
        HiMenuAction("New private tab", Icons.Default.VisibilityOff, enabled = full == null, disabledReason = full) { capturePage(); coordinator.open(true) },
        HiMenuAction("Reopen closed tab", Icons.Default.History, enabled = coordinator.canReopenTab && (reopenHere || full == null),
            disabledReason = if (!coordinator.canReopenTab) "No tab was closed yet" else full) { coordinator.reopenTab(reopenHere) },
        HiMenuAction("Close this tab", Icons.Default.Close) { secureRouting?.leaveTab(activeId); coordinator.closeTab(activeId) },
    )

    // Extensions open websites (Mozilla's add-on site, links from their menus) in a
    // regular tab: the current one when it is an empty home page, else a new tab.
    val latestNavigate by androidx.compose.runtime.rememberUpdatedState(onNavigate)
    androidx.compose.runtime.DisposableEffect(coordinator) {
        val open: (String) -> Unit = open@{ url ->
            secureRouting?.leaveTab(coordinator.activeId)
            val current = coordinator.activeSnapshot.url
            if (current.isNotBlank() && current.substringBefore('#') != "about:blank") {
                if (runCatching { coordinator.open(false, fromPage = true) }.getOrDefault(false) != true) return@open
            }
            latestNavigate?.invoke(url) ?: coordinator.load(url)
        }
        GeckoAddons.openWebPage = open
        onDispose { if (GeckoAddons.openWebPage === open) GeckoAddons.openWebPage = null }
    }

    // An open extension tab shares the screen with the page (see GeckoExtensionSplit).
    GeckoExtensionSplit(modifier.fillMaxSize().background(LocalHiPalette.current.background)) { splitModifier ->
    Box(splitModifier.imePadding()) {
        if (secureUrl != null && secureRouting != null) {
            GeckoSecureSitePage(secureRouting, activeId) { coordinator.load(it) }
        } else if (home) {
            HiBrowserHome(
                isPrivate = activeTab.privateTab,
                shortcuts = shortcuts,
                bookmarks = displayedBookmarks,
                onVisit = ::navigate,
                onAddShortcut = { name, url ->
                    store.saveShortcuts(store.shortcuts() + HiBrowserEntry(name, url))
                    shortcutRevision++
                },
                onRemoveShortcut = { url ->
                    store.saveShortcuts(store.shortcuts().filterNot { it.url == url })
                    shortcutRevision++
                },
                bottomInset = with(density) { barHeightPx.toDp() }.coerceAtLeast(72.dp),
                extensions = { GeckoExtensionsHomeSection() },
                // Re-read each time the start page shows: visits are counted as pages finish loading.
                frequentSites = remember(home, activeId, shortcutRevision) { store.frequentSites() },
                onForgetFrequentSite = { store.forgetFrequentSite(it); shortcutRevision++ },
            )
        } else {
            pageContent(coordinator.controller)
            if (snapshot.awaitingFirstPaint && !snapshot.fullscreen) {
                val layout = com.example.ui.screens.BrowserLoadingPolicy.placeholder(snapshot.url, coordinator.desktopMode())
                if (layout == com.example.ui.screens.BrowserPlaceholderLayout.NONE) BrowserPageSkeleton()
                else com.example.ui.components.BrowserSiteSkeleton(layout)
            }
            if (!snapshot.fullscreen) androidx.compose.runtime.key(activeId) {
                val bottomOffset = with(density) { (barHeightPx * (1f - barHiddenFraction)).toDp() }
                BrowserLoadingBar(snapshot.progress / 100f, snapshot.loading,
                    Modifier.align(Alignment.BottomCenter).padding(bottom = bottomOffset))
            }
        }
        // The app tabs arrow (right) sits on the same line as this toolbar arrow (left).
        val arrowBottom = with(density) { (barHeightPx * (1f - barHiddenFraction)).toDp() } + 8.dp
        SideEffect { GeckoArrowRow.bottom = arrowBottom }
        if (!snapshot.fullscreen && !home && secureUrl == null && !editing) {
            val palette = LocalHiPalette.current
            val toolbarOffset = with(density) { (barHeightPx * (1f - barHiddenFraction)).toDp() }
            IconButton(
                onClick = { if (showBrowserBar) toolbarIdle = true else toolbarReveal++ },
                modifier = Modifier.align(Alignment.BottomStart)
                    .padding(start = 8.dp, bottom = toolbarOffset + 8.dp),
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = palette.surface,
                    contentColor = palette.textPrimary,
                ),
            ) {
                Icon(
                    if (showBrowserBar) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                    contentDescription = if (showBrowserBar) "Hide browser toolbar" else "Show browser toolbar",
                )
            }
        }
        if (suggesting && !snapshot.fullscreen) BrowserSuggestionsPanel(
            suggestions = suggestions, typed = typed, provider = selectedProvider,
            onOpen = ::navigate, onSearch = ::search,
            onTab = { stopTyping(); coordinator.select(it) },
            onFill = { address = it; addressFills++ },
            modifier = Modifier.fillMaxSize().padding(bottom = with(density) { barHeightPx.toDp() }),
        )
        if (!snapshot.fullscreen) Column(Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .graphicsLayer { translationY = barHiddenFraction * (barHeightPx + navBottomPx + 24.dp.toPx()) }
            .onSizeChanged { barHeightPx = it.height }) {
            if (find?.visible == true) BrowserFindBar(
                query = find.query, matchLabel = find.label,
                onQueryChange = find::changeQuery, onPrevious = { find.next(true) },
                onNext = { find.next(false) }, onClose = find::dismiss,
            )
            androidx.compose.runtime.key(activeId) { HiBrowserToolbar(
                address = address,
                onAddressChange = { address = it },
                onFocusChange = { focused = it },
                // A sum such as 2.5*4 has a dot but isn't a website.
                onSubmit = { if (BrowserQuickAnswer.solve(it) != null) search(it) else navigate(it) },
                isPrivate = activeTab.privateTab,
                isSecure = secureUrl == null && !home && snapshot.secure,
                isLoading = secureUrl == null && snapshot.loading,
                showReload = !home,
                tabCount = coordinator.tabs.size,
                providers = providerNames,
                selectedProvider = selectedProvider,
                onProviderSelect = onProviderSelect,
                onHome = { focusManager.clearFocus(force = true); secureRouting?.leaveTab(activeId); coordinator.home(); address = "" },
                onVoiceSearch = onVoiceSearch,
                onReloadOrStop = { if (secureUrl != null) secureRouting?.continueWebsite(activeId) else if (snapshot.loading) coordinator.stop() else coordinator.reload() },
                onShowTabs = { capturePage(); focusManager.clearFocus(force = true); showTabs = true },
                onMenu = { focusManager.clearFocus(force = true); onMenu() },
                onDownloads = onDownloads,
                extensionsButton = { GeckoExtensionsToolbarButton() },
                onSwipeTab = ::swipeTab, tabActions = tabActions, addressFills = addressFills, besideAddress = besideAddress,
                addressFocus = addressFocus,
            ) }
        }
    }
    }
    if (!home && secureUrl == null && snapshot.error != null) {
        fun leaveError() {
            if (coordinator.canGoBack) coordinator.back() else coordinator.home()
        }
        AlertDialog(
            onDismissRequest = ::leaveError,
            title = { Text(if (snapshot.error == GeckoPageError.SECURITY) "Connection not secure" else "Page didn't load") },
            text = {
                Text(
                    if (snapshot.error == GeckoPageError.SECURITY) {
                        "HiOne couldn't confirm this site's identity, so it didn't open the page. Go back, or try again later."
                    } else {
                        "Check the address and your internet connection, then try again."
                    },
                )
            },
            confirmButton = { TextButton(onClick = { coordinator.reload() }) { Text("Try again") } },
            dismissButton = { TextButton(onClick = ::leaveError) { Text(if (coordinator.canGoBack) "Back" else "Home") } },
        )
    }
    if (permissionUi != null) GeckoPermissionDialog(permissionUi)
    GeckoExtensionsHost()
    val previewContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(showTabs) {
        if (showTabs) com.example.ui.screens.WebPagePreviews.loadSaved(previewContext,
            coordinator.tabs.filterNot { it.privateTab }.mapNotNull { tab -> coordinator.snapshots[tab.id]?.let { tab.id to it.url } })
    }
    if (showTabs && permissionUi?.request == null) {
        HiBrowserTabSwitcher(
            tabs = coordinator.tabs.map { tab ->
                val state = coordinator.snapshots[tab.id] ?: GeckoTabSnapshot(tab.id, tab.privateTab)
                HiBrowserTabCard(tab.id, state.title, state.url, tab.privateTab, thumbnail = if (tab.privateTab) null else com.example.ui.screens.WebPagePreviews.forTab(tab.id, state.url))
            },
            activeTabId = activeId,
            startPrivate = activeTab.privateTab,
            onSelect = { coordinator.select(it); showTabs = false },
            onClose = { coordinator.closeTab(it) },
            onNewTab = { isPrivate -> if (coordinator.open(isPrivate)) showTabs = false },
            onCloseAll = { isPrivate ->
                coordinator.tabs.filter { it.privateTab == isPrivate }.map { it.id }.forEach { coordinator.closeTab(it) }
                showTabs = false
            },
            onDismiss = { showTabs = false },
        )
    }
}

/** Where the browser's bottom arrows sit, so the app tabs arrow lines up with the toolbar arrow. */
internal object GeckoArrowRow {
    var bottom by androidx.compose.runtime.mutableStateOf(88.dp)
}
