package com.example.lyrics

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chromaprint audio fingerprints (the format AcoustID looks up), in plain Kotlin so no
 * native library is needed. It follows Chromaprint 1.5's default algorithm (TEST2):
 * 11025 Hz mono, 4096-sample Hamming frames every 1365 samples, 12 chroma bands from
 * 28 to 3520 Hz, a 5-tap chroma filter, then 16 classifiers giving one 32-bit value
 * per frame. Checked against fpcalc 1.5.1, which gave identical raw and encoded output.
 */
internal object Chromaprint {
    const val SAMPLE_RATE = 11025
    private const val FRAME = 4096
    private const val HOP = FRAME / 3
    private const val BANDS = 12
    private const val ALGORITHM = 1 // CHROMAPRINT_ALGORITHM_TEST2, the default.

    private class Classifier(val type: Int, val y: Int, val height: Int, val width: Int,
                             val t0: Double, val t1: Double, val t2: Double)

    private val classifiers = arrayOf(
        Classifier(0, 4, 3, 15, 1.98215, 2.35817, 2.63523),
        Classifier(4, 4, 6, 15, -1.03809, -0.651211, -0.282167),
        Classifier(1, 0, 4, 16, -0.298702, 0.119262, 0.558497),
        Classifier(3, 8, 2, 12, -0.105439, 0.0153946, 0.135898),
        Classifier(3, 4, 4, 8, -0.142891, 0.0258736, 0.200632),
        Classifier(4, 0, 3, 5, -0.826319, -0.590612, -0.368214),
        Classifier(1, 2, 2, 9, -0.557409, -0.233035, 0.0534525),
        Classifier(2, 7, 3, 4, -0.0646826, 0.00620476, 0.0784847),
        Classifier(2, 6, 2, 16, -0.192387, -0.029699, 0.215855),
        Classifier(2, 1, 3, 2, -0.0397818, -0.00568076, 0.0292026),
        Classifier(5, 10, 1, 15, -0.53823, -0.369934, -0.190235),
        Classifier(3, 6, 2, 10, -0.124877, 0.0296483, 0.139239),
        Classifier(2, 1, 1, 14, -0.101475, 0.0225617, 0.231971),
        Classifier(3, 5, 6, 4, -0.0799915, -0.00729616, 0.063262),
        Classifier(1, 9, 2, 12, -0.272556, 0.019424, 0.302559),
        Classifier(3, 4, 2, 14, -0.164292, -0.0321188, 0.08463),
    )
    private val maxWidth = classifiers.maxOf { it.width }
    private val chromaFilter = doubleArrayOf(0.25, 0.75, 1.0, 0.75, 0.25)
    private val grayCode = intArrayOf(0, 1, 3, 2)

    private val window = DoubleArray(FRAME) { (0.54 - 0.46 * cos(it * 2.0 * PI / (FRAME - 1))) / 32767.0 }
    private val lowBin = (FRAME * 28.0 / SAMPLE_RATE).roundToInt()
    private val highBin = (FRAME * 3520.0 / SAMPLE_RATE).roundToInt()
    private val noteOfBin = IntArray(highBin).also { notes ->
        for (bin in lowBin until highBin) {
            val octave = ln(bin.toDouble() * SAMPLE_RATE / FRAME / (440.0 / 16.0)) / ln(2.0)
            notes[bin] = (BANDS * (octave - floor(octave))).toInt()
        }
    }

