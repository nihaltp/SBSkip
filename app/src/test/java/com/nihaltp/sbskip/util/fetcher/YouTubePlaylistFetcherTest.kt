package com.nihaltp.sbskip.util.fetcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubePlaylistFetcherTest {
    @Test
    fun parsePlaylistHtml_extractsVideosCorrectly() {
        // Simple mock of ytInitialData containing playlistVideoRenderer
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                {"playlistVideoRenderer":{"videoId":"video123","title":{"runs":[{"text":"First Video Title"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video456","title":{"runs":[{"text":"Second Video & Title"}]},"isPlayable":true}}
            ]}}]}}]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(2, videos.size)
        assertEquals("video123", videos[0].videoId)
        assertEquals("First Video Title", videos[0].title)

        assertEquals("video456", videos[1].videoId)
        // Check if the unicode/html escaped chars are at least parsed (ampersands, etc, but our regex just replaces \u0026, though we might need html decode in the future).
    }

    @Test
    fun parsePlaylistHtml_handlesEmptyData() {
        val mockHtml = """<html><body>No scripts here</body></html>"""
        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)
        assertTrue(videos.isEmpty())
    }

    @Test
    fun parsePlaylistHtml_returnsVideosInPlaylistOrder() {
        // Mock HTML with 5 videos in playlist order (index 0 = first in playlist)
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                {"playlistVideoRenderer":{"videoId":"video1","title":{"runs":[{"text":"Video One"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video2","title":{"runs":[{"text":"Video Two"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video3","title":{"runs":[{"text":"Video Three"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video4","title":{"runs":[{"text":"Video Four"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video5","title":{"runs":[{"text":"Video Five"}]},"isPlayable":true}}
            ]}}]}}]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(5, videos.size)
        // Verify order matches playlist order (position 0, 1, 2, 3, 4)
        assertEquals("video1", videos[0].videoId)
        assertEquals(0, videos[0].position)
        assertEquals("Video One", videos[0].title)

        assertEquals("video2", videos[1].videoId)
        assertEquals(1, videos[1].position)
        assertEquals("Video Two", videos[1].title)

        assertEquals("video3", videos[2].videoId)
        assertEquals(2, videos[2].position)

        assertEquals("video4", videos[3].videoId)
        assertEquals(3, videos[3].position)

        assertEquals("video5", videos[4].videoId)
        assertEquals(4, videos[4].position)
    }

    @Test
    fun parsePlaylistHtml_keepsOrderAcrossRendererLists() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                    {"playlistVideoRenderer":{"videoId":"sectionOneA","title":{"runs":[{"text":"Section One A"}]},"isPlayable":true}},
                    {"playlistVideoRenderer":{"videoId":"sectionOneB","title":{"runs":[{"text":"Section One B"}]},"isPlayable":true}}
                ]}}]}},
                {"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                    {"playlistVideoRenderer":{"videoId":"sectionTwoA","title":{"runs":[{"text":"Section Two A"}]},"isPlayable":true}},
                    {"playlistVideoRenderer":{"videoId":"sectionTwoB","title":{"runs":[{"text":"Section Two B"}]},"isPlayable":true}}
                ]}}]}}
            ]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(
            listOf("sectionOneA", "sectionOneB", "sectionTwoA", "sectionTwoB"),
            videos.map { it.videoId },
        )
        assertEquals(listOf(0, 1, 2, 3), videos.map { it.position })
    }

    @Test
    fun parsePlaylistHtml_keepsLockupOrderAcrossSections() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
                {"itemSectionRenderer":{"contents":[
                    {"lockupViewModel":{"contentId":"lockupOneA","title":{"content":"Lockup One A"}}},
                    {"lockupViewModel":{"contentId":"lockupOneB","title":{"content":"Lockup One B"}}}
                ]}},
                {"itemSectionRenderer":{"contents":[
                    {"lockupViewModel":{"contentId":"lockupTwoA","title":{"content":"Lockup Two A"}}},
                    {"lockupViewModel":{"contentId":"lockupTwoB","title":{"content":"Lockup Two B"}}}
                ]}}
            ]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(
            listOf("lockupOneA", "lockupOneB", "lockupTwoA", "lockupTwoB"),
            videos.map { it.videoId },
        )
        assertEquals(listOf(0, 1, 2, 3), videos.map { it.position })
    }

    @Test
    fun parsePlaylistHtml_duplicateVideosOnlyIncludedOnce() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                {"playlistVideoRenderer":{"videoId":"video1","title":{"runs":[{"text":"Video One"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video1","title":{"runs":[{"text":"Video One Duplicate"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"video2","title":{"runs":[{"text":"Video Two"}]},"isPlayable":true}}
            ]}}]}}]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        // Should only have 2 unique videos
        assertEquals(2, videos.size)
        assertEquals("video1", videos[0].videoId)
        assertEquals("Video One", videos[0].title) // First occurrence kept
        assertEquals("video2", videos[1].videoId)
    }

    @Test
    fun parsePlaylistHtml_windowYtInitialDataFormat() {
        // Test the alternative window["ytInitialData"] format
        val mockHtml =
            """
            <script>window["ytInitialData"] = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                {"playlistVideoRenderer":{"videoId":"windowVideo1","title":{"runs":[{"text":"Window Video 1"}]},"isPlayable":true}},
                {"playlistVideoRenderer":{"videoId":"windowVideo2","title":{"runs":[{"text":"Window Video 2"}]},"isPlayable":true}}
            ]}}]}}]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(2, videos.size)
        assertEquals("windowVideo1", videos[0].videoId)
        assertEquals(0, videos[0].position)
        assertEquals("windowVideo2", videos[1].videoId)
        assertEquals(1, videos[1].position)
    }

    @Test
    fun parsePlaylistHtml_findsWrappedLockupsNestedInArrays() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[
                {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"nestedVideo1","title":{"content":"Nested Video One"}}}}},
                {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"nestedVideo2","title":{"content":"Nested Video Two"}}}}}
            ]}}]}}]}}}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(2, videos.size)
        assertEquals("nestedVideo1", videos[0].videoId)
        assertEquals("Nested Video One", videos[0].title)
        assertEquals("nestedVideo2", videos[1].videoId)
        assertEquals("Nested Video Two", videos[1].title)
    }

    @Test
    fun parsePlaylistHtml_fallsBackToLockupsWhenTabsAreMissing() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"singleColumnBrowseResultsRenderer":{"contents":[
                {"playlistVideoListRenderer":{"contents":[{"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"fallbackVideo","title":{"content":"Fallback Video"}}}}}]}},
                {"relatedVideosRenderer":{"contents":[{"lockupViewModel":{"contentId":"unrelatedVideo","title":{"content":"Not In Playlist"}}}]}}
            ]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(1, videos.size)
        assertEquals("fallbackVideo", videos[0].videoId)
        assertEquals("Fallback Video", videos[0].title)
    }

    @Test
    fun parsePlaylistHtml_readsMetadataTitleFromFallbackLockup() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"singleColumnBrowseResultsRenderer":{"contents":[{"playlistVideoListRenderer":{"contents":[{"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"metadataVideo","metadata":{"lockupMetadataViewModel":{"title":{"content":"Metadata Title"}}}}}}}]}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(1, videos.size)
        assertEquals("metadataVideo", videos[0].videoId)
        assertEquals("Metadata Title", videos[0].title)
    }

    @Test
    fun parsePlaylistHtml_fallsBackToRegexWhenTabsAndLockupsAreMissing() {
        val mockHtml =
            """
            <script>var ytInitialData = {"contents":{"singleColumnBrowseResultsRenderer":{"contents":[{"playlistVideoRenderer":{"videoId":"regexVideo","title":{"runs":[{"text":"Regex Video"}]},"isPlayable":true}}]}}};</script>
            """.trimIndent()

        val videos = YouTubePlaylistFetcher.parsePlaylistHtml(mockHtml)

        assertEquals(1, videos.size)
        assertEquals("regexVideo", videos[0].videoId)
        assertEquals("Regex Video", videos[0].title)
    }
}
