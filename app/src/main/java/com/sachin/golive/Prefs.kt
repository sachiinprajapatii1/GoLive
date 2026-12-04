package com.sachin.golive

import android.content.Context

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

object Prefs {
    private const val FILE = "golive_prefs"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun streamKey(c: Context) = sp(c).getString("key", "") ?: ""
    fun setStreamKey(c: Context, v: String) = sp(c).edit().putString("key", v.trim()).apply()

    fun preset(c: Context): Preset =
        Preset.values().getOrElse(sp(c).getInt("preset", 1)) { Preset.P720_30 }
    fun setPreset(c: Context, p: Preset) = sp(c).edit().putInt("preset", p.ordinal).apply()

    fun audio(c: Context): AudioMode =
        AudioMode.values().getOrElse(sp(c).getInt("audio", 0)) { AudioMode.MIC }
    fun setAudio(c: Context, a: AudioMode) = sp(c).edit().putInt("audio", a.ordinal).apply()

    fun landscape(c: Context) = sp(c).getBoolean("landscape", true)
    fun setLandscape(c: Context, v: Boolean) = sp(c).edit().putBoolean("landscape", v).apply()

    fun bubble(c: Context) = sp(c).getBoolean("bubble", false)
    fun setBubble(c: Context, v: Boolean) = sp(c).edit().putBoolean("bubble", v).apply()
}
