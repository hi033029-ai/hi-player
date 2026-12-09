@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.browser.gecko

import android.os.Handler
import android.os.Looper
import androidx.annotation.MainThread
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.AppAlertDialog as AlertDialog
import com.example.ui.theme.AppDialog as Dialog
import com.example.ui.theme.LocalHiPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import java.net.URI

/** Mozilla add-on links only: no Android dependencies, so navigation policy tests can use it. */
internal object GeckoAddonLinks {
    const val BROWSE_URL = "https://addons.mozilla.org/android/"

    /** The install address for a Mozilla add-on page link, package link or slug, else null. */
    fun packageUrl(input: String): String? {
        val value = input.trim()
        val slug = Regex("[a-zA-Z0-9_-]{1,150}")
        if (slug.matches(value)) return "https://addons.mozilla.org/api/v5/addons/addon/$value/"
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        if (!fromMozilla(uri)) return null
        if (isPackage(uri)) return uri.toASCIIString()
        val match = Regex("/(?:[A-Za-z-]+/)?(?:android|firefox)/addon/([a-zA-Z0-9_-]+)/?").matchEntire(uri.path.orEmpty())
        return match?.groupValues?.get(1)?.let { packageUrl(it) }
    }

    /** True for a signed add-on package on addons.mozilla.org, as its "Add to Firefox" button opens. */
    fun isPackageLink(url: String?): Boolean {
        val uri = runCatching { URI(url ?: return false) }.getOrNull() ?: return false
        return fromMozilla(uri) && isPackage(uri)
    }

    private fun fromMozilla(uri: URI) = uri.scheme == "https" && uri.host == "addons.mozilla.org" &&
        uri.userInfo == null && uri.port == -1

    private fun isPackage(uri: URI) = uri.path.orEmpty().let { it.startsWith("/firefox/downloads/") && it.endsWith(".xpi") }

    /** Set while the browser is running; the navigation policy hands add-on packages here. */
    @Volatile var onPackageLink: ((String) -> Unit)? = null
}

/**
 * Installed Firefox add-ons for the whole browser. The install prompt, the extension
 * popup/options page and the manager live here, so they work from any screen and
 * not only while settings are open.
 */
internal object GeckoAddons {
    class Prompt(val name: String, val details: String, internal val result: GeckoResult<WebExtension.PermissionPromptResponse>)
    /** An extension's own page (popup, settings or a page it opened), shown as a tab in the browser's extension panel. */
    class Page(val extensionId: String, val title: String, val session: GeckoSession)

    var extensions by mutableStateOf(emptyList<WebExtension>()); private set
    val actions = mutableStateMapOf<String, WebExtension.Action>()
    val icons = mutableStateMapOf<String, ImageBitmap>()
    var busy by mutableStateOf(false); private set
    var loaded by mutableStateOf(false); private set
    var status by mutableStateOf<String?>(null)
    var notice by mutableStateOf<String?>(null)
    var prompt by mutableStateOf<Prompt?>(null); private set
    /** Open extension tabs, oldest first; one per extension. They stay open while hidden. */
    val pages = mutableStateListOf<Page>()
    /** The extension tab shown beside the web page, or null when the panel is hidden. */
    var shownId by mutableStateOf<String?>(null); private set
    val page: Page? get() = pages.firstOrNull { it.extensionId == shownId }
    /** The panel covers the whole browser instead of sharing it with the page. */
    var panelExpanded by mutableStateOf(false)
    /** Long-press menu target, and the extension waiting for remove confirmation. */
    var manageTarget by mutableStateOf<WebExtension?>(null)
    var removalTarget by mutableStateOf<WebExtension?>(null)
    var showManager by mutableStateOf(false)
    /** Opens a website in a browser tab; supplied by the browser shell. */
    var openWebPage: ((String) -> Unit)? = null

