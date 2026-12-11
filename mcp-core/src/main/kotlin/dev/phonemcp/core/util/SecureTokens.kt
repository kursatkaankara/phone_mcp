package dev.phonemcp.core.util

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

object SecureTokens {
    private val random = SecureRandom()

    /** URL-safe random token (24 bytes = 192 bits by default). */
    fun generate(bytes: Int = 24): String {
        val buffer = ByteArray(bytes).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer)
    }

    fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))
}
