package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * What a shortcut shows, in Hugminn's style (like the pause window): a small sign in the top corner of the game's
 * screen (saved, loaded, fast forward …), and for the pause shortcut the pause window itself – the card over the
 * dimmed game. That one lets touches through to the game (only the emulator ends its pause: the shortcut again);
 * it goes with the shortcut, a reset, the emulator's menu, closing or leaving the game, and comes back when the
 * game is in front again still paused.
 */
object ShortcutSign {
    private var sign: View? = null
    private var signWm: WindowManager? = null
    private var veil: View? = null
    private var veilWm: WindowManager? = null
    @Volatile var veilPkg: String? = null
        private set

    /** The screen [pkg] is on (the main one if not known). */
    fun screenOf(svc: HugminnService, pkg: String): Int {
        val sec = Displays.second(svc)?.id ?: return android.view.Display.DEFAULT_DISPLAY
        return if (svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) != pkg && svc.topAppOn(sec) == pkg) sec else android.view.Display.DEFAULT_DISPLAY
    }

    /** A short sign: [symbol] in the style's round sign, then [text]. */
    fun show(svc: HugminnService, pkg: String, symbol: String, text: String, ms: Long = 1400) = svc.ui.post {
        val display = screenOf(svc, pkg)
        val wm = Displays.wmFor(svc, display)
        sign?.let { old -> runCatching { (signWm ?: wm).removeViewImmediate(old) } }; sign = null
        val pixel = Look.pixel(svc)
        val (bg, fg) = GamePause.styleAccent(svc)
        val v = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(8), svc.dp(8), svc.dp(18), svc.dp(8))
            background = GamePause.styleCard(svc, if (pixel) 10 else 16)
            addView(TextView(svc).apply {
                this.text = symbol; setTextColor(fg); textSize = 15f; gravity = Gravity.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = if (pixel) Look.shape(svc, true, bg, svc.dp(6).toFloat())
                    else android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(bg) }
            }, LinearLayout.LayoutParams(svc.dp(30), svc.dp(30)))
            addView(TextView(svc).apply {
                this.text = text; setTextColor(0xFFFFFFFF.toInt()); textSize = 15f
                typeface = Look.font(svc, pixel, true)
                setPadding(svc.dp(10), 0, 0, 0)
            })
            alpha = 0f
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END; x = svc.dp(20); y = svc.dp(20); windowAnimations = 0 }
        if (runCatching { wm.addView(v, lp) }.isFailure) return@post
        sign = v; signWm = wm
        v.animate().alpha(1f).setDuration(120).start()
        svc.ui.postDelayed({
            v.animate().alpha(0f).setDuration(200).withEndAction {
                runCatching { wm.removeViewImmediate(v) }
                if (sign === v) { sign = null; signWm = null }
            }.start()
        }, ms)
    }

    /** The pause window for the pause shortcut, over [pkg]'s screen. */
    fun pauseOn(svc: HugminnService, pkg: String) = svc.ui.post {
        // Hugminn's own pause (app list, other screen) shows its window already
        if (GamePause.active) { Glyphs.note("kürzel: Pause-Fenster wartet (Hugminns Pause läuft)"); veilPkg = pkg; return@post }
        if (veil != null && veilPkg == pkg) return@post
        hideVeil()
        val display = screenOf(svc, pkg)
        val dctx = svc.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(display)?.let { svc.createDisplayContext(it) } ?: svc
        val v = GamePause.card(dctx, GameTitle.titles[pkg], t("Weiter mit demselben Kürzel", "Resume with the same shortcut")) {}
        v.setOnTouchListener(null)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START; windowAnimations = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val wm = Displays.wmFor(svc, display)
        v.alpha = 0f
        if (runCatching { wm.addView(v, lp) }.isFailure) return@post
        veil = v; veilWm = wm; veilPkg = pkg
        v.animate().alpha(1f).setDuration(120).start()
        Glyphs.note("kürzel: Pause-Fenster über $pkg auf #$display")
        runCatching { FeedbackBubble.raise(svc) }
    }

    /** The pause shortcut's window goes ([forget]: the pause is over, not just hidden for a moment). */
    fun pauseOff(svc: HugminnService, why: String, forget: Boolean = true) = svc.ui.post {
        if (veil == null && veilPkg == null) return@post
        Glyphs.note("kürzel: Pause-Fenster weg ($why)")
        hideVeil()
        if (forget) veilPkg = null
    }

    private fun hideVeil() {
        val v = veil ?: return
        val wm = veilWm
        veil = null; veilWm = null
        v.animate().alpha(0f).setDuration(110).withEndAction { runCatching { wm?.removeViewImmediate(v) } }.start()
    }

    /** Hugminn's own pause window comes: the shortcut's steps aside (it comes back after, if still paused). */
    fun stepAside(svc: HugminnService) = svc.ui.post { if (veil != null) { hideVeil(); Glyphs.note("kürzel: Pause-Fenster weicht Hugminns Pause") } }

    /** After Hugminn's pause, or the game back in front: the window again while the game is still paused by its shortcut. */
    fun again(svc: HugminnService, pkg: String?) {
        val p = veilPkg ?: return
        if (pkg != p || !ShortcutFeedback.isPaused(p)) return
        if (!ShortcutFeedback.inGame(svc, p) && svc.topAppOn(screenOf(svc, p)) != p) return
        svc.ui.postDelayed({ if (veil == null && veilPkg == p && !GamePause.active) pauseOn(svc, p) }, 300)
    }
}
