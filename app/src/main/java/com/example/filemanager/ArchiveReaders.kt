package com.example.filemanager

import android.content.Context
import android.net.Uri
import com.github.junrar.Archive
import com.github.junrar.io.SeekableReadOnlyByteChannel
import com.github.junrar.volume.Volume
import com.github.junrar.volume.VolumeManager
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** RAR up to RAR4 (junrar). RAR5 and split archives are reported, not guessed at. Android 8+ only. */
internal object RarReader {
    suspend fun read(context: Context, source: Uri, sink: DownloadArchiveExtractor.Sink) {
        val (descriptor, channel) = DownloadArchiveExtractor.channel(context, source)
        descriptor.use {
            channel.use {
                val volumes = object : VolumeManager {
                    override fun nextVolume(archive: Archive, lastVolume: Volume?): Volume? =
                        if (lastVolume != null) null else object : Volume {
                            override fun getChannel(): SeekableReadOnlyByteChannel = RarChannel(channel)
                            override fun getLength(): Long = channel.size()
                            override fun getArchive(): Archive = archive
                        }
                }
                Archive(volumes, null, null).use { archive ->
                    if (archive.isEncrypted) throw com.github.junrar.exception.UnsupportedRarEncryptedException()
                    for (header in archive.fileHeaders) {
                        if (header.isDirectory) continue
                        if (header.isSplitAfter || header.isSplitBefore) throw DownloadArchiveExtractor.MultipartArchive()
                        if (header.isEncrypted) throw com.github.junrar.exception.UnsupportedRarEncryptedException()
                        sink.file(header.fileName) { output -> archive.extractFile(header, output) }
                    }
                }
            }
        }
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

/** 7z (Commons Compress). Android 8+ only. */
internal object SevenZReader {
    private const val MEMORY_KIB = 192 * 1024

    suspend fun read(context: Context, source: Uri, sink: DownloadArchiveExtractor.Sink) {
        val (descriptor, channel) = DownloadArchiveExtractor.channel(context, source)
        descriptor.use {
            SevenZFile.builder().setSeekableByteChannel(channel).setMaxMemoryLimitKiB(MEMORY_KIB).get().use { archive ->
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
