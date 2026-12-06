package com.nihaltp.sbskip.ui.main

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardDoubleArrowDown
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nihaltp.sbskip.R
import com.nihaltp.sbskip.model.DownloadQueueItem
import com.nihaltp.sbskip.model.DownloaderType
import com.nihaltp.sbskip.model.MainUiState
import com.nihaltp.sbskip.model.MediaType
import com.nihaltp.sbskip.model.PendingDownload
import com.nihaltp.sbskip.model.SponsorBlockCategory
import com.nihaltp.sbskip.ui.components.SponsorBlockCategoryPickerDialog
import com.nihaltp.sbskip.ui.main.components.cards.PendingDownloadCard
import com.nihaltp.sbskip.ui.main.components.cards.PlaylistDownloadCard
import com.nihaltp.sbskip.ui.main.components.cards.QueueItemCard
import com.nihaltp.sbskip.ui.main.components.common.EmptyStateCard
import com.nihaltp.sbskip.ui.main.components.common.SectionHeader
import com.nihaltp.sbskip.ui.main.dialogs.DuplicateDownloadDialog
import com.nihaltp.sbskip.ui.main.dialogs.DurationMismatchDialog
import com.nihaltp.sbskip.ui.main.dialogs.ErrorDetailsDialog
import com.nihaltp.sbskip.ui.main.dialogs.MediaConflictDialog
import com.nihaltp.sbskip.ui.main.dialogs.MediaDetailsDialog
import com.nihaltp.sbskip.ui.main.dialogs.PendingDownloadDetailsDialog
import com.nihaltp.sbskip.ui.main.dialogs.PlaylistDuplicateDialog
import com.nihaltp.sbskip.ui.main.dialogs.WatchlistPromptDialog
import com.nihaltp.sbskip.util.AppLogger
import com.nihaltp.sbskip.util.PermissionHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: MainUiState,
    onUrlChange: (String) -> Unit,
    onFileSelected: (Uri) -> Unit,
    onClearSelectedFile: () -> Unit,
    onSubmit: () -> Unit,
    onAutoDetectPending: (PendingDownload) -> Unit,
    onCancelPending: (PendingDownload) -> Unit,
    onConfirmPending: (PendingDownload) -> Unit,
    onStartManualPickForPending: (PendingDownload) -> Unit,
    onConvertVideoToAudioChange: (Boolean) -> Unit,
    onDeleteOriginalVideoChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDownloadedVideos: () -> Unit,
    onRemoveQueueItem: (DownloadQueueItem) -> Unit,
    onUndoRemoveQueueItem: (DownloadQueueItem) -> Unit,
    onDownloadQueueItem: (DownloadQueueItem) -> Unit,
    onDismissToast: (String) -> Unit,
    onRetryQueueItem: (Long, Boolean) -> Unit,
    onRetryAllFailed: () -> Unit,
    onProceedAnyway: () -> Unit,
    onCancelMismatchDialog: () -> Unit,
    onFindFile: () -> Unit,
    onCancelConflictDialog: () -> Unit,
    onReplaceConflict: () -> Unit,
    onRenameConflict: () -> Unit,
    onDismissWatchlistPrompt: () -> Unit,
    onCustomCategoriesChanged: (Set<SponsorBlockCategory>?) -> Unit,
    onDismissPermissionRevokedDialog: () -> Unit,
    onSearchNow: (PendingDownload) -> Unit,
    onSkipPlaylistVideo: () -> Unit,
    onDownloadPlaylistVideo: () -> Unit,
    onCancelPlaylistDownload: () -> Unit,
    onPlaylistConvertVideoToAudioChanged: (Boolean) -> Unit,
    onPlaylistDeleteOriginalVideoChanged: (Boolean) -> Unit,
    onPlaylistExpandedChanged: (Boolean) -> Unit,
    onProceedDuplicateDownload: () -> Unit,
    onSkipDuplicateDownload: () -> Unit,
    onPlaylistDuplicateConfirm: (Set<String>) -> Unit,
    onPlaylistDuplicateDismiss: () -> Unit,
    onStartPlaylistDownload: () -> Unit,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var filesPermissionGranted by remember {
        mutableStateOf(PermissionHelper.hasFilesPermission(context))
    }
    val filesPermissionLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions(),
        ) { results ->
            filesPermissionGranted = PermissionHelper.hasFilesPermission(context)
            AppLogger.metadata("Permissions: Files permission result from MainScreen: $results, hasPermission=$filesPermissionGranted")
        }
    val requestFilesPermissionWithRationale = {
        AppLogger.metadata("Permissions: Showing files permission rationale Toast and launching picker request...")
        Toast.makeText(context, context.resources.getString(R.string.permission_files_rationale), Toast.LENGTH_LONG).show()
        filesPermissionLauncher.launch(PermissionHelper.getRequiredFilesPermissions())
    }
    val coroutineScope = rememberCoroutineScope()
    val clipboardEmptyText = stringResource(id = R.string.clipboard_empty)

    var errorDialogItem by remember { mutableStateOf<DownloadQueueItem?>(null) }
    var detailsDialogItem by remember { mutableStateOf<DownloadQueueItem?>(null) }
    var detailsPendingDownloadItem by remember { mutableStateOf<PendingDownload?>(null) }
    var showCategoriesDialog by remember { mutableStateOf(false) }
    var isOptionsExpanded by remember { mutableStateOf(false) }
    var pendingExpanded by remember { mutableStateOf(false) }
    var queueExpanded by remember { mutableStateOf(false) }
    var failedExpanded by remember { mutableStateOf(false) }

    val showLocalCleanButton = uiState.selectedFileUri != null && uiState.urlInput.isNotBlank()
    val showDownloadAndCleanButton =
        uiState.selectedFileUri == null && uiState.urlInput.isNotBlank() &&
            (uiState.selectedDownloader == DownloaderType.YTDLP || uiState.isNewPipeInstalled)
    val showPlaylistDownloadButton =
        uiState.selectedFileUri == null && uiState.urlInput.isNotBlank() &&
            uiState.urlHasVideoAndPlaylist &&
            (uiState.selectedDownloader == DownloaderType.YTDLP || uiState.isNewPipeInstalled)
    val isVideoFile = uiState.selectedFileMediaType == MediaType.VIDEO
    val showConvertOnlyButton = uiState.selectedFileUri != null && uiState.urlInput.isBlank() && isVideoFile

    // Document picker for MP4, M4A, and MP3
    val filePickerLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocument(),
            onResult = { uri ->
                uri?.let(onFileSelected)
            },
        )

    val reauthorizeFolderLauncher =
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
                    AppLogger.error("MainScreen", e, "Failed to take persistable URI permission")
                }
            }
            // we should really call a ViewModel method here to resume processing,
            // but for now, we just dismiss the dialog and let the user tap again
            onDismissPermissionRevokedDialog()
        }

    LaunchedEffect(Unit) {
        // Permission requests now happen in the onboarding flow (first launch only).
        // The deferred per-feature re-asking lives in the ViewModel / Settings screen.
        AppLogger.metadata("Permissions: App launched. Onboarding handles first-run permission requests.")
    }

    // No Snackbar handling here anymore

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(id = R.string.title_main)) },
                actions = {
                    IconButton(
                        onClick = onOpenDownloadedVideos,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.History,
                            contentDescription = stringResource(id = R.string.downloaded_history_title),
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = stringResource(id = R.string.settings_title),
                        )
                    }
                },
            )
        },
        snackbarHost = {
            com.nihaltp.sbskip.ui.main.components.common.StackedToastHost(
                toastMessages = uiState.toastMessages,
                onActionClick = { toast ->
                    if (toast.itemToRestore != null) {
                        onUndoRemoveQueueItem(toast.itemToRestore)
                        onDismissToast(toast.id)
                    }
                },
                onDismissToast = { toast ->
                    onDismissToast(toast.id)
                },
            )
        },
    ) { paddingValues ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Card(colors = CardDefaults.cardColors()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(stringResource(id = R.string.paste_youtube_link_prompt), fontWeight = FontWeight.SemiBold)
                        OutlinedTextField(
                            value = uiState.urlInput,
                            onValueChange = onUrlChange,
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(stringResource(id = R.string.paste_youtube_prompt)) },
                            singleLine = true,
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                            ElevatedButton(onClick = {
                                val pasted = clipboardManager.getText()?.text.orEmpty().trim()
                                if (pasted.isBlank()) {
                                    coroutineScope.launch { snackbarHostState.showSnackbar(clipboardEmptyText) }
                                } else {
                                    onUrlChange(pasted)
                                }
                            }) {
                                Icon(Icons.Filled.ContentPaste, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(id = R.string.paste_button))
                            }

                            if (uiState.urlInput.isNotBlank()) {
                                val count = uiState.customSponsorBlockCategories?.size ?: uiState.globalSponsorBlockCategories.size
                                val labelText = stringResource(id = R.string.categories_btn, count)

                                ElevatedButton(
                                    onClick = { showCategoriesDialog = true },
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.FilterList,
                                        contentDescription = null,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(labelText)
                                }
                            }
                        }

                        if (showLocalCleanButton || showDownloadAndCleanButton || showConvertOnlyButton || showPlaylistDownloadButton) {
                            val isLoading = uiState.isFetchingMetadata || uiState.isVerifyingDuration
                            if (showPlaylistDownloadButton) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Button(
                                        onClick = onSubmit,
                                        enabled = !isLoading,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        if (isLoading) {
                                            CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        } else {
                                            Icon(Icons.Filled.CleaningServices, contentDescription = null)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(stringResource(id = R.string.download_and_clean_button))
                                    }
                                    Button(
                                        onClick = onStartPlaylistDownload,
                                        enabled = !isLoading,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        if (isLoading) {
                                            CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        } else {
                                            Icon(Icons.Filled.KeyboardDoubleArrowDown, contentDescription = null)
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(stringResource(id = R.string.download_playlist_button))
                                    }
                                }
                            } else {
                                Button(
                                    onClick = onSubmit,
                                    enabled = !isLoading,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    if (isLoading) {
                                        CircularProgressIndicator(modifier = Modifier.height(18.dp).width(18.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                    } else {
                                        Icon(Icons.Filled.CleaningServices, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                    }
                                    Text(
                                        text =
                                            if (uiState.isVerifyingDuration) {
                                                stringResource(id = R.string.dialog_verifying_duration)
                                            } else if (showDownloadAndCleanButton) {
                                                stringResource(id = R.string.download_and_clean_button)
                                            } else if (showConvertOnlyButton) {
                                                stringResource(id = R.string.convert_to_audio_button)
                                            } else {
                                                stringResource(id = R.string.clean_media_button)
                                            },
                                    )
                                }
                            }
                        }

                        if (isOptionsExpanded) {
                            HorizontalDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(id = R.string.convert_video_to_audio_title),
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = stringResource(id = R.string.convert_video_to_audio_desc),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color.Gray,
                                    )
                                }
                                Switch(
                                    checked = uiState.convertVideoToAudio,
                                    onCheckedChange = onConvertVideoToAudioChange,
                                )
                            }
                            if (uiState.convertVideoToAudio) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(id = R.string.delete_original_video_title),
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = stringResource(id = R.string.delete_original_video_desc),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color.Gray,
                                        )
                                    }
                                    Switch(
                                        checked = uiState.deleteOriginalVideo,
                                        onCheckedChange = onDeleteOriginalVideoChange,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { isOptionsExpanded = !isOptionsExpanded }
                                    .padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(id = R.string.options_button),
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector =
                                    if (isOptionsExpanded) {
                                        Icons.Filled.KeyboardDoubleArrowUp
                                    } else {
                                        Icons.Filled.KeyboardDoubleArrowDown
                                    },
                                contentDescription = stringResource(id = R.string.options_button),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            stringResource(
                                id =
                                    if (uiState.selectedFileUri != null) {
                                        R.string.selected_file_label
                                    } else {
                                        R.string.select_local_file_title
                                    },
                            ),
                            fontWeight = FontWeight.SemiBold,
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                if (uiState.selectedFileUri != null) {
                                    Text(
                                        text = uiState.selectedFileName.ifBlank { stringResource(id = R.string.no_media_selected) },
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (uiState.selectedFileUri == null) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ElevatedButton(
                                        onClick = {
                                            if (PermissionHelper.hasFilesPermission(context)) {
                                                filePickerLauncher.launch(
                                                    arrayOf("video/*", "audio/*"),
                                                )
                                            } else {
                                                requestFilesPermissionWithRationale()
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Filled.FolderOpen, contentDescription = null)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(stringResource(id = R.string.pick_file_button))
                                    }

                                    if (uiState.urlInput.isNotBlank()) {
                                        val isLoading = uiState.isFetchingMetadata || uiState.isDetectingFile
                                        OutlinedButton(
                                            onClick = {
                                                if (PermissionHelper.hasFilesPermission(context)) {
                                                    onFindFile()
                                                } else {
                                                    requestFilesPermissionWithRationale()
                                                }
                                            },
                                            enabled = !isLoading,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            if (isLoading) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.height(18.dp).width(18.dp),
                                                    strokeWidth = 2.dp,
                                                )
                                            } else {
                                                Icon(Icons.Filled.Search, contentDescription = null)
                                            }
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(stringResource(id = R.string.find_file_button))
                                        }
                                    }
                                }
                            }
                        }

                        if (uiState.selectedFileUri != null && uiState.selectedFileMediaType == MediaType.VIDEO) {
                            val isUrlEmpty = uiState.urlInput.isBlank()
                            val isConvertChecked = isUrlEmpty || uiState.convertVideoToAudio
                            Column(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                HorizontalDivider()

                                if (isUrlEmpty) {
                                    Text(
                                        text = stringResource(id = R.string.convert_to_audio_only_notice),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(id = R.string.convert_video_to_audio_title),
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = stringResource(id = R.string.convert_video_to_audio_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.Gray,
                                            )
                                        }
                                        Switch(
                                            checked = uiState.convertVideoToAudio,
                                            onCheckedChange = onConvertVideoToAudioChange,
                                        )
                                    }
                                }

                                if (isConvertChecked) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = stringResource(id = R.string.delete_original_video_title),
                                                fontWeight = FontWeight.Medium,
                                            )
                                            Text(
                                                text = stringResource(id = R.string.delete_original_video_desc),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = Color.Gray,
                                            )
                                        }
                                        Switch(
                                            checked = uiState.deleteOriginalVideo,
                                            onCheckedChange = onDeleteOriginalVideoChange,
                                        )
                                    }
                                }
                            }
                        }

                        if (uiState.selectedFileUri != null) {
                            TextButton(onClick = onClearSelectedFile) {
                                Text(stringResource(id = R.string.remove_picked_file_button))
                            }
                        }
                    }
                }
            }

            if (uiState.playlistDownloadState != null) {
                item {
                    SectionHeader(title = "Playlist Download")
                }
                item {
                    val downloadedCount =
                        uiState.playlistDownloadState.videos.count { v ->
                            uiState.queueItems.any { it.url.contains(v.videoId, ignoreCase = true) } ||
                                uiState.pendingDownloads.any { it.videoId == v.videoId }
                        }
                    val processingCount =
                        uiState.playlistDownloadState.videos.count { v ->
                            uiState.queueItems.any {
                                it.url.contains(v.videoId, ignoreCase = true) &&
                                    it.status == com.nihaltp.sbskip.model.DownloadQueueStatus.COMPLETED
                            }
                        }
                    PlaylistDownloadCard(
                        state = uiState.playlistDownloadState,
                        downloadedCount = downloadedCount,
                        processingCount = processingCount,
                        onDownload = onDownloadPlaylistVideo,
                        onSkip = onSkipPlaylistVideo,
                        onCancel = onCancelPlaylistDownload,
                        onConvertVideoToAudioChanged = onPlaylistConvertVideoToAudioChanged,
                        onDeleteOriginalVideoChanged = onPlaylistDeleteOriginalVideoChanged,
                        onExpandedChanged = onPlaylistExpandedChanged,
                    )
                }
            }

            if (uiState.pendingDownloads.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(id = R.string.pending_downloads_title))
                }
                val pendingItems = uiState.pendingDownloads
                val shouldExpandPending = pendingItems.size > 1 && pendingExpanded
                val itemsToShow = if (shouldExpandPending) pendingItems else pendingItems.take(1)
                items(itemsToShow, key = { it.videoId }) { pending ->
                    PendingDownloadCard(
                        pendingDownloadTitle = pending.title,
                        thumbnailUrl = pending.thumbnailUrl,
                        detectedFileName = pending.detectedFileName,
                        detectedFile = pending.detectedFile,
                        isDetecting = pending.isDetectingFile,
                        estimatedReadyAtEpochMillis = pending.estimatedReadyAtEpochMillis,
                        onAutoDetect = {
                            if (PermissionHelper.hasFilesPermission(context)) {
                                onAutoDetectPending(pending)
                            } else {
                                requestFilesPermissionWithRationale()
                            }
                        },
                        onSearchNow = {
                            if (PermissionHelper.hasFilesPermission(context)) {
                                onSearchNow(pending)
                            } else {
                                requestFilesPermissionWithRationale()
                            }
                        },
                        onPickFileManually = {
                            if (PermissionHelper.hasFilesPermission(context)) {
                                onStartManualPickForPending(pending)
                                filePickerLauncher.launch(arrayOf("video/*", "audio/*"))
                            } else {
                                requestFilesPermissionWithRationale()
                            }
                        },
                        onCancel = { onCancelPending(pending) },
                        onConfirmDetectedFile = { onConfirmPending(pending) },
                        onCardClick = { detailsPendingDownloadItem = pending },
                    )
                }
                if (pendingItems.size > 1) {
                    item {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { pendingExpanded = !pendingExpanded }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    if (pendingExpanded) {
                                        stringResource(id = R.string.show_less)
                                    } else {
                                        stringResource(id = R.string.show_all_videos, pendingItems.size)
                                    },
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector =
                                    if (pendingExpanded) {
                                        Icons.Filled.KeyboardDoubleArrowUp
                                    } else {
                                        Icons.Filled.KeyboardDoubleArrowDown
                                    },
                                contentDescription = if (pendingExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            val activeItems =
                uiState.queueItems.filter {
                    it.status != com.nihaltp.sbskip.model.DownloadQueueStatus.COMPLETED &&
                        it.status != com.nihaltp.sbskip.model.DownloadQueueStatus.FAILED
                }
            val failedItems = uiState.queueItems.filter { it.status == com.nihaltp.sbskip.model.DownloadQueueStatus.FAILED }
            val completedItems = uiState.queueItems.filter { it.status == com.nihaltp.sbskip.model.DownloadQueueStatus.COMPLETED }

            val allEmpty = activeItems.isEmpty() && failedItems.isEmpty() && completedItems.isEmpty()

            if (activeItems.isNotEmpty() || allEmpty) {
                item {
                    SectionHeader(title = stringResource(id = R.string.media_queue_title))
                }
            }

            if (allEmpty) {
                item {
                    EmptyStateCard(
                        title = stringResource(id = R.string.no_jobs_title),
                        body = stringResource(id = R.string.no_jobs_body),
                    )
                }
            } else {
                val shouldExpandQueue = activeItems.size > 1 && queueExpanded
                val queueItemsToShow = if (shouldExpandQueue) activeItems else activeItems.take(1)
                items(queueItemsToShow, key = { it.id }) { queueItem ->
                    QueueItemCard(
                        item = queueItem,
                        onRetry = { id -> onRetryQueueItem(id, false) },
                        onRemove = { itemId ->
                            val item = uiState.queueItems.find { it.id == itemId }
                            item?.let {
                                onRemoveQueueItem(it)
                            }
                        },
                        onErrorClick = { errorDialogItem = it },
                        onCardClick = { detailsDialogItem = it },
                    )
                }
                if (activeItems.size > 1) {
                    item {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { queueExpanded = !queueExpanded }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    if (queueExpanded) {
                                        stringResource(id = R.string.show_less)
                                    } else {
                                        stringResource(id = R.string.show_all_videos, activeItems.size)
                                    },
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector =
                                    if (queueExpanded) {
                                        Icons.Filled.KeyboardDoubleArrowUp
                                    } else {
                                        Icons.Filled.KeyboardDoubleArrowDown
                                    },
                                contentDescription = if (queueExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (failedItems.isNotEmpty()) {
                item {
                    SectionHeader(
                        title = stringResource(id = R.string.failed_media_title, failedItems.size),
                        trailingAction = {
                            IconButton(onClick = onRetryAllFailed) {
                                Icon(
                                    Icons.Filled.Refresh,
                                    contentDescription = stringResource(R.string.retry_all_failed_desc),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        },
                    )
                }
                val shouldExpandFailed = failedItems.size > 1 && failedExpanded
                val failedItemsToShow = if (shouldExpandFailed) failedItems else failedItems.take(1)
                items(failedItemsToShow, key = { it.id }) { queueItem ->
                    QueueItemCard(
                        item = queueItem,
                        onRetry = { id -> onRetryQueueItem(id, false) },
                        onRemove = { itemId ->
                            val item = uiState.queueItems.find { it.id == itemId }
                            item?.let {
                                onRemoveQueueItem(it)
                            }
                        },
                        onErrorClick = { errorDialogItem = it },
                        onCardClick = { detailsDialogItem = it },
                    )
                }
                if (failedItems.size > 1) {
                    item {
                        Row(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .clickable { failedExpanded = !failedExpanded }
                                    .padding(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    if (failedExpanded) {
                                        stringResource(id = R.string.show_less)
                                    } else {
                                        stringResource(id = R.string.show_all_videos, failedItems.size)
                                    },
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector =
                                    if (failedExpanded) {
                                        Icons.Filled.KeyboardDoubleArrowUp
                                    } else {
                                        Icons.Filled.KeyboardDoubleArrowDown
                                    },
                                contentDescription = if (failedExpanded) "Collapse" else "Expand",
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (completedItems.isNotEmpty()) {
                item {
                    SectionHeader(title = stringResource(id = R.string.processed_media_title))
                }
                items(completedItems.reversed(), key = { it.id }) { queueItem ->
                    QueueItemCard(
                        item = queueItem,
                        onRetry = { id -> onRetryQueueItem(id, false) },
                        onRemove = { itemId ->
                            val item = uiState.queueItems.find { it.id == itemId }
                            item?.let {
                                onRemoveQueueItem(it)
                            }
                        },
                        onErrorClick = { errorDialogItem = it },
                        onCardClick = { detailsDialogItem = it },
                    )
                }
            }
        }
    }

    ErrorDetailsDialog(
        item = errorDialogItem,
        onDismiss = { errorDialogItem = null },
        onRetryQueueItem = onRetryQueueItem,
        onDownload = onDownloadQueueItem,
    )

    MediaDetailsDialog(
        item = detailsDialogItem,
        onDismiss = { detailsDialogItem = null },
    )

    PendingDownloadDetailsDialog(
        item = detailsPendingDownloadItem,
        onDismiss = { detailsPendingDownloadItem = null },
    )

    WatchlistPromptDialog(
        show = uiState.showWatchlistPromptDialog,
        onOpenSettings = onOpenSettings,
        onDismissWatchlistPrompt = onDismissWatchlistPrompt,
    )

    DurationMismatchDialog(
        show = uiState.showDurationMismatchDialog,
        mismatchFileDuration = uiState.mismatchFileDuration,
        mismatchYoutubeDuration = uiState.mismatchYoutubeDuration,
        onProceedAnyway = onProceedAnyway,
        onCancelMismatchDialog = onCancelMismatchDialog,
    )

    MediaConflictDialog(
        show = uiState.showConflictDialog,
        conflictFileName = uiState.conflictFileName,
        onReplaceConflict = onReplaceConflict,
        onRenameConflict = onRenameConflict,
        onCancelConflictDialog = onCancelConflictDialog,
    )

    DuplicateDownloadDialog(
        show = uiState.showDuplicateDownloadDialog,
        videoTitle = uiState.duplicateVideoInfo?.title.orEmpty(),
        onDownloadAgain = onProceedDuplicateDownload,
        onSkip = onSkipDuplicateDownload,
    )

    if (uiState.showPlaylistDuplicateDialog && uiState.playlistDuplicateVideos.isNotEmpty()) {
        PlaylistDuplicateDialog(
            show = true,
            duplicateVideos = uiState.playlistDuplicateVideos,
            onConfirm = { selectedVideoIds ->
                uiState.playlistDuplicateAction?.invoke(selectedVideoIds)
                onPlaylistDuplicateConfirm(selectedVideoIds)
            },
            onDismiss = {
                onPlaylistDuplicateDismiss()
            },
        )
    }

    if (showCategoriesDialog) {
        val title = stringResource(id = R.string.categories_dialog_title_runtime)
        val initial = uiState.customSponsorBlockCategories ?: uiState.globalSponsorBlockCategories
        SponsorBlockCategoryPickerDialog(
            title = title,
            initialCategories = initial,
            onCategoriesChanged = onCustomCategoriesChanged,
            onDismissRequest = { showCategoriesDialog = false },
            showResetButton = uiState.customSponsorBlockCategories != null,
            onReset = { onCustomCategoriesChanged(null) },
        )
    }

    if (uiState.showPermissionRevokedDialog && uiState.revokedWatchlistFolder != null) {
        com.nihaltp.sbskip.ui.main.dialogs.RevokedPermissionDialog(
            folderName = uiState.revokedWatchlistFolder.path,
            onDismiss = onDismissPermissionRevokedDialog,
            onReauthorize = {
                // Launch the folder picker again
                reauthorizeFolderLauncher.launch(null)
            },
        )
    }
}
