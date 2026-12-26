package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * A website video on its way into HiOne's player, and the pages whose videos HiOne could not play.
 * Those are left to the website, so pressing play there always works. In memory only; main thread only.
 */
internal object WebVideoHandoff {
    class Video(val url: String, val page: String, val positionMs: Long)

    /** Opened in HiOne but not playing yet. */
    var opening by mutableStateOf<Video?>(null)
        private set
    private val websiteOnly = LinkedHashSet<String>()
    private var returning = false

    fun allows(page: String): Boolean = key(page) !in websiteOnly

    fun begin(url: String, page: String, positionMs: Long) {
        returning = false
        opening = Video(url, page, positionMs)
    }

    /** Where the page had got to; null at the start, so HiOne continues where it left off itself. */
    fun startPosition(url: String): Long? = opening?.takeIf { it.url == url && it.positionMs >= 10_000 }?.positionMs

    fun started() { opening = null }

    /** HiOne can't play it: the page carries on when the browser is back on screen. */
    fun refused() {
        val video = opening ?: return
        leaveToWebsite(video)
        returning = true
    }

    /**
     * The browser is on screen again. True when the page should carry on playing. A video that was
     * still loading when the person came back is left to the website too, without starting it.
     */
    fun returnToPage(): Boolean {
        opening?.let(::leaveToWebsite)
        return returning.also { returning = false }
    }

    private fun leaveToWebsite(video: Video) {
        opening = null
        websiteOnly += key(video.page)
        if (websiteOnly.size > 50) websiteOnly.remove(websiteOnly.first())
    }

    private fun key(page: String) = page.substringBefore('#')
}
