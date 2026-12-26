package com.horigin.app.core

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile

data class ReleaseInfo(
    val version: String,
    val buildCode: Int,
    val tagName: String,
    val notes: String,
    val apkName: String,
    val downloadUrl: String,
    val apkSizeBytes: Long,
    val sha256: String,
    val hasUpdate: Boolean,
) {
    val key: String get() = "$version#$buildCode"
}

/** Pure rules of the updater: version order, trusted addresses, the release JSON and APK checks. No network, no Android. */
object OtaRelease {
    const val REPO_SLUG = "hungnq131193-ux/Magic-Capsule-Noti"
    private const val TRUSTED_REPO_PREFIX = "https://github.com/$REPO_SLUG/"
    private const val TRUSTED_OBJECTS_PREFIX = "https://objects.githubusercontent.com/"
    private const val TRUSTED_ASSETS_PREFIX = "https://release-assets.githubusercontent.com/"

    private const val CHECK_EVERY_MS = 24 * 3_600_000L
    private const val RETRY_MS = 30 * 60_000L

    /** Time until the next check in the background; 0 = now. [checked] = last answer, [tried] = last attempt. */
    fun untilCheck(now: Long, checked: Long, tried: Long): Long {
        fun left(from: Long, wait: Long) = if (from > now) 0L else maxOf(0L, from + wait - now) // The clock was set back.
        return maxOf(left(checked, CHECK_EVERY_MS), left(tried, RETRY_MS))
    }

    fun normalizeVersion(raw: String?): String {
        if (raw.isNullOrBlank()) return "0.0.0"
        var s = raw.trim().removePrefix("v").removePrefix("V").trim()
        val dash = s.indexOf('-')
        if (dash > 0) s = s.substring(0, dash)
        val plus = s.indexOf('+')
        if (plus > 0) s = s.substring(0, plus)
        return s.ifEmpty { "0.0.0" }
    }

    fun compareVersions(currentVer: String, candidateVer: String): Int {
        val a = normalizeVersion(currentVer).split('.')
        val b = normalizeVersion(candidateVer).split('.')
        val max = maxOf(a.size, b.size)
        for (i in 0 until max) {
            val va = a.getOrNull(i)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            val vb = b.getOrNull(i)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            if (va != vb) return if (va < vb) -1 else 1
        }
        return 0
    }

    /** Extracts trailing git commit build number from `H-Origin-v0.8.8-90.apk` -> `90` (0 if absent). */
    fun parseBuildCodeFromApkName(apkName: String?): Int {
        if (apkName.isNullOrBlank()) return 0
        val stem = apkName.trim().removeSuffix(".apk").removeSuffix(".APK")
        val tail = stem.substringAfterLast('-', "")
        return tail.toIntOrNull()?.takeIf { it > 0 } ?: 0
    }

    fun isNewerRelease(
        currentVersion: String,
        currentBuildCode: Int,
        remoteVersion: String,
        remoteBuildCode: Int,
    ): Boolean {
        val cmp = compareVersions(currentVersion, remoteVersion)
        if (cmp < 0) return true
        if (cmp == 0 && remoteBuildCode > 0 && currentBuildCode > 0 && remoteBuildCode > currentBuildCode) return true
        return false
    }

    fun isTrustedGithubDownloadUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty()
        return u.startsWith(TRUSTED_REPO_PREFIX) ||
            u.startsWith(TRUSTED_OBJECTS_PREFIX) ||
            u.startsWith(TRUSTED_ASSETS_PREFIX)
    }

    fun sha256FromDigest(digest: String?): String {
        val d = digest?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (!d.startsWith("sha256:")) return ""
        val hex = d.substring(7)
        return if (hex.length == 64 && hex.all { it in '0'..'9' || it in 'a'..'f' }) hex else ""
    }

    fun sha256Hex(file: File): String = try {
        FileInputStream(file).use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                md.update(buf, 0, r)
            }
            md.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    } catch (_: Exception) {
        ""
    }

    fun isValidDownloadedApkFile(file: File?, expectedSizeBytes: Long, expectedSha256: String = ""): Boolean {
        if (file == null || !file.isFile || file.length() < 64L) return false
        if (expectedSizeBytes > 0L && file.length() != expectedSizeBytes) return false
        val zipOk = try {
            ZipFile(file).use { zf ->
                zf.getEntry("AndroidManifest.xml") != null && zf.getEntry("classes.dex") != null
            }
        } catch (_: Exception) {
            false
        }
        if (!zipOk) return false
        if (expectedSha256.isNotEmpty() && !sha256Hex(file).equals(expectedSha256, ignoreCase = true)) {
            return false
        }
        return true
    }

    /** Depth-aware pure-Kotlin GitHub Releases `/releases/latest` parser. */
    fun parseLatestReleaseJson(
        json: String?,
        currentVersion: String,
        currentBuildCode: Int = 0,
    ): ReleaseInfo? {
        if (json.isNullOrBlank()) return null
        var tagName = ""
        var body = ""
        var draft = false
        var prerelease = false

        var chosenName = ""
        var chosenUrl: String? = null
        var chosenSize = -1L
        var chosenSha = ""

        var curName = ""
        var curUrl = ""
        var curSize = -1L
        var curSha = ""

        val len = json.length
        var i = 0
        var objDepth = 0
        var arrDepth = 0
        var inAssets = false
        var assetsBaseDepth = -1

        while (i < len) {
            val c = json[i]
            if (c <= ' ' || c == ',') {
                i++
                continue
            }
            when (c) {
                '{' -> {
                    objDepth++
                    if (inAssets && objDepth == assetsBaseDepth + 1) {
                        curName = ""
                        curUrl = ""
                        curSize = -1L
                        curSha = ""
                    }
                    i++
                }
                '}' -> {
                    if (inAssets && objDepth == assetsBaseDepth + 1) {
                        if (curName.lowercase(Locale.ROOT).endsWith(".apk") && isTrustedGithubDownloadUrl(curUrl)) {
                            val curBuild = parseBuildCodeFromApkName(curName)
                            val prevBuild = parseBuildCodeFromApkName(chosenName)
                            if (chosenUrl == null || curBuild >= prevBuild) {
                                chosenName = curName
                                chosenUrl = curUrl
                                chosenSize = curSize
                                chosenSha = curSha
                            }
                        }
                    }
                    objDepth = (objDepth - 1).coerceAtLeast(0)
                    i++
                }
                '[' -> {
                    arrDepth++
                    i++
                }
                ']' -> {
                    if (inAssets && arrDepth == 1) {
                        inAssets = false
                        assetsBaseDepth = -1
                    }
                    arrDepth = (arrDepth - 1).coerceAtLeast(0)
                    i++
                }
                '"' -> {
                    val keyPair = readJsonString(json, i)
                    val key = keyPair.first
                    i = skipWs(json, keyPair.second)
                    if (i < len && json[i] == ':') {
                        i = skipWs(json, i + 1)
                        if (objDepth == 1 && arrDepth == 0) {
                            if (key == "assets" && i < len && json[i] == '[') {
                                inAssets = true
                                assetsBaseDepth = objDepth
                                arrDepth++
                                i++
                            } else if (i < len && (json[i] == '{' || json[i] == '[')) {
                                // Let the outer loop walk nested objects/arrays (`author`, etc.).
                            } else {
                                val valPair = readJsonScalar(json, i)
                                i = valPair.second
                                when (key) {
                                    "tag_name" -> tagName = valPair.first
                                    "body" -> body = valPair.first
                                    "draft" -> draft = valPair.first.equals("true", ignoreCase = true)
                                    "prerelease" -> prerelease = valPair.first.equals("true", ignoreCase = true)
                                }
                            }
                        } else if (inAssets && arrDepth == 1 && objDepth == assetsBaseDepth + 1) {
                            if (i < len && (json[i] == '{' || json[i] == '[')) {
                                // Walk nested `uploader` object cleanly.
                            } else {
                                val valPair = readJsonScalar(json, i)
                                i = valPair.second
                                when (key) {
                                    "name" -> curName = valPair.first
                                    "browser_download_url" -> curUrl = valPair.first
                                    "digest" -> curSha = sha256FromDigest(valPair.first)
                                    "size" -> curSize = valPair.first.toLongOrNull() ?: -1L
                                }
                            }
                        }
                    }
                }
                else -> i++
            }
        }

        if (tagName.isEmpty() || draft || prerelease || chosenUrl == null) return null
        val remoteVer = normalizeVersion(tagName)
        val remoteBuild = parseBuildCodeFromApkName(chosenName)
        val hasUpdate = isNewerRelease(currentVersion, currentBuildCode, remoteVer, remoteBuild)
        return ReleaseInfo(
            version = remoteVer,
            buildCode = remoteBuild,
            tagName = tagName,
            notes = body.trim(),
            apkName = chosenName,
            downloadUrl = chosenUrl,
            apkSizeBytes = chosenSize,
            sha256 = chosenSha,
            hasUpdate = hasUpdate,
        )
    }

    private fun skipWs(s: String, start: Int): Int {
        var idx = start
        while (idx < s.length && s[idx] <= ' ') idx++
        return idx
    }

    private fun readJsonString(s: String, startQuote: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = startQuote + 1
        while (i < s.length) {
            val ch = s[i++]
            if (ch == '"') return sb.toString() to i
            if (ch == '\\' && i < s.length) {
                when (val esc = s[i++]) {
                    '"', '\\', '/' -> sb.append(esc)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'u' -> if (i + 4 <= s.length) {
                        s.substring(i, i + 4).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                        i += 4
                    }
                    else -> sb.append(esc)
                }
            } else {
                sb.append(ch)
            }
        }
        return sb.toString() to i
    }

    private fun readJsonScalar(s: String, start: Int): Pair<String, Int> {
        if (start >= s.length) return "" to start
        if (s[start] == '"') return readJsonString(s, start)
        var i = start
        while (i < s.length && s[i] !in ",}]" && s[i] > ' ') i++
        val token = s.substring(start, i)
        return (if (token == "null") "" else token) to i
    }
}
