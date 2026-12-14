package com.checkin.app.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordCipherTest {

    private val key = ByteArray(RecordCipher.KEY_BYTES) { it.toByte() }

    @Test
    fun `a sealed record opens under its key and no other`() {
        val sealed = RecordCipher.seal(key, "record".toByteArray())
        assertArrayEquals("record".toByteArray(), RecordCipher.open(key, sealed))
        assertNull(RecordCipher.open(RecordCipher.newKey(), sealed))
    }

    @Test
    fun `a tampered or truncated batch does not open`() {
        val sealed = RecordCipher.seal(key, "record".toByteArray())
        sealed[sealed.size - 1] = (sealed.last() + 1).toByte()
        assertNull(RecordCipher.open(key, sealed))
        assertNull(RecordCipher.open(key, ByteArray(5)))
    }

    @Test
    fun `sealing twice never repeats the bytes`() {
        val a = RecordCipher.seal(key, "same".toByteArray())
        val b = RecordCipher.seal(key, "same".toByteArray())
        assertEquals(false, a.contentEquals(b))
    }

    @Test
    fun `a recovery key is 52 characters in groups of four and reads back to its key`() {
        val shown = RecordCipher.recoveryKeyOf(key)
        assertEquals(52, shown.count { it != '-' })
        assertEquals(true, shown.split("-").all { it.length == 4 })
        assertArrayEquals(key, RecordCipher.keyOfRecovery(shown))
    }

    @Test
    fun `a typed recovery key forgives case, spacing and look-alike letters`() {
        val shown = RecordCipher.recoveryKeyOf(key)
        val typed = shown.lowercase().replace("-", " ").replace('0', 'o').replace('1', 'l')
        assertArrayEquals(key, RecordCipher.keyOfRecovery(typed))
    }

    @Test
    fun `anything else is not a recovery key`() {
        assertNull(RecordCipher.keyOfRecovery("ABCD-EFGH"))
        assertNull(RecordCipher.keyOfRecovery(RecordCipher.recoveryKeyOf(key).replaceFirst(Regex("[A-Z0-9]"), "U")))
    }
}
