package com.example.util

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.GZIPInputStream

/** What the user typed or the file is called, split into title/year/season/episode. */
internal data class SubtitleQuery(val title: String, val year: Int? = null, val season: Int? = null, val episode: Int? = null) {
    val isEpisode: Boolean get() = season != null && episode != null
    companion object {
        private val episodeTag = Regex("""(?i)(?<![\p{L}\p{N}])s(\d{1,2})[ ._-]?e(\d{1,3})(?![\p{N}])""")
        private val altEpisodeTag = Regex("""(?i)(?<![\p{L}\p{N}])(\d{1,2})x(\d{2,3})(?![\p{N}])""")
        private val trailingYear = Regex("""[\[(]?(?<![\p{N}])((?:19|20)\d{2})(?![\p{N}])[\])]?\s*$""")

        fun from(text: String): SubtitleQuery {
            var title = text.replace('.', ' ').replace('_', ' ').replace(Regex("""\s+"""), " ").trim()
            var season: Int? = null
            var episode: Int? = null
            (episodeTag.find(title) ?: altEpisodeTag.find(title))?.let { match ->
                season = match.groupValues[1].toIntOrNull()
                episode = match.groupValues[2].toIntOrNull()
                title = title.substring(0, match.range.first).trim(' ', '-', '(', '[')
            }
            var year: Int? = null
            // A trailing number is a year only if plausible ("Blade Runner 2049" keeps its title).
            trailingYear.find(title)?.takeIf { it.range.first > 0 && (it.groupValues[1].toIntOrNull() ?: 0) in 1900..2035 }?.let { match ->
                year = match.groupValues[1].toIntOrNull()
                title = title.substring(0, match.range.first).trim(' ', '-', '(', '[')
            }
            return SubtitleQuery(title.trim(), year, season, episode)
        }
    }
}

/**
 * Free, keyless subtitle search: no API key and no account for anyone.
 * Titles are matched to IMDb ids with Stremio's public Cinemeta catalog, and
 * subtitles come from Stremio's public OpenSubtitles addon, which serves
 * OpenSubtitles files already converted to UTF-8 SRT.
 * Failures carry a [Problem] (never server text) so the UI shows short copy.
 */
internal object FreeSubtitles {
    enum class Problem { NETWORK, SERVICE, BAD_FILE }
    class FreeSubtitlesException(val problem: Problem) : IOException(problem.name)

    data class Title(val imdbId: String, val name: String, val year: String, val series: Boolean)
    data class Subtitle(val id: String, val url: String, val languageCode: String, val languageName: String, val number: Int)
    /**
     * The video being watched: its file name (no folder), size and OpenSubtitles hash.
     * The subtitle service uses them to put files made for this exact release first.
     */
    data class VideoFile(val name: String, val size: Long, val hash: String?)

    private const val CATALOG = "https://v3-cinemeta.strem.io"
    private const val SUBTITLES = "https://opensubtitles-v3.strem.io"
    private const val USER_AGENT = "HiOne"
    private const val MAX_SUBTITLE_BYTES = 3_000_000
    private val imdbId = Regex("tt\\d{5,10}")

    /** Catalog titles for [query], best match first. Episodes search series, otherwise movies then series. */
    suspend fun findTitles(query: SubtitleQuery): List<Title> = withContext(Dispatchers.IO) {
        if (query.title.isBlank()) return@withContext emptyList()
        val types = if (query.isEpisode) listOf("series") else listOf("movie", "series")
        val found = types.flatMap { type -> catalog(type, query.title) }
        val wanted = normalize(query.title)
        found.distinctBy { it.imdbId }.sortedWith(
            compareByDescending<Title> { normalize(it.name) == wanted }
                .thenByDescending { query.year != null && it.year.startsWith(query.year.toString()) }
                .thenByDescending { normalize(it.name).startsWith(wanted) }
        ).take(8)
    }

