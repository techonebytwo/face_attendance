package com.faceattendance.kiosk.core

import com.faceattendance.kiosk.core.crypto.BackupCrypto
import com.faceattendance.kiosk.core.crypto.DatabaseKeyProvider
import com.faceattendance.kiosk.core.crypto.LockoutPolicy
import com.faceattendance.kiosk.core.crypto.LockoutState
import com.faceattendance.kiosk.core.crypto.PinHasher
import com.faceattendance.kiosk.core.crypto.SoftwareBlobCipher
import com.faceattendance.kiosk.core.math.VectorMath
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.File

class CryptoTest {
    private val fastHasher = PinHasher(iterations = 1_000)

    @Test fun pinHashVerifiesAndIsSalted() {
        val a = fastHasher.hash("482915"); val b = fastHasher.hash("482915")
        assertNotEquals(a, b, "same PIN must produce different salted hashes")
        assertTrue(fastHasher.verify("482915", a))
        assertFalse(fastHasher.verify("482916", a))
        assertFalse(fastHasher.verify("482915", "garbage"))
        assertFalse(a.contains("482915"))
    }

    @Test fun defaultIterationsAreSlow() { assertTrue(PinHasher.DEFAULT_ITERATIONS >= 100_000) }

    @ParameterizedTest @ValueSource(strings = ["12345", "111111", "123456", "654321", "12a456", ""])
    fun weakAdminPinsRejected(pin: String) = assertFalse(PinHasher.isValidAdminPin(pin))

    @Test fun strongAdminPinAccepted() = assertTrue(PinHasher.isValidAdminPin("480317"))

    @Test fun lockoutGrowsAfterFiveFailures() {
        val p = LockoutPolicy()
        assertEquals(0, p.lockDurationMs(4))
        assertEquals(30_000, p.lockDurationMs(5))
        assertEquals(60_000, p.lockDurationMs(6))
        assertEquals(120_000, p.lockDurationMs(7))
        assertEquals(p.maxLockMs, p.lockDurationMs(50))
        var s = LockoutState()
        repeat(5) { s = s.onFailure(p, 1_000) }
        assertTrue(s.isLocked(1_000)); assertFalse(s.isLocked(31_001))
        assertEquals(0, s.onSuccess().failures)
    }

    @Test fun blobCipherRoundTripAndAadBinding() {
        val c = SoftwareBlobCipher()
        val plain = VectorMath.toBytes(floatArrayOf(0.1f, -0.2f, 0.3f))
        val ct = c.encrypt(plain, "tmpl:1".toByteArray())
        assertFalse(ct.copyOfRange(12, ct.size).contentEquals(plain))
        assertArrayEquals(plain, c.decrypt(ct, "tmpl:1".toByteArray()))
        assertThrows(Exception::class.java) { c.decrypt(ct, "tmpl:2".toByteArray()) }
    }

    @Test fun dbKeyIsStableAndStoredWrapped(@TempDir dir: File) {
        val wrapper = SoftwareBlobCipher()
        val f = File(dir, "k")
        val k1 = DatabaseKeyProvider(f, wrapper).getOrCreatePassphrase()
        val k2 = DatabaseKeyProvider(f, wrapper).getOrCreatePassphrase()
        assertArrayEquals(k1, k2)
        assertEquals(32, k1.size)
        assertFalse(f.readBytes().toList().windowed(32).any { it.toByteArray().contentEquals(k1) }, "raw key must not be on disk")
    }

    @Test fun backupCryptoRoundTripWrongPasswordAndTamper() {
        val bc = BackupCrypto(iterations = 10_000)
        val data = "hello attendance".toByteArray()
        val enc = bc.encrypt(data, "correct horse".toCharArray())
        assertArrayEquals(data, bc.decrypt(enc, "correct horse".toCharArray()))
        assertThrows(BackupCrypto.WrongPasswordOrCorrupt::class.java) { bc.decrypt(enc, "wrong password".toCharArray()) }
        val tampered = enc.copyOf().also { it[it.size - 5] = (it[it.size - 5].toInt() xor 1).toByte() }
        assertThrows(BackupCrypto.WrongPasswordOrCorrupt::class.java) { bc.decrypt(tampered, "correct horse".toCharArray()) }
        val badHeader = enc.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertThrows(BackupCrypto.WrongPasswordOrCorrupt::class.java) { bc.decrypt(badHeader, "correct horse".toCharArray()) }
        assertThrows(BackupCrypto.NotABackup::class.java) { bc.decrypt(ByteArray(100), "correct horse".toCharArray()) }
        assertThrows(IllegalArgumentException::class.java) { bc.encrypt(data, "short".toCharArray()) }
    }

    @Test fun vectorMath() {
        val v = VectorMath.l2Normalize(floatArrayOf(3f, 4f))
        assertEquals(0.6f, v[0], 1e-6f); assertEquals(0.8f, v[1], 1e-6f)
        assertEquals(1f, VectorMath.cosine(floatArrayOf(1f, 2f), floatArrayOf(2f, 4f)), 1e-6f)
        assertEquals(0f, VectorMath.cosine(floatArrayOf(0f, 0f), floatArrayOf(2f, 4f)))
        assertArrayEquals(floatArrayOf(1.5f, -2f), VectorMath.fromBytes(VectorMath.toBytes(floatArrayOf(1.5f, -2f))))
        assertArrayEquals(floatArrayOf(0f, 0f), VectorMath.l2Normalize(floatArrayOf(0f, 0f)))
    }
}
