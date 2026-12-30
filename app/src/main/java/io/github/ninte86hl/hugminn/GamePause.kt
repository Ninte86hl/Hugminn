package io.github.ninte86hl.hugminn

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * "Game paused" on two screens (test): while Hugminn's app list is open or another app on the other screen has
 * the focus, a see-through Hugminn screen lies over the game. The emulator is no longer the app in front on its
 * screen, so it pauses by itself (sound too) – no keys pressed, nothing frozen. The paused picture stays visible
 * under a dark veil with "Game paused" in the middle. A touch on it, or the game getting the focus back, ends it.
 */
object GamePause {
    /** Who wants the game paused right now ("apps", "focus"). */
    private val owners = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile var cover: GamePauseActivity? = null
    @Volatile private var coverDisplay = -1
    @Volatile var pkg: String? = null
        private set

    val active get() = owners.isNotEmpty()

    /**
     * M64Plus AE doesn't stop when another window covers it (its core runs on): it gets its own pause key (F8 of
     * Hugminn's key layer), sent to its screen, and the veil is an overlay that takes no focus – an activity
     * over it would leave that screen without a focused window (Android then reports Hugminn as not responding).
     */
    @Volatile private var keyPaused: String? = null
    /** A release's pause key is still waiting (see ended). */
    @Volatile private var pendingOff = false
    @Volatile private var overlay: View? = null
    @Volatile private var overlayWm: android.view.WindowManager? = null

    private fun pausesByKey(game: String) = M64Layer.isM64(game)

    private fun pauseKey(svc: HugminnService, game: String, display: Int, what: String) {
        val f = M64Layer.fkeys[Hotkeys.Act.PAUSE] ?: return
        M64Layer.inject(svc, f, EmuTest.pad(), 0x501, "tap", "Pause $what", display)
    }