    /** Raw 32-bit values for 11025 Hz mono 16-bit samples; empty if shorter than one frame. */
    fun raw(samples: ShortArray, count: Int = samples.size, isActive: () -> Boolean = { true }): IntArray {
        val image = chromaImage(samples, count, isActive)
        val rows = image.size / BANDS
        if (rows < maxWidth) return IntArray(0)
        // Integral image with a zero first row and column: sum of image[0 until r][0 until c].
        val columns = BANDS + 1
        val integral = DoubleArray((rows + 1) * columns)
        for (r in 1..rows) {
            var rowSum = 0.0
            for (c in 1..BANDS) {
                rowSum += image[(r - 1) * BANDS + c - 1]
                integral[r * columns + c] = integral[(r - 1) * columns + c] + rowSum
            }
        }
        fun area(r1: Int, c1: Int, r2: Int, c2: Int) =
            integral[r2 * columns + c2] - integral[r1 * columns + c2] - integral[r2 * columns + c1] + integral[r1 * columns + c1]
        fun compare(a: Double, b: Double) = ln(1.0 + a) - ln(1.0 + b)
        fun apply(f: Classifier, x: Int): Double {
            val y = f.y; val w = f.width; val h = f.height
            return when (f.type) {
                0 -> compare(area(x, y, x + w, y + h), 0.0)
                1 -> { val h2 = h / 2; compare(area(x, y + h2, x + w, y + h), area(x, y, x + w, y + h2)) }
                2 -> { val w2 = w / 2; compare(area(x + w2, y, x + w, y + h), area(x, y, x + w2, y + h)) }
                3 -> {
                    val h2 = h / 2; val w2 = w / 2
                    compare(area(x, y + h2, x + w2, y + h) + area(x + w2, y, x + w, y + h2),
                        area(x, y, x + w2, y + h2) + area(x + w2, y + h2, x + w, y + h))
                }
                4 -> { val h3 = h / 3; compare(area(x, y + h3, x + w, y + 2 * h3), area(x, y, x + w, y + h3) + area(x, y + 2 * h3, x + w, y + h)) }
                else -> { val w3 = w / 3; compare(area(x + w3, y, x + 2 * w3, y + h), area(x, y, x + w3, y + h) + area(x + 2 * w3, y, x + w, y + h)) }
            }
        }
        return IntArray(rows - maxWidth + 1) { x ->
            var bits = 0
            for (f in classifiers) {
                val v = apply(f, x)
                val q = if (v < f.t1) (if (v < f.t0) 0 else 1) else (if (v < f.t2) 2 else 3)
                bits = (bits shl 2) or grayCode[q]
            }
            bits
        }
    }

    /** Normalized, filtered chroma rows, 12 values each. */
    private fun chromaImage(samples: ShortArray, count: Int, isActive: () -> Boolean): DoubleArray {
        val frames = if (count < FRAME) 0 else (count - FRAME) / HOP + 1
        val history = Array(chromaFilter.size) { DoubleArray(BANDS) }
        val out = DoubleArray(max(0, frames - chromaFilter.size + 1) * BANDS)
        val re = DoubleArray(FRAME)
        val im = DoubleArray(FRAME)
        var rows = 0
        for (frame in 0 until frames) {
            if (frame % 64 == 0 && !isActive()) throw kotlinx.coroutines.CancellationException()
            val start = frame * HOP
            for (i in 0 until FRAME) { re[i] = samples[start + i] * window[i]; im[i] = 0.0 }
            fft(re, im)
            val chroma = history[frame % history.size]
            chroma.fill(0.0)
            for (bin in lowBin until highBin) chroma[noteOfBin[bin]] += re[bin] * re[bin] + im[bin] * im[bin]
            if (frame + 1 < chromaFilter.size) continue
            // The last five chroma rows, oldest first, weighted by the filter, then unit length.
            var norm = 0.0
            val row = rows * BANDS
            for (band in 0 until BANDS) {
                var value = 0.0
                for (j in chromaFilter.indices) value += history[(frame + 1 + j) % history.size][band] * chromaFilter[j]
                out[row + band] = value
                norm += value * value
            }
            norm = sqrt(norm)
            for (band in 0 until BANDS) out[row + band] = if (norm < 0.01) 0.0 else out[row + band] / norm
            rows++
        }
        return out
    }

