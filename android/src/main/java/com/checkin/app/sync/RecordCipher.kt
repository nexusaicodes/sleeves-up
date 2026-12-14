package com.checkin.app.sync

import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption of the record: AES-256-GCM under the account's record key, which only the
 * user's devices hold. The server stores what [seal] makes and can read none of it.
 *
 * The key is shown once as a **recovery key**, 52 Crockford base32 characters in groups of four,
 * and typed on every other device. Lose it and no device can open the account's record again;
 * the server cannot help, by design.
 */
object RecordCipher {

    const val KEY_BYTES = 32

    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val GROUP = 4
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    private const val BITS_PER_CHAR = 5
    private const val BYTE_BITS = 8
    private const val BYTE_MASK = 0xFF
    private const val CHAR_MASK = 0x1F
    private const val RECOVERY_CHARS = (KEY_BYTES * BYTE_BITS + BITS_PER_CHAR - 1) / BITS_PER_CHAR

    /** Binds every sealed batch to this use, so no other ciphertext under the key opens as one. */
    private val AAD = "sleeves-up-sync-v1".toByteArray()

    private val random = SecureRandom()

    fun newKey(): ByteArray = ByteArray(KEY_BYTES).also(random::nextBytes)

    /** The nonce, then the ciphertext with its tag. */
    fun seal(key: ByteArray, plaintext: ByteArray): ByteArray {
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(AAD)
        return nonce + cipher.doFinal(plaintext)
    }

    /** The plaintext, or null when [sealed] was not made by [seal] under [key]. */
    fun open(key: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size <= NONCE_BYTES) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val spec = GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), spec)
            cipher.updateAAD(AAD)
            cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    fun recoveryKeyOf(key: ByteArray): String {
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
    fun keyOfRecovery(typed: String): ByteArray? {
        val cleaned = typed.uppercase()
            .filterNot { it == '-' || it.isWhitespace() }
            .map {
                when (it) {
                    'O' -> '0'
                    'I', 'L' -> '1'
                    else -> it
                }
            }
        if (cleaned.size != RECOVERY_CHARS) return null
        val out = ByteArrayOutputStream()
        var buffer = 0
        var bits = 0
        for (c in cleaned) {
            val value = ALPHABET.indexOf(c)
            if (value < 0) return null
            buffer = (buffer shl BITS_PER_CHAR) or value
            bits += BITS_PER_CHAR
            if (bits >= BYTE_BITS) {
                bits -= BYTE_BITS
                out.write((buffer shr bits) and BYTE_MASK)
            }
        }
        return out.toByteArray().takeIf { it.size == KEY_BYTES }
    }
}
