package com.example.browser.gecko

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.BuildConfig
import com.example.ui.components.ChoiceRow
import com.example.ui.screens.BrowserClearDataDialog
import com.example.ui.screens.HiBrowserFilterEngine
import com.example.ui.screens.HiBrowserStore
import com.example.ui.theme.AppDialog as Dialog
import com.example.ui.theme.AppDropdownMenu
import com.example.ui.theme.HiErrorRed
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.WrapRow
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Connects the settings page to the running browser. */
@Composable
internal fun GeckoSettingsPanel(
    services: GeckoBrowserServices,
    store: HiBrowserStore,
    searchEngines: List<String>,
    searchEngine: String,
    onSearchEngine: (Int) -> Unit,
    onAccount: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val coordinator = services.coordinator
    @Suppress("UNUSED_VARIABLE") val revision = coordinator.revision
    val current = coordinator.activeSnapshot
    val site = Uri.parse(current.url).host?.takeIf { it.isNotBlank() }
    var opensStartPage by remember { mutableStateOf(store.openStartPage) }
    var predictions by remember { mutableStateOf(store.searchPredictions) }
    var defaultBrowser by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { defaultBrowser = context.isDefaultBrowser() }
    val requestDefaultBrowser = rememberDefaultBrowserRequest()
    var managingExtensions by remember { mutableStateOf(false) }
    var clearingData by remember { mutableStateOf(false) }
    GeckoSettingsPage(
        settings = services.settings,
        searchEngines = searchEngines, searchEngine = searchEngine, onSearchEngine = onSearchEngine,
        opensStartPage = opensStartPage, onOpensStartPage = { store.openStartPage = it; opensStartPage = it },
        searchPredictions = predictions, onSearchPredictions = { store.searchPredictions = it; predictions = it },
        defaultBrowser = defaultBrowser, onDefaultBrowser = requestDefaultBrowser,
        extensions = when {
            !GeckoAddons.loaded -> "Loading…"
            GeckoAddons.extensions.isEmpty() -> "Add Firefox extensions"
            else -> GeckoAddons.extensions.joinToString(", ") { GeckoAddons.name(it) }
        },
        onExtensions = { managingExtensions = true },
        onAccount = onAccount,
        onClearData = { clearingData = true },
        openSite = site, privateSite = current.privateTab,
        desktopSite = coordinator.desktopMode(),
        onDesktopSite = { coordinator.setDesktop(it); coordinator.reload() },
        onReloadPage = { coordinator.reload() },
        onDismiss = onDismiss,
    )
    if (managingExtensions) GeckoExtensionsManager(onBrowse = onDismiss) { managingExtensions = false }
    // The browser screen behind shows the progress and the result.
    if (clearingData) BrowserClearDataDialog(
        onConfirm = { history, cookies, cache ->
            clearingData = false
            services.clearData.clear(GeckoClearDataSelection(history, cookies, cache))
        },
        onDismiss = { clearingData = false },
    )
}

/**
 * Settings laid out the way browsers do it: one flat list under short headings, where each row
 * says what it is set to. Nothing is behind a second settings page.
 */
