package com.socialdl.src.feature.settings.ui.updates

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.socialdl.src.core.ui.component.rememberToastState
import com.socialdl.src.feature.settings.UpdatesViewModel
import com.socialdl.src.feature.settings.ui.components.SettingsGroupCard
import com.socialdl.src.feature.settings.ui.components.SettingsScreenScaffold
import com.socialdl.src.feature.settings.ui.components.SettingsSectionLabel
import com.socialdl.src.feature.settings.ui.components.SettingsToggleRow
import java.io.File

/** Dedicated App update screen (status banner and check-on-launch toggle). */
@Composable
fun AppUpdateScreen(
    onNavigateBack: () -> Unit,
    viewModel: UpdatesViewModel,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val state by viewModel.appUpdateState.collectAsStateWithLifecycle()
    var toastMessage by rememberToastState(viewModel.messages)

    val available = state.availableRelease
    val visualState = when {
        state.isChecking || state.isDownloading -> UpdateBannerVisualState.CHECKING
        state.lastError != null -> UpdateBannerVisualState.ERROR
        available != null -> UpdateBannerVisualState.UPDATE_AVAILABLE
        else -> UpdateBannerVisualState.UP_TO_DATE
    }

    SettingsScreenScaffold(
        title = "App",
        onNavigateBack = onNavigateBack,
        toast = toastMessage,
        onDismissToast = { toastMessage = null },
        modifier = modifier,
    ) {
        item {
            UpdateStatusBannerCard(
                versionTitle = when {
                    state.isDownloading -> "Downloading v${available?.version.orEmpty()}"
                    available != null -> "v${available.version} available"
                    else -> state.currentVersion
                },
                channelLine = "${state.abi} · GitHub",
                checkedLine = when {
                    state.isChecking -> "Checking GitHub Releases…"
                    state.isDownloading -> "${(state.downloadProgress * 100).toInt()}% downloaded"
                    else -> formatLastChecked(state.lastCheckedAt)
                },
                visualState = visualState,
                buttonLabel = when {
                    state.isChecking -> "Checking"
                    state.isDownloading -> "Downloading"
                    available != null -> "Update"
                    else -> "Check now"
                },
                buttonEnabled = !state.isChecking && !state.isDownloading,
                progress = if (state.isDownloading) state.downloadProgress else null,
                onButtonClick = {
                    when {
                        available == null -> viewModel.checkAppNow()
                        available.apkDownloadUrl != null -> viewModel.downloadAppUpdate(available) { apkFile ->
                            launchApkInstaller(context, apkFile) { viewModel.showMessage(it, isError = true) }
                        }
                        else -> runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(available.releaseHtmlUrl)))
                        }.onFailure { viewModel.showMessage("No browser app available", isError = true) }
                    }
                },
            )
        }

        state.lastError?.let { error ->
            item { UpdateErrorCard(message = error) }
        }

        item {
            SettingsSectionLabel(text = "Settings")
            SettingsGroupCard {
                SettingsToggleRow(
                    title = "Check for updates",
                    description = "Announce new versions of the app when it is opened. The data is extracted from the official GitHub Repository.",
                    checked = state.checkOnLaunchEnabled,
                    onCheckedChange = viewModel::setCheckAppUpdatesOnLaunch,
                )
            }
        }
    }
}

private fun launchApkInstaller(context: Context, apkFile: File, onError: (String) -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            onError("Allow installing unknown apps for SocialDL, then tap Update again")
        }.onFailure {
            onError("Enable install-unknown-apps permission in system settings")
        }
        return
    }

    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure { error ->
        onError(error.message ?: "Unable to launch package installer")
    }
}
