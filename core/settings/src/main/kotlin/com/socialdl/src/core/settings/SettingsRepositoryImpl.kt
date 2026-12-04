package com.socialdl.src.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.socialdl.src.core.common.util.Logger
import com.socialdl.src.core.model.LibraryChannel
import com.socialdl.src.core.model.LibrarySourceConfig
import com.socialdl.src.core.model.Platform
import com.socialdl.src.core.model.PythonLibraryId
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

// A corrupt preferences file (power loss / partial write) must not crash the app
// forever: replace it with empty preferences and let the safe reader fall back.
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "socialdl_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context
) : SettingsRepository {

    private object Keys {
        val MAX_CONCURRENT_DOWNLOADS = intPreferencesKey("max_concurrent_downloads")
        val WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
        val FORCE_H264_TRANSCODE = booleanPreferencesKey("force_h264_transcode")
        val STARTUP_PERMISSIONS_REQUESTED = booleanPreferencesKey("startup_permissions_requested")
        val AUDIO_FOLDER_URI = stringPreferencesKey("audio_folder_uri")
        val VIDEO_FOLDER_URI = stringPreferencesKey("video_folder_uri")
        val IMAGE_FOLDER_URI = stringPreferencesKey("image_folder_uri")
        val CHECK_AVAILABLE_STORAGE = booleanPreferencesKey("check_available_storage")
        val TRIM_FILENAMES = booleanPreferencesKey("trim_filenames")
        val MAX_CONCURRENT_FRAGMENTS = intPreferencesKey("max_concurrent_fragments")
        val SAVE_QUICK_SHARED_MEDIA = booleanPreferencesKey("save_quick_shared_media")
        val USE_COOKIES = booleanPreferencesKey("use_cookies")
        val DISABLED_COOKIE_PLATFORMS = stringSetPreferencesKey("disabled_cookie_platforms")
        val CHECK_APP_UPDATES_ON_LAUNCH = booleanPreferencesKey("check_app_updates_on_launch")
        val LAST_APP_UPDATE_CHECK_AT = longPreferencesKey("last_app_update_check_at")
        val LAST_LIBRARY_AUTO_UPDATE_CHECK_AT = longPreferencesKey("last_library_auto_update_check_at")
        val LIBRARY_SOURCES_JSON = stringPreferencesKey("library_sources_json")
    }

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * One shared reader: an IOException (corrupt/unreadable file) degrades to
     * defaults instead of crashing every collector.
     */
    private val safeData: Flow<Preferences> = context.dataStore.data.catch { error ->
        if (error is IOException) {
            Logger.e("SettingsRepository", "Failed reading settings DataStore", error)
            emit(emptyPreferences())
        } else {
            throw error
        }
    }

    /** Reads [key] through [transform]; unchanged values do not re-emit. */
    private fun <T> preference(key: Preferences.Key<T>, transform: (T?) -> T): Flow<T> =
        safeData.map { prefs -> transform(prefs[key]) }.distinctUntilChanged()

    /** Writes [value] under [key] on the shared DataStore. */
    private suspend fun <T> writePreference(key: Preferences.Key<T>, value: T) {
        context.dataStore.edit { prefs ->
            prefs[key] = value
        }
    }

    /** Writes a non-blank string under [key], or clears it when null or blank. */
    private suspend fun writeOptionalStringPreference(key: Preferences.Key<String>, value: String?) {
        val normalized = value?.trim()?.takeIf { it.isNotEmpty() }
        context.dataStore.edit { prefs ->
            if (normalized != null) {
                prefs[key] = normalized
            } else {
                prefs.remove(key)
            }
        }
    }

    override val appSettings: Flow<AppSettings> = safeData.map { prefs ->
        AppSettings(
            audioFolderUri = prefs[Keys.AUDIO_FOLDER_URI],
            videoFolderUri = prefs[Keys.VIDEO_FOLDER_URI],
            imageFolderUri = prefs[Keys.IMAGE_FOLDER_URI],
            checkAvailableStorage = prefs[Keys.CHECK_AVAILABLE_STORAGE] ?: true,
            trimFilenames = prefs[Keys.TRIM_FILENAMES] ?: false,
            wifiOnlyDownloads = prefs[Keys.WIFI_ONLY_DOWNLOADS] ?: false,
            maxConcurrentFragments = clampConcurrentFragments(prefs[Keys.MAX_CONCURRENT_FRAGMENTS]),
            maxConcurrentDownloads = clampConcurrentDownloads(prefs[Keys.MAX_CONCURRENT_DOWNLOADS]),
            forceH264Transcode = prefs[Keys.FORCE_H264_TRANSCODE] ?: false,
            saveQuickSharedMedia = prefs[Keys.SAVE_QUICK_SHARED_MEDIA] ?: false,
            useCookies = prefs[Keys.USE_COOKIES] ?: true,
            disabledCookiePlatforms = parseDisabledCookiePlatforms(prefs[Keys.DISABLED_COOKIE_PLATFORMS]),
            checkAppUpdatesOnLaunch = prefs[Keys.CHECK_APP_UPDATES_ON_LAUNCH] ?: true,
            lastAppUpdateCheckAt = prefs[Keys.LAST_APP_UPDATE_CHECK_AT] ?: 0L,
            lastLibraryAutoUpdateCheckAt = prefs[Keys.LAST_LIBRARY_AUTO_UPDATE_CHECK_AT] ?: 0L,
            librarySources = parseLibrarySources(prefs[Keys.LIBRARY_SOURCES_JSON]),
        )
    }.distinctUntilChanged()

    override val startupPermissionsRequested: Flow<Boolean> =
        preference(Keys.STARTUP_PERMISSIONS_REQUESTED) { it ?: false }

    override suspend fun setMaxConcurrentDownloads(max: Int) {
        writePreference(Keys.MAX_CONCURRENT_DOWNLOADS, clampConcurrentDownloads(max))
    }

    override suspend fun setWifiOnlyDownloads(wifiOnly: Boolean) {
        writePreference(Keys.WIFI_ONLY_DOWNLOADS, wifiOnly)
    }

    override suspend fun setForceH264Transcode(force: Boolean) {
        writePreference(Keys.FORCE_H264_TRANSCODE, force)
    }

    override suspend fun setStartupPermissionsRequested(requested: Boolean) {
        writePreference(Keys.STARTUP_PERMISSIONS_REQUESTED, requested)
    }

    override suspend fun setAudioFolderUri(uri: String?) {
        writeOptionalStringPreference(Keys.AUDIO_FOLDER_URI, uri)
    }

    override suspend fun setVideoFolderUri(uri: String?) {
        writeOptionalStringPreference(Keys.VIDEO_FOLDER_URI, uri)
    }

    override suspend fun setImageFolderUri(uri: String?) {
        writeOptionalStringPreference(Keys.IMAGE_FOLDER_URI, uri)
    }

    override suspend fun setCheckAvailableStorage(enabled: Boolean) {
        writePreference(Keys.CHECK_AVAILABLE_STORAGE, enabled)
    }

    override suspend fun setTrimFilenames(enabled: Boolean) {
        writePreference(Keys.TRIM_FILENAMES, enabled)
    }

    override suspend fun setMaxConcurrentFragments(max: Int) {
        writePreference(Keys.MAX_CONCURRENT_FRAGMENTS, clampConcurrentFragments(max))
    }

    override suspend fun setSaveQuickSharedMedia(enabled: Boolean) {
        writePreference(Keys.SAVE_QUICK_SHARED_MEDIA, enabled)
    }

    override suspend fun setUseCookies(enabled: Boolean) {
        writePreference(Keys.USE_COOKIES, enabled)
    }

    override suspend fun setPlatformCookieEnabled(platform: Platform, enabled: Boolean) {
        if (platform == Platform.UNKNOWN) return
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.DISABLED_COOKIE_PLATFORMS].orEmpty()
            val updated = if (enabled) {
                current - platform.name
            } else {
                current + platform.name
            }
            prefs[Keys.DISABLED_COOKIE_PLATFORMS] = updated
        }
    }

    override suspend fun setCheckAppUpdatesOnLaunch(enabled: Boolean) {
        writePreference(Keys.CHECK_APP_UPDATES_ON_LAUNCH, enabled)
    }

    override suspend fun setLastAppUpdateCheckAt(timestampMs: Long) {
        writePreference(Keys.LAST_APP_UPDATE_CHECK_AT, timestampMs.coerceAtLeast(0L))
    }

    override suspend fun setLastLibraryAutoUpdateCheckAt(timestampMs: Long) {
        writePreference(Keys.LAST_LIBRARY_AUTO_UPDATE_CHECK_AT, timestampMs.coerceAtLeast(0L))
    }

    override suspend fun updateLibrarySource(
        library: PythonLibraryId,
        transform: (LibrarySourceConfig) -> LibrarySourceConfig,
    ) {
        context.dataStore.edit { prefs ->
            val current = parseLibrarySources(prefs[Keys.LIBRARY_SOURCES_JSON]).toMutableMap()
            val existing = current[library] ?: LibrarySourceConfig(channel = library.defaultChannel)
            current[library] = sanitizeSourceConfig(library, transform(existing))
            prefs[Keys.LIBRARY_SOURCES_JSON] = json.encodeToString(current.mapKeys { (lib, _) -> lib.id })
        }
    }

    private fun parseLibrarySources(raw: String?): Map<PythonLibraryId, LibrarySourceConfig> {
        val defaults = defaultLibrarySources().toMutableMap()
        if (raw.isNullOrBlank()) return defaults
        val decoded = runCatching {
            json.decodeFromString<Map<String, LibrarySourceConfig>>(raw)
        }.onFailure { error ->
            Logger.w("SettingsRepository", "Ignoring corrupt library_sources_json: ${error.message}")
        }.getOrNull() ?: return defaults

        decoded.forEach { (id, config) ->
            val library = PythonLibraryId.fromId(id) ?: return@forEach
            defaults[library] = sanitizeSourceConfig(library, config)
        }
        return defaults
    }

    private fun sanitizeSourceConfig(
        library: PythonLibraryId,
        config: LibrarySourceConfig,
    ): LibrarySourceConfig {
        val normalizedUrl = config.customRepoUrl?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedRef = config.customRef?.trim()?.takeIf { it.isNotEmpty() }
        val validChannel = when {
            config.channel == LibraryChannel.CUSTOM && normalizedUrl != null -> LibraryChannel.CUSTOM
            config.channel in library.supportedChannels -> config.channel
            else -> library.defaultChannel
        }
        return config.copy(
            channel = validChannel,
            customRepoUrl = normalizedUrl,
            customRef = normalizedRef,
            lastCheckedAt = config.lastCheckedAt.coerceAtLeast(0L),
        )
    }
}
