package com.socialdl.src.core.python.updater

import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.model.PythonLibraryId
import com.socialdl.src.core.python.BuildConfig
import com.socialdl.src.core.settings.AUTO_UPDATE_LAUNCH_COOLDOWN_MS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest

/** Decouples `:core:python` from `:core:database` so auto-updates skip during active downloads. */
fun interface ActiveDownloadsGuard {
    suspend fun hasActiveDownloads(): Boolean
}

/** Schedules or cancels the 24-hour periodic WorkManager update job (bound in `:app`). */
fun interface LibraryUpdateWorkScheduler {
    fun sync(enabled: Boolean)
}

enum class GitForge(val host: String, val apiBase: String) {
    GITHUB("github.com", "https://api.github.com"),
    CODEBERG("codeberg.org", "https://codeberg.org/api/v1");

    val webBase: String get() = "https://$host"

    fun releaseDownloadUrl(repo: RepoRef, tag: String, assetName: String, base: String = webBase): String =
        "$base/${repo.slug}/releases/download/$tag/$assetName"

    fun tagArchiveUrl(repo: RepoRef, tag: String, base: String = webBase): String = when (this) {
        GITHUB -> "$base/${repo.slug}/archive/refs/tags/$tag.zip"
        CODEBERG -> "$base/${repo.slug}/archive/$tag.zip"
    }

    fun branchArchiveUrl(repo: RepoRef, branch: String, base: String = webBase): String = when (this) {
        GITHUB -> "$base/${repo.slug}/archive/refs/heads/$branch.zip"
        CODEBERG -> "$base/${repo.slug}/archive/$branch.zip"
    }
}

data class RepoRef(val forge: GitForge, val owner: String, val repo: String) {
    val slug: String get() = "$owner/$repo"
    val webUrl: String get() = "${forge.webBase}/$slug"
}

data class PythonLibrarySpec(
    val pythonPackage: String,
    val officialForge: GitForge,
    val defaultBranch: String,
)

object PythonLibraryCatalog {
    val SOCIALDL_APP_REPO = RepoRef(GitForge.GITHUB, "SouravDutta2206", "SocialDL")

    private val specs: Map<PythonLibraryId, PythonLibrarySpec> = mapOf(
        PythonLibraryId.YT_DLP to PythonLibrarySpec("yt_dlp", GitForge.GITHUB, "master"),
        PythonLibraryId.YT_DLP_EJS to PythonLibrarySpec("yt_dlp_ejs", GitForge.GITHUB, "main"),
        PythonLibraryId.GALLERY_DL to PythonLibrarySpec("gallery_dl", GitForge.CODEBERG, "master"),
        PythonLibraryId.INSTALOADER to PythonLibrarySpec("instaloader", GitForge.GITHUB, "master"),
    )

    fun specFor(library: PythonLibraryId): PythonLibrarySpec = specs.getValue(library)

    fun pythonVersion(): String = BuildConfig.PYTHON_VERSION

    fun bundledVersion(library: PythonLibraryId): String = when (library) {
        PythonLibraryId.YT_DLP -> BuildConfig.BUNDLED_YT_DLP_VERSION
        PythonLibraryId.YT_DLP_EJS -> BuildConfig.BUNDLED_YT_DLP_EJS_VERSION
        PythonLibraryId.GALLERY_DL -> BuildConfig.BUNDLED_GALLERY_DL_VERSION
        PythonLibraryId.INSTALOADER -> BuildConfig.BUNDLED_INSTALOADER_VERSION
    }

