package com.nymrec.recorder.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nymrec.recorder.backend.ProjectionBackend
import com.nymrec.recorder.backend.ShizukuHelper
import com.nymrec.recorder.core.CaptureMode
import com.nymrec.recorder.core.DeviceInfo
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.core.ResolutionPreset
import com.nymrec.recorder.core.VideoCodec
import com.nymrec.recorder.engine.Codecs
import com.nymrec.recorder.engine.EngineConfig
import com.nymrec.recorder.service.Phase
import com.nymrec.recorder.service.RecorderState
import com.nymrec.recorder.service.RecordingService
import com.nymrec.recorder.service.StartRecordingActivity
import com.nymrec.recorder.service.formatElapsed
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val FPS_PRESETS = listOf(30, 60, 90, 120, 144)
private val BITRATE_PRESETS = listOf(8, 16, 24, 40, 60, 100)

@Composable
fun RecordScreen(prefs: Prefs, status: StatusModel, pad: PaddingValues) {
    var showAdb by remember { mutableStateOf(false) }
    LazyColumn(contentPadding = pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { HeroCard(prefs, status) }
        item { ModeCard(prefs, status) { showAdb = true } }
        item { VideoCard(prefs, status) }
        item { CapabilityCard(prefs, status) }
        item { AudioCard(prefs) }
        item { ExtrasCard(prefs, status) }
    }
    if (showAdb) AdbGuideDialog(status) { showAdb = false }
}

@Composable
private fun HeroCard(prefs: Prefs, status: StatusModel) {
    val ctx = LocalContext.current
    val rec by RecorderState.status.collectAsState()
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(rec.phase, rec.paused) {
        while (rec.phase == Phase.RECORDING) { now = android.os.SystemClock.elapsedRealtime(); delay(200) }
    }
    val recording = rec.phase == Phase.RECORDING
    val busy = rec.phase == Phase.STARTING || rec.phase == Phase.STOPPING || rec.phase == Phase.COUNTDOWN

    GlassCard(strength = 1.1f) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val label = when (rec.phase) {
                Phase.IDLE -> "Ready · ${prefs.mode.title}"
                Phase.COUNTDOWN -> "Starting in ${rec.countdown}"
                Phase.STARTING -> "Starting capture…"
                Phase.RECORDING -> if (rec.paused) "Paused" else "Recording"
                Phase.STOPPING -> "Saving…"
            }
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Text(
                if (recording) formatElapsed(rec.elapsedMs(now)) else if (rec.phase == Phase.COUNTDOWN) rec.countdown.toString() else "00:00",
                fontSize = 46.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
            )
            AnimatedVisibility(recording && rec.summary.isNotEmpty()) {
                Text(rec.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                AnimatedVisibility(recording, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    RoundAction(if (rec.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (rec.paused) "Resume" else "Pause") {
                        RecordingService.togglePause(ctx)
                    }
                }
                RecordButton(recording || busy, enabled = rec.phase != Phase.STOPPING && rec.phase != Phase.STARTING) {
                    if (rec.active) RecordingService.stop(ctx)
                    else {
                        RecorderState.clearMessages()
                        if (prefs.mode == CaptureMode.SHIZUKU && !ShizukuHelper.granted()) {
                            if (ShizukuHelper.running()) ShizukuHelper.request()
                            else Toast.makeText(ctx, "Start the Shizuku app first, or pick another mode", Toast.LENGTH_LONG).show()
                        } else if (prefs.mode == CaptureMode.ADB && status.daemonUid == null) {
                            Toast.makeText(ctx, "ADB server not detected. Open the ADB guide.", Toast.LENGTH_LONG).show()
                        } else StartRecordingActivity.launch(ctx)
                    }
                }
                AnimatedVisibility(recording, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                    RoundAction(Icons.Rounded.Stop, "Stop") { RecordingService.stop(ctx) }
                }
            }
            rec.error?.let { Warning(it, Color(0xFFFF5A5F)) }
            rec.warnings.forEach { Warning(it) }
            if (rec.phase == Phase.IDLE && rec.lastSavedName != null && rec.error == null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF2EC27E).copy(alpha = 0.15f))
                        .clickable {
                            rec.lastSaved?.let { u ->
                                runCatching {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                }
                            }
                        }.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color(0xFF2EC27E), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Saved ${rec.lastSavedName}", style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RecordButton(active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "pulse")
    val pulse by t.animateFloat(1f, 1.18f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "s")
    val inner by animateFloatAsState(if (active) 0.42f else 0.72f, spring(dampingRatio = 0.55f, stiffness = 400f), label = "inner")
    val corner by animateFloatAsState(if (active) 22f else 50f, tween(300), label = "corner")
    val red = Color(0xFFFF3D6E)
    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        if (active) Box(Modifier.size(96.dp).scale(pulse).clip(CircleShape).background(red.copy(alpha = 0.18f)))
        Box(
            Modifier.size(88.dp).clip(CircleShape).border(3.dp, red.copy(alpha = 0.85f), CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size((88 * inner).dp).clip(RoundedCornerShape(corner.roundToInt()))
                    .background(Brush.linearGradient(listOf(Color(0xFFFF6A8E), red)))
            )
        }
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    Box(
        Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, desc, modifier = Modifier.size(26.dp)) }
}

