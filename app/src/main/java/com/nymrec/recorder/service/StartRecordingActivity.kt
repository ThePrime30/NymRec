package com.nymrec.recorder.service

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.nymrec.recorder.MainActivity
import com.nymrec.recorder.backend.ShizukuHelper
import com.nymrec.recorder.core.CaptureMode
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.engine.EngineConfig

/**
 * Invisible trampoline used by the record button, the quick settings tile and shortcuts:
 * asks for whatever the chosen mode needs (mic, MediaProjection consent), then starts the service
 * while in the foreground (required for starting foreground services on Android 12+).
 */
class StartRecordingActivity : ComponentActivity() {
    companion object {
        fun launch(ctx: Context) {
            ctx.startActivity(Intent(ctx, StartRecordingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private lateinit var prefs: Prefs

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK && r.data != null) {
            startService(r.resultCode, r.data)
        } else {
            Toast.makeText(this, "Screen capture was cancelled", Toast.LENGTH_SHORT).show()
        }
        finish()
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { proceed() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs.get(this)
        if (RecorderState.value.active) { RecordingService.stop(this); finish(); return }
        val perms = ArrayList<String>()
        val audio = prefs.audio
        // Standard mode needs RECORD_AUDIO for any audio; privileged modes record as shell/root.
        val needsAudioPerm = audio != EngineConfig.AUDIO_NONE && prefs.mode == CaptureMode.STANDARD
        if (needsAudioPerm && !granted(Manifest.permission.RECORD_AUDIO)) perms += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS)) perms += Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT < 29 && !granted(Manifest.permission.WRITE_EXTERNAL_STORAGE)) perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
        if (perms.isNotEmpty() && savedInstanceState == null) permLauncher.launch(perms.toTypedArray()) else if (savedInstanceState == null) proceed()
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun proceed() {
        when (prefs.mode) {
            CaptureMode.STANDARD -> {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
                return
            }
            CaptureMode.SHIZUKU -> if (!ShizukuHelper.granted()) {
                Toast.makeText(this, "Shizuku is not running or not authorized", Toast.LENGTH_LONG).show()
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish(); return
            }
            else -> {}
        }
        startService(0, null)
        finish()
    }

    private fun startService(code: Int, data: Intent?) {
        val i = Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START)
        if (data != null) i.putExtra(RecordingService.EXTRA_RESULT_CODE, code).putExtra(RecordingService.EXTRA_RESULT_DATA, data)
        ContextCompat.startForegroundService(this, i)
    }
}
