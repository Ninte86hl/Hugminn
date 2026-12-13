package io.github.ninte86hl.hugminn

import android.content.Context
import android.view.KeyEvent

/**
 * M64Plus AE only knows one button per function. To use the same shortcuts as in the other emulators
 * (Select + button), Hugminn gives its functions keys the handheld doesn't have (F1–F11) in the chosen
 * controller profile – once, on request, with a backup – and while M64Plus AE is in front it turns
 * Select + button into that key. Select itself never reaches the game (the N64 has none).
 */
object M64Layer {
    private const val SEL = KeyEvent.KEYCODE_BUTTON_SELECT

    /** Hugminn's action → the hidden key M64Plus AE gets for it. */
    val fkeys = linkedMapOf(
        Hotkeys.Act.MENU to KeyEvent.KEYCODE_F1, Hotkeys.Act.SAVE to KeyEvent.KEYCODE_F2, Hotkeys.Act.LOAD to KeyEvent.KEYCODE_F3,
        Hotkeys.Act.SLOT to KeyEvent.KEYCODE_F4, Hotkeys.Act.SLOT_PREV to KeyEvent.KEYCODE_F5, Hotkeys.Act.FAST to KeyEvent.KEYCODE_F6,
        Hotkeys.Act.RESET to KeyEvent.KEYCODE_F7, Hotkeys.Act.PAUSE to KeyEvent.KEYCODE_F8, Hotkeys.Act.SPEED_UP to KeyEvent.KEYCODE_F9,
        Hotkeys.Act.SPEED_DOWN to KeyEvent.KEYCODE_F10, Hotkeys.Act.EXIT to KeyEvent.KEYCODE_F11,
    )

    /** The same actions as M64Plus AE's function numbers in a profile's map. */
    private val cmds = mapOf(
        Hotkeys.Act.SLOT to 20, Hotkeys.Act.SAVE to 21, Hotkeys.Act.LOAD to 22, Hotkeys.Act.RESET to 23, Hotkeys.Act.EXIT to 24,
        Hotkeys.Act.PAUSE to 25, Hotkeys.Act.FAST to 26, Hotkeys.Act.SPEED_UP to 28, Hotkeys.Act.SPEED_DOWN to 29,
        Hotkeys.Act.MENU to 32, Hotkeys.Act.SLOT_PREV to 35,
    )

    fun isM64(pkg: String?) = pkg?.startsWith("org.mupen64plusae") == true

    /** Flycast: its combinations don't fire reliably, so the same layer – its functions on hidden keys (see EmuShortcuts.flycast). */
    fun isFly(pkg: String?) = pkg?.startsWith("com.flycast") == true

    /** Flycast's functions on hidden keys (closing and FPS stay Hugminn's). */
    val flyKeys = linkedMapOf(
        Hotkeys.Act.MENU to KeyEvent.KEYCODE_F1, Hotkeys.Act.SAVE to KeyEvent.KEYCODE_F2, Hotkeys.Act.LOAD to KeyEvent.KEYCODE_F3,
        Hotkeys.Act.SLOT to KeyEvent.KEYCODE_F4, Hotkeys.Act.SLOT_PREV to KeyEvent.KEYCODE_F5, Hotkeys.Act.FAST to KeyEvent.KEYCODE_F6,
        Hotkeys.Act.PAUSE to KeyEvent.KEYCODE_F8,
    )

    fun isPpsspp(pkg: String?) = pkg?.startsWith("org.ppsspp") == true

    /** PPSSPP: slot choice also on keyboard keys, which Hugminn presses for Select + D-pad. */
    val ppKeys = mapOf(Hotkeys.Act.SLOT to KeyEvent.KEYCODE_F4, Hotkeys.Act.SLOT_PREV to KeyEvent.KEYCODE_F5)

    fun isArmsx(pkg: String?) = pkg?.startsWith("com.armsx") == true || pkg?.startsWith("com.nanodata.armsx") == true

    /** ARMSX1/2/3: its slot cycling and slow-down on keys of their own, pressed for Select + → / ↓. */
    val armsxKeys = mapOf(Hotkeys.Act.SLOT to KeyEvent.KEYCODE_F4, Hotkeys.Act.SPEED_DOWN to KeyEvent.KEYCODE_F10)

    /** Emulators that keep their own Select combinations, with only the D-pad ones through the injector. */
    // slots and speed wait for the Control Center's slot window (EmuShortcuts.core): no D-pad help for now
    fun hatHelp(pkg: String?): Map<Hotkeys.Act, Int>? = null

