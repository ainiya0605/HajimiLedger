package com.hajimiledger.app.data

import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.app.data.db.CategoryEntity
import com.hajimiledger.app.data.db.ExchangeRateEntity
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.TransactionType
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

data class CategoryBreakdownItem(
    val categoryId: Long?,
    val categoryName: String,
    val totalBookedMinor: Long,
    val sharePercent: Int,
    val transactionCount: Int
)

data class DailySpendPoint(
    val dayOfMonth: Int,
    val netExpenseMinor: Long
)

data class ForeignCurrencySummaryItem(
    val currency: CurrencySpec,
    val totalOriginalMinor: Long,
    val totalBookedCnyMinor: Long,
    val transactionCount: Int
)

data class NetWorthSnapshot(
    val totalAssetsCnyMinor: Long,
    val totalLiabilitiesCnyMinor: Long,
    val netWorthCnyMinor: Long,
    val missingRateCurrencies: List<String>,
    val foreignAccountBalances: List<Pair<CurrencySpec, Long>> = emptyList()
)

/**
 * Pure exact-integer ledger aggregation helpers for Phase 5 Home / Stats / Accounts screens.
 * Never uses Float/Double for currency accumulation; BigDecimal is used only for display ratios.
 */
object LedgerAnalytics {

    fun monthBoundsEpochMs(yearMonth: YearMonth, zoneId: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val start = yearMonth.atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val end = yearMonth.plusMonths(1).atDay(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return start to end
    }

    fun groupByLocalDate(
        transactions: List<TransactionEntity>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<Pair<LocalDate, List<TransactionEntity>>> {
        return transactions
            .groupBy { Instant.ofEpochMilli(it.occurredAtEpochMs).atZone(zoneId).toLocalDate() }
            .entries
            .sortedByDescending { it.key }
            .map { (date, list) ->
                date to list.sortedWith(compareByDescending<TransactionEntity> { it.occurredAtEpochMs }.thenByDescending { it.id })
            }
    }

    /**
     * Overflow-safe signed currency formatter (handles Long.MIN_VALUE without negation overflow).
     */
    fun formatSignedMinor(
        currency: CurrencySpec,
        minor: Long,
        showPlusForPositive: Boolean = false
    ): String {
        val sign = when {
            minor < 0L -> "-"
            minor > 0L && showPlusForPositive -> "+"
            else -> ""
        }
        val absBig = java.math.BigInteger.valueOf(minor).abs()
        val formattedDigits = if (currency.fractionDigits == 0) {
            absBig.toString()
        } else {
            java.math.BigDecimal(absBig, currency.fractionDigits).toPlainString()
        }
        return "$sign${currency.symbol}$formattedDigits"
    }

    fun computeDayNetExpenseMinor(dayTransactions: List<TransactionEntity>): Long {
        var total = 0L
        for (tx in dayTransactions) {
            if (tx.originalCurrency != CurrencySpec.CNY.code) continue
            when (tx.type) {
                TransactionType.EXPENSE.name -> total = Math.addExact(total, tx.originalAmountMinor)
                TransactionType.REFUND.name -> total = Math.subtractExact(total, tx.originalAmountMinor)
            }
        }
        return total
    }

    fun computeCategoryBreakdown(
        transactions: List<TransactionEntity>,
        categoriesById: Map<Long, CategoryEntity>,
        forIncome: Boolean
    ): List<CategoryBreakdownItem> {
        val targetType = if (forIncome) TransactionType.INCOME.name else TransactionType.EXPENSE.name
        val filtered = transactions.filter {
            it.type == targetType && it.originalCurrency == CurrencySpec.CNY.code
        }
        if (filtered.isEmpty()) return emptyList()

        val grouped = filtered.groupBy { it.categoryId }
        val grandTotal = filtered.fold(0L) { acc, tx -> Math.addExact(acc, tx.originalAmountMinor) }
        if (grandTotal <= 0L) return emptyList()

        return grouped.entries.map { (catId, list) ->
            val sum = list.fold(0L) { acc, tx -> Math.addExact(acc, tx.originalAmountMinor) }
            val pct = BigDecimal.valueOf(sum)
                .multiply(BigDecimal.valueOf(100L))
                .divide(BigDecimal.valueOf(grandTotal), 0, RoundingMode.HALF_UP)
                .toInt()
                .coerceIn(0, 100)
            CategoryBreakdownItem(
                categoryId = catId,
                categoryName = catId?.let { categoriesById[it]?.name } ?: "未分类",
                totalBookedMinor = sum,
                sharePercent = pct,
                transactionCount = list.size
            )
        }.sortedByDescending { it.totalBookedMinor }
    }

    fun computeDailyExpenseTrend(
        yearMonth: YearMonth,
        transactions: List<TransactionEntity>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<DailySpendPoint> {
        val daysInMonth = yearMonth.lengthOfMonth()
        val totals = LongArray(daysInMonth + 1)
        for (tx in transactions) {
            if (tx.originalCurrency != CurrencySpec.CNY.code) continue
            val day = Instant.ofEpochMilli(tx.occurredAtEpochMs).atZone(zoneId).dayOfMonth
            if (day in 1..daysInMonth) {
                when (tx.type) {
                    TransactionType.EXPENSE.name -> totals[day] = Math.addExact(totals[day], tx.originalAmountMinor)
                    TransactionType.REFUND.name -> totals[day] = Math.subtractExact(totals[day], tx.originalAmountMinor)
                }
            }
        }
        return (1..daysInMonth).map { day ->
            DailySpendPoint(dayOfMonth = day, netExpenseMinor = totals[day].coerceAtLeast(0L))
        }
    }

    /**
     * Computes per-currency net balance (INCOME + REFUND - EXPENSE) for non-CNY transactions.
     */
    fun computeForeignBalanceByCurrency(transactions: List<TransactionEntity>): List<Pair<CurrencySpec, Long>> {
        val foreignTxs = transactions.filter {
            it.originalCurrency != CurrencySpec.CNY.code &&
                it.type != TransactionType.TRANSFER.name
        }
        if (foreignTxs.isEmpty()) return emptyList()
        val sums = LinkedHashMap<CurrencySpec, Long>()
        for (tx in foreignTxs) {
            val curr = CurrencySpec.of(tx.originalCurrency)
            val prev = sums[curr] ?: 0L
            val next = when (tx.type) {
                TransactionType.INCOME.name, TransactionType.REFUND.name -> Math.addExact(prev, tx.originalAmountMinor)
                TransactionType.EXPENSE.name -> Math.subtractExact(prev, tx.originalAmountMinor)
                else -> prev
            }
            sums[curr] = next
        }
        return sums.entries.map { it.key to it.value }
    }

    /**
     * Summarizes non-CNY net spending (EXPENSE minus REFUND) for the month using exact original amounts.
     */
    fun computeForeignCurrencySummary(transactions: List<TransactionEntity>): List<ForeignCurrencySummaryItem> {
        val foreignTxs = transactions.filter {
            it.originalCurrency != CurrencySpec.CNY.code &&
                (it.type == TransactionType.EXPENSE.name || it.type == TransactionType.REFUND.name)
        }
        if (foreignTxs.isEmpty()) return emptyList()

        return foreignTxs.groupBy { CurrencySpec.of(it.originalCurrency) }
            .entries
            .map { (currency, list) ->
                var origNet = 0L
                var cnyNet = 0L
                for (tx in list) {
                    if (tx.type == TransactionType.EXPENSE.name) {
                        origNet = Math.addExact(origNet, tx.originalAmountMinor)
                        cnyNet = Math.addExact(cnyNet, tx.bookedAmountMinor)
                    } else {
                        origNet = Math.subtractExact(origNet, tx.originalAmountMinor)
                        cnyNet = Math.subtractExact(cnyNet, tx.bookedAmountMinor)
                    }
                }
                ForeignCurrencySummaryItem(
                    currency = currency,
                    totalOriginalMinor = origNet,
                    totalBookedCnyMinor = cnyNet,
                    transactionCount = list.size
                )
            }
            .sortedWith(compareByDescending<ForeignCurrencySummaryItem> { it.transactionCount }.thenBy { it.currency.code })
    }

    fun computeNetWorthSnapshot(
        accounts: List<AccountWithBalanceRow>,
        exchangeRates: List<ExchangeRateEntity> = emptyList()
    ): NetWorthSnapshot {
        var totalAssets = 0L
        var totalLiabilities = 0L
        val foreignTotals = LinkedHashMap<CurrencySpec, Long>()

        for (acc in accounts) {
            if (acc.currentBalanceMinor == Long.MIN_VALUE) {
                throw com.hajimiledger.core.model.MoneyOverflowException(
                    "Account #${acc.id} balance overflows safe signed range"
                )
            }
            val curr = CurrencySpec.of(acc.currencyCode)
            if (curr != CurrencySpec.CNY) {
                val prev = foreignTotals[curr] ?: 0L
                foreignTotals[curr] = Math.addExact(prev, acc.currentBalanceMinor)
                continue
            }
            val cnyBalance = acc.currentBalanceMinor

            if (cnyBalance >= 0L) {
                totalAssets = Math.addExact(totalAssets, cnyBalance)
            } else {
                totalLiabilities = Math.addExact(totalLiabilities, Math.negateExact(cnyBalance))
            }
        }

        val netWorth = Math.subtractExact(totalAssets, totalLiabilities)
        return NetWorthSnapshot(
            totalAssetsCnyMinor = totalAssets,
            totalLiabilitiesCnyMinor = totalLiabilities,
            netWorthCnyMinor = netWorth,
            missingRateCurrencies = emptyList(),
            foreignAccountBalances = foreignTotals.entries
                .filter { it.value != 0L }
                .map { it.key to it.value }
        )
    }

    fun accountTypeDisplayName(type: AccountType): String = when (type) {
        AccountType.WECHAT -> "微信"
        AccountType.ALIPAY -> "支付宝"
        AccountType.DEBIT_CARD -> "储蓄卡"
        AccountType.CREDIT_CARD -> "信用卡"
        AccountType.LIABILITY -> "信用 / 负债"
        AccountType.CASH -> "现金"
        AccountType.OTHER -> "其他账户"
    }
}
