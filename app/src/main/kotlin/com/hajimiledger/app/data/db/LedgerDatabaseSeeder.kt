package com.hajimiledger.app.data.db

import androidx.room.withTransaction
import com.hajimiledger.app.data.KeywordJsonCodec
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.CurrencySpec

/**
 * Idempotently seeds system categories, default accounts, and initial reference exchange rates.
 */
object LedgerDatabaseSeeder {

    suspend fun ensureSeeded(database: HajimiLedgerDatabase, nowEpochMs: Long = System.currentTimeMillis()) {
        database.withTransaction {
            seedCategories(database.categoryDao())
            seedAccounts(database.accountDao(), nowEpochMs)
            seedExchangeRates(database.exchangeRateDao(), nowEpochMs)
        }
    }

    private suspend fun seedCategories(categoryDao: CategoryDao) {
        val defaults = listOf(
            CategoryEntity(name = "餐饮", kind = CategoryKind.EXPENSE.name, iconKey = "restaurant", isSystem = true, sortOrder = 1),
            CategoryEntity(name = "交通", kind = CategoryKind.EXPENSE.name, iconKey = "directions_transit", isSystem = true, sortOrder = 2),
            CategoryEntity(name = "购物", kind = CategoryKind.EXPENSE.name, iconKey = "shopping_bag", isSystem = true, sortOrder = 3),
            CategoryEntity(name = "日用", kind = CategoryKind.EXPENSE.name, iconKey = "home_repair_service", isSystem = true, sortOrder = 4),
            CategoryEntity(name = "娱乐", kind = CategoryKind.EXPENSE.name, iconKey = "sports_esports", isSystem = true, sortOrder = 5),
            CategoryEntity(name = "AI与订阅", kind = CategoryKind.EXPENSE.name, iconKey = "auto_awesome", isSystem = true, sortOrder = 6),
            CategoryEntity(name = "医疗", kind = CategoryKind.EXPENSE.name, iconKey = "medical_services", isSystem = true, sortOrder = 7),
            CategoryEntity(name = "学习", kind = CategoryKind.EXPENSE.name, iconKey = "menu_book", isSystem = true, sortOrder = 8),
            CategoryEntity(name = "住房", kind = CategoryKind.EXPENSE.name, iconKey = "home", isSystem = true, sortOrder = 9),
            CategoryEntity(name = "人情", kind = CategoryKind.EXPENSE.name, iconKey = "card_giftcard", isSystem = true, sortOrder = 10),
            CategoryEntity(name = "其他支出", kind = CategoryKind.EXPENSE.name, iconKey = "more_horiz", isSystem = true, sortOrder = 99),

            CategoryEntity(name = "工资", kind = CategoryKind.INCOME.name, iconKey = "payments", isSystem = true, sortOrder = 1),
            CategoryEntity(name = "理财", kind = CategoryKind.INCOME.name, iconKey = "trending_up", isSystem = true, sortOrder = 2),
            CategoryEntity(name = "兼职", kind = CategoryKind.INCOME.name, iconKey = "work", isSystem = true, sortOrder = 3),
            CategoryEntity(name = "收款", kind = CategoryKind.INCOME.name, iconKey = "account_balance_wallet", isSystem = true, sortOrder = 4),
            CategoryEntity(name = "其他收入", kind = CategoryKind.INCOME.name, iconKey = "more_horiz", isSystem = true, sortOrder = 99),

            CategoryEntity(name = "退款", kind = CategoryKind.REFUND.name, iconKey = "replay", isSystem = true, sortOrder = 1)
        )
        categoryDao.insertAllIgnore(defaults)
    }

    private suspend fun seedAccounts(accountDao: AccountDao, nowEpochMs: Long) {
        if (accountDao.countAll() > 0) return
        val defaults = listOf(
            AccountEntity(
                name = "微信零钱",
                type = AccountType.WECHAT.name,
                currencyCode = CurrencySpec.CNY.code,
                initialBalanceMinor = 0L,
                matchKeywords = KeywordJsonCodec.encode(listOf("微信", "零钱", "财付通")),
                isDefault = true,
                isArchived = false,
                sortOrder = 1,
                createdAtEpochMs = nowEpochMs
            ),
            AccountEntity(
                name = "支付宝",
                type = AccountType.ALIPAY.name,
                currencyCode = CurrencySpec.CNY.code,
                initialBalanceMinor = 0L,
                matchKeywords = KeywordJsonCodec.encode(listOf("支付宝", "余额宝", "花呗")),
                isDefault = false,
                isArchived = false,
                sortOrder = 2,
                createdAtEpochMs = nowEpochMs
            ),
            AccountEntity(
                name = "现金",
                type = AccountType.CASH.name,
                currencyCode = CurrencySpec.CNY.code,
                initialBalanceMinor = 0L,
                matchKeywords = KeywordJsonCodec.encode(listOf("现金")),
                isDefault = false,
                isArchived = false,
                sortOrder = 3,
                createdAtEpochMs = nowEpochMs
            )
        )
        accountDao.insertAll(defaults)
    }

    private suspend fun seedExchangeRates(exchangeRateDao: ExchangeRateDao, nowEpochMs: Long) {
        if (exchangeRateDao.findAll().isNotEmpty()) return
        val defaults = listOf(
            ExchangeRateEntity(CurrencySpec.USD.code, 7_250_000L, nowEpochMs),
            ExchangeRateEntity(CurrencySpec.EUR.code, 7_850_000L, nowEpochMs),
            ExchangeRateEntity(CurrencySpec.HKD.code, 930_000L, nowEpochMs),
            ExchangeRateEntity(CurrencySpec.GBP.code, 9_200_000L, nowEpochMs),
            ExchangeRateEntity(CurrencySpec.SGD.code, 5_400_000L, nowEpochMs),
            ExchangeRateEntity(CurrencySpec.JPY.code, 48_500L, nowEpochMs),
            ExchangeRateEntity(CurrencySpec.KRW.code, 5_200L, nowEpochMs)
        )
        exchangeRateDao.insertAllIgnore(defaults)
    }
}
