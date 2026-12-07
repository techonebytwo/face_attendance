package com.faceattendance.kiosk.core.crypto

import java.io.File
import java.security.SecureRandom

/**
 * Supplies the SQLCipher passphrase: 32 random bytes generated once, stored only in wrapped form
 * (encrypted with a Keystore key) in the app's no-backup directory.
 * If the Keystore key is lost (e.g. device reset) the database cannot be opened; restore from backup instead.
 */
class DatabaseKeyProvider(
    private val wrappedKeyFile: File,
    private val wrapper: BlobCipher,
    private val random: SecureRandom = SecureRandom(),
) {
    @Synchronized
    fun getOrCreatePassphrase(): ByteArray {
        if (wrappedKeyFile.exists()) {
            return wrapper.decrypt(wrappedKeyFile.readBytes(), AAD)
        }
        val raw = ByteArray(32).also { random.nextBytes(it) }
        val tmp = File(wrappedKeyFile.parentFile, wrappedKeyFile.name + ".tmp")
        tmp.writeBytes(wrapper.encrypt(raw, AAD))
        check(tmp.renameTo(wrappedKeyFile)) { "could not persist database key" }
        return raw
    }

    companion object {
        private val AAD = "attendance-db-key-v1".toByteArray()
    }
}
