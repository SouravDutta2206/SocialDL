package com.socialdl.src.core.model

import kotlinx.serialization.Serializable

/**
 * Release channels supported across SocialDL's dynamically updatable Python libraries.
 * Not every library publishes all channels; see [PythonLibraryId.supportedChannels].
 */
@Serializable
enum class LibraryChannel(val displayName: String) {
    STABLE("Stable"),
    NIGHTLY("Nightly"),
    MASTER("Master"),
    PRERELEASE("Pre-release"),
    CUSTOM("Custom"),
}

/**
 * Pure-Python extraction libraries that SocialDL can update in-app via GitHub/Codeberg
 * and hot-reload inside Chaquopy without reinstalling the APK.
 */
@Serializable
enum class PythonLibraryId(
    val id: String,
    val displayName: String,
    val defaultChannel: LibraryChannel,
    val supportedChannels: List<LibraryChannel>,
    /** True when raw git source cannot be imported directly and a built `.whl` asset is mandatory. */
    val requiresWheel: Boolean = false,
    val repoDisplayHost: String = "GitHub",
) {
    YT_DLP(
        id = "yt-dlp",
        displayName = "yt-dlp",
        defaultChannel = LibraryChannel.NIGHTLY,
        supportedChannels = listOf(LibraryChannel.STABLE, LibraryChannel.NIGHTLY, LibraryChannel.MASTER),
    ),
    YT_DLP_EJS(
        id = "yt-dlp-ejs",
        displayName = "yt-dlp-ejs",
        defaultChannel = LibraryChannel.STABLE,
        supportedChannels = listOf(LibraryChannel.STABLE),
        requiresWheel = true,
    ),
    GALLERY_DL(
        id = "gallery-dl",
        displayName = "gallery-dl",
        defaultChannel = LibraryChannel.STABLE,
        supportedChannels = listOf(LibraryChannel.STABLE, LibraryChannel.MASTER),
        repoDisplayHost = "Codeberg",
    ),
    INSTALOADER(
        id = "instaloader",
        displayName = "Instaloader",
        defaultChannel = LibraryChannel.STABLE,
        supportedChannels = listOf(LibraryChannel.STABLE, LibraryChannel.PRERELEASE, LibraryChannel.MASTER),
    );

    companion object {
        fun fromId(id: String): PythonLibraryId? = entries.firstOrNull { it.id == id }
    }
}

/** Persisted update source preference for one Python library. */
@Serializable
data class LibrarySourceConfig(
    val channel: LibraryChannel,
    val customRepoUrl: String? = null,
    val customRef: String? = null,
    val autoUpdateEnabled: Boolean = true,
    val lastCheckedAt: Long = 0L,
) {
    val isCustom: Boolean
        get() = channel == LibraryChannel.CUSTOM && !customRepoUrl.isNullOrBlank()
}

/** Live UI-facing runtime & update state for one Python library. */
data class LibraryRuntimeState(
    val library: PythonLibraryId,
    val activeVersion: String,
    val sourceConfig: LibrarySourceConfig,
    val activeChannelLabel: String = sourceConfig.channel.displayName,
    val isUpdating: Boolean = false,
    val lastError: String? = null,
    val lastNotice: String? = null,
)

/** Outcome of checking/updating a single Python library. */
sealed interface LibraryUpdateOutcome {
    val library: PythonLibraryId

    data class Updated(
        override val library: PythonLibraryId,
        val toVersion: String,
    ) : LibraryUpdateOutcome

    data class NoChange(
        override val library: PythonLibraryId,
        val message: String,
    ) : LibraryUpdateOutcome

    data class Failed(
        override val library: PythonLibraryId,
        val message: String,
    ) : LibraryUpdateOutcome
}

/** Information about an available SocialDL app release on GitHub. */
data class AppReleaseInfo(
    val version: String,
    val apkDownloadUrl: String?,
    val apkAssetName: String?,
    val apkSizeBytes: Long = 0L,
    val expectedSha256: String? = null,
    val releaseHtmlUrl: String,
)

/** Live UI-facing state for the App update screen. */
data class AppUpdateState(
    val currentVersion: String,
    val abi: String,
    val checkOnLaunchEnabled: Boolean = true,
    val lastCheckedAt: Long = 0L,
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val availableRelease: AppReleaseInfo? = null,
    val lastError: String? = null,
)
