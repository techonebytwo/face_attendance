package com.faceattendance.kiosk.policy

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Pure JVM checks on the source manifest and on any merged manifests already built. */
class SourceManifestTest {
    private fun moduleFile(path: String): File {
        val candidates = listOf(File(path), File("app/$path"))
        return candidates.first { it.exists() }
    }

    @Test
    fun sourceManifestRemovesInternetAndDisablesBackup() {
        val text = moduleFile("src/main/AndroidManifest.xml").readText()
        assertTrue(Regex("""android.permission.INTERNET"\s+tools:node="remove"""").containsMatchIn(text), "INTERNET must be explicitly removed")
        assertTrue(text.contains("""android:allowBackup="false""""))
        // The only INTERNET mention allowed is the removal directive.
        assertFalse(Regex("""<uses-permission\s+android:name="android.permission.INTERNET"\s*/>""").containsMatchIn(text))
    }

    @Test
    fun anyBuiltMergedManifestHasNoInternet() {
        val root = moduleFile("build.gradle.kts").absoluteFile.parentFile.resolve("build/intermediates/merged_manifest")
        root.walkTopDown().filter { it.name == "AndroidManifest.xml" }.forEach { f ->
            assertFalse(Regex("""<uses-permission[^>]*android.permission.INTERNET""").containsMatchIn(f.readText()), "INTERNET in $f")
        }
    }
}
