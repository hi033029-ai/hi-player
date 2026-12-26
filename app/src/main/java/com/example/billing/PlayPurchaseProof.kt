package com.example.billing

import android.util.Base64
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Checks that a purchase really came from Google Play. Google signs each purchase with a key only
 * it holds, and Play Console shows the matching public key for this app. This stops apps that fake
 * a purchase on the phone. It can't stop a rebuilt copy of HiOne with this check taken out; only a
 * server could.
 */
internal object PlayPurchaseProof {
    fun isFromGooglePlay(purchaseJson: String, signature: String, licenseKey: String): Boolean {
        if (purchaseJson.isEmpty() || signature.isEmpty() || licenseKey.isEmpty()) return false
        return runCatching {
            val key = KeyFactory.getInstance("RSA")
                .generatePublic(X509EncodedKeySpec(Base64.decode(licenseKey, Base64.DEFAULT)))
            Signature.getInstance("SHA1withRSA").run {
                initVerify(key)
                update(purchaseJson.toByteArray())
                verify(Base64.decode(signature, Base64.DEFAULT))
            }
        }.getOrDefault(false)
    }
}
