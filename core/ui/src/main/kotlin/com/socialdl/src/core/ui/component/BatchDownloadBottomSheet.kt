package com.socialdl.src.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Hd
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.socialdl.src.core.common.util.toTimeString
import com.socialdl.src.core.model.BatchDownloadEntry
import com.socialdl.src.core.model.FormatKind
import com.socialdl.src.core.model.MediaContainer
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.model.defaultFormat
import com.socialdl.src.core.model.uiKey
import com.socialdl.src.core.ui.theme.SocialDLBadgeBlue
import com.socialdl.src.core.ui.theme.SocialDLIndicator
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceDim
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerHigh
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerLow
import com.socialdl.src.core.ui.theme.SocialDLSurfaceVariant

private data class BatchItemOverride(
    val selectedFormat: MediaFormat,
    val container: String,
    val customTitle: String,
    val customAuthor: String,
)

private enum class BatchDaughterSheet {
    NONE,
    MEDIA_TYPE,
    QUALITY_PRESET,
}

private val VIDEO_QUALITY_PRESETS: List<Int?> = listOf(
    null, 2160, 1440, 1080, 720, 480, 360, 240
)

private val AUDIO_BITRATE_PRESETS: List<Int?> = listOf(
    null, 192, 160, 128, 96, 64
)

