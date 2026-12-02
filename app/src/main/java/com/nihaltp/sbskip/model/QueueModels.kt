package com.nihaltp.sbskip.model

import kotlinx.serialization.Serializable

enum class DownloadQueueStatus {
    QUEUED,
    FETCHING_SEGMENTS,
    DOWNLOADING,
    PROCESSING,
    COMPLETED,
    FAILED,
}

enum class DownloadSource {
    NEWPIPE_HANDOFF,
    LOCAL_FILE,
    YTDLP,
}

data class DownloadQueueItem(
    val id: Long,
    val url: String,
    val title: String,
    val localFileUri: String,
    val mediaType: MediaType,
    val thumbnailUrl: String?,
    val durationSeconds: Long?,
    val status: DownloadQueueStatus,
    val createdAtEpochMillis: Long,
    val updatedAtEpochMillis: Long,
    val errorMessage: String?,
    val outputPath: String? = null,
    val outputDurationSeconds: Long? = null,
    val convertVideoToAudio: Boolean = false,
    val deleteOriginalVideo: Boolean = true,
    val audioOutputDirUri: String? = null,
    val videoOutputDirUri: String? = null,
    val relativePath: String? = null,
    val overwrite: Boolean = false,
    val bypassDurationCheck: Boolean = false,
    val noSuffix: Boolean = false,
    val downloadSource: DownloadSource = DownloadSource.LOCAL_FILE,
    val customSponsorBlockCategories: Set<SponsorBlockCategory>? = null,
) {
    val displayDuration: String
        get() {
            val original = durationSeconds?.takeIf { it > 0 }?.let { formatSeconds(it) } ?: "--:--"
            val output = outputDurationSeconds?.takeIf { it > 0 }?.let { formatSeconds(it) }
            return if (output != null && output != original) {
                "$original ($output)"
            } else {
                original
            }
        }

    private fun formatSeconds(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val remainingSeconds = seconds % 60
        return if (hours > 0) {
            "%d:%02d:%02d".format(hours, minutes, remainingSeconds)
        } else {
            "%d:%02d".format(minutes, remainingSeconds)
        }
    }

    val cleanUrl: String
        get() = if (url.startsWith("sbskip://")) "" else url.substringBefore("?bypassDurationCheck").substringBefore("&bypassDurationCheck")
}

@Serializable
data class PendingDownload(
    val videoId: String,
    val url: String,
    val title: String,
    val thumbnailUrl: String?,
    val createdAtEpochMillis: Long,
    val detectedFile: DetectedFile? = null,
    val detectedFileName: String? = null,
    val isDetectingFile: Boolean = false,
    val convertVideoToAudio: Boolean = false,
    val deleteOriginalVideo: Boolean = true,
    // Non-null when we launched NewPipe and need to wait for the download to finish
    // before running auto-detect. Null means run auto-detect immediately.
    val estimatedReadyAtEpochMillis: Long? = null,
    // Custom SponsorBlock categories for this download
    val customSponsorBlockCategories: Set<SponsorBlockCategory>? = null,
)

@Serializable
data class DetectedFile(
    val uri: String,
    val score: Int,
    val relativePath: String? = null,
    val folderUri: String? = null,
)

@Serializable
data class PlaylistVideo(
    val videoId: String,
    val title: String,
    val thumbnailUrl: String?,
    val position: Int = 0,
)

@Serializable
data class PlaylistDownloadState(
    val playlistId: String,
    val title: String,
    val videos: List<PlaylistVideo>,
    val currentIndex: Int = 0,
    val convertVideoToAudio: Boolean = false,
    val deleteOriginalVideo: Boolean = true,
    val expanded: Boolean = false,
)

data class PendingEnqueueData(
    val fileUri: String,
    val title: String,
    val youtubeUrl: String,
    val mediaType: MediaType,
    val convertVideoToAudio: Boolean = false,
    val deleteOriginalVideo: Boolean = true,
    val customFolderUri: String? = null,
    val relativePath: String? = null,
    val pendingDownload: PendingDownload? = null,
)

data class ToastMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val message: String,
    val actionLabel: String? = null,
    val itemToRestore: DownloadQueueItem? = null,
)

/**
 * Details about a video that already exists in the downloaded-videos database and is about to be
 * downloaded again.
 */
data class DuplicateVideoInfo(
    val videoId: String,
    val title: String = "",
    val youtubeUrl: String = "",
    val mediaType: MediaType = MediaType.VIDEO,
    val isFromPlaylist: Boolean = false,
    val isLocalFile: Boolean = false,
)

data class MainUiState(
    val urlInput: String = "",
    val selectedFileUri: String? = null,
    val selectedFileName: String = "",
    val selectedFileMediaType: MediaType? = null,
    val convertVideoToAudio: Boolean = false,
    val deleteOriginalVideo: Boolean = true,
    val isNewPipeInstalled: Boolean = false,
    val selectedDownloader: DownloaderType = DownloaderType.YTDLP,
    val isFetchingMetadata: Boolean = false,
    val isDetectingFile: Boolean = false,
    val isVerifyingDuration: Boolean = false,
    val showDurationMismatchDialog: Boolean = false,
    val showConflictDialog: Boolean = false,
    val conflictFileName: String = "",
    val mismatchFileDuration: Long = 0L,
    val mismatchYoutubeDuration: Long = 0L,
    val pendingEnqueueData: PendingEnqueueData? = null,
    val pendingDownloads: List<PendingDownload> = emptyList(),
    val playlistDownloadState: PlaylistDownloadState? = null,
    val pendingDownloadForFilePicker: PendingDownload? = null,
    val queueItems: List<DownloadQueueItem> = emptyList(),
    val toastMessages: List<ToastMessage> = emptyList(),
    val showWatchlistPromptDialog: Boolean = false,
    val globalSponsorBlockCategories: Set<SponsorBlockCategory> = emptySet(),
    val customSponsorBlockCategories: Set<SponsorBlockCategory>? = null,
    // Download options dialog (shown before Download & Clean / Find File)
    val showPermissionRevokedDialog: Boolean = false,
    val revokedWatchlistFolder: com.nihaltp.sbskip.model.WatchlistFolder? = null,
    // Duplicate download dialog (shown when a video is already in the downloaded-videos database)
    val showDuplicateDownloadDialog: Boolean = false,
    val duplicateVideoInfo: DuplicateVideoInfo? = null,
    // Playlist duplicate dialog (shown when playlist has already-downloaded videos and behavior is ASK)
    val showPlaylistDuplicateDialog: Boolean = false,
    val playlistDuplicateVideos: List<PlaylistVideo> = emptyList(),
    val playlistDuplicateAction: ((Set<String>) -> Unit)? = null,
    // URL has both videoId and playlistId - show both download options
    val urlHasVideoAndPlaylist: Boolean = false,
)

data class QueueActionResult(
    val success: Boolean,
    val message: String,
)
