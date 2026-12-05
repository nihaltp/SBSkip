package com.nihaltp.sbskip.ui.main

import android.content.Context
import android.content.pm.PackageManager
import com.nihaltp.sbskip.data.repository.DownloadedVideoRepository
import com.nihaltp.sbskip.data.repository.QueueRepository
import com.nihaltp.sbskip.data.repository.SettingsRepository
import com.nihaltp.sbskip.model.AppSettings
import com.nihaltp.sbskip.model.DownloadSource
import com.nihaltp.sbskip.model.DownloaderType
import com.nihaltp.sbskip.model.MediaType
import com.nihaltp.sbskip.model.PlaylistVideo
import com.nihaltp.sbskip.model.QueueActionResult
import com.nihaltp.sbskip.model.YouTubeMetadata
import com.nihaltp.sbskip.storage.DownloadStorage
import com.nihaltp.sbskip.util.fetcher.YouTubeOEmbedFetcher
import com.nihaltp.sbskip.util.fetcher.YouTubePlaylistFetcher
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MainViewModelYtDlpRoutingTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var queueRepository: QueueRepository
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var downloadedVideoRepository: DownloadedVideoRepository
    private lateinit var downloadStorage: DownloadStorage

    private lateinit var viewModel: MainViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        mockkObject(YouTubeOEmbedFetcher)
        mockkObject(YouTubePlaylistFetcher)
        coEvery { YouTubeOEmbedFetcher.fetch(any()) } returns
            YouTubeMetadata(
                title = "Test Title",
                authorName = null,
                authorUrl = null,
                thumbnailUrl = null,
            )

        val packageManager = mockk<PackageManager>(relaxed = true)
        every { packageManager.getPackageInfo(any<String>(), any<Int>()) } throws PackageManager.NameNotFoundException()

        context = mockk(relaxed = true)
        every { context.getString(any<Int>()) } returns ""
        every { context.packageManager } returns packageManager

        queueRepository = mockk(relaxed = true)
        settingsRepository = mockk(relaxed = true)
        downloadedVideoRepository = mockk(relaxed = true)
        downloadStorage = mockk(relaxed = true)

        coEvery { settingsRepository.settings } returns flowOf(AppSettings(downloader = DownloaderType.YTDLP))
        coEvery { queueRepository.observeQueue() } returns flowOf(emptyList())
        coEvery { downloadedVideoRepository.findByVideoId(any()) } returns null
        coEvery {
            queueRepository.enqueue(
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
                any(),
            )
        } returns QueueActionResult(true, "ok")

        viewModel =
            MainViewModel(
                queueRepository = queueRepository,
                settingsRepository = settingsRepository,
                downloadedVideoRepository = downloadedVideoRepository,
                downloadStorage = downloadStorage,
                context = context,
            )
    }

    @After
    fun tearDown() {
        unmockkObject(YouTubeOEmbedFetcher)
        unmockkObject(YouTubePlaylistFetcher)
        Dispatchers.resetMain()
    }

    @Suppress("UNCHECKED_CAST")
    private fun injectUiState(transform: (com.nihaltp.sbskip.model.MainUiState) -> com.nihaltp.sbskip.model.MainUiState) {
        val field = MainViewModel::class.java.getDeclaredField("_uiState").apply { isAccessible = true }
        val stateFlow = field.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<com.nihaltp.sbskip.model.MainUiState>
        stateFlow.value = transform(stateFlow.value)
    }

    @Test
    fun `startDownloadAndClean uses yt-dlp enqueue when downloader is YTDLP`() =
        runTest(testDispatcher) {
            injectUiState {
                it.copy(
                    isNewPipeInstalled = false,
                    urlInput = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                )
            }

            viewModel.startDownloadAndClean()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify {
                queueRepository.enqueue(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    DownloadSource.YTDLP,
                )
            }
        }

    @Test
    fun `startDownloadAndClean passes configured audio folder uri to yt-dlp enqueue`() =
        runTest(testDispatcher) {
            val settings =
                AppSettings(
                    downloader = DownloaderType.YTDLP,
                    audioFolderUri = "content://audio/folder",
                    videoFolderUri = "",
                )
            coEvery { settingsRepository.settings } returns flowOf(settings)

            injectUiState {
                it.copy(
                    isNewPipeInstalled = false,
                    convertVideoToAudio = true,
                    urlInput = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                )
            }

            viewModel.startDownloadAndClean()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify {
                queueRepository.enqueue(
                    any(),
                    any(),
                    any(),
                    MediaType.AUDIO,
                    any(),
                    any(),
                    "content://audio/folder",
                    null,
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    DownloadSource.YTDLP,
                )
            }
        }

    @Test
    fun `startDownloadAndClean passes configured video folder uri to yt-dlp enqueue`() =
        runTest(testDispatcher) {
            val settings =
                AppSettings(
                    downloader = DownloaderType.YTDLP,
                    audioFolderUri = "",
                    videoFolderUri = "content://video/folder",
                )
            coEvery { settingsRepository.settings } returns flowOf(settings)

            injectUiState {
                it.copy(
                    isNewPipeInstalled = false,
                    convertVideoToAudio = false,
                    urlInput = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                )
            }

            viewModel.startDownloadAndClean()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify {
                queueRepository.enqueue(
                    any(),
                    any(),
                    any(),
                    MediaType.VIDEO,
                    any(),
                    any(),
                    null,
                    "content://video/folder",
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    DownloadSource.YTDLP,
                )
            }
        }

    @Test
    fun `startDownloadAndClean passes null folder uri to yt-dlp enqueue when unset`() =
        runTest(testDispatcher) {
            val settings = AppSettings(downloader = DownloaderType.YTDLP)
            coEvery { settingsRepository.settings } returns flowOf(settings)

            injectUiState {
                it.copy(
                    isNewPipeInstalled = false,
                    convertVideoToAudio = true,
                    urlInput = "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                )
            }

            viewModel.startDownloadAndClean()
            testDispatcher.scheduler.advanceUntilIdle()

            coVerify {
                queueRepository.enqueue(
                    any(),
                    any(),
                    any(),
                    MediaType.AUDIO,
                    any(),
                    any(),
                    "",
                    null,
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    DownloadSource.YTDLP,
                )
            }
        }

    @Test
    fun `playlist videos are enqueued in playlist order (first to last)`() =
        runTest(testDispatcher) {
            // Mock playlist fetcher to return videos in playlist position order.
            val playlistVideos =
                listOf(
                    PlaylistVideo("video1", "First Video", "thumb1"),
                    PlaylistVideo("video2", "Second Video", "thumb2"),
                    PlaylistVideo("video3", "Third Video", "thumb3"),
                )
            coEvery { YouTubePlaylistFetcher.fetchPlaylistVideos(any()) } returns playlistVideos

            val settings = AppSettings(downloader = DownloaderType.YTDLP)
            coEvery { settingsRepository.settings } returns flowOf(settings)

            // Use a playlist URL (no videoId)
            injectUiState {
                it.copy(
                    isNewPipeInstalled = false,
                    urlInput = "https://www.youtube.com/playlist?list=PLtest123",
                )
            }

            val capturedTitles = mutableListOf<String>()
            val capturedUrls = mutableListOf<String>()
            val capturedMediaTypes = mutableListOf<MediaType>()

            // Stub enqueue to capture arguments
            coEvery {
                queueRepository.enqueue(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } answers {
                capturedTitles.add(arg(1))
                capturedUrls.add(arg(2))
                capturedMediaTypes.add(arg(3))
                QueueActionResult(true, "ok")
            }

            viewModel.startDownloadAndClean()
            testDispatcher.scheduler.advanceUntilIdle()

            // Verify enqueue was called 3 times in correct order: video1, video2, video3
            assertEquals(3, capturedTitles.size)
            assertEquals(3, capturedUrls.size)
            assertEquals(3, capturedMediaTypes.size)

            // First enqueue should be for video1 (first in playlist)
            assertEquals("First Video", capturedTitles[0])
            assertTrue(capturedUrls[0].contains("video1"))

            // Second enqueue should be for video2
            assertEquals("Second Video", capturedTitles[1])
            assertTrue(capturedUrls[1].contains("video2"))

            // Third enqueue should be for video3
            assertEquals("Third Video", capturedTitles[2])
            assertTrue(capturedUrls[2].contains("video3"))

            // All should be VIDEO media type (default)
            capturedMediaTypes.forEach { assertEquals(MediaType.VIDEO, it) }
        }

    @Test
    fun `playlist uses one output folder even if settings change while enqueuing`() =
        runTest(testDispatcher) {
            val settings =
                MutableStateFlow(
                    AppSettings(
                        downloader = DownloaderType.YTDLP,
                        videoFolderUri = "content://video/initial",
                    ),
                )
            coEvery { settingsRepository.settings } returns settings
            coEvery { YouTubePlaylistFetcher.fetchPlaylistVideos(any()) } returns
                listOf(
                    PlaylistVideo("video1", "First Video", "thumb1"),
                    PlaylistVideo("video2", "Second Video", "thumb2"),
                )
            injectUiState {
                it.copy(
                    isNewPipeInstalled = false,
                    urlInput = "https://www.youtube.com/playlist?list=PLtest123",
                )
            }

            val outputFolders = mutableListOf<String?>()
            coEvery {
                queueRepository.enqueue(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            } coAnswers {
                outputFolders.add(arg(7))
                settings.value = settings.value.copy(videoFolderUri = "content://video/changed")
                QueueActionResult(true, "ok")
            }

            viewModel.startDownloadAndClean()
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(
                listOf("content://video/initial", "content://video/initial"),
                outputFolders,
            )
        }
}
