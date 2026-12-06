package com.nihaltp.sbskip.workers.helpers

import android.content.Context
import android.media.MediaMetadataRetriever
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import com.nihaltp.sbskip.BuildConfig
import com.nihaltp.sbskip.model.DownloadSource
import com.nihaltp.sbskip.model.ProcessingContext
import com.nihaltp.sbskip.processing.FFmpegLock
import com.nihaltp.sbskip.util.AppLogger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.withLock
import java.io.File
import javax.inject.Inject

open class MediaTagger
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val coverArtManager: CoverArtManager,
        private val ffmpegLock: FFmpegLock,
    ) {
        open suspend fun applyMetadata(
            inputFile: File,
            processingContext: ProcessingContext,
        ): File {
            if (!inputFile.exists()) return inputFile

            val videoId = processingContext.videoId ?: return inputFile
            val youtubeUrl = processingContext.queueItem.url
            val youtubeTitle =
                processingContext.oembedTitle
                    ?: processingContext.queueItem.title.ifBlank {
                        processingContext.localMetadata.title
                    }
            val authorName = processingContext.authorName
            val authorUrl = processingContext.authorUrl
            val thumbnailUrl = processingContext.thumbnailUrl
            val categories = resolveCategoriesForMetadata(processingContext)
            val sbSkipSegments = processingContext.sbSkipSegments

            val extension = inputFile.extension.lowercase()
            val isYtDlp = processingContext.queueItem.downloadSource == DownloadSource.YTDLP
            val isMovFamily = extension in setOf("mp4", "m4a", "m4v", "mov")
            val isYtDlpMatroska = isYtDlp && extension in setOf("mkv", "webm")
            if (!isMovFamily && extension != "mp3" && !isYtDlpMatroska) {
                return inputFile
            }

            val taggedOutput = File(inputFile.parentFile, "${inputFile.nameWithoutExtension}_tagged.${inputFile.extension}")

            val isAudio = extension in setOf("m4a", "mp3")
            var thumbFile: File? = null
            if (isAudio && !coverArtManager.audioHasCoverImage(inputFile)) {
                val artworkUrlToDownload =
                    processingContext.musicMetadata?.artworkUrl?.takeIf { it.isNotBlank() }
                        ?: thumbnailUrl?.takeIf { it.isNotBlank() }
                if (artworkUrlToDownload != null) {
                    AppLogger.worker("Audio cover image is missing; downloading cover art: $artworkUrlToDownload")
                    val cacheDir = inputFile.parentFile ?: context.cacheDir
                    thumbFile = coverArtManager.downloadThumbnail(artworkUrlToDownload, cacheDir)

                    if (thumbFile == null && processingContext.musicMetadata?.artworkUrl != null) {
                        val fallbackThumbUrl = thumbnailUrl?.takeIf { it.isNotBlank() }
                        if (fallbackThumbUrl != null) {
                            AppLogger.worker("Artwork download failed, falling back to thumbnail: $fallbackThumbUrl")
                            thumbFile = coverArtManager.downloadThumbnail(fallbackThumbUrl, cacheDir)
                        }
                    }
                }
            }

            val existingMetadata = getExistingMetadata(inputFile)
            val metadataArgs = mutableListOf<String>()

            // Priority: Existing reliable metadata -> MusicMetadata -> YouTube basic metadata -> Filename
            val finalTitle =
                existingMetadata.title
                    ?: processingContext.musicMetadata?.title
                    ?: youtubeTitle

            val extractedArtists = com.nihaltp.sbskip.util.parser.YouTubeTitleParser.extractArtistsFromTitle(youtubeTitle, authorName)
            val finalArtistList = mutableSetOf<String>()
            existingMetadata.artist?.let { finalArtistList.addAll(it.split(",").map { a -> a.trim() }.filter { a -> a.isNotBlank() }) }
            processingContext.musicMetadata?.artists?.let { finalArtistList.addAll(it) }
            finalArtistList.addAll(extractedArtists)

            val finalArtist = finalArtistList.filter { it.isNotBlank() }.joinToString(", ")

            val finalAlbum = existingMetadata.album ?: processingContext.musicMetadata?.album
            val finalYear = normalizeDateTag(existingMetadata.year) ?: processingContext.musicMetadata?.year?.toString()
            val finalGenre = existingMetadata.genre ?: processingContext.musicMetadata?.genre

            if (finalTitle.isNotBlank()) {
                metadataArgs.add("-metadata title=\"${escapeForFfmpeg(finalTitle)}\"")
            }

            if (!finalArtist.isNullOrBlank()) {
                if (isAudio) {
                    metadataArgs.add("-metadata artist=\"${escapeForFfmpeg(finalArtist)}\"")
                } else {
                    metadataArgs.add("-metadata author=\"${escapeForFfmpeg(finalArtist)}\"")
                }
            }

            if (!finalAlbum.isNullOrBlank()) {
                metadataArgs.add("-metadata album=\"${escapeForFfmpeg(finalAlbum)}\"")
            }

            if (!finalYear.isNullOrBlank()) {
                metadataArgs.add("-metadata date=\"${escapeForFfmpeg(finalYear)}\"")
            }

            if (!finalGenre.isNullOrBlank()) {
                metadataArgs.add("-metadata genre=\"${escapeForFfmpeg(finalGenre)}\"")
            }

            if (!authorUrl.isNullOrBlank()) {
                metadataArgs.add("-metadata SBSKIP_AUTHOR_URL=\"${escapeForFfmpeg(authorUrl)}\"")
            }

            if (!thumbnailUrl.isNullOrBlank()) {
                metadataArgs.add("-metadata SBSKIP_THUMBNAIL_URL=\"${escapeForFfmpeg(thumbnailUrl)}\"")
            }

            if (authorName?.isNotEmpty() == true) {
                metadataArgs.add("-metadata SBSKIP_AUTHOR_NAME=\"${escapeForFfmpeg(authorName)}\"")
            }

            metadataArgs.add("-metadata SBSKIP_SEGMENTS=\"${escapeForFfmpeg(sbSkipSegments)}\"")
            metadataArgs.add("-metadata SBSKIP_VERSION=\"${escapeForFfmpeg(BuildConfig.VERSION_NAME)}\"")
            metadataArgs.add("-metadata SBSKIP_PROCESSED=\"true\"")
            metadataArgs.add("-metadata SBSKIP_PROCESSED_AT=\"${System.currentTimeMillis()}\"")
            metadataArgs.add("-metadata SBSKIP_YOUTUBE_VIDEO_URL=\"${escapeForFfmpeg(youtubeUrl)}\"")
            metadataArgs.add("-metadata SBSKIP_YOUTUBE_VIDEO_ID=\"${escapeForFfmpeg(videoId)}\"")
            metadataArgs.add("-metadata SBSKIP_YOUTUBE_TITLE=\"${escapeForFfmpeg(youtubeTitle)}\"")

            if (categories.isNotEmpty()) {
                val removedCategories = categories.joinToString(",")
                metadataArgs.add("-metadata SBSKIP_REMOVED_CATEGORIES=\"${escapeForFfmpeg(removedCategories)}\"")
            }

            val metadataArgsStr = metadataArgs.joinToString(" ")
            val metadataArgsPart = if (metadataArgsStr.isNotEmpty()) " $metadataArgsStr" else ""

            val command =
                if (thumbFile != null && thumbFile.exists()) {
                    if (extension == "mp3") {
                        "-y -i \"${inputFile.absolutePath}\" -i \"${thumbFile.absolutePath}\" " +
                            "-map 0 -map 1 -c copy -id3v2_version 3$metadataArgsPart " +
                            "-metadata:s:v title=\"Album cover\" -metadata:s:v comment=\"Cover (front)\" \"${taggedOutput.absolutePath}\""
                    } else { // m4a
                        "-y -i \"${inputFile.absolutePath}\" -i \"${thumbFile.absolutePath}\" " +
                            "-map 0 -map 1 -c copy -disposition:v:0 attached_pic$metadataArgsPart " +
                            "-movflags +use_metadata_tags \"${taggedOutput.absolutePath}\""
                    }
                } else {
                    val movflagsArg = if (isMovFamily) "-movflags +use_metadata_tags" else ""
                    // Preserve thumbnails and other streams already embedded by yt-dlp.
                    val mapArg =
                        when {
                            isYtDlp && isAudio -> " -map 0:a"
                            isYtDlp -> " -map 0"
                            else -> ""
                        }
                    "-y -i \"${inputFile.absolutePath}\"$mapArg$metadataArgsPart $movflagsArg " +
                        "-codec copy \"${taggedOutput.absolutePath}\""
                }

            val session =
                try {
                    ffmpegLock.mutex.withLock {
                        FFmpegKit.execute(command)
                    }
                } finally {
                    thumbFile?.let { if (it.exists()) it.delete() }
                }
            val returnCode = session.returnCode

            return if (ReturnCode.isSuccess(returnCode) && taggedOutput.exists()) {
                inputFile.delete()
                taggedOutput
            } else {
                AppLogger.worker("Metadata tagging skipped or failed for ${inputFile.name}: ${session.allLogsAsString}")
                taggedOutput.delete()
                inputFile
            }
        }

        private data class ExistingMetadata(
            val title: String?,
            val artist: String?,
            val album: String?,
            val year: String?,
            val genre: String?,
        )

        private fun getExistingMetadata(file: File): ExistingMetadata {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(file.absolutePath)
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                val author = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_AUTHOR)
                val authorName = artist?.takeIf { it.isNotBlank() } ?: author?.takeIf { it.isNotBlank() }
                val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.takeIf { it.isNotBlank() }
                val year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)?.takeIf { it.isNotBlank() }
                val genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)?.takeIf { it.isNotBlank() }

                ExistingMetadata(title, authorName, album, year, genre)
            } catch (e: Exception) {
                AppLogger.error("MediaTagger", e, "Failed to read metadata for ${file.name}")
                ExistingMetadata(null, null, null, null, null)
            } finally {
                try {
                    retriever.release()
                } catch (ignored: Exception) {
                }
            }
        }

        private fun escapeForFfmpeg(value: String): String {
            return value.replace("\\", "\\\\").replace("\"", "\\\"")
        }

        private fun normalizeDateTag(value: String?): String? {
            return value?.let {
                when {
                    it.length == 8 && it.all { it.isDigit() } -> "${it.substring(0, 4)}-${it.substring(4, 6)}-${it.substring(6, 8)}"
                    it.length == 4 && it.all { it.isDigit() } -> it
                    else -> it
                }
            }
        }

        internal fun resolveCategoriesForMetadata(processingContext: ProcessingContext): List<String> {
            val detectedCategories = processingContext.segments?.map { it.category }?.toSet() ?: emptySet()
            return detectedCategories.intersect(processingContext.categories).map { it.name }
        }
    }
