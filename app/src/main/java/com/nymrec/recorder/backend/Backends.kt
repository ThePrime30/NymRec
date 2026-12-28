package com.nymrec.recorder.backend

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.nymrec.recorder.BuildConfig
import com.nymrec.recorder.IRecorderService
import com.nymrec.recorder.engine.EngineConfig
import com.nymrec.recorder.engine.StartInfo
import com.nymrec.recorder.engine.StopInfo
import com.nymrec.recorder.server.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File
import kotlin.coroutines.resume

/** App-side handle on whatever performs the capture. */
interface CaptureBackend {
    suspend fun start(cfg: EngineConfig, out: ParcelFileDescriptor): StartInfo
    suspend fun pause()
    suspend fun resume()
    suspend fun stop(): StopInfo
    fun close()
}

// ---------------------------------------------------------------- Shizuku

object ShizukuHelper {
    const val REQUEST_CODE = 4711

    fun running(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    fun preV11(): Boolean = runCatching { Shizuku.isPreV11() }.getOrDefault(true)
    fun granted(): Boolean = running() && !preV11() &&
        runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
    fun uid(): Int = runCatching { Shizuku.getUid() }.getOrDefault(-1)

    fun request() { runCatching { if (running() && !preV11()) Shizuku.requestPermission(REQUEST_CODE) } }

    fun args(ctx: Context) = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, com.nymrec.recorder.server.ShizukuRecorderService::class.java.name))
        .daemon(false)
        .processNameSuffix("capture")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)
}

class ShizukuBackend(private val ctx: Context) : CaptureBackend {
    private var service: IRecorderService? = null
    private var conn: ServiceConnection? = null

    private suspend fun bind(): IRecorderService {
        service?.let { if (it.asBinder().pingBinder()) return it }
        check(ShizukuHelper.running()) { "Shizuku is not running" }
        check(ShizukuHelper.granted()) { "Shizuku permission not granted" }
        return withTimeout(15_000) {
            suspendCancellableCoroutine { cont ->
                val c = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                        if (binder != null && binder.pingBinder()) {
                            val s = IRecorderService.Stub.asInterface(binder)
                            service = s
                            if (cont.isActive) cont.resume(s)
                        }
                    }
                    override fun onServiceDisconnected(name: ComponentName?) { service = null }
                }
                conn = c
                Shizuku.bindUserService(ShizukuHelper.args(ctx), c)
            }
        }
    }

    override suspend fun start(cfg: EngineConfig, out: ParcelFileDescriptor): StartInfo = withContext(Dispatchers.IO) {
        try { StartInfo.fromJson(bind().start(cfg.toJson(), out)) }
        catch (t: Throwable) { StartInfo.fail(t.message ?: "Shizuku service failed") }
    }

    override suspend fun pause() { withContext(Dispatchers.IO) { runCatching { service?.pause() } } }
    override suspend fun resume() { withContext(Dispatchers.IO) { runCatching { service?.resume() } } }
    override suspend fun stop(): StopInfo = withContext(Dispatchers.IO) {
        try { StopInfo.fromJson(service?.stop()) } catch (t: Throwable) { StopInfo(false, t.message) }
    }

    override fun close() {
        conn?.let { c -> runCatching { Shizuku.unbindUserService(ShizukuHelper.args(ctx), c, true) } }
        conn = null; service = null
    }
}

// ---------------------------------------------------------------- Root / ADB daemon

/**
 * Holds the Binder the root/ADB daemon pushes to us through [DaemonProvider].
 */
object DaemonLink {
    private val _service = kotlinx.coroutines.flow.MutableStateFlow<IRecorderService?>(null)
    val service: kotlinx.coroutines.flow.StateFlow<IRecorderService?> = _service

    fun attach(binder: IBinder) {
        val s = IRecorderService.Stub.asInterface(binder)
        runCatching { binder.linkToDeath({ if (_service.value?.asBinder() === binder) _service.value = null }, 0) }
        _service.value = s
    }

    fun current(): IRecorderService? = _service.value?.takeIf { it.asBinder().isBinderAlive }

    suspend fun await(timeoutMs: Long): IRecorderService? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            current()?.let { return it }
            delay(100)
        }
        return current()
    }
}

