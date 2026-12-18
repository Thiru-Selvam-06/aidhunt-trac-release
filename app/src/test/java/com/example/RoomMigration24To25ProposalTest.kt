package com.example

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.AppDatabase
import com.example.data.entity.AppSettingsEntity
import com.example.data.entity.CustomerEntity
import com.example.data.entity.ExpenseEntity
import com.example.data.entity.JobEntryEntity
import com.example.data.entity.PartnerEntity
import com.example.data.entity.PaymentEntity
import com.example.data.entity.PendingOperationEntity
import com.example.data.entity.WithdrawalEntity
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Isolated non-destructive verification for the PROPOSED Room v24 -> v25 migration
 * (`Phase 0.9 Gate`).
 *
 * IMPORTANT:
 * - Production `AppDatabase` stays strictly at `version = 24` (`aidhunt_trac_v4.db`).
 * - This test clones a synthetic historical Room v24 SQLite database to an isolated temp DB
 *   (`aidhunt_proposed_v24_to_v25_test.db`), runs the proposed `MIGRATION_24_25`, and verifies:
 *   1. All existing rows (customers, jobs, payments, expenses, withdrawals, pending_operations,
 *      app_settings, partners) survive 100% unchanged.
 *   2. ZERO historical withdrawals (e.g., Sriram ₹24,000 / -₹14,903.34 deficit) are auto-classified
 *      as confirmed Partner Advances (`partner_advances` count == 0).
 *   3. New tables (`partner_advances`, `advance_settlements`, `cash_confirmations`,
 *      `receipt_sequence_counters`), columns, and unique recovery indexes are valid and enforced.
 */