    /** The hidden keys of this emulator. */
    fun keysOf(pkg: String?): Map<Hotkeys.Act, Int> = (if (isFly(pkg)) flyKeys else hatHelp(pkg) ?: fkeys).filterKeys { it in EmuShortcuts.core }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("emuconfig", Context.MODE_PRIVATE)

    fun active(ctx: Context, pkg: String?) = pkg != null &&
        (isM64(pkg) && prefs(ctx).getBoolean("m64layer_$pkg", false) || isFly(pkg) && EmuShortcuts.written(ctx, pkg))

    /**
     * Sets the layer up: the hidden keys into the player-1 profile (backup first, M64Plus AE must be
     * closed) and Hugminn's usual shortcuts for it. null = done, otherwise what went wrong. Blocking (root).
     */
    fun install(ctx: Context, pkg: String): String? {
        if (!Root.available()) return t("Dafür braucht Hugminn Root.", "Hugminn needs root for this.")
        // Android keeps a closed app's process: end it, so M64Plus AE doesn't write its old profile back
        if (!Root.exec("pidof $pkg").isNullOrBlank()) Root.exec("am force-stop $pkg; sleep 0.5")
        if (!Root.exec("pidof $pkg").isNullOrBlank()) return t("Bitte M64Plus AE erst ganz schließen.", "Please close M64Plus AE completely first.")
        val file = "/data/data/$pkg/files/Profiles/controller.cfg"
        val raw = Root.execLong("[ -r '$file' ] && { tr '\\n' '\\t' < '$file'; echo @@OK@@; }")
        if (raw == null || !raw.contains("@@OK@@")) return t("Kein eigenes Controller-Profil gefunden – bitte in M64Plus AE eines anlegen.", "No own controller profile found – please create one in M64Plus AE.")
        val chosen = Root.exec("grep -o 'name=\"controllerProfile1\">[^<]*' /data/data/$pkg/shared_prefs/${pkg}_preferences.xml")
            ?.substringAfter('>', "")?.trim()?.ifEmpty { null }
        val lines = raw.substringBefore("@@OK@@").split('\t').toMutableList()
        // the chosen profile's map line (or the first own profile's)
        var section = ""
        var target = -1
        var firstMap = -1
        lines.forEachIndexed { i, l0 ->
            val l = l0.trim()
            if (l.startsWith("[") && l.endsWith("]")) section = l.substring(1, l.length - 1)
            else if (l.startsWith("map=")) {
                if (firstMap < 0) firstMap = i
                if (section == chosen) target = i
            }
        }
        if (target < 0) target = firstMap
        if (target < 0) return t("Im Controller-Profil fehlt die Tastenbelegung.", "The controller profile has no button map.")
        val ours = cmds.values.toSet()
        val hidden = fkeys.values.toSet()
        val kept = lines[target].trim().removePrefix("map=").split(',').filter { p ->
            val cmd = p.substringBefore(':').trim().toIntOrNull() ?: return@filter false
            val input = p.substringAfter(':', "").trim().toIntOrNull() ?: return@filter false
            // functions now come from the hidden keys; Select belongs to Hugminn
            cmd !in ours && input !in hidden && input != SEL
        }
        val added = cmds.map { (act, cmd) -> "$cmd:${fkeys.getValue(act)}" }
        lines[target] = "map=" + (kept + added).joinToString(",") + ","
        val tmp = java.io.File(ctx.cacheDir, "m64-controller.cfg")
        runCatching { tmp.writeText(lines.joinToString("\n").trimEnd() + "\n"); tmp.setReadable(true, false) }.onFailure { return it.toString() }
        val ok = Root.execLong("[ -e '$file.hugminn-backup' ] || cp -p '$file' '$file.hugminn-backup'; cat '${tmp.absolutePath}' > '$file' && echo OK")
        if (ok?.contains("OK") != true) return t("Profil konnte nicht geschrieben werden.", "Couldn't write the profile.")
        // Hugminn's usual shortcuts, the menu on Select + north
        val north = if (Glyphs.nintendoLayout()) KeyEvent.KEYCODE_BUTTON_X else KeyEvent.KEYCODE_BUTTON_Y
        Hotkeys.setAll(ctx, pkg, mapOf(
            Hotkeys.Act.MENU to intArrayOf(SEL, north),
            Hotkeys.Act.SAVE to intArrayOf(SEL, KeyEvent.KEYCODE_BUTTON_R1),
            Hotkeys.Act.LOAD to intArrayOf(SEL, KeyEvent.KEYCODE_BUTTON_L1),
            Hotkeys.Act.SLOT to intArrayOf(SEL, KeyEvent.KEYCODE_DPAD_RIGHT),
            Hotkeys.Act.SLOT_PREV to intArrayOf(SEL, KeyEvent.KEYCODE_DPAD_LEFT),
            Hotkeys.Act.FAST to intArrayOf(SEL, KeyEvent.KEYCODE_BUTTON_R2),
            Hotkeys.Act.SPEED_UP to intArrayOf(SEL, KeyEvent.KEYCODE_DPAD_UP),
            Hotkeys.Act.SPEED_DOWN to intArrayOf(SEL, KeyEvent.KEYCODE_DPAD_DOWN),
            Hotkeys.Act.PAUSE to intArrayOf(SEL, KeyEvent.KEYCODE_BUTTON_A),
            Hotkeys.Act.RESET to intArrayOf(SEL, KeyEvent.KEYCODE_BUTTON_B),
            Hotkeys.Act.EXIT to intArrayOf(SEL, KeyEvent.KEYCODE_BUTTON_START),
            Hotkeys.Act.FPS to intArrayOf(SEL, west()),
        ))
        prefs(ctx).edit().putBoolean("m64layer_$pkg", true).apply()
        Glyphs.note("m64: eingerichtet · Profil=$chosen · ${lines[target].take(300)}")
        return null
    }

