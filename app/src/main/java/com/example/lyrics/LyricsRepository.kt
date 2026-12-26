package com.example.lyrics

import android.content.Context
import com.example.model.AudioItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

internal data class LyricsResult(val text: String? = null, val message: String = "Lyrics not found for this track", val retryable: Boolean = true)

/** Real provider results only; no generated lyrics or first-result-without-matching fallback. */
internal class LyricsRepository(context: Context) {
    private val app = context.applicationContext
    // Names a song from its sound when its tags and file name don't give a usable title.
    private val recognizer = SongRecognizer(context.applicationContext, com.example.BuildConfig.ACOUSTID_CLIENT_KEY)
    // v2: earlier versions could keep a match of a different-length recording, whose timing never lined up.
    private val cache = File(context.cacheDir, "audio_lyrics_v2").also { File(context.cacheDir, "audio_lyrics_v1").deleteRecursively() }
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    private val limit = 512 * 1024

    suspend fun find(track: AudioItem, onStatus: (String) -> Unit = {}): LyricsResult = withContext(Dispatchers.IO) {
        val key = MessageDigest.getInstance("SHA-256").digest("${track.uri}|${track.sizeBytes}|${track.title}|${track.artist}|${track.durationMs}".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val stored = File(cache, "$key.lrc")
        val localPath = track.path.takeIf { it.startsWith('/') } ?: track.uri.takeIf { it.scheme == "file" }?.path
        val sidecar = localPath?.let { File(File(it).parentFile, File(it).nameWithoutExtension + ".lrc") }
        for (file in listOfNotNull(sidecar, stored)) {
            if (file.isFile && file.canRead() && file.length() in 1L..limit.toLong()) {
                val text = runCatching { file.readText() }.getOrNull()
                if (!text.isNullOrBlank() && LyricsText.parse(text).displayLines.isNotEmpty()) return@withContext LyricsResult(text, "", false)
            }
        }
        // The name of a song the user hid is never sent to a website.
        if (com.example.privatevault.PrivateVault.isPrivate(app, track.uri)) return@withContext LyricsResult(
            message = "Lyrics for private songs aren't looked up online.", retryable = false)
        val query = LyricsQuery.from(track.title, track.artist)
        var networkError = false
        suspend fun json(url: String): String? = try { request(url) } catch (e: CancellationException) { throw e } catch (_: Exception) { networkError = true; null }
        fun synced(obj: JSONObject) = obj.optString("syncedLyrics").takeUnless { it == "null" }.orEmpty()
            .takeIf { LyricsText.parse(it).timed.isNotEmpty() }
        // How far the provider's recording is from this file, in seconds; unknown counts as far.
        fun lengthGap(obj: JSONObject): Double {
            val seconds = obj.optDouble("duration", 0.0)
            return if (track.durationMs > 0 && seconds > 0) kotlin.math.abs(track.durationMs / 1000.0 - seconds) else 30.0
        }
        fun result(obj: JSONObject?): LyricsResult? {
            if (obj == null) return null
            if (obj.optBoolean("instrumental")) return LyricsResult(message = "Instrumental track — no lyrics", retryable = false)
            val plain = obj.optString("plainLyrics").takeUnless { it == "null" }.orEmpty()
            val text = synced(obj) ?: plain.takeIf { it.isNotBlank() } ?: return null
            runCatching {
                cache.mkdirs()
                stored.writeText(text)
                cache.listFiles()?.sortedByDescending { it.lastModified() }?.drop(64)?.forEach { it.delete() }
            }
            return LyricsResult(text, "", false)
        }
        /** Lyrics for one title/artist pair, best timed match first; null when none. */
        suspend fun search(query: LyricsQuery): LyricsResult? {
        val candidates = mutableListOf<JSONObject>()
        if (query.artist.isNotBlank()) {
            val url = "https://lrclib.net/api/get".toHttpUrl().newBuilder().addQueryParameter("track_name", query.title).addQueryParameter("artist_name", query.artist)
            if (track.durationMs > 0) url.addQueryParameter("duration", (track.durationMs / 1000).toString())
            val obj = json(url.build().toString())?.let { runCatching { JSONObject(it) }.getOrNull() }
            // The exact lookup matches the length within a couple of seconds; take it when timed.
            if (obj != null && (obj.optBoolean("instrumental") || (synced(obj) != null && lengthGap(obj) <= 3.0))) result(obj)?.let { return it }
            if (obj != null) candidates += obj
        }
        val searches = listOf("${query.artist} ${query.title}".trim(), query.title).distinct()
        for (search in searches) {
            val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder().addQueryParameter("q", search).build()
            val array = json(url.toString())?.let { runCatching { JSONArray(it) }.getOrNull() } ?: continue
            candidates += (0 until array.length()).mapNotNull { i -> array.optJSONObject(i) }
                .filter { obj -> query.score(obj.optString("trackName"), obj.optString("artistName"), track.durationMs, obj.optDouble("duration", 0.0)) >= 0.6 }
            if (candidates.any { synced(it) != null && lengthGap(it) <= 3.0 }) break
        }
        // Timed lyrics from the recording closest in length first: a radio edit or a video
        // version with a longer intro puts every line out of step with the singing.
        val ranked = candidates.sortedWith(compareBy<JSONObject>({ if (synced(it) != null) 0 else 1 }, { lengthGap(it) }))
        for (obj in ranked) result(obj)?.let { return it }
        if (query.artist.isNotBlank()) {
            val url = "https://api.lyrics.ovh/v1".toHttpUrl().newBuilder().addPathSegment(query.artist).addPathSegment(query.title).build()
            val text = json(url.toString())?.let { runCatching { JSONObject(it).optString("lyrics").takeUnless { it == "null" } }.getOrNull() }
            if (!text.isNullOrBlank()) return result(JSONObject().put("plainLyrics", text))
        }
        return null
        }

        if (query.title.isNotBlank()) search(query)?.let { return@withContext it }
        // No usable name, or nothing found under it: recognise the song from its sound,
        // then search again with the real title and artist. Local files only.
        val local = track.uri.scheme == "content" || track.uri.scheme == "file"
        var problem: SongRecognizer.Problem? = null
        if (local && !networkError) {
            if (!recognizer.available) problem = SongRecognizer.Problem.NOT_SET_UP
            else {
                onStatus("Recognising the song from its sound…")
                val song = try { recognizer.identify(track.uri, track.durationMs) }
                    catch (e: CancellationException) { throw e }
                    catch (e: SongRecognizer.RecognitionException) { problem = e.problem; null }
                    catch (_: Exception) { problem = SongRecognizer.Problem.UNREADABLE; null }
                if (song != null) {
                    onStatus("Recognised “${song.title}”. Searching lyrics…")
                    val named = LyricsQuery.from(song.title, song.artist)
                    if (named != query) search(named)?.let { return@withContext it }
                    return@withContext LyricsResult(message = "Recognised “${song.title}”" +
                        (song.artist.takeIf { it.isNotBlank() }?.let { " by $it" } ?: "") + ", but no lyrics were found for it")
                }
            }
        }
        LyricsResult(message = when {
            networkError || problem == SongRecognizer.Problem.NETWORK -> "Could not load lyrics. Check your connection and retry."
            query.title.isBlank() && problem == SongRecognizer.Problem.NOT_SET_UP ->
                "This file has no song name, and song recognition isn't set up in this build"
            query.title.isBlank() && problem == null -> "This file has no song name, and its sound didn't match a known song"
            problem == SongRecognizer.Problem.SERVICE -> "Song recognition didn't respond properly. Try again later."
            else -> "Lyrics not found for this track"
        }, retryable = !(query.title.isBlank() && problem == SongRecognizer.Problem.NOT_SET_UP))
    }

    private suspend fun request(url: String): String? {
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", "HiPlayer (https://github.com/hi033029-ai/hi-player)").build())
        val response = suspendCancellableCoroutine<Response> { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    continuation.resume(response, onCancellation = { _, value, _ -> value.close() })
                }
            })
        }
        return response.use {
            if (it.code == 404) return@use null
            if (!it.isSuccessful) throw IOException("Lyrics service HTTP ${it.code}")
            val body = it.body ?: return@use null
            if (body.contentLength() > limit) throw IOException("Lyrics response too large")
            body.charStream().use { reader ->
                val result = StringBuilder(); val buffer = CharArray(4096)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (result.length + count > limit) throw IOException("Lyrics response too large")
                    result.append(buffer, 0, count)
                }
                result.toString()
            }
        }
    }
}

