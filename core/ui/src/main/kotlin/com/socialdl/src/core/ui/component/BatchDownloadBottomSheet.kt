package com.socialdl.src.core.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.socialdl.src.core.model.BatchDownloadEntry
import com.socialdl.src.core.model.FormatKind
import com.socialdl.src.core.model.MediaContainer
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MediaFormatSelector
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.model.defaultFormat
import com.socialdl.src.core.model.uiKey
import com.socialdl.src.core.ui.theme.SocialDLIndicator
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant

private enum class BatchDaughterSheet { NONE, MEDIA_TYPE, QUALITY_PRESET }

internal data class BlanketPreset(
    val kind: FormatKind = FormatKind.VIDEO,
    val qualityCap: Int? = null,
    val container: String? = null, // null = Default
) {
    fun toPlaceholderFormat(): MediaFormat =
        if (kind == FormatKind.AUDIO) MediaFormat.placeholderAudio(qualityCap) else MediaFormat.placeholderVideo(qualityCap)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchDownloadBottomSheet(
    items: List<MediaItem>,
    onDismiss: () -> Unit,
    onConfirmDownload: (List<BatchDownloadEntry>) -> Unit,
    showsFormatPicker: Boolean = true,
    resolvingItemId: String? = null,
    onResolveItem: (item: MediaItem, itemKey: String, onResolved: (MediaItem) -> Unit) -> Unit = { item, _, cb -> cb(item) },
    sharingItemKey: String? = null,
    shareProgressProvider: () -> Float? = { null },
    onShareItem: ((item: MediaItem, itemKey: String) -> Unit)? = null,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
) {
    var isSheetActive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { isSheetActive = false } }

    val keyedItems = remember(items) { items.mapIndexed { i, it -> it.uiKey(fallbackIndex = i) to it } }
    val keyToItem = remember(keyedItems) { keyedItems.toMap() }
    val currentKeys = remember(keyedItems) { keyedItems.map { it.first } }
    var selectedKeys by remember(currentKeys) { mutableStateOf(currentKeys.toSet()) }
    var itemOverrides by remember(currentKeys) { mutableStateOf<Map<String, BatchDownloadEntry>>(emptyMap()) }

    var blanket by remember { mutableStateOf(BlanketPreset()) }
    var activeDaughterSheet by remember { mutableStateOf(BatchDaughterSheet.NONE) }
    var showContainerMenu by remember { mutableStateOf(false) }
    var editingItemKey by remember { mutableStateOf<String?>(null) }

    val showsBlanketToolbar = remember(items, showsFormatPicker) {
        showsFormatPicker && items.any { it.platform == Platform.YOUTUBE }
    }
    val blanketFormat = remember(blanket.kind, blanket.qualityCap) { blanket.toPlaceholderFormat() }
    val isAllSelected = selectedKeys.size == items.size && items.isNotEmpty()

    fun effectiveEntryFor(item: MediaItem, key: String): BatchDownloadEntry? {
        itemOverrides[key]?.let { return it.copy(mediaItem = item) }
        val isYouTubePicker = showsFormatPicker && item.platform == Platform.YOUTUBE
        val format = when {
            isYouTubePicker && item.isPlaceholder -> blanketFormat
            isYouTubePicker -> MediaFormatSelector.select(
                item = item,
                kind = blanket.kind,
                targetHeight = blanket.qualityCap.takeIf { blanket.kind != FormatKind.AUDIO },
                targetBitrateKbps = blanket.qualityCap.takeIf { blanket.kind == FormatKind.AUDIO },
                preferredContainer = MediaContainer.from(blanket.container),
            ) ?: item.defaultFormat()
            else -> item.defaultFormat()
        } ?: return null
        return BatchDownloadEntry(
            mediaItem = item,
            selectedFormat = format,
            container = blanket.container.takeIf { isYouTubePicker },
            customTitle = item.title,
            customAuthor = item.author,
        )
    }

    fun toggleItem(key: String) {
        selectedKeys = if (key in selectedKeys) selectedKeys - key else selectedKeys + key
    }

    fun handleConfirmBatch() {
        val entries = keyedItems.mapNotNull { (key, item) ->
            if (key in selectedKeys) effectiveEntryFor(item, key) else null
        }
        if (entries.isNotEmpty()) onConfirmDownload(entries)
    }

    fun handleRowBodyClick(item: MediaItem, key: String) {
        if (!showsFormatPicker) {
            toggleItem(key)
            return
        }
        activeDaughterSheet = BatchDaughterSheet.NONE
        showContainerMenu = false
        if (item.isPlaceholder) {
            onResolveItem(item, key) { if (isSheetActive) editingItemKey = key }
        } else {
            editingItemKey = key
        }
    }

    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp

    SocialDLModalBottomSheet(onDismiss = onDismiss, sheetState = sheetState) {
        Column(modifier = Modifier.fillMaxWidth().height(screenHeightDp * 0.8f)) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetHeader(title = "Download", subtitle = "Adjust download", titleBold = true) {
                    SheetPillButton(
                        label = "Download",
                        icon = Icons.Default.ArrowDownward,
                        iconContentDescription = "Download selected",
                        enabled = selectedKeys.isNotEmpty(),
                        onClick = ::handleConfirmBatch,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${selectedKeys.size} Selected",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = SocialDLOnSurface,
                    )
                    IconButton(onClick = { selectedKeys = if (isAllSelected) emptySet() else currentKeys.toSet() }) {
                        Icon(
                            imageVector = Icons.Default.FormatListNumbered,
                            contentDescription = if (isAllSelected) "Deselect all" else "Select all",
                            tint = if (isAllSelected) SocialDLIndicator else SocialDLOnSurfaceVariant,
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(items = keyedItems, key = { (key, _) -> key }) { (key, item) ->
                        val entry = effectiveEntryFor(item, key)
                        BatchItemRow(
                            item = item,
                            displayTitle = entry?.customTitle ?: item.title,
                            preset = entry?.selectedFormat,
                            explicitContainer = entry?.container,
                            isSelected = key in selectedKeys,
                            isResolving = resolvingItemId == key,
                            isSharing = sharingItemKey == key,
                            shareProgressProvider = shareProgressProvider,
                            onToggle = { toggleItem(key) },
                            onRowClick = { handleRowBodyClick(item, key) },
                            onShareClick = onShareItem?.let { handler -> { handler(item, key) } },
                        )
                    }
                }
            }

            if (showsBlanketToolbar) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                BatchBlanketToolbar(
                    blanket = blanket,
                    showContainerMenu = showContainerMenu,
                    onToggleContainerMenu = { showContainerMenu = it },
                    onOpenMediaType = {
                        showContainerMenu = false
                        activeDaughterSheet = BatchDaughterSheet.MEDIA_TYPE
                    },
                    onOpenQualityPreset = {
                        showContainerMenu = false
                        activeDaughterSheet = BatchDaughterSheet.QUALITY_PRESET
                    },
                    onSelectContainer = { selected ->
                        blanket = blanket.copy(container = selected)
                        showContainerMenu = false
                    },
                )
            }
        }
    }

    val editingKey = editingItemKey
    val editingItem = editingKey?.let(keyToItem::get)
    if (editingKey != null && editingItem != null) {
        val existingOverride = itemOverrides[editingKey]
        val initialEntry = existingOverride ?: effectiveEntryFor(editingItem, editingKey)
        SocialDLModalBottomSheet(onDismiss = { editingItemKey = null }) {
            FormatEditorContent(
                item = editingItem,
                initialTab = existingOverride?.selectedFormat?.kind ?: blanket.kind,
                initialFormat = initialEntry?.selectedFormat,
                initialContainer = existingOverride?.container ?: blanket.container,
                initialTitle = existingOverride?.customTitle,
                initialAuthor = existingOverride?.customAuthor,
                confirmLabel = "OK",
                confirmIcon = Icons.Default.Check,
                onDismiss = { editingItemKey = null },
                onConfirm = { format, container, title, author ->
                    itemOverrides = itemOverrides + (
                        editingKey to BatchDownloadEntry(editingItem, format, container, title, author)
                    )
                    selectedKeys = selectedKeys + editingKey
                    editingItemKey = null
                },
            )
        }
    }

    when (activeDaughterSheet) {
        BatchDaughterSheet.MEDIA_TYPE -> SocialDLModalBottomSheet(onDismiss = { activeDaughterSheet = BatchDaughterSheet.NONE }) {
            MediaTypeDaughterSheet(
                selectedKind = blanket.kind,
                onSelectKind = { kind ->
                    if (kind != blanket.kind) blanket = BlanketPreset(kind = kind)
                    activeDaughterSheet = BatchDaughterSheet.NONE
                },
            )
        }
        BatchDaughterSheet.QUALITY_PRESET -> SocialDLModalBottomSheet(onDismiss = { activeDaughterSheet = BatchDaughterSheet.NONE }) {
            QualityPresetDaughterSheet(
                blanketKind = blanket.kind,
                selectedValue = blanket.qualityCap,
                maxHeightDp = screenHeightDp * 0.55f,
                onClose = { activeDaughterSheet = BatchDaughterSheet.NONE },
                onSelectValue = { value ->
                    blanket = blanket.copy(qualityCap = value)
                    activeDaughterSheet = BatchDaughterSheet.NONE
                },
            )
        }
        BatchDaughterSheet.NONE -> Unit
    }
}
