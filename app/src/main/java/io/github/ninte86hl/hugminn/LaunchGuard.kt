package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A game started from Cocoon in an emulator that still has another game open (RetroArch and others only
 * bring the open one back and ignore the new start). Hugminn notices it from Cocoon's start log and asks:
 * A quit the previous game (then start the new one again), B keep playing it.
 */
object LaunchGuard {
    private var handled: String? = null
    private var view: View? = null
    /** The question is open (not yet the cover): the service hands it every button. */
    val asking get() = view != null && !covering
    private var keyHandler: ((KeyEvent) -> Unit)? = null
    fun onKey(e: KeyEvent): Boolean { if (e.action == KeyEvent.ACTION_DOWN) keyHandler?.invoke(e); return true }
    private var homeHandler: (() -> Unit)? = null
    /** Home while the question is open: closed, back to the launcher's start screen. */
    fun toHome() { homeHandler?.invoke() }

    /** A short tap on the motor: only for D-pad, stick and touch (not for the buttons). */
    private fun buzz(svc: HugminnService) = runCatching {
        val v = svc.getSystemService(android.os.Vibrator::class.java) ?: return@runCatching
        if (v.hasVibrator()) v.vibrate(android.os.VibrationEffect.createOneShot(15, android.os.VibrationEffect.DEFAULT_AMPLITUDE))
    }
    private var wm: WindowManager? = null
    @Volatile private var busy = false

    /** The emulator [pkg] came to the front: was it just started by Cocoon while it still had a game open? */
    fun check(svc: HugminnService, pkg: String, now: Boolean = false) {
        // WatermelonDS, Azahar … load the new game themselves; RetroArch only brings the open one back
        if (!RetroArch.isRa(pkg) || busy || view != null || !CocoonSync.installed(svc) || !Root.available()) return
        busy = true
        Thread {
            // Cocoon writes its log a moment around the start: look now and twice more shortly after
            Glyphs.note("doppelstart: prüfe $pkg")
            try { for (wait in if (now) longArrayOf(0, 400, 1_000) else longArrayOf(250, 700, 1_500)) { Thread.sleep(wait); if (look(svc, pkg)) break } }
            catch (e: Throwable) { Crash.note(svc, e) } finally { busy = false }
        }.start()
    }

