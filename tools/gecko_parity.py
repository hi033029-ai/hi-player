"""Context-checked imports of useful Hi Browser features into the Gecko source tree."""
from prepare_gecko_build import replace_once


def augment_parity(result):
    result = dict(result)
    key = 'main/integration/GeckoBrowserEntry.kt'
    result[key] = replace_once(result[key], '''    if (showSettings) GeckoAppearanceDialog(
        services.settings,
        canReloadCurrentPage = coordinator.activeSnapshot.url.isNotBlank(),
        onReloadCurrentPage = { coordinator.reload() },
    ) { showSettings = false }''', '''    if (showSettings) GeckoSettingsPanel(
        arguments, services, owner.store,
        onAccount = { showAccount = true },
        onDismiss = { showSettings = false },
    )''', 'full Gecko settings')
    key = 'main/engine/GeckoFeatureBridge.kt'
    result[key] = replace_once(result[key], '    private val delegate = object : WebExtension.MessageDelegate {', '''    private fun policyReply(compute: () -> JSONObject): GeckoResult<Any> {
        val result = GeckoResult<Any>()
        worker.execute {
            try { result.complete(compute().toString()) }
            catch (_: Exception) { result.completeExceptionally(IllegalStateException("Browser policy unavailable")) }
        }
        return result
    }
    private val delegate = object : WebExtension.MessageDelegate {''', 'off-main policy computation')
    result[key] = replace_once(result[key], '''                // Top-level document decisions belong to the session navigation delegate.
                if (message.optBoolean("main", false)) return reply(JSONObject().put("blocked", false))
                val blocked = validWebUrl(url) && HiBrowserFilterEngine.shouldBlock(
                    Uri.parse(url), prefs.adBlock, page?.let { Uri.parse(it).host }, false)
                return reply(JSONObject().put("blocked", blocked))''', '''                val enabled = prefs.adBlock
                val document = message.optBoolean("main", false)
                val media = message.optBoolean("media", false)
                val authPage = page?.let(com.example.auth.SecureWebSessions::isGoogleAuthentication) == true
                val authRequest = com.example.auth.SecureWebSessions.isGoogleAuthentication(url)
                // GeckoBrowserHost reviews top-level destinations; do not cancel
                // an already approved popup independently of the session.
                if (!enabled || authPage || authRequest || GeckoPopupPolicy.isChallenge(url)) return reply(JSONObject().put("blocked", false))
                return policyReply {
                    val target = Uri.parse(url)
                    val host = if (document) target.host else page?.let { Uri.parse(it).host }
                    val blocked = validWebUrl(url) && HiBrowserFilterEngine.shouldBlock(target, enabled, host, media)
                    JSONObject().put("blocked", blocked)
                }''', 'background request filtering')
    result[key] = replace_once(result[key], '''                    val pageHost = Uri.parse(sender.url).host
                    val siteTools = BrowserAdvancedRules.siteTools(pageHost)
                    val protectionEnabled = prefs.adBlock && !BrowserAdvancedRules.paused(pageHost)
                    val css = HiBrowserFilterEngine.cosmeticCss(pageHost, protectionEnabled)
                    return reply(JSONObject().put("css", css.takeIf { it.length <= 300_000 } ?: "")
                        .put("adBlock", protectionEnabled && !BuildConfig.PLAY_STORE_BUILD)
                        .put("pageSkipper", prefs.pageSkipper && !BuildConfig.PLAY_STORE_BUILD)
                        .put("skipSpeed", siteTools.skipSpeed)
                        .put("autoContinue", siteTools.autoContinue))''', '''                    val pageHost = Uri.parse(client.page().takeIf(::validWebUrl) ?: sender.url).host
                    val enabled = prefs.adBlock
                    return policyReply {
                        val site = BrowserAdvancedRules.snapshot().sites[pageHost?.lowercase()?.trimEnd('.')]
                        val authPage = com.example.auth.SecureWebSessions.isGoogleAuthentication(sender.url) ||
                            com.example.auth.SecureWebSessions.isGoogleAuthentication(client.page())
                        val protectionEnabled = enabled && !authPage && !BrowserAdvancedRules.paused(pageHost)
                        val css = HiBrowserFilterEngine.cosmeticCss(pageHost, protectionEnabled)
                        JSONObject().put("css", css.takeIf { it.length <= 300_000 } ?: "")
                            // The ad shield removes invisible click-hijack links that open ad tabs.
                            // Play builds skip only YouTube, matching the existing YouTube guard.
                            .put("adBlock", protectionEnabled && !(BuildConfig.PLAY_STORE_BUILD &&
                                com.example.ui.screens.isYoutubeHost(pageHost)))
                            .put("skipSpeed", site?.skipSpeed ?: 30)
                            .put("autoContinue", site?.autoContinue ?: true)
                            // Countdown skipping is on in every build; Play builds leave YouTube alone.
                            .put("pageSkipper", prefs.pageSkipper && !authPage && !(BuildConfig.PLAY_STORE_BUILD &&
                                com.example.ui.screens.isYoutubeHost(pageHost)))
                            .put("pageSkipperPref", prefs.pageSkipper)
                            // A tap that lands on an invisible ad layer is passed on to the real control beneath.
                            .put("clickGuard", (protectionEnabled || prefs.popupBlock) && !authPage &&
                                !BrowserAdvancedRules.paused(pageHost))
                    }''', 'per-site helper configuration')
    key = 'main/compatibility/Patched_GeckoBrowserChrome.kt'
    result[key] = replace_once(result[key], 'import androidx.compose.material.icons.Icons', '''import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.util.Locale
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Language''', 'shared platform tools imports')
    result[key] = replace_once(result[key], '    var showMenu by remember', '''
    var platformNotice by remember { mutableStateOf<String?>(null) }
    fun openAddress(value: String) {
        val url = normalizeAddress(value) ?: return
        services?.secureRouting?.leaveTab(coordinator.activeId)
        if (onNavigate != null) onNavigate(url) else coordinator.load(url)
    }
    var offerDefaultAppsSettings by remember { mutableStateOf(false) }
    fun isDefaultBrowser(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 29) context.getSystemService(android.app.role.RoleManager::class.java)
            ?.isRoleHeld(android.app.role.RoleManager.ROLE_BROWSER) == true
        else context.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName == context.packageName
    }.getOrDefault(false)
    fun openDefaultAppsSettings() {
        try { context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
        catch (_: Exception) { platformNotice = "Open Settings > Apps > Default apps > Browser app." }
    }
    // Android's role dialog needs to know which app is asking, so it must be
    // started for a result; a plain startActivity closes it without showing.
    val defaultBrowserRequest = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) {
        if (isDefaultBrowser()) platformNotice = "HiOne is now your default browser."
        else offerDefaultAppsSettings = true
    }
    fun requestDefaultBrowser() {
        if (isDefaultBrowser()) { platformNotice = "HiOne is already your default browser."; return }
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                val roles = context.getSystemService(android.app.role.RoleManager::class.java)
                if (roles != null && roles.isRoleAvailable(android.app.role.RoleManager.ROLE_BROWSER)) {
                    defaultBrowserRequest.launch(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER))
                    return
                }
            }
        } catch (_: Exception) { }
        openDefaultAppsSettings()
    }
    var showMenu by remember''', 'native platform action state')
    result[key] = replace_once(result[key], '            onSetDefaultBrowser = null,', '            onSetDefaultBrowser = { requestDefaultBrowser() },', 'default browser action')
    result[key] = replace_once(result[key], '                HiMenuAction("Find in page", Icons.Default.FindInPage, enabled = onPage, disabledReason = "Open a website to search its text")', '''                HiMenuAction("Translate", Icons.Default.Language, enabled = bookmarkUrl.isNotEmpty(), disabledReason = "Open a website to translate it") {
                    if (HiBrowserTools.isTranslatedPage(bookmarkUrl)) platformNotice = "This page is already translated."
                    else openAddress(HiBrowserTools.translateUrl(bookmarkUrl, HiBrowserTools.translateTargetLanguage(Locale.getDefault())))
                },
                HiMenuAction("Add to home screen", Icons.Default.Add, enabled = bookmarkUrl.isNotEmpty(), disabledReason = "Open a website to add it to your home screen") {
                    platformNotice = if (HiBrowserTools.pinPageShortcut(context, bookmarkUrl, current.title, null))
                        "Shortcut request sent. If it doesn't appear, allow HiOne to add home screen shortcuts in its app settings." else "Your launcher does not support adding shortcuts."
                },
                HiMenuAction("Find in page", Icons.Default.FindInPage, enabled = onPage, disabledReason = "Open a website to search its text")''', 'translation and shortcut actions')
    result[key] = replace_once(result[key], '    if (clearFailed) com.example.ui.theme.AppAlertDialog(', '''    platformNotice?.let { message -> com.example.ui.theme.AppAlertDialog(
        onDismissRequest = { platformNotice = null }, title = { androidx.compose.material3.Text("Browser") },
        text = { androidx.compose.material3.Text(message) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { platformNotice = null }) { androidx.compose.material3.Text("OK") } }) }
    if (offerDefaultAppsSettings) com.example.ui.theme.AppAlertDialog(
        onDismissRequest = { offerDefaultAppsSettings = false },
        title = { androidx.compose.material3.Text("Default browser not changed") },
        text = { androidx.compose.material3.Text("You can choose HiOne in Settings > Default apps > Browser app.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { offerDefaultAppsSettings = false; openDefaultAppsSettings() }) { androidx.compose.material3.Text("Open settings") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = { offerDefaultAppsSettings = false }) { androidx.compose.material3.Text("Not now") } })
    if (clearFailed) com.example.ui.theme.AppAlertDialog(''', 'platform action feedback')
    return result
