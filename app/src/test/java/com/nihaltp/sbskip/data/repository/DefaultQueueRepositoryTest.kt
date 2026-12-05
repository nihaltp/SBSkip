package com.nihaltp.sbskip.data.repository

import android.content.Context
import androidx.work.WorkManager
import com.nihaltp.sbskip.data.local.dao.DownloadQueueDao
import com.nihaltp.sbskip.model.DownloadQueueEntity
import com.nihaltp.sbskip.model.DownloadQueueStatus
import com.nihaltp.sbskip.model.DownloadedVideoEntity
import com.nihaltp.sbskip.model.MediaType
import com.nihaltp.sbskip.model.SponsorBlockCategory
import com.nihaltp.sbskip.workers.DownloadWorkScheduler
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Unit tests for [DefaultQueueRepository].
 *
 * Covers:
 *  - feat: add updateLocalFileUri method (commit 6f3361)
 *  - feat: add outputDurationSeconds to DownloadQueueEntity (commit 40b623)
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DefaultQueueRepositoryTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var dao: DownloadQueueDao
    private lateinit var workScheduler: DownloadWorkScheduler
    private lateinit var workManager: WorkManager
    private lateinit var downloadedVideoRepository: DownloadedVideoRepository
    private lateinit var repository: DefaultQueueRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        // Mock context so context.getString() never throws Resources$NotFoundException
        context = mockk(relaxed = true)
        every { context.getString(any<Int>()) } returns ""
        dao = mockk(relaxed = true)
        workScheduler = mockk(relaxed = true)
        workManager = mockk(relaxed = true)
        downloadedVideoRepository = mockk(relaxed = true)

        coEvery { dao.observeQueue() } returns flowOf(emptyList())
        coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null

        repository = DefaultQueueRepository(dao, downloadedVideoRepository, workScheduler, workManager, context)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ── feat: add updateLocalFileUri (commit 6f3361) ──────────────────────────

    @Test
    fun `updateLocalFileUri delegates to dao with correct parameters`() =
        runTest(testDispatcher) {
            val itemId = 7L
            val newUri = "content://media/external/downloads/99"
            val relativePath = "Music/Downloads/"

            coEvery { dao.updateLocalFileUri(any(), any(), any(), any()) } just Runs

            repository.updateLocalFileUri(itemId, newUri, relativePath)

            coVerify(exactly = 1) {
                dao.updateLocalFileUri(
                    id = itemId,
                    localFileUri = newUri,
                    relativePath = relativePath,
                    updatedAtEpochMillis = any(),
                )
            }
        }

    @Test
    fun `updateLocalFileUri works with null relativePath`() =
        runTest(testDispatcher) {
            val itemId = 8L
            val newUri = "content://media/external/video/5"

            coEvery { dao.updateLocalFileUri(any(), any(), any(), any()) } just Runs

            repository.updateLocalFileUri(itemId, newUri, null)

            coVerify(exactly = 1) {
                dao.updateLocalFileUri(
                    id = itemId,
                    localFileUri = newUri,
                    relativePath = null,
                    updatedAtEpochMillis = any(),
                )
            }
        }

    // ── feat: add outputDurationSeconds to DownloadQueueEntity (commit 40b623) ─

    @Test
    fun `markCompleted delegates outputDurationSeconds to dao`() =
        runTest(testDispatcher) {
            val itemId = 3L
            val outputPath = "/sdcard/Music/song_sbskip.m4a"
            val outputDuration = 220L

            coEvery { dao.markCompleted(any(), any(), any(), any()) } just Runs

            repository.markCompleted(itemId, outputPath, outputDuration)

            coVerify(exactly = 1) {
                dao.markCompleted(
                    id = itemId,
                    outputPath = outputPath,
                    outputDurationSeconds = outputDuration,
                    updatedAtEpochMillis = any(),
                )
            }
        }

    @Test
    fun `markCompleted passes null outputDurationSeconds when not provided`() =
        runTest(testDispatcher) {
            val itemId = 4L
            val outputPath = "/sdcard/Music/song_sbskip.m4a"

            coEvery { dao.markCompleted(any(), any(), any(), any()) } just Runs

            repository.markCompleted(itemId, outputPath, null)

            coVerify(exactly = 1) {
                dao.markCompleted(
                    id = itemId,
                    outputPath = outputPath,
                    outputDurationSeconds = null,
                    updatedAtEpochMillis = any(),
                )
            }
        }

    @Test
    fun `cleanupOldCompletedItems delegates cutoff to dao`() =
        runTest(testDispatcher) {
            val maxAgeMillis = 7 * 24 * 60 * 60 * 1000L
            val cutoff = slot<Long>()
            coEvery { dao.deleteCompletedBefore(capture(cutoff)) } returns 2

            val beforeCall = System.currentTimeMillis()
            val deleted = repository.cleanupOldCompletedItems(maxAgeMillis)
            val afterCall = System.currentTimeMillis()

            assertEquals(2, deleted)
            assertTrue(cutoff.captured in (beforeCall - maxAgeMillis)..(afterCall - maxAgeMillis))
            coVerify(exactly = 1) { dao.deleteCompletedBefore(any()) }
        }

    // ── enqueue: URL normalization ─────────────────────────────────────────────

    @Test
    fun `enqueue returns failure for invalid YouTube URL`() =
        runTest(testDispatcher) {
            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://notyoutube.com/watch?v=abc",
                    mediaType = MediaType.VIDEO,
                )

            assertFalse("Expected failure for invalid YouTube URL", result.success)
        }

    @Test
    fun `enqueue succeeds for sbskip local scheme`() =
        runTest(testDispatcher) {
            val insertedIdSlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedIdSlot)) } returns 10L

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Local Convert",
                    youtubeUrl = "sbskip://local",
                    mediaType = MediaType.VIDEO,
                )

            assertTrue("Expected success for sbskip:// scheme", result.success)
            assertEquals("sbskip://local", insertedIdSlot.captured.url)
        }

    @Test
    fun `enqueue stores overwrite flag as entity column instead of URL param`() =
        runTest(testDispatcher) {
            val insertedEntitySlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedEntitySlot)) } returns 11L

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    mediaType = MediaType.VIDEO,
                    overwrite = true,
                )

            assertTrue("Expected success", result.success)
            // URL must be clean (no query flags smuggled into it)
            assertEquals(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                insertedEntitySlot.captured.url,
            )
            // Flag is stored as an explicit entity column
            assertTrue("Expected overwrite=true in entity", insertedEntitySlot.captured.overwrite)
            assertFalse(
                "URL must not contain overwrite=true",
                insertedEntitySlot.captured.url.contains("overwrite=true"),
            )
            assertEquals(
                "https://img.youtube.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
                insertedEntitySlot.captured.thumbnailUrl,
            )
        }

    @Test
    fun `enqueue stores bypassDurationCheck flag as entity column`() =
        runTest(testDispatcher) {
            val insertedEntitySlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedEntitySlot)) } returns 12L

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=6BYIKEH0RCQ",
                    mediaType = MediaType.AUDIO,
                    bypassDurationCheck = true,
                )

            assertTrue("Expected success", result.success)
            assertEquals(
                "https://www.youtube.com/watch?v=6BYIKEH0RCQ",
                insertedEntitySlot.captured.url,
            )
            assertTrue("Expected bypassDurationCheck=true in entity", insertedEntitySlot.captured.bypassDurationCheck)
            assertFalse("URL must not contain bypassDurationCheck", insertedEntitySlot.captured.url.contains("bypassDurationCheck"))
        }

    @Test
    fun `enqueue stores noSuffix flag as entity column`() =
        runTest(testDispatcher) {
            val insertedEntitySlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedEntitySlot)) } returns 13L

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    mediaType = MediaType.AUDIO,
                    noSuffix = true,
                )

            assertTrue("Expected success", result.success)
            assertEquals(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                insertedEntitySlot.captured.url,
            )
            assertTrue("Expected noSuffix=true in entity", insertedEntitySlot.captured.noSuffix)
            assertFalse("URL must not contain noSuffix", insertedEntitySlot.captured.url.contains("noSuffix"))
        }

    @Test
    fun `retry stores bypassDurationCheck flag on entity instead of URL`() =
        runTest(testDispatcher) {
            val existingEntity =
                DownloadQueueEntity(
                    id = 5L,
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    title = "Test Video",
                    localFileUri = "content://media/5",
                    mediaType = "VIDEO",
                    thumbnailUrl = null,
                    durationSeconds = 180L,
                    status = DownloadQueueStatus.FAILED,
                    createdAtEpochMillis = 1000L,
                    updatedAtEpochMillis = 1000L,
                    outputDurationSeconds = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                    audioOutputDirUri = null,
                    videoOutputDirUri = null,
                    relativePath = null,
                    overwrite = false,
                    bypassDurationCheck = false,
                    noSuffix = false,
                )
            coEvery { dao.findById(5L) } returns existingEntity
            coEvery { dao.updateStatusAndBypassDurationCheck(any(), any(), any(), any(), any()) } just Runs

            val result = repository.retry(5L, bypassDurationCheck = true)

            assertTrue("Expected success", result.success)
            coVerify(exactly = 1) {
                dao.updateStatusAndBypassDurationCheck(
                    id = 5L,
                    status = com.nihaltp.sbskip.model.DownloadQueueStatus.QUEUED,
                    bypassDurationCheck = true,
                    errorMessage = null,
                    updatedAtEpochMillis = any(),
                )
            }
        }

    @Test
    fun `findItemById returns null when dao has no matching item`() =
        runTest(testDispatcher) {
            coEvery { dao.findById(999L) } returns null

            val item = repository.findItemById(999L)

            assertEquals(null, item)
        }

    @Test
    fun `findItemById maps DownloadQueueEntity to DownloadQueueItem`() =
        runTest(testDispatcher) {
            val entity =
                DownloadQueueEntity(
                    id = 5L,
                    url = "https://www.youtube.com/watch?v=abc123",
                    title = "Test Video",
                    localFileUri = "content://media/5",
                    mediaType = "VIDEO",
                    thumbnailUrl = null,
                    durationSeconds = 180L,
                    status = DownloadQueueStatus.QUEUED,
                    createdAtEpochMillis = 1000L,
                    updatedAtEpochMillis = 1000L,
                    outputDurationSeconds = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                    audioOutputDirUri = null,
                    videoOutputDirUri = null,
                    relativePath = null,
                    overwrite = false,
                    bypassDurationCheck = false,
                    noSuffix = false,
                    customSponsorBlockCategories = "",
                )

            coEvery { dao.findById(5L) } returns entity

            val item = repository.findItemById(5L)

            assertEquals(5L, item?.id)
            assertEquals("Test Video", item?.title)
            assertEquals(MediaType.VIDEO, item?.mediaType)
            assertEquals(180L, item?.durationSeconds)
            assertEquals(DownloadQueueStatus.QUEUED, item?.status)
            // Empty string results in null (not empty set) due to takeIf { it.isNotEmpty() }
            assertNull(item?.customSponsorBlockCategories)
        }

    @Test
    fun `enqueue stores custom categories as comma-separated string in entity`() =
        runTest(testDispatcher) {
            val insertedEntitySlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedEntitySlot)) } returns 14L
            coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null

            val customCategories =
                setOf(
                    com.nihaltp.sbskip.model.SponsorBlockCategory.SPONSOR,
                    com.nihaltp.sbskip.model.SponsorBlockCategory.INTRO,
                )

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    mediaType = MediaType.VIDEO,
                    customSponsorBlockCategories = customCategories,
                )

            assertTrue("Expected success", result.success)
            // URL must be clean (no categories parameter)
            assertEquals(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                insertedEntitySlot.captured.url,
            )
            // Categories stored as comma-separated string in entity column
            assertEquals("SPONSOR,INTRO", insertedEntitySlot.captured.customSponsorBlockCategories)
        }

    @Test
    fun `enqueue with empty custom categories stores empty string`() =
        runTest(testDispatcher) {
            val insertedEntitySlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedEntitySlot)) } returns 15L
            coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    mediaType = MediaType.VIDEO,
                    customSponsorBlockCategories = emptySet(),
                )

            assertTrue("Expected success", result.success)
            assertEquals("", insertedEntitySlot.captured.customSponsorBlockCategories)
        }

    @Test
    fun `enqueue with null custom categories stores empty string`() =
        runTest(testDispatcher) {
            val insertedEntitySlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedEntitySlot)) } returns 16L
            coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    mediaType = MediaType.VIDEO,
                    customSponsorBlockCategories = null,
                )

            assertTrue("Expected success", result.success)
            assertEquals("", insertedEntitySlot.captured.customSponsorBlockCategories)
        }

    @Test
    fun `toDomain parses comma-separated categories back to Set`() =
        runTest(testDispatcher) {
            val entity =
                DownloadQueueEntity(
                    id = 7L,
                    url = "https://www.youtube.com/watch?v=abc123",
                    title = "Test Video",
                    localFileUri = "content://media/7",
                    mediaType = "VIDEO",
                    thumbnailUrl = null,
                    durationSeconds = 180L,
                    status = DownloadQueueStatus.QUEUED,
                    createdAtEpochMillis = 1000L,
                    updatedAtEpochMillis = 1000L,
                    outputDurationSeconds = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                    audioOutputDirUri = null,
                    videoOutputDirUri = null,
                    relativePath = null,
                    overwrite = false,
                    bypassDurationCheck = false,
                    noSuffix = false,
                    customSponsorBlockCategories = "SPONSOR,INTRO,OUTRO",
                )

            coEvery { dao.findById(7L) } returns entity

            val item = repository.findItemById(7L)

            assertNotNull(item)
            val categories = item?.customSponsorBlockCategories
            assertNotNull(categories)
            // Smart cast after assertNotNull
            val nonNullCategories = categories!!
            assertEquals(3, nonNullCategories.size)
            assertTrue(nonNullCategories.contains(com.nihaltp.sbskip.model.SponsorBlockCategory.SPONSOR))
            assertTrue(nonNullCategories.contains(com.nihaltp.sbskip.model.SponsorBlockCategory.INTRO))
            assertTrue(nonNullCategories.contains(com.nihaltp.sbskip.model.SponsorBlockCategory.OUTRO))
        }

    @Test
    fun `toDomain handles empty categories string`() =
        runTest(testDispatcher) {
            val entity =
                DownloadQueueEntity(
                    id = 8L,
                    url = "https://www.youtube.com/watch?v=abc123",
                    title = "Test Video",
                    localFileUri = "content://media/8",
                    mediaType = "VIDEO",
                    thumbnailUrl = null,
                    durationSeconds = 180L,
                    status = DownloadQueueStatus.QUEUED,
                    createdAtEpochMillis = 1000L,
                    updatedAtEpochMillis = 1000L,
                    outputDurationSeconds = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                    audioOutputDirUri = null,
                    videoOutputDirUri = null,
                    relativePath = null,
                    overwrite = false,
                    bypassDurationCheck = false,
                    noSuffix = false,
                    customSponsorBlockCategories = "",
                )

            coEvery { dao.findById(8L) } returns entity

            val item = repository.findItemById(8L)

            assertNotNull(item)
            // Empty string results in null (not empty set) due to takeIf { it.isNotEmpty() }
            assertNull(item?.customSponsorBlockCategories)
        }

    // ── enqueue: duplicate detection ────────────────────────────────────────────

    @Test
    fun `enqueue skips video already in downloaded_videos`() =
        runTest(testDispatcher) {
            val existing =
                DownloadedVideoEntity(
                    id = 1L,
                    videoId = "dQw4w9WgXcQ",
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    title = "Existing Video",
                    mediaType = "video",
                )
            coEvery { downloadedVideoRepository.findByVideoId("dQw4w9WgXcQ") } returns existing

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    mediaType = MediaType.VIDEO,
                )

            assertFalse("Expected failure for already downloaded video", result.success)
            coVerify(exactly = 0) { dao.insert(any()) }
        }

    @Test
    fun `enqueue does not skip video not yet in downloaded_videos`() =
        runTest(testDispatcher) {
            val insertedIdSlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedIdSlot)) } returns 10L
            coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Test",
                    youtubeUrl = "https://www.youtube.com/watch?v=abc123def45",
                    mediaType = MediaType.VIDEO,
                )

            assertTrue("Expected success for new video", result.success)
            coVerify(exactly = 1) { dao.insert(any()) }
        }

    @Test
    fun `enqueue does not skip sbskip local scheme (no videoId)`() =
        runTest(testDispatcher) {
            val insertedIdSlot = slot<DownloadQueueEntity>()
            coEvery { dao.insert(capture(insertedIdSlot)) } returns 10L
            coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null

            val result =
                repository.enqueue(
                    localFileUri = "content://media/video/1",
                    title = "Local Convert",
                    youtubeUrl = "sbskip://local",
                    mediaType = MediaType.VIDEO,
                )

            assertTrue("Expected success for sbskip:// scheme", result.success)
        }

    // ── retry: moves FAILED item back to QUEUED (failed queue section) ────────

    @Test
    fun `retry moves FAILED item to QUEUED and clears errorMessage`() =
        runTest(testDispatcher) {
            val existingEntity =
                DownloadQueueEntity(
                    id = 5L,
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    title = "Test Video",
                    localFileUri = "content://media/5",
                    mediaType = "VIDEO",
                    thumbnailUrl = null,
                    durationSeconds = 180L,
                    status = DownloadQueueStatus.FAILED,
                    createdAtEpochMillis = 1000L,
                    updatedAtEpochMillis = 1000L,
                    errorMessage = "yt-dlp download failed: exit=137 stderr=",
                    outputDurationSeconds = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                    audioOutputDirUri = null,
                    videoOutputDirUri = null,
                    relativePath = null,
                    overwrite = false,
                    bypassDurationCheck = false,
                    noSuffix = false,
                )
            coEvery { dao.findById(5L) } returns existingEntity
            coEvery { dao.updateStatusAndBypassDurationCheck(any(), any(), any(), any(), any()) } just Runs

            val result = repository.retry(5L, bypassDurationCheck = false)

            assertTrue("Expected success", result.success)
            coVerify(exactly = 1) {
                dao.updateStatusAndBypassDurationCheck(
                    id = 5L,
                    status = com.nihaltp.sbskip.model.DownloadQueueStatus.QUEUED,
                    bypassDurationCheck = false,
                    errorMessage = null,
                    updatedAtEpochMillis = any(),
                )
            }
        }

    @Test
    fun `retry on FAILED item schedules work via workScheduler`() =
        runTest(testDispatcher) {
            val existingEntity =
                DownloadQueueEntity(
                    id = 5L,
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    title = "Test Video",
                    localFileUri = "content://media/5",
                    mediaType = "VIDEO",
                    thumbnailUrl = null,
                    durationSeconds = 180L,
                    status = DownloadQueueStatus.FAILED,
                    createdAtEpochMillis = 1000L,
                    updatedAtEpochMillis = 1000L,
                    errorMessage = "Download failed",
                    outputDurationSeconds = null,
                    convertVideoToAudio = false,
                    deleteOriginalVideo = true,
                    audioOutputDirUri = null,
                    videoOutputDirUri = null,
                    relativePath = null,
                    overwrite = false,
                    bypassDurationCheck = false,
                    noSuffix = false,
                )
            coEvery { dao.findById(5L) } returns existingEntity
            coEvery { dao.updateStatusAndBypassDurationCheck(any(), any(), any(), any(), any()) } just Runs

            repository.retry(5L, bypassDurationCheck = false)

            coVerify(exactly = 1) { workScheduler.schedule(5L) }
        }

    // ── markDownloading ──────────────────────────────────────────────────────

    @Test
    fun `markDownloading sets status to DOWNLOADING via dao`() =
        runTest(testDispatcher) {
            coEvery { dao.markDownloading(any(), any()) } just Runs

            repository.markDownloading(5L)

            coVerify(exactly = 1) {
                dao.markDownloading(
                    id = 5L,
                    updatedAtEpochMillis = any(),
                )
            }
        }
}
