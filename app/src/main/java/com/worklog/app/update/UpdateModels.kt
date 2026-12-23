package com.worklog.app.update

import kotlinx.serialization.Serializable

/**
 * A verified-release description. [versionCode] is not present in the GitHub release JSON, so it
 * stays null until the downloaded APK is inspected. [sha256] is empty when no checksum could be
 * found; download verification refuses an empty checksum.
 */
@Serializable
data class ReleaseInfo(
    val versionName: String,
    val versionCode: Long? = null,
    val tagName: String,
    val name: String,
    val notes: String,
    val prerelease: Boolean,
    val publishedAt: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256: String,
    val htmlUrl: String = "",
)

data class UpdateCheckResult(
    val currentVersionName: String,
    val currentVersionCode: Long,
    val latestRelease: ReleaseInfo?,
    val isUpdateAvailable: Boolean,
    val checkedAt: Long,
)

@Serializable
data class CachedUpdate(
    val release: ReleaseInfo?,
    val checkedAt: Long,
)

/** Pure input for [ReleaseSelector]. Draft releases are filtered by the selector. */
data class ReleaseCandidate(
    val tagName: String,
    val name: String = "",
    val notes: String = "",
    val prerelease: Boolean = false,
    val publishedAt: String = "",
    val htmlUrl: String = "",
    val assets: List<ReleaseAsset> = emptyList(),
    val draft: Boolean = false,
)

data class ReleaseAsset(
    val name: String,
    val url: String,
    val sizeBytes: Long = 0L,
    val digest: String? = null,
)