    private fun west() = if (Glyphs.nintendoLayout()) KeyEvent.KEYCODE_BUTTON_Y else KeyEvent.KEYCODE_BUTTON_X

    // ---- while M64Plus AE is in front ----

    @Volatile private var selDown = false
    private val holding = HashMap<Int, Int>()
    @Volatile private var fastOn = false

    fun restarted(pkg: String) { if (isM64(pkg) || isFly(pkg)) fastOn = false }

    /** One key into M64Plus AE as if from the controller [device] (see [KeyInject]); in order, off the key thread. */
    private val injector = java.util.concurrent.Executors.newSingleThreadExecutor()

    fun inject(ctx: Context, code: Int, device: Int, source: Int, mode: String, what: String, display: Int = -1) {
        val apk = ctx.applicationInfo.sourceDir
        val fifo = KeyInject.fifo(ctx)
        val pid = "$fifo.pid"
        injector.execute {
            val t0 = android.os.SystemClock.uptimeMillis()
            val r = runCatching {
                // the injector running in the background: just one line into its pipe (a few ms); otherwise start it
                // (about a second, once) – the pipe is only written while the reader is alive, so nothing blocks
                Root.execNow("[ -p $fifo ] || mkfifo -m 600 $fifo; " +
                    "if [ -f $pid ] && kill -0 \$(cat $pid) 2>/dev/null; then echo '$code $device $source $mode $display' > $fifo; echo pipe; " +
                    "else (CLASSPATH='$apk' setsid app_process /system/bin ${KeyInject::class.java.name} serve $fifo >/dev/null 2>&1 &); " +
                    "sleep 1.2; if [ -f $pid ] && kill -0 \$(cat $pid) 2>/dev/null; then echo '$code $device $source $mode $display' > $fifo; echo gestartet; " +
                    "else CLASSPATH='$apk' app_process /system/bin ${KeyInject::class.java.name} $code $device $source $mode $display 2>&1 | tail -n 1; fi; fi")
            }.getOrElse { it.toString() }
            Glyphs.note("m64: $what → ${KeyEvent.keyCodeToString(code)} $mode · gerät=$device · $r · ${android.os.SystemClock.uptimeMillis() - t0} ms")
        }
    }
    private val swallowed = HashSet<Int>()

    /** M64Plus AE's side menu (its game sidebar) on screen. */
    private fun m64MenuOpen(svc: HugminnService, pkg: String): Boolean = svc.roots().filter { it.packageName == pkg }.any { r ->
        runCatching { r.findAccessibilityNodeInfosByViewId("$pkg:id/gameSidebar") }.getOrNull()?.any { n ->
            val b = android.graphics.Rect(); n.getBoundsInScreen(b); n.isVisibleToUser && b.right > 0 && b.width() > 0
        } == true
    }

