package com.hajimiledger.app.data

/**
 * Masks sensitive numeric identifiers before persisting raw text to local capture_logs (SPEC.md §6.2):
 * - 12+ consecutive digits (bank card numbers / account IDs) -> first4 + "****" + last4
 * - 11-digit mainland China mobile numbers (1[3-9]xxxxxxxxx) -> first3 + "****" + last4
 */
object LogSanitizer {
    private val LONG_DIGITS_REGEX = Regex("(?<!\\d)\\d{12,}(?!\\d)")
    private val CN_MOBILE_REGEX = Regex("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)")

    fun sanitize(text: String): String {
        if (text.length < 11) return text
        val maskedCards = LONG_DIGITS_REGEX.replace(text) { match ->
            val digits = match.value
            "${digits.take(4)}****${digits.takeLast(4)}"
        }
        return CN_MOBILE_REGEX.replace(maskedCards) { match ->
            "${match.groupValues[1]}****${match.groupValues[3]}"
        }
    }
}
