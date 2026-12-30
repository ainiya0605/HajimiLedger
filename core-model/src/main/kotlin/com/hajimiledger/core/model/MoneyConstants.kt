package com.hajimiledger.core.model

object MoneyConstants {
    const val BASE_CURRENCY_CODE: String = "CNY"
    const val BASE_FRACTION_DIGITS: Int = 2
    const val RATE_SCALE_DECIMALS: Int = 6
    const val RATE_SCALE_MICROS: Long = 1_000_000L

    /**
     * Single-transaction safety ceiling: 1 trillion major units in 2-decimal minor units (1e14).
     * Also guarantees integer tolerance checks (e.g. diff * 100) never overflow Long.MAX_VALUE.
     */
    const val MAX_AMOUNT_MINOR: Long = 100_000_000_000_000L

    const val CROSS_CURRENCY_TOLERANCE_PERCENT: Long = 5L
    const val TINY_FOREIGN_MAX_BASE_MINOR: Long = 5L
}
