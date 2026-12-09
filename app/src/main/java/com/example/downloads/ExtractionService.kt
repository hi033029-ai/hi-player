package com.example.downloads

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.notifications.NotificationCards
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Extractions running in the app process. While any runs, [ExtractionService] keeps the app
 * alive with a progress notification and a Stop button, so closing HiOne doesn't stop them.
 */
internal object ExtractionJobs {
    data class Running(val name: String, val files: Int = 0)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobs = mutableMapOf<String, Job>()
    private val _running = MutableStateFlow<Map<String, Running>>(emptyMap())
    val running: StateFlow<Map<String, Running>> = _running

    fun isRunning(key: String) = jobs[key]?.isActive == true

    /** Starts [block] unless [key] already runs. Call from a tap, while HiOne is on screen. */
    fun launch(context: Context, key: String, name: String, block: suspend CoroutineScope.() -> Unit): Boolean {
        if (isRunning(key)) return false
        _running.update { it + (key to Running(name)) }
        ExtractionService.start(context.applicationContext)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try { block() } finally {
                jobs.remove(key)
                _running.update { it - key }
            }
        }
        jobs[key] = job
        job.start()
        return true
    }

    fun progress(key: String, files: Int) {
        _running.update { map -> map[key]?.let { map + (key to it.copy(files = files)) } ?: map }
    }

    fun cancel(key: String) { jobs[key]?.cancel() }
    fun cancelAll() { jobs.values.toList().forEach { it.cancel() } }

    /** Tells the person how an extraction ended when HiOne isn't on screen; in the app, its own dialog or message does. */
    fun notifyFinished(context: Context, key: String, title: String, text: String, openDownloads: Boolean) {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        if (state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        val app = context.applicationContext
        ExtractionService.ensureChannel(app)
        val launch = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (openDownloads) action = "com.example.OPEN_BROWSER_DOWNLOADS" }
        val content = PendingIntent.getActivity(app, 760, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(app, ExtractionService.CHANNEL)
            .setSmallIcon(R.drawable.hi_player_notification)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(content).setAutoCancel(true)
            .build()
        runCatching { app.getSystemService(NotificationManager::class.java).notify(key.hashCode(), note) }
    }
}

/** Foreground lifetime for [ExtractionJobs]; does no extraction work itself. */
class ExtractionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observer: Job? = null
    private val wakeLock by lazy {
        (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:extraction")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Required promptly after startForegroundService, even if the work already finished.
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(ExtractionJobs.running.value),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (intent?.action == ACTION_STOP) ExtractionJobs.cancelAll()
        if (!wakeLock.isHeld) wakeLock.acquire(60 * 60 * 1000L)
        if (observer?.isActive != true) observer = scope.launch {
            while (true) {
                val running = ExtractionJobs.running.value
                if (running.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    break
                }
                runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(running)) }
                delay(750)
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(running: Map<String, ExtractionJobs.Running>): android.app.Notification {
        ensureChannel(this)
        val single = running.values.singleOrNull()
        val title = when {
            single != null -> "Extracting ${single.name}"
            running.isEmpty() -> "Extracting"
            else -> "Extracting ${running.size} archives"
        }
        val files = running.values.sumOf { it.files }
        val detail = if (files == 0) "Starting…" else "$files ${if (files == 1) "file" else "files"} extracted"
        val content = PendingIntent.getActivity(this, 761, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 762, Intent(this, ExtractionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.hi_player_notification)
            .setContentTitle(title).setContentText(detail).setContentIntent(content)
            .setOngoing(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // The number of files in an archive isn't known up front: no invented percentage.
            .setProgress(0, 0, true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stop)
        NotificationCards.apply(this, builder, NotificationCards.Card(single?.name ?: title, detail, null, NotificationCards.State.ACTIVE), true)
        return builder.build()
    }

    // Android 15+ limits dataSync time. Stopping keeps what was already extracted.
    override fun onTimeout(startId: Int, fgsType: Int) {
        ExtractionJobs.cancelAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (wakeLock.isHeld) wakeLock.release()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        internal const val CHANNEL = "archive_extraction"
        private const val NOTIFICATION_ID = 7601
        private const val ACTION_STOP = "com.example.extraction.STOP"

        internal fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Archive extraction", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress of ZIP, RAR and 7z extraction, with a Stop button"
                    setShowBadge(false)
                })
        }

        /** Started from a tap, so Android allows it; if it is refused, the work still runs while HiOne is open. */
        internal fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, ExtractionService::class.java)) }
        }
    }
}
