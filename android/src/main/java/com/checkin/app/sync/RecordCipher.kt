package com.checkin.app.sync

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * End-to-end encryption of the record: AES-256-GCM under the account's record key, which only the
 * user's devices hold. The server stores what [seal] makes and can read none of it.
 *
 * The key is shown once as a recovery key ([RecoveryKey]) and typed on every other device. Lose it
 * and no device can open the account's record again; the server cannot help, by design. The sealed
 * form (nonce, then ciphertext and tag) is CryptoKit's `AES.GCM.SealedBox.combined`, so either app
 * opens the other's batches.
 */
object RecordCipher {

    const val KEY_BYTES = RecoveryKey.KEY_BYTES

    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128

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
}
