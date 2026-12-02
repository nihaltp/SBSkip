package com.nihaltp.sbskip.util.fetcher

import android.util.Log
import com.nihaltp.sbskip.model.PlaylistVideo
import com.nihaltp.sbskip.util.Constants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

private fun getPrimitive(element: JsonElement?): JsonPrimitive? = element as? JsonPrimitive

object YouTubePlaylistFetcher {
    private val httpClient = OkHttpClient()
    private val jsonParser = Json { ignoreUnknownKeys = true }

    /**
     * Fetches the HTML of a YouTube playlist and extracts the list of videos with their positions.
     * Parses ytInitialData JSON for reliable ordering.
     */
    suspend fun fetchPlaylistVideos(playlistId: String): List<PlaylistVideo> =
        withContext(Dispatchers.IO) {
            val url = "https://www.youtube.com/playlist?list=$playlistId"
            val request =
                Request.Builder()
                    .url(url)
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/114.0.0.0 Safari/537.36",
                    )
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Failed to fetch playlist: ${response.code}")
                }
                val html = response.body?.string() ?: throw IOException("Empty response body")
                parsePlaylistHtml(html)
            }
        }

    internal fun parsePlaylistHtml(html: String): List<PlaylistVideo> {
        // Find ytInitialData
        val initialDataMatch =
            Regex("var ytInitialData = (\\{.*?\\});</script>", RegexOption.DOT_MATCHES_ALL).find(html)
                ?: Regex("window\\[\"ytInitialData\"\\] = (\\{.*?\\});", RegexOption.DOT_MATCHES_ALL).find(html)
                ?: return emptyList()

        val jsonString = initialDataMatch.groupValues[1]

        return try {
            val root = jsonParser.parseToJsonElement(jsonString).getObject()!!
            extractVideosFromJson(root).ifEmpty {
                fallbackRegexParse(jsonString)
            }
        } catch (e: Exception) {
            Log.e("YouTubePlaylistFetcher", "Failed to parse ytInitialData JSON, falling back to regex", e)
            // Fallback to regex parsing if JSON parsing fails
            fallbackRegexParse(jsonString)
        }
    }

    /**
     * Extracts videos from the parsed ytInitialData JSON structure.
     * Navigates the YouTube JSON to find playlist videos with their indices.
     */
    private fun extractVideosFromJson(root: JsonObject): List<PlaylistVideo> {
        val videos = mutableListOf<PlaylistVideo>()

        // Navigate to contents.twoColumnBrowseResultsRenderer.tabs[].tabRenderer.content
        val contents = root["contents"]?.getObject()
        val twoColumn = contents?.get("twoColumnBrowseResultsRenderer")?.getObject()
        val tabs = twoColumn?.get("tabs")?.getArray() ?: return extractFromLockupViewModel(root)

        for (tab in tabs) {
            val tabObj = tab.getObject() ?: continue
            val tabRenderer = tabObj.get("tabRenderer")?.getObject() ?: continue
            val content = tabRenderer.get("content")?.getObject() ?: continue
            val sectionList = content.get("sectionListRenderer")?.getObject() ?: continue
            val sectionContents = sectionList.get("contents")?.getArray() ?: continue

            for (section in sectionContents) {
                val sectionObj = section.getObject() ?: continue
                val itemSection = sectionObj.get("itemSectionRenderer")?.getObject() ?: continue
                val sectionItems = itemSection.get("contents")?.getArray() ?: continue

                // Check for playlistVideoListRenderer (older format)
                for (item in sectionItems) {
                    val itemObj = item.getObject() ?: continue
                    val playlistVideoList = itemObj.get("playlistVideoListRenderer")?.getObject()
                    if (playlistVideoList != null) {
                        val videoContents = playlistVideoList.get("contents")?.getArray() ?: continue

                        // Each item in contents is a playlistVideoRenderer with its index
                        for ((index, videoItem) in videoContents.withIndex()) {
                            val videoRenderer =
                                videoItem.getObject()
                                    ?.get("playlistVideoRenderer")?.getObject() ?: continue

                            extractVideoFromRenderer(videoRenderer, index, videos)
                        }
                    }
                }

                // Also check for lockupViewModel directly in section items (newer format)
                // This happens when videos are at the top level of itemSectionRenderer.contents
                var lockupIndex = 0
                for (item in sectionItems) {
                    val itemObj = item.getObject() ?: continue
                    val lockupViewModel = itemObj.get("lockupViewModel")?.getObject()
                    if (lockupViewModel != null) {
                        extractVideoFromLockupViewModel(lockupViewModel, lockupIndex, videos)
                        lockupIndex++
                    }
                }
            }
        }

        // If we found videos with positions, sort by position and return
        if (videos.isNotEmpty()) {
            return videos.sortedBy { it.position }
        }

        // Fallback: try lockupViewModel format (newer UI) - full traversal
        return extractFromLockupViewModel(root)
    }

    private fun extractVideoFromLockupViewModel(
        lockupViewModel: JsonObject,
        index: Int,
        videos: MutableList<PlaylistVideo>,
    ) {
        val contentId = getPrimitive(lockupViewModel.get("contentId"))?.content ?: return

        // Try multiple possible title locations
        var titleText: String? = null

        // 1. Check metadata.lockupMetadataViewModel.title.content (newer format)
        val metadata = lockupViewModel.get("metadata")?.getObject()
        if (metadata != null) {
            val lockupMetadata = metadata.get("lockupMetadataViewModel")?.getObject()
            if (lockupMetadata != null) {
                val titleObj = lockupMetadata.get("title")?.getObject()
                titleText = getPrimitive(titleObj?.get("content"))?.content
            }
        }

        // 2. Check metadata.title.content (alternative)
        if (titleText == null) {
            val titleObj = metadata?.get("title")?.getObject()
            titleText = getPrimitive(titleObj?.get("content"))?.content
        }

        // 3. Check top-level title.content (older format)
        if (titleText == null) {
            val titleObj = lockupViewModel.get("title")?.getObject()
            titleText = getPrimitive(titleObj?.get("content"))?.content
        }

        if (titleText == null) return

        if (videos.none { it.videoId == contentId }) {
            videos.add(PlaylistVideo(contentId, titleText, Constants.buildYouTubeThumbnailUrl(contentId), position = index))
        }
    }

    private fun JsonElement?.getObject(): JsonObject? = this as? JsonObject

    private fun JsonElement?.getArray(): JsonArray? = this as? JsonArray

    private fun extractVideoFromRenderer(
        renderer: JsonObject,
        index: Int,
        videos: MutableList<PlaylistVideo>,
    ) {
        val videoId = getPrimitive(renderer.get("videoId"))?.content ?: return
        val titleObj = renderer.get("title")?.getObject() ?: return
        val runs = titleObj.get("runs")?.getArray() ?: return
        val titleText = getPrimitive(runs.firstOrNull()?.getObject()?.get("text"))?.content ?: return
        val thumbnailUrl = Constants.buildYouTubeThumbnailUrl(videoId)

        if (videos.none { it.videoId == videoId }) {
            videos.add(PlaylistVideo(videoId, titleText, thumbnailUrl, position = index))
        }
    }

    /**
     * Fallback for newer YouTube UI format (lockupViewModel).
     * Tries to extract videos from the lockupViewModel structure.
     */
    private fun extractFromLockupViewModel(root: JsonObject): List<PlaylistVideo> {
        val videos = mutableListOf<PlaylistVideo>()
        var lockupIndex = 0

        fun traverse(element: JsonElement) {
            when (element) {
                is JsonArray -> element.forEach(::traverse)
                is JsonObject -> {
                    for (entry in element) {
                        val value = entry.value
                        if (entry.key == "lockupViewModel" && value is JsonObject) {
                            val contentId = getPrimitive(value.get("contentId"))?.content ?: continue
                            val titleObj = value.get("title")?.getObject() ?: continue
                            val title = getPrimitive(titleObj.get("content"))?.content ?: continue

                            if (videos.none { it.videoId == contentId }) {
                                videos.add(
                                    PlaylistVideo(
                                        contentId,
                                        title,
                                        Constants.buildYouTubeThumbnailUrl(contentId),
                                        position = lockupIndex++,
                                    ),
                                )
                            }
                        } else {
                            traverse(value)
                        }
                    }
                }
                else -> Unit
            }
        }

        traverse(root)
        return if (videos.isNotEmpty()) videos.sortedBy { it.position } else emptyList()
    }

    /**
     * Legacy regex-based parsing as fallback when JSON parsing fails.
     * Does not provide position information.
     */
    private fun fallbackRegexParse(jsonString: String): List<PlaylistVideo> {
        val videos = mutableListOf<PlaylistVideo>()

        // Use regex to find all playlistVideoRenderer objects (older UI)
        val rendererPattern = Regex("\"playlistVideoRenderer\":\\{(.*?)\"isPlayable\"", RegexOption.DOT_MATCHES_ALL)
        val matches = rendererPattern.findAll(jsonString)

        for (match in matches) {
            val content = match.groupValues[1]

            val videoIdMatch = Regex("\"videoId\":\"([^\"]+)\"").find(content)
            val titleMatch = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"(.*?)\"\\}\\]\\}", RegexOption.DOT_MATCHES_ALL).find(content)

            if (videoIdMatch != null && titleMatch != null) {
                val videoId = videoIdMatch.groupValues[1]
                val title = titleMatch.groupValues[1].replace("\\u0026", "&").replace("\\\"", "\"")
                val thumbnailUrl = Constants.buildYouTubeThumbnailUrl(videoId)

                if (videos.none { it.videoId == videoId }) {
                    videos.add(PlaylistVideo(videoId, title, thumbnailUrl))
                }
            }
        }

        // Try lockupViewModel format (newer UI)
        val lockupPattern = Regex("\"lockupViewModel\":\\{(.*?)\"contentType\"", RegexOption.DOT_MATCHES_ALL)
        val lockupMatches = lockupPattern.findAll(jsonString)

        for (match in lockupMatches) {
            val content = match.groupValues[1]
            val videoIdMatch = Regex("\"contentId\":\"([^\"]+)\"").find(content)
            val titleMatch = Regex("\"title\":\\{\"content\":\"(.*?)\"\\}", RegexOption.DOT_MATCHES_ALL).find(content)

            if (videoIdMatch != null && titleMatch != null) {
                val videoId = videoIdMatch.groupValues[1]
                val title = titleMatch.groupValues[1].replace("\\u0026", "&").replace("\\\"", "\"")
                val thumbnailUrl = Constants.buildYouTubeThumbnailUrl(videoId)

                if (videos.none { it.videoId == videoId }) {
                    videos.add(PlaylistVideo(videoId, title, thumbnailUrl))
                }
            }
        }

        return videos
    }
}
