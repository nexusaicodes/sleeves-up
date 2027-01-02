package com.checkin.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Holds the record's hand-written migration SQL and its migration chain to the schema Room exported for
 * [AppDatabase.VERSION]. Room validates an opened file against the entities, so a migration whose
 * `CREATE` drifts from what Room generates fails on a user's first open after the update; this
 * fails here instead.
 */
class AppDatabaseSchemaTest {

    private val schemaDir = File("schemas/com.checkin.app.data.local.AppDatabase")

    /** Every `createSql` in the exported schema, with Room's table placeholder filled in. */
    private val exported: Set<String> by lazy {
        val json = File(schemaDir, "${AppDatabase.VERSION}.json").readText()
        val tableOrSql = Regex(""""tableName": "(\w+)"|"createSql": "((?:[^"\\]|\\.)*)"""")
        var table = ""
        tableOrSql.findAll(json).mapNotNull { match ->
            val (name, sql) = match.destructured
            if (name.isNotEmpty()) {
                table = name
                null
            } else {
                sql.replace("\${TABLE_NAME}", table)
            }
        }.toSet()
    }

    private val noLegacy = object : RecordMigration.Legacy {
        override fun reminderMinute(oldHabitUuid: String): Int? = null

        override fun snoozeMinutes(oldHabitUuid: String): Int? = null

        override fun openSessionZone(oldSessionId: Long): String? = null

        override val deviceZone: String = "UTC"

        override fun saveSelection(habitId: String?) = Unit
    }

    /** Every version an install can hold has one path to the current one, and none skips past it. */
    @Test
    fun `every earlier version reaches the current version`() {
        val steps = AppDatabase.migrations(noLegacy).associate { it.startVersion to it.endVersion }
        (1 until AppDatabase.VERSION).forEach { from ->
            var at = from
            while (at < AppDatabase.VERSION) at = steps[at] ?: error("no migration from version $at")
            assertEquals(AppDatabase.VERSION, at)
        }
        assertEquals((1 until AppDatabase.VERSION).toSet(), steps.keys)
    }

    @Test
    fun `the current version's schema is exported`() {
        assertTrue(File(schemaDir, "${AppDatabase.VERSION}.json").isFile)
    }

    /** The migration builds the record's tables from [RecordTables]; Room then checks them against the entities. */
    @Test
    fun `every statement the migration creates is the one Room generates`() {
        RecordTables.CREATE.forEach { sql -> assertTrue("not in the exported schema: $sql", sql in exported) }
        assertEquals(exported, RecordTables.CREATE.toSet())
    }
}