    /** "Add extensions" goes straight to Mozilla's add-ons site in a browser tab. */
    fun browseStore() {
        val open = openWebPage
        if (open != null) open(GeckoAddonLinks.BROWSE_URL) else showManager = true
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private var runtime: GeckoRuntime? = null
    private var activeTab: java.lang.ref.WeakReference<GeckoSession>? = null
    private var reportedTab: java.lang.ref.WeakReference<GeckoSession>? = null

    /**
     * The browser tab extensions see as active. Gecko only learns it from
     * setTabActive (as Firefox does on every tab switch); without it an
     * extension's button and popup have no tab and do nothing.
     */
    @MainThread
    fun setActiveTab(session: GeckoSession?) {
        activeTab = session?.let { java.lang.ref.WeakReference(it) }
        reportActiveTab()
    }

    private fun reportActiveTab() {
        val controller = runtime?.webExtensionController ?: return
        val session = activeTab?.get()?.takeIf { it.isOpen }
        val previous = reportedTab?.get()
        if (previous === session) return
        if (previous != null && previous.isOpen) runCatching { controller.setTabActive(previous, false) }
        reportedTab = session?.let { java.lang.ref.WeakReference(it) }
        if (session != null) runCatching { controller.setTabActive(session, true) }
    }

    /** Called by the browser's tab engine with the real runtime; UI code never starts Gecko. */
    @MainThread
    fun attach(engine: GeckoRuntime) {
        if (runtime != null) return
        runtime = engine
        engine.webExtensionController.promptDelegate = promptDelegate
        GeckoAddonLinks.onPackageLink = { url -> main.post { install(url) } }
        reportActiveTab()
        refresh()
    }

    fun name(extension: WebExtension) = extension.metaData.name?.takeIf { it.isNotBlank() } ?: extension.id

    @MainThread
    fun refresh() {
        val controller = runtime?.webExtensionController ?: return
        controller.list().accept({ list ->
            val user = list.orEmpty().filterNot { it.isBuiltIn }
            extensions = user
            loaded = true
            val ids = user.map { it.id }.toSet()
            actions.keys.retainAll(ids)
            icons.keys.retainAll(ids)
            user.forEach(::wire)
        }, {
            loaded = true
            status = "Could not load extensions. Try again."
        })
    }

    private fun wire(extension: WebExtension) {
        extension.setActionDelegate(actionDelegate)
        extension.setTabDelegate(tabDelegate)
        if (extension.id !in icons) runCatching {
            extension.metaData.icon.getBitmap(96).accept({ bitmap ->
                if (bitmap != null) icons[extension.id] = bitmap.asImageBitmap()
            }, { })
        }
    }

    /** Looks up a link or name typed by the user, then installs it. */
    fun installFromInput(input: String) {
        val url = GeckoAddonLinks.packageUrl(input)
        if (url == null) { status = "Paste a link from addons.mozilla.org, or the add-on's short name."; return }
        if (busy) return
        if (!url.startsWith("https://addons.mozilla.org/api/v5/")) { install(url); return }
        busy = true
        status = "Looking up the extension…"
        scope.launch {
            val packageUrl = try {
                withContext(Dispatchers.IO) { compatiblePackage(url) }
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (_: Exception) { null }
            busy = false
            if (packageUrl == null) status = "No Android version of that add-on was found. Check the name or link and your connection."
            else install(packageUrl)
        }
    }

    private fun compatiblePackage(apiUrl: String): String? {
        val connection = java.net.URL(apiUrl).openConnection() as javax.net.ssl.HttpsURLConnection
        try {
            connection.connectTimeout = 10000
            connection.readTimeout = 15000
            if (connection.responseCode != 200) return null
            val metadata = connection.inputStream.bufferedReader().use { org.json.JSONObject(it.readText()) }
            val version = metadata.getJSONObject("current_version")
            if (!version.getJSONObject("compatibility").has("android")) return null
            val fileUrl = version.getJSONObject("file").getString("url")
            return fileUrl.takeIf(GeckoAddonLinks::isPackageLink)
        } finally { connection.disconnect() }
    }

    @MainThread
    fun install(packageUrl: String) {
        val controller = runtime?.webExtensionController ?: return
        if (busy) { notice = "Another extension change is still running. Try again when it finishes."; return }
        busy = true
        status = "Downloading the extension…"
        controller.install(packageUrl, WebExtensionController.INSTALLATION_METHOD_MANAGER).accept({ extension ->
            busy = false
            val added = extension?.let { "${name(it)} is installed." } ?: "Extension installed."
            status = added
            notice = added
            refresh()
        }, { error ->
            busy = false
            val code = (error as? WebExtension.InstallException)?.code
            val message = when (code) {
                WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED -> "Installation cancelled."
                WebExtension.InstallException.ErrorCodes.ERROR_NETWORK_FAILURE -> "Could not download the extension. Check your connection and try again."
                WebExtension.InstallException.ErrorCodes.ERROR_INCOMPATIBLE,
                WebExtension.InstallException.ErrorCodes.ERROR_UNSUPPORTED_ADDON_TYPE -> "This extension doesn't work in this browser."
                WebExtension.InstallException.ErrorCodes.ERROR_BLOCKLISTED,
                WebExtension.InstallException.ErrorCodes.ERROR_SOFT_BLOCKED -> "Mozilla has blocked this extension."
                WebExtension.InstallException.ErrorCodes.ERROR_SIGNEDSTATE_REQUIRED,
                WebExtension.InstallException.ErrorCodes.ERROR_CORRUPT_FILE,
                WebExtension.InstallException.ErrorCodes.ERROR_INCORRECT_HASH -> "This extension isn't signed by Mozilla, so it can't be added."
                else -> "The extension could not be added. Try again."
            }
            status = message
            if (!showManager && code != WebExtension.InstallException.ErrorCodes.ERROR_USER_CANCELED) notice = message
        })
    }

    @MainThread
    fun setEnabled(extension: WebExtension, enabled: Boolean) {
        val controller = runtime?.webExtensionController ?: return
        if (busy) return
        busy = true
        val action = if (enabled) controller.enable(extension, WebExtensionController.EnableSource.USER)
            else controller.disable(extension, WebExtensionController.EnableSource.USER)
        action.accept({ busy = false; status = null; refresh() },
            { busy = false; status = "Could not ${if (enabled) "turn on" else "turn off"} ${name(extension)}."; refresh() })
    }

    @MainThread
    fun setPrivate(extension: WebExtension, allowed: Boolean) {
        val controller = runtime?.webExtensionController ?: return
        if (busy) return
        busy = true
        controller.setAllowedInPrivateBrowsing(extension, allowed).accept({ busy = false; refresh() },
            { busy = false; status = "Could not change private tab access for ${name(extension)}."; refresh() })
    }

    @MainThread
    fun remove(extension: WebExtension) {
        val controller = runtime?.webExtensionController ?: return
        if (busy) return
        busy = true
        closePage(extension.id)
        controller.uninstall(extension).accept({ busy = false; status = "${name(extension)} was removed."; refresh() },
            { busy = false; status = "Could not remove ${name(extension)}."; refresh() })
    }

    /** The extension's own button: opens its popup, or runs its action on the current page. */
    @MainThread
    fun open(extension: WebExtension) {
        manageTarget = null
        // Its tab is already open: switch to it, or hide the panel when it is showing.
        if (pages.any { it.extensionId == extension.id }) {
            if (shownId == extension.id) hidePanel() else shownId = extension.id
            return
        }
        val action = actions[extension.id]
        when {
            action != null -> action.click()
            extension.metaData.optionsPageUrl != null -> openOptions(extension)
            else -> notice = "${name(extension)} works on its own while you browse. It has no menu or settings page."
        }
    }

    @MainThread
    fun openOptions(extension: WebExtension) {
        val url = extension.metaData.optionsPageUrl ?: return
        val session = newSession(extension, opened = true) ?: return
        session.loadUri(url)
    }

    private fun newSession(extension: WebExtension, opened: Boolean): GeckoSession? {
        val engine = runtime ?: return null
        closePage(extension.id)
        val session = GeckoSession()
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(source: GeckoSession) { pages.firstOrNull { it.session === source }?.let { closePage(it.extensionId) } }
        }
        if (opened) session.open(engine)
        pages.add(Page(extension.id, name(extension), session))
        // Keep memory bounded: the oldest hidden extension tab closes first.
        while (pages.size > MAX_PAGES) closePage(pages.first { it.extensionId != extension.id }.extensionId)
        shownId = extension.id
        showManager = false
        manageTarget = null
        return session
    }

    private const val MAX_PAGES = 4

    @MainThread
    fun show(extensionId: String) { if (pages.any { it.extensionId == extensionId }) shownId = extensionId }

    /** Hides the panel; its extension tabs stay open and come back from the extensions button. */
    @MainThread
    fun hidePanel() { shownId = null; panelExpanded = false }

    /** Closes one extension tab (the shown one by default) and shows the next open one, if any. */
    @MainThread
    fun closePage(extensionId: String? = shownId) {
        val current = pages.firstOrNull { it.extensionId == extensionId } ?: return
        pages.remove(current)
        if (shownId == extensionId) {
            shownId = pages.lastOrNull()?.extensionId
            if (shownId == null) panelExpanded = false
        }
        runCatching { current.session.close() }
    }

    fun respond(grant: Boolean) {
        val pending = prompt ?: return
        prompt = null
        pending.result.complete(WebExtension.PermissionPromptResponse(grant, false, false))
    }

    private val promptDelegate = object : WebExtensionController.PromptDelegate {
        override fun onInstallPromptRequest(extension: WebExtension, permissions: Array<String>, origins: Array<String>,
            dataCollectionPermissions: Array<String>): GeckoResult<WebExtension.PermissionPromptResponse> {
            if (prompt != null) return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(false, false, false))
            // One honest line instead of the full permission list.
            val allSites = origins.any { it == "<all_urls>" || it.startsWith("*://*/") || it.startsWith("http://*/") || it.startsWith("https://*/") }
            val details = when {
                allSites -> "It can read and change data on websites you visit."
                origins.isNotEmpty() -> "It can read and change data on ${origins.size} website${if (origins.size == 1) "" else "s"}."
                permissions.isNotEmpty() -> "It can use some browser features."
                else -> "It needs no special permissions."
            } + if (dataCollectionPermissions.any { it != "none" }) " It may send some data to its developer." else ""
            val result = GeckoResult<WebExtension.PermissionPromptResponse>()
            prompt = Prompt(name(extension), details, result)
            return result
        }
    }

