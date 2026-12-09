package com.example.lyrics

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteOrder

/**
 * Names a song from its sound: the first two minutes are decoded on the device, turned
 * into a Chromaprint fingerprint and looked up on AcoustID (the MusicBrainz database).
 * Only the fingerprint and the length are sent, never the audio or the file name.
 */
internal class SongRecognizer(private val context: Context, private val clientKey: String) {
    data class Song(val title: String, val artist: String)
    enum class Problem { NOT_SET_UP, UNREADABLE, NETWORK, SERVICE }
    class RecognitionException(val problem: Problem) : IOException(problem.name)

    val available: Boolean get() = clientKey.isNotBlank()

    /** The best AcoustID match, or null when the sound matches no known recording. */
    suspend fun identify(uri: Uri, durationMs: Long): Song? = withContext(Dispatchers.IO) {
        if (!available) throw RecognitionException(Problem.NOT_SET_UP)
        val scope = currentCoroutineContext()
        val active = { scope.isActive }
        val pcm = decode(uri, active) ?: throw RecognitionException(Problem.UNREADABLE)
        val samples = Chromaprint.resample(pcm.samples, pcm.count, pcm.sampleRate, active)
        val raw = Chromaprint.raw(samples, isActive = active)
        if (raw.isEmpty()) throw RecognitionException(Problem.UNREADABLE)
        val seconds = (durationMs.takeIf { it > 0 } ?: pcm.decodedMs) / 1000
        lookup(Chromaprint.encode(raw), seconds)
    }

    private class Pcm(val samples: FloatArray, val count: Int, val sampleRate: Int, val decodedMs: Long)

    /** Mono PCM of the first [MAX_SECONDS], with the platform's own decoders. */
    private fun decode(uri: Uri, active: () -> Boolean): Pcm? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var output = FloatArray(sampleRate * 30)
            var count = 0
            var limit = sampleRate * MAX_SECONDS
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            val started = System.nanoTime()
            while (count < limit) {
                if (!active()) throw kotlinx.coroutines.CancellationException()
                if (System.nanoTime() - started > 45_000_000_000L) break // A stuck decoder must not hang the lookup.
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val buffer = decoder.getInputBuffer(index)!!
                        val size = extractor.readSampleData(buffer, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime.coerceAtLeast(0), 0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val changed = decoder.outputFormat
                    sampleRate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    if (changed.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = changed.getInteger(MediaFormat.KEY_PCM_ENCODING)
                    limit = sampleRate * MAX_SECONDS
                } else if (index >= 0) {
                    val buffer = decoder.getOutputBuffer(index)!!.order(ByteOrder.nativeOrder())
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val frames = if (encoding == AudioFormat.ENCODING_PCM_FLOAT) info.size / 4 / channels else info.size / 2 / channels
                    if (count + frames > output.size) output = output.copyOf(maxOf(output.size * 2, count + frames))
                    for (frame in 0 until frames) {
                        var sum = 0f
                        // Float output is -1..1; scale it to the 16-bit range Chromaprint expects.
                        for (channel in 0 until channels) sum += if (encoding == AudioFormat.ENCODING_PCM_FLOAT) buffer.float * 32767f else buffer.short.toFloat()
                        output[count + frame] = sum / channels
                    }
                    count += frames
                    decoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            count = minOf(count, limit)
            if (count < sampleRate * 10) return null // Too little sound to recognise.
            return Pcm(output, count, sampleRate, count * 1000L / sampleRate)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun lookup(fingerprint: String, seconds: Long): Song? {
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val body = "client=${encode(clientKey)}&format=json&meta=recordings&duration=$seconds&fingerprint=${encode(fingerprint)}"
        val connection = URL(LOOKUP_URL).openConnection() as HttpURLConnection
        val text = try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setRequestProperty("User-Agent", "HiOne")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val reply = stream?.bufferedReader()?.use { reader ->
                val out = StringBuilder(); val buffer = CharArray(4096)
                while (true) {
                    val n = reader.read(buffer); if (n < 0) break
                    if (out.length + n > 1_000_000) throw RecognitionException(Problem.SERVICE)
                    out.append(buffer, 0, n)
                }
                out.toString()
            }.orEmpty()
            if (code !in 200..299 && reply.isBlank()) throw RecognitionException(Problem.SERVICE)
            reply
        } catch (e: RecognitionException) { throw e
        } catch (_: IOException) { throw RecognitionException(Problem.NETWORK)
        } finally { connection.disconnect() }
        return parse(text, seconds)
    }

    companion object {
        private const val LOOKUP_URL = "https://api.acoustid.org/v2/lookup"
        const val MAX_SECONDS = 120

        /** Picks the best-scoring recording with a title; the one closest in length wins ties. */
        internal fun parse(text: String, seconds: Long): Song? {
            val json = runCatching { JSONObject(text) }.getOrElse { throw RecognitionException(Problem.SERVICE) }
            if (json.optString("status") != "ok") {
                // AcoustID error 4 is an invalid application key: a setup problem, not a network one.
                val code = json.optJSONObject("error")?.optInt("code") ?: 0
                throw RecognitionException(if (code == 4) Problem.NOT_SET_UP else Problem.SERVICE)
            }
            val results = json.optJSONArray("results") ?: return null
            val ranked = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
                .filter { it.optDouble("score", 0.0) >= 0.5 }
                .sortedByDescending { it.optDouble("score", 0.0) }
            for (result in ranked) {
                val recordings = result.optJSONArray("recordings") ?: continue
                val songs = (0 until recordings.length()).mapNotNull { recordings.optJSONObject(it) }.mapNotNull { recording ->
                    val title = recording.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
                    val artists = recording.optJSONArray("artists")
                    val artist = artists?.let { list -> (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) } }
                        .orEmpty().joinToString(", ")
                    val gap = recording.optDouble("duration", -1.0).let { if (it > 0 && seconds > 0) kotlin.math.abs(it - seconds) else 1e6 }
                    Triple(title, artist, gap)
                }
                songs.minByOrNull { it.third }?.let { return Song(it.first, it.second) }
            }
            return null
        }
    }
}
