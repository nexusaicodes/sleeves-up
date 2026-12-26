package com.checkin.app.testing

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.checkin.app.data.local.MigrationSql

/**
 * A real SQLite in memory, on the JVM, behind the [MigrationSql] seam the record's migration and
 * open check run on: the triggers and the copy run against the engine a device runs, not a fake.
 */
class JvmSqlite :
    MigrationSql,
    AutoCloseable {
    private val connection: SQLiteConnection = BundledSQLiteDriver().open(":memory:")

    override fun exec(sql: String, args: List<Any?>) {
        if (args.isEmpty()) {
            connection.execSQL(sql)
            return
        }
        connection.prepare(sql).use { statement ->
            args.forEachIndexed { i, arg ->
                when (arg) {
                    null -> statement.bindNull(i + 1)
                    is String -> statement.bindText(i + 1, arg)
                    is Long -> statement.bindLong(i + 1, arg)
                    is Int -> statement.bindLong(i + 1, arg.toLong())
                    is Boolean -> statement.bindBoolean(i + 1, arg)
                    is Double -> statement.bindDouble(i + 1, arg)
                    else -> error("unbindable ${arg::class}")
                }
            }
            statement.step()
        }
    }

    override fun query(sql: String): List<List<Any?>> = connection.prepare(sql).use { statement ->
        buildList {
            while (statement.step()) {
                add(
                    (0 until statement.getColumnCount()).map { i ->
                        if (statement.isNull(i)) {
                            null
                        } else {
                            when (statement.getColumnType(i)) {
                                androidx.sqlite.SQLITE_DATA_INTEGER -> statement.getLong(i)
                                androidx.sqlite.SQLITE_DATA_FLOAT -> statement.getDouble(i)
                                else -> statement.getText(i)
                            }
                        }
                    },
                )
            }
        }
    }

    /**
     * Whether the engine refuses [sql]. A yes or no only: on the JVM the driver's exception is the
     * android.jar stub, which carries no message.
     */
    fun refuses(sql: String, args: List<Any?> = emptyList()): Boolean = runCatching { exec(sql, args) }.isFailure

    override fun close() = connection.close()
}