    private val actionDelegate = object : WebExtension.ActionDelegate {
        override fun onBrowserAction(extension: WebExtension, session: GeckoSession?, action: WebExtension.Action) {
            if (session == null) actions[extension.id] = action
        }
        override fun onTogglePopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? {
            if (shownId == extension.id) { hidePanel(); return null }
            return newSession(extension, opened = true)?.let { GeckoResult.fromValue(it) }
        }
        override fun onOpenPopup(extension: WebExtension, action: WebExtension.Action): GeckoResult<GeckoSession>? =
            newSession(extension, opened = true)?.let { GeckoResult.fromValue(it) }
    }

    private val tabDelegate = object : WebExtension.TabDelegate {
        override fun onNewTab(source: WebExtension, createDetails: WebExtension.CreateTabDetails): GeckoResult<GeckoSession>? {
            // A website address opens as a normal browser tab; extension pages (dashboards,
            // welcome pages) open in the extension sheet. Gecko opens the returned session.
            val url = createDetails.url
            if (url != null && GeckoFeatureBridge.validWebUrl(url)) {
                openWebPage?.let { open -> pages.firstOrNull { it.extensionId == source.id }?.let { closePage(it.extensionId) }; open(url); return null }
            }
            return newSession(source, opened = false)?.let { GeckoResult.fromValue(it) }
        }
        override fun onOpenOptionsPage(source: WebExtension) { openOptions(source) }
    }
}

