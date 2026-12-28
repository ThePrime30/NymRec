package com.nymrec.recorder.server

import android.annotation.SuppressLint
import android.net.LocalServerSocket
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import com.nymrec.recorder.IRecorderService
import java.io.File
import kotlin.system.exitProcess

/**
 * Privileged capture daemon for Root and ADB modes, started like scrcpy's server:
 *
 *   CLASSPATH=/data/app/.../base.apk app_process /system/bin com.nymrec.recorder.server.Server
 *
 * Unix/TCP sockets between an app and the shell domain are restricted by SELinux, so the daemon
 * uses the same channel Shizuku does: it hands its Binder to the app through the app's exported
 * content provider (IActivityManager.getContentProviderExternal + IContentProvider.call). It
 * re-sends the Binder whenever the NymRec process (re)starts, found by watching /proc.
 * Only NymRec's uid (plus shell/root) may call it.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
object Server {
    const val PACKAGE = "com.nymrec.recorder"
    const val AUTHORITY = "$PACKAGE.daemon"
    const val METHOD = "attach"
    const val KEY_BINDER = "binder"
    private const val LOCK = "nymrec_server_lock"

    private val core = RecorderCore()
    @Volatile private var appUid = -1

    private val binder = object : IRecorderService.Stub() {
        private fun check() {
            val uid = Binder.getCallingUid()
            val ok = uid == 0 || uid == 2000 || uid == Process.myUid() || appUid < 0 || uid % 100000 == appUid % 100000
            if (!ok) throw SecurityException("uid $uid may not control NymRec")
        }
        override fun destroy() { check(); runCatching { core.stop() }; log("quit"); exitProcess(0) }
        override fun probe(): String { check(); return core.probe() }
        override fun start(config: String, output: ParcelFileDescriptor): String { check(); return core.start(config, output) }
        override fun pause(): String { check(); return core.pause() }
        override fun resume(): String { check(); return core.resume() }
        override fun stop(): String { check(); return core.stop() }
        override fun status(): String { check(); return core.status() }
    }

    @JvmStatic
    fun main(args: Array<String>) {
        args.firstOrNull { it.startsWith("--uid=") }?.substringAfter('=')?.toIntOrNull()?.let { appUid = it }
        log("NymRec server v${RecorderCore.VERSION} uid=${Process.myUid()} sdk=${Build.VERSION.SDK_INT} appUid=$appUid")
        // Single instance: abstract socket name as a process-wide lock.
        val lock = try { LocalServerSocket(LOCK) } catch (t: Throwable) {
            log("another NymRec server is already running"); exitProcess(2)
        }
        try { Workarounds.apply() } catch (t: Throwable) { log("workarounds: $t") }
        var lastPid = -1
        var failures = 0
        while (true) {
            val pid = findAppPid()
            if (pid > 0 && pid != lastPid) {
                if (sendBinder()) { lastPid = pid; failures = 0; log("binder sent to pid $pid") }
                else if (++failures > 20) { lastPid = pid; failures = 0 }
            } else if (pid <= 0) lastPid = -1
            try { Thread.sleep(if (pid > 0 && pid == lastPid) 1500 else 700) } catch (_: InterruptedException) {}
            if (!File(apkPath()).exists()) { log("APK replaced or removed, exiting"); lock.close(); exitProcess(0) }
        }
    }

    private val apk: String by lazy { System.getProperty("java.class.path")?.split(':')?.firstOrNull().orEmpty() }
    private fun apkPath() = apk.ifEmpty { "/" }

    private fun log(s: String) { println("[nymrec] $s"); System.out.flush() }

    /** pid of the app's main process (not ":capture"), via /proc (shell and root can read it). */
    private fun findAppPid(): Int {
        val dirs = File("/proc").listFiles() ?: return -1
        for (d in dirs) {
            val pid = d.name.toIntOrNull() ?: continue
            val cmd = runCatching { File(d, "cmdline").readBytes() }.getOrNull() ?: continue
            val end = cmd.indexOf(0).let { if (it < 0) cmd.size else it }
            if (end == PACKAGE.length && String(cmd, 0, end) == PACKAGE) {
                if (appUid < 0) appUid = runCatching { android.system.Os.stat("/proc/$pid").st_uid }.getOrDefault(-1)
                return pid
            }
        }
        return -1
    }

    private fun sendBinder(): Boolean = try {
        val extras = Bundle().apply { putBinder(KEY_BINDER, binder) }
        ProviderCaller.call(AUTHORITY, METHOD, extras)
        true
    } catch (t: Throwable) {
        log("send binder failed: ${t.cause ?: t}"); false
    }
}

/** Calls a content provider from a shell/root process (scrcpy-style reflection, API 26–35). */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
object ProviderCaller {
    private val am: Any by lazy {
        val sm = Class.forName("android.os.ServiceManager")
        val b = sm.getDeclaredMethod("getService", String::class.java).invoke(null, "activity") as IBinder
        Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, b)!!
    }

    fun call(authority: String, method: String, extras: Bundle): Bundle? {
        val token = Binder()
        val userId = 0
        val holder = if (Build.VERSION.SDK_INT >= 29) {
            am.javaClass.getMethod("getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType, IBinder::class.java, String::class.java)
                .invoke(am, authority, userId, token, null)
        } else {
            am.javaClass.getMethod("getContentProviderExternal", String::class.java, Int::class.javaPrimitiveType, IBinder::class.java)
                .invoke(am, authority, userId, token)
        } ?: error("provider $authority not found")
        try {
            val provider = holder.javaClass.getDeclaredField("provider").apply { isAccessible = true }.get(holder)
                ?: error("provider $authority has no binder")
            val m = provider.javaClass.methods.filter { it.name == "call" }.maxByOrNull { it.parameterTypes.size }
                ?: error("IContentProvider.call not found")
            val pkg = FakeContext.PACKAGE_NAME
            val args: Array<Any?> = when (m.parameterTypes.size) {
                // Android 12+: (AttributionSource, authority, method, arg, extras)
                5 -> if (m.parameterTypes[0] == String::class.java) arrayOf(pkg, authority, method, null, extras)
                     else arrayOf(FakeContext.get().attributionSource, authority, method, null, extras)
                6 -> arrayOf(pkg, null, authority, method, null, extras) // Android 11
                4 -> arrayOf(pkg, method, null, extras)                 // Android 8–9
                else -> error("unsupported IContentProvider.call signature")
            }
            @Suppress("UNCHECKED_CAST")
            return m.invoke(provider, *args) as Bundle?
        } finally {
            runCatching {
                am.javaClass.getMethod("removeContentProviderExternal", String::class.java, IBinder::class.java).invoke(am, authority, token)
            }
        }
    }
}
