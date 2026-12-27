package com.checkin.app.sync

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GzipCompressorTest {
    private val text = "one session, ".repeat(100_000).encodeToByteArray()

    @Test
    fun `a record packs as gzip and unpacks whole`() = runTest {
        val packed = GzipCompressor.pack(text)

        assertArrayEquals(byteArrayOf(0x1f, 0x8b.toByte()), packed.copyOf(2))
        assertArrayEquals(text, GzipCompressor.unpack(packed, limit = text.size))
    }

    @Test
    fun `what is past the limit or cut short or not gzip is not unpacked`() = runTest {
        val packed = GzipCompressor.pack(text)

        assertNull(GzipCompressor.unpack(packed, limit = 1000))
        assertNull(GzipCompressor.unpack(packed.copyOf(packed.size - 20), limit = text.size))
        assertNull(GzipCompressor.unpack("not gzip".encodeToByteArray(), limit = 1000))
    }
}
