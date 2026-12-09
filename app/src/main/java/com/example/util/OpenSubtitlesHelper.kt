package com.example.util

import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class SubtitleSearchResult(
    val subtitleId: String,
    val language: String,       // ISO code, e.g. "en"
    val languageName: String,   // display name, e.g. "English"
    val release: String,        // release name, e.g. "Movie.Name.2020.1080p.BluRay"
    val fileId: Long,
    val fileName: String,
    val downloadCount: Int,
    val hearingImpaired: Boolean = false,
)

/** What the user typed or the file is called, split into OpenSubtitles search fields. */
internal data class SubtitleQuery(val title: String, val year: Int? = null, val season: Int? = null, val episode: Int? = null) {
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
 * OpenSubtitles.com REST API (api.opensubtitles.com/api/v1), the official,
 * ToS-compliant source for subtitles. Searching needs only the app's API key;
 * downloading may need a free OpenSubtitles account.
 *
 * The sign-in token and password are kept only in memory for this app
 * session; nothing about the account except its name is written to disk.
 * Failures carry a [Problem], never server text, so the UI can show short,
 * honest copy.
 */
object OpenSubtitlesHelper {
    enum class Problem { NO_KEY, BAD_KEY, SIGN_IN_REQUIRED, SIGN_IN_FAILED, QUOTA, BUSY, NETWORK, BAD_FILE, SERVICE }
    class OpenSubtitlesException(val problem: Problem) : IOException(problem.name)

    private const val API_HOST = "api.opensubtitles.com"
    private val userAgent = "HiOne v" + BuildConfig.VERSION_NAME
    private const val MAX_SUBTITLE_BYTES = 3_000_000

    private data class Session(val username: String, val token: String, val host: String)
    @Volatile private var session: Session? = null

    /** The build's key (CI secret) wins; otherwise a key the user saved in subtitle settings. */
    fun apiKey(savedKey: String): String = BuildConfig.OPENSUBTITLES_API_KEY.trim().ifEmpty { savedKey.trim() }
    val hasBuiltInKey: Boolean get() = BuildConfig.OPENSUBTITLES_API_KEY.isNotBlank()
    val signedInUser: String? get() = session?.username
    fun signOut() { session = null }

    private val languageNames: Map<String, String> = mapOf(
        "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German",
        "it" to "Italian", "pt" to "Portuguese", "pt-br" to "Portuguese (Brazil)", "pt-pt" to "Portuguese",
        "ru" to "Russian", "ja" to "Japanese", "ko" to "Korean", "zh-cn" to "Chinese (Simplified)",
        "zh-tw" to "Chinese (Traditional)", "ar" to "Arabic", "hi" to "Hindi", "bn" to "Bengali",
        "tr" to "Turkish", "nl" to "Dutch", "pl" to "Polish", "sv" to "Swedish", "no" to "Norwegian",
        "da" to "Danish", "fi" to "Finnish", "el" to "Greek", "he" to "Hebrew", "th" to "Thai",
        "vi" to "Vietnamese", "id" to "Indonesian", "ms" to "Malay", "uk" to "Ukrainian",
        "cs" to "Czech", "ro" to "Romanian", "hu" to "Hungarian", "fa" to "Persian", "ur" to "Urdu",
        "ta" to "Tamil", "te" to "Telugu", "ml" to "Malayalam", "pa" to "Punjabi",
    )

    fun languageDisplayName(code: String): String =
        languageNames[code.lowercase(Locale.ROOT)] ?: Locale.forLanguageTag(code).displayLanguage.ifBlank { code.uppercase(Locale.ROOT) }

    /** Results in [preferredLanguages] come first, then most-downloaded. */
    suspend fun search(apiKey: String, query: SubtitleQuery, preferredLanguages: List<String>): List<SubtitleSearchResult> =
        withContext(Dispatchers.IO) {
            if (apiKey.isBlank()) throw OpenSubtitlesException(Problem.NO_KEY)
            if (query.title.isBlank()) return@withContext emptyList()
            // OpenSubtitles redirects unless parameters are lowercase and in alphabetical order.
            val params = sortedMapOf<String, String>()
            query.episode?.let { params["episode_number"] = it.toString() }
            params["query"] = query.title.lowercase(Locale.ROOT)
            query.season?.let { params["season_number"] = it.toString() }
            query.year?.let { params["year"] = it.toString() }
            val url = "https://$API_HOST/api/v1/subtitles?" +
                params.entries.joinToString("&") { (k, v) -> k + "=" + URLEncoder.encode(v, "UTF-8") }
            val body = request(url, "GET", apiKey, null, null, 1_500_000) { code ->
                when (code) {
                    401, 403 -> Problem.BAD_KEY
                    429 -> Problem.BUSY
                    else -> Problem.SERVICE
                }
            }
            val data = runCatching { JSONObject(body).optJSONArray("data") }.getOrNull() ?: JSONArray()
            val results = buildList {
                for (i in 0 until data.length()) {
                    val item = data.optJSONObject(i) ?: continue
                    val attrs = item.optJSONObject("attributes") ?: continue
                    val file = attrs.optJSONArray("files")?.optJSONObject(0) ?: continue
                    val fileId = file.optLong("file_id", -1L).takeIf { it > 0 } ?: continue
                    val language = attrs.optString("language").ifBlank { "und" }
                    val fileName = file.optString("file_name")
                    val release = attrs.optString("release").takeUnless { it.isBlank() || it == "null" }
                        ?: attrs.optJSONObject("feature_details")?.optString("movie_name")?.takeUnless { it.isBlank() || it == "null" }
                        ?: fileName
                    add(SubtitleSearchResult(item.optString("id"), language, languageDisplayName(language), release,
                        fileId, fileName, attrs.optInt("download_count", 0), attrs.optBoolean("hearing_impaired", false)))
                }
            }
            val preferred = preferredLanguages.map { it.lowercase(Locale.ROOT) }
            fun rank(result: SubtitleSearchResult): Int {
                val code = result.language.lowercase(Locale.ROOT)
                val index = preferred.indexOfFirst { code == it || code.substringBefore('-') == it.substringBefore('-') }
                return if (index < 0) preferred.size else index
            }
            results.sortedWith(compareBy<SubtitleSearchResult> { rank(it) }.thenByDescending { it.downloadCount })
        }

