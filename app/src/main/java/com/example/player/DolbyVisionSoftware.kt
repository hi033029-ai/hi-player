package com.example.player

import android.media.MediaCodecInfo.CodecProfileLevel
import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.nio.ByteBuffer

/**
 * Dolby Vision profile 5 on phones without a Dolby Vision decoder.
 *
 * Profile 5 has no HDR10 layer: its base layer is an HEVC picture in Dolby's own IPT colour
 * space, and each frame carries an RPU (HEVC NAL type 62) that says how to turn it into PQ
 * BT.2020 colour. A plain HEVC decoder decodes the base layer but ignores the RPU, so on its own
 * the picture comes out green and purple. Here the stream goes to the phone's HEVC decoder, the
 * RPUs are read from the samples on their way in, and HiOne's picture pipeline applies them
 * (HdrVideoRenderer's Dolby Vision program), as FFmpeg and libplacebo (mpv) do.
 *
 * Phones with a Dolby Vision decoder for profile 5 keep it: nothing here applies to them.
 * Any failure turns this off for the rest of the session, and the file then plays as before.
 */
@UnstableApi
object DolbyVisionSoftware {
    private const val TAG = "HiOneDolbyVision"

    @Volatile private var disabled = false
    @Volatile private var phoneSupport: Boolean? = null

    /** Called when HiOne's own conversion couldn't run here: the phone's handling takes over again. */
    fun disable() {
        if (!disabled) Log.i(TAG, "Software Dolby Vision turned off for this session")
        disabled = true
        clear()
    }

    /** True when [format] is Dolby Vision profile 5 and this phone can't decode it itself. */
    fun decodesAsHevc(format: Format?): Boolean {
        if (disabled || format == null || format.drmInitData != null) return false
        if (format.sampleMimeType != MimeTypes.VIDEO_DOLBY_VISION) return false
        val profile = runCatching { MediaCodecUtil.getCodecProfileAndLevel(format)?.first }.getOrNull()
        if (profile != CodecProfileLevel.DolbyVisionProfileDvheStn) return false
        if (!HdrOutputSupport.caps().es3) return false
        return !phoneDecodesProfile5()
    }

    /** The same stream as plain HEVC, for the phone's HEVC decoder. */
    fun hevcFormat(format: Format): Format = format.buildUpon()
        .setSampleMimeType(MimeTypes.VIDEO_H265)
        .setCodecs(null)
        .setColorInfo(null)
        .build()

