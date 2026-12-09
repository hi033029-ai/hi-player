package com.example.browser.gecko

import com.example.data.AppTextSize

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.ui.screens.GeckoBrowserArguments
import com.example.ui.screens.HiBrowserFilterEngine
import com.example.ui.screens.HiBrowserStore
import com.example.ui.theme.LocalHiPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Browser settings as grouped rows: a section label, then a card of rows with an icon,
 * a title, a one-line explanation and the control. Every row is one large touch target.
 */
@Composable
internal fun GeckoSettingsPanel(args: GeckoBrowserArguments, services: GeckoBrowserServices,
    store: HiBrowserStore, onAccount: () -> Unit, onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val palette = LocalHiPalette.current
    val scope = rememberCoroutineScope()
    val current = services.coordinator.activeSnapshot
    var appearance by remember { mutableStateOf(false) }
    var managingExtensions by remember { mutableStateOf(false) }
    var blocking by remember { mutableStateOf(store.adBlock) }
    var popups by remember { mutableStateOf(services.settings.popupBlock) }
    var detection by remember { mutableStateOf(store.videoHandoff) }
    var webpageZoom by remember(services.settings) { mutableIntStateOf(services.settings.zoom) }
    var updating by remember { mutableStateOf(false) }
    var updateJob by remember { mutableStateOf<Job?>(null) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var textFeedback by remember { mutableStateOf<String?>(null) }
    fun applyZoom(value: Int) {
        val previous = services.settings.zoom
        services.settings.setAppearance(services.settings.dark, value)
        webpageZoom = services.settings.zoom
        if (services.settings.zoom != previous && current.url.isNotBlank()) {
            services.coordinator.reload()
            textFeedback = "This tab reloaded with the new text size."
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(palette.background).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = palette.textPrimary)
                }
                Text("Browser settings", style = MaterialTheme.typography.titleLarge, color = palette.textPrimary,
                    modifier = Modifier.padding(start = 4.dp))
            }
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                SettingsSection("General") {
                    SettingsNavRow(Icons.Default.Person, "Account and cloud media",
                        "Your HiOne account. Website sign-ins stay separate.", onClick = onAccount)
                    SettingsDivider()
                    val count = GeckoAddons.extensions.size
                    SettingsNavRow(Icons.Default.Extension, "Extensions", when {
                        !GeckoAddons.loaded -> "Loading…"
                        count == 0 -> "Add Firefox add-ons such as ad blockers"
                        else -> GeckoAddons.extensions.joinToString(", ") { GeckoAddons.name(it) }
                    }) { managingExtensions = true }
                }

                SettingsSection("Privacy") {
                    SettingsSwitchRow(Icons.Default.Shield, "Block ads and trackers",
                        "Stops known ad requests and hides ads on pages", blocking) {
                        blocking = it; store.adBlock = it; services.applyTrackingProtection(it)
                    }
                    SettingsDivider()
                    SettingsSwitchRow(Icons.Default.Block, "Block pop-ups",
                        "Links you tap can still open new tabs", popups) {
                        services.settings.changePopupBlock(it); popups = services.settings.popupBlock
                    }
                    val site = android.net.Uri.parse(current.url).host
                    if (!site.isNullOrBlank() && !current.privateTab) {
                        val rules = remember(context) { context.getSharedPreferences("gecko_popup_sites", android.content.Context.MODE_PRIVATE) }
                        var mode by remember(site) { mutableStateOf(rules.getString(site, "default") ?: "default") }
                        Column(Modifier.fillMaxWidth().padding(start = 56.dp, end = 16.dp, bottom = 12.dp)) {
                            Text("Pop-ups on $site", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for ((option, label) in listOf("default" to "Default", "allow" to "Allow", "block" to "Block")) {
                                    FilterChip(selected = mode == option, onClick = {
                                        mode = option
                                        if (option == "default") rules.edit().remove(site).apply()
                                        else rules.edit().putString(site, option).apply()
                                    }, label = { Text(label) })
                                }
                            }
                        }
                    }
                }

                SettingsSection("Text and appearance") {
                    SettingsSliderRow(Icons.Default.TextFields, "Webpage text", "$webpageZoom%",
                        value = webpageZoom.toFloat(), range = 80f..200f, steps = 11,
                        onChange = { webpageZoom = ((it / 10f).roundToInt() * 10).coerceIn(80, 200) },
                        onChangeFinished = { applyZoom(webpageZoom) },
                        resetLabel = if (webpageZoom != 100) "Reset to 100%" else null, onReset = { applyZoom(100) },
                        note = textFeedback ?: "Changing it reloads the open page.")
                    SettingsDivider()
                    SettingsSliderRow(Icons.Default.TextFields, "App text", "${args.appTextSizeSp} sp",
                        value = args.appTextSizeSp.toFloat(), range = AppTextSize.sliderRange, steps = AppTextSize.SLIDER_STEPS,
                        onChange = { args.onAppTextSizeChange(it.roundToInt()) }, onChangeFinished = {},
                        resetLabel = if (args.appTextSizeSp != AppTextSize.DEFAULT) "Reset to ${AppTextSize.DEFAULT} sp" else null,
                        onReset = { args.onAppTextSizeChange(AppTextSize.DEFAULT) }, note = null)
                    SettingsDivider()
                    SettingsNavRow(Icons.Default.Palette, "More browser settings", "Password autofill, page skipping and more") { appearance = true }
                }

                SettingsSection("This tab") {
                    SettingsSwitchRow(Icons.Default.DesktopWindows, "Desktop site", "Ask for the full computer version of this page",
                        services.coordinator.desktopMode(), enabled = current.url.isNotBlank()) {
                        services.coordinator.setDesktop(it); services.coordinator.reload()
                    }
                    SettingsDivider()
                    SettingsSwitchRow(Icons.Default.OndemandVideo, "Detect website videos",
                        "Offer to play videos on pages in HiOne's player", detection) {
                        detection = it; store.videoHandoff = it
                    }
                }

                SettingsSection("Data") {
                    SettingsNavRow(Icons.Default.Sync, if (updating) "Checking ad filters…" else "Update ad filters",
                        feedback ?: "Refresh the ad and tracker lists", enabled = !updating, showChevron = false) {
                        if (!updating) {
                            updating = true; feedback = "Checking filter data…"
                            updateJob = scope.launch {
                                val job = coroutineContext[Job]
                                try {
                                    val changed = withContext(Dispatchers.IO) {
                                        if (BuildConfig.PLAY_STORE_BUILD) HiBrowserFilterEngine.refreshPlayFilters(context)
                                        else HiBrowserFilterEngine.update(context) { job?.isActive != true }
                                    }
                                    feedback = if (changed) "Filters updated. Open pages update when reloaded."
                                        else "Filters are up to date."
                                } catch (e: CancellationException) { feedback = "Filter check cancelled."; throw e
                                } catch (_: Exception) { feedback = "Couldn't check filters. The current ones stay on."
                                } finally { updating = false; updateJob = null }
                            }
                        }
                    }
                    if (updating) Row(Modifier.fillMaxWidth().padding(start = 56.dp, end = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        LinearProgressIndicator(Modifier.weight(1f))
                        TextButton(onClick = { updateJob?.cancel() }) { Text("Cancel") }
                    }
                    SettingsDivider()
                    SettingsInfoRow(Icons.Default.DeleteSweep, "Clear browsing data",
                        "Use Clear data in the browser menu to choose history, cookies and cache.")
                }
            }
        }
    }
    if (managingExtensions) GeckoExtensionsManager(onBrowse = onDismiss) { managingExtensions = false }
    if (appearance) GeckoAppearanceDialog(
        services.settings,
        canReloadCurrentPage = current.url.isNotBlank(),
        onReloadCurrentPage = { services.coordinator.reload() },
    ) { appearance = false }
}

