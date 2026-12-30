package com.hajimiledger.core.model

class MoneyOverflowException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

class InvalidExchangeRateException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

class InvalidMoneyAmountException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

class UnsupportedCurrencyException(
    val currencyCode: String
) : IllegalArgumentException("Unsupported currency code: $currencyCode")
