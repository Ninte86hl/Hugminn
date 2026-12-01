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
 * The short picture between launcher and game: at a start until the emulator is really in front (instead
 * of Cocoon's list or the emulator's own menu for a moment), and when a game is closed until the launcher
 * is back. "Simple": the game's name on a calm background; "with picture": its picture, blurred, behind it.
 * Fades in and out; never stays longer than a few seconds.
 */
object LaunchCover {
    private var view: View? = null
    private var wm: WindowManager? = null
    private const val FADE_IN = 140L
    private const val FADE_OUT = 220L

    private fun build(svc: HugminnService, rom: String?, title: String, sub: String): FrameLayout {
        val pal = Palette(svc)
        val pixel = Look.pixel(svc)
        val picture = Prefs(svc).transition == Transition.PICTURE
        // takes the keys and touches meanwhile (the launcher behind it gets none)
        val root = object : FrameLayout(svc) {
            override fun dispatchKeyEvent(event: KeyEvent) = true
        }.apply { setBackgroundColor(pal.surface); isClickable = true }
        if (picture && rom != null) {
            val bg = ImageView(svc).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setRenderEffect(android.graphics.RenderEffect.createBlurEffect(40f, 40f, android.graphics.Shader.TileMode.CLAMP))
            }
            fun load() { (CocoonArt.artForRom(svc, rom, "hero") { load() } ?: CocoonArt.artForRom(svc, rom, "icon") { load() })?.let { bg.setImageBitmap(it) } }
            load()
            root.addView(bg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            // a dim layer so the name stays readable
            root.addView(View(svc).apply { setBackgroundColor((pal.surface and 0x00FFFFFF) or 0xB0000000.toInt()) },
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        val col = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(TextView(svc).apply {
                text = title; textSize = 24f; setTextColor(pal.onSurface); gravity = Gravity.CENTER; maxLines = 2
                typeface = Look.font(svc, pixel, true); setPadding(svc.dp(32), 0, svc.dp(32), 0)
            })
            addView(TextView(svc).apply {
                text = sub; textSize = 14f; setTextColor(pal.onSurfaceVariant); gravity = Gravity.CENTER
                typeface = Look.font(svc, pixel, false); setPadding(0, svc.dp(10), 0, 0)
            })
        }
        root.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return root
    }

    private fun add(svc: HugminnService, root: View, takeKeys: Boolean): Boolean {
        val ctx = Displays.wmFor(svc, android.view.Display.DEFAULT_DISPLAY)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                (if (takeKeys) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        root.alpha = 0f
        return runCatching { ctx.addView(root, lp); view = root; wm = ctx; FeedbackBubble.raise(svc) }
            .onFailure { Crash.note(svc, it) }.isSuccess.also { if (it) root.animate().alpha(1f).setDuration(FADE_IN).start() }
    }

    /** Watches until [done] (then a short moment more and fade out) – at most [maxMs]. */
    private fun watch(svc: HugminnService, root: View, maxMs: Long, holdMs: Long, done: () -> Boolean) {
        val t0 = android.os.SystemClock.uptimeMillis()
        fun step() {
            if (view !== root) return
            val waited = android.os.SystemClock.uptimeMillis() - t0
            if (done()) svc.ui.postDelayed({ if (view === root) hide() }, holdMs)
            else if (waited > maxMs) hide()
            else svc.ui.postDelayed({ step() }, 80)
        }
        svc.ui.postDelayed({ step() }, FADE_IN)
    }

    /** A game starts: until its emulator is in front. */
    fun show(svc: HugminnService, pkg: String, rom: String, title: String) {
        hide(now = true)
        if (Prefs(svc).transition == Transition.OFF) return
        val root = build(svc, rom, title, t("Wird gestartet …", "Starting …"))
        if (!add(svc, root, takeKeys = true)) return
        CocoonMute.on(svc, "launch")
        val display = android.view.Display.DEFAULT_DISPLAY
        watch(svc, root, 6_000, 250) { svc.topAppOn(display) == pkg || Displays.second(svc)?.let { svc.topAppOn(it.id) == pkg } == true }
    }

    /** A game is being closed (by a shortcut): until the launcher is back. false = off. */
    fun closing(svc: HugminnService, pkg: String): Boolean {
        if (Prefs(svc).transition == Transition.OFF) return false
        hide(now = true)
        val e = History.all(svc).firstOrNull { it.pkg == pkg && it.isGame }
        val title = GameTitle.current(pkg) ?: e?.title ?: Apps.label(svc, pkg)
        val root = build(svc, e?.rom, title, t("Wird beendet …", "Closing …"))
        // the emulator still gets its keys (Hugminn may be closing it through its own menu)
        if (!add(svc, root, takeKeys = false)) return false
        val display = android.view.Display.DEFAULT_DISPLAY
        watch(svc, root, 3_500, 200) { svc.topAppOn(display).let { it != pkg && it != null } }
        return true
    }

    fun hide(now: Boolean = false) {
        val v = view ?: return
        view = null
        val w = wm
        wm = null
        HugminnService.instance?.let { CocoonMute.off(it, "launch") }
        if (now) runCatching { w?.removeViewImmediate(v) }
        else v.animate().alpha(0f).setDuration(FADE_OUT).withEndAction { runCatching { w?.removeViewImmediate(v) } }.start()
    }
}
