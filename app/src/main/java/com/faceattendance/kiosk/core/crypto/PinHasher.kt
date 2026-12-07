package com.faceattendance.kiosk.core.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Slow salted PIN hashing (PBKDF2-HMAC-SHA256). Format: `pbkdf2$<iterations>$<saltB64>$<hashB64>`.
 * The iteration count is stored with the hash so it can be raised later without breaking old hashes.
 */
class PinHasher(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) {
    fun hash(pin: String): String {
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val h = derive(pin, salt, iterations)
        val enc = Base64.getEncoder()
        return "pbkdf2$$iterations$${enc.encodeToString(salt)}$${enc.encodeToString(h)}"
    }

    fun verify(pin: String, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val iters = parts[1].toIntOrNull() ?: return false
        val dec = Base64.getDecoder()
        val salt = runCatching { dec.decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { dec.decode(parts[3]) }.getOrNull() ?: return false
        val actual = derive(pin, salt, iters)
        return MessageDigest.isEqual(expected, actual)
    }

    private fun derive(pin: String, salt: ByteArray, iters: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iters, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        const val DEFAULT_ITERATIONS = 120_000
        const val ADMIN_PIN_MIN_LENGTH = 6
        const val EMPLOYEE_PIN_MIN_LENGTH = 4

        fun isValidAdminPin(pin: String) = pin.length >= ADMIN_PIN_MIN_LENGTH && pin.all { it.isDigit() } && !isTrivial(pin)
        fun isValidEmployeePin(pin: String) = pin.length >= EMPLOYEE_PIN_MIN_LENGTH && pin.all { it.isDigit() } && !isTrivial(pin)

        /** Rejects all-same digits and simple ascending/descending runs. */
        fun isTrivial(pin: String): Boolean {
            if (pin.isEmpty()) return true
            if (pin.all { it == pin[0] }) return true
            val asc = pin.zipWithNext().all { (a, b) -> b - a == 1 }
            val desc = pin.zipWithNext().all { (a, b) -> a - b == 1 }
            return asc || desc
        }
    }
}
