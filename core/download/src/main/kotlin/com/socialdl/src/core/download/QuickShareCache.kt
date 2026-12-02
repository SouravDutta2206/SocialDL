package com.socialdl.src.core.download

import android.content.Context
import com.socialdl.src.core.common.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Manages pinned temp/shared media files in `cacheDir/quick_share/` with TTL + LRU eviction.
 */
@Singleton
class QuickShareCache internal constructor(
    private val cacheDir: File,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.cacheDir, CACHE_DIR_NAME))

    private val tag = "QuickShareCache"
    private val evictionLock = Any()
    private val pinnedPaths: MutableSet<String> = ConcurrentHashMap.newKeySet()

    internal var maxCacheSizeBytes: Long = DEFAULT_MAX_CACHE_BYTES
    internal var fileTtlMs: Long = DEFAULT_FILE_TTL_MS
    internal var clock: () -> Long = System::currentTimeMillis

    private val dir: File get() = cacheDir.apply { if (!exists()) mkdirs() }

    fun allocateTempFile(): File = File(dir, "${UUID.randomUUID()}.tmp").also {
        pinnedPaths.add(it.absolutePath)
    }

    fun discardTempFile(tempFile: File) {
        pinnedPaths.remove(tempFile.absolutePath)
        runCatching { tempFile.delete() }
    }

    fun commitTempFile(tempFile: File, finalFileName: String): File {
        val destination = uniqueDestination(dir, finalFileName)
        pinnedPaths.add(destination.absolutePath)
        if (!tempFile.renameTo(destination)) {
            tempFile.copyTo(destination, overwrite = true)
            runCatching { tempFile.delete() }
        }
        pinnedPaths.remove(tempFile.absolutePath)
        runCatching { destination.setLastModified(clock()) }
        return destination
    }

    fun pin(file: File): Boolean = synchronized(evictionLock) {
        if (!file.isFile) return false
        pinnedPaths.add(file.absolutePath)
        runCatching { file.setLastModified(clock()) }
        true
    }

    fun markEligibleForCleanup(file: File) {
        runCatching { if (file.exists()) file.setLastModified(clock()) }
        pinnedPaths.remove(file.absolutePath)
    }

    fun cleanupStale(protectedFile: File? = null, purgeAllTempFiles: Boolean = false) {
        synchronized(evictionLock) {
            try {
                val files = cacheDir.takeIf { it.isDirectory }?.listFiles() ?: return
                val now = clock()
                val protectedPath = protectedFile?.absolutePath
                var totalSize = 0L
                val evictable = mutableListOf<Triple<File, Long, Long>>()

                for (file in files) {
                    if (!file.isFile) continue
                    val path = file.absolutePath
                    if (path == protectedPath || path in pinnedPaths) {
                        totalSize += file.length()
                        continue
                    }
                    val lastModified = file.lastModified()
                    val ageMs = now - lastModified
                    if (file.name.endsWith(".tmp")) {
                        if (purgeAllTempFiles || ageMs >= STALE_TEMP_MS) runCatching { file.delete() }
                        continue
                    }
                    if (ageMs >= fileTtlMs) {
                        file.delete()
                    } else {
                        val size = file.length()
                        totalSize += size
                        evictable += Triple(file, size, lastModified)
                    }
                }

                if (totalSize <= maxCacheSizeBytes) return
                evictable.sortBy { it.third }
                for ((file, size, _) in evictable) {
                    if (totalSize <= maxCacheSizeBytes) break
                    if (file.delete()) totalSize -= size
                }
            } catch (e: Exception) {
                Logger.w(tag, "Failed cleaning quick-share cache: ${e.message}")
            }
        }
    }

    fun cleanupOnStartup() = cleanupStale(purgeAllTempFiles = true)

    private fun uniqueDestination(directory: File, fileName: String): File {
        val candidate = File(directory, fileName)
        if (!candidate.exists()) return candidate
        val dot = fileName.lastIndexOf('.')
        val suffix = UUID.randomUUID().toString().take(6)
        val unique = if (dot > 0) "${fileName.substring(0, dot)}_$suffix${fileName.substring(dot)}" else "${fileName}_$suffix"
        return File(directory, unique)
    }

    companion object {
        const val CACHE_DIR_NAME = "quick_share"
        const val DEFAULT_MAX_CACHE_BYTES = 100L * 1024L * 1024L
        const val DEFAULT_FILE_TTL_MS = 15L * 60L * 1000L
        private const val STALE_TEMP_MS = 60L * 60L * 1000L
    }
}
