package com.socialdl.src.feature.settings.ui.updates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.socialdl.src.core.model.LibraryRuntimeState
import com.socialdl.src.core.model.LibrarySourceConfig
import com.socialdl.src.core.model.PythonLibraryId
import com.socialdl.src.core.ui.component.SocialDLModalBottomSheet
import com.socialdl.src.core.ui.component.rememberToastState
import com.socialdl.src.core.ui.theme.SocialDLAccent
import com.socialdl.src.core.ui.theme.SocialDLButton
import com.socialdl.src.core.ui.theme.SocialDLCard
import com.socialdl.src.core.ui.theme.SocialDLError
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerLow
import com.socialdl.src.feature.settings.UpdatesViewModel
import com.socialdl.src.feature.settings.ui.components.SettingsActionRow
import com.socialdl.src.feature.settings.ui.components.SettingsGroupCard
import com.socialdl.src.feature.settings.ui.components.SettingsScreenScaffold
import com.socialdl.src.feature.settings.ui.components.SettingsSectionLabel
import com.socialdl.src.feature.settings.ui.components.SettingsToggleRow
import kotlinx.coroutines.launch

/** Dedicated update screen for a single Python library. */
@Composable
fun LibraryUpdateScreen(
    library: PythonLibraryId,
    onNavigateBack: () -> Unit,
    viewModel: UpdatesViewModel,
    modifier: Modifier = Modifier,
) {
    val states by viewModel.libraryStates.collectAsStateWithLifecycle()
    val state = states[library] ?: LibraryRuntimeState(
        library = library,
        activeVersion = "",
        sourceConfig = LibrarySourceConfig(channel = library.defaultChannel),
    )
    var toastMessage by rememberToastState(viewModel.messages)
    var showCustomForkSheet by remember { mutableStateOf(false) }

    val visualState = when {
        state.isUpdating -> UpdateBannerVisualState.CHECKING
        state.lastError != null -> UpdateBannerVisualState.ERROR
        else -> UpdateBannerVisualState.UP_TO_DATE
    }

    val customForkSubtitle = if (state.sourceConfig.isCustom) {
        val refSuffix = state.sourceConfig.customRef?.let { " ($it)" }.orEmpty()
        "${state.sourceConfig.customRepoUrl.orEmpty()}$refSuffix"
    } else {
        "Update from your own ${library.displayName} release repositories"
    }

    SettingsScreenScaffold(
        title = library.displayName,
        onNavigateBack = onNavigateBack,
        toast = toastMessage,
        onDismissToast = { toastMessage = null },
        modifier = modifier,
    ) {
        item {
            UpdateStatusBannerCard(
                versionTitle = state.activeVersion,
                channelLine = state.activeChannelLabel,
                checkedLine = if (state.isUpdating) "Updating & hot-reloading…" else formatLastChecked(state.sourceConfig.lastCheckedAt),
                visualState = visualState,
                buttonLabel = if (state.isUpdating) "Checking" else "Check now",
                buttonEnabled = !state.isUpdating,
                onButtonClick = { viewModel.checkLibraryNow(library) },
            )
        }

        state.lastError?.let { error ->
            item { UpdateErrorCard(message = error) }
        }

        state.lastNotice?.let { notice ->
            item {
                Surface(shape = RoundedCornerShape(14.dp), color = SocialDLCard) {
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = SocialDLOnSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                    )
                }
            }
        }

        item {
            SettingsSectionLabel(text = "Update channel")
            UpdateChannelSegmentedControl(
                channels = library.supportedChannels,
                selected = if (state.sourceConfig.isCustom) null else state.sourceConfig.channel,
                enabled = !state.isUpdating,
                onSelect = { viewModel.selectLibraryChannel(library, it) },
            )
        }

        item {
            SettingsGroupCard {
                SettingsActionRow(
                    icon = Icons.Default.FolderOpen,
                    title = "Custom fork",
                    subtitle = customForkSubtitle,
                    onClick = if (!state.isUpdating) ({ showCustomForkSheet = true }) else null,
                )
            }
        }

        item {
            SettingsSectionLabel(text = "Settings")
            SettingsGroupCard {
                SettingsToggleRow(
                    title = "Auto-update ${library.displayName}",
                    description = "It's recommended to keep this enabled as ${library.displayName} needs to be updated pretty often to stay working! The data is extracted from ${library.displayName}'s ${library.repoDisplayHost} Repository.",
                    checked = state.sourceConfig.autoUpdateEnabled,
                    onCheckedChange = { viewModel.setLibraryAutoUpdate(library, it) },
                )
            }
        }
    }

    if (showCustomForkSheet) {
        CustomForkBottomSheet(
            library = library,
            initialUrl = state.sourceConfig.customRepoUrl.orEmpty(),
            initialRef = state.sourceConfig.customRef.orEmpty(),
            onDismiss = { showCustomForkSheet = false },
            onApply = { url, ref -> viewModel.applyCustomFork(library, url, ref) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomForkBottomSheet(
    library: PythonLibraryId,
    initialUrl: String,
    initialRef: String,
    onDismiss: () -> Unit,
    onApply: suspend (url: String, ref: String?) -> String?,
) {
    val scope = rememberCoroutineScope()
    var repoUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var refText by remember(initialRef) { mutableStateOf(initialRef) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = SocialDLSurfaceContainerLow,
        unfocusedContainerColor = SocialDLSurfaceContainerLow,
        focusedBorderColor = SocialDLAccent,
        unfocusedBorderColor = SocialDLOnSurfaceVariant.copy(alpha = 0.3f),
        focusedTextColor = SocialDLOnSurface,
        unfocusedTextColor = SocialDLOnSurface,
    )

    SocialDLModalBottomSheet(onDismiss = { if (!isSubmitting) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Custom ${library.displayName} repository",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                color = SocialDLOnSurface,
            )
            Text(
                text = if (library.requiresWheel) {
                    "Enter a GitHub or Codeberg repository URL. ${library.displayName} requires a published release with a pure-Python .whl asset."
                } else {
                    "Enter a GitHub or Codeberg repository URL (or owner/repo). Releases are preferred; otherwise the branch archive is used directly."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SocialDLOnSurfaceVariant,
            )

            OutlinedTextField(
                value = repoUrl,
                onValueChange = { repoUrl = it; errorMessage = null },
                enabled = !isSubmitting,
                singleLine = true,
                label = { Text("Repository URL") },
                placeholder = {
                    val host = if (library == PythonLibraryId.GALLERY_DL) "codeberg.org" else "github.com"
                    Text("https://$host/owner/${library.id}")
                },
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = refText,
                onValueChange = { refText = it; errorMessage = null },
                enabled = !isSubmitting,
                singleLine = true,
                label = { Text(if (library.requiresWheel) "Release tag (optional)" else "Branch or tag (optional)") },
                placeholder = { Text(if (library.requiresWheel) "Leave blank for latest release" else "e.g. main, master, v1.2.3") },
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )

            errorMessage?.let { error ->
                Text(text = error, style = MaterialTheme.typography.bodySmall, color = SocialDLError)
            }

            Text(
                text = "Only use repositories you trust — downloaded Python code runs inside the app.",
                style = MaterialTheme.typography.bodySmall,
                color = SocialDLOnSurfaceVariant.copy(alpha = 0.8f),
            )

            Spacer(modifier = Modifier.height(4.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(enabled = !isSubmitting, onClick = onDismiss) {
                    Text("Cancel", color = SocialDLOnSurfaceVariant)
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    enabled = !isSubmitting && repoUrl.isNotBlank(),
                    onClick = {
                        scope.launch {
                            isSubmitting = true
                            errorMessage = null
                            val error = onApply(repoUrl, refText.ifBlank { null })
                            isSubmitting = false
                            if (error == null) onDismiss() else errorMessage = error
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SocialDLButton,
                        contentColor = SocialDLOnSurface,
                    ),
                ) {
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = SocialDLOnSurface,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Applying…")
                    } else {
                        Text("Apply & Update")
                    }
                }
            }
        }
    }
}
