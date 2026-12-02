package com.socialdl.src.feature.home

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.common.util.UiMessage
import com.socialdl.src.core.cookies.supportsCookieCapture
import com.socialdl.src.core.download.DownloadManager
import com.socialdl.src.core.download.InsufficientStorageException
import com.socialdl.src.core.model.BatchDownloadEntry
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.model.uiKey
import com.socialdl.src.extraction.api.ExtractionError
import com.socialdl.src.extraction.api.ExtractionResult
import com.socialdl.src.extraction.api.ExtractorRegistry
import com.socialdl.src.extraction.api.MediaExtractor
import com.socialdl.src.extraction.api.UrlPlatformResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal sealed interface ExtractionOutcome {
    data class Success(
        val platform: Platform,
        val showsFormatPicker: Boolean,
        val items: List<MediaItem>,
    ) : ExtractionOutcome

    data class Error(
        val message: String,
        val authWallPlatform: Platform? = null,
    ) : ExtractionOutcome
}

abstract class BaseMediaViewModel protected constructor(
    private val appContext: Context,
    protected val extractorRegistry: ExtractorRegistry,
    private val downloadManager: DownloadManager,
    protected val tag: String,
) : ViewModel() {

    protected val _resolvingItemId = MutableStateFlow<String?>(null)
    val resolvingItemId: StateFlow<String?> = _resolvingItemId.asStateFlow()

    protected var extractionJob: Job? = null
    protected var resolveJob: Job? = null

    protected abstract fun replaceResolvedItem(itemKey: String, resolved: MediaItem)
    protected abstract fun onActionError(message: String)

    protected fun stringRes(@StringRes resId: Int, vararg args: Any): String =
        appContext.getString(resId, *args)

    protected inline fun resolveExtractor(
        url: String,
        onError: (String) -> Unit,
        onFound: (Platform, MediaExtractor) -> Unit,
    ) {
        val platform = UrlPlatformResolver.resolvePlatform(url)
        if (platform == Platform.UNKNOWN) {
            onError(stringRes(R.string.home_error_unsupported_link))
            return
        }
        val extractor = extractorRegistry.resolve(url)
        if (extractor == null) {
            Logger.w(tag, "No extractor found for platform=$platform")
            onError(stringRes(R.string.home_error_no_extractor, platform))
            return
        }
        onFound(platform, extractor)
    }

    internal suspend fun performExtract(
        extractor: MediaExtractor,
        url: String,
        platform: Platform = extractor.platform,
    ): ExtractionOutcome = try {
        when (val result = extractor.extract(url)) {
            is ExtractionResult.Success -> ExtractionOutcome.Success(
                platform = platform,
                showsFormatPicker = extractor.capabilities.showsFormatPicker,
                items = result.items.distinctBy { it.uiKey() },
            )
            is ExtractionResult.Error -> {
                val authPlatform = (result.cause as? ExtractionError.AuthWallDetected)
                    ?.platform?.takeIf(::supportsCookieCapture)
                ExtractionOutcome.Error(result.cause.message, authPlatform)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.e(tag, "Unexpected error extracting $url", e)
        ExtractionOutcome.Error(stringRes(R.string.home_error_extraction, e.message ?: "unknown"))
    }

    fun resolveItemFormats(item: MediaItem, itemKey: String, onResolved: (MediaItem) -> Unit) {
        resolveJob?.cancel()
        if (!item.isPlaceholder) {
            onResolved(item)
            return
        }
        _resolvingItemId.value = itemKey
        resolveJob = viewModelScope.launch {
            try {
                val extractor = extractorRegistry.resolve(item.sourceUrl)
                if (extractor == null) {
                    if (isActive) onResolved(item)
                    return@launch
                }
                when (val result = extractor.extract(item.sourceUrl)) {
                    is ExtractionResult.Success -> {
                        if (!isActive) return@launch
                        val resolved = result.items.firstOrNull()?.copy(
                            sourceUrl = item.sourceUrl,
                            carouselIndex = item.carouselIndex,
                        ) ?: item
                        if (resolved !== item) replaceResolvedItem(itemKey, resolved)
                        if (isActive) onResolved(resolved)
                    }
                    is ExtractionResult.Error -> {
                        if (isActive) onActionError(stringRes(R.string.home_error_presets_failed, result.cause.message))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e(tag, "Failed to resolve formats for '${item.title}'", e)
                if (isActive) onActionError(stringRes(R.string.home_error_presets_failed, e.message ?: "unknown error"))
            } finally {
                if (_resolvingItemId.value == itemKey) _resolvingItemId.value = null
            }
        }
    }

    protected fun List<MediaItem>.replaceAtKey(itemKey: String, resolved: MediaItem): List<MediaItem> =
        mapIndexed { idx, existing -> if (existing.uiKey(fallbackIndex = idx) == itemKey) resolved else existing }

    protected suspend fun performEnqueueSingle(
        mediaItem: MediaItem,
        selectedFormat: MediaFormat,
        container: String? = null,
        customTitle: String? = null,
        customAuthor: String? = null,
    ): UiMessage = try {
        downloadManager.enqueueDownload(mediaItem, selectedFormat, container, customTitle, customAuthor)
        UiMessage(stringRes(R.string.home_download_queued, customTitle ?: mediaItem.title, selectedFormat.label))
    } catch (e: CancellationException) {
        throw e
    } catch (e: InsufficientStorageException) {
        Logger.w(tag, "Not enough free storage to enqueue '${mediaItem.title}'", e)
        UiMessage(stringRes(R.string.home_error_insufficient_storage), isError = true)
    } catch (e: Exception) {
        Logger.e(tag, "Failed to enqueue download for '${mediaItem.title}'", e)
        UiMessage(stringRes(R.string.home_error_queue_failed, e.message ?: "unknown error"), isError = true)
    }

    protected suspend fun performEnqueueBatch(entries: List<BatchDownloadEntry>): UiMessage = try {
        val taskIds = downloadManager.enqueueBatchDownload(entries)
        when (taskIds.size) {
            0 -> UiMessage(stringRes(R.string.home_batch_none_queued), isError = true)
            1 -> UiMessage(stringRes(R.string.home_batch_queued_one))
            else -> UiMessage(stringRes(R.string.home_batch_queued_many, taskIds.size))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: InsufficientStorageException) {
        Logger.w(tag, "Not enough free storage to enqueue the batch", e)
        UiMessage(stringRes(R.string.home_error_insufficient_storage), isError = true)
    } catch (e: Exception) {
        Logger.e(tag, "Failed to enqueue batch download", e)
        UiMessage(stringRes(R.string.home_error_batch_queue_failed, e.message ?: "unknown error"), isError = true)
    }
}
