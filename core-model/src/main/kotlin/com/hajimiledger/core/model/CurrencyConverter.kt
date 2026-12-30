package com.hajimiledger.core.model

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Exact integer + BigDecimal currency converter strictly implementing docs/SPEC.md §3.1, §3.2, and §4.4.2.
 * Never uses Float or Double.
 */
object CurrencyConverter {

    /**
     * Converts [originalAmountMinor] in [originalCurrency] into base currency (CNY) minor units
     * using [exchangeRateMicros] (1 major unit of originalCurrency = exchangeRateMicros / 1e6 CNY).
     */
    fun convertToBaseMinor(
        originalAmountMinor: Long,
        originalCurrency: CurrencySpec,
        exchangeRateMicros: Long
    ): Long {
        validatePositiveAmount(originalAmountMinor, "originalAmountMinor")
        validatePositiveRate(exchangeRateMicros, "exchangeRateMicros")

        if (originalCurrency.code == MoneyConstants.BASE_CURRENCY_CODE) {
            if (exchangeRateMicros != MoneyConstants.RATE_SCALE_MICROS) {
                throw InvalidExchangeRateException(
                    "Base currency ${MoneyConstants.BASE_CURRENCY_CODE} requires rate " +
                        "${MoneyConstants.RATE_SCALE_MICROS}, got $exchangeRateMicros"
                )
            }
            return originalAmountMinor
        }

        val majorOrig = BigDecimal.valueOf(originalAmountMinor)
            .movePointLeft(originalCurrency.fractionDigits)
        val rate = BigDecimal.valueOf(exchangeRateMicros)
            .movePointLeft(MoneyConstants.RATE_SCALE_DECIMALS)
        val baseMinor = try {
            majorOrig
                .multiply(rate)
                .movePointRight(MoneyConstants.BASE_FRACTION_DIGITS)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact()
        } catch (e: ArithmeticException) {
            throw MoneyOverflowException(
                "Base currency conversion overflowed Long for $originalAmountMinor ${originalCurrency.code}",
                e
            )
        }

        if (baseMinor < 0L || baseMinor > MoneyConstants.MAX_AMOUNT_MINOR) {
            throw MoneyOverflowException(
                "Converted base amount $baseMinor exceeds MAX_AMOUNT_MINOR (${MoneyConstants.MAX_AMOUNT_MINOR})"
            )
        }
        return baseMinor
    }

    /**
     * Derives exchangeRateMicros from bank-confirmed base currency amount [bookedBaseMinor]
     * and [originalAmountMinor] in [originalCurrency].
     */
    fun deriveExchangeRateMicros(
        originalAmountMinor: Long,
        originalCurrency: CurrencySpec,
        bookedBaseMinor: Long
    ): Long {
        validatePositiveAmount(originalAmountMinor, "originalAmountMinor")
        validatePositiveAmount(bookedBaseMinor, "bookedBaseMinor")

        if (originalCurrency.code == MoneyConstants.BASE_CURRENCY_CODE) {
            if (bookedBaseMinor != originalAmountMinor) {
                throw InvalidExchangeRateException(
                    "Same-currency base booking must match original amount: " +
                        "original=$originalAmountMinor, booked=$bookedBaseMinor"
                )
            }
            return MoneyConstants.RATE_SCALE_MICROS
        }

        val majorBase = BigDecimal.valueOf(bookedBaseMinor)
            .movePointLeft(MoneyConstants.BASE_FRACTION_DIGITS)
        val majorOrig = BigDecimal.valueOf(originalAmountMinor)
            .movePointLeft(originalCurrency.fractionDigits)

        val derivedRate = try {
            majorBase
                .movePointRight(MoneyConstants.RATE_SCALE_DECIMALS)
                .divide(majorOrig, 0, RoundingMode.HALF_UP)
                .longValueExact()
        } catch (e: ArithmeticException) {
            throw InvalidExchangeRateException(
                "Derived exchange rate overflowed Long for $bookedBaseMinor / $originalAmountMinor",
                e
            )
        }

        if (derivedRate <= 0L) {
            throw InvalidExchangeRateException(
                "Derived exchange rate must be strictly positive, got $derivedRate"
            )
        }
        return derivedRate
    }

