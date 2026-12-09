package com.example.filemanager

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/** Which archives HiOne can open itself. Only ZIP for now; others are named honestly. */
internal object ArchiveFormats {
    private val zip = setOf("zip")
    private val other = setOf("rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst")

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    fun isArchive(name: String, mime: String? = null): Boolean =
        extension(name) in zip || extension(name) in other || mime == "application/zip" || mime == "application/x-rar-compressed" ||
            mime == "application/vnd.rar" || mime == "application/x-7z-compressed"
    fun canExtract(name: String, mime: String? = null): Boolean = extension(name) in zip || (extension(name).isEmpty() && mime == "application/zip")
    /** Short user-facing type name, such as "RAR". */
    fun label(name: String): String = extension(name).uppercase(Locale.ROOT).ifBlank { "This" }
}

internal data class ExtractedMedia(val uri: String, val name: String, val video: Boolean)

internal sealed interface ArchiveExtractResult {
    /** [folder] is a readable location such as "Download/Movies". */
    data class Done(val folder: String, val files: Int, val skipped: Int, val media: List<ExtractedMedia>) : ArchiveExtractResult
    data class Failed(val reason: Reason, val filesWritten: Int, val folder: String?) : ArchiveExtractResult
    enum class Reason { UNSUPPORTED, PASSWORD, DAMAGED, NO_SPACE, STORAGE }
}

/**
 * Extracts a downloaded ZIP into Download/<archive name>/, readable by the player and other apps.
 * Android 10+ writes through MediaStore (no extra permission); older versions write files directly.
 * Entries that would land outside that folder are skipped. Nothing here is logged.
 */
internal object DownloadArchiveExtractor {
    private const val BUFFER = 64 * 1024

