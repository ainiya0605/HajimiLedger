package com.hajimiledger.app.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.hajimiledger.core.model.MoneyOverflowException

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val type: String,
    val currencyCode: String,
    val initialBalanceMinor: Long,
    val matchKeywords: String,
    val isDefault: Boolean,
    val isArchived: Boolean,
    val sortOrder: Int,
    val createdAtEpochMs: Long
)

@Entity(
    tableName = "categories",
    indices = [Index(value = ["kind", "name"], unique = true)]
)
data class CategoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val kind: String,
    val iconKey: String,
    val isSystem: Boolean,
    val sortOrder: Int
)

@Entity(
    tableName = "transactions",
    foreignKeys = [
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["accountId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = AccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["targetAccountId"],
            onDelete = ForeignKey.RESTRICT
        ),
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.RESTRICT
        )
    ],
    indices = [
        Index(value = ["accountId"]),
        Index(value = ["targetAccountId"]),
        Index(value = ["categoryId"]),
        Index(value = ["occurredAtEpochMs"]),
        Index(value = ["dedupKey"]),
        Index(value = ["sourceChannel", "sourceInstanceKey"]),
        Index(value = ["duplicateCandidateOfId"])
    ]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val type: String,
    val originalAmountMinor: Long,
    val originalCurrency: String,
    val bookedAmountMinor: Long,
    val bookedCurrency: String,
    val exchangeRateMicros: Long,
    val rateSource: String,
    val accountId: Long,
    val accountDeltaMinor: Long,
    val targetAccountId: Long?,
    val targetAmountMinor: Long?,
    val categoryId: Long?,
    val merchantRaw: String,
    val merchantNormalized: String,
    val note: String,
    val occurredAtEpochMs: Long,
    val sourceType: String,
    val sourceChannel: String,
    val externalTradeNamespace: String?,
    val externalTradeNo: String?,
    val sourceInstanceKey: String?,
    val dedupKey: String?,
    val accountMatchConfidence: String = "FALLBACK_DEFAULT",
    val isUserEdited: Boolean,
    val reviewState: String,
    val reviewReason: String?,
    val duplicateCandidateOfId: Long?,
    val isDeleted: Boolean,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

@Entity(
    tableName = "merchant_category_rules",
    primaryKeys = ["merchantNormalized", "transactionType"],
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["categoryId"])]
)
data class MerchantCategoryRuleEntity(
    val merchantNormalized: String,
    val transactionType: String,
    val categoryId: Long,
    val hitCount: Int,
    val updatedAtEpochMs: Long
)

@Entity(tableName = "exchange_rates")
data class ExchangeRateEntity(
    @PrimaryKey
    val currencyCode: String,
    val rateToCnyMicros: Long,
    val updatedAtEpochMs: Long
)

@Entity(
    tableName = "capture_logs",
    indices = [Index(value = ["capturedAtEpochMs"])]
)
data class CaptureLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val capturedAtEpochMs: Long,
    val channel: String,
    val packageName: String,
    val title: String,
    val content: String,
    val status: String,
    val matchedRuleId: String?,
    val transactionId: Long?,
    val reason: String
)

data class AccountWithBalanceRow(
    val id: Long,
    val name: String,
    val type: String,
    val currencyCode: String,
    val initialBalanceMinor: Long,
    val matchKeywords: String,
    val isDefault: Boolean,
    val isArchived: Boolean,
    val sortOrder: Int,
    val createdAtEpochMs: Long,
    val currentBalanceMinor: Long
)

data class MonthlySummaryRow(
    val totalExpenseMinor: Long,
    val totalIncomeMinor: Long,
    val totalRefundMinor: Long
) {
    val netExpenseMinor: Long
        get() = try {
            Math.subtractExact(totalExpenseMinor, totalRefundMinor)
        } catch (e: ArithmeticException) {
            throw MoneyOverflowException("Monthly netExpenseMinor overflowed Long", e)
        }

    val netBalanceMinor: Long
        get() = try {
            Math.subtractExact(totalIncomeMinor, netExpenseMinor)
        } catch (e: ArithmeticException) {
            throw MoneyOverflowException("Monthly netBalanceMinor overflowed Long", e)
        }
}
