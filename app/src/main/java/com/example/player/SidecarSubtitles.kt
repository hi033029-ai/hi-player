package com.example.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.RequiresApi
import com.example.model.VideoItem
import java.io.File
import java.util.Locale

/**
 * Finds a subtitle saved beside a video with the same name, such as Movie.srt or Movie.en.srt
 * next to Movie.mkv (typical of extracted downloads). Reads only names; nothing is logged.
 */
internal object SidecarSubtitles {
    private val extensions = listOf("srt", "vtt", "ass", "ssa")

    /** Call off the main thread. */
    fun find(context: Context, video: VideoItem): Uri? = runCatching { findOrThrow(context, video) }.getOrNull()

    private fun findOrThrow(context: Context, video: VideoItem): Uri? {
        val uri = video.uri
        val name = when (uri.scheme) {
            "file" -> uri.lastPathSegment
            "content" -> displayName(context, uri)
            else -> null
        } ?: video.path.takeIf { it.startsWith("/") }?.let { File(it).name } ?: return null
        val base = name.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: return null
        val candidates = siblings(context, video, base) ?: return null
        // The player tells formats apart by the name in the Uri; a MediaStore Uri has none, so only SRT there.
        return pick(base, candidates.filter { (name, found) -> found.scheme == "file" || name.endsWith(".srt") })
    }

    /** Movie.srt first, then Movie.<language>.srt; srt before the other formats. */
    private fun pick(base: String, files: Map<String, Uri>): Uri? {
        val lowerBase = base.lowercase(Locale.ROOT)
        extensions.forEach { ext -> files["$lowerBase.$ext"]?.let { return it } }
        return files.entries
            .filter { (name, _) -> extensions.any { name.endsWith(".$it") } && name.removePrefix("$lowerBase.").count { it == '.' } == 1 }
            .minWithOrNull(compareBy({ extensions.indexOf(it.key.substringAfterLast('.')) }, { it.key }))?.value
    }

    private fun displayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    /** Lower-case name → Uri for files beside the video whose names start with "[base]." */
    private fun siblings(context: Context, video: VideoItem, base: String): Map<String, Uri>? {
        val start = "${base.lowercase(Locale.ROOT)}."
        fun fromFolder(folder: File?): Map<String, Uri>? = folder?.listFiles()
            ?.filter { it.isFile && it.name.lowercase(Locale.ROOT).startsWith(start) }
            ?.associate { it.name.lowercase(Locale.ROOT) to Uri.fromFile(it) }
        val uri = video.uri
        if (uri.scheme == "file") return uri.path?.let { fromFolder(File(it).parentFile) }
        // A readable path: from the item, or from MediaStore (older Android or all-files access).
        val path = video.path.takeIf { it.startsWith("/") } ?: if (uri.scheme == "content") runCatching {
            @Suppress("DEPRECATION")
            context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull() else null
        path?.let { fromFolder(File(it).parentFile) }?.takeIf { it.isNotEmpty() }?.let { return it }
        return if (uri.scheme == "content" && uri.authority == MediaStore.AUTHORITY && Build.VERSION.SDK_INT >= 29) inMediaStore(context, uri, start) else null
    }

    @RequiresApi(29)
    private fun inMediaStore(context: Context, uri: Uri, start: String): Map<String, Uri>? {
        val resolver = context.contentResolver
        val place = resolver.query(uri, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME), null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getString(0)?.let { relative -> relative to (cursor.getString(1) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY) }
        } ?: return null
        val files = MediaStore.Files.getContentUri(place.second)
        val escaped = start.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val found = HashMap<String, Uri>()
        // Only subtitles HiOne saved itself (or that this app may read) are visible here.
        resolver.query(files, arrayOf(MediaStore.MediaColumns._ID, OpenableColumns.DISPLAY_NAME),
            "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? ESCAPE '\\'",
            arrayOf(place.first, "$escaped%"), null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                found[name.lowercase(Locale.ROOT)] = ContentUris.withAppendedId(files, cursor.getLong(0))
            }
        }
        return found
    }
}
