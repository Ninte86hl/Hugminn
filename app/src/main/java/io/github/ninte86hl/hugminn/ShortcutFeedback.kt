package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * A small sign when an emulator shortcut is used in a game: saved / loaded with the slot, slot changed,
 * fast forward on (a badge stays in the corner while it runs), pause, reset, speed. Hugminn only watches
 * the buttons (the emulator gets them as before) – M64Plus AE's Select layer reports its own.
 * The slot is counted by Hugminn: it starts at 0 and only follows the shortcuts, not the emulator's menu.
 */
object ShortcutFeedback {
    private val slot = HashMap<String, Int>()
    private val fast = HashMap<String, Boolean>()
    private val paused = HashMap<String, Boolean>()
    private val held = HashSet<Int>()
    private var badge: View? = null
    private var badgePkg: String? = null

    fun enabled(svc: HugminnService) = svc.prefs.shortcutFeedback

    fun isFast(pkg: String) = fast[pkg] == true

    /** Its pause ended without the shortcut (the hidden menu closed some other way …). */
    fun pauseEnded(svc: HugminnService, pkg: String) { if (paused[pkg] == true) { paused[pkg] = false; ShortcutSign.pauseOff(svc, "Pause beendet") } }

    /** Paused by its shortcut (as far as Hugminn counted). */
    fun isPaused(pkg: String) = paused[pkg] == true

    private val ownDown = HashSet<Int>()
    private val ownSwallowed = HashSet<Int>()