/** Dialogs shared by every browser screen: install permission, extension pages and the manager. */
@Composable
internal fun GeckoExtensionsHost() {
    GeckoAddons.prompt?.let { request ->
        AlertDialog(onDismissRequest = { GeckoAddons.respond(false) },
            title = { Text("Add ${request.name}?") },
            text = { Text(request.details) },
            confirmButton = { TextButton(onClick = { GeckoAddons.respond(true) }) { Text("Install") } },
            dismissButton = { TextButton(onClick = { GeckoAddons.respond(false) }) { Text("Cancel") } })
    }
    GeckoAddons.manageTarget?.let { extension -> GeckoExtensionQuickManage(extension) }
    GeckoAddons.removalTarget?.let { extension ->
        AlertDialog(onDismissRequest = { GeckoAddons.removalTarget = null }, title = { Text("Remove ${GeckoAddons.name(extension)}?") },
            text = { Text("Its settings and saved data in this browser will be deleted.") },
            confirmButton = { TextButton(onClick = { GeckoAddons.removalTarget = null; GeckoAddons.remove(extension) }) { Text("Remove extension") } },
            dismissButton = { TextButton(onClick = { GeckoAddons.removalTarget = null }) { Text("Cancel") } })
    }
    if (GeckoAddons.showManager) GeckoExtensionsManager { GeckoAddons.showManager = false }
    GeckoAddons.notice?.let { message ->
        AlertDialog(onDismissRequest = { GeckoAddons.notice = null }, title = { Text("Extensions") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { GeckoAddons.notice = null }) { Text("Done") } })
    }
}