    /** Signs in with a free OpenSubtitles account. The password is used once and not kept. */
    suspend fun signIn(apiKey: String, username: String, password: String) = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw OpenSubtitlesException(Problem.NO_KEY)
        if (username.isBlank() || password.isEmpty()) throw OpenSubtitlesException(Problem.SIGN_IN_FAILED)
        val payload = JSONObject().put("username", username.trim()).put("password", password).toString()
        val body = request("https://$API_HOST/api/v1/login", "POST", apiKey, null, payload, 200_000) { code ->
            when (code) {
                400, 401 -> Problem.SIGN_IN_FAILED
                403 -> Problem.BAD_KEY
                429 -> Problem.BUSY
                else -> Problem.SERVICE
            }
        }
        val json = runCatching { JSONObject(body) }.getOrNull() ?: throw OpenSubtitlesException(Problem.SERVICE)
        val token = json.optString("token").takeIf { it.isNotBlank() } ?: throw OpenSubtitlesException(Problem.SERVICE)
        // VIP accounts are given their own API host; only accept OpenSubtitles hosts.
        val host = json.optString("base_url").trim().removePrefix("https://").substringBefore('/')
            .lowercase(Locale.ROOT).takeIf { it == API_HOST || it.endsWith(".opensubtitles.com") } ?: API_HOST
        session = Session(username.trim(), token, host)
    }

    /** Downloads [result] as a subtitle file in [dir]. */
    suspend fun download(apiKey: String, result: SubtitleSearchResult, dir: File): File = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw OpenSubtitlesException(Problem.NO_KEY)
        val current = session
        val payload = JSONObject().put("file_id", result.fileId).put("sub_format", "srt").toString()
        val body = request("https://${current?.host ?: API_HOST}/api/v1/download", "POST", apiKey, current?.token, payload, 200_000) { code ->
            when (code) {
                401 -> { if (current != null && session === current) session = null; Problem.SIGN_IN_REQUIRED }
                403 -> if (current == null) Problem.SIGN_IN_REQUIRED else Problem.BAD_KEY
                406 -> Problem.QUOTA
                429 -> Problem.BUSY
                else -> Problem.SERVICE
            }
        }
        val link = runCatching { JSONObject(body).optString("link") }.getOrNull().orEmpty()
        if (!link.startsWith("https://")) throw OpenSubtitlesException(Problem.SERVICE)
        // The link is a short-lived signed file URL; it needs no API credentials.
        val bytes = readBytes(URL(link).openConnection() as HttpURLConnection, MAX_SUBTITLE_BYTES)
        val text = decode(bytes)
        val vtt = text.trimStart().startsWith("WEBVTT")
        if (!vtt && !Regex("""(?m)^\s*\d{1,2}:\d{2}:\d{2}[,.]\d{3}\s+-->""").containsMatchIn(text)) {
            throw OpenSubtitlesException(Problem.BAD_FILE)
        }
        File.createTempFile("opensubtitles-", if (vtt) ".vtt" else ".srt", dir).apply { writeText(text) }
    }

    private fun decode(bytes: ByteArray): String {
        val utf16 = bytes.size >= 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        return String(bytes, if (utf16) Charsets.UTF_16 else Charsets.UTF_8).removePrefix("﻿")
    }

    private suspend fun request(
        url: String, method: String, apiKey: String, token: String?, payload: String?, limit: Int,
        problemFor: (Int) -> Problem,
    ): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.setRequestProperty("Api-Key", apiKey.trim())
        connection.setRequestProperty("User-Agent", userAgent)
        connection.setRequestProperty("Accept", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (payload != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
        }
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            if (payload != null) connection.outputStream.use { it.write(payload.toByteArray()) }
            val code = connection.responseCode
            if (code !in 200..299) throw OpenSubtitlesException(problemFor(code))
            String(readBytes(connection, limit), Charsets.UTF_8)
        } catch (e: OpenSubtitlesException) {
            throw e
        } catch (e: IOException) {
            throw OpenSubtitlesException(Problem.NETWORK)
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun readBytes(connection: HttpURLConnection, limit: Int): ByteArray {
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            if (connection.responseCode !in 200..299) throw OpenSubtitlesException(Problem.SERVICE)
            return connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > limit) throw OpenSubtitlesException(Problem.BAD_FILE)
                    out.write(buffer, 0, count)
                }
                out.toByteArray()
            }
        } catch (e: OpenSubtitlesException) {
            throw e
        } catch (e: IOException) {
            throw OpenSubtitlesException(Problem.NETWORK)
        } finally {
            connection.disconnect()
        }
    }
}
