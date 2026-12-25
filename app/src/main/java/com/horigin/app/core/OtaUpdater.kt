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
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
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
 * - Versions, the release JSON and file checks are in [OtaRelease].
 * - Enforces trusted GitHub HTTPS origins, APK ZIP integrity, and published SHA-256 `digest`.
 */
object OtaUpdater {
    const val LATEST_RELEASE_API = "https://api.github.com/repos/${OtaRelease.REPO_SLUG}/releases/latest"

    private const val AUTO_CHECK_COOLDOWN_MS = 15 * 60_000L
    private const val MAX_APK_BYTES = 45L * 1024L * 1024L
    private const val APK_MIME = "application/vnd.android.package-archive"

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
                downloadAndVerifyApk(appContext, info, { isActive }) { pct, curBytes, total ->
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
            val parsed = OtaRelease.parseLatestReleaseJson(body, localVersion, localBuildCode)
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
        wanted: () -> Boolean,
        onProgress: (pct: Int, cur: Long, total: Long) -> Unit,
    ): File? {
        if (!OtaRelease.isTrustedGithubDownloadUrl(info.downloadUrl)) return null
        val dir = File(context.cacheDir, "ota").apply {
            mkdirs()
            listFiles()?.forEach { it.delete() }
        }
        // A name of its own: a cancelled download may still be closing its file when the next one starts.
        val part = File(dir, "update-${SystemClock.elapsedRealtime()}.part")
        val target = File(dir, "Magic-Capsule-Noti-v${info.version}.apk")
        var currentUrl = info.downloadUrl

        for (hop in 0 until 5) {
            if (!OtaRelease.isTrustedGithubDownloadUrl(currentUrl)) return null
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
                            if (!wanted()) return null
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
                if (!OtaRelease.isValidDownloadedApkFile(part, info.apkSizeBytes, info.sha256)) {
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
}
