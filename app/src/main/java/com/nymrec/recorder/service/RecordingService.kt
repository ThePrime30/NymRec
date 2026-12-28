package com.nymrec.recorder.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.nymrec.recorder.MainActivity
import com.nymrec.recorder.R
import com.nymrec.recorder.backend.CaptureBackend
import com.nymrec.recorder.backend.DaemonBackend
import com.nymrec.recorder.backend.ProjectionBackend
import com.nymrec.recorder.backend.ShizukuBackend
import com.nymrec.recorder.core.CaptureMode
import com.nymrec.recorder.core.DeviceInfo
import com.nymrec.recorder.core.FileNamer
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.core.RecMeta
import com.nymrec.recorder.core.RecOutput
import com.nymrec.recorder.core.Recordings
import com.nymrec.recorder.engine.EngineConfig
import com.nymrec.recorder.engine.StartInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Foreground service that owns a recording: countdown, backend, overlay, notification, saving. */
class RecordingService : Service() {
    companion object {
        const val ACTION_START = "com.nymrec.recorder.START"
        const val ACTION_STOP = "com.nymrec.recorder.STOP"
        const val ACTION_TOGGLE_PAUSE = "com.nymrec.recorder.TOGGLE_PAUSE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val CH_REC = "recording"
        const val CH_SAVED = "saved"
        private const val NOTIF_ID = 42
        private const val NOTIF_SAVED = 43

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_REC, "Recording controls", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while NymRec is recording"; setShowBadge(false)
            })
            nm.createNotificationChannel(NotificationChannel(CH_SAVED, "Saved recordings", NotificationManager.IMPORTANCE_DEFAULT))
        }

        fun stop(ctx: Context) { ctx.startService(Intent(ctx, RecordingService::class.java).setAction(ACTION_STOP)) }
        fun togglePause(ctx: Context) { ctx.startService(Intent(ctx, RecordingService::class.java).setAction(ACTION_TOGGLE_PAUSE)) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var prefs: Prefs
    private var backend: CaptureBackend? = null
    private var output: RecOutput? = null
    private var overlay: OverlayBubble? = null
    private var startJob: Job? = null
    private var ticker: Job? = null
    private var mode = CaptureMode.STANDARD
    private var cfg: EngineConfig? = null
    private var info: StartInfo? = null
    private var screenOffRegistered = false

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (i.action == Intent.ACTION_SCREEN_OFF) scope.launch { stopRecording() } }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs.get(this)
        channels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> scope.launch { stopRecording() }
            ACTION_TOGGLE_PAUSE -> scope.launch { togglePause() }
            else -> if (!RecorderState.value.active) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        if (RecorderState.value.active) return
        mode = prefs.mode
        val needMic = prefs.audio == EngineConfig.AUDIO_MIC || prefs.audio == EngineConfig.AUDIO_BOTH
        val micGranted = checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        var type = 0
        if (Build.VERSION.SDK_INT >= 29) {
            type = if (mode == CaptureMode.STANDARD) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                    (if (needMic && micGranted && Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            } else if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        }
        RecorderState.update { RecStatus(phase = Phase.STARTING, mode = mode.title, lastSaved = it.lastSaved, lastSavedName = it.lastSavedName) }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("Preparing…", false, null), type)
        } catch (t: Throwable) {
            fail("Could not start the recording service: ${t.message}"); return
        }
        val code = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val data: Intent? = intent.getParcelableExtra(EXTRA_RESULT_DATA)
        startJob = scope.launch { runStart(code, data) }
    }

    private suspend fun runStart(resultCode: Int, data: Intent?) {
        // Projection token must be consumed right away (Android 14 rule), before the countdown.
        val b: CaptureBackend = when (mode) {
            CaptureMode.SHIZUKU -> ShizukuBackend(this)
            CaptureMode.ROOT -> DaemonBackend(this, root = true)
            CaptureMode.ADB -> DaemonBackend(this, root = false)
            CaptureMode.STANDARD -> {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                val proj = runCatching { if (data != null) mpm.getMediaProjection(resultCode, data) else null }.getOrNull()
                    ?: return fail("Screen capture permission was not granted")
                ProjectionBackend(this, proj)
            }
        }
        backend = b

        val n = prefs.countdown
        if (n > 0) {
            overlay = overlay ?: OverlayBubble(this, { stop(this) }, { togglePause(this) })
            for (i in n downTo 1) {
                RecorderState.update { it.copy(phase = Phase.COUNTDOWN, countdown = i) }
                overlay?.showCountdown(i)
                notify(buildNotification("Starting in $i…", false, null))
                delay(1000)
            }
            overlay?.hideCountdown()
            delay(150) // let the countdown overlay leave the screen
        }
        RecorderState.update { it.copy(phase = Phase.STARTING, countdown = 0) }

        val d = DeviceInfo.display(this)
        val config = prefs.engineConfig(d.width, d.height, d.dpi, if (mode == CaptureMode.STANDARD) ProjectionBackend.FPS_CAP else Int.MAX_VALUE)
        cfg = config
        val (pw, ph) = DeviceInfo.outputSize(this, prefs)
        val name = FileNamer.format(prefs.fileNameFormat, "${minOf(pw, ph)}p", config.fps, mode.title, prefs.codec.name)
        val out = try { withContext(Dispatchers.IO) { Recordings.create(this@RecordingService, name) } }
        catch (t: Throwable) { return fail("Cannot create the output file: ${t.message}") }
        output = out

        val r = b.start(config, out.pfd)
        if (!r.ok) {
            withContext(Dispatchers.IO) { Recordings.finish(this@RecordingService, out, false, null) }
            output = null
            return fail(r.error ?: "Recording failed to start")
        }
        info = r
        val now = SystemClock.elapsedRealtime()
        val summary = "${r.width}×${r.height} · ${r.fps} fps · ${codecLabel(r.mime)}" + if (r.audio != "none") " · ${r.audio}" else ""
        RecorderState.update { it.copy(phase = Phase.RECORDING, baseRealtime = now, paused = false, summary = summary, warnings = r.warnings, error = null) }
        if (prefs.overlayBubble) {
            overlay = overlay ?: OverlayBubble(this, { stop(this) }, { togglePause(this) })
            overlay?.show()
        } else { overlay?.hide(); overlay = null }
        if (prefs.stopOnScreenOff) {
            ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
            screenOffRegistered = true
        }
        notify(buildNotification(summary, false, now))
        refreshTile()
        if (r.warnings.isNotEmpty()) Toast.makeText(this, r.warnings.first(), Toast.LENGTH_LONG).show()
        ticker = scope.launch {
            while (isActive) {
                val s = RecorderState.value
                overlay?.update(s.elapsedMs(), s.paused)
                delay(250)
            }
        }
    }

    private fun codecLabel(mime: String) = when (mime) { EngineConfig.MIME_HEVC -> "HEVC"; EngineConfig.MIME_AV1 -> "AV1"; else -> "H.264" }

    private suspend fun togglePause() {
        val s = RecorderState.value
        if (s.phase != Phase.RECORDING) return
        val b = backend ?: return
        if (s.paused) {
            b.resume()
            val now = SystemClock.elapsedRealtime()
            RecorderState.update { it.copy(paused = false, baseRealtime = it.baseRealtime + (now - it.pausedAt)) }
            notify(buildNotification(s.summary, false, RecorderState.value.baseRealtime))
        } else {
            b.pause()
            RecorderState.update { it.copy(paused = true, pausedAt = SystemClock.elapsedRealtime()) }
            notify(buildNotification("Paused · ${formatElapsed(RecorderState.value.elapsedMs())}", true, null))
        }
        overlay?.update(RecorderState.value.elapsedMs(), RecorderState.value.paused)
    }

    private suspend fun stopRecording() {
        val s = RecorderState.value
        if (s.phase == Phase.COUNTDOWN || (s.phase == Phase.STARTING && info == null)) {
            startJob?.cancel()
            output?.let { o -> withContext(Dispatchers.IO) { Recordings.finish(this@RecordingService, o, false, null) } }
            output = null
            cleanup(); RecorderState.update { RecStatus(lastSaved = it.lastSaved, lastSavedName = it.lastSavedName) }
            stopSelf(); return
        }
        if (s.phase != Phase.RECORDING) return
        RecorderState.update { it.copy(phase = Phase.STOPPING) }
        ticker?.cancel()
        overlay?.hide()
        notify(buildNotification("Saving…", false, null))
        val b = backend
        val r = b?.stop()
        b?.close()
        backend = null
        val out = output
        output = null
        var saved: Uri? = null
        if (out != null) {
            val ok = r?.ok == true
            val meta = if (ok && r != null) RecMeta(r.targetFps, r.avgFps, mode.title, codecLabel(info?.mime ?: "")) else null
            saved = withContext(Dispatchers.IO) { runCatching { Recordings.finish(this@RecordingService, out, ok, meta) }.getOrNull() }
        }
        cleanup()
        if (saved != null && r != null) {
            RecorderState.update { RecStatus(lastSaved = saved, lastSavedName = out?.displayName) }
            postSaved(saved, out?.displayName ?: "Recording", r.durationUs / 1000, r.avgFps)
        } else {
            RecorderState.update { RecStatus(error = r?.error ?: "Recording failed", lastSaved = it.lastSaved, lastSavedName = it.lastSavedName) }
        }
        refreshTile()
        stopSelf()
    }

    private fun cleanup() {
        ticker?.cancel(); ticker = null
        overlay?.hide(); overlay = null
        if (screenOffRegistered) { runCatching { unregisterReceiver(screenOff) }; screenOffRegistered = false }
        info = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun fail(msg: String) {
        backend?.close(); backend = null
        cleanup()
        RecorderState.update { RecStatus(error = msg, lastSaved = it.lastSaved, lastSavedName = it.lastSavedName) }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        refreshTile()
        stopSelf()
    }

    private fun refreshTile() {
        runCatching { TileService.requestListeningState(this, ComponentName(this, RecordTileService::class.java)) }
    }

    private fun pi(action: String, req: Int) = PendingIntent.getService(
        this, req, Intent(this, RecordingService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun buildNotification(text: String, paused: Boolean, chronoBase: Long?): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, CH_REC)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (paused) "NymRec · paused" else "NymRec · recording")
            .setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setColor(0xFFFF3D6E.toInt())
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (chronoBase != null) {
            b.setUsesChronometer(true).setShowWhen(true).setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - chronoBase))
        }
        if (RecorderState.value.phase == Phase.RECORDING) {
            b.addAction(if (paused) R.drawable.ic_play else R.drawable.ic_pause, if (paused) "Resume" else "Pause", pi(ACTION_TOGGLE_PAUSE, 1))
        }
        b.addAction(R.drawable.ic_stop, if (RecorderState.value.phase == Phase.COUNTDOWN) "Cancel" else "Stop", pi(ACTION_STOP, 2))
        return b.build()
    }

    private fun notify(n: Notification) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n) }
    }

    private fun postSaved(uri: Uri, name: String, durMs: Long, avgFps: Double) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val share = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share recording").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val n = NotificationCompat.Builder(this, CH_SAVED)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Recording saved")
            .setContentText("$name · ${formatElapsed(durMs)} · %.1f fps avg".format(avgFps))
            .setColor(0xFFFF3D6E.toInt())
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(this, 10, view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(R.drawable.ic_share, "Share", PendingIntent.getActivity(this, 11, share, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_SAVED, n) }
    }

    override fun onDestroy() {
        if (RecorderState.value.phase == Phase.RECORDING) {
            // Service torn down unexpectedly: finalize synchronously in the background.
            val b = backend; val out = output
            Thread {
                kotlinx.coroutines.runBlocking { runCatching { b?.stop() } }
                b?.close(); out?.let { Recordings.finish(applicationContext, it, true, null) }
            }.start()
            RecorderState.update { RecStatus() }
        }
        overlay?.hide()
        scope.cancel()
        super.onDestroy()
    }
}
