package com.example.downloads

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.R
import com.example.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Foreground lifetime only. Networking and queueing belong entirely to Hi Browser. */
class BrowserDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private var lastStartId = 0
    private var idleStop = false
    private var lastForegroundText: String? = null
    private val wakeLock by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:browser-downloads").apply { setReferenceCounted(false) }
    }
    // With the screen off, Wi-Fi power saving can drop a download to KB/s. Keep Wi-Fi at
    // full speed only while downloads run, together with the CPU wake lock.
    @Suppress("DEPRECATION")
    private val wifiLock by lazy {
        (applicationContext.getSystemService(WIFI_SERVICE) as android.net.wifi.WifiManager)
            .createWifiLock(android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:browser-downloads")
            .apply { setReferenceCounted(false) }
    }
    private fun keepCpuAwake() {
        if (!wakeLock.isHeld) wakeLock.acquire(15 * 60 * 1000L)
        runCatching { if (!wifiLock.isHeld) wifiLock.acquire() }
    }
    private fun releaseCpu() {
        if (wakeLock.isHeld) wakeLock.release()
        runCatching { if (wifiLock.isHeld) wifiLock.release() }
    }
    private val notifications get() = getSystemService(NotificationManager::class.java)

    override fun onCreate() {
        super.onCreate()
        com.example.diagnostics.CrashSignature.install(this)
        if (Build.VERSION.SDK_INT >= 26) notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, "HiBrowser downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Download progress and pause/resume controls"
                setShowBadge(false)
            })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        idleStop = false
        dismissOutdated(intent)
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Preparing downloads", false,
            card = com.example.notifications.NotificationCards.Card("Preparing downloads", "Starting…", null, com.example.notifications.NotificationCards.State.ACTIVE)).build(),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        lastForegroundText = "Preparing downloads"
        keepCpuAwake()
        BrowserDownloads.execute(applicationContext, intent) {
            scope.launch {
                if (observer?.isActive != true) observer = scope.launch {
                    while (true) {
                        delay(750)
                        announceEnded()
                        val items = BrowserDownloads.downloads.value
                        dismissRestarted(items)
                        val running = items.filter { it.status == BrowserDownloadStatus.RUNNING }
                        val queued = items.count { it.status == BrowserDownloadStatus.QUEUED }
                        val finalizing = items.filter { it.status == BrowserDownloadStatus.RUNNING && it.finalizing }
                        val pausedExternal = items.filter { it.ephemeral && it.status == BrowserDownloadStatus.PAUSED }
                        if (running.isEmpty() && pausedExternal.isNotEmpty() && queued == 0 && !BrowserDownloads.hasPendingCommands()) {
                            val pausedName = pausedExternal.singleOrNull()?.fileName
                            val text = if (pausedName != null) "$pausedName paused • tap Resume" else "${pausedExternal.size} browser downloads paused • tap Resume"
                            releaseCpu()
                            if (lastForegroundText != text) {
                                val card = com.example.notifications.NotificationCards.Card(pausedName ?: "${pausedExternal.size} downloads paused",
                                    "Paused · tap Resume to continue", null, com.example.notifications.NotificationCards.State.PAUSED)
                                val note = notification(text, true, resume = true, controlId = pausedExternal.singleOrNull()?.id, card = card).build()
                                ServiceCompat.startForeground(this@BrowserDownloadService, NOTIFICATION_ID, note,
                                    if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
                                lastForegroundText = text
                            }
                            delay(750)
                            continue
                        }
                        if (running.isEmpty() && finalizing.isEmpty() && queued == 0 && !BrowserDownloads.hasPendingCommands()) {
                            idleStop = true
                            releaseCpu()
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            notifications.cancel(NOTIFICATION_ID)
                            // One may have ended since the look above.
                            announceEnded()
                            val paused = DownloadNotice.forPaused(items)
                            if (paused == null) notifications.cancel(PAUSED_NOTIFICATION_ID)
                            else runCatching { notifications.notify(PAUSED_NOTIFICATION_ID, noticeNotification(paused)) }
                            stopSelf(lastStartId)
                            break
                        }
                        keepCpuAwake()
                        val bytes = running.sumOf { it.speedBytesPerSecond }
                        val text = when {
                            finalizing.isNotEmpty() -> "Saving ${finalizing.joinToString { it.fileName }}…"
                            running.size == 1 -> running.first().fileName
                            else -> "${running.size} downloading • $queued queued"
                        }
                        val single = running.singleOrNull()
                        val percent = when {
                            finalizing.size == 1 -> 100
                            single != null && single.totalBytes > 0 ->
                                ((single.downloadedBytes.toDouble() / single.totalBytes) * 100).toInt().coerceIn(0, 100)
                            else -> null
                        }
                        val card = when {
                            finalizing.isNotEmpty() -> com.example.notifications.NotificationCards.Card(finalizing.joinToString { it.fileName },
                                "Saving to your device…", percent, com.example.notifications.NotificationCards.State.ACTIVE)
                            // A row waiting to reconnect says so instead of showing 0 B/s.
                            single != null -> com.example.notifications.NotificationCards.Card(single.fileName, (single.error?.let {
                                listOfNotNull(percent?.let { p -> "$p%" }, it).joinToString(" · ")
                            } ?: sizeLine(single)), percent, com.example.notifications.NotificationCards.State.ACTIVE,
                                extra = if (queued > 0) "$queued more in the queue" else null,
                                // Speed is shown once, inside the badge.
                                speed = if (single.error == null) badgeSpeed(single.speedBytesPerSecond) else null)
                            // Several at once: one card, one row per file with its own name, speed and progress.
                            else -> com.example.notifications.NotificationCards.Card("${running.size} downloads",
                                running.joinToString { it.fileName }, null, com.example.notifications.NotificationCards.State.ACTIVE,
                                extra = if (queued > 0) "$queued more in the queue" else null,
                                speed = badgeSpeed(bytes),
                                items = running.map { item ->
                                    val itemPercent = if (item.totalBytes > 0)
                                        ((item.downloadedBytes.toDouble() / item.totalBytes) * 100).toInt().coerceIn(0, 100) else null
                                    com.example.notifications.NotificationCards.Item(item.fileName, item.error ?: sizeLine(item),
                                        itemPercent, if (item.error == null) badgeSpeed(item.speedBytesPerSecond) else null)
                                })
                        }
                        // The themed card draws the only progress bar: a system bar as well showed
                        // two stacked bars on some phones (HyperOS).
                        val builder = notification(text, true, controlId = single?.id, card = card)
                        runCatching { notifications.notify(NOTIFICATION_ID, builder.build()) }
                        lastForegroundText = text
                    }
                }
            }
        }
        // Interrupted transfers are recovered as paused from the private journal, not silently restarted.
        return START_NOT_STICKY
    }

    /** Each finished or failed download gets a notification of its own, at once, with its name. */
    private fun announceEnded() {
        val ended = BrowserDownloads.takeEnded()
        if (ended.isEmpty()) return
        DownloadNotice.forEnded(BrowserDownloads.downloads.value, ended).forEach { notice ->
            runCatching { notifications.notify(fileTag(notice.fileId), FILE_NOTIFICATION_ID, noticeNotification(notice)) }
        }
    }

    private fun noticeNotification(notice: DownloadNotice): android.app.Notification =
        notification("${notice.card.title} · ${notice.card.detail}", false, resume = notice.resume,
            controlId = notice.fileId.takeIf { notice.resume }, retryId = notice.fileId.takeIf { notice.retryLabel != null },
            retryLabel = notice.retryLabel ?: "Retry", card = notice.card, colorized = false,
            playId = notice.fileId.takeIf { notice.playable })
            // Several notifications are bundled by Android, which then shows only these two lines.
            .setContentTitle(notice.card.title).setContentText(notice.card.detail).build()

    private var activeIds = emptySet<Long>()
    /** A file that runs again, also when resumed inside the app, no longer says it failed. */
    private fun dismissRestarted(items: List<BrowserDownload>) {
        val active = items.filter { it.isActive }.mapTo(mutableSetOf()) { it.id }
        (active - activeIds).forEach { dismissFile(this, it) }
        activeIds = active
    }

    /** Removes what a tapped button makes untrue, before its result is shown. */
    private fun dismissOutdated(intent: Intent?) {
        val files = BrowserDownloads.downloads.value
        when (intent?.action) {
            BrowserDownloads.ACTION_RESUME, BrowserDownloads.ACTION_CANCEL, BrowserDownloads.ACTION_REMOVE ->
                dismissFile(this, intent.getLongExtra("id", -1L))
            BrowserDownloads.ACTION_CLEAR -> files.filter { !it.isActive }.forEach { dismissFile(this, it.id) }
        }
        if (intent?.action == BrowserDownloads.ACTION_RESUME || intent?.action == BrowserDownloads.ACTION_RESUME_ALL)
            notifications.cancel(PAUSED_NOTIFICATION_ID)
    }

    private fun notification(text: String, ongoing: Boolean, resume: Boolean = false, controlId: Long? = null, retryId: Long? = null,
                             retryLabel: String = "Retry",
                             card: com.example.notifications.NotificationCards.Card? = null, colorized: Boolean = true,
                             playId: Long? = null): NotificationCompat.Builder {
        val launch = Intent(this, MainActivity::class.java).setAction("com.example.OPEN_BROWSER_DOWNLOADS").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val content = PendingIntent.getActivity(this, 701, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.hi_player_notification)
            .setContentTitle("HiBrowser downloads").setContentText(text).setContentIntent(content)
            .setOnlyAlertOnce(true).setOngoing(ongoing).setAutoCancel(!ongoing)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS).setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (ongoing || resume) {
            val action = when {
                resume && controlId != null -> BrowserDownloads.ACTION_RESUME
                resume -> BrowserDownloads.ACTION_RESUME_ALL
                controlId != null -> BrowserDownloads.ACTION_PAUSE
                else -> BrowserDownloads.ACTION_PAUSE_ALL
            }
            val intent = Intent(this, BrowserDownloadService::class.java).setAction(action)
                .setData(android.net.Uri.parse("hiplayer-download:control/${controlId ?: "all"}"))
                .putExtra("id", controlId ?: -1L)
            val requestCode = when {
                resume && controlId != null -> 710 + (controlId % 1000).toInt()
                resume -> 703
                controlId != null -> 1710 + (controlId % 1000).toInt()
                else -> 702
            }
            val control = if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                else PendingIntent.getService(this, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val label = when {
                resume && controlId != null -> "Resume"
                resume -> "Resume all"
                controlId != null -> "Pause"
                else -> "Pause all"
            }
            builder.addAction(if (resume) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause, label, control)
        }
        if (retryId != null) {
            val retryIntent = Intent(this, BrowserDownloadService::class.java)
                .setAction(BrowserDownloads.ACTION_RESUME)
                .setData(android.net.Uri.parse("hiplayer-download:retry/$retryId"))
                .putExtra("id", retryId)
            val retry = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(this, 704, retryIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            } else {
                PendingIntent.getService(this, 704, retryIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            builder.addAction(android.R.drawable.ic_menu_rotate, retryLabel, retry)
        }
        if (playId != null) {
            // Opens HiOne's player; MainActivity looks the id up in its own downloads list.
            val playIntent = Intent(this, MainActivity::class.java).setAction(BrowserDownloads.ACTION_PLAY_DOWNLOAD)
                // The address keeps the Play buttons of several notifications apart.
                .setData(android.net.Uri.parse("hiplayer-download:play/$playId"))
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("id", playId)
            val play = PendingIntent.getActivity(this, 705, playIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(android.R.drawable.ic_media_play, "Play", play)
        }
        if (ongoing && controlId != null) {
            val cancelIntent = Intent(this, BrowserDownloadService::class.java)
                .setAction(BrowserDownloads.ACTION_CANCEL)
                .setData(android.net.Uri.parse("hiplayer-download:cancel/$controlId"))
                .putExtra("id", controlId)
            val cancelRequestCode = 2710 + (controlId % 1000).toInt()
            val cancel = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(this, cancelRequestCode, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            } else {
                PendingIntent.getService(this, cancelRequestCode, cancelIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancel)
        }
        // Themed card; the standard title/text/progress above stay for accessibility
        // and for launchers or watches that show the plain notification.
        card?.let { com.example.notifications.NotificationCards.apply(this, builder, it, colorized) }
        return builder
    }

    // Android 15+ limits dataSync foreground service time. Preserve the queue and stop promptly.
    override fun onTimeout(startId: Int, fgsType: Int) {
        BrowserDownloads.pauseForServiceStop(applicationContext)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        if (!idleStop) BrowserDownloads.pauseForServiceStop(applicationContext)
        releaseCpu()
        scope.cancel()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** Removes a file's "Download complete" or "Failed" notification, for example once its Play was used. */
        internal fun dismissFile(context: android.content.Context, id: Long) {
            runCatching { context.getSystemService(NotificationManager::class.java).cancel(fileTag(id), FILE_NOTIFICATION_ID) }
        }
        private fun fileTag(id: Long?) = "download-$id"
        private const val CHANNEL = "hi_browser_native_downloads"
        private const val NOTIFICATION_ID = 4601
        private const val PAUSED_NOTIFICATION_ID = 4602
        /** With [fileTag]: one notification per file. */
        private const val FILE_NOTIFICATION_ID = 4603
        private fun formatSize(bytes: Long) = when {
            bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / 1073741824.0)
            bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1048576.0)
            bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
            else -> "$bytes B"
        }
        private fun sizeLine(item: BrowserDownload) =
            if (item.totalBytes > 0) "${formatSize(item.downloadedBytes)} of ${formatSize(item.totalBytes)}"
            else formatSize(item.downloadedBytes)
        /** Compact speed that fits inside the notification badge. */
        private fun badgeSpeed(bytes: Long) = when {
            bytes >= 10L * 1024 * 1024 -> "%.0f MB/s".format(bytes / 1048576.0)
            bytes >= 1024 * 1024 -> "%.1f MB/s".format(bytes / 1048576.0)
            bytes >= 1024 -> "%.0f KB/s".format(bytes / 1024.0)
            else -> "$bytes B/s"
        }
    }
}
