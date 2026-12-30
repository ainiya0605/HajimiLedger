package com.hajimiledger.core.model

import java.math.BigDecimal

/**
 * Centralized, closed registry of supported ISO 4217 currencies.
 * Modeled as an enum so callers cannot construct forged specs with invalid codes or fractionDigits.
 */
enum class CurrencySpec(
    val code: String,
    val symbol: String,
    val displayName: String,
    val fractionDigits: Int
) {
    CNY("CNY", "¥", "人民币", 2),
    USD("USD", "$", "美元", 2),
    EUR("EUR", "€", "欧元", 2),
    HKD("HKD", "HK$", "港币", 2),
    GBP("GBP", "£", "英镑", 2),
    SGD("SGD", "S$", "新加坡元", 2),
    JPY("JPY", "¥", "日元", 0),
    KRW("KRW", "₩", "韩元", 0);

    init {
        require(code.length == 3 && code.all { it in 'A'..'Z' } && code == name) {
            "Currency code must be 3 ASCII uppercase ISO 4217 letters matching enum name: $code"
        }
        require(fractionDigits in 0..4) {
            "Unsupported fractionDigits $fractionDigits for $code"
        }
    }

    /**
     * Formats integer minor units into a display string without using Float/Double.
     * Negative values place the minus sign before the currency symbol (e.g. "-¥28.50").
     */
    fun formatMinor(amountMinor: Long, includeSymbol: Boolean = true): String {
        val isNegative = amountMinor < 0L
        val absMajor = BigDecimal.valueOf(amountMinor).abs().movePointLeft(fractionDigits)
        val formattedNumber = absMajor.toPlainString()
        val prefix = buildString {
            if (isNegative) append('-')
            if (includeSymbol) append(symbol)
        }
        return prefix + formattedNumber
    }

    /**
     * Parses a plain decimal string (e.g. "28.50", "1,500") into exact minor units.
     * Rejects scientific notation, malformed thousand separators, excess fractional precision,
     * non-positive values (by default), and overflows.
     */
    fun parseMajorToMinor(rawText: String, requirePositive: Boolean = true): Long {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty() ||
            (!PLAIN_DECIMAL_REGEX.matches(trimmed) && !GROUPED_DECIMAL_REGEX.matches(trimmed))
        ) {
            throw InvalidMoneyAmountException("Invalid monetary amount format: '$rawText'")
        }
        val cleaned = trimmed.replace(",", "")
        val decimal = try {
            BigDecimal(cleaned)
        } catch (e: NumberFormatException) {
            throw InvalidMoneyAmountException("Unable to parse monetary amount: '$rawText'", e)
        }
        val normalized = decimal.stripTrailingZeros()
        val effectiveScale = normalized.scale().coerceAtLeast(0)
        if (effectiveScale > fractionDigits) {
            throw InvalidMoneyAmountException(
                "Amount '$rawText' exceeds $fractionDigits decimal places for $code"
            )
        }
        val minor = try {
            decimal.movePointRight(fractionDigits).longValueExact()
        } catch (e: ArithmeticException) {
            throw MoneyOverflowException("Amount '$rawText' overflows Long minor units", e)
        }
        if (requirePositive && minor <= 0L) {
            throw InvalidMoneyAmountException("Amount must be strictly positive, got '$rawText'")
        }
        if (minor < -MoneyConstants.MAX_AMOUNT_MINOR || minor > MoneyConstants.MAX_AMOUNT_MINOR) {
            throw MoneyOverflowException("Amount '$rawText' exceeds MAX_AMOUNT_MINOR")
        }
        return minor
    }

    companion object {
        private val PLAIN_DECIMAL_REGEX = Regex("^-?\\d+(\\.\\d+)?$")
        private val GROUPED_DECIMAL_REGEX = Regex("^-?\\d{1,3}(,\\d{3})+(\\.\\d+)?$")
        private val ISO_ALPHA3_REGEX = Regex("^[A-Z]{3}$")

        val supportedCurrencies: List<CurrencySpec> = entries.toList()

        private val byCode: Map<String, CurrencySpec> = supportedCurrencies.associateBy { it.code }

        fun of(code: String): CurrencySpec {
            val normalized = code.trim().uppercase()
            if (!ISO_ALPHA3_REGEX.matches(normalized)) {
                throw UnsupportedCurrencyException(code)
            }
            return byCode[normalized] ?: throw UnsupportedCurrencyException(code)
        }

        fun findOrNull(code: String): CurrencySpec? {
            val normalized = code.trim().uppercase()
            if (!ISO_ALPHA3_REGEX.matches(normalized)) return null
            return byCode[normalized]
        }
    }
}