    private fun phoneDecodesProfile5(): Boolean = phoneSupport ?: run {
        val supported = runCatching {
            val dolby = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_DOLBY_VISION, false, false)
            val hevc = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_H265, false, false)
            // No HEVC decoder either: leave the file to the phone as before.
            hevc.isEmpty() || dolby.any { info ->
                info.profileLevels.any { it.profile == CodecProfileLevel.DolbyVisionProfileDvheStn }
            }
        }.getOrDefault(true)
        phoneSupport = supported
        supported
    }

    // Frame bookkeeping. Samples arrive in decode order; frames leave in presentation order.
    private val bySampleTime = object : LinkedHashMap<Long, DolbyVisionRpu>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, DolbyVisionRpu>?) = size > 96
    }

    /** A frame handed to the screen: its release time, its own timestamp, its colour data. */
    private class Rendered(val releaseTimeNs: Long, val frameTimeNs: Long, val rpu: DolbyVisionRpu)

    /** Rendered frames in the order the screen gets them. */
    private val rendered = ArrayDeque<Rendered>()
    private val parser = DolbyVisionRpuParser()

    fun clear() {
        synchronized(this) {
            bySampleTime.clear()
            rendered.clear()
            parser.reset()
        }
    }

    /** Reads the RPU of one sample on its way to the decoder. [data] is not moved. */
    fun onSample(data: ByteBuffer?, sampleTimeUs: Long) {
        if (data == null) return
        val payload = findRpuPayload(data) ?: return
        synchronized(this) {
            val rpu = parser.parse(payload) ?: return
            bySampleTime[sampleTimeUs] = rpu
        }
    }

    /** The decoder hands the frame of [sampleTimeUs] to the screen with this timestamp. */
    fun onRender(sampleTimeUs: Long, releaseTimeNs: Long) {
        synchronized(this) {
            val rpu = bySampleTime.remove(sampleTimeUs) ?: return
            rendered.addLast(Rendered(releaseTimeNs, sampleTimeUs * 1000L, rpu))
            while (rendered.size > 48) rendered.removeFirst()
        }
    }

    /**
     * The RPU of the frame the picture pipeline just received (SurfaceTexture timestamp), or
     * null when it can't be told which frame this is. It never guesses with a frame decoded
     * ahead: at a scene cut that drew the frame with the next scene's colours, a bright or dark
     * flash. The pipeline then keeps the colour data of the frame before.
     */
    fun forFrame(timestampNs: Long): DolbyVisionRpu? {
        synchronized(this) {
            // The screen gets the release time; some phones keep the frame's own time instead,
            // and some shift either slightly: take the closest within 8 ms.
            var bestIndex = -1
            var bestDistance = Long.MAX_VALUE
            rendered.forEachIndexed { index, frame ->
                val distance = minOf(Math.abs(frame.releaseTimeNs - timestampNs), Math.abs(frame.frameTimeNs - timestampNs))
                if (distance <= 8_000_000L && distance < bestDistance) { bestIndex = index; bestDistance = distance }
            }
            if (bestIndex < 0) return null
            // Frames before it were skipped on the way to the screen: drop them too.
            repeat(bestIndex) { rendered.removeFirst() }
            return rendered.removeFirst().rpu
        }
    }

    /**
     * Finds the RPU NAL unit (type 62) of one HEVC sample and returns its payload without the
     * two header bytes and the emulation-prevention bytes. Media3 hands samples over with
     * Annex B start codes; length-prefixed samples (4-byte lengths) are read too.
     */
    internal fun findRpuPayload(data: ByteBuffer): ByteArray? {
        val start = data.position()
        val end = data.limit()
        if (end - start < 8) return null
        val annexB = data.get(start).toInt() == 0 && data.get(start + 1).toInt() == 0 &&
            (data.get(start + 2).toInt() == 1 || (data.get(start + 2).toInt() == 0 && data.get(start + 3).toInt() == 1))
        if (annexB) {
            // The RPU is the access unit's last NAL unit: search backwards for 00 00 01 7C 01.
            var i = end - 5
            while (i >= start) {
                if ((data.get(i + 3).toInt() and 0xFF) == 0x7C && data.get(i + 4).toInt() == 0x01 &&
                    data.get(i + 2).toInt() == 1 && data.get(i + 1).toInt() == 0 && data.get(i).toInt() == 0) {
                    val from = i + 5
                    var to = end
                    var j = from
                    while (j + 2 < end) {
                        if (data.get(j).toInt() == 0 && data.get(j + 1).toInt() == 0 &&
                            (data.get(j + 2).toInt() == 1 || data.get(j + 2).toInt() == 0)) {
                            // 00 00 00 or 00 00 01 can't occur inside a NAL unit.
                            to = j
                            break
                        }
                        j++
                    }
                    return unescape(data, from, to)
                }
                i--
            }
            return null
        }
        var offset = start
        while (offset + 6 <= end) {
            val length = data.getInt(offset)
            if (length <= 2 || offset + 4 + length > end) return null
            val header = data.get(offset + 4).toInt() and 0xFF
            if (((header shr 1) and 0x3F) == 62) return unescape(data, offset + 6, offset + 4 + length)
            offset += 4 + length
        }
        return null
    }

    private fun unescape(data: ByteBuffer, from: Int, to: Int): ByteArray? {
        if (to - from < 4) return null
        val out = ByteArray(to - from)
        var count = 0
        var zeros = 0
        for (index in from until to) {
            val value = data.get(index).toInt() and 0xFF
            if (zeros >= 2 && value == 3) {
                zeros = 0
                continue
            }
            zeros = if (value == 0) zeros + 1 else 0
            out[count++] = value.toByte()
        }
        return out.copyOf(count)
    }
}

/**
 * One frame's Dolby Vision conversion, laid out for the picture shader (see libplacebo's
 * pl_shader_dovi_reshape and its Dolby Vision colour decoding). Matrices are column-major.
 */
