package com.example.connections

import com.hierynomus.security.bc.BCSecurityProvider
import org.junit.Assert.assertEquals
import org.junit.Test

/** SMBJ signs in to network folders with Bouncy Castle, which HiOne keeps newer than SMBJ asks for. */
class NetworkFolderEncryptionTest {
    private val provider = BCSecurityProvider()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    @Test fun signInDigestsMatchPublishedValues() {
        fun digest(name: String) = provider.getDigest(name).apply { update("abc".toByteArray()) }.digest().hex()
        assertEquals("a448017aaf21d8525fc10ae87aa6729d", digest("MD4"))
        assertEquals("900150983cd24fb0d6963f7d28e17f72", digest("MD5"))
    }

    @Test fun messageSigningStillWorks() {
        fun sign(name: String) = provider.getMac(name).apply { init(ByteArray(16)); update("abc".toByteArray()) }.doFinal().hex()
        assertEquals("fd7adb152c05ef80dccf50a1fa4c05d5a3ec6da95575fc312ae7c5d091836351", sign("HmacSHA256"))
        assertEquals("36539e108b28e049c6c076f613e52fd6", sign("AesCmac"))
    }

    @Test fun encryptedFoldersHaveTheirCiphers() {
        listOf("AES/CCM/NoPadding", "AES/GCM/NoPadding").forEach { provider.getAEADBlockCipher(it) }
    }
}
