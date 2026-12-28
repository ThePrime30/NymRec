package com.nymrec.recorder.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import com.nymrec.recorder.engine.EngineConfig

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class CaptureMode(val title: String, val subtitle: String) {
    SHIZUKU("Shizuku", "Privileged service via Shizuku"),
    ROOT("Root", "Capture server started with su"),
    ADB("ADB", "Server started from a computer or wireless debugging"),
    STANDARD("Standard", "MediaProjection, no privileges (max 60 fps)"),
}

enum class ResolutionPreset(val label: String, val shortSide: Int) {
    NATIVE("Native", 0), P1440("1440p", 1440), P1080("1080p", 1080), P720("720p", 720), CUSTOM("Custom", -1)
}

enum class VideoCodec(val label: String, val mime: String) {
    H264("H.264", EngineConfig.MIME_AVC), HEVC("H.265 / HEVC", EngineConfig.MIME_HEVC), AV1("AV1", EngineConfig.MIME_AV1)
}

/** Observable, persisted settings. */
class Prefs private constructor(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("nymrec_settings", Context.MODE_PRIVATE)

    private inner class Pref<T>(private val key: String, default: T) {
        private val state = mutableStateOf(read(key, default))
        @Suppress("UNCHECKED_CAST")
        private fun read(k: String, d: T): T = when (d) {
            is Boolean -> p.getBoolean(k, d) as T
            is Int -> p.getInt(k, d) as T
            is Float -> p.getFloat(k, d) as T
            is String -> (p.getString(k, d) ?: d) as T
            else -> d
        }
        fun get(): T = state.value
        fun set(v: T) {
            state.value = v
            p.edit().apply {
                when (v) {
                    is Boolean -> putBoolean(key, v)
                    is Int -> putInt(key, v)
                    is Float -> putFloat(key, v)
                    is String -> putString(key, v)
                }
            }.apply()
        }
    }

    private inline fun <reified E : Enum<E>> enumOf(s: String, d: E): E = runCatching { enumValueOf<E>(s) }.getOrDefault(d)

    private val _mode = Pref("mode", CaptureMode.SHIZUKU.name)
    var mode: CaptureMode get() = enumOf(_mode.get(), CaptureMode.SHIZUKU); set(v) = _mode.set(v.name)

    private val _res = Pref("resolution", ResolutionPreset.NATIVE.name)
    var resolution: ResolutionPreset get() = enumOf(_res.get(), ResolutionPreset.NATIVE); set(v) = _res.set(v.name)
    private val _customShort = Pref("custom_short", 900)
    var customShortSide: Int get() = _customShort.get(); set(v) = _customShort.set(v)

    private val _fps = Pref("fps", 60)
    var fps: Int get() = _fps.get(); set(v) = _fps.set(v)
    private val _fpsCustom = Pref("fps_custom", false)
    var fpsCustom: Boolean get() = _fpsCustom.get(); set(v) = _fpsCustom.set(v)

    private val _bitrate = Pref("bitrate_mbps", 20)
    var bitrateMbps: Int get() = _bitrate.get(); set(v) = _bitrate.set(v)

    private val _codec = Pref("codec", VideoCodec.H264.name)
    var codec: VideoCodec get() = enumOf(_codec.get(), VideoCodec.H264); set(v) = _codec.set(v.name)

    private val _orientation = Pref("orientation", 0)
    var orientation: Int get() = _orientation.get(); set(v) = _orientation.set(v)

    private val _audio = Pref("audio", EngineConfig.AUDIO_INTERNAL)
    var audio: Int get() = _audio.get(); set(v) = _audio.set(v)

    private val _touches = Pref("show_touches", false)
    var showTouches: Boolean get() = _touches.get(); set(v) = _touches.set(v)

    private val _highRefresh = Pref("force_high_refresh", true)
    var forceHighRefresh: Boolean get() = _highRefresh.get(); set(v) = _highRefresh.set(v)

    private val _countdown = Pref("countdown", 3)
    var countdown: Int get() = _countdown.get(); set(v) = _countdown.set(v)

    private val _screenOff = Pref("stop_screen_off", true)
    var stopOnScreenOff: Boolean get() = _screenOff.get(); set(v) = _screenOff.set(v)

    private val _bubble = Pref("overlay_bubble", true)
    var overlayBubble: Boolean get() = _bubble.get(); set(v) = _bubble.set(v)

    private val _fileFormat = Pref("file_format", FileNamer.PRESETS.first())
    var fileNameFormat: String get() = _fileFormat.get(); set(v) = _fileFormat.set(v)

    private val _theme = Pref("theme_mode", ThemeMode.SYSTEM.name)
    var themeMode: ThemeMode get() = enumOf(_theme.get(), ThemeMode.SYSTEM); set(v) = _theme.set(v.name)
    private val _dynamic = Pref("dynamic_color", true)
    var dynamicColor: Boolean get() = _dynamic.get(); set(v) = _dynamic.set(v)
    private val _accent = Pref("accent", 0xFFFF3D6E.toInt())
    var accentColor: Int get() = _accent.get(); set(v) = _accent.set(v)
    private val _amoled = Pref("amoled", false)
    var amoled: Boolean get() = _amoled.get(); set(v) = _amoled.set(v)
    private val _glass = Pref("glass_intensity", 0.6f)
    var glassIntensity: Float get() = _glass.get(); set(v) = _glass.set(v)

    val shortSide: Int get() = if (resolution == ResolutionPreset.CUSTOM) customShortSide else resolution.shortSide

    fun engineConfig(nativeW: Int, nativeH: Int, dpi: Int, fpsCap: Int = Int.MAX_VALUE): EngineConfig = EngineConfig(
        mime = codec.mime,
        shortSide = shortSide,
        orientation = orientation,
        fps = fps.coerceIn(1, fpsCap),
        bitrate = bitrateMbps.coerceIn(1, 400) * 1_000_000,
        audio = audio,
        showTouches = showTouches,
        forceHighRefresh = forceHighRefresh,
        nativeWidth = nativeW, nativeHeight = nativeH, densityDpi = dpi,
    )

    companion object {
        @Volatile private var inst: Prefs? = null
        fun get(ctx: Context): Prefs = inst ?: synchronized(this) { inst ?: Prefs(ctx.applicationContext).also { inst = it } }
    }
}
