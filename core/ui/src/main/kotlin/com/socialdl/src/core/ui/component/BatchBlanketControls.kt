package com.socialdl.src.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Hd
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.socialdl.src.core.model.FormatKind
import com.socialdl.src.core.model.MediaContainer
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.ui.theme.SocialDLBadgeBlue
import com.socialdl.src.core.ui.theme.SocialDLIndicator
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerHigh
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerLow

private val VIDEO_QUALITY_PRESETS: List<Int?> = listOf(null, 2160, 1440, 1080, 720, 480, 360, 240)
private val AUDIO_BITRATE_PRESETS: List<Int?> = listOf(null, 192, 160, 128, 96, 64)

@Composable
internal fun BatchBlanketToolbar(
    blanket: BlanketPreset,
    showContainerMenu: Boolean,
    onToggleContainerMenu: (Boolean) -> Unit,
    onOpenMediaType: () -> Unit,
    onOpenQualityPreset: () -> Unit,
    onSelectContainer: (String?) -> Unit,
) {
    val containerOptions = remember(blanket.kind) {
        val targets = if (blanket.kind == FormatKind.AUDIO) MediaContainer.audioTargets else MediaContainer.videoTargets
        listOf<String?>(null) + targets.map { it.extension.uppercase() }
    }

    Surface(modifier = Modifier.fillMaxWidth(), color = SocialDLSurfaceContainerLow) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onOpenMediaType) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = "Preferred download type",
                    tint = if (blanket.kind == FormatKind.AUDIO) SocialDLIndicator else SocialDLOnSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }

            IconButton(onClick = onOpenQualityPreset) {
                Icon(
                    imageVector = Icons.Default.Hd,
                    contentDescription = "Placeholder quality preset",
                    tint = if (blanket.qualityCap != null) SocialDLIndicator else SocialDLOnSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }

            Box {
                Text(
                    text = ".EXT",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        letterSpacing = 0.5.sp,
                    ),
                    color = if (blanket.container != null) SocialDLIndicator else SocialDLOnSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onToggleContainerMenu(true) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                )

                DropdownMenu(
                    expanded = showContainerMenu,
                    onDismissRequest = { onToggleContainerMenu(false) },
                    modifier = Modifier.background(SocialDLSurfaceContainerHigh),
                ) {
                    containerOptions.forEach { option ->
                        val isSelected = option == blanket.container
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option?.lowercase() ?: "Default",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    ),
                                    color = if (isSelected) SocialDLIndicator else SocialDLOnSurface,
                                )
                            },
                            onClick = { onSelectContainer(option) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun MediaTypeDaughterSheet(
    selectedKind: FormatKind,
    onSelectKind: (FormatKind) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "Preferred download type",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = SocialDLOnSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        listOf(
            Triple(FormatKind.AUDIO, Icons.Default.Audiotrack, "Audio"),
            Triple(FormatKind.VIDEO, Icons.Default.Videocam, "Video"),
        ).forEach { (kind, icon, label) ->
            SelectableSheetRow(
                label = label,
                isSelected = selectedKind == kind,
                unselectedColor = Color.Transparent,
                onClick = { onSelectKind(kind) },
                leading = {
                    Icon(icon, contentDescription = label, tint = SocialDLOnSurface, modifier = Modifier.size(20.dp))
                },
            )
        }
    }
}

@Composable
internal fun QualityPresetDaughterSheet(
    blanketKind: FormatKind,
    selectedValue: Int?,
    maxHeightDp: Dp,
    onClose: () -> Unit,
    onSelectValue: (Int?) -> Unit,
) {
    val presets = remember(blanketKind) {
        if (blanketKind == FormatKind.AUDIO) AUDIO_BITRATE_PRESETS.map { it to MediaFormat.placeholderAudio(it).label }
        else VIDEO_QUALITY_PRESETS.map { it to MediaFormat.placeholderVideo(it).label }
    }

    Column(
        modifier = Modifier.fillMaxWidth().heightIn(max = maxHeightDp).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SheetHeader(title = "Format", subtitle = "Select format", titleBold = true) {
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = SocialDLOnSurfaceVariant)
            }
        }

        LazyColumn(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(presets) { (value, label) ->
                SelectableSheetRow(
                    label = label,
                    isSelected = value == selectedValue,
                    unselectedColor = SocialDLSurfaceContainerLow,
                    onClick = { onSelectValue(value) },
                    leading = {
                        Surface(shape = RoundedCornerShape(8.dp), color = SocialDLBadgeBlue) {
                            Text(
                                text = "DEFAULT",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontSize = 10.sp),
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SelectableSheetRow(
    label: String,
    isSelected: Boolean,
    unselectedColor: Color,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = if (isSelected) SocialDLSurfaceContainerHigh else unselectedColor,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leading()
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
                color = SocialDLOnSurface,
                modifier = Modifier.weight(1f),
            )
            if (isSelected) {
                Icon(Icons.Default.Check, contentDescription = "Selected", tint = SocialDLIndicator, modifier = Modifier.size(20.dp))
            }
        }
    }
}
