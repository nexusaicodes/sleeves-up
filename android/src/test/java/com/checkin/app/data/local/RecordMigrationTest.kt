package com.checkin.app.data.local

import com.checkin.app.record.RecordSchema
import com.checkin.app.record.Uuid7
import com.checkin.app.testing.JvmSqlite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * The record's migration on a real SQLite: today's v2 (and the unshipped v3) tables seeded the way
 * an install holds them, migrated, then read back. Room validates the tables' shape at open
 * (`AppDatabaseSchemaTest` holds the SQL to the export); this holds the copy, the triggers and the
 * open check. What it cannot hold is the install-over on a device, which the PR's checklist asks for.
 */
class RecordMigrationTest {

    private val db = JvmSqlite()
    private val tokyo = ZoneId.of("Asia/Tokyo")
    private val day = LocalDate.of(2026, 6, 15)
    private val nine = day.atTime(9, 0).atZone(tokyo).toInstant().toEpochMilli()
    private val hour = 3_600_000L
    private var savedSelection: String? = "unset"
    private val thisDevice = Uuid7.at(1L)
    private val other = Uuid7.at(2L)
    private val anchor = Uuid7.at(3L)
    private val entry = Uuid7.at(4L)

    private val legacy = object : RecordMigration.Legacy {
        override fun reminderMinute(oldHabitUuid: String): Int? = if (oldHabitUuid == "u1") 8 * 60 else null

        override fun snoozeMinutes(oldHabitUuid: String): Int? = if (oldHabitUuid == "u1") 20 else null

        override fun openSessionZone(oldSessionId: Long): String? = if (oldSessionId == 7L) "Europe/Paris" else null

        override val deviceZone: String = "Asia/Tokyo"

        override fun saveSelection(habitId: String?) {
            savedSelection = habitId
        }
    }

    @After
    fun close() = db.close()

