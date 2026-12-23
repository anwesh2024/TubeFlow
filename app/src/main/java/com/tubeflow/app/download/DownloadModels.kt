package com.tubeflow.app.download

import org.json.JSONObject

enum class DownloadState {
    QUEUED,
    FETCHING,
    DOWNLOADING,
    PAUSED,
    MERGING,
    SAVING,
    COMPLETED,
    CANCELLED,
    FAILED
}

enum class FormatPreset(
    val id: String,
    val label: String,
    val isAudio: Boolean,
    val ext: String,
    val mimeType: String,
    val maxHeight: Int = 0,
    val audioBitrate: String = ""
) {
    UHD_4K("4k", "4K UHD (2160p)", false, "mp4", "video/mp4", maxHeight = 2160),
    QHD_2K("2k", "2K QHD (1440p)", false, "mp4", "video/mp4", maxHeight = 1440),
    FHD_1080("1080p", "Full HD (1080p)", false, "mp4", "video/mp4", maxHeight = 1080),
    HD_720("720p", "HD (720p)", false, "mp4", "video/mp4", maxHeight = 720),
    SD_480("480p", "SD (480p)", false, "mp4", "video/mp4", maxHeight = 480),
    LOW_360("360p", "Data Saver (360p)", false, "mp4", "video/mp4", maxHeight = 360),
    MP3_320("mp3_320", "MP3 Audio (320k)", true, "mp3", "audio/mpeg", audioBitrate = "320K"),
    MP3_192("mp3_192", "MP3 Audio (192k)", true, "mp3", "audio/mpeg", audioBitrate = "192K"),
    MP3_128("mp3_128", "MP3 Audio (128k)", true, "mp3", "audio/mpeg", audioBitrate = "128K");

    companion object {
        fun fromId(id: String): FormatPreset =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: FHD_1080
    }
}

data class DownloadTask(
    val id: String,
    val url: String,
    val presetId: String,
    var title: String = "Fetching info...",
    var thumbnail: String = "",
    var channel: String = "",
    var state: DownloadState = DownloadState.QUEUED,
    var progress: Float = 0f,
    var speed: String = "",
    var downloadedSize: String = "",
    var totalSize: String = "",
    var eta: String = "",
    var stageLabel: String = "Queued",
    var engine: String = "fast",
    var savedUri: String = "",
    var savedPath: String = "",
    var errorMessage: String = "",
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("url", url)
        put("presetId", presetId)
        val preset = FormatPreset.fromId(presetId)
        put("presetLabel", preset.label)
        put("isAudio", preset.isAudio)
        put("ext", preset.ext)
        put("title", title)
        put("thumbnail", thumbnail)
        put("channel", channel)
        put("state", state.name)
        put("progress", progress.toDouble())
        put("speed", speed)
        put("downloadedSize", downloadedSize)
        put("totalSize", totalSize)
        put("eta", eta)
        put("stageLabel", stageLabel)
        put("engine", engine)
        put("savedUri", savedUri)
        put("savedPath", savedPath)
        put("errorMessage", errorMessage)
        put("createdAt", createdAt)
    }

    companion object {
        fun fromJson(obj: JSONObject): DownloadTask = DownloadTask(
            id = obj.getString("id"),
            url = obj.getString("url"),
            presetId = obj.optString("presetId", "1080p"),
            title = obj.optString("title", "Video"),
            thumbnail = obj.optString("thumbnail", ""),
            channel = obj.optString("channel", ""),
            state = runCatching { DownloadState.valueOf(obj.optString("state", "FAILED")) }
                .getOrDefault(DownloadState.FAILED),
            progress = obj.optDouble("progress", 0.0).toFloat(),
            speed = obj.optString("speed", ""),
            downloadedSize = obj.optString("downloadedSize", ""),
            totalSize = obj.optString("totalSize", ""),
            eta = obj.optString("eta", ""),
            stageLabel = obj.optString("stageLabel", ""),
            engine = obj.optString("engine", "fast"),
            savedUri = obj.optString("savedUri", ""),
            savedPath = obj.optString("savedPath", ""),
            errorMessage = obj.optString("errorMessage", ""),
            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
        )
    }
}

data class ParsedProgress(
    val percent: Float? = null,
    val totalSize: String? = null,
    val speed: String? = null,
    val eta: String? = null,
    val stage: DownloadState? = null,
    val stageLabel: String? = null
)

/**
 * Parses yt-dlp stdout lines into rich progress metrics (percent, size, speed, ETA, stage).
 */
object ProgressParser {

    private val PERCENT_RE = Regex("""(\d{1,3}(?:\.\d+)?)%""")
    private val SIZE_RE = Regex("""of\s+~?\s*([\d.]+\s*[KMGTP]?i?B)""")
    private val SPEED_RE = Regex("""at\s+([\d.]+\s*[KMGTP]?i?B/s)""")
    private val ETA_RE = Regex("""ETA\s+(\d{2}:\d{2}(?::\d{2})?|Unknown)""")

    fun parseLine(line: String, fallbackPercent: Float = -1f, fallbackEtaSec: Long = -1L): ParsedProgress {
        val text = line.trim()

        if (text.contains("[Merger]", ignoreCase = true) ||
            text.contains("Merging formats into", ignoreCase = true)
        ) {
            return ParsedProgress(
                percent = 96f,
                stage = DownloadState.MERGING,
                stageLabel = "Merging with FFmpeg"
            )
        }

        if (text.contains("[ExtractAudio]", ignoreCase = true) ||
            text.contains("Destination:", ignoreCase = true) && text.endsWith(".mp3", ignoreCase = true)
        ) {
            return ParsedProgress(
                percent = 94f,
                stage = DownloadState.MERGING,
                stageLabel = "Converting to MP3"
            )
        }

        if (text.contains("[EmbedThumbnail]", ignoreCase = true) ||
            text.contains("[Metadata]", ignoreCase = true)
        ) {
            return ParsedProgress(
                percent = 98f,
                stage = DownloadState.MERGING,
                stageLabel = "Embedding tags..."
            )
        }

        if (text.contains("[jsc:", ignoreCase = true)) {
            return ParsedProgress(
                stage = DownloadState.FETCHING,
                stageLabel = "Solving JS..."
            )
        }

        if (text.contains("Got error:", ignoreCase = true) || text.contains("Retrying", ignoreCase = true)) {
            return ParsedProgress(
                stage = DownloadState.FETCHING,
                stageLabel = "Retrying stream..."
            )
        }

        if (text.startsWith("[youtube]", ignoreCase = true) && text.contains("Downloading", ignoreCase = true)) {
            return ParsedProgress(
                stage = DownloadState.FETCHING,
                stageLabel = "Fetching formats..."
            )
        }

        val pct = PERCENT_RE.find(text)?.groupValues?.get(1)?.toFloatOrNull()
            ?: fallbackPercent.takeIf { it >= 0f }
        val size = SIZE_RE.find(text)?.groupValues?.get(1)?.replace(" ", "")
        val speed = SPEED_RE.find(text)?.groupValues?.get(1)?.replace(" ", "")
        val etaRaw = ETA_RE.find(text)?.groupValues?.get(1)?.takeIf { it != "Unknown" }
            ?: fallbackEtaSec.takeIf { it > 0L }?.let { formatEta(it) }

        return ParsedProgress(
            percent = pct?.coerceIn(0f, 100f),
            totalSize = size,
            speed = speed,
            eta = etaRaw,
            stage = if (pct != null) DownloadState.DOWNLOADING else null,
            stageLabel = if (pct != null) "Downloading" else null
        )
    }

    fun formatEta(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }
}
