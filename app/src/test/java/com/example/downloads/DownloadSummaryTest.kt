package com.example.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadSummaryTest {
    private fun download(id: Long, name: String, status: BrowserDownloadStatus) =
        BrowserDownload(id, name, "https://files.example/$name", "video/x-matroska", status = status,
            savedUri = if (status == BrowserDownloadStatus.COMPLETED) "content://test/$id" else null)

    @Test fun cancellingLeavesNoNotificationWhateverWasDownloadedBefore() {
        val cancelled = download(1, "film.mkv", BrowserDownloadStatus.CANCELLED)
        assertNull(DownloadSummary.of(listOf(cancelled), emptySet()))
        assertNull(DownloadSummary.of(emptyList(), setOf(1)))
        val before = listOf(download(2, "old.mkv", BrowserDownloadStatus.COMPLETED), download(3, "older.mkv", BrowserDownloadStatus.FAILED))
        assertNull(DownloadSummary.of(listOf(cancelled) + before, emptySet()))
    }

    @Test fun onlyWhatJustFinishedIsNamed() {
        val items = listOf(download(1, "new.mkv", BrowserDownloadStatus.COMPLETED), download(2, "old.mkv", BrowserDownloadStatus.COMPLETED))
        val one = DownloadSummary.of(items, setOf(1))!!
        assertEquals("new.mkv", one.card.title)
        assertEquals("Download complete", one.card.detail)
        assertEquals(1L, one.playId)
        val two = DownloadSummary.of(items, setOf(1, 2))!!
        assertEquals("2 files downloaded", two.card.title)
        assertNull(two.playId)
    }

    @Test fun aFailureOffersRetryAndAPausedDownloadResume() {
        val failed = DownloadSummary.of(listOf(download(1, "film.mkv", BrowserDownloadStatus.FAILED)), setOf(1))!!
        assertEquals(1L, failed.retryId)
        assertEquals("Failed · tap Retry", failed.card.detail)
        val paused = DownloadSummary.of(listOf(download(1, "film.mkv", BrowserDownloadStatus.PAUSED)), emptySet())!!
        assertTrue(paused.resume)
        assertEquals(1L, paused.controlId)
    }
}