    private fun v2() {
        db.exec(
            "CREATE TABLE `sessions` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`started_at` INTEGER NOT NULL, " +
                "`stopped_at` INTEGER, `duration` INTEGER, `date_key` TEXT NOT NULL, `closed_by` TEXT DEFAULT NULL, " +
                "`habit_id` INTEGER NOT NULL DEFAULT 1)",
        )
        db.exec(
            "CREATE TABLE `habits` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "`uuid` TEXT NOT NULL, `name` TEXT, " +
                "`archived` INTEGER NOT NULL DEFAULT 0, `created_at` INTEGER NOT NULL, `channel_id` TEXT NOT NULL)",
        )
        db.exec(
            "CREATE TABLE `app_state` (`id` INTEGER NOT NULL, `selected_habit_id` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        habit(1, "u1", "Reading", archived = false, createdAt = 1_000L)
        habit(2, "u2", "Gym\tclub ", archived = false, createdAt = 2_000L)
        habit(3, "u3", null, archived = true, createdAt = 3_000L)
        db.exec("INSERT INTO `app_state` VALUES (1, 2)")
    }

    private fun habit(id: Long, uuid: String, name: String?, archived: Boolean, createdAt: Long) = db.exec(
        "INSERT INTO `habits` VALUES (?, ?, ?, ?, ?, ?)",
        listOf(id, uuid, name, if (archived) 1L else 0L, createdAt, "nudge_channel_$id"),
    )

    private fun session(id: Long, startedAt: Long, stoppedAt: Long?, closedBy: String?, habitId: Long) = db.exec(
        "INSERT INTO `sessions` (`id`, `started_at`, `stopped_at`, `duration`, `date_key`, `closed_by`, `habit_id`) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
        listOf(id, startedAt, stoppedAt, stoppedAt?.minus(startedAt), day.toString(), closedBy, habitId),
    )

    private fun migrate() = RecordMigration(legacy) { nine + 30 * hour }.migrate(db)

    private fun count(sql: String) = (db.query(sql).single().single() as Long).toInt()

    @Test
    fun `habits are re-minted and carry their reminder settings`() {
        v2()
        migrate()

        val rows = db.query(
            "SELECT `id`, `name`, `status`, `reminder_time`, `snooze_duration`, `created_at` FROM `habits` ORDER BY `created_at`",
        )
        assertEquals(3, rows.size)
        rows.forEach { assertTrue(it[0] as String, Uuid7.isValid(it[0] as String)) }
        assertEquals(listOf("Reading", "active", "08:00", "PT20M", 1_000L), rows[0].drop(1))
        // Control characters become spaces and the name is trimmed, as every write normalises it.
        assertEquals(listOf("Gym club", "active", "10:00", "PT10M", 2_000L), rows[1].drop(1))
        assertEquals(listOf(null, "archived", "10:00", "PT10M", 3_000L), rows[2].drop(1))
    }

    @Test
    fun `the selection moves to settings under its habit's new id`() {
        v2()
        migrate()

        val gym = db.query("SELECT `id` FROM `habits` WHERE `created_at` = 2000").single().single()
        assertEquals(gym, savedSelection)
        assertEquals(
            0,
            count("SELECT COUNT(*) FROM sqlite_master WHERE `name` IN ('app_state', 'habits_v2', 'sessions_v2')"),
        )
    }

    @Test
    fun `each ending splits into a reason and a source`() {
        v2()
        session(1, nine, nine + hour, "in_app", 1)
        session(2, nine + 2 * hour, nine + 3 * hour, "widget", 1)
        session(3, nine + 4 * hour, nine + 5 * hour, "day_boundary", 2)
        session(4, nine + 6 * hour, nine + 7 * hour, "handover", 2)
        session(5, nine + 8 * hour, nine + 9 * hour, null, 1)
        session(6, nine + 10 * hour, nine + 11 * hour, "reminder_notification", 1)
        migrate()

        val meta = db.query(
            "SELECT m.`end_reason`, m.`end_source`, m.`start_source`, m.`start_device_id` FROM `sessions` s " +
                "JOIN `session_meta` m ON m.`session_id` = s.`id` ORDER BY s.`started_at`",
        )
        assertEquals(
            listOf(
                listOf("checked_out", "in_app", null, null),
                listOf("checked_out", "widget", null, null),
                listOf("day_boundary", null, null, null),
                listOf("handover", null, null, null),
                listOf("checked_out", null, null, null),
                listOf("checked_out", "session_reminder", null, null),
            ),
            meta,
        )
    }

    /** One open row survives, in the zone it was checked in under; any other open row closes at its midnight. */
    @Test
    fun `a second open session closes at its own midnight and the newest stays open`() {
        v2()
        session(6, nine, null, null, 1)
        session(7, nine + 2 * hour, null, null, 2)
        migrate()

        val rows = db.query("SELECT `started_at`, `ended_at`, `time_zone` FROM `sessions` ORDER BY `started_at`")
        val tokyoMidnight = day.plusDays(1).atStartOfDay(tokyo).toInstant().toEpochMilli()
        assertEquals(listOf(nine, tokyoMidnight, "Asia/Tokyo"), rows[0])
        assertEquals(listOf(nine + 2 * hour, null, "Europe/Paris"), rows[1])
        assertEquals(
            "day_boundary",
            db.query("SELECT `end_reason` FROM `session_meta` WHERE `end_reason` IS NOT NULL").single().single(),
        )
    }

    @Test
    fun `a session of a habit that is gone goes to the oldest habit and a stop before its start is held there`() {
        v2()
        session(1, nine, nine - hour, "in_app", 99)
        migrate()

        val reading = db.query("SELECT `id` FROM `habits` WHERE `created_at` = 1000").single().single()
        assertEquals(
            listOf(reading, nine, nine),
            db.query("SELECT `habit_id`, `started_at`, `ended_at` FROM `sessions`").single(),
        )
    }

    /** The unshipped v3 only added `sessions.uuid`, which the copy ignores. */
    @Test
    fun `version 3's extra column is ignored`() {
        v2()
        db.exec("ALTER TABLE `sessions` ADD COLUMN `uuid` TEXT NOT NULL DEFAULT ''")
        session(1, nine, nine + hour, "in_app", 1)
        migrate()

        assertEquals(1, count("SELECT COUNT(*) FROM `sessions`"))
        assertNull(db.query("SELECT * FROM pragma_table_info('sessions') WHERE `name` = 'uuid'").firstOrNull())
    }

    @Test
    fun `the migration installs every trigger`() {
        v2()
        migrate()

        val triggers = db.query("SELECT `name` FROM sqlite_master WHERE `type` = 'trigger'").map { it.single() }.toSet()
        assertEquals(RecordSchema.TRIGGER_NAMES.toSet(), triggers)
    }

    @Test
    fun `a migrated record refuses what the triggers refuse`() {
        v2()
        session(1, nine, null, null, 1)
        migrate()
        val habit = db.query("SELECT `id` FROM `habits` LIMIT 1").single().single()
        val open = db.query("SELECT `id` FROM `sessions` LIMIT 1").single().single()

        assertTrue(
            db.refuses(
                "INSERT INTO `sessions` VALUES (?, ?, ?, NULL, 'UTC')",
                listOf(
                    Uuid7.at(nine + hour),
                    habit,
                    nine + hour,
                ),
            ),
        )
        assertTrue(db.refuses("DELETE FROM `sessions`"))
        assertTrue(db.refuses("DELETE FROM `habits`"))
        assertTrue(db.refuses("UPDATE `sessions` SET `started_at` = 1 WHERE `id` = ?", listOf(open)))
        assertTrue(db.refuses("UPDATE `habits` SET `reminder_time` = '25:00'"))
        assertTrue(db.refuses("UPDATE `habits` SET `name` = ''"))
        assertFalse(db.refuses("UPDATE `sessions` SET `ended_at` = ? WHERE `id` = ?", listOf(nine + hour, open)))
    }

    @Test
    fun `a fresh record gets one seed habit however often it opens`() {
        RecordTables.CREATE.forEach(db::exec)
        RecordSchema.STATEMENTS.forEach(db::exec)

        AppDatabase.seedIfEmpty(db, nine)
        AppDatabase.seedIfEmpty(db, nine + hour)

        assertEquals(
            listOf(null, "active", "10:00", nine),
            db.query("SELECT `name`, `status`, `reminder_time`, `created_at` FROM `habits`").single(),
        )
    }

    /** A restored or transferred record carries another install's position: it goes, and the outbox with it. */
    @Test
    fun `the open check drops another install's position and its outbox`() {
        RecordTables.CREATE.forEach(db::exec)
        RecordSchema.STATEMENTS.forEach(db::exec)
        db.exec("INSERT INTO `sync_position` VALUES (?, 5, 0, ?)", listOf(other, anchor))
        db.exec("INSERT INTO `outbox` VALUES (?, '{}', 3)", listOf(entry))

        AppDatabase.openCheck(db, thisDevice)

        assertEquals(0, count("SELECT COUNT(*) FROM `sync_position`"))
        assertEquals(0, count("SELECT COUNT(*) FROM `outbox`"))
    }

    @Test
    fun `the open check keeps this install's position and its outbox`() {
        RecordTables.CREATE.forEach(db::exec)
        RecordSchema.STATEMENTS.forEach(db::exec)
        db.exec("INSERT INTO `sync_position` VALUES (?, 5, 0, ?)", listOf(thisDevice, anchor))
        db.exec("INSERT INTO `outbox` VALUES (?, '{}', 3)", listOf(entry))

        AppDatabase.openCheck(db, thisDevice)

        assertEquals(1, count("SELECT COUNT(*) FROM `sync_position`"))
        assertEquals(1, count("SELECT COUNT(*) FROM `outbox`"))
    }
}
