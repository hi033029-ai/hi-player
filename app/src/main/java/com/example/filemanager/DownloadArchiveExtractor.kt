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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Which archives HiOne can open itself: ZIP, RAR (RAR4 and RAR5), 7z and the TAR family,
 * including split sets (name.part1.rar, name.rar + name.r00, name.7z.001).
 */
internal object ArchiveFormats {
    enum class Kind { ZIP, RAR, SEVEN_Z, TAR, TAR_GZ, TAR_BZ2, TAR_XZ, GZ, BZ2, XZ, OTHER }

    private val numberedPart = Regex("\\.\\d{3}$")
    private val oldRarPart = Regex("\\.r\\d{2}$")
    private val newRarPart = Regex("\\.part\\d+\\.rar$")
    private val spannedZipPart = Regex("\\.z\\d{2}$")

    fun kind(name: String, mime: String? = null): Kind? {
        val lower = name.lowercase(Locale.ROOT)
        // name.7z.001: the kind of what was split.
        if (numberedPart.containsMatchIn(lower)) {
            return kind(lower.dropLast(4))?.takeIf { it != Kind.OTHER }
        }
        return when {
            lower.endsWith(".zip") || (extension(lower).isEmpty() && mime == "application/zip") -> Kind.ZIP
            lower.endsWith(".rar") || oldRarPart.containsMatchIn(lower) || mime == "application/vnd.rar" || mime == "application/x-rar-compressed" -> Kind.RAR
            lower.endsWith(".7z") || mime == "application/x-7z-compressed" -> Kind.SEVEN_Z
            lower.endsWith(".tar") -> Kind.TAR
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> Kind.TAR_GZ
            lower.endsWith(".tar.bz2") || lower.endsWith(".tbz2") -> Kind.TAR_BZ2
            lower.endsWith(".tar.xz") || lower.endsWith(".txz") -> Kind.TAR_XZ
            lower.endsWith(".gz") -> Kind.GZ
            lower.endsWith(".bz2") -> Kind.BZ2
            lower.endsWith(".xz") -> Kind.XZ
            // Spanned ZIP parts (.z01) can't be joined; reported, not guessed at.
            spannedZipPart.containsMatchIn(lower) -> Kind.OTHER
            lower.endsWith(".zst") || lower.endsWith(".lz") || lower.endsWith(".lzma") || lower.endsWith(".cab") -> Kind.OTHER
            else -> null
        }
    }

    fun extension(name: String): String = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
    fun isArchive(name: String, mime: String? = null): Boolean = kind(name, mime) != null
    /** Every known kind except [Kind.OTHER], on every supported Android version. */
    fun canExtract(name: String, mime: String? = null): Boolean = kind(name, mime).let { it != null && it != Kind.OTHER }
    /** Short user-facing type name, such as "RAR". */
    fun label(name: String): String = extension(name).uppercase(Locale.ROOT).ifBlank { "This" }
    /** The archive's name without archive and part extensions, for its folder. */
    fun baseName(name: String): String {
        var base = name
        val lower = { base.lowercase(Locale.ROOT) }
        if (numberedPart.containsMatchIn(lower())) base = base.dropLast(4)
        newRarPart.find(lower())?.let { base = base.substring(0, it.range.first); return base }
        if (oldRarPart.containsMatchIn(lower())) return base.dropLast(4)
        val double = listOf(".tar.gz", ".tar.bz2", ".tar.xz").firstOrNull { lower().endsWith(it) }
        return if (double != null) base.dropLast(double.length) else base.substringBeforeLast('.')
    }
}

internal data class ExtractedMedia(val uri: String, val name: String, val video: Boolean)

/** Episode 2 before Episode 10. */
internal val naturalNameOrder: Comparator<String> = Comparator { a, b ->
    val chunk = Regex("\\d+|\\D+")
    val left = chunk.findAll(a.lowercase(Locale.ROOT)).map { it.value }.toList()
    val right = chunk.findAll(b.lowercase(Locale.ROOT)).map { it.value }.toList()
    for (i in 0 until minOf(left.size, right.size)) {
        val x = left[i]; val y = right[i]
        val compared = if (x[0].isDigit() && y[0].isDigit()) {
            val trimmedX = x.trimStart('0'); val trimmedY = y.trimStart('0')
            if (trimmedX.length != trimmedY.length) trimmedX.length - trimmedY.length else trimmedX.compareTo(trimmedY)
        } else x.compareTo(y)
        if (compared != 0) return@Comparator compared
    }
    left.size - right.size
}

