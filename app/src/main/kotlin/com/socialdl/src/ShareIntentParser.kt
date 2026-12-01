package com.socialdl.src

import android.content.Context
import android.content.Intent
import com.socialdl.src.extraction.api.UrlPlatformResolver

/**
 * Parses incoming `ACTION_SEND` share intents into a URL/query string ready for
 * [com.socialdl.src.feature.home.HomeViewModel].
 */
object ShareIntentParser {

    fun extractSharedUrl(intent: Intent?, context: Context): String? {
        if (intent == null || intent.action != Intent.ACTION_SEND) return null
        val type = intent.type
        if (type != null && !type.startsWith("text/", ignoreCase = true)) return null

        val extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val rawText = if (!extraText.isNullOrBlank()) {
            extraText
        } else {
            readClipDataText(intent, context)
        } ?: return null

        return UrlPlatformResolver.extractUrl(rawText)
    }

    private fun readClipDataText(intent: Intent, context: Context): String? {
        val clip = intent.clipData ?: return null
        for (i in 0 until clip.itemCount) {
            val text = runCatching { clip.getItemAt(i)?.coerceToText(context)?.toString() }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }
        return null
    }
}
