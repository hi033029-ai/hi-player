package com.example.player

import android.content.Context
import android.net.Uri
import java.io.FileInputStream
import java.nio.channels.FileChannel
import kotlin.math.roundToInt

/**
 * What a Matroska (.mkv / .webm) file says about itself at its start: which video formats it holds
 * and where its key frames are. Reading only this takes a few small reads, so a big 4K film can
 * start without another part of Android opening the whole file first.
 */
internal object MatroskaHeader {
    private const val ID_EBML = 0x1A45DFA3L
    private const val ID_SEGMENT = 0x18538067L
    private const val ID_SEEK_HEAD = 0x114D9B74L
    private const val ID_SEEK = 0x4DBBL
    private const val ID_SEEK_ID = 0x53ABL
    private const val ID_SEEK_POSITION = 0x53ACL
    private const val ID_INFO = 0x1549A966L
    private const val ID_TIMESTAMP_SCALE = 0x2AD7B1L
    private const val ID_TRACKS = 0x1654AE6BL
    private const val ID_TRACK = 0xAEL
    private const val ID_TRACK_NUMBER = 0xD7L
    private const val ID_TRACK_TYPE = 0x83L
    private const val ID_CODEC = 0x86L
    private const val ID_VIDEO = 0xE0L
    private const val ID_PIXEL_WIDTH = 0xB0L
    private const val ID_PIXEL_HEIGHT = 0xBAL
    private const val ID_DISPLAY_WIDTH = 0x54B0L
    private const val ID_DISPLAY_HEIGHT = 0x54BAL
    private const val ID_DISPLAY_UNIT = 0x54B2L
    private const val ID_CLUSTER = 0x1F43B675L
    private const val ID_CUES = 0x1C53BB6BL
    private const val ID_CUE_POINT = 0xBBL
    private const val ID_CUE_TIME = 0xB3L
    private const val ID_CUE_POSITIONS = 0xB7L
    private const val ID_CUE_TRACK = 0xF7L

    private const val TYPE_VIDEO = 1L
    private const val DEFAULT_TIMESTAMP_SCALE = 1_000_000L
    private const val MAX_TOP_LEVEL_SCAN = 64
    private const val MAX_TRACKS_BYTES = 8L * 1024 * 1024
    private const val MAX_CUES_BYTES = 4L * 1024 * 1024
    private const val MAX_CUE_POINTS = 100_000

    /** Formats HiOne always plays with Media3, so nothing more has to be known about the file. */
    private val MEDIA3_CODECS = setOf("V_MPEGH/ISO/HEVC", "V_AV1", "V_VP9", "V_VP8")

    class VideoTrack(val number: Long, val codec: String, val displaySize: Pair<Int, Int>)

    class Info(val videoTracks: List<VideoTrack>, val keyFramesMs: LongArray) {
        val alwaysMedia3: Boolean get() = videoTracks.isNotEmpty() && videoTracks.all { it.codec in MEDIA3_CODECS }
    }

