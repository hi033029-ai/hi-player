package com.example.player

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log

/**
 * LibVLC's own loader calls System.exit() when its native libraries fail to load,
 * which closes the whole app with no error. Loading them here first, inside a
 * try/catch, turns that into a normal failure so playback can use Media3 instead.
 * Once loaded, LibVLC's own System.loadLibrary calls do nothing.
 */
internal object VlcNativeLibraries {
    @Volatile private var state: Boolean? = null

    /** True when LibVLC can be used. Loads at most once; later calls return the cached answer. */
    @Synchronized
    fun ensureLoaded(): Boolean {
        state?.let { return it }
        val ok = try {
            System.loadLibrary("c++_shared")
            System.loadLibrary("vlc")
            System.loadLibrary("vlcjni")
            true
        } catch (error: LinkageError) {
            Log.e("HiPlayerLibVLC", "LibVLC native libraries unavailable: ${error.javaClass.simpleName}")
            false
        } catch (error: SecurityException) {
            Log.e("HiPlayerLibVLC", "LibVLC native libraries blocked: ${error.javaClass.simpleName}")
            false
        }
        state = ok
        return ok
    }
}

/**
 * Remembers which file LibVLC was playing. A fault inside native code can end the
 * app without any Java error, so nothing can catch it. If the app ended that way
 * while LibVLC had a file open, that file opens with Media3 from then on, so it
 * can't close the app twice.
 */
internal object VlcCrashGuard {
    private const val PREFS = "vlc_crash_guard"
    private const val OPEN_URI = "open_uri"
    private const val OPEN_AT = "open_at"
    private const val CRASHED = "crashed_uris"
    private const val MAX_REMEMBERED = 50

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Written synchronously: the process may end a moment later. */
    fun markOpening(context: Context, uri: Uri) {
        prefs(context).edit().putString(OPEN_URI, uri.toString()).putLong(OPEN_AT, System.currentTimeMillis()).commit()
    }

    fun markClosed(context: Context) {
        val p = prefs(context)
        if (p.contains(OPEN_URI)) p.edit().remove(OPEN_URI).remove(OPEN_AT).apply()
    }

    /** True when LibVLC already ended the app on this file. */
    fun crashedOn(context: Context, uri: Uri): Boolean {
        val p = prefs(context)
        val key = uri.toString()
        if (p.getStringSet(CRASHED, emptySet())?.contains(key) == true) return true
        val openUri = p.getString(OPEN_URI, null) ?: return false
        val openAt = p.getLong(OPEN_AT, 0L)
        val endedAbnormally = openAt > 0L && lastExitWasAbnormal(context, openAt)
        if (!endedAbnormally) return false
        val remembered = (p.getStringSet(CRASHED, emptySet()).orEmpty() + openUri).toList().takeLast(MAX_REMEMBERED).toSet()
        p.edit().putStringSet(CRASHED, remembered).remove(OPEN_URI).remove(OPEN_AT).apply()
        return openUri == key
    }

    private fun lastExitWasAbnormal(context: Context, since: Long): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return try {
            val app = context.applicationContext
            val manager = app.getSystemService(ActivityManager::class.java) ?: return false
            val exit = manager.getHistoricalProcessExitReasons(app.packageName, 0, 5)
                .firstOrNull { it.processName == app.applicationInfo.processName } ?: return false
            exit.timestamp >= since && exit.reason in setOf(
                ApplicationExitInfo.REASON_CRASH,
                ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_EXIT_SELF,
                ApplicationExitInfo.REASON_ANR,
            )
        } catch (_: RuntimeException) { false }
    }
}