class DolbyVisionRpu(
    /** Turns a sampled value into code / 2^bit depth. */
    val inputScale: Float,
    val pivotLow: FloatArray,
    val pivotHigh: FloatArray,
    /** Per component two vec4: the inner pivots, padded with a large value. */
    val pivots: FloatArray,
    /** Per component eight vec4, one per piece: polynomial (c0, c1, c2, 0) or MMR (constant, index, 0, order). */
    val coefficients: FloatArray,
    /** MMR weights, two vec4 per order. */
    val mmr: FloatArray,
    val yccToRgb: FloatArray,
    val yccOffset: FloatArray,
    val lmsToRgb: FloatArray,
    /** Mastering peak in nits, 0 when the RPU doesn't say. */
    val peakNits: Float,
) {
    companion object {
        const val MMR_SLOTS = 48
    }
}

/** Port of FFmpeg's ff_dovi_rpu_parse, limited to what profile 5 uses. */
internal class DolbyVisionRpuParser {
    private class Curve(val pivots: IntArray, val method: IntArray, val poly: Array<DoubleArray>,
        val mmrOrder: IntArray, val mmrConstant: DoubleArray, val mmr: Array<Array<DoubleArray>>)
    private class Mapping(val curves: Array<Curve>)
    private class Color(val ycc: DoubleArray, val offset: DoubleArray, val lms: DoubleArray, val maxPq: Int)

    private val mappings = arrayOfNulls<Mapping>(16)
    private var color: Color? = null
    private var lastPayload: ByteArray? = null
    private var lastResult: DolbyVisionRpu? = null

    fun reset() {
        mappings.fill(null)
        color = null
        lastPayload = null
        lastResult = null
    }

    fun parse(payload: ByteArray): DolbyVisionRpu? {
        // Scenes repeat the same RPU frame after frame.
        if (lastPayload?.contentEquals(payload) == true) return lastResult
        val result = try {
            read(payload)
        } catch (error: RuntimeException) {
            null
        }
        if (result != null) {
            lastPayload = payload
            lastResult = result
        }
        return result
    }

