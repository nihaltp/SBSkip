package com.nihaltp.sbskip.ui.main

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nihaltp.sbskip.R
import com.nihaltp.sbskip.data.repository.DownloadedVideoRepository
import com.nihaltp.sbskip.data.repository.QueueRepository
import com.nihaltp.sbskip.data.repository.SettingsRepository
import com.nihaltp.sbskip.model.AlreadyDownloadedBehavior
import com.nihaltp.sbskip.model.DetectedFile
import com.nihaltp.sbskip.model.DownloadQueueStatus
import com.nihaltp.sbskip.model.DownloadSource
import com.nihaltp.sbskip.model.DownloaderType
import com.nihaltp.sbskip.model.DuplicateVideoInfo
import com.nihaltp.sbskip.model.MainUiState
import com.nihaltp.sbskip.model.MediaType
import com.nihaltp.sbskip.model.PendingDownload
import com.nihaltp.sbskip.model.PendingEnqueueData
import com.nihaltp.sbskip.model.SponsorBlockCategory
import com.nihaltp.sbskip.model.YouTubeMetadata
import com.nihaltp.sbskip.navigation.ShareIntentEvent
import com.nihaltp.sbskip.storage.DownloadStorage
import com.nihaltp.sbskip.util.AppLogger
import com.nihaltp.sbskip.util.Constants
import com.nihaltp.sbskip.util.NetworkErrorClassifier
import com.nihaltp.sbskip.util.fetcher.YouTubeOEmbedFetcher
import com.nihaltp.sbskip.util.parser.YouTubeUrlParser
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class MainViewModel
    @Inject
    constructor(
        private val queueRepository: QueueRepository,
        private val settingsRepository: SettingsRepository,
        private val downloadedVideoRepository: DownloadedVideoRepository,
        private val downloadStorage: DownloadStorage,
        @ApplicationContext private val context: Context,
    ) : ViewModel() {
        /** Determines the download source based on the user's selected downloader type. */
        private suspend fun enqueueDownloadSource(localFileUri: String = ""): DownloadSource =
            if (localFileUri.isNotBlank()) {
                DownloadSource.LOCAL_FILE
            } else if (settingsRepository.settings.first().downloader == DownloaderType.YTDLP) {
                DownloadSource.YTDLP
            } else {
                DownloadSource.LOCAL_FILE
            }

        private val _uiState = MutableStateFlow(MainUiState())
        val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

        // Tracks the delayed auto-detect coroutine for each pending download (keyed by videoId).
        // Cancelling the job allows the user to trigger detection early via "Search now".
        private val pendingDetectJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

        // Tracks videoIds that are currently being downloaded, so a second concurrent request
        // for the same video is skipped instead of starting a duplicate download.
        private val downloadsInProgress = mutableSetOf<String>()
        private val downloadsInProgressGuard = Any()

        init {
            viewModelScope.launch {
                queueRepository.observeQueue().collect { queueItems ->
                    _uiState.update { it.copy(queueItems = queueItems) }
                }
            }
            viewModelScope.launch {
                queueRepository.resumeStuckItems()
                val initialSettings = settingsRepository.settings.first()
                _uiState.update {
                    it.copy(
                        convertVideoToAudio = initialSettings.defaultConvertVideoToAudio,
                        deleteOriginalVideo = initialSettings.defaultDeleteOriginalVideo,
                        pendingDownloads = initialSettings.pendingDownloads,
                        playlistDownloadState = initialSettings.playlistDownloadState,
                        selectedDownloader = initialSettings.downloader,
                    )
                }
                settingsRepository.settings.collect { settings ->
                    _uiState.update {
                        it.copy(
                            globalSponsorBlockCategories = settings.sponsorBlockSettings.categories,
                            selectedDownloader = settings.downloader,
                        )
                    }
                }
            }
            viewModelScope.launch {
                _uiState
                    .map { Pair(it.pendingDownloads, it.playlistDownloadState) }
                    .distinctUntilChanged()
                    .collect { (pending, playlist) ->
                        settingsRepository.update { settings ->
                            settings.copy(
                                pendingDownloads = pending,
                                playlistDownloadState = playlist,
                            )
                        }
                    }
            }

            checkNewPipeInstalled()
        }

        fun checkNewPipeInstalled() {
            val installed =
                runCatching {
                    context.packageManager.getPackageInfo(NEWPIPE_PACKAGE_NAME, 0)
                }.isSuccess
            _uiState.update { it.copy(isNewPipeInstalled = installed) }
        }

        fun onUrlChanged(value: String) {
            val videoId = YouTubeUrlParser.extractVideoId(value)
            val playlistId = YouTubeUrlParser.extractPlaylistId(value)
            val hasBoth = !videoId.isNullOrBlank() && !playlistId.isNullOrBlank()
            _uiState.update {
                it.copy(
                    urlInput = value,
                    customSponsorBlockCategories = if (value.isBlank()) null else it.customSponsorBlockCategories,
                    urlHasVideoAndPlaylist = hasBoth,
                )
            }
        }

        fun onCustomCategoriesChanged(categories: Set<SponsorBlockCategory>?) {
            _uiState.update { it.copy(customSponsorBlockCategories = categories) }
        }

        fun onFileSelected(uri: Uri) {
            viewModelScope.launch {
                val state = uiState.value
                val pendingPicker = state.pendingDownloadForFilePicker
                if (pendingPicker != null) {
                    val metadata = downloadStorage.queryMetadata(uri.toString())
                    val name = metadata?.let { "${it.title}.${it.extension}" } ?: context.getString(R.string.imported_file_fallback)
                    _uiState.update { it.copy(pendingDownloadForFilePicker = null) }
                    enqueuePendingDownload(pendingPicker, uri.toString(), name)
                    return@launch
                }

                val metadata = downloadStorage.queryMetadata(uri.toString())
                val name = metadata?.let { "${it.title}.${it.extension}" } ?: context.getString(R.string.imported_file_fallback)
                val mediaType =
                    if (metadata?.extension == "mp3" || metadata?.extension == "m4a" || metadata?.extension == "aac") {
                        MediaType.AUDIO
                    } else {
                        MediaType.VIDEO
                    }
                _uiState.update {
                    it.copy(
                        selectedFileUri = uri.toString(),
                        selectedFileName = name,
                        selectedFileMediaType = mediaType,
                    )
                }
            }
        }

        fun clearSelectedFile() {
            _uiState.update {
                it.copy(
                    selectedFileUri = null,
                    selectedFileName = "",
                    selectedFileMediaType = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                )
            }
        }

        fun onConvertVideoToAudioChanged(value: Boolean) {
            _uiState.update { it.copy(convertVideoToAudio = value) }
        }

        fun onDeleteOriginalVideoChanged(value: Boolean) {
            _uiState.update { it.copy(deleteOriginalVideo = value) }
        }

        fun queueCurrentItem() {
            viewModelScope.launch {
                queueCurrentItemInternal()
            }
        }

        fun startDownloadAndClean() {
            viewModelScope.launch {
                val state = uiState.value
                startDownloadAndCleanInternal(state.convertVideoToAudio, state.deleteOriginalVideo)
            }
        }

        fun startPlaylistDownload() {
            viewModelScope.launch {
                val state = uiState.value
                startDownloadAndCleanInternal(state.convertVideoToAudio, state.deleteOriginalVideo, forcePlaylist = true)
            }
        }

        fun findFileForUrl() {
            viewModelScope.launch {
                val state = uiState.value
                findFileForUrlInternal(state.convertVideoToAudio, state.deleteOriginalVideo)
            }
        }

        fun dismissPermissionRevokedDialog() {
            _uiState.update { it.copy(showPermissionRevokedDialog = false, revokedWatchlistFolder = null) }
        }

        fun autoDetectAndClean(pendingDownload: PendingDownload) {
            viewModelScope.launch {
                autoDetectAndCleanInternal(pendingDownload)
            }
        }

        /**
         * Called when the user taps "Search now" on a PendingDownloadCard.
         * Cancels the ongoing delay (if any) and runs auto-detect immediately.
         */
        fun triggerAutoDetectNow(pendingDownload: PendingDownload) {
            // Cancel the scheduled delay job, if it exists
            pendingDetectJobs.remove(pendingDownload.videoId)?.cancel()
            // Clear the countdown so the card stops showing the timer
            _uiState.update { state ->
                state.copy(
                    pendingDownloads =
                        state.pendingDownloads.map {
                            if (it.videoId == pendingDownload.videoId) {
                                it.copy(estimatedReadyAtEpochMillis = null)
                            } else {
                                it
                            }
                        },
                )
            }
            viewModelScope.launch {
                autoDetectAndCleanInternal(pendingDownload.copy(estimatedReadyAtEpochMillis = null))
            }
        }

        fun confirmDetectedFile(pendingDownload: PendingDownload) {
            viewModelScope.launch {
                val detected = pendingDownload.detectedFile ?: return@launch
                val detectedName = pendingDownload.detectedFileName ?: context.getString(R.string.detected_file_fallback)
                enqueuePendingDownload(pendingDownload, detected.uri, detectedName, detected.relativePath, detected.folderUri)
            }
        }

        fun skipPlaylistVideo() {
            _uiState.update { state ->
                val plState = state.playlistDownloadState ?: return@update state
                if (plState.currentIndex + 1 < plState.videos.size) {
                    state.copy(
                        playlistDownloadState = plState.copy(currentIndex = plState.currentIndex + 1),
                    )
                } else {
                    // Playlist finished
                    state.copy(playlistDownloadState = null)
                }
            }
        }

        /**
         * Looks up [videoId] in the downloaded-videos database and applies the behavior configured
         * in the settings.
         *
         * @return [DuplicateDecision.PROCEED] when the caller may continue with the download.
         */
        private suspend fun handleAlreadyDownloaded(
            videoId: String,
            title: String = "",
            youtubeUrl: String = "",
            mediaType: MediaType = MediaType.VIDEO,
            isFromPlaylist: Boolean = false,
            isLocalFile: Boolean = false,
        ): DuplicateDecision {
            val cleanVideoId = YouTubeUrlParser.cleanVideoId(videoId) ?: return DuplicateDecision.PROCEED
            val existing =
                try {
                    downloadedVideoRepository.findByVideoId(cleanVideoId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                    ?: return DuplicateDecision.PROCEED

            val behavior = settingsRepository.settings.first().alreadyDownloadedBehavior
            AppLogger.metadata(
                "Duplicate check: '$cleanVideoId' is already downloaded (behavior=$behavior)",
            )

            return when (behavior) {
                AlreadyDownloadedBehavior.DOWNLOAD_AGAIN -> DuplicateDecision.PROCEED
                AlreadyDownloadedBehavior.SKIP -> {
                    showToast(context.getString(R.string.duplicate_download_skipped))
                    DuplicateDecision.SKIPPED
                }
                AlreadyDownloadedBehavior.ASK -> {
                    _uiState.update {
                        it.copy(
                            showDuplicateDownloadDialog = true,
                            duplicateVideoInfo =
                                DuplicateVideoInfo(
                                    videoId = cleanVideoId,
                                    title = title.ifBlank { existing.title.orEmpty() },
                                    youtubeUrl = youtubeUrl,
                                    mediaType = mediaType,
                                    isFromPlaylist = isFromPlaylist,
                                    isLocalFile = isLocalFile,
                                ),
                        )
                    }
                    DuplicateDecision.ASKED
                }
            }
        }

        /**
         * Claims [videoId] for download, preventing concurrent duplicate downloads.
         * Returns false if another caller already claimed this videoId.
         */
        private fun claimDownload(videoId: String): Boolean {
            synchronized(downloadsInProgressGuard) {
                return if (videoId in downloadsInProgress) {
                    false
                } else {
                    downloadsInProgress.add(videoId)
                    true
                }
            }
        }

        private fun releaseDownload(videoId: String) {
            synchronized(downloadsInProgressGuard) {
                downloadsInProgress.remove(videoId)
            }
        }

        /**
         * The user confirmed the duplicate download dialog: continue with the download.
         */
        fun proceedDuplicateDownload() {
            val info = uiState.value.duplicateVideoInfo ?: return
            _uiState.update {
                it.copy(showDuplicateDownloadDialog = false, duplicateVideoInfo = null)
            }

            when {
                info.isFromPlaylist -> downloadPlaylistVideo(force = true)
                info.isLocalFile ->
                    viewModelScope.launch {
                        queueCurrentItemInternal(skipDuplicateCheck = true)
                    }
                else ->
                    viewModelScope.launch {
                        val state = uiState.value
                        startDownloadAndCleanInternal(
                            convertVideoToAudio = state.convertVideoToAudio,
                            deleteOriginalVideo = state.deleteOriginalVideo,
                            skipDuplicateCheck = true,
                            inputUrl = info.youtubeUrl.ifBlank { null },
                        )
                    }
            }
        }

        /**
         * The user declined the duplicate download dialog: do not download the video again.
         */
        fun skipDuplicateDownload() {
            val info = uiState.value.duplicateVideoInfo
            _uiState.update {
                it.copy(showDuplicateDownloadDialog = false, duplicateVideoInfo = null)
            }

            if (info?.isFromPlaylist == true) {
                // Move on to the next video of the playlist.
                skipPlaylistVideo()
            }
            showToast(context.getString(R.string.duplicate_download_skipped))
        }

        fun confirmPlaylistDuplicates(selectedVideoIds: Set<String>) {
            val state = uiState.value
            val action = state.playlistDuplicateAction
            _uiState.update {
                it.copy(
                    showPlaylistDuplicateDialog = false,
                    playlistDuplicateVideos = emptyList(),
                    playlistDuplicateAction = null,
                )
            }
            action?.invoke(selectedVideoIds)
        }

        fun dismissPlaylistDuplicates() {
            _uiState.update {
                it.copy(
                    showPlaylistDuplicateDialog = false,
                    playlistDuplicateVideos = emptyList(),
                    playlistDuplicateAction = null,
                )
            }
        }

        fun downloadPlaylistVideo(force: Boolean = false) {
            val playlistState = uiState.value.playlistDownloadState ?: return
            val currentVideo = playlistState.videos.getOrNull(playlistState.currentIndex) ?: return

            viewModelScope.launch {
                val useYtDlp = settingsRepository.settings.first().downloader == DownloaderType.YTDLP
                if (useYtDlp) {
                    if (!force) {
                        val decision =
                            handleAlreadyDownloaded(
                                videoId = currentVideo.videoId,
                                title = currentVideo.title,
                                youtubeUrl = Constants.buildYouTubeWatchUrl(currentVideo.videoId),
                                isFromPlaylist = true,
                            )
                        if (decision == DuplicateDecision.ASKED) {
                            return@launch
                        }
                        if (decision == DuplicateDecision.SKIPPED) {
                            skipPlaylistVideo()
                            return@launch
                        }
                    }

                    val state = uiState.value
                    val plState = state.playlistDownloadState ?: return@launch
                    val video = plState.videos.getOrNull(plState.currentIndex) ?: return@launch
                    val normalizedUrl = Constants.buildYouTubeWatchUrl(video.videoId)

                    val success =
                        startYtDlpDownload(
                            url = normalizedUrl,
                            videoId = video.videoId,
                            playlistId = null,
                            convertVideoToAudio = plState.convertVideoToAudio,
                            deleteOriginalVideo = plState.deleteOriginalVideo,
                            skipDuplicateCheck = true,
                        )

                    if (success) {
                        _uiState.update { st ->
                            val ps = st.playlistDownloadState ?: return@update st
                            val nextIndex = ps.currentIndex + 1
                            val newPs = if (nextIndex < ps.videos.size) ps.copy(currentIndex = nextIndex) else null
                            st.copy(playlistDownloadState = newPs)
                        }
                    } else {
                        // Failed to enqueue, show error but don't advance
                        showToast("Failed to enqueue playlist video: ${video.title}")
                    }
                    return@launch
                }

                if (!force) {
                    val decision =
                        handleAlreadyDownloaded(
                            videoId = currentVideo.videoId,
                            title = currentVideo.title,
                            youtubeUrl = Constants.buildYouTubeWatchUrl(currentVideo.videoId),
                            isFromPlaylist = true,
                        )
                    if (decision == DuplicateDecision.ASKED) {
                        // The confirmation dialog is shown; wait for the user to decide.
                        return@launch
                    }
                    if (decision == DuplicateDecision.SKIPPED) {
                        // Move on to the next video of the playlist.
                        skipPlaylistVideo()
                        return@launch
                    }
                }

                val state = uiState.value
                val plState = state.playlistDownloadState ?: return@launch
                val video = plState.videos.getOrNull(plState.currentIndex) ?: return@launch

                // Launch NewPipe
                val normalizedUrl = Constants.buildYouTubeWatchUrl(video.videoId)
                val customCategories = state.customSponsorBlockCategories
                // Launch NewPipe before doing network metadata requests so the download begins immediately.
                launchNewPipe(normalizedUrl)

                // Spawn pending download with custom categories (not encoded in URL)
                val now = System.currentTimeMillis()
                val maxExistingTimer = state.pendingDownloads.mapNotNull { it.estimatedReadyAtEpochMillis }.maxOrNull() ?: now
                val startFrom = maxOf(now, maxExistingTimer)
                val waitMillis = DEFAULT_DOWNLOAD_WAIT_SECONDS * 1000L
                val estimatedReady = startFrom + waitMillis

                val pendingDownload =
                    PendingDownload(
                        videoId = video.videoId,
                        url = normalizedUrl,
                        title = video.title,
                        thumbnailUrl = video.thumbnailUrl,
                        createdAtEpochMillis = now,
                        convertVideoToAudio = plState.convertVideoToAudio,
                        deleteOriginalVideo = plState.deleteOriginalVideo,
                        estimatedReadyAtEpochMillis = estimatedReady,
                        customSponsorBlockCategories = customCategories,
                    )

                _uiState.update { st ->
                    val nextIndex = plState.currentIndex + 1
                    val newPlState =
                        if (nextIndex < plState.videos.size) {
                            plState.copy(currentIndex = nextIndex)
                        } else {
                            null
                        }
                    st.copy(
                        pendingDownloads = st.pendingDownloads + pendingDownload,
                        playlistDownloadState = newPlState,
                    )
                }

                // Auto detect job
                val detectJob =
                    viewModelScope.launch {
                        val delayMillis = estimatedReady - System.currentTimeMillis()
                        if (delayMillis > 0) {
                            kotlinx.coroutines.delay(delayMillis)
                        }
                        _uiState.update { st ->
                            st.copy(
                                pendingDownloads =
                                    st.pendingDownloads.map {
                                        if (it.videoId == pendingDownload.videoId) {
                                            it.copy(estimatedReadyAtEpochMillis = null)
                                        } else {
                                            it
                                        }
                                    },
                            )
                        }
                        autoDetectAndCleanInternal(pendingDownload.copy(estimatedReadyAtEpochMillis = null))
                    }
                pendingDetectJobs[video.videoId] = detectJob
            }
        }

        fun cancelPlaylistDownload() {
            _uiState.update { it.copy(playlistDownloadState = null) }
        }

        fun setPlaylistConvertVideoToAudio(value: Boolean) {
            _uiState.update { state ->
                state.playlistDownloadState?.let { pl ->
                    state.copy(playlistDownloadState = pl.copy(convertVideoToAudio = value))
                } ?: state
            }
        }

        fun setPlaylistDeleteOriginalVideo(value: Boolean) {
            _uiState.update { state ->
                state.playlistDownloadState?.let { pl ->
                    state.copy(playlistDownloadState = pl.copy(deleteOriginalVideo = value))
                } ?: state
            }
        }

        fun setPlaylistExpanded(value: Boolean) {
            _uiState.update { state ->
                state.playlistDownloadState?.let { pl ->
                    state.copy(playlistDownloadState = pl.copy(expanded = value))
                } ?: state
            }
        }

        fun cancelPendingDownload(pendingDownload: PendingDownload) {
            _uiState.update { state ->
                state.copy(
                    pendingDownloads = state.pendingDownloads.filter { it.videoId != pendingDownload.videoId },
                )
            }
        }

        fun startManualPickForPendingDownload(pendingDownload: PendingDownload) {
            _uiState.update { it.copy(pendingDownloadForFilePicker = pendingDownload) }
        }

        private suspend fun enqueuePendingDownload(
            pendingDownload: PendingDownload,
            fileUri: String,
            displayName: String,
            knownRelativePath: String? = null,
            knownFolderUri: String? = null,
            customFolderUri: String? = null,
        ) {
            val settings = settingsRepository.settings.first()
            val metadata = downloadStorage.queryMetadata(fileUri)
            val isAudioExtension =
                metadata?.extension == "mp3" ||
                    metadata?.extension == "m4a" ||
                    metadata?.extension == "aac"
            // Use per-download choices if the pending download was started from the dialog;
            // fall back to settings defaults only for audio extensions.
            val convertVideoToAudio = pendingDownload.convertVideoToAudio || isAudioExtension
            val deleteOriginalVideo = if (convertVideoToAudio) pendingDownload.deleteOriginalVideo else settings.defaultDeleteOriginalVideo
            val mediaType =
                if (convertVideoToAudio) {
                    MediaType.AUDIO
                } else {
                    MediaType.VIDEO
                }

            var finalFolderUri: String? = customFolderUri
            var relativePath: String = ""

            if (finalFolderUri == null) {
                // We check if the source file is in a watchlist folder.
                if (knownFolderUri != null) {
                    finalFolderUri = knownFolderUri
                    relativePath = knownRelativePath ?: ""
                } else {
                    val matched = downloadStorage.getMatchedWatchlistFolder(fileUri)
                    if (matched != null) {
                        finalFolderUri = matched.folder.uri
                        relativePath = matched.relativePath
                    }
                }

                if (finalFolderUri != null && !downloadStorage.hasPersistedPermission(finalFolderUri!!)) {
                    _uiState.update {
                        it.copy(
                            showPermissionRevokedDialog = true,
                            revokedWatchlistFolder =
                                settings.watchlist.find {
                                        folder ->
                                    folder.uri == finalFolderUri
                                } ?: com.nihaltp.sbskip.model.WatchlistFolder("", ""),
                            pendingEnqueueData =
                                PendingEnqueueData(
                                    fileUri = fileUri,
                                    title = displayName.ifBlank { pendingDownload.title },
                                    youtubeUrl = pendingDownload.url,
                                    mediaType = mediaType,
                                    convertVideoToAudio = convertVideoToAudio,
                                    deleteOriginalVideo = deleteOriginalVideo,
                                    customFolderUri = customFolderUri,
                                    pendingDownload = pendingDownload,
                                ),
                        )
                    }
                    return
                }
            }

            // Conflict check!
            val sourceExtension = metadata?.extension ?: "mp4"
            val title = displayName.ifBlank { pendingDownload.title }
            val baseTitle =
                if (title.endsWith(".$sourceExtension", ignoreCase = true)) {
                    title.substring(0, title.length - sourceExtension.length - 1)
                } else {
                    title
                }

            val targetTitle = baseTitle + settings.autoCleanSuffix
            val targetExtension = if (convertVideoToAudio || mediaType == MediaType.AUDIO) "m4a" else sourceExtension

            val exists = downloadStorage.checkFileExists(targetTitle, targetExtension, mediaType, finalFolderUri)
            if (exists) {
                _uiState.update {
                    it.copy(
                        showConflictDialog = true,
                        conflictFileName = "$targetTitle.$targetExtension",
                        pendingEnqueueData =
                            PendingEnqueueData(
                                fileUri = fileUri,
                                title = title,
                                youtubeUrl = pendingDownload.url,
                                mediaType = mediaType,
                                convertVideoToAudio = convertVideoToAudio,
                                deleteOriginalVideo = deleteOriginalVideo,
                                customFolderUri = finalFolderUri,
                                relativePath = relativePath,
                                pendingDownload = pendingDownload,
                            ),
                    )
                }
                return
            }

            val result =
                queueRepository.enqueue(
                    localFileUri = fileUri,
                    title = title,
                    youtubeUrl = pendingDownload.url,
                    mediaType = mediaType,
                    convertVideoToAudio = convertVideoToAudio,
                    deleteOriginalVideo = deleteOriginalVideo,
                    audioOutputDirUri = if (mediaType == MediaType.AUDIO) finalFolderUri else null,
                    videoOutputDirUri = if (mediaType == MediaType.VIDEO) finalFolderUri else null,
                    relativePath = relativePath,
                    downloadSource = enqueueDownloadSource(fileUri),
                    customSponsorBlockCategories = pendingDownload.customSponsorBlockCategories,
                )

            val toast =
                com.nihaltp.sbskip.model.ToastMessage(
                    message = if (result.success) context.getString(R.string.snackbar_media_enqueued) else result.message,
                )
            scheduleToastDismiss(toast.id)
            _uiState.update { state ->
                if (result.success) {
                    state.copy(
                        pendingDownloads = state.pendingDownloads.filter { it.videoId != pendingDownload.videoId },
                        toastMessages = state.toastMessages + toast,
                    )
                } else {
                    state.copy(toastMessages = state.toastMessages + toast)
                }
            }
        }

        private suspend fun findFileForUrlInternal(
            convertVideoToAudio: Boolean,
            deleteOriginalVideo: Boolean,
        ) {
            val state = uiState.value
            val inputUrl = state.urlInput.trim()
            val videoId = YouTubeUrlParser.extractVideoId(inputUrl)
            val playlistId = YouTubeUrlParser.extractPlaylistId(inputUrl)

            if (!playlistId.isNullOrBlank() && videoId.isNullOrBlank()) {
                showToast("Find File is not currently supported for playlists.")
                return
            }

            if (inputUrl.isBlank() || videoId.isNullOrBlank()) {
                showToast(context.getString(R.string.enter_valid_url))
                return
            }

            _uiState.update { it.copy(isFetchingMetadata = true) }

            val normalizedUrl = Constants.buildYouTubeWatchUrl(videoId)
            val customCategories = state.customSponsorBlockCategories

            val metadata =
                runCatching { YouTubeOEmbedFetcher.fetch(videoId) }.getOrElse {
                    YouTubeMetadata(
                        title = state.urlInput.ifBlank { videoId },
                        authorName = null,
                        authorUrl = null,
                        thumbnailUrl = null,
                    )
                }

            val pendingDownload =
                PendingDownload(
                    videoId = videoId,
                    url = normalizedUrl,
                    title = metadata.title.orEmpty().ifBlank { videoId },
                    thumbnailUrl = metadata.thumbnailUrl,
                    createdAtEpochMillis = System.currentTimeMillis(),
                    convertVideoToAudio = convertVideoToAudio,
                    deleteOriginalVideo = deleteOriginalVideo,
                    customSponsorBlockCategories = customCategories,
                )

            _uiState.update { state ->
                state.copy(
                    urlInput = "",
                    pendingDownloads = state.pendingDownloads + pendingDownload,
                    isFetchingMetadata = false,
                    customSponsorBlockCategories = null,
                )
            }

            autoDetectAndCleanInternal(pendingDownload)
        }

        fun handleSharedText(event: ShareIntentEvent) {
            if (event.text != null) {
                onUrlChanged(event.text)
            }
            if (event.fileUri != null) {
                onFileSelected(event.fileUri)
            }
        }

        fun retryQueueItem(
            id: Long,
            bypassDurationCheck: Boolean = false,
            showToast: Boolean = true,
        ) {
            viewModelScope.launch {
                if (showToast) {
                    showToast(context.getString(R.string.retry_started))
                }

                if (!bypassDurationCheck) {
                    val item = queueRepository.findItemById(id)
                    val isNetworkError = item?.errorMessage?.let(NetworkErrorClassifier::isNetworkErrorMessage) == true
                    if (!isNetworkError && item != null) {
                        val settings = settingsRepository.settings.first()
                        val pending =
                            com.nihaltp.sbskip.model.PendingDownload(
                                videoId = com.nihaltp.sbskip.util.parser.YouTubeUrlParser.extractVideoId(item.url) ?: "",
                                url = item.url,
                                title = item.title,
                                thumbnailUrl = item.thumbnailUrl,
                                createdAtEpochMillis = item.createdAtEpochMillis,
                            )
                        val youtubeDuration = com.nihaltp.sbskip.util.fetcher.YouTubeDurationFetcher.fetchDuration(pending.videoId)
                        val candidates = collectRecentCandidates(pending, settings, youtubeDuration)
                        val bestCandidate = candidates.maxByOrNull { it.score }
                        if (bestCandidate != null && bestCandidate.score > 50 && bestCandidate.uri != item.localFileUri) {
                            queueRepository.updateLocalFileUri(id, bestCandidate.uri, bestCandidate.relativePath)
                            AppLogger.metadata("Retry: Updated local file URI for id=$id to ${bestCandidate.uri}")
                        }
                    }
                }

                queueRepository.retry(id, bypassDurationCheck)
            }
        }

        fun retryAllFailedItems() {
            viewModelScope.launch {
                val failedItems = queueRepository.findItemsByStatus(DownloadQueueStatus.FAILED)
                if (failedItems.isEmpty()) return@launch
                val count = failedItems.size
                showToast(context.getString(R.string.retry_all_started, count))
                failedItems.forEach { item ->
                    retryQueueItem(item.id, bypassDurationCheck = false, showToast = false)
                }
            }
        }

        fun downloadQueueItemViaNewPipe(item: com.nihaltp.sbskip.model.DownloadQueueItem) {
            if (!uiState.value.isNewPipeInstalled) {
                showToast(context.getString(R.string.newpipe_not_installed))
                return
            }
            val normalizedUrl = com.nihaltp.sbskip.util.parser.YouTubeUrlParser.normalize(item.url) ?: item.url
            launchNewPipe(normalizedUrl)
        }

        fun removeQueueItem(item: com.nihaltp.sbskip.model.DownloadQueueItem) {
            viewModelScope.launch {
                queueRepository.remove(item.id)
                showToast(
                    message = context.getString(R.string.snackbar_item_removed),
                    actionLabel = context.getString(R.string.undo),
                    itemToRestore = item,
                )
            }
        }

        fun undoRemoveQueueItem(item: com.nihaltp.sbskip.model.DownloadQueueItem) {
            viewModelScope.launch {
                val result =
                    queueRepository.enqueue(
                        localFileUri = item.localFileUri,
                        title = item.title,
                        youtubeUrl = item.url,
                        mediaType = item.mediaType,
                        convertVideoToAudio = item.convertVideoToAudio,
                        deleteOriginalVideo = item.deleteOriginalVideo,
                        audioOutputDirUri = item.audioOutputDirUri,
                        videoOutputDirUri = item.videoOutputDirUri,
                        relativePath = item.relativePath,
                        downloadSource = item.downloadSource,
                        overwrite = item.overwrite,
                        bypassDurationCheck = item.bypassDurationCheck,
                        noSuffix = item.noSuffix,
                    )
                if (result.success) {
                    showToast(context.getString(R.string.snackbar_item_restored))
                } else {
                    showToast(result.message)
                }
            }
        }

        fun consumeSnackbarMessage() {
            _uiState.update { it.copy(toastMessages = emptyList()) }
            //
            _uiState.update { it.copy(toastMessages = emptyList()) }
        }

        fun proceedWithMismatch() {
            val state = uiState.value
            val pending = state.pendingEnqueueData ?: return
            viewModelScope.launch {
                _uiState.update {
                    it.copy(
                        selectedFileUri = pending.fileUri,
                        selectedFileName = pending.title,
                    )
                }
                queueCurrentItemInternal(force = true)
            }
        }

        fun dismissDurationMismatchDialog() {
            _uiState.update {
                it.copy(
                    showDurationMismatchDialog = false,
                    pendingEnqueueData = null,
                )
            }
        }

        fun dismissWatchlistPromptDialog() {
            _uiState.update {
                it.copy(
                    showWatchlistPromptDialog = false,
                )
            }
        }

        fun cancelConflictDialog() {
            _uiState.update {
                it.copy(
                    showConflictDialog = false,
                    pendingEnqueueData = null,
                )
            }
        }

        fun proceedConflictReplace() {
            val pending = uiState.value.pendingEnqueueData ?: return
            _uiState.update { it.copy(showConflictDialog = false, pendingEnqueueData = null) }
            viewModelScope.launch {
                val result =
                    queueRepository.enqueue(
                        localFileUri = pending.fileUri,
                        title = pending.title,
                        youtubeUrl = pending.youtubeUrl,
                        mediaType = pending.mediaType,
                        convertVideoToAudio = pending.convertVideoToAudio,
                        deleteOriginalVideo = pending.deleteOriginalVideo,
                        audioOutputDirUri = if (pending.mediaType == MediaType.AUDIO) pending.customFolderUri else null,
                        videoOutputDirUri = if (pending.mediaType == MediaType.VIDEO) pending.customFolderUri else null,
                        downloadSource = enqueueDownloadSource(pending.fileUri),
                        overwrite = true,
                        customSponsorBlockCategories = pending.pendingDownload?.customSponsorBlockCategories,
                    )

                val successToast =
                    com.nihaltp.sbskip.model.ToastMessage(
                        message = context.getString(R.string.snackbar_media_enqueued),
                    )
                val failureToast = com.nihaltp.sbskip.model.ToastMessage(message = result.message)
                if (result.success) scheduleToastDismiss(successToast.id) else scheduleToastDismiss(failureToast.id)
                _uiState.update { state ->
                    val filteredPending =
                        if (pending.pendingDownload != null) {
                            state.pendingDownloads.filter { it.videoId != pending.pendingDownload.videoId }
                        } else {
                            state.pendingDownloads.filter { it.url != pending.youtubeUrl }
                        }
                    if (result.success) {
                        state.copy(
                            urlInput = "",
                            selectedFileUri = null,
                            selectedFileName = "",
                            selectedFileMediaType = null,
                            convertVideoToAudio = false,
                            deleteOriginalVideo = true,
                            pendingDownloads = filteredPending,
                            showDurationMismatchDialog = false,
                            customSponsorBlockCategories = null,
                            toastMessages = state.toastMessages + successToast,
                        )
                    } else {
                        state.copy(toastMessages = state.toastMessages + failureToast)
                    }
                }
            }
        }

        fun proceedConflictRename() {
            val pending = uiState.value.pendingEnqueueData ?: return
            _uiState.update { it.copy(showConflictDialog = false, pendingEnqueueData = null) }
            viewModelScope.launch {
                val settings = settingsRepository.settings.first()
                val metadata = downloadStorage.queryMetadata(pending.fileUri)
                val sourceExtension = metadata?.extension ?: "mp4"

                val baseTitle =
                    if (pending.title.endsWith(".$sourceExtension", ignoreCase = true)) {
                        pending.title.substring(0, pending.title.length - sourceExtension.length - 1)
                    } else {
                        pending.title
                    }

                val targetTitle = baseTitle + settings.autoCleanSuffix
                val targetExtension = if (pending.convertVideoToAudio || pending.mediaType == MediaType.AUDIO) "m4a" else sourceExtension

                val uniqueTitle = downloadStorage.getUniqueTitle(targetTitle, targetExtension, pending.mediaType, pending.customFolderUri)

                val result =
                    queueRepository.enqueue(
                        localFileUri = pending.fileUri,
                        title = uniqueTitle,
                        youtubeUrl = pending.youtubeUrl,
                        mediaType = pending.mediaType,
                        convertVideoToAudio = pending.convertVideoToAudio,
                        deleteOriginalVideo = pending.deleteOriginalVideo,
                        audioOutputDirUri = if (pending.mediaType == MediaType.AUDIO) pending.customFolderUri else null,
                        videoOutputDirUri = if (pending.mediaType == MediaType.VIDEO) pending.customFolderUri else null,
                        relativePath = pending.relativePath,
                        noSuffix = true,
                        customSponsorBlockCategories = pending.pendingDownload?.customSponsorBlockCategories,
                    )

                val successToast =
                    com.nihaltp.sbskip.model.ToastMessage(
                        message = context.getString(R.string.snackbar_media_enqueued),
                    )
                val failureToast = com.nihaltp.sbskip.model.ToastMessage(message = result.message)
                if (result.success) scheduleToastDismiss(successToast.id) else scheduleToastDismiss(failureToast.id)
                _uiState.update { state ->
                    val filteredPending =
                        if (pending.pendingDownload != null) {
                            state.pendingDownloads.filter { it.videoId != pending.pendingDownload.videoId }
                        } else {
                            state.pendingDownloads.filter { it.url != pending.youtubeUrl }
                        }
                    if (result.success) {
                        state.copy(
                            urlInput = "",
                            selectedFileUri = null,
                            selectedFileName = "",
                            selectedFileMediaType = null,
                            convertVideoToAudio = false,
                            deleteOriginalVideo = true,
                            pendingDownloads = filteredPending,
                            showDurationMismatchDialog = false,
                            customSponsorBlockCategories = null,
                            toastMessages = state.toastMessages + successToast,
                        )
                    } else {
                        state.copy(toastMessages = state.toastMessages + failureToast)
                    }
                }
            }
        }

        private suspend fun queueCurrentItemInternal(
            force: Boolean = false,
            customFolderUri: String? = null,
            skipDuplicateCheck: Boolean = false,
        ) {
            val state = uiState.value
            val fileUri = state.selectedFileUri
            val youtubeUrl = state.urlInput.trim()

            if (fileUri.isNullOrBlank()) {
                if (youtubeUrl.isBlank()) {
                    showToast(context.getString(R.string.snackbar_paste_first))
                    return
                }

                val useYtDlp = state.selectedDownloader == DownloaderType.YTDLP
                if (!useYtDlp && !state.isNewPipeInstalled) {
                    showToast(context.getString(R.string.newpipe_not_installed))
                    return
                }

                startDownloadAndCleanInternal(state.convertVideoToAudio, state.deleteOriginalVideo)
                return
            }

            val isConvertOnly = youtubeUrl.isBlank() && state.selectedFileMediaType == MediaType.VIDEO

            val settings = settingsRepository.settings.first()
            val metadata = downloadStorage.queryMetadata(fileUri)
            val isAudioExt =
                metadata?.extension == "mp3" ||
                    metadata?.extension == "m4a" ||
                    metadata?.extension == "aac"
            val mediaType =
                if (isConvertOnly || state.convertVideoToAudio || isAudioExt) {
                    MediaType.AUDIO
                } else {
                    MediaType.VIDEO
                }

            var finalFolderUri = customFolderUri
            var relativePath: String? = null

            if (finalFolderUri == null && !fileUri.isNullOrBlank()) {
                val matched = downloadStorage.getMatchedWatchlistFolder(fileUri)
                if (matched != null) {
                    if (downloadStorage.hasPersistedPermission(matched.folder.uri)) {
                        finalFolderUri = matched.folder.uri
                        relativePath = matched.relativePath
                    } else {
                        _uiState.update {
                            it.copy(
                                showPermissionRevokedDialog = true,
                                revokedWatchlistFolder = matched.folder,
                                pendingEnqueueData =
                                    PendingEnqueueData(
                                        fileUri = fileUri,
                                        title =
                                            state.selectedFileName.ifBlank {
                                                metadata?.title ?: context.getString(
                                                    R.string.imported_file_fallback,
                                                )
                                            },
                                        youtubeUrl = youtubeUrl,
                                        mediaType = mediaType,
                                        convertVideoToAudio = if (isConvertOnly) true else state.convertVideoToAudio,
                                        deleteOriginalVideo = state.deleteOriginalVideo,
                                        customFolderUri = customFolderUri,
                                    ),
                            )
                        }
                        return
                    }
                }
            }

            if (!isConvertOnly) {
                if (youtubeUrl.isBlank()) {
                    showToast(context.getString(R.string.snackbar_paste_first))
                    return
                }

                val videoId = YouTubeUrlParser.extractVideoId(youtubeUrl)
                if (videoId.isNullOrBlank()) {
                    showToast(context.getString(R.string.enter_valid_url))
                    return
                }

                // The video may already be tracked in the downloaded-videos database.
                // Check before enqueueing so no duplicate work is started.
                if (!skipDuplicateCheck) {
                    val decision =
                        handleAlreadyDownloaded(
                            videoId = videoId,
                            title = state.selectedFileName.ifBlank { metadata?.title.orEmpty() },
                            youtubeUrl = youtubeUrl,
                            mediaType = mediaType,
                            isLocalFile = true,
                        )
                    if (decision != DuplicateDecision.PROCEED) {
                        return
                    }
                }

                val fileDuration = metadata?.durationSeconds ?: 0L

                if (!force) {
                    _uiState.update { it.copy(isVerifyingDuration = true) }
                    val youtubeDuration = com.nihaltp.sbskip.util.fetcher.YouTubeDurationFetcher.fetchDuration(videoId)
                    _uiState.update { it.copy(isVerifyingDuration = false) }

                    if (youtubeDuration != null) {
                        val difference = kotlin.math.abs(fileDuration - youtubeDuration)
                        val hasMismatch =
                            if (settings.bypassSmallDurationDifference) {
                                difference > settings.maxDurationDifferenceSeconds
                            } else {
                                difference > 0
                            }
                        if (hasMismatch) {
                            val title =
                                state.selectedFileName.ifBlank {
                                    metadata?.title ?: context.getString(
                                        R.string.imported_file_fallback,
                                    )
                                }
                            _uiState.update {
                                it.copy(
                                    showDurationMismatchDialog = true,
                                    mismatchFileDuration = fileDuration,
                                    mismatchYoutubeDuration = youtubeDuration,
                                    pendingEnqueueData =
                                        com.nihaltp.sbskip.model.PendingEnqueueData(
                                            fileUri = fileUri,
                                            title = title,
                                            youtubeUrl = youtubeUrl,
                                            mediaType = mediaType,
                                        ),
                                )
                            }
                            return
                        }
                    }
                }
            }

            val title = state.selectedFileName.ifBlank { metadata?.title ?: context.getString(R.string.imported_file_fallback) }

            // Conflict check!
            val sourceExtension = metadata?.extension ?: "mp4"
            val baseTitle =
                if (title.endsWith(".$sourceExtension", ignoreCase = true)) {
                    title.substring(0, title.length - sourceExtension.length - 1)
                } else {
                    title
                }

            val targetTitle = baseTitle + settings.autoCleanSuffix
            val targetExtension = if (isConvertOnly || state.convertVideoToAudio || mediaType == MediaType.AUDIO) "m4a" else sourceExtension

            val exists = downloadStorage.checkFileExists(targetTitle, targetExtension, mediaType, finalFolderUri)
            if (exists) {
                _uiState.update {
                    it.copy(
                        showConflictDialog = true,
                        conflictFileName = "$targetTitle.$targetExtension",
                        pendingEnqueueData =
                            PendingEnqueueData(
                                fileUri = fileUri,
                                title = title,
                                youtubeUrl = youtubeUrl,
                                mediaType = mediaType,
                                convertVideoToAudio = if (isConvertOnly) true else state.convertVideoToAudio,
                                deleteOriginalVideo = state.deleteOriginalVideo,
                                customFolderUri = finalFolderUri,
                                relativePath = relativePath,
                            ),
                    )
                }
                return
            }

            // Pass custom categories directly to enqueue instead of encoding in URL
            val customCategories = state.customSponsorBlockCategories

            val result =
                queueRepository.enqueue(
                    localFileUri = fileUri,
                    title = title,
                    youtubeUrl = youtubeUrl, // Use clean URL without categories parameter
                    mediaType = mediaType,
                    convertVideoToAudio = if (isConvertOnly) true else state.convertVideoToAudio,
                    deleteOriginalVideo = state.deleteOriginalVideo,
                    audioOutputDirUri = if (mediaType == MediaType.AUDIO) finalFolderUri else null,
                    videoOutputDirUri = if (mediaType == MediaType.VIDEO) finalFolderUri else null,
                    relativePath = relativePath,
                    downloadSource = enqueueDownloadSource(fileUri),
                    bypassDurationCheck = force,
                    skipDuplicateCheck = skipDuplicateCheck,
                    customSponsorBlockCategories = customCategories,
                )

            val successToast =
                com.nihaltp.sbskip.model.ToastMessage(
                    message = context.getString(R.string.snackbar_media_enqueued),
                )
            val failureToast = com.nihaltp.sbskip.model.ToastMessage(message = result.message)
            if (result.success) scheduleToastDismiss(successToast.id) else scheduleToastDismiss(failureToast.id)
            _uiState.update { state ->
                if (result.success) {
                    state.copy(
                        urlInput = "",
                        selectedFileUri = null,
                        selectedFileName = "",
                        selectedFileMediaType = null,
                        convertVideoToAudio = false,
                        deleteOriginalVideo = true,
                        pendingDownloads = state.pendingDownloads.filter { it.url != youtubeUrl },
                        showDurationMismatchDialog = false,
                        pendingEnqueueData = null,
                        customSponsorBlockCategories = null,
                        toastMessages = state.toastMessages + successToast,
                    )
                } else {
                    state.copy(toastMessages = state.toastMessages + failureToast)
                }
            }
        }

        private suspend fun startDownloadAndCleanInternal(
            convertVideoToAudio: Boolean,
            deleteOriginalVideo: Boolean,
            skipDuplicateCheck: Boolean = false,
            inputUrl: String? = null,
            forcePlaylist: Boolean = false,
        ) {
            val state = uiState.value
            val url = (inputUrl ?: state.urlInput).trim()
            val videoId = YouTubeUrlParser.extractVideoId(url)
            val playlistId = YouTubeUrlParser.extractPlaylistId(url)

            if (url.isBlank() || (videoId.isNullOrBlank() && playlistId.isNullOrBlank())) {
                showToast(context.getString(R.string.enter_valid_url))
                return
            }

            // Check downloader setting early to branch between yt-dlp and NewPipe
            val settings = settingsRepository.settings.first()
            val useYtDlp = settings.downloader == DownloaderType.YTDLP

            // Determine if this is a playlist URL (has playlistId and no videoId, or explicitly forced)
            val isPlaylistUrl = forcePlaylist || (!playlistId.isNullOrBlank() && videoId.isNullOrBlank())

            // yt-dlp: enqueue playlist videos immediately instead of handing them to NewPipe.
            if (useYtDlp && isPlaylistUrl) {
                _uiState.update { it.copy(isFetchingMetadata = true) }
                viewModelScope.launch {
                    try {
                        val playlistId = playlistId ?: return@launch
                        val videos = com.nihaltp.sbskip.util.fetcher.YouTubePlaylistFetcher.fetchPlaylistVideos(playlistId)
                        if (videos.isEmpty()) {
                            showToast("No videos found in playlist or playlist is private")
                            _uiState.update { it.copy(isFetchingMetadata = false) }
                            return@launch
                        }

                        // Check alreadyDownloadedBehavior setting
                        val behavior = settingsRepository.settings.first().alreadyDownloadedBehavior

                        // Find already-downloaded videos
                        val alreadyDownloadedVideos = mutableListOf<com.nihaltp.sbskip.model.PlaylistVideo>()
                        val videosToEnqueue = mutableListOf<com.nihaltp.sbskip.model.PlaylistVideo>()

                        for (video in videos) {
                            val existing = runCatching { downloadedVideoRepository.findByVideoId(video.videoId) }.getOrNull()
                            if (existing != null) {
                                when (behavior) {
                                    AlreadyDownloadedBehavior.SKIP -> {
                                        // Skip silently
                                    }
                                    AlreadyDownloadedBehavior.DOWNLOAD_AGAIN -> {
                                        videosToEnqueue.add(video)
                                    }
                                    AlreadyDownloadedBehavior.ASK -> {
                                        alreadyDownloadedVideos.add(video)
                                    }
                                }
                            } else {
                                // Not downloaded, add to enqueue list
                                videosToEnqueue.add(video)
                            }
                        }

                        // If ASK behavior and there are duplicates, show batch dialog
                        if (behavior == AlreadyDownloadedBehavior.ASK && alreadyDownloadedVideos.isNotEmpty()) {
                            _uiState.update { it.copy(isFetchingMetadata = false) }
                            _uiState.update {
                                it.copy(
                                    showPlaylistDuplicateDialog = true,
                                    playlistDuplicateVideos = alreadyDownloadedVideos,
                                    playlistDuplicateAction = { selectedVideoIds ->
                                        // User selected which duplicates to download
                                        val selectedDuplicates =
                                            alreadyDownloadedVideos.filter { it.videoId in selectedVideoIds }
                                        val finalVideos = videosToEnqueue + selectedDuplicates
                                        viewModelScope.launch {
                                            enqueuePlaylistVideos(finalVideos, convertVideoToAudio, deleteOriginalVideo)
                                        }
                                    },
                                )
                            }
                            return@launch
                        }

                        // No dialog needed, enqueue all videos
                        enqueuePlaylistVideos(videosToEnqueue, convertVideoToAudio, deleteOriginalVideo)
                        _uiState.update { it.copy(isFetchingMetadata = false) }
                    } catch (e: Exception) {
                        showToast("Failed to fetch playlist")
                        _uiState.update { it.copy(isFetchingMetadata = false) }
                    }
                }
                return
            }

            if (useYtDlp && !videoId.isNullOrBlank()) {
                // yt-dlp path: direct enqueue, worker handles download + processing
                // If there's a videoId, treat as single video regardless of playlistId
                startYtDlpDownload(
                    url = url,
                    videoId = videoId!!,
                    playlistId = null,
                    convertVideoToAudio = convertVideoToAudio,
                    deleteOriginalVideo = deleteOriginalVideo,
                    skipDuplicateCheck = skipDuplicateCheck,
                )
                return
            }

            if (!state.isNewPipeInstalled) {
                showToast(context.getString(R.string.newpipe_not_installed))
                return
            }

            _uiState.update { it.copy(isFetchingMetadata = true) }

            // If it has a playlist ID and no video ID, or if we decide to handle playlists primarily
            if (!playlistId.isNullOrBlank() && videoId.isNullOrBlank()) {
                viewModelScope.launch {
                    try {
                        val videos = com.nihaltp.sbskip.util.fetcher.YouTubePlaylistFetcher.fetchPlaylistVideos(playlistId)
                        if (videos.isEmpty()) {
                            showToast("No videos found in playlist or playlist is private")
                            _uiState.update { it.copy(isFetchingMetadata = false) }
                            return@launch
                        }

                        // Check already-downloaded behavior setting to decide how to handle duplicates.
                        val alreadyDownloadedBehavior = settingsRepository.settings.first().alreadyDownloadedBehavior
                        val alreadyDownloadedVideos = mutableListOf<com.nihaltp.sbskip.model.PlaylistVideo>()
                        val videosToDownload = mutableListOf<com.nihaltp.sbskip.model.PlaylistVideo>()

                        for (video in videos) {
                            val existing =
                                runCatching { downloadedVideoRepository.findByVideoId(video.videoId) }.getOrNull()
                            if (existing != null) {
                                alreadyDownloadedVideos.add(video)
                            } else {
                                videosToDownload.add(video)
                            }
                        }

                        // If ASK behavior and there are duplicates, show batch dialog
                        if (alreadyDownloadedBehavior == AlreadyDownloadedBehavior.ASK && alreadyDownloadedVideos.isNotEmpty()) {
                            _uiState.update { it.copy(isFetchingMetadata = false) }
                            _uiState.update {
                                it.copy(
                                    showPlaylistDuplicateDialog = true,
                                    playlistDuplicateVideos = alreadyDownloadedVideos,
                                    playlistDuplicateAction = { selectedVideoIds ->
                                        // User selected which duplicates to download
                                        val selectedDuplicates =
                                            alreadyDownloadedVideos.filter { it.videoId in selectedVideoIds }
                                        val finalVideos = videosToDownload + selectedDuplicates
                                        startNewPipePlaylistDownload(
                                            playlistId = playlistId,
                                            videos = finalVideos,
                                            convertVideoToAudio = convertVideoToAudio,
                                            deleteOriginalVideo = deleteOriginalVideo,
                                        )
                                    },
                                )
                            }
                            return@launch
                        }

                        // Determine ordered videos based on behavior
                        val orderedVideos =
                            if (alreadyDownloadedVideos.isEmpty()) {
                                videos
                            } else if (alreadyDownloadedBehavior == AlreadyDownloadedBehavior.SKIP) {
                                // SKIP behavior: filter out already-downloaded videos entirely
                                val filteredVideos = videos.filter { it.videoId !in alreadyDownloadedVideos.map { it.videoId }.toSet() }
                                if (filteredVideos.size != videos.size) {
                                    showToast("${videos.size - filteredVideos.size} already downloaded video(s) skipped")
                                }
                                filteredVideos
                            } else {
                                // DOWNLOAD_AGAIN: include all videos (duplicates will be handled per-video)
                                videos
                            }

                        _uiState.update { st ->
                            st.copy(
                                urlInput = "",
                                isFetchingMetadata = false,
                                customSponsorBlockCategories = null,
                                playlistDownloadState =
                                    com.nihaltp.sbskip.model.PlaylistDownloadState(
                                        playlistId = playlistId,
                                        title = "Playlist",
                                        videos = orderedVideos,
                                        currentIndex = 0,
                                        convertVideoToAudio = convertVideoToAudio,
                                        deleteOriginalVideo = deleteOriginalVideo,
                                    ),
                            )
                        }
                    } catch (e: Exception) {
                        showToast("Failed to fetch playlist")
                        _uiState.update { it.copy(isFetchingMetadata = false) }
                    }
                }
                return
            }

            val normalizedUrl = Constants.buildYouTubeWatchUrl(videoId!!)
            val customCategories = state.customSponsorBlockCategories

            // The video may already be tracked in the downloaded-videos database.
            // Check before handing the URL over to NewPipe so nothing is downloaded twice.
            if (!skipDuplicateCheck) {
                // Claim the video ID first so concurrent submissions for the same video cannot
                // both proceed. Hold the claim through the check-and-launch flow.
                if (!claimDownload(videoId)) {
                    _uiState.update { it.copy(isFetchingMetadata = false) }
                    return
                }
                try {
                    val decision =
                        handleAlreadyDownloaded(
                            videoId = videoId,
                            youtubeUrl = normalizedUrl,
                        )
                    if (decision != DuplicateDecision.PROCEED) {
                        _uiState.update { it.copy(isFetchingMetadata = false) }
                        return
                    }
                } finally {
                    releaseDownload(videoId)
                }
            }

            // Start NewPipe before doing network metadata requests so the download begins immediately.
            if (!claimDownload(videoId)) {
                _uiState.update { it.copy(isFetchingMetadata = false) }
                return
            }
            try {
                launchNewPipe(normalizedUrl)
            } finally {
                releaseDownload(videoId)
            }

            // Fetch metadata and video duration concurrently after NewPipe has been invoked.
            val metadataDeferred =
                viewModelScope.async {
                    runCatching { YouTubeOEmbedFetcher.fetch(videoId) }.getOrElse {
                        YouTubeMetadata(
                            title = url.ifBlank { videoId },
                            authorName = null,
                            authorUrl = null,
                            thumbnailUrl = null,
                        )
                    }
                }
            val durationDeferred =
                viewModelScope.async {
                    com.nihaltp.sbskip.util.fetcher.YouTubeDurationFetcher.fetchDuration(videoId)
                }

            val metadata = metadataDeferred.await()
            val durationSeconds = durationDeferred.await()

            // Compute how long to wait before scanning:
            // clamp(duration * WAIT_FACTOR, MIN_WAIT, MAX_WAIT)
            val waitSeconds: Long =
                if (durationSeconds != null && durationSeconds > 0) {
                    (durationSeconds * DOWNLOAD_WAIT_FACTOR)
                        .toLong()
                        .coerceIn(MIN_DOWNLOAD_WAIT_SECONDS, MAX_DOWNLOAD_WAIT_SECONDS)
                } else {
                    DEFAULT_DOWNLOAD_WAIT_SECONDS
                }

            val now = System.currentTimeMillis()
            val maxExistingTimer = uiState.value.pendingDownloads.mapNotNull { it.estimatedReadyAtEpochMillis }.maxOrNull() ?: now
            val startFrom = maxOf(now, maxExistingTimer)
            val waitMillis = waitSeconds * 1000L
            val estimatedReady = startFrom + waitMillis

            val pendingDownload =
                PendingDownload(
                    videoId = videoId,
                    url = normalizedUrl,
                    title = metadata.title.orEmpty().ifBlank { videoId },
                    thumbnailUrl = metadata.thumbnailUrl,
                    createdAtEpochMillis = now,
                    convertVideoToAudio = convertVideoToAudio,
                    deleteOriginalVideo = deleteOriginalVideo,
                    estimatedReadyAtEpochMillis = estimatedReady,
                    customSponsorBlockCategories = customCategories,
                )

            val showPrompt = settingsRepository.settings.first().watchlist.isEmpty()
            _uiState.update { state ->
                state.copy(
                    urlInput = "",
                    pendingDownloads = state.pendingDownloads + pendingDownload,
                    isFetchingMetadata = false,
                    customSponsorBlockCategories = null,
                    showWatchlistPromptDialog = showPrompt,
                )
            }

            // Delay auto-detect until the estimated download time has elapsed.
            // Store the Job so it can be cancelled if the user taps "Search now".
            val detectJob =
                viewModelScope.launch {
                    val delayMillis = estimatedReady - System.currentTimeMillis()
                    if (delayMillis > 0) {
                        kotlinx.coroutines.delay(delayMillis)
                    }
                    // Clear the countdown before running detection
                    _uiState.update { st ->
                        st.copy(
                            pendingDownloads =
                                st.pendingDownloads.map {
                                    if (it.videoId == pendingDownload.videoId) {
                                        it.copy(estimatedReadyAtEpochMillis = null)
                                    } else {
                                        it
                                    }
                                },
                        )
                    }
                    autoDetectAndCleanInternal(pendingDownload.copy(estimatedReadyAtEpochMillis = null))
                }
            pendingDetectJobs[videoId] = detectJob
        }

        private suspend fun startYtDlpDownload(
            url: String,
            videoId: String,
            playlistId: String?,
            convertVideoToAudio: Boolean,
            deleteOriginalVideo: Boolean,
            skipDuplicateCheck: Boolean,
        ): Boolean {
            // Playlists are not supported by the yt-dlp path yet.
            if (!playlistId.isNullOrBlank()) {
                showToast("Playlist download with yt-dlp not yet supported")
                return false
            }

            val normalizedUrl = Constants.buildYouTubeWatchUrl(videoId)
            val customCategories = uiState.value.customSponsorBlockCategories

            // The video may already be tracked in the downloaded-videos database.
            // Check before handing the URL over to NewPipe so nothing is downloaded twice.
            if (!skipDuplicateCheck) {
                // Claim the video ID first so concurrent submissions for the same video cannot
                // both proceed. Hold the claim through the check-and-launch flow.
                if (!claimDownload(videoId)) return false
            }

            var result: com.nihaltp.sbskip.model.QueueActionResult? = null
            try {
                if (!skipDuplicateCheck) {
                    val decision =
                        handleAlreadyDownloaded(
                            videoId = videoId,
                            youtubeUrl = normalizedUrl,
                        )
                    if (decision != DuplicateDecision.PROCEED) return false
                }

                _uiState.update { it.copy(isFetchingMetadata = true) }

                // Fetch metadata (title) only; duration is handled by the worker.
                val metadataDeferred =
                    viewModelScope.async {
                        runCatching { YouTubeOEmbedFetcher.fetch(videoId) }.getOrElse {
                            YouTubeMetadata(
                                title = url.ifBlank { videoId },
                                authorName = null,
                                authorUrl = null,
                                thumbnailUrl = null,
                            )
                        }
                    }

                val metadata = metadataDeferred.await()

                _uiState.update { it.copy(isFetchingMetadata = false) }

                // Enqueue directly with YT-DLP source - no local file needed, worker downloads via yt-dlp
                // Pass custom categories directly to enqueue instead of encoding in URL
                val mediaType = if (convertVideoToAudio) MediaType.AUDIO else MediaType.VIDEO
                val settings = settingsRepository.settings.first()
                val folderUri =
                    when (mediaType) {
                        MediaType.AUDIO -> settings.audioFolderUri
                        MediaType.VIDEO -> settings.videoFolderUri
                    }
                // Explicitly pass the user-selected folder so yt-dlp output honors it.
                // Unset ("") => computeStoragePaths default => Download/SBSkip/<Audio|Video>.
                val audioOutputDirUri = if (mediaType == MediaType.AUDIO) folderUri else null
                val videoOutputDirUri = if (mediaType == MediaType.VIDEO) folderUri else null
                result =
                    queueRepository.enqueue(
                        localFileUri = "", // yt-dlp downloads from URL
                        title = metadata.title.orEmpty().ifBlank { videoId },
                        youtubeUrl = normalizedUrl, // Use clean URL without categories parameter
                        mediaType = mediaType,
                        convertVideoToAudio = convertVideoToAudio,
                        deleteOriginalVideo = deleteOriginalVideo,
                        downloadSource = DownloadSource.YTDLP,
                        bypassDurationCheck = false,
                        skipDuplicateCheck = skipDuplicateCheck,
                        audioOutputDirUri = audioOutputDirUri,
                        videoOutputDirUri = videoOutputDirUri,
                        customSponsorBlockCategories = customCategories,
                    )

                // Release the download claim after successful enqueue
                if (!skipDuplicateCheck) {
                    releaseDownload(videoId)
                }
            } finally {
                // Always release the claim if we acquired it, even if settings/enqueue fails
                if (!skipDuplicateCheck) {
                    releaseDownload(videoId)
                }
            }

            val successToast =
                com.nihaltp.sbskip.model.ToastMessage(
                    message = context.getString(R.string.snackbar_media_enqueued),
                )
            val failureToast = com.nihaltp.sbskip.model.ToastMessage(message = result.message)

            if (result.success) scheduleToastDismiss(successToast.id) else scheduleToastDismiss(failureToast.id)
            _uiState.update { state ->
                if (result.success) {
                    state.copy(
                        urlInput = "",
                        customSponsorBlockCategories = null,
                        toastMessages = state.toastMessages + successToast,
                    )
                } else {
                    state.copy(toastMessages = state.toastMessages + failureToast)
                }
            }
            return result.success
        }

        private suspend fun autoDetectAndCleanInternal(pendingDownload: PendingDownload) {
            AppLogger.metadata(
                "AutoDetect: Started for videoId=${pendingDownload.videoId} " +
                    "title='${pendingDownload.title}' url=${pendingDownload.url} " +
                    "createdTime=${pendingDownload.createdAtEpochMillis}",
            )
            _uiState.update { state ->
                state.copy(
                    pendingDownloads =
                        state.pendingDownloads.map {
                            if (it.videoId == pendingDownload.videoId) {
                                it.copy(
                                    isDetectingFile = true,
                                    detectedFile = null,
                                    detectedFileName = null,
                                )
                            } else {
                                it
                            }
                        },
                )
            }

            val settings = settingsRepository.settings.first()
            val candidates =
                withContext(Dispatchers.IO) {
                    val youtubeDuration = com.nihaltp.sbskip.util.fetcher.YouTubeDurationFetcher.fetchDuration(pendingDownload.videoId)
                    collectRecentCandidates(pendingDownload, settings, youtubeDuration)
                }

            // Fix Race Condition: Filter out candidates that were deleted during the scan
            val bestCandidate =
                withContext(Dispatchers.IO) {
                    candidates
                        .sortedByDescending { it.score }
                        .firstOrNull { candidate ->
                            try {
                                androidx.documentfile.provider.DocumentFile.fromSingleUri(
                                    context,
                                    Uri.parse(candidate.uri),
                                )?.exists() == true
                            } catch (e: Exception) {
                                false
                            }
                        }
                } ?: candidates.maxByOrNull { it.score }

            if (bestCandidate == null || bestCandidate.score < MIN_CONFIDENCE_SCORE) {
                AppLogger.metadata(
                    "AutoDetect: Finished. No matching candidate found above " +
                        "threshold of $MIN_CONFIDENCE_SCORE " +
                        "(best candidate: ${bestCandidate?.let { "score=${it.score} uri=${it.uri}" } ?: "none"}) " +
                        "for videoId=${pendingDownload.videoId}",
                )
                val noMatchToast =
                    com.nihaltp.sbskip.model.ToastMessage(
                        message = context.getString(R.string.no_matching_download_found),
                    )
                scheduleToastDismiss(noMatchToast.id)
                _uiState.update { state ->
                    state.copy(
                        pendingDownloads =
                            state.pendingDownloads.map {
                                if (it.videoId == pendingDownload.videoId) it.copy(isDetectingFile = false) else it
                            },
                        toastMessages = state.toastMessages + noMatchToast,
                    )
                }
                return
            }

            val detectedName =
                withContext(Dispatchers.IO) {
                    readDisplayName(bestCandidate.uri) ?: bestCandidate.fallbackName
                }

            AppLogger.metadata(
                "AutoDetect: Finished. Winner detected: score=${bestCandidate.score} " +
                    "name='$detectedName' uri=${bestCandidate.uri} " +
                    "for videoId=${pendingDownload.videoId}",
            )
            val matchToast =
                com.nihaltp.sbskip.model.ToastMessage(
                    message = context.getString(R.string.found_matching_file, bestCandidate.score),
                )
            scheduleToastDismiss(matchToast.id)
            _uiState.update { state ->
                state.copy(
                    pendingDownloads =
                        state.pendingDownloads.map {
                            if (it.videoId == pendingDownload.videoId) {
                                it.copy(
                                    isDetectingFile = false,
                                    detectedFile =
                                        DetectedFile(
                                            uri = bestCandidate.uri,
                                            score = bestCandidate.score,
                                            relativePath = bestCandidate.relativePath,
                                            folderUri = bestCandidate.folderUri,
                                        ),
                                    detectedFileName = detectedName,
                                )
                            } else {
                                it
                            }
                        },
                    toastMessages = state.toastMessages + matchToast,
                )
            }

            if (settings.autoStartCleaning) {
                val updatedPendingDownload =
                    pendingDownload.copy(
                        detectedFile =
                            DetectedFile(
                                uri = bestCandidate.uri,
                                score = bestCandidate.score,
                                relativePath = bestCandidate.relativePath,
                                folderUri = bestCandidate.folderUri,
                            ),
                        detectedFileName = detectedName,
                    )
                confirmDetectedFile(updatedPendingDownload)
            }
        }

        private fun launchNewPipe(youtubeUrl: String) {
            val intent =
                Intent(Intent.ACTION_VIEW, Uri.parse(youtubeUrl)).apply {
                    setPackage(NEWPIPE_PACKAGE_NAME)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            runCatching {
                context.startActivity(intent)
            }.onFailure {
                val failToast =
                    com.nihaltp.sbskip.model.ToastMessage(
                        message = context.getString(R.string.newpipe_launch_failed),
                    )
                scheduleToastDismiss(failToast.id)
                _uiState.update { state ->
                    state.copy(toastMessages = state.toastMessages + failToast)
                }
            }
        }

        private suspend fun collectRecentCandidates(
            pendingDownload: PendingDownload,
            settings: com.nihaltp.sbskip.model.AppSettings,
            youtubeDuration: Long?,
        ): List<DetectedCandidate> =
            withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val indexedCandidates = collectMediaStoreCandidates(pendingDownload, settings, youtubeDuration, now)
                if (indexedCandidates.any { it.score >= MIN_CONFIDENCE_SCORE }) {
                    AppLogger.metadata(
                        "AutoDetect: MediaStore query found ${indexedCandidates.size} recent candidates; " +
                            "skipping recursive watchlist scan",
                    )
                    return@withContext indexedCandidates.sortedByDescending { it.score }
                }

                val candidates = mutableListOf<DetectedCandidate>()

                AppLogger.metadata("AutoDetect: MediaStore query found no candidates; scanning SAF watchlist directories")

                // 2. Query watchlist folders
                settings.watchlist.forEach { folder ->
                    val folderUriStr = folder.uri
                    val relativePathHint = folder.path
                    if (folderUriStr.isNotEmpty() && folderUriStr.startsWith("content://")) {
                        try {
                            AppLogger.metadata("AutoDetect: Direct SAF scanning watchlist directory URI: $folderUriStr")
                            val folderUri = Uri.parse(folderUriStr)
                            val dirFile = DocumentFile.fromTreeUri(context, folderUri)
                            if (dirFile != null && dirFile.exists() && dirFile.isDirectory) {
                                val queue = ArrayDeque<Pair<androidx.documentfile.provider.DocumentFile, String>>()
                                queue.add(Pair(dirFile, ""))
                                var fileCount = 0

                                while (queue.isNotEmpty()) {
                                    val (currentDir, currentRelPath) = queue.removeFirst()
                                    val files = currentDir.listFiles()

                                    files.forEach filesLoop@{ file ->
                                        if (file.isDirectory) {
                                            val dirName = file.name
                                            if (dirName != null) {
                                                val nextRelPath = "$currentRelPath$dirName/"
                                                AppLogger.metadata("AutoDetect: Scanning directory: $nextRelPath")
                                                queue.add(Pair(file, nextRelPath))
                                            }
                                        } else if (file.isFile && file.name != null) {
                                            fileCount++
                                            val displayName = file.name!!
                                            val timestampMillis = file.lastModified()

                                            val actualRelPath = "$relativePathHint$currentRelPath"

                                            val baseScore =
                                                scoreCandidate(
                                                    pendingDownload = pendingDownload,
                                                    displayName = displayName,
                                                    relativePath = actualRelPath,
                                                    durationSeconds = null,
                                                    timestampMillis = if (timestampMillis > 0) timestampMillis else now,
                                                    settings = settings,
                                                    youtubeDuration = null,
                                                )

                                            var score = baseScore
                                            var finalDuration: Long? = null

                                            if (baseScore > 0 && youtubeDuration != null) {
                                                val ext = displayName.substringAfterLast('.', "").lowercase()
                                                if (ext in listOf("mp4", "m4a", "webm", "mkv", "mp3", "opus")) {
                                                    finalDuration = downloadStorage.queryMetadata(file.uri.toString())?.durationSeconds
                                                    if (finalDuration != null) {
                                                        score =
                                                            scoreCandidate(
                                                                pendingDownload = pendingDownload,
                                                                displayName = displayName,
                                                                relativePath = actualRelPath,
                                                                durationSeconds = finalDuration,
                                                                timestampMillis = if (timestampMillis > 0) timestampMillis else now,
                                                                settings = settings,
                                                                youtubeDuration = youtubeDuration,
                                                            )
                                                    }
                                                }
                                            }

                                            if (score > 50) {
                                                AppLogger.metadata(
                                                    "AutoDetect: Scored SAF watchlist file " +
                                                        "displayName='$displayName' uri=${file.uri} score=$score",
                                                )
                                            }
                                            candidates.add(
                                                DetectedCandidate(
                                                    uri = file.uri.toString(),
                                                    score = score,
                                                    fallbackName = displayName,
                                                    relativePath = actualRelPath,
                                                    folderUri = folderUriStr,
                                                ),
                                            )
                                        }
                                    }
                                }
                                AppLogger.metadata("AutoDetect: SAF watchlist directory recursive scan found $fileCount files.")
                            } else {
                                AppLogger.metadata("AutoDetect: Direct SAF watchlist directory not found/resolved for URI: $folderUriStr")
                            }
                        } catch (e: Exception) {
                            AppLogger.error("MainViewModel", e, "AutoDetect: Failed to scan SAF watchlist directory: $folderUriStr")
                        }
                    }
                }

                candidates.sortedByDescending { it.score }
            }

        private fun collectMediaStoreCandidates(
            pendingDownload: PendingDownload,
            settings: com.nihaltp.sbskip.model.AppSettings,
            youtubeDuration: Long?,
            now: Long,
        ): List<DetectedCandidate> {
            if (settings.watchlist.isEmpty()) return emptyList()

            val cutoffSeconds =
                ((pendingDownload.createdAtEpochMillis - RECENT_WINDOW_MILLIS).coerceAtLeast(0L)) / 1000L
            val projection =
                arrayOf(
                    MediaStore.Files.FileColumns._ID,
                    MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.RELATIVE_PATH,
                    MediaStore.Files.FileColumns.DATE_ADDED,
                    MediaStore.Files.FileColumns.DATE_MODIFIED,
                    MediaStore.Files.FileColumns.MEDIA_TYPE,
                    MediaStore.Video.VideoColumns.DURATION,
                )
            val selection =
                "(${MediaStore.Files.FileColumns.DATE_ADDED} >= ? OR " +
                    "${MediaStore.Files.FileColumns.DATE_MODIFIED} >= ?) AND " +
                    "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
            val selectionArgs =
                arrayOf(
                    cutoffSeconds.toString(),
                    cutoffSeconds.toString(),
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
                    MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(),
                )
            val candidates = mutableListOf<DetectedCandidate>()
            var rowCount = 0

            try {
                context.contentResolver.query(
                    MediaStore.Files.getContentUri("external"),
                    projection,
                    selection,
                    selectionArgs,
                    "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
                )?.use { cursor ->
                    val idIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                    val nameIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                    val pathIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
                    val addedIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_ADDED)
                    val modifiedIndex = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATE_MODIFIED)
                    val durationIndex = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)

                    while (cursor.moveToNext() && candidates.size < MAX_SCAN_RESULTS_PER_COLLECTION) {
                        rowCount++
                        if (idIndex == -1 || nameIndex == -1) continue

                        val displayName = cursor.getString(nameIndex) ?: continue
                        val relativePath = cursor.getString(pathIndex)?.trim('/') ?: continue
                        val normalizedPath = relativePath.lowercase(Locale.ROOT)
                        val watchlist =
                            settings.watchlist.firstOrNull { folder ->
                                val normalizedFolder = folder.path.trim('/').lowercase(Locale.ROOT)
                                normalizedPath == normalizedFolder || normalizedPath.startsWith("$normalizedFolder/")
                            } ?: continue
                        val extension = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                        if (extension !in SUPPORTED_MEDIA_EXTENSIONS) continue

                        val timestampSeconds =
                            maxOf(
                                if (addedIndex >= 0) cursor.getLong(addedIndex) else 0L,
                                if (modifiedIndex >= 0) cursor.getLong(modifiedIndex) else 0L,
                            )
                        val timestampMillis = if (timestampSeconds > 0L) timestampSeconds * 1000L else now
                        val durationSeconds =
                            if (durationIndex >= 0) cursor.getLong(durationIndex).takeIf { it > 0L }?.div(1000L) else null
                        val score =
                            scoreCandidate(
                                pendingDownload = pendingDownload,
                                displayName = displayName,
                                relativePath = relativePath,
                                durationSeconds = durationSeconds,
                                timestampMillis = timestampMillis,
                                settings = settings,
                                youtubeDuration = youtubeDuration,
                            )
                        val id = cursor.getLong(idIndex)
                        candidates.add(
                            DetectedCandidate(
                                uri = MediaStore.Files.getContentUri("external", id).toString(),
                                score = score,
                                fallbackName = displayName,
                                relativePath = relativePath,
                                folderUri = watchlist.uri,
                            ),
                        )
                    }
                }
            } catch (e: Exception) {
                AppLogger.error("MainViewModel", e, "AutoDetect: MediaStore candidate query failed")
                return emptyList()
            }

            AppLogger.metadata(
                "AutoDetect: MediaStore queried $rowCount recent media rows and matched ${candidates.size} watchlist files",
            )
            return candidates
        }

        private fun scoreCandidate(
            pendingDownload: PendingDownload,
            displayName: String,
            relativePath: String,
            durationSeconds: Long?,
            timestampMillis: Long,
            settings: com.nihaltp.sbskip.model.AppSettings,
            youtubeDuration: Long?,
        ): Int {
            val normalizedTitle = normalizeText(pendingDownload.title)
            val normalizedCandidate = normalizeText(stripExtension(displayName))
            var score = 0

            val titleSim = titleSimilarityScore(normalizedTitle, normalizedCandidate)
            score += titleSim

            var hasVideoId = false
            if (pendingDownload.videoId.isNotBlank() && displayName.contains(pendingDownload.videoId, ignoreCase = true)) {
                score += 20
                hasVideoId = true
            }

            var folderMatched = false
            if (settings.watchlist.any { folderHintMatches(relativePath, it.path) }) {
                score += 18
                folderMatched = true
            }

            val ageMillis = kotlin.math.abs(timestampMillis - pendingDownload.createdAtEpochMillis)
            val ageBonus =
                when {
                    ageMillis <= 2 * 60 * 1000L -> 22
                    ageMillis <= 5 * 60 * 1000L -> 18
                    ageMillis <= 10 * 60 * 1000L -> 12
                    ageMillis <= 15 * 60 * 1000L -> 8
                    else -> 0
                }
            score += ageBonus

            var durationBonus = 0
            if (durationSeconds != null && youtubeDuration != null) {
                // If the user has set a max duration difference, use that; otherwise, default to 5 seconds.
                val maxAllowedDifference = kotlin.math.max(5, settings.maxDurationDifferenceSeconds).toLong()
                val difference = kotlin.math.abs(durationSeconds - youtubeDuration)
                if (difference <= maxAllowedDifference) {
                    val points = (30L * (maxAllowedDifference - difference) / maxAllowedDifference).toInt()
                    score += points
                    durationBonus = points
                }
            } else if (durationSeconds != null && pendingDownload.title.isNotBlank()) {
                if (durationSeconds >= 30L) {
                    score += 4
                    durationBonus = 4
                }
            }

            val finalScore = score.coerceIn(0, 100)

            if (finalScore > 50) {
                AppLogger.metadata(
                    "AutoDetect: Scored candidate displayName='$displayName' path='$relativePath' " +
                        "finalScore=$finalScore [Breakdown: titleSim=$titleSim " +
                        "videoIdBonus=${if (hasVideoId) 20 else 0} " +
                        "folderBonus=${if (folderMatched) 18 else 0} " +
                        "ageBonus=$ageBonus durationBonus=$durationBonus]",
                )
            }

            return finalScore
        }

        private fun titleSimilarityScore(
            expectedTitle: String,
            candidateTitle: String,
        ): Int {
            if (expectedTitle.isBlank() || candidateTitle.isBlank()) return 0

            if (candidateTitle == expectedTitle) {
                return 60
            }

            if (candidateTitle.contains(expectedTitle) || expectedTitle.contains(candidateTitle)) {
                return 48
            }

            val expectedWords = expectedTitle.split(WORD_SPLIT_REGEX).filter { it.isNotBlank() }.toSet()
            val candidateWords = candidateTitle.split(WORD_SPLIT_REGEX).filter { it.isNotBlank() }.toSet()
            if (expectedWords.isEmpty() || candidateWords.isEmpty()) {
                return 0
            }

            val overlap = expectedWords.intersect(candidateWords).size.toDouble()
            val total = expectedWords.union(candidateWords).size.toDouble()
            val jaccard = overlap / total
            return (jaccard * 60.0).toInt()
        }

        private fun folderHintMatches(
            relativePath: String,
            folderHint: String,
        ): Boolean {
            if (folderHint.isBlank()) return false
            val normalizedPath = normalizeText(relativePath)
            val normalizedHint = normalizeText(folderHint)
            return normalizedPath.contains(normalizedHint)
        }

        private fun normalizeText(value: String): String {
            return value
                .lowercase(Locale.ROOT)
                .replace(WORD_SPLIT_REGEX, " ")
                .trim()
        }

        private fun stripExtension(displayName: String): String {
            val dotIndex = displayName.lastIndexOf('.')
            return if (dotIndex > 0) displayName.substring(0, dotIndex) else displayName
        }

        private fun readDisplayName(uriString: String): String? {
            try {
                val uri = Uri.parse(uriString)
                val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
                context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    val index = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    if (index != -1 && cursor.moveToFirst()) {
                        return cursor.getString(index)
                    }
                }
            } catch (e: Exception) {
                AppLogger.error("MainViewModel", e, "Failed to read display name for uri: $uriString")
            }
            return null
        }

        private data class DetectedCandidate(
            val uri: String,
            val score: Int,
            val fallbackName: String,
            val relativePath: String? = null,
            val folderUri: String? = null,
        )

        private enum class DuplicateDecision {
            /** The download may continue. */
            PROCEED,

            /** The video was skipped because it is already downloaded. */
            SKIPPED,

            /** The user has to confirm the download in the duplicate dialog. */
            ASKED,
        }

        fun showToast(
            message: String,
            actionLabel: String? = null,
            itemToRestore: com.nihaltp.sbskip.model.DownloadQueueItem? = null,
        ) {
            val toast = com.nihaltp.sbskip.model.ToastMessage(message = message, actionLabel = actionLabel, itemToRestore = itemToRestore)
            _uiState.update { it.copy(toastMessages = it.toastMessages + toast) }
            scheduleToastDismiss(toast.id)
        }

        private fun scheduleToastDismiss(id: String) {
            viewModelScope.launch {
                kotlinx.coroutines.delay(4000)
                dismissToast(id)
            }
        }

        fun dismissToast(id: String) {
            _uiState.update { it.copy(toastMessages = it.toastMessages.filter { t -> t.id != id }) }
        }

        private suspend fun isVideoAlreadyQueued(
            queueRepository: QueueRepository,
            videoId: String,
        ): Boolean {
            return queueRepository.observeQueue().first().any { item ->
                item.url.contains("v=$videoId") || item.url.contains("v=$videoId&")
            }
        }

        private suspend fun enqueuePlaylistVideos(
            videos: List<com.nihaltp.sbskip.model.PlaylistVideo>,
            convertVideoToAudio: Boolean,
            deleteOriginalVideo: Boolean,
        ) {
            var enqueued = 0
            var skipped = 0
            val settings = settingsRepository.settings.first()
            val mediaType = if (convertVideoToAudio) MediaType.AUDIO else MediaType.VIDEO
            val folderUri =
                when (mediaType) {
                    MediaType.AUDIO -> settings.audioFolderUri
                    MediaType.VIDEO -> settings.videoFolderUri
                }
            val audioOutputDirUri = if (mediaType == MediaType.AUDIO) folderUri else null
            val videoOutputDirUri = if (mediaType == MediaType.VIDEO) folderUri else null

            for (video in videos) {
                // Also check if this video is already queued or being processed
                val alreadyQueued = isVideoAlreadyQueued(queueRepository, video.videoId)
                if (alreadyQueued) {
                    skipped++
                    continue
                }
                val result =
                    queueRepository.enqueue(
                        localFileUri = "",
                        title = video.title,
                        youtubeUrl = Constants.buildYouTubeWatchUrl(video.videoId),
                        mediaType = mediaType,
                        convertVideoToAudio = convertVideoToAudio,
                        deleteOriginalVideo = deleteOriginalVideo,
                        downloadSource = DownloadSource.YTDLP,
                        skipDuplicateCheck = true,
                        audioOutputDirUri = audioOutputDirUri,
                        videoOutputDirUri = videoOutputDirUri,
                    )
                if (result.success) enqueued++ else skipped++
            }
            val toastMsg = context.getString(R.string.playlist_enqueue_summary, enqueued, skipped)
            showToast(toastMsg)
        }

        private fun startNewPipePlaylistDownload(
            playlistId: String,
            videos: List<com.nihaltp.sbskip.model.PlaylistVideo>,
            convertVideoToAudio: Boolean,
            deleteOriginalVideo: Boolean,
        ) {
            _uiState.update { st ->
                st.copy(
                    urlInput = "",
                    isFetchingMetadata = false,
                    customSponsorBlockCategories = null,
                    playlistDownloadState =
                        com.nihaltp.sbskip.model.PlaylistDownloadState(
                            playlistId = playlistId,
                            title = "Playlist",
                            videos = videos,
                            currentIndex = 0,
                            convertVideoToAudio = convertVideoToAudio,
                            deleteOriginalVideo = deleteOriginalVideo,
                        ),
                )
            }
        }

        companion object {
            private const val NEWPIPE_PACKAGE_NAME = "org.schabi.newpipe"
            private const val RECENT_WINDOW_MILLIS = 15 * 60 * 1000L
            private const val MIN_CONFIDENCE_SCORE = 55
            private const val MAX_SCAN_RESULTS_PER_COLLECTION = 100
            private val SUPPORTED_MEDIA_EXTENSIONS = setOf("mp4", "m4a", "webm", "mkv", "mp3", "opus")
            private val WORD_SPLIT_REGEX = Regex("[^a-z0-9]+")

            // How long to wait for a NewPipe download before running auto-detect.
            // Wait = clamp(videoDurationSeconds * FACTOR, MIN, MAX)
            private const val DOWNLOAD_WAIT_FACTOR = 0.15
            private const val MIN_DOWNLOAD_WAIT_SECONDS = 30L
            private const val MAX_DOWNLOAD_WAIT_SECONDS = 300L
            private const val DEFAULT_DOWNLOAD_WAIT_SECONDS = 60L // fallback if duration unknown
        }
    }
