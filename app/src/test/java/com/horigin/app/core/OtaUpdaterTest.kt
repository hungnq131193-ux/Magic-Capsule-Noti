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

class OtaUpdaterTest {

    @Test
    fun detectsBothSemanticVersionBumpsAndSameVersionCiRebuilds() {
        assertEquals(-1, OtaUpdater.compareVersions("0.8.7", "v0.8.8"))
        assertEquals(0, OtaUpdater.compareVersions("0.8.8", "v0.8.8-91"))
        assertEquals(1, OtaUpdater.compareVersions("0.9.0", "0.8.9"))
        assertEquals(92, OtaUpdater.parseBuildCodeFromApkName("H-Origin-v0.8.8-92.apk"))
        assertEquals(0, OtaUpdater.parseBuildCodeFromApkName("app-release.apk"))

        // Semantic upgrade 0.8.8 -> 0.8.9
        assertTrue(OtaUpdater.isNewerRelease("0.8.8", 90, "0.8.9", 91))
        // Same versionName on GitHub, newer CI commit build 90 -> 91
        assertTrue(OtaUpdater.isNewerRelease("0.8.8", 90, "0.8.8", 91))
        // Same build -> not newer
        assertFalse(OtaUpdater.isNewerRelease("0.8.8", 90, "0.8.8", 90))
        // Older version -> not newer even if buildCode were larger
        assertFalse(OtaUpdater.isNewerRelease("0.8.9", 90, "0.8.8", 99))
    }

    @Test
    fun enforcesTrustedGithubDownloadOrigins() {
        assertTrue(OtaUpdater.isTrustedGithubDownloadUrl("https://github.com/hungnq131193-ux/H-Origin/releases/download/v0.8.9/H-Origin-v0.8.9-95.apk"))
        assertTrue(OtaUpdater.isTrustedGithubDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(OtaUpdater.isTrustedGithubDownloadUrl("https://release-assets.githubusercontent.com/github-production-release-asset/456"))

        assertFalse(OtaUpdater.isTrustedGithubDownloadUrl("http://github.com/hungnq131193-ux/H-Origin/releases/download/v0.8.9/a.apk"))
        assertFalse(OtaUpdater.isTrustedGithubDownloadUrl("https://github.com/evil-user/H-Origin/releases/download/v0.8.9/a.apk"))
        assertFalse(OtaUpdater.isTrustedGithubDownloadUrl("https://evil.example.com/H-Origin.apk"))
    }

    @Test
    fun parsesGithubLatestReleaseJsonWithNestedObjectsAndDigest() {
        val digestHex = "a".repeat(64)
        val json = """
            {
              "tag_name": "v0.8.9",
              "name": "H Origin v0.8.9 (build 95)",
              "draft": false,
              "prerelease": false,
              "author": { "login": "github-actions[bot]", "type": "Bot" },
              "body": "## H Origin v0.8.9\n- Đảo kính lỏng & OTA",
              "assets": [
                {
                  "name": "H-Origin-v0.8.9-94.apk",
                  "size": 2650000,
                  "uploader": { "login": "github-actions[bot]" },
                  "browser_download_url": "https://github.com/hungnq131193-ux/H-Origin/releases/download/v0.8.9/H-Origin-v0.8.9-94.apk"
                },
                {
                  "name": "H-Origin-v0.8.9-95.apk",
                  "size": 2681234,
                  "digest": "sha256:$digestHex",
                  "uploader": { "login": "github-actions[bot]" },
                  "browser_download_url": "https://github.com/hungnq131193-ux/H-Origin/releases/download/v0.8.9/H-Origin-v0.8.9-95.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = OtaUpdater.parseLatestReleaseJson(json, currentVersion = "0.8.8", currentBuildCode = 90)
        assertNotNull(parsed)
        parsed!!
        assertTrue(parsed.hasUpdate)
        assertEquals("0.8.9", parsed.version)
        assertEquals(95, parsed.buildCode)
        assertEquals("H-Origin-v0.8.9-95.apk", parsed.apkName)
        assertEquals(2681234L, parsed.apkSizeBytes)
        assertEquals(digestHex, parsed.sha256)
        assertTrue(parsed.notes.contains("Đảo kính lỏng"))

        // Draft releases must be ignored.
        assertNull(OtaUpdater.parseLatestReleaseJson(json.replace("\"draft\": false", "\"draft\": true"), "0.8.8", 90))
    }

    @Test
    fun verifiesApkZipEntriesSizeAndSha256Digest() {
        val good = File.createTempFile("horigin-ota-good", ".apk")
        val badZip = File.createTempFile("horigin-ota-bad", ".apk")
        try {
            ZipOutputStream(FileOutputStream(good)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(48) { 1 })
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("classes.dex"))
                zos.write(ByteArray(64) { 2 })
                zos.closeEntry()
            }
            val sha = OtaUpdater.sha256Hex(good)
            assertEquals(64, sha.length)
            assertTrue(OtaUpdater.isValidDownloadedApkFile(good, good.length(), sha))
            assertFalse(OtaUpdater.isValidDownloadedApkFile(good, good.length() + 10L, sha))
            assertFalse(OtaUpdater.isValidDownloadedApkFile(good, good.length(), "b".repeat(64)))

            // Missing classes.dex -> rejected.
            ZipOutputStream(FileOutputStream(badZip)).use { zos ->
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(ByteArray(80) { 3 })
                zos.closeEntry()
            }
            assertFalse(OtaUpdater.isValidDownloadedApkFile(badZip, badZip.length(), ""))
        } finally {
            good.delete()
            badZip.delete()
        }
    }
}
