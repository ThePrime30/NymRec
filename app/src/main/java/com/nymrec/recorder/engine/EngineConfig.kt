package com.nymrec.recorder.engine

import org.json.JSONArray
import org.json.JSONObject

/**
 * Recording parameters shared by the app and the privileged capture process.
 * Serialized as JSON so it crosses Binder (Shizuku) and the local socket (root / ADB) unchanged.
 */
data class EngineConfig(
    val mime: String = MIME_AVC,
    /** Short edge of the output in px; 0 = native. */
    val shortSide: Int = 0,
    /** 0 = auto (current), 1 = portrait, 2 = landscape. */
    val orientation: Int = 0,
    val fps: Int = 60,
    val bitrate: Int = 16_000_000,
    /** AUDIO_* constants. */
    val audio: Int = AUDIO_NONE,
    val showTouches: Boolean = false,
    /** Ask the system to hold the panel at >= fps while recording. */
    val forceHighRefresh: Boolean = true,
    val displayId: Int = 0,
    val iFrameIntervalSec: Int = 1,
    /** Fallback values from the app in case hidden display APIs fail. */
    val nativeWidth: Int = 0,
    val nativeHeight: Int = 0,
    val densityDpi: Int = 420,
    val audioBitrate: Int = 192_000,
) {
    fun toJson(): String = JSONObject().apply {
        put("mime", mime); put("shortSide", shortSide); put("orientation", orientation)
        put("fps", fps); put("bitrate", bitrate); put("audio", audio)
        put("showTouches", showTouches); put("forceHighRefresh", forceHighRefresh)
        put("displayId", displayId); put("iFrame", iFrameIntervalSec)
        put("nativeWidth", nativeWidth); put("nativeHeight", nativeHeight)
        put("dpi", densityDpi); put("audioBitrate", audioBitrate)
    }.toString()

    companion object {
        const val MIME_AVC = "video/avc"
        const val MIME_HEVC = "video/hevc"
        const val MIME_AV1 = "video/av01"

        const val AUDIO_NONE = 0
        const val AUDIO_INTERNAL = 1
        const val AUDIO_MIC = 2
        const val AUDIO_BOTH = 3

        fun fromJson(s: String): EngineConfig {
            val o = JSONObject(s)
            return EngineConfig(
                mime = o.optString("mime", MIME_AVC),
                shortSide = o.optInt("shortSide", 0),
                orientation = o.optInt("orientation", 0),
                fps = o.optInt("fps", 60),
                bitrate = o.optInt("bitrate", 16_000_000),
                audio = o.optInt("audio", AUDIO_NONE),
                showTouches = o.optBoolean("showTouches", false),
                forceHighRefresh = o.optBoolean("forceHighRefresh", true),
                displayId = o.optInt("displayId", 0),
                iFrameIntervalSec = o.optInt("iFrame", 1),
                nativeWidth = o.optInt("nativeWidth", 0),
                nativeHeight = o.optInt("nativeHeight", 0),
                densityDpi = o.optInt("dpi", 420),
                audioBitrate = o.optInt("audioBitrate", 192_000),
            )
        }
    }
}

/** Result of start(): what the engine actually configured. */
data class StartInfo(
    val ok: Boolean,
    val error: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Int = 0,
    val encoder: String = "",
    val mime: String = "",
    val audio: String = "none",
    val displayPath: String = "",
    val warnings: List<String> = emptyList(),
) {
    fun toJson(): String = JSONObject().apply {
        put("ok", ok); error?.let { put("error", it) }
        put("width", width); put("height", height); put("fps", fps)
        put("encoder", encoder); put("mime", mime); put("audio", audio); put("displayPath", displayPath)
        put("warnings", JSONArray(warnings))
    }.toString()

    companion object {
        fun fail(msg: String) = StartInfo(ok = false, error = msg)
        fun fromJson(s: String?): StartInfo {
            if (s.isNullOrBlank()) return fail("No reply from capture service")
            return runCatching {
                val o = JSONObject(s)
                val w = o.optJSONArray("warnings")
                StartInfo(
                    ok = o.optBoolean("ok"), error = if (o.has("error")) o.getString("error") else null,
                    width = o.optInt("width"), height = o.optInt("height"), fps = o.optInt("fps"),
                    encoder = o.optString("encoder"), mime = o.optString("mime"),
                    audio = o.optString("audio", "none"), displayPath = o.optString("displayPath"),
                    warnings = if (w == null) emptyList() else (0 until w.length()).map { w.getString(it) },
                )
            }.getOrElse { fail("Bad reply: ${it.message}") }
        }
    }
}

/** Result of stop(). */
data class StopInfo(
    val ok: Boolean,
    val error: String? = null,
    val durationUs: Long = 0,
    val frames: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val targetFps: Int = 0,
) {
    val avgFps: Double get() = if (durationUs > 0) frames * 1_000_000.0 / durationUs else 0.0

    fun toJson(): String = JSONObject().apply {
        put("ok", ok); error?.let { put("error", it) }
        put("durationUs", durationUs); put("frames", frames)
        put("width", width); put("height", height); put("targetFps", targetFps)
    }.toString()

    companion object {
        fun fromJson(s: String?): StopInfo {
            if (s.isNullOrBlank()) return StopInfo(false, "No reply from capture service")
            return runCatching {
                val o = JSONObject(s)
                StopInfo(
                    ok = o.optBoolean("ok"), error = if (o.has("error")) o.getString("error") else null,
                    durationUs = o.optLong("durationUs"), frames = o.optLong("frames"),
                    width = o.optInt("width"), height = o.optInt("height"), targetFps = o.optInt("targetFps"),
                )
            }.getOrElse { StopInfo(false, "Bad reply: ${it.message}") }
        }
    }
}
