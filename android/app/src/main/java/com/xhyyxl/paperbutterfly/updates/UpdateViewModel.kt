package com.xhyyxl.paperbutterfly.updates

import com.xhyyxl.paperbutterfly.localization.appText
import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class UpdateState(
    val checking: Boolean = false,
    val prompt: UpdatePrompt? = null,
    val feedback: String? = null
)

internal sealed interface UpdatePrompt {
    val release: AndroidUpdate

    data class Available(override val release: AndroidUpdate, val error: String? = null) : UpdatePrompt
    data class Downloading(override val release: AndroidUpdate, val progress: Float? = null) : UpdatePrompt
    data class Ready(override val release: AndroidUpdate, val apk: File, val hint: String? = null) : UpdatePrompt
}

internal class UpdateViewModel(application: Application) : AndroidViewModel(application) {
    private val preferences = application.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    private val apkFolder = File(application.cacheDir, "updates")
    private val releases = ReleaseUpdates()
    private val installed by lazy {
        @Suppress("DEPRECATION")
        application.packageManager.getPackageInfo(application.packageName, signingFlags())
    }
    private val installedVersion get() = PackageInfoCompat.getLongVersionCode(installed)
    val versionName get() = installed.versionName.orEmpty()

    private val mutableState = MutableStateFlow(UpdateState())
    val state = mutableState.asStateFlow()
    private var lastAttemptAt: Long? = null
    private var downloadJob: Job? = null

    fun check(manual: Boolean = false) {
        val current = state.value
        if (current.checking || current.prompt != null || downloadJob?.isActive == true) return
        val now = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        if (!manual && (recent(now, preferences.getLong("last_check", 0), checkInterval) ||
                lastAttemptAt?.let { elapsed - it < retryInterval } == true)
        ) return
        lastAttemptAt = elapsed
        mutableState.value = current.copy(checking = true, feedback = null)
        viewModelScope.launch {
            try {
                val update = releases.latest(installedVersion, Build.VERSION.SDK_INT)
                preferences.edit().putLong("last_check", now).apply()
                val wasDeferred = update != null &&
                    preferences.getLong("deferred_code", 0) == update.versionCode &&
                    recent(now, preferences.getLong("deferred_at", 0), deferInterval)
                mutableState.value = UpdateState(
                    prompt = update?.takeUnless { !manual && wasDeferred }?.let { UpdatePrompt.Available(it) },
                    feedback = if (manual && update == null) appText("当前已是最新可用版本") else null
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.value = UpdateState(feedback = if (manual) appText("暂时无法检查更新，请稍后重试") else null)
            } finally {
                mutableState.update { it.copy(checking = false) }
            }
        }
    }

    fun clearFeedback() {
        mutableState.update { it.copy(feedback = null) }
    }

    fun defer() {
        val prompt = state.value.prompt ?: return
        if (prompt is UpdatePrompt.Downloading) return
        preferences.edit()
            .putLong("deferred_code", prompt.release.versionCode)
            .putLong("deferred_at", System.currentTimeMillis())
            .apply()
        mutableState.update { it.copy(prompt = null) }
    }

    fun download() {
        val offer = state.value.prompt as? UpdatePrompt.Available ?: return
        if (downloadJob?.isActive == true) return
        val release = offer.release
        mutableState.update { it.copy(prompt = UpdatePrompt.Downloading(release)) }
        downloadJob = viewModelScope.launch {
            var apk: File? = null
            var keep = false
            try {
                withContext(Dispatchers.IO) {
                    val cutoff = System.currentTimeMillis() - deferInterval
                    apkFolder.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
                }
                val downloaded = releases.download(release, apkFolder) { progress ->
                    mutableState.update { it.copy(prompt = UpdatePrompt.Downloading(release, progress)) }
                }
                apk = downloaded
                withContext(Dispatchers.IO) { verifyApk(downloaded, release) }
                keep = true
                mutableState.update { it.copy(prompt = UpdatePrompt.Ready(release, downloaded)) }
            } catch (error: CancellationException) {
                mutableState.update { it.copy(prompt = UpdatePrompt.Available(release)) }
                throw error
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(prompt = UpdatePrompt.Available(release, appText("下载或校验失败，请重试。")))
                }
            } finally {
                if (!keep) apk?.delete()
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun install(activity: Activity) {
        val ready = state.value.prompt as? UpdatePrompt.Ready ?: return
        if (!ready.apk.isFile) {
            mutableState.update {
                it.copy(prompt = UpdatePrompt.Available(ready.release, appText("安装包已被系统清理，请重新下载。")))
            }
            return
        }
        try {
            if (!activity.packageManager.canRequestPackageInstalls()) {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                setInstallHint(ready, appText("允许纸蝴蝶安装应用后，返回这里点「安装更新」。"))
                return
            }
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", ready.apk)
            activity.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                clipData = ClipData.newRawUri("PaperButterfly APK", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            setInstallHint(ready, appText("请在系统安装界面确认更新。"))
        } catch (_: ActivityNotFoundException) {
            setInstallHint(ready, appText("系统安装界面暂不可用。"))
        } catch (_: SecurityException) {
            setInstallHint(ready, appText("系统限制了安装权限，请检查设备设置。"))
        }
    }

    private fun setInstallHint(ready: UpdatePrompt.Ready, hint: String) {
        mutableState.update { it.copy(prompt = ready.copy(hint = hint)) }
    }

    private fun verifyApk(file: File, release: AndroidUpdate) {
        val app = getApplication<Application>()
        @Suppress("DEPRECATION")
        val candidate = app.packageManager.getPackageArchiveInfo(file.absolutePath, signingFlags())
            ?: throw IOException("Unreadable APK")
        val signers = currentSigners(installed)
        if (candidate.packageName != app.packageName ||
            PackageInfoCompat.getLongVersionCode(candidate) != release.versionCode ||
            candidate.versionName != release.versionName || release.versionCode <= installedVersion ||
            signers.isEmpty() || signers != currentSigners(candidate)
        ) throw IOException("APK does not match the installed application")
    }

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }

    @Suppress("DEPRECATION")
    private fun currentSigners(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            info.signatures
        }
        return signatures.orEmpty().map { it.toCharsString() }.toSet()
    }

    private fun recent(now: Long, then: Long, interval: Long): Boolean =
        now - then in 0 until interval

    private companion object {
        const val checkInterval = 6 * 60 * 60 * 1000L
        const val retryInterval = 60 * 1000L
        const val deferInterval = 24 * 60 * 60 * 1000L
    }
}
