package com.nihaltp.sbskip.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nihaltp.sbskip.model.AlreadyDownloadedBehavior
import com.nihaltp.sbskip.model.AppSettings
import com.nihaltp.sbskip.model.DownloadFolderDefaults
import com.nihaltp.sbskip.model.DownloaderType
import com.nihaltp.sbskip.model.PendingDownload
import com.nihaltp.sbskip.model.PlaylistDownloadState
import com.nihaltp.sbskip.model.SponsorBlockCategory
import com.nihaltp.sbskip.model.SponsorBlockSettings
import com.nihaltp.sbskip.model.ThemeMode
import com.nihaltp.sbskip.model.WatchlistFolder
import com.nihaltp.sbskip.util.Constants
import com.nihaltp.sbskip.util.PersistedFolderImport
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

internal val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")
private val json = Json { ignoreUnknownKeys = true }

@Singleton
class DataStoreSettingsRepository
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : SettingsRepository {
        private object PreferencesKeys {
            val THEME_MODE = stringPreferencesKey("theme_mode")
            val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
            val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
            val DOWNLOADER = stringPreferencesKey("downloader")
            val VIDEO_FOLDER = stringPreferencesKey("video_folder")
            val AUDIO_FOLDER = stringPreferencesKey("audio_folder")
            val VIDEO_FOLDER_URI = stringPreferencesKey("video_folder_uri")
            val AUDIO_FOLDER_URI = stringPreferencesKey("audio_folder_uri")
            val TEMP_FOLDER = stringPreferencesKey("temp_folder")
            val SB_ENABLED = booleanPreferencesKey("sb_enabled")
            val SB_CATEGORIES = stringSetPreferencesKey("sb_categories")
            val FILENAME_REPLACEMENT = stringPreferencesKey("filename_replacement")
            val VERBOSE_LOGGING = booleanPreferencesKey("verbose_logging")
            val SPONSORBLOCK_URL = stringPreferencesKey("sponsorblock_url")
            val OVERWRITE_BEHAVIOR = booleanPreferencesKey("overwrite_behavior")
            val AUTO_CLEAN_SUFFIX = stringPreferencesKey("auto_clean_suffix")
            val AUTO_START_CLEANING = booleanPreferencesKey("auto_start_cleaning")
            val SPONSORBLOCK_STATUS_URL = stringPreferencesKey("sponsorblock_status_url")
            val DEFAULT_CONVERT_VIDEO_TO_AUDIO = booleanPreferencesKey("default_convert_video_to_audio")
            val DEFAULT_DELETE_ORIGINAL_VIDEO = booleanPreferencesKey("default_delete_original_video")
            val BYPASS_SMALL_DURATION_DIFFERENCE = booleanPreferencesKey("bypass_small_duration_difference")
            val MAX_DURATION_DIFFERENCE_SECONDS = intPreferencesKey("max_duration_difference_seconds")
            val WATCHLIST = stringPreferencesKey("watchlist")
            val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
            val PENDING_DOWNLOADS = stringPreferencesKey("pending_downloads")
            val PLAYLIST_DOWNLOAD_STATE = stringPreferencesKey("playlist_download_state")
            val NATIVE_DOWNLOADER_VERSION = stringPreferencesKey("native_downloader_version")
            val NATIVE_DOWNLOADER_SHA = stringPreferencesKey("native_downloader_sha")
            val NATIVE_QUALITY = stringPreferencesKey("native_quality")
            val NATIVE_AUTO_UPDATE = booleanPreferencesKey("native_auto_update")
            val ALREADY_DOWNLOADED_BEHAVIOR = stringPreferencesKey("already_downloaded_behavior")
            val IMPORT_QUEUE = stringPreferencesKey("import_queue")
            val NOTIFICATION_CHANNEL_PREFS = stringPreferencesKey("notification_channel_prefs")
            val NOTIFICATION_ID_PREFS = stringPreferencesKey("notification_id_prefs")
        }

        override val settings: Flow<AppSettings> =
            context.dataStore.data.map { preferences ->
                val themeMode =
                    runCatching {
                        ThemeMode.valueOf(preferences[PreferencesKeys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
                    }.getOrDefault(ThemeMode.SYSTEM)

                val downloader =
                    runCatching {
                        DownloaderType.valueOf(preferences[PreferencesKeys.DOWNLOADER] ?: DownloaderType.YTDLP.name)
                    }.getOrDefault(DownloaderType.YTDLP)

                val nativeDownloaderVersion = preferences[PreferencesKeys.NATIVE_DOWNLOADER_VERSION] ?: ""
                val nativeDownloaderSha = preferences[PreferencesKeys.NATIVE_DOWNLOADER_SHA] ?: ""
                val nativeQuality = preferences[PreferencesKeys.NATIVE_QUALITY] ?: "1080"
                val nativeAutoUpdate = preferences[PreferencesKeys.NATIVE_AUTO_UPDATE] ?: false

                val categories =
                    preferences[PreferencesKeys.SB_CATEGORIES]?.mapNotNull { name ->
                        runCatching { SponsorBlockCategory.valueOf(name) }.getOrNull()
                    }?.toSet() ?: SponsorBlockCategory.entries.toSet()

                // Convert legacy default folder paths to new defaults
                val legacyVideoFolder = "Movies/SB Skip"
                val legacyAudioFolder = "Music/SB Skip"
                val rawVideoFolder = preferences[PreferencesKeys.VIDEO_FOLDER] ?: DownloadFolderDefaults.VIDEO_FOLDER
                val rawAudioFolder = preferences[PreferencesKeys.AUDIO_FOLDER] ?: DownloadFolderDefaults.AUDIO_FOLDER
                val videoFolder =
                    if (rawVideoFolder.trimEnd('/') == legacyVideoFolder) DownloadFolderDefaults.VIDEO_FOLDER else rawVideoFolder
                val audioFolder =
                    if (rawAudioFolder.trimEnd('/') == legacyAudioFolder) DownloadFolderDefaults.AUDIO_FOLDER else rawAudioFolder

                AppSettings(
                    themeMode = themeMode,
                    dynamicColor = preferences[PreferencesKeys.DYNAMIC_COLOR] ?: true,
                    notificationsEnabled = preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] ?: true,
                    downloader = downloader,
                    videoFolder = videoFolder,
                    audioFolder = audioFolder,
                    videoFolderUri = preferences[PreferencesKeys.VIDEO_FOLDER_URI] ?: "",
                    audioFolderUri = preferences[PreferencesKeys.AUDIO_FOLDER_URI] ?: "",
                    tempFolder = preferences[PreferencesKeys.TEMP_FOLDER] ?: "SB Skip/tmp/",
                    sponsorBlockSettings =
                        SponsorBlockSettings(
                            enabled = preferences[PreferencesKeys.SB_ENABLED] ?: true,
                            categories = categories,
                        ),
                    filenameReplacement = preferences[PreferencesKeys.FILENAME_REPLACEMENT]?.firstOrNull() ?: '_',
                    verboseLogging =
                        (preferences[PreferencesKeys.VERBOSE_LOGGING] ?: false).also {
                            com.nihaltp.sbskip.util.AppLogger.isVerboseLoggingEnabled = it
                        },
                    sponsorBlockUrl = preferences[PreferencesKeys.SPONSORBLOCK_URL] ?: Constants.SPONSORBLOCK_BASE_URL,
                    sponsorBlockStatusUrl =
                        preferences[PreferencesKeys.SPONSORBLOCK_STATUS_URL] ?: Constants.SPONSORBLOCK_STATUS_BASE_URL,
                    overwriteBehavior = preferences[PreferencesKeys.OVERWRITE_BEHAVIOR] ?: true,
                    autoCleanSuffix = preferences[PreferencesKeys.AUTO_CLEAN_SUFFIX] ?: "",
                    autoStartCleaning = preferences[PreferencesKeys.AUTO_START_CLEANING] ?: true,
                    defaultConvertVideoToAudio = preferences[PreferencesKeys.DEFAULT_CONVERT_VIDEO_TO_AUDIO] ?: false,
                    defaultDeleteOriginalVideo = preferences[PreferencesKeys.DEFAULT_DELETE_ORIGINAL_VIDEO] ?: true,
                    bypassSmallDurationDifference = preferences[PreferencesKeys.BYPASS_SMALL_DURATION_DIFFERENCE] ?: false,
                    maxDurationDifferenceSeconds = preferences[PreferencesKeys.MAX_DURATION_DIFFERENCE_SECONDS] ?: 1,
                    watchlist =
                        runCatching {
                            json.decodeFromString<List<WatchlistFolder>>(preferences[PreferencesKeys.WATCHLIST] ?: "[]")
                        }.getOrElse { emptyList() },
                    onboardingCompleted = preferences[PreferencesKeys.ONBOARDING_COMPLETED] ?: false,
                    pendingDownloads =
                        runCatching {
                            json.decodeFromString<List<PendingDownload>>(preferences[PreferencesKeys.PENDING_DOWNLOADS] ?: "[]")
                        }.getOrElse { emptyList() },
                    playlistDownloadState =
                        runCatching {
                            preferences[PreferencesKeys.PLAYLIST_DOWNLOAD_STATE]?.let {
                                json.decodeFromString<PlaylistDownloadState>(it)
                            }
                        }.getOrNull(),
                    nativeDownloaderVersion = nativeDownloaderVersion,
                    nativeDownloaderSha = nativeDownloaderSha,
                    nativeQuality = nativeQuality,
                    nativeAutoUpdate = nativeAutoUpdate,
                    alreadyDownloadedBehavior =
                        runCatching {
                            AlreadyDownloadedBehavior.valueOf(
                                preferences[PreferencesKeys.ALREADY_DOWNLOADED_BEHAVIOR]
                                    ?: AlreadyDownloadedBehavior.ASK.name,
                            )
                        }.getOrDefault(AlreadyDownloadedBehavior.ASK),
                    importQueue =
                        runCatching {
                            json.decodeFromString<List<PersistedFolderImport>>(
                                preferences[PreferencesKeys.IMPORT_QUEUE] ?: "[]",
                            )
                        }.getOrElse { emptyList() },
                    notificationChannelPrefs =
                        runCatching {
                            json.decodeFromString<Map<String, Boolean>>(preferences[PreferencesKeys.NOTIFICATION_CHANNEL_PREFS] ?: "{}")
                        }.getOrElse { emptyMap() },
                    notificationIdPrefs =
                        runCatching {
                            json.decodeFromString<Map<Int, Boolean>>(preferences[PreferencesKeys.NOTIFICATION_ID_PREFS] ?: "{}")
                        }.getOrElse { emptyMap() },
                )
            }

        override suspend fun update(transform: (AppSettings) -> AppSettings) {
            context.dataStore.edit { preferences ->
                val current =
                    AppSettings(
                        themeMode =
                            runCatching {
                                ThemeMode.valueOf(preferences[PreferencesKeys.THEME_MODE] ?: ThemeMode.SYSTEM.name)
                            }.getOrDefault(ThemeMode.SYSTEM),
                        dynamicColor = preferences[PreferencesKeys.DYNAMIC_COLOR] ?: true,
                        notificationsEnabled = preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] ?: true,
                        downloader =
                            runCatching {
                                DownloaderType.valueOf(preferences[PreferencesKeys.DOWNLOADER] ?: DownloaderType.YTDLP.name)
                            }.getOrDefault(DownloaderType.YTDLP),
                        // Convert legacy default folder paths to new defaults
                        videoFolder =
                            (preferences[PreferencesKeys.VIDEO_FOLDER] ?: DownloadFolderDefaults.VIDEO_FOLDER)
                                .let { if (it.trimEnd('/') == "Movies/SB Skip") DownloadFolderDefaults.VIDEO_FOLDER else it },
                        audioFolder =
                            (preferences[PreferencesKeys.AUDIO_FOLDER] ?: DownloadFolderDefaults.AUDIO_FOLDER)
                                .let { if (it.trimEnd('/') == "Music/SB Skip") DownloadFolderDefaults.AUDIO_FOLDER else it },
                        videoFolderUri = preferences[PreferencesKeys.VIDEO_FOLDER_URI] ?: "",
                        audioFolderUri = preferences[PreferencesKeys.AUDIO_FOLDER_URI] ?: "",
                        tempFolder = preferences[PreferencesKeys.TEMP_FOLDER] ?: "SB Skip/tmp/",
                        sponsorBlockSettings =
                            SponsorBlockSettings(
                                enabled = preferences[PreferencesKeys.SB_ENABLED] ?: true,
                                categories =
                                    preferences[PreferencesKeys.SB_CATEGORIES]?.mapNotNull { name ->
                                        runCatching { SponsorBlockCategory.valueOf(name) }.getOrNull()
                                    }?.toSet() ?: SponsorBlockCategory.entries.toSet(),
                            ),
                        filenameReplacement = preferences[PreferencesKeys.FILENAME_REPLACEMENT]?.firstOrNull() ?: '_',
                        verboseLogging =
                            (preferences[PreferencesKeys.VERBOSE_LOGGING] ?: false).also {
                                com.nihaltp.sbskip.util.AppLogger.isVerboseLoggingEnabled = it
                            },
                        sponsorBlockUrl = preferences[PreferencesKeys.SPONSORBLOCK_URL] ?: Constants.SPONSORBLOCK_BASE_URL,
                        sponsorBlockStatusUrl =
                            preferences[PreferencesKeys.SPONSORBLOCK_STATUS_URL] ?: Constants.SPONSORBLOCK_STATUS_BASE_URL,
                        overwriteBehavior = preferences[PreferencesKeys.OVERWRITE_BEHAVIOR] ?: true,
                        autoCleanSuffix = preferences[PreferencesKeys.AUTO_CLEAN_SUFFIX] ?: "",
                        autoStartCleaning = preferences[PreferencesKeys.AUTO_START_CLEANING] ?: true,
                        defaultConvertVideoToAudio = preferences[PreferencesKeys.DEFAULT_CONVERT_VIDEO_TO_AUDIO] ?: false,
                        defaultDeleteOriginalVideo = preferences[PreferencesKeys.DEFAULT_DELETE_ORIGINAL_VIDEO] ?: true,
                        bypassSmallDurationDifference = preferences[PreferencesKeys.BYPASS_SMALL_DURATION_DIFFERENCE] ?: false,
                        maxDurationDifferenceSeconds = preferences[PreferencesKeys.MAX_DURATION_DIFFERENCE_SECONDS] ?: 1,
                        watchlist =
                            runCatching {
                                json.decodeFromString<List<WatchlistFolder>>(preferences[PreferencesKeys.WATCHLIST] ?: "[]")
                            }.getOrElse { emptyList() },
                        onboardingCompleted = preferences[PreferencesKeys.ONBOARDING_COMPLETED] ?: false,
                        pendingDownloads =
                            runCatching {
                                json.decodeFromString<List<PendingDownload>>(preferences[PreferencesKeys.PENDING_DOWNLOADS] ?: "[]")
                            }.getOrElse { emptyList() },
                        playlistDownloadState =
                            runCatching {
                                preferences[PreferencesKeys.PLAYLIST_DOWNLOAD_STATE]?.let {
                                    json.decodeFromString<PlaylistDownloadState>(it)
                                }
                            }.getOrNull(),
                        nativeDownloaderVersion = preferences[PreferencesKeys.NATIVE_DOWNLOADER_VERSION] ?: "",
                        nativeDownloaderSha = preferences[PreferencesKeys.NATIVE_DOWNLOADER_SHA] ?: "",
                        nativeQuality = preferences[PreferencesKeys.NATIVE_QUALITY] ?: "1080",
                        nativeAutoUpdate = preferences[PreferencesKeys.NATIVE_AUTO_UPDATE] ?: false,
                        alreadyDownloadedBehavior =
                            runCatching {
                                AlreadyDownloadedBehavior.valueOf(
                                    preferences[PreferencesKeys.ALREADY_DOWNLOADED_BEHAVIOR]
                                        ?: AlreadyDownloadedBehavior.ASK.name,
                                )
                            }.getOrDefault(AlreadyDownloadedBehavior.ASK),
                        importQueue =
                            runCatching {
                                json.decodeFromString<List<PersistedFolderImport>>(
                                    preferences[PreferencesKeys.IMPORT_QUEUE] ?: "[]",
                                )
                            }.getOrElse { emptyList() },
                        notificationChannelPrefs =
                            runCatching {
                                json.decodeFromString<Map<String, Boolean>>(preferences[PreferencesKeys.NOTIFICATION_CHANNEL_PREFS] ?: "{}")
                            }.getOrElse { emptyMap() },
                        notificationIdPrefs =
                            runCatching {
                                json.decodeFromString<Map<Int, Boolean>>(preferences[PreferencesKeys.NOTIFICATION_ID_PREFS] ?: "{}")
                            }.getOrElse { emptyMap() },
                    )
                val updated = transform(current)

                preferences[PreferencesKeys.THEME_MODE] = updated.themeMode.name
                preferences[PreferencesKeys.DYNAMIC_COLOR] = updated.dynamicColor
                preferences[PreferencesKeys.NOTIFICATIONS_ENABLED] = updated.notificationsEnabled
                preferences[PreferencesKeys.DOWNLOADER] = updated.downloader.name
                preferences[PreferencesKeys.VIDEO_FOLDER] = updated.videoFolder
                preferences[PreferencesKeys.AUDIO_FOLDER] = updated.audioFolder
                preferences[PreferencesKeys.VIDEO_FOLDER_URI] = updated.videoFolderUri
                preferences[PreferencesKeys.AUDIO_FOLDER_URI] = updated.audioFolderUri
                preferences[PreferencesKeys.TEMP_FOLDER] = updated.tempFolder
                preferences[PreferencesKeys.SB_ENABLED] = updated.sponsorBlockSettings.enabled
                preferences[PreferencesKeys.SB_CATEGORIES] = updated.sponsorBlockSettings.categories.map { it.name }.toSet()
                preferences[PreferencesKeys.FILENAME_REPLACEMENT] = updated.filenameReplacement.toString()
                preferences[PreferencesKeys.VERBOSE_LOGGING] = updated.verboseLogging
                preferences[PreferencesKeys.SPONSORBLOCK_URL] = updated.sponsorBlockUrl
                preferences[PreferencesKeys.SPONSORBLOCK_STATUS_URL] = updated.sponsorBlockStatusUrl
                preferences[PreferencesKeys.OVERWRITE_BEHAVIOR] = updated.overwriteBehavior
                preferences[PreferencesKeys.AUTO_CLEAN_SUFFIX] = updated.autoCleanSuffix
                preferences[PreferencesKeys.AUTO_START_CLEANING] = updated.autoStartCleaning
                preferences[PreferencesKeys.DEFAULT_CONVERT_VIDEO_TO_AUDIO] = updated.defaultConvertVideoToAudio
                preferences[PreferencesKeys.DEFAULT_DELETE_ORIGINAL_VIDEO] = updated.defaultDeleteOriginalVideo
                preferences[PreferencesKeys.BYPASS_SMALL_DURATION_DIFFERENCE] = updated.bypassSmallDurationDifference
                preferences[PreferencesKeys.MAX_DURATION_DIFFERENCE_SECONDS] = updated.maxDurationDifferenceSeconds
                preferences[PreferencesKeys.WATCHLIST] = json.encodeToString(updated.watchlist)
                preferences[PreferencesKeys.ONBOARDING_COMPLETED] = updated.onboardingCompleted
                preferences[PreferencesKeys.PENDING_DOWNLOADS] = json.encodeToString(updated.pendingDownloads)
                if (updated.playlistDownloadState != null) {
                    preferences[PreferencesKeys.PLAYLIST_DOWNLOAD_STATE] = json.encodeToString(updated.playlistDownloadState)
                } else {
                    preferences.remove(PreferencesKeys.PLAYLIST_DOWNLOAD_STATE)
                }
                preferences[PreferencesKeys.NATIVE_DOWNLOADER_VERSION] = updated.nativeDownloaderVersion
                preferences[PreferencesKeys.NATIVE_DOWNLOADER_SHA] = updated.nativeDownloaderSha
                preferences[PreferencesKeys.NATIVE_QUALITY] = updated.nativeQuality
                preferences[PreferencesKeys.NATIVE_AUTO_UPDATE] = updated.nativeAutoUpdate
                preferences[PreferencesKeys.ALREADY_DOWNLOADED_BEHAVIOR] = updated.alreadyDownloadedBehavior.name
                preferences[PreferencesKeys.IMPORT_QUEUE] = json.encodeToString(updated.importQueue)
                preferences[PreferencesKeys.NOTIFICATION_CHANNEL_PREFS] = json.encodeToString(updated.notificationChannelPrefs)
                preferences[PreferencesKeys.NOTIFICATION_ID_PREFS] = json.encodeToString(updated.notificationIdPrefs)
            }
        }
    }
