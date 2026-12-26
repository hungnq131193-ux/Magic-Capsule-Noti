package com.horigin.app.core

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtaReleaseTest {

    @Test
    fun detectsBothSemanticVersionBumpsAndSameVersionCiRebuilds() {
        assertEquals(-1, OtaRelease.compareVersions("1.0.0", "v1.0.1"))
        assertEquals(0, OtaRelease.compareVersions("1.0.0", "v1.0.0-93"))
        assertEquals(1, OtaRelease.compareVersions("1.1.0", "1.0.9"))
        assertEquals(93, OtaRelease.parseBuildCodeFromApkName("Magic-Capsule-Noti-v1.0.0-93.apk"))
        assertEquals(0, OtaRelease.parseBuildCodeFromApkName("Magic-Capsule-Noti-v1.0.0.apk"))
        assertEquals(0, OtaRelease.parseBuildCodeFromApkName("app-release.apk"))

        // Clean APK naming without build suffix still upgrades cleanly across versions
        assertTrue(OtaRelease.isNewerRelease("1.0.0", 102, "1.0.1", 0))

        // Semantic upgrade 1.0.0 -> 1.0.1
        assertTrue(OtaRelease.isNewerRelease("1.0.0", 92, "1.0.1", 93))
        // Same versionName on GitHub, newer CI commit build 92 -> 93
        assertTrue(OtaRelease.isNewerRelease("1.0.0", 92, "1.0.0", 93))
        // Same build -> not newer
        assertFalse(OtaRelease.isNewerRelease("1.0.0", 92, "1.0.0", 92))
        // Older version -> not newer even if buildCode were larger
        assertFalse(OtaRelease.isNewerRelease("1.0.1", 92, "1.0.0", 99))
    }

    @Test
    fun enforcesTrustedGithubDownloadOrigins() {
        assertTrue(OtaRelease.isTrustedGithubDownloadUrl("https://github.com/hungnq131193-ux/Magic-Capsule-Noti/releases/download/v1.0.1/Magic-Capsule-Noti-v1.0.1-95.apk"))
        assertTrue(OtaRelease.isTrustedGithubDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(OtaRelease.isTrustedGithubDownloadUrl("https://release-assets.githubusercontent.com/github-production-release-asset/456"))

        assertFalse(OtaRelease.isTrustedGithubDownloadUrl("http://github.com/hungnq131193-ux/Magic-Capsule-Noti/releases/download/v1.0.1/a.apk"))
        assertFalse(OtaRelease.isTrustedGithubDownloadUrl("https://github.com/evil-user/Magic-Capsule-Noti/releases/download/v1.0.1/a.apk"))
        assertFalse(OtaRelease.isTrustedGithubDownloadUrl("https://evil.example.com/Magic-Capsule-Noti.apk"))
    }

    @Test
    fun parsesGithubLatestReleaseJsonWithNestedObjectsAndDigest() {
        val digestHex = "a".repeat(64)
        val json = """
            {
              "tag_name": "v1.0.1",
              "name": "Magic Capsule Noti v1.0.1 (build 95)",
              "draft": false,
              "prerelease": false,
              "author": { "login": "github-actions[bot]", "type": "Bot" },
              "body": "## Magic Capsule Noti v1.0.1\n- Đảo kính lỏng & OTA",
              "assets": [
                {
                  "name": "Magic-Capsule-Noti-v1.0.1-94.apk",
                  "size": 2650000,
                  "uploader": { "login": "github-actions[bot]" },
                  "browser_download_url": "https://github.com/hungnq131193-ux/Magic-Capsule-Noti/releases/download/v1.0.1/Magic-Capsule-Noti-v1.0.1-94.apk"
                },
                {
                  "name": "Magic-Capsule-Noti-v1.0.1-95.apk",
                  "size": 2681234,
                  "digest": "sha256:$digestHex",
                  "uploader": { "login": "github-actions[bot]" },
                  "browser_download_url": "https://github.com/hungnq131193-ux/Magic-Capsule-Noti/releases/download/v1.0.1/Magic-Capsule-Noti-v1.0.1-95.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = OtaRelease.parseLatestReleaseJson(json, currentVersion = "1.0.0", currentBuildCode = 92)
        assertNotNull(parsed)
        parsed!!
        assertTrue(parsed.hasUpdate)
        assertEquals("1.0.1", parsed.version)
        assertEquals(95, parsed.buildCode)
        assertEquals("Magic-Capsule-Noti-v1.0.1-95.apk", parsed.apkName)
        assertEquals(2681234L, parsed.apkSizeBytes)
        assertEquals(digestHex, parsed.sha256)
        assertTrue(parsed.notes.contains("Đảo kính lỏng"))

        // Draft releases must be ignored.
        assertNull(OtaRelease.parseLatestReleaseJson(json.replace("\"draft\": false", "\"draft\": true"), "1.0.0", 92))
    }

    @Test
    fun verifiesApkZipEntriesSizeAndSha256Digest() {
        val good = File.createTempFile("mcnoti-ota-good", ".apk")
        val badZip = File.createTempFile("mcnoti-ota-bad", ".apk")
        try {
            ZipOutputStream(FileOutputStream(good)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(48) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(ByteArray(64) { 2 })
                zos.closeEntry()
            }
            val sha = OtaRelease.sha256Hex(good)
            assertEquals(64, sha.length)
            assertTrue(OtaRelease.isValidDownloadedApkFile(good, good.length(), sha))
            assertFalse(OtaRelease.isValidDownloadedApkFile(good, good.length() + 10L, sha))
            assertFalse(OtaRelease.isValidDownloadedApkFile(good, good.length(), "b".repeat(64)))

            // Missing classes.dex -> rejected.
            ZipOutputStream(FileOutputStream(badZip)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(80) { 3 })
                zos.closeEntry()
            }
            assertFalse(OtaRelease.isValidDownloadedApkFile(badZip, badZip.length(), ""))
        } finally {
            good.delete()
            badZip.delete()
        }
    }

    @Test
    fun checksOnceADayAndRetriesAfterHalfAnHour() {
        val h = 3_600_000L
        val now = 100 * h
        assertEquals("never", 0L, OtaRelease.untilCheck(now, checked = 0L, tried = 0L))
        assertEquals(23 * h, OtaRelease.untilCheck(now, checked = now - h, tried = now - h))
        assertEquals(0L, OtaRelease.untilCheck(now, checked = now - 24 * h, tried = now - 24 * h))
        assertEquals("no network", h / 2, OtaRelease.untilCheck(now, checked = 0L, tried = now))
        assertEquals("clock set back", 0L, OtaRelease.untilCheck(now, checked = now + h, tried = 0L))
    }
}
