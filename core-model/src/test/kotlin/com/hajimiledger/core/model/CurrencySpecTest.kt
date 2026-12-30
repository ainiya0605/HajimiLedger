package com.hajimiledger.core.model

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CurrencySpecTest {

    @Test
    fun `formats positive, zero, and negative minor units cleanly`() {
        assertEquals("¥28.50", CurrencySpec.CNY.formatMinor(2850L))
        assertEquals("¥0.00", CurrencySpec.CNY.formatMinor(0L))
        assertEquals("-¥28.50", CurrencySpec.CNY.formatMinor(-2850L))
        assertEquals("$20.00", CurrencySpec.USD.formatMinor(2000L))
        assertEquals("¥1500", CurrencySpec.JPY.formatMinor(1500L))
        assertEquals("-¥1500", CurrencySpec.JPY.formatMinor(-1500L))
        assertEquals("28.50", CurrencySpec.CNY.formatMinor(2850L, includeSymbol = false))
    }

    @Test
    fun `parses valid major amounts into exact minor units`() {
        assertEquals(2850L, CurrencySpec.CNY.parseMajorToMinor("28.50"))
        assertEquals(2850L, CurrencySpec.CNY.parseMajorToMinor("28.5"))
        assertEquals(123456L, CurrencySpec.USD.parseMajorToMinor("1,234.56"))
        assertEquals(1500L, CurrencySpec.JPY.parseMajorToMinor("1,500"))
        assertEquals(-500L, CurrencySpec.CNY.parseMajorToMinor("-5.00", requirePositive = false))
    }

    @Test(expected = InvalidMoneyAmountException::class)
    fun `rejects fractional digits for zero-decimal JPY`() {
        CurrencySpec.JPY.parseMajorToMinor("1500.5")
    }

    @Test(expected = InvalidMoneyAmountException::class)
    fun `rejects scientific notation`() {
        CurrencySpec.USD.parseMajorToMinor("1e2")
    }

    @Test(expected = InvalidMoneyAmountException::class)
    fun `rejects malformed thousand separators`() {
        CurrencySpec.USD.parseMajorToMinor("1,,234.56")
    }

    @Test(expected = InvalidMoneyAmountException::class)
    fun `rejects misgrouped thousand separators`() {
        CurrencySpec.USD.parseMajorToMinor("1,23.45")
    }

    @Test
    fun `formats Long MIN_VALUE without negation overflow`() {
        assertEquals("-¥92233720368547758.08", CurrencySpec.CNY.formatMinor(Long.MIN_VALUE))
    }

    @Test(expected = UnsupportedCurrencyException::class)
    fun `throws UnsupportedCurrencyException for unknown code`() {
        CurrencySpec.of("ZZZ")
    }

    @Test
    fun `looks up currency code case-insensitively`() {
        assertEquals(CurrencySpec.USD, CurrencySpec.of(" usd "))
        assertEquals(CurrencySpec.JPY, CurrencySpec.of("jpy"))
    }

    @Test(expected = UnsupportedCurrencyException::class)
    fun `rejects non-alphabetic currency code`() {
        CurrencySpec.of("123")
    }

    @Test(expected = UnsupportedCurrencyException::class)
    fun `rejects alphanumeric invalid currency code`() {
        CurrencySpec.of("US1")
    }

    @Test
    fun `findOrNull returns null for non-letter or unknown codes`() {
        assertNull(CurrencySpec.findOrNull("123"))
        assertNull(CurrencySpec.findOrNull(""))
        assertNull(CurrencySpec.findOrNull("ZZZ"))
    }

    @Test
    fun `CurrencySpec is closed with no public constructors or copy method and canonical fractionDigits`() {
        assertTrue(CurrencySpec::class.java.isEnum)
        assertTrue(CurrencySpec::class.java.declaredConstructors.none { Modifier.isPublic(it.modifiers) })
        assertTrue(CurrencySpec::class.java.declaredMethods.none { it.name == "copy" })

        assertEquals(2, CurrencySpec.CNY.fractionDigits)
        assertEquals(2, CurrencySpec.USD.fractionDigits)
        assertEquals(2, CurrencySpec.EUR.fractionDigits)
        assertEquals(2, CurrencySpec.HKD.fractionDigits)
        assertEquals(2, CurrencySpec.GBP.fractionDigits)
        assertEquals(2, CurrencySpec.SGD.fractionDigits)
        assertEquals(0, CurrencySpec.JPY.fractionDigits)
        assertEquals(0, CurrencySpec.KRW.fractionDigits)
    }
}
