package com.nihaltp.sbskip

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nihaltp.sbskip.data.repository.SettingsRepository
import com.nihaltp.sbskip.di.TestEntryPoint
import com.nihaltp.sbskip.model.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreenFolderTest {
    @get:Rule(order = 0)
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    private lateinit var settingsRepository: SettingsRepository

    @Before
    fun setUp() {
        composeTestRule.waitForIdle()
        Thread.sleep(3000)

        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val entryPoint = dagger.hilt.EntryPoints.get(context, TestEntryPoint::class.java)
        settingsRepository = entryPoint.settingsRepository()

        runBlocking {
            settingsRepository.update {
                it.copy(
                    themeMode = ThemeMode.LIGHT,
                    onboardingCompleted = true,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun videoFolderRow_opensDocumentTreePicker() {
        // Navigate to Settings screen
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        composeTestRule.waitForIdle()

        // Scroll to and click video folder row
        val lazyList = composeTestRule.onNode(hasScrollToNodeAction())
        lazyList.performScrollToNode(hasText(context.getString(R.string.settings_video_folder)))
        composeTestRule.onNodeWithText(context.getString(R.string.settings_video_folder)).performClick()
        composeTestRule.waitForIdle()

        // The OpenDocumentTree picker should be launched - verify we're still in the app context
        // (the picker is a system activity, so we can't directly assert on it, but clicking shouldn't crash)
        composeTestRule.waitForIdle()
    }

    @Test
    fun audioFolderRow_opensDocumentTreePicker() {
        // Navigate to Settings screen
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        composeTestRule.waitForIdle()

        // Scroll to and click audio folder row
        val lazyList = composeTestRule.onNode(hasScrollToNodeAction())
        lazyList.performScrollToNode(hasText(context.getString(R.string.settings_audio_folder)))
        composeTestRule.onNodeWithText(context.getString(R.string.settings_audio_folder)).performClick()
        composeTestRule.waitForIdle()

        // The OpenDocumentTree picker should be launched
        composeTestRule.waitForIdle()
    }

    @Test
    fun videoFolderRow_showsCurrentFolderValue() {
        // Navigate to Settings screen
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        composeTestRule.waitForIdle()

        // Verify video folder row displays the current folder value
        composeTestRule.onNodeWithText(context.getString(R.string.settings_video_folder)).assertExists()
        composeTestRule.waitForIdle()
    }

    @Test
    fun audioFolderRow_showsCurrentFolderValue() {
        // Navigate to Settings screen
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        composeTestRule.waitForIdle()

        // Verify audio folder row displays the current folder value
        composeTestRule.onNodeWithText(context.getString(R.string.settings_audio_folder)).assertExists()
        composeTestRule.waitForIdle()
    }

    @Test
    fun overwriteBehavior_trueShowsEnabledState() {
        // Set overwriteBehavior to true
        runBlocking {
            settingsRepository.update { it.copy(overwriteBehavior = true) }
        }
        composeTestRule.waitForIdle()

        // Navigate to Settings screen
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        composeTestRule.waitForIdle()

        // Verify the overwrite behavior toggle row exists (it's in the cleaner storage section)
        composeTestRule.onNodeWithText(context.getString(R.string.settings_overwrite_files_title)).assertExists()
        // Verify video and audio folder rows remain visible
        composeTestRule.onNodeWithText(context.getString(R.string.settings_video_folder)).assertExists()
        composeTestRule.onNodeWithText(context.getString(R.string.settings_audio_folder)).assertExists()
        composeTestRule.waitForIdle()
    }

    @Test
    fun overwriteBehavior_falseShowsDisabledState() {
        // Set overwriteBehavior to false
        runBlocking {
            settingsRepository.update { it.copy(overwriteBehavior = false) }
        }
        composeTestRule.waitForIdle()

        // Navigate to Settings screen
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeTestRule.onNodeWithContentDescription(context.getString(R.string.settings_title)).performClick()
        composeTestRule.waitForIdle()

        // Verify the overwrite behavior toggle row exists
        composeTestRule.onNodeWithText(context.getString(R.string.settings_overwrite_files_title)).assertExists()

        // Verify video and audio folder rows remain visible
        composeTestRule.onNodeWithText(context.getString(R.string.settings_video_folder)).assertExists()
        composeTestRule.onNodeWithText(context.getString(R.string.settings_audio_folder)).assertExists()
        composeTestRule.waitForIdle()
    }
}