    private fun read(payload: ByteArray): DolbyVisionRpu? {
        if (payload.isEmpty() || payload[0].toInt() != 25) return null
        var size = payload.size
        while (size > 1 && payload[size - 1].toInt() == 0) size--
        val bits = Bits(payload, 1, size)
        if (bits.u(6) != 2L) return null
        val format = bits.u(11).toInt()
        bits.u(4) // vdr_rpu_profile
        bits.u(4) // vdr_rpu_level
        if (bits.u(1) == 0L) return null // vdr_seq_info_present
        bits.u(1) // chroma_resampling_explicit_filter_flag
        val coefType = bits.u(2).toInt()
        if (coefType > 1) return null
        val denom = if (coefType == 0) bits.ue().toInt().also { require(it in 13..32) } else 32
        bits.u(2) // vdr_rpu_normalized_idc
        bits.u(1) // bl_video_full_range_flag
        if ((format and 0x700) != 0) return null
        val blDepth = bits.ue().toInt() + 8
        require(blDepth in 8..16)
        bits.ue() // el_bit_depth_minus8 with ext_mapping_idc
        bits.ue() // vdr_bit_depth_minus8
        bits.u(1) // spatial_resampling_filter_flag
        val dmCompression = bits.u(3).toInt()
        bits.u(1) // el_spatial_resampling_filter_flag
        val disableResidual = bits.u(1) == 1L
        val dmPresent = bits.u(1) == 1L
        if (dmCompression > 1 || (dmCompression == 1 && !dmPresent)) return null
        val usePrevious = bits.u(1) == 1L
        // Profile 5 has no enhancement layer to merge.
        if (!disableResidual) return null

        fun coef(): Double = if (coefType == 0) {
            val integer = bits.se()
            val fraction = bits.u(denom)
            integer + fraction / Math.pow(2.0, denom.toDouble())
        } else {
            java.lang.Float.intBitsToFloat(bits.u(32).toInt()).toDouble()
        }

        val mapping: Mapping
        if (usePrevious) {
            val id = bits.ue().toInt()
            require(id in 0..15)
            mapping = mappings[id] ?: mappings[0] ?: return null
        } else {
            val id = bits.ue().toInt()
            require(id in 0..15)
            bits.ue() // mapping_color_space
            bits.ue() // mapping_chroma_format_idc
            val pivots = Array(3) {
                val count = bits.ue().toInt() + 2
                require(count in 2..9)
                var pivot = 0
                IntArray(count) { pivot += bits.u(blDepth).toInt(); pivot.coerceAtMost(0xFFFF) }
            }
            bits.ue() // num_x_partitions_minus1
            bits.ue() // num_y_partitions_minus1
            val curves = Array(3) { c ->
                val pieces = pivots[c].size - 1
                val method = IntArray(pieces)
                val poly = Array(pieces) { DoubleArray(3) }
                val mmrOrder = IntArray(pieces)
                val mmrConstant = DoubleArray(pieces)
                val mmr = Array(pieces) { Array(3) { DoubleArray(7) } }
                for (i in 0 until pieces) {
                    val idc = bits.ue().toInt()
                    require(idc in 0..1)
                    method[i] = idc
                    if (idc == 0) {
                        val orderMinus1 = bits.ue().toInt()
                        require(orderMinus1 in 0..1)
                        if (orderMinus1 == 0) require(bits.u(1) == 0L) // linear interpolation: unsupported
                        for (k in 0..orderMinus1 + 1) poly[i][k] = coef()
                    } else {
                        val order = bits.u(2).toInt() + 1
                        require(order in 1..3)
                        mmrOrder[i] = order
                        mmrConstant[i] = coef()
                        for (j in 0 until order) for (k in 0 until 7) mmr[i][j][k] = coef()
                    }
                }
                Curve(pivots[c], method, poly, mmrOrder, mmrConstant, mmr)
            }
            mapping = Mapping(curves)
            mappings[id] = mapping
        }

        val frameColor: Color
        if (dmPresent) {
            bits.ue() // affected_dm_metadata_id
            bits.ue() // current_dm_metadata_id
            bits.ue() // scene_refresh_flag
            if (dmCompression == 0) {
                val ycc = DoubleArray(9) { bits.s(16) / 8192.0 }
                val offset = DoubleArray(3) {
                    var value = bits.u(32).toDouble()
                    var scale = (1 shl 28).toDouble()
                    if (value > Int.MAX_VALUE) { value = Math.floor(value / 2); scale /= 2 }
                    value / scale
                }
                val lms = DoubleArray(9) { bits.s(16) / 16384.0 }
                bits.u(16); bits.u(16); bits.u(16); bits.u(32) // signal_eotf and its parameters
                bits.u(5); bits.u(2); bits.u(2); bits.u(2) // bit depth, colour space, chroma, range
                bits.u(12) // source_min_pq
                val maxPq = bits.u(12).toInt()
                frameColor = Color(ycc, offset, lms, maxPq).also { color = it }
            } else {
                frameColor = color ?: DEFAULT_COLOR
            }
        } else {
            frameColor = DEFAULT_COLOR
        }
        return build(mapping, frameColor, blDepth)
    }

