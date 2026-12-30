package com.hajimiledger.app.data

class MissingExchangeRateException(
    val currencyCode: String
) : IllegalStateException("Missing reference exchange rate to CNY for currency: $currencyCode")

class EntityNotFoundException(
    message: String
) : IllegalArgumentException(message)

class InvalidLedgerOperationException(
    message: String
) : IllegalArgumentException(message)