    private val bitReversed = IntArray(FRAME).also { table ->
        val bits = Integer.numberOfTrailingZeros(FRAME)
        for (i in 0 until FRAME) table[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val cosTable = DoubleArray(FRAME / 2) { cos(2.0 * PI * it / FRAME) }
    private val sinTable = DoubleArray(FRAME / 2) { sin(2.0 * PI * it / FRAME) }

    /** In-place radix-2 FFT of FRAME points. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        for (i in 0 until FRAME) {
            val j = bitReversed[i]
            if (j > i) { var t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t }
        }
        var size = 2
        while (size <= FRAME) {
            val half = size / 2
            val step = FRAME / size
            var start = 0
            while (start < FRAME) {
                for (k in 0 until half) {
                    val wr = cosTable[k * step]; val wi = -sinTable[k * step]
                    val a = start + k; val b = a + half
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                start += size
            }
            size *= 2
        }
    }

    /** The compressed, URL-safe base64 fingerprint that AcoustID's lookup takes. */
    fun encode(raw: IntArray, algorithm: Int = ALGORITHM): String {
        val normal = ArrayList<Int>(raw.size * 8)
        val exceptional = ArrayList<Int>()
        var previous = 0
        for ((i, value) in raw.withIndex()) {
            var x = if (i == 0) value else value xor previous
            previous = value
            var bit = 1; var last = 0
            while (x != 0) {
                if (x and 1 != 0) {
                    val delta = bit - last
                    normal += min(delta, 7)
                    if (delta >= 7) exceptional += delta - 7
                    last = bit
                }
                x = x ushr 1
                bit++
            }
            normal += 0
        }
        val bytes = java.io.ByteArrayOutputStream()
        bytes.write(algorithm and 255)
        bytes.write((raw.size shr 16) and 255)
        bytes.write((raw.size shr 8) and 255)
        bytes.write(raw.size and 255)
        pack(normal, 3, bytes)
        pack(exceptional, 5, bytes)
        return base64Url(bytes.toByteArray())
    }

    /** Values packed least-significant bit first, as Chromaprint's PackInt3/5Array do. */
    private fun pack(values: List<Int>, width: Int, out: java.io.ByteArrayOutputStream) {
        var accumulator = 0L
        var bits = 0
        val mask = (1 shl width) - 1
        for (value in values) {
            accumulator = accumulator or ((value and mask).toLong() shl bits)
            bits += width
            while (bits >= 8) { out.write((accumulator and 255).toInt()); accumulator = accumulator ushr 8; bits -= 8 }
        }
        if (bits > 0) out.write((accumulator and 255).toInt())
    }

    private const val BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** URL-safe base64 without padding (java.util.Base64 needs API 26; this app supports 24). */
    internal fun base64Url(data: ByteArray): String {
        val out = StringBuilder((data.size * 4 + 2) / 3)
        var i = 0
        while (i < data.size) {
            val b0 = data[i].toInt() and 255
            val b1 = if (i + 1 < data.size) data[i + 1].toInt() and 255 else 0
            val b2 = if (i + 2 < data.size) data[i + 2].toInt() and 255 else 0
            out.append(BASE64[b0 ushr 2])
            out.append(BASE64[((b0 and 3) shl 4) or (b1 ushr 4)])
            if (i + 1 < data.size) out.append(BASE64[((b1 and 15) shl 2) or (b2 ushr 6)])
            if (i + 2 < data.size) out.append(BASE64[b2 and 63])
            i += 3
        }
        return out.toString()
    }

    /**
     * Mono samples at [sourceRate] to 11025 Hz 16-bit, with a windowed-sinc low-pass
     * (Blackman window, 8 zero crossings each side) read from a lookup table.
     */
    fun resample(input: FloatArray, count: Int, sourceRate: Int, isActive: () -> Boolean = { true }): ShortArray {
        if (sourceRate == SAMPLE_RATE) return ShortArray(count) { input[it].roundToInt().coerceIn(-32768, 32767).toShort() }
        val ratio = sourceRate.toDouble() / SAMPLE_RATE
        val cutoff = 0.5 * min(1.0, 1.0 / ratio) * 0.9 // cycles per source sample
        val halfWidth = 8 / (2 * cutoff)
        val steps = 256 // table entries per source sample
        val table = DoubleArray((halfWidth * steps).toInt() + 2) { index ->
            val d = index.toDouble() / steps
            if (d >= halfWidth) 0.0 else {
                val x = 2 * cutoff * d
                val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
                2 * cutoff * sinc * (0.42 + 0.5 * cos(PI * d / halfWidth) + 0.08 * cos(2 * PI * d / halfWidth))
            }
        }
        fun kernel(distance: Double): Double {
            val position = abs(distance) * steps
            val index = position.toInt()
            if (index + 1 >= table.size) return 0.0
            val fraction = position - index
            return table[index] * (1 - fraction) + table[index + 1] * fraction
        }
        val output = ShortArray((count / ratio).toInt())
        for (n in output.indices) {
            if (n % 65536 == 0 && !isActive()) throw kotlinx.coroutines.CancellationException()
            val t = n * ratio
            val first = max(0, ceil(t - halfWidth).toInt())
            val last = min(count - 1, floor(t + halfWidth).toInt())
            var sum = 0.0
            for (k in first..last) sum += input[k] * kernel(t - k)
            output[n] = sum.roundToInt().coerceIn(-32768, 32767).toShort()
        }
        return output
    }
}
