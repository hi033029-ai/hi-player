package com.example.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.example.MainActivity
import com.example.R

/**
 * Home-screen widget for HiOne music: the song playing now, with previous,
 * play/pause and next. Tapping the widget opens HiOne's Music screen. When nothing is
 * playing every tap opens it, since Android doesn't let a widget start the player in the background.
 */
class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        refresh(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action == ACTION_PLAY_PAUSE || action == ACTION_NEXT || action == ACTION_PREVIOUS) {
            HiMediaSessionService.handleWidgetAction(action)
            refresh(context)
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.example.widget.PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.widget.NEXT"
        const val ACTION_PREVIOUS = "com.example.widget.PREVIOUS"
        /** Opens HiOne on its Music screen. */
        const val ACTION_OPEN_MUSIC = "com.example.hiplayer.OPEN_MUSIC"

        fun refresh(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = runCatching { manager.getAppWidgetIds(ComponentName(app, MusicWidgetProvider::class.java)) }
                .getOrNull() ?: return
            if (ids.isEmpty()) return
            val views = RemoteViews(app.packageName, R.layout.widget_music)
            val openApp = PendingIntent.getActivity(
                app, 0,
                Intent(app, MainActivity::class.java).setAction(ACTION_OPEN_MUSIC)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            views.setOnClickPendingIntent(R.id.widget_root, openApp)
            val now = HiMediaSessionService.nowPlaying()
            if (now == null) {
                views.setTextViewText(R.id.widget_title, app.getString(R.string.widget_music_idle))
                views.setTextViewText(R.id.widget_artist, app.getString(R.string.app_name))
                views.setImageViewResource(R.id.widget_play_pause, R.drawable.widget_ic_play)
                views.setContentDescription(R.id.widget_play_pause, app.getString(R.string.widget_play))
                listOf(R.id.widget_previous, R.id.widget_play_pause, R.id.widget_next)
                    .forEach { views.setOnClickPendingIntent(it, openApp) }
            } else {
                val (title, artist, playing) = now
                views.setTextViewText(R.id.widget_title, title)
                views.setTextViewText(R.id.widget_artist, artist ?: app.getString(R.string.app_name))
                views.setImageViewResource(R.id.widget_play_pause, if (playing) R.drawable.widget_ic_pause else R.drawable.widget_ic_play)
                views.setContentDescription(R.id.widget_play_pause, app.getString(if (playing) R.string.widget_pause else R.string.widget_play))
                views.setOnClickPendingIntent(R.id.widget_play_pause, broadcast(app, ACTION_PLAY_PAUSE, 1))
                views.setOnClickPendingIntent(R.id.widget_next, broadcast(app, ACTION_NEXT, 2))
                views.setOnClickPendingIntent(R.id.widget_previous, broadcast(app, ACTION_PREVIOUS, 3))
            }
            runCatching { manager.updateAppWidget(ids, views) }
        }

        private fun broadcast(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context, requestCode,
                Intent(context, MusicWidgetProvider::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
    }
}
