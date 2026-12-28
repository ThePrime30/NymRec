package com.nymrec.recorder.core

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import com.nymrec.recorder.engine.Codecs
import kotlin.math.roundToInt

/** Public-API view of the main display and the encoders, for the UI and the standard mode. */
object DeviceInfo {
    data class DisplayData(
        val width: Int, val height: Int, val dpi: Int,
        val currentHz: Float, val refreshRates: List<Int>,
    ) { val maxHz: Int get() = refreshRates.maxOrNull() ?: currentHz.roundToInt() }

    fun display(ctx: Context): DisplayData {
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val d = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val p = Point()
        @Suppress("DEPRECATION") d.getRealSize(p)
        val m = DisplayMetrics()
        @Suppress("DEPRECATION") d.getRealMetrics(m)
        val mode = d.mode
        val rates = d.supportedModes
            .filter { (it.physicalWidth == mode.physicalWidth && it.physicalHeight == mode.physicalHeight) }
            .map { it.refreshRate.roundToInt() }.distinct().sorted()
            .ifEmpty { listOf(d.refreshRate.roundToInt()) }
        return DisplayData(p.x, p.y, m.densityDpi, d.refreshRate, rates)
    }

    fun outputSize(ctx: Context, prefs: Prefs): Pair<Int, Int> {
        val d = display(ctx)
        return Codecs.computeSize(d.width, d.height, prefs.shortSide, prefs.orientation, prefs.codec.mime)
    }

    fun encoderCaps(ctx: Context, prefs: Prefs): Codecs.EncoderCaps? {
        val (w, h) = outputSize(ctx, prefs)
        return Codecs.caps(prefs.codec.mime, w, h)
    }
}
