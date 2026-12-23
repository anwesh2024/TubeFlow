package com.tubeflow.app.fast

import com.tubeflow.app.download.FormatPreset
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream

data class FastMediaPlan(
    val title: String,
    val channel: String,
    val thumbnail: String,
    val durationSec: Long,
    val maxHeight: Int,
    val availableHeights: List<Int>,
    val videoUrl: String?,
    val videoExt: String,
    val audioUrl: String?,
    val audioExt: String,
    val needsMux: Boolean,
    val isAudioOnly: Boolean
)

/**
 * Native Kotlin/Java YouTube extractor powered by NewPipeExtractor.
 * Starts extracting in ~1-2 seconds without spinning up Python or QuickJS.
 */
object FastYouTubeExtractor {

    @Volatile
    private var initialized = false

    @Synchronized
    fun ensureInitialized() {
        if (initialized) return
        NewPipe.init(
            NewPipeDownloader(),
            Localization.DEFAULT,
            ContentCountry.DEFAULT
        )
        initialized = true
    }

    fun extract(url: String, preset: FormatPreset): FastMediaPlan {
        ensureInitialized()
        val info = StreamInfo.getInfo(ServiceList.YouTube, url.trim())

        val title = info.name.orEmpty().ifBlank { "YouTube Video" }
        val channel = info.uploaderName.orEmpty()
        val thumbnail = info.thumbnails.maxByOrNull { it.width }?.url.orEmpty()
        val duration = info.duration

        val progressiveVideos = info.videoStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.content.isNotBlank()
        }
        val videoOnly = info.videoOnlyStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.content.isNotBlank()
        }
        val audios = info.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.content.isNotBlank()
        }

        val allHeights = (progressiveVideos + videoOnly)
            .mapNotNull { it.height.takeIf { h -> h > 0 } }
            .distinct()
            .sortedDescending()

        val maxHeight = allHeights.firstOrNull() ?: 1080

        if (preset.isAudio) {
            val bestAudio = pickBestAudio(audios, preferM4a = false)
                ?: throw IllegalStateException("No audio stream found")
            return FastMediaPlan(
                title = title,
                channel = channel,
                thumbnail = thumbnail,
                durationSec = duration,
                maxHeight = maxHeight,
                availableHeights = allHeights,
                videoUrl = null,
                videoExt = "",
                audioUrl = bestAudio.content,
                audioExt = bestAudio.format?.suffix ?: "m4a",
                needsMux = false,
                isAudioOnly = true
            )
        }

        val targetH = preset.maxHeight

        // Prefer progressive MP4 if it already hits requested quality (fastest: zero muxing needed!)
        val exactProg = progressiveVideos
            .filter { it.format == MediaFormat.MPEG_4 && it.height in 1..targetH }
            .maxByOrNull { it.height }

        if (exactProg != null && exactProg.height >= targetH) {
            return FastMediaPlan(
                title = title,
                channel = channel,
                thumbnail = thumbnail,
                durationSec = duration,
                maxHeight = maxHeight,
                availableHeights = allHeights,
                videoUrl = exactProg.content,
                videoExt = "mp4",
                audioUrl = null,
                audioExt = "",
                needsMux = false,
                isAudioOnly = false
            )
        }

        // Otherwise pick highest video-only stream <= targetH (supports 4K, 2K, 1080p, 720p!)
        val mp4VideoOnly = videoOnly
            .filter { it.format == MediaFormat.MPEG_4 && it.height in 1..targetH }
            .maxByOrNull { it.height }
        val anyVideoOnly = videoOnly
            .filter { it.height in 1..targetH }
            .maxByOrNull { it.height }

        val chosenVideo: VideoStream? = when {
            mp4VideoOnly != null && anyVideoOnly != null && mp4VideoOnly.height >= anyVideoOnly.height -> mp4VideoOnly
            anyVideoOnly != null -> anyVideoOnly
            else -> exactProg ?: progressiveVideos.maxByOrNull { it.height }
        } ?: throw IllegalStateException("No playable video stream found")

        if (!chosenVideo.isVideoOnly) {
            return FastMediaPlan(
                title = title,
                channel = channel,
                thumbnail = thumbnail,
                durationSec = duration,
                maxHeight = maxHeight,
                availableHeights = allHeights,
                videoUrl = chosenVideo.content,
                videoExt = chosenVideo.format?.suffix ?: "mp4",
                audioUrl = null,
                audioExt = "",
                needsMux = false,
                isAudioOnly = false
            )
        }

        val preferM4a = chosenVideo.format == MediaFormat.MPEG_4
        val chosenAudio = pickBestAudio(audios, preferM4a = preferM4a)
            ?: throw IllegalStateException("No matching audio stream found")

        return FastMediaPlan(
            title = title,
            channel = channel,
            thumbnail = thumbnail,
            durationSec = duration,
            maxHeight = maxHeight,
            availableHeights = allHeights,
            videoUrl = chosenVideo.content,
            videoExt = chosenVideo.format?.suffix ?: "mp4",
            audioUrl = chosenAudio.content,
            audioExt = chosenAudio.format?.suffix ?: "m4a",
            needsMux = true,
            isAudioOnly = false
        )
    }

    private fun pickBestAudio(audios: List<AudioStream>, preferM4a: Boolean): AudioStream? {
        if (audios.isEmpty()) return null
        if (preferM4a) {
            val m4a = audios.filter { it.format == MediaFormat.M4A }
            if (m4a.isNotEmpty()) {
                return m4a.maxByOrNull { if (it.averageBitrate > 0) it.averageBitrate else it.bitrate }
            }
        }
        return audios.maxByOrNull { if (it.averageBitrate > 0) it.averageBitrate else it.bitrate }
    }
}
