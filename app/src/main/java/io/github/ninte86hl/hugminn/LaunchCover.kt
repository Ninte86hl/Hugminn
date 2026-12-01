package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A game is starting (Cocoon's start log): until the emulator is really in front, the screen shows the
 * game – its picture, its name, "starting …" – instead of Cocoon's list coming back for a moment.
 */
object LaunchCover {
    private var view: View? = null
    private var wm: WindowManager? = null
    private var forPkg: String? = null

    fun show(svc: HugminnService, pkg: String, rom: String, title: String) {
        hide()
        val pal = Palette(svc)
        val pixel = Look.pixel(svc)
        val display = android.view.Display.DEFAULT_DISPLAY
        val ctx = Displays.wmFor(svc, display)
        val img = ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        fun load() { (CocoonArt.artForRom(svc, rom, "icon") { load() } ?: CocoonArt.artForRom(svc, rom, "hero") { load() })?.let { img.setImageBitmap(it) } }
        load()
        val col = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(img, LinearLayout.LayoutParams(svc.dp(220), svc.dp(220)))
            addView(TextView(svc).apply {
                text = title; textSize = 22f; setTextColor(pal.onSurface); gravity = Gravity.CENTER; maxLines = 2
                typeface = Look.font(svc, pixel, true); setPadding(svc.dp(24), svc.dp(18), svc.dp(24), 0)
            })
            addView(TextView(svc).apply {
                text = t("Spiel wird gestartet …", "Starting the game …"); textSize = 14f; setTextColor(pal.onSurfaceVariant); gravity = Gravity.CENTER
                typeface = Look.font(svc, pixel, false); setPadding(0, svc.dp(8), 0, 0)
            })
        }
        // takes the keys and touches meanwhile (Cocoon behind it gets none)
        val root = object : FrameLayout(svc) {
            override fun dispatchKeyEvent(event: KeyEvent) = true
        }.apply { setBackgroundColor(pal.surface); isClickable = true }
        root.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { ctx.addView(root, lp); view = root; wm = ctx; forPkg = pkg; FeedbackBubble.raise(svc) }.onFailure { Crash.note(svc, it); return }
        CocoonMute.on(svc, "launch")
        // away once the emulator is in front (a moment more, so its first picture is there), at most 6 s
        val t0 = android.os.SystemClock.uptimeMillis()
        fun watch() {
            if (view !== root) return
            val inFront = svc.topAppOn(display) == pkg || Displays.second(svc)?.let { svc.topAppOn(it.id) == pkg } == true
            val waited = android.os.SystemClock.uptimeMillis() - t0
            if (inFront) svc.ui.postDelayed({ if (view === root) hide() }, 450)
            else if (waited > 6_000) hide()
            else svc.ui.postDelayed({ watch() }, 100)
        }
        svc.ui.postDelayed({ watch() }, 150)
    }

    fun hide() {
        val v = view ?: return
        view = null; forPkg = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
        HugminnService.instance?.let { CocoonMute.off(it, "launch") }
    }
}
