package com.socialdl.src.core.python.updater

import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.AppReleaseInfo
import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.model.PythonLibraryId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

enum class ArtifactKind {
    /** Single-file yt-dlp zipapp (`yt-dlp` asset with `#!/usr/bin/env python3` preamble). */
    YTDLP_ZIPAPP,
    /** Pure-Python wheel (`*-none-any.whl`) containing package + `.dist-info/`. */
    WHEEL,
    /** Git forge source archive zip containing `<repo>-<ref>/<pkg>/...`. */
    SOURCE_ZIP,
}

data class ResolvedArtifact(
    val version: String,
    val downloadUrl: String,
    val artifactKind: ArtifactKind,
    val expectedSha256: String? = null,
    val commitSha: String? = null,
    val ref: String? = null,
    val sourceRepo: RepoRef,
    /** Non-null if yt-dlp's `_update_spec` locked updates to a max tag for Python 3.11. */
    val pythonLockCapTag: String? = null,
)

/**
 * Resolves latest releases, branch archives, checksums, and `_update_spec` rules from
 * GitHub and Codeberg without touching PyPI.
 *
 * Uses `/releases/latest` HTTP redirects and ETag caching to stay well within API rate limits.
 */
@Singleton
class ForgeReleaseResolver internal constructor(
    private val httpClient: OkHttpClient,
    private val baseUrlOverride: String? = null,
) {
    @Inject
    constructor(httpClient: OkHttpClient) : this(httpClient, baseUrlOverride = null)

    private val tag = "ForgeReleaseResolver"
    private fun webBase(forge: GitForge): String = baseUrlOverride?.trimEnd('/') ?: forge.webBase
    private fun apiBase(forge: GitForge): String = baseUrlOverride?.trimEnd('/') ?: forge.apiBase

    private val noRedirectClient: OkHttpClient = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** Cached url -> (ETag, body) for REST API GETs so `304 Not Modified` avoids rate limits. */
    private val etagCache = ConcurrentHashMap<String, Pair<String, String>>()

    @Serializable
    private data class ForgeAssetDto(
        val name: String,
        @SerialName("browser_download_url") val downloadUrl: String = "",
        val size: Long = 0L,
        val digest: String? = null,
    )

    @Serializable
    private data class ForgeReleaseDto(
        @SerialName("tag_name") val tagName: String = "",
        val prerelease: Boolean = false,
        val draft: Boolean = false,
        @SerialName("html_url") val htmlUrl: String = "",
        val assets: List<ForgeAssetDto> = emptyList(),
    )

    @Serializable
    private data class ForgeRepoDto(
        @SerialName("default_branch") val defaultBranch: String = "main",
    )

    @Serializable
    private data class ForgeBranchDto(val commit: ForgeCommitRef? = null)

    @Serializable
    private data class ForgeCommitRef(val sha: String = "", val id: String = "") {
        val headSha: String? get() = sha.ifBlank { id }.takeIf { it.isNotBlank() }
    }

    fun resolveOfficial(
        library: PythonLibraryId,
        channel: LibraryChannel,
        pythonVersion: String = PythonLibraryCatalog.pythonVersion(),
    ): Result<ResolvedArtifact> = runResolve("${library.id} ($channel)", "Failed to check ${library.displayName} updates") {
        val repo = PythonLibraryCatalog.officialRepo(library, channel)
        val spec = PythonLibraryCatalog.specFor(library)
        when (library) {
            PythonLibraryId.YT_DLP -> resolveOfficialYtDlp(repo, pythonVersion)
            PythonLibraryId.YT_DLP_EJS -> resolveMandatoryWheelRelease(library, spec, repo, explicitRef = null)
            PythonLibraryId.GALLERY_DL -> when (channel) {
                LibraryChannel.MASTER -> resolveBranchTip(repo, spec.defaultBranch)
                else -> resolveOfficialGalleryDl(repo)
            }
            PythonLibraryId.INSTALOADER -> when (channel) {
                LibraryChannel.PRERELEASE -> {
                    val latest = fetchReleasesList(repo).firstOrNull { !it.draft && it.tagName.isNotBlank() }
                        ?: error("No Instaloader releases found")
                    sourceZipArtifact(repo, latest.tagName)
                }
                LibraryChannel.MASTER -> resolveBranchTip(repo, spec.defaultBranch)
                else -> {
                    val latestTag = fetchLatestTagViaRedirect(repo)
                        ?: error("Could not determine latest Instaloader release")
                    sourceZipArtifact(repo, latestTag)
                }
            }
        }
    }

    fun resolveCustom(
        library: PythonLibraryId,
        parsed: ParsedCustomRepo,
    ): Result<ResolvedArtifact> = runResolve("custom ${library.id} (${parsed.repo.slug})", "Failed to resolve custom repository ${parsed.repo.slug}") {
        val repo = parsed.repo
        val explicitRef = parsed.ref
        val spec = PythonLibraryCatalog.specFor(library)

        if (library.requiresWheel) {
            return@runResolve resolveMandatoryWheelRelease(library, spec, repo, explicitRef)
        }

        val release = if (explicitRef != null) fetchReleaseByTag(repo, explicitRef) else fetchLatestReleaseApi(repo)
        if (release != null && release.tagName.isNotBlank()) {
            val matched = pickPreferredReleaseAsset(library, spec, release)
            return@runResolve if (matched != null) {
                val (asset, kind) = matched
                ResolvedArtifact(
                    version = VersionComparator.normalizeTag(release.tagName),
                    downloadUrl = asset.downloadUrl,
                    artifactKind = kind,
                    expectedSha256 = extractSha256(release, asset),
                    ref = release.tagName,
                    sourceRepo = repo,
                )
            } else {
                sourceZipArtifact(repo, release.tagName)
            }
        }

        val branch = explicitRef ?: fetchDefaultBranch(repo) ?: spec.defaultBranch
        resolveBranchTip(repo, branch)
    }

    /** Checks `SouravDutta2206/SocialDL` GitHub Releases for a newer stable APK matching [deviceAbi]. */
    fun resolveAppUpdate(currentVersion: String, deviceAbi: String): Result<AppReleaseInfo?> = runCatching {
        val repo = PythonLibraryCatalog.SOCIALDL_APP_REPO
        val candidate = fetchLatestReleaseApi(repo)
            ?.takeIf { !it.draft && !it.prerelease && it.tagName.isNotBlank() }
            ?: return@runCatching null

        val candidateVersion = VersionComparator.normalizeTag(candidate.tagName)
        if (!VersionComparator.isNewer(candidateVersion, currentVersion)) return@runCatching null

        val apks = candidate.assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        val abiRegex = Regex("""(^|-)${Regex.escape(deviceAbi)}(-|\.)""", RegexOption.IGNORE_CASE)
        val apkAsset = apks.firstOrNull { abiRegex.containsMatchIn(it.name) }
            ?: apks.firstOrNull { it.name.contains("universal", ignoreCase = true) }

        AppReleaseInfo(
            version = candidateVersion,
            apkDownloadUrl = apkAsset?.downloadUrl?.takeIf { it.isNotBlank() },
            apkAssetName = apkAsset?.name,
            apkSizeBytes = apkAsset?.size ?: 0L,
            expectedSha256 = apkAsset?.let { extractSha256(candidate, it) },
            releaseHtmlUrl = candidate.htmlUrl.ifBlank { "${webBase(repo.forge)}/${repo.slug}/releases/tag/${candidate.tagName}" },
        )
    }

    // ── Per-library resolution ───────────────────────────────────────────────

    private fun resolveOfficialYtDlp(repo: RepoRef, pythonVersion: String): ResolvedArtifact {
        val latestTag = fetchLatestTagViaRedirect(repo)
            ?: error("Could not determine latest yt-dlp release from ${repo.slug}")

        val base = webBase(repo.forge)
        val lockCap = fetchOptionalText(repo.forge.releaseDownloadUrl(repo, latestTag, "_update_spec", base))
            ?.let { parseYtDlpPythonLock(it, repo.slug, pythonVersion) }
        val targetTag = if (lockCap != null && VersionComparator.isNewer(latestTag, lockCap)) lockCap else latestTag
        val sha256 = fetchOptionalText(repo.forge.releaseDownloadUrl(repo, targetTag, "SHA2-256SUMS", base))
            ?.let { parseChecksumForFile(it, "yt-dlp") }

        return ResolvedArtifact(
            version = VersionComparator.normalizeTag(targetTag),
            downloadUrl = repo.forge.releaseDownloadUrl(repo, targetTag, "yt-dlp", base),
            artifactKind = ArtifactKind.YTDLP_ZIPAPP,
            expectedSha256 = sha256,
            ref = targetTag,
            sourceRepo = repo,
            pythonLockCapTag = lockCap,
        )
    }

    private fun resolveOfficialGalleryDl(repo: RepoRef): ResolvedArtifact {
        val latestTag = fetchLatestTagViaRedirect(repo)
            ?: error("Could not determine latest gallery-dl release from Codeberg")
        val version = VersionComparator.normalizeTag(latestTag)
        val wheelName = "gallery_dl-$version-py3-none-any.whl"
        val base = webBase(repo.forge)
        val wheelUrl = repo.forge.releaseDownloadUrl(repo, latestTag, wheelName, base)

        if (headExists(wheelUrl)) {
            val sha256 = fetchOptionalText(repo.forge.releaseDownloadUrl(repo, latestTag, "SHA256SUMS", base))
                ?.let { parseChecksumForFile(it, wheelName) }
            return ResolvedArtifact(
                version = version,
                downloadUrl = wheelUrl,
                artifactKind = ArtifactKind.WHEEL,
                expectedSha256 = sha256,
                ref = latestTag,
                sourceRepo = repo,
            )
        }
        return sourceZipArtifact(repo, latestTag)
    }

    private fun resolveMandatoryWheelRelease(
        library: PythonLibraryId,
        spec: PythonLibrarySpec,
        repo: RepoRef,
        explicitRef: String?,
    ): ResolvedArtifact {
        val release = (if (explicitRef != null) fetchReleaseByTag(repo, explicitRef) else fetchLatestReleaseApi(repo))
            ?: error("No release found in ${repo.slug}. ${library.displayName} requires a published release with a .whl asset.")

        val wheelAsset = findWheelAsset(library, spec, release.assets)
            ?: error(
                "No .whl asset found in ${repo.slug} (${release.tagName}). " +
                    "${library.displayName} requires a prebuilt pure-Python wheel (.whl) because raw repository source is not compiled."
            )

        return ResolvedArtifact(
            version = VersionComparator.normalizeTag(release.tagName),
            downloadUrl = wheelAsset.downloadUrl,
            artifactKind = ArtifactKind.WHEEL,
            expectedSha256 = extractSha256(release, wheelAsset),
            ref = release.tagName,
            sourceRepo = repo,
        )
    }

    private fun resolveBranchTip(repo: RepoRef, branch: String): ResolvedArtifact {
        val sha = fetchBranchHeadSha(repo, branch)
            ?: error("Branch '$branch' was not found in ${repo.slug} (${repo.forge.host})")
        return ResolvedArtifact(
            version = "$branch@${sha.take(8)}",
            downloadUrl = repo.forge.branchArchiveUrl(repo, branch, webBase(repo.forge)),
            artifactKind = ArtifactKind.SOURCE_ZIP,
            commitSha = sha,
            ref = branch,
            sourceRepo = repo,
        )
    }

    private fun sourceZipArtifact(repo: RepoRef, tag: String): ResolvedArtifact = ResolvedArtifact(
        version = VersionComparator.normalizeTag(tag),
        downloadUrl = repo.forge.tagArchiveUrl(repo, tag, webBase(repo.forge)),
        artifactKind = ArtifactKind.SOURCE_ZIP,
        ref = tag,
        sourceRepo = repo,
    )

    // ── Forge HTTP helpers ───────────────────────────────────────────────────

    private inline fun runResolve(
        label: String,
        fallbackMessage: String,
        block: () -> ResolvedArtifact,
    ): Result<ResolvedArtifact> = try {
        Result.success(block())
    } catch (e: IOException) {
        Logger.w(tag, "Network error resolving $label: ${e.message}")
        Result.failure(IOException("Network error: ${e.message ?: "check your connection"}", e))
    } catch (e: Exception) {
        Logger.e(tag, "Error resolving $label", e)
        Result.failure(IllegalStateException(e.message ?: fallbackMessage, e))
    }

    private fun fetchLatestTagViaRedirect(repo: RepoRef): String? {
        val request = UpdateUtils.requestBuilder("${webBase(repo.forge)}/${repo.slug}/releases/latest").get().build()
        noRedirectClient.newCall(request).execute().use { response ->
            if (response.code in 300..399) {
                val location = response.header("Location") ?: return null
                val marker = "/releases/tag/"
                val idx = location.indexOf(marker)
                if (idx >= 0) {
                    val tag = location.substring(idx + marker.length)
                        .substringBefore('?').substringBefore('#').trim('/')
                    if (tag.isNotEmpty()) return tag
                }
            }
        }
        return fetchLatestReleaseApi(repo)?.tagName?.takeIf { it.isNotBlank() }
    }

    private fun headExists(url: String): Boolean = runCatching {
        httpClient.newCall(UpdateUtils.requestBuilder(url).head().build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    private fun fetchOptionalText(url: String): String? = runCatching {
        httpClient.newCall(UpdateUtils.requestBuilder(url).get().build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body?.string() else null
        }
    }.getOrNull()

    private fun apiGet(url: String): String? {
        val cached = etagCache[url]
        val builder = UpdateUtils.requestBuilder(url).header("Accept", "application/json")
        if (cached != null) builder.header("If-None-Match", cached.first)

        httpClient.newCall(builder.build()).execute().use { resp ->
            if (resp.code == 304 && cached != null) return cached.second
            if (resp.code == 404) return null
            if (resp.code == 403 || resp.code == 429) {
                throw IOException("Rate-limited by ${resp.request.url.host} (HTTP ${resp.code}). Try again later.")
            }
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code} from ${resp.request.url.host}")
            val body = resp.body?.string() ?: return null
            resp.header("ETag")?.let { etag -> etagCache[url] = etag to body }
            return body
        }
    }

    private inline fun <reified T> apiGetJson(url: String): T? =
        apiGet(url)?.let { UpdateUtils.json.decodeFromString<T>(it) }

    private fun fetchLatestReleaseApi(repo: RepoRef): ForgeReleaseDto? =
        apiGetJson("${apiBase(repo.forge)}/repos/${repo.slug}/releases/latest")

    private fun fetchReleaseByTag(repo: RepoRef, tag: String): ForgeReleaseDto? =
        apiGetJson("${apiBase(repo.forge)}/repos/${repo.slug}/releases/tags/$tag")

    private fun fetchReleasesList(repo: RepoRef): List<ForgeReleaseDto> {
        val param = if (repo.forge == GitForge.GITHUB) "per_page=10" else "limit=10"
        return apiGetJson<List<ForgeReleaseDto>>("${apiBase(repo.forge)}/repos/${repo.slug}/releases?$param").orEmpty()
    }

    private fun fetchDefaultBranch(repo: RepoRef): String? = runCatching {
        apiGetJson<ForgeRepoDto>("${apiBase(repo.forge)}/repos/${repo.slug}")?.defaultBranch?.takeIf { it.isNotBlank() }
    }.getOrNull()

    private fun fetchBranchHeadSha(repo: RepoRef, branch: String): String? =
        apiGetJson<ForgeBranchDto>("${apiBase(repo.forge)}/repos/${repo.slug}/branches/$branch")?.commit?.headSha

    private fun pickPreferredReleaseAsset(
        library: PythonLibraryId,
        spec: PythonLibrarySpec,
        release: ForgeReleaseDto,
    ): Pair<ForgeAssetDto, ArtifactKind>? {
        if (library == PythonLibraryId.YT_DLP) {
            release.assets.firstOrNull { it.name == "yt-dlp" && it.downloadUrl.isNotBlank() }
                ?.let { return it to ArtifactKind.YTDLP_ZIPAPP }
        }
        return findWheelAsset(library, spec, release.assets)?.let { it to ArtifactKind.WHEEL }
    }

    private fun findWheelAsset(
        library: PythonLibraryId,
        spec: PythonLibrarySpec,
        assets: List<ForgeAssetDto>,
    ): ForgeAssetDto? {
        val pureWheels = assets.filter { it.downloadUrl.isNotBlank() && it.name.endsWith("-none-any.whl", ignoreCase = true) }
        return pureWheels.firstOrNull {
            it.name.startsWith("${spec.pythonPackage}-", ignoreCase = true) ||
                it.name.startsWith("${library.id}-", ignoreCase = true)
        } ?: pureWheels.firstOrNull()
    }

    private fun extractSha256(release: ForgeReleaseDto, asset: ForgeAssetDto): String? {
        parseDigestSha256(asset.digest)?.let { return it }
        val sumsAsset = release.assets.firstOrNull {
            it.name.equals("SHA2-256SUMS", ignoreCase = true) ||
                it.name.equals("SHA256SUMS", ignoreCase = true) ||
                it.name.equals("SHA256SUMS.txt", ignoreCase = true)
        } ?: return null
        return fetchOptionalText(sumsAsset.downloadUrl)?.let { parseChecksumForFile(it, asset.name) }
    }

    companion object {
        private val WHITESPACE_RE = Regex("""\s+""")

        internal fun parseDigestSha256(digest: String?): String? {
            val trimmed = digest?.trim() ?: return null
            if (!trimmed.startsWith("sha256:", ignoreCase = true)) return null
            return trimmed.substringAfter(':').trim().lowercase().takeIf(UpdateUtils::isValidSha256)
        }

        internal fun parseChecksumForFile(sumsText: String, fileName: String): String? {
            for (rawLine in sumsText.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(WHITESPACE_RE, limit = 2)
                if (parts.size < 2) continue
                val hash = parts[0].lowercase()
                val name = parts[1].trim().removePrefix("*").substringAfterLast('/')
                if (name == fileName && UpdateUtils.isValidSha256(hash)) return hash
            }
            return null
        }

        /**
         * Parses yt-dlp's `_update_spec` lines (`lockV2 yt-dlp/yt-dlp <tag> <variantRe> <envRe>`)
         * and returns the lowest matching lock tag for [repoSlug] + `zip` + `Python <pythonVersion>`.
         */
        internal fun parseYtDlpPythonLock(specText: String, repoSlug: String, pythonVersion: String): String? {
            val runtimeDescriptor = "Python $pythonVersion"
            var matchedCap: String? = null
            for (rawLine in specText.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val tokens = line.split(WHITESPACE_RE, limit = 5)
                if (tokens.size < 5 || tokens[0] != "lockV2" || !tokens[1].equals(repoSlug, ignoreCase = true)) continue
                val variantOk = runCatching { Regex(tokens[3]).containsMatchIn("zip") }.getOrDefault(false)
                val envOk = runCatching { Regex(tokens[4]).containsMatchIn(runtimeDescriptor) }.getOrDefault(false)
                if (variantOk && envOk && (matchedCap == null || VersionComparator.compare(tokens[2], matchedCap) < 0)) {
                    matchedCap = tokens[2]
                }
            }
            return matchedCap
        }
    }
}
