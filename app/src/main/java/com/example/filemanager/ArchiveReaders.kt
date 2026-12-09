package com.example.filemanager

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.system.OsConstants
import androidx.annotation.RequiresApi
import com.github.junrar.Archive
import com.github.junrar.io.SeekableReadOnlyByteChannel
import com.github.junrar.volume.Volume
import com.github.junrar.volume.VolumeManager
import me.zhanghai.android.libarchive.Archive as LibArchive
import me.zhanghai.android.libarchive.ArchiveEntry as LibArchiveEntry
import me.zhanghai.android.libarchive.ArchiveException as LibArchiveException
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.apache.commons.compress.utils.MultiReadOnlySeekableByteChannel
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.Locale

/** Opened parts of one archive, closed together. */
private class OpenedParts(context: Context, parts: List<Uri>) : AutoCloseable {
    private val opened = ArrayList<Pair<android.os.ParcelFileDescriptor, FileChannel>>()
    init {
        try {
            parts.forEach { opened += DownloadArchiveExtractor.channel(context, it) }
        } catch (error: Throwable) {
            close(); throw error
        }
    }
    val channels: List<FileChannel> get() = opened.map { it.second }
    override fun close() {
        opened.forEach { (descriptor, channel) -> runCatching { channel.close() }; runCatching { descriptor.close() } }
        opened.clear()
    }
}

/**
 * Finds the other parts of a split archive beside the one tapped:
 * name.part1.rar…, name.rar + name.r00…, and name.ext.001…. Spanned ZIP (.z01) is refused.
 */
internal object ArchiveParts {
    class MissingPart : IOException("a part is missing")

    private class Style(val prefix: String, val nameAt: (Int) -> String, val indexOf: (String) -> Int?, val splitWithoutSiblings: Boolean)

    private val newRar = Regex("^(.*)\\.part(\\d+)\\.rar$", RegexOption.IGNORE_CASE)
    private val oldRar = Regex("^(.*)\\.(rar|r(\\d{2}))$", RegexOption.IGNORE_CASE)
    private val numbered = Regex("^(.*)\\.(\\d{3})$")
    private val spannedZip = Regex("^(.*)\\.(zip|z\\d{2})$", RegexOption.IGNORE_CASE)

    fun looksSplit(name: String): Boolean = newRar.matches(name) || numbered.matches(name) ||
        oldRar.matchEntire(name)?.groupValues?.get(3)?.isNotEmpty() == true

    private fun style(name: String): Style? {
        newRar.matchEntire(name)?.let { match ->
            val prefix = match.groupValues[1]
            val width = match.groupValues[2].length
            return Style(prefix, { i -> "$prefix.part${(i + 1).toString().padStart(width, '0')}.rar" },
                { other -> newRar.matchEntire(other)?.takeIf { it.groupValues[1].equals(prefix, true) }?.groupValues?.get(2)?.toIntOrNull()?.minus(1) },
                splitWithoutSiblings = match.groupValues[2].trimStart('0') != "1")
        }
        numbered.matchEntire(name)?.let { match ->
            val prefix = match.groupValues[1]
            return Style(prefix, { i -> "$prefix.${(i + 1).toString().padStart(3, '0')}" },
                { other -> numbered.matchEntire(other)?.takeIf { it.groupValues[1].equals(prefix, true) }?.groupValues?.get(2)?.toIntOrNull()?.minus(1) },
                splitWithoutSiblings = match.groupValues[2] != "001")
        }
        oldRar.matchEntire(name)?.let { match ->
            val prefix = match.groupValues[1]
            return Style(prefix, { i -> if (i == 0) "$prefix.rar" else "$prefix.r${(i - 1).toString().padStart(2, '0')}" },
                { other ->
                    oldRar.matchEntire(other)?.takeIf { it.groupValues[1].equals(prefix, true) }?.let { found ->
                        found.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull()?.plus(1) ?: 0
                    }
                },
                splitWithoutSiblings = match.groupValues[3].isNotEmpty())
        }
        return null
    }