    /** A line for the injector (started if needed, see [inject]). */
    private fun hat(ctx: Context, line: String) {
        val fifo = KeyInject.fifo(ctx)
        val apk = ctx.applicationInfo.sourceDir
        injector.execute {
            runCatching {
                Root.execNow("[ -p $fifo ] || mkfifo -m 600 $fifo; " +
                    "if ! { [ -f $fifo.pid ] && kill -0 \$(cat $fifo.pid) 2>/dev/null; }; then (CLASSPATH='$apk' setsid app_process /system/bin ${KeyInject::class.java.name} serve $fifo >/dev/null 2>&1 &); sleep 1.2; fi; " +
                    "echo '$line' > $fifo")
            }
            if (line == "hat off") Root.execNow("tail -n 3 /data/local/tmp/hugminn_hat.log 2>/dev/null")?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { Glyphs.note("m64: Steuerkreuz-Leser: " + it.replace("\n", " | ")) }
        }
    }

    /** The injector read a D-pad direction while Select was held (0 → 1 ← 2 ↑ 3 ↓): Hugminn's notice for it. */
    fun hatPressed(svc: HugminnService, dir: Int) {
        val pkg = svc.foregroundPkg ?: return
        if (!active(svc, pkg) && !EmuShortcuts.written(svc, pkg)) return
        val act = when (dir) { 0 -> Hotkeys.Act.SLOT; 1 -> Hotkeys.Act.SLOT_PREV; 2 -> Hotkeys.Act.SPEED_UP; else -> Hotkeys.Act.SPEED_DOWN }
        // Hugminn presses a key for it, or the emulator has it on Select + D-pad itself
        val own = (active(svc, pkg) || hatHelp(pkg) != null) && act in keysOf(pkg)
        val emu = Hotkeys.comboOf(svc, pkg, act).any { it in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT }
        if (!own && !emu) return
        Glyphs.note("m64: Select + Steuerkreuz → $act")
        ShortcutFeedback.act(svc, pkg, act)
    }

    /** One of Hugminn's actions straight to its hidden key (for the shortcut test). false = none for it. */
    fun trigger(svc: HugminnService, act: Hotkeys.Act, device: Int, source: Int): Boolean {
        val pkg0 = svc.foregroundPkg
        val f = keysOf(pkg0)[act] ?: return false
        if (act == Hotkeys.Act.FAST) {
            fastOn = !fastOn
            if (isFly(pkg0)) inject(svc, f, device, source, "tap0", "Test → Vorspulen ${if (fastOn) "an" else "aus"}")
            else inject(svc, f, device, source, if (fastOn) "down" else "up", "Test → Vorspulen ${if (fastOn) "an" else "aus"}")
        } else inject(svc, f, device, source, if (isFly(pkg0)) "tap0" else "tap", "Test → $act")
        ShortcutFeedback.act(svc, svc.foregroundPkg ?: return true, act, if (act == Hotkeys.Act.FAST) fastOn else null)
        return true
    }

    /** Select + button → the hidden key. true = the key was used here (the game doesn't get it). */
    @Volatile private var lastPkg: String? = null