/**
 * Batch download modal sheet ("Download all"):
 * - Fixed 80% screen height with pinned "Download / Adjust download" header and top-only
 *   "Download" pill button.
 * - Left checkboxes toggle inclusion; tapping anywhere on a row opens the per-item preset
 *   editor (with an "OK" button that saves overrides back to the list and auto-checks the item).
 * - Right icon reflects the row's selected format kind (video / audio / image).
 * - YouTube batches with unresolved placeholders show a static 3-icon bottom toolbar
 *   (Media Type, HD Quality Cap, .EXT Container) with lower-height daughter pickers.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchDownloadBottomSheet(
    items: List<MediaItem>,
    onDismiss: () -> Unit,
    onConfirmDownload: (List<BatchDownloadEntry>) -> Unit,
    showsFormatPicker: Boolean = true,
    resolvingItemId: String? = null,
    onResolveItem: (item: MediaItem, itemKey: String, onResolved: (MediaItem) -> Unit) -> Unit = { item, _, cb -> cb(item) },
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
) {
    // Track whether the sheet is still composed so a late async resolve callback
    // cannot reopen the editor after dismissal.
    var isSheetActive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        onDispose { isSheetActive = false }
    }

    // Default selection: all items selected, keyed by the shared uiKey formula.
    // Preserved across in-place item resolutions (e.g. placeholder -> resolved) where
    // the set of keys stays identical.
    val currentKeys = remember(items) {
        items.mapIndexed { index, it -> it.uiKey(fallbackIndex = index) }
    }
    var selectedKeys by remember(currentKeys) {
        mutableStateOf(currentKeys.toSet())
    }
    var itemOverrides by remember(currentKeys) {
        mutableStateOf<Map<String, BatchItemOverride>>(emptyMap())
    }

    // Blanket controls (apply to untouched YouTube placeholder items only).
    var blanketKind by remember { mutableStateOf(FormatKind.VIDEO) }
    var blanketVideoHeight by remember { mutableStateOf<Int?>(null) }
    var blanketAudioBitrate by remember { mutableStateOf<Int?>(null) }
    var blanketContainer by remember { mutableStateOf<String?>(null) } // null = Default

    var activeDaughterSheet by remember { mutableStateOf(BatchDaughterSheet.NONE) }
    var showContainerMenu by remember { mutableStateOf(false) }
    var editingItemKey by remember { mutableStateOf<String?>(null) }

    val hasYouTubePlaceholders = remember(items, showsFormatPicker) {
        showsFormatPicker && items.any { it.platform == Platform.YOUTUBE && it.isPlaceholder }
    }

    val isAllSelected = selectedKeys.size == items.size && items.isNotEmpty()

    fun blanketPlaceholderFormat(): MediaFormat = when (blanketKind) {
        FormatKind.AUDIO -> MediaFormat.placeholderAudio(blanketAudioBitrate)
        else -> MediaFormat.placeholderVideo(blanketVideoHeight)
    }

    /**
     * Resolves the effective display/enqueue state for a single row:
     * 1. Explicit per-item override saved via OK in the batch editor.
     * 2. Already-resolved item (from Home or resolved inside the batch sheet).
     * 3. Untouched placeholder -> current blanket media type + quality cap + container.
     */
    fun effectiveEntryFor(item: MediaItem, key: String): BatchDownloadEntry? {
        val override = itemOverrides[key]
        if (override != null) {
            return BatchDownloadEntry(
                mediaItem = item,
                selectedFormat = override.selectedFormat,
                container = override.container,
                customTitle = override.customTitle,
                customAuthor = override.customAuthor,
            )
        }
        if (!item.isPlaceholder) {
            val fmt = item.defaultFormat() ?: return null
            return BatchDownloadEntry(
                mediaItem = item,
                selectedFormat = fmt,
                container = null,
                customTitle = item.title,
                customAuthor = item.author,
            )
        }
        val placeholderFormat = blanketPlaceholderFormat()
        return BatchDownloadEntry(
            mediaItem = item,
            selectedFormat = placeholderFormat,
            container = blanketContainer,
            customTitle = item.title,
            customAuthor = item.author,
        )
    }

    fun toggleItem(key: String) {
        selectedKeys = if (selectedKeys.contains(key)) {
            selectedKeys - key
        } else {
            selectedKeys + key
        }
    }

    fun toggleSelectAll() {
        selectedKeys = if (isAllSelected) emptySet() else currentKeys.toSet()
    }

    fun handleConfirmBatch() {
        val entries = items.mapIndexedNotNull { index, item ->
            val key = item.uiKey(fallbackIndex = index)
            if (selectedKeys.contains(key)) {
                effectiveEntryFor(item, key)
            } else {
                null
            }
        }
        if (entries.isNotEmpty()) {
            onConfirmDownload(entries)
        }
    }

    fun handleRowBodyClick(item: MediaItem, key: String) {
        if (!showsFormatPicker) {
            toggleItem(key)
            return
        }
        activeDaughterSheet = BatchDaughterSheet.NONE
        showContainerMenu = false
        if (item.isPlaceholder) {
            onResolveItem(item, key) { _ ->
                if (isSheetActive) {
                    editingItemKey = key
                }
            }
        } else {
            editingItemKey = key
        }
    }

    val editingItem: MediaItem? = editingItemKey?.let { key ->
        items.mapIndexedNotNull { index, item ->
            if (item.uiKey(fallbackIndex = index) == key) item else null
        }.firstOrNull()
    }

    val screenHeightDp = LocalConfiguration.current.screenHeightDp.dp
    val batchSheetHeight = screenHeightDp * 0.8f

    // Main 80%-height batch sheet stays open in the background while any daughter
    // sheet (Media Type, HD Quality Preset, or Per-Item Preset Editor) opens on top
    // in its own ModalBottomSheet window with independent drag-to-dismiss state.
    SocialDLModalBottomSheet(
        onDismiss = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(batchSheetHeight)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header: "Download / Adjust download" and top-only "Download" pill button
                SheetHeader(
                    title = "Download",
                    subtitle = "Adjust download",
                    titleBold = true
                ) {
                    SheetPillButton(
                        label = "Download",
                        icon = Icons.Default.ArrowDownward,
                        iconContentDescription = "Download selected",
                        enabled = selectedKeys.isNotEmpty(),
                        onClick = ::handleConfirmBatch
                    )
                }

                // Sub-header: "X Selected" count and Select/Deselect All only
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${selectedKeys.size} Selected",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = SocialDLOnSurface
                    )

                    IconButton(onClick = ::toggleSelectAll) {
                        Icon(
                            imageVector = Icons.Default.FormatListNumbered,
                            contentDescription = if (isAllSelected) "Deselect all" else "Select all",
                            tint = if (isAllSelected) SocialDLIndicator else SocialDLOnSurfaceVariant
                        )
                    }
                }

                // Scrollable List of Media Items
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(
                        items = items,
                        key = { index, item -> item.uiKey(fallbackIndex = index) }
                    ) { index, item ->
                        val key = item.uiKey(fallbackIndex = index)
                        val isChecked = selectedKeys.contains(key)
                        val entry = effectiveEntryFor(item, key)

                        BatchItemRow(
                            item = item,
                            displayTitle = entry?.customTitle ?: item.title,
                            preset = entry?.selectedFormat,
                            explicitContainer = entry?.container,
                            isSelected = isChecked,
                            isResolving = resolvingItemId == key,
                            onToggle = { toggleItem(key) },
                            onRowClick = { handleRowBodyClick(item, key) }
                        )
                    }
                }
            }

            // Docked bottom toolbar (YouTube batches with placeholders only, 3 static icons)
            if (hasYouTubePlaceholders) {
                HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
                BatchBlanketToolbar(
                    blanketKind = blanketKind,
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
                        blanketContainer = selected
                        showContainerMenu = false
                    }
                )
            }
        }
    }

    // Per-item preset editor daughter sheet (independent ModalBottomSheet so pulling it
    // down only dismisses this sheet and never shrinks or drags the batch sheet behind it).
    if (editingItem != null && editingItemKey != null) {
        val key = editingItemKey!!
        val existingOverride = itemOverrides[key]
        val editorSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SocialDLModalBottomSheet(
            onDismiss = { editingItemKey = null },
            sheetState = editorSheetState
        ) {
            FormatEditorContent(
                item = editingItem,
                initialTab = existingOverride?.selectedFormat?.kind ?: FormatKind.VIDEO,
                initialFormat = existingOverride?.selectedFormat,
                initialContainer = existingOverride?.container,
                initialTitle = existingOverride?.customTitle,
                initialAuthor = existingOverride?.customAuthor,
                confirmLabel = "OK",
                confirmIcon = Icons.Default.Check,
                onDismiss = { editingItemKey = null },
                onConfirm = { format, container, title, author ->
                    itemOverrides = itemOverrides + (
                        key to BatchItemOverride(
                            selectedFormat = format,
                            container = container,
                            customTitle = title,
                            customAuthor = author,
                        )
                    )
                    // Editing an item and pressing OK automatically checks it.
                    selectedKeys = selectedKeys + key
                    editingItemKey = null
                }
            )
        }
    }

    // Blanket Media Type daughter sheet (independent ModalBottomSheet, compact height).
    if (activeDaughterSheet == BatchDaughterSheet.MEDIA_TYPE) {
        val mediaTypeSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SocialDLModalBottomSheet(
            onDismiss = { activeDaughterSheet = BatchDaughterSheet.NONE },
            sheetState = mediaTypeSheetState
        ) {
            MediaTypeDaughterSheet(
                onSelectKind = { kind ->
                    if (kind != blanketKind) {
                        blanketKind = kind
                        blanketVideoHeight = null
                        blanketAudioBitrate = null
                        blanketContainer = null
                    }
                    activeDaughterSheet = BatchDaughterSheet.NONE
                }
            )
        }
    }

    // Blanket Quality Preset daughter sheet (independent ModalBottomSheet, lower height).
    if (activeDaughterSheet == BatchDaughterSheet.QUALITY_PRESET) {
        val qualitySheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        SocialDLModalBottomSheet(
            onDismiss = { activeDaughterSheet = BatchDaughterSheet.NONE },
            sheetState = qualitySheetState
        ) {
            QualityPresetDaughterSheet(
                blanketKind = blanketKind,
                maxHeightDp = screenHeightDp * 0.55f,
                onClose = { activeDaughterSheet = BatchDaughterSheet.NONE },
                onSelectVideoHeight = { height ->
                    blanketVideoHeight = height
                    activeDaughterSheet = BatchDaughterSheet.NONE
                },
                onSelectAudioBitrate = { bitrate ->
                    blanketAudioBitrate = bitrate
                    activeDaughterSheet = BatchDaughterSheet.NONE
                }
            )
        }
    }
}

