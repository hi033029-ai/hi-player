package com.example.player

import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/** One element of a Matroska (.mkv / .webm) file: its id and where its data is. */
internal class MatroskaElement(val id: Long, val dataStart: Long, val size: Long) {
    /** Unknown-size elements report -1 and have no known end. */
    val end: Long get() = if (size < 0) Long.MAX_VALUE else dataStart + size
}

/** Reads single elements of a Matroska file. Nothing is written; call off the main thread. */
internal class MatroskaReader(private val channel: FileChannel) {
    private val fileSize = channel.size()
    private var heldAt = 0L
    private var held = ByteArray(0)

    /** Reads a whole element at once, so going through its many small parts needs no further file reads. */
    fun hold(element: MatroskaElement, maxBytes: Long): Boolean {
        if (element.size !in 1..maxBytes || element.end > fileSize) return false
        val bytes = read(element.dataStart, element.size.toInt()) ?: return false
        heldAt = element.dataStart
        held = bytes
        return bytes.size.toLong() == element.size
    }

    fun element(position: Long): MatroskaElement? {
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
        return MatroskaElement(id, dataStart, if (allOnes) -1L else size)
    }

    fun children(parent: MatroskaElement, limit: Int = 4096): List<MatroskaElement> {
        if (parent.size < 0) return emptyList()
        val list = mutableListOf<MatroskaElement>()
        var pos = parent.dataStart
        val end = minOf(parent.end, fileSize)
        while (pos < end && list.size < limit) {
            val child = element(pos) ?: break
            if (child.size < 0 || child.end > end) break
            list += child
            pos = child.end
        }
        return list
    }

    fun uint(element: MatroskaElement): Long {
        if (element.size !in 1..8) return 0L
        val bytes = read(element.dataStart, element.size.toInt()) ?: return 0L
        var value = 0L
        for (b in bytes) value = (value shl 8) or (b.toLong() and 0xFF)
        return value
    }

    fun string(element: MatroskaElement): String? {
        if (element.size !in 0..4096) return null
        val bytes = read(element.dataStart, element.size.toInt()) ?: return null
        return String(bytes, Charsets.UTF_8).trimEnd('\u0000')
    }

    private fun read(position: Long, length: Int): ByteArray? {
        val available = (fileSize - position).coerceAtMost(length.toLong()).toInt()
        if (available <= 0) return null
        val inHeld = position - heldAt
        if (inHeld >= 0 && inHeld + available <= held.size) {
            return held.copyOfRange(inHeld.toInt(), inHeld.toInt() + available)
        }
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
