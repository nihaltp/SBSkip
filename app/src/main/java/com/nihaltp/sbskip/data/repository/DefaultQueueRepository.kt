package com.nihaltp.sbskip.data.repository

import android.content.Context
import androidx.work.WorkManager
import com.nihaltp.sbskip.R
import com.nihaltp.sbskip.data.local.dao.DownloadQueueDao
import com.nihaltp.sbskip.model.DownloadQueueEntity
import com.nihaltp.sbskip.model.DownloadQueueItem
import com.nihaltp.sbskip.model.DownloadQueueStatus
import com.nihaltp.sbskip.model.DownloadSource
import com.nihaltp.sbskip.model.DownloadedVideoEntity
import com.nihaltp.sbskip.model.MediaType
import com.nihaltp.sbskip.model.QueueActionResult
import com.nihaltp.sbskip.model.SponsorBlockCategory
import com.nihaltp.sbskip.util.AppLogger
import com.nihaltp.sbskip.util.Constants
import com.nihaltp.sbskip.util.parser.YouTubeUrlParser
import com.nihaltp.sbskip.workers.DownloadWorkScheduler
import com.nihaltp.sbskip.workers.downloadWorkName
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultQueueRepository
    @Inject
    constructor(
        private val dao: DownloadQueueDao,
        private val downloadedVideoRepository: DownloadedVideoRepository,
        private val workScheduler: DownloadWorkScheduler,
        private val workManager: WorkManager,
        @ApplicationContext private val context: Context,
    ) : QueueRepository {
        override fun observeQueue(): Flow<List<DownloadQueueItem>> =
            dao.observeQueue().map { entities ->
                entities.map { it.toDomain() }
            }

        override suspend fun enqueue(
            localFileUri: String,
            title: String,
            youtubeUrl: String,
            mediaType: MediaType,
            convertVideoToAudio: Boolean,
            deleteOriginalVideo: Boolean,
            audioOutputDirUri: String?,
            videoOutputDirUri: String?,
            relativePath: String?,
            overwrite: Boolean,
            bypassDurationCheck: Boolean,
            noSuffix: Boolean,
            skipDuplicateCheck: Boolean,
            downloadSource: DownloadSource,
            customSponsorBlockCategories: Set<SponsorBlockCategory>?,
        ): QueueActionResult {
            val videoId =
                if (youtubeUrl.isBlank() || youtubeUrl.startsWith("sbskip://")) {
                    null
                } else {
                    YouTubeUrlParser.extractVideoId(youtubeUrl)
                        ?: return QueueActionResult(success = false, message = context.getString(R.string.enter_valid_url))
                }

            // Skip if this video is already tracked in the downloaded-videos database.
            if (videoId != null && !skipDuplicateCheck) {
                val alreadyTracked = downloadedVideoRepository.findByVideoId(videoId)
                if (alreadyTracked != null) {
                    AppLogger.queue("skipped duplicate enqueue for videoId=$videoId")
                    return QueueActionResult(
                        success = false,
                        message = context.getString(R.string.duplicate_download_skipped),
                    )
                }
            }

            // Normalize the YouTube URL without smuggled query flags. Flags (overwrite,
            // bypassDurationCheck, noSuffix) are stored as explicit entity columns instead of
            // being appended to the URL, which previously produced malformed double-? URLs like
            // "...watch?v=VIDEO_ID?overwrite=true".
            val normalizedUrl =
                if (videoId != null) {
                    Constants.buildYouTubeWatchUrl(videoId)
                } else {
                    youtubeUrl
                }

            // Convert custom categories to comma-separated string for storage
            val customCategoriesString = customSponsorBlockCategories?.joinToString(",") { it.name } ?: ""

            val now = System.currentTimeMillis()
            val entity =
                DownloadQueueEntity(
                    url = normalizedUrl,
                    title = title,
                    localFileUri = localFileUri,
                    mediaType = mediaType.name,
                    thumbnailUrl = videoId?.let(Constants::buildYouTubeThumbnailUrl),
                    durationSeconds = null,
                    status = DownloadQueueStatus.QUEUED,
                    createdAtEpochMillis = now,
                    updatedAtEpochMillis = now,
                    errorMessage = null,
                    outputPath = null,
                    convertVideoToAudio = convertVideoToAudio,
                    deleteOriginalVideo = deleteOriginalVideo,
                    audioOutputDirUri = audioOutputDirUri,
                    videoOutputDirUri = videoOutputDirUri,
                    relativePath = relativePath,
                    overwrite = overwrite,
                    bypassDurationCheck = bypassDurationCheck,
                    noSuffix = noSuffix,
                    downloadSource = downloadSource.name,
                    customSponsorBlockCategories = customCategoriesString,
                )

            val id = dao.insert(entity)
            AppLogger.queue("queued item id=$id url=$normalizedUrl file=$localFileUri")
            workScheduler.schedule(id)
            return QueueActionResult(success = true, message = context.getString(R.string.download_started))
        }

        override suspend fun retry(
            itemId: Long,
            bypassDurationCheck: Boolean,
        ): QueueActionResult {
            val item =
                dao.findById(itemId)
                    ?: return QueueActionResult(success = false, message = context.getString(R.string.error_item_not_found))

            dao.updateStatusAndBypassDurationCheck(
                id = itemId,
                status = DownloadQueueStatus.QUEUED,
                bypassDurationCheck = bypassDurationCheck || item.bypassDurationCheck,
                errorMessage = null,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
            AppLogger.queue("retry item id=$itemId bypassDurationCheck=$bypassDurationCheck")
            workScheduler.schedule(itemId)
            return QueueActionResult(success = true, message = context.getString(R.string.retry_started))
        }

        override suspend fun resumeStuckItems() {
            dao.findActiveItems().forEach { item ->
                val liveWork =
                    workManager.getWorkInfosForUniqueWorkFlow(downloadWorkName(item.id))
                        .first()
                        .firstOrNull { !it.state.isFinished }
                if (liveWork == null) {
                    AppLogger.queue("Resuming stuck item id=${item.id} (status=${item.status})")
                    workScheduler.scheduleRecovery(item.id)
                } else {
                    AppLogger.queue("Skipping item id=${item.id} - live worker exists (state=${liveWork.state})")
                }
            }
        }

        override suspend fun remove(itemId: Long) {
            dao.deleteById(itemId)
            AppLogger.queue("removed item id=$itemId")
        }

        override suspend fun cleanupOldCompletedItems(maxAgeMillis: Long): Int {
            val cutoffTime = System.currentTimeMillis() - maxAgeMillis
            return dao.deleteCompletedBefore(cutoffTime)
        }

        override suspend fun findItemById(itemId: Long): DownloadQueueItem? {
            return dao.findById(itemId)?.toDomain()
        }

        override suspend fun findItemsByStatus(status: DownloadQueueStatus): List<DownloadQueueItem> {
            return dao.findByStatus(status).map { it.toDomain() }
        }

        override suspend fun markFetchingSegments(itemId: Long) {
            AppLogger.queue("fetching segments for id=$itemId")
            dao.updateStatus(
                id = itemId,
                status = DownloadQueueStatus.FETCHING_SEGMENTS,
                errorMessage = null,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
        }

        override suspend fun markDownloading(itemId: Long) {
            AppLogger.queue("downloading id=$itemId")
            dao.markDownloading(id = itemId, updatedAtEpochMillis = System.currentTimeMillis())
        }

        override suspend fun markProcessing(itemId: Long) {
            AppLogger.queue("processing id=$itemId")
            dao.markStatus(
                id = itemId,
                status = DownloadQueueStatus.PROCESSING,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
        }

        override suspend fun markCompleted(
            itemId: Long,
            outputPath: String,
            outputDurationSeconds: Long?,
        ) {
            AppLogger.queue("completed id=$itemId outputPath=$outputPath outputDuration=$outputDurationSeconds")
            dao.markCompleted(
                id = itemId,
                outputPath = outputPath,
                outputDurationSeconds = outputDurationSeconds,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )

            // Record the completed video so future enqueues can skip it as a duplicate.
            val item = dao.findById(itemId)
            val videoId = item?.let { YouTubeUrlParser.extractVideoId(it.url) }
            if (videoId != null) {
                val now = System.currentTimeMillis()
                val insertResult =
                    downloadedVideoRepository.insert(
                        DownloadedVideoEntity(
                            videoId = videoId,
                            url = Constants.buildYouTubeWatchUrl(videoId),
                            title = item.title,
                            thumbnailUrl = item.thumbnailUrl,
                            mediaType = item.mediaType,
                            needsEnrichment = false,
                            downloadedAtEpochMillis = now,
                        ),
                    )
                if (insertResult == -1L) {
                    downloadedVideoRepository.updateDownloadedAt(videoId, now)
                }
            }
        }

        override suspend fun markFailed(
            itemId: Long,
            errorMessage: String,
        ) {
            AppLogger.queue("failed id=$itemId error=$errorMessage")
            dao.updateStatus(
                id = itemId,
                status = DownloadQueueStatus.FAILED,
                errorMessage = errorMessage,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
        }

        override suspend fun updateLocalFileUri(
            itemId: Long,
            localFileUri: String,
            relativePath: String?,
        ) {
            AppLogger.queue("updateLocalFileUri id=$itemId uri=$localFileUri")
            dao.updateLocalFileUri(
                id = itemId,
                localFileUri = localFileUri,
                relativePath = relativePath,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
        }

        override suspend fun updateMetadata(
            itemId: Long,
            title: String,
            thumbnailUrl: String?,
            durationSeconds: Long?,
        ) {
            AppLogger.queue("updateMetadata id=$itemId title=$title duration=$durationSeconds")
            dao.updateMetadata(
                id = itemId,
                title = title,
                thumbnailUrl = thumbnailUrl,
                durationSeconds = durationSeconds,
                updatedAtEpochMillis = System.currentTimeMillis(),
            )
        }

        private fun DownloadQueueEntity.toDomain(): DownloadQueueItem {
            val parsedMediaType = runCatching { MediaType.valueOf(mediaType) }.getOrDefault(MediaType.VIDEO)
            val customCategories =
                customSponsorBlockCategories
                    .split(",")
                    .filter { it.isNotBlank() }
                    .mapNotNull { name ->
                        runCatching { SponsorBlockCategory.valueOf(name) }.getOrNull()
                    }
                    .toSet()
                    .takeIf { it.isNotEmpty() }
            return DownloadQueueItem(
                id = id,
                url = url,
                title = title,
                localFileUri = localFileUri,
                mediaType = parsedMediaType,
                thumbnailUrl = thumbnailUrl,
                durationSeconds = durationSeconds,
                status = status,
                createdAtEpochMillis = createdAtEpochMillis,
                updatedAtEpochMillis = updatedAtEpochMillis,
                errorMessage = errorMessage,
                outputPath = outputPath,
                outputDurationSeconds = outputDurationSeconds,
                convertVideoToAudio = convertVideoToAudio,
                deleteOriginalVideo = deleteOriginalVideo,
                audioOutputDirUri = audioOutputDirUri,
                videoOutputDirUri = videoOutputDirUri,
                relativePath = relativePath,
                overwrite = overwrite,
                bypassDurationCheck = bypassDurationCheck,
                noSuffix = noSuffix,
                downloadSource =
                    runCatching { DownloadSource.valueOf(downloadSource) }
                        .getOrDefault(DownloadSource.LOCAL_FILE),
                customSponsorBlockCategories = customCategories,
            )
        }
    }
