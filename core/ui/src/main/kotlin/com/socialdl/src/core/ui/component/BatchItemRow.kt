package com.socialdl.src.core.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.socialdl.src.core.common.util.toTimeString
import com.socialdl.src.core.model.FormatKind
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.ui.theme.SocialDLIndicator
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceDim
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerHigh
import com.socialdl.src.core.ui.theme.SocialDLSurfaceContainerLow

private val PLACEHOLDER_CHIPS = listOf(FormatChip.LABEL)
private val PLACEHOLDER_CONTAINER_CHIPS = listOf(FormatChip.LABEL, FormatChip.CONTAINER)
private val RESOLVED_CHIPS = listOf(FormatChip.SIZE, FormatChip.LABEL, FormatChip.CODEC)
private val RESOLVED_CONTAINER_CHIPS = listOf(FormatChip.SIZE, FormatChip.LABEL, FormatChip.CONTAINER, FormatChip.CODEC)

private val BATCH_THUMBNAIL_WIDTH = 116.dp
private val BATCH_THUMBNAIL_HEIGHT = 84.dp

@Composable
internal fun BatchItemRow(
    item: MediaItem,
    displayTitle: String,
    preset: MediaFormat?,
    explicitContainer: String?,
    isSelected: Boolean,
    isResolving: Boolean,
    isSharing: Boolean = false,
    shareProgressProvider: () -> Float? = { null },
    onToggle: () -> Unit,
    onRowClick: () -> Unit,
    onShareClick: (() -> Unit)? = null,
) {
    val rowShape = RoundedCornerShape(14.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().clip(rowShape).clickable(onClick = onRowClick),
        shape = rowShape,
        color = if (isSelected) SocialDLSurfaceContainerHigh else SocialDLSurfaceContainerLow,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp, top = 8.dp, end = 10.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = isSelected,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = SocialDLIndicator,
                    uncheckedColor = SocialDLOnSurfaceDim,
                    checkmarkColor = Color.White,
                ),
            )

            Box(
                modifier = Modifier
                    .size(width = BATCH_THUMBNAIL_WIDTH, height = BATCH_THUMBNAIL_HEIGHT)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.4f)),
            ) {
                if (!item.thumbnailUrl.isNullOrEmpty()) {
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = displayTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.matchParentSize(),
                    )
                }
                item.durationSeconds?.takeIf { it > 0 }?.let { duration ->
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.Black.copy(alpha = 0.75f),
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp),
                    ) {
                        Text(
                            text = duration.toTimeString(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = BATCH_THUMBNAIL_HEIGHT),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 13.sp),
                        color = SocialDLOnSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    preset?.let { fmt ->
                        val hasExplicit = !explicitContainer.isNullOrBlank()
                        FormatChips(
                            format = if (hasExplicit) fmt.copy(container = explicitContainer!!.uppercase()) else fmt,
                            chips = when {
                                fmt.isPlaceholder && hasExplicit -> PLACEHOLDER_CONTAINER_CHIPS
                                fmt.isPlaceholder -> PLACEHOLDER_CHIPS
                                hasExplicit -> RESOLVED_CONTAINER_CHIPS
                                else -> RESOLVED_CHIPS
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isResolving) {
                        MiniSpinner()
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
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    if (onShareClick != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(onClick = onShareClick, modifier = Modifier.size(32.dp)) {
                            if (isSharing) {
                                MiniSpinner(progress = shareProgressProvider()?.let { p -> { p.coerceIn(0f, 1f) } })
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = "Share media",
                                    tint = SocialDLOnSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniSpinner(modifier: Modifier = Modifier, progress: (() -> Float)? = null) {
    if (progress != null) {
        CircularProgressIndicator(progress = progress, modifier = modifier.size(18.dp), strokeWidth = 2.dp, color = SocialDLIndicator)
    } else {
        CircularProgressIndicator(modifier = modifier.size(18.dp), strokeWidth = 2.dp, color = SocialDLIndicator)
    }
}
