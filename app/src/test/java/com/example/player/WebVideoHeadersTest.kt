package com.example.player

import android.net.Uri
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebVideoHeadersTest {
    private fun headers(url: String) = WebVideoHeaders.headersFor(Uri.parse(url))
    @After fun cleanup() = WebVideoHeaders.set("https://site.example/", emptyList(), "", stream = false)

    @Test fun aVideoServerLearnsTheSiteButNotThePage() {
        WebVideoHeaders.set("https://site.example/watch?id=7#t", listOf("https://cdn.example/a/master.m3u8"), "Fixture/1", stream = true)
        assertEquals(mapOf("User-Agent" to "Fixture/1", "Referer" to "https://site.example/", "Origin" to "https://site.example"),
            headers("https://cdn.example/a/segment1.ts"))
        assertTrue(headers("https://other.example/a.ts").isEmpty())
        assertTrue(headers("https://cdn.example:8443/a.ts").isEmpty())
    }

    @Test fun theSiteItselfGetsThePageAndAPlainServerGetsNothingAboutIt() {
        WebVideoHeaders.set("https://site.example/watch?id=7#t", listOf("https://site.example/film.mp4", "http://plain.example/film.mp4"), "Fixture/1", stream = false)
        assertEquals("https://site.example/watch?id=7", headers("https://site.example/film.mp4")["Referer"])
        assertEquals(mapOf("User-Agent" to "Fixture/1"), headers("http://plain.example/film.mp4"))
    }

    @Test fun theNextVideoReplacesTheLastOne() {
        WebVideoHeaders.set("https://site.example/1", listOf("https://one.example/a.mp4"), "Fixture/1", stream = false)
        WebVideoHeaders.set("https://site.example/2", listOf("https://two.example/b.mp4"), "Fixture/1", stream = false)
        assertTrue(headers("https://one.example/a.mp4").isEmpty())
        assertFalse(headers("https://two.example/b.mp4").isEmpty())
    }
}
