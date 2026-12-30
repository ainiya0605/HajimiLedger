package com.hajimiledger.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrencyConverterTest {

    @Test
    fun `USD forward and reverse conversion matches SPEC example`() {
        val booked = CurrencyConverter.convertToBaseMinor(
            originalAmountMinor = 2000L, // $20.00
            originalCurrency = CurrencySpec.USD,
            exchangeRateMicros = 7_250_000L
        )
        assertEquals(14_500L, booked) // ¥145.00

        val derivedRate = CurrencyConverter.deriveExchangeRateMicros(
            originalAmountMinor = 2000L,
            originalCurrency = CurrencySpec.USD,
            bookedBaseMinor = 14_560L // ¥145.60 bank confirmed
        )
        assertEquals(7_280_000L, derivedRate)
    }

    @Test
    fun `JPY zero-fraction forward and reverse HALF_UP conversion matches SPEC example`() {
        val booked = CurrencyConverter.convertToBaseMinor(
            originalAmountMinor = 1500L, // ¥1500 JPY
            originalCurrency = CurrencySpec.JPY,
            exchangeRateMicros = 48_500L // 0.048500
        )
        assertEquals(7_275L, booked) // ¥72.75

        val derivedRate = CurrencyConverter.deriveExchangeRateMicros(
            originalAmountMinor = 1500L,
            originalCurrency = CurrencySpec.JPY,
            bookedBaseMinor = 7_300L // ¥73.00 -> 48666.666... -> 48667
        )
        assertEquals(48_667L, derivedRate)
    }

    @Test
    fun `tiny foreign amounts round HALF_UP including zero-cent KRW`() {
        assertEquals(
            5L, // 4.85 -> 5 cents
            CurrencyConverter.convertToBaseMinor(1L, CurrencySpec.JPY, 48_500L)
        )
        assertEquals(
            7L, // 7.25 -> 7 cents
            CurrencyConverter.convertToBaseMinor(1L, CurrencySpec.USD, 7_250_000L)
        )
        assertEquals(
            0L, // 0.49 -> 0 cents, preserved without artificial ceiling
            CurrencyConverter.convertToBaseMinor(1L, CurrencySpec.KRW, 4_900L)
        )
    }

    @Test
    fun `tri-currency USD to HKD and USD to JPY match SPEC examples`() {
        val hkdMinor = CurrencyConverter.convertCrossCurrencyMinor(
            originalAmountMinor = 2000L, // $20.00
            originalCurrency = CurrencySpec.USD,
            origToBaseRateMicros = 7_250_000L,
            targetCurrency = CurrencySpec.HKD,
            targetToBaseRateMicros = 930_000L
        )
        assertEquals(15_591L, hkdMinor) // HK$155.91

        val jpyMinor = CurrencyConverter.convertCrossCurrencyMinor(
            originalAmountMinor = 1000L, // $10.00
            originalCurrency = CurrencySpec.USD,
            origToBaseRateMicros = 7_250_000L,
            targetCurrency = CurrencySpec.JPY,
            targetToBaseRateMicros = 48_500L
        )
        assertEquals(1_495L, jpyMinor) // ¥1495 JPY
    }

    @Test
    fun `tri-currency tiny amount rounds to zero without error`() {
        val tinyJpy = CurrencyConverter.convertCrossCurrencyMinor(
            originalAmountMinor = 1L, // 1 KRW
            originalCurrency = CurrencySpec.KRW,
            origToBaseRateMicros = 4_900L,
            targetCurrency = CurrencySpec.JPY,
            targetToBaseRateMicros = 48_500L
        )
        assertEquals(0L, tinyJpy)
    }

    @Test(expected = MoneyOverflowException::class)
    fun `Long MAX_VALUE input is rejected with MoneyOverflowException`() {
        CurrencyConverter.convertToBaseMinor(Long.MAX_VALUE, CurrencySpec.USD, 7_250_000L)
    }

    @Test(expected = MoneyOverflowException::class)
    fun `forward conversion exceeding MAX_AMOUNT_MINOR throws MoneyOverflowException`() {
        CurrencyConverter.convertToBaseMinor(
            originalAmountMinor = MoneyConstants.MAX_AMOUNT_MINOR,
            originalCurrency = CurrencySpec.USD,
            exchangeRateMicros = 7_250_000L
        )
    }

    @Test(expected = MoneyOverflowException::class)
    fun `tri-currency conversion exceeding MAX_AMOUNT_MINOR throws MoneyOverflowException`() {
        CurrencyConverter.convertCrossCurrencyMinor(
            originalAmountMinor = MoneyConstants.MAX_AMOUNT_MINOR,
            originalCurrency = CurrencySpec.USD,
            origToBaseRateMicros = 7_250_000L,
            targetCurrency = CurrencySpec.JPY,
            targetToBaseRateMicros = 48_500L
        )
    }

    @Test(expected = InvalidMoneyAmountException::class)
    fun `zero original amount is rejected`() {
        CurrencyConverter.convertToBaseMinor(0L, CurrencySpec.CNY, MoneyConstants.RATE_SCALE_MICROS)
    }

    @Test(expected = InvalidExchangeRateException::class)
    fun `non-positive exchange rate is rejected`() {
        CurrencyConverter.convertToBaseMinor(100L, CurrencySpec.USD, 0L)
    }

    @Test(expected = InvalidExchangeRateException::class)
    fun `tri-currency non-positive target rate is rejected`() {
        CurrencyConverter.convertCrossCurrencyMinor(
            originalAmountMinor = 1000L,
            originalCurrency = CurrencySpec.USD,
            origToBaseRateMicros = 7_250_000L,
            targetCurrency = CurrencySpec.HKD,
            targetToBaseRateMicros = -100L
        )
    }

    @Test(expected = InvalidExchangeRateException::class)
    fun `derived rate rounding down to zero is rejected`() {
        CurrencyConverter.deriveExchangeRateMicros(
            originalAmountMinor = MoneyConstants.MAX_AMOUNT_MINOR,
            originalCurrency = CurrencySpec.JPY,
            bookedBaseMinor = 1L
        )
    }

    @Test(expected = InvalidExchangeRateException::class)
    fun `derived rate overflowing Long is rejected`() {
        CurrencyConverter.deriveExchangeRateMicros(
            originalAmountMinor = 1L,
            originalCurrency = CurrencySpec.USD,
            bookedBaseMinor = MoneyConstants.MAX_AMOUNT_MINOR
        )
    }

    @Test(expected = InvalidExchangeRateException::class)
    fun `base currency with non-unit exchange rate is rejected`() {
        CurrencyConverter.convertToBaseMinor(1000L, CurrencySpec.CNY, 2_000_000L)
    }

    @Test
    fun `cross currency tolerance uses bank confirmed denominator accurately`() {
        // Bank confirmed 100.00 CNY (10000); 5% tolerance => [9500, 10500]
        assertTrue(CurrencyConverter.isWithinCrossCurrencyTolerance(9_500L, 10_000L))
        assertTrue(CurrencyConverter.isWithinCrossCurrencyTolerance(10_500L, 10_000L))
        assertFalse(CurrencyConverter.isWithinCrossCurrencyTolerance(9_499L, 10_000L))
        assertFalse(CurrencyConverter.isWithinCrossCurrencyTolerance(10_501L, 10_000L))

        // Tiny foreign zero-estimate edge case (E == 0 and B <= 5)
        assertTrue(CurrencyConverter.isWithinCrossCurrencyTolerance(0L, 5L))
        assertFalse(CurrencyConverter.isWithinCrossCurrencyTolerance(0L, 6L))

        // Large amounts near MAX_AMOUNT_MINOR do not overflow Long
        val nearMax = MoneyConstants.MAX_AMOUNT_MINOR
        assertTrue(CurrencyConverter.isWithinCrossCurrencyTolerance(nearMax, nearMax))
    }
}
