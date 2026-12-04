package com.socialdl.src.core.python.updater

import android.content.Context
import android.os.Build
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.AppReleaseInfo
import com.socialdl.src.core.model.AppUpdateState
import com.socialdl.src.core.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles checking for SocialDL GitHub APK releases and downloading the matching ABI APK
 * into `cacheDir/apk_updates/` for installation via `FileProvider`.
 */
@Singleton
class AppUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val httpClient: OkHttpClient,
    private val settingsRepository: SettingsRepository,
    private val resolver: ForgeReleaseResolver,
    private val activeDownloadsGuard: ActiveDownloadsGuard,
) {
    private val tag = "AppUpdateManager"
    private val apkCacheDir = File(context.cacheDir, APK_UPDATES_DIR)
    private val checkMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(
        AppUpdateState(currentVersion = installedVersionName(), abi = primaryAbi())
    )
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    init {
        scope.launch {
            settingsRepository.appSettings.collect { settings ->
                _state.update {
                    it.copy(
                        checkOnLaunchEnabled = settings.checkAppUpdatesOnLaunch,
                        lastCheckedAt = settings.lastAppUpdateCheckAt,
                    )
                }
            }
        }
    }

    /** Runs on app launch if enabled, 12h cooldown elapsed, and no downloads are active/queued. */
    suspend fun checkOnLaunchIfEligible(): AppReleaseInfo? {
        val settings = settingsRepository.appSettings.first()
        if (!settings.checkAppUpdatesOnLaunch) return null
        if (UpdateUtils.isLaunchCooldownActive(settings.lastAppUpdateCheckAt)) {
            Logger.d(tag, "Skipping launch app update check: cooldown active")
            return null
        }
        if (activeDownloadsGuard.hasActiveDownloads()) return null
        return checkForUpdate().getOrNull()
    }

    suspend fun checkForUpdate(): Result<AppReleaseInfo?> = checkMutex.withLock {
        withContext(Dispatchers.IO) {
            val version = installedVersionName()
            val abi = primaryAbi()
            _state.update { it.copy(currentVersion = version, abi = abi, isChecking = true, lastError = null) }

            resolver.resolveAppUpdate(version, abi).fold(
                onSuccess = { release ->
                    val checkedAt = System.currentTimeMillis()
                    settingsRepository.setLastAppUpdateCheckAt(checkedAt)
                    _state.update {
                        it.copy(isChecking = false, lastCheckedAt = checkedAt, availableRelease = release, lastError = null)
                    }
                    Result.success(release)
                },
                onFailure = { error ->
                    Logger.w(tag, "App update check failed: ${error.message}")
                    _state.update {
                        it.copy(isChecking = false, lastError = error.message ?: "Could not check for app updates")
                    }
                    Result.failure(error)
                },
            )
        }
    }

    /** Downloads the release APK into `cacheDir/apk_updates/` and verifies SHA-256 when provided. */
    suspend fun downloadReleaseApk(release: AppReleaseInfo): Result<File> = withContext(Dispatchers.IO) {
        val url = release.apkDownloadUrl
            ?: return@withContext Result.failure(IllegalStateException("No matching APK asset found for ${_state.value.abi}"))
        val fileName = UpdateUtils.sanitizeFileName(release.apkAssetName ?: "SocialDL-${release.version}.apk", maxLength = 120)

        _state.update { it.copy(isDownloading = true, downloadProgress = 0f, lastError = null) }
        apkCacheDir.mkdirs()
        apkCacheDir.listFiles().orEmpty().filter { it.name != fileName }.forEach { it.delete() }

        val targetFile = File(apkCacheDir, fileName)
        val tempFile = File(apkCacheDir, "$fileName.part")

        try {
            if (isValidCachedApk(targetFile, release)) {
                _state.update { it.copy(isDownloading = false, downloadProgress = 1f) }
                return@withContext Result.success(targetFile)
            }

            UpdateUtils.downloadToFile(
                httpClient = httpClient,
                url = url,
                destFile = tempFile,
                expectedBytes = release.apkSizeBytes,
                onProgress = { progress -> _state.update { it.copy(downloadProgress = progress) } },
            )

            release.expectedSha256?.let { expected ->
                require(UpdateUtils.sha256Hex(tempFile).equals(expected, ignoreCase = true)) {
                    "Downloaded APK checksum verification failed"
                }
            }

            targetFile.delete()
            check(tempFile.renameTo(targetFile)) { "Could not save downloaded APK" }
            _state.update { it.copy(isDownloading = false, downloadProgress = 1f) }
            Result.success(targetFile)
        } catch (e: CancellationException) {
            tempFile.delete()
            _state.update { it.copy(isDownloading = false, downloadProgress = 0f) }
            throw e
        } catch (e: Exception) {
            tempFile.delete()
            Logger.e(tag, "APK download failed", e)
            _state.update {
                it.copy(isDownloading = false, downloadProgress = 0f, lastError = e.message ?: "APK download failed")
            }
            Result.failure(e)
        }
    }

    private fun isValidCachedApk(file: File, release: AppReleaseInfo): Boolean =
        file.isFile &&
            (release.apkSizeBytes <= 0L || file.length() == release.apkSizeBytes) &&
            (release.expectedSha256 == null || UpdateUtils.sha256Hex(file).equals(release.expectedSha256, ignoreCase = true))

    private fun installedVersionName(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: "1.0.0"

    private fun primaryAbi(): String =
        Build.SUPPORTED_ABIS.firstOrNull()?.takeIf { it.isNotBlank() } ?: "arm64-v8a"

    companion object {
        const val APK_UPDATES_DIR = "apk_updates"
    }
}
