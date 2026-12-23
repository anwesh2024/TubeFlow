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
    val isAudioOnly: Boolean,
    val presetSizes: Map<String, String> = emptyMap(),
    val presetAvailable: Map<String, Boolean> = emptyMap()
)

/**
 * Native Kotlin/Java YouTube extractor powered by NewPipeExtractor.
 * Starts extracting in ~1-2 seconds without spinning up Python or QuickJS
 * and calculates accurate per-resolution file sizes from YouTube's manifest.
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
        val duration = info.duration.coerceAtLeast(0L)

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

        // Compute file sizes & availability for every preset from manifest metadata (zero extra requests!)
        val presetSizes = mutableMapOf<String, String>()
        val presetAvailable = mutableMapOf<String, Boolean>()
        val defaultAudio = pickBestAudio(audios, preferM4a = true) ?: pickBestAudio(audios, preferM4a = false)
        val defaultAudioBytes = estimateAudioBytes(defaultAudio, duration)

        for (p in FormatPreset.entries) {
            if (p.isAudio) {
                presetAvailable[p.id] = audios.isNotEmpty()
                val kbps = p.audioBitrate.filter { it.isDigit() }.toLongOrNull() ?: 192L
                val estBytes = if (duration > 0L) (duration * kbps * 1000L) / 8L else 0L
                presetSizes[p.id] = if (estBytes > 0L) "~${formatBytes(estBytes)}" else ""
            } else {
                val chosen = chooseVideoStream(progressiveVideos, videoOnly, p.maxHeight)
                val available = allHeights.any { it >= p.maxHeight } || (p.maxHeight == 360 && chosen != null)
                presetAvailable[p.id] = available
                if (chosen != null) {
                    val vBytes = estimateVideoBytes(chosen, duration)
                    val total = if (chosen.isVideoOnly) {
                        val aBytes = if (chosen.format == MediaFormat.MPEG_4) {
                            defaultAudioBytes
                        } else {
                            estimateAudioBytes(pickBestAudio(audios, preferM4a = false), duration)
                        }
                        vBytes + aBytes
                    } else {
                        vBytes
                    }
                    presetSizes[p.id] = if (total > 0L) {
                        val prefix = if ((chosen.itagItem?.contentLength ?: 0L) > 0L) "" else "~"
                        "$prefix${formatBytes(total)}"
                    } else ""
                } else {
                    presetSizes[p.id] = ""
                }
            }
        }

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
                isAudioOnly = true,
                presetSizes = presetSizes,
                presetAvailable = presetAvailable
            )
        }

        val chosenVideo = chooseVideoStream(progressiveVideos, videoOnly, preset.maxHeight)
            ?: throw IllegalStateException("No playable video stream found")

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
                isAudioOnly = false,
                presetSizes = presetSizes,
                presetAvailable = presetAvailable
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
            isAudioOnly = false,
            presetSizes = presetSizes,
            presetAvailable = presetAvailable
        )
    }

    private fun chooseVideoStream(
        progressiveVideos: List<VideoStream>,
        videoOnly: List<VideoStream>,
        targetH: Int
    ): VideoStream? {
        val exactProg = progressiveVideos
            .filter { it.format == MediaFormat.MPEG_4 && it.height in 1..targetH }
            .maxByOrNull { it.height }
        if (exactProg != null && exactProg.height >= targetH) return exactProg

        val mp4VideoOnly = videoOnly
            .filter { it.format == MediaFormat.MPEG_4 && it.height in 1..targetH }
            .maxByOrNull { it.height }
        val anyVideoOnly = videoOnly
            .filter { it.height in 1..targetH }
            .maxByOrNull { it.height }

        return when {
            mp4VideoOnly != null && anyVideoOnly != null && mp4VideoOnly.height >= anyVideoOnly.height -> mp4VideoOnly
            anyVideoOnly != null -> anyVideoOnly
            else -> exactProg ?: progressiveVideos.maxByOrNull { it.height }
        }
    }

    private fun estimateVideoBytes(stream: VideoStream, durationSec: Long): Long {
        val cl = stream.itagItem?.contentLength ?: 0L
        if (cl > 0L) return cl
        val br = (stream.itagItem?.averageBitrate ?: 0).takeIf { it > 0 }
            ?: (stream.itagItem?.bitrate ?: 0)
        return if (br > 0 && durationSec > 0L) (br.toLong() * durationSec) / 8L else 0L
    }

    private fun estimateAudioBytes(stream: AudioStream?, durationSec: Long): Long {
        if (stream == null) return 0L
        val cl = stream.itagItem?.contentLength ?: 0L
        if (cl > 0L) return cl
        val itagBr = (stream.itagItem?.averageBitrate ?: 0).takeIf { it > 0 }
            ?: (stream.itagItem?.bitrate ?: 0)
        if (itagBr > 0 && durationSec > 0L) return (itagBr.toLong() * durationSec) / 8L
        val raw = if (stream.averageBitrate > 0) stream.averageBitrate else stream.bitrate
        val bps = if (raw > 5_000) raw.toLong() else raw.toLong() * 1000L
        return if (bps > 0L && durationSec > 0L) (bps * durationSec) / 8L else 0L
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

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format("%.2f GB", mb / 1024.0)
        } else if (mb >= 100.0) {
            String.format("%.0f MB", mb)
        } else {
            String.format("%.1f MB", mb)
        }
    }
}
