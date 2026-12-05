package com.sachin.golive

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.pedro.common.ConnectChecker
import com.pedro.encoder.input.gl.render.filters.`object`.ImageObjectFilterRender
import com.pedro.encoder.input.gl.render.filters.`object`.SurfaceFilterRender
import com.pedro.encoder.input.sources.audio.AudioSource
import com.pedro.encoder.input.sources.audio.InternalAudioSource
import com.pedro.encoder.input.sources.audio.MicrophoneSource
import com.pedro.encoder.input.sources.audio.MixAudioSource
import com.pedro.encoder.input.sources.video.ScreenSource
import com.pedro.library.generic.GenericStream
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class StreamState { IDLE, CONNECTING, LIVE, ERROR }

class StreamService : Service(), ConnectChecker {

    companion object {
        const val ACTION_START = "com.sachin.golive.START"
        const val ACTION_STOP = "com.sachin.golive.STOP"
        const val ACTION_BRB = "com.sachin.golive.BRB"
        const val ACTION_MUTE = "com.sachin.golive.MUTE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_DATA = "data"

        private const val CH_STREAM = "golive_stream"
        private const val CH_ALERT = "golive_alert"
        private const val N_STREAM = 1001
        private const val N_ALERT = 1002

        val state = MutableStateFlow(StreamState.IDLE)
        val bitrateKbps = MutableStateFlow(0L)
        val message = MutableStateFlow("")
        val brbOn = MutableStateFlow(false)
        val micMuted = MutableStateFlow(false)
        val recordingPath = MutableStateFlow("")
        val liveAudioMode = MutableStateFlow(AudioMode.MIC)

        @Volatile
        var instance: StreamService? = null
    }

    private var stream: GenericStream? = null
    private var projection: MediaProjection? = null
    private val main = Handler(Looper.getMainLooper())

    private var micSource: MicrophoneSource? = null
    private var mixSource: MixAudioSource? = null
    private var currentAudioMode = AudioMode.MIC

