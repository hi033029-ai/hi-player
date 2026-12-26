package com.example.browser.gecko

import com.example.model.StreamUrlKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeckoWebVideoTest {
    private fun message(vararg urls: String, types: List<String> = emptyList(), page: String = "https://site.example/watch") =
        JSONObject().put("page", page).put("urls", JSONArray(urls.toList())).put("types", JSONArray(types))
            .put("servers", JSONArray(listOf("https://cdn.example", "javascript:alert(1)")))
            .put("userAgent", "Fixture/1").put("position", 12_000)

    @Test fun readsWhatThePageReports() {
        val video = checkNotNull(GeckoWebVideo.read(message("https://cdn.example/film.mp4", types = listOf("video/mp4"))))
        assertEquals("https://site.example/watch", video.page)
        assertEquals(listOf(GeckoWebVideo.Source("https://cdn.example/film.mp4", "video/mp4")), video.sources)
        assertEquals(listOf("https://cdn.example"), video.servers)
        assertEquals("Fixture/1", video.userAgent); assertEquals(12_000L, video.positionMs)
    }

    @Test fun unusableMessagesAreIgnored() {
        assertNull(GeckoWebVideo.read(message()))
        assertNull(GeckoWebVideo.read(message("blob:https://site.example/1", "file:///sdcard/a.mp4")))
        assertNull(GeckoWebVideo.read(message("https://cdn.example/film.mp4", page = "about:blank")))
        val split = message("https://cdn.example/film.mp4").put("userAgent", "Fixture\r\nCookie: a=b").put("position", -5)
        val video = checkNotNull(GeckoWebVideo.read(split))
        assertEquals("", video.userAgent); assertEquals(0L, video.positionMs)
    }

    @Test fun aPlaylistSentAsTextIsStillAStream() {
        val video = checkNotNull(GeckoWebVideo.read(message("https://cdn.example/master.m3u8?t=1", types = listOf("text/plain"))))
        assertEquals(StreamUrlKind.HLS, video.playable { false }?.kind)
    }

    @Test fun adsAreSkippedForTheFilm() {
        val video = checkNotNull(GeckoWebVideo.read(message("https://ads.example/spot.mp4", "https://filtered.example/a.mp4", "https://cdn.example/film.mp4")))
        assertEquals("https://cdn.example/film.mp4", video.playable { "filtered.example" in it }?.normalizedUrl)
    }

    @Test fun sitesWithTheirOwnPlayerKeepTheirVideos() {
        for (url in listOf("https://www.youtube.com/videoplayback.mp4", "https://www.facebook.com/video.mp4", "https://www.instagram.com/video.mp4"))
            assertNull(url, checkNotNull(GeckoWebVideo.read(message(url))).playable { false })
    }
}
