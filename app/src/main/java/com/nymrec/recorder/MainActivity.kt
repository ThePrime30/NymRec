package com.nymrec.recorder

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.nymrec.recorder.backend.ShizukuHelper
import com.nymrec.recorder.core.Prefs
import com.nymrec.recorder.service.StartRecordingActivity
import com.nymrec.recorder.ui.AppRoot
import com.nymrec.recorder.ui.NymTheme
import com.nymrec.recorder.ui.StatusModel
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {
    private val status by lazy { StatusModel(applicationContext) }

    private val binderListener = Shizuku.OnBinderReceivedListener { status.refresh() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener { status.refresh() }
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> status.refresh() }

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val prefs = Prefs.get(this)
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permListener)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        handleIntent(intent)
        setContent {
            NymTheme(prefs) {
                AppRoot(prefs, status)
                com.nymrec.recorder.updater.UpdateHost()
            }
        }
        if (savedInstanceState == null) com.nymrec.recorder.updater.AppUpdater.onLaunch(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(i: Intent?) {
        if (i?.action == "com.nymrec.recorder.RECORD") StartRecordingActivity.launch(this)
    }

    override fun onResume() {
        super.onResume()
        status.refresh()
        com.nymrec.recorder.updater.AppUpdater.onResume(this)
    }

    override fun onDestroy() {
        runCatching {
            Shizuku.removeBinderReceivedListener(binderListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permListener)
        }
        super.onDestroy()
    }

    @Suppress("unused") private fun requestShizuku() = ShizukuHelper.request()
}