/**
 * Puts the browser and the shown extension tab side by side: the extension on the
 * right on wide screens, above the page on phones, or over everything when expanded.
 * The page keeps its place in the tree, so showing or hiding the panel never reloads it.
 */
@Composable
internal fun GeckoExtensionSplit(modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(modifier) {
        val shown = GeckoAddons.page
        val expanded = GeckoAddons.panelExpanded
        val wide = maxWidth >= 600.dp || maxWidth > maxHeight
        val panelWidth = minOf(420.dp, maxWidth * 0.45f)
        val panelHeight = maxHeight * 0.5f
        val inset = when {
            shown == null || expanded -> PaddingValues(0.dp)
            wide -> PaddingValues(end = panelWidth)
            else -> PaddingValues(top = panelHeight)
        }
        content(Modifier.fillMaxSize().padding(inset))
        if (shown != null) GeckoExtensionPanel(shown, wide, when {
            expanded -> Modifier.fillMaxSize()
            wide -> Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight()
            else -> Modifier.align(Alignment.TopCenter).fillMaxWidth().height(panelHeight)
        })
    }
}

@Composable
private fun GeckoExtensionPanel(page: GeckoAddons.Page, wide: Boolean, modifier: Modifier) {
    val palette = LocalHiPalette.current
    // Back closes the panel's own state first: full size, then the panel itself.
    androidx.activity.compose.BackHandler { if (GeckoAddons.panelExpanded) GeckoAddons.panelExpanded = false else GeckoAddons.hidePanel() }
    Column(modifier.background(palette.background)) {
        Row(Modifier.fillMaxWidth().background(palette.surface).padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            // One tab per open extension page; tap to switch, long-press to manage.
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                for (open in GeckoAddons.pages) {
                    val selected = open.extensionId == page.extensionId
                    val extension = GeckoAddons.extensions.firstOrNull { it.id == open.extensionId }
                    Row(Modifier.heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (selected) palette.selectionSurface else androidx.compose.ui.graphics.Color.Transparent)
                        .combinedClickable(onClickLabel = "Show ${open.title}", onLongClickLabel = "Manage ${open.title}", role = Role.Tab,
                            onLongClick = { extension?.let { GeckoAddons.manageTarget = it } },
                            onClick = { GeckoAddons.show(open.extensionId) })
                        .padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (extension != null) ExtensionIcon(extension, 22.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(open.title, color = if (selected) palette.textPrimary else palette.textSecondary, fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 140.dp))
                    }
                }
            }
            IconButton(onClick = { GeckoAddons.panelExpanded = !GeckoAddons.panelExpanded }) {
                Icon(if (GeckoAddons.panelExpanded) Icons.Default.CloseFullscreen else Icons.Default.OpenInFull, tint = palette.textSecondary,
                    contentDescription = if (GeckoAddons.panelExpanded) "Show beside the page" else "Full size")
            }
            IconButton(onClick = { GeckoAddons.hidePanel() }) {
                Icon(if (wide && !GeckoAddons.panelExpanded) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowUp,
                    contentDescription = "Hide extension panel", tint = palette.textSecondary)
            }
            IconButton(onClick = { GeckoAddons.closePage(page.extensionId) }) {
                Icon(Icons.Default.Close, contentDescription = "Close ${page.title}", tint = palette.textSecondary)
            }
        }
        HorizontalDivider(color = palette.textSecondary.copy(alpha = 0.15f))
        // A page an extension opens as a tab is opened by Gecko just after we hand
        // it over; attaching a view to an unopened session would start a second runtime.
        var ready by remember(page.session) { mutableStateOf(page.session.isOpen) }
        LaunchedEffect(page.session) {
            var waited = 0
            while (!page.session.isOpen && waited < 10_000) { kotlinx.coroutines.delay(50); waited += 50 }
            if (page.session.isOpen) ready = true
            else { GeckoAddons.closePage(page.extensionId); GeckoAddons.notice = "The extension page could not be opened." }
        }
        if (!ready) LinearProgressIndicator(Modifier.fillMaxWidth())
        else androidx.compose.runtime.key(page.session) {
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { context -> GeckoView(context).also { it.setSession(page.session) } },
                onRelease = { view -> runCatching { view.releaseSession() } },
            )
        }
    }
}

