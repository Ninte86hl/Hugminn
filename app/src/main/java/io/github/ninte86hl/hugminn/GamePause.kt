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

    /** Pauses [game] on [display] for [who]. */
    fun hold(svc: HugminnService, who: String, game: String, display: Int) {
        val first = owners.isEmpty()
        owners += who
        if (!first && cover != null) return
        pkg = game; coverDisplay = display
        Glyphs.note("pause: $game auf #$display angehalten ($who)")
        runCatching {
            val opts = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()
            svc.startActivity(Intent(svc, GamePauseActivity::class.java)
                .putExtra("title", GameTitle.titles[game])
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS), opts)
        }.onFailure { Glyphs.note("pause: Fenster ging nicht – $it") }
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
        svc.ui.post { cover?.end() }
    }

    /** Ends every pause at once (a touch on the cover). */
    fun releaseAll(svc: HugminnService, why: String) {
        if (owners.isEmpty()) return
        owners.clear()
        Glyphs.note("pause: ${pkg ?: "?"} geht weiter ($why)")
        svc.ui.post { cover?.end() }
    }

    /** No pause by focus for a moment after a touch on the cover (the game takes the focus back first). */
    @Volatile private var quietUntil = 0L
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
        val focusDisplay = when {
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
        if (focusDisplay != gameDisplay && focusPkg != null && focusPkg != svc.packageName && focusPkg != gamePkg) {
            // only when the focus has just moved there (after a touch on the cover it may still be reported there)
            if (moved && !owners.contains("focus") && System.currentTimeMillis() > quietUntil) {
                Glyphs.note("pause: Fokus auf #$focusDisplay ($focusPkg), Spiel auf #$gameDisplay")
                hold(svc, "focus", gamePkg, gameDisplay)
                // the cover's start pulls the buttons to the game's screen: back to the app being used
                val back = focusDisplay
                Thread { runCatching {
                    Thread.sleep(500)
                    if (owners.contains("focus") && Displays.keysReach(svc, back) && Displays.focusedNow() != back) { Displays.focusTo(back); Glyphs.note("pause: Tasten zurück an #$back") }
                } }.start()
            }
        } else if (focusDisplay == gameDisplay && focusPkg == gamePkg && owners.contains("focus")) release(svc, "focus")
    }

    fun touched(svc: HugminnService) {
        quietUntil = System.currentTimeMillis() + 1_500
        val d = coverDisplay
        releaseAll(svc, "Berührung")
        // the touch went to the cover, not the game: the focus (and the buttons) to the game's screen
        Thread { runCatching {
            Thread.sleep(250)
            if (Displays.keysReach(svc, d) && Displays.focusedNow() != d) { Displays.focusTo(d); Glyphs.note("pause: Fokus zurück aufs Spiel #$d") }
            lastFocus = d
        } }.start()
    }
}

/** The see-through cover: dark veil, "Game paused" in the middle. */
class GamePauseActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GamePause.cover = this
        if (!GamePause.active) { end(); return }
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(36), dp(24), dp(36), dp(24))
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFF1F2229.toInt()); cornerRadius = dp(22).toFloat() }
            val icon = LinearLayout(this@GamePauseActivity).apply {
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xFF9ECBFF.toInt()) }
                repeat(2) { i ->
                    addView(View(this@GamePauseActivity).apply { setBackgroundColor(0xFF10243D.toInt()) },
                        LinearLayout.LayoutParams(dp(7), dp(24)).apply { if (i == 1) leftMargin = dp(7) })
                }
            }
            addView(icon, LinearLayout.LayoutParams(dp(56), dp(56)).apply { bottomMargin = dp(12) })
            addView(TextView(this@GamePauseActivity).apply {
                text = t("Spiel pausiert", "Game paused"); setTextColor(Color.WHITE); textSize = 28f
                typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            })
            intent.getStringExtra("title")?.let { title ->
                addView(TextView(this@GamePauseActivity).apply {
                    text = title; setTextColor(0xFFC4C8D2.toInt()); textSize = 15f; gravity = Gravity.CENTER
                    setPadding(0, dp(4), 0, 0)
                })
            }
            addView(TextView(this@GamePauseActivity).apply {
                text = t("Geht weiter, sobald du hier wieder spielst", "Carries on once you play here again")
                setTextColor(0xFFE3E6EC.toInt()); textSize = 13f; gravity = Gravity.CENTER
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFF2C3039.toInt()); cornerRadius = dp(99).toFloat() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x9E08090C.toInt())
            addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        setContentView(root)
        // (no keys: the buttons stay with the app the person is using; a touch here ends the pause)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) HugminnService.instance?.let { GamePause.touched(it) }
        return true
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = onTouchEvent(ev)

    fun end() {
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        if (GamePause.cover === this) GamePause.cover = null
        super.onDestroy()
    }
}
