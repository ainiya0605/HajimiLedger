package com.hajimiledger.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        MerchantCategoryRuleEntity::class,
        ExchangeRateEntity::class,
        CaptureLogEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class HajimiLedgerDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun transactionDao(): TransactionDao
    abstract fun merchantCategoryRuleDao(): MerchantCategoryRuleDao
    abstract fun exchangeRateDao(): ExchangeRateDao
    abstract fun captureLogDao(): CaptureLogDao

    companion object {
        const val DATABASE_NAME: String = "hajimi_ledger.db"

        /**
         * Global partial unique index on (externalTradeNamespace, externalTradeNo) across both active
         * and soft-deleted rows, ensuring re-dispatched notifications never resurrect user-undone trades.
         *
         * Note: Room's @Index annotation does not support SQLite partial index WHERE clauses, so this
         * index is installed via RoomDatabase.Callback (onCreate/onOpen) and is not emitted inside
         * Room's auto-generated 1.json schema snapshot. Every future Schema Migration MUST preserve
         * this exact partial unique index.
         */
        const val CREATE_EXTERNAL_TRADE_PARTIAL_UNIQUE_INDEX_SQL: String =
            """
            CREATE UNIQUE INDEX IF NOT EXISTS idx_tx_unique_external_trade
            ON transactions(externalTradeNamespace, externalTradeNo)
            WHERE externalTradeNamespace IS NOT NULL AND externalTradeNo IS NOT NULL
            """

        fun buildCallback(): Callback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                db.execSQL(CREATE_EXTERNAL_TRADE_PARTIAL_UNIQUE_INDEX_SQL)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                db.execSQL(CREATE_EXTERNAL_TRADE_PARTIAL_UNIQUE_INDEX_SQL)
            }
        }

        fun create(context: Context): HajimiLedgerDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                HajimiLedgerDatabase::class.java,
                DATABASE_NAME
            )
                .addCallback(buildCallback())
                .build()

        fun createInMemory(context: Context): HajimiLedgerDatabase =
            Room.inMemoryDatabaseBuilder(
                context.applicationContext,
                HajimiLedgerDatabase::class.java
            )
                .allowMainThreadQueries()
                .addCallback(buildCallback())
                .build()
    }
}
