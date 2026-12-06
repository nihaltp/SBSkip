package com.nihaltp.sbskip.ui.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.hilt.navigation.compose.hiltViewModel
import com.nihaltp.sbskip.BuildConfig
import com.nihaltp.sbskip.R
import com.nihaltp.sbskip.model.AlreadyDownloadedBehavior
import com.nihaltp.sbskip.model.DownloaderType
import com.nihaltp.sbskip.model.ThemeMode
import com.nihaltp.sbskip.ui.components.SponsorBlockCategoryPickerDialog
import com.nihaltp.sbskip.ui.components.sponsorBlockCategories
import com.nihaltp.sbskip.util.AppLogger
import com.nihaltp.sbskip.util.PermissionHelper
import java.util.Locale

data class AppLanguage(val tag: String, val displayName: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onNavigateToLicenses: () -> Unit,
    onNavigateToLogs: () -> Unit,
    onNavigateToDownloadedVideos: () -> Unit,
    onNavigateToNotificationSettings: () -> Unit,
    onNavigateToYtDlpSettings: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settingsState by viewModel.settings.collectAsState()
    val settings = settingsState

    val context = LocalContext.current
    var showChangelogDialog by remember { mutableStateOf(false) }
    var filesPermissionGranted by remember {
        mutableStateOf(PermissionHelper.hasFilesPermission(context))
    }
    var notificationPermissionGranted by remember {
        mutableStateOf(PermissionHelper.hasNotificationPermission(context))
    }

    val openAppSettings = {
        try {
            AppLogger.metadata("Permissions: Redirecting user to system App Settings...")
            val intent =
                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            context.startActivity(intent)
        } catch (e: Exception) {
            AppLogger.error("Settings", e, "Failed to open application details settings")
        }
    }

    val filesPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { results ->
            filesPermissionGranted = PermissionHelper.hasFilesPermission(context)
            AppLogger.metadata("Permissions: Files permission result: $results, hasPermission=$filesPermissionGranted")
            if (!filesPermissionGranted) {
                Toast.makeText(context, "Permission denied. Opening app settings to grant it manually...", Toast.LENGTH_LONG).show()
                openAppSettings()
            }
        }
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { results ->
            notificationPermissionGranted = PermissionHelper.hasNotificationPermission(context)
            AppLogger.metadata("Permissions: Notification permission result: $results, hasPermission=$notificationPermissionGranted")
            viewModel.updateNotificationsEnabled(notificationPermissionGranted)
            if (!notificationPermissionGranted) {
                Toast.makeText(context, "Permission denied. Opening app settings to grant it manually...", Toast.LENGTH_LONG).show()
                openAppSettings()
            }
        }

    var showClearDownloadedVideosDialog by remember { mutableStateOf(false) }

    val videoFolderLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
            uri?.let {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                } catch (e: Exception) {
                    com.nihaltp.sbskip.util.AppLogger.error("Settings", e, "Failed to take persistable URI permission")
                }
                val resolvedPath = resolveRelativePathFromUri(context, it)
                viewModel.updateVideoFolder(resolvedPath, it.toString())
            }
        }

    val audioFolderLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
            uri?.let {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                } catch (e: Exception) {
                    com.nihaltp.sbskip.util.AppLogger.error("Settings", e, "Failed to take persistable URI permission")
                }
                val resolvedPath = resolveRelativePathFromUri(context, it)
                viewModel.updateAudioFolder(resolvedPath, it.toString())
            }
        }

    val watchlistFolderLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
        ) { uri ->
            uri?.let {
                try {
                    context.contentResolver.takePersistableUriPermission(
                        it,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                } catch (e: Exception) {
                    com.nihaltp.sbskip.util.AppLogger.error("Settings", e, "Failed to take persistable URI permission")
                }
                val resolvedPath = resolveRelativePathFromUri(context, it)
                viewModel.addWatchlistFolder(resolvedPath, it.toString())
            }
        }

    var activeDialogType by remember { mutableStateOf<SettingsDialogType?>(null) }
    var textInputState by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                modifier = Modifier.testTag("settingsTopAppBar"),
                title = { Text(stringResource(id = R.string.settings_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        if (settings == null) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                contentPadding = PaddingValues(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    SettingsSection(title = stringResource(id = R.string.settings_section_general)) {
                        SettingToggleRow(
                            title = stringResource(id = R.string.settings_dynamic_color_title),
                            description = stringResource(id = R.string.settings_dynamic_color_desc),
                            checked = settings.dynamicColor,
                            onCheckedChange = viewModel::updateDynamicColor,
                        )
                        // Notifications master toggle / fix button
                        if (PermissionHelper.hasNotificationPermissionTarget()) {
                            if (notificationPermissionGranted) {
                                SettingToggleRow(
                                    title = stringResource(id = R.string.settings_notifications_title),
                                    description = stringResource(id = R.string.settings_notifications_desc),
                                    checked = settings.notificationsEnabled,
                                    onCheckedChange = { checked ->
                                        if (checked) {
                                            viewModel.updateNotificationsEnabled(true)
                                        } else {
                                            viewModel.updateNotificationsEnabled(false)
                                        }
                                    },
                                )
                                // Manage notifications row - only show when enabled and permission granted
                                if (settings.notificationsEnabled) {
                                    SettingValueRow(
                                        title = stringResource(id = R.string.settings_manage_notifications),
                                        value = stringResource(id = R.string.settings_notification_channels_desc),
                                        onClick = onNavigateToNotificationSettings,
                                    )
                                }
                            } else {
                                SettingValueRow(
                                    title = stringResource(id = R.string.settings_notifications_title),
                                    value = stringResource(id = R.string.settings_fix_notifications),
                                    onClick = {
                                        notificationPermissionLauncher.launch(PermissionHelper.getRequiredNotificationPermissions())
                                    },
                                )
                            }
                        } else {
                            // Pre-Android 13: no runtime permission needed, just show toggle
                            SettingToggleRow(
                                title = stringResource(id = R.string.settings_notifications_title),
                                description = stringResource(id = R.string.settings_notifications_desc),
                                checked = settings.notificationsEnabled,
                                onCheckedChange = viewModel::updateNotificationsEnabled,
                            )
                            if (settings.notificationsEnabled) {
                                SettingValueRow(
                                    title = stringResource(id = R.string.settings_manage_notifications),
                                    value = stringResource(id = R.string.settings_notification_channels_desc),
                                    onClick = onNavigateToNotificationSettings,
                                )
                            }
                        }
                        val themeModeLabel =
                            when (settings.themeMode) {
                                ThemeMode.LIGHT -> stringResource(id = R.string.theme_mode_light)
                                ThemeMode.DARK -> stringResource(id = R.string.theme_mode_dark)
                                ThemeMode.SYSTEM -> stringResource(id = R.string.theme_mode_system)
                            }
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_theme_mode),
                            value = themeModeLabel,
                            onClick = { activeDialogType = SettingsDialogType.THEME },
                        )
                        val currentLocaleTag = AppCompatDelegate.getApplicationLocales().toLanguageTags()
                        val appLanguages =
                            listOf(
                                AppLanguage("", "System Default"),
                                AppLanguage("en", Locale("en").getDisplayName(Locale("en"))),
                                AppLanguage("tr", Locale("tr").getDisplayName(Locale("tr"))),
                            )
                        val currentLanguage = appLanguages.find { it.tag == currentLocaleTag } ?: appLanguages.first()
                        SettingValueRow(
                            title = "Language",
                            value = currentLanguage.displayName,
                            onClick = { activeDialogType = SettingsDialogType.LANGUAGE },
                        )
                    }
                }

                val showFilesRow = !filesPermissionGranted
                val showNotificationRow = !notificationPermissionGranted
                if (showFilesRow || showNotificationRow) {
                    item {
                        SettingsSection(title = stringResource(id = R.string.settings_permissions_needed_title)) {
                            if (showFilesRow) {
                                SettingValueRow(
                                    title = stringResource(id = R.string.settings_permission_files_title),
                                    value = stringResource(id = R.string.permission_status_denied),
                                    onClick = {
                                        AppLogger.metadata("Permissions: 'Tap to grant' clicked for Files & Media permission.")
                                        filesPermissionLauncher.launch(
                                            PermissionHelper.getRequiredFilesPermissions(),
                                        )
                                    },
                                )
                            }
                            if (showNotificationRow) {
                                SettingValueRow(
                                    title = stringResource(id = R.string.settings_permission_notifications_title),
                                    value = stringResource(id = R.string.permission_status_denied),
                                    onClick = {
                                        AppLogger.metadata("Permissions: 'Tap to grant' clicked for Notification permission.")
                                        notificationPermissionLauncher.launch(
                                            PermissionHelper.getRequiredNotificationPermissions(),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }

                item {
                    SettingsSection(title = stringResource(id = R.string.settings_section_downloader)) {
                        val downloaderName =
                            when (settings.downloader) {
                                DownloaderType.YTDLP -> stringResource(id = R.string.settings_downloader_yt_dlp)
                                DownloaderType.NEWPIPE -> stringResource(id = R.string.settings_downloader_newpipe)
                            }
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_current_downloader),
                            value = downloaderName,
                            onClick = { activeDialogType = SettingsDialogType.DOWNLOADER },
                        )
                        if (settings.downloader == DownloaderType.YTDLP) {
                            SettingValueRow(
                                title = stringResource(id = R.string.settings_yt_dlp_settings_title),
                                value = "",
                                onClick = onNavigateToYtDlpSettings,
                            )
                        }
                    }
                }

                item {
                    SettingsSection(
                        modifier = Modifier.testTag("cleanerStorageCard"),
                        title = stringResource(id = R.string.settings_cleaner_storage_title),
                    ) {
                        SettingToggleRow(
                            title = stringResource(id = R.string.settings_auto_start_cleaning_title),
                            description = stringResource(id = R.string.settings_auto_start_cleaning_desc),
                            checked = settings.autoStartCleaning,
                            onCheckedChange = viewModel::updateAutoStartCleaning,
                        )
                        SettingToggleRow(
                            title = stringResource(id = R.string.settings_overwrite_files_title),
                            description = stringResource(id = R.string.settings_overwrite_files_desc),
                            checked = settings.overwriteBehavior,
                            onCheckedChange = viewModel::updateOverwriteBehavior,
                        )
                        SettingToggleRow(
                            title = stringResource(id = R.string.settings_allow_small_difference_title),
                            description = stringResource(id = R.string.settings_allow_small_difference_desc),
                            checked = settings.bypassSmallDurationDifference,
                            onCheckedChange = viewModel::updateBypassSmallDurationDifference,
                        )
                        if (settings.bypassSmallDurationDifference) {
                            SettingValueRow(
                                title = stringResource(id = R.string.settings_max_difference_title),
                                value =
                                    stringResource(
                                        id = R.string.settings_max_difference_seconds_format,
                                        settings.maxDurationDifferenceSeconds,
                                    ),
                                onClick = {
                                    activeDialogType = SettingsDialogType.MAX_DIFFERENCE
                                    textInputState = settings.maxDurationDifferenceSeconds.toString()
                                },
                            )
                        }

                        SettingValueRow(
                            title = stringResource(id = R.string.settings_suffix_title),
                            value = settings.autoCleanSuffix,
                            onClick = {
                                activeDialogType = SettingsDialogType.SUFFIX
                                textInputState = settings.autoCleanSuffix
                            },
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_video_folder),
                            value = settings.videoFolder,
                            onClick = {
                                videoFolderLauncher.launch(null)
                            },
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_audio_folder),
                            value = settings.audioFolder,
                            onClick = {
                                audioFolderLauncher.launch(null)
                            },
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(id = R.string.settings_video_to_audio_title)) {
                        SettingToggleRow(
                            title = stringResource(id = R.string.settings_default_convert_video_to_audio_title),
                            description = stringResource(id = R.string.settings_default_convert_video_to_audio_desc),
                            checked = settings.defaultConvertVideoToAudio,
                            onCheckedChange = viewModel::updateDefaultConvertVideoToAudio,
                        )
                        if (settings.defaultConvertVideoToAudio) {
                            SettingToggleRow(
                                title = stringResource(id = R.string.settings_default_delete_original_video_title),
                                description = stringResource(id = R.string.settings_default_delete_original_video_desc),
                                checked = settings.defaultDeleteOriginalVideo,
                                onCheckedChange = viewModel::updateDefaultDeleteOriginalVideo,
                            )
                        }
                    }
                }

                if (settings.downloader != DownloaderType.YTDLP) {
                    item {
                        SettingsSection(title = stringResource(id = R.string.settings_watchlist_title)) {
                            Text(
                                text = stringResource(id = R.string.settings_watchlist_desc),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            if (settings.watchlist.isEmpty()) {
                                Text(
                                    text = stringResource(id = R.string.settings_watchlist_empty),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            } else {
                                settings.watchlist.forEach { folder ->
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(folder.path, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
                                            Text(
                                                text = folder.uri,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            )
                                        }
                                        IconButton(onClick = { viewModel.removeWatchlistFolder(folder) }) {
                                            Icon(
                                                imageVector = androidx.compose.material.icons.Icons.Default.Delete,
                                                contentDescription = "Remove folder",
                                            )
                                        }
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = { watchlistFolderLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(id = R.string.settings_watchlist_add_button))
                            }
                        }
                    }
                }

                item {
                    SettingsSection(
                        modifier = Modifier.testTag("sponsorBlockCard"),
                        title = stringResource(id = R.string.settings_section_sponsorblock_config),
                    ) {
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_sb_url_title),
                            value = settings.sponsorBlockUrl,
                            onClick = {
                                activeDialogType = SettingsDialogType.SB_URL
                                textInputState = settings.sponsorBlockUrl
                            },
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_sb_status_url_title),
                            value = settings.sponsorBlockStatusUrl,
                            onClick = {
                                activeDialogType = SettingsDialogType.SB_STATUS_URL
                                textInputState = settings.sponsorBlockStatusUrl
                            },
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_sb_categories_title),
                            value =
                                stringResource(
                                    id = R.string.settings_categories_selected_format,
                                    settings.sponsorBlockSettings.categories.size,
                                    sponsorBlockCategories.size,
                                ),
                            onClick = {
                                activeDialogType = SettingsDialogType.SB_CATEGORIES
                            },
                        )
                    }
                }

                item {
                    SettingsSection(
                        modifier = Modifier.testTag("downloadedHistoryCard"),
                        title = stringResource(id = R.string.settings_downloaded_videos_title),
                    ) {
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_already_downloaded_title),
                            value = stringResource(id = settings.alreadyDownloadedBehavior.stringResId),
                            onClick = { activeDialogType = SettingsDialogType.ALREADY_DOWNLOADED_BEHAVIOR },
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_downloaded_videos_view_title),
                            value = stringResource(id = R.string.settings_downloaded_videos_view_desc),
                            onClick = onNavigateToDownloadedVideos,
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_downloaded_videos_clear_title),
                            value = stringResource(id = R.string.settings_downloaded_videos_clear_desc),
                            onClick = { showClearDownloadedVideosDialog = true },
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(id = R.string.about_section)) {
                        SettingValueRow(stringResource(id = R.string.app_version), BuildConfig.VERSION_NAME)
                        SettingValueRow(
                            title = stringResource(id = R.string.label_github),
                            value = stringResource(id = R.string.app_github),
                            onClick = {
                                val url = "https://" + context.resources.getString(R.string.app_github)
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                context.startActivity(intent)
                            },
                        )
                        if (BuildConfig.CHANGELOG.isNotEmpty()) {
                            SettingValueRow(
                                title = stringResource(id = R.string.label_changelog),
                                value = stringResource(id = R.string.app_changelog_desc),
                                onClick = {
                                    showChangelogDialog = true
                                },
                            )
                        }
                        SettingValueRow(
                            title = stringResource(id = R.string.label_issues),
                            value = stringResource(id = R.string.app_issues),
                            onClick = {
                                val url = "https://" + context.resources.getString(R.string.app_issues)
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                context.startActivity(intent)
                            },
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.label_licenses),
                            value = stringResource(id = R.string.app_licenses),
                            onClick = onNavigateToLicenses,
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(id = R.string.settings_section_translation)) {
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_request_translation),
                            value = stringResource(id = R.string.settings_request_translation_desc),
                            onClick = {
                                val url = "https://github.com/nihaltp/SBSkip/issues/new?template=translation_request.yml"
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                                context.startActivity(intent)
                            },
                        )
                    }
                }

                item {
                    SettingsSection(title = stringResource(id = R.string.settings_section_advanced)) {
                        SettingToggleRow(
                            title = stringResource(id = R.string.verbose_logging),
                            description = stringResource(id = R.string.verbose_logging_desc),
                            checked = settings.verboseLogging,
                            onCheckedChange = viewModel::updateVerboseLogging,
                        )
                        SettingValueRow(
                            title = stringResource(id = R.string.settings_view_logs_button),
                            value = stringResource(id = R.string.logs_title),
                            onClick = onNavigateToLogs,
                        )
                    }
                }
            }
        }
    }

    // Active Interactive Settings Dialog
    settings?.let { nonNullSettings ->
        activeDialogType?.let { dialogType ->
            when (dialogType) {
                SettingsDialogType.LANGUAGE -> {
                    val currentLocaleTag = AppCompatDelegate.getApplicationLocales().toLanguageTags()
                    val appLanguages =
                        listOf(
                            AppLanguage("", "System Default"),
                            AppLanguage("en", Locale("en").getDisplayName(Locale("en"))),
                            AppLanguage("tr", Locale("tr").getDisplayName(Locale("tr"))),
                        )
                    AlertDialog(
                        onDismissRequest = { activeDialogType = null },
                        title = { Text("Language") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                appLanguages.forEach { language ->
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    AppCompatDelegate.setApplicationLocales(
                                                        LocaleListCompat.forLanguageTags(language.tag),
                                                    )
                                                    activeDialogType = null
                                                }
                                                .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = language.tag == currentLocaleTag,
                                            onClick = null,
                                        )
                                        Spacer(modifier = Modifier.width(16.dp))
                                        Text(text = language.displayName, style = MaterialTheme.typography.bodyLarge)
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { activeDialogType = null }) {
                                Text(stringResource(id = R.string.cancel))
                            }
                        },
                    )
                }
                SettingsDialogType.THEME -> {
                    AlertDialog(
                        onDismissRequest = { activeDialogType = null },
                        title = { Text(stringResource(id = R.string.settings_theme_mode)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ThemeMode.entries.forEach { mode ->
                                    val label =
                                        when (mode) {
                                            ThemeMode.LIGHT -> stringResource(id = R.string.theme_mode_light)
                                            ThemeMode.DARK -> stringResource(id = R.string.theme_mode_dark)
                                            ThemeMode.SYSTEM -> stringResource(id = R.string.theme_mode_system)
                                        }
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    viewModel.updateThemeMode(mode)
                                                    activeDialogType = null
                                                }
                                                .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = nonNullSettings.themeMode == mode,
                                            onClick = {
                                                viewModel.updateThemeMode(mode)
                                                activeDialogType = null
                                            },
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(label)
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { activeDialogType = null }) {
                                Text(stringResource(id = R.string.cancel))
                            }
                        },
                    )
                }

                SettingsDialogType.DOWNLOADER -> {
                    AlertDialog(
                        onDismissRequest = { activeDialogType = null },
                        title = { Text(stringResource(id = R.string.settings_downloader_title)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val selected = nonNullSettings.downloader
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.updateDownloaderType(DownloaderType.YTDLP)
                                                activeDialogType = null
                                            }
                                            .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = selected == DownloaderType.YTDLP,
                                        onClick = {
                                            viewModel.updateDownloaderType(DownloaderType.YTDLP)
                                            activeDialogType = null
                                        },
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(id = R.string.settings_downloader_yt_dlp))
                                }
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                viewModel.updateDownloaderType(DownloaderType.NEWPIPE)
                                                activeDialogType = null
                                            }
                                            .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(
                                        selected = selected == DownloaderType.NEWPIPE,
                                        onClick = {
                                            viewModel.updateDownloaderType(DownloaderType.NEWPIPE)
                                            activeDialogType = null
                                        },
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(stringResource(id = R.string.settings_downloader_newpipe))
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { activeDialogType = null }) {
                                Text(stringResource(id = R.string.cancel))
                            }
                        },
                    )
                }
                SettingsDialogType.SB_CATEGORIES -> {
                    SponsorBlockCategoryPickerDialog(
                        title = stringResource(id = R.string.settings_sb_categories_dialog_title),
                        initialCategories = nonNullSettings.sponsorBlockSettings.categories,
                        onCategoriesChanged = viewModel::updateSponsorBlockCategories,
                        onDismissRequest = { activeDialogType = null },
                    )
                }
                SettingsDialogType.ALREADY_DOWNLOADED_BEHAVIOR -> {
                    AlertDialog(
                        onDismissRequest = { activeDialogType = null },
                        title = { Text(stringResource(id = R.string.settings_already_downloaded_title)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = stringResource(id = R.string.settings_already_downloaded_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                AlreadyDownloadedBehavior.entries.forEach { behavior ->
                                    Row(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    viewModel.updateAlreadyDownloadedBehavior(behavior)
                                                    activeDialogType = null
                                                }
                                                .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(
                                            selected = nonNullSettings.alreadyDownloadedBehavior == behavior,
                                            onClick = {
                                                viewModel.updateAlreadyDownloadedBehavior(behavior)
                                                activeDialogType = null
                                            },
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(stringResource(id = behavior.stringResId))
                                    }
                                }
                            }
                        },
                        confirmButton = {},
                        dismissButton = {
                            TextButton(onClick = { activeDialogType = null }) {
                                Text(stringResource(id = R.string.cancel))
                            }
                        },
                    )
                }
                else -> {
                    val dialogTitle =
                        when (dialogType) {
                            SettingsDialogType.SUFFIX -> stringResource(id = R.string.settings_suffix_title)
                            SettingsDialogType.SB_URL -> stringResource(id = R.string.settings_sb_url_title)
                            SettingsDialogType.SB_STATUS_URL -> stringResource(id = R.string.settings_sb_status_url_title)
                            SettingsDialogType.MAX_DIFFERENCE -> stringResource(id = R.string.settings_max_difference_title)
                            else -> ""
                        }
                    val dialogLabel =
                        when (dialogType) {
                            SettingsDialogType.SUFFIX -> stringResource(id = R.string.settings_suffix_field_label)
                            SettingsDialogType.SB_URL -> stringResource(id = R.string.settings_sb_url_field_label)
                            SettingsDialogType.SB_STATUS_URL -> stringResource(id = R.string.settings_sb_status_url_field_label)
                            SettingsDialogType.MAX_DIFFERENCE -> stringResource(id = R.string.settings_max_difference_field_label)
                            else -> ""
                        }
                    AlertDialog(
                        onDismissRequest = { activeDialogType = null },
                        title = { Text(dialogTitle) },
                        text = {
                            Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                OutlinedTextField(
                                    value = textInputState,
                                    onValueChange = { textInputState = it },
                                    label = { Text(dialogLabel) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    when (dialogType) {
                                        SettingsDialogType.SUFFIX -> viewModel.updateAutoCleanSuffix(textInputState)
                                        SettingsDialogType.SB_URL -> viewModel.updateSponsorBlockUrl(textInputState)
                                        SettingsDialogType.SB_STATUS_URL -> viewModel.updateSponsorBlockStatusUrl(textInputState)
                                        SettingsDialogType.MAX_DIFFERENCE -> {
                                            val seconds = textInputState.toIntOrNull()?.coerceAtLeast(0) ?: 1
                                            viewModel.updateMaxDurationDifferenceSeconds(seconds)
                                        }
                                        else -> {}
                                    }
                                    activeDialogType = null
                                },
                            ) {
                                Text(stringResource(id = R.string.save))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { activeDialogType = null }) {
                                Text(stringResource(id = R.string.cancel))
                            }
                        },
                    )
                }
            }
        }
    }

    if (showChangelogDialog) {
        AlertDialog(
            onDismissRequest = { showChangelogDialog = false },
            title = { Text(stringResource(id = R.string.label_changelog)) },
            text = {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.height(300.dp),
                ) {
                    item {
                        Text(
                            text = BuildConfig.CHANGELOG,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showChangelogDialog = false }) {
                    Text(stringResource(id = R.string.close))
                }
            },
        )
    }

    if (showClearDownloadedVideosDialog) {
        AlertDialog(
            onDismissRequest = { showClearDownloadedVideosDialog = false },
            title = { Text(stringResource(id = R.string.settings_downloaded_videos_clear_title)) },
            text = { Text(stringResource(id = R.string.settings_downloaded_videos_clear_confirm_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearDownloadedVideos()
                        showClearDownloadedVideosDialog = false
                    },
                ) {
                    Text(stringResource(id = R.string.clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearDownloadedVideosDialog = false }) {
                    Text(stringResource(id = R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(modifier = modifier, colors = CardDefaults.cardColors()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            HorizontalDivider()
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(description)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingValueRow(
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
) {
    val modifier =
        if (onClick != null) {
            Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(vertical = 8.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
        }
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyLarge)
            Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private enum class SettingsDialogType {
    THEME,
    LANGUAGE,
    DOWNLOADER,
    SUFFIX,
    SB_URL,
    SB_STATUS_URL,
    SB_CATEGORIES,
    MAX_DIFFERENCE,
    ALREADY_DOWNLOADED_BEHAVIOR,
}

private val AlreadyDownloadedBehavior.stringResId: Int
    get() =
        when (this) {
            AlreadyDownloadedBehavior.ASK -> R.string.already_downloaded_behavior_ask
            AlreadyDownloadedBehavior.DOWNLOAD_AGAIN -> R.string.already_downloaded_behavior_download_again
            AlreadyDownloadedBehavior.SKIP -> R.string.already_downloaded_behavior_skip
        }

private fun resolveRelativePathFromUri(
    context: android.content.Context,
    uri: Uri,
): String {
    try {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)

        try {
            val docUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(uri, docId)
            context.contentResolver.query(
                docUri,
                arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use {
                    cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    if (index != -1) {
                        val dispName = cursor.getString(index)
                        if (!dispName.isNullOrBlank()) {
                            return "$dispName/"
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Fallback
        }

        val split = docId.split(":")
        val rawPath = if (split.size > 1) split[1] else docId
        val trimmedPath = rawPath.trim('/')
        return if (trimmedPath.isEmpty()) "SB Skip/" else "$trimmedPath/"
    } catch (e: Exception) {
        val path = uri.path ?: ""
        return if (path.isEmpty()) "SB Skip/" else "${path.trim('/')}/"
    }
}
