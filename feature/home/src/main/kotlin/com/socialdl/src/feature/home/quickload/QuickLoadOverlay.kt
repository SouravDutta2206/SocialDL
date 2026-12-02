package com.socialdl.src.feature.home.quickload

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.common.util.buildMediaShareChooserIntent
import com.socialdl.src.core.cookies.cookieCaptureConfig
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.ui.component.BatchDownloadBottomSheet
import com.socialdl.src.core.ui.component.FormatBottomSheet
import com.socialdl.src.core.ui.component.SheetHeader
import com.socialdl.src.core.ui.component.SocialDLModalBottomSheet
import com.socialdl.src.core.ui.theme.SocialDLAccentButton
import com.socialdl.src.core.ui.theme.SocialDLIndicator
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant
import com.socialdl.src.feature.home.rememberDownloadPermissionGate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickLoadOverlay(
    requestId: Long,
    sharedUrl: String?,
    onClose: () -> Unit,
    onOpenInFullApp: (String) -> Unit,
    viewModel: QuickLoadViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val currentOnClose by rememberUpdatedState(onClose)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val resolvingItemId by viewModel.resolvingItemId.collectAsStateWithLifecycle()
    val sharingItemKey by viewModel.sharingItemKey.collectAsStateWithLifecycle()
    val shareProgressState = viewModel.shareProgress.collectAsStateWithLifecycle()
    val saveQuickSharedMedia by viewModel.saveQuickSharedMedia.collectAsStateWithLifecycle()

    val shareLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onShareChooserClosed()
    }
    val requestDownloadPermissions = rememberDownloadPermissionGate(
        onStorageDenied = {
            Toast.makeText(context, "Storage permission is required to save downloads", Toast.LENGTH_SHORT).show()
        }
    )

    LaunchedEffect(requestId, sharedUrl) { viewModel.loadRequest(requestId, sharedUrl) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is QuickLoadEvent.ShowToast -> Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                is QuickLoadEvent.ShowToastAndClose -> {
                    Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                    currentOnClose()
                }
                is QuickLoadEvent.LaunchShareChooser -> {
                    val p = event.payload
                    try {
                        shareLauncher.launch(buildMediaShareChooserIntent(p.shareUri, p.mimeType, p.title))
                    } catch (e: Exception) {
                        viewModel.onShareChooserClosed()
                        Logger.e("QuickLoadOverlay", "Failed to open share chooser", e)
                        Toast.makeText(context, "No app available to share this file", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    when (val mode = uiState.mode) {
        is QuickLoadSheetMode.Loading -> QuickLoadLoadingSheet(mode.platform, onClose)

        is QuickLoadSheetMode.FormatPicker -> FormatBottomSheet(
            item = mode.item,
            onDismiss = onClose,
            onConfirmDownload = { format, container, title, author ->
                requestDownloadPermissions {
                    viewModel.enqueueSingleDownload(mode.item, format, container, title, author)
                }
            },
        )

        is QuickLoadSheetMode.Batch -> BatchDownloadBottomSheet(
            items = mode.items,
            showsFormatPicker = mode.showsFormatPicker,
            resolvingItemId = resolvingItemId,
            onResolveItem = viewModel::resolveItemFormats,
            sharingItemKey = sharingItemKey,
            shareProgressProvider = { shareProgressState.value },
            onShareItem = if (mode.enableRowShare) {
                { item, key ->
                    if (saveQuickSharedMedia) requestDownloadPermissions { viewModel.shareItem(item, key) }
                    else viewModel.shareItem(item, key)
                }
            } else null,
            onDismiss = onClose,
            onConfirmDownload = { entries ->
                requestDownloadPermissions { viewModel.enqueueBatchDownload(entries) }
            },
        )

        is QuickLoadSheetMode.Error -> QuickLoadErrorSheet(
            message = mode.message,
            authWallPlatform = mode.authWallPlatform,
            canRetry = mode.canRetry,
            canOpenInApp = uiState.sourceUrl.isNotBlank(),
            onRetry = viewModel::retry,
            onOpenInApp = { onOpenInFullApp(uiState.sourceUrl) },
            onDismiss = onClose,
        )

        QuickLoadSheetMode.Dismissing -> Unit
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickLoadLoadingSheet(platform: Platform?, onDismiss: () -> Unit) {
    SocialDLModalBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp, color = SocialDLIndicator)
            Text(
                text = platform?.let { "Loading from ${it.displayName}..." } ?: "Fetching media details...",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = SocialDLOnSurface,
            )
            Text(
                text = "Resolving downloadable media",
                style = MaterialTheme.typography.bodySmall,
                color = SocialDLOnSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickLoadErrorSheet(
    message: String,
    authWallPlatform: Platform?,
    canRetry: Boolean,
    canOpenInApp: Boolean,
    onRetry: () -> Unit,
    onOpenInApp: () -> Unit,
    onDismiss: () -> Unit,
) {
    val authExplanation = remember(authWallPlatform) {
        authWallPlatform?.let { runCatching { cookieCaptureConfig(it).authWallExplanation }.getOrNull() }
    }
    val buttonShape = RoundedCornerShape(12.dp)

    SocialDLModalBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SheetHeader(
                title = authWallPlatform?.let { "${it.displayName} sign-in required" } ?: "Couldn't load media",
                subtitle = "Quick Load",
                titleBold = true,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = SocialDLOnSurfaceVariant)
                }
            }

            Text(
                text = authExplanation ?: message,
                style = MaterialTheme.typography.bodyMedium,
                color = SocialDLOnSurfaceVariant,
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val primaryAction: Pair<String, () -> Unit>? = when {
                    authWallPlatform != null && canOpenInApp -> "Sign in in SocialDL" to onOpenInApp
                    canRetry -> "Retry" to onRetry
                    else -> null
                }
                val secondaryAction: Pair<String, () -> Unit>? = when {
                    authWallPlatform != null && canOpenInApp -> null
                    canOpenInApp -> "Open in SocialDL" to onOpenInApp
                    primaryAction == null -> "Close" to onDismiss
                    else -> null
                }

                primaryAction?.let { (label, onClick) ->
                    Button(
                        onClick = onClick,
                        shape = buttonShape,
                        colors = ButtonDefaults.buttonColors(containerColor = SocialDLAccentButton, contentColor = Color.White),
                        modifier = Modifier.weight(1f),
                    ) { Text(label) }
                }
                secondaryAction?.let { (label, onClick) ->
                    OutlinedButton(onClick = onClick, shape = buttonShape, modifier = Modifier.weight(1f)) {
                        Text(label, color = SocialDLOnSurface)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
