package com.example.browser.gecko

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.BuildConfig
import com.example.ui.screens.BrowserAdvancedRules
import com.example.ui.screens.HiBrowserFilterEngine
import com.example.ui.screens.HiBrowserStore
import java.util.WeakHashMap
import java.util.concurrent.Executors
import org.json.JSONObject
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.WebExtension

/** First-party, APK-bundled bridge. No cookies, headers, history or URLs leave the process. */
internal object GeckoFeatureBridge {
    const val EXTENSION_ID = "hi-browser@hi-player.local"
    private const val APP = "hi_player"
    private data class Client(val page: () -> String, val media: (String, String?, String?) -> Unit, val reader: (String) -> Unit, val playback: (Boolean) -> Unit)
    private val clients = WeakHashMap<GeckoSession, Client>()
    private val ports = WeakHashMap<GeckoSession, WebExtension.Port>()
    private val waiting = WeakHashMap<GeckoSession, (Boolean) -> Unit>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "gecko-filters").apply { isDaemon = true } }
    private var runtime: GeckoRuntime? = null
    private var context: Context? = null
    private var store: HiBrowserStore? = null
    private var extension: WebExtension? = null
    private var installing = false
    private var generation = 0
    var ready by mutableStateOf(false)
        private set

    fun validWebUrl(value: String): Boolean = runCatching {
        if (value.length !in 1..8192) return@runCatching false
        val uri = java.net.URI(value)
        uri.scheme?.lowercase() in setOf("https", "http") && !uri.host.isNullOrBlank() &&
            uri.userInfo == null && (uri.port == -1 || uri.port in 1..65535)
    }.getOrDefault(false)

    fun bind(context: Context, runtime: GeckoRuntime, session: GeckoSession,
             page: () -> String, media: (String, String?, String?) -> Unit, reader: (String) -> Unit, playback: (Boolean) -> Unit) {
        check(Looper.myLooper() == Looper.getMainLooper())
        this.context = context.applicationContext
        this.runtime = runtime
        if (store == null) store = HiBrowserStore(context.applicationContext)
        clients[session] = Client(page, media, reader, playback)
        extension?.let { session.webExtensionController.setMessageDelegate(it, delegate, APP) }
        ensure()
    }
    fun unbind(session: GeckoSession) {
        downloadClicks.remove(session)
        blockedPopups.remove(session)
        ports.remove(session)?.disconnect()
        clients.remove(session)
        waiting.remove(session)
        extension?.let { session.webExtensionController.setMessageDelegate(it, null, APP) }
    }
    private fun sameDocument(senderUrl: String, reported: String, current: String): Boolean {
        if (!validWebUrl(reported) || reported.substringBefore('#') != current.substringBefore('#')) return false
        val sender = Uri.parse(senderUrl)
        val page = Uri.parse(reported)
        return sender.scheme == page.scheme && sender.encodedAuthority == page.encodedAuthority
    }
    private data class Tap(val page: String, val href: String, val at: Long)
    private val downloadClicks = WeakHashMap<GeckoSession, Tap>()
    /** When this tab last had a page popup blocked; an ad script's tap hijack. */
    private val blockedPopups = WeakHashMap<GeckoSession, Long>()
    fun clearDownloadClick(session: GeckoSession) { downloadClicks.remove(session) }
    fun notePopupBlocked(session: GeckoSession) { blockedPopups[session] = android.os.SystemClock.elapsedRealtime() }
    /**
     * A tapped link opens only itself. A window to some third site fired by that same tap is an
     * ad script hijacking the tap. Reads the fresh tap without using it up, so the link's own
     * tab still opens.
     */
    fun hijacksTappedLink(session: GeckoSession, target: String, page: String): Boolean {
        val click = downloadClicks[session] ?: return false
        if (android.os.SystemClock.elapsedRealtime() - click.at !in 0L..1000L) return false
        val link = click.href
        if (!validWebUrl(link) || !validWebUrl(target) ||
            link.substringBefore('#') == page.substringBefore('#')) return false
        val host = Uri.parse(target).host
        return !HiBrowserFilterEngine.sameSite(host, Uri.parse(link).host) &&
            !HiBrowserFilterEngine.sameSite(host, Uri.parse(page).host)
    }
    fun consumeDownloadClick(session: GeckoSession, page: String, target: String, matchLink: Boolean): Boolean {
        val click = downloadClicks[session] ?: return false
        val matched = click.page.substringBefore('#') == page.substringBefore('#') &&
            android.os.SystemClock.elapsedRealtime() - click.at in 0L..1000L &&
            (!matchLink || !validWebUrl(click.href) ||
                click.href.substringBefore('#') == target.substringBefore('#'))
        // An ad popup fired by the same tap must not use up the tap meant for the link.
        if (matched) downloadClicks.remove(session)
        return matched
    }
    fun mediaCommand(session: GeckoSession, command: String): Boolean {
        val port = ports[session] ?: return false
        return runCatching { port.postMessage(JSONObject().put("command", command)); true }.getOrDefault(false)
    }
    fun requestReader(session: GeckoSession): Boolean {
        val port = ports[session] ?: return false
        return runCatching { port.postMessage(JSONObject().put("command", "reader")); true }.getOrDefault(false)
    }
    fun cancel(session: GeckoSession) { waiting.remove(session) }
    fun afterReady(session: GeckoSession, complete: (Boolean) -> Unit) {
        if (ready) { complete(true); return }
        waiting[session] = complete
        ensure()
    }
    private fun ensure() {
        if (ready || installing) return
        val app = context ?: return
        val engine = runtime ?: return
        installing = true
        val token = ++generation
        main.postDelayed({ if (token == generation && installing) finish(token, null) }, 15_000)
        worker.execute {
            val loaded = runCatching { HiBrowserFilterEngine.load(app); true }.getOrDefault(false)
            main.post {
                if (token != generation || !installing) return@post
                if (!loaded) { finish(token, null); return@post }
                engine.webExtensionController.ensureBuiltIn("resource://android/assets/hi-gecko/", EXTENSION_ID)
                    .accept({ installed ->
                        if (installed == null) finish(token, null)
                        else engine.webExtensionController.setAllowedInPrivateBrowsing(installed, true)
                            .accept({ enabled -> finish(token, enabled) }, { finish(token, null) })
                    }, { finish(token, null) })
            }
        }
    }
    private fun finish(token: Int, value: WebExtension?) {
        if (token != generation || !installing) return
        installing = false
        ready = value != null
        extension = value
        if (value != null) {
            value.setMessageDelegate(delegate, APP)
            clients.keys.toList().forEach { it.webExtensionController.setMessageDelegate(value, delegate, APP) }
        }
        val callbacks = waiting.values.toList()
        waiting.clear()
        callbacks.forEach { it(ready) }
    }
    // GeckoView's native-message callback accepts primitive replies; returning a JSONObject
    // produces "Invalid event data for callback" and can leave blocking webRequest calls pending.
    private fun reply(value: JSONObject): GeckoResult<Any> = GeckoResult.fromValue<Any>(value.toString())
    private val delegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            val sender = port.sender
            val session = sender.session ?: return
            if (sender.webExtension.id != EXTENSION_ID || sender.environmentType != WebExtension.MessageSender.ENV_TYPE_CONTENT_SCRIPT || !clients.containsKey(session)) { port.disconnect(); return }
            clearDownloadClick(session)
            ports.put(session, port)?.disconnect()
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, source: WebExtension.Port) {
                    if (ports[session] === source) onMessage(APP, message, source.sender)
                }
                override fun onDisconnect(source: WebExtension.Port) {
                    if (ports[session] === source) { clearDownloadClick(session); ports.remove(session); clients[session]?.reader?.invoke("") }
                }
            })
        }
        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
            if (nativeApp != APP || sender.webExtension.id != EXTENSION_ID || message !is JSONObject) return null
            val prefs = store ?: return null
            if (sender.environmentType == WebExtension.MessageSender.ENV_TYPE_EXTENSION) {
                if (message.optString("kind") != "request") return null
                val url = message.optString("url")
                val page = message.optString("page").takeIf(::validWebUrl)
                // Top-level document decisions belong to the session navigation delegate.
                if (message.optBoolean("main", false)) return reply(JSONObject().put("blocked", false))
                val blocked = validWebUrl(url) && HiBrowserFilterEngine.shouldBlock(
                    Uri.parse(url), prefs.adBlock, page?.let { Uri.parse(it).host }, false)
                return reply(JSONObject().put("blocked", blocked))
            }
            if (sender.environmentType != WebExtension.MessageSender.ENV_TYPE_CONTENT_SCRIPT) return null
            val client = sender.session?.let { clients[it] } ?: return null
            when (message.optString("kind")) {
                "bootstrap" -> {
                    val pageHost = Uri.parse(sender.url).host
                    val siteTools = BrowserAdvancedRules.siteTools(pageHost)
                    val protectionEnabled = prefs.adBlock && !BrowserAdvancedRules.paused(pageHost)
                    val css = HiBrowserFilterEngine.cosmeticCss(pageHost, protectionEnabled)
                    return reply(JSONObject().put("css", css.takeIf { it.length <= 300_000 } ?: "")
                        .put("adBlock", protectionEnabled && !BuildConfig.PLAY_STORE_BUILD)
                        .put("pageSkipper", prefs.pageSkipper && !BuildConfig.PLAY_STORE_BUILD)
                        .put("skipSpeed", siteTools.skipSpeed)
                        .put("autoContinue", siteTools.autoContinue))
                }
                "reader" -> {
                    if (sender.url.substringBefore('#') != client.page().substringBefore('#')) return null
                    client.reader(message.optString("text").take(150_000))
                    return reply(JSONObject().put("ok", true))
                }
                "download-click" -> {
                    val session = sender.session ?: return null
                    val page = client.page()
                    if (sameDocument(sender.url, message.optString("page"), page))
                        downloadClicks[session] = Tap(page, message.optString("target"), android.os.SystemClock.elapsedRealtime())
                }
                "rescue-tap" -> {
                    // The page cancelled a tap on a real link and tried to open a popup,
                    // which was blocked: the classic ad hijack that makes links "not click".
                    // Follow the link the person tapped, unless it is itself an ad.
                    val session = sender.session ?: return null
                    val page = client.page()
                    val blockedAt = blockedPopups[session] ?: return null
                    if (!sameDocument(sender.url, message.optString("page"), page)) return null
                    // When an invisible layer took the tap, the page lists every real link under the
                    // finger, topmost first: follow the first that is not itself an ad. When the page
                    // cancelled a tap on the link itself, only that link is followed. A covered tap
                    // needs a popup blocked right after it, not one from earlier.
                    val covered = message.optString("reason") == "covered"
                    if (android.os.SystemClock.elapsedRealtime() - blockedAt !in 0L..(if (covered) 1200L else 2500L)) return null
                    val offered = message.optJSONArray("hrefs")
                    val candidates = ArrayList<String>(8)
                    message.optString("href").takeIf { it.isNotEmpty() }?.let { candidates.add(it) }
                    if (covered && offered != null) {
                        for (i in 0 until minOf(offered.length(), 8)) {
                            offered.optString(i).takeIf { it.isNotEmpty() && it !in candidates }?.let { candidates.add(it) }
                        }
                    }
                    val href = (if (covered) candidates else candidates.take(1)).firstOrNull {
                        validWebUrl(it) && it.substringBefore('#') != page.substringBefore('#') &&
                            !(prefs.adBlock && HiBrowserFilterEngine.shouldBlock(Uri.parse(it), true, Uri.parse(page).host, true))
                    } ?: return null
                    blockedPopups.remove(session)
                    session.load(GeckoSession.Loader().uri(href).referrer(page))
                    return reply(JSONObject().put("ok", true))
                }
                "clear-download-click" -> {
                    val session = sender.session ?: return null
                    if (sameDocument(sender.url, message.optString("page"), client.page()))
                        clearDownloadClick(session)
                }
                "media-modes" -> {
                    val session = sender.session ?: return null
                    if (!sameDocument(sender.url, message.optString("page"), client.page())) return null
                    BrowserMediaControls.current?.takeIf { it.tab === session }?.setModes(
                        message.optBoolean("canRepeat"), message.optBoolean("repeat"), message.optBoolean("canShuffle"), message.optBoolean("shuffle"))
                    return reply(JSONObject().put("ok", true))
                }
                "video-playback" -> {
                    if (!sameDocument(sender.url, message.optString("page"), client.page())) return null
                    client.playback(message.optBoolean("playing", false))
                    return reply(JSONObject().put("ok", true))
                }
                "media" -> {
                    if (sender.url.substringBefore('#') != client.page().substringBefore('#')) return null
                    val url = message.optString("url")
                    if (prefs.videoHandoff && validWebUrl(url)) {
                        val mime = message.optString("mime").substringBefore(';').take(120)
                            .takeIf { it.startsWith("video/") || it.startsWith("audio/") }
                        client.media(url, mime, message.optString("title").take(500).takeIf { it.isNotBlank() })
                    }
                    return reply(JSONObject().put("ok", true))
                }
            }
            return null
        }
    }
}