    private suspend fun catalog(type: String, title: String): List<Title> {
        val url = "$CATALOG/catalog/$type/top/search=${Uri.encode(title.take(100))}.json"
        val metas = runCatching { JSONObject(text(get(url, 1_000_000))).optJSONArray("metas") }.getOrNull() ?: return emptyList()
        return (0 until metas.length()).mapNotNull { i ->
            val meta = metas.optJSONObject(i) ?: return@mapNotNull null
            val id = meta.optString("imdb_id").ifBlank { meta.optString("id") }.takeIf { imdbId.matches(it) } ?: return@mapNotNull null
            val name = meta.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: return@mapNotNull null
            Title(id, name, meta.optString("releaseInfo").takeUnless { it == "null" }.orEmpty(), type == "series")
        }
    }

    /** Subtitles for [title] (and the episode in [query] for series), device languages first. */
    suspend fun subtitles(title: Title, query: SubtitleQuery, preferredLanguages: List<String>, file: VideoFile? = null): List<Subtitle> = withContext(Dispatchers.IO) {
        require(imdbId.matches(title.imdbId))
        val video = if (title.series) {
            val season = query.season ?: 1
            val episode = query.episode ?: 1
            "series/${title.imdbId}:$season:$episode"
        } else "movie/${title.imdbId}"
        suspend fun fetch(path: String) = runCatching { JSONObject(text(get("$SUBTITLES/subtitles/$path.json", 2_000_000))).optJSONArray("subtitles") }
            .getOrElse { if (it is FreeSubtitlesException) throw it else throw FreeSubtitlesException(Problem.SERVICE) }
        // Stremio add-on extras: the file's name, size and hash rank subtitles for this release
        // first. If the service refuses them or finds nothing, ask again by title alone.
        val extras = file?.let { extraArgs(it) }
        val list = (if (extras != null) (try { fetch("$video/$extras") } catch (_: FreeSubtitlesException) { null })?.takeIf { it.length() > 0 } else null)
            ?: fetch(video) ?: return@withContext emptyList()
        val counts = mutableMapOf<String, Int>()
        val subtitles = (0 until list.length()).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            val url = item.optString("url").takeIf(::trustedFileUrl) ?: return@mapNotNull null
            val code = item.optString("lang").lowercase(Locale.ROOT).ifBlank { "und" }
            val number = (counts[code] ?: 0) + 1
            counts[code] = number
            Subtitle(item.optString("id").ifBlank { url }, url, code, languageName(code), number)
        }
        val preferred = preferredLanguages.map { it.lowercase(Locale.ROOT) }
        fun rank(subtitle: Subtitle): Int = preferred.indexOfFirst { matchesLanguage(subtitle.languageCode, it) }
            .let { if (it < 0) preferred.size else it }
        // Within a language the service lists the most popular files first; keep that order.
        subtitles.withIndex().sortedWith(compareBy<IndexedValue<Subtitle>> { rank(it.value) }.thenBy { it.index }).map { it.value }
    }

    /** Downloads [subtitle] into [dir] as an SRT/VTT file. */
    suspend fun download(subtitle: Subtitle, dir: File): File = withContext(Dispatchers.IO) {
        if (!trustedFileUrl(subtitle.url)) throw FreeSubtitlesException(Problem.BAD_FILE)
        var bytes = get(subtitle.url, MAX_SUBTITLE_BYTES)
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            bytes = runCatching { GZIPInputStream(ByteArrayInputStream(bytes)).use { input -> readLimited(input, MAX_SUBTITLE_BYTES * 3) } }
                .getOrElse { throw FreeSubtitlesException(Problem.BAD_FILE) }
        }
        val text = text(bytes)
        val vtt = text.trimStart().startsWith("WEBVTT")
        if (!vtt && !Regex("""(?m)^\s*\d{1,2}:\d{2}:\d{2}[,.]\d{1,3}\s*-->""").containsMatchIn(text)) {
            throw FreeSubtitlesException(Problem.BAD_FILE)
        }
        File.createTempFile("subtitle-", if (vtt) ".vtt" else ".srt", dir).apply { writeText(text) }
    }

    private fun extraArgs(file: VideoFile): String? {
        val parts = buildList {
            file.hash?.takeIf { Regex("[0-9a-f]{16}").matches(it) }?.let { add("videoHash=$it") }
            if (file.size > 0) add("videoSize=${file.size}")
            // Only the name, never a folder path.
            file.name.substringAfterLast('/').substringAfterLast('\\').take(200).takeIf { it.isNotBlank() }
                ?.let { add("filename=" + Uri.encode(it)) }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("&")
    }

    /** Name, size and OpenSubtitles hash of a local video; null for streams or unreadable files. */
    suspend fun describe(context: android.content.Context, uri: Uri, name: String, knownSize: Long): VideoFile? = withContext(Dispatchers.IO) {
        if (uri.scheme !in setOf("content", "file")) return@withContext null
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
                val size = knownSize.takeIf { it > 0 } ?: descriptor.statSize
                java.io.FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
                    VideoFile(name, size.coerceAtLeast(0), openSubtitlesHash(size) { buffer, position -> channel.read(buffer, position) })
                }
            }
        }.getOrNull() ?: VideoFile(name, knownSize, null)
    }

    /**
     * The OpenSubtitles hash: file size plus the 64-bit little-endian sums of the
     * first and last 64 KiB. [read] fills the buffer from a file position.
     */
    internal fun openSubtitlesHash(size: Long, read: (ByteBuffer, Long) -> Int): String? {
        val chunk = 65_536
        if (size < chunk * 2L) return null
        fun sum(position: Long): Long? {
            val buffer = ByteBuffer.allocate(chunk).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            var at = position
            while (buffer.hasRemaining()) { val count = read(buffer, at); if (count <= 0) return null; at += count }
            buffer.flip()
            var total = 0L
            while (buffer.remaining() >= 8) total += buffer.long
            return total
        }
        val head = sum(0L) ?: return null
        val tail = sum(size - chunk) ?: return null
        return "%016x".format(size + head + tail)
    }

    fun languageName(code: String): String {
        val tag = when (code) { "pob", "pt-br" -> return "Portuguese (Brazil)"; "ze" -> return "Chinese (bilingual)"; else -> code }
        return Locale(tag).getDisplayLanguage(Locale.ENGLISH).takeIf { it.isNotBlank() && !it.equals(tag, true) }
            ?: tag.uppercase(Locale.ROOT)
    }

    /** [code] is ISO 639-2 ("eng"); [preferred] is a device language ("en", "en-gb", "ur"). */
    private fun matchesLanguage(code: String, preferred: String): Boolean {
        val language = preferred.substringBefore('-')
        if (code == language) return true
        val iso3 = runCatching { Locale(language).isO3Language }.getOrDefault("")
        return iso3.isNotEmpty() && (code == iso3 || (code == "pob" && language == "pt"))
    }

    private fun trustedFileUrl(url: String): Boolean = runCatching {
        val uri = java.net.URI(url)
        uri.scheme == "https" && uri.userInfo == null && uri.host.orEmpty().lowercase(Locale.ROOT).let { it == "strem.io" || it.endsWith(".strem.io") }
    }.getOrDefault(false)

    private fun normalize(text: String) = text.lowercase(Locale.ROOT).replace(Regex("['’`]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    private suspend fun readLimited(input: java.io.InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (out.size() + count > limit) throw FreeSubtitlesException(Problem.BAD_FILE)
            out.write(buffer, 0, count)
        }
        return out.toByteArray()
    }

    /** UTF-8 (with BOM handling), UTF-16 by BOM, otherwise Windows-1252 for old files. */
    private fun text(bytes: ByteArray): String {
        if (bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))) {
            return String(bytes, Charsets.UTF_16)
        }
        val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try { decoder.decode(ByteBuffer.wrap(bytes)).toString() } catch (_: CharacterCodingException) {
            String(bytes, charset("windows-1252"))
        }
        return text.removePrefix("﻿")
    }

    private suspend fun get(url: String, limit: Int): ByteArray {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", USER_AGENT)
            val code = connection.responseCode
            if (code == 404) return "{}".toByteArray()
            if (code !in 200..299) throw FreeSubtitlesException(Problem.SERVICE)
            return connection.inputStream.use { input -> readLimited(input, limit) }
        } catch (e: FreeSubtitlesException) {
            throw e
        } catch (e: IOException) {
            throw FreeSubtitlesException(Problem.NETWORK)
        } finally {
            connection.disconnect()
        }
    }
}
