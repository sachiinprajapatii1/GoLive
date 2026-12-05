package com.sachin.golive

import android.content.Context

enum class Platform(val label: String, val server: String) {
    YOUTUBE("YouTube", "rtmp://a.rtmp.youtube.com/live2/"),
    TWITCH("Twitch", "rtmp://live.twitch.tv/app/"),
    FACEBOOK("Facebook", "rtmps://live-api-s.facebook.com:443/rtmp/"),
    CUSTOM("Custom RTMP", "")
}

enum class Preset(val label: String, val w: Int, val h: Int, val fps: Int, val bitrate: Int) {
    P480_30("480p 30", 854, 480, 30, 1_200_000),
    P720_30("720p 30", 1280, 720, 30, 2_500_000),
    P720_60("720p 60", 1280, 720, 60, 3_500_000),
    P1080_30("1080p 30", 1920, 1080, 30, 4_500_000),
    P1080_60("1080p 60", 1920, 1080, 60, 6_000_000)
}

enum class AudioMode(val label: String) {
    MIC("Mic only"),
    INTERNAL("Game audio (Android 10+)"),
    MIX("Game + Mic (Android 10+)")
}

enum class OverlayId(val label: String) {
    LOGO("Logo / Image"),
    TEXT("Text"),
    CAM("Face cam")
}

/** x, y = top-left position in % of the stream canvas. w = width in % of canvas. Height is derived from aspect ratio. */
data class OverlayCfg(
    val enabled: Boolean,
    val x: Float,
    val y: Float,
    val w: Float,
    val alpha: Float
)

object Prefs {
    private const val FILE = "golive_prefs"
    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---- destination
    fun platform(c: Context): Platform =
        Platform.values().getOrElse(sp(c).getInt("platform", 0)) { Platform.YOUTUBE }
    fun setPlatform(c: Context, p: Platform) = sp(c).edit().putInt("platform", p.ordinal).apply()

    fun streamKey(c: Context, p: Platform) = sp(c).getString("key_" + p.name, "") ?: ""
    fun setStreamKey(c: Context, p: Platform, v: String) =
        sp(c).edit().putString("key_" + p.name, v.trim()).apply()

    fun customUrl(c: Context) = sp(c).getString("custom_url", "") ?: ""
    fun setCustomUrl(c: Context, v: String) = sp(c).edit().putString("custom_url", v.trim()).apply()

    // ---- video
    fun preset(c: Context): Preset =
        Preset.values().getOrElse(sp(c).getInt("preset", 1)) { Preset.P720_30 }
    fun setPreset(c: Context, p: Preset) = sp(c).edit().putInt("preset", p.ordinal).apply()

    /** 0 = auto (use preset bitrate) */
    fun bitrateKbps(c: Context) = sp(c).getInt("bitrate_kbps", 0)
    fun setBitrateKbps(c: Context, v: Int) = sp(c).edit().putInt("bitrate_kbps", v).apply()

    fun landscape(c: Context) = sp(c).getBoolean("landscape", true)
    fun setLandscape(c: Context, v: Boolean) = sp(c).edit().putBoolean("landscape", v).apply()

    // ---- audio
    fun audio(c: Context): AudioMode =
        AudioMode.values().getOrElse(sp(c).getInt("audio", 0)) { AudioMode.MIC }
    fun setAudio(c: Context, a: AudioMode) = sp(c).edit().putInt("audio", a.ordinal).apply()

    fun micVolume(c: Context) = sp(c).getFloat("mic_vol", 1f)
    fun setMicVolume(c: Context, v: Float) = sp(c).edit().putFloat("mic_vol", v).apply()

    fun gameVolume(c: Context) = sp(c).getFloat("game_vol", 1f)
    fun setGameVolume(c: Context, v: Float) = sp(c).edit().putFloat("game_vol", v).apply()

    // ---- modes
    fun turbo(c: Context) = sp(c).getBoolean("turbo", false)
    fun setTurbo(c: Context, v: Boolean) = sp(c).edit().putBoolean("turbo", v).apply()

    fun record(c: Context) = sp(c).getBoolean("record", false)
    fun setRecord(c: Context, v: Boolean) = sp(c).edit().putBoolean("record", v).apply()

    fun notifyDrop(c: Context) = sp(c).getBoolean("notify_drop", true)
    fun setNotifyDrop(c: Context, v: Boolean) = sp(c).edit().putBoolean("notify_drop", v).apply()

    // ---- overlays
    private fun defaults(id: OverlayId) = when (id) {
        OverlayId.LOGO -> OverlayCfg(false, 2f, 3f, 12f, 1f)
        OverlayId.TEXT -> OverlayCfg(false, 30f, 88f, 40f, 1f)
        OverlayId.CAM -> OverlayCfg(false, 78f, 60f, 20f, 1f)
    }

    fun overlay(c: Context, id: OverlayId): OverlayCfg {
        val d = defaults(id)
        val p = sp(c)
        val k = "ov_" + id.name + "_"
        return OverlayCfg(
            p.getBoolean(k + "on", d.enabled),
            p.getFloat(k + "x", d.x),
            p.getFloat(k + "y", d.y),
            p.getFloat(k + "w", d.w),
            p.getFloat(k + "a", d.alpha)
        )
    }

    fun setOverlay(c: Context, id: OverlayId, v: OverlayCfg) {
        val k = "ov_" + id.name + "_"
        sp(c).edit()
            .putBoolean(k + "on", v.enabled)
            .putFloat(k + "x", v.x)
            .putFloat(k + "y", v.y)
            .putFloat(k + "w", v.w)
            .putFloat(k + "a", v.alpha)
            .apply()
    }

    /** height / width of the imported logo */
    fun logoRatio(c: Context) = sp(c).getFloat("logo_ratio", 1f)
    fun setLogoRatio(c: Context, v: Float) = sp(c).edit().putFloat("logo_ratio", v).apply()

    fun overlayText(c: Context) = sp(c).getString("ov_text", "My Channel") ?: "My Channel"
    fun setOverlayText(c: Context, v: String) = sp(c).edit().putString("ov_text", v).apply()

    fun overlayTextColor(c: Context) = sp(c).getInt("ov_text_color", 0)
    fun setOverlayTextColor(c: Context, v: Int) = sp(c).edit().putInt("ov_text_color", v).apply()

    fun camFlip(c: Context) = sp(c).getBoolean("cam_flip", false)
    fun setCamFlip(c: Context, v: Boolean) = sp(c).edit().putBoolean("cam_flip", v).apply()

    fun brbText(c: Context) = sp(c).getString("brb_text", "BE RIGHT BACK") ?: "BE RIGHT BACK"
    fun setBrbText(c: Context, v: String) = sp(c).edit().putString("brb_text", v).apply()
}
