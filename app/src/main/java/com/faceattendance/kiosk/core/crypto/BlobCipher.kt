package com.faceattendance.kiosk.core.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Authenticated encryption of small blobs (embeddings, DB passphrase). Output = 12-byte IV || ciphertext+tag. */
interface BlobCipher {
    fun encrypt(plain: ByteArray, aad: ByteArray? = null): ByteArray
    fun decrypt(blob: ByteArray, aad: ByteArray? = null): ByteArray
}

internal object Gcm {
    const val IV_LEN = 12
    const val TAG_BITS = 128

    fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray?, iv: ByteArray? = null): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        if (iv == null) c.init(Cipher.ENCRYPT_MODE, key) else c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        if (aad != null) c.updateAAD(aad)
        val ct = c.doFinal(plain)
        val usedIv = c.iv
        require(usedIv.size == IV_LEN)
        return usedIv + ct
    }

    fun decrypt(key: SecretKey, blob: ByteArray, aad: ByteArray?): ByteArray {
        require(blob.size > IV_LEN) { "ciphertext too short" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob, 0, IV_LEN))
        if (aad != null) c.updateAAD(aad)
        return c.doFinal(blob, IV_LEN, blob.size - IV_LEN)
    }
}

/** AES-256-GCM key that lives inside Android Keystore (hardware-backed where available) and never leaves it. */
class KeystoreBlobCipher(private val alias: String) : BlobCipher {
    private val key: SecretKey by lazy { loadOrCreate() }

    private fun loadOrCreate(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return gen.generateKey()
    }

    override fun encrypt(plain: ByteArray, aad: ByteArray?) = Gcm.encrypt(key, plain, aad)
    override fun decrypt(blob: ByteArray, aad: ByteArray?) = Gcm.decrypt(key, blob, aad)
}

/** Software AES-GCM, used in JVM tests only (the key is in memory). */
class SoftwareBlobCipher(keyBytes: ByteArray = ByteArray(32).also { SecureRandom().nextBytes(it) }) : BlobCipher {
    private val key = SecretKeySpec(keyBytes, "AES")
    override fun encrypt(plain: ByteArray, aad: ByteArray?) = Gcm.encrypt(key, plain, aad)
    override fun decrypt(blob: ByteArray, aad: ByteArray?) = Gcm.decrypt(key, blob, aad)
}