    private fun build(mapping: Mapping, color: Color, blDepth: Int): DolbyVisionRpu? {
        val depthScale = 1.0 / (1 shl blDepth)
        val low = FloatArray(3)
        val high = FloatArray(3)
        val pivots = FloatArray(3 * 8) { 1e9f }
        val coefficients = FloatArray(3 * 8 * 4)
        val mmr = FloatArray(DolbyVisionRpu.MMR_SLOTS * 4)
        var slot = 0
        for (c in 0 until 3) {
            val curve = mapping.curves[c]
            val count = curve.pivots.size
            low[c] = (curve.pivots[0] * depthScale).toFloat()
            high[c] = (curve.pivots[count - 1] * depthScale).toFloat()
            for (i in 1 until count - 1) pivots[c * 8 + i - 1] = (curve.pivots[i] * depthScale).toFloat()
            for (i in 0 until count - 1) {
                val base = (c * 8 + i) * 4
                if (curve.method[i] == 0) {
                    for (k in 0 until 3) coefficients[base + k] = curve.poly[i][k].toFloat()
                    coefficients[base + 3] = 0f
                } else {
                    val order = curve.mmrOrder[i]
                    if (slot + order * 2 > DolbyVisionRpu.MMR_SLOTS) return null
                    coefficients[base] = curve.mmrConstant[i].toFloat()
                    coefficients[base + 1] = slot.toFloat()
                    coefficients[base + 3] = order.toFloat()
                    for (j in 0 until order) {
                        val w = curve.mmr[i][j]
                        val a = slot * 4
                        mmr[a] = w[0].toFloat(); mmr[a + 1] = w[1].toFloat(); mmr[a + 2] = w[2].toFloat(); mmr[a + 3] = 0f
                        mmr[a + 4] = w[3].toFloat(); mmr[a + 5] = w[4].toFloat(); mmr[a + 6] = w[5].toFloat(); mmr[a + 7] = w[6].toFloat()
                        slot += 2
                    }
                }
            }
        }
        // libplacebo: Dolby Vision outputs BT.2020-referred LMS; RGB = LMS2RGB x rgb_to_lms.
        val lmsToRgb = multiply(LMS2RGB, color.lms)
        val peak = if (color.maxPq > 0) pqToNits(color.maxPq / 4095.0).toFloat() else 0f
        return DolbyVisionRpu(
            inputScale = (((1 shl blDepth) - 1).toDouble() / (1 shl blDepth)).toFloat(),
            pivotLow = low,
            pivotHigh = high,
            pivots = pivots,
            coefficients = coefficients,
            mmr = mmr,
            yccToRgb = columnMajor(color.ycc),
            yccOffset = FloatArray(3) { color.offset[it].toFloat() },
            lmsToRgb = columnMajor(lmsToRgb),
            peakNits = peak,
        )
    }

    private class Bits(private val data: ByteArray, start: Int, private val end: Int) {
        private var position = start * 8
        private fun bit(): Long {
            require(position < end * 8)
            val value = (data[position ushr 3].toInt() shr (7 - (position and 7))) and 1
            position++
            return value.toLong()
        }
        fun u(count: Int): Long {
            var value = 0L
            repeat(count) { value = (value shl 1) or bit() }
            return value
        }
        fun s(count: Int): Long {
            val value = u(count)
            return if ((value and (1L shl (count - 1))) != 0L) value - (1L shl count) else value
        }
        fun ue(): Long {
            var zeros = 0
            while (bit() == 0L) { zeros++; require(zeros <= 32) }
            return (1L shl zeros) - 1 + u(zeros)
        }
        fun se(): Long {
            val k = ue()
            return if ((k and 1L) == 1L) (k + 1) / 2 else -(k / 2)
        }
    }

    private companion object {
        private val DEFAULT_COLOR = Color(
            ycc = doubleArrayOf(9575.0, 0.0, 14742.0, 9575.0, -1754.0, -4383.0, 9575.0, 17372.0, 0.0).map { it / 8192 }.toDoubleArray(),
            offset = doubleArrayOf(1.0 / 16, 0.5, 0.5),
            lms = doubleArrayOf(5845.0, 9702.0, 837.0, 2568.0, 12256.0, 1561.0, 0.0, 679.0, 15705.0).map { it / 16384 }.toDoubleArray(),
            maxPq = 0,
        )
        val LMS2RGB = doubleArrayOf(
            3.064396767855625, -2.165961226711146, 0.1015574148869036,
            -0.65613130540261551, 1.7855694129834121, -0.12943951030147041,
            0.017360633500538487, -0.047244531564539943, 1.0298894699757705,
        )

        /** Row-major 3 x 3 product a x b. */
        fun multiply(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { index ->
            val row = index / 3
            val column = index % 3
            a[row * 3] * b[column] + a[row * 3 + 1] * b[3 + column] + a[row * 3 + 2] * b[6 + column]
        }

        fun columnMajor(m: DoubleArray) = FloatArray(9) { index -> m[(index % 3) * 3 + index / 3].toFloat() }

        fun pqToNits(e: Double): Double {
            val p = Math.pow(e.coerceIn(0.0, 1.0), 1 / 78.84375)
            return 10000 * Math.pow(Math.max(p - 0.8359375, 0.0) / (18.8515625 - 18.6875 * p), 1 / 0.1593017578125)
        }
    }
}
