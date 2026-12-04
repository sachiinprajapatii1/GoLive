package com.sachin.golive

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.sources.audio.AudioSource
import com.pedro.encoder.input.sources.audio.InternalAudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.MixAudioSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.library.generic.GenericStream
import kotlinx.coroutines.flow.MutableStateFlow

enum class StreamState { IDLE, CONNECTING, LIVE, ERROR }

class StreamService : Service(), ConnectChecker {

    companion object {
        const val ACTION_START = "com.sachin.golive.START"
        const val ACTION_STOP = "com.sachin.golive.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"

        private const val CHANNEL_ID = "golive_stream"
        private const val NOTIF_ID = 1001
        private const val YT_RTMP = "rtmp://a.rtmp.youtube.com/live2/"

        val state = MutableStateFlow(StreamState.IDLE)
        val bitrateKbps = MutableStateFlow(0L)
        val message = MutableStateFlow("")
    }

    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startStreaming(intent)
            ACTION_STOP -> stopStreaming()
        }
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- start
    private fun startStreaming(intent: Intent) {
        if (stream != null) return

        val key = Prefs.streamKey(this)
        val preset = Prefs.preset(this)
        val audioMode = Prefs.audio(this)
        val landscape = Prefs.landscape(this)

        // Android 14: foreground service must be running BEFORE getMediaProjection()
        goForeground()

        val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        if (code != Activity.RESULT_OK || data == null || key.isBlank()) {
            fail("Missing permission or stream key")
            return
        }

        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("Projection null")
            projection = mp

            val audioSource: AudioSource = when {
                audioMode == AudioMode.INTERNAL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    InternalAudioSource(mp)
                audioMode == AudioMode.MIX && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    MixAudioSource(mp)
                else -> MicrophoneSource()
            }

            val s = GenericStream(applicationContext, this, ScreenSource(applicationContext, mp), audioSource)
            // MediaProjection only produces frames when the screen changes -> force constant fps
            s.getGlInterface().setForceRender(true, preset.fps)
            s.getStreamClient().setReTries(10)

            val rotation = if (landscape) 0 else 90
            val videoOk = s.prepareVideo(preset.w, preset.h, preset.bitrate, fps = preset.fps, rotation = rotation)
            val audioOk = s.prepareAudio(44100, true, 128_000, echoCanceler = true, noiseSuppressor = true)
            if (!videoOk || !audioOk) throw IllegalArgumentException("Encoder prepare failed")

            stream = s
            state.value = StreamState.CONNECTING
            message.value = "Connecting..."
            s.startStream(YT_RTMP + key)

            if (Prefs.bubble(this)) startService(Intent(this, BubbleService::class.java))
        } catch (e: Exception) {
            fail(e.message ?: "Failed to start")
        }
    }

    // ----------------------------------------------------------------- stop
    private fun stopStreaming() {
        releaseAll()
        state.value = StreamState.IDLE
        message.value = ""
        bitrateKbps.value = 0
        stopService(Intent(this, BubbleService::class.java))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(reason: String) {
        releaseAll()
        state.value = StreamState.ERROR
        message.value = reason
        bitrateKbps.value = 0
        stopService(Intent(this, BubbleService::class.java))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseAll() {
        try {
            stream?.let {
                if (it.isStreaming) it.stopStream()
                it.release()
            }
        } catch (_: Exception) {
        }
        stream = null
        try {
            projection?.stop()
        } catch (_: Exception) {
        }
        projection = null
    }

    override fun onDestroy() {
        releaseAll()
        super.onDestroy()
    }

    // ------------------------------------------------------- ConnectChecker
    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        state.value = StreamState.LIVE
        message.value = "You are LIVE"
        updateNotification("Live on YouTube")
    }

    override fun onNewBitrate(bitrate: Long) {
        bitrateKbps.value = bitrate / 1000
    }

    override fun onConnectionFailed(reason: String) {
        // auto-reconnect (up to 10 tries, 3s apart) before giving up
        main.post {
            val retrying = stream?.getStreamClient()?.reTry(3000, reason) == true
            if (retrying) {
                state.value = StreamState.CONNECTING
                message.value = "Reconnecting..."
                updateNotification("Reconnecting...")
            } else {
                fail("Connection failed: $reason")
            }
        }
    }

    override fun onDisconnect() {
        if (state.value != StreamState.ERROR) {
            state.value = StreamState.IDLE
        }
    }

    override fun onAuthError() {
        main.post { fail("Auth error - check stream key") }
    }

    override fun onAuthSuccess() {}

    // --------------------------------------------------------- notification
    private fun goForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Live stream", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val n = buildNotification("Starting stream...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            if (micOk) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            startForeground(NOTIF_ID, n, type)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, StreamService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_live)
            .setContentTitle("GoLive")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(0, "Stop", stopIntent)
            .build()
    }
}
