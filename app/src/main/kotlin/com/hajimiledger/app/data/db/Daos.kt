package com.hajimiledger.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(account: AccountEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(accounts: List<AccountEntity>): List<Long>

    @Update
    suspend fun update(account: AccountEntity): Int

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): AccountEntity?

    @Query("SELECT * FROM accounts WHERE isDefault = 1 AND isArchived = 0 ORDER BY sortOrder ASC, id ASC LIMIT 1")
    suspend fun findDefault(): AccountEntity?

    @Query("SELECT * FROM accounts WHERE isArchived = 0 ORDER BY sortOrder ASC, id ASC")
    suspend fun findAllActive(): List<AccountEntity>

    @Query("SELECT * FROM accounts ORDER BY sortOrder ASC, id ASC")
    suspend fun findAll(): List<AccountEntity>

    @Query("DELETE FROM accounts")
    suspend fun deleteAll(): Int

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun countAll(): Int

    @Query("UPDATE accounts SET isDefault = 0 WHERE isDefault = 1")
    suspend fun clearDefaultFlag(): Int

    @Query("UPDATE accounts SET isDefault = 1 WHERE id = :id")
    suspend fun setDefaultFlag(id: Long): Int

    @Query(
        """
        SELECT
            a.id,
            a.name,
            a.type,
            a.currencyCode,
            a.initialBalanceMinor,
            a.matchKeywords,
            a.isDefault,
            a.isArchived,
            a.sortOrder,
            a.createdAtEpochMs,
            a.initialBalanceMinor
                + COALESCE((
                    SELECT SUM(
                        CASE
                            WHEN t.type IN ('INCOME', 'REFUND') THEN t.accountDeltaMinor
                            WHEN t.type IN ('EXPENSE', 'TRANSFER') THEN -t.accountDeltaMinor
                            ELSE 0
                        END
                    )
                    FROM transactions t
                    WHERE t.isDeleted = 0 AND t.accountId = a.id
                ), 0)
                + COALESCE((
                    SELECT SUM(t.targetAmountMinor)
                    FROM transactions t
                    WHERE t.isDeleted = 0 AND t.type = 'TRANSFER' AND t.targetAccountId = a.id
                ), 0) AS currentBalanceMinor
        FROM accounts a
        WHERE a.isArchived = 0
        ORDER BY a.sortOrder ASC, a.id ASC
        """
    )
    fun observeActiveWithBalances(): Flow<List<AccountWithBalanceRow>>

    @Query(
        """
        SELECT
            a.id,
            a.name,
            a.type,
            a.currencyCode,
            a.initialBalanceMinor,
            a.matchKeywords,
            a.isDefault,
            a.isArchived,
            a.sortOrder,
            a.createdAtEpochMs,
            a.initialBalanceMinor
                + COALESCE((
                    SELECT SUM(
                        CASE
                            WHEN t.type IN ('INCOME', 'REFUND') THEN t.accountDeltaMinor
                            WHEN t.type IN ('EXPENSE', 'TRANSFER') THEN -t.accountDeltaMinor
                            ELSE 0
                        END
                    )
                    FROM transactions t
                    WHERE t.isDeleted = 0 AND t.accountId = a.id
                ), 0)
                + COALESCE((
                    SELECT SUM(t.targetAmountMinor)
                    FROM transactions t
                    WHERE t.isDeleted = 0 AND t.type = 'TRANSFER' AND t.targetAccountId = a.id
                ), 0) AS currentBalanceMinor
        FROM accounts a
        WHERE a.isArchived = 0
        ORDER BY a.sortOrder ASC, a.id ASC
        """
    )
    suspend fun getActiveWithBalancesOnce(): List<AccountWithBalanceRow>

    @Query(
        """
        SELECT
            a.id,
            a.name,
            a.type,
            a.currencyCode,
            a.initialBalanceMinor,
            a.matchKeywords,
            a.isDefault,
            a.isArchived,
            a.sortOrder,
            a.createdAtEpochMs,
            a.initialBalanceMinor
                + COALESCE((
                    SELECT SUM(
                        CASE
                            WHEN t.type IN ('INCOME', 'REFUND') THEN t.accountDeltaMinor
                            WHEN t.type IN ('EXPENSE', 'TRANSFER') THEN -t.accountDeltaMinor
                            ELSE 0
                        END
                    )
                    FROM transactions t
                    WHERE t.isDeleted = 0 AND t.accountId = a.id
                ), 0)
                + COALESCE((
                    SELECT SUM(t.targetAmountMinor)
                    FROM transactions t
                    WHERE t.isDeleted = 0 AND t.type = 'TRANSFER' AND t.targetAccountId = a.id
                ), 0) AS currentBalanceMinor
        FROM accounts a
        WHERE a.id = :accountId
        LIMIT 1
        """
    )
    suspend fun getWithBalanceById(accountId: Long): AccountWithBalanceRow?
}

