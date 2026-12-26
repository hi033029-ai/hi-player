package com.example.billing

import android.content.Context
import android.util.Base64
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import com.example.BuildConfig
import com.example.ui.components.privacyPolicyText
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayPurchaseProofTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val play: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val licenseKey = Base64.encodeToString(play.public.encoded, Base64.NO_WRAP)
    private val purchase = """{"orderId":"GPA.1","productId":"hione_premium","purchaseState":0,"purchaseToken":"t"}"""

    private fun sign(json: String, pair: KeyPair = play): String = Signature.getInstance("SHA1withRSA").run {
        initSign(pair.private)
        update(json.toByteArray())
        Base64.encodeToString(sign(), Base64.NO_WRAP)
    }

    @Test fun purchaseSignedByGooglePlayIsAccepted() {
        assertTrue(PlayPurchaseProof.isFromGooglePlay(purchase, sign(purchase), licenseKey))
    }

    @Test fun fakedOrChangedPurchasesAreRefused() {
        val someoneElse = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertFalse(PlayPurchaseProof.isFromGooglePlay(purchase, sign(purchase, someoneElse), licenseKey))
        assertFalse(PlayPurchaseProof.isFromGooglePlay(purchase.replace("GPA.1", "GPA.2"), sign(purchase), licenseKey))
        assertFalse(PlayPurchaseProof.isFromGooglePlay(purchase, "", licenseKey))
        assertFalse(PlayPurchaseProof.isFromGooglePlay(purchase, "not a signature", licenseKey))
        assertFalse(PlayPurchaseProof.isFromGooglePlay(purchase, sign(purchase), "not a key"))
        assertFalse(PlayPurchaseProof.isFromGooglePlay(purchase, sign(purchase), ""))
    }

    @Test fun testUnlockIsOffUnlessTheBuildAsksForIt() {
        assertFalse(BuildConfig.PREMIUM_OPEN_FOR_TESTING)
        assertFalse(PremiumStore.OPEN_FOR_TESTING)
    }

    @Test fun manageOpensThisAppsPlanInGooglePlay() {
        assertEquals(
            "https://play.google.com/store/account/subscriptions?sku=hione_premium_monthly&package=${context.packageName}",
            PremiumStore.manageSubscriptionUrl(context, PremiumStore.Plan.MONTHLY),
        )
    }

    @Test fun privacyPolicyInsideTheAppReadsAsPlainText() {
        val file = context.assets.open("privacy_policy.md").bufferedReader().use { it.readText() }
        val policy = privacyPolicyText(file)
        assertTrue(policy.text.startsWith("HiOne uses Android media permissions"))
        assertTrue(policy.text.contains("HiOne support (hi033029@gmail.com)"))
        assertFalse(policy.text.contains("**") || policy.text.contains("](") || policy.text.contains("mailto:"))
        assertTrue(policy.spanStyles.any { it.item.fontWeight == FontWeight.SemiBold && policy.text.substring(it.start, it.end) == "Delete account" })
    }
}
