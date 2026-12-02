package com.example.browser.gecko

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeckoPopupPolicyTest {
    @Test fun allowsUserGestureButBlocksUnsolicitedWindows() {
        assertFalse(GeckoPopupPolicy.allows(blockPopups = true, hasUserGesture = false, destinationBlockedByProtection = false))
        assertTrue(GeckoPopupPolicy.allows(blockPopups = true, hasUserGesture = true, destinationBlockedByProtection = false))
        assertTrue(GeckoPopupPolicy.allows(blockPopups = false, hasUserGesture = false, destinationBlockedByProtection = false))
    }
    @Test fun uncertainAndFlaggedDestinationsRequireReviewInsteadOfSilentDenial() {
        assertFalse(GeckoPopupPolicy.requiresReview(true, true, false))
        assertTrue(GeckoPopupPolicy.requiresReview(true, false, false))
        assertTrue(GeckoPopupPolicy.requiresReview(true, true, true))
        assertTrue(GeckoPopupPolicy.requiresReview(false, true, true))
        assertFalse(GeckoPopupPolicy.requiresReview(false, false, false))
    }
    @Test fun delayedDownloadIntentDoesNotTrustUnrelatedDestinations() {
        val page = "https://files.example/generate"
        assertTrue(GeckoPopupPolicy.isTrustedDownloadTarget(page, "https://files.example:443/result"))
        assertTrue(GeckoPopupPolicy.isTrustedDownloadTarget(page, "about:blank"))
        assertFalse(GeckoPopupPolicy.isTrustedDownloadTarget(page, "https://different.example/result"))
        assertFalse(GeckoPopupPolicy.isTrustedDownloadTarget(page, "http://files.example/result"))
        assertFalse(GeckoPopupPolicy.isTrustedDownloadTarget(page, "https://files.example:444/result"))
        assertFalse(GeckoPopupPolicy.isTrustedDownloadTarget(page, "https://files.example@different.example/result"))
        assertFalse(GeckoPopupPolicy.isTrustedDownloadTarget("about:blank", "about:blank"))
    }
    @Test fun promptHonorsSettingAndRecentDownloadIntent() {
        assertFalse(GeckoPopupPolicy.allowsPrompt(true, false) { false })
        assertTrue(GeckoPopupPolicy.allowsPrompt(true, false) { true })
        assertTrue(GeckoPopupPolicy.allowsPrompt(false, false) { error("Must not consume intent") })
        assertFalse(GeckoPopupPolicy.allowsPrompt(true, true) { error("Ads must not consume intent") })
        assertFalse(GeckoPopupPolicy.allowsPrompt(false, true) { error("Ads remain blocked") })
    }
    @Test fun promptConsumesOneDownloadAuthorization() {
        var pending = true
        val consume = { val result = pending; pending = false; result }
        assertTrue(GeckoPopupPolicy.allowsPrompt(true, false, consume))
        assertFalse(GeckoPopupPolicy.allowsPrompt(true, false, consume))
    }
    @Test fun blocksAdDestinationsEvenWhenOpenedFromATap() {
        assertFalse(GeckoPopupPolicy.allows(blockPopups = true, hasUserGesture = true, destinationBlockedByProtection = true))
        assertFalse(GeckoPopupPolicy.allows(blockPopups = false, hasUserGesture = true, destinationBlockedByProtection = true))
    }
    @org.junit.Test fun unrelatedRedirectCannotInheritFileTap() {
        val file = "https://files.example/download/123"
        org.junit.Assert.assertTrue(GeckoPopupPolicy.allowsAutomaticHop(file, "https://files.example/continue"))
        org.junit.Assert.assertTrue(GeckoPopupPolicy.allowsAutomaticHop(file, "https://drive.google.com/file/d/123/view"))
        org.junit.Assert.assertFalse(GeckoPopupPolicy.allowsAutomaticHop(file, "https://drive.google.com.example/ad"))
        org.junit.Assert.assertFalse(GeckoPopupPolicy.allowsAutomaticHop(file, "https://other.example/offer"))
    }
    @Test fun cloudflareChallengeAddressesAreNeverFiltered() {
        assertTrue(GeckoPopupPolicy.isChallenge("https://site.example/page?__cf_chl_rt_tk=abc"))
        assertTrue(GeckoPopupPolicy.isChallenge("https://site.example/cdn-cgi/challenge-platform/h/b"))
        assertTrue(GeckoPopupPolicy.isChallenge("https://challenges.cloudflare.com/turnstile/v0/api.js"))
        assertFalse(GeckoPopupPolicy.isChallenge("https://ads.example/pop?id=1"))
    }
}
