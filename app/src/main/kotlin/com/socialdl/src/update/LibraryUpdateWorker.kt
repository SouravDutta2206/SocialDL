package com.socialdl.src.update

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.LibraryUpdateOutcome
import com.socialdl.src.core.python.updater.AppUpdateManager
import com.socialdl.src.core.python.updater.PythonLibraryUpdateManager
import com.socialdl.src.core.settings.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/** Periodic 24-hour background worker for Python library auto-updates and app release checks. */
@HiltWorker
class LibraryUpdateWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val settingsRepository: SettingsRepository,
    private val libraryUpdateManager: PythonLibraryUpdateManager,
    private val appUpdateManager: AppUpdateManager,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val settings = settingsRepository.appSettings.first()
        if (settings.anyLibraryAutoUpdateEnabled) {
            val outcomes = runCatching {
                libraryUpdateManager.runAutoUpdates(enforceCooldown = false, skipIfDownloadsActive = true)
            }.onFailure { Logger.w(TAG, "Background library auto-update failed: ${it.message}") }
                .getOrDefault(emptyList())

            val updated = outcomes.filterIsInstance<LibraryUpdateOutcome.Updated>()
            if (updated.isNotEmpty()) {
                Logger.i(TAG, "Background updated: ${updated.joinToString { "${it.library.id} -> ${it.toVersion}" }}")
            }
        }

        if (settings.checkAppUpdatesOnLaunch) {
            runCatching { appUpdateManager.checkForUpdate() }
                .onFailure { Logger.w(TAG, "Background app update check failed: ${it.message}") }
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "LibraryUpdateWorker"
        private const val WORK_NAME = "socialdl_python_library_update"
        private const val INTERVAL_HOURS = 24L

        fun sync(context: Context, enabled: Boolean) {
            val workManager = WorkManager.getInstance(context)
            if (!enabled) {
                workManager.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<LibraryUpdateWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInitialDelay(INTERVAL_HOURS, TimeUnit.HOURS)
                .build()
            workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
