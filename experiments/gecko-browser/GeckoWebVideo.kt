package com.example.browser.gecko

import com.example.model.StreamUrlClassifier
import com.example.model.StreamUrlResult
import com.example.ui.screens.BrowserVideoPolicy
import com.example.ui.screens.isHiBrowserYoutube
import org.json.JSONArray
import org.json.JSONObject

/** A video someone started on a website, as the page script (web-video.js) reports it. */
internal data class GeckoWebVideo(
    /** The page that holds the player: the tab's own, or a frame in it. */
    val page: String,
    /** Addresses to play it from, best first: its file, or the streams its player loaded. */
    val sources: List<Source>,
    /** The servers that sent this page video or sound. */
    val servers: List<String>,
    val userAgent: String,
    val positionMs: Long,
) {
    data class Source(val url: String, val mimeType: String?)

    /** The first address HiOne can play that is not an ad; null leaves the video to the website. */
    fun playable(blocked: (String) -> Boolean): StreamUrlResult? = sources.firstNotNullOfOrNull { source ->
        if (BrowserVideoPolicy.isAdUrl(source.url) || isHiBrowserYoutube(source.url) || blocked(source.url)) null
        else StreamUrlClassifier.classifyResolvedMediaUrl(source.url, source.mimeType, trustAsDirectSource = true)
            .takeIf { it.isPlayableInHiPlayer }
    }

    companion object {
        private val streamTypes = setOf("application/vnd.apple.mpegurl", "application/x-mpegurl", "application/dash+xml")

        /** Reads a page's message; null when it names no usable address. */
        fun read(message: JSONObject): GeckoWebVideo? {
            val page = message.optString("page").takeIf(GeckoFeatureBridge::validWebUrl) ?: return null
            val types = message.optJSONArray("types")
            val sources = texts(message.optJSONArray("urls")).mapIndexedNotNull { index, url ->
                val mime = types?.optString(index).orEmpty().lowercase()
                // Playlists often come as text/plain: then the address says what it is.
                if (GeckoFeatureBridge.validWebUrl(url)) Source(url, mime.takeIf { it.startsWith("video/") || it in streamTypes }) else null
            }
            if (sources.isEmpty()) return null
            return GeckoWebVideo(page, sources, texts(message.optJSONArray("servers")).filter(GeckoFeatureBridge::validWebUrl),
                message.optString("userAgent").takeIf { agent -> agent.length <= 400 && agent.all { it in ' '..'~' } }.orEmpty(),
                message.optLong("position").coerceAtLeast(0))
        }

        private fun texts(array: JSONArray?): List<String> =
            if (array == null) emptyList() else (0 until minOf(array.length(), 8)).map { array.optString(it) }
    }
}
