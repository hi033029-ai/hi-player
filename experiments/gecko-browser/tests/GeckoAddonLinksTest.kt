package com.example.browser.gecko

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class GeckoAddonLinksTest {
    private val policy = GeckoNavigationPolicy(
        isGoogleAuthentication = { false },
        secureEntryFor = { it },
        prefersSecureSite = { false },
    )
    private val signed = "https://addons.mozilla.org/firefox/downloads/file/4412345/ublock_origin-1.61.0.xpi"

    @After fun detach() { GeckoAddonLinks.onPackageLink = null }

    @Test fun acceptsOnlyMozillaPackages() {
        assertTrue(GeckoAddonLinks.isPackageLink(signed))
        assertTrue(GeckoAddonLinks.isPackageLink("$signed?src=search"))
        assertFalse(GeckoAddonLinks.isPackageLink("https://example.org/firefox/downloads/file/1/a.xpi"))
        assertFalse(GeckoAddonLinks.isPackageLink("http://addons.mozilla.org/firefox/downloads/file/1/a.xpi"))
        assertFalse(GeckoAddonLinks.isPackageLink("https://user@addons.mozilla.org/firefox/downloads/file/1/a.xpi"))
        assertFalse(GeckoAddonLinks.isPackageLink("https://addons.mozilla.org/android/addon/ublock-origin/"))
    }

    @Test fun resolvesPageLinksAndNames() {
        val api = "https://addons.mozilla.org/api/v5/addons/addon/ublock-origin/"
        assertEquals(api, GeckoAddonLinks.packageUrl("ublock-origin"))
        assertEquals(api, GeckoAddonLinks.packageUrl("https://addons.mozilla.org/en-US/android/addon/ublock-origin/"))
        assertEquals(signed, GeckoAddonLinks.packageUrl(signed))
        assertNull(GeckoAddonLinks.packageUrl("https://example.org/android/addon/ublock-origin/"))
    }

    @Test fun addToFirefoxInstallsInsteadOfNavigating() {
        val requested = mutableListOf<String>()
        GeckoAddonLinks.onPackageLink = { requested += it }
        assertEquals(GeckoNavigationDecision.Ignore, policy.decide(signed, "https://addons.mozilla.org/android/addon/ublock-origin/", true))
        assertEquals(listOf(signed), requested)
    }

    @Test fun packagesLoadNormallyWithoutTheManager() {
        assertEquals(GeckoNavigationDecision.Allow, policy.decide(signed, "", true))
    }
}
