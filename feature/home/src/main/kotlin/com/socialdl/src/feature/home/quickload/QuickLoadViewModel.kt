package com.socialdl.src.feature.home.quickload

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.common.util.UiMessage
import com.socialdl.src.core.download.DownloadManager
import com.socialdl.src.core.download.InsufficientStorageException
import com.socialdl.src.core.download.QuickShareManager
import com.socialdl.src.core.download.QuickSharePayload
import com.socialdl.src.core.model.BatchDownloadEntry
import com.socialdl.src.core.model.MediaFormat
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.model.Platform
import com.socialdl.src.extraction.api.ExtractorRegistry
import com.socialdl.src.feature.home.BaseMediaViewModel
import com.socialdl.src.feature.home.ExtractionOutcome
import com.socialdl.src.feature.home.R
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface QuickLoadSheetMode {
    data class Loading(val platform: Platform?) : QuickLoadSheetMode
    data class FormatPicker(val item: MediaItem) : QuickLoadSheetMode
    data class Batch(
        val items: List<MediaItem>,
        val showsFormatPicker: Boolean,
        val enableRowShare: Boolean,
    ) : QuickLoadSheetMode

    data class Error(
        val message: String,
        val authWallPlatform: Platform? = null,
        val canRetry: Boolean = true,
    ) : QuickLoadSheetMode

    data object Dismissing : QuickLoadSheetMode
}

data class QuickLoadUiState(
    val sourceUrl: String = "",
    val mode: QuickLoadSheetMode = QuickLoadSheetMode.Loading(platform = null),
)

sealed interface QuickLoadEvent {
    data class LaunchShareChooser(val payload: QuickSharePayload) : QuickLoadEvent
    data class ShowToast(val message: String) : QuickLoadEvent
    data class ShowToastAndClose(val message: String) : QuickLoadEvent
}

internal fun resolveQuickLoadSheetMode(
    showsFormatPicker: Boolean,
    items: List<MediaItem>,
    emptyMediaError: String,
): QuickLoadSheetMode = when {
    items.isEmpty() -> QuickLoadSheetMode.Error(emptyMediaError, canRetry = false)
    showsFormatPicker -> items.singleOrNull()?.takeUnless { it.isPlaceholder }
        ?.let(QuickLoadSheetMode::FormatPicker)
        ?: QuickLoadSheetMode.Batch(items, showsFormatPicker = true, enableRowShare = false)
    else -> QuickLoadSheetMode.Batch(items, showsFormatPicker = false, enableRowShare = true)
}