    /**
     * With Hugminn on: what Hugminn does itself – the FPS (its own display) everywhere, and closing the
     * emulator where the emulator has no shortcut for it (Dolphin …). Takes those keys (true).
     */
    /** A game is really in front: an emulator, not the launcher (nor the launcher back over a closed emulator). */
    fun inGame(svc: HugminnService, pkg: String): Boolean {
        if (Apps.typeOf(pkg) == AppType.APP || Apps.isHome(svc, pkg) || Apps.isFrontend(pkg)) return false
        // no app on top means the launcher (Cocoon) is: no game then
        if (svc.homeInFront) return false
        val top = svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) ?: return false
        return top == pkg && !Apps.isHome(svc, top)
    }

    /** Keys still held when a game was closed: their rest (repeats, letting go) never reaches the launcher. */
    private val afterExit = HashSet<Int>()
    @Volatile private var afterExitUntil = 0L

    private var catcher: android.view.View? = null

    /**
     * A game was closed by its shortcut: the keys still held (and everything for a moment) never reach the
     * launcher – taken here, and by an invisible window that holds the focus until they're let go.
     */
    private fun closed(svc: HugminnService) {
        afterExit.clear(); afterExit.addAll(held); afterExit.addAll(ownDown)
        afterExitUntil = android.os.SystemClock.uptimeMillis() + 500
        Glyphs.note("beenden: Tasten zurückgehalten bis losgelassen: ${afterExit.joinToString { KeyEvent.keyCodeToString(it) }}")
        svc.ui.post {
            if (catcher != null) return@post
            val wm = svc.getSystemService(WindowManager::class.java)
            val v = object : android.widget.FrameLayout(svc) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    Glyphs.note("beenden: ${KeyEvent.keyCodeToString(event.keyCode)} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"} abgefangen (Fenster)")
                    return true
                }
            }
            val lp = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
                .apply { gravity = Gravity.TOP or Gravity.START }
            if (runCatching { wm.addView(v, lp) }.isFailure) return@post
            catcher = v
            val t0 = android.os.SystemClock.uptimeMillis()
            fun check() {
                val waited = android.os.SystemClock.uptimeMillis() - t0
                if ((afterExit.isEmpty() && android.os.SystemClock.uptimeMillis() > afterExitUntil + 300) || waited > 8_000) {
                    runCatching { wm.removeView(v) }; catcher = null
                } else svc.ui.postDelayed({ check() }, 100)
            }
            svc.ui.postDelayed({ check() }, 300)
        }
    }

    fun take(svc: HugminnService, e: KeyEvent): Boolean {
        val c = e.keyCode
        // just closed: the held keys until let go, everything else for a moment
        if (c in afterExit) {
            if (e.action == KeyEvent.ACTION_UP) { afterExit -= c; Glyphs.note("beenden: ${KeyEvent.keyCodeToString(c)} losgelassen, abgefangen") }
            held -= c; ownDown -= c; return true
        }
        if (android.os.SystemClock.uptimeMillis() < afterExitUntil) return true
        if (e.action == KeyEvent.ACTION_UP) { ownDown -= c; return ownSwallowed.remove(c) }
        if (e.action != KeyEvent.ACTION_DOWN) return false
        if (e.repeatCount > 0) return c in ownSwallowed
        ownDown += c
        val pkg = svc.foregroundPkg ?: return false
        if (M64Layer.isArmsx(pkg) && c == EmuShortcuts.standard()[Hotkeys.Act.MENU]?.getOrNull(1))
            Glyphs.note("kürzel: ARMSX Nord · gehalten ${ownDown.map { KeyEvent.keyCodeToString(it) }} · an=${enabled(svc)} · im Spiel=${inGame(svc, pkg)}")
        if (!enabled(svc) || !inGame(svc, pkg) || M64Layer.active(svc, pkg)) return false
        val std = EmuShortcuts.standard()
        // paused through the hidden menu: Select + A ends it, Select + Start closes as always, every other key
        // stays away from the menu under the picture
        if (MenuPause.pausedPkg == pkg) {
            val isPause = std[Hotkeys.Act.PAUSE]?.let { it.size == 2 && it[1] == c && it[0] in ownDown } == true
            val isExit = std[Hotkeys.Act.EXIT]?.let { it.size == 2 && it[1] == c && it[0] in ownDown } == true
            if (isPause) { ownSwallowed += c; MenuPause.toggle(svc, pkg); return true }
            if (isExit) MenuPause.resume(svc, back = false)
            else if (MenuPause.swallow(e, pkg)) { ownSwallowed += c; return true }
        }
        // ARMSX: its menu only opens with the shortcut – the same shortcut closes it again (like Back)
        // Dolphin: likewise for its side menu (its own shortcut only opens it; pressed again it reached the menu)
        if ((M64Layer.isArmsx(pkg) || DolphinMenu.isDolphin(pkg) || pkg.startsWith("me.magnum.melond")) && std[Hotkeys.Act.MENU]?.let { it.size == 2 && it[1] == c && it[0] in ownDown } == true &&
            (if (DolphinMenu.isDolphin(pkg)) DolphinMenu.open(svc, pkg) else armsxMenuOpen(svc, pkg)).also { Glyphs.note("kürzel: Menü offen=$it in $pkg") }) {
            ownSwallowed += c
            Glyphs.note("kürzel: ${KeyEvent.keyCodeToString(c)} → Menü zu (Hugminn) in $pkg")
            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            return true
        }
        val acts = EmuConfig.acts(pkg)
        val own = buildList {
            add(Hotkeys.Act.FPS)
            // closing always Hugminn's: home at once (the system's own animation), the emulator closed behind it
            add(Hotkeys.Act.EXIT)
            // Dolphin: pause and reset through its side menu
            if (DolphinMenu.isDolphin(pkg)) { add(Hotkeys.Act.PAUSE); add(Hotkeys.Act.RESET) }
            // Eden: everything through its menus (it has no shortcuts of its own)
            // (its turbo switch in the quick settings made it crash when switched from outside: no fast forward)
            if (DolphinMenu.isEden(pkg)) { add(Hotkeys.Act.PAUSE); add(Hotkeys.Act.MENU) }
            // Azahar: no menu shortcut of its own – its side menu opens and closes with Back
            if (pkg.startsWith("org.azahar_emu")) add(Hotkeys.Act.MENU)
            // Thread3D likewise, unless a menu shortcut is set there
            if (pkg.startsWith("org.thread3d") && Hotkeys.comboOf(svc, pkg, Hotkeys.Act.MENU).isEmpty()) add(Hotkeys.Act.MENU)
            // no pause of their own: through their menu, hidden under a still picture
            if (MenuPause.isFor(pkg)) add(Hotkeys.Act.PAUSE)
        }
        val a = own.firstOrNull { val k = std.getValue(it); k.size == 2 && k[1] == c && k[0] in ownDown } ?: return false
        ownSwallowed += c
        if (a == Hotkeys.Act.EXIT) closed(svc)
        Glyphs.note("kürzel: ${KeyEvent.keyCodeToString(c)} → $a (Hugminn selbst) in $pkg")
        if (a == Hotkeys.Act.EXIT) closeBehind(svc, pkg)
        else if (a == Hotkeys.Act.PAUSE && MenuPause.isFor(pkg)) MenuPause.toggle(svc, pkg)
        else if (DolphinMenu.isDolphin(pkg) && a != Hotkeys.Act.FPS) DolphinMenu.run(svc, pkg, a, e, still = true, done = { act(svc, pkg, a) }) {}
        // Eden's side menu opens and closes with Back
        else if ((DolphinMenu.isEden(pkg) || pkg.startsWith("org.azahar_emu") || pkg.startsWith("org.thread3d")) && a == Hotkeys.Act.MENU) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        // the notice at once (the menu work behind the picture takes a moment)
        else if (DolphinMenu.isEden(pkg) && a != Hotkeys.Act.FPS) { act(svc, pkg, a); DolphinMenu.run(svc, pkg, a, e, still = true, done = {}) {} }
        else act(svc, pkg, a, force = true)
        return true
    }

    /** ARMSX's in-game menu on screen (its "Resume" entry, or the "Hide menu" button). */
    private fun armsxMenuOpen(svc: HugminnService, pkg: String): Boolean {
        // walked by hand: its Compose view doesn't find a description by text search
        fun walk(n: android.view.accessibility.AccessibilityNodeInfo?, d: Int): Boolean {
            if (n == null || d > 25) return false
            val t = n.text?.toString()?.trim(); val desc = n.contentDescription?.toString()?.trim()
            // English and German (ARMSX1 follows the system language)
            // melonDS: "PAUSED" in its pause menu
            if (t == "Resume" || t == "Fortsetzen" || t == "PAUSED" || desc in setOf("Hide menu", "In-game menu", "Menü im Spiel", "Menü ausblenden")) return true
            for (i in 0 until n.childCount) if (walk(n.getChild(i), d + 1)) return true
            return false
        }
        return svc.roots().filter { it.packageName == pkg }.any { walk(it, 0) }
    }

    /** What Hugminn does itself for [a] (as its shortcut would), for the shortcut test. false = nothing of its own. */
    fun runOwn(svc: HugminnService, pkg: String, a: Hotkeys.Act): Boolean = when {
        // M64Plus AE: its Select layer (keys pressed by the test don't pass Hugminn's key watch)
        M64Layer.active(svc, pkg) && a != Hotkeys.Act.FPS && a != Hotkeys.Act.EXIT -> M64Layer.trigger(svc, a, EmuTest.pad(), 0x501)
        a == Hotkeys.Act.FPS -> { svc.ui.post { act(svc, pkg, a, force = true) }; true }
        a == Hotkeys.Act.EXIT -> { svc.ui.post { closed(svc); closeBehind(svc, pkg) }; true }
        DolphinMenu.isDolphin(pkg) && (a == Hotkeys.Act.PAUSE || a == Hotkeys.Act.RESET) -> {
            val e = KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A, 0, 0, EmuTest.pad(), 0, 0, 0x501)
            svc.ui.post { DolphinMenu.run(svc, pkg, a, e, still = true, done = { act(svc, pkg, a) }) {} }; true
        }
        else -> false
    }

    /**
     * Closing: home at once with the system's own animation; the emulator is closed behind it once it has
     * written its saves – RetroArch after its save interval (Hugminn sets it to 5 s), the others a moment
     * later. Not if it came back to the front meanwhile.
     */
    @Volatile private var closedPkg: String? = null
    @Volatile private var closedAt = 0L

    /** [pkg] was just closed by Hugminn's own exit shortcut. */
    fun closing(pkg: String) = pkg == closedPkg && android.os.SystemClock.uptimeMillis() - closedAt < 15_000

    private fun closeBehind(svc: HugminnService, pkg: String) {
        closedPkg = pkg; closedAt = android.os.SystemClock.uptimeMillis()
        StartTiming.closing(svc, pkg)
        fast[pkg] = false; showBadge(svc, null)
        // the launcher's own task to the front (Home would send Cocoon back to its start page): it stays where
        // it was, the game list; only if its task isn't known, Home
        val home = Apps.chosenHome ?: runCatching {
            svc.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()
        val task = home?.let { svc.taskOf(it) } ?: -1
        val moved = task > 0 && runCatching {
            val opts = android.app.ActivityOptions.makeCustomAnimation(svc, android.R.anim.fade_in, android.R.anim.fade_out).toBundle()
            svc.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(task, 0, opts)
            true
        }.getOrDefault(false)
        if (!moved) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
        Glyphs.note("beenden: ${if (moved) "$home nach vorne (Task $task)" else "Home"}")
        val fastRa = RetroArch.isRa(pkg) && svc.prefs.raFastQuit
        val wait = if (fastRa) 300L else 2_500L
        Glyphs.note("beenden: Home, $pkg wird in ${wait / 1000.0} s im Hintergrund geschlossen")
        svc.ui.postDelayed({
            if (!fastRa && svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) == pkg) { Glyphs.note("beenden: $pkg ist wieder vorne – bleibt offen"); return@postDelayed }
            Thread {
                // RetroArch with a game (a core loaded): its in-game saves need a few seconds more; its menu alone doesn't
                if (!fastRa && RetroArch.isRa(pkg) && GameTitle.raCore(pkg)) { Glyphs.note("beenden: RetroArch mit Spiel – 4 s mehr zum Speichern"); Thread.sleep(4_000) }
                Root.execLong("am force-stop ${Root.quote(pkg)}", 5_000)
                Glyphs.note("beenden: $pkg geschlossen")
            }.start()
        }, wait)
    }

    /** Watches the keys in a game (never takes them): a finished shortcut shows its sign. */
    fun onKey(svc: HugminnService, e: KeyEvent) {
        val pkg = svc.foregroundPkg ?: return
        if (e.action == KeyEvent.ACTION_UP) {
            held -= e.keyCode
            return
        }
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return
        held += e.keyCode
        // Eden has no shortcuts of its own: only what Hugminn does itself (take) shows anything
        if (!inGame(svc, pkg) || M64Layer.active(svc, pkg) || DolphinMenu.isEden(pkg)) return
        // the emulator's own close shortcut (also with Hugminn off): the rest of the keys stays away from the launcher
        if (!enabled(svc)) {
            if (Hotkeys.comboOf(svc, pkg, Hotkeys.Act.EXIT).let { k -> k.isNotEmpty() && e.keyCode in k && k.all { it in held } }) closed(svc)
            return
        }
        val a = Hotkeys.list(svc, pkg).firstOrNull { (_, keys) -> e.keyCode in keys && keys.all { it in held } }?.first ?: return
        // ARMSX3 has no fast forward yet (its entry does nothing): no notice for it
        if (a == Hotkeys.Act.FAST && pkg.startsWith("com.armsx3")) return
        act(svc, pkg, a, if (a == Hotkeys.Act.FAST) !isFast(pkg) else null)
    }

    /** One shortcut used: remember its effect and show it. [on] = the new fast forward state. */
    fun act(svc: HugminnService, pkg: String, a: Hotkeys.Act, on: Boolean? = null, force: Boolean = false) {
        val s = slot[pkg] ?: 0
        if (a == Hotkeys.Act.FAST) {
            fast[pkg] = on ?: !isFast(pkg)
            showBadge(svc, pkg)
        }
        if (a == Hotkeys.Act.EXIT) { closed(svc); paused[pkg] = false; ShortcutSign.pauseOff(svc, "beendet") }
        if (a == Hotkeys.Act.MENU && paused[pkg] == true) { paused[pkg] = false; ShortcutSign.pauseOff(svc, "Emulator-Menü") }
        if (a == Hotkeys.Act.EXIT && !enabled(svc)) StartTiming.closing(svc, pkg)
        if (!enabled(svc) && !force) return
        // only the most important ones; slots and the emulator menu come later in the Control Center
        val text = when (a) {
            // the emulator's own slot number isn't known to Hugminn: only the direction
            // slots and speed: with the Control Center's slot window (EmuShortcuts.core)
            Hotkeys.Act.SLOT -> { slot[pkg] = (s + 1) % 10; return }
            Hotkeys.Act.SLOT_PREV -> { slot[pkg] = (s + 9) % 10; return }
            Hotkeys.Act.SAVE -> "↓" to t("Gespeichert", "Saved")
            Hotkeys.Act.LOAD -> "↑" to t("Geladen", "Loaded")
            // closing: the short picture until the launcher is back (or a sign when that's off)
            Hotkeys.Act.EXIT -> return
            Hotkeys.Act.FPS -> {
                // Hugminn's own display instead of the emulator's
                val on = if (svc.prefs.fpsKeyFull) {
                    svc.prefs.overlayOn = !svc.prefs.overlayOn; svc.prefs.overlayOn
                } else {
                    svc.overlay.fpsOnly = !svc.overlay.fpsOnly; svc.overlay.fpsOnly
                }
                runCatching { svc.overlay.refresh() }
                // on for this game: away while it isn't in front
                fpsGame = if (on) pkg else null; fpsHidden = false
                "#" to (if (on) t("FPS-Anzeige an", "FPS display on") else t("FPS-Anzeige aus", "FPS display off"))
            }
            Hotkeys.Act.FAST -> if (isFast(pkg)) "»" to t("Vorspulen an", "Fast forward on") else "›" to t("Normale Geschwindigkeit", "Normal speed")
            // pause: the pause window (in Hugminn's style) instead of a sign
            Hotkeys.Act.PAUSE -> {
                val p = paused[pkg] != true; paused[pkg] = p
                if (p) ShortcutSign.pauseOn(svc, pkg) else ShortcutSign.pauseOff(svc, "Kürzel")
                return
            }
            Hotkeys.Act.RESET -> { if (paused[pkg] == true) ShortcutSign.pauseOff(svc, "Neustart"); paused[pkg] = false; "↺" to t("Neustart", "Reset") }
            Hotkeys.Act.REWIND -> return
            else -> return
        }
        ShortcutSign.show(svc, pkg, text.first, text.second)
    }

    /** The emulator is no longer in front (or closed): its badge goes, its states stay until it restarts. */
    /** The FPS display switched on by a game's shortcut: shown only while that game is in front (not over the launcher). */
    private var fpsGame: String? = null
    private var fpsHidden = false

    /** [pkg] really in front: an app window of it on top of a screen (not just a late window event, e.g. Thread3D's lower picture). */
    private fun inFront(svc: HugminnService, pkg: String): Boolean =
        listOfNotNull(android.view.Display.DEFAULT_DISPLAY, Displays.second(svc)?.id).any { svc.topAppOn(it) == pkg }

    private fun followFps(svc: HugminnService, pkg: String?) {
        val g = fpsGame ?: return
        val here = pkg == g && inFront(svc, g)
        val shown = if (svc.prefs.fpsKeyFull) svc.prefs.overlayOn else svc.overlay.fpsOnly
        // switched off meanwhile by other means: forget the game
        if (!shown && !fpsHidden) { fpsGame = null; return }
        if (here == !fpsHidden) return
        fpsHidden = !here
        if (svc.prefs.fpsKeyFull) svc.prefs.overlayOn = here else svc.overlay.fpsOnly = here
        runCatching { svc.overlay.refresh() }
        Glyphs.note("kürzel: FPS-Anzeige ${if (here) "wieder an ($g vorne)" else "aus ($g nicht vorne)"}")
    }

    private var recheckSvc: HugminnService? = null
    private val recheck = Runnable {
        val svc = recheckSvc ?: return@Runnable
        val p = svc.foregroundPkg
        followFps(svc, p)
        if (p != null && isFast(p) && (badge == null) == inFront(svc, p)) showBadge(svc, p)
        else if (badge != null && (p == null || !inFront(svc, p))) showBadge(svc, null)
    }

    fun foreground(svc: HugminnService, pkg: String?) {
        EmuTest.foreground(svc, pkg)
        followFps(svc, pkg)
        if (MenuPause.pausedPkg != null && MenuPause.pausedPkg != pkg) MenuPause.resume(svc, back = false)
        EmuOsd.retryIfPending(svc)
        if (pkg != badgePkg || (pkg != null && badge == null && isFast(pkg))) showBadge(svc, pkg)
        // window events come before the screen has changed: look again a moment later
        svc.ui.removeCallbacks(recheck); recheckSvc = svc; svc.ui.postDelayed(recheck, 700)
        // the pause shortcut's window: away while its game isn't in front, back when it is (still paused)
        ShortcutSign.veilPkg?.let { v -> if (pkg != v) ShortcutSign.pauseOff(svc, "nicht mehr vorne", forget = false) else ShortcutSign.again(svc, pkg) }
    }

    /** The emulator was started anew: slot back to 0, no fast forward, not paused. */
    fun restarted(svc: HugminnService, pkg: String) {
        slot.remove(pkg); fast.remove(pkg); paused.remove(pkg)
        if (ShortcutSign.veilPkg == pkg) ShortcutSign.pauseOff(svc, "neu gestartet")
        if (badgePkg == pkg) showBadge(svc, pkg)
    }

    /** The fast forward badge in the top corner, for the emulator in front while it runs. */
    private fun showBadge(svc: HugminnService, pkg: String?) = svc.ui.post {
        val wm = svc.getSystemService(WindowManager::class.java)
        // only over the game itself: never over the launcher (keys or late events after closing)
        val want = pkg != null && isFast(pkg) && enabled(svc) && pkg == svc.foregroundPkg && inGame(svc, pkg) && inFront(svc, pkg)
        badgePkg = pkg
        if (!want) { badge?.let { runCatching { wm.removeViewImmediate(it) } }; badge = null; return@post }
        if (badge != null) return@post
        val pixel = Look.pixel(svc)
        // in Hugminn's style, like the shortcut signs
        val v = TextView(svc).apply {
            text = "»"
            setTextColor(GamePause.styleAccent(svc).first)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(svc.dp(14), svc.dp(2), svc.dp(14), svc.dp(4))
            background = GamePause.styleCard(svc, if (pixel) 8 else 14)
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; x = svc.dp(14); y = svc.dp(10) }
        if (runCatching { wm.addView(v, lp) }.isSuccess) { badge = v; svc.ui.postDelayed(badgeWatch(svc), 2000) }
    }

    /** While the badge shows: gone as soon as its game isn't in front any more (whatever brought something else up). */
    private fun badgeWatch(svc: HugminnService): Runnable = object : Runnable {
        override fun run() {
            val b = badge ?: return
            val p = badgePkg
            if (p == null || p != svc.foregroundPkg || !inGame(svc, p)) {
                runCatching { svc.getSystemService(WindowManager::class.java).removeViewImmediate(b) }
                badge = null; Glyphs.note("kürzel: Vorspul-Anzeige weg ($p nicht mehr vorne)")
            } else svc.ui.postDelayed(this, 2000)
        }
    }
}