    private var logoF: ImageObjectFilterRender? = null
    private var textF: ImageObjectFilterRender? = null
    private var camF: SurfaceFilterRender? = null
    private var brbF: ImageObjectFilterRender? = null
    private var faceCam: FaceCam? = null
    private var lastTextKey = ""
    private var textRatio = 0.3f
    private var canvasAspect = 16f / 9f
    private var turboNow = false
    private var mutedBeforeBrb = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CH_STREAM, "Live stream", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_ALERT, "Stream alerts", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startStreaming(intent)
            ACTION_STOP -> stopStreaming()
            ACTION_BRB -> toggleBrb()
            ACTION_MUTE -> toggleMute()
        }
        return START_NOT_STICKY
    }

    private fun hasPerm(p: String) =
        ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun buildEndpoint(p: Platform, key: String): String? {
        if (key.isBlank()) return null
        return if (p == Platform.CUSTOM) {
            val base = Prefs.customUrl(this)
            if (base.isBlank()) null else base.trimEnd('/') + "/" + key
        } else {
            p.server + key
        }
    }

    // ---------------------------------------------------------------- start
    private fun startStreaming(intent: Intent) {
        if (stream != null) return

        val platform = Prefs.platform(this)
        val url = buildEndpoint(platform, Prefs.streamKey(this, platform))
        val turbo = Prefs.turbo(this)
        val preset = Prefs.preset(this)
        val audioMode = Prefs.audio(this)
        val landscape = Prefs.landscape(this)
        val camWanted = !turbo && Prefs.overlay(this, OverlayId.CAM).enabled && hasPerm(Manifest.permission.CAMERA)

        // Android 14: foreground service must be running BEFORE getMediaProjection()
        goForeground(camWanted)

        val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data = IntentCompat.getParcelableExtra(intent, EXTRA_DATA, Intent::class.java)
        if (code != Activity.RESULT_OK || data == null || url == null) {
            fail("Missing permission, stream key or server URL")
            return
        }

        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val mp = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("Projection null")
            projection = mp

            val audioSource: AudioSource = when {
                audioMode == AudioMode.INTERNAL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    InternalAudioSource(mp)
                audioMode == AudioMode.MIX && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    val m = MixAudioSource(mp)
                    mixSource = m
                    m
                }
                else -> {
                    val m = MicrophoneSource()
                    micSource = m
                    m
                }
            }

            currentAudioMode = when {
                micSource != null -> AudioMode.MIC
                mixSource != null -> AudioMode.MIX
                else -> AudioMode.INTERNAL
            }
            liveAudioMode.value = currentAudioMode

            val fps = if (turbo) minOf(preset.fps, 30) else preset.fps
            val kbps = Prefs.bitrateKbps(this)
            val bitrate = if (kbps > 0) kbps * 1000 else preset.bitrate

            val s = GenericStream(applicationContext, this, ScreenSource(applicationContext, mp), audioSource)
            // MediaProjection only produces frames when the screen changes -> force constant fps
            s.getGlInterface().setForceRender(true, fps)
            s.getStreamClient().setReTries(10)

            val rotation = if (landscape) 0 else 90
            val videoOk = s.prepareVideo(preset.w, preset.h, bitrate, fps = fps, rotation = rotation)
            val audioOk = s.prepareAudio(44100, true, 128_000, echoCanceler = true, noiseSuppressor = true)
            if (!videoOk || !audioOk) throw IllegalArgumentException("Encoder prepare failed")

            canvasAspect = if (landscape) preset.w.toFloat() / preset.h else preset.h.toFloat() / preset.w
            turboNow = turbo
            stream = s
            micMuted.value = false
            brbOn.value = false
            applyVolumes()
            if (!turbo) syncOverlays()

            state.value = StreamState.CONNECTING
            message.value = "Connecting..."
            s.startStream(url)

            if (Prefs.record(this) && !turbo) startLocalRecord(s)
        } catch (e: Exception) {
            fail(e.message ?: "Failed to start")
        }
    }

    private fun startLocalRecord(s: GenericStream) {
        try {
            val dir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
            if (!dir.exists()) dir.mkdirs()
            val name = "GoLive_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
            val path = File(dir, name).absolutePath
            s.startRecord(path) { }
            recordingPath.value = path
        } catch (e: Exception) {
            recordingPath.value = ""
        }
    }

    // ------------------------------------------------------------- overlays
    private fun place(f: ImageObjectFilterRender, cfg: OverlayCfg, ratioHW: Float) {
        val w = cfg.w.coerceIn(1f, 100f)
        val h = (w * ratioHW * canvasAspect).coerceIn(1f, 100f)
        f.setScale(w, h)
        f.setPosition(cfg.x, cfg.y)
        f.alpha = cfg.alpha
    }

    /** Creates / updates / removes overlay filters from saved settings. Safe to call while live. */
    fun syncOverlays() {
        val s = stream ?: return
        if (turboNow) return
        val gl = s.getGlInterface()

        // Logo
        val lc = Prefs.overlay(this, OverlayId.LOGO)
        if (lc.enabled) {
            var f = logoF
            if (f == null) {
                val bmp = Overlays.loadLogo(this)
                if (bmp != null) {
                    val nf = ImageObjectFilterRender()
                    gl.addFilter(nf)
                    nf.setImage(bmp)
                    logoF = nf
                    f = nf
                }
            }
            if (f != null) place(f, lc, Prefs.logoRatio(this))
        } else {
            logoF?.let { gl.removeFilter(it) }
            logoF = null
        }

        // Text
        val tc = Prefs.overlay(this, OverlayId.TEXT)
        if (tc.enabled) {
            val text = Prefs.overlayText(this)
            val colorIdx = Prefs.overlayTextColor(this).coerceIn(0, Overlays.textColors.size - 1)
            val key = text + "|" + colorIdx
            var f = textF
            if (f == null) {
                val nf = ImageObjectFilterRender()
                gl.addFilter(nf)
                textF = nf
                f = nf
                lastTextKey = ""
            }
            if (lastTextKey != key) {
                f.setImage(Overlays.textBitmap(text, Overlays.textColors[colorIdx]))
                textRatio = Overlays.textRatio(text)
                lastTextKey = key
            }
            place(f, tc, textRatio)
        } else {
            textF?.let { gl.removeFilter(it) }
            textF = null
            lastTextKey = ""
        }

        // Face cam (front camera)
        val cc = Prefs.overlay(this, OverlayId.CAM)
        if (cc.enabled && hasPerm(Manifest.permission.CAMERA)) {
            var f = camF
            if (f == null) {
                val cam = FaceCam(applicationContext)
                faceCam = cam
                val nf = SurfaceFilterRender { st -> cam.start(st) }
                gl.addFilter(nf)
                camF = nf
                f = nf
            }
            val w = cc.w.coerceIn(1f, 100f)
            val h = (w * 0.75f * canvasAspect).coerceIn(1f, 100f)
            f.setScale(w, h)
            f.setPosition(cc.x, cc.y)
            f.alpha = cc.alpha
            f.rotation = if (Prefs.camFlip(this)) 180 else 0
        } else {
            camF?.let { gl.removeFilter(it) }
            camF = null
            faceCam?.stop()
            faceCam = null
        }
    }

    // ------------------------------------------------------- audio controls
    fun applyVolumes() {
        val mv = Prefs.micVolume(this)
        val gv = Prefs.gameVolume(this)
        micSource?.microphoneVolume = mv
        mixSource?.let {
            it.microphoneVolume = mv
            it.internalVolume = gv
        }
    }

    private fun setMuted(mute: Boolean) {
        val mic = micSource
        val mix = mixSource
        if (mic != null) {
            if (mute) mic.mute() else mic.unMute()
            micMuted.value = mute
        } else if (mix != null) {
            if (mute) mix.mute() else mix.unMute()
            micMuted.value = mute
        }
    }

    fun toggleMute() {
        if (stream == null) return
        setMuted(!micMuted.value)
        updateNotification(statusText())
    }

    /** Switch between Mic / Game audio / Game + Mic while live. */
    fun switchAudio(mode: AudioMode) {
        val s = stream ?: return
        if (mode == currentAudioMode) return
        val mp = projection
        if (mode != AudioMode.MIC && (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || mp == null)) {
            message.value = "Game audio needs Android 10+"
            return
        }
        try {
            var newMic: MicrophoneSource? = null
            var newMix: MixAudioSource? = null
            val newSource: AudioSource = when {
                mode == AudioMode.INTERNAL && mp != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    InternalAudioSource(mp)
                mode == AudioMode.MIX && mp != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    val m = MixAudioSource(mp)
                    newMix = m
                    m
                }
                else -> {
                    val m = MicrophoneSource()
                    newMic = m
                    m
                }
            }
            s.changeAudioSource(newSource)
            micSource = newMic
            mixSource = newMix
            currentAudioMode = if (newMic != null) AudioMode.MIC else if (newMix != null) AudioMode.MIX else AudioMode.INTERNAL
            liveAudioMode.value = currentAudioMode
            Prefs.setAudio(this, currentAudioMode)
            applyVolumes()
            // keep the mute state (e.g. during BRB) on the new source; Game-only has no mic to mute
            val wasMuted = micMuted.value
            micMuted.value = false
            if (wasMuted) setMuted(true)
            updateNotification(statusText())
        } catch (e: Exception) {
            message.value = "Could not switch audio: " + (e.message ?: "error")
        }
    }

    fun toggleBrb() {
        val s = stream ?: return
        val gl = s.getGlInterface()
        if (!brbOn.value) {
            val landscape = Prefs.landscape(this)
            val bw = if (landscape) 1280 else 720
            val bh = if (landscape) 720 else 1280
            val f = ImageObjectFilterRender()
            gl.addFilter(f)
            f.setImage(Overlays.brbBitmap(bw, bh, Prefs.brbText(this)))
            f.setScale(100f, 100f)
            f.setPosition(0f, 0f)
            brbF = f
            mutedBeforeBrb = micMuted.value
            setMuted(true)
            brbOn.value = true
        } else {
            brbF?.let { gl.removeFilter(it) }
            brbF = null
            setMuted(mutedBeforeBrb)
            brbOn.value = false
        }
        updateNotification(statusText())
    }

    // ----------------------------------------------------------------- stop
    private fun stopStreaming() {
        releaseAll()
        state.value = StreamState.IDLE
        message.value = ""
        bitrateKbps.value = 0
        cancelAlert()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun fail(reason: String) {
        releaseAll()
        state.value = StreamState.ERROR
        message.value = reason
        bitrateKbps.value = 0
        if (Prefs.notifyDrop(this)) postAlert("Stream stopped", reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseAll() {
        try {
            faceCam?.stop()
        } catch (_: Exception) {
        }
        faceCam = null
        try {
            stream?.let {
                if (it.isRecording) it.stopRecord()
                if (it.isStreaming) it.stopStream()
                it.release()
            }
        } catch (_: Exception) {
        }
        stream = null
        logoF = null
        textF = null
        camF = null
        brbF = null
        micSource = null
        mixSource = null
        lastTextKey = ""
        brbOn.value = false
        micMuted.value = false
        try {
            projection?.stop()
        } catch (_: Exception) {
        }
        projection = null
    }

    override fun onDestroy() {
        releaseAll()
        instance = null
        super.onDestroy()
    }

    // ------------------------------------------------------- ConnectChecker
    override fun onConnectionStarted(url: String) {}

    override fun onConnectionSuccess() {
        state.value = StreamState.LIVE
        message.value = "You are LIVE"
        main.post {
            cancelAlert()
            updateNotification(statusText())
        }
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
                if (Prefs.notifyDrop(this)) postAlert("Stream interrupted", "Reconnecting automatically...")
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
    private fun statusText(): String {
        val base = if (state.value == StreamState.LIVE) "Live" else "Connecting..."
        val extra = StringBuilder()
        if (brbOn.value) extra.append(" · BRB")
        if (micMuted.value) extra.append(" · Mic muted")
        return base + extra.toString()
    }

    private fun goForeground(camWanted: Boolean) {
        val n = buildNotification("Starting stream...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (hasPerm(Manifest.permission.RECORD_AUDIO)) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (camWanted) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            startForeground(N_STREAM, n, type)
        } else {
            startForeground(N_STREAM, n)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(N_STREAM, buildNotification(text))
    }

    private fun actionIntent(action: String, req: Int): PendingIntent =
        PendingIntent.getService(
            this, req,
            Intent(this, StreamService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CH_STREAM)
            .setSmallIcon(R.drawable.ic_live)
            .setContentTitle("GoLive")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Stop", actionIntent(ACTION_STOP, 10))
            .addAction(0, if (brbOn.value) "Back" else "BRB", actionIntent(ACTION_BRB, 11))
            .addAction(0, if (micMuted.value) "Unmute" else "Mute", actionIntent(ACTION_MUTE, 12))
            .build()
    }

    private fun postAlert(title: String, text: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CH_ALERT)
            .setSmallIcon(R.drawable.ic_live)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(N_ALERT, n)
    }

    private fun cancelAlert() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(N_ALERT)
    }
}
