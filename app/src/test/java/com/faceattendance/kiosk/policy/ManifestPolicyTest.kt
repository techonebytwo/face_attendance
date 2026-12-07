package com.faceattendance.kiosk.policy

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Fails if the INTERNET permission is ever added (directly or by a library) or backup is enabled.
 * Robolectric reads the merged manifest of the unit-test variant. The Gradle task
 * `verify<Variant>ManifestPolicy` checks the debug and release merged manifests as well.
 */
@RunWith(AndroidJUnit4::class)
class ManifestPolicyTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun noInternetPermission() {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val perms = info.requestedPermissions?.toList().orEmpty()
        assertFalse("INTERNET must never be requested: $perms", "android.permission.INTERNET" in perms)
        assertTrue(ctx.checkSelfPermission("android.permission.INTERNET") != PackageManager.PERMISSION_GRANTED)
    }

    @Test
    fun backupDisabled() {
        assertTrue(ctx.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP == 0)
    }
}
