package com.example.browser.gecko
import androidx.compose.material.icons.filled.Download; import androidx.compose.material.icons.filled.Delete

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.example.ui.screens.BrowserClearDataDialog
import com.example.ui.screens.HiBrowserLibrary
import com.example.ui.screens.HiBrowserMenuSheet
import com.example.ui.screens.HiBrowserTools
import com.example.ui.screens.HiLibrarySection
import com.example.ui.screens.HiMenuAction
import com.example.ui.screens.HiBrowserEntry
import com.example.ui.screens.HiBrowserStore
import org.mozilla.geckoview.GeckoView

/** Experimental menu/library wiring. Platform actions remain the host's responsibility. */
@Composable
internal fun GeckoBrowserChrome(
    coordinator: GeckoBrowserCoordinator<GeckoView>,
    store: HiBrowserStore,
    providerNames: List<String>,
    selectedProvider: String,
    onProviderSelect: (Int) -> Unit,
    normalizeAddress: (String) -> String?,
    onVoiceSearch: () -> Unit,
    onSettings: () -> Unit,
    onExit: () -> Unit,
    onNavigate: ((String) -> Unit)? = null,
    downloadsContent: @Composable (String) -> Unit,
    appNavigation: @Composable () -> Unit = {},
    permissionUi: GeckoPermissionUi? = null,
    services: GeckoBrowserServices? = null,
    modifier: Modifier = Modifier,
    onVideoBack: (() -> Boolean)? = null,
    pageContent: @Composable (GeckoTabController<GeckoView>) -> Unit = { GeckoBrowserSurface(it) }, account: GeckoAccountHooks? = null, searchUrl: ((String) -> String)? = null, typedSoFar: String? = null,
) = GeckoPrivateTheme(coordinator.tabs.firstOrNull { it.id == coordinator.activeId }?.privateTab == true) {
    val context = LocalContext.current
    var showMenu by remember { mutableStateOf(false) }
    var showClearData by remember { mutableStateOf(false) }
    var librarySection by remember { mutableStateOf<HiLibrarySection?>(null) }
    var libraryRevision by remember { mutableIntStateOf(0) }
    var clearing by remember { mutableStateOf(false) }
    var clearFailed by remember { mutableStateOf(false) }
    var qrNotice by remember { mutableStateOf<String?>(null) }
    var shareFailed by remember { mutableStateOf(false) }
    var bookmarkEntries by remember(store) { mutableStateOf(store.bookmarks()) }
    @Suppress("UNUSED_VARIABLE") val coordinatorRevision = coordinator.revision
    val current = coordinator.activeSnapshot
    val find = remember(coordinator) { GeckoFindController(coordinator.controller::find, coordinator.controller::clearFind) }
    DisposableEffect(find) { onDispose { find.close() } }
    LaunchedEffect(coordinator.activeId, current.url, current.loading) { find.pageChanged(coordinator.activeId, current.url, current.loading) }
    val onPage = current.url.isNotBlank() && services?.secureRouting?.route(coordinator.activeId) == null
    val bookmarkUrl = if (onPage) GeckoTabPersistence.safeUrl(current.url) else ""
    val saved = bookmarkUrl.isNotEmpty() && bookmarkEntries.any { it.url == bookmarkUrl }
    fun addBookmark(entry: HiBrowserEntry) {
        store.addBookmark(entry)
        // SharedPreferences.apply() is intentionally asynchronous. Update the
        // observable list from the user action instead of immediately reading
        // storage back and briefly restoring stale data.
        bookmarkEntries = listOf(entry) + bookmarkEntries.filterNot { it.url == entry.url }
        libraryRevision++
    }
    fun removeBookmark(url: String) {
        store.removeBookmark(url)
        bookmarkEntries = bookmarkEntries.filterNot { it.url == url }
        libraryRevision++
    }

    GeckoBrowserShell(
        coordinator = coordinator, store = store, providerNames = providerNames,
        selectedProvider = selectedProvider, onProviderSelect = onProviderSelect,
        normalizeAddress = normalizeAddress, onVoiceSearch = onVoiceSearch, onNavigate = onNavigate,
        onMenu = { showMenu = true }, onDownloads = { librarySection = HiLibrarySection.DOWNLOADS },
        find = find, modifier = modifier, onVideoBack = onVideoBack,
        permissionUi = services?.permissions ?: permissionUi,
        historyRevision = libraryRevision,
        bookmarks = bookmarkEntries.map { it.title to it.url },
        secureRouting = services?.secureRouting, pageContent = pageContent,
        searchUrl = searchUrl, predict = com.example.ui.screens.BrowserPredictions::fetch, typedSoFar = typedSoFar,
    )
    if (services != null) {
        LaunchedEffect(coordinator.revision) { services.secureRouting.prune(coordinator.tabs.map { it.id }.toSet()) }
        LaunchedEffect(coordinator.activeId, current.url, current.loading) { services.contextActions.dismiss() }
        GeckoSecureRoutingDialogs(services.secureRouting, coordinator.activeId)
        GeckoContextActionsDialog(services.contextActions, coordinator.activeId)
        GeckoDownloadUi(services.downloads)
        LaunchedEffect(coordinator.activeId, current.url) { services.cancelStalePopupReview() }
        services.popupReview?.let { review ->
            androidx.compose.material3.Snackbar(
                action = {
                    if (GeckoFeatureBridge.validWebUrl(review.target)) androidx.compose.material3.TextButton(
                        onClick = { services.resolvePopupReview(true) }
                    ) { androidx.compose.material3.Text("Allow") }
                }
            ) { androidx.compose.material3.Text(review.reason + " · " + android.net.Uri.parse(review.target).host.orEmpty()) }
        }
        services.downloadNotice?.takeIf { services.downloads.state !is GeckoDownloadState.Offer && services.downloads.state !is GeckoDownloadState.Finished }?.let { notice ->
            com.example.ui.theme.AppAlertDialog(
                onDismissRequest = services::dismissDownloadNotice,
                title = { androidx.compose.material3.Text("Download unavailable") },
                text = { androidx.compose.material3.Text(notice) },
                confirmButton = { androidx.compose.material3.TextButton(onClick = services::dismissDownloadNotice) { androidx.compose.material3.Text("OK") } },
            )
        }
    }
    if (services != null) {
        val fontScale = LocalConfiguration.current.fontScale
        val appDark = (LocalAppPalette.current ?: com.example.ui.theme.LocalHiPalette.current).isDark
        LaunchedEffect(services.settings, fontScale, appDark) {
            services.settings.applySystemScale(fontScale, appDark)
        }
        LaunchedEffect(services.clearData.state) {
            if (services.clearData.state == GeckoClearDataState.COMPLETE || services.clearData.state == GeckoClearDataState.FAILED) libraryRevision++
        }
        if (showClearData) BrowserClearDataDialog(
            onConfirm = { history, cookies, cache ->
                showClearData = false
                services.clearData.clear(GeckoClearDataSelection(history, cookies, cache))
            },
            onDismiss = { showClearData = false },
        )
        when (services.clearData.state) {
            GeckoClearDataState.CLEARING -> com.example.ui.theme.AppAlertDialog(
                onDismissRequest = {},
                title = { androidx.compose.material3.Text("Clearing browsing data") },
                text = { androidx.compose.material3.LinearProgressIndicator() },
                confirmButton = {},
            )
            GeckoClearDataState.COMPLETE, GeckoClearDataState.FAILED -> com.example.ui.theme.AppAlertDialog(
                onDismissRequest = services.clearData::dismissResult,
                title = { androidx.compose.material3.Text(if (services.clearData.state == GeckoClearDataState.COMPLETE) "Clear request finished" else "Some data could not be cleared") },
                text = { androidx.compose.material3.Text(if (services.clearData.state == GeckoClearDataState.COMPLETE) "Open-tab history clearing was requested. Device-browser sign-ins are unchanged." else "Please try again. Some data may already have been cleared.") },
                confirmButton = { androidx.compose.material3.TextButton(onClick = services.clearData::dismissResult) { androidx.compose.material3.Text("OK") } },
            )
            GeckoClearDataState.IDLE -> Unit
        }
    }
    if (showMenu) {
        HiBrowserMenuSheet(
            tiles = listOf(
                HiMenuAction("Bookmarks", Icons.Default.Bookmark) { librarySection = HiLibrarySection.BOOKMARKS },
                HiMenuAction("Downloads", androidx.compose.material.icons.Icons.Default.Download) { librarySection = HiLibrarySection.DOWNLOADS },
                HiMenuAction("History", Icons.Default.History) { librarySection = HiLibrarySection.HISTORY },
            ),
            onSetDefaultBrowser = null,
            tools = listOf(
                HiMenuAction("Find in page", Icons.Default.FindInPage, enabled = onPage, disabledReason = "Open a website to search its text") { find.open(coordinator.activeId, current.url) },
                // Opens Android's share sheet straight away (no extra link dialog).
                HiMenuAction("Share page", Icons.Default.Share, enabled = bookmarkUrl.isNotEmpty(), disabledReason = "Open a website to share it") {
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, bookmarkUrl)
                        .apply { current.title.takeIf { it.isNotBlank() }?.let { putExtra(android.content.Intent.EXTRA_SUBJECT, it) } }
                    shareFailed = runCatching { context.startActivity(android.content.Intent.createChooser(send, "Share page")) }.isFailure
                },
                HiMenuAction("Scan QR code", Icons.Default.QrCodeScanner) {
                    showMenu = false
                    HiBrowserTools.scanQrCode(
                        context,
                        onResult = { value ->
                            val url = normalizeAddress(value)
                            if (url == null) qrNotice = "That QR code doesn't contain a supported page or search."
                            else { services?.secureRouting?.leaveTab(coordinator.activeId); coordinator.load(url) }
                        },
                        onError = { qrNotice = it },
                    )
                },
                HiMenuAction("Desktop site", Icons.Default.DesktopWindows,
                    enabled = services?.secureRouting?.route(coordinator.activeId) == null, checked = coordinator.desktopMode()) {
                    coordinator.setDesktop(!coordinator.desktopMode())
                    if (onPage) coordinator.reload()
                },
            ),
            rows = listOf(
                *if (account != null) arrayOf(HiMenuAction(if (account.signedIn()) "HiOne account · signed in" else "Sign in to HiOne with Google", Icons.Default.AccountCircle, imageUrl = account.photoUrl()) { account.openAccount() }) else emptyArray(),
                HiMenuAction("New private tab", Icons.Default.VisibilityOff) { coordinator.open(true) },
                HiMenuAction("Settings", Icons.Default.Settings) { onSettings() },
                *if (services != null) arrayOf(HiMenuAction("Clear browsing data", Icons.Default.Delete) { showClearData = true }) else emptyArray(),
            ),
            bottomRow = listOf(
                HiMenuAction("Back", Icons.Default.ArrowBack, enabled = coordinator.canGoBack, disabledReason = "No earlier page in this tab") { coordinator.back() },
                HiMenuAction("Forward", Icons.Default.ArrowForward, enabled = coordinator.canGoForward, disabledReason = "No later page in this tab") { coordinator.forward() },
                HiMenuAction(if (saved) "Remove bookmark" else "Add bookmark", if (saved) Icons.Default.Star else Icons.Default.StarBorder, enabled = bookmarkUrl.isNotEmpty(), checked = saved, disabledReason = "Open a website to bookmark it") {
                    if (saved) removeBookmark(bookmarkUrl)
                    else addBookmark(HiBrowserEntry(current.title.ifBlank { bookmarkUrl }, bookmarkUrl))
                },
                HiMenuAction("Exit browser", Icons.Default.PowerSettingsNew) { onExit() },
                HiMenuAction("Reload", Icons.Default.Refresh, enabled = onPage, disabledReason = "Open a website to reload it") { coordinator.reload() },
            ),
            onDismiss = { showMenu = false },
        )
    }
    librarySection?.let { section ->
        val bookmarks = bookmarkEntries.map { it.title to it.url }
        val history = remember(libraryRevision) { store.history().map { it.title to it.url } }
        HiBrowserLibrary(
            initialSection = section, appNavigation = appNavigation, bookmarks = bookmarks, history = history,
            onOpen = { url -> if (onNavigate != null) onNavigate(url) else coordinator.load(url); librarySection = null },
            onRemove = { from, url ->
                if (from == HiLibrarySection.BOOKMARKS) {
                    removeBookmark(url)
                } else {
                    coordinator.removeHistory(url) { success -> clearFailed = !success; libraryRevision++ }
                }
            },
            onClearHistory = {
                if (!clearing) {
                    clearing = true
                    coordinator.clearHistory { success -> clearing = false; clearFailed = !success; libraryRevision++ }
                }
            },
            downloadsContent = downloadsContent,
            onDismiss = { librarySection = null },
        )
    }
    if (clearFailed) com.example.ui.theme.AppAlertDialog(
        onDismissRequest = { clearFailed = false },
        title = { androidx.compose.material3.Text("Could not update history") },
        text = { androidx.compose.material3.Text("Please try again.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { clearFailed = false }) { androidx.compose.material3.Text("OK") } },
    )
    if (shareFailed) com.example.ui.theme.AppAlertDialog(
        onDismissRequest = { shareFailed = false },
        title = { androidx.compose.material3.Text("Couldn't share page") },
        text = { androidx.compose.material3.Text("No app is available to share this page.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { shareFailed = false }) { androidx.compose.material3.Text("OK") } },
    )
    qrNotice?.let { notice -> com.example.ui.theme.AppAlertDialog(
        onDismissRequest = { qrNotice = null },
        title = { androidx.compose.material3.Text("QR scanner") },
        text = { androidx.compose.material3.Text(notice) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { qrNotice = null }) { androidx.compose.material3.Text("OK") } },
    ) }
}
