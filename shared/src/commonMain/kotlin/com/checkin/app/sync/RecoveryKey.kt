package com.checkin.app.sync

/**
 * The record key as the user sees it: 52 Crockford base32 characters in groups of four. Both apps
 * show and read it here, so a key written down from one opens the record on the other.
 */
object RecoveryKey {
    /** The record key's length: AES-256. */
    const val KEY_BYTES = 32
    private const val GROUP = 4
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val BITS_PER_CHAR = 5
    private const val BYTE_BITS = 8
    private const val BYTE_MASK = 0xFF
    private const val CHAR_MASK = 0x1F
    private const val CHARS = (KEY_BYTES * BYTE_BITS + BITS_PER_CHAR - 1) / BITS_PER_CHAR

    /** [key] as the recovery key, e.g. `ABCD-EFGH-…`. */
    fun of(key: ByteArray): String {
        val chars = StringBuilder()
        var buffer = 0
        var bits = 0
        key.forEach { byte ->
            buffer = (buffer shl BYTE_BITS) or (byte.toInt() and BYTE_MASK)
            bits += BYTE_BITS
            while (bits >= BITS_PER_CHAR) {
                bits -= BITS_PER_CHAR
                chars.append(ALPHABET[(buffer shr bits) and CHAR_MASK])
            }
        }
        if (bits > 0) chars.append(ALPHABET[(buffer shl (BITS_PER_CHAR - bits)) and CHAR_MASK])
        return chars.chunked(GROUP).joinToString("-")
    }

    /**
     * The key a typed recovery key names, or null when it is not one. Forgiving as Crockford base32
     * is: case, spaces and dashes are ignored, and O, I and L read as 0, 1 and 1.
     */
    fun keyOf(typed: String): ByteArray? {
        val cleaned = typed.uppercase()
            .filterNot { it == '-' || it.isWhitespace() }
            .map {
                when (it) {
                    'O' -> '0'
                    'I', 'L' -> '1'
                    else -> it
                }
            }
        if (cleaned.size != CHARS) return null
        val out = ArrayList<Byte>(KEY_BYTES)
        var buffer = 0
        var bits = 0
        for (c in cleaned) {
            val value = ALPHABET.indexOf(c)
            if (value < 0) return null
            buffer = (buffer shl BITS_PER_CHAR) or value
            bits += BITS_PER_CHAR
            if (bits >= BYTE_BITS) {
                bits -= BYTE_BITS
                out.add(((buffer shr bits) and BYTE_MASK).toByte())
            }
        }
        return out.toByteArray().takeIf { it.size == KEY_BYTES }
    }
}