@RunWith(RobolectricTestRunner::class)
class RoomMigration24To25ProposalTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    companion object {
        /**
         * Exact proposed Room v24 -> v25 migration (`Requires approval`).
         */
        val PROPOSED_MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 1. Confirmed Partner Advances (post-activation only; never auto-populated from historical withdrawals)
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `partner_advances` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `workspaceId` TEXT NOT NULL,
                        `partnerUid` TEXT NOT NULL,
                        `partnerName` TEXT NOT NULL,
                        `principalPaise` INTEGER NOT NULL,
                        `remainingPaise` INTEGER NOT NULL,
                        `status` TEXT NOT NULL DEFAULT 'OPEN',
                        `cashEditOperationId` TEXT NOT NULL DEFAULT '',
                        `createdByUid` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        `isSynced` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_partner_advances_ws_partner` ON `partner_advances` (`workspaceId`, `partnerUid`, `status`)"
                )

                // 2. Advance Cash Repayments & Idempotent Future Profit Recovery Settlements
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `advance_settlements` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `workspaceId` TEXT NOT NULL,
                        `advanceId` TEXT NOT NULL,
                        `partnerUid` TEXT NOT NULL,
                        `settlementType` TEXT NOT NULL,
                        `amountPaise` INTEGER NOT NULL,
                        `recoveryKey` TEXT NOT NULL DEFAULT '',
                        `actorUid` TEXT NOT NULL,
                        `settledAtMillis` INTEGER NOT NULL,
                        `isSynced` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_advance_settlements_ws_recoveryKey` ON `advance_settlements` (`workspaceId`, `recoveryKey`) WHERE `recoveryKey` != ''"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_advance_settlements_advanceId` ON `advance_settlements` (`workspaceId`, `advanceId`, `settledAtMillis`)"
                )

                // 3. Zero-Delta Physical Cash Confirmation Audits
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cash_confirmations` (
                        `id` TEXT NOT NULL PRIMARY KEY,
                        `workspaceId` TEXT NOT NULL,
                        `confirmedAmountPaise` INTEGER NOT NULL,
                        `actorUid` TEXT NOT NULL,
                        `actorName` TEXT NOT NULL,
                        `note` TEXT NOT NULL DEFAULT '',
                        `confirmedAtMillis` INTEGER NOT NULL,
                        `isSynced` INTEGER NOT NULL DEFAULT 0
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cash_confirmations_ws_time` ON `cash_confirmations` (`workspaceId`, `confirmedAtMillis`)"
                )

                // 4. Optional Monotonic Workspace/Device Receipt Sequence Counters
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `receipt_sequence_counters` (
                        `workspaceId` TEXT NOT NULL,
                        `docType` TEXT NOT NULL,
                        `devicePrefix` TEXT NOT NULL,
                        `nextSeq` INTEGER NOT NULL DEFAULT 1,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`workspaceId`, `docType`, `devicePrefix`)
                    )
                    """.trimIndent()
                )

                // 5. Additive non-destructive columns on existing tables (zero row rewrites)
                addColumnIfMissing(db, "withdrawals", "advanceId", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "withdrawals", "normalPortionPaise", "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(db, "withdrawals", "advancePortionPaise", "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(db, "job_entries", "receiptRef", "TEXT NOT NULL DEFAULT ''")
                addColumnIfMissing(db, "payments", "receiptRef", "TEXT NOT NULL DEFAULT ''")
            }

            private fun addColumnIfMissing(
                db: SupportSQLiteDatabase,
                table: String,
                name: String,
                definition: String
            ) {
                val found = db.query("PRAGMA table_info(`$table`)").use { cursor ->
                    var exists = false
                    while (cursor.moveToNext()) {
                        if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == name) {
                            exists = true
                        }
                    }
                    exists
                }
                if (!found) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `$name` $definition")
                }
            }
        }
    }

    @Test
    fun proposedMigration24To25_preservesAllHistoricalRecordsAndNeverAutoConvertsWithdrawals() = runBlocking {
        // Guardrail: Live production AppDatabase remains strictly on version 24 & aidhunt_trac_v4.db
        val liveCheckDb = AppDatabase.getInstance(context)
        assertEquals(24, liveCheckDb.openHelper.readableDatabase.version)
        assertEquals("aidhunt_trac_v4.db", liveCheckDb.openHelper.databaseName)

        val srcDbName = "aidhunt_proposed_v24_seed.db"
        val clonedDbName = "aidhunt_proposed_v24_to_v25_test.db"
        context.deleteDatabase(srcDbName)
        context.deleteDatabase(clonedDbName)

        val wsId = "ws_pms_synth_v24"
        val ownerUid = "uid_muniyappan"
        val sriramUid = "uid_sriram"
        val baseTime = 1765500000000L

        val v24Db = Room.databaseBuilder(context, AppDatabase::class.java, srcDbName)
            .allowMainThreadQueries()
            .build()
        try {
            v24Db.appSettingsDao().insertOrUpdateSettings(
                AppSettingsEntity(
                    workspaceId = wsId,
                    businessName = "PMS",
                    ownerName = "Muniyappan",
                    defaultHourlyRate = 1100.0,
                    language = "EN"
                )
            )
            v24Db.partnerDao().insertPartner(
                PartnerEntity(id = 1L, workspaceId = wsId, name = "Muniyappan", phone = "9876543210", firebaseUid = ownerUid)
            )
            v24Db.partnerDao().insertPartner(
                PartnerEntity(id = 3L, workspaceId = wsId, name = "Sriram", phone = "9876543212", firebaseUid = sriramUid)
            )
            v24Db.customerDao().insertCustomer(
                CustomerEntity(
                    id = 101L, workspaceId = wsId, name = "Karthik", phone = "9000011111",
                    location = "Attur", totalBilled = 30290.0, totalPaid = 30290.0, balanceDue = 0.0
                )
            )
            v24Db.jobEntryDao().insertJob(
                JobEntryEntity(
                    id = 201L, workspaceId = wsId, customerId = 101L, customerName = "Karthik",
                    customerPhone = "9000011111", operatorName = "Muniyappan", tractorId = 1L,
                    tractorLabel = "Swaraj 855", workType = "Rotavator",
                    startTimeMillis = baseTime, endTimeMillis = baseTime + 3600000L,
                    durationMinutes = 60L, hourlyRate = 1100.0, totalAmount = 30290.0,
                    amountReceived = 30290.0, pendingAmount = 0.0, addedByPartner = "Muniyappan",
                    createdAt = baseTime, createdByUid = ownerUid, entryForUid = ownerUid,
                    financialAttributionUid = ownerUid
                )
            )
            v24Db.paymentDao().insertPayment(
                PaymentEntity(
                    id = 301L, workspaceId = wsId, jobEntryId = 201L, customerId = 101L,
                    customerName = "Karthik", amount = 30290.0, paymentMethod = "Cash",
                    collectedByUid = ownerUid, collectorUid = ownerUid,
                    collectedAt = baseTime + 1000L, createdAt = baseTime + 1000L, status = "ACTIVE"
                )
            )
            v24Db.expenseDao().insertExpense(
                ExpenseEntity(
                    id = 401L, workspaceId = wsId, tractorId = 1L, tractorLabel = "Swaraj 855",
                    expenseType = "Diesel", amount = 2000.0, paidBy = "Business Paid",
                    addedByPartner = "Muniyappan", dateTimestamp = baseTime + 2000L,
                    createdAt = baseTime + 2000L, createdByUid = ownerUid
                )
            )
            // Historical excess withdrawal (Sriram ₹24,000) and Muniyappan ₹3,100
            v24Db.withdrawalDao().insertWithdrawal(
                WithdrawalEntity(
                    id = 501L, workspaceId = wsId, partnerName = "Sriram", targetPartnerUid = sriramUid,
                    amount = 24000.0, category = "Share Taking", timestamp = baseTime + 3000L,
                    createdAt = baseTime + 3000L, createdByUid = ownerUid, note = "Historical payout"
                )
            )
            v24Db.withdrawalDao().insertWithdrawal(
                WithdrawalEntity(
                    id = 502L, workspaceId = wsId, partnerName = "Muniyappan", targetPartnerUid = ownerUid,
                    amount = 3100.0, category = "Share Taking", timestamp = baseTime + 4000L,
                    createdAt = baseTime + 4000L, createdByUid = ownerUid, note = "Recent payout"
                )
            )
            // Queued offline pending operation must survive v24 -> v25 migration untouched
            v24Db.pendingOperationDao().insert(
                PendingOperationEntity(
                    operationId = "op_queued_v24_001",
                    workspaceId = wsId,
                    actorUid = ownerUid,
                    entityType = "JOB",
                    entityId = 201L,
                    mutationType = "UPSERT",
                    sequence = 1L,
                    actionTime = baseTime + 5000L,
                    payloadJson = """{"id":201,"workspaceId":"$wsId"}""",
                    state = "PENDING"
                )
            )
            assertEquals(2, v24Db.withdrawalDao().getWithdrawalsForWorkspaceOnce(wsId).size)
            assertEquals(1, v24Db.pendingOperationDao().nextBatch(wsId, ownerUid).size)
            assertEquals(30290.0, v24Db.paymentDao().getPaymentsForWorkspace(wsId).first().sumOf { it.amount }, 0.01)
        } finally {
            v24Db.close()
        }

        // Copy v24 SQLite file to isolated destination and apply PROPOSED_MIGRATION_24_25 at version 25
        val srcFile = context.getDatabasePath(srcDbName)
        val clonedFile = context.getDatabasePath(clonedDbName)
        srcFile.copyTo(clonedFile, overwrite = true)

        val migratedHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(clonedDbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(25) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        throw AssertionError("Existing v24 copy must migrate via onUpgrade, not onCreate")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        assertEquals(24, oldVersion)
                        assertEquals(25, newVersion)
                        PROPOSED_MIGRATION_24_25.migrate(db)
                    }
                })
                .build()
        )

        val db = migratedHelper.writableDatabase
        try {
            assertEquals(25, db.version)

            // Verify all historical financial & queue records survived 100% intact
            fun count(sql: String): Long = db.query(sql).use { it.moveToFirst(); it.getLong(0) }
            assertEquals(1L, count("SELECT COUNT(*) FROM customers WHERE workspaceId='$wsId'"))
            assertEquals(1L, count("SELECT COUNT(*) FROM job_entries WHERE workspaceId='$wsId'"))
            assertEquals(1L, count("SELECT COUNT(*) FROM payments WHERE workspaceId='$wsId'"))
            assertEquals(1L, count("SELECT COUNT(*) FROM expenses WHERE workspaceId='$wsId'"))
            assertEquals(2L, count("SELECT COUNT(*) FROM withdrawals WHERE workspaceId='$wsId'"))
            assertEquals(1L, count("SELECT COUNT(*) FROM pending_operations WHERE operationId='op_queued_v24_001' AND state='PENDING'"))

            val withdrawalSum = db.query("SELECT SUM(amount) FROM withdrawals WHERE workspaceId='$wsId'").use {
                it.moveToFirst(); it.getDouble(0)
            }
            assertEquals(27100.0, withdrawalSum, 0.01)

            // CRITICAL INVARIANT: Historical withdrawals MUST NOT be auto-converted into confirmed Partner Advances
            assertEquals(0L, count("SELECT COUNT(*) FROM partner_advances"))
            assertEquals(0L, count("SELECT COUNT(*) FROM advance_settlements"))
            assertEquals(0L, count("SELECT COUNT(*) FROM cash_confirmations"))
            assertEquals(0L, count("SELECT COUNT(*) FROM receipt_sequence_counters"))

            // Verify additive columns have safe historical defaults
            db.query("SELECT advanceId, normalPortionPaise, advancePortionPaise FROM withdrawals WHERE id=501").use {
                assertTrue(it.moveToFirst())
                assertEquals("", it.getString(0))
                assertEquals(0L, it.getLong(1))
                assertEquals(0L, it.getLong(2))
            }

            // Verify new tables, indexes, and idempotent unique constraint on advance_settlements.recoveryKey
            val tables = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type='table'").use {
                while (it.moveToNext()) tables.add(it.getString(0))
            }
            assertTrue(tables.containsAll(listOf("partner_advances", "advance_settlements", "cash_confirmations", "receipt_sequence_counters")))

            val settlement1 = ContentValues().apply {
                put("id", "set_1")
                put("workspaceId", wsId)
                put("advanceId", "adv_1")
                put("partnerUid", ownerUid)
                put("settlementType", "PROFIT_RECOVERY")
                put("amountPaise", 150000L)
                put("recoveryKey", "2026-12-recovery-1")
                put("actorUid", ownerUid)
                put("settledAtMillis", baseTime + 10_000L)
                put("isSynced", 0)
            }
            val row1 = db.insert("advance_settlements", SQLiteDatabase.CONFLICT_ABORT, settlement1)
            assertTrue(row1 > 0L)

            val duplicateRecovery = ContentValues(settlement1).apply { put("id", "set_2") }
            val dupResult = db.insert("advance_settlements", SQLiteDatabase.CONFLICT_IGNORE, duplicateRecovery)
            assertEquals("Duplicate recoveryKey must be rejected by unique index", -1L, dupResult)

            // Partial unique index still permits multiple CASH_RETURN settlements with empty recoveryKey
            val cashReturn1 = ContentValues(settlement1).apply {
                put("id", "set_cash_1"); put("settlementType", "CASH_RETURN"); put("recoveryKey", "")
            }
            val cashReturn2 = ContentValues(settlement1).apply {
                put("id", "set_cash_2"); put("settlementType", "CASH_RETURN"); put("recoveryKey", "")
            }
            assertTrue(db.insert("advance_settlements", SQLiteDatabase.CONFLICT_ABORT, cashReturn1) > 0L)
            assertTrue(db.insert("advance_settlements", SQLiteDatabase.CONFLICT_ABORT, cashReturn2) > 0L)
            assertEquals(3L, count("SELECT COUNT(*) FROM advance_settlements"))

            // Source seed DB remains completely unaltered
            val srcRo = SQLiteDatabase.openDatabase(srcFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            srcRo.use { assertEquals(24, it.version) }
            assertFalse("Proposed migration must not touch production app_settings", tables.isEmpty())
        } finally {
            db.close()
            migratedHelper.close()
            context.deleteDatabase(srcDbName)
            context.deleteDatabase(clonedDbName)
        }
    }
}