@Composable
internal fun GeckoSettingsPage(
    settings: GeckoBrowserSettings,
    searchEngines: List<String>,
    searchEngine: String,
    onSearchEngine: (Int) -> Unit,
    opensStartPage: Boolean,
    onOpensStartPage: (Boolean) -> Unit,
    searchPredictions: Boolean,
    onSearchPredictions: (Boolean) -> Unit,
    defaultBrowser: Boolean,
    onDefaultBrowser: () -> Unit,
    extensions: String,
    onExtensions: () -> Unit,
    onAccount: () -> Unit,
    onClearData: () -> Unit,
    /** Site of the page open in the current tab; null on the start page. */
    openSite: String?,
    privateSite: Boolean,
    desktopSite: Boolean,
    onDesktopSite: (Boolean) -> Unit,
    onReloadPage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalHiPalette.current
    var choosingEngine by remember { mutableStateOf(false) }
    var choosingStart by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(palette.background).safeDrawingPadding(),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
                }
                Text("Settings", fontSize = 22.sp, color = palette.textPrimary,
                    modifier = Modifier.padding(start = 12.dp).semantics { heading() })
            }
            // Kept above the list, so it is seen whichever row caused it.
            if (settings.failed) SettingsNotice("Couldn't change that setting. The previous one is still on.", HiErrorRed)
            if (settings.contentNeedsReload && openSite != null) SettingsNotice(
                "Reload the open page to use this change. Text you typed there may be lost.", palette.textPrimary, "Reload",
            ) { settings.markContentApplied(); onReloadPage() }
            Column(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                SettingsHeading("General")
                SettingsRow(Icons.Default.Search, "Search engine", searchEngine) { choosingEngine = true }
                SettingsRow(Icons.Default.Home, "When the browser opens",
                    if (opensStartPage) START_PAGE else LAST_PAGE) { choosingStart = true }
                SettingsRow(Icons.Default.OpenInBrowser, "Default browser",
                    if (defaultBrowser) "HiOne opens your web links" else "Open web links from other apps in HiOne", onClick = onDefaultBrowser)
                SettingsRow(Icons.Default.Extension, "Extensions", extensions, onClick = onExtensions)
                SettingsRow(Icons.Default.Person, "HiOne account", "Separate from the websites you sign in to", onClick = onAccount)

                SettingsHeading("Privacy and security")
                SettingsRow(Icons.Default.Delete, "Clear browsing data", "History, cookies and cache", onClick = onClearData)
                SettingsSwitch(Icons.Default.Search, "Search suggestions",
                    "Sends what you type in the address bar to $searchEngine. Never in private tabs.",
                    searchPredictions, change = onSearchPredictions)
                SettingsSwitch(Icons.Default.Shield, "Block ads and trackers", "Stops common ads and trackers on websites",
                    settings.adBlock, change = settings::changeAdBlock)
                SettingsSwitch(Icons.Default.Block, "Block pop-ups", "Asks before a website opens a new window",
                    settings.popupBlock, change = settings::changePopupBlock)
                if (openSite != null && !privateSite) SitePopupRule(openSite)
                PasswordAutofillRows()

                SettingsHeading("Websites")
                TextSizeRow(settings, reload = onReloadPage.takeIf { openSite != null })
                SettingsSwitch(Icons.Default.DesktopWindows, "Desktop site",
                    if (openSite == null) "Open a website to use this" else "Show $openSite as on a computer",
                    desktopSite, enabled = openSite != null, change = onDesktopSite)
                SettingsSwitch(Icons.Default.OndemandVideo, "Detect website videos", "Offers to play them in HiOne's player",
                    settings.videoHandoff, change = settings::changeVideoHandoff)
                SettingsSwitch(Icons.Default.PlayCircle, "Play website videos in HiOne",
                    "Opens a video in HiOne's player when you start it. Ads, short clips and private tabs stay on the website.",
                    settings.playInHiOne && settings.videoHandoff, enabled = settings.videoHandoff, change = settings::changePlayInHiOne)
                SettingsSwitch(Icons.Default.FastForward, "Skip page transitions", "Moves past waiting pages where it can",
                    settings.pageSkipper, change = settings::changePageSkipper)

                SettingsHeading("Advanced")
                AdFilterUpdateRow()
                SettingsRow(Icons.Default.Info, "About HiBrowser", "HiOne ${BuildConfig.VERSION_NAME}, using Firefox's GeckoView engine")
            }
        }
    }
    AppDropdownMenu(choosingEngine, { choosingEngine = false }, title = "Search engine") {
        searchEngines.forEachIndexed { index, name ->
            ChoiceRow(name, selected = name == searchEngine) { choosingEngine = false; onSearchEngine(index) }
        }
    }
    AppDropdownMenu(choosingStart, { choosingStart = false }, title = "When the browser opens") {
        ChoiceRow(LAST_PAGE, selected = !opensStartPage) { choosingStart = false; onOpensStartPage(false) }
        ChoiceRow(START_PAGE, detail = "Your other tabs stay open", selected = opensStartPage) { choosingStart = false; onOpensStartPage(true) }
    }
}

private const val LAST_PAGE = "Last page you had open"
private const val START_PAGE = "Start page"

@Composable
private fun TextSizeRow(settings: GeckoBrowserSettings, reload: (() -> Unit)?) {
    val palette = LocalHiPalette.current
    var shown by remember(settings, settings.zoom) { mutableIntStateOf(settings.zoom) }
    fun apply(value: Int) {
        val previous = settings.zoom
        settings.setAppearance(settings.dark, value)
        shown = settings.zoom
        if (settings.zoom != previous) reload?.invoke()
    }
    SettingsRowLayout(Icons.Default.TextFields, "Text size",
        if (reload == null) "$shown%" else "$shown%. Changing it reloads the open page.") {
        if (shown != 100) TextButton(onClick = { apply(100) }) { Text("Reset") }
    }
    Slider(value = shown.toFloat(), valueRange = 80f..200f, steps = 11,
        onValueChange = { shown = ((it / 10f).roundToInt() * 10).coerceIn(80, 200) },
        onValueChangeFinished = { apply(shown) },
        // Steps still snap, without a row of dots across the track.
        colors = SliderDefaults.colors(
            thumbColor = palette.primary, activeTrackColor = palette.primary, inactiveTrackColor = palette.surfaceElevated,
            activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
        ),
        modifier = Modifier.padding(start = ROW_TEXT_START, end = 20.dp).semantics { contentDescription = "Webpage text size" })
}