    /** Call off the main thread. Null when this isn't a readable Matroska file. */
    fun read(context: Context, uri: Uri): Info? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).channel.use(::readChannel)
        }
    }.getOrNull()

    internal fun readChannel(channel: FileChannel): Info? {
        val reader = MatroskaReader(channel)
        val first = reader.element(0L)?.takeIf { it.id == ID_EBML } ?: return null
        val segment = reader.element(first.end)?.takeIf { it.id == ID_SEGMENT } ?: return null
        val segmentEnd = if (segment.size < 0) channel.size() else minOf(segment.end, channel.size())

        val found = HashMap<Long, MatroskaElement>()
        val listed = HashMap<Long, Long>()
        var position = segment.dataStart
        var scanned = 0
        while (position < segmentEnd && scanned++ < MAX_TOP_LEVEL_SCAN) {
            val child = reader.element(position) ?: break
            if (child.id == ID_CLUSTER || child.size < 0) break
            if (child.id == ID_SEEK_HEAD) readSeekHead(reader, child, segment.dataStart, listed)
            else found.putIfAbsent(child.id, child)
            position = child.end
        }
        // Parts written after the pictures (the key-frame list usually is) are found through the file's index.
        fun part(id: Long) = found[id] ?: listed[id]?.let(reader::element)?.takeIf { it.id == id }

        val tracks = part(ID_TRACKS)?.takeIf { it.size in 1..MAX_TRACKS_BYTES } ?: return null
        val videoTracks = reader.children(tracks).filter { it.id == ID_TRACK }.mapNotNull { readVideoTrack(reader, it) }
        val scale = part(ID_INFO)?.let { info ->
            reader.children(info).firstOrNull { it.id == ID_TIMESTAMP_SCALE }?.let(reader::uint)
        }?.takeIf { it > 0 } ?: DEFAULT_TIMESTAMP_SCALE
        val keyFrames = part(ID_CUES)?.let { readKeyFrames(reader, it, videoTracks, scale) } ?: LongArray(0)
        return Info(videoTracks, keyFrames)
    }

    private fun readSeekHead(reader: MatroskaReader, seekHead: MatroskaElement, segmentData: Long, into: MutableMap<Long, Long>) {
        for (seek in reader.children(seekHead)) {
            if (seek.id != ID_SEEK) continue
            val fields = reader.children(seek)
            val id = fields.firstOrNull { it.id == ID_SEEK_ID }?.let(reader::uint) ?: continue
            val at = fields.firstOrNull { it.id == ID_SEEK_POSITION }?.let(reader::uint) ?: continue
            into.putIfAbsent(id, segmentData + at)
        }
    }

    private fun readVideoTrack(reader: MatroskaReader, track: MatroskaElement): VideoTrack? {
        val fields = reader.children(track)
        fun number(id: Long) = fields.firstOrNull { it.id == id }?.let(reader::uint) ?: 0L
        if (number(ID_TRACK_TYPE) != TYPE_VIDEO) return null
        val codec = fields.firstOrNull { it.id == ID_CODEC }?.let(reader::string).orEmpty()
        val video = fields.firstOrNull { it.id == ID_VIDEO }?.let { reader.children(it) }.orEmpty()
        fun size(id: Long) = video.firstOrNull { it.id == id }?.let(reader::uint)?.takeIf { it in 1..65_535 } ?: 0L
        val width = size(ID_PIXEL_WIDTH)
        val height = size(ID_PIXEL_HEIGHT)
        // Display sizes in pixels (unit 0) or as a shape (unit 3) both give the picture's proportions.
        val shapeKnown = (video.firstOrNull { it.id == ID_DISPLAY_UNIT }?.let(reader::uint) ?: 0L).let { it == 0L || it == 3L }
        val shapeWidth = size(ID_DISPLAY_WIDTH)
        val shapeHeight = size(ID_DISPLAY_HEIGHT)
        val shown = if (shapeKnown && shapeWidth > 0 && shapeHeight > 0) (height * shapeWidth.toDouble() / shapeHeight).roundToInt()
            else width.toInt()
        return VideoTrack(number(ID_TRACK_NUMBER), codec, shown to height.toInt())
    }

    private fun readKeyFrames(reader: MatroskaReader, cues: MatroskaElement, videoTracks: List<VideoTrack>, scale: Long): LongArray {
        val video = videoTracks.firstOrNull()?.number ?: return LongArray(0)
        if (!reader.hold(cues, MAX_CUES_BYTES)) return LongArray(0)
        val times = ArrayList<Long>()
        for (point in reader.children(cues, MAX_CUE_POINTS)) {
            if (point.id != ID_CUE_POINT) continue
            val fields = reader.children(point)
            val time = fields.firstOrNull { it.id == ID_CUE_TIME }?.let(reader::uint) ?: continue
            val ofVideo = fields.any { place ->
                place.id == ID_CUE_POSITIONS && reader.children(place).any { it.id == ID_CUE_TRACK && reader.uint(it) == video }
            }
            if (!ofVideo || time < 0 || time > Long.MAX_VALUE / scale) continue
            // Rounded up: a start a fraction before the key frame would begin at the one before it.
            times += (time * scale + 999_999L) / 1_000_000L
        }
        return times.sorted().toLongArray()
    }
}

/**
 * Where to begin a film that continues from [positionMs]: the key frame just before it. Starting
 * between two key frames makes the phone decode every 4K picture since the last one before
 * anything shows. When the key frame is more than [maxBackMs] earlier, or unknown, the exact
 * place is kept.
 */
internal fun resumeAtKeyFrame(positionMs: Long, keyFramesMs: LongArray, maxBackMs: Long = 10_000L): Long {
    if (positionMs <= 0L || keyFramesMs.isEmpty()) return positionMs
    val found = keyFramesMs.binarySearch(positionMs)
    if (found >= 0) return positionMs
    val before = -found - 2
    if (before < 0) return positionMs
    return keyFramesMs[before].takeIf { positionMs - it <= maxBackMs } ?: positionMs
}
