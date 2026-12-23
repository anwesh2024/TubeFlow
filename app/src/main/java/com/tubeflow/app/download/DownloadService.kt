package com.tubeflow.app.download

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.tubeflow.app.MainActivity
import com.tubeflow.app.R
import com.tubeflow.app.TubeFlowApp
import com.tubeflow.app.fast.CancelSignal
import com.tubeflow.app.fast.FastMediaPlan
import com.tubeflow.app.fast.FastYouTubeExtractor
import com.tubeflow.app.fast.PauseSignal
import com.tubeflow.app.fast.ResumableDownloader
import com.tubeflow.app.security.CookieStore
import com.tubeflow.app.storage.StorageManager
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Hybrid DownloadService:
 *  1. Primary: Native NewPipeExtractor + HTTP Range ResumableDownloader + direct libffmpeg.so
 *     (~1-2s start, zero Python startup, instant <50ms Pause/Resume!).
 *  2. Automatic Fallback: youtubedl-android (yt-dlp + QuickJS + cookies) with --continue
 *     for restricted, private, cookie-only, or newly changed YouTube formats.
 */
class DownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var storageManager: StorageManager
    private lateinit var cookieStore: CookieStore
    private lateinit var notifManager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeProcessIds = ConcurrentHashMap<String, String>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()
    private val fastPlans = ConcurrentHashMap<String, FastMediaPlan>()
    private val queuedOrder = CopyOnWriteArrayList<String>()
    private val resumeFlags = ConcurrentHashMap<String, Boolean>()
    private val lastNotifMs = ConcurrentHashMap<String, Long>()
    private val queueLock = Any()

    override fun onCreate() {
        super.onCreate()
        storageManager = StorageManager(this)
        cookieStore = CookieStore(this)
        notifManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        loadHistoryIfNeeded(this)
        acquireWakeLock()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ENQUEUE -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val presetId = intent.getStringExtra(EXTRA_PRESET) ?: FormatPreset.FHD_1080.id
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
                val thumbnail = intent.getStringExtra(EXTRA_THUMB).orEmpty()
                val channel = intent.getStringExtra(EXTRA_CHANNEL).orEmpty()
                if (url.isNotBlank()) {
                    val task = DownloadTask(
                        id = UUID.randomUUID().toString(),
                        url = url,
                        presetId = presetId,
                        title = title.ifBlank { "Preparing download..." },
                        thumbnail = thumbnail,
                        channel = channel,
                        state = DownloadState.QUEUED,
                        stageLabel = "Queued",
                        engine = "fast"
                    )
                    tasks.add(0, task)
                    synchronized(queueLock) {
                        resumeFlags.remove(task.id)
                        queuedOrder.add(task.id)
                    }
                    persistAndEmit(this, task, forceSave = true)
                    if (activeJobs.isEmpty()) {
                        ensureForeground(task.title, 0, indeterminate = true, taskId = task.id)
                    }
                    drainQueue()
                }
            }

            ACTION_PAUSE -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                pauseTask(id)
            }

            ACTION_RESUME -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                val task = tasks.firstOrNull { it.id == id }
                if (task != null && !activeJobs.containsKey(id)) {
                    pausedIds.remove(id)
                    cancelledIds.remove(id)
                    task.errorMessage = ""
                    task.state = DownloadState.QUEUED
                    task.stageLabel = "Queued"
                    synchronized(queueLock) {
                        queuedOrder.remove(id)
                        resumeFlags[id] = true
                        // Prioritize manually resumed tasks at the front of the queue
                        queuedOrder.add(0, id)
                    }
                    persistAndEmit(this, task, forceSave = true)
                    if (activeJobs.isEmpty()) {
                        ensureForeground(task.title, task.progress.toInt(), indeterminate = false, taskId = id)
                    }
                    drainQueue()
                }
            }

            ACTION_RETRY -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                val task = tasks.firstOrNull { it.id == id }
                if (task != null && !activeJobs.containsKey(id)) {
                    pausedIds.remove(id)
                    cancelledIds.remove(id)
                    fastPlans.remove(id)
                    runCatching { File(cacheDir, "staging/$id").deleteRecursively() }
                    task.state = DownloadState.QUEUED
                    task.progress = 0f
                    task.speed = ""
                    task.downloadedSize = ""
                    task.eta = ""
                    task.errorMessage = ""
                    task.stageLabel = "Queued"
                    task.engine = "fast"
                    synchronized(queueLock) {
                        queuedOrder.remove(id)
                        resumeFlags[id] = false
                        queuedOrder.add(0, id)
                    }
                    persistAndEmit(this, task, forceSave = true)
                    if (activeJobs.isEmpty()) {
                        ensureForeground(task.title, 0, indeterminate = true, taskId = id)
                    }
                    drainQueue()
                }
            }

            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                cancelTask(id)
            }

            ACTION_UPDATE_LIMIT -> {
                drainQueue()
                maybeStopForeground()
            }
        }
        return START_NOT_STICKY
    }

    private fun drainQueue() {
        val max = getMaxConcurrent(this)
        val toStart = mutableListOf<Pair<DownloadTask, Boolean>>()

        synchronized(queueLock) {
            while (activeJobs.size + toStart.size < max && queuedOrder.isNotEmpty()) {
                val nextId = queuedOrder.removeAt(0)
                val task = tasks.firstOrNull { it.id == nextId } ?: continue
                if (activeJobs.containsKey(nextId) || pausedIds.contains(nextId) || cancelledIds.contains(nextId)) {
                    resumeFlags.remove(nextId)
                    continue
                }
                val isResume = resumeFlags.remove(nextId) ?: false
                toStart.add(task to isResume)
            }
            // Update readable queue position labels for remaining queued items
            queuedOrder.forEachIndexed { idx, qid ->
                tasks.firstOrNull { it.id == qid }?.let { qt ->
                    if (qt.state == DownloadState.QUEUED) {
                        val label = "Queued #${idx + 1}"
                        if (qt.stageLabel != label) {
                            qt.stageLabel = label
                            _updates.tryEmit(qt.toJson())
                        }
                    }
                }
            }
            syncPendingQueueFlag()
        }

        for ((task, isResume) in toStart) {
            task.state = DownloadState.FETCHING
            task.stageLabel = if (isResume) "Resuming..." else "Fast fetch..."
            persistAndEmit(this, task, forceSave = true)
            ensureForeground(task.title, task.progress.toInt(), indeterminate = !isResume, taskId = task.id)
            launchDownload(task, isResume)
        }
    }

    private fun syncPendingQueueFlag() {
        hasQueuedPending = queuedOrder.isNotEmpty()
    }

    private fun pauseTask(id: String) {
        if (id.isBlank()) return
        pausedIds.add(id)
        val wasQueued = synchronized(queueLock) {
            resumeFlags.remove(id)
            val removed = queuedOrder.remove(id)
            syncPendingQueueFlag()
            removed
        }
        val pid = activeProcessIds.remove(id)
        if (pid != null) runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
        tasks.firstOrNull { it.id == id }?.let { task ->
            task.state = DownloadState.PAUSED
            task.speed = ""
            task.eta = ""
            task.stageLabel = "Paused"
            persistAndEmit(this, task, forceSave = true)
            if (!wasQueued) showPausedNotification(task)
        }
        // If a running slot was paused, immediately let the next queued download start
        if (!wasQueued && !activeJobs.containsKey(id)) {
            drainQueue()
            maybeStopForeground()
        }
    }

    private fun cancelTask(id: String) {
        cancelledIds.add(id)
        pausedIds.remove(id)
        fastPlans.remove(id)
        lastNotifMs.remove(id)
        synchronized(queueLock) {
            resumeFlags.remove(id)
            queuedOrder.remove(id)
            syncPendingQueueFlag()
        }
        val pid = activeProcessIds.remove(id)
        if (pid != null) runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        activeJobs.remove(id)?.cancel()
        runCatching { File(cacheDir, "staging/$id").deleteRecursively() }
        tasks.firstOrNull { it.id == id }?.let { task ->
            task.state = DownloadState.CANCELLED
            task.speed = ""
            task.eta = ""
            task.stageLabel = "Cancelled"
            persistAndEmit(this, task, forceSave = true)
        }
        drainQueue()
        maybeStopForeground()
    }

    private fun launchDownload(task: DownloadTask, isResume: Boolean) {
        val job = serviceScope.launch {
            val stagingDir = File(cacheDir, "staging/${task.id}").apply { mkdirs() }
            var keepStagingForPause = false
            try {
                val preset = FormatPreset.fromId(task.presetId)

                // Try Fast native engine first (unless task already fell back to yt-dlp during resume)
                val tryFastFirst = !(isResume && task.engine == "ytdlp")
                var finalFile: File? = null

                if (tryFastFirst) {
                    val fastOutcome = runCatching {
                        runFastEngine(task, preset, stagingDir, isResume)
                    }
                    if (fastOutcome.isSuccess) {
                        finalFile = fastOutcome.getOrThrow()
                    } else {
                        val err = fastOutcome.exceptionOrNull()
                        if (err is PauseSignal || pausedIds.contains(task.id)) {
                            keepStagingForPause = true
                            throw PauseSignal()
                        }
                        if (err is CancelSignal || cancelledIds.contains(task.id)) {
                            throw CancelSignal()
                        }
                        // Otherwise seamlessly fall back to yt-dlp!
                        task.engine = "ytdlp"
                        task.progress = 0f
                        task.speed = ""
                        task.eta = ""
                        task.state = DownloadState.FETCHING
                        task.stageLabel = "Switching to yt-dlp..."
                        persistAndEmit(this@DownloadService, task)
                        // Clean fast-engine partial files before yt-dlp writes its own
                        if (!isResume) {
                            stagingDir.listFiles()?.forEach { runCatching { it.delete() } }
                        }
                    }
                }

                if (finalFile == null) {
                    finalFile = runYtDlpFallback(task, preset, stagingDir)
                }

                if (cancelledIds.contains(task.id)) throw CancelSignal()
                if (pausedIds.contains(task.id)) {
                    keepStagingForPause = true
                    throw PauseSignal()
                }

                task.state = DownloadState.SAVING
                task.progress = 99f
                task.stageLabel = "Saving to storage..."
                task.speed = ""
                task.eta = ""
                persistAndEmit(this@DownloadService, task)
                updateNotification(task)

                val ext = finalFile.extension.ifBlank { preset.ext }
                val mime = if (preset.isAudio || ext.equals("mp3", true)) "audio/mpeg" else "video/mp4"
                val displayName = "${StorageManager.sanitizeFilename(task.title)}.$ext"
                val saved = storageManager.publishFile(finalFile, displayName, mime)

                fastPlans.remove(task.id)
                task.state = DownloadState.COMPLETED
                task.progress = 100f
                task.downloadedSize = ""
                task.totalSize = formatBytes(saved.sizeBytes)
                task.savedUri = saved.uri.toString()
                task.savedPath = saved.displayPath
                task.stageLabel = "Completed"
                persistAndEmit(this@DownloadService, task, forceSave = true)
                showCompletedNotification(task)
            } catch (_: PauseSignal) {
                keepStagingForPause = true
                task.state = DownloadState.PAUSED
                task.speed = ""
                task.eta = ""
                task.stageLabel = "Paused"
                persistAndEmit(this@DownloadService, task, forceSave = true)
                showPausedNotification(task)
            } catch (_: CancelSignal) {
                fastPlans.remove(task.id)
                task.state = DownloadState.CANCELLED
                task.speed = ""
                task.eta = ""
                task.stageLabel = "Cancelled"
                persistAndEmit(this@DownloadService, task, forceSave = true)
            } catch (e: Exception) {
                if (pausedIds.contains(task.id)) {
                    keepStagingForPause = true
                    task.state = DownloadState.PAUSED
                    task.stageLabel = "Paused"
                } else if (cancelledIds.contains(task.id)) {
                    fastPlans.remove(task.id)
                    task.state = DownloadState.CANCELLED
                    task.stageLabel = "Cancelled"
                } else {
                    fastPlans.remove(task.id)
                    task.state = DownloadState.FAILED
                    task.errorMessage = formatCleanError(e.message.orEmpty(), -1)
                    task.stageLabel = "Failed"
                }
                task.speed = ""
                task.eta = ""
                persistAndEmit(this@DownloadService, task, forceSave = true)
            } finally {
                activeProcessIds.remove(task.id)
                lastNotifMs.remove(task.id)
                if (!keepStagingForPause) {
                    runCatching { stagingDir.deleteRecursively() }
                }
                activeJobs.remove(task.id)
                drainQueue()
                maybeStopForeground()
            }
        }
        activeJobs[task.id] = job
    }

    private fun runFastEngine(
        task: DownloadTask,
        preset: FormatPreset,
        stagingDir: File,
        isResume: Boolean
    ): File {
        task.engine = "fast"
        if (!isResume) {
            task.state = DownloadState.FETCHING
            task.stageLabel = "Fast fetch..."
            persistAndEmit(this, task)
        }

        var plan = if (isResume) fastPlans[task.id] else null
        if (plan == null) {
            plan = FastYouTubeExtractor.extract(task.url, preset)
            fastPlans[task.id] = plan
        }

        if (plan.title.isNotBlank()) task.title = plan.title
        if (plan.thumbnail.isNotBlank()) task.thumbnail = plan.thumbnail
        if (plan.channel.isNotBlank()) task.channel = plan.channel
        persistAndEmit(this, task)

        // Ensure bundled FFmpeg is ready if muxing or MP3 conversion is needed
        if (plan.needsMux || preset.isAudio) {
            runCatching { FFmpeg.getInstance().init(this) }
        }

        fun checkSignals() {
            if (cancelledIds.contains(task.id)) throw CancelSignal()
            if (pausedIds.contains(task.id)) throw PauseSignal()
        }

        fun downloadWithUrlRefresh(
            streamUrl: String,
            partFile: File,
            isVideoSlot: Boolean,
            weightStart: Float,
            weightSpan: Float,
            stageText: String
        ) {
            try {
                downloadPart(task, streamUrl, partFile, weightStart, weightSpan, stageText, isAudio = !isVideoSlot)
            } catch (e: PauseSignal) {
                throw e
            } catch (e: CancelSignal) {
                throw e
            } catch (e: Exception) {
                // If cached YouTube URL expired after a long pause (403/410), refresh URL once and keep .part & .chunks!
                val msg = e.message.orEmpty()
                if (msg.contains("403") || msg.contains("410") || msg.contains("404")) {
                    checkSignals()
                    val fresh = FastYouTubeExtractor.extract(task.url, preset)
                    fastPlans[task.id] = fresh
                    val newUrl = if (isVideoSlot) fresh.videoUrl else fresh.audioUrl
                    if (!newUrl.isNullOrBlank()) {
                        downloadPart(task, newUrl, partFile, weightStart, weightSpan, stageText, isAudio = !isVideoSlot)
                        return
                    }
                }
                throw e
            }
        }

        if (preset.isAudio) {
            val audioUrl = plan.audioUrl ?: throw IllegalStateException("No audio URL")
            val rawAudio = File(stagingDir, "audio_raw.${plan.audioExt}.part")
            val doneAudio = File(stagingDir, "audio_raw.${plan.audioExt}")
            if (!doneAudio.exists() || doneAudio.length() == 0L) {
                downloadWithUrlRefresh(audioUrl, rawAudio, isVideoSlot = false, 0f, 92f, "Downloading audio")
                rawAudio.renameTo(doneAudio)
            }
            checkSignals()
            task.state = DownloadState.MERGING
            task.progress = 95f
            task.speed = ""
            task.eta = ""
            task.stageLabel = "Converting to MP3..."
            persistAndEmit(this, task)
            updateNotification(task)
            val outMp3 = File(stagingDir, "output.mp3")
            ResumableDownloader.convertToMp3(this, doneAudio, outMp3, preset.audioBitrate)
            return outMp3
        }

        val videoUrl = plan.videoUrl ?: throw IllegalStateException("No video URL")
        if (!plan.needsMux) {
            val partVideo = File(stagingDir, "video.${plan.videoExt}.part")
            val doneVideo = File(stagingDir, "output.${plan.videoExt}")
            downloadWithUrlRefresh(videoUrl, partVideo, isVideoSlot = true, 0f, 98f, "Downloading")
            partVideo.renameTo(doneVideo)
            return doneVideo
        }

        // Video-only + Audio-only stream download with instant Pause/Resume + fast FFmpeg copy mux
        val audioUrl = plan.audioUrl ?: throw IllegalStateException("No audio URL")
        val videoPart = File(stagingDir, "video.${plan.videoExt}.part")
        val videoDone = File(stagingDir, "video.${plan.videoExt}")
        val audioPart = File(stagingDir, "audio.${plan.audioExt}.part")
        val audioDone = File(stagingDir, "audio.${plan.audioExt}")

        if (!videoDone.exists() || videoDone.length() == 0L) {
            downloadWithUrlRefresh(videoUrl, videoPart, isVideoSlot = true, 0f, 80f, "Downloading video")
            videoPart.renameTo(videoDone)
        }
        checkSignals()

        if (!audioDone.exists() || audioDone.length() == 0L) {
            downloadWithUrlRefresh(audioUrl, audioPart, isVideoSlot = false, 80f, 15f, "Downloading audio")
            audioPart.renameTo(audioDone)
        }
        checkSignals()

        task.state = DownloadState.MERGING
        task.progress = 96f
        task.speed = ""
        task.eta = ""
        task.stageLabel = "Merging with FFmpeg..."
        persistAndEmit(this, task)
        updateNotification(task)

        val outMp4 = File(stagingDir, "output.mp4")
        ResumableDownloader.muxVideoAndAudio(this, videoDone, audioDone, outMp4)
        return outMp4
    }

    private fun downloadPart(
        task: DownloadTask,
        url: String,
        partFile: File,
        weightStart: Float,
        weightSpan: Float,
        stageText: String,
        isAudio: Boolean
    ) {
        task.state = DownloadState.DOWNLOADING
        task.stageLabel = stageText
        persistAndEmit(this, task)

        val threads = if (isAudio) getAudioThreads(this) else getVideoThreads(this)

        ResumableDownloader.downloadResumable(
            streamUrl = url,
            destPartFile = partFile,
            isAudio = isAudio,
            parallelConnections = threads,
            shouldPause = { pausedIds.contains(task.id) },
            shouldCancel = { cancelledIds.contains(task.id) },
            onProgress = { m ->
                val ratio = if (m.totalBytes > 0L) (m.bytesDownloaded.toFloat() / m.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                task.progress = (weightStart + ratio * weightSpan).coerceIn(0f, 99f)
                task.state = DownloadState.DOWNLOADING
                task.stageLabel = stageText
                if (m.bytesPerSec > 0L) {
                    task.speed = "${formatSpeed(m.bytesPerSec)}/s"
                }
                task.downloadedSize = formatBytes(m.bytesDownloaded)
                task.totalSize = if (m.totalBytes > 0L) formatBytes(m.totalBytes) else ""
                task.eta = if (m.bytesPerSec > 0L && m.totalBytes > m.bytesDownloaded) {
                    val secs = (m.totalBytes - m.bytesDownloaded) / m.bytesPerSec
                    ProgressParser.formatEta(secs)
                } else ""
                persistAndEmit(this, task)
                val nowMs = System.currentTimeMillis()
                val prevNotif = lastNotifMs[task.id] ?: 0L
                if (nowMs - prevNotif >= 1_000L) {
                    lastNotifMs[task.id] = nowMs
                    updateNotification(task)
                }
            }
        )
    }

    private fun runYtDlpFallback(
        task: DownloadTask,
        preset: FormatPreset,
        stagingDir: File
    ): File {
        task.engine = "ytdlp"
        if (TubeFlowApp.engineState.value != TubeFlowApp.EngineState.READY) {
            task.state = DownloadState.FETCHING
            task.stageLabel = "Warming up yt-dlp..."
            persistAndEmit(this, task)
            TubeFlowApp.instance.initEngineAsync()
            var waited = 0
            while (TubeFlowApp.engineState.value == TubeFlowApp.EngineState.INITIALIZING && waited < 90) {
                if (pausedIds.contains(task.id)) throw PauseSignal()
                if (cancelledIds.contains(task.id)) throw CancelSignal()
                Thread.sleep(500)
                waited++
            }
            if (TubeFlowApp.engineState.value != TubeFlowApp.EngineState.READY) {
                throw IllegalStateException(TubeFlowApp.engineError.value ?: "yt-dlp engine failed to start")
            }
        }

        cookieStore.withTempCookieFile { cookieFile ->
            data class Strategy(
                val label: String,
                val extractorArgs: String,
                val useCookies: Boolean,
                val formatOverride: String = ""
            )

            val strategies = buildList {
                add(Strategy("Default", "", useCookies = cookieFile != null))
                if (cookieFile != null) add(Strategy("No cookies", "", useCookies = false))
                add(Strategy("VR + Web", "youtube:player_client=android_vr,web_safari,web_embedded", useCookies = false))
                add(Strategy("Android", "youtube:player_client=android", useCookies = false))
                if (!preset.isAudio) {
                    add(Strategy("Safe MP4", "youtube:player_client=android", useCookies = false, formatOverride = "18/best[ext=mp4]/best"))
                }
            }

            var lastError: Exception? = null
            var succeeded = false
            var triedAutoUpdate = false

            for ((idx, strategy) in strategies.withIndex()) {
                if (pausedIds.contains(task.id)) throw PauseSignal()
                if (cancelledIds.contains(task.id)) throw CancelSignal()

                if (idx > 0) {
                    task.progress = 0f
                    task.speed = ""
                    task.eta = ""
                    task.state = DownloadState.FETCHING
                    task.stageLabel = "Trying ${idx + 1}/${strategies.size} (${strategy.label})"
                    persistAndEmit(this, task)
                    updateNotification(task)
                }

                val pid = "${task.id}_yt_$idx"
                activeProcessIds[task.id] = pid

                val request = YoutubeDLRequest(task.url).apply {
                    addOption("--no-playlist")
                    addOption("--no-mtime")
                    addOption("--no-update")
                    addOption("--continue")
                    addOption("--force-ipv4")
                    addOption("--newline")
                    addOption("--retries", "3")
                    addOption("--fragment-retries", "3")
                    addOption("--extractor-retries", "2")
                    addOption("--socket-timeout", "15")
                    addOption("--cache-dir", File(cacheDir, "ytdlp_cache").absolutePath)
                    addOption("-o", "${stagingDir.absolutePath}/%(title).120s.%(ext)s")

                    if (strategy.extractorArgs.isNotBlank()) addOption("--extractor-args", strategy.extractorArgs)
                    if (strategy.useCookies && cookieFile != null) addOption("--cookies", cookieFile.absolutePath)

                    if (preset.isAudio) {
                        addOption("-f", "bestaudio/best")
                        addOption("-x")
                        addOption("--audio-format", "mp3")
                        addOption("--audio-quality", preset.audioBitrate)
                        addOption("--embed-thumbnail")
                        addOption("--add-metadata")
                    } else {
                        val h = preset.maxHeight
                        val selector = strategy.formatOverride.ifBlank {
                            "bestvideo[height<=$h][ext=mp4]+bestaudio[ext=m4a]/" +
                            "bestvideo[height<=$h]+bestaudio/" +
                            "best[height<=$h]/best"
                        }
                        addOption("-f", selector)
                        addOption("--merge-output-format", "mp4")
                        addOption("--add-metadata")
                    }
                }

                var lastEmitMs = 0L
                val attemptResult = runCatching {
                    val response = YoutubeDL.getInstance().execute(request, pid) { progress, etaSec, line ->
                        if (pausedIds.contains(task.id) || cancelledIds.contains(task.id)) return@execute
                        val parsed = ProgressParser.parseLine(line, progress, etaSec)
                        parsed.percent?.let { task.progress = it }
                        parsed.totalSize?.let { task.totalSize = it }
                        if (parsed.percent != null && task.totalSize.isNotBlank()) {
                            task.downloadedSize = estimateDownloadedLabel(task.totalSize, parsed.percent)
                        }
                        parsed.speed?.let { task.speed = it }
                        parsed.eta?.let { task.eta = it }
                        parsed.stage?.let { task.state = it }
                        parsed.stageLabel?.let { task.stageLabel = it }

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs > 180L || parsed.stage == DownloadState.MERGING) {
                            lastEmitMs = now
                            persistAndEmit(this, task)
                            updateNotification(task)
                        }
                    }
                    if (pausedIds.contains(task.id)) throw PauseSignal()
                    if (cancelledIds.contains(task.id)) throw CancelSignal()
                    if (response.exitCode != 0) {
                        throw IllegalStateException(formatCleanError(response.err.orEmpty(), response.exitCode))
                    }
                    true
                }

                activeProcessIds.remove(task.id)
                if (pausedIds.contains(task.id)) throw PauseSignal()
                if (cancelledIds.contains(task.id)) throw CancelSignal()

                if (attemptResult.isSuccess) {
                    succeeded = true
                    break
                }

                val err = attemptResult.exceptionOrNull() as? Exception ?: IllegalStateException("Download failed")
                lastError = err
                val msg = err.message.orEmpty()
                if (!triedAutoUpdate && (msg.contains("403") || msg.contains("SABR", true) || msg.contains("older than 90", true))) {
                    triedAutoUpdate = true
                    task.state = DownloadState.FETCHING
                    task.stageLabel = "Updating yt-dlp..."
                    persistAndEmit(this, task)
                    runCatching {
                        YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel.STABLE)
                    }.onFailure {
                        runCatching { YoutubeDL.getInstance().updateYoutubeDL(this, YoutubeDL.UpdateChannel.NIGHTLY) }
                    }
                }
            }

            if (!succeeded) {
                throw (lastError ?: IllegalStateException("Download failed after all fallback strategies"))
            }
        }

        return stagingDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp") }
            ?.firstOrNull { it.extension.equals(preset.ext, ignoreCase = true) }
            ?: stagingDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.maxByOrNull { it.length() }
            ?: throw IllegalStateException("Output file was not created")
    }

    private fun ensureForeground(text: String, progress: Int, indeterminate: Boolean, taskId: String?) {
        val notif = buildNotification("TubeFlow", text, progress, indeterminate, taskId, isPaused = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(task: DownloadTask) {
        val sub = buildString {
            append("${task.progress.toInt()}%")
            if (task.downloadedSize.isNotBlank() && task.totalSize.isNotBlank()) {
                append(" • ${task.downloadedSize} / ${task.totalSize}")
            }
            if (task.speed.isNotBlank()) append(" • ${task.speed}")
            if (task.eta.isNotBlank()) append(" • ETA ${task.eta}")
        }
        val notif = buildNotification(
            task.title,
            if (task.state == DownloadState.MERGING) task.stageLabel else sub,
            task.progress.toInt(),
            task.state == DownloadState.FETCHING || task.state == DownloadState.SAVING,
            task.id,
            isPaused = false
        )
        notifManager.notify(NOTIF_ID, notif)
    }

    private fun showPausedNotification(task: DownloadTask) {
        val notif = buildNotification(
            task.title,
            "Paused at ${task.progress.toInt()}%",
            task.progress.toInt(),
            false,
            task.id,
            isPaused = true
        )
        notifManager.notify(NOTIF_ID, notif)
    }

    private fun showCompletedNotification(task: DownloadTask) {
        val openIntent = PendingIntent.getActivity(
            this,
            task.id.hashCode(),
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, TubeFlowApp.DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_notif)
            .setContentTitle("Saved: ${task.title}")
            .setContentText(task.savedPath)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        notifManager.notify(task.id.hashCode() and 0x7FFFFFFF, notif)
    }

    private fun buildNotification(
        title: String,
        content: String,
        progress: Int,
        indeterminate: Boolean,
        taskId: String?,
        isPaused: Boolean
    ): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, TubeFlowApp.DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download_notif)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(!isPaused)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .setContentIntent(openIntent)

        if (taskId != null) {
            val toggleAction = if (isPaused) ACTION_RESUME else ACTION_PAUSE
            val toggleLabel = if (isPaused) "Resume" else "Pause"
            val togglePending = PendingIntent.getService(
                this,
                (taskId + toggleAction).hashCode(),
                Intent(this, DownloadService::class.java).apply {
                    action = toggleAction
                    putExtra(EXTRA_TASK_ID, taskId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, toggleLabel, togglePending)

            val cancelPending = PendingIntent.getService(
                this,
                (taskId + ACTION_CANCEL).hashCode(),
                Intent(this, DownloadService::class.java).apply {
                    action = ACTION_CANCEL
                    putExtra(EXTRA_TASK_ID, taskId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notif_action_cancel), cancelPending)
        }
        return builder.build()
    }

    private fun maybeStopForeground() {
        val noPending = synchronized(queueLock) {
            syncPendingQueueFlag()
            queuedOrder.isEmpty()
        }
        if (activeJobs.isEmpty() && noPending) {
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TubeFlow::DownloadLock")
            wakeLock?.setReferenceCounted(false)
        }
        if (wakeLock?.isHeld == false) {
            wakeLock?.acquire(60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_ENQUEUE = "com.tubeflow.action.ENQUEUE"
        const val ACTION_PAUSE = "com.tubeflow.action.PAUSE"
        const val ACTION_RESUME = "com.tubeflow.action.RESUME"
        const val ACTION_CANCEL = "com.tubeflow.action.CANCEL"
        const val ACTION_RETRY = "com.tubeflow.action.RETRY"
        const val ACTION_UPDATE_LIMIT = "com.tubeflow.action.UPDATE_LIMIT"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_THUMB = "extra_thumb"
        const val EXTRA_CHANNEL = "extra_channel"
        const val EXTRA_TASK_ID = "extra_task_id"

        private const val NOTIF_ID = 1001
        private const val HISTORY_FILE = "downloads_history.json"
        private const val HISTORY_SAVE_INTERVAL_MS = 2_500L

        private val tasks = CopyOnWriteArrayList<DownloadTask>()
        @Volatile
        private var historyLoaded = false
        @Volatile
        private var hasQueuedPending = false
        @Volatile
        private var lastHistorySaveMs = 0L

        private val _updates = MutableSharedFlow<JSONObject>(extraBufferCapacity = 128)
        val updates: SharedFlow<JSONObject> = _updates

        fun loadHistoryIfNeeded(context: Context) {
            if (historyLoaded) return
            historyLoaded = true
            runCatching {
                val file = File(context.filesDir, HISTORY_FILE)
                if (!file.exists()) return
                val arr = JSONArray(file.readText())
                tasks.clear()
                for (i in 0 until arr.length()) {
                    val item = DownloadTask.fromJson(arr.getJSONObject(i))
                    if (item.state == DownloadState.DOWNLOADING ||
                        item.state == DownloadState.FETCHING ||
                        item.state == DownloadState.MERGING ||
                        item.state == DownloadState.SAVING ||
                        item.state == DownloadState.QUEUED
                    ) {
                        val hasPartial = File(context.cacheDir, "staging/${item.id}").exists()
                        item.state = if (hasPartial) DownloadState.PAUSED else DownloadState.CANCELLED
                        item.stageLabel = if (hasPartial) "Paused" else "Interrupted"
                    }
                    tasks.add(item)
                }
            }
        }

        fun getTasksJson(context: Context): JSONArray {
            loadHistoryIfNeeded(context)
            return JSONArray().apply { tasks.forEach { put(it.toJson()) } }
        }

        fun removeTask(context: Context, id: String) {
            loadHistoryIfNeeded(context)
            runCatching { File(context.cacheDir, "staging/$id").deleteRecursively() }
            tasks.removeAll { it.id == id }
            saveHistory(context)
        }

        fun getTaskById(id: String): DownloadTask? = tasks.firstOrNull { it.id == id }

        private fun persistAndEmit(context: Context, task: DownloadTask, forceSave: Boolean = false) {
            _updates.tryEmit(task.toJson())
            val now = System.currentTimeMillis()
            if (forceSave || now - lastHistorySaveMs >= HISTORY_SAVE_INTERVAL_MS) {
                lastHistorySaveMs = now
                saveHistory(context)
            }
        }

        private fun saveHistory(context: Context) {
            runCatching {
                val arr = JSONArray()
                tasks.take(150).forEach { arr.put(it.toJson()) }
                File(context.filesDir, HISTORY_FILE).writeText(arr.toString())
            }
        }

        private fun formatCleanError(raw: String, exitCode: Int): String {
            val lines = raw.lines().map { it.trim() }.filter { it.isNotBlank() }
            val errorLine = lines.lastOrNull { it.contains("ERROR:", ignoreCase = true) }
            if (!errorLine.isNullOrBlank()) {
                return errorLine.substring(errorLine.indexOf("ERROR:", ignoreCase = true)).take(240)
            }
            val fallback = lines.lastOrNull()
            return if (!fallback.isNullOrBlank()) fallback.take(240) else "Download failed (exit $exitCode)"
        }

        private fun formatBytes(bytes: Long): String {
            if (bytes <= 0) return ""
            val units = arrayOf("B", "KB", "MB", "GB")
            var size = bytes.toDouble()
            var idx = 0
            while (size >= 1024 && idx < units.lastIndex) {
                size /= 1024
                idx++
            }
            return String.format("%.1f %s", size, units[idx])
        }

        private fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec <= 0L) return ""
            val mb = bytesPerSec / (1024.0 * 1024.0)
            return if (mb >= 1.0) {
                String.format("%.1f MB", mb)
            } else {
                String.format("%.0f KB", bytesPerSec / 1024.0)
            }
        }

        private fun estimateDownloadedLabel(totalLabel: String, percent: Float): String {
            val m = Regex("""([\d.]+)\s*([KMGTP]?i?B)""", RegexOption.IGNORE_CASE).find(totalLabel)
                ?: return ""
            val totalVal = m.groupValues[1].toDoubleOrNull() ?: return ""
            val unit = m.groupValues[2].uppercase().replace("IB", "B")
            val part = totalVal * (percent.coerceIn(0f, 100f) / 100.0)
            return String.format("%.1f %s", part, unit)
        }

        fun enqueue(context: Context, url: String, presetId: String, title: String = "", thumbnail: String = "", channel: String = "") {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_PRESET, presetId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_THUMB, thumbnail)
                putExtra(EXTRA_CHANNEL, channel)
            }
            startCompat(context, intent)
        }

        fun pause(context: Context, id: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_PAUSE
                putExtra(EXTRA_TASK_ID, id)
            }
            context.startService(intent)
        }

        fun resume(context: Context, id: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_RESUME
                putExtra(EXTRA_TASK_ID, id)
            }
            startCompat(context, intent)
        }

        fun cancel(context: Context, id: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, id)
            }
            context.startService(intent)
        }

        fun retry(context: Context, id: String) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_RETRY
                putExtra(EXTRA_TASK_ID, id)
            }
            startCompat(context, intent)
        }

        fun getMaxConcurrent(context: Context): Int {
            return context.getSharedPreferences("tubeflow_settings", Context.MODE_PRIVATE)
                .getInt("maxConcurrent", 2)
                .coerceIn(1, 4)
        }

        fun getVideoThreads(context: Context): Int {
            return context.getSharedPreferences("tubeflow_settings", Context.MODE_PRIVATE)
                .getInt("videoThreads", 3)
                .coerceIn(1, 6)
        }

        fun getAudioThreads(context: Context): Int {
            return context.getSharedPreferences("tubeflow_settings", Context.MODE_PRIVATE)
                .getInt("audioThreads", 2)
                .coerceIn(1, 4)
        }

        fun hasQueuedTasks(): Boolean = hasQueuedPending

        fun notifyLimitChanged(context: Context) {
            if (!hasQueuedPending) return
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_UPDATE_LIMIT
            }
            runCatching { context.startService(intent) }
        }

        private fun startCompat(context: Context, intent: Intent) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
