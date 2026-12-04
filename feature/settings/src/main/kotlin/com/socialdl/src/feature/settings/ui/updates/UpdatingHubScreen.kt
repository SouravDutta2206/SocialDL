package com.socialdl.src.feature.settings.ui.updates

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Update
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.socialdl.src.core.model.PythonLibraryId
import com.socialdl.src.core.ui.component.rememberToastState
import com.socialdl.src.feature.settings.UpdatesViewModel
import com.socialdl.src.feature.settings.ui.components.SettingsCardDivider
import com.socialdl.src.feature.settings.ui.components.SettingsCategoryRow
import com.socialdl.src.feature.settings.ui.components.SettingsGroupCard
import com.socialdl.src.feature.settings.ui.components.SettingsScreenScaffold
import com.socialdl.src.feature.settings.ui.components.SettingsSectionLabel

/** Hub screen listing every updatable Python library and the App itself. */
@Composable
fun UpdatingHubScreen(
    onNavigateBack: () -> Unit,
    onOpenLibrary: (PythonLibraryId) -> Unit,
    onOpenAppUpdate: () -> Unit,
    viewModel: UpdatesViewModel,
    modifier: Modifier = Modifier,
) {
    val libraryStates by viewModel.libraryStates.collectAsStateWithLifecycle()
    val appState by viewModel.appUpdateState.collectAsStateWithLifecycle()
    var toastMessage by rememberToastState(viewModel.messages)

    SettingsScreenScaffold(
        title = "Updating",
        onNavigateBack = onNavigateBack,
        toast = toastMessage,
        onDismissToast = { toastMessage = null },
        modifier = modifier,
    ) {
        item {
            SettingsSectionLabel(text = "Updating")
            SettingsGroupCard {
                PythonLibraryId.entries.forEach { library ->
                    val state = libraryStates[library]
                    val subtitle = if (state != null) {
                        val prefix = if (state.isUpdating) "Updating… · " else ""
                        "$prefix${state.activeVersion} (${state.activeChannelLabel})"
                    } else {
                        library.defaultChannel.displayName
                    }

                    SettingsCategoryRow(
                        icon = Icons.Default.Update,
                        title = library.displayName,
                        subtitle = subtitle,
                        onClick = { onOpenLibrary(library) },
                    )
                    SettingsCardDivider()
                }

                val availableSuffix = appState.availableRelease?.let { " · v${it.version} available" }.orEmpty()
                SettingsCategoryRow(
                    icon = Icons.Default.SystemUpdate,
                    title = "App",
                    subtitle = "${appState.currentVersion} (${appState.abi})$availableSuffix",
                    onClick = onOpenAppUpdate,
                )
            }
        }
    }
}
