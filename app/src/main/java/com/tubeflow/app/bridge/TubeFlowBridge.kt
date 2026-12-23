package com.tubeflow.app.bridge

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.JavascriptInterface
import androidx.browser.customtabs.CustomTabsIntent
import com.tubeflow.app.MainActivity
import com.tubeflow.app.TubeFlowApp
import com.tubeflow.app.download.DownloadService
import com.tubeflow.app.feed.FeedFetcher
import com.tubeflow.app.security.CookieStore
import com.tubeflow.app.storage.StorageManager
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * JavaScript <-> Kotlin native bridge exposed to the WebApp UI as `window.TubeFlowNative`.
 */
class TubeFlowBridge(
    private val activity: MainActivity,
    private val scope: CoroutineScope,
    private val dispatchEvent: (eventName: String, payload: String) -> Unit
) {
    private val prefs = activity.getSharedPreferences("tubeflow_settings", Context.MODE_PRIVATE)
    private val storageManager = StorageManager(activity)
    private val cookieStore = CookieStore(activity)
    private val feedFetcher = FeedFetcher(activity)

    @JavascriptInterface
    fun getInitialState(): String {
        val obj = JSONObject().apply {
            put("settings", getSettingsObject())
            put("storage", storageManager.getStorageInfoJson())
            put("cookies", cookieStore.getStatusJson())
            put("downloads", DownloadService.getTasksJson(activity))
            put("channels", feedFetcher.getSavedChannels())
            put("engineState", TubeFlowApp.engineState.value.name)
            put("engineError", TubeFlowApp.engineError.value ?: "")
            put("ytdlpVersion", runCatching { YoutubeDL.getInstance().version(activity) ?: "" }.getOrDefault(""))
            put("appVersion", "1.4.0")
        }
        return obj.toString()
    }

    @JavascriptInterface
    fun fetchVideoInfo(url: String, callbackId: String) {
        scope.launch(Dispatchers.IO) {
            val cleanUrl = url.trim()
            // 1. Try blazing-fast native NewPipeExtractor (~1s, zero Python!)
            val fastResult = runCatching {
                val plan = com.tubeflow.app.fast.FastYouTubeExtractor.extract(
                    cleanUrl,
                    com.tubeflow.app.download.FormatPreset.FHD_1080
                )
                val sizesObj = JSONObject()
                plan.presetSizes.forEach { (k, v) -> sizesObj.put(k, v) }
                val availObj = JSONObject()
                plan.presetAvailable.forEach { (k, v) -> availObj.put(k, v) }

                JSONObject().apply {
                    put("callbackId", callbackId)
                    put("ok", true)
                    put("engine", "fast")
                    put("url", cleanUrl)
                    put("title", plan.title)
                    put("channel", plan.channel)
                    put("duration", plan.durationSec)
                    put("thumbnail", plan.thumbnail)
                    put("maxHeight", plan.maxHeight)
                    put("availableHeights", JSONArray(plan.availableHeights))
                    put("presetSizes", sizesObj)
                    put("presetAvailable", availObj)
                }
            }

            if (fastResult.isSuccess) {
                dispatchEvent("onVideoInfo", fastResult.getOrThrow().toString())
                return@launch
            }

            // 2. Fallback to yt-dlp for cookie-only / restricted videos
            runCatching {
                if (TubeFlowApp.engineState.value != TubeFlowApp.EngineState.READY) {
                    throw IllegalStateException("Engine is still warming up. Please try again in a few seconds.")
                }
                cookieStore.withTempCookieFile { cookieFile ->
                    val req = YoutubeDLRequest(cleanUrl).apply {
                        addOption("--no-playlist")
                        addOption("--socket-timeout", "15")
                        if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
                    }
                    val info = YoutubeDL.getInstance().getInfo(req)
                    val heights = info.formats
                        ?.mapNotNull { fmt ->
                            val h = (fmt.height as Number?)?.toInt() ?: 0
                            if (h > 0) h else null
                        }
                        ?.distinct()
                        ?.sortedDescending()
                        .orEmpty()

                    JSONObject().apply {
                        put("callbackId", callbackId)
                        put("ok", true)
                        put("engine", "ytdlp")
                        put("url", cleanUrl)
                        put("title", info.title.orEmpty().ifBlank { "YouTube Video" })
                        put("channel", info.uploader.orEmpty())
                        put("duration", info.duration)
                        put("thumbnail", info.thumbnail.orEmpty())
                        put("maxHeight", heights.firstOrNull() ?: 1080)
                        put("availableHeights", JSONArray(heights))
                    }
                }
            }.onSuccess { result ->
                dispatchEvent("onVideoInfo", result.toString())
            }.onFailure { err ->
                val payload = JSONObject().apply {
                    put("callbackId", callbackId)
                    put("ok", false)
                    put("url", cleanUrl)
                    put("error", err.message ?: "Could not fetch video details")
                }
                dispatchEvent("onVideoInfo", payload.toString())
            }
        }
    }

    @JavascriptInterface
    fun startDownload(url: String, presetId: String, title: String, thumbnail: String, channel: String) {
        DownloadService.enqueue(
            context = activity,
            url = url.trim(),
            presetId = presetId,
            title = title,
            thumbnail = thumbnail,
            channel = channel
        )
    }

    @JavascriptInterface
    fun pauseDownload(id: String) {
        DownloadService.pause(activity, id)
    }

    @JavascriptInterface
    fun resumeDownload(id: String) {
        DownloadService.resume(activity, id)
    }

    @JavascriptInterface
    fun cancelDownload(id: String) {
        DownloadService.cancel(activity, id)
    }

    @JavascriptInterface
    fun retryDownload(id: String) {
        DownloadService.retry(activity, id)
    }

    @JavascriptInterface
    fun deleteDownload(id: String) {
        DownloadService.removeTask(activity, id)
        dispatchEvent("onDownloadsRefresh", DownloadService.getTasksJson(activity).toString())
    }

    @JavascriptInterface
    fun getDownloads(): String = DownloadService.getTasksJson(activity).toString()

    @JavascriptInterface
    fun openDownloadedFile(id: String) {
        val task = DownloadService.getTaskById(id) ?: return
        if (task.savedUri.isBlank()) return
        activity.runOnUiThread {
            runCatching {
                val uri = Uri.parse(task.savedUri)
                val mime = if (task.presetId.startsWith("mp3")) "audio/*" else "video/*"
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(intent, task.title))
            }
        }
    }

    @JavascriptInterface
    fun shareDownloadedFile(id: String) {
        val task = DownloadService.getTaskById(id) ?: return
        if (task.savedUri.isBlank()) return
        activity.runOnUiThread {
            runCatching {
                val uri = Uri.parse(task.savedUri)
                val mime = if (task.presetId.startsWith("mp3")) "audio/mpeg" else "video/mp4"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                activity.startActivity(Intent.createChooser(intent, "Share ${task.title}"))
            }
        }
    }

    @JavascriptInterface
    fun pickStorageFolder() {
        activity.runOnUiThread { activity.launchFolderPicker() }
    }

    @JavascriptInterface
    fun resetStorageFolder() {
        storageManager.clearPickedTreeUri()
        dispatchEvent("onStoragePicked", storageManager.getStorageInfoJson().toString())
    }

    @JavascriptInterface
    fun pickCookieFile() {
        activity.runOnUiThread { activity.launchCookieFilePicker() }
    }

    @JavascriptInterface
    fun saveCookies(rawText: String): String {
        return runCatching {
            val count = cookieStore.saveRawCookies(rawText)
            val status = cookieStore.getStatusJson().apply { put("ok", true); put("savedCount", count) }
            dispatchEvent("onCookiesChanged", status.toString())
            status.toString()
        }.getOrElse { err ->
            JSONObject().apply {
                put("ok", false)
                put("error", err.message ?: "Invalid cookies")
            }.toString()
        }
    }

    @JavascriptInterface
    fun clearCookies() {
        cookieStore.clear()
        dispatchEvent("onCookiesChanged", cookieStore.getStatusJson().toString())
    }

    @JavascriptInterface
    fun openExternalYouTubeLogin() {
        activity.runOnUiThread {
            runCatching {
                CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                    .launchUrl(activity, Uri.parse("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"))
            }.onFailure {
                val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://m.youtube.com/"))
                activity.startActivity(fallback)
            }
        }
    }

    @JavascriptInterface
    fun setYouTubeMode(visible: Boolean, url: String) {
        activity.runOnUiThread {
            activity.toggleYouTubeLayer(visible, url.takeIf { it.isNotBlank() })
        }
    }

    @JavascriptInterface
    fun setOverlayOpen(open: Boolean) {
        activity.runOnUiThread {
            activity.setOverlayOpen(open)
        }
    }

    @JavascriptInterface
    fun playDownloadFlyAnimation(thumbnailUrl: String) {
        activity.playDownloadFlyAnimation(thumbnailUrl)
    }

    @JavascriptInterface
    fun fetchFeeds() {
        scope.launch(Dispatchers.IO) {
            runCatching { feedFetcher.fetchAllFeeds() }
                .onSuccess { res -> dispatchEvent("onFeedsLoaded", res.toString()) }
                .onFailure { err ->
                    val payload = JSONObject().apply {
                        put("error", err.message ?: "Failed to load updates")
                        put("videos", JSONArray())
                        put("channels", feedFetcher.getSavedChannels())
                    }
                    dispatchEvent("onFeedsLoaded", payload.toString())
                }
        }
    }

    @JavascriptInterface
    fun addChannel(input: String) {
        scope.launch(Dispatchers.IO) {
            runCatching { feedFetcher.addChannel(input) }
                .onSuccess { entry ->
                    dispatchEvent(
                        "onChannelAdded",
                        JSONObject().apply { put("ok", true); put("channel", entry) }.toString()
                    )
                    fetchFeeds()
                }
                .onFailure { err ->
                    dispatchEvent(
                        "onChannelAdded",
                        JSONObject().apply {
                            put("ok", false)
                            put("error", err.message ?: "Could not add channel")
                        }.toString()
                    )
                }
        }
    }

    @JavascriptInterface
    fun removeChannel(channelId: String) {
        feedFetcher.removeChannel(channelId)
        fetchFeeds()
    }

    @JavascriptInterface
    fun updateYtDlp() {
        scope.launch(Dispatchers.IO) {
            runCatching {
                YoutubeDL.getInstance().updateYoutubeDL(activity, YoutubeDL.UpdateChannel.STABLE)
            }.recoverCatching {
                YoutubeDL.getInstance().updateYoutubeDL(activity, YoutubeDL.UpdateChannel.NIGHTLY)
            }.onSuccess { status ->
                val ver = runCatching { YoutubeDL.getInstance().version(activity) ?: "" }.getOrDefault("")
                dispatchEvent(
                    "onYtDlpUpdated",
                    JSONObject().apply {
                        put("ok", true)
                        put("status", status?.name ?: "ALREADY_UP_TO_DATE")
                        put("version", ver)
                    }.toString()
                )
            }.onFailure { err ->
                dispatchEvent(
                    "onYtDlpUpdated",
                    JSONObject().apply {
                        put("ok", false)
                        put("error", err.message ?: "Update failed")
                    }.toString()
                )
            }
        }
    }

    @JavascriptInterface
    fun saveSettings(jsonStr: String) {
        runCatching {
            val obj = JSONObject(jsonStr)
            val oldLimit = prefs.getInt("maxConcurrent", 2).coerceIn(1, 4)
            val newLimit = obj.optInt("maxConcurrent", oldLimit).coerceIn(1, 4)
            val videoThreads = obj.optInt("videoThreads", prefs.getInt("videoThreads", 3)).coerceIn(1, 6)
            val audioThreads = obj.optInt("audioThreads", prefs.getInt("audioThreads", 2)).coerceIn(1, 4)
            prefs.edit()
                .putString("lang", obj.optString("lang", "bn"))
                .putString("defaultQuality", obj.optString("defaultQuality", "1080p"))
                .putBoolean("wifiOnly", obj.optBoolean("wifiOnly", false))
                .putInt("maxConcurrent", newLimit)
                .putInt("videoThreads", videoThreads)
                .putInt("audioThreads", audioThreads)
                .apply()
            if (newLimit != oldLimit) {
                DownloadService.notifyLimitChanged(activity)
            }
        }
    }

    private fun getSettingsObject(): JSONObject = JSONObject().apply {
        put("lang", prefs.getString("lang", "bn"))
        put("defaultQuality", prefs.getString("defaultQuality", "1080p"))
        put("wifiOnly", prefs.getBoolean("wifiOnly", false))
        put("maxConcurrent", prefs.getInt("maxConcurrent", 2).coerceIn(1, 4))
        put("videoThreads", prefs.getInt("videoThreads", 3).coerceIn(1, 6))
        put("audioThreads", prefs.getInt("audioThreads", 2).coerceIn(1, 4))
    }
}
