package com.nymrec.recorder.service

import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Phase { IDLE, COUNTDOWN, STARTING, RECORDING, STOPPING }

data class RecStatus(
    val phase: Phase = Phase.IDLE,
    val countdown: Int = 0,
    val paused: Boolean = false,
    /** elapsedRealtime at start, minus accumulated pauses. */
    val baseRealtime: Long = 0,
    val pausedAt: Long = 0,
    val mode: String = "",
    val summary: String = "",
    val warnings: List<String> = emptyList(),
    val error: String? = null,
    val lastSaved: Uri? = null,
    val lastSavedName: String? = null,
) {
    val active: Boolean get() = phase != Phase.IDLE
    fun elapsedMs(now: Long = SystemClock.elapsedRealtime()): Long = when {
        phase != Phase.RECORDING -> 0
        paused -> pausedAt - baseRealtime
        else -> now - baseRealtime
    }
}

/** Process-wide recording status observed by the UI, the overlay, the tile and notifications. */
object RecorderState {
    private val _s = MutableStateFlow(RecStatus())
    val status: StateFlow<RecStatus> = _s.asStateFlow()
    val value: RecStatus get() = _s.value
    fun update(f: (RecStatus) -> RecStatus) { _s.value = f(_s.value) }
    fun clearMessages() = update { it.copy(error = null, warnings = emptyList()) }
}

fun formatElapsed(ms: Long): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
}
