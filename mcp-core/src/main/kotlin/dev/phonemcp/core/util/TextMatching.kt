package dev.phonemcp.core.util

import java.text.Normalizer
import java.util.Locale

/**
 * Case and accent insensitive matching. Folds Turkish characters (ç→c, ğ→g, ı/İ→i, ö→o, ş→s, ü→u)
 * so "sifre" finds "Şifreniz", which matters for SMS that are often typed without diacritics.
 */
object TextMatching {
    private val COMBINING_MARKS = Regex("\\p{Mn}+")
    private val WHITESPACE = Regex("\\s+")

    fun normalize(text: String): String {
        val lower = text.lowercase(Locale.ROOT).replace('ı', 'i')
        val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
        return COMBINING_MARKS.replace(decomposed, "").replace(WHITESPACE, " ").trim()
    }

    fun contains(haystack: String, needle: String): Boolean = normalize(haystack).contains(normalize(needle))

    /** Like [contains] but [normalizedNeedle] was already passed through [normalize]. */
    fun containsNormalized(haystack: String, normalizedNeedle: String): Boolean =
        normalize(haystack).contains(normalizedNeedle)
}
