package io.github.ninte86hl.hugminn

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Two screens: Hugminn's own app list on the free screen ("Apps" button of the companion). Tapping an app
 * starts it on that screen, the game on the other one goes on. Quick start row (apps pinned with a long
 * press or Y), five tabs (all, media, games, emulators, tools), grid or list. While open, its window takes
 * the buttons of its screen (the launcher under it gets nothing): D-pad, A open, B back, L1/R1 tabs,
 * Select grid ⇄ list. The window is built once; tabs, view and pins only redraw their own parts.
 * Every touch gives a short vibration.
 */
object AppDrawer {
    private var view: View? = null
    private var wm: WindowManager? = null
    @Volatile var isOpen = false
        private set

    private class App(val pkg: String, val label: String, val icon: Drawable?, val cat: Int)

    private const val ALL = 0; private const val MEDIA = 1; private const val GAMES = 2; private const val EMUS = 3; private const val TOOLS = 4
    private var tab = ALL
    private var apps: List<App> = emptyList()
    /** Redraws the changing parts (true: from the top, the first app chosen). */
    private var refresh: ((Boolean) -> Unit)? = null

    private fun pins(svc: HugminnService): Set<String> = svc.getSharedPreferences("drawer", 0).getStringSet("pins", emptySet()) ?: emptySet()
    private fun setPin(svc: HugminnService, pkg: String, on: Boolean) {
        val s = pins(svc).toMutableSet(); if (on) s += pkg else s -= pkg
        svc.getSharedPreferences("drawer", 0).edit().putStringSet("pins", s).apply()
    }
    private fun listView(svc: HugminnService) = svc.getSharedPreferences("drawer", 0).getBoolean("list", false)
    private fun setListView(svc: HugminnService, on: Boolean) = svc.getSharedPreferences("drawer", 0).edit().putBoolean("list", on).apply()
    /** The view, like the switcher's: 0 grid, 1 list, 2 carousel, 3 cover flow (Select goes round). */
    private fun viewMode(svc: HugminnService): Int = svc.getSharedPreferences("drawer", 0).let { p -> p.getInt("view", if (p.getBoolean("list", false)) 1 else 0) }
    private fun nextView(svc: HugminnService) = svc.getSharedPreferences("drawer", 0).edit().putInt("view", (viewMode(svc) + 1) % 4).apply()

    /** A short click under the finger (touch feedback); stronger for pinning. */
    private fun buzz(svc: HugminnService, strong: Boolean = false) = runCatching {
        val vib = if (android.os.Build.VERSION.SDK_INT >= 31) svc.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") svc.getSystemService(android.os.Vibrator::class.java)
        vib?.vibrate(android.os.VibrationEffect.createPredefined(if (strong) android.os.VibrationEffect.EFFECT_HEAVY_CLICK else android.os.VibrationEffect.EFFECT_CLICK))
    }

    /** Every app with a start screen (not Hugminn, not launchers), with its tab (root-free, off the main thread). */
    private fun load(svc: HugminnService): List<App> {
        val pm = svc.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .filter { it.packageName != svc.packageName && !Apps.isHome(svc, it.packageName) }
            .map { ai ->
                val cat = when {
                    Apps.typeOf(ai.packageName) != AppType.APP -> EMUS
                    ai.category == ApplicationInfo.CATEGORY_GAME -> GAMES
                    ai.category == ApplicationInfo.CATEGORY_AUDIO || ai.category == ApplicationInfo.CATEGORY_VIDEO || ai.category == ApplicationInfo.CATEGORY_IMAGE -> MEDIA
                    else -> TOOLS
                }
                App(ai.packageName, Apps.label(svc, ai.packageName), runCatching { pm.getApplicationIcon(ai) }.getOrNull(), cat)
            }.sortedBy { it.label.lowercase() }
    }