    private fun showOverlay(svc: HugminnService, display: Int, title: String?) {
        svc.ui.post {
            runCatching {
                if (overlay != null) return@runCatching
                val dctx = svc.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(display)?.let { svc.createDisplayContext(it) } ?: svc
                val v = card(dctx, title) { touched(svc) }
                val lp = android.view.WindowManager.LayoutParams(
                    android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START; windowAnimations = 0
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
                val w = Displays.wmFor(svc, display)
                w.addView(v, lp); overlay = v; overlayWm = w
                runCatching { FeedbackBubble.raise(svc) }
            }.onFailure { Glyphs.note("pause: Schleier ging nicht – $it") }
        }
    }

    private fun hideOverlay() {
        val v = overlay ?: return
        overlay = null
        runCatching { overlayWm?.removeViewImmediate(v) }
    }

    /** A game paused by its key that was left while paused: it gets the key when it is in front again. */
    @Volatile private var resumeLater: Pair<String, Int>? = null

    private fun leftGame(svc: HugminnService, now: String?) {
        owners.clear()
        val k = keyPaused; keyPaused = null
        if (k != null) resumeLater = k to coverDisplay
        Glyphs.note("pause: Spiel nicht mehr vorne (${now ?: "Startbildschirm"}), Anzeige weg${if (k != null) " – Pausetaste, sobald es zurück ist" else ""}")
        svc.ui.post { cover?.end(); hideOverlay() }
    }

    /** A new start of [pkg]: no key left over for it. */
    fun started(pkg: String) { if (resumeLater?.first == pkg) resumeLater = null }

    /** Everything ends: veil off, and a game paused by its key gets the key again. */
    private fun ended(svc: HugminnService) {
        val k = keyPaused; keyPaused = null
        val d = coverDisplay
        // still paused by its shortcut: that window again once Hugminn's is gone
        pkg?.let { p -> svc.ui.postDelayed({ ShortcutSign.again(svc, p) }, 700) }
        svc.ui.post { hideOverlay() }
        // the window over RetroArch/Dolphin a moment later: if the list closed because of Home, the launcher comes
        // first and the game doesn't run meanwhile
        svc.ui.postDelayed({ if (!active) cover?.end() }, if (k == null) 500L else 0L)
        // a moment first: the list closing because of Home – the launcher comes, the game must not run meanwhile
        if (k != null) pendingOff = true
        if (k != null) Thread { runCatching {
            Thread.sleep(500)
            if (!pendingOff) return@runCatching
            pendingOff = false
            if (svc.topAppOn(d) == k) pauseKey(svc, k, d, "aus")
            else { resumeLater = k to d; Glyphs.note("pause: $k nicht mehr vorne – bleibt angehalten, Pausetaste, sobald es zurück ist") }
        } }.start()
    }

    /** Pauses [game] on [display] for [who]. */
    fun hold(svc: HugminnService, who: String, game: String, display: Int, giveBack: Boolean = true) {
        val first = owners.isEmpty()
        owners += who
        if (!first && (cover != null || overlay != null)) return
        ShortcutSign.stepAside(svc)
        // the window of the last pause is still there (its end waits a moment): it simply stays
        if (cover != null && !pausesByKey(game) && coverDisplay == display && pkg == game) { Glyphs.note("pause: $game auf #$display bleibt angehalten ($who)"); return }
        pkg = game; coverDisplay = display
        if (pausesByKey(game)) {
            if (!M64Layer.active(svc, game)) {
                owners -= who
                Glyphs.note("pause: $game – keine Pause (Hugminns Tastenebene für M64Plus AE ist nicht eingerichtet)"); return
            }
            Glyphs.note("pause: $game auf #$display angehalten ($who, eigene Pausetaste)")
            // paused again before the release's key went out: it simply stays paused
            if (pendingOff) { pendingOff = false; keyPaused = game; Glyphs.note("pause: war noch angehalten") }
            // paused by its shortcut already: no key (it would carry on)
            else if (ShortcutFeedback.isPaused(game)) Glyphs.note("pause: $game schon per Kürzel pausiert – keine Taste")
            else if (keyPaused == null) { keyPaused = game; pauseKey(svc, game, display, "an") }
            showOverlay(svc, display, GameTitle.titles[game])
            return
        }
        Glyphs.note("pause: $game auf #$display angehalten ($who)")
        runCatching {
            val opts = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()
            svc.startActivity(Intent(svc, GamePauseActivity::class.java)
                .putExtra("title", GameTitle.titles[game])
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS), opts)
        }.onFailure { Glyphs.note("pause: Fenster ging nicht – $it") }
        // the cover takes its screen's focus (it must: a screen whose front app has no focused window makes Android
        // report Hugminn as not responding): the buttons back to the other screen – the list or the app in use
        // (not when the Control Center lies over the game: it keeps the buttons itself)
        if (!giveBack) return
        val back = Displays.second(svc)?.id?.let { if (display == android.view.Display.DEFAULT_DISPLAY) it else android.view.Display.DEFAULT_DISPLAY } ?: return
        Thread { runCatching {
            Thread.sleep(500)
            if (active && cover != null && Displays.keysReach(svc, back) && Displays.focusedNow() != back) { Displays.focusTo(back); Glyphs.note("pause: Tasten zurück an #$back") }
        } }.start()
    }

    /** [from]'s pause goes on as [to]'s, without a moment of play in between; the focus is on [focusDisplay] now. */
    fun handOver(svc: HugminnService, from: String, to: String, focusDisplay: Int) {
        if (!owners.contains(from)) return
        owners += to; owners -= from
        lastFocus = focusDisplay
        Glyphs.note("pause: bleibt angehalten ($from → $to)")
    }

    fun release(svc: HugminnService, who: String) {
        if (!owners.remove(who)) return
        if (owners.isNotEmpty()) return
        Glyphs.note("pause: ${pkg ?: "?"} geht weiter ($who)")
        ended(svc)
    }

    /** Ends every pause at once (a touch on the cover). */
    fun releaseAll(svc: HugminnService, why: String) {
        if (owners.isEmpty()) return
        owners.clear()
        Glyphs.note("pause: ${pkg ?: "?"} geht weiter ($why)")
        ended(svc)
    }

    /** No pause by focus for a moment after a touch on the cover (the game takes the focus back first). */
    @Volatile private var quietUntil = 0L
    /** Hugminn itself moves the focus for a moment (game change): no pause by focus for [ms]. */
    fun quiet(ms: Long) { quietUntil = maxOf(quietUntil, System.currentTimeMillis() + ms) }
    /** The screen with the focus at the last check: a pause comes only when the focus MOVES away from the game. */
    @Volatile private var lastFocus = -1

