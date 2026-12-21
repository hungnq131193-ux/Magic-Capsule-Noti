package com.horigin.app.core

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * GitHub Releases OTA updater for `hungnq131193-ux/Magic-Capsule-Noti`.
 *
 * - Zero background polling (0% idle battery drain): checks on app launch (throttled) or manual tap.
 * - Pure-Kotlin depth-aware JSON parser so unit tests run directly on the JVM without stubs.
 * - Enforces trusted GitHub HTTPS origins, APK ZIP integrity, and published SHA-256 `digest`.
 */
object OtaUpdater {
    const val REPO_SLUG = "hungnq131193-ux/Magic-Capsule-Noti"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_SLUG/releases/latest"

    private const val TRUSTED_REPO_PREFIX = "https://github.com/$REPO_SLUG/"
    private const val TRUSTED_OBJECTS_PREFIX = "https://objects.githubusercontent.com/"
    private const val TRUSTED_ASSETS_PREFIX = "https://release-assets.githubusercontent.com/"
    private const val AUTO_CHECK_COOLDOWN_MS = 15 * 60_000L
    private const val MAX_APK_BYTES = 45L * 1024L * 1024L
    private const val APK_MIME = "application/vnd.android.package-archive"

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
    )

    sealed class UiState {
        object Idle : UiState()
        object Checking : UiState()
        data class UpToDate(val currentVersion: String) : UiState()
        data class Available(val info: ReleaseInfo, val showDialog: Boolean) : UiState()
        data class Downloading(
            val info: ReleaseInfo,
            val percent: Int,
            val downloadedBytes: Long,
            val totalBytes: Long,
        ) : UiState()
        data class NeedsInstallPermission(val info: ReleaseInfo, val apkFile: File) : UiState()
        data class Error(val message: String) : UiState()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<UiState>(UiState.Idle)
    val state: StateFlow<UiState> = _state

    private var lastAutoCheckElapsedMs = 0L
    private var dismissedKey = ""
    private var activeJob: Job? = null

    @Volatile
    private var pendingInstallApk: File? = null

    fun checkAuto(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (lastAutoCheckElapsedMs != 0L && (now - lastAutoCheckElapsedMs) < AUTO_CHECK_COOLDOWN_MS) return
        val cur = _state.value
        if (cur is UiState.Checking || cur is UiState.Downloading || cur is UiState.Available) return
        lastAutoCheckElapsedMs = now
        check(context.applicationContext, manual = false)
    }

    fun checkManual(context: Context) {
        val cur = _state.value
        if (cur is UiState.Checking || cur is UiState.Downloading) return
        dismissedKey = ""
        check(context.applicationContext, manual = true)
    }

    fun dismissDialog() {
        val cur = _state.value
        if (cur is UiState.Available) {
            dismissedKey = "${cur.info.version}#${cur.info.buildCode}"
            _state.value = cur.copy(showDialog = false)
        } else if (cur is UiState.Error || cur is UiState.NeedsInstallPermission) {
            pendingInstallApk = null
            _state.value = UiState.Idle
        }
    }

    fun cancelDownload() {
        activeJob?.cancel()
        activeJob = null
        val cur = _state.value
        _state.value = if (cur is UiState.Downloading) {
            UiState.Available(cur.info, showDialog = false)
        } else {
            UiState.Idle
        }
    }

    private fun check(appContext: Context, manual: Boolean) {
        val pkgInfo = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0) }.getOrNull()
        val localVer = pkgInfo?.versionName.orEmpty().ifEmpty { "0.0.0" }
        val localCode = pkgInfo?.longVersionCode?.toInt() ?: 0
        if (manual) _state.value = UiState.Checking

        activeJob?.cancel()
        activeJob = scope.launch {
            val result = withContext(Dispatchers.IO) { fetchLatestRelease(localVer, localCode) }
            when (result) {
                is FetchOutcome.Success -> {
                    val info = result.info
                    if (info.hasUpdate) {
                        val key = "${info.version}#${info.buildCode}"
                        _state.value = UiState.Available(info, showDialog = manual || key != dismissedKey)
                    } else if (manual) {
                        _state.value = UiState.UpToDate(localVer)
                    } else {
                        _state.value = UiState.Idle
                    }
                }
                FetchOutcome.NoReleaseYet -> {
                    _state.value = if (manual) UiState.UpToDate(localVer) else UiState.Idle
                }
                is FetchOutcome.NetworkError -> {
                    if (manual) _state.value = UiState.Error(result.reason)
                }
            }
        }
    }

    fun startUpdate(activity: Activity, info: ReleaseInfo) {
        if (_state.value is UiState.Downloading) return
        val appContext = activity.applicationContext
        _state.value = UiState.Downloading(info, percent = 0, downloadedBytes = 0L, totalBytes = info.apkSizeBytes)
        activeJob?.cancel()
        activeJob = scope.launch {
            val downloaded = withContext(Dispatchers.IO) {
                downloadAndVerifyApk(appContext, info) { pct, curBytes, total ->
                    scope.launch {
                        if (_state.value is UiState.Downloading) {
                            _state.value = UiState.Downloading(info, pct, curBytes, total)
                        }
                    }
                }
            }
            if (!isActive) return@launch
            if (downloaded == null) {
                _state.value = UiState.Error("Tải hoặc xác minh gói APK thất bại. Vui lòng thử lại.")
                return@launch
            }
            promptInstall(activity, info, downloaded)
        }
    }

    fun openInstallPermissionSettings(activity: Activity) {
        try {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")),
            )
        } catch (_: ActivityNotFoundException) {
            runCatching { activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
        }
    }

    fun onActivityResumed(activity: Activity) {
        val apk = pendingInstallApk ?: return
        if (!activity.isFinishing && activity.packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = null
            if (apk.isFile) {
                val cur = _state.value
                val info = (cur as? UiState.NeedsInstallPermission)?.info
                _state.value = UiState.Idle
                launchSystemInstaller(activity, apk, info)
            }
        }
    }

    private fun promptInstall(activity: Activity, info: ReleaseInfo, apkFile: File) {
        if (activity.isFinishing) return
        if (!activity.packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = apkFile
            _state.value = UiState.NeedsInstallPermission(info, apkFile)
            return
        }
        pendingInstallApk = null
        _state.value = UiState.Available(info, showDialog = false)
        launchSystemInstaller(activity, apkFile, info)
    }

    private fun launchSystemInstaller(activity: Activity, apkFile: File, info: ReleaseInfo?) {
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.ota", apkFile)
            val install = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            activity.startActivity(install)
        } catch (_: Exception) {
            _state.value = UiState.Error(
                "Không mở được trình cài đặt hệ thống" + (info?.let { " cho bản ${it.version}" }.orEmpty()),
            )
        }
    }

    private sealed class FetchOutcome {
        data class Success(val info: ReleaseInfo) : FetchOutcome()
        object NoReleaseYet : FetchOutcome()
        data class NetworkError(val reason: String) : FetchOutcome()
    }

    private fun fetchLatestRelease(localVersion: String, localBuildCode: Int): FetchOutcome {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "Magic-Capsule-Noti-OTA/$localVersion")
            }
            val code = conn.responseCode
            if (code == 404) return FetchOutcome.NoReleaseYet
            if (code !in 200..299) return FetchOutcome.NetworkError("GitHub trả mã HTTP $code.")
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val parsed = parseLatestReleaseJson(body, localVersion, localBuildCode)
                ?: return FetchOutcome.NoReleaseYet
            FetchOutcome.Success(parsed)
        } catch (_: Exception) {
            FetchOutcome.NetworkError("Không thể kết nối tới GitHub để kiểm tra bản mới.")
        } finally {
            conn?.disconnect()
        }
    }

    private fun downloadAndVerifyApk(
        context: Context,
        info: ReleaseInfo,
        onProgress: (pct: Int, cur: Long, total: Long) -> Unit,
    ): File? {
        if (!isTrustedGithubDownloadUrl(info.downloadUrl)) return null
        val dir = File(context.cacheDir, "ota").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        val part = File(dir, "update.apk.part")
        val target = File(dir, "Magic-Capsule-Noti-v${info.version}.apk")
        var currentUrl = info.downloadUrl

        for (hop in 0 until 5) {
            if (!isTrustedGithubDownloadUrl(currentUrl)) return null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("User-Agent", "Magic-Capsule-Noti-OTA")
                }
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (loc.isEmpty()) return null
                    currentUrl = URL(URL(currentUrl), loc).toString()
                    continue
                }
                if (code !in 200..299) return null
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: info.apkSizeBytes
                if (total > MAX_APK_BYTES) return null

                BufferedInputStream(conn.inputStream).use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastPct = -1
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            downloaded += r
                            if (downloaded > MAX_APK_BYTES) return null
                            out.write(buf, 0, r)
                            if (total > 0L) {
                                val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct, downloaded, total)
                                }
                            }
                        }
                        out.fd.sync()
                    }
                }
                if (!isValidDownloadedApkFile(part, info.apkSizeBytes, info.sha256)) {
                    part.delete()
                    return null
                }
                if (target.exists()) target.delete()
                return if (part.renameTo(target)) target else null
            } catch (_: Exception) {
                part.delete()
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    // ---------------- Pure testable helpers ----------------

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
