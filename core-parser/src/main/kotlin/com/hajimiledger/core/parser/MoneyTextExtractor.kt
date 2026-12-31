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
        "(?:优惠券|立减金|红包|满减|已优惠|优惠|抵扣|立减|已省|共省|节省)\\s*(?:抵扣|减免|优惠)?\\s*[¥￥]?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?\\s*元?"
    )

    private val BANK_CONFIRMED_CNY_REGEX = Regex(
        "(?:折合人民币|入账人民币|实扣人民币|实际入账人民币|折算人民币|记账人民币)\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?"
    )

    private val EXPLICIT_ACCOUNT_CURRENCY_REGEX = Regex(
        "(?:入账|实际扣款|记账)\\s*(HKD|HK\\$|港币|USD|US\\$|美元|EUR|€|欧元|JPY|日元|GBP|£|英镑|SGD|S\\$|新币|KRW|韩元)\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)",
        RegexOption.IGNORE_CASE
    )

    private val ACTUAL_PAID_CNY_REGEX = Regex(
        "(?:实付|实际支付|实际付款|实扣|付款金额|支付金额|扣款金额|退款金额|收款金额|到账金额|转账金额|转出金额|红包金额)\\s*[:：]?\\s*(?:人民币|RMB|CNY)?\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?"
    )

    private val ORIGINAL_ORDER_AMOUNT_LABEL_REGEX = Regex(
        "(?:实付|实际支付|实际付款|实扣|原价|订单金额|商品总价|商品金额|应付)"
    )

    private val REFUND_AMOUNT_LABEL_REGEX = Regex(
        "(?:退款金额|实退金额|实退|已退金额|已退款|退回金额|原路退回|退款|退回)\\s*[:：]?\\s*(?:人民币|RMB|CNY)?\\s*[¥￥]?\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?"
    )

    private val REFUND_MARKER_CNY_REGEX = Regex(
        "(?:退款成功|退款已到账|退款完成|已原路退回|退款到账)(?:[ \\t]*[:：]?[ \\t]*(?:(?:人民币|RMB|CNY)[ \\t]*[¥￥]?|[¥￥])[ \\t]*(\\d[\\d,]*(?:\\.\\d{1,2})?)[ \\t]*元?|[ \\t]+(\\d[\\d,]*(?:\\.\\d{1,2})?)[ \\t]*元|\\n[ \\t]*(?:(?:人民币|RMB|CNY)[ \\t]*[¥￥]?|[¥￥])[ \\t]*(\\d[\\d,]*(?:\\.\\d{1,2})?)[ \\t]*元?)"
    )

    private val REFUND_FOREIGN_LABEL_REGEX = Regex(
        "(?:退款金额|实退金额|实退|已退金额|已退款|退回金额|原路退回|退款|退回|refund(?:ed)?)\\s*[:：]?\\s*(?:(USD|US\\$|\\$|美元|EUR|€|欧元|HKD|HK\\$|港币|GBP|£|英镑|SGD|S\\$|新加坡元|新币|JPY|日元|KRW|₩|韩元)\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)|(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*(USD|美元|EUR|欧元|HKD|港币|GBP|英镑|SGD|新加坡元|新币|JPY|日元|KRW|韩元))(?![A-Za-z])",
        RegexOption.IGNORE_CASE
    )

    private val PAYMENT_SUCCESS_CNY_REGEX = Regex(
        "(?:支付成功|付款成功|已支付|已付款|收款成功|到账成功|退款成功|转账成功|已转账|已发起转账|转账已发起|已转给|已转出|红包已发出|已发出红包|已发红包|塞钱成功|交易成功)(?:[ \\t]*[:：]?[ \\t]*(?:(?:人民币|RMB|CNY)[ \\t]*[¥￥]?|[¥￥])[ \\t]*(\\d[\\d,]*(?:\\.\\d{1,2})?)[ \\t]*元?|[ \\t]+(\\d[\\d,]*(?:\\.\\d{1,2})?)[ \\t]*元|\\n[ \\t]*(?:(?:人民币|RMB|CNY)[ \\t]*[¥￥]?|[¥￥])[ \\t]*(\\d[\\d,]*(?:\\.\\d{1,2})?)[ \\t]*元?)"
    )

    private val COMPLETION_MARKER_LINE_REGEX = Regex(
        "^(?:支付成功|付款成功|已支付|已付款|收款成功|到账成功|退款成功|转账成功|已转账|已发起转账|转账已发起|等待朋友确认收款|等待对方确认收款|待朋友收款|待对方收款|待对方确认收款|已转给|已转出|红包已发出|已发出红包|已发红包|塞钱成功|交易成功)"
    )

    private val STANDALONE_CNY_AMOUNT_REGEX = Regex(
        "^(?:(?:人民币|RMB|CNY)\\s*[¥￥]?|[¥￥])\\s*(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元?$|^(\\d[\\d,]*(?:\\.\\d{1,2})?)\\s*元$"
    )

    private val FOREIGN_ZERO_ACTUAL_REGEX = Regex(
        "(?:实付|实际支付|实际付款|实扣|支付成功|付款成功|已支付|已付款|charged|spent|paid|purchase)\\s*[:：]?\\s*(?:(?:USD|US\\$|\\$|EUR|€|HKD|HK\\$|GBP|£|SGD|S\\$|JPY|KRW|₩)\\s*0(?:\\.0{1,2})?|0(?:\\.0{1,2})?\\s*(?:USD|EUR|HKD|GBP|SGD|JPY|KRW))(?![\\dA-Za-z])",
        RegexOption.IGNORE_CASE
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

    /**
     * Detects explicit zero-yuan actual payment / voucher redemption receipts (e.g. "实付 ¥0.00",
     * "支付成功 ¥0.00", or a receipt whose primary amount right beneath "支付成功" is "¥0.00")
     * so parsers never fall through and mistakenly grab a coupon face value or stale order price.
     */
    fun isExplicitZeroAmountPayment(text: String): Boolean {
        val withoutBalance = stripBalanceClauses(text)

        // Priority 0: Explicit zero foreign-currency charge/payment ("支付成功 $0.00", "charged USD 0.00")
        if (FOREIGN_ZERO_ACTUAL_REGEX.containsMatchIn(withoutBalance)) {
            return true
        }

        // Priority 1: Explicit actual-paid label ("实付 ¥0.00", "实付0元", etc.)
        ACTUAL_PAID_CNY_REGEX.find(withoutBalance)?.let { match ->
            val minor = parseSafe(CurrencySpec.CNY, match.groupValues[1], requirePositive = false)
            if (minor != null) return minor == 0L
        }

        // Priority 2: Amount directly attached to payment completion marker ("支付成功 ¥0.00")
        PAYMENT_SUCCESS_CNY_REGEX.find(withoutBalance)?.let { match ->
            val rawNum = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (rawNum.isNotEmpty()) {
                val minor = parseSafe(CurrencySpec.CNY, rawNum, requirePositive = false)
                if (minor != null) return minor == 0L
            }
        }

        // Priority 3: First standalone CNY amount line within 3 lines after a completion marker line
        val lines = withoutBalance.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (idx in lines.indices) {
            if (!COMPLETION_MARKER_LINE_REGEX.containsMatchIn(lines[idx])) continue
            val end = minOf(lines.lastIndex, idx + 3)
            for (nextIdx in (idx + 1)..end) {
                val candidateLine = lines[nextIdx]
                if (DISCOUNT_CLAUSE_REGEX.containsMatchIn(candidateLine)) continue
                val amountMatch = STANDALONE_CNY_AMOUNT_REGEX.matchEntire(candidateLine) ?: continue
                val rawNum = amountMatch.groupValues[1].ifEmpty { amountMatch.groupValues[2] }
                val minor = parseSafe(CurrencySpec.CNY, rawNum, requirePositive = false) ?: continue
                return minor == 0L
            }
        }

        return false
    }

    fun extractRefundForeignMoney(text: String): ExtractedMoney? {
        val cleaned = stripBalanceClauses(text)
            .replace(BANK_CONFIRMED_CNY_REGEX, " ")
            .replace(EXPLICIT_ACCOUNT_CURRENCY_REGEX, " ")
        REFUND_FOREIGN_LABEL_REGEX.find(cleaned)?.let { match ->
            val token = match.groupValues[1].ifEmpty { match.groupValues[4] }
            val rawNum = match.groupValues[2].ifEmpty { match.groupValues[3] }
            val currency = mapCurrencyToken(token)
            if (currency != null && rawNum.isNotEmpty()) {
                val minor = parseSafe(currency, rawNum, requirePositive = false)
                if (minor != null) return if (minor > 0L) ExtractedMoney(minor, currency) else null
            }
        }
        if (ORIGINAL_ORDER_AMOUNT_LABEL_REGEX.containsMatchIn(cleaned)) {
            return null
        }
        return extractForeignMoney(cleaned)
    }

    /**
     * Dedicated refund amount extractor so refund receipts that also display the original order
     * amount (e.g. "实付 ¥100.00" alongside "退款金额 ¥20.00") never book the original payment.
     * Returns null when original-order labels appear without an explicit refund amount.
     */
    fun extractRefundCnyMoney(text: String): ExtractedMoney? {
        val withoutBalance = stripBalanceClauses(text)
        val isJpyContext = JPY_SYMBOL_HINT_REGEX.containsMatchIn(withoutBalance)

        REFUND_AMOUNT_LABEL_REGEX.find(withoutBalance)?.let { match ->
            val minor = parseSafe(CurrencySpec.CNY, match.groupValues[1], requirePositive = false)
            if (minor != null) {
                return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
            }
        }

        REFUND_MARKER_CNY_REGEX.find(withoutBalance)?.let { match ->
            val rawNum = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (rawNum.isNotEmpty()) {
                val currency = if (match.groupValues[2].isEmpty() && isJpyContext && !match.value.contains("元") &&
                    !match.value.contains("人民币") && !match.value.contains("RMB") && !match.value.contains("CNY")
                ) {
                    CurrencySpec.JPY
                } else {
                    CurrencySpec.CNY
                }
                val minor = parseSafe(currency, rawNum, requirePositive = false)
                if (minor != null) {
                    return if (minor > 0L) ExtractedMoney(minor, currency) else null
                }
            }
        }

        if (ORIGINAL_ORDER_AMOUNT_LABEL_REGEX.containsMatchIn(withoutBalance)) {
            return null
        }
        return extractPrimaryCnyMoney(withoutBalance)
    }

    private val STRICT_REFUND_HEADER_LINE_REGEX = Regex(
        "^(?:退款成功|退款已到账|退款完成|已原路退回|退款到账)$"
    )

    private val STRICT_EXPENSE_HEADER_LINE_REGEX = Regex(
        "^(?:支付成功|付款成功|下单成功|扣款成功|买家已付款|交易成功|成功付款)$"
    )

    /**
     * Strict CNY refund extractor for noisy ecommerce Accessibility screens.
     * NEVER falls back to scanning arbitrary lines on the screen (prevents grabbing promo banners
     * like "限时秒杀 1元专区" when a chat/feed message contains inline refund wording).
     */
    fun extractStrictRefundCnyMoney(text: String): ExtractedMoney? {
        val withoutBalance = stripBalanceClauses(text)
        REFUND_AMOUNT_LABEL_REGEX.find(withoutBalance)?.let { match ->
            val minor = parseSafe(CurrencySpec.CNY, match.groupValues[1], requirePositive = false)
            if (minor != null) {
                return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
            }
        }
        REFUND_MARKER_CNY_REGEX.find(withoutBalance)?.let { match ->
            val rawNum = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (rawNum.isNotEmpty()) {
                val minor = parseSafe(CurrencySpec.CNY, rawNum, requirePositive = false)
                if (minor != null) {
                    return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
                }
            }
        }
        return extractAdjacentStandaloneAmount(withoutBalance, STRICT_REFUND_HEADER_LINE_REGEX)
    }

    /**
     * Strict CNY expense extractor for noisy ecommerce Accessibility screens.
     * Accepts only explicit payment labels, amounts attached directly to completion headers,
     * or a standalone amount within 3 lines beneath an exact completion header line.
     */
    fun extractStrictExpenseCnyMoney(text: String): ExtractedMoney? {
        val withoutBalance = stripBalanceClauses(text)
        ACTUAL_PAID_CNY_REGEX.find(withoutBalance)?.let { match ->
            val minor = parseSafe(CurrencySpec.CNY, match.groupValues[1], requirePositive = false)
            if (minor != null) {
                return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
            }
        }
        PAYMENT_SUCCESS_CNY_REGEX.find(withoutBalance)?.let { match ->
            val rawNum = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (rawNum.isNotEmpty()) {
                val minor = parseSafe(CurrencySpec.CNY, rawNum, requirePositive = false)
                if (minor != null) {
                    return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
                }
            }
        }
        return extractAdjacentStandaloneAmount(withoutBalance, STRICT_EXPENSE_HEADER_LINE_REGEX)
    }

    private fun extractAdjacentStandaloneAmount(text: String, headerRegex: Regex): ExtractedMoney? {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        for (idx in lines.indices) {
            if (!headerRegex.matches(lines[idx])) continue
            val end = minOf(lines.lastIndex, idx + 3)
            for (nextIdx in (idx + 1)..end) {
                val candidateLine = lines[nextIdx]
                if (DISCOUNT_CLAUSE_REGEX.containsMatchIn(candidateLine)) continue
                val amountMatch = STANDALONE_CNY_AMOUNT_REGEX.matchEntire(candidateLine) ?: continue
                val rawNum = amountMatch.groupValues[1].ifEmpty { amountMatch.groupValues[2] }
                val minor = parseSafe(CurrencySpec.CNY, rawNum, requirePositive = false) ?: continue
                return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
            }
        }
        return null
    }

    fun extractPrimaryCnyMoney(text: String): ExtractedMoney? {
        val withoutBalance = stripBalanceClauses(text)
        val isJpyContext = JPY_SYMBOL_HINT_REGEX.containsMatchIn(withoutBalance)

        // Priority 1: Explicit actual-paid amount (ignores coupon/discount amount and catches 0.00)
        ACTUAL_PAID_CNY_REGEX.find(withoutBalance)?.let { match ->
            val minor = parseSafe(CurrencySpec.CNY, match.groupValues[1], requirePositive = false)
            if (minor != null) {
                return if (minor > 0L) ExtractedMoney(minor, CurrencySpec.CNY) else null
            }
        }

        // Priority 1b: Amount immediately attached to a payment completion marker (catches "支付成功 ¥0.00" / "支付成功 ¥4.50")
        PAYMENT_SUCCESS_CNY_REGEX.find(withoutBalance)?.let { match ->
            val rawNum = match.groupValues[1].ifEmpty {
                match.groupValues[2].ifEmpty { match.groupValues[3] }
            }
            if (rawNum.isNotEmpty()) {
                val currency = if (match.groupValues[2].isEmpty() && isJpyContext && !match.value.contains("元") &&
                    !match.value.contains("人民币") && !match.value.contains("RMB") && !match.value.contains("CNY")
                ) {
                    CurrencySpec.JPY
                } else {
                    CurrencySpec.CNY
                }
                val minor = parseSafe(currency, rawNum, requirePositive = false)
                if (minor != null) {
                    return if (minor > 0L) ExtractedMoney(minor, currency) else null
                }
            }
        }

        // Priority 2: Strip discount clauses, then extract CNY symbol/元 amount
        val cleaned = withoutBalance.replace(DISCOUNT_CLAUSE_REGEX, " ")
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
            val minor = parseSafe(currency, rawNum, requirePositive = false)
            if (minor != null) {
                return if (minor > 0L) ExtractedMoney(minor, currency) else null
            }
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

    private fun parseSafe(currency: CurrencySpec, rawNumber: String, requirePositive: Boolean = true): Long? = try {
        currency.parseMajorToMinor(rawNumber, requirePositive = requirePositive)
    } catch (_: RuntimeException) {
        null
    }
}