@Composable
private fun BatchBlanketToolbar(
    blanketKind: FormatKind,
    showContainerMenu: Boolean,
    onToggleContainerMenu: (Boolean) -> Unit,
    onOpenMediaType: () -> Unit,
    onOpenQualityPreset: () -> Unit,
    onSelectContainer: (String?) -> Unit,
) {
    val containerOptions = remember(blanketKind) {
        val targets = if (blanketKind == FormatKind.AUDIO) {
            MediaContainer.audioTargets
        } else {
            MediaContainer.videoTargets
        }
        listOf<String?>(null) + targets.map { it.extension.uppercase() }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = SocialDLSurfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onOpenMediaType) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = "Preferred download type",
                    tint = SocialDLOnSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(onClick = onOpenQualityPreset) {
                Icon(
                    imageVector = Icons.Default.Hd,
                    contentDescription = "Placeholder quality preset",
                    tint = SocialDLOnSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            Box {
                Surface(
                    onClick = { onToggleContainerMenu(true) },
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Transparent
                ) {
                    Text(
                        text = ".EXT",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            letterSpacing = 0.5.sp
                        ),
                        color = SocialDLOnSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                    )
                }

                DropdownMenu(
                    expanded = showContainerMenu,
                    onDismissRequest = { onToggleContainerMenu(false) },
                    modifier = Modifier.background(SocialDLSurfaceContainerHigh)
                ) {
                    containerOptions.forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option?.lowercase() ?: "Default",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = SocialDLOnSurface
                                )
                            },
                            onClick = { onSelectContainer(option) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MediaTypeDaughterSheet(
    onSelectKind: (FormatKind) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Preferred download type",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = SocialDLOnSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )

        MediaTypeOptionRow(
            icon = Icons.Default.Audiotrack,
            label = "Audio",
            onClick = { onSelectKind(FormatKind.AUDIO) }
        )

        MediaTypeOptionRow(
            icon = Icons.Default.Videocam,
            label = "Video",
            onClick = { onSelectKind(FormatKind.VIDEO) }
        )
    }
}

@Composable
private fun MediaTypeOptionRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = SocialDLOnSurface,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = SocialDLOnSurface
        )
    }
}