internal sealed interface ArchiveExtractResult {
    /** [folder] is a readable location such as "Download/Movies"; [folderPath] its full path. */
    /** [archives] are the archive file and any other parts it was read from. */
    data class Done(val folder: String, val folderPath: String, val files: Int, val skipped: Int, val media: List<ExtractedMedia>,
                    val archives: List<String> = emptyList()) : ArchiveExtractResult
    data class Failed(val reason: Reason, val filesWritten: Int, val folder: String?, val folderPath: String? = null) : ArchiveExtractResult
    enum class Reason {
        UNSUPPORTED, MULTIPART, MISSING_PART, NEEDS_PASSWORD, WRONG_PASSWORD, PASSWORD,
        DAMAGED, TOO_BIG, NO_SPACE, STORAGE,
    }
}

/**
 * Extracts ZIP, RAR (RAR4 and older), 7z and TAR archives. Every entry name is cleaned and must stay
 * inside the destination folder; links and anything escaping it are skipped. Nothing here is logged.
 */
internal object DownloadArchiveExtractor {
    private const val BUFFER = 64 * 1024

    /** Where extracted files go. */
    interface Destination {
        /** Readable folder name, such as "Download/Movies". */
        val label: String
        val path: String
        /** Writes one file; returns its Uri, or null when it could not be stored. */
        fun write(directories: List<String>, name: String, produce: (OutputStream) -> Unit): Uri?
    }

    /** Download/<name>/ - MediaStore on Android 10+ (no permission needed), files before that. */
    fun downloadsDestination(context: Context, archiveName: String): Destination {
        val app = context.applicationContext
        val folder = "${Environment.DIRECTORY_DOWNLOADS}/${uniqueFolder(app, safeSegment(ArchiveFormats.baseName(archiveName)).ifBlank { "Extracted files" })}"
        @Suppress("DEPRECATION")
        val full = File(Environment.getExternalStorageDirectory(), folder).absolutePath
        return object : Destination {
            override val label = folder
            override val path = full
            override fun write(directories: List<String>, name: String, produce: (OutputStream) -> Unit): Uri? {
                val relative = (listOf(folder) + directories).joinToString("/")
                return if (Build.VERSION.SDK_INT >= 29) writeMediaStore(app, relative, name, produce)
                else writeFile(app, File(full).parentFile!!.parentFile!!, relative, name, produce)
            }
        }
    }

    /** A folder the file manager can write to directly. */
    fun folderDestination(context: Context, folder: File): Destination {
        val app = context.applicationContext
        val root = folder.canonicalFile
        return object : Destination {
            override val label = root.name
            override val path = root.absolutePath
            override fun write(directories: List<String>, name: String, produce: (OutputStream) -> Unit): Uri? {
                val parent = File(root, directories.joinToString(File.separator))
                val target = File(parent, name)
                if (!target.canonicalPath.startsWith(root.path + File.separator)) return null
                if (!parent.isDirectory && !parent.mkdirs()) throw SecurityException("folder unavailable")
                val file = uniqueFile(target)
                try { file.outputStream().use(produce) } catch (error: Throwable) { file.delete(); throw error }
                MediaScannerConnection.scanFile(app, arrayOf(file.absolutePath), null, null)
                return Uri.fromFile(file)
            }
        }
    }