    /** The archive's parts in order, first part first; just [source] when it isn't split. */
    fun resolve(context: Context, source: Uri, name: String): List<Uri> {
        spannedZip.matchEntire(name)?.let { match ->
            if (!match.groupValues[2].equals("zip", true)) throw DownloadArchiveExtractor.MultipartArchive()
            val siblings = siblings(context, source, match.groupValues[1]) ?: return listOf(source)
            val partName = Regex("^${Regex.escape(match.groupValues[1].lowercase(Locale.ROOT))}\\.z\\d{2}$")
            if (siblings.keys.any(partName::matches)) throw DownloadArchiveExtractor.MultipartArchive()
            return listOf(source)
        }
        val style = style(name) ?: return listOf(source)
        val siblings = siblings(context, source, style.prefix)
            ?: return if (style.splitWithoutSiblings) throw MissingPart() else listOf(source)
        val parts = ArrayList<Uri>()
        while (true) {
            val partName = style.nameAt(parts.size)
            // The tapped part keeps the Uri it was opened with.
            parts += if (partName.equals(name, true)) source else siblings[partName.lowercase(Locale.ROOT)] ?: break
        }
        val tapped = style.indexOf(name) ?: 0
        val highest = siblings.keys.mapNotNull(style.indexOf).maxOrNull() ?: 0
        // The first part, or one between the first and the last found, is missing.
        if (parts.isEmpty() || tapped >= parts.size || highest >= parts.size) throw MissingPart()
        return parts
    }