@Composable
private fun PasswordAutofillRows() {
    if (!GeckoPasswordAutofill.available()) return
    val context = LocalContext.current
    val preferences = remember(context) { GeckoPasswordAutofill.preferences(context) }
    var enabled by remember(preferences) { mutableStateOf(preferences.getBoolean(GeckoPasswordAutofill.ENABLED, false)) }
    var settingsUnavailable by remember { mutableStateOf(false) }
    SettingsSwitch(Icons.Default.Key, "Password autofill", "Your phone's password manager saves and fills sign-ins on secure websites", enabled) {
        preferences.edit().putBoolean(GeckoPasswordAutofill.ENABLED, it).apply()
        enabled = it
    }
    if (enabled) SettingsRow(null, "Password manager",
        if (settingsUnavailable) "Choose an autofill service in Android Settings" else "Choose which one your phone uses") {
        settingsUnavailable = !GeckoPasswordAutofill.chooseProvider(context)
    }
}

/** Per-site pop-up rule for the open site: follow the main switch, always allow, or always block. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SitePopupRule(site: String) {
    val context = LocalContext.current
    val palette = LocalHiPalette.current
    val rules = remember(context) { context.getSharedPreferences("gecko_popup_sites", Context.MODE_PRIVATE) }
    var mode by remember(site) { mutableStateOf(rules.getString(site, "default") ?: "default") }
    Column(Modifier.fillMaxWidth().padding(start = ROW_TEXT_START, end = 20.dp, bottom = 8.dp)) {
        Text("Pop-ups on $site", color = palette.textSecondary, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        WrapRow(8.dp) {
            for ((option, label) in listOf("default" to "Follow switch", "allow" to "Allow", "block" to "Block")) {
                FilterChip(selected = mode == option, onClick = {
                    mode = option
                    if (option == "default") rules.edit().remove(site).apply()
                    else rules.edit().putString(site, option).apply()
                }, label = { Text(label) })
            }
        }
    }
}

@Composable
private fun AdFilterUpdateRow() {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var update by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    val updating = update != null
    SettingsRow(Icons.Default.Sync, "Update ad filters",
        if (updating) "Checking for new filters…" else result ?: "Get the newest ad and tracker lists", enabled = !updating) {
        if (update == null) update = scope.launch {
            val job = coroutineContext[Job]
            try {
                val changed = withContext(Dispatchers.IO) {
                    if (BuildConfig.PLAY_STORE_BUILD) HiBrowserFilterEngine.refreshPlayFilters(context)
                    else HiBrowserFilterEngine.update(context) { job?.isActive != true }
                }
                result = if (changed) "Filters updated. Reload open pages to use them." else "Filters are up to date"
            } catch (e: CancellationException) { result = "Filter check cancelled"; throw e
            } catch (_: Exception) { result = "Couldn't check filters. The current ones stay on."
            } finally { update = null }
        }
    }
    if (updating) Row(Modifier.fillMaxWidth().padding(start = ROW_TEXT_START, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        LinearProgressIndicator(Modifier.weight(1f))
        TextButton(onClick = { update?.cancel() }) { Text("Cancel") }
    }
}

/** Where a row's text starts: 20dp edge, 24dp icon, 20dp gap. */
private val ROW_TEXT_START = 64.dp

@Composable
private fun SettingsHeading(title: String) {
    Text(title, color = LocalHiPalette.current.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = ROW_TEXT_START, end = 20.dp, top = 24.dp, bottom = 4.dp).semantics { heading() })
}

@Composable
private fun SettingsNotice(message: String, color: Color, action: String? = null, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().background(LocalHiPalette.current.surfaceElevated).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(message, color = color, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun SettingsRowLayout(icon: ImageVector?, title: String, summary: String, modifier: Modifier = Modifier,
    enabled: Boolean = true, trailing: @Composable () -> Unit = {}) {
    val palette = LocalHiPalette.current
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 10.dp)
        .alpha(if (enabled) 1f else 0.5f), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(24.dp))
        else Spacer(Modifier.size(24.dp))
        Column(Modifier.weight(1f).padding(start = 20.dp, end = 12.dp)) {
            Text(title, fontSize = 16.sp, color = palette.textPrimary)
            Text(summary, fontSize = 14.sp, color = palette.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** A row that opens something, or only states a fact when it has no [onClick]. */
@Composable
private fun SettingsRow(icon: ImageVector?, title: String, summary: String, enabled: Boolean = true, onClick: (() -> Unit)? = null) {
    SettingsRowLayout(icon, title, summary, enabled = enabled,
        modifier = if (onClick != null) Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick) else Modifier)
}

/** The whole row toggles, not just the small switch. */
@Composable
private fun SettingsSwitch(icon: ImageVector, title: String, summary: String, checked: Boolean,
    enabled: Boolean = true, change: (Boolean) -> Unit) {
    SettingsRowLayout(icon, title, summary, enabled = enabled,
        modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change)) {
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