internal data class LyricsQuery(val title: String, val artist: String) {
    fun score(otherTitle: String, otherArtist: String, durationMs: Long, seconds: Double): Double {
        fun overlap(a: String, b: String): Double {
            val left = normalize(a).split(' ').filter(String::isNotBlank).toSet()
            val right = normalize(b).split(' ').filter(String::isNotBlank).toSet()
            return if (left.isEmpty() || right.isEmpty()) 0.0 else left.intersect(right).size.toDouble() / maxOf(left.size, right.size)
        }
        val titleScore = overlap(title, otherTitle)
        val artistScore = if (artist.isBlank()) 1.0 else overlap(artist, otherArtist)
        if (titleScore < .6 || artistScore < .35) return 0.0
        if (durationMs > 0 && seconds > 0 && kotlin.math.abs(durationMs / 1000.0 - seconds) > 20) return 0.0
        return titleScore * .8 + artistScore * .2
    }
    companion object {
        private val siteName = Regex("""(?i)(?<![\p{L}\p{N}])(?:www\.)?[a-z0-9-]+\.(?:com|net|org|pk|pm|in|io|me|cc|to|info|co|xyz|site|live|fm)(?![\p{L}\p{N}])""")
        // Download sites leave underscores and tags like "(mp3.pm)" or "[www.site.com]" in names.
        private fun clean(text: String) = text.replace(Regex("""\.(?:mp3|flac|m4a|aac|wav|ogg|opus)$""", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .replace(Regex("""[\[(](?:official|lyrics?|audio|video|hd|hq|\d+\s*kbps).*?[\])]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[\[(][^\])]*(?:\.[a-z]{2,4}\b|mp3|kbps|download)[^\])]*[\])]""", RegexOption.IGNORE_CASE), "")
            .replace(siteName, "")
            .replace(Regex("""\s+"""), " ").trim().trim('-', '–', '—', ' ')
        private val leadingTrackNumber = Regex("""^(?:\d{1,3}\s*[.)_]\s*|\d{1,3}\s+[-–—]\s+|0\d\s+)(?=\S)""")
        fun normalize(text: String) = text.lowercase(Locale.ROOT).replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()
        fun from(rawTitle: String, rawArtist: String): LyricsQuery {
            // File names often start with a track number: "01 - Song", "07. Artist - Song".
            var title = clean(rawTitle).replace(leadingTrackNumber, "").trim()
            var artist = clean(rawArtist).takeUnless { normalize(it) in setOf("", "unknown", "unknown artist", "whatsapp") || it == "<unknown>" }.orEmpty()
            if (artist.isBlank()) {
                val parts = title.split(Regex("\\s+[-–—]\\s+"), limit = 2)
                if (parts.size == 2 && parts[0].any(Char::isLetter)) { artist = parts[0].trim(); title = parts[1].trim() }
            }
            return LyricsQuery(title, artist)
        }
    }
}
