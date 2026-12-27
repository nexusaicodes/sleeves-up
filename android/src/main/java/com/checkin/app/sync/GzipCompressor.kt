package com.checkin.app.sync

import com.checkin.app.platform.guarded
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** [SnapshotCompressor] with the platform's gzip, on the thread the runner's scope gives it, never the main one. */
object GzipCompressor : SnapshotCompressor {
    private const val CHUNK = 256 * 1024

    override suspend fun pack(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    override suspend fun unpack(bytes: ByteArray, limit: Int): ByteArray? =
        guarded("GzipCompressor.unpack", fallback = null) { read(bytes, limit) }

    private fun read(bytes: ByteArray, limit: Int): ByteArray? = GZIPInputStream(bytes.inputStream()).use { input ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(CHUNK)
        var n = input.read(buffer)
        while (n >= 0) {
            out.write(buffer, 0, n)
            if (out.size() > limit) return null
            n = input.read(buffer)
        }
        out.toByteArray()
    }
}
