package com.hajimiledger.app.data

/**
 * Masks sensitive numeric identifiers before persisting raw text to local capture_logs (SPEC.md §6.2):
 * - 12+ consecutive digits (bank card numbers / account IDs) -> first4 + "****" + last4
 * - 11-digit mainland China mobile numbers (1[3-9]xxxxxxxxx) -> first3 + "****" + last4
 */
object LogSanitizer {
    private val LONG_DIGITS_REGEX = Regex("(?<!\\d)\\d{12,}(?!\\d)")
    private val CN_MOBILE_REGEX = Regex("(?<!\\d)(1[3-9]\\d)(\\d{4})(\\d{4})(?!\\d)")
    private val DELIVERY_ADDRESS_REGEX = Regex("(收货地址(?:为|\\s*[:：])|配送地址(?:为|\\s*[:：])|地址\\s*[:：])[^。|；;\\n]+")
    private val RECIPIENT_FULL_NAME_REGEX = Regex("(收款方全称\\s*(?:[:：]|\\|)?\\s*)([^|\\n]+?)(\\s*(?=\\||$|\\n))")

    fun sanitize(text: String): String {
        if (text.length < 4) return text
        var masked = LONG_DIGITS_REGEX.replace(text) { match ->
            val digits = match.value
            "${digits.take(4)}****${digits.takeLast(4)}"
        }
        masked = CN_MOBILE_REGEX.replace(masked) { match ->
            "${match.groupValues[1]}****${match.groupValues[3]}"
        }
        masked = DELIVERY_ADDRESS_REGEX.replace(masked) { match ->
            "${match.groupValues[1]}[已脱敏]"
        }
        masked = RECIPIENT_FULL_NAME_REGEX.replace(masked) { match ->
            "${match.groupValues[1]}[已脱敏]${match.groupValues[3]}"
        }
        return masked
    }
}
