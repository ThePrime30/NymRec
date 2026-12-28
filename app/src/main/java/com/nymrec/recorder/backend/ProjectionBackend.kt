package com.nymrec.recorder.backend

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Surface
import com.nymrec.recorder.core.DeviceInfo
import com.nymrec.recorder.engine.AudioPipeline
import com.nymrec.recorder.engine.CaptureEngine
import com.nymrec.recorder.engine.DisplaySource
import com.nymrec.recorder.engine.EngineConfig
import com.nymrec.recorder.engine.StartInfo
import com.nymrec.recorder.engine.StopInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Unprivileged fallback: MediaProjection virtual display + AudioPlaybackCapture, in-process. */
class ProjectionBackend(private val ctx: Context, private val projection: MediaProjection) : CaptureBackend {
    companion object { const val FPS_CAP = 60 }

    private var engine: CaptureEngine? = null
    private var out: ParcelFileDescriptor? = null

    private inner class ProjectionSource(private val dpi: Int) : DisplaySource {
        private var vd: VirtualDisplay? = null
        override val pathName = "MediaProjection"
        override fun displaySize(): Pair<Int, Int> = DeviceInfo.display(ctx).let { it.width to it.height }
        override fun attach(surface: Surface, width: Int, height: Int) {
            vd = projection.createVirtualDisplay(
                "NymRec", width, height, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
            ) ?: error("createVirtualDisplay returned null")
        }
        override fun release() { runCatching { vd?.release() }; vd = null }
    }

    @SuppressLint("MissingPermission")
    private fun audio(mode: Int, warnings: MutableList<String>): List<AudioRecord> {
        val list = ArrayList<AudioRecord>()
        val mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!mic) { warnings += "Microphone permission missing: recording without audio"; return list }
        val buf = AudioPipeline.minBuffer().coerceAtLeast(4096) * 8
        if (mode == EngineConfig.AUDIO_INTERNAL || mode == EngineConfig.AUDIO_BOTH) {
            if (Build.VERSION.SDK_INT >= 29) runCatching {
                val conf = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                AudioRecord.Builder().setAudioFormat(AudioPipeline.format()).setBufferSizeInBytes(buf)
                    .setAudioPlaybackCaptureConfig(conf).build().also { check(it.state == AudioRecord.STATE_INITIALIZED) }
            }.onSuccess { list += it }.onFailure { warnings += "Internal audio unavailable: ${it.message}" }
            else warnings += "Internal audio needs Android 10+ in Standard mode (or use Shizuku/Root/ADB on 11+)"
        }
        if (mode == EngineConfig.AUDIO_MIC || mode == EngineConfig.AUDIO_BOTH) runCatching {
            AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.MIC).setAudioFormat(AudioPipeline.format())
                .setBufferSizeInBytes(buf).build().also { check(it.state == AudioRecord.STATE_INITIALIZED) }
        }.onSuccess { list += it }.onFailure { warnings += "Microphone unavailable: ${it.message}" }
        return list
    }

    override suspend fun start(cfg: EngineConfig, out: ParcelFileDescriptor): StartInfo = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= 34) {
            // Android 14 requires a registered callback before createVirtualDisplay.
            withContext(Dispatchers.Main) {
                projection.registerCallback(object : MediaProjection.Callback() {}, Handler(Looper.getMainLooper()))
            }
        }
        val capped = cfg.copy(fps = cfg.fps.coerceAtMost(FPS_CAP))
        val e = CaptureEngine(capped, ProjectionSource(cfg.densityDpi), { w -> audio(cfg.audio, w) })
        val r = try { e.start(out.fileDescriptor) } catch (t: Throwable) { StartInfo.fail(t.message ?: "start failed") }
        if (r.ok) {
            engine = e; this@ProjectionBackend.out = out
            if (cfg.fps > FPS_CAP) return@withContext r.copy(warnings = listOf("Standard mode is limited to $FPS_CAP fps") + r.warnings)
        }
        r
    }

    override suspend fun pause() { engine?.pause() }
    override suspend fun resume() { engine?.resume() }
    override suspend fun stop(): StopInfo = withContext(Dispatchers.IO) {
        val r = engine?.stop() ?: StopInfo(false, "Not recording")
        engine = null
        r
    }

    override fun close() { runCatching { projection.stop() } }
}
