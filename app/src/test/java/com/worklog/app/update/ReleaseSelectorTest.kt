package com.worklog.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseSelectorTest {

    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val hashUpper = "ABCDEF0123456789".repeat(4)

    private fun apk(name: String = "work-log-v1.2.3.apk", digest: String? = null) =
        ReleaseAsset(name = name, url = "https://github.com/example/releases/download/$name", sizeBytes = 12_345L, digest = digest)

    private fun checksum(name: String = "work-log-v1.2.3.apk.sha256") =
        ReleaseAsset(name = name, url = "https://github.com/example/releases/download/$name")

    private fun candidate(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        notes: String = "",
        assets: List<ReleaseAsset> = listOf(apk()),
        name: String = "",
    ) = ReleaseCandidate(
        tagName = tag,
        name = name,
        notes = notes,
        prerelease = prerelease,
        publishedAt = "2026-12-01T10:00:00Z",
        htmlUrl = "https://github.com/example/work-log-android/releases/tag/$tag",
        assets = assets,
        draft = draft,
    )

    // ---- Versions ----

    @Test
    fun parseVersion_acceptsPrefixAndPrerelease() {
        assertEquals(SemVer(1, 2, 3), ReleaseSelector.parseVersion("v1.2.3"))
        assertEquals(SemVer(1, 2, 3), ReleaseSelector.parseVersion("1.2.3"))
        assertEquals(SemVer(1, 2, 3, "beta.1"), ReleaseSelector.parseVersion("v1.2.3-beta.1"))
        assertEquals(SemVer(1, 2, 3), ReleaseSelector.parseVersion("v1.2.3+build.9"))
        assertNull(ReleaseSelector.parseVersion("nightly"))
        assertNull(ReleaseSelector.parseVersion("v1.2"))
        assertNull(ReleaseSelector.parseVersion("v1.2.3.4"))
        assertNull(ReleaseSelector.parseVersion("release-1.2.3"))
        assertNull(ReleaseSelector.parseVersion("v1.2.x"))
        assertNull(ReleaseSelector.parseVersion(""))
    }

    @Test
    fun semVer_ordersNumericallyNotLexically() {
        assertTrue(SemVer(1, 10, 0) > SemVer(1, 9, 9))
        assertTrue(SemVer(2, 0, 0) > SemVer(1, 99, 99))
        assertTrue(SemVer(1, 0, 10) > SemVer(1, 0, 2))
        assertEquals(0, SemVer(1, 2, 3).compareTo(SemVer(1, 2, 3)))
    }

    @Test
    fun semVer_precedenceFollowsPrereleaseRules() {
        assertTrue(SemVer(1, 0, 0) > SemVer(1, 0, 0, "rc.1"))
        assertTrue(SemVer(1, 0, 0, "rc.2") > SemVer(1, 0, 0, "rc.1"))
        assertTrue(SemVer(1, 0, 0, "beta.1") > SemVer(1, 0, 0, "alpha.9"))
        assertTrue(SemVer(1, 0, 0, "alpha") > SemVer(1, 0, 0, "1"))
        assertTrue(SemVer(1, 0, 0, "alpha.beta") > SemVer(1, 0, 0, "1"))
        assertTrue(SemVer(1, 0, 0, "beta") > SemVer(1, 0, 0, "alpha.beta"))
        assertTrue(SemVer(1, 0, 0, "beta.2") > SemVer(1, 0, 0, "beta"))
        assertTrue(SemVer(1, 0, 0, "beta.11") > SemVer(1, 0, 0, "beta.2"))
        assertTrue(SemVer(1, 0, 0, "alpha.beta") > SemVer(1, 0, 0, "alpha.1"))
    }

    @Test
    fun isNewer_isStrict() {
        assertTrue(ReleaseSelector.isNewer("1.0.1", "1.0.0"))
        assertTrue(ReleaseSelector.isNewer("v1.1.0", "1.0.9"))
        assertTrue(ReleaseSelector.isNewer("1.0.0", "1.0.0-debug"))
        assertFalse(ReleaseSelector.isNewer("1.0.0", "1.0.0"))
        assertFalse(ReleaseSelector.isNewer("1.0.0", "1.0.1"))
        assertFalse(ReleaseSelector.isNewer("0.9.9", "1.0.0"))
        assertFalse(ReleaseSelector.isNewer("1.0.0-beta.1", "1.0.0"))
        assertFalse(ReleaseSelector.isNewer("not-a-version", "1.0.0"))
        assertFalse(ReleaseSelector.isNewer("1.0.1", "not-a-version"))
    }

    // ---- Release selection ----

    @Test
    fun latestEligible_ignoresDraftsPrereleasesInvalidTagsAndMissingApks() {
        val candidates = listOf(
            candidate("v1.0.0"),
            candidate("v1.1.0-beta.1", prerelease = true, assets = listOf(apk("work-log-v1.1.0-beta.1.apk"))),
            candidate("v9.9.9", draft = true, assets = listOf(apk("work-log-v9.9.9.apk"))),
            candidate("nightly", assets = listOf(apk("work-log-nightly.apk"))),
            candidate("v2.0.0-rc.1", assets = listOf(apk("work-log-v2.0.0-rc.1.apk"))),
            candidate("v8.0.0", assets = emptyList()),
        )
        val latestStable = ReleaseSelector.latestEligible(candidates, includePrereleases = false)
        assertNotNull(latestStable)
        assertEquals("1.0.0", latestStable!!.versionName)
        assertEquals("v1.0.0", latestStable.tagName)

        val latestWithPrerelease = ReleaseSelector.latestEligible(candidates, includePrereleases = true)
        assertNotNull(latestWithPrerelease)
        assertEquals("2.0.0-rc.1", latestWithPrerelease!!.versionName)
        assertTrue(latestWithPrerelease.prerelease)
    }

    @Test
    fun githubPrereleaseFlagIsEnoughToTreatTagAsPrerelease() {
        val flagged = candidate("v1.3.0", prerelease = true, assets = listOf(apk("work-log-v1.3.0.apk")))
        assertTrue(ReleaseSelector.isPrerelease(flagged))
        val versionSuffixOnly = candidate("v1.3.0-beta.1", assets = listOf(apk("work-log-v1.3.0-beta.1.apk")))
        assertTrue(ReleaseSelector.isPrerelease(versionSuffixOnly))
        val stable = candidate("v1.2.0")
        assertFalse(ReleaseSelector.isPrerelease(stable))
    }

    @Test
    fun selectLatest_neverReturnsOlderEqualOrSameVersion() {
        val releases = listOf(candidate("v1.0.0"), candidate("v0.9.9"), candidate("v1.2.0"))
        assertNull(ReleaseSelector.selectLatest(releases, includePrereleases = false, currentVersion = "1.2.0"))
        assertNull(ReleaseSelector.selectLatest(releases, includePrereleases = false, currentVersion = "1.5.0"))
        val newer = ReleaseSelector.selectLatest(releases, includePrereleases = false, currentVersion = "1.1.0")
        assertNotNull(newer)
        assertEquals("1.2.0", newer!!.versionName)
    }

    @Test
    fun selectLatest_canIncludeNewerPrereleaseWhenEnabled() {
        val releases = listOf(candidate("v1.0.0"), candidate("v1.1.0-beta.2", prerelease = true, assets = listOf(apk("work-log-v1.1.0-beta.2.apk"))))
        assertNull(ReleaseSelector.selectLatest(releases, includePrereleases = false, currentVersion = "1.0.0"))
        val pre = ReleaseSelector.selectLatest(releases, includePrereleases = true, currentVersion = "1.0.0")
        assertEquals("1.1.0-beta.2", pre?.versionName)
    }

    @Test
    fun latestEligible_skipsHigherReleaseWithoutApkAndUsesNextOne() {
        val releases = listOf(
            candidate("v2.0.0", assets = emptyList()),
            candidate("v1.5.0"),
            candidate("v1.4.0"),
        )
        assertEquals("1.5.0", ReleaseSelector.latestEligible(releases, false)?.versionName)
    }

    // ---- Assets and checksums ----

    @Test
    fun downloadCandidateUrls_prefersReleaseAssetThenSiteMirror() {
        val apkUrl = "https://github.com/Litas-dev/work-log-android/releases/download/v1.4.2/work-log-1.4.2.apk"
        assertEquals(
            listOf(
                apkUrl,
                "https://work-log-download-bb4b47.freebuff.site/download/work-log-1.4.2.apk",
            ),
            ReleaseSelector.downloadCandidateUrls(apkUrl, "work-log-1.4.2.apk"),
        )
    }

    @Test
    fun downloadCandidateUrls_skipsInvalidPrimaryAndUnknownAssetNames() {
        val mirror = "https://work-log-download-bb4b47.freebuff.site/download/work-log-1.4.2.apk"
        assertEquals(
            listOf(mirror),
            ReleaseSelector.downloadCandidateUrls("http://insecure.example/app.apk", "work-log-1.4.2.apk"),
        )
        assertEquals(
            listOf("https://example.test/app-release.apk"),
            ReleaseSelector.downloadCandidateUrls("https://example.test/app-release.apk", "app-release.apk"),
        )
        assertTrue(ReleaseSelector.downloadCandidateUrls("http://insecure.example/app.apk", "../other.apk").isEmpty())
        assertTrue(ReleaseSelector.downloadCandidateUrls("", "").isEmpty())
    }

    @Test
    fun findApkAsset_prefersWorkLogPrefixThenReleaseName() {
        val apkWorkLog = apk("work-log-v1.2.3.apk")
        val apkRelease = apk("app-release.apk")
        val apkOther = apk("update.apk")

        assertEquals(
            apkWorkLog,
            ReleaseSelector.findApkAsset(listOf(apkOther, apkRelease, apkWorkLog)),
        )
        assertEquals(
            apkRelease,
            ReleaseSelector.findApkAsset(listOf(apkOther, apkRelease)),
        )
        assertEquals(
            apkOther,
            ReleaseSelector.findApkAsset(listOf(apkOther)),
        )
        assertNull(ReleaseSelector.findApkAsset(emptyList()))
        assertNull(ReleaseSelector.findApkAsset(listOf(checksum(), ReleaseAsset("notes.txt", "https://example.test/notes.txt"))))
    }

    @Test
    fun findApkAsset_ignoresApkChecksumAssetsAndBlankUrls() {
        val assets = listOf(
            ReleaseAsset("work-log-v1.2.3.apk", url = ""),
            ReleaseAsset("work-log-v1.2.3.apk.sha256", url = "https://example.test/hash"),
            apk("app-release.apk"),
        )
        assertEquals("app-release.apk", ReleaseSelector.findApkAsset(assets)?.name)
    }

    @Test
    fun findChecksumAsset_requiresExactNameAndUrl() {
        val apkName = "work-log-v1.2.3.apk"
        val exact = checksum("$apkName.sha256")
        val assets = listOf(
            ReleaseAsset("$apkName.sha256", url = ""),
            checksum("other.sha256"),
            ReleaseAsset("$apkName.sha256.txt", url = "https://example.test/x"),
            exact,
        )
        assertEquals(exact, ReleaseSelector.findChecksumAsset(assets, apkName))
        assertNull(ReleaseSelector.findChecksumAsset(assets.dropLast(1), apkName))
        assertNull(ReleaseSelector.findChecksumAsset(emptyList(), apkName))
    }

    @Test
    fun parseSha256_readsChecksumFileFormats() {
        assertEquals(hashB, ReleaseSelector.parseSha256("$hashB  work-log-v1.2.3.apk"))
        assertEquals(hashB, ReleaseSelector.parseSha256("$hashB"))
        assertEquals(hashB, ReleaseSelector.parseSha256("SHA256 ($hashB) = work-log.apk"))
        assertEquals(hashA, ReleaseSelector.parseSha256("sha256:$hashA\n"))
        assertNull(ReleaseSelector.parseSha256("not a checksum"))
        assertNull(ReleaseSelector.parseSha256(hashA.dropLast(1)))
        assertNull(ReleaseSelector.parseSha256(null))
        assertNull(ReleaseSelector.parseSha256(""))
    }

    @Test
    fun extractSha256FromBody_requiresSha256Label() {
        val notes = "Bug fixes.\n\nSHA-256: `$hashB`\n"
        assertEquals(hashB, ReleaseSelector.extractSha256FromBody(notes))
        assertEquals(hashA, ReleaseSelector.extractSha256FromBody("sha256sum = $hashA"))
        assertNull(ReleaseSelector.extractSha256FromBody("Random hash $hashA without a label"))
        assertNull(ReleaseSelector.extractSha256FromBody(null))
    }

    @Test
    fun parseDigest_acceptsOnlySha256Hex() {
        assertEquals(hashA, ReleaseSelector.parseDigest("sha256:$hashA"))
        assertEquals(hashA, ReleaseSelector.parseDigest("SHA256:${hashA.uppercase()}"))
        assertNull(ReleaseSelector.parseDigest("sha512:$hashA"))
        assertNull(ReleaseSelector.parseDigest("sha256:abc"))
        assertNull(ReleaseSelector.parseDigest(null))
    }

    @Test
    fun checksumsMatch_isCaseInsensitiveAndRejectsInvalidValues() {
        assertTrue(ReleaseSelector.checksumsMatch(hashA, hashA))
        assertTrue(ReleaseSelector.checksumsMatch(hashA.uppercase(), hashA))
        assertTrue(ReleaseSelector.checksumsMatch("sha256:$hashA", hashA))
        assertFalse(ReleaseSelector.checksumsMatch(hashA, hashB))
        assertFalse(ReleaseSelector.checksumsMatch(hashA, hashA.dropLast(1)))
        assertFalse(ReleaseSelector.checksumsMatch("", hashA))
        assertFalse(ReleaseSelector.checksumsMatch(hashA, "z".repeat(64)))
        assertFalse(ReleaseSelector.checksumsMatch(null, hashA))
    }

    @Test
    fun toReleaseInfo_usesApkAssetAndDigestOrBodyOrEmptyChecksum() {
        val withDigest = candidate(
            tag = "v1.2.3",
            name = "Work Log 1.2.3",
            notes = "Notes",
            assets = listOf(checksum(), apk("work-log-v1.2.3.apk", digest = "sha256:$hashA")),
        )
        val info = ReleaseSelector.toReleaseInfo(withDigest)
        assertNotNull(info)
        assertEquals("1.2.3", info!!.versionName)
        assertNull(info.versionCode)
        assertEquals("v1.2.3", info.tagName)
        assertEquals("Work Log 1.2.3", info.name)
        assertEquals("work-log-v1.2.3.apk", info.apkName)
        assertEquals(12_345L, info.apkSizeBytes)
        assertEquals(hashA, info.sha256)
        assertFalse(info.prerelease)

        val withBody = candidate(tag = "v1.2.4", notes = "SHA-256: $hashB", assets = listOf(apk("work-log-v1.2.4.apk")))
        assertEquals(hashB, ReleaseSelector.toReleaseInfo(withBody)?.sha256)

        val withoutChecksum = candidate(tag = "v1.2.5", assets = listOf(apk("work-log-v1.2.5.apk")))
        assertEquals("", ReleaseSelector.toReleaseInfo(withoutChecksum)?.sha256)

        val withoutApk = candidate(tag = "v1.2.6", assets = listOf(checksum()))
        assertNull(ReleaseSelector.toReleaseInfo(withoutApk))
    }

    @Test
    fun toReleaseInfo_mapsTagsAndNameFallbacks() {
        val noName = candidate("v2.0.0-beta.1", prerelease = true, assets = listOf(apk("work-log-v2.0.0-beta.1.apk")))
        val info = ReleaseSelector.toReleaseInfo(noName)!!
        assertEquals("2.0.0-beta.1", info.versionName)
        assertEquals("v2.0.0-beta.1", info.name)
        assertTrue(info.prerelease)
        assertEquals("https://github.com/example/work-log-android/releases/tag/v2.0.0-beta.1", info.htmlUrl)
    }

    // ---- GitHub JSON mapping ----

    @Test
    fun parseGithubReleaseCandidates_mapsSnakeCaseAndNullableFields() {
        val json = """
            [
              {
                "tag_name": "v1.2.0",
                "name": null,
                "body": "Release notes",
                "draft": false,
                "prerelease": false,
                "published_at": "2026-12-01T10:00:00Z",
                "html_url": "https://github.com/example/work-log-android/releases/tag/v1.2.0",
                "assets": [
                  {
                    "name": "work-log-v1.2.0.apk",
                    "browser_download_url": "https://github.com/example/work-log-android/releases/download/v1.2.0/work-log-v1.2.0.apk",
                    "size": 123,
                    "digest": "sha256:$hashA"
                  }
                ]
              },
              {
                "tag_name": "v1.3.0-beta.1",
                "name": "Beta",
                "body": null,
                "draft": false,
                "prerelease": true,
                "published_at": null,
                "html_url": null,
                "assets": []
              }
            ]
        """.trimIndent()
        val candidates = parseGithubReleaseCandidates(json)
        assertEquals(2, candidates.size)
        assertEquals("v1.2.0", candidates[0].tagName)
        assertEquals("", candidates[0].name)
        assertEquals("Release notes", candidates[0].notes)
        assertEquals(1, candidates[0].assets.size)
        assertEquals(123L, candidates[0].assets[0].sizeBytes)
        assertEquals("sha256:$hashA", candidates[0].assets[0].digest)
        assertEquals("https://github.com/example/work-log-android/releases/download/v1.2.0/work-log-v1.2.0.apk", candidates[0].assets[0].url)
        assertFalse(candidates[0].draft)
        assertTrue(candidates[1].prerelease)
        assertEquals("", candidates[1].notes)
        assertEquals("", candidates[1].publishedAt)
        assertEquals("", candidates[1].htmlUrl)
    }

    @Test
    fun parseGithubReleaseCandidates_rejectsInvalidJson() {
        assertThrows(Exception::class.java) { parseGithubReleaseCandidates("{not json") }
        assertThrows(Exception::class.java) { parseGithubReleaseCandidates("{\"message\":\"API rate limit\"}") }
    }

    @Test
    fun parseGithubReleaseCandidates_parsesGithubAssetDigestField() {
        val json = """
            [{"tag_name":"v1.0.0","draft":false,"prerelease":false,"assets":[
              {"name":"work-log-v1.0.0.apk","browser_download_url":"https://example.test/a.apk","size":10,"digest":"sha256:$hashUpper"}
            ]}]
        """.trimIndent()
        val info = ReleaseSelector.latestEligible(parseGithubReleaseCandidates(json), includePrereleases = false)
        assertNotNull(info)
        assertEquals(hashUpper.lowercase(), info!!.sha256)
    }
}