    /**
     * Focus check on every window change (two screens): an emulator in a game on one screen and an app on the
     * other one has the focus → pause; the game's screen has the focus again → go on.
     */
    fun check(svc: HugminnService) {
        val sec = Displays.second(svc) ?: return
        if (AppDrawer.isOpen) return
        if (svc.own.isOpen) return
        // a game paused by its key, left meanwhile (Home …): its key again once it is back in front
        resumeLater?.let { (p, _) ->
            val d = listOf(android.view.Display.DEFAULT_DISPLAY, sec.id).firstOrNull { svc.topAppOn(it) == p }
            if (d != null && !active && CocoonArt.inMenu(svc, p) != true) {
                resumeLater = null
                // M64Plus AE needs a moment after coming back before it takes keys (at once, the key got lost)
                Thread { runCatching {
                    Thread.sleep(1_200)
                    if (!active && svc.topAppOn(d) == p) pauseKey(svc, p, d, "aus (zurück im Spiel)")
                    else Glyphs.note("pause: $p nicht mehr vorne – Pausetaste bleibt aus")
                } }.start()
            }
        }
        // the game is no longer in front under the veil (Home, launcher, an app on its screen): the veil goes
        if (active) {
            val real = svc.topAppOn(coverDisplay)
            if (real != pkg) { leftGame(svc, real); return }
        }
        val wins = runCatching { svc.windowsOnAllDisplays }.getOrNull() ?: return
        // the screen the buttons go to: Android's one focused screen (each screen may report a focused window of
        // its own – the active window, then the system's answer, decide)
        val flags = StringBuilder()
        val focused = ArrayList<Int>(); val activeOn = ArrayList<Int>()
        for (i in 0 until wins.size()) {
            val id = wins.keyAt(i)
            val apps = wins.valueAt(i).filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            if (apps.any { it.isFocused }) focused += id
            if (apps.any { it.isActive }) activeOn += id
            flags.append("#$id f=${apps.any { it.isFocused }} a=${apps.any { it.isActive }} ")
        }
        // the companion (an overlay, not an app window) holding the focus: the system says where the buttons go
        val companionAt = CocoonArt.windowFocusedOn()?.takeIf { d -> Displays.focusedNow() == d }
        if (companionAt != null) flags.append("Begleiter #$companionAt ")
        val focusDisplay = when {
            companionAt != null -> companionAt
            focused.size == 1 -> focused[0]
            activeOn.size == 1 -> activeOn[0]
            else -> Displays.focusedNow() ?: -1
        }
        // the cover itself, started on the game's screen, pulls Android's focus there: that is no return to the game
        // (the game goes on only by a touch on the cover)
        if (owners.contains("focus") && focusDisplay == coverDisplay) { lastFocus = focusDisplay; return }
        if (focusDisplay != lastFocus) Glyphs.note("pause: Fokus jetzt #$focusDisplay ($flags)")
        if (focusDisplay < 0) return
        val moved = focusDisplay != lastFocus
        lastFocus = focusDisplay
        val displays = listOf(android.view.Display.DEFAULT_DISPLAY, sec.id)
        // the game: an emulator in front on one of the screens (Hugminn's cover over it counts as its own)
        val game = displays.firstNotNullOfOrNull { d ->
            val p = if (active && d == coverDisplay) pkg else svc.topAppOn(d)
            p?.takeIf { it != svc.packageName && Apps.typeOf(it) != AppType.APP && CocoonArt.inMenu(svc, it) != true }?.let { it to d }
        } ?: run { if (owners.contains("focus")) release(svc, "focus"); return }
        val (gamePkg, gameDisplay) = game
        val focusPkg = svc.topAppOn(focusDisplay)
        // the companion (Hugminn's own window) on the focused screen counts like an app there (Michel 15.12.)
        val companionThere = CocoonArt.shownOn() == focusDisplay
        if (focusDisplay != gameDisplay && (companionThere || (focusPkg != null && focusPkg != svc.packageName && focusPkg != gamePkg))) {
            // only when the focus has just moved there (after a touch on the cover it may still be reported there)
            if (moved && !owners.contains("focus") && System.currentTimeMillis() > quietUntil && svc.prefs.pauseOnFocus) {
                Glyphs.note("pause: Fokus auf #$focusDisplay (${if (companionThere) "Begleiter" else focusPkg}), Spiel auf #$gameDisplay")
                hold(svc, "focus", gamePkg, gameDisplay)
            }
        } else if (focusDisplay == gameDisplay && focusPkg == gamePkg && owners.contains("focus")) release(svc, "focus")
    }

