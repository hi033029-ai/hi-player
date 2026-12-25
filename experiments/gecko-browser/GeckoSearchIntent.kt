package com.example.browser.gecko

import com.example.ui.screens.HiBrowserFilterEngine
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Locale

/**
 * A search the person just ran on a page. Its results may open in a new tab even when it was run
 * with the keyboard, or from an icon that isn't a real button. An ad window fired by the same
 * press goes somewhere else, so it still counts as a pop-up. Kept in memory for a few seconds only.
 */
internal class GeckoSearchIntent(
    val page: String,
    words: List<String>,
    /** Where the page's own search form sends the search, without the question part. */
    private val action: String,
) {
    private val words = words.map { letters(it) }.filter { it.isNotEmpty() }

    /** True for the site's own pages, for its search form's address, and for an address with the searched words in it. */
    fun opens(target: String): Boolean {
        if (!target.startsWith("https://", true) && !target.startsWith("http://", true)) return false
        if (HiBrowserFilterEngine.sameSite(host(target), host(page))) return true
        val address = target.substringAfter("://")
        if (action.isNotEmpty() && address.substringBefore('#').substringBefore('?') == action.substringAfter("://")) return true
        // Ads often pass on the address of the page they came from, which can hold the same words.
        val place = decoded(address.drop(authority(target).length))
            .replace(decoded(page.substringAfter("://").substringBefore('#')), "", ignoreCase = true)
        val flat = letters(place)
        val parts = lazy { place.split(Regex("[^\\p{L}\\p{N}]+")).map { letters(it) } }
        return words.any { word ->
            // One or two plain letters turn up in any address, so they have to stand alone.
            if (word.length >= 3 || word.any { it.code > 127 }) word in flat else word in parts.value
        }
    }

    private companion object {
        fun authority(url: String) = url.substringAfter("://").takeWhile { it != '/' && it != '?' && it != '#' }
        fun host(url: String) = authority(url).substringAfterLast('@').substringBefore(':')
        fun decoded(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
        /** "The Boys", "the+boys" and "the-boys" are the same search. */
        fun letters(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
    }
}
