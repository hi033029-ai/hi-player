package com.example.playback

import com.example.ui.WebVideoHandoff
import org.junit.Assert.*
import org.junit.Test

class WebVideoHandoffTest {
    @Test fun aVideoThatPlaysCanBeOpenedAgain() {
        WebVideoHandoff.begin("https://cdn.example/a.mp4", "https://site.example/plays", 30_000)
        assertEquals(30_000L, WebVideoHandoff.startPosition("https://cdn.example/a.mp4"))
        assertNull(WebVideoHandoff.startPosition("https://cdn.example/other.mp4"))
        WebVideoHandoff.started()
        assertFalse(WebVideoHandoff.returnToPage())
        assertTrue(WebVideoHandoff.allows("https://site.example/plays"))
    }

    @Test fun aVideoHiOneCannotPlayCarriesOnOnItsPage() {
        WebVideoHandoff.begin("https://cdn.example/b.mp4", "https://site.example/refused#top", 2_000)
        assertNull("the start is left to HiOne's own resume", WebVideoHandoff.startPosition("https://cdn.example/b.mp4"))
        WebVideoHandoff.refused()
        assertNull(WebVideoHandoff.opening)
        assertFalse(WebVideoHandoff.allows("https://site.example/refused"))
        assertTrue(WebVideoHandoff.returnToPage())
        assertFalse("only once", WebVideoHandoff.returnToPage())
    }

    @Test fun leavingWhileItLoadsGivesTheVideoBackWithoutStartingIt() {
        WebVideoHandoff.begin("https://cdn.example/c.mp4", "https://site.example/slow", 0)
        assertFalse(WebVideoHandoff.returnToPage())
        assertFalse(WebVideoHandoff.allows("https://site.example/slow"))
        assertTrue(WebVideoHandoff.allows("https://site.example/another"))
    }
}
