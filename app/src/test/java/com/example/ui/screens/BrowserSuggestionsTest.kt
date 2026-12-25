package com.example.ui.screens

import com.example.ui.screens.BrowserSuggestion.Kind
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BrowserSuggestionsTest {
    @Test fun listStartsWithWhatWasTypedThenPlacesThenPredictions() {
        val list = BrowserSuggestions.build(
            " you ",
            tabs = listOf(BrowserSuggestions.OpenTab(4, "How you do it", "https://help.example/a")),
            bookmarks = listOf(HiBrowserEntry("Videos", "https://www.youtube.com")),
            history = listOf(HiBrowserEntry("Videos", "https://www.youtube.com/"), HiBrowserEntry("Other", "https://other.example")),
            predictions = listOf("YOU", "youtube", "YouTube", "young", ""),
        )
        assertEquals(listOf(Kind.SEARCH, Kind.BOOKMARK, Kind.TAB, Kind.PREDICTION, Kind.PREDICTION), list.map { it.kind })
        assertEquals("you", list.first().value)
        assertEquals(listOf("youtube", "young"), list.takeLast(2).map { it.value })
        assertEquals(4, list[2].tabId)
        assertEquals("Every line needs its own key", list.size, list.map { it.key }.distinct().size)
    }

    @Test fun addressesAreOpenedAndNothingTypedShowsRecentSites() {
        assertEquals(Kind.ADDRESS, BrowserSuggestions.build("example.org").single().kind)
        assertEquals(Kind.SEARCH, BrowserSuggestions.build("what is example.org").single().kind)
        val recent = BrowserSuggestions.build("  ", history = listOf(HiBrowserEntry("One", "https://one.example")), predictions = listOf("old"))
        assertEquals(listOf(Kind.VISITED), recent.map { it.kind })
    }

    @Test fun onlyPlainSearchesAreSentToTheSearchEngine() {
        for (text in listOf("weather", "node.js", "24/7 shop", "at&t", "c#", "youtube.com"))
            assertTrue(text, BrowserPredictions.mayAsk(text, privateTab = false))
        for (text in listOf("", " ", "https://example.org/?token=abc", "example.org/reset?code=1", "example.org:8080", "192.168.1.1",
            "me@example.org", "key=value", "x".repeat(121), "two\nlines")) assertFalse(text, BrowserPredictions.mayAsk(text, privateTab = false))
        assertFalse(BrowserPredictions.mayAsk("weather", privateTab = true))
    }

    @Test fun eachSearchEngineIsAskedInItsOwnWayAndAnswersAreReadSafely() {
        for ((engine, host) in listOf("Google" to "www.google.com", "Bing" to "www.bing.com", "DuckDuckGo" to "duckduckgo.com")) {
            val url = BrowserPredictions.url(engine, "a b&c")
            assertTrue(url.isHttps)
            assertEquals(host, url.host)
            assertTrue(url.queryParameterValues(if (engine == "Bing") "query" else "q").contains("a b&c"))
        }
        assertEquals(listOf("weather", "weather today"), BrowserPredictions.parse("""["wea",["weather"," weather today ","",3],[],{"x":1}]"""))
        for (body in listOf("", "<html>", "{}", "[]", """["wea"]""", """["wea","text"]""")) assertTrue(body, BrowserPredictions.parse(body).isEmpty())
    }

    @Test fun sumsAreWorkedOutAndOtherNumbersAreLeftAlone() {
        for ((sum, answer) in listOf("2+2" to "4", "25 x 4" to "100", "2.5*4" to "10", "(1+2)*3=" to "9", "0.1+0.2" to "0.3",
            "10/4" to "2.5", "2^10" to "1024", "-3+5" to "2", "1,000*2" to "2000", "50+10%" to "55", "200*15%" to "30", "5-5" to "0", "9÷3" to "3"))
            assertEquals(sum, answer, BrowserQuickAnswer.solve(sum))
        for (text in listOf("", "42", "5/0", "2+", "(2+3", "25-12-2026", "+92 300 1234567", "0300-1234567", "192.168.1.1", "covid-19", "9^999", "3 4+1"))
            assertNull(text, BrowserQuickAnswer.solve(text))
        assertEquals(listOf(Kind.ANSWER, Kind.SEARCH), BrowserSuggestions.build("2.5*4").map { it.kind })
    }
}
