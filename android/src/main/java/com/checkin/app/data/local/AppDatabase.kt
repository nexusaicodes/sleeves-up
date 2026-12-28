package com.checkin.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.checkin.app.record.RecordSchema
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * The record database, file `record.sqlite`: `habits`, `sessions`, `session_meta`, `nudges`,
 * `nudge_events`, `outbox` and `sync_position` (docs/app-data.md §4). The record's schema
 * version on the wire is [RecordSchema.VERSION]; Room's own version here is [VERSION], one ahead,
 * because version 3 (the session uuid) already existed on the unreleased v5.0 branch.
 *
 * **Every schema change is a real migration.** [MIGRATION_1_2] carries a v3.0 install's record into
 * habits. [MIGRATION_2_4] carries the shipped record into this schema ([RecordMigration]), and
 * [MIGRATION_3_4] does the same for a development install of the unshipped version 3, whose only
 * difference, `sessions.uuid`, the copy ignores.
 *
 * - **`ALTER TABLE ... DROP COLUMN` is not available** below Android 14 (SQLite 3.32.2 on APIs
 *   31–33): rebuild the table instead, as [RecordMigration] does.
 * - **The `CREATE` statements in [RecordTables] are what Room generates** for the entities (see
 *   `AppDatabase_Impl.createAllTables`), since Room validates the schema on the next open.
 * - **Triggers are not Room's**, nor part of its validation or export. Their text is
 *   [RecordSchema]'s, the same on both platforms, run in the migration, at creation and at every
 *   open (all `IF NOT EXISTS`).
 * - **The open check** runs at every open, before anything reads the record: a `sync_position` row
 *   another install wrote is deleted, and the outbox emptied when no row is left. The record
 *   travels in a backup and a device transfer; `device_id` does not.
 *
 * Each version's schema is exported to `android/schemas/` and committed. There is **no
 * `androidTest`**; `RecordMigrationTest` runs [RecordTables], the triggers and [RecordMigration]
 * against a bundled SQLite on the JVM. Verify a migration on a device too: install the previous
 * build, seed it, install over it.
 *
 * **There is no destructive fallback.** A file whose version has no path to [VERSION] fails to open
 * rather than being wiped, because nothing can re-create the record.
 */
