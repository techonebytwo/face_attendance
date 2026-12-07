package com.faceattendance.kiosk.core.crypto

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password-protected backup container.
 *
 * Layout: "FABK" | u8 formatVersion | i32 iterations | 16B salt | 12B IV | AES-256-GCM(ciphertext+tag)
 * The header is authenticated as AAD, so any tampering with it or the payload fails decryption.
 */
class BackupCrypto(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    class WrongPasswordOrCorrupt : Exception("Wrong password or corrupted backup file")
    class NotABackup(msg: String) : Exception(msg)

    fun encrypt(plain: ByteArray, password: CharArray): ByteArray {
        require(password.size >= MIN_PASSWORD) { "backup password must have at least $MIN_PASSWORD characters" }
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(Gcm.IV_LEN).also { random.nextBytes(it) }
        val header = header(iterations, salt)
        val key = derive(password, salt, iterations)
        val blob = Gcm.encrypt(key, plain, header, iv)
        return header + blob
    }

    fun decrypt(data: ByteArray, password: CharArray): ByteArray {
        if (data.size < HEADER_LEN + Gcm.IV_LEN + 16) throw NotABackup("file too small")
        val input = DataInputStream(data.inputStream())
        val magic = ByteArray(4).also { input.readFully(it) }
        if (!magic.contentEquals(MAGIC)) throw NotABackup("not a Face Attendance backup")
        val ver = input.readUnsignedByte()
        if (ver != FORMAT_VERSION) throw NotABackup("unsupported backup format $ver")
        val iters = input.readInt()
        if (iters !in 10_000..5_000_000) throw NotABackup("invalid header")
        val salt = ByteArray(16).also { input.readFully(it) }
        val header = data.copyOfRange(0, HEADER_LEN)
        val key = derive(password, salt, iters)
        try {
            return Gcm.decrypt(key, data.copyOfRange(HEADER_LEN, data.size), header)
        } catch (e: AEADBadTagException) {
            throw WrongPasswordOrCorrupt()
        }
    }

    private fun header(iters: Int, salt: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).use { out ->
            out.write(MAGIC); out.writeByte(FORMAT_VERSION); out.writeInt(iters); out.write(salt)
        }
        return bos.toByteArray()
    }

    private fun derive(password: CharArray, salt: ByteArray, iters: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iters, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        val MAGIC = "FABK".toByteArray()
        const val FORMAT_VERSION = 1
        const val HEADER_LEN = 4 + 1 + 4 + 16
        const val DEFAULT_ITERATIONS = 200_000
        const val MIN_PASSWORD = 8
    }
}