@Composable
private fun ModeCard(prefs: Prefs, status: StatusModel, openAdb: () -> Unit) {
    val ctx = LocalContext.current
    val rec by RecorderState.status.collectAsState()
    GlassCard {
        SectionHeader(Icons.Rounded.Bolt, "Capture mode", prefs.mode.subtitle)
        ChipGroup(
            CaptureMode.entries.toList(), { it == prefs.mode }, { it.title },
            enabled = { !rec.active },
            badge = { m ->
                when (m) {
                    CaptureMode.SHIZUKU -> if (status.shizukuGranted) "●" else null
                    CaptureMode.ROOT -> if (status.rootAvailable) "●" else null
                    CaptureMode.ADB -> if (status.daemonUid != null) "●" else null
                    CaptureMode.STANDARD -> "60"
                }
            },
        ) { prefs.mode = it }
        Spacer(Modifier.height(12.dp))
        when (prefs.mode) {
            CaptureMode.SHIZUKU -> {
                when {
                    !status.shizukuRunning -> StatusDot(false, "Shizuku is not running")
                    status.shizukuOld -> StatusDot(false, "Shizuku is too old (needs v11+)")
                    !status.shizukuGranted -> StatusDot(null, "Shizuku running · permission needed")
                    else -> StatusDot(true, "Shizuku ready · runs as ${uidName(status.shizukuUid)}")
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.shizukuRunning && !status.shizukuGranted) FilledTonalButton(onClick = { ShizukuHelper.request() }) { Text("Grant permission") }
                    if (!status.shizukuRunning) OutlinedButton(onClick = {
                        val i = ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
                        runCatching { ctx.startActivity(i) }
                    }) { Text("Open Shizuku") }
                    OutlinedButton(onClick = { status.refresh() }) { Text("Refresh") }
                }
            }
            CaptureMode.ROOT -> {
                if (status.daemonUid != null) StatusDot(true, "Capture server running as ${uidName(status.daemonUid!!)}")
                else StatusDot(if (status.rootAvailable) null else false, if (status.rootAvailable) "su binary found · server starts on record" else "No su binary found")
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(enabled = !status.checking, onClick = {
                    status.startRoot { err -> Toast.makeText(ctx, err ?: "Root server started", Toast.LENGTH_SHORT).show() }
                }) { Text(if (status.checking) "Working…" else "Grant root & start server") }
            }
            CaptureMode.ADB -> {
                if (status.daemonUid != null) StatusDot(true, "ADB capture server connected (${uidName(status.daemonUid!!)})")
                else StatusDot(false, "Server not running. Start it from a computer or with wireless debugging.")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = openAdb) { Text("ADB setup guide") }
                    OutlinedButton(onClick = { status.refresh() }) { Text("Check again") }
                }
            }
            CaptureMode.STANDARD -> {
                StatusDot(true, "Always available · asks for screen-capture consent")
                Text(
                    "No privileges: limited to ${ProjectionBackend.FPS_CAP} fps, no show-touches toggle, internal audio only from apps that allow capture (Android 10+).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

private fun uidName(uid: Int) = when (uid) { 0 -> "root"; 2000 -> "shell"; else -> "uid $uid" }

@Composable
private fun VideoCard(prefs: Prefs, status: StatusModel) {
    var customFps by remember { mutableStateOf(false) }
    var customBitrate by remember { mutableStateOf(false) }
    var customRes by remember { mutableStateOf(false) }
    val rec by RecorderState.status.collectAsState()
    val locked = rec.active
    val d = status.display
    GlassCard {
        SectionHeader(Icons.Rounded.Videocam, "Video", "Applies to the next recording")
        Label("Resolution")
        ChipGroup(ResolutionPreset.entries.toList(), { it == prefs.resolution },
            { if (it == ResolutionPreset.CUSTOM && prefs.resolution == it) "${prefs.customShortSide}p" else it.label },
            enabled = { !locked && (it.shortSide <= minOf(d.width, d.height)) },
            badge = { if (it == ResolutionPreset.NATIVE) "${minOf(d.width, d.height)}p" else null },
        ) { if (it == ResolutionPreset.CUSTOM) customRes = true else prefs.resolution = it }

        Label("Frame rate")
        val maxHz = d.maxHz
        ChipGroup(FPS_PRESETS + listOf(-1), { if (it == -1) prefs.fpsCustom else !prefs.fpsCustom && prefs.fps == it },
            { if (it == -1) (if (prefs.fpsCustom) "${prefs.fps} fps" else "Custom") else "$it" },
            enabled = { !locked },
            badge = { if (it > 0 && it <= maxHz && d.refreshRates.contains(it)) "Hz" else null },
        ) { if (it == -1) customFps = true else { prefs.fps = it; prefs.fpsCustom = false } }

        Label("Bitrate")
        ChipGroup(BITRATE_PRESETS + listOf(-1), { if (it == -1) prefs.bitrateMbps !in BITRATE_PRESETS else prefs.bitrateMbps == it },
            { if (it == -1) (if (prefs.bitrateMbps !in BITRATE_PRESETS) "${prefs.bitrateMbps} Mbps" else "Custom") else "$it Mbps" },
            enabled = { !locked },
        ) { if (it == -1) customBitrate = true else prefs.bitrateMbps = it }

        Label("Codec")
        val avail = remember { VideoCodec.entries.associateWith { c -> if (c == VideoCodec.AV1) Codecs.hasHardwareEncoder(c.mime) else Codecs.encodersFor(c.mime).isNotEmpty() } }
        val hw = remember { VideoCodec.entries.associateWith { Codecs.hasHardwareEncoder(it.mime) } }
        ChipGroup(VideoCodec.entries.toList(), { it == prefs.codec }, { it.label },
            enabled = { !locked && avail[it] == true },
            badge = { if (avail[it] != true) "n/a" else if (hw[it] == true) "HW" else "SW" },
        ) { prefs.codec = it }

        Label("Orientation")
        ChipGroup(listOf(0, 1, 2), { it == prefs.orientation }, { listOf("Auto", "Portrait", "Landscape")[it] }, enabled = { !locked }) { prefs.orientation = it }
    }
    if (customFps) NumberDialog("Custom frame rate", prefs.fps, 1..240, "fps", { customFps = false }) { prefs.fps = it; prefs.fpsCustom = true; customFps = false }
    if (customBitrate) NumberDialog("Custom bitrate", prefs.bitrateMbps, 1..400, "Mbps", { customBitrate = false }) { prefs.bitrateMbps = it; customBitrate = false }
    if (customRes) NumberDialog("Custom resolution (short edge)", prefs.customShortSide, 144..minOf(d.width, d.height), "px", { customRes = false }) {
        prefs.customShortSide = it; prefs.resolution = ResolutionPreset.CUSTOM; customRes = false
    }
}

@Composable
private fun CapabilityCard(prefs: Prefs, status: StatusModel) {
    val ctx = LocalContext.current
    val d = status.display
    val size = remember(prefs.shortSide, prefs.orientation, prefs.codec, d) { DeviceInfo.outputSize(ctx, prefs) }
    val caps = remember(size, prefs.codec) { Codecs.caps(prefs.codec.mime, size.first, size.second) }
    val fps = prefs.fps
    GlassCard {
        SectionHeader(Icons.Rounded.Speed, "Device capability", "Display ${d.width}×${d.height} · now ${d.currentHz.roundToInt()} Hz")
        Label("Display refresh rates")
        ChipGroup(d.refreshRates, { it == d.maxHz }, { "$it Hz" }) {}
        Label("Encoder for ${size.first}×${size.second}")
        if (caps == null) Text("No ${prefs.codec.label} encoder found", style = MaterialTheme.typography.bodyMedium)
        else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Memory, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("${caps.name} · ${if (caps.hardware) "hardware" else "software"}", style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric("Declared max", "${caps.maxFps.roundToInt()} fps")
                Metric("Measured", caps.achievableFps?.let { "${it.roundToInt()} fps" } ?: "—")
                Metric("Max bitrate", "${caps.maxBitrate / 1_000_000} Mbps")
            }
        }
        if (fps > d.maxHz) Warning("$fps fps is above the display's maximum ${d.maxHz} Hz; extra frames will be duplicates.")
        if (caps != null && fps > caps.maxFps + 0.5) Warning("$fps fps exceeds what the encoder declares (${caps.maxFps.roundToInt()} fps) at this size. Lower the resolution or fps.")
        else if (caps?.achievableFps != null && fps > caps.achievableFps * 1.1) Warning("The vendor measured ~${caps.achievableFps.roundToInt()} fps at this size; ${fps} fps may drop frames.")
        if (caps != null && prefs.bitrateMbps * 1_000_000 > caps.maxBitrate) Warning("Bitrate will be clamped to ${caps.maxBitrate / 1_000_000} Mbps.")
        if (prefs.mode == CaptureMode.STANDARD && fps > ProjectionBackend.FPS_CAP) Warning("Standard mode records at most ${ProjectionBackend.FPS_CAP} fps. Use Shizuku, Root or ADB for $fps fps.")
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun AudioCard(prefs: Prefs) {
    val rec by RecorderState.status.collectAsState()
    GlassCard {
        SectionHeader(Icons.Rounded.Audiotrack, "Audio", "AAC 48 kHz stereo")
        ChipGroup(listOf(EngineConfig.AUDIO_NONE, EngineConfig.AUDIO_INTERNAL, EngineConfig.AUDIO_MIC, EngineConfig.AUDIO_BOTH),
            { it == prefs.audio }, { listOf("None", "Internal", "Microphone", "Both (mixed)")[it] }, enabled = { !rec.active }) { prefs.audio = it }
        val internal = prefs.audio == EngineConfig.AUDIO_INTERNAL || prefs.audio == EngineConfig.AUDIO_BOTH
        val note = when {
            !internal -> null
            prefs.mode == CaptureMode.STANDARD && Build.VERSION.SDK_INT < 29 -> "Internal audio needs Android 10+ in Standard mode. Video will be recorded without it."
            prefs.mode != CaptureMode.STANDARD && Build.VERSION.SDK_INT < 30 -> "Internal audio in privileged modes needs Android 11+. Use Standard mode on Android 10, or record the microphone."
            prefs.mode != CaptureMode.STANDARD && Build.VERSION.SDK_INT < 33 -> "Android 11/12 captures the audio output through remote submix; the speaker may go quiet while recording."
            prefs.mode == CaptureMode.STANDARD -> "Apps can opt out of playback capture (e.g. some games and DRM video)."
            else -> null
        }
        note?.let { Warning(it) }
        if (prefs.audio == EngineConfig.AUDIO_BOTH) Text("Internal and microphone audio are mixed into one AAC track.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun ExtrasCard(prefs: Prefs, status: StatusModel) {
    val ctx = LocalContext.current
    val privileged = prefs.mode != CaptureMode.STANDARD
    GlassCard {
        SectionHeader(Icons.Rounded.Tune, "Controls")
        SwitchRow("Show touches", if (privileged) "Toggles the system setting during recording" else "Needs Shizuku, Root or ADB", prefs.showTouches && privileged, enabled = privileged) { prefs.showTouches = it }
        SwitchRow("Hold high refresh rate", if (privileged) "Pins the panel to the chosen fps while recording, restored after" else "Needs Shizuku, Root or ADB",
            prefs.forceHighRefresh && privileged, enabled = privileged) { prefs.forceHighRefresh = it }
        SwitchRow("Floating bubble", if (status.overlayGranted) "Timer, pause and stop on top of other apps" else "Tap to allow display over other apps",
            prefs.overlayBubble && status.overlayGranted) {
            if (!status.overlayGranted) runCatching {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
            } else prefs.overlayBubble = it
        }
        SwitchRow("Stop when screen turns off", null, prefs.stopOnScreenOff) { prefs.stopOnScreenOff = it }
        Label("Countdown")
        ChipGroup(listOf(0, 3, 5, 10), { it == prefs.countdown }, { if (it == 0) "Off" else "${it}s" }) { prefs.countdown = it }
    }
}
