package com.socialdl.src.core.python.updater

import android.content.Context
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.model.LibraryRuntimeState
import com.socialdl.src.core.model.LibrarySourceConfig
import com.socialdl.src.core.model.LibraryUpdateOutcome
import com.socialdl.src.core.model.PythonLibraryId
import com.socialdl.src.core.python.PythonEngine
import com.socialdl.src.core.settings.AppSettings
import com.socialdl.src.core.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class HotReloadResponse(
    val ok: Boolean = false,
    val version: String? = null,
    val error: String? = null,
)

/**
 * Coordinates checking, downloading, staging, and live hot-reloading all 4 pure-Python
 * libraries (`yt-dlp`, `yt-dlp-ejs`, `gallery-dl`, `instaloader`) inside Chaquopy.
 */
@Singleton
class PythonLibraryUpdateManager internal constructor(
    private val cacheRoot: File,
    private val httpClient: OkHttpClient,
    private val settingsRepository: SettingsRepository,
    private val resolver: ForgeReleaseResolver,
    private val overlayStore: PythonOverlayStore,
    private val pythonEngine: PythonEngine,
    private val activeDownloadsGuard: ActiveDownloadsGuard,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        httpClient: OkHttpClient,
        settingsRepository: SettingsRepository,
        resolver: ForgeReleaseResolver,
        overlayStore: PythonOverlayStore,
        pythonEngine: PythonEngine,
        activeDownloadsGuard: ActiveDownloadsGuard,
    ) : this(
        cacheRoot = File(context.cacheDir, "python_updates"),
        httpClient = httpClient,
        settingsRepository = settingsRepository,
        resolver = resolver,
        overlayStore = overlayStore,
        pythonEngine = pythonEngine,
        activeDownloadsGuard = activeDownloadsGuard,
    )

    private val tag = "PythonLibUpdater"
    private val perLibraryMutexes = PythonLibraryId.entries.associateWith { Mutex() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _libraryStates = MutableStateFlow(
        PythonLibraryId.entries.associateWith { library ->
            buildState(library, LibrarySourceConfig(library.defaultChannel), overlayStore.readActive(library))
        }
    )
    val libraryStates: StateFlow<Map<PythonLibraryId, LibraryRuntimeState>> = _libraryStates.asStateFlow()

    init {
        scope.launch {
            settingsRepository.appSettings.collect { syncStates(it, prune = false) }
        }
    }

    /** Refreshes state snapshots from disk + DataStore, pruning stale release overrides. */
    suspend fun refreshStates() {
        syncStates(settingsRepository.appSettings.first(), prune = true)
    }

    /** Switches a library's official channel and immediately updates + hot-reloads it. */
    suspend fun selectChannel(library: PythonLibraryId, channel: LibraryChannel): LibraryUpdateOutcome {
        require(channel in library.supportedChannels) {
            "Channel $channel is not supported by ${library.displayName}"
        }
        settingsRepository.updateLibrarySource(library) { it.copy(channel = channel) }
        return updateLibrary(library, respectQuarantine = false, checkCoupledEjs = true)
    }

    /**
     * Validates and applies a custom GitHub/Codeberg fork URL (+ optional branch/tag).
     * Leaves the working library and saved source untouched if validation or install fails.
     */
    suspend fun applyCustomFork(
        library: PythonLibraryId,
        rawRepoUrl: String,
        explicitRef: String? = null,
    ): LibraryUpdateOutcome {
        val forge = PythonLibraryCatalog.specFor(library).officialForge
        val parsed = CustomRepoParser.parse(rawRepoUrl, explicitRef, forge).getOrElse { err ->
            val msg = err.message ?: "Invalid repository URL"
            updateState(library) { it.copy(isUpdating = false, lastError = msg) }
            return LibraryUpdateOutcome.Failed(library, msg)
        }

        val currentConfig = settingsRepository.appSettings.first().sourceConfigFor(library)
        val candidateConfig = currentConfig.copy(
            channel = LibraryChannel.CUSTOM,
            customRepoUrl = parsed.repo.webUrl,
            customRef = parsed.ref,
        )

        val outcome = updateLibrary(
            library = library,
            overrideConfig = candidateConfig,
            respectQuarantine = false,
            checkCoupledEjs = false,
        )
        if (outcome !is LibraryUpdateOutcome.Failed) {
            settingsRepository.updateLibrarySource(library) {
                it.copy(
                    channel = LibraryChannel.CUSTOM,
                    customRepoUrl = parsed.repo.webUrl,
                    customRef = parsed.ref,
                )
            }
        }
        return outcome
    }

    /** Runs auto-updates for every library with `autoUpdateEnabled == true`. */
    suspend fun runAutoUpdates(
        enforceCooldown: Boolean,
        skipIfDownloadsActive: Boolean = true,
    ): List<LibraryUpdateOutcome> {
        val settings = settingsRepository.appSettings.first()
        if (!settings.anyLibraryAutoUpdateEnabled) return emptyList()
        if (enforceCooldown && UpdateUtils.isLaunchCooldownActive(settings.lastLibraryAutoUpdateCheckAt, clock())) {
            Logger.d(tag, "Skipping launch library auto-update: cooldown active")
            return emptyList()
        }
        if (skipIfDownloadsActive && activeDownloadsGuard.hasActiveDownloads()) {
            Logger.i(tag, "Skipping library auto-update while downloads are active/queued")
            return emptyList()
        }

        val outcomes = PythonLibraryId.entries
            .filter { settings.sourceConfigFor(it).autoUpdateEnabled }
            .map { library -> updateLibrary(library, respectQuarantine = true, checkCoupledEjs = false) }

        if (outcomes.isNotEmpty()) {
            settingsRepository.setLastLibraryAutoUpdateCheckAt(clock())
        }
        return outcomes
    }

    /** Checks, downloads, verifies, stages, and live hot-reloads one library. */
    suspend fun updateLibrary(
        library: PythonLibraryId,
        overrideConfig: LibrarySourceConfig? = null,
        respectQuarantine: Boolean = false,
        checkCoupledEjs: Boolean = true,
    ): LibraryUpdateOutcome = perLibraryMutexes.getValue(library).withLock {
        withContext(Dispatchers.IO) {
            val config = overrideConfig ?: settingsRepository.appSettings.first().sourceConfigFor(library)
            val bundledVersion = PythonLibraryCatalog.bundledVersion(library)
            val previousActive = overlayStore.pruneIfSupersededByBundled(library)
            val previousDir = overlayStore.activeDirectory(library)
            val previousVersion = previousActive?.version ?: bundledVersion

            updateState(library) { it.copy(isUpdating = true, lastError = null) }
            try {
                val artifact = resolveTarget(library, config).getOrElse { err ->
                    return@withContext fail(library, err.message ?: "Failed to check updates")
                }

                val checkedAt = clock()
                settingsRepository.updateLibrarySource(library) { it.copy(lastCheckedAt = checkedAt) }

                val quarantineKey = "${artifact.sourceRepo.slug}:${artifact.version}:${artifact.commitSha.orEmpty()}"
                if (respectQuarantine && overlayStore.isQuarantined(library, quarantineKey)) {
                    val notice = "Skipped ${artifact.version} (previously failed verification)"
                    updateState(library) {
                        it.copy(
                            isUpdating = false,
                            lastError = null,
                            lastNotice = notice,
                            sourceConfig = it.sourceConfig.copy(lastCheckedAt = checkedAt),
                        )
                    }
                    return@withContext LibraryUpdateOutcome.NoChange(library, notice)
                }

                // Already on the exact target release/commit?
                if (isAlreadyInstalled(config, previousActive, bundledVersion, artifact)) {
                    val lockNotice = artifact.pythonLockCapTag?.let {
                        "Up to date (locked at $it for Python ${PythonLibraryCatalog.pythonVersion()})"
                    }
                    setSuccess(library, config, previousActive, checkedAt, lockNotice)
                    val msg = lockNotice ?: "${library.displayName} is up to date ($previousVersion)"
                    return@withContext LibraryUpdateOutcome.NoChange(library, msg)
                }

                // Official release channel <= bundled: revert cleanly to bundled copy if overridden.
                val isOfficialRelease = config.channel != LibraryChannel.MASTER && config.channel != LibraryChannel.CUSTOM
                if (isOfficialRelease && bundledVersion != "unknown" &&
                    VersionComparator.compare(artifact.version, bundledVersion) <= 0
                ) {
                    if (previousActive != null) {
                        val reloadError = performHotReload(library, newDir = null, oldDir = previousDir).error
                        if (reloadError != null) return@withContext fail(library, reloadError)
                        overlayStore.clearActive(library)
                        setSuccess(library, config, active = null, checkedAt = checkedAt, notice = null)
                        return@withContext LibraryUpdateOutcome.Updated(library, bundledVersion)
                    }
                    setSuccess(library, config, active = null, checkedAt = checkedAt, notice = null)
                    return@withContext LibraryUpdateOutcome.NoChange(
                        library,
                        "${library.displayName} is up to date ($bundledVersion)",
                    )
                }

                // Download -> stage -> verify -> live hot-reload.
                cacheRoot.mkdirs()
                val tempArchive = File.createTempFile("${library.id}_", ".archive", cacheRoot)
                try {
                    UpdateUtils.downloadToFile(httpClient, artifact.downloadUrl, tempArchive)
                    val stagedDir = overlayStore.stageArchive(
                        library = library,
                        archiveFile = tempArchive,
                        artifactKind = artifact.artifactKind,
                        versionKey = artifact.version,
                        expectedSha256 = artifact.expectedSha256,
                    )

                    val reload = performHotReload(library, newDir = stagedDir, oldDir = previousDir)
                    if (reload.error != null) {
                        stagedDir.deleteRecursively()
                        overlayStore.markQuarantined(library, quarantineKey)
                        return@withContext fail(library, "Update rolled back: ${reload.error}")
                    }

                    val reportedVersion = reload.version?.takeIf {
                        config.channel != LibraryChannel.MASTER &&
                            !(config.channel == LibraryChannel.CUSTOM && artifact.commitSha != null)
                    } ?: artifact.version

                    val newMeta = ActiveOverlayMetadata(
                        libraryId = library.id,
                        version = reportedVersion,
                        channel = config.channel,
                        dirName = stagedDir.name,
                        repoSlug = artifact.sourceRepo.slug,
                        ref = artifact.ref,
                        commitSha = artifact.commitSha,
                        installedAt = clock(),
                    )
                    overlayStore.commitActive(library, newMeta)

                    val lockNotice = artifact.pythonLockCapTag?.let {
                        "Capped at $it for Python ${PythonLibraryCatalog.pythonVersion()} compatibility"
                    }
                    setSuccess(library, config, newMeta, checkedAt, lockNotice)
                    Logger.i(tag, "Hot-reloaded ${library.id}: $previousVersion -> $reportedVersion")

                    if (library == PythonLibraryId.YT_DLP && checkCoupledEjs) {
                        scope.launch {
                            runCatching {
                                updateLibrary(PythonLibraryId.YT_DLP_EJS, respectQuarantine = true, checkCoupledEjs = false)
                            }
                        }
                    }

                    LibraryUpdateOutcome.Updated(library, reportedVersion)
                } finally {
                    tempArchive.delete()
                }
            } catch (e: CancellationException) {
                updateState(library) { it.copy(isUpdating = false) }
                throw e
            } catch (e: Exception) {
                Logger.e(tag, "Failed updating ${library.id}", e)
                fail(library, e.message ?: "Update failed")
            }
        }
    }

    private fun resolveTarget(library: PythonLibraryId, config: LibrarySourceConfig): Result<ResolvedArtifact> {
        if (config.isCustom) {
            val forge = PythonLibraryCatalog.specFor(library).officialForge
            return CustomRepoParser.parse(config.customRepoUrl.orEmpty(), config.customRef, forge)
                .fold(
                    onSuccess = { resolver.resolveCustom(library, it) },
                    onFailure = { Result.failure(it) },
                )
        }
        return resolver.resolveOfficial(library, config.channel)
    }

    private fun isAlreadyInstalled(
        config: LibrarySourceConfig,
        active: ActiveOverlayMetadata?,
        bundledVersion: String,
        artifact: ResolvedArtifact,
    ): Boolean {
        if (active == null) {
            if (config.channel == LibraryChannel.MASTER || config.channel == LibraryChannel.CUSTOM) return false
            return bundledVersion != "unknown" && VersionComparator.compare(artifact.version, bundledVersion) == 0
        }
        if (active.channel != config.channel || !active.repoSlug.equals(artifact.sourceRepo.slug, ignoreCase = true)) {
            return false
        }
        return if (artifact.commitSha != null) {
            active.commitSha == artifact.commitSha
        } else {
            VersionComparator.compare(active.version, artifact.version) == 0
        }
    }

    private suspend fun performHotReload(
        library: PythonLibraryId,
        newDir: File?,
        oldDir: File?,
    ): HotReloadResponse = try {
        val raw = pythonEngine.runExclusive(
            "common.overlay",
            "hot_reload",
            library.id,
            newDir?.absolutePath,
            oldDir?.absolutePath,
        )
        val parsed = UpdateUtils.json.decodeFromString<HotReloadResponse>(raw)
        if (parsed.ok) parsed else HotReloadResponse(ok = false, error = parsed.error ?: "Hot reload smoke-test failed")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HotReloadResponse(ok = false, error = e.message ?: "Hot reload failed")
    }

    private fun syncStates(settings: AppSettings, prune: Boolean) {
        _libraryStates.update { current ->
            PythonLibraryId.entries.associateWith { library ->
                val existing = current[library]
                val active = if (prune) overlayStore.pruneIfSupersededByBundled(library) else overlayStore.readActive(library)
                buildState(
                    library = library,
                    config = settings.sourceConfigFor(library),
                    active = active,
                    isUpdating = existing?.isUpdating ?: false,
                    lastError = existing?.lastError,
                    lastNotice = existing?.lastNotice,
                )
            }
        }
    }

    private fun buildState(
        library: PythonLibraryId,
        config: LibrarySourceConfig,
        active: ActiveOverlayMetadata?,
        isUpdating: Boolean = false,
        lastError: String? = null,
        lastNotice: String? = null,
    ): LibraryRuntimeState {
        val channelLabel = if (config.isCustom) {
            val slug = active?.repoSlug ?: CustomRepoParser.parse(
                config.customRepoUrl.orEmpty(),
                config.customRef,
                PythonLibraryCatalog.specFor(library).officialForge,
            ).getOrNull()?.repo?.slug ?: "Custom"
            "Custom · $slug"
        } else {
            config.channel.displayName
        }
        return LibraryRuntimeState(
            library = library,
            activeVersion = active?.version ?: PythonLibraryCatalog.bundledVersion(library),
            sourceConfig = config,
            activeChannelLabel = channelLabel,
            isUpdating = isUpdating,
            lastError = lastError,
            lastNotice = lastNotice,
        )
    }

    private fun updateState(
        library: PythonLibraryId,
        transform: (LibraryRuntimeState) -> LibraryRuntimeState,
    ) {
        _libraryStates.update { map ->
            val current = map[library] ?: return@update map
            map + (library to transform(current))
        }
    }

    private fun fail(library: PythonLibraryId, message: String): LibraryUpdateOutcome.Failed {
        updateState(library) { it.copy(isUpdating = false, lastError = message) }
        return LibraryUpdateOutcome.Failed(library, message)
    }

    private fun setSuccess(
        library: PythonLibraryId,
        config: LibrarySourceConfig,
        active: ActiveOverlayMetadata?,
        checkedAt: Long,
        notice: String?,
    ) {
        _libraryStates.update { map ->
            map + (library to buildState(library, config.copy(lastCheckedAt = checkedAt), active, lastNotice = notice))
        }
    }
}
