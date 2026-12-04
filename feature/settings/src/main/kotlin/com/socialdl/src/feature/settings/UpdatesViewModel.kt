package com.socialdl.src.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.socialdl.src.core.common.util.UiMessage
import com.socialdl.src.core.common.util.UiMessageBus
import com.socialdl.src.core.model.AppReleaseInfo
import com.socialdl.src.core.model.AppUpdateState
import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.model.LibraryRuntimeState
import com.socialdl.src.core.model.LibraryUpdateOutcome
import com.socialdl.src.core.model.PythonLibraryId
import com.socialdl.src.core.python.updater.AppUpdateManager
import com.socialdl.src.core.python.updater.LibraryUpdateWorkScheduler
import com.socialdl.src.core.python.updater.PythonLibraryUpdateManager
import com.socialdl.src.core.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class UpdatesViewModel @Inject constructor(
    private val libraryUpdateManager: PythonLibraryUpdateManager,
    private val appUpdateManager: AppUpdateManager,
    private val workScheduler: LibraryUpdateWorkScheduler,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val messageBus = UiMessageBus()
    val messages: SharedFlow<UiMessage> = messageBus.events
    val libraryStates: StateFlow<Map<PythonLibraryId, LibraryRuntimeState>> = libraryUpdateManager.libraryStates
    val appUpdateState: StateFlow<AppUpdateState> = appUpdateManager.state

    init {
        viewModelScope.launch { libraryUpdateManager.refreshStates() }
    }

    fun checkLibraryNow(library: PythonLibraryId) {
        viewModelScope.launch {
            postLibraryOutcome(libraryUpdateManager.updateLibrary(library, respectQuarantine = false, checkCoupledEjs = true))
        }
    }

    fun selectLibraryChannel(library: PythonLibraryId, channel: LibraryChannel) {
        viewModelScope.launch {
            postLibraryOutcome(libraryUpdateManager.selectChannel(library, channel))
        }
    }

    suspend fun applyCustomFork(library: PythonLibraryId, repoUrl: String, ref: String?): String? {
        val outcome = libraryUpdateManager.applyCustomFork(library, repoUrl, ref)
        if (outcome is LibraryUpdateOutcome.Failed) return outcome.message
        postLibraryOutcome(outcome)
        return null
    }

    fun setLibraryAutoUpdate(library: PythonLibraryId, enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateLibrarySource(library) { it.copy(autoUpdateEnabled = enabled) }
            syncWorkSchedule()
        }
    }

    fun checkAppNow() {
        viewModelScope.launch {
            appUpdateManager.checkForUpdate().fold(
                onSuccess = { release ->
                    messageBus.post(if (release != null) "Update available: v${release.version}" else "App is up to date")
                },
                onFailure = { error ->
                    messageBus.post(error.message ?: "Couldn't check for app updates", isError = true)
                },
            )
        }
    }

    fun setCheckAppUpdatesOnLaunch(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setCheckAppUpdatesOnLaunch(enabled)
            syncWorkSchedule()
        }
    }

    fun downloadAppUpdate(release: AppReleaseInfo, onApkReady: (File) -> Unit) {
        viewModelScope.launch {
            appUpdateManager.downloadReleaseApk(release).fold(
                onSuccess = onApkReady,
                onFailure = { error -> messageBus.post(error.message ?: "APK download failed", isError = true) },
            )
        }
    }

    fun showMessage(message: String, isError: Boolean = false) {
        messageBus.post(message, isError)
    }

    private suspend fun syncWorkSchedule() {
        val settings = settingsRepository.appSettings.first()
        workScheduler.sync(settings.anyLibraryAutoUpdateEnabled || settings.checkAppUpdatesOnLaunch)
    }

    private fun postLibraryOutcome(outcome: LibraryUpdateOutcome) {
        when (outcome) {
            is LibraryUpdateOutcome.Updated ->
                messageBus.post("Updated ${outcome.library.displayName} to ${outcome.toVersion}")
            is LibraryUpdateOutcome.NoChange ->
                messageBus.post(outcome.message)
            is LibraryUpdateOutcome.Failed ->
                messageBus.post(outcome.message, isError = true)
        }
    }
}
