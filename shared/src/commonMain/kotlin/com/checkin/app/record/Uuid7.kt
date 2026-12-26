package com.checkin.app.record

import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * The record's ids: lowercase UUIDv7 strings (RFC 9562), the same on every device. The first 48 bits
 * are the creation instant in epoch milliseconds, so ids sort by time and an outbox read oldest first
 * is read by id.
 *
 * [Minter] keeps the ids one install mints in strict order even within one millisecond, by counting
 * in the 12 bits after the version (RFC 9562 §6.2, method 1). It holds state and is not thread-safe;
 * each app keeps one and calls it under its own lock. [at] mints one id for a given instant, as the
 * migration does for rows recorded before ids were v7.
 */
@OptIn(ExperimentalUuidApi::class)
object Uuid7 {

    private val PATTERN = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    /** Whether [id] is a lowercase UUIDv7, its version and variant checked. */
    fun isValid(id: String?): Boolean = id != null && PATTERN.matches(id)

    /** The instant [id] was minted at, in epoch milliseconds. */
    fun timeOf(id: String): Long = id.replace("-", "").substring(0, TIME_HEX).toLong(HEX)

    /** A fresh id for [ms], its other 74 bits random. */
    fun at(ms: Long): String = build(ms, randomBits = Uuid.random().toByteArray(), counter = null)

    /** Mints ids in strict order for one install; see the object doc. */
    class Minter(private val clock: () -> Long) {
        private var lastMs = Long.MIN_VALUE
        private var counter = 0

        fun next(): String {
            val now = clock()
            if (now > lastMs) {
                lastMs = now
                counter = 0
            } else {
                counter++
                if (counter > MAX_COUNTER) {
                    lastMs++
                    counter = 0
                }
            }
            return build(lastMs, randomBits = Uuid.random().toByteArray(), counter = counter)
        }
    }

    private fun build(ms: Long, randomBits: ByteArray, counter: Int?): String {
        require(ms in 0..MAX_MS) { "an instant outside UUIDv7's 48 bits: $ms" }
        val bytes = randomBits.copyOf(BYTES)
        for (i in 0 until TIME_BYTES) bytes[i] = (ms ushr (BITS_PER_BYTE * (TIME_BYTES - 1 - i))).toByte()
        val randA =
            counter
                ?: (
                    ((randomBits[RAND_A_HIGH].toInt() and LOW_NIBBLE) shl BITS_PER_BYTE) or
                        (randomBits[RAND_A_LOW].toInt() and BYTE)
                    )
        bytes[RAND_A_HIGH] = (VERSION or ((randA ushr BITS_PER_BYTE) and LOW_NIBBLE)).toByte()
        bytes[RAND_A_LOW] = (randA and BYTE).toByte()
        bytes[VARIANT_BYTE] = (VARIANT or (randomBits[VARIANT_BYTE].toInt() and VARIANT_MASK)).toByte()
        return Uuid.fromByteArray(bytes).toString()
    }

    private const val BYTES = 16
    private const val RAND_A_HIGH = 6
    private const val RAND_A_LOW = 7
    private const val VARIANT_BYTE = 8
    private const val TIME_BYTES = 6
    private const val TIME_HEX = 12
    private const val HEX = 16
    private const val BITS_PER_BYTE = 8
    private const val BYTE = 0xff
    private const val LOW_NIBBLE = 0x0f
    private const val VERSION = 0x70
    private const val VARIANT = 0x80
    private const val VARIANT_MASK = 0x3f
    private const val MAX_COUNTER = 0xfff
    private const val MAX_MS = (1L shl 48) - 1
}