@HiltViewModel
class QuickLoadViewModel @Inject constructor(
    @ApplicationContext appContext: Context,
    extractorRegistry: ExtractorRegistry,
    downloadManager: DownloadManager,
    private val quickShareManager: QuickShareManager,
) : BaseMediaViewModel(appContext, extractorRegistry, downloadManager, "QuickLoadViewModel") {

    private val _uiState = MutableStateFlow(QuickLoadUiState())
    val uiState: StateFlow<QuickLoadUiState> = _uiState.asStateFlow()

    private val _sharingItemKey = MutableStateFlow<String?>(null)
    val sharingItemKey: StateFlow<String?> = _sharingItemKey.asStateFlow()

    private val _shareProgress = MutableStateFlow<Float?>(null)
    val shareProgress: StateFlow<Float?> = _shareProgress.asStateFlow()

    private val _events = MutableSharedFlow<QuickLoadEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<QuickLoadEvent> = _events.asSharedFlow()

    val saveQuickSharedMedia: StateFlow<Boolean> = quickShareManager.saveQuickSharedMedia
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private var shareJob: Job? = null
    private var lastLoadedRequestId: Long? = null
    private val preparedShares = LinkedHashMap<String, QuickSharePayload>()
    private var activeSharePayload: QuickSharePayload? = null

    override fun replaceResolvedItem(itemKey: String, resolved: MediaItem) {
        _uiState.update { state ->
            val batch = state.mode as? QuickLoadSheetMode.Batch ?: return@update state
            state.copy(mode = batch.copy(items = batch.items.replaceAtKey(itemKey, resolved)))
        }
    }

    override fun onActionError(message: String) {
        _events.tryEmit(QuickLoadEvent.ShowToast(message))
    }

    fun loadRequest(requestId: Long, rawUrl: String?) {
        if (lastLoadedRequestId == requestId) return
        lastLoadedRequestId = requestId
        loadUrl(rawUrl)
    }

    fun loadUrl(rawUrl: String?) {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            _uiState.value = QuickLoadUiState("", QuickLoadSheetMode.Error(stringRes(R.string.home_error_unsupported_link), canRetry = false))
            return
        }

        cancelInFlightWork()
        releasePreparedShares()

        resolveExtractor(
            url = trimmed,
            onError = { msg -> _uiState.value = QuickLoadUiState(trimmed, QuickLoadSheetMode.Error(msg, canRetry = false)) },
            onFound = { platform, extractor ->
                _uiState.value = QuickLoadUiState(trimmed, QuickLoadSheetMode.Loading(platform))
                extractionJob = viewModelScope.launch {
                    val nextMode = when (val outcome = performExtract(extractor, trimmed, platform)) {
                        is ExtractionOutcome.Success -> resolveQuickLoadSheetMode(
                            showsFormatPicker = outcome.showsFormatPicker,
                            items = outcome.items,
                            emptyMediaError = stringRes(R.string.home_error_no_media),
                        )
                        is ExtractionOutcome.Error -> QuickLoadSheetMode.Error(
                            message = outcome.message,
                            authWallPlatform = outcome.authWallPlatform,
                            canRetry = outcome.authWallPlatform == null,
                        )
                    }
                    _uiState.update { it.copy(mode = nextMode) }
                }
            },
        )
    }

    fun retry() {
        _uiState.value.sourceUrl.takeIf { it.isNotBlank() }?.let(::loadUrl)
    }

    fun enqueueSingleDownload(
        mediaItem: MediaItem,
        selectedFormat: MediaFormat,
        container: String? = null,
        customTitle: String? = null,
        customAuthor: String? = null,
    ) = runEnqueue { performEnqueueSingle(mediaItem, selectedFormat, container, customTitle, customAuthor) }

    fun enqueueBatchDownload(entries: List<BatchDownloadEntry>) {
        if (entries.isNotEmpty()) runEnqueue { performEnqueueBatch(entries) }
    }

    private fun runEnqueue(action: suspend () -> UiMessage) {
        val previousMode = _uiState.value.mode
        _uiState.update { it.copy(mode = QuickLoadSheetMode.Dismissing) }
        viewModelScope.launch {
            val feedback = action()
            if (feedback.isError) {
                _uiState.update { it.copy(mode = previousMode) }
                _events.emit(QuickLoadEvent.ShowToast(feedback.message))
            } else {
                _events.emit(QuickLoadEvent.ShowToastAndClose(feedback.message))
            }
        }
    }

    fun shareItem(item: MediaItem, itemKey: String) {
        if (_sharingItemKey.value == itemKey && shareJob?.isActive == true) {
            shareJob?.cancel()
            _sharingItemKey.value = null
            _shareProgress.value = null
            return
        }

        shareJob?.cancel()
        shareJob = viewModelScope.launch {
            val existing = preparedShares[itemKey]
            if (existing != null && existing.savedToStorage == saveQuickSharedMedia.value) {
                if (quickShareManager.repinCachedShare(existing)) {
                    setActiveSharePayload(existing)
                    _events.emit(QuickLoadEvent.LaunchShareChooser(existing))
                    return@launch
                }
                preparedShares.remove(itemKey)
            }

            _sharingItemKey.value = itemKey
            _shareProgress.value = null
            try {
                val payload = quickShareManager.prepareShare(item) { _shareProgress.value = it }
                if (!isActive) {
                    quickShareManager.markShareClosed(payload)
                    return@launch
                }
                preparedShares.put(itemKey, payload)?.let { displaced ->
                    if (displaced !== payload && displaced !== activeSharePayload) {
                        quickShareManager.markShareClosed(displaced)
                    }
                }
                setActiveSharePayload(payload)
                clearShareIndicator(itemKey)
                _events.emit(QuickLoadEvent.LaunchShareChooser(payload))
                payload.cachedFile?.let { file ->
                    viewModelScope.launch { quickShareManager.sweepCache(protectedFile = file) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: InsufficientStorageException) {
                Logger.w(tag, "Insufficient storage to prepare share for '${item.title}'", e)
                _events.emit(QuickLoadEvent.ShowToast(stringRes(R.string.home_error_insufficient_storage)))
            } catch (e: Exception) {
                Logger.e(tag, "Failed to prepare quick share for '${item.title}'", e)
                _events.emit(QuickLoadEvent.ShowToast(e.message ?: "Couldn't prepare media to share"))
            } finally {
                clearShareIndicator(itemKey)
            }
        }
    }

    fun onShareChooserClosed() {
        val payload = activeSharePayload ?: return
        activeSharePayload = null
        quickShareManager.markShareClosed(payload)
    }

    private fun clearShareIndicator(itemKey: String) {
        if (_sharingItemKey.value == itemKey) {
            _sharingItemKey.value = null
            _shareProgress.value = null
        }
    }

    private fun setActiveSharePayload(payload: QuickSharePayload) {
        activeSharePayload?.takeIf { it !== payload }?.let(quickShareManager::markShareClosed)
        activeSharePayload = payload
    }

    private fun cancelInFlightWork() {
        extractionJob?.cancel()
        resolveJob?.cancel()
        shareJob?.cancel()
        _resolvingItemId.value = null
        _sharingItemKey.value = null
        _shareProgress.value = null
    }

    private fun releasePreparedShares() {
        activeSharePayload?.let(quickShareManager::markShareClosed)
        activeSharePayload = null
        preparedShares.values.forEach(quickShareManager::markShareClosed)
        preparedShares.clear()
    }

    override fun onCleared() {
        cancelInFlightWork()
        releasePreparedShares()
        super.onCleared()
    }
}
