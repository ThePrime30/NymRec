package com.nymrec.recorder.server

import android.annotation.SuppressLint
import android.graphics.Rect
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import android.view.Surface
import com.nymrec.recorder.engine.DisplaySource
import kotlin.math.roundToInt

/**
 * Mirrors a physical display into the encoder surface from a shell/root process, the way scrcpy
 * does:
 *  - Android 14+: hidden static DisplayManager.createVirtualDisplay(name, w, h, displayIdToMirror, surface)
 *  - otherwise: SurfaceControl.createDisplay + setDisplaySurface/Projection/LayerStack in a transaction,
 *    with the projection re-applied when the device rotates.
 */
@SuppressLint("PrivateApi", "BlockedPrivateApi")
class MirrorDisplay(private val displayId: Int, private val fallbackW: Int, private val fallbackH: Int) : DisplaySource {
    private val tag = "NymRecMirror"
    private var virtualDisplay: Any? = null
    private var token: IBinder? = null
    private var surface: Surface? = null
    private var outW = 0
    private var outH = 0
    private var lastW = 0
    private var lastH = 0
    override var pathName: String = "none"; private set

    data class Info(val w: Int, val h: Int, val rotation: Int, val layerStack: Int, val modes: List<Float>)

    companion object {
        private val displayManager: Any? by lazy {
            runCatching {
                val sm = Class.forName("android.os.ServiceManager")
                val binder = sm.getDeclaredMethod("getService", String::class.java).invoke(null, "display") as IBinder
                Class.forName("android.hardware.display.IDisplayManager\$Stub")
                    .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            }.getOrNull()
        }

        fun info(displayId: Int): Info? = runCatching {
            val dm = displayManager ?: return null
            val di = dm.javaClass.getMethod("getDisplayInfo", Int::class.javaPrimitiveType).invoke(dm, displayId) ?: return null
            val c = di.javaClass
            fun int(n: String) = runCatching { c.getField(n).getInt(di) }.getOrElse { c.getDeclaredField(n).apply { isAccessible = true }.getInt(di) }
            val modes = runCatching {
                @Suppress("UNCHECKED_CAST")
                val arr = c.getField("supportedModes").get(di) as Array<android.view.Display.Mode>
                arr.map { it.refreshRate }.distinct().sorted()
            }.getOrDefault(emptyList())
            Info(int("logicalWidth"), int("logicalHeight"), int("rotation"), int("layerStack"), modes)
        }.getOrNull()
    }

    override fun displaySize(): Pair<Int, Int> = info(displayId)?.let { it.w to it.h } ?: (fallbackW to fallbackH)

    override fun attach(surface: Surface, width: Int, height: Int) {
        this.surface = surface; outW = width; outH = height
        var dmError: Throwable? = null
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                val m = android.hardware.display.DisplayManager::class.java.getMethod(
                    "createVirtualDisplay", String::class.java, Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, Surface::class.java,
                )
                virtualDisplay = m.invoke(null, "nymrec", width, height, displayId, surface)
                pathName = "DisplayManager mirror"
                return
            } catch (t: Throwable) { dmError = t; Log.w(tag, "DisplayManager path failed", t) }
        }
        try {
            attachSurfaceControl()
            pathName = "SurfaceControl mirror"
        } catch (t: Throwable) {
            Log.e(tag, "SurfaceControl path failed", t)
            throw IllegalStateException("display mirror failed (${(dmError ?: t).cause?.message ?: (dmError ?: t).message})", t)
        }
    }

    private val sc: Class<*> by lazy { Class.forName("android.view.SurfaceControl") }

    private fun attachSurfaceControl() {
        // Android 12+ refuses secure displays to shell; root (uid 0) may still create them.
        val secure = Process.myUid() == 0 || Build.VERSION.SDK_INT < 30 ||
            (Build.VERSION.SDK_INT == 30 && "S" != Build.VERSION.CODENAME)
        val t = sc.getMethod("createDisplay", String::class.java, Boolean::class.javaPrimitiveType)
            .invoke(null, "nymrec", secure) as IBinder
        token = t
        applyProjection(force = true)
    }

    private fun applyProjection(force: Boolean) {
        val t = token ?: return
        val inf = info(displayId)
        val dw = inf?.w ?: fallbackW
        val dh = inf?.h ?: fallbackH
        if (!force && dw == lastW && dh == lastH) return
        lastW = dw; lastH = dh
        val layerStack = inf?.layerStack ?: 0
        val src = Rect(0, 0, dw, dh)
        val dst = fit(dw, dh, outW, outH)
        sc.getMethod("openTransaction").invoke(null)
        try {
            sc.getMethod("setDisplaySurface", IBinder::class.java, Surface::class.java).invoke(null, t, surface)
            sc.getMethod("setDisplayProjection", IBinder::class.java, Int::class.javaPrimitiveType, Rect::class.java, Rect::class.java)
                .invoke(null, t, 0, src, dst)
            sc.getMethod("setDisplayLayerStack", IBinder::class.java, Int::class.javaPrimitiveType).invoke(null, t, layerStack)
        } finally {
            sc.getMethod("closeTransaction").invoke(null)
        }
    }

    private fun fit(sw: Int, sh: Int, w: Int, h: Int): Rect {
        val s = minOf(w.toFloat() / sw, h.toFloat() / sh)
        val fw = (sw * s).roundToInt(); val fh = (sh * s).roundToInt()
        val l = (w - fw) / 2; val tp = (h - fh) / 2
        return Rect(l, tp, l + fw, tp + fh)
    }

    override fun tick() { if (token != null) runCatching { applyProjection(force = false) } }

    override fun release() {
        virtualDisplay?.let { vd -> runCatching { vd.javaClass.getMethod("release").invoke(vd) } }
        virtualDisplay = null
        token?.let { t -> runCatching { sc.getMethod("destroyDisplay", IBinder::class.java).invoke(null, t) } }
        token = null
    }
}
