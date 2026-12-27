package com.worklog.app.update

import java.security.MessageDigest

/**
 * Semantic version without build metadata. Prerelease identifiers are ordered according to SemVer:
 * numeric identifiers compare numerically and rank below alphanumeric identifiers.
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val prerelease: String? = null,
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        major.compareTo(other.major).let { if (it != 0) return it }
        minor.compareTo(other.minor).let { if (it != 0) return it }
        patch.compareTo(other.patch).let { if (it != 0) return it }
        val left = prerelease
        val right = other.prerelease
        if (left == null && right == null) return 0
        if (left == null) return 1 // stable is newer than any prerelease of the same version
        if (right == null) return -1
        val leftParts = left.split('.')
        val rightParts = right.split('.')
        for (index in 0 until maxOf(leftParts.size, rightParts.size)) {
            if (index >= leftParts.size) return -1
            if (index >= rightParts.size) return 1
            val a = leftParts[index]
            val b = rightParts[index]
            val aNumber = a.toLongOrNull()
            val bNumber = b.toLongOrNull()
            val result = when {
                aNumber != null && bNumber != null -> aNumber.compareTo(bNumber)
                aNumber != null -> -1
                bNumber != null -> 1
                else -> a.compareTo(b)
            }
            if (result != 0) return result
        }
        return 0
    }

    override fun toString(): String =
        "$major.$minor.$patch" + if (prerelease != null) "-$prerelease" else ""
}

/**
 * Pure release selection and checksum helpers. No Android or network code lives here so every
 * decision can be covered by JVM unit tests.
 */
object ReleaseSelector {
    /** Public download page that serves the same release APK files. */
    const val DOWNLOAD_MIRROR_BASE_URL = "https://work-log-download-bb4b47.freebuff.site/download/"

    private val publicApkNameRegex = Regex("^work-log-\\d+\\.\\d+\\.\\d+\\.apk$")
    private val versionRegex = Regex(
        "^[vV]?(\\d+)\\.(\\d+)\\.(\\d+)(?:-([0-9A-Za-z.-]+))?(?:\\+[0-9A-Za-z.-]+)?$",
    )
    private val hex64Regex = Regex("^[0-9a-fA-F]{64}$")
    private val shaTextRegex = Regex("(?i)(?<![0-9a-f])[0-9a-f]{64}(?![0-9a-f])")
    private val shaBodyRegex = Regex("(?i)sha-?256[^0-9a-f]{0,12}([0-9a-f]{64})(?![0-9a-f])")

    /** Parses `v1.2.3`, `1.2.3`, `1.2.3-beta.1` and ignores everything else. */
    fun parseVersion(tag: String): SemVer? {
        val match = versionRegex.matchEntire(tag.trim()) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        val patch = match.groupValues[3].toIntOrNull() ?: return null
        val prerelease = match.groupValues[4].takeIf { it.isNotBlank() }
        return SemVer(major, minor, patch, prerelease)
    }

    fun isPrerelease(candidate: ReleaseCandidate): Boolean =
        candidate.prerelease || parseVersion(candidate.tagName)?.prerelease != null

    /** True only when [candidateVersion] is strictly newer than [currentVersion]. */
    fun isNewer(candidateVersion: String, currentVersion: String): Boolean {
        val candidate = parseVersion(candidateVersion) ?: return false
        val current = parseVersion(currentVersion) ?: return false
        return candidate > current
    }

    fun isEligible(candidate: ReleaseCandidate, includePrereleases: Boolean): Boolean {
        if (candidate.draft) return false
        if (parseVersion(candidate.tagName) == null) return false
        if (!includePrereleases && isPrerelease(candidate)) return false
        return true
    }

    /**
     * Picks the preferred APK asset from a release. A single preferred name wins over asset order:
     * `work-log-*.apk` first, then names containing `release`, then other work-log/app APKs.
     */
    fun findApkAsset(assets: List<ReleaseAsset>): ReleaseAsset? =
        assets.asSequence()
            .filter { it.name.endsWith(".apk", ignoreCase = true) && it.url.isNotBlank() }
            .sortedWith(compareBy({ apkRank(it.name) }, { it.name.lowercase() }))
            .firstOrNull()

    private fun apkRank(name: String): Int {
        val lower = name.lowercase()
        return when {
            lower.startsWith("work-log-") || lower.startsWith("worklog-") -> 0
            lower.contains("release") -> 1
            lower.contains("work-log") || lower.contains("worklog") || lower.startsWith("app-") -> 2
            else -> 3
        }
    }

    /** Prefers the asset named exactly `<apkName>.sha256`; otherwise null. */
    fun findChecksumAsset(assets: List<ReleaseAsset>, apkName: String): ReleaseAsset? {
        val wanted = "$apkName.sha256"
        return assets.firstOrNull { it.name.equals(wanted, ignoreCase = true) && it.url.isNotBlank() }
    }

