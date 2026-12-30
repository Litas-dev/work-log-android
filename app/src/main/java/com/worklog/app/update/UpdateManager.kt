package com.worklog.app.update

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.worklog.app.BuildConfig
import com.worklog.app.domain.model.AppError
import com.worklog.app.domain.model.AppException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@Serializable
internal data class GithubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<GithubAssetDto> = emptyList(),
)

@Serializable
internal data class GithubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    val size: Long = 0L,
    val digest: String? = null,
)

internal val githubJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = false
}

/** Converts GitHub's releases JSON into pure candidates. Invalid JSON throws. */
internal fun parseGithubReleaseCandidates(body: String): List<ReleaseCandidate> {
    val dtos = githubJson.decodeFromString<List<GithubReleaseDto>>(body)
    return dtos.map { dto ->
        ReleaseCandidate(
            tagName = dto.tagName,
            name = dto.name.orEmpty(),
            notes = dto.body.orEmpty(),
            prerelease = dto.prerelease,
            publishedAt = dto.publishedAt.orEmpty(),
            htmlUrl = dto.htmlUrl.orEmpty(),
            assets = dto.assets.map { asset ->
                ReleaseAsset(
                    name = asset.name,
                    url = asset.browserDownloadUrl,
                    sizeBytes = asset.size,
                    digest = asset.digest,
                )
            },
            draft = dto.draft,
        )
    }
}

/**
 * Checks GitHub Releases and safely prepares an update APK.
 *
 * Security properties:
 *  - No auth token is ever sent; the repository and its releases are public.
 *  - A download is written to a `.part` file and only renamed after the SHA-256 matches.
 *  - The APK must have this app's package name, a strictly higher version code than the
 *    installed app and the same signing certificate set as the installed app.
 *  - The installer is opened through Android's package installer. This class never claims that
 *    an installation completed.
 */
class UpdateManager(context: Context) {
    private val appContext: Context = context.applicationContext

    private val userAgent: String get() = "WorkLog-Android/${BuildConfig.VERSION_NAME}"
    private val currentVersionName: String get() = BuildConfig.VERSION_NAME
    private val currentVersionCode: Long get() = BuildConfig.VERSION_CODE.toLong()

    private fun fail(error: AppError, cause: Throwable? = null, detail: String? = null): Nothing =
        throw AppException(error, cause, detail)

    private fun checkInstallPermission() {
        if (!canInstallPackages()) fail(AppError.INSTALL_PERMISSION_REQUIRED)
    }

    // ---------------------------------------------------------------------
    // GitHub release check
    // ---------------------------------------------------------------------

    suspend fun checkForUpdates(includePrereleases: Boolean): UpdateCheckResult = withContext(Dispatchers.IO) {
        val apiUrl = "https://api.github.com/repos/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/releases?per_page=30"
        val body = fetchText(apiUrl, GITHUB_ACCEPT, AppError.UPDATE_CHECK_FAILED)
        val candidates = try {
            parseGithubReleaseCandidates(body)
        } catch (error: Exception) {
            throw AppException(AppError.UPDATE_CHECK_FAILED, error, "Invalid GitHub releases JSON")
        }

        var latest = ReleaseSelector.latestEligible(candidates, includePrereleases)
        val chosen = ReleaseSelector.latestEligibleCandidate(candidates, includePrereleases)

        // Prefer the checksum asset's text when the workflow attached one. If that fetch fails,
        // an asset digest or a SHA-256 line in the release notes still acts as a fallback.
        if (latest != null && chosen != null) {
            val checksumAsset = ReleaseSelector.findChecksumAsset(chosen.assets, latest.apkName)
            if (checksumAsset != null) {
                val text = runCatching {
                    fetchText(checksumAsset.url, "application/octet-stream", AppError.UPDATE_CHECK_FAILED)
                }.getOrNull()
                val fromAsset = ReleaseSelector.parseSha256(text)
                if (fromAsset != null) latest = latest.copy(sha256 = fromAsset)
            }
        }

        val checkedAt = System.currentTimeMillis()
        val available = latest != null && ReleaseSelector.isNewer(latest.versionName, currentVersionName)
        UpdateCheckResult(
            currentVersionName = currentVersionName,
            currentVersionCode = currentVersionCode,
            latestRelease = latest,
            isUpdateAvailable = available,
            checkedAt = checkedAt,
        )
    }

