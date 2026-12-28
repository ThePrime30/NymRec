package com.nymrec.recorder.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.nymrec.recorder.R

/** Floating, draggable recording pill (timer, pause/resume, stop) and the countdown overlay. */
class OverlayBubble(
    private val ctx: Context,
    private val onStop: () -> Unit,
    private val onPauseToggle: () -> Unit,
) {
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private var bubble: View? = null
    private var timer: TextView? = null
    private var dot: View? = null
    private var pauseIcon: ImageView? = null
    private var countdownView: TextView? = null

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics).toInt()

    fun canShow() = Settings.canDrawOverlays(ctx)

    private fun type() = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    fun showCountdown(n: Int) {
        if (!canShow()) return
        val tv = countdownView ?: TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 64f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC10101A.toInt()); setStroke(dp(2f), 0x66FFFFFF) }
            val lp = WindowManager.LayoutParams(dp(150f), dp(150f), type(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT).apply { gravity = Gravity.CENTER }
            runCatching { wm.addView(this, lp) }
            countdownView = this
        }
        tv.text = n.toString()
        tv.scaleX = 1.3f; tv.scaleY = 1.3f; tv.alpha = 0f
        tv.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(350).start()
    }

    fun hideCountdown() { countdownView?.let { runCatching { wm.removeView(it) } }; countdownView = null }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (bubble != null || !canShow()) return
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(8f), dp(8f), dp(8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(28f).toFloat(); setColor(0xE6141626.toInt()); setStroke(dp(1f), 0x40FFFFFF)
            }
            elevation = dp(8f).toFloat()
        }
        val d = View(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFF3D6E.toInt()) }
            layoutParams = LinearLayout.LayoutParams(dp(10f), dp(10f)).apply { marginEnd = dp(8f) }
        }
        val t = TextView(ctx).apply {
            setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); text = "00:00"
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6f) }
        }
        fun iconButton(res: Int, bg: Int, click: () -> Unit) = FrameLayout(ctx).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(bg) }
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginStart = dp(4f) }
            val iv = ImageView(ctx).apply { setImageResource(res); setColorFilter(Color.WHITE) }
            addView(iv, FrameLayout.LayoutParams(dp(20f), dp(20f), Gravity.CENTER))
            setOnClickListener { click() }
            tag = iv
        }
        val pause = iconButton(R.drawable.ic_pause, 0x33FFFFFF, onPauseToggle)
        val stop = iconButton(R.drawable.ic_stop, 0xFFFF3D6E.toInt(), onStop)
        pill.addView(d); pill.addView(t); pill.addView(pause); pill.addView(stop)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(16f); y = dp(120f) }

        // Drag from the pill body (dot / timer); the buttons consume their own taps.
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        pill.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = sx + (e.rawX - tx).toInt(); lp.y = sy + (e.rawY - ty).toInt()
                    runCatching { wm.updateViewLayout(pill, lp) }
                }
            }
            true
        }
        runCatching { wm.addView(pill, lp) }.onFailure { return }
        bubble = pill; timer = t; dot = d; pauseIcon = pause.tag as ImageView
        d.animate().alpha(0.25f).setDuration(700).withEndAction(blink(d)).start()
    }

    private fun blink(v: View): Runnable = Runnable {
        if (bubble == null) return@Runnable
        v.animate().alpha(if (v.alpha < 0.5f) 1f else 0.25f).setDuration(700).withEndAction(blink(v)).start()
    }

    fun update(elapsedMs: Long, paused: Boolean) {
        timer?.text = formatElapsed(elapsedMs)
        pauseIcon?.setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
        dot?.let { if (paused) { it.animate().cancel(); it.alpha = 0.3f } else if (it.animation == null && it.alpha <= 0.3f) it.animate().alpha(1f).setDuration(300).withEndAction(blink(it)).start() }
    }

    fun hide() {
        hideCountdown()
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null; timer = null; dot = null; pauseIcon = null
    }
}
