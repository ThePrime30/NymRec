package com.nymrec.recorder.engine

import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import java.io.FileDescriptor

/** Where frames come from: a privileged display mirror or a MediaProjection virtual display. */
interface DisplaySource {
    /** Human-readable name of the path used (for diagnostics). */
    val pathName: String
    /** Current logical size of the source display (rotation applied). */
    fun displaySize(): Pair<Int, Int>
    fun attach(surface: Surface, width: Int, height: Int)
    /** Called periodically from the encoder thread (rotation tracking etc.). */
    fun tick() {}
    fun release()
}

/**
 * Screen -> MediaCodec (surface input) -> MP4, with optional AAC audio.
 * Used inside the privileged process (Shizuku / root / ADB) and in-app for MediaProjection mode.
 */
class CaptureEngine(
    private val cfg: EngineConfig,
    private val display: DisplaySource,
    /** Creates the AudioRecord sources for cfg.audio; may return fewer (with warnings). */
    private val audioFactory: (warnings: MutableList<String>) -> List<AudioRecord>,
    private val audioRelease: () -> Unit = {},
) {
    private val tag = "NymRecEngine"
    private var codec: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var writer: Mp4Writer? = null
    private var audio: AudioPipeline? = null
    private val timeline = Timeline()
    @Volatile private var running = false
    private var videoThread: Thread? = null
    private var width = 0
    private var height = 0
    @Volatile private var waitKeyFrame = true
    @Volatile private var fatal: String? = null

    val isPaused get() = timeline.paused
    val isRunning get() = running
    fun elapsedUs() = timeline.elapsedUs()

    fun start(fd: FileDescriptor): StartInfo {
        val warnings = ArrayList<String>()
        val (dw, dh) = display.displaySize().let {
            if (it.first > 0 && it.second > 0) it else cfg.nativeWidth to cfg.nativeHeight
        }
        var mime = cfg.mime
        if (Codecs.encodersFor(mime).isEmpty() || (mime == EngineConfig.MIME_AV1 && !Codecs.hasHardwareEncoder(mime))) {
            warnings += "${short(mime)} encoder not available, using H.264"
            mime = EngineConfig.MIME_AVC
        }
        val size = Codecs.computeSize(dw, dh, cfg.shortSide, cfg.orientation, mime)
        width = size.first; height = size.second
        val info = Codecs.pick(mime, width, height) ?: return StartInfo.fail("No encoder for $mime")
        val caps = Codecs.caps(mime, width, height)
        if (caps != null && cfg.fps > caps.maxFps + 0.5) warnings += "Encoder declares max ${caps.maxFps.toInt()} fps at ${width}x$height; frames may be dropped"

        val c = MediaCodec.createByCodecName(info.name)
        var bitrate = cfg.bitrate
        caps?.let { if (bitrate > it.maxBitrate) { bitrate = it.maxBitrate; warnings += "Bitrate clamped to ${it.maxBitrate / 1_000_000} Mbps" } }
        val attempts = listOf(true, false)
        var configured = false
        var lastErr: Throwable? = null
        for (full in attempts) {
            try {
                c.configure(videoFormat(mime, bitrate, full), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                configured = true
                if (!full) warnings += "Encoder rejected realtime/operating-rate hints; using basic config"
                break
            } catch (t: Throwable) { lastErr = t; runCatching { c.reset() } }
        }
        if (!configured) { c.release(); return StartInfo.fail("Encoder configure failed: ${lastErr?.message}") }
        codec = c
        inputSurface = c.createInputSurface()
        c.start()

        val audioSources = if (cfg.audio != EngineConfig.AUDIO_NONE) runCatching { audioFactory(warnings) }
            .getOrElse { warnings += "Audio unavailable: ${it.message}"; emptyList() } else emptyList()
        val w = Mp4Writer(fd, audioSources.isNotEmpty())
        writer = w

        timeline.begin()
        try {
            display.attach(inputSurface!!, width, height)
        } catch (t: Throwable) {
            Log.e(tag, "attach", t)
            audioSources.forEach { runCatching { it.release() } }
            runCatching { c.stop() }; c.release(); w.finish()
            return StartInfo.fail("Could not capture the display: ${t.message ?: t.javaClass.simpleName}")
        }

        running = true
        runCatching { c.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
        if (audioSources.isNotEmpty()) {
            try {
                audio = AudioPipeline(audioSources, w, timeline, cfg.audioBitrate, audioRelease).also { it.start() }
            } catch (t: Throwable) {
                warnings += "Audio failed to start: ${t.message}"; w.dropAudio(); audio = null
            }
        }
        videoThread = Thread({ videoLoop(c, w) }, "nymrec-video").apply { priority = Thread.MAX_PRIORITY; start() }
        val audioLabel = when {
            audio == null -> "none"
            else -> when (cfg.audio) { EngineConfig.AUDIO_INTERNAL -> "internal"; EngineConfig.AUDIO_MIC -> "mic"; else -> if (audioSources.size == 2) "internal+mic" else "partial" }
        }
        return StartInfo(true, null, width, height, cfg.fps, info.name, mime, audioLabel, display.pathName, warnings)
    }

    private fun short(m: String) = when (m) { EngineConfig.MIME_HEVC -> "HEVC"; EngineConfig.MIME_AV1 -> "AV1"; else -> "H.264" }

    private fun videoFormat(mime: String, bitrate: Int, full: Boolean) = MediaFormat.createVideoFormat(mime, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        setInteger(MediaFormat.KEY_FRAME_RATE, cfg.fps)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, cfg.iFrameIntervalSec)
        // Re-emit the last frame when the screen is static so the stream keeps a steady cadence.
        setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / cfg.fps.coerceAtLeast(1) * 4)
        if (Build.VERSION.SDK_INT >= 29) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, cfg.fps.toFloat())
        if (full) {
            setInteger(MediaFormat.KEY_PRIORITY, 0) // 0 = realtime
            setInteger(MediaFormat.KEY_OPERATING_RATE, cfg.fps)
            if (Build.VERSION.SDK_INT >= 28 && mime != EngineConfig.MIME_AV1) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
        }
    }

    private fun videoLoop(c: MediaCodec, w: Mp4Writer) {
        val info = MediaCodec.BufferInfo()
        var lastTick = 0L
        try {
            while (true) {
                val now = System.currentTimeMillis()
                if (now - lastTick > 250) { lastTick = now; runCatching { display.tick() } }
                val i = c.dequeueOutputBuffer(info, 20_000)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { w.addVideo(c.outputFormat); continue }
                if (i < 0) { if (!running && i == MediaCodec.INFO_TRY_AGAIN_LATER && eosSent && now - eosAt > 2500) break; continue }
                val buf = c.getOutputBuffer(i)
                val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                val cfgBuf = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                if (buf != null && !cfgBuf && info.size > 0) {
                    val mapped = timeline.map(info.presentationTimeUs)
                    val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    if (mapped >= 0) {
                        if (waitKeyFrame && key) waitKeyFrame = false
                        if (!waitKeyFrame) { info.presentationTimeUs = mapped; w.write(true, buf, info) }
                    }
                }
                c.releaseOutputBuffer(i, false)
                if (eos) break
            }
        } catch (t: Throwable) {
            Log.e(tag, "video loop", t); fatal = t.message ?: t.javaClass.simpleName
        }
    }

    @Volatile private var eosSent = false
    @Volatile private var eosAt = 0L

    fun pause() {
        if (!running || timeline.paused) return
        timeline.pause()
        codec?.let { runCatching { it.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_SUSPEND, 1) }) } }
    }

    fun resume() {
        if (!running || !timeline.paused) return
        timeline.resume()
        waitKeyFrame = true
        codec?.let {
            runCatching { it.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_SUSPEND, 0) }) }
            runCatching { it.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
        }
    }

    fun stop(): StopInfo {
        if (!running) return StopInfo(false, "Not recording")
        if (timeline.paused) resume()
        val elapsed = timeline.elapsedUs()
        running = false
        audio?.let { runCatching { it.stop() } }
        audio = null
        codec?.let { c ->
            runCatching { c.signalEndOfInputStream() }
            eosSent = true; eosAt = System.currentTimeMillis()
        }
        videoThread?.join(4000)
        runCatching { display.release() }
        codec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        codec = null
        runCatching { inputSurface?.release() }
        val w = writer
        val frames = w?.videoFrames ?: 0
        val dur = (w?.lastPtsUs ?: 0).takeIf { it > 0 } ?: elapsed
        val ok = w?.finish() ?: false
        writer = null
        if (!ok) return StopInfo(false, fatal ?: "No video frames were captured", 0, 0, width, height, cfg.fps)
        return StopInfo(true, null, dur, frames, width, height, cfg.fps)
    }
}