@Dao
interface CategoryDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(category: CategoryEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(categories: List<CategoryEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(categories: List<CategoryEntity>): List<Long>

    @Query("DELETE FROM categories")
    suspend fun deleteAll(): Int

    @Query("SELECT * FROM categories WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories WHERE kind = :kind AND name = :name LIMIT 1")
    suspend fun findByKindAndName(kind: String, name: String): CategoryEntity?

    @Query("SELECT * FROM categories WHERE kind = :kind ORDER BY sortOrder ASC, id ASC")
    fun observeByKind(kind: String): Flow<List<CategoryEntity>>

    @Query("SELECT * FROM categories ORDER BY kind ASC, sortOrder ASC, id ASC")
    suspend fun findAll(): List<CategoryEntity>

    @Query("SELECT * FROM categories ORDER BY kind ASC, sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun countAll(): Int
}

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(transaction: TransactionEntity): Long

    @Update
    suspend fun update(transaction: TransactionEntity): Int

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): TransactionEntity?

    /**
     * Intentionally queries across both active and soft-deleted records so re-delivered
     * notifications for a user-undone external trade do not resurrect a duplicate booking.
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE externalTradeNamespace = :namespace AND externalTradeNo = :tradeNo
        LIMIT 1
        """
    )
    suspend fun findByExternalTrade(namespace: String, tradeNo: String): TransactionEntity?

    /**
     * Intentionally queries across active and soft-deleted records so exact re-dispatches of
     * the same notification instance or unexited accessibility session do not re-book.
     */
    @Query(
        """
        SELECT * FROM transactions
        WHERE sourceChannel = :sourceChannel AND sourceInstanceKey = :instanceKey
        LIMIT 1
        """
    )
    suspend fun findBySourceInstanceKey(sourceChannel: String, instanceKey: String): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE isDeleted = 0
          AND occurredAtEpochMs BETWEEN :startMs AND :endMs
        ORDER BY occurredAtEpochMs DESC, id DESC
        """
    )
    suspend fun findRecentActiveCandidates(startMs: Long, endMs: Long): List<TransactionEntity>

    @Query(
        """
        SELECT * FROM transactions
        WHERE isDeleted = 0
          AND occurredAtEpochMs >= :startInclusiveMs
          AND occurredAtEpochMs < :endExclusiveMs
        ORDER BY occurredAtEpochMs DESC, id DESC
        """
    )
    fun observeActiveInRange(startInclusiveMs: Long, endExclusiveMs: Long): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE isDeleted = 0
        ORDER BY occurredAtEpochMs DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeRecentActive(limit: Int = 20): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE isDeleted = 0
          AND (accountId = :accountId OR targetAccountId = :accountId)
        ORDER BY occurredAtEpochMs DESC, id DESC
        """
    )
    fun observeActiveByAccount(accountId: Long): Flow<List<TransactionEntity>>

    @Query("SELECT COUNT(*) FROM transactions WHERE isDeleted = 0 AND reviewState = 'NEEDS_REVIEW'")
    fun observeNeedsReviewCount(): Flow<Int>

    @Query(
        """
        SELECT * FROM transactions
        WHERE isDeleted = 0 AND reviewState = 'NEEDS_REVIEW'
        ORDER BY occurredAtEpochMs DESC, id DESC
        """
    )
    fun observeNeedsReview(): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE isDeleted = 0
        ORDER BY occurredAtEpochMs DESC, id DESC
        """
    )
    suspend fun findAllActive(): List<TransactionEntity>

    @Query(
        """
        SELECT
            COALESCE(SUM(CASE WHEN type = 'EXPENSE' THEN originalAmountMinor ELSE 0 END), 0) AS totalExpenseMinor,
            COALESCE(SUM(CASE WHEN type = 'INCOME' THEN originalAmountMinor ELSE 0 END), 0) AS totalIncomeMinor,
            COALESCE(SUM(CASE WHEN type = 'REFUND' THEN originalAmountMinor ELSE 0 END), 0) AS totalRefundMinor
        FROM transactions
        WHERE isDeleted = 0
          AND originalCurrency = 'CNY'
          AND occurredAtEpochMs >= :startInclusiveMs
          AND occurredAtEpochMs < :endExclusiveMs
        """
    )
    fun observeMonthlySummary(startInclusiveMs: Long, endExclusiveMs: Long): Flow<MonthlySummaryRow>

    @Query(
        """
        SELECT
            COALESCE(SUM(CASE WHEN type = 'EXPENSE' THEN originalAmountMinor ELSE 0 END), 0) AS totalExpenseMinor,
            COALESCE(SUM(CASE WHEN type = 'INCOME' THEN originalAmountMinor ELSE 0 END), 0) AS totalIncomeMinor,
            COALESCE(SUM(CASE WHEN type = 'REFUND' THEN originalAmountMinor ELSE 0 END), 0) AS totalRefundMinor
        FROM transactions
        WHERE isDeleted = 0
          AND originalCurrency = 'CNY'
          AND occurredAtEpochMs >= :startInclusiveMs
          AND occurredAtEpochMs < :endExclusiveMs
        """
    )
    suspend fun getMonthlySummaryOnce(startInclusiveMs: Long, endExclusiveMs: Long): MonthlySummaryRow

    @Query("UPDATE transactions SET isDeleted = 1, updatedAtEpochMs = :updatedAtMs WHERE id = :id AND isDeleted = 0")
    suspend fun softDelete(id: Long, updatedAtMs: Long): Int

    @Query("UPDATE transactions SET isDeleted = 0, updatedAtEpochMs = :updatedAtMs WHERE id = :id AND isDeleted = 1")
    suspend fun restore(id: Long, updatedAtMs: Long): Int

    @Query(
        """
        UPDATE transactions
        SET duplicateCandidateOfId = :toId, updatedAtEpochMs = :updatedAtMs
        WHERE isDeleted = 0 AND duplicateCandidateOfId = :fromId
        """
    )
    suspend fun redirectDuplicateCandidateRefs(fromId: Long, toId: Long, updatedAtMs: Long): Int

    @Query(
        """
        UPDATE transactions
        SET duplicateCandidateOfId = NULL, updatedAtEpochMs = :updatedAtMs
        WHERE isDeleted = 0 AND duplicateCandidateOfId = :targetId
        """
    )
    suspend fun clearDuplicateCandidateRefs(targetId: Long, updatedAtMs: Long): Int

    @Query("DELETE FROM transactions")
    suspend fun deleteAll(): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(transactions: List<TransactionEntity>): List<Long>
}

@Dao
interface MerchantCategoryRuleDao {
    @Query(
        """
        SELECT * FROM merchant_category_rules
        WHERE merchantNormalized = :merchantNormalized AND transactionType = :transactionType
        LIMIT 1
        """
    )
    suspend fun find(merchantNormalized: String, transactionType: String): MerchantCategoryRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantCategoryRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rules: List<MerchantCategoryRuleEntity>)

    @Query(
        """
        DELETE FROM merchant_category_rules
        WHERE merchantNormalized = :merchantNormalized AND transactionType = :transactionType
        """
    )
    suspend fun delete(merchantNormalized: String, transactionType: String): Int

    @Query("SELECT * FROM merchant_category_rules ORDER BY updatedAtEpochMs DESC")
    fun observeAll(): Flow<List<MerchantCategoryRuleEntity>>

    @Query("DELETE FROM merchant_category_rules")
    suspend fun deleteAll(): Int
}

@Dao
interface ExchangeRateDao {
    @Query("SELECT * FROM exchange_rates WHERE currencyCode = :currencyCode LIMIT 1")
    suspend fun findByCurrency(currencyCode: String): ExchangeRateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rate: ExchangeRateEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(rates: List<ExchangeRateEntity>): List<Long>

    @Query("DELETE FROM exchange_rates")
    suspend fun deleteAll(): Int

    @Query("SELECT * FROM exchange_rates ORDER BY currencyCode ASC")
    fun observeAll(): Flow<List<ExchangeRateEntity>>

    @Query("SELECT * FROM exchange_rates ORDER BY currencyCode ASC")
    suspend fun findAll(): List<ExchangeRateEntity>
}

@Dao
interface CaptureLogDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(log: CaptureLogEntity): Long

    @Query("SELECT * FROM capture_logs WHERE id = :id LIMIT 1")
    suspend fun findById(id: Long): CaptureLogEntity?

    @Query(
        """
        UPDATE capture_logs
        SET status = :status, transactionId = :transactionId, reason = :reason
        WHERE id = :logId
        """
    )
    suspend fun updateResolution(
        logId: Long,
        status: String,
        transactionId: Long?,
        reason: String
    ): Int

    @Query("SELECT * FROM capture_logs ORDER BY capturedAtEpochMs DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int = MAX_RETAINED_LOGS): Flow<List<CaptureLogEntity>>

    @Query("SELECT * FROM capture_logs ORDER BY capturedAtEpochMs DESC, id DESC LIMIT :limit")
    suspend fun findRecentOnce(limit: Int = MAX_RETAINED_LOGS): List<CaptureLogEntity>

    @Query(
        """
        DELETE FROM capture_logs
        WHERE id NOT IN (
            SELECT id FROM capture_logs
            ORDER BY capturedAtEpochMs DESC, id DESC
            LIMIT :keepCount
        )
        """
    )
    suspend fun trimToLatest(keepCount: Int = MAX_RETAINED_LOGS): Int

    @Query("DELETE FROM capture_logs")
    suspend fun clearAll(): Int

    companion object {
        const val MAX_RETAINED_LOGS: Int = 300
    }
}
