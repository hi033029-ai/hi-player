package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.util.LruCache
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Icon
import coil.compose.AsyncImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Site icons for shortcut tiles, history rows and search engines: bundled logos
 * for well-known sites, then favicons the browser saved while visiting a site,
 * then a coloured letter.
 */
internal object WebPagePreviews {
    val pages = androidx.compose.runtime.mutableStateMapOf<String, ImageBitmap>()
    private val order = LinkedHashSet<String>()
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hi-tab-previews").apply { priority = Thread.MIN_PRIORITY }
    }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun save(url: String, image: ImageBitmap) {
        order.remove(url)
        order.add(url)
        // Two names per picture (its address and its tab), and pages visited in one tab must not
        // push out the pictures of the other open tabs.
        if (order.size > 60) order.first().let { order.remove(it); pages.remove(it) }
        pages[url] = image
    }

    /**
     * The tab's own latest picture on this site. Sites often change a page's address after it was
     * pictured (search results do on every load), which would leave the card empty.
     */
    private fun tabKey(tabId: Int, url: String): String? =
        runCatching { Uri.parse(url).host }.getOrNull()?.takeIf { it.isNotBlank() }?.let { "tab:$tabId:$it" }

    /** The picture for a tab's card: of this exact page, else the tab's latest one on the same site. */
    fun forTab(tabId: Int, url: String): ImageBitmap? = pages[url] ?: tabKey(tabId, url)?.let { pages[it] }

    /**
     * Also keeps a small JPEG in the app cache so tab cards still show their page
     * after the app restarts. Callers never pass private tabs. Files are named by
     * a hash, never by the address.
     */
    fun store(context: Context, tabId: Int, url: String, bitmap: Bitmap) {
        val names = listOfNotNull(url, tabKey(tabId, url))
        val image = bitmap.asImageBitmap()
        names.forEach { save(it, image) }
        val dir = directory(context)
        io.execute {
            runCatching {
                dir.mkdirs()
                for (name in names) {
                    val target = File(dir, fileName(name))
                    val temp = File(dir, target.name + ".tmp")
                    temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 72, it) }
                    if (!temp.renameTo(target)) temp.delete()
                }
                dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(200)?.forEach { it.delete() }
            }
        }
    }

    /** Loads saved previews for [tabs] (tab number to address) that are not in memory yet. */
    fun loadSaved(context: Context, tabs: Collection<Pair<Int, String>>) {
        val missing = tabs.filter { (id, url) -> url.isNotBlank() && forTab(id, url) == null }.distinct()
        if (missing.isEmpty()) return
        val dir = directory(context)
        io.execute {
            for ((id, url) in missing) for (name in listOfNotNull(url, tabKey(id, url))) {
                val file = File(dir, fileName(name))
                val bitmap = (if (file.isFile) runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null) ?: continue
                main.post { if (name !in pages) save(name, bitmap.asImageBitmap()) }
                break
            }
        }
    }

    /** Clear browsing data: forget every preview, in memory and on disk. */
    fun clearSaved(context: Context, completion: () -> Unit) {
        val dir = directory(context)
        main.post { pages.clear(); order.clear() }
        io.execute {
            runCatching { dir.deleteRecursively() }
            main.post(completion)
        }
    }

    private fun directory(context: Context) = File(context.applicationContext.cacheDir, "tab_previews_v1")
    private fun fileName(url: String) = java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) } + ".jpg"
}

