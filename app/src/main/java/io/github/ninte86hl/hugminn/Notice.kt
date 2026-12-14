package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/** A short message on top of everything, also above the Control Center (Android's toasts end up below it). */
object Notice {
    private var view: View? = null
    private var viewWm: WindowManager? = null

    /** Only in test builds: what Hugminn does in the background, for finding faults (normal builds stay quiet). */
    fun debug(svc: HugminnService, text: String) {
        if (runCatching { svc.packageManager.getPackageInfo(svc.packageName, 0).versionName }.getOrNull()?.contains("test") == true) show(svc, text, corner = true)
    }

    /** [display]: the screen it appears on (-1: the main one). */
    fun show(svc: HugminnService, text: String, corner: Boolean = false, ms: Long = 0, display: Int = -1) = svc.ui.post {
        val wm = if (display >= 0) Displays.wmFor(svc, display) else svc.getSystemService(WindowManager::class.java)
        view?.let { old -> runCatching { (viewWm ?: wm).removeViewImmediate(old) } }
        val pixel = Look.pixel(svc)
        val v = TextView(svc).apply {
            this.text = text
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Look.font(svc, pixel, true)
            setPadding(svc.dp(20), svc.dp(10), svc.dp(20), svc.dp(10))
            background = Look.shape(svc, pixel, 0xE6202124.toInt(), svc.dp(22).toFloat())
            alpha = 0f
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // corner: top right, out of the game's way; otherwise bottom centre
            if (corner) { gravity = Gravity.TOP or Gravity.END; x = svc.dp(20); y = svc.dp(20) }
            else { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = svc.dp(90) }
        }
        if (runCatching { wm.addView(v, lp) }.isFailure) return@post
        view = v; viewWm = wm
        v.animate().alpha(1f).setDuration(120).start()
        svc.ui.postDelayed({
            v.animate().alpha(0f).setDuration(200).withEndAction {
                runCatching { wm.removeViewImmediate(v) }
                if (view === v) view = null
            }.start()
        }, if (ms > 0) ms else if (corner) 3000 else 1800)
    }

    private var sticky: TextView? = null

    /** A message in the middle of the screen that stays until [hideSticky]; calling again updates its text. */
    fun sticky(svc: HugminnService, text: String) = svc.ui.post {
        sticky?.let { it.text = text; return@post }
        val wm = svc.getSystemService(WindowManager::class.java)
        val pixel = Look.pixel(svc)
        val v = TextView(svc).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Look.font(svc, pixel, true)
            setPadding(svc.dp(28), svc.dp(18), svc.dp(28), svc.dp(18))
            background = Look.shape(svc, pixel, 0xF0202124.toInt(), svc.dp(24).toFloat())
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER }
        if (runCatching { wm.addView(v, lp) }.isSuccess) sticky = v
    }

    fun hideSticky(svc: HugminnService) = svc.ui.post {
        sticky?.let { v -> runCatching { svc.getSystemService(WindowManager::class.java).removeViewImmediate(v) } }
        sticky = null
    }
}
