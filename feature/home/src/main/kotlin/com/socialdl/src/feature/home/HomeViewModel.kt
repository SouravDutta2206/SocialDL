package com.socialdl.src.feature.home

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.common.util.UiMessageBus
import com.socialdl.src.core.download.DownloadManager
import com.socialdl.src.core.model.BatchDownloadEntry
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.model.defaultFormat
import com.socialdl.src.extraction.api.ExtractorRegistry
import com.socialdl.src.extraction.api.MediaExtractor
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val query: String = "",
    val isLoading: Boolean = false,
    val mediaItems: List<MediaItem> = emptyList(),
    val authWallUrl: String? = null,
    val authWallPlatform: Platform? = null,
    val showsFormatPicker: Boolean = true,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    @ApplicationContext appContext: Context,
    extractorRegistry: ExtractorRegistry,
    downloadManager: DownloadManager,
) : BaseMediaViewModel(appContext, extractorRegistry, downloadManager, "HomeViewModel") {

    private val messageBus = UiMessageBus()
    val messages = messageBus.events

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    override fun replaceResolvedItem(itemKey: String, resolved: MediaItem) {
        _uiState.update { it.copy(mediaItems = it.mediaItems.replaceAtKey(itemKey, resolved)) }
    }

    override fun onActionError(message: String) = messageBus.post(message, isError = true)

    fun enqueueSingleDownload(
        mediaItem: MediaItem,
        selectedFormat: MediaFormat,
        container: String? = null,
        customTitle: String? = null,
        customAuthor: String? = null,
    ) {
        viewModelScope.launch {
            val feedback = performEnqueueSingle(mediaItem, selectedFormat, container, customTitle, customAuthor)
            messageBus.post(feedback.message, isError = feedback.isError)
        }
    }

    fun enqueueBatchDownload(items: List<BatchDownloadEntry>) {
        viewModelScope.launch {
            val feedback = performEnqueueBatch(items)
            messageBus.post(feedback.message, isError = feedback.isError)
        }
    }

    fun startDirectDownload(item: MediaItem) {
        val format = item.defaultFormat()
            ?: return messageBus.post(stringRes(R.string.home_error_no_media), isError = true)
        enqueueSingleDownload(mediaItem = item, selectedFormat = format)
    }

    fun onQueryChange(newQuery: String) = _uiState.update { it.copy(query = newQuery) }

    fun onSharedUrlReceived(url: String) {
        val trimmed = url.trim().ifEmpty { return }
        onQueryChange(trimmed)
        submitQuery(trimmed)
    }

    fun submitQuery(query: String) {
        val trimmed = query.trim().ifEmpty { return }
        resolveExtractor(
            url = trimmed,
            onError = { messageBus.post(it, isError = true) },
            onFound = { platform, extractor ->
                Logger.i(tag, "submitQuery: url='$trimmed' platform=$platform routing to ${extractor::class.simpleName}")
                extractMedia(extractor, trimmed, platform)
            },
        )
    }

    private fun extractMedia(
        extractor: MediaExtractor,
        url: String,
        platform: Platform = extractor.platform,
    ) {
        resolveJob?.cancel()
        _resolvingItemId.value = null
        extractionJob?.cancel()
        extractionJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, mediaItems = emptyList(), authWallUrl = null, authWallPlatform = null) }
            try {
                when (val outcome = performExtract(extractor, url, platform)) {
                    is ExtractionOutcome.Success -> {
                        Logger.i(tag, "Successfully extracted ${outcome.items.size} items from $url")
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                query = "",
                                showsFormatPicker = outcome.showsFormatPicker,
                                mediaItems = outcome.items,
                            )
                        }
                        messageBus.post(stringRes(R.string.home_info_loaded, outcome.items.firstOrNull()?.title ?: "media"))
                    }
                    is ExtractionOutcome.Error -> {
                        Logger.w(tag, "Extraction failed for $url: ${outcome.message}")
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                mediaItems = emptyList(),
                                showsFormatPicker = true,
                                authWallUrl = url.takeIf { outcome.authWallPlatform != null },
                                authWallPlatform = outcome.authWallPlatform,
                            )
                        }
                        messageBus.post(outcome.message, isError = true)
                    }
                }
            } catch (_: CancellationException) {
                Logger.d(tag, "Extraction cancelled for $url")
            }
        }
    }

    fun onAuthSignInCompleted() {
        val pending = _uiState.value.authWallUrl ?: return
        _uiState.update { it.copy(authWallUrl = null, authWallPlatform = null) }
        val extractor = extractorRegistry.resolve(pending) ?: run {
            Logger.w(tag, "Sign-in completed but no extractor resolved for $pending")
            messageBus.post(stringRes(R.string.home_signed_in_repaste))
            return
        }
        Logger.i(tag, "Sign-in completed; auto-retrying extraction of $pending")
        extractMedia(extractor, pending)
    }
}
