package com.worklog.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.worklog.app.BuildConfig
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Live end-to-end verification against the real published GitHub Release and its 11 MB APK.
 *
 * v1.0.0 is currently a pre-release, so the test verifies:
 *  - the default stable update check ignores the pre-release v1.0.0;
 *  - the opt-in pre-release update check finds release v1.0.0, its APK and its .sha256 asset;
 *  - the real download path downloads the APK, checks SHA-256, then rejects it for package mismatch
 *    and removes the file;
 *  - the verification logic accepts the real release APK when package/version/signers match and
 *    rejects wrong package, same-or-older version and wrong signer;
 *  - Android's installer intent resolves for the verified cached file when install permission is on.
 *
 * The final Android install confirmation screen is intentionally not automated.
 */
@RunWith(AndroidJUnit4::class)
class UpdateManagerLiveInstrumentedTest {

    private lateinit var context: Context
    private lateinit var manager: UpdateManager
    private lateinit var workDir: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        manager = UpdateManager(context)
        workDir = File(context.cacheDir, "update-live-test").apply {
            deleteRecursively()
            mkdirs()
        }
        manager.clearCachedApk()
    }

    @After
    fun tearDown() {
        manager.clearCachedApk()
        workDir.deleteRecursively()
    }

    private fun digestHex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun downloadFollowingRedirects(url: String, dest: File) {
        var current = URL(url)
        var redirects = 0
        while (true) {
            val connection = current.openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("User-Agent", "WorkLog-Android-Test")
            connection.setRequestProperty("Accept", "application/octet-stream")
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                assertNotNull("Redirect must have a Location", location)
                redirects++
                assertTrue("Too many redirects", redirects <= 5)
                current = URL(current, location)
                continue
            }
            assertEquals("HTTP 200 expected for $url", 200, code)
            connection.inputStream.use { input ->
                FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            connection.disconnect()
            return
        }
    }

    private fun archiveInfo(apk: File): PackageInfo {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        return context.packageManager.getPackageArchiveInfo(apk.absolutePath, flags)
            ?: error("Package manager could not parse downloaded release APK")
    }

    private fun expectError(expected: AppError, block: () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("Expected AppException($expected) but got $error", error is AppException)
        assertEquals(expected, (error as AppException).error)
    }

    /**
     * Emulator DNS/network can be briefly unavailable right after boot on hosted CI runners.
     * Retry transient network failures without relaxing any assertion.
     */
    private suspend fun <T> retryTransientNetwork(maxAttempts: Int = 4, block: suspend () -> T): T {
        var lastError: Throwable? = null
        for (attempt in 1..maxAttempts) {
            try {
                return block()
            } catch (error: Throwable) {
                if (error is AssertionError) throw error
                lastError = error
                if (attempt < maxAttempts) Thread.sleep(2_000L * attempt)
            }
        }
        throw lastError ?: AssertionError("No attempts made")
    }

    @Test
    fun liveGithubRelease_checkDownloadVerificationAndInstallerIntent() = runBlocking {
        // 1. Live update check against the public repository.
        val stableCheck = retryTransientNetwork { manager.checkForUpdates(includePrereleases = false) }
        stableCheck.latestRelease?.let { stable ->
            assertFalse("Default update check must never offer a pre-release", stable.prerelease)
        }
        val check = retryTransientNetwork { manager.checkForUpdates(includePrereleases = true) }
        val release = check.latestRelease
        assertNotNull("The latest published release must be found when prereleases are enabled", release)
        release!!
        assertTrue("Release tag must be a semantic version tag", Regex("^v\\d+\\.\\d+\\.\\d+$").matches(release.tagName))
        assertEquals("v${release.versionName}", release.tagName)
        assertEquals("work-log-${release.versionName}.apk", release.apkName)
        assertTrue("Release must publish a 64-character SHA-256", Regex("^[0-9a-fA-F]{64}$").matches(release.sha256))
        assertTrue("APK asset URL must be HTTPS GitHub", release.apkUrl.startsWith("https://github.com/"))
        assertTrue("APK size should match the published ~11 MB asset", release.apkSizeBytes > 10_000_000L)
        assertTrue(check.checkedAt > 0L)
        assertEquals(BuildConfig.VERSION_NAME, check.currentVersionName)

        // 2. Download the published APK and compare its real SHA-256 with the release checksum.
        val apk = File(workDir, release.apkName)
        retryTransientNetwork { downloadFollowingRedirects(release.apkUrl, apk) }
        assertEquals(release.apkSizeBytes, apk.length())
        assertEquals(release.sha256.lowercase(), digestHex(apk.readBytes()))

        val archive = archiveInfo(apk)
        assertEquals("com.worklog.app", archive.packageName)
        assertEquals("Published APK versionName must match the release", release.versionName, archive.versionName)
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) archive.longVersionCode else {
            @Suppress("DEPRECATION")
            archive.versionCode.toLong()
        }
        assertTrue("Release version code must be positive", versionCode >= 1L)
        val signers = manager.signerCertificateSha256(archive)
        assertTrue("Release APK must expose a signing certificate", signers.isNotEmpty())
        assertTrue(
            "Release APK must be signed with the Work Log release certificate",
            signers.contains("9f0c5cc56fbbf21bc1d3e32cb54bff88ff9d998dc7c1e6ff5f3040470682dabb"),
        )

        // 3. The verification logic accepts the real APK for a lower installed version...
        manager.verifyApkAgainst(apk, "com.worklog.app", versionCode - 1, signers)
        // ...and rejects same version (no downgrade / reinstall), another package and another key.
        expectError(AppError.APK_VERSION_NOT_NEWER) {
            manager.verifyApkAgainst(apk, "com.worklog.app", versionCode, signers)
        }
        expectError(AppError.APK_VERSION_NOT_NEWER) {
            manager.verifyApkAgainst(apk, "com.worklog.app", versionCode + 1, signers)
        }
        expectError(AppError.APK_PACKAGE_MISMATCH) {
            manager.verifyApkAgainst(apk, context.packageName, versionCode - 1, signers)
        }
        expectError(AppError.APK_SIGNATURE_MISMATCH) {
            manager.verifyApkAgainst(apk, "com.worklog.app", versionCode - 1, setOf("00".repeat(32)))
        }
        expectError(AppError.APK_SIGNATURE_MISMATCH) {
            manager.verifyApkAgainst(apk, "com.worklog.app", versionCode - 1, emptySet())
        }
        expectError(AppError.APK_INVALID) {
            val garbage = File(workDir, "not-an-apk.apk").apply { writeText("not an apk") }
            manager.verifyApkAgainst(garbage, "com.worklog.app", 0L, signers)
        }

        // 4. Real downloadAndVerify: valid checksum passes, package mismatch is rejected and files are cleaned.
        val downloadError = retryTransientNetwork {
            val error = runCatching { manager.downloadAndVerify(release) }.exceptionOrNull()
            if (error is AppException && error.error == AppError.APK_PACKAGE_MISMATCH) error
            else throw (error ?: AssertionError("downloadAndVerify must throw"))
        }
        assertTrue("Debug app must reject the release APK package", downloadError is AppException)
        assertEquals(AppError.APK_PACKAGE_MISMATCH, (downloadError as AppException).error)
        assertNull("Rejected update must not remain cached", manager.cachedApkFile())
        val updatesDir = File(context.cacheDir, "updates")
        assertFalse(File(updatesDir, "update.apk").exists())
        assertFalse(File(updatesDir, "update.apk.part").exists())

        // 5. Installer intent: Android's "install unknown apps" permission must be granted before
        // the test process starts (changing it while running makes Android kill the app). The test
        // harness grants it with: adb shell appops set <package> REQUEST_INSTALL_PACKAGES allow.
        // Then place the verified APK in the app's private cache and confirm Android's package
        // installer can be addressed and can read the APK through the FileProvider URI.
        assertTrue(
            "Grant REQUEST_INSTALL_PACKAGES before running this test (adb shell appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow)",
            manager.canInstallPackages(),
        )

        updatesDir.mkdirs()
        val cached = File(updatesDir, "update.apk")
        apk.copyTo(cached, overwrite = true)
        val intent = manager.buildInstallerIntent(cached)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertNotNull("Installer intent must carry a content URI", intent.data)
        assertTrue("Installer must grant read access to the APK URI", intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertNotNull("Installer needs clipData for URI permission grants", intent.clipData)
        val resolved = intent.resolveActivity(context.packageManager)
        assertNotNull("Android package installer activity must resolve", resolved)
        val handlers = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        assertTrue(
            "Package installer should be among the resolved handlers",
            handlers.any { it.activityInfo.packageName.contains("packageinstaller") || it.activityInfo.packageName.startsWith("com.android") },
        )
        // The installer must be able to read the cached APK through the FileProvider URI.
        val uri = intent.data!!
        val bytes = context.contentResolver.openFileDescriptor(uri, "r")?.use { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes()
        }
        assertNotNull(bytes)
        assertEquals(release.sha256.lowercase(), digestHex(bytes!!))
        manager.clearCachedApk()
    }
}
