package com.example.browser.gecko

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeckoSearchIntentTest {
    private val page = "https://movies.example/home"
    private fun search(vararg words: String, action: String = "", on: String = page) = GeckoSearchIntent(on, words.toList(), action)

    @Test fun resultsOpenOnTheSameSiteOrWithTheSearchedWords() {
        val search = search("The Boys")
        for (target in listOf("https://movies.example/results", "https://www.movies.example/?s=other",
            "https://www.google.com/search?q=the+boys", "https://find.example/search/the-boys", "https://find.example/#/s/The%20Boys"))
            assertTrue(target, search.opens(target))
        assertTrue(search("موسم").opens("https://find.example/?q=%D9%85%D9%88%D8%B3%D9%85"))
        assertTrue("A picked suggestion counts too", search("boyz", "The Boys").opens("https://find.example/?q=the%20boys"))
    }

    @Test fun adWindowsAreStillPopUps() {
        val search = search("The Boys")
        for (target in listOf("https://ads.example/pop?id=1", "https://ads.example/", "about:blank", "javascript:alert(1)", "intent://the-boys",
            "https://theboys.example/win", "https://movies.example@ads.example/pop", "https://movies.example.ads.example/pop"))
            assertFalse(target, search.opens(target))
        val results = search("The Boys", on = "https://movies.example/search/the-boys")
        assertFalse("The page's own address inside an ad link is not the search",
            results.opens("https://ads.example/pop?ref=https%3A%2F%2Fmovies.example%2Fsearch%2Fthe-boys"))
        assertFalse("Nothing was typed", search("").opens("https://ads.example/pop"))
    }

    @Test fun shortWordsMustStandAlone() {
        assertTrue(search("up").opens("https://find.example/?q=up"))
        assertFalse(search("up").opens("https://ads.example/popup?id=1"))
    }

    @Test fun theFormsOwnAddressOpensEvenWithoutTheWords() {
        val search = search("The Boys", action = "https://find.example/run")
        assertTrue(search.opens("https://find.example/run"))
        assertTrue(search.opens("https://find.example/run?token=1"))
        assertFalse(search.opens("https://find.example/other"))
        assertFalse(search.opens("https://ads.example/run"))
    }
}