    suspend fun extract(
        context: Context,
        source: Uri,
        archiveName: String,
        mime: String? = null,
        onProgress: (files: Int, current: String) -> Unit,
    ): ArchiveExtractResult = withContext(Dispatchers.IO) {
        if (!ArchiveFormats.canExtract(archiveName, mime)) return@withContext ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.UNSUPPORTED, 0, null)
        val resolver = context.applicationContext.contentResolver
        val folderName = uniqueFolder(context, safeSegment(archiveName.substringBeforeLast('.')).ifBlank { "Extracted files" })
        val folder = "${Environment.DIRECTORY_DOWNLOADS}/$folderName"
        var written = 0
        var skipped = 0
        val media = mutableListOf<ExtractedMedia>()
        // Names without the UTF-8 flag are decoded with the classic ZIP code page so they never fail.
        val charset = runCatching { Charset.forName("IBM437") }.getOrDefault(Charsets.UTF_8)
        try {
            val input = resolver.openInputStream(source) ?: return@withContext ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.STORAGE, 0, null)
            ZipInputStream(input.buffered(BUFFER), charset).use { zip ->
                while (true) {
                    ensureActive()
                    val entry = zip.nextEntry ?: break
                    val segments = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
                    if (entry.isDirectory || segments.isEmpty()) { zip.closeEntry(); continue }
                    if (segments.any { it == ".." }) { skipped++; zip.closeEntry(); continue }
                    val clean = segments.map(::safeSegment)
                    val name = clean.last()
                    val directory = (listOf(folder) + clean.dropLast(1)).joinToString("/")
                    onProgress(written, name)
                    val target = write(context, directory, name, zip) { ensureActive() }
                    if (target == null) skipped++ else {
                        written++
                        val type = mimeOf(name)
                        if (type.startsWith("video/") || type.startsWith("audio/")) media += ExtractedMedia(target.toString(), name, type.startsWith("video/"))
                    }
                    zip.closeEntry()
                }
            }
            if (written == 0 && skipped == 0) ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.DAMAGED, 0, null)
            else ArchiveExtractResult.Done(folder, written, skipped, media.sortedBy { it.name.lowercase(Locale.ROOT) })
        } catch (error: CancellationException) {
            throw error
        } catch (error: ZipException) {
            val password = error.message.orEmpty().contains("encrypt", ignoreCase = true)
            ArchiveExtractResult.Failed(if (password) ArchiveExtractResult.Reason.PASSWORD else ArchiveExtractResult.Reason.DAMAGED, written, folder.takeIf { written > 0 })
        } catch (_: java.io.FileNotFoundException) {
            ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.STORAGE, written, folder.takeIf { written > 0 })
        } catch (error: IOException) {
            val full = error.message.orEmpty().contains("ENOSPC") || error.message.orEmpty().contains("No space", ignoreCase = true)
            ArchiveExtractResult.Failed(if (full) ArchiveExtractResult.Reason.NO_SPACE else ArchiveExtractResult.Reason.DAMAGED, written, folder.takeIf { written > 0 })
        } catch (_: SecurityException) {
            ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.STORAGE, written, folder.takeIf { written > 0 })
        } catch (_: IllegalArgumentException) {
            ArchiveExtractResult.Failed(ArchiveExtractResult.Reason.DAMAGED, written, folder.takeIf { written > 0 })
        }
    }

    /** Returns the written file's Uri, or null when this one entry could not be stored. */
    private fun write(context: Context, directory: String, name: String, input: InputStream, check: () -> Unit): Uri? =
        if (Build.VERSION.SDK_INT >= 29) writeMediaStore(context, directory, name, input, check) else writeFile(context, directory, name, input, check)

    @RequiresApi(29)
    private fun writeMediaStore(context: Context, directory: String, name: String, input: InputStream, check: () -> Unit): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, "$directory/")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) }.getOrNull()
            ?: run { drain(input, check); return null }
        try {
            val output = resolver.openOutputStream(uri) ?: throw IOException("output unavailable")
            output.use { copy(input, it, check) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    @Suppress("DEPRECATION")
    private fun writeFile(context: Context, directory: String, name: String, input: InputStream, check: () -> Unit): Uri? {
        val root = Environment.getExternalStorageDirectory().canonicalFile
        val parent = File(root, directory)
        val target = File(parent, name)
        if (!target.canonicalPath.startsWith(File(root, Environment.DIRECTORY_DOWNLOADS).canonicalPath + File.separator)) {
            drain(input, check); return null
        }
        if (!parent.isDirectory && !parent.mkdirs()) throw SecurityException("folder unavailable")
        val file = uniqueFile(target)
        try {
            file.outputStream().use { copy(input, it, check) }
        } catch (error: Throwable) {
            file.delete(); throw error
        }
        MediaScannerConnection.scanFile(context.applicationContext, arrayOf(file.absolutePath), null, null)
        return Uri.fromFile(file)
    }

    private fun copy(input: InputStream, output: OutputStream, check: () -> Unit) {
        val buffer = ByteArray(BUFFER)
        while (true) {
            check()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
    }

    private fun drain(input: InputStream, check: () -> Unit) {
        val buffer = ByteArray(BUFFER)
        while (true) { check(); if (input.read(buffer) < 0) break }
    }

    private fun uniqueFile(target: File): File {
        if (!target.exists()) return target
        val base = target.nameWithoutExtension
        val ext = target.extension.let { if (it.isEmpty()) "" else ".$it" }
        var index = 2
        while (true) {
            val candidate = File(target.parentFile, "$base ($index)$ext")
            if (!candidate.exists()) return candidate
            index++
        }
    }

    @Suppress("DEPRECATION")
    private fun uniqueFolder(context: Context, base: String): String {
        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        fun taken(name: String): Boolean {
            if (File(downloads, name).exists()) return true
            if (Build.VERSION.SDK_INT < 29) return false
            return runCatching {
                context.contentResolver.query(
                    MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), arrayOf(MediaStore.Downloads._ID),
                    "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?", arrayOf("${Environment.DIRECTORY_DOWNLOADS}/$name/%"), null,
                )?.use { it.count > 0 } ?: false
            }.getOrDefault(false)
        }
        if (!taken(base)) return base
        var index = 2
        while (taken("$base ($index)")) index++
        return "$base ($index)"
    }

    private fun safeSegment(value: String): String =
        value.replace(Regex("[\\u0000-\\u001f/\\\\:*?\"<>|]"), "_").trim().trimEnd('.').take(120)

    fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ArchiveFormats.extension(name)) ?: when (ArchiveFormats.extension(name)) {
            "mkv" -> "video/x-matroska"
            "srt" -> "application/x-subrip"
            else -> "application/octet-stream"
        }
}