    /**
     * Single-step exact cross-currency conversion (e.g. USD -> HKD or USD -> JPY) via CNY reference rates:
     * accountDeltaMinor = (majorOrig * origToBaseRateMicros * 10^d_target) / targetToBaseRateMicros
     * rounded with HALF_UP and checked via longValueExact() and MAX_AMOUNT_MINOR.
     */
    fun convertCrossCurrencyMinor(
        originalAmountMinor: Long,
        originalCurrency: CurrencySpec,
        origToBaseRateMicros: Long,
        targetCurrency: CurrencySpec,
        targetToBaseRateMicros: Long
    ): Long {
        validatePositiveAmount(originalAmountMinor, "originalAmountMinor")
        validatePositiveRate(origToBaseRateMicros, "origToBaseRateMicros")
        validatePositiveRate(targetToBaseRateMicros, "targetToBaseRateMicros")

        if (originalCurrency.code == MoneyConstants.BASE_CURRENCY_CODE &&
            origToBaseRateMicros != MoneyConstants.RATE_SCALE_MICROS
        ) {
            throw InvalidExchangeRateException("Base currency rate must be ${MoneyConstants.RATE_SCALE_MICROS}")
        }
        if (targetCurrency.code == MoneyConstants.BASE_CURRENCY_CODE &&
            targetToBaseRateMicros != MoneyConstants.RATE_SCALE_MICROS
        ) {
            throw InvalidExchangeRateException("Base currency rate must be ${MoneyConstants.RATE_SCALE_MICROS}")
        }

        if (originalCurrency.code == targetCurrency.code) {
            if (origToBaseRateMicros != targetToBaseRateMicros) {
                throw InvalidExchangeRateException(
                    "Mismatched rates for identical currency ${originalCurrency.code}: " +
                        "$origToBaseRateMicros vs $targetToBaseRateMicros"
                )
            }
            return originalAmountMinor
        }

        if (targetCurrency.code == MoneyConstants.BASE_CURRENCY_CODE) {
            return convertToBaseMinor(originalAmountMinor, originalCurrency, origToBaseRateMicros)
        }

        val majorOrig = BigDecimal.valueOf(originalAmountMinor)
            .movePointLeft(originalCurrency.fractionDigits)
        val numerator = majorOrig
            .multiply(BigDecimal.valueOf(origToBaseRateMicros))
            .movePointRight(targetCurrency.fractionDigits)

        val converted = try {
            numerator
                .divide(BigDecimal.valueOf(targetToBaseRateMicros), 0, RoundingMode.HALF_UP)
                .longValueExact()
        } catch (e: ArithmeticException) {
            throw MoneyOverflowException(
                "Cross-currency conversion overflowed Long for " +
                    "$originalAmountMinor ${originalCurrency.code} -> ${targetCurrency.code}",
                e
            )
        }

        if (converted < 0L || converted > MoneyConstants.MAX_AMOUNT_MINOR) {
            throw MoneyOverflowException(
                "Cross-currency converted amount $converted exceeds MAX_AMOUNT_MINOR (${MoneyConstants.MAX_AMOUNT_MINOR})"
            )
        }
        return converted
    }

    /**
     * Exact integer cross-currency matching tolerance check (docs/SPEC.md §4.4.2):
     * |E - B| * 100 <= B * 5, with special handling for tiny foreign estimates (E == 0 and B <= 5).
     */
    fun isWithinCrossCurrencyTolerance(
        estimatedBaseMinor: Long,
        bankConfirmedBaseMinor: Long
    ): Boolean {
        if (estimatedBaseMinor < 0L) {
            throw InvalidMoneyAmountException("estimatedBaseMinor cannot be negative: $estimatedBaseMinor")
        }
        if (estimatedBaseMinor > MoneyConstants.MAX_AMOUNT_MINOR) {
            throw MoneyOverflowException("estimatedBaseMinor exceeds MAX_AMOUNT_MINOR: $estimatedBaseMinor")
        }
        validatePositiveAmount(bankConfirmedBaseMinor, "bankConfirmedBaseMinor")

        if (estimatedBaseMinor == 0L && bankConfirmedBaseMinor <= MoneyConstants.TINY_FOREIGN_MAX_BASE_MINOR) {
            return true
        }
        val diff = kotlin.math.abs(estimatedBaseMinor - bankConfirmedBaseMinor)
        return diff * 100L <= bankConfirmedBaseMinor * MoneyConstants.CROSS_CURRENCY_TOLERANCE_PERCENT
    }

    private fun validatePositiveAmount(amountMinor: Long, fieldName: String) {
        if (amountMinor <= 0L) {
            throw InvalidMoneyAmountException("$fieldName must be strictly positive, got $amountMinor")
        }
        if (amountMinor > MoneyConstants.MAX_AMOUNT_MINOR) {
            throw MoneyOverflowException(
                "$fieldName ($amountMinor) exceeds MAX_AMOUNT_MINOR (${MoneyConstants.MAX_AMOUNT_MINOR})"
            )
        }
    }

    private fun validatePositiveRate(rateMicros: Long, fieldName: String) {
        if (rateMicros <= 0L) {
            throw InvalidExchangeRateException("$fieldName must be strictly positive, got $rateMicros")
        }
    }
}
