package com.reiniertutoriales.vireoexplorertv

import android.app.Application
import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

private const val TAG = "VireoUpdate"
private const val UPDATE_STALE_MS = 5 * 60 * 1000L
private const val PERMISSION_REQUEST_MS = 10 * 60 * 1000L
private const val KEY_REQUESTED_AT = "install_permission_requested_at"

internal sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val tag: String) : UpdateState
    data class Available(val release: LatestRelease) : UpdateState
    data object RateLimited : UpdateState
    data object Failed : UpdateState
}

/** Progress of downloading and installing an available release. */
internal sealed interface InstallState {
    data object Idle : InstallState
    data class Downloading(val percent: Int) : InstallState
    data object Installing : InstallState
    data object NeedsPermission : InstallState
    data class Failed(val message: Int) : InstallState
}

/** Explains a [PackageInstaller] failure with something the user can act on. */
internal fun installFailureMessage(status: Int): Int = when (status) {
    PackageInstaller.STATUS_FAILURE_STORAGE -> R.string.support_install_no_space
    PackageInstaller.STATUS_FAILURE_CONFLICT,
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> R.string.support_install_conflict
    else -> R.string.support_install_failed
}

/**
 * Owns the update check, download and installer hand-off, so leaving the support screen or
 * recreating the activity neither cancels a download nor loses its result.
 */
internal class UpdateModel(application: Application) : AndroidViewModel(application) {
    var update by mutableStateOf<UpdateState>(UpdateState.Idle)
        private set
    var install by mutableStateOf<InstallState>(InstallState.Idle)
        private set
    private val preferences = application.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private var checkedAtMs: Long? = null
    private var checkJob: Job? = null
    private var installJob: Job? = null

    init {
        viewModelScope.launch {
            UpdateInstallEvents.latest.collect { result ->
                // Consume each result once so a past failure does not reappear on a later attempt.
                when (result) {
                    is InstallResult.Failed -> install = InstallState.Failed(installFailureMessage(result.status))
                    InstallResult.Cancelled -> install = InstallState.Idle
                    else -> return@collect
                }
                UpdateInstallEvents.publish(null)
            }
        }
    }

    /** Drops an old answer when the screen opens; work in progress is kept. */
    fun onOpen() {
        if (checkJob?.isActive == true || installJob?.isActive == true) return
        val checkedAt = checkedAtMs
        if (checkedAt != null && SystemClock.elapsedRealtime() - checkedAt < UPDATE_STALE_MS) return
        update = UpdateState.Idle
        install = InstallState.Idle
    }

    fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || getApplication<Application>().packageManager.canRequestPackageInstalls()

    fun check(thenInstall: Boolean = false) {
        if (checkJob?.isActive == true) return
        update = UpdateState.Checking
        install = InstallState.Idle
        checkJob = viewModelScope.launch {
            try {
                val release = fetchLatestRelease()
                update = if (newerRelease(BuildConfig.VERSION_NAME, release.tag)) {
                    UpdateState.Available(release)
                } else {
                    clearDownloadedUpdates(getApplication())
                    UpdateState.UpToDate(release.tag)
                }
                checkedAtMs = SystemClock.elapsedRealtime()
                if (thenInstall) installLatest()
            } catch (e: CancellationException) {
                throw e
            } catch (_: GitHubRateLimitException) {
                update = UpdateState.RateLimited
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed", e)
                update = UpdateState.Failed
            }
        }
    }

    /**
     * Android 11 ends the app when this permission changes, and removes its screen if it was still visible
     * behind the settings panel. The request is therefore stored, so opening the app again continues it.
     */
    fun permissionRequested() {
        install = InstallState.NeedsPermission
        preferences.edit(commit = true) { putLong(KEY_REQUESTED_AT, System.currentTimeMillis()) }
    }

    fun permissionUnavailable() {
        clearPermissionRequest()
        install = InstallState.Failed(R.string.explorer_apk_settings_unavailable)
    }

    /** True when the user granted the permission a moment ago and the update still has to continue. */
    fun hasGrantedRequest(): Boolean =
        System.currentTimeMillis() - preferences.getLong(KEY_REQUESTED_AT, 0L) in 0..PERMISSION_REQUEST_MS && canInstall()

    fun continueAfterPermission() {
        val granted = hasGrantedRequest()
        clearPermissionRequest()
        if (!granted) return
        if (update is UpdateState.Available) installLatest() else check(thenInstall = true)
    }

    private fun clearPermissionRequest() {
        if (preferences.contains(KEY_REQUESTED_AT)) preferences.edit { remove(KEY_REQUESTED_AT) }
    }

    fun installLatest() {
        val release = (update as? UpdateState.Available)?.release ?: return
        val previous = installJob
        if (previous?.isActive == true) return
        val apk = release.apk
        if (apk == null) {
            install = InstallState.Failed(R.string.support_install_failed)
            return
        }
        install = InstallState.Downloading(0)
        installJob = viewModelScope.launch {
            try {
                // A cancelled download may still be leaving its last network read; both use the same file.
                previous?.join()
                install = InstallState.Downloading(0)
                val file = try {
                    downloadUpdate(getApplication(), apk) { install = InstallState.Downloading(it) }
                } catch (e: IOException) {
                    ensureActive()
                    Log.w(TAG, "Update download failed", e)
                    install = InstallState.Failed(R.string.support_download_failed)
                    return@launch
                }
                install = InstallState.Installing
                installUpdate(getApplication(), file)
            } catch (e: CancellationException) {
                install = InstallState.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Update installation failed", e)
                install = if (isActive) InstallState.Failed(R.string.support_install_failed) else InstallState.Idle
            }
        }
    }

    fun cancelDownload() {
        installJob?.cancel()
        install = InstallState.Idle
    }
}
