package com.checkin.app.sync

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Everything sync keeps on this device, over `sync.db` ([SyncDao]): the device id, the server's
 * last copy of the record, the pull cursor, the setup flow's progress, and the sign-in token, sealed
 * by [SecretBox] before it is written.
 */
class SyncStore(private val dao: SyncDao, private val box: SecretBox) {

    /** Seals a secret under a key that never leaves this device. */
    interface SecretBox {
        fun seal(plain: ByteArray): String

        /** Null when [sealed] no longer opens, as after a restore onto another device. */
        fun open(sealed: String): ByteArray?
    }

    /** This install's id, minted the first time it is asked for. Random: it names nothing but this install. */
    suspend fun deviceId(): String = dao.meta(SyncMeta.DEVICE_ID)
        ?: UUID.randomUUID().toString().also { dao.putMeta(SyncMeta(SyncMeta.DEVICE_ID, it)) }

    suspend fun token(): String? = dao.meta(SyncMeta.TOKEN)?.let(box::open)?.decodeToString()

    /** Whether sync is on: setup finished and signed in. */
    suspend fun isOn(): Boolean = progress().step == SetupStep.DONE && token() != null

    suspend fun setToken(token: String) = dao.putMeta(SyncMeta(SyncMeta.TOKEN, box.seal(token.toByteArray())))

    /** The account a store purchase is tied to ([SyncWire.SignInReply.accountId]). */
    suspend fun accountId(): String? = dao.meta(SyncMeta.ACCOUNT_ID)

    suspend fun setAccountId(accountId: String) = dao.putMeta(SyncMeta(SyncMeta.ACCOUNT_ID, accountId))

    suspend fun cursor(): Long = dao.meta(SyncMeta.CURSOR)?.toLongOrNull() ?: 0L

    /** The record as the server last held it for this device. */
    suspend fun synced(): SyncRecord = SyncRecord(
        sessions = dao.sessions().map { it.toSync() },
        habits = dao.habits().map { it.toSync() },
    )

    suspend fun saveSynced(record: SyncRecord, cursor: Long) = dao.saveSynced(record, cursor)

    /** The session this device last took the server's lease for; a round claims it for any other it opened. */
    suspend fun leasedSession(): String? = dao.meta(SyncMeta.LEASED_SESSION)

    suspend fun setLeasedSession(uuid: String) = dao.putMeta(SyncMeta(SyncMeta.LEASED_SESSION, uuid))

    suspend fun progress(): SetupProgress = SetupProgress(
        step = SetupStep.fromStored(dao.meta(SyncMeta.SETUP_STEP)),
        email = dao.meta(SyncMeta.SETUP_EMAIL),
        accountHasRecord = dao.meta(SyncMeta.SETUP_ACCOUNT_HAS_RECORD) == true.toString(),
    )

    suspend fun saveProgress(progress: SetupProgress) {
        dao.putMeta(SyncMeta(SyncMeta.SETUP_STEP, progress.step.storedValue))
        progress.email?.let { dao.putMeta(SyncMeta(SyncMeta.SETUP_EMAIL, it)) } ?: dao.deleteMeta(SyncMeta.SETUP_EMAIL)
        dao.putMeta(SyncMeta(SyncMeta.SETUP_ACCOUNT_HAS_RECORD, progress.accountHasRecord.toString()))
    }

    /**
     * What the last rounds left: when one last synced here (null before the first), and why the last
     * failed, as [SyncRunner] stored it (null once one synced).
     */
    data class LastRound(val syncedAt: Long?, val problem: String?)

    suspend fun lastRound() = LastRound(
        syncedAt = dao.meta(SyncMeta.LAST_SYNCED_AT)?.toLongOrNull(),
        problem = dao.meta(SyncMeta.LAST_PROBLEM),
    )

    suspend fun recordSynced(atMillis: Long) {
        dao.putMeta(SyncMeta(SyncMeta.LAST_SYNCED_AT, atMillis.toString()))
        dao.deleteMeta(SyncMeta.LAST_PROBLEM)
    }

    suspend fun recordProblem(problem: String) = dao.putMeta(SyncMeta(SyncMeta.LAST_PROBLEM, problem))

    /** Forgets the account and everything synced; keeps the device id. */
    suspend fun signOut() = dao.signOut()

    /** Whether first run is joining an account: the app stays on that join until the record arrives. */
    suspend fun joiningFromFirstRun(): Boolean = dao.meta(SyncMeta.FIRST_RUN_JOIN) == true.toString()

    suspend fun setJoiningFromFirstRun(joining: Boolean) = if (joining) {
        dao.putMeta(SyncMeta(SyncMeta.FIRST_RUN_JOIN, true.toString()))
    } else {
        dao.deleteMeta(SyncMeta.FIRST_RUN_JOIN)
    }
}

/** [SyncStore.SecretBox] under an AES key held in the Android Keystore, which never exports it. */
class KeystoreSecretBox : SyncStore.SecretBox {

    override fun seal(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(plain))
    }

    override fun open(sealed: String): ByteArray? = try {
        val bytes = Base64.getDecoder().decode(sealed)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
        cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES)
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "sync_secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val IV_BYTES = 12
    }
}
