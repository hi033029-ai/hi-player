package com.example.player

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** One chapter mark: where it starts and its name as written in the file. */
data class VideoChapter(val title: String, val startMs: Long)

/**
 * Reads the chapter list of a Matroska (.mkv / .webm) file. Media3 does not expose Matroska
 * chapters, so HiOne reads the small Chapters element itself. Only the file's own data is read,
 * nothing is written, and an unreadable or chapter-less file simply returns an empty list.
 */
object MatroskaChapters {
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_CHAPTERS = 0x1043A770L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_EDITION = 0x45B9L
    private const val ID_EDITION_HIDDEN = 0x45BDL
    private const val ID_ATOM = 0xB6L
    private const val ID_TIME_START = 0x91L
    private const val ID_FLAG_HIDDEN = 0x98L
    private const val ID_FLAG_ENABLED = 0x4598L
    private const val ID_DISPLAY = 0x80L
    private const val ID_STRING = 0x85L

    private const val MAX_CHAPTERS_BYTES = 2L * 1024 * 1024
    private const val MAX_TOP_LEVEL_SCAN = 64

    fun looksLikeMatroska(path: String, mimeType: String, title: String): Boolean {
        val name = (path.ifBlank { title }).lowercase()
        return mimeType.contains("matroska", true) || mimeType.contains("webm", true) ||
            name.endsWith(".mkv") || name.endsWith(".webm") || name.endsWith(".mkv.part") || name.endsWith(".mk3d")
    }

