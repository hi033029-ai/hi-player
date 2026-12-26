package com.example.data

import android.provider.MediaStore
import com.example.model.VideoItem
import java.util.Locale

/**
 * Adds HiOne's own downloads to the videos found on the phone, one card for each.
 *
 * A running download grows in two places: a copy in app storage that can be played meanwhile, and
 * the hidden file in Download it is saved to, which the scan finds by itself. The app's own entry
 * stays, because it knows the full size and speed. Finished downloads are only added while the
 * phone's own index doesn't list them yet.
 */
internal fun withOwnDownloads(scanned: List<VideoItem>, own: List<VideoItem>): List<VideoItem> {
    val running = own.filter { it.isPartialDownload }
    val result = scanned.filterNotTo(mutableListOf()) { found ->
        found.isPartialDownload && running.any { it.folderKey == found.folderKey && downloadName(it) == downloadName(found) }
    }
    own.forEach { download ->
        val listed = result.any { found ->
            found.path == download.path || found.uri == download.uri ||
                (found.uri.authority == MediaStore.AUTHORITY && download.uri.authority == MediaStore.AUTHORITY && found.id == download.id)
        }
        if (!listed) result += download
    }
    return result
}

private val copyNumber = Regex(""" \(\d+\)$""")

/** Android saves "film.mkv" as "film (1).mkv" when that name is taken; the download keeps its own name. */
private fun downloadName(video: VideoItem): String {
    val title = video.title.trim().lowercase(Locale.ROOT)
    val extension = title.substringAfterLast('.', "")
    return title.removeSuffix(".$extension").replace(copyNumber, "") + "." + extension
}