    fun officialRepo(library: PythonLibraryId, channel: LibraryChannel): RepoRef = when (library) {
        PythonLibraryId.YT_DLP -> when (channel) {
            LibraryChannel.NIGHTLY -> RepoRef(GitForge.GITHUB, "yt-dlp", "yt-dlp-nightly-builds")
            LibraryChannel.MASTER -> RepoRef(GitForge.GITHUB, "yt-dlp", "yt-dlp-master-builds")
            else -> RepoRef(GitForge.GITHUB, "yt-dlp", "yt-dlp")
        }
        PythonLibraryId.YT_DLP_EJS -> RepoRef(GitForge.GITHUB, "yt-dlp", "ejs")
        PythonLibraryId.GALLERY_DL -> RepoRef(GitForge.CODEBERG, "mikf", "gallery-dl")
        PythonLibraryId.INSTALOADER -> RepoRef(GitForge.GITHUB, "instaloader", "instaloader")
    }
}

/**
 * Compares calver (`2026.12.04.051144`), semver (`1.32.21`), and PEP-440 pre-release tags
 * (`4.16b1` < `4.16rc1` < `4.16` < `4.16.1`).
 */
object VersionComparator {
    private val VERSION_RE = Regex(
        """^(\d+(?:\.\d+)*)(?:[.\-]?(a|alpha|b|beta|rc|dev|post)(\d*))?$""",
        RegexOption.IGNORE_CASE,
    )
    private val STAGE_RANKS = mapOf(
        "dev" to -4, "a" to -3, "alpha" to -3, "b" to -2, "beta" to -2, "rc" to -1, "" to 0, "post" to 1
    )

    fun normalizeTag(raw: String): String = raw.trim().removePrefix("v").removePrefix("V")

    fun compare(a: String, b: String): Int {
        val normA = normalizeTag(a)
        val normB = normalizeTag(b)
        if (normA == normB) return 0

        val pa = parse(normA)
        val pb = parse(normB)
        if (pa != null && pb != null) {
            for (i in 0 until maxOf(pa.first.size, pb.first.size)) {
                val cmp = pa.first.getOrElse(i) { 0L }.compareTo(pb.first.getOrElse(i) { 0L })
                if (cmp != 0) return cmp
            }
            if (pa.second != pb.second) return pa.second.compareTo(pb.second)
            return pa.third.compareTo(pb.third)
        }
        return normA.compareTo(normB, ignoreCase = true)
    }

    fun isNewer(candidate: String, current: String): Boolean = compare(candidate, current) > 0

    private fun parse(normalized: String): Triple<List<Long>, Int, Long>? {
        val match = VERSION_RE.matchEntire(normalized) ?: return null
        val nums = match.groupValues[1].split('.').map { it.toLongOrNull() ?: return null }
        val rank = STAGE_RANKS[match.groupValues[2].lowercase()] ?: return null
        val stageNum = match.groupValues[3].toLongOrNull() ?: 0L
        return Triple(nums, rank, stageNum)
    }
}

data class ParsedCustomRepo(val repo: RepoRef, val ref: String?)

/**
 * Validates and normalizes user-entered GitHub/Codeberg fork URLs or `owner/repo` shorthand.
 */
object CustomRepoParser {
    private val SAFE_SLUG_RE = Regex("""^[A-Za-z0-9_.\-]+$""")
    private val SAFE_REF_RE = Regex("""^[A-Za-z0-9_.\-/]+$""")

    fun parse(
        rawUrl: String,
        explicitRef: String? = null,
        defaultForge: GitForge = GitForge.GITHUB,
    ): Result<ParsedCustomRepo> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return fail("Enter a GitHub or Codeberg repository URL")