    /**
     * Extracts [source] (any part of a split set finds the others beside it). [password] is used
     * for this call only and never stored; a locked archive without one fails with
     * [ArchiveExtractResult.Reason.NEEDS_PASSWORD] so the caller can ask.
     */
    suspend fun extract(
        context: Context,
        source: Uri,
        archiveName: String,
        mime: String? = null,
        destination: Destination? = null,
        password: CharArray? = null,
        onProgress: (files: Int, current: String) -> Unit,
    ): ArchiveExtractResult = withContext(Dispatchers.IO) {
        val kind = ArchiveFormats.kind(archiveName, mime)
        if (kind == null || kind == ArchiveFormats.Kind.OTHER) {
            val spanned = archiveName.lowercase(Locale.ROOT).let { it.matches(Regex(".*\\.z\\d{2}$")) }
            return@withContext failed(if (spanned) ArchiveExtractResult.Reason.MULTIPART else ArchiveExtractResult.Reason.UNSUPPORTED)
        }
        val app = context.applicationContext
        val parts = try {
            ArchiveParts.resolve(app, source, archiveName)
        } catch (error: Throwable) {
            return@withContext failed(reasonFor(error, password != null, splitName = true))
        }
        val target = destination ?: downloadsDestination(app, archiveName)
        val sink = Sink(target, onProgress)
        // Java readers need Android 8; libarchive covers older phones and RAR5.
        val modern = Build.VERSION.SDK_INT >= 26
        try {
            when (kind) {
                ArchiveFormats.Kind.ZIP ->
                    if (password != null) LibArchiveReader.read(app, parts, password, sink)
                    else joined(app, parts).use { input -> readZip(input, sink) }
                ArchiveFormats.Kind.RAR ->
                    if (modern) RarReader.read(app, parts, password, sink) else LibArchiveReader.read(app, parts, password, sink)
                ArchiveFormats.Kind.SEVEN_Z ->
                    if (modern) SevenZReader.read(app, parts, password, sink) else LibArchiveReader.read(app, parts, password, sink)
                ArchiveFormats.Kind.TAR, ArchiveFormats.Kind.TAR_GZ, ArchiveFormats.Kind.TAR_BZ2, ArchiveFormats.Kind.TAR_XZ ->
                    if (modern) joined(app, parts).use { input -> TarReader.read(input, kind, sink) }
                    else LibArchiveReader.read(app, parts, null, sink)
                ArchiveFormats.Kind.GZ, ArchiveFormats.Kind.BZ2, ArchiveFormats.Kind.XZ ->
                    if (modern) joined(app, parts).use { input -> TarReader.single(input, kind, ArchiveFormats.baseName(archiveName), sink) }
                    else LibArchiveReader.read(app, parts, null, sink, singleFileName = ArchiveFormats.baseName(archiveName))
                ArchiveFormats.Kind.OTHER -> Unit
            }
            if (sink.written == 0 && sink.skipped == 0) sink.failed(ArchiveExtractResult.Reason.DAMAGED)
            else ArchiveExtractResult.Done(target.label, target.path, sink.written, sink.skipped,
                sink.media.sortedWith(compareBy(naturalNameOrder) { it.name }), parts.map(Uri::toString))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            // The cause of a library error can be our own cancellation.
            if (generateSequence(error) { it.cause }.any { it is CancellationException }) throw CancellationException("stopped")
            // A lone part of what looks like a split set most likely misses the rest.
            sink.failed(reasonFor(error, password != null, splitName = parts.size == 1 && ArchiveParts.looksSplit(archiveName)))
        }
    }

    private fun failed(reason: ArchiveExtractResult.Reason) = ArchiveExtractResult.Failed(reason, 0, null)

    private fun reasonFor(error: Throwable, passwordGiven: Boolean, splitName: Boolean = false): ArchiveExtractResult.Reason {
        // Matched by type, not class name: release builds rename classes.
        val chain = generateSequence(error) { it.cause }.toList()
        val messages = chain.joinToString(" ") { it.message.orEmpty() }
        val damaged = chain.any {
            it is com.github.junrar.exception.CrcErrorException || it is com.github.junrar.exception.CorruptHeaderException ||
                it is com.github.junrar.exception.BadRarArchiveException
        } || messages.contains("checksum", true) || messages.contains("crc", true)
        return when {
            chain.any { it is NeedsPassword || it is org.apache.commons.compress.PasswordRequiredException } -> ArchiveExtractResult.Reason.NEEDS_PASSWORD
            chain.any { it is com.github.junrar.exception.UnsupportedRarEncryptedException || it is com.github.junrar.exception.InitDeciphererFailedException } ->
                if (passwordGiven) ArchiveExtractResult.Reason.WRONG_PASSWORD else ArchiveExtractResult.Reason.NEEDS_PASSWORD
            // libarchive's own wording (C strings, not renamed by R8).
            messages.contains("passphrase", true) ->
                if (passwordGiven) ArchiveExtractResult.Reason.WRONG_PASSWORD else ArchiveExtractResult.Reason.NEEDS_PASSWORD
            messages.contains("encrypt", true) && (messages.contains("not supported", true) || messages.contains("unsupported", true)) ->
                ArchiveExtractResult.Reason.PASSWORD
            chain.any { it is ZipException } && messages.contains("encrypt", true) ->
                if (passwordGiven) ArchiveExtractResult.Reason.WRONG_PASSWORD else ArchiveExtractResult.Reason.NEEDS_PASSWORD
            chain.any { it is org.apache.commons.compress.MemoryLimitException || it is OutOfMemoryError } -> ArchiveExtractResult.Reason.TOO_BIG
            messages.contains("ENOSPC") || messages.contains("No space", true) -> ArchiveExtractResult.Reason.NO_SPACE
            chain.any { it is ArchiveParts.MissingPart } -> ArchiveExtractResult.Reason.MISSING_PART
            chain.any { it is MultipartArchive } -> ArchiveExtractResult.Reason.MULTIPART
            chain.any { it is UnsatisfiedLinkError } -> ArchiveExtractResult.Reason.UNSUPPORTED
            chain.any { it is SecurityException || it is java.io.FileNotFoundException } -> ArchiveExtractResult.Reason.STORAGE
            passwordGiven && damaged -> ArchiveExtractResult.Reason.WRONG_PASSWORD
            splitName -> ArchiveExtractResult.Reason.MISSING_PART
            passwordGiven -> ArchiveExtractResult.Reason.WRONG_PASSWORD
            else -> ArchiveExtractResult.Reason.DAMAGED
        }
    }