    // ---------------------------------------------------------------------
    // Download and verification
    // ---------------------------------------------------------------------

    suspend fun downloadAndVerify(release: ReleaseInfo, onProgress: (Float) -> Unit = {}): File =
        withContext(Dispatchers.IO) {
            val expectedSha = release.sha256.trim().lowercase().removePrefix("sha256:")
            if (!SHA256_REGEX.matches(expectedSha)) {
                fail(AppError.CHECKSUM_MISMATCH, detail = "Release has no valid SHA-256 checksum")
            }
            val urls = ReleaseSelector.downloadCandidateUrls(release.apkUrl, release.apkName)
            if (urls.isEmpty()) {
                fail(AppError.UPDATE_DOWNLOAD_FAILED, detail = "Missing HTTPS APK URL")
            }

            // Network and HTTP failures get a new attempt with a fresh redirect. A checksum or
            // APK failure is final: the downloaded bytes are wrong, so another try cannot help.
            var lastError: AppException? = null
            for (round in 0 until DOWNLOAD_ROUNDS) {
                if (round > 0) delay(RETRY_DELAY_MS * round)
                for (url in urls) {
                    try {
                        return@withContext downloadFrom(url, release.apkSizeBytes, expectedSha, onProgress)
                    } catch (error: AppException) {
                        if (error.error != AppError.UPDATE_DOWNLOAD_FAILED) throw error
                        lastError = error
                        onProgress(0f)
                    }
                }
            }
            throw lastError ?: AppException(AppError.UPDATE_DOWNLOAD_FAILED)
        }