    /** The game paused with its own shortcut when the list opened: resumed once its screen has the focus again. */
    @Volatile private var pausedPkg: String? = null
    /** The emulator frozen while the list is open (SIGSTOP), thawed when it closes. */
    @Volatile private var frozenPkg: String? = null
    /** Freeze instead of pause shortcut (test 13.12.): off – see pauseTop. */
    private const val FREEZE = false

    /** Freezes (STOP) or thaws (CONT) every process of [pkg]; the Aufpasser's flag file goes with it. Off the main thread. */
    private fun signal(pkg: String, sig: String): String? {
        val cmd = Root.script("hugfreeze", "ps -A -o PID,NAME | tail -n +2 | awk -v p=\"\$1\" '\$2==p || index(\$2, p\":\")==1 {print \$1}' | while read x; do kill -\$2 \$x && echo -n \"\$x \"; done\n" +
            "if [ \"\$2\" = STOP ]; then echo \"\$1\" > ${RaGuard.FROZEN}; else rm -f ${RaGuard.FROZEN}; fi\n") ?: return null
        return Root.exec("$cmd ${Root.quote(pkg)} $sig", 3_000)?.trim()
    }

    /** After a restart of Hugminn: an emulator still frozen from before is thawed. */
    fun thawLeftover() = Thread { runCatching {
        val pkg = Root.exec("cat ${RaGuard.FROZEN} 2>/dev/null", 2_000)?.trim()?.ifEmpty { null } ?: return@runCatching
        Glyphs.note("apps: $pkg war noch eingefroren – aufgetaut (${signal(pkg, "CONT")})")
    } }.start()

    private fun thaw() {
        val p = frozenPkg ?: return
        frozenPkg = null
        Thread { runCatching { val r = signal(p, "CONT"); Glyphs.note("apps: $p aufgetaut (Prozesse $r)") } }.start()
    }
    /** The screen of the game behind the list: the other one (the game may run on the lower screen, the list on top). */
    @Volatile var gameDisplay = android.view.Display.DEFAULT_DISPLAY
    /** The screen the list is on (the companion's). */
    @Volatile private var listDisplay = -1
        private set
    @Volatile private var resuming = false

    /** The game on the top screen: paused with the emulator's pause shortcut (before the list takes the buttons). */
    private fun pauseTop(svc: HugminnService) {
        // the pause keys reach only a game on the top screen (Duo: the controller's buttons stay up there) –
        // sent for a game below they would land in the launcher on top (a stray A starts a game there)
        if (!Displays.keysReach(svc, gameDisplay)) { Glyphs.note("apps: Bildschirm-Fokus fest auf dem anderen – keine Pause-Tasten für #$gameDisplay"); return }
        val top = svc.topAppOn(gameDisplay) ?: run { Glyphs.note("apps: kein Spiel auf #$gameDisplay zum Pausieren"); return }
        if (Apps.typeOf(top) == AppType.APP) return
        // test: every emulator frozen (SIGSTOP) instead of its pause shortcut – no keys into the game, also for
        // emulators without a pause shortcut; thawed when the list closes
        // (switched off again: a frozen app blocks Hugminn's own accessibility calls into it – Hugminn hung,
        // the list didn't react – and Dolphin's sound didn't come back after thawing; Log 13.12. 17:3x)
        if (FREEZE) {
            val r = signal(top, "STOP")
            if (!r.isNullOrBlank()) { frozenPkg = top; Glyphs.note("apps: $top eingefroren (Prozesse $r) · Bildschirm-Fokus=${Device.sys(svc, "screen_focus_lock")}") }
            else Glyphs.note("apps: $top – Einfrieren ging nicht")
            if (!isOpen) thaw()
            return
        }
        // only where the emulator has a pause shortcut that stays out of the game: an emulator without one
        // would get the keys as plain game input (phantom presses), and Dolphin passes a shortcut's buttons
        // on to the game as well (Select + A → A in Twilight Princess)
        val acts = EmuConfig.acts(top)
        if (acts == null || Hotkeys.Act.PAUSE !in acts || top.startsWith("org.dolphinemu")) {
            Glyphs.note("apps: $top – keine Pause (${if (acts == null || Hotkeys.Act.PAUSE !in acts) "kein Pause-Kürzel" else "Kürzel-Tasten gingen auch ans Spiel"})"); return
        }
        val combo = Hotkeys.comboOf(svc, top, Hotkeys.Act.PAUSE)
        if (RetroArch.pressCombo(svc, combo, gameDisplay, "Pause")) {
            pausedPkg = top
            // Hugminn's own pause sign, as for a pause pressed by hand
            svc.ui.post { runCatching { ShortcutFeedback.act(svc, top, Hotkeys.Act.PAUSE) } }
        }
    }

