package com.checkin.app.sync

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecoveryKeyTest {

    private val key = ByteArray(RecoveryKey.KEY_BYTES) { it.toByte() }

    /** Pinned: both apps must show this key the same way, for as long as any user has one written down. */
    @Test
    fun `key bytes 0 to 31 read as this recovery key`() {
        assertEquals(PINNED, RecoveryKey.of(key))
    }

    @Test
    fun `a recovery key is 52 characters in groups of four and reads back to its key`() {
        val shown = RecoveryKey.of(key)
        assertEquals(52, shown.count { it != '-' })
        assertTrue(shown.split("-").all { it.length == 4 })
        assertContentEquals(key, RecoveryKey.keyOf(shown))
    }

    @Test
    fun `a typed recovery key forgives case and spacing and look-alike letters`() {
        val typed = RecoveryKey.of(key).lowercase().replace("-", " ").replace('0', 'o').replace('1', 'l')
        assertContentEquals(key, RecoveryKey.keyOf(typed))
    }

    @Test
    fun `anything else is not a recovery key`() {
        assertNull(RecoveryKey.keyOf("ABCD-EFGH"))
        assertNull(RecoveryKey.keyOf(RecoveryKey.of(key).replaceFirst(Regex("[A-Z0-9]"), "U")))
    }

    private companion object {
        const val PINNED = "000G-40R4-0M30-E209-185G-R38E-1W81-24GK-2GAH-C5RR-34D1-P70X-3RFG"
    }
}
