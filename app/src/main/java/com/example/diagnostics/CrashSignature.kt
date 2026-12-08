package com.example.diagnostics

import android.content.Context
import java.io.File

/**
 * Records where the app last crashed: the error type and the first few code
 * locations (class, method, file, line). No exception messages, paths or user data are kept.
 * Settings shows it beside "Last app exit" so a crash can be reported and fixed.
 */
object CrashSignature {
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            installed = true
            val file = file(context.applicationContext)
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching { file.writeText("${System.currentTimeMillis()}\n${describe(thread, error)}") }
                previous?.uncaughtException(thread, error)
            }
        }
    }

    /** The last recorded crash as (time in ms, short description), or null. */
    fun last(context: Context): Pair<Long, String>? = runCatching {
        val lines = file(context.applicationContext).takeIf { it.isFile }?.readLines() ?: return null
        val time = lines.firstOrNull()?.toLongOrNull() ?: return null
        time to lines.drop(1).joinToString("\n")
    }.getOrNull()

    private fun describe(thread: Thread, error: Throwable): String {
        var root = error
        while (root.cause != null && root.cause !== root) root = root.cause!!
        val types = if (root === error) error.javaClass.name else "${error.javaClass.name} <- ${root.javaClass.name}"
        // Release code names are shortened; the build's mapping file turns these back into
        // source locations. Only code locations are kept, never the error's message.
        val frames = root.stackTrace.take(6).joinToString("\n") { "${it.className}.${it.methodName}(${it.fileName}:${it.lineNumber})" }
        val threadKind = if (thread.name == "main") "main" else "background"
        return "$types · $threadKind thread\n$frames"
    }

    private fun file(context: Context) = File(context.noBackupFilesDir, "last_crash.txt")
}
