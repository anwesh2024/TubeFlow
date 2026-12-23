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
import com.tubeflow.app.security.CookieStore
import com.tubeflow.app.storage.StorageManager
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class DownloadService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var storageManager: StorageManager
    private lateinit var cookieStore: CookieStore
    private lateinit var notifManager: NotificationManager
    private var wakeLock: PowerManager.WakeLock? = null

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeProcessIds = ConcurrentHashMap<String, String>()
    private val cancelledIds = ConcurrentHashMap.newKeySet<String>()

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
                        stageLabel = "Queued"
                    )
                    tasks.add(0, task)
                    persistAndEmit(this, task)
                    ensureForeground("Starting download...", 0, indeterminate = true)
                    launchDownload(task)
                }
            }

            ACTION_RETRY -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                val task = tasks.firstOrNull { it.id == id }
                if (task != null && !activeJobs.containsKey(id)) {
                    cancelledIds.remove(id)
                    task.state = DownloadState.QUEUED
                    task.progress = 0f
                    task.speed = ""
                    task.eta = ""
                    task.errorMessage = ""
                    task.stageLabel = "Retrying..."
                    persistAndEmit(this, task)
                    ensureForeground(task.title, 0, indeterminate = true)
                    launchDownload(task)
                }
            }

            ACTION_CANCEL -> {
                val id = intent.getStringExtra(EXTRA_TASK_ID).orEmpty()
                cancelTask(id)
            }
        }
        return START_NOT_STICKY
    }

    private fun cancelTask(id: String) {
        cancelledIds.add(id)
        val pid = activeProcessIds.remove(id)
        if (pid != null) runCatching { YoutubeDL.getInstance().destroyProcessById(pid) }
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        activeJobs.remove(id)?.cancel()
        tasks.firstOrNull { it.id == id }?.let { task ->
            task.state = DownloadState.CANCELLED
            task.speed = ""
            task.eta = ""
            task.stageLabel = "Cancelled"
            persistAndEmit(this, task)
        }
        maybeStopForeground()
    }

    private fun launchDownload(task: DownloadTask) {
        val job = serviceScope.launch {
            val stagingDir = File(cacheDir, "staging/${task.id}").apply { mkdirs() }
            try {
                // Ensure engine is initialized before running yt-dlp
                if (TubeFlowApp.engineState.value != TubeFlowApp.EngineState.READY) {
                    task.state = DownloadState.FETCHING
                    task.stageLabel = "Initializing engine..."
                    persistAndEmit(this@DownloadService, task)
                    TubeFlowApp.instance.initEngineAsync()
                    var waited = 0
                    while (TubeFlowApp.engineState.value == TubeFlowApp.EngineState.INITIALIZING && waited < 90) {
                        kotlinx.coroutines.delay(500)
                        waited++
                    }
                    if (TubeFlowApp.engineState.value != TubeFlowApp.EngineState.READY) {
                        throw IllegalStateException(
                            TubeFlowApp.engineError.value ?: "yt-dlp engine failed to start"
                        )
                    }
                }

                val preset = FormatPreset.fromId(task.presetId)
                task.state = DownloadState.FETCHING
                task.stageLabel = "Fetching video info..."
                persistAndEmit(this@DownloadService, task)

                cookieStore.withTempCookieFile { cookieFile ->
                    // Fetch metadata if title or thumbnail is missing
                    if (task.title.startsWith("Preparing") || task.title.startsWith("Fetching") || task.thumbnail.isBlank()) {
                        runCatching {
                            val infoReq = YoutubeDLRequest(task.url).apply {
                                addOption("--no-playlist")
                                addOption("--socket-timeout", "15")
                                if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
                            }
                            val info = YoutubeDL.getInstance().getInfo(infoReq)
                            val infoTitle = info.title
                            val infoThumb = info.thumbnail
                            val infoUploader = info.uploader
                            if (!infoTitle.isNullOrBlank()) task.title = infoTitle
                            if (!infoThumb.isNullOrBlank()) task.thumbnail = infoThumb
                            if (!infoUploader.isNullOrBlank()) task.channel = infoUploader
                            persistAndEmit(this@DownloadService, task)
                        }
                    }

                    if (cancelledIds.contains(task.id)) return@withTempCookieFile

                    data class Strategy(
                        val label: String,
                        val extractorArgs: String,
                        val useCookies: Boolean,
                        val formatOverride: String = ""
                    )

                    val strategies = buildList {
                        add(Strategy("Default", "", useCookies = cookieFile != null))
                        if (cookieFile != null) {
                            add(Strategy("No cookies", "", useCookies = false))
                        }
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
                        if (cancelledIds.contains(task.id)) return@withTempCookieFile

                        val attemptNum = idx + 1
                        val total = strategies.size
                        if (idx > 0) {
                            stagingDir.listFiles()?.forEach { f ->
                                if (f.name.endsWith(".part") || f.name.endsWith(".ytdl") || f.name.endsWith(".temp")) {
                                    runCatching { f.delete() }
                                }
                            }
                            task.progress = 0f
                            task.speed = ""
                            task.eta = ""
                            task.state = DownloadState.FETCHING
                            task.stageLabel = "Trying $attemptNum/$total (${strategy.label})"
                            persistAndEmit(this@DownloadService, task)
                            updateNotification(task)
                        } else {
                            task.stageLabel = "Connecting..."
                            persistAndEmit(this@DownloadService, task)
                        }

                        val pid = "${task.id}_$idx"
                        activeProcessIds[task.id] = pid

                        val request = YoutubeDLRequest(task.url).apply {
                            addOption("--no-playlist")
                            addOption("--no-mtime")
                            addOption("--no-update")
                            addOption("--no-continue")
                            addOption("--force-ipv4")
                            addOption("--newline")
                            addOption("--retries", "3")
                            addOption("--fragment-retries", "3")
                            addOption("--extractor-retries", "2")
                            addOption("--socket-timeout", "15")
                            addOption("-o", "${stagingDir.absolutePath}/%(title).120s.%(ext)s")

                            if (strategy.extractorArgs.isNotBlank()) {
                                addOption("--extractor-args", strategy.extractorArgs)
                            }
                            if (strategy.useCookies && cookieFile != null) {
                                addOption("--cookies", cookieFile.absolutePath)
                            }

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
                                if (cancelledIds.contains(task.id)) return@execute
                                val parsed = ProgressParser.parseLine(line, progress, etaSec)
                                parsed.percent?.let { task.progress = it }
                                parsed.totalSize?.let { task.totalSize = it }
                                parsed.speed?.let { task.speed = it }
                                parsed.eta?.let { task.eta = it }
                                parsed.stage?.let { task.state = it }
                                parsed.stageLabel?.let { task.stageLabel = it }

                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs > 180L || parsed.stage == DownloadState.MERGING) {
                                    lastEmitMs = now
                                    persistAndEmit(this@DownloadService, task)
                                    updateNotification(task)
                                }
                            }
                            if (cancelledIds.contains(task.id)) return@runCatching true
                            if (response.exitCode != 0) {
                                val errText = response.err.orEmpty()
                                throw IllegalStateException(formatCleanError(errText, response.exitCode))
                            }
                            true
                        }

                        activeProcessIds.remove(task.id)
                        if (cancelledIds.contains(task.id)) return@withTempCookieFile
                        if (attemptResult.isSuccess) {
                            succeeded = true
                            break
                        }

                        val err = attemptResult.exceptionOrNull() as? Exception
                            ?: IllegalStateException("Download failed")
                        lastError = err
                        val msg = err.message.orEmpty()

                        // If HTTP 403 / SABR hit, auto-update yt-dlp STABLE once before fallback clients
                        if (!triedAutoUpdate && (msg.contains("403") || msg.contains("SABR", true) || msg.contains("older than 90", true))) {
                            triedAutoUpdate = true
                            task.state = DownloadState.FETCHING
                            task.stageLabel = "Updating yt-dlp..."
                            persistAndEmit(this@DownloadService, task)
                            runCatching {
                                YoutubeDL.getInstance().updateYoutubeDL(this@DownloadService, YoutubeDL.UpdateChannel.STABLE)
                            }.onFailure {
                                runCatching {
                                    YoutubeDL.getInstance().updateYoutubeDL(this@DownloadService, YoutubeDL.UpdateChannel.NIGHTLY)
                                }
                            }
                        }
                    }

                    if (!succeeded && !cancelledIds.contains(task.id)) {
                        throw (lastError ?: IllegalStateException("Download failed after all fallback strategies"))
                    }
                }

                if (cancelledIds.contains(task.id)) return@launch

                // Locate final media file inside staging dir
                val finalFile = stagingDir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".temp") }
                    ?.firstOrNull { it.extension.equals(preset.ext, ignoreCase = true) }
                    ?: stagingDir.listFiles()
                        ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                        ?.maxByOrNull { it.length() }
                    ?: throw IllegalStateException("Output file was not created")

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

                task.state = DownloadState.COMPLETED
                task.progress = 100f
                task.totalSize = formatBytes(saved.sizeBytes)
                task.savedUri = saved.uri.toString()
                task.savedPath = saved.displayPath
                task.stageLabel = "Completed"
                persistAndEmit(this@DownloadService, task)
                showCompletedNotification(task)
            } catch (e: Exception) {
                if (cancelledIds.contains(task.id)) {
                    task.state = DownloadState.CANCELLED
                    task.stageLabel = "Cancelled"
                } else {
                    task.state = DownloadState.FAILED
                    task.errorMessage = formatCleanError(e.message.orEmpty(), -1)
                    task.stageLabel = "Failed"
                }
                task.speed = ""
                task.eta = ""
                persistAndEmit(this@DownloadService, task)
            } finally {
                runCatching { stagingDir.deleteRecursively() }
                cancelledIds.remove(task.id)
                activeJobs.remove(task.id)
                maybeStopForeground()
            }
        }
        activeJobs[task.id] = job
    }

    private fun ensureForeground(text: String, progress: Int, indeterminate: Boolean) {
        val notif = buildNotification("TubeFlow", text, progress, indeterminate, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification(task: DownloadTask) {
        val sub = buildString {
            append("${task.progress.toInt()}%")
            if (task.speed.isNotBlank()) append(" • ${task.speed}")
            if (task.eta.isNotBlank()) append(" • ETA ${task.eta}")
        }
        val notif = buildNotification(
            task.title,
            if (task.state == DownloadState.MERGING) task.stageLabel else sub,
            task.progress.toInt(),
            task.state == DownloadState.FETCHING || task.state == DownloadState.SAVING,
            task.id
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
        taskId: String?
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
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .setContentIntent(openIntent)

        if (taskId != null) {
            val cancelIntent = Intent(this, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            }
            val cancelPending = PendingIntent.getService(
                this,
                taskId.hashCode(),
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, getString(R.string.notif_action_cancel), cancelPending)
        }
        return builder.build()
    }

    private fun maybeStopForeground() {
        if (activeJobs.isEmpty()) {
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
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    override fun onDestroy() {
        releaseWakeLock()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_ENQUEUE = "com.tubeflow.action.ENQUEUE"
        const val ACTION_CANCEL = "com.tubeflow.action.CANCEL"
        const val ACTION_RETRY = "com.tubeflow.action.RETRY"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_PRESET = "extra_preset"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_THUMB = "extra_thumb"
        const val EXTRA_CHANNEL = "extra_channel"
        const val EXTRA_TASK_ID = "extra_task_id"

        private const val NOTIF_ID = 1001
        private const val HISTORY_FILE = "downloads_history.json"

        private val tasks = CopyOnWriteArrayList<DownloadTask>()
        @Volatile
        private var historyLoaded = false

        private val _updates = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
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
                        item.state = DownloadState.CANCELLED
                        item.stageLabel = "Interrupted"
                    }
                    tasks.add(item)
                }
            }
        }

        fun getTasksJson(context: Context): JSONArray {
            loadHistoryIfNeeded(context)
            return JSONArray().apply {
                tasks.forEach { put(it.toJson()) }
            }
        }

        fun removeTask(context: Context, id: String) {
            loadHistoryIfNeeded(context)
            tasks.removeAll { it.id == id }
            saveHistory(context)
        }

        fun getTaskById(id: String): DownloadTask? = tasks.firstOrNull { it.id == id }

        private fun persistAndEmit(context: Context, task: DownloadTask) {
            val json = task.toJson()
            _updates.tryEmit(json)
            saveHistory(context)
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

        fun enqueue(
            context: Context,
            url: String,
            presetId: String,
            title: String = "",
            thumbnail: String = "",
            channel: String = ""
        ) {
            val intent = Intent(context, DownloadService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_PRESET, presetId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_THUMB, thumbnail)
                putExtra(EXTRA_CHANNEL, channel)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