    /** true: settled (asked, or clearly nothing to ask); false: look again a moment later. */
    private fun look(svc: HugminnService, pkg: String): Boolean {
        // the Aufpasser already handled this start (it said no, Hugminn starts the game itself)
        if (System.currentTimeMillis() - RaGuard.blockedAt < 10_000) { Glyphs.note("doppelstart: $pkg – Aufpasser hat übernommen"); return true }
        val cmd = Root.script("lastlaunch",
            "for f in /storage/*/Cocoon/launch_debug.log /storage/emulated/0/Cocoon/launch_debug.log; do [ -f \"\$f\" ] && grep -E 'Launch: |Game: |Player: |Resolved file: ' \"\$f\" | tail -n 4; done | tr '\\n' '\\t'; " +
                "echo \"ST \$(stat -c %Y /proc/\$(pidof -s \$1) 2>/dev/null)\"\n") ?: return true
        val out = Root.execLong("$cmd ${Root.quote(pkg)}", 3_000)
        if (out.isNullOrBlank()) { Glyphs.note("doppelstart: $pkg – Cocoon-Protokoll nicht lesbar"); return true }
        // one line (the firmware's root service hands back only the first): the log lines tab-separated, then "ST <start>"
        val lines = out.replace("ST ", "\tST ").split('\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val launch = lines.lastOrNull { it.contains("Launch: ") } ?: run { Glyphs.note("doppelstart: kein Start im Protokoll"); return true }
        val stamp = launch.substringAfter('[').substringBefore(']')
        val at = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).parse(stamp)?.time }.getOrNull() ?: return true
        val ago = System.currentTimeMillis() - at
        if (stamp == handled) return true
        if (ago !in 0..10_000) { Glyphs.note("doppelstart: letzter Start vor ${ago / 1000} s ($stamp) – warte"); return false }
        val player = lines.lastOrNull { it.contains("Player: ") }?.let { GameTitle.playerOf(it) } ?: return true
        if (player != pkg) { Glyphs.note("doppelstart: Start ist für $player, nicht $pkg"); return false }
        handled = stamp
        // the emulator ran already before this start: it only came back with its old game
        val started = lines.lastOrNull { it.startsWith("ST") }?.removePrefix("ST")?.trim()?.toLongOrNull()
        if (started == null) { Glyphs.note("doppelstart: $pkg – Startzeit nicht lesbar"); return true }
        val running = System.currentTimeMillis() - started * 1000
        if (running < ago + 3_000) { Glyphs.note("doppelstart: $pkg frisch gestartet – keine Frage"); return true }
        val newGame = lines.lastOrNull { it.contains("Game: ") }?.substringAfter("Game: ")?.substringBefore(" | ")?.trim()
            ?: launch.substringAfter("Launch: ").trim('═', ' ')
        val newFile = lines.lastOrNull { it.contains("Resolved file: ") }?.substringAfter("Resolved file: ")?.substringBefore(" (exists")?.substringAfterLast('/')
        // the old game not known yet (the switcher wasn't opened): RetroArch itself says – no game loaded means no question,
        // the same game again means nothing to change
        var known = GameTitle.titles[pkg]
        // RetroArch without a game just before Cocoon's start: nothing to close (looking now is too late – the new one may be loading)
        if (RetroArch.isRa(pkg) && GameTitle.raLoadedBefore(pkg, at) == false) {
            GameTitle.forget(pkg); Glyphs.note("doppelstart: $pkg hatte vorher kein Spiel geladen – keine Frage"); return true
        }
        if (known == null && RetroArch.isRa(pkg)) {
            if (!GameTitle.raCore(pkg)) { Glyphs.note("doppelstart: $pkg ohne geladenes Spiel – keine Frage"); return true }
            RetroArch.lastContent(pkg)?.let { p ->
                if (newFile != null && p.substringAfterLast('/') == newFile) { Glyphs.note("doppelstart: $pkg hat $newGame schon geladen – keine Frage"); return true }
                known = GameTitle.fromPath(p) ?: p.substringAfterLast('/')
                GameTitle.setKnown(pkg, p, known!!)
            }
        }
        val oldGame = known?.takeIf { !it.equals(newGame, ignoreCase = true) }
        if (oldGame == null && known != null) { Glyphs.note("doppelstart: $pkg zeigt schon $newGame"); return true }
        Glyphs.note("doppelstart: $pkg hatte ${oldGame ?: "?"} offen, Cocoon startet $newGame")
        val newRom = lines.lastOrNull { it.contains("Resolved file: ") }?.substringAfter("Resolved file: ")?.substringBefore(" (exists")
        val oldRom = GameTitle.romPaths[pkg]?.takeIf { it != newRom }
        // "Player: RetroArch (64 bits) - mesen (com.retroarch.aarch64/…)": the core is the word after the last " - "
        // not readable from the log: the core RetroArch last used for that game (its history)
        val core = lines.lastOrNull { it.contains("Player: ") }?.let { RaGuard.coreOfPlayer(it) }
            ?: newRom?.let { RetroArch.coreFromHistory(pkg, it) }
        Glyphs.note("doppelstart: Core für das neue Spiel: ${core ?: "unbekannt"}")
        svc.ui.post { guarded = false; ask(svc, pkg, oldGame, newGame, oldRom, newRom, core) }
        return true
    }

    private fun ask(svc: HugminnService, pkg: String, oldGame: String?, newGame: String, oldRom: String?, newRom: String?, core: String?, ready: Boolean = false, parked: Boolean = false, stuck: Boolean = false) {
        hide()
        CocoonMute.on(svc, "guard")
        // the screen RetroArch is in front on right now (two screens: it may have moved since it was last seen –
        // Cocoon's start brings its task to the screen of the start); null: not in front anywhere
        val sec = Displays.second(svc)
        fun raOn(): Int? = listOfNotNull(android.view.Display.DEFAULT_DISPLAY, sec?.id).firstOrNull { svc.topAppOn(it) == pkg }
        fun raScreen(): Int = raOn() ?: svc.lastScreenOf[pkg] ?: android.view.Display.DEFAULT_DISPLAY
        // the old game pauses (and goes quiet) while the question is open: Hugminn's black pause screen over it
        // (RetroArch may come to the front only a moment after the question: look again for a while)
        if (RetroArch.isRa(pkg)) {
            // as long as the question is open: RetroArch may come to the front any time (on either screen)
            fun tryPause() {
                if (view == null || covering || paused) return
                if (raOn() != null) { paused = true; PauseActivity.hold(svc, "launchguard") }
                else svc.ui.postDelayed({ tryPause() }, 200)
            }
            svc.ui.post { tryPause() }
        }
        val pal = Palette(svc)
        val pixel = Look.pixel(svc)
        // two screens: always the change with both games' pictures on top and the question below – wherever the old
        // game ran (it may be below, the new one starts on top); the pictures stay while the game changes and let the
        // keys through to RetroArch. One screen: everything there.
        val display = if (sec != null && !parked && !stuck) android.view.Display.DEFAULT_DISPLAY else raScreen()
        // what was in front before the question (game, app or launcher) and where the buttons went: cancel goes back there
        val beforeTop = listOfNotNull(android.view.Display.DEFAULT_DISPLAY, sec?.id).associateWith { svc.topAppOn(it) }
        val beforeFocus = if (sec != null) Displays.focusedNow() else null
        // other emulators (Dolphin, M64Plus AE, Joey64 …): the game in front pauses while the question is open – e.g. from the switcher
        if (!RetroArch.isRa(pkg) && !parked && !stuck) beforeTop.entries.firstOrNull { it.value == pkg }?.key?.let { at ->
            gamePaused = true; GamePause.hold(svc, "launchguard", pkg, at)
        }
        val other = if (parked || stuck) null else sec?.id
        Glyphs.note("doppelstart: Frage · RetroArch auf #${raOn() ?: "?"} (zuletzt #${svc.lastScreenOf[pkg]}) · Bilder #$display · Frage #${other ?: display}")
        if (other != null) showChange(svc, display, oldGame, newGame, oldRom, newRom, pal, pkg)
        val ctx = Displays.wmFor(svc, other ?: display)
        // "RetroArch (AArch64)" → "RetroArch": the build in brackets is too much information here
        val app = Apps.label(svc, pkg).replace(Regex("\\s*\\(.*\\)\\s*$"), "").ifBlank { Apps.label(svc, pkg) }
        // the home app (where a game from a launcher Hugminn can't read is started again)
        val home = Apps.chosenHome ?: runCatching { svc.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName }.getOrNull() ?: pkg.replace(Regex("\\s*\\(.*\\)\\s*$"), "").ifBlank { Apps.label(svc, pkg) }
        fun label(s: String, sp: Float, c: Int, bold: Boolean = false) = TextView(svc).apply {
            text = s; textSize = sp; setTextColor(c); gravity = Gravity.CENTER
            typeface = Look.font(svc, pixel, bold)
        }
        var quitBtn: View? = null
        var stayBtn: View? = null
        var sel = 0
        var bottomMark: ((Int) -> Unit)? = null
        var bottomNote: TextView? = null
        // one screen: the two games side by side (old → new); the chosen side stands out
        var oldPic: View? = null
        var newPic: View? = null
        fun mark() {
            if (other != null) { bottomMark?.invoke(sel); return }
            // the frame takes the chosen button's colour: the accent for A, the text colour for B
            // two screens: only the chosen button is coloured (Michel 15.12.), the other one plain like the Home button
            if (other != null) listOf(quitBtn to (sel == 0), stayBtn to (sel == 1)).forEach { (b, on) ->
                val bl = b as? LinearLayout ?: return@forEach
                val fill = if (on) (svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary) else pal.tile
                bl.foreground = null
                bl.background = rounded(fill, 999f, if (on) 0 else svc.dp(1), if (on) 0 else pal.outline)
                bl.getChildAt(0)?.background = if (on) rounded(pal.surface, 999f) else null
                (bl.getChildAt(bl.childCount - 1) as? TextView)?.apply { setTextColor(if (on) onColor(fill) else pal.onSurface); typeface = Look.font(svc, pixel, on) }
            }
            if (newPic != null) {
                // one screen: the chosen side in white – its picture framed, its button filled
                newPic?.alpha = 1f
                oldPic?.alpha = 1f
                (newPic as? LinearLayout)?.getChildAt(0)?.foreground = if (sel == 0) rounded(0, svc.dp(16).toFloat(), svc.dp(3), 0xFFFFFFFF.toInt()) else null
                (oldPic as? LinearLayout)?.getChildAt(0)?.foreground = if (sel == 1) rounded(0, svc.dp(16).toFloat(), svc.dp(3), 0xFFFFFFFF.toInt()) else null
                listOf(quitBtn to (sel == 0), stayBtn to (sel == 1)).forEach { (b, on) ->
                    val bl = b as? LinearLayout ?: return@forEach
                    bl.foreground = null
                    bl.background = rounded(if (on) 0xFFFFFFFF.toInt() else pal.tile, 999f, if (on) 0 else svc.dp(1), if (on) 0 else pal.outline)
                    (bl.getChildAt(bl.childCount - 1) as? TextView)?.setTextColor(if (on) 0xFF111111.toInt() else pal.onSurface)
                }
            }
        }
        fun quit() {
            // RetroArch opened as an app with a game in the background: A closes the game and opens RetroArch empty –
            // a cover hides RetroArch closing and starting again until its own menu is there
            if (parked) {
                unpause(svc)
                Root.execNow("appops set ${Root.quote(pkg)} PLAY_AUDIO ignore")
                cover(svc, t("RetroArch startet neu", "RetroArch restarts"), pal,
                    sub = oldGame?.let { t("„$it“ wird beendet", "“$it” is being closed") }, icon = pkg)
                val launch = svc.packageManager.getLaunchIntentForPackage(pkg)
                launch?.let { svc.startApp(android.content.Intent(it).addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
                svc.ui.postDelayed({
                    RetroArch.quit(svc, pkg) { ok ->
                        Glyphs.note("aufpasser: Spiel im Hintergrund beendet → $ok, RetroArch leer öffnen")
                        Thread { Root.exec("appops set ${Root.quote(pkg)} PLAY_AUDIO allow", 3_000) }.start()
                        svc.ui.postDelayed({ launch?.let { svc.startApp(android.content.Intent(it)) } }, 600)
                        // the cover goes once RetroArch is up again (its menu), at the latest after 8 s
                        val t0 = android.os.SystemClock.uptimeMillis()
                        fun gone() {
                            if (view == null) return
                            val up = svc.topAppOn(svc.lastScreenOf[pkg] ?: android.view.Display.DEFAULT_DISPLAY) == pkg &&
                                android.os.SystemClock.uptimeMillis() - t0 > 1_800
                            if (up || android.os.SystemClock.uptimeMillis() - t0 > 8_000) svc.ui.postDelayed({ hide(); hideChange() }, if (up) 700 else 0)
                            else svc.ui.postDelayed({ gone() }, 200)
                        }
                        gone()
                    }
                }, 700)
                return
            }
            // a launcher Hugminn can't read: close the old game, then back to the launcher to start the new one again
            if (stuck) {
                unpause(svc)
                Root.execNow("appops set ${Root.quote(pkg)} PLAY_AUDIO ignore")
                cover(svc, t("Spiel wird beendet", "Closing the game"), pal, sub = oldGame?.let { "„$it“" }, icon = pkg)
                svc.ui.postDelayed({ Thread {
                    // RetroArch's quit keys only work in front: after the Aufpasser's no the launcher is still there
                    val launch = svc.packageManager.getLaunchIntentForPackage(pkg)
                    if (raOn() == null && launch != null) {
                        svc.ui.post { svc.startApp(android.content.Intent(launch).addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
                        for (i in 0 until 20) { Thread.sleep(150); if (raOn() != null) break }
                        Thread.sleep(250)
                    }
                    RetroArch.quit(svc, pkg) { ok ->
                        Glyphs.note("aufpasser: unbekannter Launcher – altes Spiel beendet → $ok, zurück zum Launcher")
                        Thread { Root.exec("appops set ${Root.quote(pkg)} PLAY_AUDIO allow", 3_000) }.start()
                        svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
                        cover(svc, t("Jetzt das neue Spiel starten", "Now start the new game"), pal,
                            sub = t("RetroArch ist frei – einfach im Launcher noch einmal starten", "RetroArch is free – just start it again in the launcher"), icon = home)
                        svc.ui.postDelayed({ hide(); hideChange() }, 2_500)
                    }
                }.start() }, 300)
                return
            }
            // RetroArch was only ready (no game): nothing to close, the new game starts in it right away
            if (ready && newRom != null && core != null) {
                hide(); hideChange()
                Thread { val r = start(svc, pkg, core, newRom, LaunchWatch.wantedDisplay(svc, pkg, newRom)); GameTitle.setKnown(pkg, newRom, newGame); Glyphs.note("doppelstart: RetroArch bereit – starte $newGame → $r") }.start()
                return
            }
            // Dolphin & co.: closed, then the new game started by Hugminn the way Cocoon started it, on Cocoon's screen
            if (!RetroArch.isRa(pkg) && RaGuard.bridged(pkg) && newRom != null) {
                cover(svc, t("Spiel wird gewechselt …", "Changing game …"), pal)
                Thread { startBridged(svc, pkg, newRom, newGame, closeFirst = true) }.start()
                return
            }
            if (!RetroArch.isRa(pkg)) {
                hide()
                Thread { Root.execLong("am force-stop ${Root.quote(pkg)}", 5_000); svc.ui.post { hideChange(); svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME) } }.start()
                return
            }
            // RetroArch: to the front (its quit hotkey only works there – and Cocoon behind it gets no keys),
            // quit it cleanly, then start the new game in it ourselves (core from Cocoon's start log)
            // RetroArch silent until the new game runs (it plays on for a moment while it saves and closes),
            // then the pause screen goes (RetroArch has to be in front for its quit keys)
            Root.execNow("appops set ${Root.quote(pkg)} PLAY_AUDIO ignore")
            svc.ui.postDelayed({ Thread { Root.exec("appops set ${Root.quote(pkg)} PLAY_AUDIO allow", 3_000) }.start() }, 15_000)
            unpause(svc)
            // the question becomes a cover "changing game …": it hides Cocoon behind it and takes no keys,
            // so the quit keys reach RetroArch once it is in front
            cover(svc, t("Spiel wird gewechselt …", "Changing game …"), pal)
            // the picture screen no longer takes keys: RetroArch's quit keys must reach it
            change?.let { v -> (v.layoutParams as? WindowManager.LayoutParams)?.let { lp -> lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE; runCatching { changeWm?.updateViewLayout(v, lp) } } }
            Thread {
                val launch = svc.packageManager.getLaunchIntentForPackage(pkg)
                // really in front (a window event of RetroArch alone does not say so: Cocoon was in front again)
                // on whichever screen: it may have come up on the other one (Cocoon's start moved its task)
                fun front() = raOn() != null
                if (!front() && launch != null) {
                    svc.ui.post { svc.startApp(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
                    for (i in 0 until 20) { Thread.sleep(150); if (front()) break }
                    if (!front()) Root.execLong("am start -n ${launch.component!!.flattenToShortString()} -f 0x10200000", 3_000)
                    for (i in 0 until 10) { Thread.sleep(150); if (front()) break }
                    Thread.sleep(250)
                }
                val raAt = raScreen()
                Glyphs.note("doppelstart: beende ${oldGame ?: "?"} (vorne: ${svc.windowPkg}, RetroArch auf #$raAt)")
                RetroArch.quit(svc, pkg, display = raAt, inBackground = true) { ok ->
                    if (ok && newRom != null && core != null) Thread {
                        // RetroArch is gone: until the new game is up the cover takes the keys (Cocoon behind it gets none)
                        svc.ui.post { keysToCover(true) }
                        val t0 = android.os.SystemClock.uptimeMillis()
                        // on the screen Cocoon wanted it (its log: lower screen or not)
                        val want = LaunchWatch.wantedDisplay(svc, pkg, newRom)
                        // started from the switcher Cocoon said nothing: the screen the old game was on
                        val target = want ?: if (sec != null) raAt else null
                        // the change moves the focus around itself: that must not pause the new game (Michel 30.12.)
                        GamePause.quiet(12_000)
                        val r = start(svc, pkg, core, newRom, target)
                        Glyphs.note("doppelstart: starte $newGame mit $core auf #${target ?: "?"}${if (want == null) " (wie das alte)" else ""} → $r (${android.os.SystemClock.uptimeMillis() - t0} ms)")
                        if (r == "OK") {
                            // the companion shows the new game at once; the old game's minutes go to Cocoon, the new one's count from now
                            GameTitle.setKnown(pkg, newRom, newGame)
                            svc.ui.post { CocoonSync.switched(svc, pkg, newRom) }
                            // the companion of the new game lies ready under the change screen (no Cocoon in between)
                            target?.let { CocoonArt.startScreen(pkg, it) }
                            svc.ui.post { CocoonArt.launching(svc, pkg) }
                        }
                        // away as soon as the new game is in front (at most 4 s)
                        if (r == "OK") for (i in 0 until 40) { Thread.sleep(100); if (raOn() != null) break }
                        // the new game may be heard again
                        Root.exec("appops set ${Root.quote(pkg)} PLAY_AUDIO allow", 3_000)
                        svc.ui.post { hideChange(); hide() }
                        // the launcher on the other screen leaves its game list (one Back, as if pressed there) – once our cover is gone
                        // (the screen without the new game – never Back into the game itself)
                        // (only after a start from Cocoon's list: from the switcher there is no list to leave)
                        val launcherAt = sec?.takeIf { want != null }?.let { s -> if (want == s.id) android.view.Display.DEFAULT_DISPLAY else s.id }
                        if (r == "OK" && other != null && launcherAt != null) {
                            Thread.sleep(400)
                            Root.exec("input -d $launcherAt keyevent 4", 3_000); Glyphs.note("doppelstart: Zurück an den Launcher (#$launcherAt)")
                        }
                        // the buttons to the new game's screen (the launcher's screen keeps them otherwise)
                        // (looked at twice: the companion coming up may pull them over once more)
                        if (r == "OK" && target != null) { Displays.focusGame(svc, pkg, target); Thread.sleep(700); Displays.focusGame(svc, pkg, target); GamePause.quiet(1_000) }
                        if (r != "OK") svc.ui.post { Notice.show(svc, t("Spiel konnte nicht gewechselt werden", "Could not change the game")) }
                    }.start()
                    else {
                        Root.exec("appops set ${Root.quote(pkg)} PLAY_AUDIO allow", 3_000)
                        svc.ui.post { hideChange(); hide() }
                        svc.ui.post { Notice.show(svc, if (ok) t("Spiel beendet", "Game closed") else t("Spiel konnte nicht gewechselt werden", "Could not change the game")) }
                    }
                }
            }.start()
        }
        // 16:9 or 4:3 (Pocket Classic, the Thor's lower screen): on 4:3 names in two lines, slimmer buttons
        val narrow = runCatching {
            val dsp = svc.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(other ?: display)
            val m = android.util.DisplayMetrics().also { dsp.getRealMetrics(it) }
            maxOf(m.widthPixels, m.heightPixels).toFloat() / minOf(m.widthPixels, m.heightPixels) < 1.5f
        }.getOrDefault(false)
        fun button(key: Int, text: String, on: Boolean, act: () -> Unit) = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            val fill = if (on) (svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary) else pal.tile
            background = rounded(fill, 999f, if (on) 0 else svc.dp(1), if (on) 0 else pal.outline)
            setPadding(svc.dp(6), 0, svc.dp(if (narrow) 12 else 18), 0)
            val chip = Glyphs.chip(svc, svc.prefs, pal, key, if (narrow) 22 else 26)
            // the chip in a ring (shown only while the button is the chosen one)
            addView(FrameLayout(svc).apply { if (on) background = rounded(pal.surface, 999f); setPadding(svc.dp(2), svc.dp(2), svc.dp(2), svc.dp(2)); addView(chip) })
            addView(label(text, if (narrow) 13f else 15f, if (on) onColor(fill) else pal.onSurface, on).apply { setPadding(svc.dp(if (narrow) 6 else 8), 0, 0, 0); maxLines = 1 })
            isClickable = true
            setOnClickListener { act() }
        }
        // B: nothing changes, the switcher opens; Home: nothing changes, the launcher stays
        // B: nothing changes – the old game back in front on its screen, the switcher on the other one
        // (Cocoon had put itself in front when it started the new game; the switcher would take it for the app before)
        // RetroArch has already dropped the old game when Cocoon's start reached it: load it again with its core
        fun backToOld(): Boolean {
            if (!RetroArch.isRa(pkg) || guarded) return false
            val e = History.all(svc).firstOrNull { it.isGame && it.pkg == pkg && ((oldRom != null && it.rom == oldRom) || (oldGame != null && it.title.equals(oldGame, ignoreCase = true))) } ?: return false
            val rom = e.rom ?: return false
            val core = e.core ?: RetroArch.coreFromHistory(pkg, rom) ?: return false
            Thread {
                val r = startRa(svc, pkg, core, rom)
                GameTitle.setKnown(pkg, rom, e.title ?: oldGame ?: "")
                Glyphs.note("doppelstart: ${e.title} neu geladen mit $core → $r")
            }.start()
            return true
        }
        fun cancel() {
            hide(); hideChange(); unpause(svc)
            // the cancelled game never ran: out of the history again (Cocoon's start had put it there) –
            // not a card picked in the switcher (it was there before)
            if (guarded) History.all(svc).filter { it.isGame && it.pkg == pkg && (it.rom == newRom || it.title.equals(newGame, ignoreCase = true)) && !it.title.equals(oldGame ?: "", ignoreCase = true) }
                .forEach { History.remove(svc, it); Glyphs.note("doppelstart: ${it.title} aus dem Verlauf genommen") }
            val launch = svc.packageManager.getLaunchIntentForPackage(pkg)
            // two screens: back to the view before the question – the game only if it was in front, else the
            // launcher or app stays as it is (the Aufpasser kept the start away from the emulator)
            if (sec != null && !(RetroArch.isRa(pkg) && !guarded)) {
                val gameAt = beforeTop.entries.firstOrNull { it.value == pkg }?.key
                Thread {
                    if (gameAt != null) { taskToFront(svc, pkg); Displays.focusGame(svc, pkg, gameAt) }
                    else beforeFocus?.let { Thread.sleep(150); Displays.focusTo(it) }
                    Glyphs.note("doppelstart: abgebrochen – zurück zu ${if (gameAt != null) "Spiel auf #$gameAt" else "${beforeTop[beforeFocus ?: 0] ?: "?"} (#${beforeFocus ?: "?"})"}")
                }.start()
                return
            }
            // its task to the front as it is (the launcher intent showed Dolphin's own menu for a moment first)
            if (backToOld()) Unit else if (taskToFront(svc, pkg)) Unit else if (launch != null) runCatching { svc.startApp(launch.addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
            // two screens: just the old game again, the companion on the other screen as before;
            // one screen: the switcher (it is the screen there)
            if (sec != null) { Glyphs.note("doppelstart: abgebrochen – ${Apps.label(svc, pkg)} wieder vorne, kein Switcher (zwei Bildschirme)"); return }
            svc.ui.postDelayed({
                Glyphs.note("doppelstart: abgebrochen – ${Apps.label(svc, pkg)} wieder vorne, Switcher")
                svc.perform(Action.SWITCHER)
            }, 450)
        }
        // Home: stay in the launcher – its game list closes (one Back there), the old game stays in the background
        // one screen: the old game back in front (Cocoon had come up when it started the new one)
        fun toGame() {
            // RetroArch opened as an app with a game in the background: B carries on with it
            if (parked) {
                hide(); hideChange(); unpause(svc)
                svc.packageManager.getLaunchIntentForPackage(pkg)?.let { svc.startApp(it.addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
                return
            }
            // a launcher Hugminn can't read: the old game carries on (RetroArch is in front already)
            if (stuck) { hide(); hideChange(); unpause(svc); return }
            // RetroArch was only ready: "cancel" – back to the switcher
            if (ready) { hide(); hideChange(); svc.own.open(swipe = false); return }
            hide(); hideChange(); unpause(svc)
            if (!backToOld()) svc.packageManager.getLaunchIntentForPackage(pkg)?.let { runCatching { svc.startApp(it.addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) } }
        }
        fun toStart() {
            hide(); hideChange(); unpause(svc)
            if (other != null && sec != null) Thread {
                Thread.sleep(250)
                // the screen without the old game (never Back into the game)
                val to = if (raScreen() == sec.id) android.view.Display.DEFAULT_DISPLAY else sec.id
                Root.exec("input -d $to keyevent 4", 3_000); Glyphs.note("doppelstart: Startbildschirm – Zurück an den Launcher (#$to)")
            }.start()
            // one screen: straight to the launcher (the old game stays in the background)
            else svc.ui.postDelayed({ svc.perform(Action.HOME); Glyphs.note("doppelstart: zurück zum Launcher") }, 150)
        }
        // two screens: the texts of both looks (Showcase, Spotlight) and the lower screen built from them
        val gameInFront = beforeTop.containsValue(pkg)
        val raReload = RetroArch.isRa(pkg) && !guarded
        val texts = ChangeViews.Texts(
            title = if (newGame.isNotBlank()) t("$newGame starten?", "Start $newGame?") else t("Neues Spiel starten?", "Start the new game?"),
            warn = (oldGame?.takeIf { it.isNotBlank() }?.let { t("$it wird beendet.", "$it will be closed.") } ?: t("Das laufende Spiel wird beendet.", "The running game will be closed.")) +
                " " + t("Nicht gespeicherter Fortschritt kann verloren gehen.", "Unsaved progress may be lost."),
            start = t("Starten", "Start"),
            startSub = oldGame?.takeIf { it.isNotBlank() }?.let { t("$it wird beendet", "$it will be closed") } ?: t("Das laufende Spiel wird beendet", "The running game will be closed"),
            stay = if (gameInFront || raReload) t("Weiterspielen", "Keep playing") else t("Abbrechen", "Cancel"),
            staySub = if (raReload) t("Zurück zum Spiel, wird neu geladen", "Back to the game, it reloads")
                else if (gameInFront) t("Zurück zum Spiel", "Back to the game")
                else t("Zurück, das Spiel läuft weiter", "Back, the game keeps running"),
            home = t("Startbildschirm", "Home screen"),
            homeSub = t("Spiel läuft im Hintergrund weiter", "The game keeps running in the background"),
        )
        fun lowerView(): View {
            val b = ChangeViews.box(svc, other ?: display)
            val bt = ChangeViews.bottom(svc, pal, ChangeViews.mode(svc), b, ChangeViews.Game(oldGame, oldRom, pkg), ChangeViews.Game(newGame, newRom, pkg), texts, { viewPanel?.invoke() }) { i ->
                buzz(svc)
                if (i == 0) quit() else if (i == 1) cancel() else toStart()
            }
            bottomMark = bt.mark; bottomNote = bt.note
            return bt.view
        }
        // one screen with Rune chosen: the two games big (40 / 60) and the question as a bar below (Michel 17.12.)
        val runeSingle = other == null && ChangeViews.mode(svc) == ChangeViews.Mode.RUNE && !stuck && !parked
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(svc.dp(28), svc.dp(22), svc.dp(28), svc.dp(20))
            background = Look.shape(svc, pixel, pal.surfaceHigh, svc.dp(22).toFloat(), svc.dp(1), pal.outline)
            if (other != null) {
                // two screens: Showcase or Spotlight (ChangeViews), filling the lower screen
                background = null; setPadding(0, 0, 0, 0)
                addView(lowerView(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
                return@apply
            }
            if (runeSingle) {
                background = null; setPadding(0, 0, 0, 0)
                quitBtn = button(KeyEvent.KEYCODE_BUTTON_A, if (ready) t("Spiel starten", "Start the game") else t("Starten", "Start"), true) { quit() }
                stayBtn = button(KeyEvent.KEYCODE_BUTTON_B, if (ready) t("Abbrechen", "Cancel") else t("Zum Spiel zurück", "Back to the game"), false) { toGame() }
                val bar = LinearLayout(svc).apply {
                    gravity = Gravity.CENTER
                    addView(stayBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(if (narrow) 40 else 44)).apply { marginEnd = svc.dp(10) })
                    addView(quitBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(if (narrow) 40 else 44)).apply { marginEnd = svc.dp(16) })
                    addView(LinearLayout(svc).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(Glyphs.chip(svc, svc.prefs, pal, KeyEvent.KEYCODE_HOME, 20))
                        addView(label(t("Launcher", "Launcher"), 13f, pal.onSurfaceVariant).apply { setPadding(svc.dp(6), 0, 0, 0) })
                        isClickable = true; setOnClickListener { toStart() }
                    })
                }
                // the chosen button is marked like the other one-screen question (mark() looks at these)
                oldPic = LinearLayout(svc).apply { addView(View(svc)) }
                newPic = LinearLayout(svc).apply { addView(View(svc)) }
                val b = ChangeViews.box(svc, display)
                addView(Rune.top(svc, pal, b, ChangeViews.Game(if (ready) app else oldGame, oldRom.takeUnless { ready }, pkg), ChangeViews.Game(newGame, newRom, pkg), true, bar),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
                Glyphs.note("doppelstart: Rune auf einem Bildschirm")
                return@apply
            }
            addView(label(if (stuck) t("RetroArch hat noch ein Spiel offen", "RetroArch still has a game open") else if (parked) t("RetroArch läuft schon", "RetroArch is already running") else if (ready) t("RetroArch ist bereit", "RetroArch is ready") else t("Noch ein Spiel offen", "A game is still open"),
                if (other == null && !narrow) 22f else 20f, pal.onSurface, true))
            if (other == null) {
                val picSize = svc.dp(if (narrow) 120 else 168)
                // the running game's picture, or the emulator's own icon when its game isn't known; its button right below
                fun pic(rom: String?, name: String, tag: String, btn: View, iconPkg: String = pkg) = LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                    val img = android.widget.ImageView(svc).apply {
                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                        background = Look.shape(svc, pixel, pal.tile, svc.dp(16).toFloat()); clipToOutline = true
                        val pad = svc.dp(18); setPadding(pad, pad, pad, pad)
                        runCatching { setImageDrawable(svc.packageManager.getApplicationIcon(iconPkg)) }
                    }
                    fun load() { rom?.let { r -> CocoonArt.artForRom(svc, r, "icon") { svc.ui.post { load() } }?.let { img.setPadding(0, 0, 0, 0); img.setImageBitmap(it) } } }
                    load()
                    addView(img, LinearLayout.LayoutParams(picSize, picSize))
                    // the full name: one line on 16:9, two on 4:3 (broken after " - " when there is one); never cut off –
                    // only when two lines don't hold it the text gets a little smaller
                    val shown = if (narrow && name.contains(" - ")) name.replaceFirst(" - ", " -\n") else name
                    addView(label(shown, 14f, pal.onSurface).apply {
                        maxLines = 2; setPadding(0, svc.dp(8), 0, 0)
                        setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                    }, LinearLayout.LayoutParams(svc.dp(if (narrow) 170 else 300), svc.dp(if (narrow) 46 else 32)))
                    addView(label(tag, 12f, pal.onSurfaceVariant))
                    addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(if (narrow) 42 else 48)).apply { topMargin = svc.dp(10) })
                }
                if (stuck) addView(label(t("Das neue Spiel wurde deshalb nicht geladen", "So the new game was not loaded"), 13f, pal.onSurfaceVariant).apply { setPadding(0, svc.dp(4), 0, 0) })
                if (parked) addView(label(t("Ein Spiel läuft im Hintergrund", "A game is running in the background"), 13f, pal.onSurfaceVariant).apply { setPadding(0, svc.dp(4), 0, 0) })
                quitBtn = button(KeyEvent.KEYCODE_BUTTON_A, if (stuck) t("Spiel beenden", "Close the game") else if (parked) t("Neu starten", "Restart") else if (ready) t("Spiel starten", "Start the game") else t("Spiel wechseln", "Change game"), true) { quit() }
                stayBtn = button(KeyEvent.KEYCODE_BUTTON_B, if (parked || stuck) t("Weiterspielen", "Carry on") else if (ready) t("Abbrechen", "Cancel") else t("Zum Spiel zurück", "Back to the game"), false) { toGame() }
                // B left under the running (or ready) emulator, A right under the new game – picked with left/right
                addView(LinearLayout(svc).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; setPadding(0, svc.dp(16), 0, svc.dp(6))
                    oldPic = pic(oldRom.takeUnless { ready }, if (ready) app else (oldGame ?: app),
                        if (stuck) t("läuft", "running") else if (parked) t("im Hintergrund", "in the background") else if (ready) t("bereit · kein Spiel", "ready · no game") else t("läuft", "running"), stayBtn!!).also { addView(it) }
                    addView(label("➜", 34f, pal.primary, true).apply { setPadding(svc.dp(18), picSize / 2 - svc.dp(20), svc.dp(18), 0) })
                    newPic = if (stuck) pic(null, Apps.label(svc, home), t("dort neu starten", "start it there again"), quitBtn!!, home).also { addView(it) }
                    else pic(newRom.takeUnless { parked }, if (parked) app else newGame,
                        if (parked) t("leer neu starten", "restart empty") else if (ready) t("startet", "starts") else t("neu", "new"), quitBtn!!).also { addView(it) }
                })
                // A in the background-game question closes that game: said once, small
                if (parked || stuck) addView(label(t("Nicht gespeicherter Fortschritt geht verloren", "Unsaved progress will be lost"), 12f, pal.onSurfaceVariant).apply { alpha = 0.8f })
                addView(LinearLayout(svc).apply {
                    gravity = Gravity.CENTER; setPadding(0, svc.dp(12), 0, 0)
                    addView(Glyphs.chip(svc, svc.prefs, pal, KeyEvent.KEYCODE_HOME, 20))
                    addView(label(t("Zurück zum Launcher", "Back to the launcher"), 13f, pal.onSurfaceVariant).apply { setPadding(svc.dp(8), 0, 0, 0) })
                    isClickable = true; setOnClickListener { toStart() }
                })
                return@apply
            }
            addView(label(
                if (other != null) t("Das laufende Spiel wird beendet und gespeichert, dann startet das neue.", "The running game is saved and closed, then the new one starts.")
                else if (oldGame != null) t("„$oldGame“ läuft noch in $app. Beenden, damit „$newGame“ starten kann?", "“$oldGame” is still running in $app. Quit it so “$newGame” can start?")
                else t("In $app ist noch ein Spiel offen. Beenden, damit „$newGame“ starten kann?", "$app still has a game open. Quit it so “$newGame” can start?"),
                14f, pal.onSurfaceVariant).apply { setPadding(0, svc.dp(10), 0, svc.dp(18)); maxWidth = svc.dp(460) })
            val row = LinearLayout(svc).apply { gravity = Gravity.CENTER }
            quitBtn = button(KeyEvent.KEYCODE_BUTTON_A, t("Spiel wechseln", "Change game"), true) { quit() }
            // B: back into the old game; Home (below): back to the launcher, the old game stays in the background
            stayBtn = button(KeyEvent.KEYCODE_BUTTON_B, t("Zum Spiel zurück", "Back to the game"), false) { toGame() }
            row.addView(quitBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(if (narrow) 42 else 48)).apply { marginEnd = svc.dp(if (narrow) 8 else 12) })
            row.addView(stayBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(if (narrow) 42 else 48)))
            addView(row)
            addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER; setPadding(0, svc.dp(12), 0, 0)
                addView(Glyphs.chip(svc, svc.prefs, pal, KeyEvent.KEYCODE_HOME, 20))
                addView(label(t("Zurück zum Launcher", "Back to the launcher"), 13f, pal.onSurfaceVariant).apply { setPadding(svc.dp(8), 0, 0, 0) })
                isClickable = true; setOnClickListener { toStart() }
            })
        }
        // RetroArch: what changes – the core (filled in once the running one is read)
        if (other != null) if (RetroArch.isRa(pkg) && core != null) Thread {
            // every process of RetroArch (the core sits in the game's one, not always the first)
            val raw = Root.execLong("for p in \$(pidof ${Root.quote(pkg)}); do grep -o '[A-Za-z0-9_]*_libretro[A-Za-z0-9_]*' /proc/\$p/maps 2>/dev/null; done | head -n1", 4_000)
            val old = raw?.trim()?.lines()?.firstOrNull()?.substringBefore("_libretro")?.takeIf { it.isNotBlank() }
            Glyphs.note("doppelstart: Core alt=${old ?: "?"} (${raw?.trim()?.take(60)}) neu=$core")
            fun nice(c: String) = c.replace('_', ' ').split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
            val neu = core.lowercase().replace(' ', '_').replace('-', '_')
            val text = when {
                old == null -> t("Core · ${nice(neu)}", "Core · ${nice(neu)}")
                old.equals(neu, true) -> t("Gleicher Core · ${nice(neu)}", "Same core · ${nice(neu)}")
                else -> t("Anderer Core · ${nice(old)} ➜ ${nice(neu)}", "Other core · ${nice(old)} ➜ ${nice(neu)}")
            }
            svc.ui.post { bottomNote?.let { n -> n.text = text; n.visibility = View.VISIBLE; if (old != null && !old.equals(neu, true)) n.setTextColor(pal.primary) } }
        }.start()
        // D-pad as a hat / the stick: a short buzz when the choice moves
        val hat = HatInput(svc.ui) { code -> if (code != 0) buzz(svc); keyHandler?.invoke(KeyEvent(KeyEvent.ACTION_DOWN, code)) }
        val root = object : FrameLayout(svc) {
            // the D-pad of some handhelds arrives as a hat (motion), not as keys: taken here too, so the launcher behind gets nothing
            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean { if (!covering) hat.onMotion(event); return true }
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (covering || e.action != KeyEvent.ACTION_DOWN) return true
                keyHandler?.invoke(e)
                return true
            }
        }.apply { setBackgroundColor(pal.surface); isClickable = true; isFocusable = true; isFocusableInTouchMode = true }
        // the view's settings on the lower screen (gear or Start): while open they take the keys
        var panel: ChangeViews.Panel? = null
        fun closePanel() {
            panel = null
            card.removeAllViews(); card.addView(lowerView(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
            mark()
        }
        fun openPanel() {
            if (other == null) return
            val b = ChangeViews.box(svc, other)
            val p = ChangeViews.panel(svc, pal, b, changed = { topRebuild?.invoke(false) },
                switched = { ChangeViews.toggle(svc); topRebuild?.invoke(true); svc.ui.post { if (panel != null) { panel = null; viewPanel?.invoke() } } },
                close = { closePanel() })
            panel = p
            Glyphs.note("doppelstart: Ansicht anpassen · ${ChangeViews.name(ChangeViews.mode(svc))}")
            card.removeAllViews(); card.addView(p.view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        }
        viewPanel = { if (panel == null) openPanel() else closePanel() }
        keyHandler = { e ->
            val pn = panel
            if (pn != null && other != null && !covering) pn.onKey(e.keyCode)
            // two screens: the chosen look decides the directions; Select switches the look (both screens)
            else if (other != null) when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val to = ChangeViews.move(ChangeViews.mode(svc), sel, e.keyCode)
                    if (to != sel) { if (e.source and android.view.InputDevice.SOURCE_DPAD != 0) buzz(svc); sel = to; mark() }
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (sel == 0) quit() else if (sel == 1) cancel() else toStart()
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> cancel()
                KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BUTTON_MODE -> toStart()
                // Start: the view's settings right here (layout, picture, logo …), shown above at once
                KeyEvent.KEYCODE_BUTTON_START -> if (!covering) viewPanel?.invoke()
                KeyEvent.KEYCODE_BUTTON_SELECT -> if (!covering) {
                    val m = ChangeViews.toggle(svc)
                    Glyphs.note("doppelstart: Ansicht → ${ChangeViews.name(m)}")
                    card.removeAllViews(); card.addView(lowerView(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
                    mark(); topRebuild?.invoke(true)
                }
            } else
                when (e.keyCode) {
                    // two screens: A left, B right; one screen: B left (under the running game), A right (under the new one)
                    KeyEvent.KEYCODE_DPAD_LEFT -> { val to = if (other == null) 1 else 0; if (sel != to && e.source and android.view.InputDevice.SOURCE_DPAD != 0) buzz(svc); sel = to; mark() }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { val to = if (other == null) 0 else 1; if (sel != to && e.source and android.view.InputDevice.SOURCE_DPAD != 0) buzz(svc); sel = to; mark() }
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (sel == 0) quit() else if (other != null) cancel() else toGame()
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> if (other != null) cancel() else toGame()
                    KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BUTTON_MODE -> toStart()
                }
        }
        if (other != null || runeSingle) root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        else root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        mark()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        homeHandler = { toStart() }
        runCatching { ctx.addView(root, lp); view = root; wm = ctx; root.requestFocus(); FeedbackBubble.raise(svc) }.onFailure { Crash.note(svc, it) }
        // two screens: a tap of our own on the question makes its screen the active one, so the buttons, D-pad and stick
        // come here and not to the launcher behind (Android gives them to the screen touched last)
        if (other != null) svc.ui.postDelayed({
            if (view !== root) return@postDelayed
            Thread {
                val out = Root.exec("input -d $other tap 4 4 2>&1; echo rc=$?", 3_000)
                Glyphs.note("doppelstart: Frage unten aktiv gemacht (#$other) · ${out?.trim()?.lines()?.lastOrNull()}")
                svc.ui.post { root.requestFocus() }
            }.start()
        }, 200)
    }

    /** Starts [rom] in RetroArch [pkg] with the core named [core] (as Cocoon and ES-DE do it); "OK" when started. */
    fun startRa(svc: HugminnService, pkg: String, core: String, rom: String): String = start(svc, pkg, core, rom)

    /** The question comes from the Aufpasser: RetroArch never got Cocoon's start, the old game runs on untouched. */
    @Volatile private var guarded = false

    /** The Aufpasser said no to Cocoon's start of [rom] while RetroArch has another game: ask (the old game is untouched). */
    /**
     * The core ES-DE starts [rom] with: its log (written a moment after the start – looked at for up to 4 s),
     * after 1 s also RetroArch's own history (the core it last ran the game with). Root calls: off the main thread.
     */
    fun esdeCore(svc: HugminnService, rom: String): String? {
        val name = rom.substringAfterLast('/')
        val pkg = RetroArch.installed(svc)
        repeat(40) { i ->
            val out = Root.execLong("f=${'$'}(ls -t /storage/*/ES-DE/logs/es_log.txt /storage/emulated/0/ES-DE/logs/es_log.txt 2>/dev/null | head -n 1); " +
                "tail -c 20000 \"${'$'}f\" 2>/dev/null | grep -E 'Launching game|Extra value: .*_libretro|%ROM% expanded' | tail -n 6", 3_000).orEmpty()
            // the last start's lines: its core belongs to this game if its file is the same
            val block = out.substringAfterLast("Launching game")
            if (block.contains(name)) Regex("""/([^/]+)_libretro""").find(block)?.groupValues?.get(1)?.let { Glyphs.note("aufpasser: Core aus ES-DE-Log nach ${i * 100} ms: $it"); return it }
            if (i == 10) pkg?.let { p -> RetroArch.coreFromHistory(p, rom) }?.let { Glyphs.note("aufpasser: Core aus RetroArchs Verlauf: $it"); return it }
            Thread.sleep(100)
        }
        return null
    }

    fun askGuarded(svc: HugminnService, pkg: String, rom: String, core: String, title: String?) {
        if (view != null) return
        val old = GameTitle.titles[pkg] ?: RetroArch.lastContent(pkg)?.let { GameTitle.fromPath(it) ?: it.substringAfterLast('/').substringBeforeLast('.') }
        val newGame = title ?: rom.substringAfterLast('/').substringBeforeLast('.')
        Glyphs.note("aufpasser: frage – ${old ?: "?"} läuft, Cocoon will $newGame")
        svc.ui.post { guarded = true; ask(svc, pkg, old, newGame, GameTitle.romPaths[pkg] ?: RetroArch.lastContent(pkg), rom, core) }
    }

    /**
     * The Aufpasser stopped Cocoon's start of a bridged emulator (Dolphin) that runs already: in a game → the
     * question; in its menus → the new game starts at once; the same game → just back to it.
     */
    fun askBridged(svc: HugminnService, pkg: String, rom: String, title: String?, fromLauncher: Boolean = true) {
        if (view != null) return
        val newGame = title ?: GameTitle.fromPath(rom) ?: rom.substringAfterLast('/').substringBeforeLast('.')
        // in a game: its game screen exists (asked Android – the window events can miss it on the lower screen)
        // Thread3D shows menu and game in the same screen: its open game file tells
        val inGame = if (pkg.startsWith("org.thread3d")) runCatching { GameTitle.current(pkg) }.getOrNull() != null else Root.execLong("dumpsys activity activities | grep -cE ${Root.quote("$pkg/[^ ]*${if (pkg.contains("joey64")) "(MainActivity|GameStart)" else "(EmulationActivity|EmulatorActivity|game[.]GameActivity)"}")}", 3_000)?.trim()?.lines()?.lastOrNull()?.toIntOrNull()?.let { it > 0 }
            ?: (CocoonArt.inMenu(svc, pkg) == false)
        // the running game: from the emulator's open files (it may have been started in the emulator itself, not via Cocoon)
        val now = if (inGame) runCatching { GameTitle.current(pkg) }.getOrNull() else null
        val oldRom = GameTitle.romPaths[pkg]
        val old = now ?: GameTitle.titles[pkg] ?: oldRom?.let { GameTitle.fromPath(it) ?: it.substringAfterLast('/').substringBeforeLast('.') }
        Glyphs.note("brücke: $pkg ${if (inGame) "im Spiel (${old ?: "?"})" else "im Menü"} – Cocoon will $newGame")
        // until it starts, Cocoon's start of the new one doesn't count as the running game (cancel keeps the old one)
        GameTitle.declined[pkg] = rom.substringAfterLast('/')
        if (inGame && now != null) oldRom?.let { GameTitle.setKnown(pkg, it, now); GameTitle.declined[pkg] = rom.substringAfterLast('/') }
        if (inGame && oldRom != null && oldRom.substringAfterLast('/') == rom.substringAfterLast('/')) {
            Glyphs.note("brücke: gleiches Spiel – zurück zu $pkg")
            RaGuard.pass()
            if (taskToFront(svc, pkg)) return
            svc.packageManager.getLaunchIntentForPackage(pkg)?.let { l -> svc.ui.post { runCatching { svc.startApp(l.addFlags(android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) } } }
            return
        }
        if (!inGame) { startBridged(svc, pkg, rom, newGame, closeFirst = true); return }
        svc.ui.post { guarded = fromLauncher; ask(svc, pkg, old, newGame, oldRom, rom, null) }
    }

    /** [pkg]'s task to the front unchanged (game screen stays on top) – false: no task known or refused. */
    private fun taskToFront(svc: HugminnService, pkg: String): Boolean {
        // the switcher's list may be old (Hugminn itself restarted the emulator meanwhile): Android's own then
        var task = svc.taskOf(pkg)
        if (task <= 0) task = Root.execLong("dumpsys activity activities | grep -E ${Root.quote("Task\\{[^ ]+ #[0-9]+ .*A=[0-9]+:$pkg( |\\})")} | head -1", 3_000)
            ?.let { Regex("#(\\d+)").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: -1
        if (task <= 0) { Glyphs.note("doppelstart: keine Aufgabe von $pkg gefunden"); return false }
        return runCatching { svc.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(task, 0); true }.getOrDefault(false)
            .also { Glyphs.note("doppelstart: $pkg nach vorne (Aufgabe $task) → $it") }
    }

    /** Closes [pkg] (if asked) and starts [rom] the way Cocoon started it (its history entry), on Cocoon's screen. Off the main thread. */
    private fun startBridged(svc: HugminnService, pkg: String, rom: String, title: String, closeFirst: Boolean) {
        if (closeFirst) { Root.execLong("am force-stop ${Root.quote(pkg)}", 5_000); Thread.sleep(500) }
        // Cocoon's start (from its log) may reach the history a moment after the Aufpasser's no: wait for it (2 s)
        // (a card seen in the emulator first gets its start way here – derived from a launcher start of its folder)
        fun entry() = History.all(svc).filter { it.isGame && it.pkg == pkg && it.rom?.substringAfterLast('/') == rom.substringAfterLast('/') }
            .map { History.withStart(svc, it) }.firstOrNull { History.canStart(it) }
        var e = entry()
        var n = 0
        while (e == null && n++ < 20) { Thread.sleep(100); e = entry() }
        // the screen Cocoon wanted for this very game (its log is read together with the history entry)
        val want = LaunchWatch.wantedDisplay(svc, pkg, rom)
        // not in the history (ES-DE's starts aren't): how a launcher last started a game of this folder in this emulator
        if (e == null) e = History.derived(svc, pkg, rom, title)?.also { Glyphs.note("brücke: $title – Startweg aus einem früheren Launcher-Start abgeleitet") }
        val r = if (e == null) "KEIN EINTRAG" else { RaGuard.pass(); History.start(svc, e, want) }
        Glyphs.note("brücke: starte $title in $pkg auf #${want ?: "?"} → $r")
        if (r == "OK") {
            GameTitle.setKnown(pkg, rom, title)
            want?.let { CocoonArt.startScreen(pkg, it) }
            // the buttons to the game's screen as soon as it is up (else they go on to the launcher's screen)
            want?.let { d -> Thread { Displays.focusGame(svc, pkg, d) }.start() }
            svc.ui.post { runCatching { CocoonArt.launching(svc, pkg) } }
            // the change screen goes once the emulator is in front (at most 5 s)
            val sec = Displays.second(svc)
            // (the window list can miss an emulator under the change screen – Thread3D took the whole 5 s: Android's own
            // "resumed" answer counts as well)
            for (i in 0 until 50) {
                Thread.sleep(100)
                if (listOfNotNull(android.view.Display.DEFAULT_DISPLAY, sec?.id).any { svc.topAppOn(it) == pkg }) break
                if (i % 3 == 2 && Root.exec("dumpsys activity activities | grep -m1 topResumedActivity", 2_000)?.contains("$pkg/") == true) { Thread.sleep(250); break }
            }
            Glyphs.note("brücke: $pkg vorne – Wechselbild weg")
            svc.ui.post { hideChange(); hide() }
        } else svc.ui.post { Notice.show(svc, t("Spiel konnte nicht gewechselt werden", "Could not change the game")) }
        svc.ui.post { hideChange(); hide() }
    }

    /** RetroArch opened as an app (from the launcher) while a game is parked in it: carry on, or close it? */
    fun askParked(svc: HugminnService, pkg: String, rom: String?) {
        if (view != null) return
        val title = GameTitle.titles[pkg] ?: rom?.let { GameTitle.fromPath(it) ?: it.substringAfterLast('/').substringBeforeLast('.') }
        Glyphs.note("aufpasser: RetroArch als App geöffnet – geparkt: ${title ?: "?"}")
        svc.ui.post { guarded = false; ask(svc, pkg, title, "", rom ?: GameTitle.romPaths[pkg], null, null, parked = true) }
    }

    /** A launcher Hugminn can't read started another game, RetroArch kept the old one: carry on, or close it and start again? */
    fun askStuck(svc: HugminnService, pkg: String, rom: String?) {
        if (view != null) return
        val title = GameTitle.titles[pkg] ?: rom?.let { GameTitle.fromPath(it) ?: it.substringAfterLast('/').substringBeforeLast('.') }
        Glyphs.note("aufpasser: unbekannter Launcher – RetroArch behält ${title ?: "?"}")
        svc.ui.post { guarded = false; ask(svc, pkg, title, "", rom ?: GameTitle.romPaths[pkg], null, null, stuck = true) }
    }

    /** From the switcher's history: another game for the emulator [pkg] that still has a game open – asked about. */
    fun askSwitch(svc: HugminnService, pkg: String, e: History.Entry, ready: Boolean = false) {
        if (view != null) return
        val old = GameTitle.titles[pkg]
        val core = e.core ?: e.rom?.let { RetroArch.coreFromHistory(pkg, it) }
        svc.ui.post {
            guarded = false
            ask(svc, pkg, if (ready) null else old, e.title ?: e.rom?.substringAfterLast('/')?.substringBeforeLast('.') ?: "?",
                if (ready) null else GameTitle.romPaths[pkg], e.rom, core, ready)
        }
    }

    private fun start(svc: HugminnService, pkg: String, core: String, rom: String, display: Int? = null): String {
        val cmd = Root.script("rastart", """
            P="${'$'}1"; C=${'$'}(ls /data/data/${'$'}P/cores/ 2>/dev/null | grep -i "^${'$'}2_libretro" | head -n1)
            [ -z "${'$'}C" ] && { echo NOCORE; exit 0; }
            EXT=/storage/emulated/0/Android/data/${'$'}P/files
            CFG=${'$'}EXT/retroarch.cfg; [ -f "${'$'}CFG" ] || CFG=/data/data/${'$'}P/retroarch.cfg
            APK="${'$'}4"
            touch /data/local/tmp/hugminn-pass 2>/dev/null
            D=""; [ -n "${'$'}5" ] && D="--display ${'$'}5"
            am start ${'$'}D -n ${'$'}P/com.retroarch.browser.retroactivity.RetroActivityFuture -e ROM "${'$'}3" -e LIBRETRO "/data/data/${'$'}P/cores/${'$'}C" -e CONFIGFILE "${'$'}CFG" -e IME com.android.inputmethod.latin/.LatinIME -e DATADIR /data/data/${'$'}P -e APK "${'$'}APK" -e SDCARD /storage/emulated/0 -e EXTERNAL "${'$'}EXT" >/dev/null 2>&1 && echo OK || echo FAIL
        """.trimIndent() + "\n") ?: return "NOROOT"
        // the APK path from Android directly (pm path in the shell costs a second)
        val apk = runCatching { svc.packageManager.getApplicationInfo(pkg, 0).sourceDir }.getOrNull() ?: ""
        val r = Root.execLong("$cmd ${Root.quote(pkg)} ${Root.quote(core.lowercase().replace(' ', '_').replace('-', '_'))} ${Root.quote(rom)} ${Root.quote(apk)}${display?.let { " $it" } ?: ""}", 8_000)?.trim()?.lines()?.lastOrNull() ?: "?"
        // a game Hugminn started itself (game change, switcher): into the switcher's history right away
        if (r == "OK") History.started(svc, pkg, rom, core)
        return r
    }

    /** The question's window turns into a plain cover with [text]: no buttons, no keys (they go on to RetroArch). */
    @Volatile private var covering = false
    private var paused = false

    private fun unpause(svc: HugminnService) { if (paused) { paused = false; PauseActivity.release(svc, "launchguard", 0) } }

    private fun cover(svc: HugminnService, text: String, pal: Palette, sub: String? = null, icon: String? = null) {
        val v = view as? FrameLayout ?: return
        covering = true
        v.removeAllViews()
        val pixel = Look.pixel(svc)
        v.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            icon?.let { p -> runCatching { svc.packageManager.getApplicationIcon(p) }.getOrNull() }?.let { d ->
                addView(android.widget.ImageView(svc).apply { setImageDrawable(d) }, LinearLayout.LayoutParams(svc.dp(64), svc.dp(64)).apply { bottomMargin = svc.dp(14) })
            }
            addView(TextView(svc).apply {
                this.text = text; textSize = 20f; setTextColor(pal.onSurface); gravity = Gravity.CENTER
                typeface = Look.font(svc, pixel, true)
            })
            sub?.let { addView(TextView(svc).apply {
                this.text = it; textSize = 13f; setTextColor(pal.onSurfaceVariant); gravity = Gravity.CENTER
                typeface = Look.font(svc, pixel, false); setPadding(0, svc.dp(6), 0, 0)
            }) }
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        (v.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { wm?.updateViewLayout(v, lp) }
        }
    }

    /** The cover takes the keys ([on]) or lets them through to the app in front. */
    private fun keysToCover(on: Boolean) {
        val v = view ?: return
        (v.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { wm?.updateViewLayout(v, lp) }
        }
    }

    private var change: View? = null
    private var changeWm: WindowManager? = null

    /** The other screen during the question: old game → new game, each with its cover; while quitting it says so. */
    /** Rebuilds the upper screen in the look now chosen (Select on the question). */
    private var topRebuild: ((Boolean) -> Unit)? = null
    /** Opens (or closes) the view's settings on the lower screen. */
    private var viewPanel: (() -> Unit)? = null

    private fun showChange(svc: HugminnService, display: Int, oldGame: String?, newGame: String, oldRom: String?, newRom: String?, pal: Palette, pkg: String) {
        hideChange()
        val ctx = Displays.wmFor(svc, display)
        val b = ChangeViews.box(svc, display)
        fun content(animate: Boolean = true) = ChangeViews.top(svc, pal, ChangeViews.mode(svc), b, ChangeViews.Game(oldGame, oldRom, pkg), ChangeViews.Game(newGame, newRom, pkg), animate)
        // while the question is open this screen takes the buttons too (whichever screen Android gives them to);
        // once the game changes it lets them through (RetroArch's quit keys)
        val hat = HatInput(svc.ui) { code -> if (asking) { if (code != 0) buzz(svc); keyHandler?.invoke(KeyEvent(KeyEvent.ACTION_DOWN, code)) } }
        val root = object : FrameLayout(svc) {
            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean { if (asking) hat.onMotion(event); return true }
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (!asking) return false
                if (e.action == KeyEvent.ACTION_DOWN) keyHandler?.invoke(e)
                return true
            }
        }.apply { setBackgroundColor(pal.surface); isClickable = true; isFocusable = true; isFocusableInTouchMode = true }
        root.addView(content(), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        topRebuild = { animate -> if (change === root) { root.removeAllViews(); root.addView(content(animate), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)) } }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        root.alpha = 0f
        runCatching { ctx.addView(root, lp); change = root; changeWm = ctx; root.animate().alpha(1f).setDuration(200).start(); FeedbackBubble.raise(svc) }.onFailure { Crash.note(svc, it) }
    }

    private fun hideChange() {
        topRebuild = null
        val v = change ?: return
        change = null
        runCatching { changeWm?.removeViewImmediate(v) }
        changeWm = null
    }

    @Volatile private var gamePaused = false
    fun hide() {
        covering = false
        if (gamePaused) { gamePaused = false; HugminnService.instance?.let { GamePause.release(it, "launchguard") } }
        keyHandler = null
        homeHandler = null
        HugminnService.instance?.let { CocoonMute.off(it, "guard") }
        val v = view ?: return
        view = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }
}
