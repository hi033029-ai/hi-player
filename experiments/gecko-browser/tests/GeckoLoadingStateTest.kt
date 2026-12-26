package com.example.browser.gecko

import org.junit.Assert.*
import org.junit.Test

class GeckoLoadingStateTest {
    private val initial = GeckoTabSnapshot(1, false)

    @Test fun loadingBeginsImmediatelyAndUsesRealClampedProgress() {
        val start = GeckoLoadingState.start(initial, "https://example.org")
        assertTrue(start.loading)
        assertEquals(0, start.progress)
        assertEquals(37, GeckoLoadingState.progress(start, 37).progress)
        assertEquals(100, GeckoLoadingState.progress(start, 120).progress)
        assertEquals(0, GeckoLoadingState.progress(start, -1).progress)
    }
    @Test fun locationsUpdateForRedirectsAndSinglePageNavigation() {
        val start = GeckoLoadingState.start(initial, "https://example.org")
        val moved = GeckoLoadingState.location(start, "https://example.org/next")
        assertEquals("https://example.org/next", moved.url)
        assertSame(moved, GeckoLoadingState.location(moved, null))
    }
    @Test fun failuresEndLoadingWithoutShowingErrorDetails() {
        val start = GeckoLoadingState.start(initial, "https://example.org")
        val failed = GeckoLoadingState.error(start, GeckoPageError.SECURITY)
        assertFalse(failed.loading)
        assertEquals(GeckoPageError.SECURITY, failed.error)
        assertTrue(failed.loadFailed)
        assertEquals(GeckoPageError.SECURITY, GeckoLoadingState.stop(failed, false).error)
    }
    @Test fun successfulStopDoesNotEraseAReportedError() {
        val failed = GeckoLoadingState.error(GeckoLoadingState.start(initial, "https://example.org"), GeckoPageError.NETWORK)
        assertEquals(GeckoPageError.NETWORK, GeckoLoadingState.stop(failed, true).error)
    }
    @Test fun freshNavigationClearsOldFailure() {
        val failed = GeckoLoadingState.error(initial, GeckoPageError.RENDERER)
        val next = GeckoLoadingState.start(failed, "https://example.org")
        assertNull(next.error)
        assertTrue(next.loading)
    }
    @Test fun aLinkThatBecomesADownloadLeavesTheTabOnItsPage() {
        val page = initial.copy(url = "https://films.example/page", title = "Films", secure = true, progress = 100)
        val opening = GeckoLoadingState.start(page, "https://files.example/film.mkv")
        val after = GeckoLoadingState.download(opening, page)
        assertEquals("Reload must not ask for the file again", "https://films.example/page", after.url)
        assertEquals("Films", after.title)
        assertTrue(after.secure)
        assertFalse(after.loading)
        assertNull(after.error)
        // A file pasted into an empty tab leaves the start page; one from inside a page changes nothing.
        assertEquals("", GeckoLoadingState.download(GeckoLoadingState.start(initial, "https://files.example/film.mkv"), initial).url)
        assertEquals("https://films.example/page", GeckoLoadingState.download(page, null).url)
    }
    @Test fun interceptedNavigationStopsTheLoadingIndicator() {
        val state = GeckoLoadingState.cancel(GeckoLoadingState.start(initial, "https://example.org"))
        assertFalse(state.loading)
        assertNull(state.error)
    }
    @Test fun explicitStopRemainsCancelledWhenGeckoReportsAnUnsuccessfulPageStop() {
        val loading = GeckoLoadingState.start(initial, "https://example.org")
        val stopped = GeckoLoadingState.stop(loading, success = false, userCancelled = true)
        assertFalse(stopped.loading)
        assertFalse(stopped.loadFailed)
        assertNull(stopped.error)
    }
    @Test fun stopWithoutSpecificFailureIsNotReportedAsSuccess() {
        val stopped = GeckoLoadingState.stop(GeckoLoadingState.start(initial, "https://example.org"), false)
        assertFalse(stopped.loading)
        assertTrue(stopped.loadFailed)
        assertEquals(GeckoPageError.CONTENT, stopped.error)
    }
    @Test fun newNavigationAndErrorsClearVerifiedSecurity() {
        val verified = initial.copy(url = "https://example.org", secure = true)
        assertFalse(GeckoLoadingState.start(verified, "http://example.org").secure)
        assertFalse(GeckoLoadingState.location(verified, "http://other.example").secure)
        assertFalse(GeckoLoadingState.error(verified, GeckoPageError.SECURITY).secure)
        assertFalse(GeckoLoadingState.stop(verified, false).secure)
        assertTrue(GeckoLoadingState.location(verified, null).secure)
    }
}