        val cleanExplicitRef = explicitRef?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanExplicitRef != null && !isSafeRef(cleanExplicitRef)) {
            return fail("Branch or tag contains invalid characters")
        }

        val normalized = when {
            "://" in trimmed -> trimmed
            trimmed.startsWith("github.com", ignoreCase = true) ||
                trimmed.startsWith("codeberg.org", ignoreCase = true) ||
                trimmed.startsWith("www.", ignoreCase = true) -> "https://$trimmed"
            else -> {
                val parts = trimmed.trim('/').split('/').filter { it.isNotEmpty() }
                if (parts.size != 2) {
                    return fail("Enter a full https://github.com/owner/repo or https://codeberg.org/owner/repo URL")
                }
                "https://${defaultForge.host}/${parts[0]}/${parts[1]}"
            }
        }

        val uri = runCatching { URI(normalized) }.getOrNull() ?: return fail("Invalid repository URL")
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return fail("Only HTTPS repository URLs are supported")
        }

        val host = (uri.host ?: "").lowercase().removePrefix("www.")
        val forge = GitForge.entries.firstOrNull { it.host == host }
            ?: return fail("Only github.com and codeberg.org repositories are supported")

        val segments = (uri.path ?: "").split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.size < 2) return fail("URL must include both owner and repository name")

        val owner = segments[0]
        val repoName = segments[1].removeSuffix(".git")
        if (!isSafeSlug(owner) || !isSafeSlug(repoName)) {
            return fail("Repository owner or name contains invalid characters")
        }

        val finalRef = cleanExplicitRef ?: extractRef(forge, segments.drop(2))
        if (finalRef != null && !isSafeRef(finalRef)) {
            return fail("Branch or tag contains invalid characters")
        }

        return Result.success(ParsedCustomRepo(RepoRef(forge, owner, repoName), finalRef))
    }

    private fun extractRef(forge: GitForge, rest: List<String>): String? = when {
        rest.size >= 3 && rest[0] == "releases" && rest[1] == "tag" -> rest.drop(2).joinToString("/")
        forge == GitForge.GITHUB && rest.size >= 2 && rest[0] == "tree" -> rest.drop(1).joinToString("/")
        forge == GitForge.CODEBERG && rest.size >= 3 && rest[0] == "src" && (rest[1] == "branch" || rest[1] == "tag") ->
            rest.drop(2).joinToString("/")
        else -> null
    }

    private fun isSafeSlug(value: String): Boolean =
        value.isNotEmpty() && value != "." && value != ".." && SAFE_SLUG_RE.matches(value)

    private fun isSafeRef(value: String): Boolean =
        value.isNotEmpty() && !value.startsWith("/") && !value.endsWith("/") && ".." !in value && SAFE_REF_RE.matches(value)

    private fun fail(reason: String): Result<ParsedCustomRepo> = Result.failure(IllegalArgumentException(reason))
}

internal object UpdateUtils {
    const val USER_AGENT = "SocialDL-Updater/1.0"
    const val COPY_BUFFER_BYTES = 32 * 1024

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun requestBuilder(url: String): Request.Builder =
        Request.Builder().url(url).header("User-Agent", USER_AGENT)

    fun isLaunchCooldownActive(lastCheckedAt: Long, now: Long = System.currentTimeMillis()): Boolean =
        lastCheckedAt > 0L && (now - lastCheckedAt) in 0 until AUTO_UPDATE_LAUNCH_COOLDOWN_MS

    fun isValidSha256(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    fun sanitizeFileName(raw: String, maxLength: Int = 80): String =
        raw.replace(Regex("""[^A-Za-z0-9_.\-]"""), "_").take(maxLength)

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Streams [url] into [destFile] with cooperative cancellation and optional progress callback. */
    suspend fun downloadToFile(
        httpClient: OkHttpClient,
        url: String,
        destFile: File,
        expectedBytes: Long = 0L,
        onProgress: ((Float) -> Unit)? = null,
    ) {
        val context = currentCoroutineContext()
        httpClient.newCall(requestBuilder(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Download failed (HTTP ${response.code})")
            val body = response.body ?: throw IOException("Empty response body")
            val total = body.contentLength().takeIf { it > 0L } ?: expectedBytes
            var downloaded = 0L

            body.byteStream().use { input ->
                destFile.outputStream().use { output ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        if (!context.isActive) throw CancellationException("Download cancelled")
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (onProgress != null && total > 0L) {
                            onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
        }
    }
}
