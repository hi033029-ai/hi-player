package com.example.downloads

import com.example.notifications.NotificationCards

/** The notification left behind once nothing is downloading any more. */
internal data class DownloadSummary(
    val text: String,
    val card: NotificationCards.Card,
    val resume: Boolean = false,
    /** The one paused download its Resume button is for; null resumes all of them. */
    val controlId: Long? = null,
    val retryId: Long? = null,
    val retryLabel: String = "Retry",
    /** A finished video or song the notification can play. */
    val playId: Long? = null,
) {
    companion object {
        /**
         * What to say about [items], or null when there is nothing to say: a cancelled download
         * was the person's own choice, so it leaves no notification. Only downloads in [ended],
         * those that finished or failed since the last summary, count as news; the list also
         * holds everything downloaded before.
         */
        fun of(items: List<BrowserDownload>, ended: Set<Long>): DownloadSummary? {
            val paused = items.filter { it.status == BrowserDownloadStatus.PAUSED }
            val failed = items.filter { it.status == BrowserDownloadStatus.FAILED && it.id in ended }
            val complete = items.filter { it.status == BrowserDownloadStatus.COMPLETED && it.id in ended }
            // HiBrowser (Gecko) rows can continue when the engine still has them.
            val retryable = failed.firstOrNull { !it.ephemeral || it.resumable }
            val retryLabel = if (retryable != null && retryable.ephemeral && retryable.downloadedBytes > 0) "Resume" else "Retry"
            return when {
                paused.isNotEmpty() -> DownloadSummary(
                    "${paused.size} paused • tap Resume to continue",
                    NotificationCards.Card(paused.singleOrNull()?.fileName ?: "${paused.size} downloads paused",
                        "Paused · tap Resume to continue", null, NotificationCards.State.PAUSED),
                    resume = true, controlId = paused.singleOrNull()?.id, retryId = retryable?.id, retryLabel = retryLabel,
                )
                failed.isNotEmpty() -> {
                    val stoppedAt = failed.singleOrNull()?.takeIf { it.totalBytes > 0 && it.downloadedBytes > 0 }?.let {
                        ((it.downloadedBytes.toDouble() / it.totalBytes) * 100).toInt().coerceIn(0, 100)
                    }
                    DownloadSummary(
                        if (retryable != null) "${failed.size} failed • tap $retryLabel"
                        else "${failed.size} failed • reopen the download in HiBrowser",
                        NotificationCards.Card(failed.singleOrNull()?.fileName ?: "${failed.size} downloads failed",
                            when {
                                retryable == null -> "Failed · reopen it in HiBrowser"
                                retryLabel == "Resume" -> "Stopped${stoppedAt?.let { " at $it%" }.orEmpty()} · tap Resume to continue"
                                else -> "Failed · tap Retry"
                            }, stoppedAt, NotificationCards.State.FAILED),
                        retryId = retryable?.id, retryLabel = retryLabel,
                    )
                }
                complete.size == 1 -> {
                    val file = complete.single()
                    DownloadSummary("File downloaded: ${file.fileName}",
                        NotificationCards.Card(file.fileName, "Download complete", 100, NotificationCards.State.DONE),
                        // One finished video or song can be played straight from the notification.
                        playId = file.id.takeIf { file.savedUri != null &&
                            (file.isVideo || DownloadFileResolver.isAudioFile(file.fileName, file.mimeType)) })
                }
                complete.isNotEmpty() -> DownloadSummary("${complete.size} files downloaded",
                    NotificationCards.Card("${complete.size} files downloaded", "Downloads complete", 100, NotificationCards.State.DONE))
                else -> null
            }
        }
    }
}