    /** A locked archive and no password yet. */
    internal class NeedsPassword : IOException("password needed")

    internal class MultipartArchive : IOException("split in a way HiOne can't join")

    /** Counts what was written and turns entry names into safe folder paths. */
    internal class Sink(private val destination: Destination, private val onProgress: (Int, String) -> Unit) {
        var written = 0
        var skipped = 0
        val media = mutableListOf<ExtractedMedia>()

        fun failed(reason: ArchiveExtractResult.Reason) = ArchiveExtractResult.Failed(
            reason, written, destination.label.takeIf { written > 0 }, destination.path.takeIf { written > 0 },
        )

        fun skip() { skipped++ }

        suspend fun file(rawName: String, produce: (OutputStream) -> Unit) {
            val context = currentCoroutineContext()
            context.ensureActive()
            val segments = rawName.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
            if (segments.isEmpty() || segments.any { it == ".." }) { skipped++; return }
            val clean = segments.map(::safeSegment).map { it.ifBlank { "_" } }
            val name = clean.last()
            onProgress(written, name)
            val uri = destination.write(clean.dropLast(1), name) { output -> produce(CheckedOutput(output) { context.ensureActive() }) }
            if (uri == null) { skipped++; return }
            written++
            val type = mimeOf(name)
            if (type.startsWith("video/") || type.startsWith("audio/")) media += ExtractedMedia(uri.toString(), name, type.startsWith("video/"))
        }
    }

    /** Stops a long write as soon as the person taps Stop. */
    private class CheckedOutput(private val output: OutputStream, private val check: () -> Unit) : OutputStream() {
        override fun write(b: Int) { output.write(b) }
        override fun write(b: ByteArray, off: Int, len: Int) { check(); output.write(b, off, len) }
        override fun flush() = output.flush()
        override fun close() = output.close()
    }

