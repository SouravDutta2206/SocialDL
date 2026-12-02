package com.socialdl.src.core.common.util

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.util.Locale

/**
 * Formats duration in seconds to "M:SS" or "H:MM:SS" display string.
 */
fun Int?.toTimeString(): String {
    if (this == null || this <= 0) return "0:00"
    val hours = this / 3600
    val minutes = (this % 3600) / 60
    val seconds = this % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

/**
 * Formats byte count to human-readable size string.
 * e.g. 1024 -> "1.0 KB", 1048576 -> "1.0 MB"
 */
fun Long?.toHumanReadableSize(): String {
    if (this == null || this <= 0) return "~ unknown"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var size = this.toDouble()
    var unitIndex = 0
    while (size >= 1024 && unitIndex < units.size - 1) {
        size /= 1024
        unitIndex++
    }
    return String.format(Locale.US, "%.1f %s", size, units[unitIndex])
}

/**
 * Ensures a URL string has a lowercase `https://` scheme prefix, healing the
 * common "ttps://..." clipboard typo (dropped leading h) on the way. The scheme
 * match is case-insensitive because clipboard/browser input routinely uppercases
 * it (`HTTPS://...`), and blank input stays blank instead of becoming `https://`.
 */
fun String.ensureHttps(): String {
    val trimmed = this.trim()
    if (trimmed.isEmpty()) return ""
    val rest = when {
        trimmed.startsWith("https://", ignoreCase = true) -> trimmed.substring(8)
        trimmed.startsWith("http://", ignoreCase = true) -> trimmed.substring(7)
        trimmed.startsWith("ttps://", ignoreCase = true) -> trimmed.substring(7)
        else -> trimmed
    }
    return "https://$rest"
}

/**
 * Safely reads the primary clipboard text.
 *
 * Unlike raw `primaryClip.getItemAt(0).text` access, this never crashes on
 * description-only clips (whose items have no text), never NPEs when no clipboard
 * service or clip exists, and falls back to coercing non-text items (URIs, intents).
 *
 * @return the clipboard text, or null when unavailable/blank.
 */
fun readClipboardText(context: Context): String? {
    return try {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clip = clipboard?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        for (index in 0 until clip.itemCount) {
            val item: ClipData.Item = clip.getItemAt(index) ?: continue
            val text = item.coerceToText(context)?.toString()
            if (!text.isNullOrBlank()) return text
        }
        null
    } catch (_: Exception) {
        null
    }
}

/** Builds an `ACTION_SEND` chooser [Intent] with `ClipData.newRawUri` + read URI grants. */
fun buildMediaShareChooserIntent(
    uri: Uri,
    mimeType: String,
    title: String,
    newTask: Boolean = false,
    chooserTitle: String = "Share Media",
): Intent {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or if (newTask) Intent.FLAG_ACTIVITY_NEW_TASK else 0
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(title, uri)
        addFlags(flags)
    }
    return Intent.createChooser(shareIntent, chooserTitle).addFlags(flags)
}