    /** Lower-case name → Uri of files beside [source] whose names start with [prefix]; null when they can't be listed. */
    private fun siblings(context: Context, source: Uri, prefix: String): Map<String, Uri>? {
        val start = "${prefix.lowercase(Locale.ROOT)}."
        fun fromFolder(folder: File?): Map<String, Uri>? = folder?.listFiles()
            ?.filter { it.isFile && it.name.lowercase(Locale.ROOT).startsWith(start) }
            ?.associate { it.name.lowercase(Locale.ROOT) to Uri.fromFile(it) }
        if (source.scheme == "file") return source.path?.let { fromFolder(File(it).parentFile) }
        if (source.scheme != "content") return null
        // A readable file path (older Android, or all-files access).
        val path = runCatching {
            @Suppress("DEPRECATION")
            context.contentResolver.query(source, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
        path?.let { File(it).parentFile }?.let { folder -> fromFolder(folder)?.takeIf { it.isNotEmpty() }?.let { return it } }
        return if (Build.VERSION.SDK_INT >= 29) siblingsInMediaStore(context, source, start) else null
    }

    @RequiresApi(29)
    private fun siblingsInMediaStore(context: Context, source: Uri, start: String): Map<String, Uri>? =
        runCatching { mediaStoreSiblings(context, source, start) }.getOrNull()

    @RequiresApi(29)
    private fun mediaStoreSiblings(context: Context, source: Uri, start: String): Map<String, Uri>? {
        if (source.authority != MediaStore.AUTHORITY) return null
        val resolver = context.contentResolver
        val place = resolver.query(source, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME),
            null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) null
            else cursor.getString(0)?.let { relative -> relative to (cursor.getString(1) ?: MediaStore.VOLUME_EXTERNAL_PRIMARY) }
        } ?: return null
        val files = MediaStore.Files.getContentUri(place.second)
        val escaped = start.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val found = HashMap<String, Uri>()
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

/** RAR4 and older (junrar), with parts and passwords; RAR5 through libarchive. Android 8+ only. */
internal object RarReader {
    suspend fun read(context: Context, parts: List<Uri>, password: CharArray?, sink: DownloadArchiveExtractor.Sink) {
        val rar4 = try {
            readRar4(context, parts, password, sink)
            true
        } catch (error: Exception) {
            // RAR5 is recognised from the signature, before anything is written.
            if (generateSequence<Throwable>(error) { it.cause }.none { it is com.github.junrar.exception.UnsupportedRarV5Exception }) throw error
            false
        }
        if (!rar4) LibArchiveReader.read(context, parts, password, sink)
    }

    private suspend fun readRar4(context: Context, parts: List<Uri>, password: CharArray?, sink: DownloadArchiveExtractor.Sink) {
        OpenedParts(context, parts).use { opened ->
            val channels = opened.channels
            val volumes = object : VolumeManager {
                override fun nextVolume(archive: Archive, lastVolume: Volume?): Volume? {
                    val index = if (lastVolume == null) 0 else (lastVolume as PartVolume).index + 1
                    // Asked for a part that isn't here: the set is incomplete.
                    if (index >= channels.size) { if (index > 0) throw ArchiveParts.MissingPart(); return null }
                    channels[index].position(0)
                    return PartVolume(index, channels[index], archive)
                }
            }
            Archive(volumes, null, password?.let { String(it) }).use { archive ->
                if (archive.isEncrypted && password == null) throw DownloadArchiveExtractor.NeedsPassword()
                while (true) {
                    // Reading a file that spans parts moves junrar on to the next part's headers.
                    val header = archive.nextFileHeader() ?: run {
                        val next = (archive.volume as? PartVolume)?.index?.plus(1) ?: channels.size
                        if (next >= channels.size) null
                        else { archive.volume = volumes.nextVolume(archive, archive.volume); archive.nextFileHeader() }
                    } ?: break
                    if (header.isDirectory) continue
                    // A file that continues from the previous part was written with that part.
                    if (header.isSplitBefore) continue
                    if (header.isEncrypted && password == null) throw DownloadArchiveExtractor.NeedsPassword()
                    sink.file(header.fileName) { output -> archive.extractFile(header, output) }
                }
            }
        }
    }

    private class PartVolume(val index: Int, private val file: FileChannel, private val owner: Archive) : Volume {
        override fun getChannel(): SeekableReadOnlyByteChannel = RarChannel(file)
        override fun getLength(): Long = file.size()
        override fun getArchive(): Archive = owner
    }

    /** junrar's channel over a seekable file; never closes the file itself. */
    private class RarChannel(private val file: FileChannel) : SeekableReadOnlyByteChannel {
        override fun getPosition(): Long = file.position()
        override fun setPosition(pos: Long) { file.position(pos) }
        override fun read(): Int {
            val one = ByteBuffer.allocate(1)
            return if (file.read(one) <= 0) -1 else one.get(0).toInt() and 0xff
        }
        override fun read(buffer: ByteArray, off: Int, count: Int): Int = file.read(ByteBuffer.wrap(buffer, off, count))
        override fun readFully(buffer: ByteArray, count: Int): Int {
            var done = 0
            while (done < count) {
                val read = file.read(ByteBuffer.wrap(buffer, done, count - done))
                if (read < 0) throw java.io.EOFException()
                done += read
            }
            return count
        }
        override fun close() = Unit
    }
}

/** 7z (Commons Compress), including name.7z.001 sets and passwords. Android 8+ only. */
internal object SevenZReader {
    private const val MEMORY_KIB = 192 * 1024

    suspend fun read(context: Context, parts: List<Uri>, password: CharArray?, sink: DownloadArchiveExtractor.Sink) {
        OpenedParts(context, parts).use { opened ->
            val channel = if (opened.channels.size == 1) opened.channels.single()
                else MultiReadOnlySeekableByteChannel(opened.channels)
            val builder = SevenZFile.builder().setSeekableByteChannel(channel).setMaxMemoryLimitKiB(MEMORY_KIB)
            if (password != null) builder.setPassword(password)
            builder.get().use { archive ->
                val current = object : InputStream() {
                    override fun read(): Int = archive.read()
                    override fun read(b: ByteArray, off: Int, len: Int): Int = archive.read(b, off, len)
                }
                while (true) {
                    val entry = archive.nextEntry ?: break
                    if (entry.isDirectory || entry.isAntiItem) continue
                    if (!entry.hasStream()) { sink.file(entry.name) { } ; continue }
                    sink.file(entry.name) { output -> DownloadArchiveExtractor.copy(current, output) }
                }
            }
        }
    }
}

/** TAR, optionally gzip/bzip2/xz compressed, and single compressed files. Android 8+ only. */
internal object TarReader {
    private fun decompress(input: InputStream, kind: ArchiveFormats.Kind): InputStream = when (kind) {
        ArchiveFormats.Kind.TAR_GZ, ArchiveFormats.Kind.GZ -> GzipCompressorInputStream(input, true)
        ArchiveFormats.Kind.TAR_BZ2, ArchiveFormats.Kind.BZ2 -> BZip2CompressorInputStream(input, true)
        ArchiveFormats.Kind.TAR_XZ, ArchiveFormats.Kind.XZ -> XZCompressorInputStream(input, true)
        ArchiveFormats.Kind.TAR -> input
        else -> throw IOException("not a tar archive")
    }

    suspend fun read(input: InputStream, kind: ArchiveFormats.Kind, sink: DownloadArchiveExtractor.Sink) {
        TarArchiveInputStream(decompress(input, kind)).use { tar ->
            while (true) {
                val entry = tar.nextEntry ?: break
                when {
                    entry.isDirectory -> Unit
                    // Links could point anywhere; only real files are extracted.
                    !entry.isFile || entry.isSymbolicLink || entry.isLink -> sink.skip()
                    else -> sink.file(entry.name) { output -> DownloadArchiveExtractor.copy(tar, output) }
                }
            }
        }
    }

    /** A lone .gz/.bz2/.xz holds one file, named after the archive. */
    suspend fun single(input: InputStream, kind: ArchiveFormats.Kind, name: String, sink: DownloadArchiveExtractor.Sink) {
        decompress(input, kind).use { data -> sink.file(name) { output -> DownloadArchiveExtractor.copy(data, output) } }
    }
}

/**
 * libarchive (native): RAR5, password-protected ZIP, and every format on Android 7. The parts of
 * a split set are handed over in order and read as one archive.
 */
internal object LibArchiveReader {
    private const val BUFFER = 64 * 1024

    /** One part with its own read buffer; libarchive keeps a returned buffer until the next read. */
    private class Part(val file: FileChannel) {
        val buffer: ByteBuffer = ByteBuffer.allocateDirect(BUFFER)
    }

    suspend fun read(context: Context, parts: List<Uri>, password: CharArray?, sink: DownloadArchiveExtractor.Sink,
                     singleFileName: String? = null) {
        OpenedParts(context, parts).use { opened ->
            val volumes = opened.channels.map(::Part)
            val archive = LibArchive.readNew()
            try {
                LibArchive.setCharset(archive, Charsets.UTF_8.name().toByteArray())
                LibArchive.readSupportFilterAll(archive)
                if (singleFileName != null) LibArchive.readSupportFormatRaw(archive) else LibArchive.readSupportFormatAll(archive)
                password?.let { LibArchive.readAddPassphrase(archive, String(it).toByteArray(Charsets.UTF_8)) }
                LibArchive.readSetCallbackData(archive, volumes.first())
                volumes.drop(1).forEach { LibArchive.readAppendCallbackData(archive, it) }
                LibArchive.readSetReadCallback<Part>(archive) { _, part ->
                    part.buffer.clear()
                    val read = try { part.file.read(part.buffer) } catch (error: IOException) { throw failure("read", error) }
                    if (read < 0) null else { part.buffer.flip(); part.buffer }
                }
                LibArchive.readSetSkipCallback<Part>(archive) { _, part, request ->
                    try {
                        val from = part.file.position()
                        val to = (from + request).coerceAtMost(part.file.size())
                        part.file.position(to)
                        to - from
                    } catch (error: IOException) { throw failure("skip", error) }
                }
                LibArchive.readSetSeekCallback<Part>(archive) { _, part, offset, whence ->
                    try {
                        val target = when (whence) {
                            OsConstants.SEEK_SET -> offset
                            OsConstants.SEEK_CUR -> part.file.position() + offset
                            OsConstants.SEEK_END -> part.file.size() + offset
                            else -> throw LibArchiveException(LibArchive.ERRNO_FATAL, "seek")
                        }
                        part.file.position(target)
                        target
                    } catch (error: IOException) { throw failure("seek", error) }
                }
                LibArchive.readSetSwitchCallback<Part>(archive) { _, _, next -> next?.file?.position(0) }
                LibArchive.readOpen1(archive)
                val data = ByteBuffer.allocateDirect(BUFFER)
                val chunk = ByteArray(BUFFER)
                while (true) {
                    val entry = LibArchive.readNextHeader(archive)
                    if (entry == 0L) break
                    val type = LibArchiveEntry.filetype(entry)
                    val name = singleFileName ?: LibArchiveEntry.pathnameUtf8(entry)
                        ?: LibArchiveEntry.pathname(entry)?.let { String(it, Charsets.UTF_8) }
                    when {
                        singleFileName == null && type == LibArchiveEntry.AE_IFDIR -> continue
                        // Links could point anywhere; only real files are extracted.
                        name == null || (singleFileName == null && type != LibArchiveEntry.AE_IFREG) -> sink.skip()
                        LibArchiveEntry.isEncrypted(entry) && password == null -> throw DownloadArchiveExtractor.NeedsPassword()
                        else -> sink.file(name) { output ->
                            while (true) {
                                data.clear()
                                LibArchive.readData(archive, data)
                                data.flip()
                                val count = data.remaining()
                                if (count <= 0) break
                                data.get(chunk, 0, count)
                                output.write(chunk, 0, count)
                            }
                        }
                    }
                }
            } finally {
                runCatching { LibArchive.free(archive) }
            }
        }
    }

    private fun failure(step: String, cause: Throwable) = LibArchiveException(LibArchive.ERRNO_FATAL, step, cause)
}