    internal fun copy(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
        }
    }

    private fun open(context: Context, source: Uri): InputStream =
        context.contentResolver.openInputStream(source)?.buffered(BUFFER) ?: throw java.io.FileNotFoundException("source")

    /** The parts of a split file read one after another, as the original file. */
    private fun joined(context: Context, parts: List<Uri>): InputStream {
        if (parts.size == 1) return open(context, parts.single())
        val remaining = parts.iterator()
        return java.io.SequenceInputStream(object : java.util.Enumeration<InputStream> {
            override fun hasMoreElements() = remaining.hasNext()
            override fun nextElement(): InputStream = open(context, remaining.next())
        }).buffered(BUFFER)
    }

    /** A seekable view of the file, for formats that jump around (RAR, 7z). */
    internal fun channel(context: Context, source: Uri): Pair<android.os.ParcelFileDescriptor, java.nio.channels.FileChannel> {
        val descriptor = context.contentResolver.openFileDescriptor(source, "r") ?: throw java.io.FileNotFoundException("source")
        return descriptor to FileInputStream(descriptor.fileDescriptor).channel
    }

    private suspend fun readZip(input: InputStream, sink: Sink) {
        // Names without the UTF-8 flag use the classic ZIP code page, so they never fail to decode.
        val names = runCatching { Charset.forName("IBM437") }.getOrDefault(Charsets.UTF_8)
        ZipInputStream(input, names).use { zip ->
            while (true) {
                val entry = try {
                    zip.nextEntry ?: break
                } catch (error: ZipException) {
                    if (error.message.orEmpty().contains("encrypt", true)) throw NeedsPassword() else throw error
                }
                if (!entry.isDirectory) try {
                    sink.file(entry.name) { output -> copy(zip, output) }
                } catch (error: ZipException) {
                    // Java's ZIP reader can't decrypt; ask for the password and use libarchive.
                    if (error.message.orEmpty().contains("encrypt", true)) throw NeedsPassword() else throw error
                }
                zip.closeEntry()
            }
        }
    }

    @RequiresApi(29)
    private fun writeMediaStore(context: Context, directory: String, name: String, produce: (OutputStream) -> Unit): Uri? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mimeOf(name))
            put(MediaStore.Downloads.RELATIVE_PATH, "$directory/")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values) }.getOrNull()
            ?: run { produce(DiscardOutput); return null }
        try {
            (resolver.openOutputStream(uri) ?: throw IOException("output unavailable")).use(produce)
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (error: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }

    private fun writeFile(context: Context, storageRoot: File, directory: String, name: String, produce: (OutputStream) -> Unit): Uri? {
        val parent = File(storageRoot, directory)
        val target = File(parent, name)
        if (!target.canonicalPath.startsWith(File(storageRoot, Environment.DIRECTORY_DOWNLOADS).canonicalPath + File.separator)) {
            produce(DiscardOutput); return null
        }
        if (!parent.isDirectory && !parent.mkdirs()) throw SecurityException("folder unavailable")
        val file = uniqueFile(target)
        try { file.outputStream().use(produce) } catch (error: Throwable) { file.delete(); throw error }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), null, null)
        return Uri.fromFile(file)
    }

    /** Reads past an entry that could not be stored, so the next one lines up. */
    private object DiscardOutput : OutputStream() {
        override fun write(b: Int) = Unit
        override fun write(b: ByteArray, off: Int, len: Int) = Unit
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

    internal fun safeSegment(value: String): String =
        value.replace(Regex("[\\u0000-\\u001f/\\\\:*?\"<>|]"), "_").trim().trimEnd('.').take(120)

    fun mimeOf(name: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ArchiveFormats.extension(name)) ?: when (ArchiveFormats.extension(name)) {
            "mkv" -> "video/x-matroska"
            "srt" -> "application/x-subrip"
            else -> "application/octet-stream"
        }
}

/** Plain-language reason with a next step; no library or system wording reaches the screen. */
internal fun ArchiveExtractResult.Reason.userMessage(): String = when (this) {
    ArchiveExtractResult.Reason.MISSING_PART -> "A part of this split archive is missing. Download every part into the same folder, then try again."
    ArchiveExtractResult.Reason.NEEDS_PASSWORD -> "This archive is locked with a password."
    ArchiveExtractResult.Reason.WRONG_PASSWORD -> "That password didn't open it. Check it and try again. If it's right, the file may be damaged."
    ArchiveExtractResult.Reason.UNSUPPORTED -> "HiOne can extract ZIP, RAR, 7z and TAR files. Open this one with another app instead."
    ArchiveExtractResult.Reason.MULTIPART -> "This is a split ZIP (.z01, .z02…), which HiOne can't join yet. Open it with another app instead."
    ArchiveExtractResult.Reason.PASSWORD -> "This archive uses a kind of encryption HiOne can't open yet. Open it with another app instead."
    ArchiveExtractResult.Reason.DAMAGED -> "The file looks incomplete or damaged. Try downloading it again."
    ArchiveExtractResult.Reason.TOO_BIG -> "This archive needs more memory than this phone can spare. Open it with another app instead."
    ArchiveExtractResult.Reason.NO_SPACE -> "Your phone ran out of storage. Free up some space, then try again."
    ArchiveExtractResult.Reason.STORAGE -> "HiOne couldn't read the file or save the extracted files. Check storage access, then try again."
}
