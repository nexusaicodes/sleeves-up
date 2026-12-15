package com.checkin.app.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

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

    /** Sealed by CryptoKit (`AES.GCM.SealedBox.combined`) under key bytes 0…31: the iOS app's batches open here. */
    @Test
    fun `a batch sealed on iOS opens here`() {
        val sealed = Base64.getDecoder().decode("1juyGED/r1m5w1mW8jd/KZxLd+StGMhCWRa1nocfeDwyXIps+EjC3WU=")
        assertEquals("sealed on iOS", RecordCipher.open(key, sealed)?.decodeToString())
    }
}
