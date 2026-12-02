package com.socialdl.src.core.download

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.common.util.MediaStorageUtils
import com.socialdl.src.core.database.dao.DownloadDao
import com.socialdl.src.core.database.entity.DownloadHistoryEntity
import com.socialdl.src.core.model.FormatKind
import com.socialdl.src.core.model.MediaContainer
import com.socialdl.src.core.model.MediaItem
import com.socialdl.src.core.model.defaultFormat
import com.socialdl.src.core.settings.AppSettings
import com.socialdl.src.core.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class QuickSharePayload(
    val shareUri: Uri,
    val mimeType: String,
    val title: String,
    val cachedFile: File?,
    val savedToStorage: Boolean,
)

/**
 * Downloads a single direct-stream item for Quick Load's per-row Share button,
 * either to temporary `FileProvider` cache (default) or to user storage + Room history.
 */
@Singleton
class QuickShareManager @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val chunkedDownloader: ChunkedDownloader,
    private val mediaStoreExporter: MediaStoreExporter,
    private val downloadDao: DownloadDao,
    private val settingsRepository: SettingsRepository,
    private val storageSpaceChecker: StorageSpaceChecker,
    private val quickShareCache: QuickShareCache,
) {
    private val tag = "QuickShareManager"

    internal var fileUriProvider: (Context, File) -> Uri = { ctx, file ->
        FileProvider.getUriForFile(ctx, "${ctx.packageName}$FILE_PROVIDER_AUTHORITY_SUFFIX", file)
    }

    val saveQuickSharedMedia: Flow<Boolean> = settingsRepository.appSettings
        .map { it.saveQuickSharedMedia }
        .distinctUntilChanged()

    suspend fun prepareShare(
        item: MediaItem,
        onProgress: suspend (Float?) -> Unit = {},
    ): QuickSharePayload = withContext(Dispatchers.IO) {
        val format = item.defaultFormat() ?: error("This post has no downloadable media")
        val directUrl = format.directUrl?.takeIf { it.isNotBlank() } ?: error("No direct stream URL available")

        val settings = settingsRepository.readAppSettingsSafe(tag)
        if (settings.checkAvailableStorage) {
            storageSpaceChecker.ensureAvailableSpace(listOf(item to format))
        }

        val container = MediaContainer.sourceOf(format)
        val mimeType = container.mimeTypeFor(format.kind)
        val tempFile = quickShareCache.allocateTempFile()
        var committed = false

        val callCanceller = DownloadCallCanceller()
        val callerJob = currentCoroutineContext()[Job]
        val cancelHandle = callerJob?.invokeOnCompletion { cause -> if (cause != null) callCanceller.cancel() }

        try {
            onProgress(null)
            chunkedDownloader.download(
                url = directUrl,
                destination = tempFile,
                chunkSizeBytes = format.httpChunkSizeBytes ?: 0L,
                platform = item.platform.name,
                isStopped = { callerJob?.isActive == false },
                canceller = callCanceller,
            ) { written, total ->
                onProgress(total?.takeIf { it > 0L }?.let { (written.toFloat() / it).coerceIn(0f, 1f) })
            }

            if (tempFile.length() == 0L) throw IOException("Downloaded media file was empty")

            if (settings.saveQuickSharedMedia) {
                exportAndRecordHistory(item, format.label, format.kind, container, mimeType, tempFile, settings)
            } else {
                val fileName = buildExportFileName(
                    title = item.title,
                    ext = container.extension,
                    carouselIndex = item.carouselIndex?.takeIf { it > 0 },
                    trimFilenames = settings.trimFilenames,
                )
                val cachedFile = quickShareCache.commitTempFile(tempFile, fileName)
                committed = true
                QuickSharePayload(
                    shareUri = fileUriProvider(appContext, cachedFile),
                    mimeType = mimeType,
                    title = item.title,
                    cachedFile = cachedFile,
                    savedToStorage = false,
                )
            }
        } finally {
            cancelHandle?.dispose()
            if (!committed) quickShareCache.discardTempFile(tempFile)
        }
    }

    fun repinCachedShare(payload: QuickSharePayload): Boolean =
        payload.cachedFile?.let { quickShareCache.pin(it) } ?: true

    fun markShareClosed(payload: QuickSharePayload) {
        payload.cachedFile?.let { quickShareCache.markEligibleForCleanup(it) }
    }

    suspend fun sweepCache(protectedFile: File? = null) = withContext(Dispatchers.IO) {
        quickShareCache.cleanupStale(protectedFile)
    }

    private suspend fun exportAndRecordHistory(
        item: MediaItem,
        formatLabel: String,
        formatKind: FormatKind,
        container: MediaContainer,
        mimeType: String,
        tempFile: File,
        settings: AppSettings,
    ): QuickSharePayload {
        val outputUri = mediaStoreExporter.export(
            file = tempFile,
            title = item.title,
            container = container.extension,
            kind = formatKind,
            carouselIndex = item.carouselIndex?.takeIf { it > 0 },
            customTreeUri = settings.customFolderUriFor(formatKind),
            trimFilenames = settings.trimFilenames,
            onPendingRowCreated = { currentCoroutineContext().isActive },
            onBeforePublish = { currentCoroutineContext().isActive },
        ) ?: throw IOException("Failed to save media to storage")

        try {
            downloadDao.insertHistory(
                DownloadHistoryEntity(
                    id = UUID.randomUUID().toString(),
                    platform = item.platform.name,
                    sourceUrl = item.sourceUrl,
                    title = item.title,
                    author = item.author,
                    thumbnailUrl = item.thumbnailUrl,
                    localUri = outputUri.toString(),
                    formatLabel = formatLabel,
                    formatKind = formatKind.name,
                    container = container.extension.uppercase(Locale.ROOT),
                    mimeType = mimeType,
                    fileSizeBytes = tempFile.length(),
                    completedAt = System.currentTimeMillis(),
                )
            )
        } catch (t: Throwable) {
            if (t !is CancellationException) {
                Logger.e(tag, "Failed to record quick-share history; deleting exported file $outputUri", t)
            }
            withContext(NonCancellable) {
                MediaStorageUtils.deleteMediaFromStorage(appContext, outputUri.toString())
            }
            throw t
        }

        return QuickSharePayload(outputUri, mimeType, item.title, cachedFile = null, savedToStorage = true)
    }

    companion object {
        const val FILE_PROVIDER_AUTHORITY_SUFFIX = ".fileprovider"
    }
}
