package com.example.downloads

import android.content.Context
import android.net.Uri
import java.io.File

/** Deleting an archive after it was extracted, when the person confirms it. */
internal object ArchiveCleanup {
    /** Deletes each archive part; returns how many were deleted. Call off the main thread. */
    fun delete(context: Context, archives: List<String>): Int {
        val app = context.applicationContext
        var deleted = 0
        archives.forEach { raw ->
            val uri = Uri.parse(raw)
            val gone = runCatching {
                when (uri.scheme) {
                    "file" -> uri.path?.let { File(it).delete() } == true
                    // Files HiOne saved itself; another app's file is refused by Android and counted as not deleted.
                    "content" -> app.contentResolver.delete(uri, null, null) > 0
                    else -> false
                }
            }.getOrDefault(false)
            if (gone) deleted++
        }
        // The rows of deleted downloads would only lead to missing files.
        BrowserDownloads.downloads.value.filter { row -> row.savedUri?.let { saved -> archives.any { sameFile(it, saved) } } == true }
            .forEach { BrowserDownloads.removeFromList(app, it.id) }
        return deleted
    }

    /** MediaStore names one file by several collections (downloads, file); its id is the same. */
    private fun sameFile(a: String, b: String): Boolean {
        if (a == b) return true
        val left = Uri.parse(a); val right = Uri.parse(b)
        return left.authority == "media" && right.authority == "media" &&
            left.lastPathSegment?.toLongOrNull() != null && left.lastPathSegment == right.lastPathSegment
    }
}

/** The list a played file was picked from (Uri string → file name), so the player can go on to the next one. */
internal object LocalPlayQueue {
    @Volatile private var offered: List<Pair<String, String>> = emptyList()

    fun offer(items: List<Pair<String, String>>) { offered = items }

    /** The list [uri] was offered in, once; null when it was played on its own. */
    fun take(uri: String): List<Pair<String, String>>? {
        val list = offered
        offered = emptyList()
        return list.takeIf { items -> items.size > 1 && items.any { it.first == uri } }
    }

    fun videoItem(uri: String, name: String) = com.example.model.VideoItem(
        uri = Uri.parse(uri), title = name.substringBeforeLast('.', name), path = uri,
        mimeType = com.example.filemanager.DownloadArchiveExtractor.mimeOf(name), folderName = "Downloads",
    )

    fun audioItem(uri: String, name: String) = com.example.model.AudioItem(
        id = -(uri.hashCode().toLong() and 0x7fffffffL) - 1L, uri = Uri.parse(uri),
        title = name.substringBeforeLast('.', name), album = "Download", path = uri,
        mimeType = com.example.filemanager.DownloadArchiveExtractor.mimeOf(name),
    )
}