    /** The top screen's app window has the focus (no root: the accessibility window list). */
    private fun topHasFocus(svc: HugminnService): Boolean = runCatching {
        val w = svc.windowsOnAllDisplays.get(gameDisplay)?.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
        w != null && (w.isFocused || w.isActive)
    }.getOrDefault(false)

    /**
     * After the list (closed, an app started below, Home …): the paused game goes on as soon as it is in front
     * on the top screen with the focus. Called with every window change (companion tick).
     */
    fun checkResume(svc: HugminnService) {
        val p = pausedPkg ?: return
        if (isOpen || resuming) return
        if (svc.topAppOn(gameDisplay) != p || !topHasFocus(svc)) return
        resuming = true
        Thread {
            try {
                // the focus really on top (the list's screen may still hold it a moment)
                if (Displays.focusedNow() != gameDisplay) return@Thread
                if (RetroArch.pressCombo(svc, Hotkeys.comboOf(svc, p, Hotkeys.Act.PAUSE), gameDisplay, "Weiter")) {
                    pausedPkg = null
                    svc.ui.post { runCatching { ShortcutFeedback.act(svc, p, Hotkeys.Act.PAUSE) } }
                }
            } finally { resuming = false }
        }.start()
    }

    /**
     * A button from Hugminn's key watch while the list is open: the game on the other screen would get it
     * otherwise (Duo: the focus stays with the game's screen for the controller). The D-pad moves the choice here.
     */
    /** A game was started: a pause from an earlier list doesn't belong to it (no "resume" keys into it or the launcher). */
    fun forget(pkg: String) { if (pausedPkg == pkg) { pausedPkg = null; Glyphs.note("apps: Pause von $pkg vergessen (neuer Start)") } }