@Database(
    entities = [
        HabitEntity::class,
        SessionEntity::class,
        SessionMetaEntity::class,
        NudgeEntity::class,
        NudgeEventEntity::class,
        OutboxEntity::class,
        SyncPositionEntity::class,
    ],
    version = AppDatabase.VERSION,
)
@TypeConverters(RecordConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun checkInSessionDao(): CheckInSessionDao
    abstract fun habitDao(): HabitDao
    abstract fun nudgeDao(): NudgeDao
    abstract fun outboxDao(): OutboxDao

    /** What the database needs from outside it: this install's id, and the migration's legacy reads. */
    interface Environment {
        val deviceId: String
        val legacy: RecordMigration.Legacy

        /** After the record opened, any migration committed: the stores it read may go. */
        fun opened() {}
    }

    companion object {
        internal const val VERSION = 4

        const val FILE_NAME = "record.sqlite"

        /** Today's file name, renamed to [FILE_NAME] before Room first opens it. */
        const val LEGACY_FILE_NAME = "_app"

        /** The stores the record replaced, deleted once: scheduler state and sync's old shadow copy. */
        val RETIRED_FILES = listOf("nudges.db", "sync.db")

        /** v3.0's record into habits, in version 2's shape. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(V2_CREATE_HABITS)
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_habits_uuid` ON `habits` (`uuid`)")
                db.execSQL(V2_CREATE_APP_STATE)
                db.execSQL("ALTER TABLE `sessions` ADD COLUMN `habit_id` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sessions_habit_id` ON `sessions` (`habit_id`)")
                db.execSQL(
                    "INSERT INTO `habits` (`id`, `uuid`, `name`, `archived`, `created_at`, `channel_id`) " +
                        "SELECT 1, ?, NULL, 0, COALESCE((SELECT MIN(`started_at`) FROM `sessions`), ?), " +
                        "'nudge_channel' " +
                        "WHERE NOT EXISTS (SELECT 1 FROM `habits`)",
                    arrayOf<Any>(UUID.randomUUID().toString(), System.currentTimeMillis()),
                )
                db.execSQL("INSERT OR IGNORE INTO `app_state` (`id`, `selected_habit_id`) VALUES (0, 1)")
            }
        }

        /** v4.x's record (version 2) into the record. */
        fun migration2To4(legacy: RecordMigration.Legacy) = recordMigration(HABITS_VERSION, legacy)

        /** The unshipped version 3 (version 2 plus `sessions.uuid`) into the record. */
        fun migration3To4(legacy: RecordMigration.Legacy) = recordMigration(SESSION_UUID_VERSION, legacy)

        private const val HABITS_VERSION = 2
        private const val SESSION_UUID_VERSION = 3

        private fun recordMigration(from: Int, legacy: RecordMigration.Legacy) = object : Migration(from, VERSION) {
            override fun migrate(db: SupportSQLiteDatabase) =
                RecordMigration(legacy, System::currentTimeMillis).migrate(db.asMigrationSql())
        }

        /** Every migration, oldest first; together they lead from version 1 to [VERSION]. */
        internal fun migrations(legacy: RecordMigration.Legacy): List<Migration> =
            listOf(MIGRATION_1_2, migration2To4(legacy), migration3To4(legacy))

        private const val V2_CREATE_HABITS = "CREATE TABLE IF NOT EXISTS `habits` (" +
            "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `uuid` TEXT NOT NULL, `name` TEXT, " +
            "`archived` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `channel_id` TEXT NOT NULL)"
        private const val V2_CREATE_APP_STATE = "CREATE TABLE IF NOT EXISTS `app_state` (" +
            "`id` INTEGER NOT NULL, `selected_habit_id` INTEGER NOT NULL, PRIMARY KEY(`id`))"

        /** [RecordTables.seedIfEmpty], at creation and every open. */
        fun seedIfEmpty(sql: MigrationSql, nowMillis: Long) = RecordTables.seedIfEmpty(sql, nowMillis)

        /** [RecordTables.openCheck], at every open. */
        fun openCheck(sql: MigrationSql, deviceId: String) = RecordTables.openCheck(sql, deviceId)

        /**
         * Before Room first opens the record: `_app` (with its `-wal`, `-shm` and `-journal`) becomes
         * `record.sqlite`, only when `_app` exists and `record.sqlite` does not, so a second run does
         * nothing; then the retired stores are deleted.
         */
        fun prepareFiles(context: Context) {
            val legacy = context.getDatabasePath(LEGACY_FILE_NAME)
            val target = context.getDatabasePath(FILE_NAME)
            moveRecord(legacy, target)
            RETIRED_FILES.forEach(context::deleteDatabase)
        }

        /**
         * Renames [from] and its side files to [to]'s name, the database last: [to] existing is what says
         * the move is done, so one cut short is finished by the next run. A rename that fails throws,
         * since Room would otherwise create an empty record at [to] and hide the one at [from] for good.
         */
        internal fun moveRecord(from: File, to: File) {
            if (!from.exists() || to.exists()) return
            MOVE_ORDER.forEach { suffix ->
                val file = File(from.path + suffix)
                if (file.exists() && !file.renameTo(File(to.path + suffix))) {
                    throw IOException("Could not rename ${file.name}")
                }
            }
        }

        private val MOVE_ORDER = listOf("-wal", "-shm", "-journal", "")

        @Volatile
        private var cached: AppDatabase? = null

        /**
         * The re-check inside the lock is load-bearing: two threads that both read a null `cached`
         * would otherwise each build a database with its own connection pool.
         */
        fun getDatabase(context: Context, environment: Environment): AppDatabase = cached ?: synchronized(this) {
            cached ?: run {
                prepareFiles(context.applicationContext)
                Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME)
                    .apply { migrations(environment.legacy).forEach { addMigrations(it) } }
                    .addCallback(callback(environment))
                    .build()
                    .also { cached = it }
            }
        }

        private fun callback(environment: Environment) = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                RecordSchema.STATEMENTS.forEach(db::execSQL)
            }

            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL(RecordSchema.FOREIGN_KEYS_ON)
                RecordSchema.STATEMENTS.forEach(db::execSQL)
                val sql = db.asMigrationSql()
                openCheck(sql, environment.deviceId)
                seedIfEmpty(sql, System.currentTimeMillis())
                environment.opened()
            }
        }
    }
}

/** Room's database as the record's migration code reads and writes it. */
fun SupportSQLiteDatabase.asMigrationSql(): MigrationSql = object : MigrationSql {
    override fun exec(sql: String, args: List<Any?>) {
        if (args.isEmpty()) execSQL(sql) else execSQL(sql, args.toTypedArray())
    }

    override fun query(sql: String): List<List<Any?>> = this@asMigrationSql.query(sql).use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    List(c.columnCount) { i ->
                        when (c.getType(i)) {
                            android.database.Cursor.FIELD_TYPE_NULL -> null
                            android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            else -> c.getString(i)
                        }
                    },
                )
            }
        }
    }
}
