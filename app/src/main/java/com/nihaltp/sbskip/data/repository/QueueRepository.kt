package com.nihaltp.sbskip.data.repository

import com.nihaltp.sbskip.model.DownloadQueueItem
import com.nihaltp.sbskip.model.DownloadQueueStatus
import com.nihaltp.sbskip.model.DownloadSource
import com.nihaltp.sbskip.model.MediaType
import com.nihaltp.sbskip.model.QueueActionResult
import com.nihaltp.sbskip.model.SponsorBlockCategory
import kotlinx.coroutines.flow.Flow

interface QueueRepository {
    fun observeQueue(): Flow<List<DownloadQueueItem>>

    suspend fun enqueue(
        localFileUri: String,
        title: String,
        youtubeUrl: String,
        mediaType: MediaType,
        convertVideoToAudio: Boolean = false,
        deleteOriginalVideo: Boolean = true,
        audioOutputDirUri: String? = null,
        videoOutputDirUri: String? = null,
        relativePath: String? = null,
        overwrite: Boolean = false,
        bypassDurationCheck: Boolean = false,
        noSuffix: Boolean = false,
        skipDuplicateCheck: Boolean = false,
        downloadSource: DownloadSource = DownloadSource.LOCAL_FILE,
        customSponsorBlockCategories: Set<SponsorBlockCategory>? = null,
    ): QueueActionResult

    suspend fun retry(
        itemId: Long,
        bypassDurationCheck: Boolean = false,
    ): QueueActionResult

    suspend fun resumeStuckItems()

    suspend fun remove(itemId: Long)

    /** Deletes completed queue cards older than the specified maximum age (default: 7 days). */
    suspend fun cleanupOldCompletedItems(maxAgeMillis: Long = 7 * 24 * 60 * 60 * 1000L): Int

    suspend fun findItemById(itemId: Long): DownloadQueueItem?

    suspend fun findItemsByStatus(status: DownloadQueueStatus): List<DownloadQueueItem>

    suspend fun markFetchingSegments(itemId: Long)

    suspend fun markDownloading(itemId: Long)

    suspend fun markProcessing(itemId: Long)

    suspend fun markCompleted(
        itemId: Long,
        outputPath: String,
        outputDurationSeconds: Long? = null,
    )

    suspend fun markFailed(
        itemId: Long,
        errorMessage: String,
    )

    suspend fun updateLocalFileUri(
        itemId: Long,
        localFileUri: String,
        relativePath: String?,
    )

    suspend fun updateMetadata(
        itemId: Long,
        title: String,
        thumbnailUrl: String?,
        durationSeconds: Long?,
    )
}
