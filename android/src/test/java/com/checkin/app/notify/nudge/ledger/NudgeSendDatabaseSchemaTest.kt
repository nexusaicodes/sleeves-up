package com.checkin.app.notify.nudge.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Holds `nudges.db`'s version 5 migration SQL and its migration chain to the schema Room exported
 * for [NudgeSendDatabase.VERSION]. Room validates an opened file against the entities, and a
 * mismatch here falls to the destructive backstop on a user's first open after the update, wiping
 * the day's rings; this fails here instead.
 */
class NudgeSendDatabaseSchemaTest {

    private val schemaDir = File("schemas/com.checkin.app.notify.nudge.ledger.NudgeSendDatabase")

    /** Every `createSql` in the exported schema, with Room's table placeholder filled in. */
    private val exported: Set<String> by lazy {
        val json = File(schemaDir, "${NudgeSendDatabase.VERSION}.json").readText()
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

    /** There is no version 2 on any user's device (see the database's KDoc), so the steps are listed. */
    @Test
    fun `the migration chain is the known steps ending at the current version`() {
        val steps = NudgeSendDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        assertEquals(listOf(1 to 3, 3 to 4, 4 to NudgeSendDatabase.VERSION), steps)
    }

    @Test
    fun `the current version's schema is exported`() {
        assertTrue(File(schemaDir, "${NudgeSendDatabase.VERSION}.json").isFile)
    }

    @Test
    fun `every statement the version 5 migration creates is the one Room generates`() {
        listOf(
            NudgeSendDatabase.CREATE_RESPONSES,
            NudgeSendDatabase.CREATE_RESPONSES_AT_INDEX,
        ).forEach { sql -> assertTrue("not in the exported schema: $sql", sql in exported) }
    }
}