internal object HiSiteIcons {
    private val bundledData = mapOf(
        "google" to HiSiteIconData.GOOGLE,
        "bing" to HiSiteIconData.BING,
        "duckduckgo" to HiSiteIconData.DUCKDUCKGO,
        "youtube" to HiSiteIconData.YOUTUBE,
        "wikipedia" to HiSiteIconData.WIKIPEDIA,
        "x" to HiSiteIconData.X,
    )
    private val memory = LruCache<String, ImageBitmap>(96)
    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val writer = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hi-favicon-writer").apply { priority = Thread.MIN_PRIORITY }
    }
    private val _revision = MutableStateFlow(0)
    /** Bumps whenever a new favicon is saved so visible icons can refresh. */
    val revision = _revision.asStateFlow()

    fun hostOf(url: String): String? = runCatching { Uri.parse(url.trim()).host }
        .getOrNull()
        ?.lowercase()
        ?.trimEnd('.')
        ?.removePrefix("www.")
        ?.takeIf { it.isNotBlank() }

    private fun bundledKeyForHost(rawHost: String): String? {
        val host = rawHost.removePrefix("m.").removePrefix("mobile.")
        return when {
            host == "google.com" || host.endsWith(".google.com") || Regex("^google\\.[a-z.]{2,6}$").matches(host) -> "google"
            host == "bing.com" || host.endsWith(".bing.com") -> "bing"
            host == "duckduckgo.com" || host.endsWith(".duckduckgo.com") || host == "duck.com" -> "duckduckgo"
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> "youtube"
            host == "wikipedia.org" || host.endsWith(".wikipedia.org") -> "wikipedia"
            host == "x.com" || host.endsWith(".x.com") || host == "twitter.com" || host.endsWith(".twitter.com") -> "x"
            else -> null
        }
    }

    /** A bundled logo by key ("google", "bing", "duckduckgo", …); cheap after the first call. */
    fun bundled(key: String): ImageBitmap? {
        val cacheKey = "@$key"
        memory.get(cacheKey)?.let { return it }
        val data = bundledData[key] ?: return null
        val bitmap = runCatching {
            val bytes = Base64.decode(data, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull() ?: return null
        return bitmap.asImageBitmap().also { memory.put(cacheKey, it) }
    }

    /** Icon already in memory (or bundled) for this address, without touching disk. */
    fun peek(url: String): ImageBitmap? {
        val host = hostOf(url) ?: return null
        bundledKeyForHost(host)?.let { return bundled(it) }
        return memory.get(host)
    }

    /** Full lookup including saved favicons. Call off the main thread. */
    fun load(context: Context, url: String): ImageBitmap? {
        val host = hostOf(url) ?: return null
        bundledKeyForHost(host)?.let { return bundled(it) }
        memory.get(host)?.let { return it }
        if (host in missing) return null
        val file = File(directory(context), fileName(host))
        val bitmap = if (file.isFile) runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() else null
        if (bitmap == null) {
            missing += host
            return null
        }
        return bitmap.asImageBitmap().also { memory.put(host, it) }
    }

    /** Remembers the favicon a page reported so tiles and history rows can show it. */
    fun saveFavicon(context: Context, pageUrl: String, icon: Bitmap?) {
        if (icon == null || icon.isRecycled || icon.width < 16 || icon.height < 16) return
        val host = hostOf(pageUrl) ?: return
        if (bundledKeyForHost(host) != null) return
        val existing = memory.get(host)
        if (existing != null && existing.width >= icon.width) return
        val maxSide = 96
        val copy = runCatching {
            if (icon.width > maxSide || icon.height > maxSide) {
                val scale = maxSide.toFloat() / maxOf(icon.width, icon.height)
                Bitmap.createScaledBitmap(icon, (icon.width * scale).toInt().coerceAtLeast(1), (icon.height * scale).toInt().coerceAtLeast(1), true)
            } else {
                icon.copy(Bitmap.Config.ARGB_8888, false)
            }
        }.getOrNull() ?: return
        memory.put(host, copy.asImageBitmap())
        missing.remove(host)
        _revision.value = _revision.value + 1
        val appContext = context.applicationContext
        writer.execute {
            runCatching {
                val dir = directory(appContext)
                dir.mkdirs()
                File(dir, fileName(host)).outputStream().use { out -> copy.compress(Bitmap.CompressFormat.PNG, 100, out) }
            }
        }
    }

    fun clearSaved(context: Context) {
        memory.evictAll()
        missing.clear()
        writer.execute { runCatching { directory(context.applicationContext).deleteRecursively() } }
        _revision.value = _revision.value + 1
    }

    /** Callback is delivered on the main thread after queued icon writes and deletion. */
    fun clearSavedAndWait(context: Context, completion: (Boolean) -> Unit) {
        memory.evictAll()
        missing.clear()
        _revision.value = _revision.value + 1
        val appContext = context.applicationContext
        writer.execute {
            val success = runCatching {
                val dir = directory(appContext)
                !dir.exists() || dir.deleteRecursively()
            }.getOrDefault(false)
            android.os.Handler(android.os.Looper.getMainLooper()).post { completion(success) }
        }
    }

    private fun directory(context: Context) = File(context.applicationContext.filesDir, "hi_favicons")

    private fun fileName(host: String): String =
        host.filter { it.isLetterOrDigit() || it == '.' || it == '-' }.take(120) + ".png"
}

private val hiSiteLetterColors = listOf(
    0xFF4285F4, 0xFFE53935, 0xFF43A047, 0xFFFB8C00, 0xFF8E24AA, 0xFF00897B, 0xFF3949AB, 0xFF6D4C41,
)

internal fun hiSiteLetterColor(seed: String): Color =
    Color(hiSiteLetterColors[(seed.lowercase().hashCode() and 0x7fffffff) % hiSiteLetterColors.size])

/**
 * A site's logo for [url] (bundled logo → saved favicon), or a coloured first
 * letter of [label] when the site has no icon yet.
 */
@Composable
internal fun HiSiteIcon(
    url: String,
    label: String,
    size: Dp,
    modifier: Modifier = Modifier,
    rounded: Boolean = false,
    allowWebPreview: Boolean = true,
) {
    val context = LocalContext.current
    val preview = if (allowWebPreview) WebPagePreviews.pages[url] else null
    if (preview != null) {
        Image(preview, null, modifier.size(size).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
        return
    }
    val revision by HiSiteIcons.revision.collectAsState()
    val icon by produceState(initialValue = HiSiteIcons.peek(url), url, revision) {
        value = HiSiteIcons.peek(url) ?: withContext(Dispatchers.IO) { HiSiteIcons.load(context, url) }
    }
    val shape = if (rounded) RoundedCornerShape(size * 0.28f) else CircleShape
    val uri = androidx.compose.runtime.remember(url) { runCatching { java.net.URI(url) }.getOrNull() }
    val host = uri?.host.orEmpty().lowercase()
    val web = allowWebPreview && uri?.scheme == "https" && uri.rawUserInfo == null && host.isNotBlank()
    val videoId = if (web) when (host) {
        "youtu.be" -> uri?.path?.removePrefix("/")
        "youtube.com", "www.youtube.com", "m.youtube.com" -> when {
            uri?.path == "/watch" -> Uri.parse(url).getQueryParameter("v")
            uri?.path?.startsWith("/shorts/") == true -> uri.path.substringAfter("/shorts/").substringBefore('/')
            else -> null
        }
        else -> null
    } else null
    val artwork = when {
        videoId?.matches(Regex("[A-Za-z0-9_-]{11}")) == true -> "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        web && icon == null -> "https://${uri?.rawAuthority}/favicon.ico"
        else -> null
    }
    Box(modifier.size(size).clip(shape).background(com.example.ui.theme.LocalHiPalette.current.surfaceElevated),
        contentAlignment = Alignment.Center) {
        val image = icon
        if (image != null) Image(image, null, Modifier.size(size).padding(size * .12f), contentScale = ContentScale.Fit)
        else Icon(Icons.Default.Language, null, Modifier.size(size * .6f), tint = com.example.ui.theme.LocalHiPalette.current.textSecondary)
        if (artwork != null) AsyncImage(artwork, null, Modifier.size(size), contentScale = if (videoId != null) ContentScale.Crop else ContentScale.Fit)
    }
}

/** A search engine's logo, by its display name ("Google", "Bing", "DuckDuckGo"). */
@Composable
internal fun HiProviderIcon(name: String, size: Dp, modifier: Modifier = Modifier) {
    val bitmap = HiSiteIcons.bundled(name.lowercase().replace(" ", ""))
    if (bitmap != null) {
        Box(
            modifier = modifier.size(size),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                bitmap = bitmap,
                contentDescription = name,
                contentScale = ContentScale.Fit,
                filterQuality = FilterQuality.Medium,
                modifier = Modifier.size(size).padding(size * 0.14f),
            )
        }
    } else {
        val color = hiSiteLetterColor(name)
        Box(
            modifier = modifier.size(size),
            contentAlignment = Alignment.Center,
        ) {
            Text(name.take(1), color = color, fontSize = (size.value * 0.45f).sp, fontWeight = FontWeight.Bold)
        }
    }
}
