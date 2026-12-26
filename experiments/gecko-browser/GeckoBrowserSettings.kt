package com.example.browser.gecko

import android.content.Context
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.ui.screens.HiBrowserStore

/** Applies only settings which the experimental Gecko implementation actually supports. */
internal class GeckoBrowserSettings(
    initialDark: Boolean,
    initialZoom: Int,
    initialPopupBlock: Boolean,
    private val applyAppearance: (Boolean, Int, Float) -> Unit,
    private val saveAppearance: (Boolean, Int) -> Unit,
    private val savePopupBlock: (Boolean) -> Unit,
    initialAdBlock: Boolean = true,
    initialPageSkipper: Boolean = true,
    initialYoutubeAdSkip: Boolean = true,
    initialVideoHandoff: Boolean = true,
    private val saveContentPreferences: (Boolean, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    initialPlayInHiOne: Boolean = true,
    private val savePlayInHiOne: (Boolean) -> Unit = {},
) {
    var dark by mutableStateOf(initialDark)
        private set
    var zoom by mutableIntStateOf(initialZoom.coerceIn(80, 200))
        private set
    var popupBlock by mutableStateOf(initialPopupBlock)
        private set
    var adBlock by mutableStateOf(initialAdBlock)
        private set
    var pageSkipper by mutableStateOf(initialPageSkipper)
        private set
    var youtubeAdSkip by mutableStateOf(initialYoutubeAdSkip)
        private set
    var videoHandoff by mutableStateOf(initialVideoHandoff)
        private set
    /** A video started on a website opens in HiOne's player. */
    var playInHiOne by mutableStateOf(initialPlayInHiOne)
        private set
    var contentNeedsReload by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var scale = 1f

    @MainThread fun applySystemScale(value: Float, appDark: Boolean = dark) {
        dark = appDark
        val newScale = value.takeIf { it.isFinite() && it > 0f } ?: 1f
        scale = newScale
        failed = runCatching { applyAppearance(dark, zoom, scale) }.isFailure
    }

    @MainThread fun setAppearance(newDark: Boolean, newZoom: Int) {
        val bounded = newZoom.coerceIn(80, 200)
        val previousDark = dark
        val previousZoom = zoom
        try {
            applyAppearance(newDark, bounded, scale)
            saveAppearance(newDark, bounded)
            dark = newDark
            zoom = bounded
            failed = false
        } catch (_: Exception) {
            runCatching { applyAppearance(previousDark, previousZoom, scale) }
            failed = true
        }
    }
    @MainThread fun changePopupBlock(value: Boolean) {
        try { savePopupBlock(value); popupBlock = value; failed = false }
        catch (_: Exception) { failed = true }
    }
    @MainThread fun changePlayInHiOne(value: Boolean) {
        try { savePlayInHiOne(value); playInHiOne = value; failed = false }
        catch (_: Exception) { failed = true }
    }
    @MainThread fun changeAdBlock(value: Boolean) = updateContent(value, pageSkipper, youtubeAdSkip, videoHandoff, requiresReload = true)
    @MainThread fun changePageSkipper(value: Boolean) = updateContent(adBlock, value, youtubeAdSkip, videoHandoff, requiresReload = true)
    @MainThread fun changeYoutubeAdSkip(value: Boolean) = updateContent(adBlock, pageSkipper, value, videoHandoff, requiresReload = true)
    @MainThread fun changeVideoHandoff(value: Boolean) = updateContent(adBlock, pageSkipper, youtubeAdSkip, value, requiresReload = false)
    @MainThread fun markContentApplied() { contentNeedsReload = false }

    private fun updateContent(adBlock: Boolean, pageSkipper: Boolean, youtubeAdSkip: Boolean, videoHandoff: Boolean, requiresReload: Boolean) {
        try {
            saveContentPreferences(adBlock, pageSkipper, youtubeAdSkip, videoHandoff)
            this.adBlock = adBlock
            this.pageSkipper = pageSkipper
            this.youtubeAdSkip = youtubeAdSkip
            this.videoHandoff = videoHandoff
            if (requiresReload) contentNeedsReload = true
            failed = false
        } catch (_: Exception) { failed = true }
    }
}

internal fun createGeckoBrowserSettings(context: Context, store: HiBrowserStore): GeckoBrowserSettings =
    GeckoBrowserSettings(store.darkMode, store.textZoom, store.popupBlock,
        applyAppearance = { dark, zoom, scale -> GeckoAppearance.apply(context, dark, zoom, scale) },
        saveAppearance = { dark, zoom -> store.darkMode = dark; store.textZoom = zoom },
        savePopupBlock = { store.popupBlock = it },
        initialAdBlock = store.adBlock,
        initialPageSkipper = store.pageSkipper,
        initialYoutubeAdSkip = store.youtubeAdSkip,
        initialVideoHandoff = store.videoHandoff,
        saveContentPreferences = { adBlock, pageSkipper, youtubeAdSkip, videoHandoff ->
            store.adBlock = adBlock
            store.pageSkipper = pageSkipper
            store.youtubeAdSkip = youtubeAdSkip
            store.videoHandoff = videoHandoff
        },
        initialPlayInHiOne = store.autoPlayInPlayer,
        savePlayInHiOne = { store.autoPlayInPlayer = it },
    )
