package com.nymrec.recorder.server

import android.annotation.SuppressLint
import android.app.Application
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Looper
import android.os.Process
import org.lsposed.hiddenapibypass.HiddenApiBypass

/**
 * Process set-up for running framework code outside an app (as shell or root), modelled on
 * scrcpy's Workarounds: a fake ActivityThread, app info and a Context whose package is
 * "com.android.shell", which AudioRecord / AudioPolicy need for attribution.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
object Workarounds {
    private var applied = false
    private var activityThread: Any? = null
    private val atClass: Class<*> by lazy { Class.forName("android.app.ActivityThread") }
    @Volatile var baseContext: Context? = null

    @Synchronized
    fun apply(existing: Context? = null) {
        if (applied) return
        applied = true
        if (Build.VERSION.SDK_INT >= 28) runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        runCatching { if (Looper.getMainLooper() == null) Looper.prepareMainLooper() }
        // Reuse a live ActivityThread (Shizuku UserService has one) or create a bare one.
        activityThread = runCatching { atClass.getMethod("currentActivityThread").invoke(null) }.getOrNull()
        if (activityThread == null) runCatching {
            val ctor = atClass.getDeclaredConstructor(); ctor.isAccessible = true
            val at = ctor.newInstance()
            atClass.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, at)
            atClass.getDeclaredField("mSystemThread").apply { isAccessible = true }.setBoolean(at, true)
            activityThread = at
        }
        if (Build.VERSION.SDK_INT >= 31) runCatching { fillConfigurationController() }
        runCatching { fillAppInfo() }
        baseContext = existing ?: runCatching {
            atClass.getDeclaredMethod("getSystemContext").apply { isAccessible = true }.invoke(activityThread) as Context
        }.getOrNull()
        runCatching { fillAppContext() }
    }

    private fun fillAppInfo() {
        val at = activityThread ?: return
        val f = atClass.getDeclaredField("mBoundApplication").apply { isAccessible = true }
        if (f.get(at) != null) return
        val bindCls = Class.forName("android.app.ActivityThread\$AppBindData")
        val ctor = bindCls.getDeclaredConstructor(); ctor.isAccessible = true
        val data = ctor.newInstance()
        val ai = ApplicationInfo().apply { packageName = FakeContext.PACKAGE_NAME }
        bindCls.getDeclaredField("appInfo").apply { isAccessible = true }.set(data, ai)
        f.set(at, data)
    }

    private fun fillAppContext() {
        val at = activityThread ?: return
        val f = atClass.getDeclaredField("mInitialApplication").apply { isAccessible = true }
        if (f.get(at) != null) return
        val app = Application()
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }.set(app, FakeContext.get())
        f.set(at, app)
    }

    private fun fillConfigurationController() {
        val at = activityThread ?: return
        val f = atClass.getDeclaredField("mConfigurationController").apply { isAccessible = true }
        if (f.get(at) != null) return
        val ccCls = Class.forName("android.app.ConfigurationController")
        val atiCls = Class.forName("android.app.ActivityThreadInternal")
        val ctor = ccCls.getDeclaredConstructor(atiCls); ctor.isAccessible = true
        f.set(at, ctor.newInstance(at))
    }
}

@SuppressLint("NewApi")
/** Context that identifies as the shell package with the current (shell or root) uid. */
class FakeContext private constructor(base: Context) : ContextWrapper(base) {
    companion object {
        const val PACKAGE_NAME = "com.android.shell"
        @Volatile private var inst: FakeContext? = null
        fun get(): FakeContext = inst ?: synchronized(this) {
            inst ?: FakeContext(Workarounds.baseContext ?: error("No system context")).also { inst = it }
        }
    }
    override fun getPackageName(): String = PACKAGE_NAME
    override fun getOpPackageName(): String = PACKAGE_NAME
    override fun getAttributionSource(): AttributionSource =
        AttributionSource.Builder(Process.myUid()).setPackageName(PACKAGE_NAME).build()
    override fun getApplicationContext(): Context = this
    override fun getDeviceId(): Int = 0
}
