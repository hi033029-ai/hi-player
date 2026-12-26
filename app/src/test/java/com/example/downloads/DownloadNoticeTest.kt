package com.example.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadNoticeTest {
    private fun download(id: Long, name: String, status: BrowserDownloadStatus, mime: String = "video/x-matroska") =
        BrowserDownload(id, name, "https://files.example/$name", mime, status = status,
            savedUri = if (status == BrowserDownloadStatus.COMPLETED) "content://test/$id" else null)

    @Test fun everyFinishedFileIsNamedAndNeverCounted() {
        // The downloads list has the newest first, and keeps what was downloaded before.
        val items = listOf(download(3, "book.pdf", BrowserDownloadStatus.COMPLETED, "application/pdf"),
            download(2, "second.mkv", BrowserDownloadStatus.COMPLETED)) +
            (100L..121L).map { download(it, "old $it.mkv", BrowserDownloadStatus.COMPLETED) }
        val notices = DownloadNotice.forEnded(items, setOf(2, 3))
        assertEquals(listOf("second.mkv", "book.pdf"), notices.map { it.card.title })
        assertEquals(listOf(2L, 3L), notices.map { it.fileId })
        assertTrue(notices.all { it.card.detail == "Download complete" })
        assertTrue(notices.first().playable)
        assertFalse("A document has no Play button", notices.last().playable)
    }

    @Test fun cancellingLeavesNoNotificationWhateverWasDownloadedBefore() {
        val items = listOf(download(1, "film.mkv", BrowserDownloadStatus.CANCELLED),
            download(2, "old.mkv", BrowserDownloadStatus.COMPLETED), download(3, "older.mkv", BrowserDownloadStatus.FAILED))
        assertEquals(emptyList<DownloadNotice>(), DownloadNotice.forEnded(items, emptySet()))
        assertEquals("Failed, then cancelled", emptyList<DownloadNotice>(), DownloadNotice.forEnded(items, setOf(1)))
        assertNull(DownloadNotice.forPaused(items))
    }

    @Test fun aFailedFileSaysWhatItsButtonDoes() {
        val failed = download(1, "film.mkv", BrowserDownloadStatus.FAILED)
        assertEquals("Retry", DownloadNotice.forEnded(listOf(failed), setOf(1)).single().retryLabel)
        val kept = failed.copy(ephemeral = true, resumable = true, downloadedBytes = 45, totalBytes = 100)
        val stopped = DownloadNotice.forEnded(listOf(kept), setOf(1)).single()
        assertEquals("Resume", stopped.retryLabel)
        assertEquals("Stopped at 45% · tap Resume to continue", stopped.card.detail)
        assertNull(DownloadNotice.forEnded(listOf(kept.copy(resumable = false)), setOf(1)).single().retryLabel)
    }

    @Test fun pausedDownloadsOfferResume() {
        val one = DownloadNotice.forPaused(listOf(download(1, "film.mkv", BrowserDownloadStatus.PAUSED)))!!
        assertTrue(one.resume)
        assertEquals("film.mkv", one.card.title)
        assertEquals(1L, one.fileId)
        assertNull(DownloadNotice.forPaused(listOf(1L, 2L).map { download(it, "$it.mkv", BrowserDownloadStatus.PAUSED) })!!.fileId)
    }
}
