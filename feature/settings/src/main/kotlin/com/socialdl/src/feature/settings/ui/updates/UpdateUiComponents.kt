package com.socialdl.src.feature.settings.ui.updates

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.ui.theme.SocialDLActivePill
import com.socialdl.src.core.ui.theme.SocialDLCard
import com.socialdl.src.core.ui.theme.SocialDLError
import com.socialdl.src.core.ui.theme.SocialDLOnSurface
import com.socialdl.src.core.ui.theme.SocialDLOnSurfaceVariant

private val StatusSubtext = Color(0xFFD5F5E6)

internal enum class UpdateBannerVisualState(
    val containerColor: Color,
    val pillBg: Color,
    val pillFg: Color,
    val icon: ImageVector?,
) {
    UP_TO_DATE(Color(0xFF0E5E42), Color(0xFFC5F2DC), Color(0xFF0A3A29), Icons.Default.Check),
    CHECKING(Color(0xFF0E5E42), Color(0xFFC5F2DC), Color(0xFF0A3A29), null),
    UPDATE_AVAILABLE(Color(0xFF1F3B68), Color(0xFFD2E4FF), Color(0xFF0D284D), Icons.Default.Download),
    ERROR(Color(0xFF5A1D24), Color(0xFFFFDAD6), Color(0xFF410002), Icons.Default.ErrorOutline),
}

@Composable
internal fun UpdateStatusBannerCard(
    versionTitle: String,
    channelLine: String,
    checkedLine: String,
    visualState: UpdateBannerVisualState,
    buttonLabel: String,
    buttonEnabled: Boolean,
    onButtonClick: () -> Unit,
    progress: Float? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = visualState.containerColor,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(modifier = Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    val icon = visualState.icon
                    if (icon == null) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = Color.White,
                        )
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = versionTitle,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = channelLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusSubtext,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = checkedLine,
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusSubtext.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Button(
                    onClick = onButtonClick,
                    enabled = buttonEnabled,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = visualState.pillBg,
                        contentColor = visualState.pillFg,
                        disabledContainerColor = visualState.pillBg.copy(alpha = 0.55f),
                        disabledContentColor = visualState.pillFg.copy(alpha = 0.7f),
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = buttonLabel,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    )
                }
            }

            if (progress != null) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = visualState.pillBg,
                    trackColor = Color.White.copy(alpha = 0.2f),
                )
            }
        }
    }
}

/** Segmented pill selector for release channels; `selected == null` leaves all unselected (custom fork). */
@Composable
internal fun UpdateChannelSegmentedControl(
    channels: List<LibraryChannel>,
    selected: LibraryChannel?,
    enabled: Boolean = true,
    onSelect: (LibraryChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CircleShape,
        color = SocialDLCard,
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            channels.forEachIndexed { index, channel ->
                val isSelected = selected == channel
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(44.dp)
                            .background(Color.White.copy(alpha = 0.12f))
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .background(if (isSelected) SocialDLActivePill else Color.Transparent)
                        .clickable(enabled = enabled) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(channel)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = channel.displayName,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = if (isSelected) SocialDLOnSurface else SocialDLOnSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun UpdateErrorCard(message: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = SocialDLError.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, SocialDLError.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Default.ErrorOutline,
                contentDescription = null,
                tint = SocialDLError,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = SocialDLOnSurface,
            )
        }
    }
}

internal fun formatLastChecked(timestampMs: Long): String {
    if (timestampMs <= 0L) return "Never checked"
    val now = System.currentTimeMillis()
    if (now - timestampMs < 60_000L) return "Checked just now"
    val relative = DateUtils.getRelativeTimeSpanString(
        timestampMs,
        now,
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE,
    )
    return "Checked $relative"
}
