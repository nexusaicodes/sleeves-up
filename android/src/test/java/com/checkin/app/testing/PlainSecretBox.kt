package com.checkin.app.testing

import com.checkin.app.sync.SyncStore
import java.util.Base64

/** A [SyncStore.SecretBox] that only encodes, standing in for the Keystore. */
class PlainSecretBox : SyncStore.SecretBox {
    override fun seal(plain: ByteArray): String = Base64.getEncoder().encodeToString(plain)

    override fun open(sealed: String): ByteArray? = Base64.getDecoder().decode(sealed)
}
