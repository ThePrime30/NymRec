package com.nymrec.recorder.server

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.annotation.Keep
import com.nymrec.recorder.IRecorderService
import kotlin.system.exitProcess

/**
 * Shizuku UserService: runs in a separate process started by Shizuku with shell (adb-started
 * Shizuku) or root (root-started Shizuku) identity and exposes the recorder over Binder.
 */
@Keep
class ShizukuRecorderService() : IRecorderService.Stub() {
    private val core = RecorderCore()

    init { runCatching { Workarounds.apply() } }

    @Keep
    constructor(context: Context) : this() {
        if (Workarounds.baseContext == null) Workarounds.baseContext = context
    }

    override fun destroy() {
        runCatching { core.stop() }
        exitProcess(0)
    }

    override fun probe(): String = core.probe()
    override fun start(config: String, output: ParcelFileDescriptor): String = core.start(config, output)
    override fun pause(): String = core.pause()
    override fun resume(): String = core.resume()
    override fun stop(): String = core.stop()
    override fun status(): String = core.status()
}