    private fun downloadFrom(
        url: String,
        apkSizeBytes: Long,
        expectedSha: String,
        onProgress: (Float) -> Unit,
    ): File {
        if (!url.startsWith("https://", ignoreCase = true)) {
            fail(AppError.UPDATE_DOWNLOAD_FAILED, detail = "Missing HTTPS APK URL")
        }
        val updateDir = File(appContext.cacheDir, UPDATES_DIR).apply { mkdirs() }
        val target = File(updateDir, APK_NAME)
        val part = File(updateDir, "$APK_NAME.part")
        if (target.exists()) target.delete()
        if (part.exists()) part.delete()

        onProgress(0f)
        var connection: HttpURLConnection? = null
        var totalRead = 0L
        var lastEmitted = 0f
        val digest = MessageDigest.getInstance("SHA-256")

        try {
            val activeConnection = openFollowingRedirects(url, "application/octet-stream")
            connection = activeConnection
            val code = activeConnection.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val contentLength = activeConnection.contentLengthLong
            val totalBytes = when {
                contentLength > 0L -> contentLength
                apkSizeBytes > 0L -> apkSizeBytes
                else -> -1L
            }
            activeConnection.inputStream.use { input ->
                FileOutputStream(part).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        totalRead += read
                        val progress = if (totalBytes > 0L) {
                            (totalRead.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 0.99).toFloat()
                        } else {
                            // Unknown length: advance in visible steps, then finish with 1f.
                            (0.05f + ((totalRead / (64 * 1024)) % 18) * 0.05f).coerceAtMost(0.95f)
                        }
                        if (progress - lastEmitted >= 0.01f || (lastEmitted == 0f && progress > 0f)) {
                            lastEmitted = progress
                            onProgress(progress)
                        }
                    }
                    output.fd.sync()
                }
            }
        } catch (error: AppException) {
            part.delete()
            fail(error.error, error, error.detail)
        } catch (error: Exception) {
            part.delete()
            fail(AppError.UPDATE_DOWNLOAD_FAILED, error)
        } finally {
            connection?.disconnect()
        }

        if (totalRead <= 0L) {
            part.delete()
            fail(AppError.UPDATE_DOWNLOAD_FAILED, detail = "Empty download")
        }

        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
        if (!ReleaseSelector.checksumsMatch(expectedSha, actualSha)) {
            part.delete()
            target.delete()
            fail(AppError.CHECKSUM_MISMATCH, detail = "Downloaded SHA-256 does not match release checksum")
        }

        try {
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
        } catch (error: Exception) {
            part.delete()
            target.delete()
            fail(AppError.UPDATE_DOWNLOAD_FAILED, error)
        }

        try {
            verifyApk(target)
        } catch (error: AppException) {
            target.delete()
            part.delete()
            fail(error.error, error, error.detail)
        } catch (error: Exception) {
            target.delete()
            part.delete()
            fail(AppError.APK_INVALID, error)
        }

        onProgress(1f)
        return target
    }

    /**
     * Verifies package identity, version code and signing certificate of the downloaded APK
     * against the installed app. Any failure throws [AppException].
     */
    @Suppress("DEPRECATION")
    private fun verifyApk(apkFile: File) {
        val packageManager = appContext.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive: PackageInfo = try {
            packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } catch (error: Exception) {
            fail(AppError.APK_INVALID, error)
        } ?: fail(AppError.APK_INVALID, detail = "Package manager could not parse APK")

        archive.applicationInfo?.let { info ->
            info.sourceDir = apkFile.absolutePath
            info.publicSourceDir = apkFile.absolutePath
        }

        if (archive.packageName != appContext.packageName) {
            fail(AppError.APK_PACKAGE_MISMATCH, detail = "APK package does not match installed app")
        }

        val installed: PackageInfo = try {
            packageManager.getPackageInfo(appContext.packageName, flags)
        } catch (error: Exception) {
            fail(AppError.APK_INVALID, error, "Installed package info unavailable")
        }

        val installedVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            installed.longVersionCode
        } else {
            installed.versionCode.toLong()
        }
        verifyApkAgainst(apkFile, appContext.packageName, installedVersionCode, signerCertificateSha256(installed))
    }

    /**
     * Verifies an APK against explicit expected identity values. The download flow passes the
     * installed app's package, version code and signing certificates; instrumented tests use the
     * same checks with controlled expectations.
     */
    internal fun verifyApkAgainst(
        apkFile: File,
        expectedPackageName: String,
        installedVersionCode: Long,
        installedSignerHashes: Set<String>,
    ) {
        val packageManager = appContext.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val archive: PackageInfo = try {
            packageManager.getPackageArchiveInfo(apkFile.absolutePath, flags)
        } catch (error: Exception) {
            fail(AppError.APK_INVALID, error)
        } ?: fail(AppError.APK_INVALID, detail = "Package manager could not parse APK")

        if (archive.packageName != expectedPackageName) {
            fail(AppError.APK_PACKAGE_MISMATCH, detail = "APK package does not match installed app")
        }

        val newVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.longVersionCode
        } else {
            archive.versionCode.toLong()
        }
        if (newVersionCode <= installedVersionCode) {
            fail(AppError.APK_VERSION_NOT_NEWER, detail = "APK version code $newVersionCode <= installed $installedVersionCode")
        }

        val archiveSigners = signerCertificateSha256(archive)
        if (archiveSigners.isEmpty() || installedSignerHashes.isEmpty() || archiveSigners != installedSignerHashes) {
            fail(AppError.APK_SIGNATURE_MISMATCH)
        }
    }

    internal fun signerCertificateSha256(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners?.toList().orEmpty()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.toList().orEmpty()
        }
        return signatures.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    // ---------------------------------------------------------------------
    // Cached APK and Android package installer
    // ---------------------------------------------------------------------

    fun cachedApkFile(): File? {
        val file = File(File(appContext.cacheDir, UPDATES_DIR), APK_NAME)
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    fun clearCachedApk() {
        val updateDir = File(appContext.cacheDir, UPDATES_DIR)
        File(updateDir, APK_NAME).delete()
        File(updateDir, "$APK_NAME.part").delete()
    }

    fun canInstallPackages(): Boolean =
        BuildConfig.SELF_UPDATE_SUPPORTED && appContext.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${appContext.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Builds an installer intent for the cached APK. Requires the "install unknown apps"
     * permission and a readable FileProvider URI; otherwise throws [AppException].
     */
    fun buildInstallerIntent(apkFile: File): Intent {
        checkInstallPermission()
        val updatesDir = File(appContext.cacheDir, UPDATES_DIR).canonicalFile
        val canonicalApk = runCatching { apkFile.canonicalFile }.getOrNull()
        if (canonicalApk == null || canonicalApk.parentFile != updatesDir || !canonicalApk.isFile) {
            fail(AppError.INSTALLER_UNAVAILABLE, detail = "APK is not the verified cached update file")
        }
        val uri = try {
            FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", canonicalApk)
        } catch (error: Exception) {
            fail(AppError.INSTALLER_UNAVAILABLE, error)
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            clipData = ClipData.newRawUri("update", uri)
        }
        if (intent.resolveActivity(appContext.packageManager) == null) {
            fail(AppError.INSTALLER_UNAVAILABLE, detail = "No package installer activity")
        }
        return intent
    }

    /** Opens Android's package installer. The user must still confirm installation. */
    fun openInstaller(apkFile: File) {
        val intent = buildInstallerIntent(apkFile)
        try {
            appContext.startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            fail(AppError.INSTALLER_UNAVAILABLE, error)
        } catch (error: SecurityException) {
            fail(AppError.INSTALLER_UNAVAILABLE, error)
        }
    }

    // ---------------------------------------------------------------------
    // HTTP helpers
    // ---------------------------------------------------------------------

    private suspend fun fetchText(url: String, accept: String, errorCode: AppError): String =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = openFollowingRedirects(url, accept)
                val code = connection.responseCode
                if (code !in 200..299) throw AppException(errorCode, detail = "HTTP $code")
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } catch (error: AppException) {
                throw error
            } catch (error: IOException) {
                throw AppException(errorCode, error)
            } catch (error: Exception) {
                throw AppException(errorCode, error)
            } finally {
                connection?.disconnect()
            }
        }

    private fun openFollowingRedirects(rawUrl: String, accept: String): HttpURLConnection {
        var current = URL(rawUrl)
        var redirects = 0
        while (true) {
            val connection = current.openConnection() as? HttpURLConnection
                ?: throw IOException("Not an HTTP connection")
            connection.instanceFollowRedirects = false
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", userAgent)
            connection.setRequestProperty("Accept", accept)
            if (accept == GITHUB_ACCEPT) {
                connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            }
            val code = try {
                connection.responseCode
            } catch (error: IOException) {
                connection.disconnect()
                throw error
            }
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirect without Location header")
                redirects += 1
                if (redirects > MAX_REDIRECTS) throw IOException("Too many redirects")
                current = URL(current, location)
                continue
            }
            return connection
        }
    }

    private companion object {
        const val GITHUB_ACCEPT = "application/vnd.github+json"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val UPDATES_DIR = "updates"
        const val APK_NAME = "update.apk"
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 20_000
        const val MAX_REDIRECTS = 5
        /** One pass over the GitHub URL and the download-page mirror; a second pass retries. */
        const val DOWNLOAD_ROUNDS = 2
        const val RETRY_DELAY_MS = 1_000L
        val SHA256_REGEX = Regex("^[0-9a-f]{64}$")
    }
}