/** Exported provider the privileged daemon calls (as shell/root) to hand over its Binder. */
class DaemonProvider : android.content.ContentProvider() {
    override fun onCreate() = true
    override fun call(method: String, arg: String?, extras: android.os.Bundle?): android.os.Bundle? {
        val uid = android.os.Binder.getCallingUid()
        if (uid != 0 && uid != 2000) throw SecurityException("not allowed")
        if (method == Server.METHOD) extras?.getBinder(Server.KEY_BINDER)?.let { DaemonLink.attach(it) }
        return android.os.Bundle()
    }
    override fun query(u: android.net.Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): android.database.Cursor? = null
    override fun getType(uri: android.net.Uri): String? = null
    override fun insert(uri: android.net.Uri, values: android.content.ContentValues?): android.net.Uri? = null
    override fun delete(uri: android.net.Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: android.net.Uri, v: android.content.ContentValues?, s: String?, a: Array<out String>?) = 0
}

object DaemonHelper {
    fun apkPath(ctx: Context): String = ctx.applicationInfo.sourceDir

    fun launchCommand(ctx: Context): String =
        "CLASSPATH=${apkPath(ctx)} nohup app_process /system/bin --nice-name=nymrec_server " +
            "${Server::class.java.name} --uid=${ctx.applicationInfo.uid}"

    /** One-line command for `adb shell` that keeps running after adb disconnects. */
    fun adbCommand(ctx: Context): String =
        "adb shell \"${launchCommand(ctx)} > /data/local/tmp/nymrec.log 2>&1 &\""

    /** Generic version (path resolved on the device). */
    const val ADB_GENERIC =
        "adb shell 'CLASSPATH=\$(pm path com.nymrec.recorder | cut -d: -f2) nohup app_process /system/bin --nice-name=nymrec_server com.nymrec.recorder.server.Server > /data/local/tmp/nymrec.log 2>&1 &'"

    fun rootAvailable(): Boolean {
        val paths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/debug_ramdisk/su", "/data/adb/ksu/bin/su", "/data/adb/ap/bin/su")
        return paths.any { File(it).exists() } || System.getenv("PATH")?.split(':')?.any { File(it, "su").exists() } == true
    }

    /** Ask su for root and start the daemon detached. */
    suspend fun startWithRoot(ctx: Context): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cmd = "${launchCommand(ctx)} > /data/local/tmp/nymrec.log 2>&1 &"
            val p = ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
            check(code == 0) { "su refused (exit $code) ${out.take(200)}" }
        }
    }

    suspend fun probe(): JSONObject? = withContext(Dispatchers.IO) {
        runCatching { DaemonLink.current()?.probe()?.let { JSONObject(it) } }.getOrNull()
    }

    suspend fun quit() = withContext(Dispatchers.IO) { runCatching { DaemonLink.current()?.destroy() } }
}

class DaemonBackend(private val ctx: Context, private val root: Boolean) : CaptureBackend {
    private var service: IRecorderService? = null

    private suspend fun connect(): IRecorderService {
        DaemonLink.current()?.let { service = it; return it }
        if (!root) {
            DaemonLink.await(2500)?.let { service = it; return it }
            error("Capture server is not running. Start it over ADB first (see the ADB guide).")
        }
        DaemonHelper.startWithRoot(ctx).getOrThrow()
        val s = DaemonLink.await(8000) ?: error("Root server did not start (see /data/local/tmp/nymrec.log)")
        service = s
        return s
    }

    override suspend fun start(cfg: EngineConfig, out: ParcelFileDescriptor): StartInfo = withContext(Dispatchers.IO) {
        try { StartInfo.fromJson(connect().start(cfg.toJson(), out)) }
        catch (t: Throwable) { StartInfo.fail(t.message ?: "Server error") }
    }

    override suspend fun pause() { withContext(Dispatchers.IO) { runCatching { service?.pause() } } }
    override suspend fun resume() { withContext(Dispatchers.IO) { runCatching { service?.resume() } } }
    override suspend fun stop(): StopInfo = withContext(Dispatchers.IO) {
        try { StopInfo.fromJson(service?.stop()) } catch (t: Throwable) { StopInfo(false, t.message) }
    }
    override fun close() { service = null }
}
