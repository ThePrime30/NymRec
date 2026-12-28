package com.nymrec.recorder.service

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.nymrec.recorder.R

/** Quick settings tile: start (via the trampoline activity) or stop a recording. */
class RecordTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val s = RecorderState.value
        tile.state = if (s.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = when (s.phase) {
            Phase.RECORDING -> if (s.paused) "Paused" else "Stop recording"
            Phase.COUNTDOWN -> "Starting…"
            Phase.STOPPING -> "Saving…"
            else -> "NymRec"
        }
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = if (s.phase == Phase.RECORDING) formatElapsed(s.elapsedMs()) else "Record screen"
        tile.icon = Icon.createWithResource(this, if (s.active) R.drawable.ic_stop else R.drawable.ic_record)
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (RecorderState.value.active) {
            RecordingService.stop(this)
            return
        }
        val i = Intent(this, StartRecordingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}
