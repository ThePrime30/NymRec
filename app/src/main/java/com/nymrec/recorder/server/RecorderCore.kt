package com.nymrec.recorder.server

import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import com.nymrec.recorder.engine.CaptureEngine
import com.nymrec.recorder.engine.EngineConfig
import com.nymrec.recorder.engine.StartInfo
import com.nymrec.recorder.engine.StopInfo
import org.json.JSONArray
import org.json.JSONObject

/** Runs `settings` as the privileged uid and restores the previous values afterwards. */
class SystemTweaks {
    private val saved = LinkedHashMap<String, String?>() // "namespace key" -> previous value

    private fun sh(vararg cmd: String): String = runCatching {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor(); out
    }.getOrDefault("")

    private fun get(ns: String, key: String): String? = sh("settings", "get", ns, key).takeIf { it.isNotEmpty() && it != "null" }

    fun put(ns: String, key: String, value: String) {
        val id = "$ns $key"
        if (!saved.containsKey(id)) saved[id] = get(ns, key)
        sh("settings", "put", ns, key, value)
    }

    fun restore() {
        for ((id, v) in saved.entries.reversed()) {
            val (ns, key) = id.split(" ", limit = 2)
            if (v == null) sh("settings", "delete", ns, key) else sh("settings", "put", ns, key, v)
        }
        saved.clear()
    }
}

/**
 * The privileged recorder used by both transports (Shizuku Binder and root/ADB socket).
 * One recording at a time.
 */
class RecorderCore {
    private val tag = "NymRecCore"
    private var engine: CaptureEngine? = null
    private var pfd: ParcelFileDescriptor? = null
    private var tweaks: SystemTweaks? = null
    private var audio: PrivilegedAudio? = null
    private var startedAt = 0L

    @Synchronized
    fun probe(): String {
        val inf = MirrorDisplay.info(0)
        return JSONObject().apply {
            put("ok", true)
            put("uid", Process.myUid())
            put("sdk", Build.VERSION.SDK_INT)
            put("version", VERSION)
            put("recording", engine?.isRunning == true)
            inf?.let { put("width", it.w); put("height", it.h); put("modes", JSONArray(it.modes.map { m -> m.toDouble() })) }
        }.toString()
    }

    @Synchronized
    fun start(configJson: String, out: ParcelFileDescriptor): String {
        if (engine?.isRunning == true) return StartInfo.fail("Already recording").toJson()
        val cfg = runCatching { EngineConfig.fromJson(configJson) }.getOrElse { return StartInfo.fail("Bad config").toJson() }
        val t = SystemTweaks()
        if (cfg.showTouches) runCatching { t.put("system", "show_touches", "1") }
        val warnings = ArrayList<String>()
        if (cfg.forceHighRefresh && cfg.fps > 60) {
            val modes = MirrorDisplay.info(cfg.displayId)?.modes.orEmpty()
            val target = modes.filter { it >= cfg.fps - 0.5f }.minOrNull() ?: modes.maxOrNull()
            if (target != null && target > 60.5f) {
                val v = "%.1f".format(java.util.Locale.US, target)
                runCatching { t.put("system", "peak_refresh_rate", v); t.put("system", "min_refresh_rate", v) }
            }
        }
        val pa = PrivilegedAudio()
        val e = CaptureEngine(cfg, MirrorDisplay(cfg.displayId, cfg.nativeWidth, cfg.nativeHeight),
            audioFactory = { w -> pa.create(cfg.audio, w) }, audioRelease = { pa.release() })
        val info = try { e.start(out.fileDescriptor) } catch (th: Throwable) {
            Log.e(tag, "start", th); StartInfo.fail(th.message ?: th.javaClass.simpleName)
        }
        if (!info.ok) {
            t.restore(); pa.release(); runCatching { out.close() }
            return info.toJson()
        }
        engine = e; pfd = out; tweaks = t; audio = pa; startedAt = System.currentTimeMillis()
        return info.copy(warnings = warnings + info.warnings).toJson()
    }

    @Synchronized fun pause(): String { engine?.pause(); return status() }
    @Synchronized fun resume(): String { engine?.resume(); return status() }

    @Synchronized
    fun stop(): String {
        val e = engine ?: return StopInfo(false, "Not recording").toJson()
        val r = runCatching { e.stop() }.getOrElse { StopInfo(false, it.message) }
        engine = null
        runCatching { pfd?.close() }; pfd = null
        tweaks?.restore(); tweaks = null
        audio?.release(); audio = null
        return r.toJson()
    }

    @Synchronized
    fun status(): String = JSONObject().apply {
        val e = engine
        put("recording", e?.isRunning == true)
        put("paused", e?.isPaused == true)
        put("elapsedUs", e?.elapsedUs() ?: 0L)
    }.toString()

    companion object { const val VERSION = 1 }
}
