package com.example.ui.screens

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.model.StreamUrlClassifier
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HiBrowserFeaturesTest {
    @Test
    fun bundledUrlRulesCanBlockRequestsAndBeDisabled() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        HiBrowserFilterEngine.load(context)
        val adEndpoint = Uri.parse("https://pagead2.googlesyndication.com/pagead/ads")

        assertTrue(HiBrowserFilterEngine.shouldBlock(adEndpoint, enabled = true, mainFrame = false))
        assertFalse(HiBrowserFilterEngine.shouldBlock(adEndpoint, enabled = false, mainFrame = false))
    }

    @Test
    fun youtubeIsNeverBlockedByBuiltInProtection() {
        HiBrowserFilterEngine.load(ApplicationProvider.getApplicationContext())
        listOf(
            "https://www.youtube.com/youtubei/v1/player/ad_break",
            "https://www.youtube.com/pagead/interaction/",
            "https://m.youtube.com/pagead/ads",
        ).forEach { url ->
            assertFalse(url, HiBrowserFilterEngine.shouldBlock(Uri.parse(url), enabled = true, mainFrame = false))
        }
        // Third-party requests made by a YouTube page are left alone too.
        assertFalse(HiBrowserFilterEngine.shouldBlock(Uri.parse("https://securepubads.g.doubleclick.net/ads"),
            enabled = true, pageHost = "m.youtube.com", mainFrame = false))
        assertEquals("", HiBrowserFilterEngine.cosmeticCss("m.youtube.com", enabled = true))
    }

    @Test
    fun layeredRequestRulesHaveExactHostBoundaries() {
        HiBrowserFilterEngine.load(ApplicationProvider.getApplicationContext())
        listOf(
            "https://doubleclick.net/ads",
            "https://securepubads.g.doubleclick.net/ads",
            "https://pagead2.googlesyndication.com/pagead/ads",
            "https://www.googleadservices.com/pagead/conversion/",
        ).forEach { url ->
            assertTrue(url, HiBrowserFilterEngine.shouldBlock(Uri.parse(url), enabled = true, mainFrame = false))
            assertFalse(url, HiBrowserFilterEngine.shouldBlock(Uri.parse(url), enabled = false, mainFrame = false))
        }
        listOf(
            "https://notdoubleclick.net/assets/app.js",
            "https://youtube.com.example.org/pagead/example",
            "https://www.youtube.com/youtubei/v1/player",
            "https://www.youtube.com/watch?v=example",
        ).forEach { url ->
            assertFalse(url, HiBrowserFilterEngine.shouldBlock(Uri.parse(url), enabled = true, mainFrame = false))
        }
    }

    @Test
    fun genericUrlRulesOnlyApplyToSubresources() {
        HiBrowserFilterEngine.load(ApplicationProvider.getApplicationContext())
        val adScript = Uri.parse("https://cdn.example.org/adserver/loader.js")

        assertTrue(HiBrowserFilterEngine.shouldBlock(adScript, enabled = true, pageHost = "example.org", mainFrame = false))
        assertFalse(HiBrowserFilterEngine.shouldBlock(adScript, enabled = true, pageHost = "example.org", mainFrame = true))
        assertFalse(HiBrowserFilterEngine.shouldBlock(adScript, enabled = false, pageHost = "example.org", mainFrame = false))
        assertFalse(
            HiBrowserFilterEngine.shouldBlock(
                Uri.parse("https://cdn.example.org/assets/app.js"),
                enabled = true,
                pageHost = "example.org",
                mainFrame = false,
            ),
        )
    }

    @Test
    fun slashDelimitedLiteralAdserverRuleBlocksOnlySubresources() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val installed = context.filesDir.resolve("hibrowser-filters.txt")
        try {
            installed.writeText("/adserver/\n")
            HiBrowserFilterEngine.refreshPlayFilters(context)
            val adScript = Uri.parse("http://127.0.0.1/adserver/blocked.js")
            assertTrue(HiBrowserFilterEngine.shouldBlock(adScript, enabled = true, pageHost = "127.0.0.1", mainFrame = false))
            assertFalse(HiBrowserFilterEngine.shouldBlock(adScript, enabled = true, pageHost = "127.0.0.1", mainFrame = true))
        } finally {
            installed.delete()
            HiBrowserFilterEngine.refreshPlayFilters(context)
        }
    }

    @Test
    fun cosmeticRulesAreValidSeparateCssRules() {
        HiBrowserFilterEngine.load(ApplicationProvider.getApplicationContext())
        val css = HiBrowserFilterEngine.cosmeticCss(host = null, enabled = true)

        assertTrue(css.contains(".ad-banner{display:none!important}"))
        assertTrue(css.contains(".adsbygoogle{display:none!important}"))
        assertFalse(css.contains("},"))
    }

    @Test
    fun readerModeEscapesPageControlledMarkup() {
        val html = HiBrowserReaderMode.html(
            "<script>alert(1)</script>",
            JSONArray().put("p:<img src=x onerror=alert(1)>")
        )

        assertFalse(html.contains("<script>alert(1)</script>"))
        assertFalse(html.contains("<img src=x onerror"))
        assertTrue(html.contains("&lt;script&gt;"))
        assertTrue(html.contains("&lt;img"))
    }

    @Test
    fun youtubeHostsStayInBrowserAndDirectMediaIsPlayableInHiPlayer() {
        listOf(
            "https://www.youtube.com/watch?v=abc",
            "https://youtu.be/abc",
            "https://www.youtube-nocookie.com/embed/abc",
        ).forEach { assertTrue(isHiBrowserYoutube(it)) }
        assertFalse(isHiBrowserYoutube("https://videos.example.org/watch/123"))

        val mp4 = StreamUrlClassifier.classify("https://cdn.example.org/media/clip.mp4?token=abc")
        val hls = StreamUrlClassifier.classify("https://cdn.example.org/live/playlist.m3u8")
        assertTrue(mp4.isPlayableInHiPlayer)
        assertFalse(mp4.requiresWebResolution)
        assertTrue(hls.isPlayableInHiPlayer)
        assertFalse(hls.requiresWebResolution)
        assertFalse(StreamUrlClassifier.classify("https://www.youtube.com/watch?v=abc").isPlayableInHiPlayer)
    }
}