    fun touched(svc: HugminnService) {
        quietUntil = System.currentTimeMillis() + 1_500
        val d = coverDisplay
        // back into the game while the app list is open: the list goes (it kept taking the buttons as well)
        if (AppDrawer.isOpen) { Glyphs.note("pause: zurück ins Spiel – App-Liste zu"); svc.ui.post { AppDrawer.close() } }
        releaseAll(svc, "Berührung")
        // the touch went to the cover, not the game: the focus (and the buttons) to the game's screen
        Thread { runCatching {
            Thread.sleep(250)
            if (Displays.keysReach(svc, d) && Displays.focusedNow() != d) { Displays.focusTo(d); Glyphs.note("pause: Fokus zurück aufs Spiel #$d") }
            lastFocus = d
        } }.start()
    }

    /** The veil: dark, "Game paused" in the middle, in Hugminn's style; a touch (lifted) calls [onTouch]. */
    fun card(ctx: android.content.Context, title: String?, hint: String? = null, onTouch: () -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val style = Prefs(ctx).uiStyle
        val pixel = style == UiStyle.PIXEL
        val dots = style == UiStyle.DOTS
        val cocoon = style == UiStyle.COCOON
        val glass = style == UiStyle.GLASS
        val head = Look.font(ctx, pixel, true)
        val body = Look.font(ctx, pixel, false)
        fun round(c: Int, r: Int, stroke: Int = 0, sc: Int = 0) = rounded(c, dp(r).toFloat(), stroke, sc)
        // colours per style: veil, card, title line, chip, chip text
        val veil = when { glass -> 0x730A0C12; dots -> 0xB3060608.toInt(); pixel -> 0xA80A0A10.toInt(); else -> 0x9E08090C.toInt() }
        val cardBg = styleCard(ctx, if (cocoon) 30 else if (dots) 20 else 22)
        val sub = when { glass -> 0xFFC4C8D2.toInt(); dots -> 0xFFB9B9C2.toInt(); pixel -> 0xFFC9C9D6.toInt(); else -> 0xFFC4C8D2.toInt() }
        val chipText = 0xFFE3E6EC.toInt()
        val chipBg: android.graphics.drawable.Drawable = when {
            pixel -> Look.shape(ctx, true, 0xFF34343F.toInt(), dp(8).toFloat())
            dots -> Look.shape(ctx, false, 0x00000000, dp(99).toFloat(), dp(2), 0xFF6A6A74.toInt())
            glass -> round(0x00000000, 99, dp(1), 0x46FFFFFF)
            cocoon -> round(0xFF2A2E37.toInt(), 99)
            else -> round(0xFF2C3039.toInt(), 99)
        }
        // the pause sign
        val icon: View = when {
            pixel -> LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                repeat(2) { i -> addView(View(ctx).apply { setBackgroundColor(0xFFFFD23F.toInt()) }, LinearLayout.LayoutParams(dp(11), dp(32)).apply { if (i == 1) leftMargin = dp(8) }) }
            }
            dots -> object : View(ctx) {
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF4D4D.toInt() }
                override fun onDraw(c: android.graphics.Canvas) {
                    val step = width / 5f; val r = step * 0.33f
                    for (row in 0 until 5) for (col in intArrayOf(1, 3)) c.drawCircle(step * col + step / 2, step * row + step / 2, r, paint)
                }
            }
            else -> LinearLayout(ctx).apply {
                gravity = Gravity.CENTER
                background = when {
                    cocoon -> round(0xFFE8A33D.toInt(), 18)
                    glass -> android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(Palette(ctx).primary) }
                    else -> android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFF9ECBFF.toInt()) }
                }
                val bar = when { cocoon -> 0xFF2A1A05.toInt(); glass -> Palette(ctx).onPrimary; else -> 0xFF10243D.toInt() }
                repeat(2) { i -> addView(View(ctx).apply { background = rounded(bar, dp(2).toFloat()) }, LinearLayout.LayoutParams(dp(7), dp(24)).apply { if (i == 1) leftMargin = dp(7) }) }
            }
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(if (cocoon || glass) 40 else 36), dp(if (cocoon || glass) 26 else 24), dp(if (cocoon || glass) 40 else 36), dp(if (cocoon || glass) 26 else 24))
            background = cardBg
            val iconSize = when { pixel -> 40; dots -> 52; else -> 56 }
            addView(icon, LinearLayout.LayoutParams(dp(iconSize), dp(iconSize)).apply { bottomMargin = dp(12) })
            addView(TextView(ctx).apply {
                text = t("Spiel pausiert", "Game paused"); setTextColor(Color.WHITE); textSize = if (pixel) 24f else 28f
                typeface = head; gravity = Gravity.CENTER
            })
            title?.let { title ->
                addView(TextView(ctx).apply {
                    text = title; setTextColor(sub); textSize = 15f; gravity = Gravity.CENTER; typeface = body
                    setPadding(0, dp(4), 0, 0)
                })
            }
            addView(TextView(ctx).apply {
                text = hint ?: t("Geht weiter, sobald du hier wieder spielst", "Carries on once you play here again")
                setTextColor(chipText); textSize = 13f; gravity = Gravity.CENTER; typeface = body
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = chipBg
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        val root = FrameLayout(ctx).apply {
            setBackgroundColor(veil)
            // Cocoon: its faint diagonal stripes over the veil
            if (cocoon) addView(View(ctx).apply { background = Stripes(dp(24).toFloat()) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        root.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_UP) onTouch(); true }
        return root
    }

    /** The card of Hugminn's style (pause window, shortcut signs): [r] corner radius in dp. */
    fun styleCard(ctx: android.content.Context, r: Int): android.graphics.drawable.Drawable {
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        return when (Prefs(ctx).uiStyle) {
            UiStyle.PIXEL -> Look.shape(ctx, true, 0xFF24242E.toInt(), dp(r).toFloat())
            UiStyle.DOTS -> Look.shape(ctx, false, 0xFF121214.toInt(), dp(r).toFloat(), dp(if (r >= 18) 3 else 2), 0xFF7A7A84.toInt())
            UiStyle.COCOON -> rounded(0xFF1C1F26.toInt(), dp(r).toFloat())
            // like a Control Center tile: the soft colour wash of its ground, smoked glass over it, a light edge
            UiStyle.GLASS -> android.graphics.drawable.LayerDrawable(arrayOf(
                android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    intArrayOf(0xFF1B2440.toInt(), 0xFF2A1F45.toInt(), 0xFF14303A.toInt())).apply { cornerRadius = dp(r).toFloat() },
                rounded(0x3C181A1E, dp(r).toFloat(), dp(1), 0x46FFFFFF),
            ))
            else -> rounded(0xFF1F2229.toInt(), dp(r).toFloat())
        }
    }

    /** The style's sign colours: background of the round sign, colour of the symbol on it. */
    fun styleAccent(ctx: android.content.Context): Pair<Int, Int> = when (Prefs(ctx).uiStyle) {
        UiStyle.PIXEL -> 0xFFFFD23F.toInt() to 0xFF24242E.toInt()
        UiStyle.DOTS -> 0xFFFF4D4D.toInt() to 0xFF121214.toInt()
        UiStyle.COCOON -> 0xFFE8A33D.toInt() to 0xFF2A1A05.toInt()
        UiStyle.GLASS -> Palette(ctx).let { it.primary to it.onPrimary }
        else -> 0xFF9ECBFF.toInt() to 0xFF10243D.toInt()
    }

    /** Faint diagonal stripes (Cocoon). */
    private class Stripes(val w: Float) : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x09FFFFFF; strokeWidth = w }
        override fun draw(c: android.graphics.Canvas) {
            val b = bounds; val span = b.width() + b.height()
            var x = -b.height().toFloat()
            while (x < span) { c.drawLine(x, b.bottom.toFloat(), x + b.height(), b.top.toFloat(), p); x += w * 2 }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }
}

/** The see-through cover over emulators that pause when they aren't in front (RetroArch, Dolphin). */
class GamePauseActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // no window or task animation: closing slid a picture of the game away
        window.setWindowAnimations(0)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        GamePause.cover = this
        if (!GamePause.active) { end(); return }
        setContentView(GamePause.card(this, intent.getStringExtra("title")) { HugminnService.instance?.let { GamePause.touched(it) } })
        // focusable on purpose (see GamePause.hold); keys that still land here are dropped – a touch ends the pause
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean = true

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) HugminnService.instance?.let { GamePause.touched(it) }
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = onTouchEvent(ev)

    /** Fades out first and only then closes: whatever animation Android still plays, it moves an empty window. */
    fun end() {
        if (isFinishing) return
        if (GamePause.cover === this) GamePause.cover = null   // a new pause meanwhile gets its own window
        val v = window?.decorView
        if (v == null || !v.isAttachedToWindow) { close(); return }
        v.animate().alpha(0f).setDuration(110).withEndAction { v.postDelayed({ close() }, 40) }.start()
    }

    private fun close() {
        if (isFinishing) return
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        if (GamePause.cover === this) GamePause.cover = null
        super.onDestroy()
    }
}
