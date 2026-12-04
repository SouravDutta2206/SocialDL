package com.socialdl.src.core.python.updater

import android.content.Context
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.model.PythonLibraryId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class ActiveOverlayMetadata(
    val libraryId: String,
    val version: String,
    val channel: LibraryChannel,
    val dirName: String,
    val repoSlug: String,
    val ref: String? = null,
    val commitSha: String? = null,
    val installedAt: Long = 0L,
)

/**
 * Owns on-disk overlay directories under `<noBackupFilesDir>/python_overrides/<libId>/`
 * with atomic `.staging` -> rename, `.ready` markers, Zip-Slip/zip-bomb protection,
 * and APK-upgrade version floor pruning.
 */
@Singleton
class PythonOverlayStore internal constructor(
    private val overridesRoot: File,
    private val bundledVersionProvider: (PythonLibraryId) -> String = PythonLibraryCatalog::bundledVersion,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(File(context.noBackupFilesDir, OVERRIDES_DIR_NAME))

    private fun libraryRoot(library: PythonLibraryId): File = File(overridesRoot, library.id)

    fun readActive(library: PythonLibraryId): ActiveOverlayMetadata? {
        val metaFile = File(libraryRoot(library), ACTIVE_META_FILE)
        if (!metaFile.isFile) return null
        val meta = runCatching {
            UpdateUtils.json.decodeFromString<ActiveOverlayMetadata>(metaFile.readText())
        }.getOrNull() ?: return null
        val dir = File(libraryRoot(library), meta.dirName)
        return meta.takeIf { dir.isDirectory && File(dir, READY_MARKER).isFile }
    }

    fun activeDirectory(library: PythonLibraryId): File? =
        readActive(library)?.let { File(libraryRoot(library), it.dirName).takeIf(File::isDirectory) }

    /**
     * Enforces the APK-upgrade version floor for release channels: if the installed APK bundles
     * a version >= the persisted release override, prunes the stale override so the APK wins.
     */
    fun pruneIfSupersededByBundled(library: PythonLibraryId): ActiveOverlayMetadata? {
        val active = readActive(library) ?: return null
        if (active.channel == LibraryChannel.MASTER || active.channel == LibraryChannel.CUSTOM) return active

        val bundled = bundledVersionProvider(library)
        if (bundled != "unknown" && VersionComparator.compare(bundled, active.version) >= 0) {
            Logger.i(TAG, "${library.id}: bundled $bundled supersedes override ${active.version}; pruning")
            clearActive(library)
            return null
        }
        return active
    }

    /** Verifies optional SHA-256, extracts only the package (+ `.dist-info/` for wheels), validates, and stages. */
    fun stageArchive(
        library: PythonLibraryId,
        archiveFile: File,
        artifactKind: ArtifactKind,
        versionKey: String,
        expectedSha256: String? = null,
    ): File {
        if (expectedSha256 != null) {
            val actual = UpdateUtils.sha256Hex(archiveFile)
            require(actual.equals(expectedSha256, ignoreCase = true)) {
                "Checksum mismatch for ${library.displayName} (expected $expectedSha256, got $actual)"
            }
        }

        val spec = PythonLibraryCatalog.specFor(library)
        val libRoot = libraryRoot(library).apply { mkdirs() }
        val targetDir = File(libRoot, UpdateUtils.sanitizeFileName("${versionKey}_${System.currentTimeMillis()}"))
        val stagingDir = File(libRoot, STAGING_DIR).apply { deleteRecursively() }

        try {
            extractPackage(archiveFile, stagingDir, spec.pythonPackage, artifactKind)
            validateExtractedLayout(stagingDir, library, spec.pythonPackage)
            File(stagingDir, READY_MARKER).writeText("ready\n")
            targetDir.deleteRecursively()
            check(stagingDir.renameTo(targetDir)) {
                "Could not move staged ${library.displayName} runtime into place"
            }
            return targetDir
        } catch (e: Exception) {
            stagingDir.deleteRecursively()
            targetDir.deleteRecursively()
            throw e
        }
    }

    /** Atomically commits [metadata] as active and deletes older inactive version folders. */
    fun commitActive(library: PythonLibraryId, metadata: ActiveOverlayMetadata) {
        val libRoot = libraryRoot(library).apply { mkdirs() }
        val tmp = File(libRoot, "$ACTIVE_META_FILE.tmp")
        val target = File(libRoot, ACTIVE_META_FILE)
        val encoded = UpdateUtils.json.encodeToString(metadata)
        tmp.writeText(encoded)
        if (!tmp.renameTo(target)) {
            target.writeText(encoded)
            tmp.delete()
        }
        pruneInactiveDirs(library, keepDirName = metadata.dirName)
    }

    fun clearActive(library: PythonLibraryId) {
        val libRoot = libraryRoot(library)
        if (!libRoot.exists()) return
        File(libRoot, ACTIVE_META_FILE).delete()
        pruneInactiveDirs(library, keepDirName = null)
    }

    fun isQuarantined(library: PythonLibraryId, key: String): Boolean =
        readQuarantineSet(library).contains(key)

    fun markQuarantined(library: PythonLibraryId, key: String) {
        val libRoot = libraryRoot(library).apply { mkdirs() }
        val updated = (readQuarantineSet(library) + key).toList().takeLast(MAX_QUARANTINE_ENTRIES).toSet()
        runCatching { File(libRoot, QUARANTINE_FILE).writeText(UpdateUtils.json.encodeToString(updated)) }
    }

    private fun readQuarantineSet(library: PythonLibraryId): Set<String> {
        val file = File(libraryRoot(library), QUARANTINE_FILE)
        if (!file.isFile) return emptySet()
        return runCatching { UpdateUtils.json.decodeFromString<Set<String>>(file.readText()) }.getOrDefault(emptySet())
    }

    private fun pruneInactiveDirs(library: PythonLibraryId, keepDirName: String?) {
        libraryRoot(library).listFiles().orEmpty()
            .filter { it.isDirectory && it.name != keepDirName && it.name != STAGING_DIR }
            .forEach { it.deleteRecursively() }
    }

    // ── Filtered archive extraction with Zip-Slip & zip-bomb guards ──────────

    private class ExtractLimits(val destination: File) {
        val canonicalDest: String = destination.canonicalPath
        val destPrefix: String = canonicalDest + File.separator
        var entryCount: Int = 0
        var totalBytes: Long = 0L

        fun writeEntry(rawName: String, relative: String, isDirectory: Boolean, input: InputStream?) {
            entryCount++
            require(entryCount <= MAX_ARCHIVE_ENTRIES) { "Archive exceeds maximum entry limit ($MAX_ARCHIVE_ENTRIES)" }
            val target = File(destination, relative)
            val canonicalTarget = target.canonicalPath
            require(canonicalTarget.startsWith(destPrefix) || (isDirectory && canonicalTarget == canonicalDest)) {
                "Zip entry escapes target directory: $rawName"
            }
            if (isDirectory) {
                target.mkdirs()
                return
            }
            target.parentFile?.mkdirs()
            val stream = input ?: return
            target.outputStream().use { output ->
                val buffer = ByteArray(UpdateUtils.COPY_BUFFER_BYTES)
                while (true) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    totalBytes += read
                    require(totalBytes <= MAX_UNCOMPRESSED_BYTES) { "Archive exceeds maximum uncompressed size" }
                    output.write(buffer, 0, read)
                }
            }
        }
    }

    private fun extractPackage(
        archiveFile: File,
        destination: File,
        pkgName: String,
        artifactKind: ArtifactKind,
    ) {
        destination.mkdirs()
        val limits = ExtractLimits(destination)

        if (artifactKind == ArtifactKind.SOURCE_ZIP) {
            ZipFile(archiveFile).use { zip ->
                val entries = zip.entries().toList()
                val topSegments = entries
                    .mapNotNull { it.name.replace('\\', '/').trimStart('/').substringBefore('/', "").takeIf(String::isNotEmpty) }
                    .toSet()
                val stripPrefix = if (topSegments.size == 1) "${topSegments.first()}/" else ""

                for (entry in entries) {
                    val raw = entry.name.replace('\\', '/')
                    if (stripPrefix.isNotEmpty() && !raw.startsWith(stripPrefix)) continue
                    val rel = raw.removePrefix(stripPrefix).trimStart('/')
                    if (rel.isNotEmpty() && shouldExtract(rel, pkgName, artifactKind)) {
                        if (entry.isDirectory) {
                            limits.writeEntry(entry.name, rel, isDirectory = true, input = null)
                        } else {
                            zip.getInputStream(entry).use { limits.writeEntry(entry.name, rel, isDirectory = false, input = it) }
                        }
                    }
                }
            }
            return
        }

        // Stream WHEELS and YTDLP_ZIPAPP (which begins with a `#!/usr/bin/env python3` shebang
        // rejected by Android 14+'s hardened ZipFile) from the first `PK\x03\x04` header.
        val zipOffset = findZipLocalHeaderOffset(archiveFile)
        require(zipOffset >= 0) { "Downloaded archive does not contain a valid ZIP header" }

        FileInputStream(archiveFile).use { fis ->
            var remaining = zipOffset.toLong()
            while (remaining > 0L) {
                val skipped = fis.skip(remaining)
                if (skipped <= 0L) {
                    if (fis.read() == -1) break
                    remaining--
                } else {
                    remaining -= skipped
                }
            }
            ZipInputStream(BufferedInputStream(fis, UpdateUtils.COPY_BUFFER_BYTES)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val rel = entry.name.replace('\\', '/').trimStart('/')
                    if (rel.isNotEmpty() && shouldExtract(rel, pkgName, artifactKind)) {
                        limits.writeEntry(entry.name, rel, entry.isDirectory, if (entry.isDirectory) null else zis)
                    }
                    zis.closeEntry()
                }
            }
        }
    }

    private fun findZipLocalHeaderOffset(file: File): Int {
        val header = ByteArray(MAX_ZIP_PREAMBLE_BYTES)
        val read = FileInputStream(file).use { it.read(header) }
        for (i in 0..(read - 4)) {
            if (header[i] == 0x50.toByte() && header[i + 1] == 0x4B.toByte() &&
                header[i + 2] == 0x03.toByte() && header[i + 3] == 0x04.toByte()
            ) return i
        }
        return -1
    }

    private fun shouldExtract(relative: String, pkgName: String, kind: ArtifactKind): Boolean {
        val first = relative.substringBefore('/')
        return first == pkgName || (kind == ArtifactKind.WHEEL && first.endsWith(".dist-info"))
    }

    private fun validateExtractedLayout(dir: File, library: PythonLibraryId, pkgName: String) {
        require(File(dir, "$pkgName/__init__.py").isFile) {
            "Archive does not contain a valid '$pkgName' Python package"
        }
        if (library.requiresWheel) {
            val hasDistInfo = dir.listFiles().orEmpty().any {
                it.isDirectory && it.name.endsWith(".dist-info") && File(it, "METADATA").isFile
            }
            require(hasDistInfo) { "Wheel for ${library.displayName} is missing .dist-info metadata" }
        }
    }

    companion object {
        private const val TAG = "PythonOverlayStore"
        private const val OVERRIDES_DIR_NAME = "python_overrides"
        private const val ACTIVE_META_FILE = "active.json"
        private const val QUARANTINE_FILE = "quarantine.json"
        private const val READY_MARKER = ".ready"
        private const val STAGING_DIR = ".staging"
        private const val MAX_ARCHIVE_ENTRIES = 4_000
        private const val MAX_UNCOMPRESSED_BYTES = 80L * 1024L * 1024L
        private const val MAX_QUARANTINE_ENTRIES = 20
        private const val MAX_ZIP_PREAMBLE_BYTES = 512

        /**
         * Called by [com.socialdl.src.core.python.PythonBootstrap] right after `Python.start()`.
         * Enforces APK-upgrade version floors and returns a JSON array of active overlay paths.
         */
        internal fun buildBootOverlayPayload(context: Context): String? {
            val store = PythonOverlayStore(context)
            val paths = PythonLibraryId.entries.mapNotNull { library ->
                val active = store.pruneIfSupersededByBundled(library) ?: return@mapNotNull null
                File(store.libraryRoot(library), active.dirName).takeIf(File::isDirectory)?.absolutePath
            }
            return paths.takeIf { it.isNotEmpty() }?.let { UpdateUtils.json.encodeToString(it) }
        }
    }
}
