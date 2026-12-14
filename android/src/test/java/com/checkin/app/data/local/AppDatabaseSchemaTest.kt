package com.checkin.app.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Holds `_app`'s hand-written migration SQL and its migration chain to the schema Room exported for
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

    @Test
    fun `the migrations lead from version 1 to the current version without a gap`() {
        val steps = AppDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        val expected = (1 until AppDatabase.VERSION).map { it to it + 1 }
        assertEquals(expected, steps)
    }

    @Test
    fun `the current version's schema is exported`() {
        assertTrue(File(schemaDir, "${AppDatabase.VERSION}.json").isFile)
    }

    @Test
    fun `every statement a migration creates is the one Room generates`() {
        listOf(
            AppDatabase.CREATE_HABITS,
            AppDatabase.CREATE_HABITS_UUID_INDEX,
            AppDatabase.CREATE_APP_STATE,
            AppDatabase.CREATE_SESSIONS_HABIT_INDEX,
            AppDatabase.CREATE_SESSIONS_UUID_INDEX,
        ).forEach { sql -> assertTrue("not in the exported schema: $sql", sql in exported) }
    }

    @Test
    fun `every column a migration adds is the one Room generates`() {
        val sessions = exported.single { it.startsWith("CREATE TABLE IF NOT EXISTS `sessions`") }
        listOf(AppDatabase.SESSIONS_HABIT_ID_COLUMN, AppDatabase.SESSIONS_UUID_COLUMN).forEach { added ->
            val column = Regex(""", ${Regex.escape(added)}[,)]""")
            assertTrue("not a column of the exported sessions table: $added", column.containsMatchIn(sessions))
        }
    }
}