@Composable
private fun QualityPresetDaughterSheet(
    blanketKind: FormatKind,
    maxHeightDp: androidx.compose.ui.unit.Dp,
    onClose: () -> Unit,
    onSelectVideoHeight: (Int?) -> Unit,
    onSelectAudioBitrate: (Int?) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxHeightDp)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SheetHeader(
            title = "Format",
            subtitle = "Select format",
            titleBold = true
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Close",
                    tint = SocialDLOnSurfaceVariant
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (blanketKind == FormatKind.AUDIO) {
                items(AUDIO_BITRATE_PRESETS) { bitrate ->
                    val preset = MediaFormat.placeholderAudio(bitrate)
                    PlaceholderPresetRow(
                        label = preset.label,
                        onClick = { onSelectAudioBitrate(bitrate) }
                    )
                }
            } else {
                items(VIDEO_QUALITY_PRESETS) { height ->
                    val preset = MediaFormat.placeholderVideo(height)
                    PlaceholderPresetRow(
                        label = preset.label,
                        onClick = { onSelectVideoHeight(height) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceholderPresetRow(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = SocialDLSurfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SocialDLBadgeBlue,
            ) {
                Text(
                    text = "DEFAULT",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    ),
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }

            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                ),
                color = SocialDLOnSurface
            )
        }
    }
}

@Composable
private fun BatchItemRow(
    item: MediaItem,
    displayTitle: String,
    preset: MediaFormat?,
    explicitContainer: String?,
    isSelected: Boolean,
    isResolving: Boolean,
    onToggle: () -> Unit,
    onRowClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onRowClick),
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) SocialDLSurfaceContainerHigh else SocialDLSurfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Checkbox toggles selection only
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = SocialDLIndicator,
                    uncheckedColor = SocialDLOnSurfaceDim,
                    checkmarkColor = Color.White
                )
            )

            // Thumbnail with Duration Chip
            Box(
                modifier = Modifier
                    .size(width = 72.dp, height = 44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.4f))
            ) {
                if (!item.thumbnailUrl.isNullOrEmpty()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = displayTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(width = 72.dp, height = 44.dp)
                    )
                }

                val duration = item.durationSeconds
                if (duration != null && duration > 0) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.75f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(2.dp)
                    ) {
                        Text(
                            text = duration.toTimeString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            // Title & Chips Column
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp
                    ),
                    color = SocialDLOnSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    preset?.let { fmt ->
                        val chipFormat = if (!explicitContainer.isNullOrBlank()) {
                            fmt.copy(container = explicitContainer.uppercase())
                        } else {
                            fmt
                        }
                        val chips = buildList {
                            if (!fmt.isPlaceholder) add(FormatChip.SIZE)
                            add(FormatChip.LABEL)
                            if (!explicitContainer.isNullOrBlank()) add(FormatChip.CONTAINER)
                            if (!fmt.isPlaceholder) add(FormatChip.CODEC)
                        }
                        FormatChips(
                            format = chipFormat,
                            chips = chips
                        )
                    }
                }
            }

            // Right Type Icon (reflects selected format kind, or spinner while resolving)
            if (isResolving) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(18.dp),
                    strokeWidth = 2.dp,
                    color = SocialDLIndicator
                )
            } else {
                Icon(
                    imageVector = when (preset?.kind) {
                        FormatKind.VIDEO -> Icons.Default.Videocam
                        FormatKind.AUDIO -> Icons.Default.Audiotrack
                        FormatKind.IMAGE -> Icons.Default.Image
                        null -> when {
                            item.videoFormats.isNotEmpty() -> Icons.Default.Videocam
                            item.imageFormats.isNotEmpty() -> Icons.Default.Image
                            else -> Icons.Default.Audiotrack
                        }
                    },
                    contentDescription = null,
                    tint = SocialDLOnSurfaceVariant,
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .size(20.dp)
                )
            }
        }
    }
}