@Composable
private fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalHiPalette.current
    Text(title, color = palette.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(palette.surface), content = content)
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(Modifier.padding(start = 56.dp), color = LocalHiPalette.current.textSecondary.copy(alpha = 0.12f))
}

@Composable
private fun SettingsRowContent(icon: ImageVector, title: String, subtitle: String?, enabled: Boolean,
    trailing: @Composable RowScope.() -> Unit) {
    val palette = LocalHiPalette.current
    val alpha = if (enabled) 1f else 0.5f
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = palette.primary.copy(alpha = alpha), modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = palette.textPrimary.copy(alpha = alpha))
            subtitle?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = palette.textSecondary.copy(alpha = alpha),
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing()
    }
}

@Composable
private fun SettingsNavRow(icon: ImageVector, title: String, subtitle: String?, enabled: Boolean = true,
    showChevron: Boolean = true, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)) {
        SettingsRowContent(icon, title, subtitle, enabled) {
            if (showChevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                tint = LocalHiPalette.current.textSecondary)
        }
    }
}

@Composable
private fun SettingsInfoRow(icon: ImageVector, title: String, subtitle: String) {
    SettingsRowContent(icon, title, subtitle, enabled = true) {}
}

@Composable
private fun SettingsSwitchRow(icon: ImageVector, title: String, subtitle: String?, checked: Boolean,
    enabled: Boolean = true, change: (Boolean) -> Unit) {
    // The whole row toggles, not just the small switch.
    Box(Modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = change)) {
        SettingsRowContent(icon, title, subtitle, enabled) {
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
    }
}

@Composable
private fun SettingsSliderRow(icon: ImageVector, title: String, valueLabel: String, value: Float,
    range: ClosedFloatingPointRange<Float>, steps: Int, onChange: (Float) -> Unit, onChangeFinished: () -> Unit,
    resetLabel: String?, onReset: () -> Unit, note: String?) {
    val palette = LocalHiPalette.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, color = palette.textPrimary, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.bodyMedium, color = palette.primary, fontWeight = FontWeight.SemiBold)
        }
        Slider(value = value, valueRange = range, steps = steps, onValueChange = onChange,
            onValueChangeFinished = onChangeFinished,
            modifier = Modifier.padding(start = 40.dp).semantics { contentDescription = "$title size" })
        Row(Modifier.fillMaxWidth().padding(start = 40.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(note.orEmpty(), style = MaterialTheme.typography.bodySmall, color = palette.textSecondary, modifier = Modifier.weight(1f))
            if (resetLabel != null) TextButton(onClick = onReset) { Text(resetLabel) }
        }
    }
}
