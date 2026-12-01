package com.socialdl.src.core.model

/**
 * One item selected in the batch ("Download all") sheet, carrying any blanket or
 * per-item overrides for format, output container, title, and author.
 */
data class BatchDownloadEntry(
    val mediaItem: MediaItem,
    val selectedFormat: MediaFormat,
    val container: String? = null,
    val customTitle: String? = null,
    val customAuthor: String? = null,
)