    /**
     * Download URLs to try in order: the release asset URL from the GitHub API, then the
     * download-page mirror of the same file. Every URL is checked against the release SHA-256
     * and the app signature, so the mirror can never change the installed bytes.
     */
    fun downloadCandidateUrls(apkUrl: String, apkName: String): List<String> {
        val urls = mutableListOf<String>()
        val primary = apkUrl.trim()
        if (primary.startsWith("https://", ignoreCase = true)) urls += primary
        val name = apkName.trim()
        if (publicApkNameRegex.matches(name)) {
            val mirror = DOWNLOAD_MIRROR_BASE_URL + name
            if (urls.none { it == mirror }) urls += mirror
        }
        return urls
    }

    /** Finds the first 64-character hexadecimal SHA-256 value in text such as a `.sha256` file. */
    fun parseSha256(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return shaTextRegex.find(text)?.value?.lowercase()
    }

    /** Reads `SHA-256: <hex>` from release notes when no checksum asset or asset digest exists. */
    fun extractSha256FromBody(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return shaBodyRegex.find(body)?.groupValues?.get(1)?.lowercase()
    }

    /** Normalises a GitHub asset digest such as `sha256:<hex>`. */
    fun parseDigest(digest: String?): String? {
        if (digest.isNullOrBlank()) return null
        val value = digest.trim().lowercase().removePrefix("sha256:")
        return value.takeIf { hex64Regex.matches(it) }
    }

    /**
     * Constant-time comparison of two SHA-256 hex strings. Invalid or different-length values
     * return false.
     */
    fun checksumsMatch(expectedHex: String?, actualHex: String?): Boolean {
        val expected = normaliseHex(expectedHex) ?: return false
        val actual = normaliseHex(actualHex) ?: return false
        return MessageDigest.isEqual(hexToBytes(expected), hexToBytes(actual))
    }

    private fun normaliseHex(value: String?): String? {
        if (value == null) return null
        val normalised = value.trim().lowercase().removePrefix("sha256:")
        return normalised.takeIf { hex64Regex.matches(it) }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val result = ByteArray(hex.length / 2)
        for (index in result.indices) {
            result[index] = hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
        return result
    }

    fun latestEligibleCandidate(candidates: List<ReleaseCandidate>, includePrereleases: Boolean): ReleaseCandidate? =
        candidates.asSequence()
            .filter { isEligible(it, includePrereleases) }
            .filter { findApkAsset(it.assets) != null }
            .mapNotNull { candidate -> parseVersion(candidate.tagName)?.let { candidate to it } }
            .maxByOrNull { it.second }
            ?.first

    /** Converts a candidate to [ReleaseInfo]. Returns null when it has no valid tag or APK asset. */
    fun toReleaseInfo(candidate: ReleaseCandidate): ReleaseInfo? {
        val version = parseVersion(candidate.tagName) ?: return null
        val apk = findApkAsset(candidate.assets) ?: return null
        // The checksum asset text is fetched by UpdateManager. Digest and release notes are
        // available immediately and serve as safe fallbacks.
        val shaFromDigest = parseDigest(apk.digest)
        val shaFromBody = extractSha256FromBody(candidate.notes)
        return ReleaseInfo(
            versionName = version.toString(),
            versionCode = null,
            tagName = candidate.tagName.trim(),
            name = candidate.name.trim().ifBlank { candidate.tagName.trim() },
            notes = candidate.notes,
            prerelease = isPrerelease(candidate),
            publishedAt = candidate.publishedAt,
            apkName = apk.name,
            apkUrl = apk.url,
            apkSizeBytes = apk.sizeBytes.coerceAtLeast(0L),
            sha256 = shaFromDigest ?: shaFromBody ?: "",
            htmlUrl = candidate.htmlUrl,
        )
    }

    /** Latest eligible release, ignoring candidates that contain no downloadable APK. */
    fun latestEligible(candidates: List<ReleaseCandidate>, includePrereleases: Boolean): ReleaseInfo? =
        latestEligibleCandidate(candidates, includePrereleases)?.let(::toReleaseInfo)

    /**
     * Returns the latest release only when it is strictly newer than [currentVersion].
     * Older versions, equal versions, drafts and disallowed prereleases return null.
     */
    fun selectLatest(
        candidates: List<ReleaseCandidate>,
        includePrereleases: Boolean,
        currentVersion: String,
    ): ReleaseInfo? {
        val latest = latestEligible(candidates, includePrereleases) ?: return null
        return latest.takeIf { isNewer(it.versionName, currentVersion) }
    }
}
