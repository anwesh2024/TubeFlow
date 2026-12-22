package com.tubeflow.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class TubeFlowApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        initEngineAsync()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
    }

    fun initEngineAsync() {
        if (_engineState.value == EngineState.INITIALIZING || _engineState.value == EngineState.READY) {
            return
        }
        _engineState.value = EngineState.INITIALIZING
        _engineError.value = null
        appScope.launch {
            runCatching {
                YoutubeDL.getInstance().init(this@TubeFlowApp)
                FFmpeg.getInstance().init(this@TubeFlowApp)
            }.onSuccess {
                _engineState.value = EngineState.READY
            }.onFailure { err ->
                _engineError.value = err.message ?: "Failed to initialize yt-dlp / FFmpeg"
                _engineState.value = EngineState.ERROR
            }
        }
    }

    enum class EngineState {
        IDLE,
        INITIALIZING,
        READY,
        ERROR
    }

    companion object {
        const val DOWNLOAD_CHANNEL_ID = "tubeflow_downloads"
        lateinit var instance: TubeFlowApp
            private set

        private val _engineState = MutableStateFlow(EngineState.IDLE)
        val engineState: StateFlow<EngineState> = _engineState

        private val _engineError = MutableStateFlow<String?>(null)
        val engineError: StateFlow<String?> = _engineError
    }
}
