package com.example.ui.screens

import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.pow
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import java.io.IOException

/** One line of the list shown while typing in the address bar. */
internal data class BrowserSuggestion(
    val kind: Kind,
    val title: String,
    val value: String,
    val tabId: Int? = null,
) {
    enum class Kind { ANSWER, SEARCH, ADDRESS, TAB, BOOKMARK, VISITED, PREDICTION }

    val key: String get() = when (kind) {
        // What was typed keeps its place in the list while the letters change.
        Kind.SEARCH, Kind.ADDRESS -> "typed"
        Kind.ANSWER -> "answer"
        else -> "$kind:${tabId ?: value}"
    }
}

internal object BrowserSuggestions {
    private const val MAX_SITES = 3
    private const val MAX_PREDICTIONS = 7

    data class OpenTab(val id: Int, val title: String, val url: String)

    /** The same rule the browser uses to decide between opening an address and searching. */
    fun isAddress(text: String): Boolean = text.startsWith("http://", true) || text.startsWith("https://", true) ||
        (text.contains('.') && text.none(Char::isWhitespace))

    /** Everything here except [predictions] comes from this phone. Never call it for a private tab. */
    fun build(
        typed: String,
        tabs: List<OpenTab> = emptyList(),
        bookmarks: List<HiBrowserEntry> = emptyList(),
        history: List<HiBrowserEntry> = emptyList(),
        predictions: List<String> = emptyList(),
    ): List<BrowserSuggestion> {
        val term = typed.trim()
        if (term.isEmpty()) return BrowserHistoryPolicy.suggestions(history, "")
            .map { BrowserSuggestion(BrowserSuggestion.Kind.VISITED, it.title, it.url) }
        val answer = BrowserQuickAnswer.solve(term)?.let { BrowserSuggestion(BrowserSuggestion.Kind.ANSWER, "= $it", it) }
        val direct = BrowserSuggestion(if (answer == null && isAddress(term)) BrowserSuggestion.Kind.ADDRESS else BrowserSuggestion.Kind.SEARCH, term, term)
        fun matches(title: String, url: String) =
            (title.contains(term, true) || url.contains(term, true)) && BrowserHistoryPolicy.isWebUrl(url)
        val sites = (
            tabs.filter { matches(it.title, it.url) }
                .map { BrowserSuggestion(BrowserSuggestion.Kind.TAB, it.title.ifBlank { it.url }, it.url, it.id) } +
                bookmarks.filter { matches(it.title, it.url) }
                    .map { BrowserSuggestion(BrowserSuggestion.Kind.BOOKMARK, it.title.ifBlank { it.url }, it.url) } +
                history.filter { matches(it.title, it.url) }
                    .map { BrowserSuggestion(BrowserSuggestion.Kind.VISITED, it.title.ifBlank { it.url }, it.url) }
            ).distinctBy { it.value.trimEnd('/') }
            // "you" should find youtube.com before a page that only mentions it.
            .sortedByDescending { host(it.value).startsWith(term, true) }
            .take(MAX_SITES)
        val searches = predictions.asSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(term, true) }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .take(MAX_PREDICTIONS)
            .map { BrowserSuggestion(BrowserSuggestion.Kind.PREDICTION, it, it) }
        return listOfNotNull(answer, direct) + sites + searches
    }

    private fun host(url: String): String = url.substringAfter("://").removePrefix("www.").removePrefix("m.")
}

/**
 * Search predictions from the search engine chosen in the browser, asked for while typing.
 * No cookies or account are sent, and nothing is stored.
 */
internal object BrowserPredictions {
    private const val MAX_LENGTH = 120
    private const val MAX_BYTES = 64L * 1024
    private val addressWithPath = Regex("^[^/\\s]+\\.[^/\\s]+[/:?]")
    private val networkAddress = Regex("^\\d{1,3}(\\.\\d{1,3}){1,3}$")
    private val client by lazy {
        OkHttpClient.Builder().callTimeout(4, TimeUnit.SECONDS).followSslRedirects(false).build()
    }

    /** Web addresses can carry sign-in codes, so only plain searches leave the phone. Private tabs never ask. */
    fun mayAsk(typed: String, privateTab: Boolean): Boolean {
        val term = typed.trim()
        if (privateTab || term.isEmpty() || term.length > MAX_LENGTH || term.any(Char::isISOControl)) return false
        if (term.contains("://")) return false
        if (term.any(Char::isWhitespace)) return true
        return !term.contains('@') && !term.contains('=') &&
            !addressWithPath.containsMatchIn(term) && !networkAddress.matches(term)
    }

