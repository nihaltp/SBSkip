package com.nihaltp.sbskip.data.repository

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nihaltp.sbskip.model.DownloadFolderDefaults
import com.nihaltp.sbskip.model.DownloaderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DataStoreSettingsRepositoryTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var repository: DataStoreSettingsRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = RuntimeEnvironment.getApplication()
        repository = DataStoreSettingsRepository(context)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private suspend fun setLegacyFolders(
        videoFolder: String = "Movies/SB Skip",
        audioFolder: String = "Music/SB Skip",
    ) {
        // Use the internal context.dataStore extension property
        context.dataStore.edit { prefs ->
            prefs[stringPreferencesKey("video_folder")] = videoFolder
            prefs[stringPreferencesKey("audio_folder")] = audioFolder
        }
    }

    @Test
    fun `legacy video folder path is converted to new default`() =
        runTest(testDispatcher) {
            // Given: a DataStore with legacy video folder path persisted
            setLegacyFolders(
                videoFolder = "Movies/SB Skip",
                audioFolder = DownloadFolderDefaults.AUDIO_FOLDER,
            )

            // When: reading settings
            val settings = repository.settings.first()

            // Then: video folder should be converted to new default
            assertEquals(DownloadFolderDefaults.VIDEO_FOLDER, settings.videoFolder)
            // Audio folder should remain unchanged (already new default)
            assertEquals(DownloadFolderDefaults.AUDIO_FOLDER, settings.audioFolder)
        }

    @Test
    fun `legacy audio folder path is converted to new default`() =
        runTest(testDispatcher) {
            // Given: a DataStore with legacy audio folder path persisted
            setLegacyFolders(
                videoFolder = DownloadFolderDefaults.VIDEO_FOLDER,
                audioFolder = "Music/SB Skip",
            )

            // When: reading settings
            val settings = repository.settings.first()

            // Then: audio folder should be converted to new default
            assertEquals(DownloadFolderDefaults.AUDIO_FOLDER, settings.audioFolder)
            // Video folder should remain unchanged (already new default)
            assertEquals(DownloadFolderDefaults.VIDEO_FOLDER, settings.videoFolder)
        }

    @Test
    fun `legacy both folder paths are converted to new defaults`() =
        runTest(testDispatcher) {
            // Given: a DataStore with both legacy folder paths persisted
            setLegacyFolders(
                videoFolder = "Movies/SB Skip",
                audioFolder = "Music/SB Skip",
            )

            // When: reading settings
            val settings = repository.settings.first()

            // Then: both folders should be converted to new defaults
            assertEquals(DownloadFolderDefaults.VIDEO_FOLDER, settings.videoFolder)
            assertEquals(DownloadFolderDefaults.AUDIO_FOLDER, settings.audioFolder)
        }

    @Test
    fun `custom folder paths are preserved and not converted`() =
        runTest(testDispatcher) {
            // Given: a DataStore with custom folder paths (not legacy defaults)
            setLegacyFolders(
                videoFolder = "Download/MyCustomVideo/",
                audioFolder = "Download/MyCustomAudio/",
            )

            // When: reading settings
            val settings = repository.settings.first()

            // Then: custom paths should be preserved
            assertEquals("Download/MyCustomVideo/", settings.videoFolder)
            assertEquals("Download/MyCustomAudio/", settings.audioFolder)
        }

    @Test
    fun `update converts legacy paths when reading current settings`() =
        runTest(testDispatcher) {
            // Given: a DataStore with legacy video folder path
            setLegacyFolders(
                videoFolder = "Movies/SB Skip",
                audioFolder = DownloadFolderDefaults.AUDIO_FOLDER,
            )

            // When: updating settings (reads current, transforms, writes back)
            repository.update { it.copy(downloader = DownloaderType.YTDLP) }

            // Then: the stored value should now be the new default
            val settings = repository.settings.first()
            assertEquals(DownloadFolderDefaults.VIDEO_FOLDER, settings.videoFolder)
        }
}