    fun onKey(svc: HugminnService, e: KeyEvent): Boolean {
        val pkg = svc.foregroundPkg
        // another emulator (or a new start): fast forward counts as off again
        if (pkg != lastPkg) { lastPkg = pkg; fastOn = false }
        // PPSSPP keeps its own Select combinations; only the D-pad (a hat it can't combine with Select here)
        // goes through the injector, as a key of the virtual keyboard that PPSSPP has besides
        // the others (their own Select + D-pad works): the D-pad is still read, only for Hugminn's notice
        val help = hatHelp(pkg)
        if (help != null && e.keyCode == SEL && pkg != null && EmuShortcuts.written(svc, pkg) && ShortcutFeedback.inGame(svc, pkg)) {
            fun of(a: Hotkeys.Act) = help[a] ?: 0
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0)
                hat(svc, "hat on ${e.deviceId} ${e.source} ${of(Hotkeys.Act.SLOT)} ${of(Hotkeys.Act.SLOT_PREV)} ${of(Hotkeys.Act.SPEED_UP)} ${of(Hotkeys.Act.SPEED_DOWN)} ${svc.packageName} tap0")
            else if (e.action == KeyEvent.ACTION_UP) hat(svc, "hat off")
            return false
        }
        if (!active(svc, pkg) || !ShortcutFeedback.inGame(svc, pkg!!)) {
            fastOn = false
            if ((isM64(pkg) || isFly(pkg)) && e.keyCode == SEL && e.action == KeyEvent.ACTION_DOWN) Glyphs.note("m64: Select-Kürzel nicht eingerichtet ($pkg)")
            selDown = false; return false
        }
        val c = e.keyCode
        if (c == SEL) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) Glyphs.note("m64: Select gehalten")
            val was = selDown
            selDown = e.action == KeyEvent.ACTION_DOWN
            // the D-pad is a hat Hugminn doesn't see here: the injector reads it while Select is held
            if (selDown && !was) {
                val k = keysOf(pkg)
                fun of(a: Hotkeys.Act) = k[a] ?: 0
                hat(svc, "hat on ${e.deviceId} ${e.source} ${of(Hotkeys.Act.SLOT)} ${of(Hotkeys.Act.SLOT_PREV)} ${of(Hotkeys.Act.SPEED_UP)} ${of(Hotkeys.Act.SPEED_DOWN)} ${svc.packageName} ${if (isFly(pkg)) "tap0" else "tap"}")
            } else if (!selDown && was) hat(svc, "hat off")
            if (!selDown) {
                // Select let go first: a held fast forward ends too
                holding.values.forEach { f -> inject(svc, f, e.deviceId, e.source, "up", "Select los") }
                holding.clear()
                swallowed.clear()
            }
            return true
        }
        if (e.action == KeyEvent.ACTION_DOWN && selDown) {
            if (e.repeatCount > 0) return c in swallowed
            val keys = keysOf(pkg)
            // Flycast: Hugminn's standard scheme (its file holds only the hidden keys)
            fun comboOf(a: Hotkeys.Act) = if (isFly(pkg)) EmuShortcuts.standard()[a] ?: IntArray(0) else Hotkeys.comboOf(svc, pkg!!, a)
            val act = keys.keys.firstOrNull { a -> comboOf(a).let { it.size == 2 && it[0] == SEL && it[1] == c } }
            if (act == null) {
                // closing: Hugminn's own (Flycast)
                if (comboOf(Hotkeys.Act.EXIT).let { it.size == 2 && it[0] == SEL && it[1] == c }) {
                    swallowed += c
                    Glyphs.note("m64: Select + ${KeyEvent.keyCodeToString(c)} → Beenden (Hugminn) in $pkg")
                    ShortcutFeedback.runOwn(svc, pkg!!, Hotkeys.Act.EXIT)
                    return true
                }
                // FPS: M64Plus AE has none – Hugminn's own display (Select + west, unless set otherwise)
                val fps = Hotkeys.comboOf(svc, pkg!!, Hotkeys.Act.FPS).takeIf { it.size == 2 } ?: intArrayOf(SEL, west())
                if (fps[0] == SEL && fps[1] == c) {
                    swallowed += c
                    Glyphs.note("m64: Select + ${KeyEvent.keyCodeToString(c)} → FPS (Hugminn)")
                    ShortcutFeedback.act(svc, pkg, Hotkeys.Act.FPS, force = true)
                    return true
                }
                Glyphs.note("m64: Select + ${KeyEvent.keyCodeToString(c)} – kein Kürzel"); return false
            }
            swallowed += c
            // M64Plus AE: its side menu only opens with its key – the same shortcut closes it again (like Back)
            if (act == Hotkeys.Act.MENU && isM64(pkg) && m64MenuOpen(svc, pkg!!)) {
                swallowed += c
                Glyphs.note("m64: Select + ${KeyEvent.keyCodeToString(c)} → Menü zu (Zurück)")
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                return true
            }
            val f = keys.getValue(act)
            // Flycast switches fast forward itself with each press
            if (act == Hotkeys.Act.FAST && isFly(pkg)) {
                fastOn = !fastOn
                ShortcutFeedback.act(svc, pkg!!, act, fastOn)
                inject(svc, f, e.deviceId, e.source, "tap0", "Select + ${KeyEvent.keyCodeToString(c)} → Vorspulen ${if (fastOn) "an" else "aus"}")
                return true
            }
            // fast forward: on with one press, off with the next (M64Plus AE runs it while its key is down)
            if (act == Hotkeys.Act.FAST) {
                fastOn = !fastOn
                ShortcutFeedback.act(svc, pkg!!, act, fastOn)
                inject(svc, f, e.deviceId, e.source, if (fastOn) "down" else "up", "Select + ${KeyEvent.keyCodeToString(c)} → Vorspulen ${if (fastOn) "an" else "aus"}")
                return true
            }
            inject(svc, f, e.deviceId, e.source, if (isFly(pkg)) "tap0" else "tap", "Select + ${KeyEvent.keyCodeToString(c)} → $act")
            ShortcutFeedback.act(svc, pkg!!, act)
            return true
        }
        if (e.action == KeyEvent.ACTION_UP && c in swallowed) {
            swallowed -= c
            holding.remove(c)?.let { f -> inject(svc, f, e.deviceId, e.source, "up", "${KeyEvent.keyCodeToString(c)} los") }
            return true
        }
        return false
    }
}