/** Long-press menu for one extension: open, settings, on/off, private tabs and remove. */
@Composable
private fun GeckoExtensionQuickManage(extension: WebExtension) {
    val palette = LocalHiPalette.current
    val meta = extension.metaData
    val busy = GeckoAddons.busy
    fun close() { GeckoAddons.manageTarget = null }
    AlertDialog(onDismissRequest = ::close,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExtensionIcon(extension, 32.dp)
                Spacer(Modifier.width(10.dp))
                Text(GeckoAddons.name(extension), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (meta.enabled) TextButton(onClick = { close(); GeckoAddons.open(extension) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (GeckoAddons.pages.any { it.extensionId == extension.id }) "Show its tab" else "Open", Modifier.fillMaxWidth())
                }
                if (meta.enabled && meta.optionsPageUrl != null) TextButton(onClick = { close(); GeckoAddons.openOptions(extension) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Settings", Modifier.fillMaxWidth())
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Turned on", Modifier.weight(1f), color = palette.textPrimary)
                    Switch(checked = meta.enabled, enabled = !busy, onCheckedChange = { GeckoAddons.setEnabled(extension, it); close() })
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Run in private tabs", Modifier.weight(1f), color = palette.textPrimary)
                    Switch(checked = meta.allowedInPrivateBrowsing, enabled = !busy && meta.enabled,
                        onCheckedChange = { GeckoAddons.setPrivate(extension, it); close() })
                }
                TextButton(onClick = { close(); GeckoAddons.removalTarget = extension }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Remove", Modifier.fillMaxWidth())
                }
                TextButton(onClick = { close(); GeckoAddons.showManager = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Manage all extensions", Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { TextButton(onClick = ::close) { Text("Close") } })
}

@Composable
private fun ExtensionIcon(extension: WebExtension, size: androidx.compose.ui.unit.Dp) {
    val palette = LocalHiPalette.current
    val icon = GeckoAddons.icons[extension.id]
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(palette.surfaceElevated), contentAlignment = Alignment.Center) {
        if (icon != null) Image(icon, contentDescription = null, modifier = Modifier.size(size * 0.75f))
        else Icon(Icons.Default.Extension, contentDescription = null, tint = palette.primary, modifier = Modifier.size(size * 0.55f))
    }
}

/** Well-known add-ons with Android versions, installed by their addons.mozilla.org short name. */
internal object GeckoPopularAddons {
    val list = listOf(
        "uBlock Origin" to "ublock-origin",
        "Dark Reader" to "darkreader",
        "Privacy Badger" to "privacy-badger17",
        "SponsorBlock" to "sponsorblock",
        "Return YouTube Dislike" to "return-youtube-dislikes",
        "Bitwarden" to "bitwarden-password-manager",
    )
}

/** Full-screen list of installed add-ons with add, open, settings, on/off and remove. */
@Composable
internal fun GeckoExtensionsManager(onBrowse: (() -> Unit)? = null, onDismiss: () -> Unit) {
    val palette = LocalHiPalette.current
    LaunchedEffect(Unit) { GeckoAddons.status = null; GeckoAddons.refresh() }
    var input by rememberSaveable { mutableStateOf("") }
    var removal by remember { mutableStateOf<WebExtension?>(null) }
    val busy = GeckoAddons.busy
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(palette.background).safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Back") }
                Text("Extensions", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary)
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Installed", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                if (!GeckoAddons.loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (GeckoAddons.extensions.isEmpty()) Text("No extensions yet. Add one below, such as an ad blocker or dark mode.",
                    style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                for (extension in GeckoAddons.extensions) {
                    val meta = extension.metaData
                    val enabled = meta.enabled
                    Column(Modifier.fillMaxWidth().background(palette.surface, RoundedCornerShape(20.dp)).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ExtensionIcon(extension, 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(GeckoAddons.name(extension), style = MaterialTheme.typography.titleSmall, color = palette.textPrimary)
                                Text(listOfNotNull(meta.version.takeIf { it.isNotBlank() }?.let { "Version $it" }, if (enabled) null else "Turned off").joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                            }
                            Switch(checked = enabled, enabled = !busy, onCheckedChange = { GeckoAddons.setEnabled(extension, it) })
                        }
                        meta.description?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            // Extension tabs show in the browser, so leave the manager (and settings) first.
                            if (enabled && GeckoAddons.actions.containsKey(extension.id)) TextButton(onClick = { onDismiss(); onBrowse?.invoke(); GeckoAddons.open(extension) }) { Text("Open") }
                            if (enabled && meta.optionsPageUrl != null) TextButton(onClick = { onDismiss(); onBrowse?.invoke(); GeckoAddons.openOptions(extension) }) { Text("Settings") }
                            TextButton(enabled = !busy, onClick = { removal = extension },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove") }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Run in private tabs", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                            Switch(checked = meta.allowedInPrivateBrowsing, enabled = !busy && enabled,
                                onCheckedChange = { GeckoAddons.setPrivate(extension, it) })
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().background(palette.surface, RoundedCornerShape(20.dp)).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Add an extension", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
                    Text("Tap Install, or find more on Mozilla's add-ons site. Only add-ons signed by Mozilla can be added.",
                        style = MaterialTheme.typography.bodySmall, color = palette.textSecondary)
                    val installedNames = GeckoAddons.extensions.map { GeckoAddons.name(it).lowercase() }
                    GeckoPopularAddons.list.filter { (label, _) -> installedNames.none { it.startsWith(label.lowercase().substringBefore(' ')) } }.forEach { (label, slug) ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                            OutlinedButton(enabled = !busy, onClick = { GeckoAddons.installFromInput(slug) }) { Text("Install") }
                        }
                    }
                    Button(onClick = {
                        val open = GeckoAddons.openWebPage
                        if (open == null) GeckoAddons.status = "Open the browser first, then try again."
                        else { onDismiss(); onBrowse?.invoke(); open(GeckoAddonLinks.BROWSE_URL) }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Find extensions") }
                    OutlinedTextField(input, { input = it }, singleLine = true, enabled = !busy,
                        label = { Text("Add-on link or name") }, placeholder = { Text("ublock-origin") }, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = !busy && input.isNotBlank(), onClick = { GeckoAddons.installFromInput(input) },
                        modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Working…" else "Add from link") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    GeckoAddons.status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = palette.textPrimary) }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    removal?.let { extension ->
        AlertDialog(onDismissRequest = { removal = null }, title = { Text("Remove ${GeckoAddons.name(extension)}?") },
            text = { Text("Its settings and saved data in this browser will be deleted.") },
            confirmButton = { TextButton(onClick = { removal = null; GeckoAddons.remove(extension) }) { Text("Remove extension") } },
            dismissButton = { TextButton(onClick = { removal = null }) { Text("Cancel") } })
    }
}

/** Browser settings entry: a summary that opens the full manager. */
@Composable
internal fun GeckoExtensions(onLeaveSettings: () -> Unit = {}) {
    var managing by remember { mutableStateOf(false) }
    val count = GeckoAddons.extensions.size
    Text(when {
        !GeckoAddons.loaded -> "Loading extensions…"
        count == 0 -> "No extensions added yet."
        else -> GeckoAddons.extensions.joinToString(", ") { GeckoAddons.name(it) }
    }, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Button(onClick = {
        if (count == 0 && GeckoAddons.openWebPage != null) { onLeaveSettings(); GeckoAddons.browseStore() } else managing = true
    }) { Text(if (count == 0) "Add extensions" else "Manage extensions") }
    if (managing) GeckoExtensionsManager(onBrowse = onLeaveSettings) { managing = false }
}

/** Browser home: one tap opens an extension; the last tile adds or manages them. */
@Composable
internal fun GeckoExtensionsHomeSection() {
    val palette = LocalHiPalette.current
    val active = GeckoAddons.extensions.filter { it.metaData.enabled }
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Extensions", color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { GeckoAddons.showManager = true }) { Text("Manage") }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (extension in active) {
                Column(
                    Modifier.width(76.dp).clip(RoundedCornerShape(14.dp))
                        .combinedClickable(onClickLabel = "Open ${GeckoAddons.name(extension)}", role = Role.Button,
                            onLongClickLabel = "Manage ${GeckoAddons.name(extension)}",
                            onLongClick = { GeckoAddons.manageTarget = extension }) { GeckoAddons.open(extension) }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ExtensionIcon(extension, 48.dp)
                    Spacer(Modifier.height(6.dp))
                    Text(GeckoAddons.name(extension), color = palette.textPrimary, fontSize = 12.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            }
            Column(
                Modifier.width(76.dp).clip(RoundedCornerShape(14.dp))
                    .clickable(onClickLabel = "Find extensions on Mozilla's add-ons site", role = Role.Button) { GeckoAddons.browseStore() }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(palette.surfaceElevated), contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = palette.primary)
                }
                Spacer(Modifier.height(6.dp))
                Text("Add extension", color = palette.textPrimary, fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Page tools: the extensions' own buttons for the page that is open. */
@Composable
internal fun GeckoExtensionActions(onDismiss: () -> Unit) {
    val active = GeckoAddons.extensions.filter { it.metaData.enabled }
    Text("Extensions", style = MaterialTheme.typography.titleMedium)
    if (active.isEmpty()) TextButton(onClick = { onDismiss(); GeckoAddons.browseStore() }) { Text("Add extensions") }
    else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (extension in active) {
            val badge = GeckoAddons.actions[extension.id]?.badgeText?.takeIf { it.isNotBlank() }
            Column(
                Modifier.width(76.dp).clip(RoundedCornerShape(14.dp))
                    .combinedClickable(onClickLabel = "Open ${GeckoAddons.name(extension)}", role = Role.Button,
                        onLongClickLabel = "Manage ${GeckoAddons.name(extension)}",
                        onLongClick = { onDismiss(); GeckoAddons.manageTarget = extension }) { onDismiss(); GeckoAddons.open(extension) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ExtensionIcon(extension, 40.dp)
                Spacer(Modifier.height(4.dp))
                Text(GeckoAddons.name(extension), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                badge?.let { Text(it, fontSize = 11.sp, maxLines = 1) }
                if (GeckoAddons.pages.any { it.extensionId == extension.id })
                    Text("Open", fontSize = 11.sp, maxLines = 1, color = LocalHiPalette.current.primary)
            }
        }
        TextButton(onClick = { onDismiss(); GeckoAddons.showManager = true }) { Text("Manage") }
    }
    if (active.isNotEmpty()) Text("Tap to open in a tab beside the page. Long-press to manage or remove.",
        style = MaterialTheme.typography.bodySmall, color = LocalHiPalette.current.textSecondary)
}

/** Address-bar button that opens the extensions card: each extension's button, then Manage. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GeckoExtensionsToolbarButton() {
    val palette = LocalHiPalette.current
    var open by remember { mutableStateOf(false) }
    val count = GeckoAddons.extensions.count { it.metaData.enabled }
    val hiddenTabs = if (GeckoAddons.shownId == null) GeckoAddons.pages.size else 0
    IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
        Box {
            Icon(Icons.Default.Extension, tint = if (hiddenTabs > 0) palette.primary else palette.textSecondary, modifier = Modifier.size(20.dp),
                contentDescription = when {
                    hiddenTabs > 0 -> "Extensions, $hiddenTabs open in the background"
                    count == 0 -> "Extensions"
                    else -> "Extensions, $count on"
                })
            // A dot: an extension tab is still open behind the page.
            if (hiddenTabs > 0) Box(Modifier.align(Alignment.TopEnd).size(7.dp).clip(CircleShape).background(palette.primary))
        }
    }
    if (open) ModalBottomSheet(onDismissRequest = { open = false }, containerColor = palette.surface, contentColor = palette.textPrimary) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GeckoExtensionActions(onDismiss = { open = false })
        }
    }
}