    fun url(provider: String, query: String): HttpUrl = when (provider) {
        "Bing" -> "https://www.bing.com/osjson.aspx".toHttpUrl().newBuilder().addQueryParameter("query", query)
        "DuckDuckGo" -> "https://duckduckgo.com/ac/".toHttpUrl().newBuilder()
            .addQueryParameter("q", query).addQueryParameter("type", "list")
        else -> "https://www.google.com/complete/search".toHttpUrl().newBuilder()
            .addQueryParameter("client", "firefox").addQueryParameter("ie", "utf-8").addQueryParameter("oe", "utf-8")
            .addQueryParameter("q", query)
    }.build()

    /** All three engines answer with the same shape: ["typed", ["prediction", …], …]. */
    fun parse(body: String): List<String> = runCatching {
        val list = JSONArray(body).optJSONArray(1) ?: JSONArray()
        (0 until list.length()).mapNotNull { index ->
            (list.opt(index) as? String)?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 }
        }
    }.getOrDefault(emptyList())

    /** Empty when offline or refused: the list then simply shows what is on this phone. */
    suspend fun fetch(provider: String, query: String): List<String> = suspendCancellableCoroutine { waiting ->
        val request = Request.Builder().url(url(provider, query))
            .header("Accept-Language", Locale.getDefault().toLanguageTag())
            .header("User-Agent", "Mozilla/5.0 (Android) HiBrowser")
            .build()
        val call = client.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (waiting.isActive) waiting.resume(emptyList()) }
            override fun onResponse(call: Call, response: Response) {
                val found = runCatching {
                    response.use { if (it.isSuccessful) parse(it.peekBody(MAX_BYTES).string()) else emptyList() }
                }.getOrDefault(emptyList())
                if (waiting.isActive) waiting.resume(found)
            }
        })
    }
}

/** Works out sums typed in the address bar, on the phone. */
internal object BrowserQuickAnswer {
    private val allowed = Regex("[\\d+\\-*/^%.() ]{3,60}")
    private val calculation = Regex("[\\d)%] *[+\\-*/^] *[-(\\d.]")
    private val dateOrNumber = Regex("\\d+([-/ ])\\d+(\\1\\d+)+|\\+[\\d -]+")
    private val leadingZero = Regex("(^|[^\\d.])0\\d")

    fun solve(input: String): String? {
        val text = input.trim().removeSuffix("=").trim()
            .replace(Regex("(?<=[\\d)]) *[xX×] *(?=[\\d(.])"), "*").replace('÷', '/').replace('−', '-')
            .replace(Regex("(?<=\\d),(?=\\d{3}(?!\\d))"), "")
        if (!allowed.matches(text) || !calculation.containsMatchIn(text)) return null
        // Dates and phone numbers look like sums but aren't meant as one.
        if (dateOrNumber.matches(text) || leadingZero.containsMatchIn(text)) return null
        val value = runCatching { Reader(text).read() }.getOrNull() ?: return null
        if (value.isNaN() || abs(value) >= 1e15 || (value != 0.0 && abs(value) < 1e-9)) return null
        val rounded = BigDecimal(value).round(MathContext(12))
        return if (rounded.signum() == 0) "0" else rounded.stripTrailingZeros().toPlainString()
    }

    private class Reader(private val text: String) {
        private var at = 0
        private var lonePercent = false

        fun read(): Double = sum().also { require(peek() == null) }

        private fun peek(): Char? {
            while (at < text.length && text[at] == ' ') at++
            return text.getOrNull(at)
        }

        private fun take(char: Char): Boolean = (peek() == char).also { if (it) at++ }

        private fun sum(): Double {
            var total = product()
            while (true) {
                val sign = if (take('+')) 1 else if (take('-')) -1 else return total
                val next = product()
                // As on a phone calculator: 50 + 10% is 55.
                total += sign * if (lonePercent) total * next else next
                lonePercent = false
            }
        }

        private fun product(): Double {
            var total = signed()
            while (true) {
                total = if (take('*')) total * signed() else if (take('/')) total / signed() else return total
                lonePercent = false
            }
        }

        private fun signed(): Double = if (take('-')) -signed() else power()

        private fun power(): Double {
            var value = number()
            lonePercent = take('%')
            if (lonePercent) value /= 100
            if (!take('^')) return value
            val raised = value.pow(signed())
            lonePercent = false
            return raised
        }

        private fun number(): Double {
            if (take('(')) return sum().also { require(take(')')) }
            peek()
            val start = at
            while (at < text.length && (text[at].isDigit() || text[at] == '.')) at++
            return text.substring(start, at).toDouble()
        }
    }
}
