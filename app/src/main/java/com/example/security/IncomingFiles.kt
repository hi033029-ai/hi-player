package com.example.security

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Another app may hand HiOne a video to play, but never the address of one of HiOne's own
 * private files: opening that would show it without the private folder's PIN.
 */
internal object IncomingFiles {
    fun mayOpen(context: Context, uri: Uri): Boolean = when (uri.scheme?.lowercase()) {
        "file" -> !isInsideHiOne(context, uri.path.orEmpty())
        // Android also accepts "0@authority", where the number names the phone user.
        "content" -> !uri.authority.orEmpty().substringAfterLast('@').equals("${context.packageName}.provider", ignoreCase = true) ||
            isSharedDownload(uri)
        else -> true
    }

    private fun isInsideHiOne(context: Context, path: String): Boolean {
        // Follows links and "..", so a disguised path is judged by where it really leads.
        val real = runCatching { File(path).canonicalPath }.getOrNull() ?: return true
        val own = File(context.applicationInfo.dataDir)
        if (listOf(own.absolutePath, own.canonicalPath).any { real == it || real.startsWith("$it/") }) return true
        // Android shows the same private storage under several names (/data/data, /data/user/0, …).
        return !real.startsWith("/storage/") && "/${context.packageName}/" in "$real/"
    }

    /** "Open with" on a finished download can come back to HiOne itself. */
    private fun isSharedDownload(uri: Uri): Boolean {
        if (uri.path.orEmpty().split('/').any { it == ".." }) return false
        val parts = uri.pathSegments
        return parts.firstOrNull() == "external_files" || (parts.firstOrNull() == "app_files" && parts.getOrNull(1) == "Hi Browser")
    }
}
