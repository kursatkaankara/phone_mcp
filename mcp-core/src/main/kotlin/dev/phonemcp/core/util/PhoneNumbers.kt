package dev.phonemcp.core.util

import kotlin.math.min

/** Helpers for comparing phone numbers and sender ids written in different formats. */
object PhoneNumbers {
    private val PHONE_LIKE = Regex("""^\+?[\d\s\-().]+$""")

    fun digits(text: String): String = text.filter { it.isDigit() }

    /** True for things like `+90 555 111 22 33`, `0555-111-2233` or short codes like `3434`. */
    fun looksLikePhoneNumber(text: String): Boolean {
        val trimmed = text.trim()
        return PHONE_LIKE.matches(trimmed) && digits(trimmed).length >= 3
    }

    /**
     * Loose equality: numbers match when their trailing digits agree (`+905551112233` ==
     * `05551112233` == `555 111 22 33`). Alphanumeric sender ids (e.g. `AKBANK`) compare
     * case and accent insensitively.
     */
    fun matches(a: String, b: String): Boolean {
        val aIsNumber = looksLikePhoneNumber(a)
        val bIsNumber = looksLikePhoneNumber(b)
        if (aIsNumber && bIsNumber) {
            val da = digits(a)
            val db = digits(b)
            if (da.length >= 7 && db.length >= 7) {
                val n = min(10, min(da.length, db.length))
                return da.takeLast(n) == db.takeLast(n)
            }
            return da == db
        }
        if (aIsNumber != bIsNumber) return false
        return TextMatching.normalize(a) == TextMatching.normalize(b)
    }

    /** Partial match used for searching: digits contained in the number, or text contained in the sender id. */
    fun partialMatch(address: String, query: String): Boolean {
        if (looksLikePhoneNumber(query)) {
            val q = digits(query).trimStart('0')
            return q.isNotEmpty() && digits(address).contains(q)
        }
        return TextMatching.contains(address, query)
    }
}
