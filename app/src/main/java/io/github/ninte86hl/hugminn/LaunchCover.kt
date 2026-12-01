package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The short pictures between launcher and game:
 *  start (Cocoon) – the screen black for a moment until the emulator is there, then it fades away;
 *  closing by a shortcut – the game's picture collapses into a line and a dot like an old tube (clean,
 *    without noise), black until the launcher is back, then it fades away;
 *  switching in the Game Switcher – the new game's picture and name until it's there.
 * Never longer than a few seconds.
 */
object LaunchCover {
    private var view: View? = null
    private var wm: WindowManager? = null
    private const val FADE_IN = 150L
    private const val FADE_OUT = 220L
    private val display get() = android.view.Display.DEFAULT_DISPLAY

    private fun on(svc: HugminnService) = Prefs(svc).transition != Transition.OFF

    private fun add(svc: HugminnService, root: View, takeKeys: Boolean, fadeIn: Boolean = true): Boolean {
        val ctx = Displays.wmFor(svc, display)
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
        if (fadeIn) root.alpha = 0f
        return runCatching { ctx.addView(root, lp); view = root; wm = ctx; FeedbackBubble.raise(svc) }
            .onFailure { Crash.note(svc, it) }.isSuccess.also { if (it && fadeIn) root.animate().alpha(1f).setDuration(FADE_IN).start() }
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

    private fun inFront(svc: HugminnService, pkg: String) =
        svc.topAppOn(display) == pkg || Displays.second(svc)?.let { svc.topAppOn(it.id) == pkg } == true

    /** Takes the keys meanwhile (the launcher behind gets none). */
    private fun keyCatcher(svc: HugminnService) = object : FrameLayout(svc) {
        override fun dispatchKeyEvent(event: KeyEvent) = true
    }.apply { isClickable = true }

    /**
     * A game starts from Cocoon: Cocoon's last picture (the game's logo above, its cover below, on black)
     * stays until the game really runs, then fades away – Cocoon's own effect, just longer. The emulator's
     * own logo and first flashes stay behind it.
     */
    private var preRoot: FrameLayout? = null

    @Volatile private var preAt = 0L

    /**
     * A start is under way (Cocoon wrote its start log, or an emulator came up right after the launcher):
     * black over everything at once, without fading in – show() fills in the game's picture.
     */
    fun pre(svc: HugminnService, pkg: String?) {
        if (!on(svc)) return
        if (view != null) { if (pkg != null && preRoot != null && preAt == 0L) preAt = android.os.SystemClock.uptimeMillis(); return }
        val root = keyCatcher(svc).apply { setBackgroundColor(0xFF000000.toInt()) }
        if (!add(svc, root, takeKeys = true, fadeIn = false)) return
        preRoot = root
        preAt = if (pkg != null) android.os.SystemClock.uptimeMillis() else 0L
        Glyphs.note("startbild: schwarz sofort (${pkg ?: "Startlog"})")
        // no start after all: away again
        svc.ui.postDelayed({ if (view === root && preRoot === root) { preRoot = null; hide() } }, 3_000)
    }

    fun show(svc: HugminnService, pkg: String, rom: String, @Suppress("UNUSED_PARAMETER") title: String) {
        val early = preRoot?.takeIf { view === it }
        preRoot = null
        if (early == null && view != null && inFront(svc, pkg)) return
        if (early == null) hide(now = true)
        if (!on(svc)) { if (early != null) hide(); return }
        val root = early ?: keyCatcher(svc).apply { setBackgroundColor(0xFF000000.toInt()) }
        val logo = ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 0.55f }
        val cover = ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 0.55f }
        fun load() {
            CocoonArt.artForRom(svc, rom, "logo") { load() }?.let { logo.setImageBitmap(it) }
            CocoonArt.artForRom(svc, rom, "icon") { load() }?.let { cover.setImageBitmap(it) }
        }
        load()
        // where Cocoon has them (measured on its start picture): logo around 32 % of the height, cover at 83 %
        root.addOnLayoutChangeListener { v, l, t, r, b, _, _, _, _ ->
            val w = r - l; val h = b - t
            if (w == 0 || logo.layoutParams != null && (logo.layoutParams as FrameLayout.LayoutParams).width == (w * 0.30f).toInt()) return@addOnLayoutChangeListener
            v.post {
                logo.layoutParams = FrameLayout.LayoutParams((w * 0.30f).toInt(), (h * 0.32f).toInt()).apply {
                    leftMargin = ((w - w * 0.30f) / 2).toInt(); topMargin = (h * 0.32f - h * 0.16f).toInt()
                }
                val cs = (h * 0.21f).toInt()
                cover.layoutParams = FrameLayout.LayoutParams(cs, cs).apply { leftMargin = (w - cs) / 2; topMargin = (h * 0.83f - cs / 2f).toInt() }
            }
        }
        root.addView(logo, FrameLayout.LayoutParams(0, 0))
        root.addView(cover, FrameLayout.LayoutParams(0, 0))
        if (early != null) {
            // already up: the pictures fade in, and their places are set now
            logo.alpha = 0f; cover.alpha = 0f
            logo.animate().alpha(0.55f).setDuration(180).start(); cover.animate().alpha(0.55f).setDuration(180).start()
            root.requestLayout()
        } else if (!add(svc, root, takeKeys = true)) return
        CocoonMute.on(svc, "launch")
        // the emulator's own logo still runs a moment after it's in front (RetroArch about 0.7 s)
        val full = when {
            RetroArch.isRa(pkg) -> 1_800L
            DolphinMenu.isDolphin(pkg) -> 1_300L
            else -> 900L
        }
        // counted from when the emulator came up (if seen), not from when the start log was read
        val since = if (early != null && preAt > 0) android.os.SystemClock.uptimeMillis() - preAt else 0L
        val hold = (full - since).coerceAtLeast(200L)
        Glyphs.note("startbild: Bild für $pkg, noch ${hold} ms (Emulator seit ${since} ms vorne)")
        watch(svc, root, 6_000, hold) { inFront(svc, pkg) }
    }

    /** A game started from the Game Switcher: its picture and name until it's there. */
    fun showArt(svc: HugminnService, pkg: String, rom: String, title: String) {
        hide(now = true)
        val pal = Palette(svc)
        val pixel = Look.pixel(svc)
        val img = ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        fun load() { (CocoonArt.artForRom(svc, rom, "icon") { load() } ?: CocoonArt.artForRom(svc, rom, "hero") { load() })?.let { img.setImageBitmap(it) } }
        load()
        val col = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(img, LinearLayout.LayoutParams(svc.dp(200), svc.dp(200)))
            addView(TextView(svc).apply {
                text = title; textSize = 22f; setTextColor(pal.onSurface); gravity = Gravity.CENTER; maxLines = 2
                typeface = Look.font(svc, pixel, true); setPadding(svc.dp(24), svc.dp(16), svc.dp(24), 0)
            })
            addView(TextView(svc).apply {
                text = t("Wird gestartet …", "Starting …"); textSize = 14f; setTextColor(pal.onSurfaceVariant); gravity = Gravity.CENTER
                typeface = Look.font(svc, pixel, false); setPadding(0, svc.dp(8), 0, 0)
            })
        }
        val root = keyCatcher(svc).apply { setBackgroundColor(pal.surface) }
        root.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        if (!add(svc, root, takeKeys = true)) return
        CocoonMute.on(svc, "launch")
        // the emulator may be in front already (switching within it): wait for its new picture a little longer
        val t0 = android.os.SystemClock.uptimeMillis()
        watch(svc, root, 8_000, 350) { inFront(svc, pkg) && android.os.SystemClock.uptimeMillis() - t0 > 900 }
    }

    /**
     * A game is being closed by a shortcut: its picture collapses like an old tube, then black until the
     * launcher is back. The emulator still gets its keys (Hugminn may be closing it through its menu).
     * false = off.
     */
    fun closing(svc: HugminnService, pkg: String): Boolean {
        if (!on(svc)) return false
        hide(now = true)
        val root = FrameLayout(svc).apply { setBackgroundColor(0x00000000) }
        val black = View(svc).apply { setBackgroundColor(0xFF000000.toInt()); alpha = 0f }
        val still = ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_XY }
        val beam = View(svc).apply { setBackgroundColor(0xFFFFFFFF.toInt()); alpha = 0f }
        val mp = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        root.addView(black, mp); root.addView(still, mp); root.addView(beam, mp)
        if (!add(svc, root, takeKeys = false, fadeIn = false)) return false
        val ease = PathInterpolator(0.6f, 0f, 0.9f, 0.4f)
        fun collapse() {
            if (view !== root) return
            black.alpha = 1f
            // the picture (or just the white) squeezes into a thin bright line …
            beam.animate().alpha(0.85f).setDuration(200).start()
            listOf(still, beam).forEach { it.animate().scaleY(0.012f).setInterpolator(ease).setDuration(220).start() }
            svc.ui.postDelayed({
                if (view !== root) return@postDelayed
                still.visibility = View.GONE
                beam.alpha = 1f
                // … the line into a dot, and out
                beam.animate().scaleX(0.004f).setDuration(180).setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction {
                    beam.animate().alpha(0f).setDuration(140).start()
                }.start()
            }, 230)
        }
        runCatching {
            svc.takeScreenshot(display, svc.mainExecutor, object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(shot: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                    android.graphics.Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)?.let { still.setImageBitmap(it) }
                    shot.hardwareBuffer.close()
                    collapse()
                }
                override fun onFailure(code: Int) { collapse() }
            })
        }.onFailure { collapse() }
        // black stays until the launcher is back (at least the tube's moment), then fades away
        val t0 = android.os.SystemClock.uptimeMillis()
        watch(svc, root, 4_000, 150) { android.os.SystemClock.uptimeMillis() - t0 > 650 && svc.topAppOn(display).let { it != pkg && it != null } }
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
