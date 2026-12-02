package com.socialdl.src.core.download

import android.net.Uri
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.FormatKind
import com.socialdl.src.core.model.MediaContainer
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MuxStrategy
import com.socialdl.src.core.settings.AppSettings
import com.socialdl.src.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.util.Locale

internal data class OutputPlan(val container: String, val muxStrategy: MuxStrategy?)

internal fun resolveOutputPlan(
    format: MediaFormat,
    requestedContainer: String?,
    forceH264Setting: Boolean,
    preserveBlankForPlaceholder: Boolean,
): OutputPlan {
    val requested = requestedContainer?.takeIf { it.isNotBlank() && !it.equals("Default", ignoreCase = true) }
    val applyForceH264 = forceH264Setting && format.requiresMuxing && !format.isHdr
    val container = when {
        applyForceH264 -> MediaContainer.MP4.extension.uppercase(Locale.ROOT)
        requested != null && MediaContainer.isCompatible(format, requested) ->
            MediaContainer.extensionOf(requested).uppercase(Locale.ROOT)
        preserveBlankForPlaceholder && format.isPlaceholder -> ""
        else -> MediaContainer.recommendedFor(format).extension.uppercase(Locale.ROOT)
    }
    return OutputPlan(container = container, muxStrategy = if (applyForceH264) MuxStrategy.FORCE_H264 else null)
}

internal fun selectPairedAudio(
    audioFormats: List<MediaFormat>,
    pairedAudioFormatId: String?,
    rejectedAudioUrl: String? = null,
    preferredContainer: MediaContainer? = null,
): MediaFormat? {
    val pool = if (rejectedAudioUrl != null) {
        audioFormats.filter { it.directUrl != rejectedAudioUrl }.ifEmpty { audioFormats }
    } else {
        audioFormats
    }
    if (preferredContainer != null) {
        pool.firstOrNull { it.id == pairedAudioFormatId && MediaContainer.audioCopyable(preferredContainer, it.codec) }
            ?.let { return it }
        pool.firstOrNull { MediaContainer.audioCopyable(preferredContainer, it.codec) }
            ?.let { return it }
    }
    return pool.firstOrNull { it.id == pairedAudioFormatId } ?: pool.firstOrNull()
}

internal suspend fun SettingsRepository.readAppSettingsSafe(tag: String): AppSettings = try {
    appSettings.first()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Logger.w(tag, "Failed to read settings; using defaults", e)
    AppSettings()
}

internal fun AppSettings.customFolderUriFor(kind: FormatKind): Uri? = when (kind) {
    FormatKind.AUDIO -> audioFolderUri
    FormatKind.IMAGE -> imageFolderUri
    FormatKind.VIDEO -> videoFolderUri
}?.let(Uri::parse)
