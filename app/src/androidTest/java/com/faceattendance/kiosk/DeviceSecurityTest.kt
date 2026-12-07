package com.faceattendance.kiosk

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.faceattendance.kiosk.core.crypto.DatabaseKeyProvider
import com.faceattendance.kiosk.core.crypto.KeystoreBlobCipher
import com.faceattendance.kiosk.data.db.AppDatabase
import com.faceattendance.kiosk.data.db.EmployeeEntity
import kotlinx.coroutines.test.runTest
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Runs on a real device or emulator: ./gradlew :app:connectedDebugAndroidTest */
@RunWith(AndroidJUnit4::class)
class DeviceSecurityTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun installedPackageHasNoInternetPermissionAndNoBackup() {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val perms = info.requestedPermissions?.toList().orEmpty()
        assertFalse(perms.toString(), "android.permission.INTERNET" in perms)
        assertEquals(0, ctx.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }

    @Test fun keystoreCipherRoundTripsAndRejectsWrongAad() {
        val c = KeystoreBlobCipher("fa_test_key")
        val ct = c.encrypt(byteArrayOf(1, 2, 3), "a".toByteArray())
        assertArrayEquals(byteArrayOf(1, 2, 3), c.decrypt(ct, "a".toByteArray()))
        assertFalse(runCatching { c.decrypt(ct, "b".toByteArray()) }.isSuccess)
    }

    @Test fun databaseFileIsEncryptedAtRest() = runTest {
        System.loadLibrary("sqlcipher")
        val name = "enc-test.db"
        ctx.deleteDatabase(name)
        val keyFile = File(ctx.noBackupFilesDir, "enc-test.key").apply { delete() }
        val pass = DatabaseKeyProvider(keyFile, KeystoreBlobCipher("fa_test_wrap")).getOrCreatePassphrase()
        val db = Room.databaseBuilder(ctx, AppDatabase::class.java, name).openHelperFactory(SupportOpenHelperFactory(pass)).build()
        db.employeeDao().insert(EmployeeEntity(employeeCode = "ZZ-UNIQUE-CODE", name = "Plaintext Probe", department = "", createdAtUtc = 0, updatedAtUtc = 0))
        db.close()
        val bytes = ctx.getDatabasePath(name).readBytes()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertFalse("SQLite header must not be visible", text.startsWith("SQLite format 3"))
        assertFalse(text.contains("Plaintext Probe"))
        ctx.deleteDatabase(name); keyFile.delete()
    }
}
