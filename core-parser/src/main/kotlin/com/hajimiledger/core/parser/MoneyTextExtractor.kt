package com.hajimiledger.core.parser

import com.hajimiledger.core.model.CurrencySpec

data class ExtractedMoney(
    val amountMinor: Long,
    val currency: CurrencySpec
)

/**
 * Exact, zero-float monetary text extractor for Chinese and foreign payment notifications.
 * Strips balance clauses (e.g. "余额1234.56元") and prioritizes confirmed payment amounts ("实付")
 * over coupon/discount figures.
 */
object MoneyTextExtractor {

    private val BALANCE_CLAUSE_REGEX = Regex(
        "(?:当前|可用|账户|活期|卡内|剩余)?余额(?:为)?\\s*(?:人民币|RMB|CNY)?\\s*[¥￥]?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元?"
    )

    private val DISCOUNT_CLAUSE_REGEX = Regex(
        "(?:优惠券|立减金|红包|满减|已优惠|优惠|抵扣|立减)\\s*(?:抵扣|减免|优惠)?\\s*[¥￥]?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元?"
    )

    private val BANK_CONFIRMED_CNY_REGEX = Regex(
        "(?:折合人民币|入账人民币|实扣人民币|实际入账人民币|折算人民币|记账人民币)\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?"
    )

    private val EXPLICIT_ACCOUNT_CURRENCY_REGEX = Regex(
        "(?:入账|实际扣款|记账)\\s*(HKD|HK\\$|港币|USD|US\\$|美元|EUR|€|欧元|JPY|日元|GBP|£|英镑|SGD|S\\$|新币|KRW|韩元)\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE
    )

    private val ACTUAL_PAID_CNY_REGEX = Regex(
        "(?:实付|实际支付|实际付款|实扣|付款金额|支付金额|扣款金额|退款金额|收款金额|到账金额)\\s*[:：]?\\s*(?:人民币|RMB|CNY)?\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?"
    )

    private val FOREIGN_PREFIX_REGEX = Regex(
        "(?<![A-Za-z])(USD|US\\$|\\$|美元|EUR|€|欧元|HKD|HK\\$|港币|GBP|£|英镑|SGD|S\\$|新加坡元|新币|JPY|日元|KRW|₩|韩元)\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE
    )

    private val FOREIGN_SUFFIX_REGEX = Regex(
        "(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*(USD|美元|EUR|欧元|HKD|港币|GBP|英镑|SGD|新加坡元|新币|JPY|日元|KRW|韩元)(?![A-Za-z])",
        RegexOption.IGNORE_CASE
    )

    private val CNY_SYMBOL_REGEX = Regex(
        "(?:RMB|CNY|人民币)\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?|[¥￥]\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)|(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元"
    )

    private val JPY_SYMBOL_HINT_REGEX = Regex("JPY|日元", RegexOption.IGNORE_CASE)

    fun stripBalanceClauses(text: String): String = text.replace(BALANCE_CLAUSE_REGEX, " ")

    fun extractBankConfirmedCnyMinor(text: String): Long? {
        val cleaned = stripBalanceClauses(text)
        val match = BANK_CONFIRMED_CNY_REGEX.find(cleaned) ?: return null
        return parseSafe(CurrencySpec.CNY, match.groupValues[1])
    }

    fun extractExplicitAccountCharge(text: String): ExtractedMoney? {
        val cleaned = stripBalanceClauses(text)
        val match = EXPLICIT_ACCOUNT_CURRENCY_REGEX.find(cleaned) ?: return null
        val currency = mapCurrencyToken(match.groupValues[1]) ?: return null
        val minor = parseSafe(currency, match.groupValues[2]) ?: return null
        return ExtractedMoney(minor, currency)
    }

    fun extractForeignMoney(text: String): ExtractedMoney? {
        val cleaned = stripBalanceClauses(text)
            .replace(BANK_CONFIRMED_CNY_REGEX, " ")
            .replace(EXPLICIT_ACCOUNT_CURRENCY_REGEX, " ")

        FOREIGN_PREFIX_REGEX.find(cleaned)?.let { match ->
            val currency = mapCurrencyToken(match.groupValues[1])
            if (currency != null) {
                val minor = parseSafe(currency, match.groupValues[2])
                if (minor != null) return ExtractedMoney(minor, currency)
            }
        }
        FOREIGN_SUFFIX_REGEX.find(cleaned)?.let { match ->
            val currency = mapCurrencyToken(match.groupValues[2])
            if (currency != null) {
                val minor = parseSafe(currency, match.groupValues[1])
                if (minor != null) return ExtractedMoney(minor, currency)
            }
        }
        return null
    }

    fun extractPrimaryCnyMoney(text: String): ExtractedMoney? {
        val withoutBalance = stripBalanceClauses(text)
        // Priority 1: Explicit actual-paid amount (ignores coupon/discount amount)
        ACTUAL_PAID_CNY_REGEX.find(withoutBalance)?.let { match ->
            val minor = parseSafe(CurrencySpec.CNY, match.groupValues[1])
            if (minor != null) return ExtractedMoney(minor, CurrencySpec.CNY)
        }

        // Priority 2: Strip discount clauses, then extract CNY symbol/元 amount
        val cleaned = withoutBalance.replace(DISCOUNT_CLAUSE_REGEX, " ")
        val isJpyContext = JPY_SYMBOL_HINT_REGEX.containsMatchIn(cleaned)

        for (match in CNY_SYMBOL_REGEX.findAll(cleaned)) {
            val rawNum = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (rawNum.isEmpty()) continue
            val currency = if (match.groupValues[2].isNotEmpty() && isJpyContext) {
                CurrencySpec.JPY
            } else {
                CurrencySpec.CNY
            }
            val minor = parseSafe(currency, rawNum)
            if (minor != null) return ExtractedMoney(minor, currency)
        }
        return null
    }

    private fun mapCurrencyToken(token: String): CurrencySpec? = when (token.trim().uppercase()) {
        "USD", "US$", "$", "美元" -> CurrencySpec.USD
        "EUR", "€", "欧元" -> CurrencySpec.EUR
        "HKD", "HK$", "港币" -> CurrencySpec.HKD
        "GBP", "£", "英镑" -> CurrencySpec.GBP
        "SGD", "S$", "新加坡元", "新币" -> CurrencySpec.SGD
        "JPY", "日元" -> CurrencySpec.JPY
        "KRW", "₩", "韩元" -> CurrencySpec.KRW
        else -> null
    }

    private fun parseSafe(currency: CurrencySpec, rawNumber: String): Long? = try {
        currency.parseMajorToMinor(rawNumber, requirePositive = true)
    } catch (_: RuntimeException) {
        null
    }
}
