package com.example.downloads

import com.example.notifications.NotificationCards

/** A notification about downloads that are no longer running. */
internal data class DownloadNotice(
    val card: NotificationCards.Card,
    /** The one file it is about; null for several paused downloads together. */
    val fileId: Long?,
    /** Offers Resume: for [fileId], or for every paused download. */
    val resume: Boolean = false,
    /** Set to the button's label when the file can be asked for again. */
    val retryLabel: String? = null,
    /** A finished video or song that can be played straight from the notification. */
    val playable: Boolean = false,
) {
    companion object {
        /**
         * One notice for each download in [ended], those that finished or failed just now, under
         * its own name and oldest first. The rest of [items], everything downloaded before, is not
         * news, and a cancelled download was the person's own choice: neither gets one.
         */
        fun forEnded(items: List<BrowserDownload>, ended: Set<Long>): List<DownloadNotice> =
            items.asReversed().filter { it.id in ended }.mapNotNull { file ->
                when (file.status) {
                    BrowserDownloadStatus.COMPLETED -> DownloadNotice(
                        NotificationCards.Card(file.fileName, "Download complete", 100, NotificationCards.State.DONE), file.id,
                        playable = file.savedUri != null &&
                            (file.isVideo || DownloadFileResolver.isAudioFile(file.fileName, file.mimeType)))
                    BrowserDownloadStatus.FAILED -> failed(file)
                    else -> null
                }
            }

        private fun failed(file: BrowserDownload): DownloadNotice {
            // HiBrowser (Gecko) rows can continue when the engine still has them.
            val label = when {
                file.ephemeral && !file.resumable -> null
                file.ephemeral && file.downloadedBytes > 0 -> "Resume"
                else -> "Retry"
            }
            val stoppedAt = if (file.totalBytes > 0 && file.downloadedBytes > 0)
                ((file.downloadedBytes.toDouble() / file.totalBytes) * 100).toInt().coerceIn(0, 100) else null
            val detail = when (label) {
                null -> "Failed · reopen it in HiBrowser"
                "Resume" -> "Stopped${stoppedAt?.let { " at $it%" }.orEmpty()} · tap Resume to continue"
                else -> "Failed · tap Retry"
            }
            return DownloadNotice(NotificationCards.Card(file.fileName, detail, stoppedAt, NotificationCards.State.FAILED),
                file.id, retryLabel = label)
        }

        /** The downloads waiting for Resume; null when none is paused. */
        fun forPaused(items: List<BrowserDownload>): DownloadNotice? {
            val paused = items.filter { it.status == BrowserDownloadStatus.PAUSED }
            if (paused.isEmpty()) return null
            val one = paused.singleOrNull()
            return DownloadNotice(NotificationCards.Card(one?.fileName ?: "${paused.size} downloads paused",
                "Paused · tap Resume to continue", null, NotificationCards.State.PAUSED), one?.id, resume = true)
        }
    }
}
