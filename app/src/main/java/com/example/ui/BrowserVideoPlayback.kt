package com.example.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * What the video in the visible browser tab is doing, so leaving the app can open
 * picture-in-picture and the window's Play/Pause button can reach the page.
 * Set only while the browser is on screen; main thread only.
 */
object BrowserVideoPlayback {
    var playing by mutableStateOf(false)
    var togglePlayback: (() -> Boolean)? = null

    fun clear() {
        playing = false
        togglePlayback = null
    }
}
