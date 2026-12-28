package com.nymrec.recorder.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nymrec.recorder.backend.DaemonHelper
import com.nymrec.recorder.backend.ShizukuHelper
import com.nymrec.recorder.core.DeviceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Live status of the privileged back-ends and permissions, refreshed on resume. */
class StatusModel(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    var shizukuRunning by mutableStateOf(false); private set
    var shizukuGranted by mutableStateOf(false); private set
    var shizukuUid by mutableStateOf(-1); private set
    var shizukuOld by mutableStateOf(false); private set
    var rootAvailable by mutableStateOf(false); private set
    var daemonUid by mutableStateOf<Int?>(null); private set
    var daemonVersion by mutableStateOf(0); private set
    var overlayGranted by mutableStateOf(false); private set
    var display by mutableStateOf(DeviceInfo.display(ctx)); private set
    var checking by mutableStateOf(false); private set

    init {
        scope.launch { com.nymrec.recorder.backend.DaemonLink.service.collect { probeDaemon() } }
    }

    fun refresh() {
        shizukuRunning = ShizukuHelper.running()
        shizukuOld = shizukuRunning && ShizukuHelper.preV11()
        shizukuGranted = ShizukuHelper.granted()
        shizukuUid = if (shizukuRunning) ShizukuHelper.uid() else -1
        overlayGranted = Settings.canDrawOverlays(ctx)
        display = DeviceInfo.display(ctx)
        scope.launch {
            rootAvailable = withContext(Dispatchers.IO) { DaemonHelper.rootAvailable() }
            probeDaemon()
        }
    }

    suspend fun probeDaemon() {
        checking = true
        val p = DaemonHelper.probe()
        daemonUid = p?.optInt("uid")
        daemonVersion = p?.optInt("version") ?: 0
        checking = false
    }

    fun startRoot(onDone: (String?) -> Unit) {
        scope.launch {
            checking = true
            val r = DaemonHelper.startWithRoot(ctx)
            var ok = false
            if (r.isSuccess) ok = com.nymrec.recorder.backend.DaemonLink.await(8000) != null
            probeDaemon()
            onDone(r.exceptionOrNull()?.message ?: if (ok) null else "Server did not answer (see /data/local/tmp/nymrec.log)")
        }
    }

    fun stopDaemon() { scope.launch { DaemonHelper.quit(); probeDaemon() } }
}