    /** Call off the main thread. */
    fun read(context: Context, uri: Uri): List<VideoChapter> = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use { channel -> readChannel(channel) }
        } ?: emptyList()
    }.getOrDefault(emptyList())

    internal fun readChannel(channel: FileChannel): List<VideoChapter> {
        val reader = Reader(channel)
        val first = reader.element(0L) ?: return emptyList()
        if (first.id != ID_EBML) return emptyList()
        val segment = reader.element(first.end) ?: return emptyList()
        if (segment.id != ID_SEGMENT) return emptyList()
        val segmentData = segment.dataStart
        val segmentEnd = if (segment.size < 0) channel.size() else minOf(segment.end, channel.size())

        var chaptersAt: Long? = null
        var pos = segmentData
        var scanned = 0
        while (pos < segmentEnd && scanned < MAX_TOP_LEVEL_SCAN) {
            val child = reader.element(pos) ?: break
            scanned++
            when (child.id) {
                ID_CHAPTERS -> return parseChapters(reader, child)
                ID_SEEK_HEAD -> if (chaptersAt == null) chaptersAt = seekHeadChapters(reader, child, segmentData)
                ID_CLUSTER -> break
            }
            if (child.size < 0) break
            pos = child.end
        }
        val target = chaptersAt ?: return emptyList()
        val chapters = reader.element(target) ?: return emptyList()
        return if (chapters.id == ID_CHAPTERS) parseChapters(reader, chapters) else emptyList()
    }

    private fun seekHeadChapters(reader: Reader, seekHead: Element, segmentData: Long): Long? {
        for (seek in reader.children(seekHead)) {
            if (seek.id != ID_SEEK) continue
            var id: Long? = null
            var position: Long? = null
            for (field in reader.children(seek)) {
                when (field.id) {
                    ID_SEEK_ID -> id = reader.uint(field)
                    ID_SEEK_POSITION -> position = reader.uint(field)
                }
            }
            if (id == ID_CHAPTERS && position != null) return segmentData + position
        }
        return null
    }

    private fun parseChapters(reader: Reader, chapters: Element): List<VideoChapter> {
        if (chapters.size < 0 || chapters.size > MAX_CHAPTERS_BYTES) return emptyList()
        val editions = reader.children(chapters).filter { it.id == ID_EDITION }
        // Use the first edition that is not hidden; files almost always have one.
        val edition = editions.firstOrNull { e ->
            reader.children(e).none { it.id == ID_EDITION_HIDDEN && reader.uint(it) == 1L }
        } ?: editions.firstOrNull() ?: return emptyList()
        val result = mutableListOf<VideoChapter>()
        for (atom in reader.children(edition)) {
            if (atom.id != ID_ATOM) continue
            var startNs: Long? = null
            var hidden = false
            var enabled = true
            var title: String? = null
            for (field in reader.children(atom)) {
                when (field.id) {
                    ID_TIME_START -> startNs = reader.uint(field)
                    ID_FLAG_HIDDEN -> hidden = reader.uint(field) == 1L
                    ID_FLAG_ENABLED -> enabled = reader.uint(field) != 0L
                    ID_DISPLAY -> if (title == null) {
                        title = reader.children(field).firstOrNull { it.id == ID_STRING }?.let(reader::string)
                    }
                }
            }
            val start = startNs ?: continue
            if (hidden || !enabled) continue
            val name = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Chapter ${result.size + 1}"
            result += VideoChapter(name, start / 1_000_000L)
        }
        return result.sortedBy { it.startMs }.distinctBy { it.startMs }
    }

    internal class Element(val id: Long, val dataStart: Long, val size: Long) {
        /** Unknown-size elements report -1 and have no known end. */
        val end: Long get() = if (size < 0) Long.MAX_VALUE else dataStart + size
    }

    private class Reader(private val channel: FileChannel) {
        private val fileSize = channel.size()

        fun element(position: Long): Element? {
            if (position < 0 || position >= fileSize) return null
            val head = read(position, 12) ?: return null
            val idLength = vintLength(head[0]) ?: return null
            if (idLength > 4 || head.size < idLength + 1) return null
            var id = 0L
            for (i in 0 until idLength) id = (id shl 8) or (head[i].toLong() and 0xFF)
            val sizeLength = vintLength(head[idLength]) ?: return null
            if (head.size < idLength + sizeLength) return null
            var size = (head[idLength].toLong() and 0xFF) and (0xFF shr sizeLength).toLong()
            var allOnes = size == (0xFF shr sizeLength).toLong()
            for (i in 1 until sizeLength) {
                val b = head[idLength + i].toLong() and 0xFF
                if (b != 0xFFL) allOnes = false
                size = (size shl 8) or b
            }
            val dataStart = position + idLength + sizeLength
            return Element(id, dataStart, if (allOnes) -1L else size)
        }

        fun children(parent: Element): List<Element> {
            if (parent.size < 0) return emptyList()
            val list = mutableListOf<Element>()
            var pos = parent.dataStart
            val end = minOf(parent.end, fileSize)
            while (pos < end && list.size < 4096) {
                val child = element(pos) ?: break
                if (child.size < 0 || child.end > end) break
                list += child
                pos = child.end
            }
            return list
        }

        fun uint(element: Element): Long {
            if (element.size !in 1..8) return 0L
            val bytes = read(element.dataStart, element.size.toInt()) ?: return 0L
            var value = 0L
            for (b in bytes) value = (value shl 8) or (b.toLong() and 0xFF)
            return value
        }

        fun string(element: Element): String? {
            if (element.size !in 0..4096) return null
            val bytes = read(element.dataStart, element.size.toInt()) ?: return null
            return String(bytes, Charsets.UTF_8).trimEnd('\u0000')
        }

        private fun read(position: Long, length: Int): ByteArray? {
            val available = (fileSize - position).coerceAtMost(length.toLong()).toInt()
            if (available <= 0) return null
            val buffer = ByteBuffer.allocate(available)
            var offset = position
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer, offset)
                if (n <= 0) break
                offset += n
            }
            return buffer.array().copyOf(buffer.position())
        }

        private fun vintLength(first: Byte): Int? {
            val b = first.toInt() and 0xFF
            if (b == 0) return null
            return Integer.numberOfLeadingZeros(b) - 24 + 1
        }
    }
}
