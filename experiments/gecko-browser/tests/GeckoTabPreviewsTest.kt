package com.example.browser.gecko

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.WebPagePreviews
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which picture a tab card shows. Taking the picture needs real Gecko: see the device suite. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GeckoTabPreviewsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun picture() = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

    @After fun forget() { WebPagePreviews.pages.clear() }

    @Test fun aCardKeepsItsPictureWhenThePageChangesItsAddress() {
        WebPagePreviews.store(context, 7, "https://search.example/find?q=cats", picture())
        val shown = WebPagePreviews.forTab(7, "https://search.example/find?q=cats")
        assertNotNull(shown)
        assertSame(shown, WebPagePreviews.forTab(7, "https://search.example/find?q=cats&visit=2"))
        // Never another site's page, nor another tab's.
        assertNull(WebPagePreviews.forTab(7, "https://other.example/"))
        assertNull(WebPagePreviews.forTab(8, "https://search.example/find?q=dogs"))
        assertNull(WebPagePreviews.forTab(7, ""))
    }

    @Test fun browsingInOneTabKeepsThePicturesOfTheOthers() {
        for (tab in 1..11) WebPagePreviews.store(context, tab, "https://site$tab.example/", picture())
        repeat(15) { WebPagePreviews.store(context, 12, "https://busy.example/$it", picture()) }
        for (tab in 1..11) assertNotNull(WebPagePreviews.forTab(tab, "https://site$tab.example/"))
    }

    @Test fun anUndrawnPageIsNotAPicture() {
        assertTrue(GeckoTabPreviews.isPlain(sequenceOf(intArrayOf(0, 0), intArrayOf(0, 0))))
        assertTrue(GeckoTabPreviews.isPlain(sequenceOf(intArrayOf(-1, -1), intArrayOf(-1, -1))))
        assertFalse(GeckoTabPreviews.isPlain(sequenceOf(intArrayOf(-1, -1), intArrayOf(-1, 0))))
    }

    @Test fun everyWebsiteAddressCanHaveAPicture() {
        assertTrue(GeckoTabPreviews.isWebPage("https://example.org/find?q=a|b&range={1}"))
        assertTrue(GeckoTabPreviews.isWebPage("http://example.org"))
        assertTrue(GeckoTabPreviews.isWebPage("https://example.org/@name"))
        assertFalse(GeckoTabPreviews.isWebPage("https://name:word@example.org/"))
        assertFalse(GeckoTabPreviews.isWebPage("about:blank"))
        assertFalse(GeckoTabPreviews.isWebPage(""))
    }
}
