package com.voxvoltera.rearpad.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

private const val SHOW_MS = 1_500L

// Short message on the main screen. A toast from a background package can be blocked by the user's
// notification settings, so this uses an accessibility overlay window instead. Main thread only.
class MessageOverlay(private val service: AccessibilityService) {
    private val handler = Handler(Looper.getMainLooper())
    private var view: TextView? = null
    private var wm: WindowManager? = null
    private val remove = Runnable { dismiss() }

    fun show(text: String) {
        handler.post {
            dismiss()
            val display = service.getSystemService(DisplayManager::class.java).getDisplay(0) ?: return@post
            val ctx = service.createDisplayContext(display)
                .createWindowContext(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, null)
            val d = ctx.resources.displayMetrics.density
            val tv = TextView(ctx).apply {
                this.text = text
                setTextColor(Color.WHITE)
                textSize = 16f
                setPadding((20 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), (12 * d).toInt())
                background = GradientDrawable().apply { setColor(0xE6222222.toInt()); cornerRadius = 28 * d }
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = (96 * d).toInt()
            }
            val manager = ctx.getSystemService(WindowManager::class.java)
            try {
                manager.addView(tv, params)
            } catch (_: RuntimeException) {
                return@post
            }
            view = tv
            wm = manager
            handler.postDelayed(remove, SHOW_MS)
        }
    }

    fun dismiss() {
        handler.removeCallbacks(remove)
        val v = view ?: return
        view = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }
}