    fun onKey(e: KeyEvent): Boolean {
        val fr = view ?: return false
        if (e.keyCode in setOf(KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_POWER)) return false
        if (!forwardNoted) { forwardNoted = true; Glyphs.note("apps: Tasten kommen über Hugminn (${KeyEvent.keyCodeToString(e.keyCode)})") }
        if (fr.dispatchKeyEvent(e)) return true
        val dir = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> return true
        }
        if (e.action == KeyEvent.ACTION_DOWN) fr.findFocus()?.let { cur -> cur.focusSearch(dir)?.let { it.requestFocusFromTouch(); it.requestFocus() } }
        return true
    }
    private var forwardNoted = false

    /** Counts the openings: an older D-pad watch stops when the list opened anew. */
    @Volatile private var hatGen = 0
    /** The D-pad is read straight from the controller: its axis in the window is left alone (no double steps). */
    @Volatile private var hatDirect = false

    /**
     * The Duo's D-pad is an axis (no key): with a game in front on the other screen it never reaches the list,
     * and Hugminn's key watch doesn't see axes. So read it straight from the controller (root, getevent) while
     * the list is open – one press at a time – and move the choice with it.
     */
    private fun watchHat(svc: HugminnService) {
        val gen = ++hatGen
        Thread {
            val node = RetroArch.padNode() ?: run { Glyphs.note("apps: Steuerkreuz – kein Controller gefunden"); return@Thread }
            Glyphs.note("apps: Steuerkreuz direkt von $node")
            hatDirect = true
            var fails = 0
            while (isOpen && gen == hatGen && fails < 5) {
                val out = Root.execLong("timeout 15 getevent -l $node | grep -m1 -E 'ABS_HAT0[XY] +(ffffffff|00000001)'", 17_000)?.trim()
                if (out == null) { fails++; Thread.sleep(300); continue }
                if (out.isEmpty() || !isOpen || gen != hatGen) continue
                val neg = out.endsWith("ffffffff")
                val code = if (out.contains("HAT0X")) (if (neg) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT)
                    else (if (neg) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN)
                svc.ui.post {
                    if (isOpen && gen == hatGen) {
                        onKey(KeyEvent(KeyEvent.ACTION_DOWN, code))
                        onKey(KeyEvent(KeyEvent.ACTION_UP, code))
                    }
                }
            }
            if (gen == hatGen) hatDirect = false
            if (fails >= 5) Glyphs.note("apps: Steuerkreuz direkt – getevent geht nicht")
        }.apply { isDaemon = true; name = "hugminn-apps-hat" }.start()
    }

    fun open(svc: HugminnService, display: Int) {
        forwardNoted = false
        close()
        isOpen = true
        gameDisplay = Displays.second(svc)?.let { s -> if (display == s.id) android.view.Display.DEFAULT_DISPLAY else s.id } ?: android.view.Display.DEFAULT_DISPLAY
        listDisplay = display
        Glyphs.note("apps: Liste auf #$display, Spiel auf #$gameDisplay")
        val t0 = android.os.SystemClock.uptimeMillis()
        Thread {
            // the list first (the companion stays until it is there – no launcher in between), the pause after
            val list = runCatching { load(svc) }.getOrDefault(emptyList())
            svc.ui.post {
                apps = list
                if (isOpen) {
                    build(svc, display)
                    Glyphs.note("apps: Liste da nach ${android.os.SystemClock.uptimeMillis() - t0} ms")
                    // the companion goes once the list is drawn (else the launcher shows for a moment)
                    svc.ui.postDelayed({ if (shown) CocoonArt.hide() }, 250)
                }
            }
            Thread.sleep(400)
            if (!isOpen) return@Thread
            // test: Hugminn's see-through pause screen over the game (no keys, nothing frozen) instead of pause keys
            // the setting "pause the game" off: the game goes on while the list is open
            if (!svc.prefs.pauseOnFocus) return@Thread
            val g = svc.topAppOn(gameDisplay)
            if (g != null && g != svc.packageName && Apps.typeOf(g) != AppType.APP) { GamePause.hold(svc, "apps", g, gameDisplay); return@Thread }
            runCatching { pauseTop(svc) }
            // the pause keys took the focus to the game's screen: back to the list (touch-following screen focus)
            if (pausedPkg != null && Displays.second(svc) != null && Displays.keysReach(svc, display) && Displays.focusedNow() != display) Displays.focusTo(display)
        }.start()
    }

    /** The list's window is up. */
    val shown get() = view != null

    /** [linger]: the list stays drawn that long (ms) while the companion comes back over it – no launcher in between. */
    fun close(linger: Long = 0) {
        isOpen = false
        thaw()
        HugminnService.instance?.let { GamePause.release(it, "apps") }
        refresh = null
        val v = view ?: return
        view = null
        if (linger > 0) {
            val w0 = wm; wm = null
            hatGen++; hatDirect = false
            Thread { runCatching { Root.exec("pkill -f 'getevent -l /dev/input'", 2_000) } }.start()
            v.postDelayed({ runCatching { w0?.removeViewImmediate(v) } }, linger)
            return
        }
        hatGen++
        hatDirect = false
        // the D-pad watch waits in getevent: end it at once
        Thread { runCatching { Root.exec("pkill -f 'getevent -l /dev/input'", 2_000) } }.start()
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }

    /** Back to the companion; the buttons go back to the app on the top screen. */
    private fun back(svc: HugminnService) {
        // Auto-lock (the buttons follow the touch): back in the companion the buttons stay there and the game stays
        // paused (Michel 15.12.); only with the focus locked to the game's screen do they go back to the game
        val auto = Displays.second(svc) != null && listDisplay >= 0 && listDisplay != gameDisplay &&
            (Device.sys(svc, "screen_focus_lock")?.trim().let { it == null || it == "0" })
        if (auto && svc.topAppOn(gameDisplay).let { it != null && it != svc.packageName && Apps.typeOf(it) != AppType.APP }) {
            GamePause.handOver(svc, "apps", "focus", listDisplay)
            close(linger = 350)
            runCatching { CocoonArt.refresh(svc) }
            val d = listDisplay
            Thread { runCatching { Thread.sleep(300); if (Displays.focusedNow() != d) Displays.focusTo(d) } }.start()
            Glyphs.note("apps: zurück im Begleiter – Tasten bleiben auf #$d, Spiel bleibt angehalten")
            return
        }
        close(linger = 350)
        runCatching { CocoonArt.refresh(svc) }
        val top = svc.topAppOn(gameDisplay) ?: return
        val task = svc.taskOf(top)
        if (task > 0) runCatching { svc.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(task, 0) }
        // the buttons back to the game; it goes on once the focus is there
        Thread { runCatching { if (Displays.focusedNow() != gameDisplay) Displays.focusTo(gameDisplay) } }.start()
        svc.ui.postDelayed({ checkResume(svc) }, 500)
        svc.ui.postDelayed({ checkResume(svc) }, 1200)
    }

    private fun build(svc: HugminnService, display: Int) {
        val pal = Palette(svc)
        val px = svc.prefs.uiStyle == UiStyle.PIXEL
        val face = Look.font(svc, px, false)
        val bold = Look.font(svc, px, true)
        fun label(s: String, sp: Float, c: Int, b: Boolean = false) = TextView(svc).apply {
            text = s; textSize = sp; setTextColor(c); typeface = if (b) bold else face; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val onGround = if (Backdrop.active(svc)) pal.onSurface else pal.onSurfaceVariant
        var first: View? = null
        // controller: what has the focus gets a ring in the design's colour
        fun View.selectable(r: Int, isFirst: Boolean = false): View {
            isFocusable = true
            setOnFocusChangeListener { v, has -> v.foreground = if (has) Look.shape(svc, px, 0, svc.dp(r).toFloat(), svc.dp(2), pal.primary) else null }
            if (isFirst && first == null) first = this
            return this
        }

        // the options card of an app (long press or X), over the list while open
        var popup: View? = null
        var options: (App) -> Unit = {}
        var focusedApp: () -> App? = { null }
        val dpad = setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        val frame = object : FrameLayout(svc) {
            override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); Glyphs.note("apps: Fensterfokus=$has") }
            // the D-pad of some pads comes as a hat axis, not as keys: with nothing chosen, the first move picks the first app
            override fun dispatchGenericMotionEvent(e: android.view.MotionEvent): Boolean {
                // read straight from the controller already: the hat axis here would move twice
                if (hatDirect && (kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_HAT_X)) > 0.5f || kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y)) > 0.5f ||
                        e.getAxisValue(android.view.MotionEvent.AXIS_HAT_X) == 0f && e.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y) == 0f && e.source and android.view.InputDevice.SOURCE_JOYSTICK != 0 &&
                        kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_X)) < 0.3f && kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_Y)) < 0.3f)) return true
                val moved = kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_HAT_X)) > 0.5f || kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_HAT_Y)) > 0.5f ||
                    kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_X)) > 0.5f || kotlin.math.abs(e.getAxisValue(android.view.MotionEvent.AXIS_Y)) > 0.5f
                if (moved && findFocus() == null) { Glyphs.note("apps: Achse ohne Auswahl → erste App"); first?.requestFocusFromTouch(); return true }
                return super.dispatchGenericMotionEvent(e)
            }
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                val code = Glyphs.logical(e.keyCode)
                // nothing chosen yet (after a touch): the first press of the D-pad or stick picks the first app
                if (code in dpad && findFocus() == null) { Glyphs.note("apps: Steuerkreuz ohne Auswahl → erste App"); if (e.action == KeyEvent.ACTION_DOWN) (popup?.let { p -> p.getFocusables(View.FOCUS_DOWN).firstOrNull() } ?: first)?.requestFocusFromTouch(); return true }
                val mine = code in setOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK,
                    KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_X)
                if (!mine) return super.dispatchKeyEvent(e)
                if (e.action != KeyEvent.ACTION_UP) return true
                if (popup != null) {
                    when (code) {
                        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> findFocus()?.performClick()
                        KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_X -> { removeView(popup); popup = null; first?.requestFocus() }
                    }
                    return true
                }
                when (code) {
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> findFocus().let { f -> if (f is AppStrip) f.open() else f?.performClick() }
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> back(svc)
                    KeyEvent.KEYCODE_BUTTON_L1 -> { tab = (tab + 4) % 5; refresh?.invoke(true) }
                    KeyEvent.KEYCODE_BUTTON_R1 -> { tab = (tab + 1) % 5; refresh?.invoke(true) }
                    KeyEvent.KEYCODE_BUTTON_SELECT -> { nextView(svc); refresh?.invoke(true) }
                }
                return true
            }
        }
        val root = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; background = Look.ground(svc, pal); isClickable = true
            setPadding(svc.dp(18), svc.dp(10), svc.dp(18), svc.dp(12))
        }
        frame.addView(root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        // header: "Muninn · Apps", battery and clock
        val head = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("Muninn", 18f, 0xFF2F7DF0.toInt(), true))
        head.addView(label("  ·  Apps", 14f, onGround), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        svc.getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it >= 0 }?.let {
            head.addView(label("$it %", 13f, onGround).apply { setPadding(0, 0, svc.dp(12), 0) })
        }
        head.addView(android.widget.TextClock(svc).apply { format24Hour = "HH:mm"; format12Hour = "h:mm"; textSize = 15f; setTextColor(pal.onSurface); typeface = bold })
        root.addView(head)

        fun start(a: App) {
            val i = svc.packageManager.getLaunchIntentForPackage(a.pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
            val r = runCatching { svc.startActivity(i, android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()) }
            Glyphs.note("apps: ${a.pkg} auf #$display · ${r.exceptionOrNull() ?: "ok"}")
            if (r.isFailure) Notice.show(svc, t("${a.label} startet nicht auf diesem Bildschirm", "${a.label} won't start on this screen"), corner = true)
            else {
                // the game stays paused: the app on this screen has the focus now (hand the pause on, no gap)
                GamePause.handOver(svc, "apps", "focus", display)
                close()
            }
        }
        fun pinMark(size: Int) = FrameLayout(svc).apply {
            background = Look.shape(svc, px, 0xCC000000.toInt(), svc.dp(size / 2 + 2).toFloat())
            addView(IconView(svc, IconView.Kind.PIN, size - 8).styled(pal, px).apply { setColor(pal.primary) }, FrameLayout.LayoutParams(svc.dp(size - 8), svc.dp(size - 8), Gravity.CENTER))
        }
        var redraw: (Boolean) -> Unit = {}
        val appOf = HashMap<View, App>()
        focusedApp = { var v: View? = frame.findFocus(); var a: App? = null; while (v != null && a == null) { a = appOf[v]; v = v.parent as? View }; a }
        options = { a ->
            buzz(svc, strong = true)
            popup?.let { frame.removeView(it) }
            val pinnedNow = a.pkg in pins(svc)
            val shade = FrameLayout(svc).apply { setBackgroundColor(0x8C000000.toInt()); isClickable = true; setOnClickListener { frame.removeView(this); popup = null } }
            val card = LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL; setPadding(svc.dp(14), svc.dp(12), svc.dp(14), svc.dp(12))
                background = Look.shape(svc, px, pal.surfaceHigh, svc.dp(16).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else 0, pal.tileEdge)
                isClickable = true
            }
            card.addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(0, 0, 0, svc.dp(8))
                addView(ImageView(svc).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(svc.dp(28), svc.dp(28)))
                addView(label(a.label, 15f, pal.onSurface, true).apply { setPadding(svc.dp(10), 0, 0, 0) })
            })
            fun item(text: String, act: () -> Unit) = card.addView(label(text, 14f, pal.onSurface).apply {
                setPadding(svc.dp(10), svc.dp(9), svc.dp(10), svc.dp(9))
                isClickable = true; setOnClickListener { buzz(svc); frame.removeView(shade); popup = null; act() }
                selectable(10)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            item(if (pinnedNow) t("Lösen", "Unpin") else t("Anpinnen", "Pin")) { setPin(svc, a.pkg, !pinnedNow); redraw(false) }
            item(t("App-Info", "App info")) {
                runCatching { svc.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${a.pkg}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()) }
                close()
            }
            item(t("Abbrechen", "Cancel")) { first?.requestFocus() }
            shade.addView(card, FrameLayout.LayoutParams((svc.resources.displayMetrics.widthPixels * 0.5f).toInt().coerceAtLeast(svc.dp(260)), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            frame.addView(shade, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            popup = shade
            card.post { (card.getChildAt(1))?.requestFocusFromTouch() }
        }
        fun togglePin(a: App) = options(a)
        fun tile(a: App, size: Int, pinned: Boolean): View = FrameLayout(svc).apply {
            val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, svc.dp(4), 0, svc.dp(4)) }
            col.addView(ImageView(svc).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(svc.dp(size), svc.dp(size)))
            col.addView(label(a.label, 11f, pal.onSurface).apply { gravity = Gravity.CENTER; setPadding(0, svc.dp(3), 0, 0) },
                LinearLayout.LayoutParams(svc.dp(size + 22), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            // pinned: the pin at the icon's lower right, like the switcher's
            if (pinned) addView(pinMark(20), FrameLayout.LayoutParams(svc.dp(20), svc.dp(20), Gravity.TOP or Gravity.END).apply { topMargin = svc.dp(size - 10) })
            isClickable = true
            setOnClickListener { buzz(svc); start(a) }
        }.selectable(12, isFirst = true).also { appOf[it] = a }

        // quick start: the pinned apps (hidden while none is pinned)

        // the five tabs (built once, only their colours change)
        val names = listOf(t("Alle", "All"), t("Medien", "Media"), t("Spiele", "Games"), t("Emulatoren", "Emulators"), "Tools")
        val tabs = LinearLayout(svc).apply { setPadding(0, svc.dp(8), 0, svc.dp(6)) }
        val tv = names.mapIndexed { i, n ->
            label(n, 13f, onGround).apply {
                gravity = Gravity.CENTER; setPadding(svc.dp(12), svc.dp(5), svc.dp(12), svc.dp(5))
                isClickable = true; setOnClickListener { buzz(svc); tab = i; redraw(true) }
                selectable(14)
                tabs.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = svc.dp(4) })
            }
        }
        root.addView(HorizontalScrollView(svc).apply { isHorizontalScrollBarEnabled = false; addView(tabs) })

        val list = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(svc).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // below: only the button hints with the user's glyphs, like the switcher's – each can be tapped as well
        val bar = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, svc.dp(8), 0, 0) }
        fun hint(keys: List<Int>, text: String, act: () -> Unit) = bar.addView(LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            keys.forEach { addView(Glyphs.chip(svc, svc.prefs, pal, it, 22), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = svc.dp(3) }) }
            addView(label(text, 12f, onGround).apply { setPadding(svc.dp(4), 0, svc.dp(14), 0) })
            isClickable = true; setOnClickListener { buzz(svc); act() }
        })
        hint(listOf(KeyEvent.KEYCODE_BUTTON_A), t("Öffnen", "Open")) { frame.findFocus()?.performClick() ?: first?.requestFocus() }
        hint(listOf(KeyEvent.KEYCODE_BUTTON_B), t("Zurück", "Back")) { back(svc) }
        hint(listOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1), t("Kategorie wechseln", "Change category")) { tab = (tab + 1) % 5; redraw(true) }
        hint(listOf(KeyEvent.KEYCODE_BUTTON_SELECT), t("Ansicht", "View")) { nextView(svc); redraw(true) }
        bar.gravity = Gravity.CENTER
        root.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // only the parts that change: quick start, tab colours, the toggle's word and the apps of the tab
        redraw = { toTop ->
            val pinned = emptySet<String>()
            first = null
            appOf.clear()
            tv.forEachIndexed { i, v ->
                val on = i == tab
                v.setTextColor(if (on) pal.onPrimary else onGround); v.typeface = if (on) bold else face
                v.background = if (on) Look.shape(svc, px, pal.primary, svc.dp(14).toFloat()) else null
            }
            val mode = viewMode(svc)
            val asList = mode == 1
            val keep = scroll.scrollY
            list.removeAllViews()
            val shown = if (tab == ALL) apps else apps.filter { it.cat == tab }
            if (shown.isEmpty()) list.addView(label(t("Keine Apps in dieser Kategorie", "No apps in this category"), 13f, onGround).apply { setPadding(0, svc.dp(16), 0, 0) })
            else if (mode >= 2) {
                // carousel / cover flow: one strip filling the room
                val strip = AppStrip(svc, pal, mode == 3, shown.map { it.icon }, shown.map { it.label }, 0, onOpen = { i -> buzz(svc); start(shown[i]) }, onMove = {})
                strip.setOnFocusChangeListener { _, _ -> }
                list.addView(strip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
                first = strip
            }
            else if (asList) shown.forEach { a ->
                list.addView(LinearLayout(svc).apply {
                    gravity = Gravity.CENTER_VERTICAL; setPadding(svc.dp(4), svc.dp(6), svc.dp(4), svc.dp(6))
                    addView(ImageView(svc).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(svc.dp(32), svc.dp(32)))
                    addView(label(a.label, 15f, pal.onSurface).apply { setPadding(svc.dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    if (a.pkg in pinned) addView(IconView(svc, IconView.Kind.PIN, 16).styled(pal, px).apply { setColor(pal.primary) }, LinearLayout.LayoutParams(svc.dp(18), svc.dp(18)))
                    isClickable = true
                    setOnClickListener { buzz(svc); start(a) }
                        }.selectable(10, isFirst = true).also { appOf[it] = a })
            } else shown.chunked(6).forEach { chunk ->
                val r = LinearLayout(svc)
                chunk.forEach { r.addView(tile(it, 40, it.pkg in pinned), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
                repeat(6 - chunk.size) { r.addView(View(svc), LinearLayout.LayoutParams(0, 1, 1f)) }
                list.addView(r)
            }
            // a new tab or view: from the top, the first app chosen; a pin: stays where it was
            if (toTop) { scroll.scrollTo(0, 0); root.post { first?.requestFocus() } } else scroll.post { scroll.scrollTo(0, keep) }
        }
        refresh = redraw
        redraw(true)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // focusable: the list takes the buttons of its screen, the launcher under it gets none
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            windowAnimations = 0   // at once: no fade with the launcher showing through
        }
        val w = Displays.wmFor(svc, display)
        runCatching { w.addView(frame, lp); view = frame; wm = w }.onFailure { Crash.note(svc, it); isOpen = false }
        // the D-pad (an axis) straight from the controller
        if (Displays.second(svc) != null) watchHat(svc)
        // the feedback button of test builds stays on top
        runCatching { FeedbackBubble.raise(svc) }
        frame.post { first?.requestFocus() }
        svc.ui.postDelayed({ if (view === frame) Thread { runCatching { Displays.focusTo(display) } }.start() }, 250)
    }
}
