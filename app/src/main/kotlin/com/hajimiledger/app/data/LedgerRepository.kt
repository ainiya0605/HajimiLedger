package com.hajimiledger.app.data

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import com.hajimiledger.app.data.db.AccountEntity
import com.hajimiledger.app.data.db.AccountWithBalanceRow
import com.hajimiledger.app.data.db.CaptureLogDao
import com.hajimiledger.app.data.db.CaptureLogEntity
import com.hajimiledger.app.data.db.CategoryEntity
import com.hajimiledger.app.data.db.ExchangeRateEntity
import com.hajimiledger.app.data.db.HajimiLedgerDatabase
import com.hajimiledger.app.data.db.LedgerDatabaseSeeder
import com.hajimiledger.app.data.db.MerchantCategoryRuleEntity
import com.hajimiledger.app.data.db.MonthlySummaryRow
import com.hajimiledger.app.data.db.TransactionEntity
import com.hajimiledger.core.model.AccountType
import com.hajimiledger.core.model.CaptureChannel
import com.hajimiledger.core.model.CaptureStatus
import com.hajimiledger.core.model.CurrencyConverter
import com.hajimiledger.core.model.CurrencySpec
import com.hajimiledger.core.model.InvalidExchangeRateException
import com.hajimiledger.core.model.InvalidMoneyAmountException
import com.hajimiledger.core.model.MoneyConstants
import com.hajimiledger.core.model.MoneyOverflowException
import com.hajimiledger.core.model.RateSource
import com.hajimiledger.core.model.ReviewReason
import com.hajimiledger.core.model.ReviewState
import com.hajimiledger.core.model.SourceChannel
import com.hajimiledger.core.model.SourceType
import com.hajimiledger.core.model.CategoryKind
import com.hajimiledger.core.model.TransactionType
import com.hajimiledger.core.parser.MerchantNormalizer
import com.hajimiledger.core.parser.ParsedTransactionCandidate
import com.hajimiledger.core.parser.RawCaptureEvent
import com.hajimiledger.core.parser.classify.AccountDescriptor
import com.hajimiledger.core.parser.classify.AccountMatchConfidence
import com.hajimiledger.core.parser.classify.AccountMatchResult
import com.hajimiledger.core.parser.classify.BankCardAutoDiscovery
import com.hajimiledger.core.parser.classify.CategoryDescriptor
import com.hajimiledger.core.parser.classify.DiscoveredBankCard
import com.hajimiledger.core.parser.classify.MerchantRuleKey
import com.hajimiledger.core.parser.dedup.DedupDecision
import com.hajimiledger.core.parser.dedup.DedupDecisionEngine
import com.hajimiledger.core.parser.dedup.ExistingTransactionSnapshot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class LedgerRepository(
    private val database: HajimiLedgerDatabase,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() }
) {
    private val writeMutex = Mutex()

    private val accountDao = database.accountDao()
    private val categoryDao = database.categoryDao()
    private val transactionDao = database.transactionDao()
    private val merchantRuleDao = database.merchantCategoryRuleDao()
    private val exchangeRateDao = database.exchangeRateDao()
    private val captureLogDao = database.captureLogDao()

    suspend fun ensureSeeded() {
        writeMutex.withLock {
            LedgerDatabaseSeeder.ensureSeeded(database, clockEpochMs())
        }
    }

    fun observeActiveAccountBalances(): Flow<List<AccountWithBalanceRow>> =
        accountDao.observeActiveWithBalances()

    suspend fun getActiveAccountBalances(): List<AccountWithBalanceRow> =
        accountDao.getActiveWithBalancesOnce()

    suspend fun getAccountWithBalance(accountId: Long): AccountWithBalanceRow? =
        accountDao.getWithBalanceById(accountId)

    fun observeTransactionsInRange(startInclusiveMs: Long, endExclusiveMs: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeActiveInRange(startInclusiveMs, endExclusiveMs)

    fun observeTransactionsByAccount(accountId: Long): Flow<List<TransactionEntity>> =
        transactionDao.observeActiveByAccount(accountId)

    suspend fun getRecentAccountIds(limit: Int = 10): List<Long> =
        transactionDao.findAllActive()
            .asSequence()
            .map { it.accountId }
            .distinct()
            .take(limit)
            .toList()

    fun observeRecentActiveTransactions(limit: Int = 20): Flow<List<TransactionEntity>> =
        transactionDao.observeRecentActive(limit)

    fun observeMonthlySummary(startInclusiveMs: Long, endExclusiveMs: Long): Flow<MonthlySummaryRow> =
        transactionDao.observeMonthlySummary(startInclusiveMs, endExclusiveMs)

    suspend fun getMonthlySummary(startInclusiveMs: Long, endExclusiveMs: Long): MonthlySummaryRow =
        transactionDao.getMonthlySummaryOnce(startInclusiveMs, endExclusiveMs)

    fun observeNeedsReviewCount(): Flow<Int> = transactionDao.observeNeedsReviewCount()

    fun observeNeedsReviewTransactions(): Flow<List<TransactionEntity>> = transactionDao.observeNeedsReview()

    fun observeAllCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    fun observeExchangeRates(): Flow<List<ExchangeRateEntity>> = exchangeRateDao.observeAll()

    fun observeMerchantCategoryRules(): Flow<List<MerchantCategoryRuleEntity>> = merchantRuleDao.observeAll()

    fun observeCaptureLogs(limit: Int = CaptureLogDao.MAX_RETAINED_LOGS): Flow<List<CaptureLogEntity>> =
        captureLogDao.observeRecent(limit)

    suspend fun getTransactionById(id: Long): TransactionEntity? = transactionDao.findById(id)

    suspend fun getTransactionDisplayInfo(id: Long): TransactionDisplayInfo? {
        val tx = transactionDao.findById(id) ?: return null
        val account = accountDao.findById(tx.accountId)
        val category = tx.categoryId?.let { categoryDao.findById(it) }
        return TransactionDisplayInfo(
            transactionId = tx.id,
            type = TransactionType.valueOf(tx.type),
            originalAmountMinor = tx.originalAmountMinor,
            originalCurrency = CurrencySpec.of(tx.originalCurrency),
            bookedAmountMinor = tx.bookedAmountMinor,
            merchantDisplay = tx.merchantNormalized.ifBlank { tx.merchantRaw.ifBlank { tx.sourceChannel } },
            categoryName = category?.name ?: if (tx.type == TransactionType.TRANSFER.name) "内部转账" else "未分类",
            accountName = account?.name ?: "默认账户",
            reviewState = ReviewState.valueOf(tx.reviewState),
            reviewReason = tx.reviewReason?.let { ReviewReason.valueOf(it) },
            sourceChannel = tx.sourceChannel
        )
    }

    suspend fun getActiveAccountDescriptors(): List<AccountDescriptor> =
        accountDao.findAllActive().map { acc ->
            AccountDescriptor(
                id = acc.id,
                name = acc.name,
                type = AccountType.valueOf(acc.type),
                matchKeywords = KeywordJsonCodec.decode(acc.matchKeywords),
                isDefault = acc.isDefault
            )
        }

    suspend fun getAllCategoryDescriptors(): List<CategoryDescriptor> =
        categoryDao.findAll().map { cat ->
            CategoryDescriptor(
                id = cat.id,
                name = cat.name,
                kind = CategoryKind.valueOf(cat.kind)
            )
        }

    suspend fun getLearnedCategoryRuleMap(): Map<MerchantRuleKey, Long> =
        merchantRuleDao.observeAll().first().associate { rule ->
            MerchantRuleKey(
                merchantNormalized = rule.merchantNormalized,
                transactionType = TransactionType.valueOf(rule.transactionType)
            ) to rule.categoryId
        }

    suspend fun getMerchantCategoryRule(
        merchantNormalized: String,
        transactionType: TransactionType
    ): MerchantCategoryRuleEntity? = merchantRuleDao.find(merchantNormalized, transactionType.name)

    suspend fun createAccount(
        name: String,
        type: AccountType,
        currency: CurrencySpec = CurrencySpec.CNY,
        initialBalanceMinor: Long = 0L,
        matchKeywords: List<String> = emptyList(),
        isDefault: Boolean = false,
        sortOrder: Int = 100
    ): Long = writeMutex.withLock {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            throw InvalidLedgerOperationException("Account name must not be blank")
        }
        if (initialBalanceMinor < -MoneyConstants.MAX_AMOUNT_MINOR ||
            initialBalanceMinor > MoneyConstants.MAX_AMOUNT_MINOR
        ) {
            throw MoneyOverflowException("Initial balance out of safe range: $initialBalanceMinor")
        }
        database.withTransaction {
            if (isDefault) {
                accountDao.clearDefaultFlag()
            }
            accountDao.insert(
                AccountEntity(
                    name = trimmedName,
                    type = type.name,
                    currencyCode = currency.code,
                    initialBalanceMinor = initialBalanceMinor,
                    matchKeywords = KeywordJsonCodec.encode(matchKeywords),
                    isDefault = isDefault,
                    isArchived = false,
                    sortOrder = sortOrder,
                    createdAtEpochMs = clockEpochMs()
                )
            )
        }
    }

    /**
     * Calibrates an account's current balance to [targetBalanceMinor] by adjusting its initialBalanceMinor
     * inside a write transaction, keeping transaction history intact and balances strictly consistent.
     */
    suspend fun calibrateAccountBalance(accountId: Long, targetBalanceMinor: Long) = writeMutex.withLock {
        if (targetBalanceMinor < -MoneyConstants.MAX_AMOUNT_MINOR ||
            targetBalanceMinor > MoneyConstants.MAX_AMOUNT_MINOR
        ) {
            throw MoneyOverflowException("Target balance out of safe range: $targetBalanceMinor")
        }
        database.withTransaction {
            val row = accountDao.getWithBalanceById(accountId)
                ?: throw EntityNotFoundException("Account not found: $accountId")
            val entity = accountDao.findById(accountId)
                ?: throw EntityNotFoundException("Account not found: $accountId")
            val delta = try {
                Math.subtractExact(targetBalanceMinor, row.currentBalanceMinor)
            } catch (e: ArithmeticException) {
                throw MoneyOverflowException("Balance calibration delta overflow", e)
            }
            val newInitial = try {
                Math.addExact(entity.initialBalanceMinor, delta)
            } catch (e: ArithmeticException) {
                throw MoneyOverflowException("Calibrated initialBalanceMinor overflow", e)
            }
            if (newInitial < -MoneyConstants.MAX_AMOUNT_MINOR || newInitial > MoneyConstants.MAX_AMOUNT_MINOR) {
                throw MoneyOverflowException("Calibrated initialBalanceMinor out of safe range: $newInitial")
            }
            accountDao.update(entity.copy(initialBalanceMinor = newInitial))
        }
    }

    /**
     * Updates the local reference rate table ONLY. Historical transactions keep their immutable snapshot.
     */
    suspend fun updateReferenceRate(currency: CurrencySpec, rateToCnyMicros: Long) = writeMutex.withLock {
        if (currency == CurrencySpec.CNY) {
            throw InvalidExchangeRateException("Base currency CNY rate is fixed at ${MoneyConstants.RATE_SCALE_MICROS}")
        }
        if (rateToCnyMicros <= 0L) {
            throw InvalidExchangeRateException("Exchange rate must be strictly positive, got $rateToCnyMicros")
        }
        exchangeRateDao.upsert(
            ExchangeRateEntity(
                currencyCode = currency.code,
                rateToCnyMicros = rateToCnyMicros,
                updatedAtEpochMs = clockEpochMs()
            )
        )
    }

    suspend fun recordManualTransaction(request: ManualTransactionRequest): Long = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            insertManualTransactionLocked(request, now, isUserEdited = false)
        }
    }

    /**
     * Atomically records a manual transaction and an optional transfer fee expense inside one
     * database transaction so both either commit together or roll back together.
     * Returns all created transaction IDs (primary first, optional fee second).
     */
    suspend fun recordManualTransactionWithOptionalFee(
        request: ManualTransactionRequest,
        feeMinor: Long = 0L,
        feeCategoryId: Long? = null
    ): List<Long> = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val primaryId = insertManualTransactionLocked(request, now, isUserEdited = false)
            if (request.type == TransactionType.TRANSFER && feeMinor > 0L) {
                val resolvedFeeCatId = feeCategoryId
                    ?: categoryDao.findByKindAndName(CategoryKind.EXPENSE.name, "其他支出")?.id
                    ?: throw InvalidLedgerOperationException("Missing expense category for transfer fee")
                val feeId = insertManualTransactionLocked(
                    request = ManualTransactionRequest(
                        type = TransactionType.EXPENSE,
                        originalAmountMinor = feeMinor,
                        originalCurrency = request.originalCurrency,
                        accountId = request.accountId,
                        categoryId = resolvedFeeCatId,
                        merchantRaw = "转账手续费",
                        merchantNormalized = "转账手续费",
                        note = "转账 #$primaryId 手续费",
                        occurredAtEpochMs = request.occurredAtEpochMs
                    ),
                    now = now,
                    isUserEdited = false
                )
                listOf(primaryId, feeId)
            } else {
                listOf(primaryId)
            }
        }
    }

    /**
     * Atomically completes a PENDING_USER_INPUT capture log (e.g., foreign-currency transaction
     * missing local exchange rate): optionally persists the user's reference rate, books the
     * transaction, learns the merchant->category rule, and updates the capture log to BOOKED.
     */
    suspend fun resolvePendingCaptureLog(
        logId: Long,
        request: ManualTransactionRequest,
        saveRateToCnyMicros: Long? = null
    ): Long = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val log = captureLogDao.findById(logId)
                ?: throw EntityNotFoundException("Capture log not found: $logId")
            if (log.status != CaptureStatus.PENDING_USER_INPUT.name) {
                throw InvalidLedgerOperationException("Capture log #$logId is not pending user input")
            }
            if (saveRateToCnyMicros != null && request.originalCurrency != CurrencySpec.CNY) {
                if (saveRateToCnyMicros <= 0L) {
                    throw InvalidExchangeRateException("Exchange rate must be strictly positive, got $saveRateToCnyMicros")
                }
                exchangeRateDao.upsert(
                    ExchangeRateEntity(
                        currencyCode = request.originalCurrency.code,
                        rateToCnyMicros = saveRateToCnyMicros,
                        updatedAtEpochMs = now
                    )
                )
            }
            val insertedId = insertManualTransactionLocked(request, now, isUserEdited = true)
            val norm = request.merchantNormalized.trim()
            if (request.categoryId != null &&
                request.type != TransactionType.TRANSFER &&
                norm.isNotEmpty() &&
                norm !in GENERIC_MERCHANTS
            ) {
                learnMerchantCategoryLocked(norm, request.type, request.categoryId, now)
            }
            captureLogDao.updateResolution(
                logId = logId,
                status = CaptureStatus.BOOKED.name,
                transactionId = insertedId,
                reason = "User completed pending capture"
            )
            insertedId
        }
    }

    private suspend fun insertManualTransactionLocked(
        request: ManualTransactionRequest,
        now: Long,
        isUserEdited: Boolean
    ): Long {
        validateManualAmount(request.originalAmountMinor)
        val account = accountDao.findById(request.accountId)
            ?: throw EntityNotFoundException("Account not found: ${request.accountId}")
        val accountCurrency = CurrencySpec.of(account.currencyCode)

        validateCategoryForType(request.type, request.categoryId)
        val targetAccount = validateTransferAccounts(request.type, account, request.targetAccountId)

        val monetary = resolveMonetaryBooking(
            type = request.type,
            originalAmountMinor = request.originalAmountMinor,
            originalCurrency = request.originalCurrency,
            accountCurrency = accountCurrency,
            bankConfirmedBaseMinor = null,
            userConfirmedBaseMinor = request.userConfirmedBaseMinor,
            explicitAccountDeltaMinor = request.explicitAccountDeltaMinor,
            explicitAccountCurrency = if (request.explicitAccountDeltaMinor != null) accountCurrency else null
        )

        val resolvedTargetAmount = resolveTransferTargetAmount(
            type = request.type,
            fromCurrency = accountCurrency,
            toCurrency = targetAccount?.let { CurrencySpec.of(it.currencyCode) },
            sourceDeltaMinor = monetary.accountDeltaMinor,
            providedTargetAmountMinor = request.targetAmountMinor
        )

        val entity = TransactionEntity(
            type = request.type.name,
            originalAmountMinor = request.originalAmountMinor,
            originalCurrency = request.originalCurrency.code,
            bookedAmountMinor = monetary.bookedBaseMinor,
            bookedCurrency = MoneyConstants.BASE_CURRENCY_CODE,
            exchangeRateMicros = monetary.exchangeRateMicros,
            rateSource = monetary.rateSource.name,
            accountId = account.id,
            accountDeltaMinor = monetary.accountDeltaMinor,
            targetAccountId = targetAccount?.id,
            targetAmountMinor = resolvedTargetAmount,
            categoryId = request.categoryId,
            merchantRaw = request.merchantRaw.trim(),
            merchantNormalized = request.merchantNormalized.trim(),
            note = request.note.trim(),
            occurredAtEpochMs = request.occurredAtEpochMs,
            sourceType = SourceType.MANUAL.name,
            sourceChannel = SourceChannel.MANUAL.name,
            externalTradeNamespace = null,
            externalTradeNo = null,
            sourceInstanceKey = null,
            dedupKey = null,
            isUserEdited = isUserEdited,
            reviewState = monetary.reviewState.name,
            reviewReason = monetary.reviewReason?.name,
            duplicateCandidateOfId = null,
            isDeleted = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now
        )
        val insertedId = transactionDao.insert(entity)
        if (request.learnCategoryRule &&
            request.categoryId != null &&
            request.type != TransactionType.TRANSFER
        ) {
            val norm = request.merchantNormalized.trim()
            if (norm.isNotEmpty() && norm !in GENERIC_MERCHANTS) {
                learnMerchantCategoryLocked(norm, request.type, request.categoryId, now)
            }
        }
        return insertedId
    }

    suspend fun updateTransaction(request: UpdateTransactionRequest) = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val existing = transactionDao.findById(request.transactionId)
                ?: throw EntityNotFoundException("Transaction not found: ${request.transactionId}")
            if (existing.isDeleted) {
                throw InvalidLedgerOperationException("Cannot update a soft-deleted transaction: ${request.transactionId}")
            }
            validateManualAmount(request.originalAmountMinor)
            val account = accountDao.findById(request.accountId)
                ?: throw EntityNotFoundException("Account not found: ${request.accountId}")
            val accountCurrency = CurrencySpec.of(account.currencyCode)

            validateCategoryForType(request.type, request.categoryId)
            val targetAccount = validateTransferAccounts(request.type, account, request.targetAccountId)

            val sameOriginAmountAndCurrency =
                request.originalAmountMinor == existing.originalAmountMinor &&
                    request.originalCurrency.code == existing.originalCurrency
            val sameAccount = request.accountId == existing.accountId

            val monetary = if (sameOriginAmountAndCurrency &&
                request.userConfirmedBaseMinor == null &&
                request.explicitAccountDeltaMinor == null &&
                sameAccount
            ) {
                ResolvedMonetaryBooking(
                    bookedBaseMinor = existing.bookedAmountMinor,
                    exchangeRateMicros = existing.exchangeRateMicros,
                    rateSource = RateSource.valueOf(existing.rateSource),
                    accountDeltaMinor = existing.accountDeltaMinor,
                    reviewState = ReviewState.valueOf(existing.reviewState),
                    reviewReason = existing.reviewReason?.let { ReviewReason.valueOf(it) }
                )
            } else if (sameOriginAmountAndCurrency &&
                request.userConfirmedBaseMinor == null
            ) {
                // Preserve historical base-currency snapshot when only account or explicitAccountDelta changed
                val preservedBase = existing.bookedAmountMinor
                val preservedRate = existing.exchangeRateMicros
                val preservedRateSource = RateSource.valueOf(existing.rateSource)
                val (newDelta, newState, newReason) = resolveAccountDeltaOnly(
                    type = request.type,
                    originalAmountMinor = request.originalAmountMinor,
                    originalCurrency = request.originalCurrency,
                    bookedBaseMinor = preservedBase,
                    accountCurrency = accountCurrency,
                    explicitAccountDeltaMinor = request.explicitAccountDeltaMinor,
                    explicitAccountCurrency = if (request.explicitAccountDeltaMinor != null) accountCurrency else null
                )
                ResolvedMonetaryBooking(
                    bookedBaseMinor = preservedBase,
                    exchangeRateMicros = preservedRate,
                    rateSource = preservedRateSource,
                    accountDeltaMinor = newDelta,
                    reviewState = newState,
                    reviewReason = newReason
                )
            } else {
                resolveMonetaryBooking(
                    type = request.type,
                    originalAmountMinor = request.originalAmountMinor,
                    originalCurrency = request.originalCurrency,
                    accountCurrency = accountCurrency,
                    bankConfirmedBaseMinor = null,
                    userConfirmedBaseMinor = request.userConfirmedBaseMinor,
                    explicitAccountDeltaMinor = request.explicitAccountDeltaMinor,
                    explicitAccountCurrency = if (request.explicitAccountDeltaMinor != null) accountCurrency else null
                )
            }

            val resolvedTargetAmount = resolveTransferTargetAmount(
                type = request.type,
                fromCurrency = accountCurrency,
                toCurrency = targetAccount?.let { CurrencySpec.of(it.currencyCode) },
                sourceDeltaMinor = monetary.accountDeltaMinor,
                providedTargetAmountMinor = request.targetAmountMinor
            )

            val normalizedMerchant = request.merchantNormalized.trim()
            val updated = existing.copy(
                type = request.type.name,
                originalAmountMinor = request.originalAmountMinor,
                originalCurrency = request.originalCurrency.code,
                bookedAmountMinor = monetary.bookedBaseMinor,
                exchangeRateMicros = monetary.exchangeRateMicros,
                rateSource = monetary.rateSource.name,
                accountId = account.id,
                accountDeltaMinor = monetary.accountDeltaMinor,
                targetAccountId = targetAccount?.id,
                targetAmountMinor = resolvedTargetAmount,
                categoryId = request.categoryId,
                merchantRaw = request.merchantRaw.trim(),
                merchantNormalized = normalizedMerchant,
                note = request.note.trim(),
                occurredAtEpochMs = request.occurredAtEpochMs,
                isUserEdited = true,
                reviewState = monetary.reviewState.name,
                reviewReason = monetary.reviewReason?.name,
                updatedAtEpochMs = now
            )
            transactionDao.update(updated)

            if (request.type != TransactionType.TRANSFER &&
                request.categoryId != null &&
                request.categoryId != existing.categoryId &&
                normalizedMerchant.isNotEmpty() &&
                normalizedMerchant !in GENERIC_MERCHANTS
            ) {
                learnMerchantCategoryLocked(normalizedMerchant, request.type, request.categoryId, now)
            }
        }
    }

    suspend fun softDeleteTransactions(ids: List<Long>): Int = writeMutex.withLock {
        val distinctIds = ids.distinct()
        if (distinctIds.isEmpty()) return@withLock 0
        val now = clockEpochMs()
        database.withTransaction {
            var count = 0
            for (id in distinctIds) {
                if (transactionDao.softDelete(id, now) > 0) {
                    transactionDao.clearDuplicateCandidateRefs(id, now)
                    count++
                }
            }
            count
        }
    }

    suspend fun softDeleteTransaction(id: Long): Boolean = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val changed = transactionDao.softDelete(id, now) > 0
            if (changed) {
                transactionDao.clearDuplicateCandidateRefs(id, now)
            }
            changed
        }
    }

    suspend fun restoreTransaction(id: Long): Boolean = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val existing = transactionDao.findById(id) ?: return@withTransaction false
            if (!existing.isDeleted) return@withTransaction false
            if (existing.reviewReason == ReviewReason.MERGED_INTO_CANDIDATE.name) {
                throw InvalidLedgerOperationException(
                    "Cannot restore transaction $id because it was already merged into #${existing.duplicateCandidateOfId}"
                )
            }
            transactionDao.restore(id, now) > 0
        }
    }

    /**
     * Review state machine Operation 1 (SPEC.md §4.4.3): Keep a NEEDS_REVIEW transaction as separate.
     */
    suspend fun keepReviewTransactionSeparate(
        transactionId: Long,
        correctedBaseMinor: Long? = null,
        correctedAccountDeltaMinor: Long? = null
    ) = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val existing = transactionDao.findById(transactionId)
                ?: throw EntityNotFoundException("Transaction not found: $transactionId")
            if (existing.isDeleted) {
                throw InvalidLedgerOperationException("Cannot confirm a soft-deleted transaction: $transactionId")
            }
            val origCurrency = CurrencySpec.of(existing.originalCurrency)
            val account = accountDao.findById(existing.accountId)
                ?: throw EntityNotFoundException("Account not found: ${existing.accountId}")
            val accCurrency = CurrencySpec.of(account.currencyCode)

            var newBooked = existing.bookedAmountMinor
            var newRate = existing.exchangeRateMicros
            var newRateSource = existing.rateSource
            var newAccountDelta = existing.accountDeltaMinor

            if (correctedBaseMinor != null) {
                validateManualAmount(correctedBaseMinor)
                newRate = CurrencyConverter.deriveExchangeRateMicros(
                    originalAmountMinor = existing.originalAmountMinor,
                    originalCurrency = origCurrency,
                    bookedBaseMinor = correctedBaseMinor
                )
                newBooked = correctedBaseMinor
                newRateSource = RateSource.USER_CONFIRMED.name
                if (accCurrency == CurrencySpec.CNY && correctedAccountDeltaMinor == null) {
                    newAccountDelta = correctedBaseMinor
                }
            }

            if (correctedAccountDeltaMinor != null) {
                if (correctedAccountDeltaMinor < 0L || correctedAccountDeltaMinor > MoneyConstants.MAX_AMOUNT_MINOR) {
                    throw InvalidMoneyAmountException("Invalid correctedAccountDeltaMinor: $correctedAccountDeltaMinor")
                }
                newAccountDelta = correctedAccountDeltaMinor
                if (newRateSource == RateSource.ESTIMATED_LOCAL_RATE.name) {
                    newRateSource = RateSource.USER_CONFIRMED.name
                }
            }

            transactionDao.update(
                existing.copy(
                    bookedAmountMinor = newBooked,
                    exchangeRateMicros = newRate,
                    rateSource = newRateSource,
                    accountDeltaMinor = newAccountDelta,
                    reviewState = ReviewState.CONFIRMED.name,
                    reviewReason = null,
                    duplicateCandidateOfId = null,
                    isUserEdited = true,
                    updatedAtEpochMs = now
                )
            )
        }
    }

    /**
     * Review state machine Operation 2 (SPEC.md §4.4.3): Discard a suspected duplicate transaction.
     */
    suspend fun discardReviewTransaction(transactionId: Long) = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val existing = transactionDao.findById(transactionId)
                ?: throw EntityNotFoundException("Transaction not found: $transactionId")
            if (existing.isDeleted) return@withTransaction
            transactionDao.update(
                existing.copy(
                    isDeleted = true,
                    reviewState = ReviewState.CONFIRMED.name,
                    updatedAtEpochMs = now
                )
            )
            transactionDao.clearDuplicateCandidateRefs(transactionId, now)
        }
    }

    /**
     * Review state machine Operation 3 (SPEC.md §4.4.3): Atomically merge [sourceId] into [targetId],
     * enriching non-user-edited fields on target, soft-deleting source, and redirecting candidate references.
     */
    suspend fun mergeReviewTransactionInto(sourceId: Long, targetId: Long) = writeMutex.withLock {
        if (sourceId == targetId) {
            throw InvalidLedgerOperationException("Cannot merge transaction $sourceId into itself")
        }
        val now = clockEpochMs()
        database.withTransaction {
            val source = transactionDao.findById(sourceId)
                ?: throw EntityNotFoundException("Source transaction not found: $sourceId")
            val target = transactionDao.findById(targetId)
                ?: throw EntityNotFoundException("Target transaction not found: $targetId")
            if (source.isDeleted || target.isDeleted) {
                throw InvalidLedgerOperationException("Both source and target must be active to merge")
            }
            if (source.type != target.type) {
                throw InvalidLedgerOperationException(
                    "Cannot merge transactions with different types: ${source.type} vs ${target.type}"
                )
            }
            if (source.type == TransactionType.TRANSFER.name) {
                throw InvalidLedgerOperationException("TRANSFER transactions cannot be merged")
            }
            if (!CrossChannelLinkagePolicy.isEligibleManualReviewMerge(source, target)) {
                throw InvalidLedgerOperationException(
                    "Transaction $sourceId is not eligible to merge into $targetId (channel, amount, time window, or merchant mismatch)"
                )
            }

            val updatedTarget = applyEnrichmentFromEntity(target, source, now)
            transactionDao.update(updatedTarget)

            transactionDao.update(
                source.copy(
                    isDeleted = true,
                    reviewState = ReviewState.CONFIRMED.name,
                    reviewReason = ReviewReason.MERGED_INTO_CANDIDATE.name,
                    duplicateCandidateOfId = targetId,
                    updatedAtEpochMs = now
                )
            )
            transactionDao.redirectDuplicateCandidateRefs(fromId = sourceId, toId = targetId, updatedAtMs = now)
            // Ensure target never points to itself if it previously referenced source.
            val refreshedTarget = transactionDao.findById(targetId)
            if (refreshedTarget != null && refreshedTarget.duplicateCandidateOfId == targetId) {
                transactionDao.update(refreshedTarget.copy(duplicateCandidateOfId = null, updatedAtEpochMs = now))
            }
        }
    }

    /**
     * Read-only preview for Mode B (Floating Confirmation Popup, SPEC.md §5.1):
     * Evaluates DedupDecisionEngine WITHOUT inserting into `transactions`.
     */
    suspend fun previewAutoCapture(
        candidate: ParsedTransactionCandidate,
        rawEvent: RawCaptureEvent,
        accountMatch: AccountMatchResult,
        categoryId: Long?
    ): AutoCapturePreview {
        val existingSnapshots = loadSnapshotsForDedupLocked(candidate)
        val estimatedBase = computeBaseForCandidateLocked(candidate)
        val decision = DedupDecisionEngine.decide(
            incoming = candidate,
            incomingAccountId = accountMatch.accountId,
            incomingAccountConfidence = accountMatch.confidence,
            incomingBaseEstimateOrConfirmedMinor = estimatedBase,
            existingRecords = existingSnapshots
        )
        when (decision) {
            is DedupDecision.IgnoreDeletedTrade -> {
                recordCaptureLog(
                    channel = candidate.captureChannel,
                    packageName = rawEvent.packageName,
                    title = rawEvent.title,
                    content = rawEvent.text,
                    status = CaptureStatus.IGNORED_DELETED_TRADE,
                    matchedRuleId = candidate.matchedRuleId,
                    transactionId = decision.existingTransactionId,
                    reason = decision.reason
                )
                return AutoCapturePreview.SkipDuplicate(decision.existingTransactionId, isDeletedTrade = true)
            }
            is DedupDecision.IgnoreDuplicate -> {
                recordCaptureLog(
                    channel = candidate.captureChannel,
                    packageName = rawEvent.packageName,
                    title = rawEvent.title,
                    content = rawEvent.text,
                    status = CaptureStatus.IGNORED_DUP,
                    matchedRuleId = candidate.matchedRuleId,
                    transactionId = decision.existingTransactionId,
                    reason = decision.reason
                )
                return AutoCapturePreview.SkipDuplicate(decision.existingTransactionId, isDeletedTrade = false)
            }
            is DedupDecision.MergeInto -> {
                val account = accountDao.findById(accountMatch.accountId)
                val category = categoryId?.let { categoryDao.findById(it) }
                return AutoCapturePreview.ShowDraft(
                    PendingCaptureDraft(
                        candidate = candidate,
                        rawEvent = rawEvent,
                        suggestedAccountId = accountMatch.accountId,
                        suggestedAccountName = account?.name ?: "默认账户",
                        accountMatch = accountMatch,
                        suggestedCategoryId = categoryId,
                        suggestedCategoryName = category?.name,
                        estimatedBaseMinor = estimatedBase,
                        reviewState = ReviewState.CONFIRMED,
                        reviewReason = null,
                        mergeCandidateTransactionId = decision.targetTransactionId,
                        isMissingRequiredRate = false
                    )
                )
            }
            is DedupDecision.BookNeedsReview -> {
                val account = accountDao.findById(accountMatch.accountId)
                val category = categoryId?.let { categoryDao.findById(it) }
                return AutoCapturePreview.ShowDraft(
                    PendingCaptureDraft(
                        candidate = candidate,
                        rawEvent = rawEvent,
                        suggestedAccountId = accountMatch.accountId,
                        suggestedAccountName = account?.name ?: "默认账户",
                        accountMatch = accountMatch,
                        suggestedCategoryId = categoryId,
                        suggestedCategoryName = category?.name,
                        estimatedBaseMinor = estimatedBase,
                        reviewState = ReviewState.NEEDS_REVIEW,
                        reviewReason = decision.reason,
                        mergeCandidateTransactionId = decision.duplicateCandidateOfId,
                        isMissingRequiredRate = false
                    )
                )
            }
            DedupDecision.BookConfirmed -> {
                val account = accountDao.findById(accountMatch.accountId)
                val category = categoryId?.let { categoryDao.findById(it) }
                val missingRate = estimatedBase == null || isTriCurrencyMissingRateLocked(candidate, account)
                val triEstimated = !missingRate && isTriCurrencyEstimated(candidate, account)
                return AutoCapturePreview.ShowDraft(
                    PendingCaptureDraft(
                        candidate = candidate,
                        rawEvent = rawEvent,
                        suggestedAccountId = accountMatch.accountId,
                        suggestedAccountName = account?.name ?: "默认账户",
                        accountMatch = accountMatch,
                        suggestedCategoryId = categoryId,
                        suggestedCategoryName = category?.name,
                        estimatedBaseMinor = estimatedBase,
                        reviewState = if (triEstimated) ReviewState.NEEDS_REVIEW else ReviewState.CONFIRMED,
                        reviewReason = if (triEstimated) ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED else null,
                        mergeCandidateTransactionId = null,
                        isMissingRequiredRate = false
                    )
                )
            }
        }
    }

    /**
     * Checks whether any non-deleted automatic (notification or accessibility) transaction
     * occurred at or after [sinceEpochMs]. Used to suppress delayed manual-entry prompts when
     * a bank push notification already booked the transaction automatically.
     */
    suspend fun hasRecentAutoTransactionSince(sinceEpochMs: Long): Boolean {
        val recent = transactionDao.findRecentActiveCandidates(sinceEpochMs, Long.MAX_VALUE)
        return recent.any {
            it.sourceType == SourceType.NOTIFICATION.name ||
                it.sourceType == SourceType.ACCESSIBILITY.name ||
                it.sourceType == SourceType.MERGED.name
        }
    }

    /**
     * Atomically enriches a just-booked Accessibility burst transaction when a follow-up frame
     * (e.g. Alipay tap-to-pay frame #2 rendering "付款方式：工商银行储蓄卡(8601)" 1.5s later)
     * supplies higher-confidence account info or a more specific merchant name.
     * NEVER inserts a duplicate transaction and NEVER overwrites user-edited or deleted records.
     */
    suspend fun enrichAccessibilityBurstTransaction(
        targetTransactionId: Long,
        candidate: ParsedTransactionCandidate,
        rawEvent: RawCaptureEvent,
        accountMatch: AccountMatchResult,
        categoryId: Long?
    ): AutoCommitResult = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val target = transactionDao.findById(targetTransactionId)
                ?: return@withTransaction AutoCommitResult.IgnoredDuplicate(targetTransactionId)
            if (target.isDeleted || target.isUserEdited) {
                return@withTransaction AutoCommitResult.IgnoredDuplicate(targetTransactionId)
            }
            val existingConfidence = AccountMatchConfidence.entries
                .firstOrNull { it.name == target.accountMatchConfidence }
                ?: AccountMatchConfidence.FALLBACK_DEFAULT
            val discoveredCard = if (accountMatch.confidence.rank < AccountMatchConfidence.PAYMENT_METHOD_KEYWORD.rank) {
                BankCardAutoDiscovery.extractCardSpec(
                    accountHint = candidate.accountHint,
                    rawTitle = rawEvent.title,
                    rawContent = rawEvent.text,
                    sourceChannel = candidate.sourceChannel
                )
            } else {
                null
            }
            val incomingAccountBetter = (accountMatch.accountId != target.accountId &&
                accountMatch.confidence.rank > existingConfidence.rank) ||
                (discoveredCard != null && AccountMatchConfidence.CARD_TAIL.rank > existingConfidence.rank)
            val incomingMerchantBetter = MerchantNormalizer.isGeneric(target.merchantNormalized) &&
                !MerchantNormalizer.isGeneric(candidate.merchantNormalized)
            if (!incomingAccountBetter && !incomingMerchantBetter) {
                return@withTransaction AutoCommitResult.IgnoredDuplicate(targetTransactionId)
            }
            val sourceType = when (candidate.captureChannel) {
                CaptureChannel.NOTIFICATION -> SourceType.NOTIFICATION
                CaptureChannel.ACCESSIBILITY -> SourceType.ACCESSIBILITY
            }
            val request = AutoCaptureCommitRequest(
                type = candidate.type,
                originalAmountMinor = candidate.originalAmountMinor,
                originalCurrency = candidate.originalCurrency,
                accountId = accountMatch.accountId,
                categoryId = categoryId,
                bankConfirmedBaseMinor = candidate.bankConfirmedBaseMinor,
                merchantRaw = candidate.merchantRaw,
                merchantNormalized = candidate.merchantNormalized,
                occurredAtEpochMs = candidate.occurredAtEpochMs,
                sourceType = sourceType,
                sourceChannel = candidate.sourceChannel,
                captureChannel = candidate.captureChannel,
                packageName = rawEvent.packageName,
                externalTradeNamespace = candidate.externalTradeNamespace,
                externalTradeNo = candidate.externalTradeNo,
                sourceInstanceKey = candidate.sourceInstanceKey,
                matchedRuleId = candidate.matchedRuleId,
                rawTitle = rawEvent.title,
                rawContent = rawEvent.text,
                upgradeMerchantIfBetter = incomingMerchantBetter,
                upgradeAccountIfBetter = incomingAccountBetter,
                accountMatchConfidence = accountMatch.confidence,
                discoveredBankCard = discoveredCard
            )
            enrichTargetInTransactionLocked(
                target = target,
                request = request,
                nowEpochMs = now
            )
        }
    }

    /**
     * Unified atomic ingestion running DedupDecisionEngine INSIDE the writeMutex + Room write transaction,
     * eliminating any TOCTOU race between NotificationListenerService and AccessibilityService.
     */
    suspend fun ingestParsedCandidate(
        candidate: ParsedTransactionCandidate,
        rawEvent: RawCaptureEvent,
        accountMatch: AccountMatchResult,
        categoryId: Long?,
        userConfirmation: FloatingUserConfirmation? = null
    ): AutoCommitResult {
        val chosenAccountId = userConfirmation?.accountId ?: accountMatch.accountId
        val chosenCategoryId = userConfirmation?.categoryId ?: categoryId
        val chosenNote = userConfirmation?.note.orEmpty()
        val discoveredCard = if (userConfirmation?.userModified != true &&
            accountMatch.confidence.rank < AccountMatchConfidence.PAYMENT_METHOD_KEYWORD.rank
        ) {
            BankCardAutoDiscovery.extractCardSpec(
                accountHint = candidate.accountHint,
                rawTitle = rawEvent.title,
                rawContent = rawEvent.text,
                sourceChannel = candidate.sourceChannel
            )
        } else {
            null
        }
        val effectiveConfidence = if (userConfirmation?.userModified == true) {
            AccountMatchConfidence.CARD_TAIL
        } else {
            accountMatch.confidence
        }
        val sourceType = when (candidate.captureChannel) {
            CaptureChannel.NOTIFICATION -> SourceType.NOTIFICATION
            CaptureChannel.ACCESSIBILITY -> SourceType.ACCESSIBILITY
        }

        // Run DedupDecisionEngine + commit under the SAME writeMutex & Room transaction
        return writeMutex.withLock {
            val now = clockEpochMs()
            validateExternalTradePair(candidate.externalTradeNamespace, candidate.externalTradeNo)
            val snapshots = loadSnapshotsForDedupLocked(candidate)
            val incomingBaseEstimate = computeBaseForCandidateLocked(candidate)

            val decision = if (userConfirmation?.mergeIntoTransactionId != null) {
                DedupDecision.MergeInto(
                    targetTransactionId = userConfirmation.mergeIntoTransactionId,
                    upgradeMerchant = true,
                    upgradeAccount = userConfirmation.userModified
                )
            } else {
                DedupDecisionEngine.decide(
                    incoming = candidate,
                    incomingAccountId = chosenAccountId,
                    incomingAccountConfidence = effectiveConfidence,
                    incomingBaseEstimateOrConfirmedMinor = incomingBaseEstimate,
                    existingRecords = snapshots
                )
            }

            val commitReq = when (decision) {
                is DedupDecision.IgnoreDeletedTrade -> {
                    database.withTransaction {
                        captureLogDao.insert(
                            CaptureLogEntity(
                                capturedAtEpochMs = now,
                                channel = candidate.captureChannel.name,
                                packageName = rawEvent.packageName,
                                title = LogSanitizer.sanitize(rawEvent.title),
                                content = LogSanitizer.sanitize(rawEvent.text),
                                status = CaptureStatus.IGNORED_DELETED_TRADE.name,
                                matchedRuleId = candidate.matchedRuleId,
                                transactionId = decision.existingTransactionId,
                                reason = decision.reason
                            )
                        )
                        captureLogDao.trimToLatest(CaptureLogDao.MAX_RETAINED_LOGS)
                    }
                    return@withLock AutoCommitResult.IgnoredDeletedTrade(decision.existingTransactionId)
                }
                is DedupDecision.IgnoreDuplicate -> {
                    database.withTransaction {
                        captureLogDao.insert(
                            CaptureLogEntity(
                                capturedAtEpochMs = now,
                                channel = candidate.captureChannel.name,
                                packageName = rawEvent.packageName,
                                title = LogSanitizer.sanitize(rawEvent.title),
                                content = LogSanitizer.sanitize(rawEvent.text),
                                status = CaptureStatus.IGNORED_DUP.name,
                                matchedRuleId = candidate.matchedRuleId,
                                transactionId = decision.existingTransactionId,
                                reason = decision.reason
                            )
                        )
                        captureLogDao.trimToLatest(CaptureLogDao.MAX_RETAINED_LOGS)
                    }
                    return@withLock AutoCommitResult.IgnoredDuplicate(decision.existingTransactionId)
                }
                is DedupDecision.MergeInto -> AutoCaptureCommitRequest(
                    type = candidate.type,
                    originalAmountMinor = candidate.originalAmountMinor,
                    originalCurrency = candidate.originalCurrency,
                    bankConfirmedBaseMinor = candidate.bankConfirmedBaseMinor,
                    explicitAccountDeltaMinor = candidate.accountCurrencyConfirmedMinor,
                    explicitAccountCurrency = candidate.accountCurrencyCode?.let { CurrencySpec.of(it) },
                    accountId = chosenAccountId,
                    categoryId = chosenCategoryId,
                    merchantRaw = candidate.merchantRaw,
                    merchantNormalized = candidate.merchantNormalized,
                    note = chosenNote,
                    occurredAtEpochMs = candidate.occurredAtEpochMs,
                    sourceType = sourceType,
                    sourceChannel = candidate.sourceChannel,
                    captureChannel = candidate.captureChannel,
                    packageName = rawEvent.packageName,
                    rawTitle = rawEvent.title,
                    rawContent = rawEvent.text,
                    matchedRuleId = candidate.matchedRuleId,
                    externalTradeNamespace = candidate.externalTradeNamespace,
                    externalTradeNo = candidate.externalTradeNo,
                    sourceInstanceKey = candidate.sourceInstanceKey,
                    enrichTargetTransactionId = decision.targetTransactionId,
                    accountMatchConfidence = effectiveConfidence,
                    upgradeMerchantIfBetter = decision.upgradeMerchant,
                    upgradeAccountIfBetter = decision.upgradeAccount,
                    markUserEdited = userConfirmation?.userModified == true,
                    discoveredBankCard = discoveredCard
                )
                is DedupDecision.BookNeedsReview -> AutoCaptureCommitRequest(
                    type = candidate.type,
                    originalAmountMinor = candidate.originalAmountMinor,
                    originalCurrency = candidate.originalCurrency,
                    bankConfirmedBaseMinor = candidate.bankConfirmedBaseMinor,
                    explicitAccountDeltaMinor = candidate.accountCurrencyConfirmedMinor,
                    explicitAccountCurrency = candidate.accountCurrencyCode?.let { CurrencySpec.of(it) },
                    accountId = chosenAccountId,
                    categoryId = chosenCategoryId,
                    merchantRaw = candidate.merchantRaw,
                    merchantNormalized = candidate.merchantNormalized,
                    note = chosenNote,
                    occurredAtEpochMs = candidate.occurredAtEpochMs,
                    sourceType = sourceType,
                    sourceChannel = candidate.sourceChannel,
                    captureChannel = candidate.captureChannel,
                    packageName = rawEvent.packageName,
                    rawTitle = rawEvent.title,
                    rawContent = rawEvent.text,
                    matchedRuleId = candidate.matchedRuleId,
                    externalTradeNamespace = candidate.externalTradeNamespace,
                    externalTradeNo = candidate.externalTradeNo,
                    sourceInstanceKey = candidate.sourceInstanceKey,
                    reviewState = if (userConfirmation?.userModified == true) ReviewState.CONFIRMED else ReviewState.NEEDS_REVIEW,
                    reviewReason = if (userConfirmation?.userModified == true) null else decision.reason,
                    duplicateCandidateOfId = if (userConfirmation?.userModified == true) null else decision.duplicateCandidateOfId,
                    accountMatchConfidence = effectiveConfidence,
                    markUserEdited = userConfirmation?.userModified == true,
                    discoveredBankCard = discoveredCard
                )
                DedupDecision.BookConfirmed -> AutoCaptureCommitRequest(
                    type = candidate.type,
                    originalAmountMinor = candidate.originalAmountMinor,
                    originalCurrency = candidate.originalCurrency,
                    bankConfirmedBaseMinor = candidate.bankConfirmedBaseMinor,
                    explicitAccountDeltaMinor = candidate.accountCurrencyConfirmedMinor,
                    explicitAccountCurrency = candidate.accountCurrencyCode?.let { CurrencySpec.of(it) },
                    accountId = chosenAccountId,
                    categoryId = chosenCategoryId,
                    merchantRaw = candidate.merchantRaw,
                    merchantNormalized = candidate.merchantNormalized,
                    note = chosenNote,
                    occurredAtEpochMs = candidate.occurredAtEpochMs,
                    sourceType = sourceType,
                    sourceChannel = candidate.sourceChannel,
                    captureChannel = candidate.captureChannel,
                    packageName = rawEvent.packageName,
                    rawTitle = rawEvent.title,
                    rawContent = rawEvent.text,
                    matchedRuleId = candidate.matchedRuleId,
                    externalTradeNamespace = candidate.externalTradeNamespace,
                    externalTradeNo = candidate.externalTradeNo,
                    sourceInstanceKey = candidate.sourceInstanceKey,
                    accountMatchConfidence = effectiveConfidence,
                    markUserEdited = userConfirmation?.userModified == true,
                    discoveredBankCard = discoveredCard
                )
            }

            commitAutoCaptureUnlocked(commitReq, now)
        }
    }

    /**
     * Atomic, mutex-serialized, single-transaction auto-capture ingestion implementing SPEC.md §4.4.1 & §3.1 v1.3.
     */
    suspend fun commitAutoCapture(request: AutoCaptureCommitRequest): AutoCommitResult = writeMutex.withLock {
        commitAutoCaptureUnlocked(request, clockEpochMs())
    }

    private suspend fun commitAutoCaptureUnlocked(
        request: AutoCaptureCommitRequest,
        now: Long
    ): AutoCommitResult {
        validateAutoCaptureSource(request)
        validateExternalTradePair(request.externalTradeNamespace, request.externalTradeNo)

        return try {
            database.withTransaction {
                // 1. Strong-evidence dedup #1: (externalTradeNamespace, externalTradeNo) across active & soft-deleted
                if (request.externalTradeNamespace != null && request.externalTradeNo != null) {
                    val existing = transactionDao.findByExternalTrade(
                        request.externalTradeNamespace,
                        request.externalTradeNo
                    )
                    if (existing != null) {
                        return@withTransaction handleExistingStrongMatchLocked(existing, request, now)
                    }
                }

                // 2. Strong-evidence dedup #2: exact notification instance / unexited accessibility session key
                if (request.sourceInstanceKey != null) {
                    val existingByInstance = transactionDao.findBySourceInstanceKey(
                        request.sourceChannel.name,
                        request.sourceInstanceKey
                    )
                    if (existingByInstance != null) {
                        val status = if (existingByInstance.isDeleted) {
                            CaptureStatus.IGNORED_DELETED_TRADE
                        } else {
                            CaptureStatus.IGNORED_DUP
                        }
                        insertCaptureLogLocked(request, status, existingByInstance.id, "Matched sourceInstanceKey", now)
                        return@withTransaction if (existingByInstance.isDeleted) {
                            AutoCommitResult.IgnoredDeletedTrade(existingByInstance.id)
                        } else {
                            AutoCommitResult.IgnoredDuplicate(existingByInstance.id)
                        }
                    }
                }

                // 3. Atomic L3 cross-channel linkage verification & multi-candidate ambiguity detection (SPEC.md §4.4.2)
                validateManualAmount(request.originalAmountMinor)
                if (request.type != TransactionType.TRANSFER &&
                    request.enrichTargetTransactionId != null &&
                    request.markUserEdited
                ) {
                    val explicitTarget = transactionDao.findById(request.enrichTargetTransactionId)
                    if (explicitTarget != null &&
                        !explicitTarget.isDeleted &&
                        explicitTarget.type != TransactionType.TRANSFER.name
                    ) {
                        return@withTransaction enrichTargetInTransactionLocked(explicitTarget, request, now)
                    }
                }
                var forceAmbiguousReview = false
                if (request.type != TransactionType.TRANSFER) {
                    val (windowStart, windowEnd) = CrossChannelLinkagePolicy.windowBounds(
                        centerMs = request.occurredAtEpochMs,
                        windowMs = CrossChannelLinkagePolicy.CROSS_CHANNEL_WINDOW_MS
                    )
                    val windowCandidates = transactionDao.findRecentActiveCandidates(windowStart, windowEnd)
                    val incomingBaseEstimateForMatch = computeIncomingBaseForMatchLocked(request)
                    val eligibleCandidates = windowCandidates.filter { candidate ->
                        CrossChannelLinkagePolicy.isEligibleMatch(
                            candidate = candidate,
                            request = request,
                            incomingEstimatedOrConfirmedBaseMinor = incomingBaseEstimateForMatch
                        )
                    }
                    when {
                        eligibleCandidates.size == 1 -> {
                            val uniqueMatch = eligibleCandidates.single()
                            if (request.enrichTargetTransactionId == null ||
                                request.enrichTargetTransactionId == uniqueMatch.id
                            ) {
                                return@withTransaction enrichTargetInTransactionLocked(uniqueMatch, request, now)
                            }
                        }
                        eligibleCandidates.size > 1 -> {
                            // Ambiguous multi-candidate window: NEVER guess-merge; book with NEEDS_REVIEW
                            forceAmbiguousReview = true
                        }
                        else -> {
                            // 0 eligible candidates: even if caller passed enrichTargetTransactionId, refuse invalid merge
                        }
                    }
                }

                // 4. New transaction booking
                val baseAccount = accountDao.findById(request.accountId)
                    ?: throw EntityNotFoundException("Account not found: ${request.accountId}")
                val pendingDiscoveredCard = request.discoveredBankCard
                    ?.takeIf { !hasExistingAccountForTailLocked(it.cardLast4) }
                val accountCurrency = if (pendingDiscoveredCard != null) {
                    CurrencySpec.CNY
                } else {
                    CurrencySpec.of(baseAccount.currencyCode)
                }
                validateCategoryForType(request.type, request.categoryId)
                val targetAccount = validateTransferAccounts(request.type, baseAccount, request.targetAccountId)

                val monetary = try {
                    resolveMonetaryBooking(
                        type = request.type,
                        originalAmountMinor = request.originalAmountMinor,
                        originalCurrency = request.originalCurrency,
                        accountCurrency = accountCurrency,
                        bankConfirmedBaseMinor = request.bankConfirmedBaseMinor,
                        userConfirmedBaseMinor = null,
                        explicitAccountDeltaMinor = request.explicitAccountDeltaMinor,
                        explicitAccountCurrency = request.explicitAccountCurrency
                    )
                } catch (e: MissingExchangeRateException) {
                    insertCaptureLogLocked(request, CaptureStatus.PENDING_USER_INPUT, null, e.message ?: "Missing rate", now)
                    return@withTransaction AutoCommitResult.PendingUserInput(e.message ?: "Missing exchange rate")
                } catch (e: MoneyOverflowException) {
                    insertCaptureLogLocked(request, CaptureStatus.PENDING_USER_INPUT, null, e.message ?: "Overflow", now)
                    return@withTransaction AutoCommitResult.PendingUserInput(e.message ?: "Amount overflow")
                } catch (e: InvalidExchangeRateException) {
                    insertCaptureLogLocked(request, CaptureStatus.PENDING_USER_INPUT, null, e.message ?: "Invalid rate", now)
                    return@withTransaction AutoCommitResult.PendingUserInput(e.message ?: "Invalid exchange rate")
                }

                val targetCurrency = targetAccount?.let { CurrencySpec.of(it.currencyCode) }
                if (request.type == TransactionType.TRANSFER &&
                    targetCurrency != null &&
                    targetCurrency != accountCurrency &&
                    request.targetAmountMinor == null
                ) {
                    val reason = ReviewReason.TRANSFER_TARGET_AMOUNT_REQUIRED.name
                    insertCaptureLogLocked(request, CaptureStatus.PENDING_USER_INPUT, null, reason, now)
                    return@withTransaction AutoCommitResult.PendingUserInput(reason)
                }

                val resolvedTargetAmount = resolveTransferTargetAmount(
                    type = request.type,
                    fromCurrency = accountCurrency,
                    toCurrency = targetCurrency,
                    sourceDeltaMinor = monetary.accountDeltaMinor,
                    providedTargetAmountMinor = request.targetAmountMinor
                )

                val autoCreatedAccount = if (pendingDiscoveredCard != null && request.type != TransactionType.TRANSFER) {
                    createDiscoveredBankAccountLocked(pendingDiscoveredCard, now)
                } else {
                    null
                }
                val finalAccountId = autoCreatedAccount?.id ?: baseAccount.id
                val finalAccountConfidence = if (autoCreatedAccount != null) {
                    AccountMatchConfidence.CARD_TAIL
                } else {
                    request.accountMatchConfidence
                }

                val finalReviewState = if (forceAmbiguousReview ||
                    request.reviewState == ReviewState.NEEDS_REVIEW ||
                    monetary.reviewState == ReviewState.NEEDS_REVIEW
                ) {
                    ReviewState.NEEDS_REVIEW
                } else {
                    ReviewState.CONFIRMED
                }
                val finalReviewReason = when {
                    forceAmbiguousReview -> ReviewReason.AMBIGUOUS_MERGE_CANDIDATE
                    request.reviewReason != null -> request.reviewReason
                    else -> monetary.reviewReason
                }

                val insertedId = transactionDao.insert(
                    TransactionEntity(
                        type = request.type.name,
                        originalAmountMinor = request.originalAmountMinor,
                        originalCurrency = request.originalCurrency.code,
                        bookedAmountMinor = monetary.bookedBaseMinor,
                        bookedCurrency = MoneyConstants.BASE_CURRENCY_CODE,
                        exchangeRateMicros = monetary.exchangeRateMicros,
                        rateSource = monetary.rateSource.name,
                        accountId = finalAccountId,
                        accountDeltaMinor = monetary.accountDeltaMinor,
                        targetAccountId = targetAccount?.id,
                        targetAmountMinor = resolvedTargetAmount,
                        categoryId = request.categoryId,
                        merchantRaw = request.merchantRaw.trim(),
                        merchantNormalized = request.merchantNormalized.trim(),
                        note = request.note.trim(),
                        occurredAtEpochMs = request.occurredAtEpochMs,
                        sourceType = request.sourceType.name,
                        sourceChannel = request.sourceChannel.name,
                        externalTradeNamespace = request.externalTradeNamespace,
                        externalTradeNo = request.externalTradeNo,
                        sourceInstanceKey = request.sourceInstanceKey,
                        dedupKey = request.dedupKey,
                        accountMatchConfidence = finalAccountConfidence.name,
                        isUserEdited = request.markUserEdited,
                        reviewState = finalReviewState.name,
                        reviewReason = finalReviewReason?.name,
                        duplicateCandidateOfId = request.duplicateCandidateOfId,
                        isDeleted = false,
                        createdAtEpochMs = now,
                        updatedAtEpochMs = now
                    )
                )

                if (request.markUserEdited &&
                    request.categoryId != null &&
                    request.type != TransactionType.TRANSFER
                ) {
                    val norm = request.merchantNormalized.trim()
                    if (norm.isNotEmpty() && norm !in GENERIC_MERCHANTS) {
                        learnMerchantCategoryLocked(norm, request.type, request.categoryId, now)
                    }
                }

                val logStatus = if (finalReviewState == ReviewState.NEEDS_REVIEW) {
                    CaptureStatus.BOOKED_NEEDS_REVIEW
                } else {
                    CaptureStatus.BOOKED
                }
                insertCaptureLogLocked(
                    request = request,
                    status = logStatus,
                    transactionId = insertedId,
                    reason = finalReviewReason?.name ?: "Auto booked",
                    nowEpochMs = now
                )
                AutoCommitResult.Booked(insertedId, finalReviewState)
            }
        } catch (constraintEx: SQLiteConstraintException) {
            if (request.externalTradeNamespace != null && request.externalTradeNo != null) {
                val existing = transactionDao.findByExternalTrade(
                    request.externalTradeNamespace,
                    request.externalTradeNo
                )
                if (existing != null) {
                    return database.withTransaction {
                        handleExistingStrongMatchLocked(existing, request, clockEpochMs())
                    }
                }
            }
            throw constraintEx
        }
    }

    private suspend fun loadSnapshotsForDedupLocked(
        candidate: ParsedTransactionCandidate
    ): List<ExistingTransactionSnapshot> {
        val collected = LinkedHashMap<Long, TransactionEntity>()
        if (candidate.externalTradeNamespace != null && candidate.externalTradeNo != null) {
            transactionDao.findByExternalTrade(candidate.externalTradeNamespace!!, candidate.externalTradeNo!!)?.let {
                collected[it.id] = it
            }
        }
        if (candidate.sourceInstanceKey != null) {
            transactionDao.findBySourceInstanceKey(candidate.sourceChannel.name, candidate.sourceInstanceKey!!)?.let {
                collected[it.id] = it
            }
        }
        val (windowStart, windowEnd) = CrossChannelLinkagePolicy.windowBounds(
            centerMs = candidate.occurredAtEpochMs,
            windowMs = DedupDecisionEngine.CROSS_CHANNEL_WINDOW_MS
        )
        for (row in transactionDao.findRecentActiveCandidates(windowStart, windowEnd)) {
            collected.putIfAbsent(row.id, row)
        }
        return collected.values.map { entity ->
            ExistingTransactionSnapshot(
                id = entity.id,
                type = TransactionType.valueOf(entity.type),
                originalAmountMinor = entity.originalAmountMinor,
                originalCurrency = CurrencySpec.of(entity.originalCurrency),
                bookedAmountMinor = entity.bookedAmountMinor,
                rateSource = RateSource.valueOf(entity.rateSource),
                accountId = entity.accountId,
                merchantNormalized = entity.merchantNormalized,
                occurredAtEpochMs = entity.occurredAtEpochMs,
                sourceType = SourceType.valueOf(entity.sourceType),
                sourceChannel = SourceChannel.valueOf(entity.sourceChannel),
                externalTradeNamespace = entity.externalTradeNamespace,
                externalTradeNo = entity.externalTradeNo,
                sourceInstanceKey = entity.sourceInstanceKey,
                accountMatchConfidence = AccountMatchConfidence.entries
                    .firstOrNull { it.name == entity.accountMatchConfidence }
                    ?: AccountMatchConfidence.FALLBACK_DEFAULT,
                isUserEdited = entity.isUserEdited,
                isDeleted = entity.isDeleted
            )
        }
    }

    private suspend fun computeBaseForCandidateLocked(candidate: ParsedTransactionCandidate): Long? {
        if (candidate.originalCurrency == CurrencySpec.CNY) return candidate.originalAmountMinor
        if (candidate.bankConfirmedBaseMinor != null) return candidate.bankConfirmedBaseMinor
        val rateRow = exchangeRateDao.findByCurrency(candidate.originalCurrency.code) ?: return null
        return try {
            CurrencyConverter.convertToBaseMinor(
                originalAmountMinor = candidate.originalAmountMinor,
                originalCurrency = candidate.originalCurrency,
                exchangeRateMicros = rateRow.rateToCnyMicros
            )
        } catch (_: RuntimeException) {
            null
        }
    }

    private suspend fun isTriCurrencyMissingRateLocked(
        candidate: ParsedTransactionCandidate,
        account: AccountEntity?
    ): Boolean = false

    private fun isTriCurrencyEstimated(
        candidate: ParsedTransactionCandidate,
        account: AccountEntity?
    ): Boolean = false

    suspend fun recordCaptureLog(
        channel: CaptureChannel,
        packageName: String,
        title: String,
        content: String,
        status: CaptureStatus,
        matchedRuleId: String? = null,
        transactionId: Long? = null,
        reason: String
    ): Long = writeMutex.withLock {
        val now = clockEpochMs()
        database.withTransaction {
            val id = captureLogDao.insert(
                CaptureLogEntity(
                    capturedAtEpochMs = now,
                    channel = channel.name,
                    packageName = packageName,
                    title = LogSanitizer.sanitize(title),
                    content = LogSanitizer.sanitize(content),
                    status = status.name,
                    matchedRuleId = matchedRuleId,
                    transactionId = transactionId,
                    reason = reason
                )
            )
            captureLogDao.trimToLatest(CaptureLogDao.MAX_RETAINED_LOGS)
            id
        }
    }

    suspend fun updateAccountDetails(
        accountId: Long,
        name: String,
        matchKeywords: List<String>,
        isDefault: Boolean
    ) = writeMutex.withLock {
        val trimmedName = name.trim()
        require(trimmedName.isNotEmpty()) { "Account name must not be blank" }
        database.withTransaction {
            val existing = accountDao.findById(accountId)
                ?: throw EntityNotFoundException("Account not found: $accountId")
            if (isDefault && !existing.isDefault) {
                accountDao.clearDefaultFlag()
            }
            accountDao.update(
                existing.copy(
                    name = trimmedName,
                    matchKeywords = KeywordJsonCodec.encode(matchKeywords),
                    isDefault = isDefault
                )
            )
        }
    }

    suspend fun deleteMerchantCategoryRule(
        merchantNormalized: String,
        transactionType: TransactionType
    ) = writeMutex.withLock {
        merchantRuleDao.delete(merchantNormalized, transactionType.name)
    }

    suspend fun clearMerchantCategoryRules() = writeMutex.withLock {
        merchantRuleDao.deleteAll()
    }

    /**
     * Loads valid active merge target candidates for a NEEDS_REVIEW transaction
     * (used for AMBIGUOUS_MERGE_CANDIDATE & POSSIBLE_DUPLICATE manual merge selection per SPEC.md §4.4.3).
     * Reuses [CrossChannelLinkagePolicy.isEligibleManualReviewMerge] so unrelated amounts,
     * conflicting merchants, or incompatible channels (e.g. WECHAT_PAY vs ALIPAY) are excluded.
     */
    suspend fun findMergeCandidatesForReview(transactionId: Long): List<TransactionEntity> {
        val source = transactionDao.findById(transactionId) ?: return emptyList()
        if (source.isDeleted || source.type == TransactionType.TRANSFER.name) return emptyList()

        val collected = LinkedHashMap<Long, TransactionEntity>()
        source.duplicateCandidateOfId?.let { directId ->
            val direct = transactionDao.findById(directId)
            if (direct != null && CrossChannelLinkagePolicy.isEligibleManualReviewMerge(source, direct)) {
                collected[direct.id] = direct
            }
        }
        val (windowStart, windowEnd) = CrossChannelLinkagePolicy.windowBounds(
            centerMs = source.occurredAtEpochMs,
            windowMs = CrossChannelLinkagePolicy.CROSS_CHANNEL_WINDOW_MS
        )
        for (row in transactionDao.findRecentActiveCandidates(windowStart, windowEnd)) {
            if (CrossChannelLinkagePolicy.isEligibleManualReviewMerge(source, row)) {
                collected.putIfAbsent(row.id, row)
            }
        }
        return collected.values.toList()
    }

    /**
     * Pure offline read-only JSON snapshot export of active accounts, exchange rates, categories,
     * learned merchant rules, and active transactions. Read inside a single SQLite transaction
     * for cross-table snapshot consistency. Uses Android SDK org.json only.
     */
    suspend fun exportAllActiveDataAsJson(): String = database.withTransaction {
        // Include archived accounts as well so active transactions referencing them restore cleanly
        val accounts = accountDao.findAll()
        val categories = categoryDao.findAll()
        val rates = exchangeRateDao.findAll()
        val rules = merchantRuleDao.observeAll().first()
        val txs = transactionDao.findAllActive()

        val root = org.json.JSONObject().apply {
            put("app", "HajimiLedger")
            put("schemaVersion", 1)
            put("exportedAtEpochMs", clockEpochMs())
            put("accounts", org.json.JSONArray().apply {
                for (a in accounts) {
                    put(
                        org.json.JSONObject()
                            .put("id", a.id)
                            .put("name", a.name)
                            .put("type", a.type)
                            .put("currencyCode", a.currencyCode)
                            .put("initialBalanceMinor", a.initialBalanceMinor)
                            .put("matchKeywords", a.matchKeywords)
                            .put("isDefault", a.isDefault)
                            .put("isArchived", a.isArchived)
                            .put("sortOrder", a.sortOrder)
                            .put("createdAtEpochMs", a.createdAtEpochMs)
                    )
                }
            })
            put("categories", org.json.JSONArray().apply {
                for (c in categories) {
                    put(
                        org.json.JSONObject()
                            .put("id", c.id)
                            .put("name", c.name)
                            .put("kind", c.kind)
                            .put("iconKey", c.iconKey)
                            .put("isSystem", c.isSystem)
                            .put("sortOrder", c.sortOrder)
                    )
                }
            })
            put("exchangeRates", org.json.JSONArray().apply {
                for (r in rates) {
                    put(
                        org.json.JSONObject()
                            .put("currencyCode", r.currencyCode)
                            .put("rateToCnyMicros", r.rateToCnyMicros)
                            .put("updatedAtEpochMs", r.updatedAtEpochMs)
                    )
                }
            })
            put("merchantRules", org.json.JSONArray().apply {
                for (rule in rules) {
                    put(
                        org.json.JSONObject()
                            .put("merchantNormalized", rule.merchantNormalized)
                            .put("transactionType", rule.transactionType)
                            .put("categoryId", rule.categoryId)
                            .put("hitCount", rule.hitCount)
                    )
                }
            })
            put("transactions", org.json.JSONArray().apply {
                for (t in txs) {
                    put(
                        org.json.JSONObject()
                            .put("id", t.id)
                            .put("type", t.type)
                            .put("originalAmountMinor", t.originalAmountMinor)
                            .put("originalCurrency", t.originalCurrency)
                            .put("bookedAmountMinor", t.bookedAmountMinor)
                            .put("bookedCurrency", t.bookedCurrency)
                            .put("exchangeRateMicros", t.exchangeRateMicros)
                            .put("rateSource", t.rateSource)
                            .put("accountId", t.accountId)
                            .put("accountDeltaMinor", t.accountDeltaMinor)
                            .put("targetAccountId", t.targetAccountId ?: org.json.JSONObject.NULL)
                            .put("targetAmountMinor", t.targetAmountMinor ?: org.json.JSONObject.NULL)
                            .put("categoryId", t.categoryId ?: org.json.JSONObject.NULL)
                            .put("merchantRaw", t.merchantRaw)
                            .put("merchantNormalized", t.merchantNormalized)
                            .put("note", t.note)
                            .put("occurredAtEpochMs", t.occurredAtEpochMs)
                            .put("sourceType", t.sourceType)
                            .put("sourceChannel", t.sourceChannel)
                            .put("reviewState", t.reviewState)
                            .put("reviewReason", t.reviewReason ?: org.json.JSONObject.NULL)
                            .put("accountMatchConfidence", t.accountMatchConfidence)
                            .put("isUserEdited", t.isUserEdited)
                            .put("createdAtEpochMs", t.createdAtEpochMs)
                            .put("updatedAtEpochMs", t.updatedAtEpochMs)
                    )
                }
            })
        }
        root.toString(2)
    }

    /**
     * Atomically validates and restores a JSON snapshot created by [exportAllActiveDataAsJson].
     * Always persists a pre-restore safety backup if [backupCurrentData] is provided.
     * Supports older v0.1.x JSON snapshots by defaulting optional metadata fields cleanly.
     */
    suspend fun restoreFromJsonSnapshot(
        jsonText: String,
        backupCurrentData: (suspend (String) -> Unit)? = null
    ): Int = writeMutex.withLock {
        val now = clockEpochMs()
        val root = org.json.JSONObject(jsonText)
        val appName = root.optString("app", "")
        require(appName == "HajimiLedger") { "不是有效的基米记米备份文件" }
        val schemaVersion = root.optInt("schemaVersion", -1)
        require(schemaVersion == 1) { "不支持的备份文件版本：$schemaVersion" }

        val accountsArr = root.getJSONArray("accounts")
        val categoriesArr = root.getJSONArray("categories")
        val ratesArr = root.optJSONArray("exchangeRates") ?: org.json.JSONArray()
        val rulesArr = root.optJSONArray("merchantRules") ?: org.json.JSONArray()
        val txsArr = root.getJSONArray("transactions")

        val accounts = (0 until accountsArr.length()).map { i ->
            val o = accountsArr.getJSONObject(i)
            val curr = CurrencySpec.of(o.getString("currencyCode"))
            val type = AccountType.valueOf(o.getString("type"))
            AccountEntity(
                id = o.getLong("id"),
                name = o.getString("name").trim().ifEmpty { "账户" },
                type = type.name,
                currencyCode = curr.code,
                initialBalanceMinor = o.getLong("initialBalanceMinor"),
                matchKeywords = o.optString("matchKeywords", "[]"),
                isDefault = o.optBoolean("isDefault", false),
                isArchived = o.optBoolean("isArchived", false),
                sortOrder = o.optInt("sortOrder", i + 1),
                createdAtEpochMs = o.optLong("createdAtEpochMs", now)
            )
        }
        require(accounts.isNotEmpty()) { "备份文件中没有任何账户数据" }

        val categories = (0 until categoriesArr.length()).map { i ->
            val o = categoriesArr.getJSONObject(i)
            val kind = CategoryKind.valueOf(o.getString("kind"))
            CategoryEntity(
                id = o.getLong("id"),
                name = o.getString("name").trim().ifEmpty { "分类" },
                kind = kind.name,
                iconKey = o.optString("iconKey", "more_horiz"),
                isSystem = o.optBoolean("isSystem", true),
                sortOrder = o.optInt("sortOrder", i + 1)
            )
        }
        val accountIds = accounts.map { it.id }.toSet()
        val categoryIds = categories.map { it.id }.toSet()

        val rates = (0 until ratesArr.length()).map { i ->
            val o = ratesArr.getJSONObject(i)
            val curr = CurrencySpec.of(o.getString("currencyCode"))
            val micros = o.getLong("rateToCnyMicros")
            require(micros > 0L) { "备份中的汇率无效：${curr.code}" }
            ExchangeRateEntity(
                currencyCode = curr.code,
                rateToCnyMicros = micros,
                updatedAtEpochMs = o.optLong("updatedAtEpochMs", now)
            )
        }

        val rules = (0 until rulesArr.length()).mapNotNull { i ->
            val o = rulesArr.getJSONObject(i)
            val catId = o.getLong("categoryId")
            if (catId !in categoryIds) return@mapNotNull null
            MerchantCategoryRuleEntity(
                merchantNormalized = o.getString("merchantNormalized").trim(),
                transactionType = TransactionType.valueOf(o.getString("transactionType")).name,
                categoryId = catId,
                hitCount = o.optInt("hitCount", 1).coerceAtLeast(1),
                updatedAtEpochMs = o.optLong("updatedAtEpochMs", now)
            )
        }

        val txs = (0 until txsArr.length()).map { i ->
            val o = txsArr.getJSONObject(i)
            val accId = o.getLong("accountId")
            require(accId in accountIds) { "账单 #$i 引用的账户不存在：$accId" }
            val targetAccId = if (o.isNull("targetAccountId")) null else o.getLong("targetAccountId")
            require(targetAccId == null || targetAccId in accountIds) { "账单 #$i 引用的目标账户不存在：$targetAccId" }
            val catId = if (o.isNull("categoryId")) null else o.getLong("categoryId")
            require(catId == null || catId in categoryIds) { "账单 #$i 引用的分类不存在：$catId" }
            val origCurr = CurrencySpec.of(o.getString("originalCurrency"))
            val bookedCurr = CurrencySpec.of(o.optString("bookedCurrency", MoneyConstants.BASE_CURRENCY_CODE))
            val txType = TransactionType.valueOf(o.getString("type"))
            val occurredAt = o.getLong("occurredAtEpochMs")
            val reviewReason = if (o.isNull("reviewReason")) null else o.optString("reviewReason").takeIf { it.isNotBlank() }

            TransactionEntity(
                id = o.getLong("id"),
                type = txType.name,
                originalAmountMinor = o.getLong("originalAmountMinor"),
                originalCurrency = origCurr.code,
                bookedAmountMinor = o.getLong("bookedAmountMinor"),
                bookedCurrency = bookedCurr.code,
                exchangeRateMicros = o.getLong("exchangeRateMicros"),
                rateSource = RateSource.valueOf(o.getString("rateSource")).name,
                accountId = accId,
                accountDeltaMinor = o.getLong("accountDeltaMinor"),
                targetAccountId = targetAccId,
                targetAmountMinor = if (o.isNull("targetAmountMinor")) null else o.getLong("targetAmountMinor"),
                categoryId = catId,
                merchantRaw = o.optString("merchantRaw", ""),
                merchantNormalized = o.optString("merchantNormalized", ""),
                note = o.optString("note", ""),
                occurredAtEpochMs = occurredAt,
                sourceType = SourceType.valueOf(o.optString("sourceType", SourceType.MANUAL.name)).name,
                sourceChannel = SourceChannel.valueOf(o.optString("sourceChannel", SourceChannel.MANUAL.name)).name,
                externalTradeNamespace = null,
                externalTradeNo = null,
                sourceInstanceKey = null,
                dedupKey = null,
                accountMatchConfidence = o.optString("accountMatchConfidence", AccountMatchConfidence.FALLBACK_DEFAULT.name),
                isUserEdited = o.optBoolean("isUserEdited", false),
                reviewState = ReviewState.valueOf(o.optString("reviewState", ReviewState.CONFIRMED.name)).name,
                reviewReason = reviewReason,
                duplicateCandidateOfId = null,
                isDeleted = false,
                createdAtEpochMs = o.optLong("createdAtEpochMs", occurredAt),
                updatedAtEpochMs = o.optLong("updatedAtEpochMs", now)
            )
        }

        // Persist safety backup of existing data BEFORE replacing tables
        if (backupCurrentData != null) {
            val currentSnapshot = exportAllActiveDataAsJson()
            backupCurrentData(currentSnapshot)
        }

        database.withTransaction {
            captureLogDao.clearAll()
            merchantRuleDao.deleteAll()
            transactionDao.deleteAll()
            exchangeRateDao.deleteAll()
            accountDao.deleteAll()
            categoryDao.deleteAll()

            categoryDao.insertAll(categories)
            accountDao.insertAll(accounts)
            exchangeRateDao.insertAllIgnore(rates)
            merchantRuleDao.insertAll(rules)
            transactionDao.insertAll(txs)
        }
        txs.size
    }

    /**
     * Pure offline UTF-8 CSV export (with BOM for Excel compatibility) of all active transactions,
     * including account delta and full transfer destination fields (target account, amount, currency).
     * Read inside a single SQLite transaction for snapshot consistency.
     */
    suspend fun exportAllActiveTransactionsAsCsv(): String = database.withTransaction {
        val accountsById = accountDao.findAllActive().associateBy { it.id }
        val categoriesById = categoryDao.findAll().associateBy { it.id }
        val txs = transactionDao.findAllActive()
        val fmt = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(java.time.ZoneId.systemDefault())

        buildString {
            append('\uFEFF')
            appendLine("ID,时间,类型,原币金额,原币种,折合CNY金额,汇率来源,账户,账户变动金额,账户币种,目标账户,目标金额,目标币种,分类,商户,备注,来源,核对状态")
            for (tx in txs) {
                val origCurr = CurrencySpec.of(tx.originalCurrency)
                val origPlain = java.math.BigDecimal.valueOf(tx.originalAmountMinor)
                    .movePointLeft(origCurr.fractionDigits).toPlainString()
                val bookedPlain = java.math.BigDecimal.valueOf(tx.bookedAmountMinor)
                    .movePointLeft(CurrencySpec.CNY.fractionDigits).toPlainString()
                val timeStr = fmt.format(java.time.Instant.ofEpochMilli(tx.occurredAtEpochMs))

                val srcAcc = accountsById[tx.accountId]
                val accName = srcAcc?.name ?: "#${tx.accountId}"
                val accCurr = srcAcc?.let { CurrencySpec.of(it.currencyCode) } ?: CurrencySpec.CNY
                val accDeltaPlain = java.math.BigDecimal.valueOf(tx.accountDeltaMinor)
                    .movePointLeft(accCurr.fractionDigits).toPlainString()

                val isTransfer = tx.type == TransactionType.TRANSFER.name
                val targetAcc = if (isTransfer) tx.targetAccountId?.let { accountsById[it] } else null
                val targetAccName = if (isTransfer && tx.targetAccountId != null) {
                    targetAcc?.name ?: "#${tx.targetAccountId}"
                } else {
                    ""
                }
                val targetCurr = targetAcc?.let { CurrencySpec.of(it.currencyCode) }
                val targetAmountPlain = if (isTransfer && tx.targetAmountMinor != null) {
                    val digits = targetCurr?.fractionDigits ?: CurrencySpec.CNY.fractionDigits
                    java.math.BigDecimal.valueOf(tx.targetAmountMinor)
                        .movePointLeft(digits).toPlainString()
                } else {
                    ""
                }
                val targetCurrCode = if (isTransfer) targetCurr?.code.orEmpty() else ""

                val catName = tx.categoryId?.let { categoriesById[it]?.name } ?: ""
                val fields = listOf(
                    tx.id.toString(),
                    timeStr,
                    tx.type,
                    origPlain,
                    tx.originalCurrency,
                    bookedPlain,
                    tx.rateSource,
                    accName,
                    accDeltaPlain,
                    accCurr.code,
                    targetAccName,
                    targetAmountPlain,
                    targetCurrCode,
                    catName,
                    tx.merchantNormalized.ifBlank { tx.merchantRaw },
                    tx.note,
                    tx.sourceType,
                    tx.reviewState
                )
                appendLine(fields.joinToString(",") { escapeCsvField(it) })
            }
        }
    }

    private fun escapeCsvField(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        return if (needsQuotes) {
            "\"${value.replace("\"", "\"\"")}\""
        } else {
            value
        }
    }

    suspend fun clearCaptureLogs() = writeMutex.withLock {
        captureLogDao.clearAll()
    }

    private suspend fun hasExistingAccountForTailLocked(cardLast4: String): Boolean {
        val tailPattern = Regex("(?<!\\d)${Regex.escape(cardLast4)}(?!\\d)")
        return accountDao.findAll().any { acc ->
            KeywordJsonCodec.decode(acc.matchKeywords).any { kw -> kw.trim() == cardLast4 } ||
                tailPattern.containsMatchIn(acc.name) && (acc.name.contains("($cardLast4)") || acc.name.contains("（$cardLast4）") || acc.name.trim().endsWith(cardLast4))
        }
    }

    private suspend fun createDiscoveredBankAccountLocked(
        card: DiscoveredBankCard,
        nowEpochMs: Long
    ): AccountEntity {
        val sortOrder = accountDao.countAll() + 1
        val entity = AccountEntity(
            name = card.accountName,
            type = card.accountType.name,
            currencyCode = CurrencySpec.CNY.code,
            initialBalanceMinor = 0L,
            matchKeywords = KeywordJsonCodec.encode(card.matchKeywords),
            isDefault = false,
            isArchived = false,
            sortOrder = sortOrder,
            createdAtEpochMs = nowEpochMs
        )
        val insertedId = accountDao.insert(entity)
        return entity.copy(id = insertedId)
    }

    private suspend fun handleExistingStrongMatchLocked(
        existing: TransactionEntity,
        request: AutoCaptureCommitRequest,
        nowEpochMs: Long
    ): AutoCommitResult {
        if (existing.isDeleted) {
            insertCaptureLogLocked(
                request = request,
                status = CaptureStatus.IGNORED_DELETED_TRADE,
                transactionId = existing.id,
                reason = "External trade previously deleted by user",
                nowEpochMs = nowEpochMs
            )
            return AutoCommitResult.IgnoredDeletedTrade(existing.id)
        }
        insertCaptureLogLocked(
            request = request,
            status = CaptureStatus.IGNORED_DUP,
            transactionId = existing.id,
            reason = "Matched existing externalTradeNo",
            nowEpochMs = nowEpochMs
        )
        return AutoCommitResult.IgnoredDuplicate(existing.id)
    }

    /**
     * Implements decoupled dual-guard enrichment (SPEC.md §3.1 v1.3 & §4.4.2):
     * - Guard 1 (Base snapshot): rateSource == ESTIMATED_LOCAL_RATE & bankConfirmedBaseMinor != null
     * - Guard 2 (Tri-currency account delta): reviewReason == CROSS_CURRENCY_ACCOUNT_ESTIMATED &
     *   explicitAccountDeltaMinor matching account currency, independent of rateSource.
     */
    private suspend fun enrichTargetInTransactionLocked(
        target: TransactionEntity,
        request: AutoCaptureCommitRequest,
        nowEpochMs: Long
    ): AutoCommitResult {
        if (!request.markUserEdited && target.isUserEdited) {
            insertCaptureLogLocked(
                request = request,
                status = CaptureStatus.IGNORED_DUP,
                transactionId = target.id,
                reason = "Target transaction is user-edited; skipped overwrite",
                nowEpochMs = nowEpochMs
            )
            return AutoCommitResult.IgnoredDuplicate(target.id)
        }

        val targetType = TransactionType.valueOf(target.type)
        val targetOrigCurrency = CurrencySpec.of(target.originalCurrency)
        val originalAccount = accountDao.findById(target.accountId)
            ?: throw EntityNotFoundException("Account not found: ${target.accountId}")
        var effectiveAccount = originalAccount
        var effectiveAccountCurrency = CurrencySpec.of(originalAccount.currencyCode)
        var switchedAccount = false
        val existingAccountConfidence = AccountMatchConfidence.entries
            .firstOrNull { it.name == target.accountMatchConfidence }
            ?: AccountMatchConfidence.FALLBACK_DEFAULT
        var effectiveAccountConfidence = existingAccountConfidence

        val incomingAccountHasHigherConfidence =
            request.accountMatchConfidence.rank > existingAccountConfidence.rank
        val shouldSwitchAccount = request.accountId != target.accountId && (
            request.markUserEdited ||
                ((request.upgradeAccountIfBetter || incomingAccountHasHigherConfidence) && incomingAccountHasHigherConfidence)
            )
        val discoveredCardForMerge = request.discoveredBankCard
        if (!request.markUserEdited &&
            !target.isUserEdited &&
            discoveredCardForMerge != null &&
            AccountMatchConfidence.CARD_TAIL.rank > existingAccountConfidence.rank &&
            !hasExistingAccountForTailLocked(discoveredCardForMerge.cardLast4)
        ) {
            val createdAcc = createDiscoveredBankAccountLocked(discoveredCardForMerge, nowEpochMs)
            effectiveAccount = createdAcc
            effectiveAccountCurrency = CurrencySpec.CNY
            effectiveAccountConfidence = AccountMatchConfidence.CARD_TAIL
            switchedAccount = true
        } else if (shouldSwitchAccount) {
            val candidateAcc = accountDao.findById(request.accountId)
            if (candidateAcc != null) {
                val candidateCurrency = CurrencySpec.of(candidateAcc.currencyCode)
                val canSafelySwitch = when (candidateCurrency) {
                    CurrencySpec.CNY, targetOrigCurrency -> true
                    else -> true
                }
                if (canSafelySwitch) {
                    effectiveAccount = candidateAcc
                    effectiveAccountCurrency = candidateCurrency
                    effectiveAccountConfidence = request.accountMatchConfidence
                    switchedAccount = true
                }
            }
        }

        var newMerchantRaw = target.merchantRaw
        var newMerchantNorm = target.merchantNormalized
        if (request.upgradeMerchantIfBetter &&
            request.merchantNormalized.isNotBlank() &&
            request.merchantNormalized !in GENERIC_MERCHANTS
        ) {
            newMerchantRaw = request.merchantRaw.trim()
            newMerchantNorm = request.merchantNormalized.trim()
        }

        var newBooked = target.bookedAmountMinor
        var newRate = target.exchangeRateMicros
        var newRateSource = target.rateSource
        var newAccountDelta = target.accountDeltaMinor
        var newReviewState = target.reviewState
        var newReviewReason = target.reviewReason

        // Path 1: Base currency snapshot upgrade (ESTIMATED_LOCAL_RATE / NO_CONVERSION -> BANK_CONFIRMED)
        val effectiveBankConfirmedBaseMinor = request.bankConfirmedBaseMinor ?: if (
            targetOrigCurrency != CurrencySpec.CNY &&
            request.originalCurrency == CurrencySpec.CNY &&
            (request.sourceChannel == SourceChannel.BANK_SMS || request.sourceChannel == SourceChannel.BANK_APP)
        ) {
            request.originalAmountMinor
        } else {
            null
        }
        if ((target.rateSource == RateSource.ESTIMATED_LOCAL_RATE.name ||
                target.rateSource == RateSource.NO_CONVERSION.name) &&
            effectiveBankConfirmedBaseMinor != null
        ) {
            val derivedRate = CurrencyConverter.deriveExchangeRateMicros(
                originalAmountMinor = target.originalAmountMinor,
                originalCurrency = targetOrigCurrency,
                bookedBaseMinor = effectiveBankConfirmedBaseMinor
            )
            newBooked = effectiveBankConfirmedBaseMinor
            newRate = derivedRate
            newRateSource = RateSource.BANK_CONFIRMED.name
            when (effectiveAccountCurrency) {
                CurrencySpec.CNY -> newAccountDelta = newBooked
                targetOrigCurrency -> newAccountDelta = target.originalAmountMinor
                else -> {
                    // Tri-currency account: NEVER overwrite accountDeltaMinor with CNY amount.
                }
            }
        }

        if (switchedAccount) {
            when (effectiveAccountCurrency) {
                CurrencySpec.CNY -> {
                    newAccountDelta = newBooked
                    if (newReviewReason == ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name) {
                        newReviewState = ReviewState.CONFIRMED.name
                        newReviewReason = null
                    }
                }
                targetOrigCurrency -> {
                    newAccountDelta = target.originalAmountMinor
                    if (newReviewReason == ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name) {
                        newReviewState = ReviewState.CONFIRMED.name
                        newReviewReason = null
                    }
                }
                else -> {
                    if (request.explicitAccountDeltaMinor != null &&
                        request.explicitAccountCurrency == effectiveAccountCurrency
                    ) {
                        validateManualAmount(request.explicitAccountDeltaMinor)
                        newAccountDelta = request.explicitAccountDeltaMinor
                        if (newReviewReason == ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name) {
                            newReviewState = ReviewState.CONFIRMED.name
                            newReviewReason = null
                        }
                    } else {
                        // Do not guess cross-currency account delta without explicit amount; flag NEEDS_REVIEW
                        newAccountDelta = 0L
                        newReviewState = ReviewState.NEEDS_REVIEW.name
                        newReviewReason = ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name
                    }
                }
            }
        }

        // Path 2: Independent tri-currency account delta confirmation guard (decoupled from rateSource!)
        val isTriCurrencyAccount = effectiveAccountCurrency != targetOrigCurrency &&
            effectiveAccountCurrency != CurrencySpec.CNY
        if (isTriCurrencyAccount &&
            (newAccountDelta == 0L ||
                (newReviewState == ReviewState.NEEDS_REVIEW.name &&
                    newReviewReason == ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name)) &&
            request.explicitAccountDeltaMinor != null &&
            request.explicitAccountCurrency == effectiveAccountCurrency
        ) {
            validateManualAmount(request.explicitAccountDeltaMinor)
            newAccountDelta = request.explicitAccountDeltaMinor
            newReviewState = ReviewState.CONFIRMED.name
            newReviewReason = null
        }

        val newExtNs = target.externalTradeNamespace ?: request.externalTradeNamespace
        val newExtNo = target.externalTradeNo ?: request.externalTradeNo
        val merchantUpgraded = newMerchantNorm != target.merchantNormalized
        val effectiveCategoryId = if (request.markUserEdited && request.categoryId != null) {
            validateCategoryForType(targetType, request.categoryId)
            request.categoryId
        } else if (!target.isUserEdited && merchantUpgraded && request.categoryId != null) {
            validateCategoryForType(targetType, request.categoryId)
            request.categoryId
        } else {
            target.categoryId
        }
        val effectiveNote = if (request.markUserEdited && request.note.isNotBlank()) {
            request.note.trim()
        } else {
            target.note
        }
        val finalUserEdited = target.isUserEdited || request.markUserEdited
        if (request.markUserEdited &&
            newReviewState == ReviewState.NEEDS_REVIEW.name &&
            newReviewReason != ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED.name
        ) {
            newReviewState = ReviewState.CONFIRMED.name
            newReviewReason = null
        }

        val enriched = target.copy(
            accountId = effectiveAccount.id,
            categoryId = effectiveCategoryId,
            merchantRaw = newMerchantRaw,
            merchantNormalized = newMerchantNorm,
            note = effectiveNote,
            bookedAmountMinor = newBooked,
            exchangeRateMicros = newRate,
            rateSource = newRateSource,
            accountDeltaMinor = newAccountDelta,
            externalTradeNamespace = newExtNs,
            externalTradeNo = newExtNo,
            accountMatchConfidence = effectiveAccountConfidence.name,
            isUserEdited = finalUserEdited,
            reviewState = newReviewState,
            reviewReason = newReviewReason,
            sourceType = SourceType.MERGED.name,
            updatedAtEpochMs = nowEpochMs
        )
        transactionDao.update(enriched)

        if (request.markUserEdited &&
            effectiveCategoryId != null &&
            targetType != TransactionType.TRANSFER &&
            newMerchantNorm.isNotBlank() &&
            newMerchantNorm !in GENERIC_MERCHANTS
        ) {
            learnMerchantCategoryLocked(newMerchantNorm, targetType, effectiveCategoryId, nowEpochMs)
        }

        insertCaptureLogLocked(
            request = request,
            status = CaptureStatus.MERGED,
            transactionId = target.id,
            reason = "L3 merged into transaction #${target.id}",
            nowEpochMs = nowEpochMs
        )
        return AutoCommitResult.Merged(target.id)
    }

    private suspend fun applyEnrichmentFromEntity(
        target: TransactionEntity,
        source: TransactionEntity,
        nowEpochMs: Long
    ): TransactionEntity {
        if (target.isUserEdited) {
            return target.copy(sourceType = SourceType.MERGED.name, updatedAtEpochMs = nowEpochMs)
        }
        val targetMerchantGeneric = target.merchantNormalized.isBlank() || target.merchantNormalized in GENERIC_MERCHANTS
        val sourceMerchantSpecific = source.merchantNormalized.isNotBlank() && source.merchantNormalized !in GENERIC_MERCHANTS
        val newMerchantRaw = if (targetMerchantGeneric && sourceMerchantSpecific) source.merchantRaw else target.merchantRaw
        val newMerchantNorm = if (targetMerchantGeneric && sourceMerchantSpecific) source.merchantNormalized else target.merchantNormalized

        var newBooked = target.bookedAmountMinor
        var newRate = target.exchangeRateMicros
        var newRateSource = target.rateSource
        var newAccountDelta = target.accountDeltaMinor

        val targetAccount = accountDao.findById(target.accountId)
            ?: throw EntityNotFoundException("Account not found: ${target.accountId}")
        val targetAccountCurrency = CurrencySpec.of(targetAccount.currencyCode)

        if ((target.rateSource == RateSource.ESTIMATED_LOCAL_RATE.name ||
                target.rateSource == RateSource.NO_CONVERSION.name) &&
            source.rateSource == RateSource.BANK_CONFIRMED.name &&
            source.originalCurrency == target.originalCurrency &&
            source.originalAmountMinor == target.originalAmountMinor
        ) {
            newBooked = source.bookedAmountMinor
            newRate = source.exchangeRateMicros
            newRateSource = RateSource.BANK_CONFIRMED.name
            if (targetAccountCurrency == CurrencySpec.CNY) {
                newAccountDelta = newBooked
            }
        }

        return target.copy(
            merchantRaw = newMerchantRaw,
            merchantNormalized = newMerchantNorm,
            bookedAmountMinor = newBooked,
            exchangeRateMicros = newRate,
            rateSource = newRateSource,
            accountDeltaMinor = newAccountDelta,
            sourceType = SourceType.MERGED.name,
            updatedAtEpochMs = nowEpochMs
        )
    }

    private suspend fun resolveMonetaryBooking(
        type: TransactionType,
        originalAmountMinor: Long,
        originalCurrency: CurrencySpec,
        accountCurrency: CurrencySpec,
        bankConfirmedBaseMinor: Long?,
        userConfirmedBaseMinor: Long?,
        explicitAccountDeltaMinor: Long?,
        explicitAccountCurrency: CurrencySpec?
    ): ResolvedMonetaryBooking {
        if (type == TransactionType.TRANSFER && originalCurrency != accountCurrency) {
            throw InvalidLedgerOperationException(
                "TRANSFER source currency (${originalCurrency.code}) must match source account currency (${accountCurrency.code})"
            )
        }
        if (explicitAccountDeltaMinor != null) {
            validateManualAmount(explicitAccountDeltaMinor)
            if (explicitAccountCurrency != null && explicitAccountCurrency != accountCurrency) {
                throw InvalidLedgerOperationException(
                    "Explicit account currency (${explicitAccountCurrency.code}) does not match account currency (${accountCurrency.code})"
                )
            }
        }

        val bookedBaseMinor: Long
        val exchangeRateMicros: Long
        val rateSource: RateSource

        if (originalCurrency == CurrencySpec.CNY) {
            bookedBaseMinor = originalAmountMinor
            exchangeRateMicros = MoneyConstants.RATE_SCALE_MICROS
            rateSource = RateSource.EXACT_SAME_CURRENCY
        } else if (bankConfirmedBaseMinor != null) {
            exchangeRateMicros = CurrencyConverter.deriveExchangeRateMicros(
                originalAmountMinor = originalAmountMinor,
                originalCurrency = originalCurrency,
                bookedBaseMinor = bankConfirmedBaseMinor
            )
            bookedBaseMinor = bankConfirmedBaseMinor
            rateSource = RateSource.BANK_CONFIRMED
        } else if (userConfirmedBaseMinor != null) {
            exchangeRateMicros = CurrencyConverter.deriveExchangeRateMicros(
                originalAmountMinor = originalAmountMinor,
                originalCurrency = originalCurrency,
                bookedBaseMinor = userConfirmedBaseMinor
            )
            bookedBaseMinor = userConfirmedBaseMinor
            rateSource = RateSource.USER_CONFIRMED
        } else {
            // Option A (no exchange-rate conversion): record exact original currency directly.
            // bookedBaseMinor stays 0L so CNY totals never mix foreign amounts.
            bookedBaseMinor = 0L
            exchangeRateMicros = 0L
            rateSource = RateSource.NO_CONVERSION
        }

        val (accountDeltaMinor, reviewState, reviewReason) = resolveAccountDeltaOnly(
            type = type,
            originalAmountMinor = originalAmountMinor,
            originalCurrency = originalCurrency,
            bookedBaseMinor = bookedBaseMinor,
            accountCurrency = accountCurrency,
            explicitAccountDeltaMinor = explicitAccountDeltaMinor,
            explicitAccountCurrency = explicitAccountCurrency
        )

        return ResolvedMonetaryBooking(
            bookedBaseMinor = bookedBaseMinor,
            exchangeRateMicros = exchangeRateMicros,
            rateSource = rateSource,
            accountDeltaMinor = accountDeltaMinor,
            reviewState = reviewState,
            reviewReason = reviewReason
        )
    }

    private suspend fun resolveAccountDeltaOnly(
        type: TransactionType,
        originalAmountMinor: Long,
        originalCurrency: CurrencySpec,
        bookedBaseMinor: Long,
        accountCurrency: CurrencySpec,
        explicitAccountDeltaMinor: Long?,
        explicitAccountCurrency: CurrencySpec?
    ): Triple<Long, ReviewState, ReviewReason?> {
        if (type == TransactionType.TRANSFER && originalCurrency != accountCurrency) {
            throw InvalidLedgerOperationException(
                "TRANSFER source currency (${originalCurrency.code}) must match source account currency (${accountCurrency.code})"
            )
        }
        if (explicitAccountDeltaMinor != null) {
            validateManualAmount(explicitAccountDeltaMinor)
            if (explicitAccountCurrency != null && explicitAccountCurrency != accountCurrency) {
                throw InvalidLedgerOperationException(
                    "Explicit account currency (${explicitAccountCurrency.code}) does not match account currency (${accountCurrency.code})"
                )
            }
        }
        return when (accountCurrency) {
            originalCurrency -> Triple(originalAmountMinor, ReviewState.CONFIRMED, null)
            CurrencySpec.CNY -> Triple(bookedBaseMinor, ReviewState.CONFIRMED, null)
            else -> {
                if (explicitAccountDeltaMinor != null) {
                    Triple(explicitAccountDeltaMinor, ReviewState.CONFIRMED, null)
                } else {
                    // Third-currency account without explicit account-currency delta:
                    // keep delta at 0L and mark NEEDS_REVIEW so it is never silently treated as settled.
                    Triple(0L, ReviewState.NEEDS_REVIEW, ReviewReason.CROSS_CURRENCY_ACCOUNT_ESTIMATED)
                }
            }
        }
    }

    private suspend fun validateCategoryForType(type: TransactionType, categoryId: Long?) {
        if (type == TransactionType.TRANSFER) {
            if (categoryId != null) {
                throw InvalidLedgerOperationException("TRANSFER transaction must not have a categoryId")
            }
            return
        }
        if (categoryId == null) {
            throw InvalidLedgerOperationException("$type transaction requires a valid categoryId")
        }
        val category = categoryDao.findById(categoryId)
            ?: throw EntityNotFoundException("Category not found: $categoryId")
        if (category.kind != type.name) {
            throw InvalidLedgerOperationException(
                "Category kind (${category.kind}) does not match transaction type ($type)"
            )
        }
    }

    private suspend fun validateTransferAccounts(
        type: TransactionType,
        sourceAccount: AccountEntity,
        targetAccountId: Long?
    ): AccountEntity? {
        if (type != TransactionType.TRANSFER) {
            if (targetAccountId != null) {
                throw InvalidLedgerOperationException("Non-TRANSFER transaction must not specify targetAccountId")
            }
            return null
        }
        if (targetAccountId == null) {
            throw InvalidLedgerOperationException("TRANSFER requires a targetAccountId")
        }
        if (targetAccountId == sourceAccount.id) {
            throw InvalidLedgerOperationException("TRANSFER source and target account must be distinct")
        }
        return accountDao.findById(targetAccountId)
            ?: throw EntityNotFoundException("Target account not found: $targetAccountId")
    }

    private fun resolveTransferTargetAmount(
        type: TransactionType,
        fromCurrency: CurrencySpec,
        toCurrency: CurrencySpec?,
        sourceDeltaMinor: Long,
        providedTargetAmountMinor: Long?
    ): Long? {
        if (type != TransactionType.TRANSFER) {
            if (providedTargetAmountMinor != null) {
                throw InvalidLedgerOperationException("Non-TRANSFER transaction must not specify targetAmountMinor")
            }
            return null
        }
        val targetCurr = toCurrency ?: throw InvalidLedgerOperationException("Missing target currency for TRANSFER")
        return if (fromCurrency == targetCurr) {
            val targetAmt = providedTargetAmountMinor ?: sourceDeltaMinor
            if (targetAmt != sourceDeltaMinor) {
                throw InvalidLedgerOperationException(
                    "Same-currency TRANSFER targetAmountMinor ($targetAmt) must equal accountDeltaMinor ($sourceDeltaMinor)"
                )
            }
            targetAmt
        } else {
            val targetAmt = providedTargetAmountMinor
                ?: throw InvalidLedgerOperationException(
                    "Cross-currency TRANSFER (${fromCurrency.code} -> ${targetCurr.code}) requires explicit targetAmountMinor"
                )
            validateManualAmount(targetAmt)
            targetAmt
        }
    }

    private suspend fun learnMerchantCategoryLocked(
        merchantNormalized: String,
        transactionType: TransactionType,
        categoryId: Long,
        nowEpochMs: Long
    ) {
        val existing = merchantRuleDao.find(merchantNormalized, transactionType.name)
        val hitCount = if (existing != null && existing.categoryId == categoryId) {
            existing.hitCount + 1
        } else {
            1
        }
        merchantRuleDao.upsert(
            MerchantCategoryRuleEntity(
                merchantNormalized = merchantNormalized,
                transactionType = transactionType.name,
                categoryId = categoryId,
                hitCount = hitCount,
                updatedAtEpochMs = nowEpochMs
            )
        )
    }

    private suspend fun insertCaptureLogLocked(
        request: AutoCaptureCommitRequest,
        status: CaptureStatus,
        transactionId: Long?,
        reason: String,
        nowEpochMs: Long
    ) {
        captureLogDao.insert(
            CaptureLogEntity(
                capturedAtEpochMs = nowEpochMs,
                channel = request.captureChannel.name,
                packageName = request.packageName,
                title = LogSanitizer.sanitize(request.rawTitle),
                content = LogSanitizer.sanitize(request.rawContent),
                status = status.name,
                matchedRuleId = request.matchedRuleId,
                transactionId = transactionId,
                reason = reason
            )
        )
        captureLogDao.trimToLatest(CaptureLogDao.MAX_RETAINED_LOGS)
    }

    private suspend fun computeIncomingBaseForMatchLocked(request: AutoCaptureCommitRequest): Long? {
        if (request.originalCurrency == CurrencySpec.CNY) return request.originalAmountMinor
        if (request.bankConfirmedBaseMinor != null) return request.bankConfirmedBaseMinor
        val rateRow = exchangeRateDao.findByCurrency(request.originalCurrency.code) ?: return null
        return try {
            CurrencyConverter.convertToBaseMinor(
                originalAmountMinor = request.originalAmountMinor,
                originalCurrency = request.originalCurrency,
                exchangeRateMicros = rateRow.rateToCnyMicros
            )
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun validateManualAmount(amountMinor: Long) {
        if (amountMinor <= 0L) {
            throw InvalidMoneyAmountException("Amount must be strictly positive, got $amountMinor")
        }
        if (amountMinor > MoneyConstants.MAX_AMOUNT_MINOR) {
            throw MoneyOverflowException("Amount ($amountMinor) exceeds MAX_AMOUNT_MINOR")
        }
    }

    private fun validateAutoCaptureSource(request: AutoCaptureCommitRequest) {
        if (request.sourceChannel == SourceChannel.MANUAL) {
            throw InvalidLedgerOperationException("Auto capture must not use SourceChannel.MANUAL")
        }
        val expectedSourceType = when (request.captureChannel) {
            CaptureChannel.NOTIFICATION -> SourceType.NOTIFICATION
            CaptureChannel.ACCESSIBILITY -> SourceType.ACCESSIBILITY
        }
        if (request.sourceType != expectedSourceType) {
            throw InvalidLedgerOperationException(
                "Auto capture sourceType (${request.sourceType}) must match captureChannel (${request.captureChannel})"
            )
        }
    }

    private fun validateExternalTradePair(namespace: String?, tradeNo: String?) {
        val hasNs = namespace != null
        val hasNo = tradeNo != null
        if (hasNs != hasNo) {
            throw InvalidLedgerOperationException("externalTradeNamespace and externalTradeNo must both be set or both null")
        }
        if (namespace != null && tradeNo != null && (namespace.isBlank() || tradeNo.isBlank())) {
            throw InvalidLedgerOperationException("externalTradeNamespace and externalTradeNo must not be blank")
        }
    }

    private data class ResolvedMonetaryBooking(
        val bookedBaseMinor: Long,
        val exchangeRateMicros: Long,
        val rateSource: RateSource,
        val accountDeltaMinor: Long,
        val reviewState: ReviewState,
        val reviewReason: ReviewReason?
    )

    companion object {
        const val CROSS_CHANNEL_WINDOW_MS: Long = CrossChannelLinkagePolicy.CROSS_CHANNEL_WINDOW_MS

        private val GENERIC_MERCHANTS: Set<String> = CrossChannelLinkagePolicy.GENERIC_MERCHANTS
    }
}
