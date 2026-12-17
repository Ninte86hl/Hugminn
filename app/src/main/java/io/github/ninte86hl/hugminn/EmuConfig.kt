package io.github.ninte86hl.hugminn

import android.content.Context
import android.view.KeyEvent

/**
 * Reads an emulator's own shortcut settings (through the root service, so `Android/data` works too) and
 * turns them into Hugminn's [Hotkeys]. Hugminn only reads – the emulator's files are never changed.
 * Supported: RetroArch (retroarch.cfg; on Android its button numbers are the key codes), Azahar
 * (config/config.ini in the folder chosen in Azahar, "hotkey_…" = "engine:gamepad,code:N") and
 * melonDS / WatermelonDS (files/controller_config.json: assignments with keyCode and modifierKeyCode).
 * Only names and formats are taken from those projects – no code.
 */
object EmuConfig {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("emuconfig", Context.MODE_PRIVATE)

    private enum class Kind { RETROARCH, AZAHAR, MELON, DOLPHIN, ARMSX, STENZEK, PPSSPP, M64, FLYCAST, THREAD3D }

    private fun kindOf(pkg: String) = when {
        pkg.startsWith("com.retroarch") -> Kind.RETROARCH
        pkg.startsWith("org.azahar_emu") -> Kind.AZAHAR
        pkg.startsWith("me.magnum.melond") -> Kind.MELON
        pkg.startsWith("org.dolphinemu") -> Kind.DOLPHIN
        pkg.startsWith("com.armsx") || pkg.startsWith("com.nanodata.armsx") -> Kind.ARMSX
        pkg.startsWith("com.github.stenzek.duckstation") || pkg.startsWith("xyz.aethersx2") || pkg.startsWith("xyz.nethersx2") -> Kind.STENZEK
        pkg.startsWith("org.ppsspp") -> Kind.PPSSPP
        pkg.startsWith("org.mupen64plusae") -> Kind.M64
        pkg.startsWith("com.flycast") -> Kind.FLYCAST
        pkg.startsWith("org.thread3d") -> Kind.THREAD3D
        else -> null
    }

    fun supported(pkg: String) = kindOf(pkg) != null

    /** Which of Hugminn's actions the emulator has a shortcut for at all; null = not known (show all). */
    fun acts(pkg: String): Set<Hotkeys.Act>? = when (kindOf(pkg)) {
        Kind.RETROARCH -> raKeys.keys + Hotkeys.Act.RESET
        Kind.AZAHAR -> azKeys.keys
        Kind.MELON -> melonKeys.keys
        Kind.DOLPHIN -> dolKeys.keys
        Kind.ARMSX -> setOf(Hotkeys.Act.MENU, Hotkeys.Act.EXIT, Hotkeys.Act.SAVE, Hotkeys.Act.LOAD, Hotkeys.Act.SLOT,
            Hotkeys.Act.FAST, Hotkeys.Act.SPEED_DOWN, Hotkeys.Act.RESET, Hotkeys.Act.FPS)
        Kind.PPSSPP -> ppKeys.keys
        Kind.M64 -> m64Funcs.values.toSet() + Hotkeys.Act.FPS // FPS: Hugminn's own display
        Kind.FLYCAST -> flyNames.keys + Hotkeys.Act.FPS
        Kind.THREAD3D -> t3Keys.keys
        Kind.STENZEK, null -> null
    }

    /** Where the emulator usually keeps its settings (Azahar: in the folder chosen there, found on reading). */
    fun defaultPath(pkg: String): String? = when (kindOf(pkg)) {
        Kind.RETROARCH -> "/storage/emulated/0/Android/data/$pkg/files/retroarch.cfg"
        Kind.MELON -> "/data/data/$pkg/files/controller_config.json"
        Kind.DOLPHIN -> "/storage/emulated/0/Android/data/$pkg/files/Config/Hotkeys.ini"
        Kind.ARMSX -> "/data/data/$pkg/shared_prefs/ARMSX2.xml"
        Kind.STENZEK -> "/data/data/$pkg/shared_prefs/${pkg}_preferences.xml"
        Kind.M64 -> "/data/data/$pkg/files/Profiles/controller.cfg"
        Kind.THREAD3D -> "/storage/emulated/0/Android/data/$pkg/files/settings.txt"
        else -> null
    }

    /** Azahar's user folder (often on the SD card), from its own preferences. Blocking (root). */
    /**
     * Flycast: one mapping file per controller (mappings/<device>.cfg); [digital] "bindN = 103:btn_quick_save"
     * for one button, [combo] "bindN = 109,103:btn_quick_save:1" for buttons held together (an axis as "22+").
     */
    val flyNames = linkedMapOf(
        Hotkeys.Act.MENU to "btn_menu", Hotkeys.Act.EXIT to "btn_escape", Hotkeys.Act.PAUSE to "btn_pause",
        Hotkeys.Act.FAST to "btn_fforward", Hotkeys.Act.LOAD to "btn_jump_state", Hotkeys.Act.SAVE to "btn_quick_save",
        Hotkeys.Act.SLOT to "btn_next_slot", Hotkeys.Act.SLOT_PREV to "btn_prev_slot",
    )

    /** The mapping file of the real controller (not Flycast's on-screen pad). Blocking (root). */
    fun flycastMapping(pkg: String): String? = Root.execLong("ls /storage/emulated/0/Android/data/$pkg/files/mappings/ 2>/dev/null | tr '\\n' '\\t'")
        ?.split('\t')?.map { it.trim() }?.firstOrNull { it.endsWith(".cfg") && !it.startsWith("Flycast_") }
        ?.let { "/storage/emulated/0/Android/data/$pkg/files/mappings/$it" }

    private fun flyInput(s: String): Int? = when {
        s.endsWith("+") || s.endsWith("-") -> when (s) { "22+" -> KeyEvent.KEYCODE_BUTTON_R2; "23+" -> KeyEvent.KEYCODE_BUTTON_L2; else -> null }
        else -> s.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun readFlycast(file: String): Map<Hotkeys.Act, IntArray>? {
        val l = lines(file, "^bind[0-9]+ *=") ?: return null
        val m = HashMap<Hotkeys.Act, IntArray>()
        l.forEach { line ->
            val v = line.substringAfter('=').trim()
            val inputs = v.substringBefore(':'); val name = v.substringAfter(':').substringBefore(':')
            val act = flyNames.entries.firstOrNull { it.value == name }?.key ?: return@forEach
            val keys = inputs.split(',').mapNotNull { flyInput(it.trim()) }.distinct()
            if (keys.isNotEmpty() && act !in m) m[act] = keys.toIntArray()
        }
        diag = "Flycast $file: " + l.joinToString("\n")
        return m
    }

    /** The file the shortcuts are in (also Azahar's, found through its own folder setting). Blocking (root). */
    fun fileOf(ctx: Context, pkg: String): String? = when (kindOf(pkg)) {
        Kind.FLYCAST -> path(ctx, pkg) ?: flycastMapping(pkg)
        Kind.AZAHAR -> path(ctx, pkg) ?: azaharConfig(pkg)
        Kind.PPSSPP -> controlsPath(ctx, pkg)
        Kind.STENZEK -> duckIni(pkg) ?: path(ctx, pkg)
        else -> path(ctx, pkg)
    }

    private val duckIniOf = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** DuckStation's newer versions keep their settings in settings.ini (not in its preferences). Blocking (root). */
    fun duckIni(pkg: String): String? {
        if (!pkg.startsWith("com.github.stenzek.duckstation")) return null
        duckIniOf[pkg]?.let { return it.ifEmpty { null } }
        val f = "/storage/emulated/0/Android/data/$pkg/files/settings.ini"
        val has = Root.exec("[ -f ${q(f)} ] && grep -q '^\\[Pad1\\]' ${q(f)} && echo J")?.contains("J") == true
        duckIniOf[pkg] = if (has) f else ""
        return if (has) f else null
    }

    private fun azaharConfig(pkg: String): String? {
        val out = Root.exec("grep -o 'name=\"CITRA_DIRECTORY\">[^<]*' /data/data/$pkg/shared_prefs/${pkg}_preferences.xml") ?: return null
        val uri = out.substringAfter('>', "").replace("&amp;", "&").trim().ifEmpty { return null }
        val dir = GameTitle.pathOfIntent(uri) ?: return null
        return dir.trimEnd('/') + "/config/config.ini"
    }

    /** The settings file chosen for this emulator (or the usual one). */
    fun path(ctx: Context, pkg: String): String? = prefs(ctx).getString("path_$pkg", null) ?: defaultPath(pkg)

    fun setPath(ctx: Context, pkg: String, p: String) = prefs(ctx).edit().putString("path_$pkg", p).apply()

    fun q(p: String) = "'" + p.replace("'", "'\\''") + "'"

    /** RetroArch: which setting stands for which of Hugminn's actions. */
    private val raKeys = linkedMapOf(
        Hotkeys.Act.MENU to listOf("input_menu_toggle_btn"),
        Hotkeys.Act.EXIT to listOf("input_exit_emulator_btn"),
        Hotkeys.Act.SAVE to listOf("input_save_state_btn"),
        Hotkeys.Act.LOAD to listOf("input_load_state_btn"),
        Hotkeys.Act.SLOT to listOf("input_state_slot_increase_btn"),
        Hotkeys.Act.SLOT_PREV to listOf("input_state_slot_decrease_btn"),
        Hotkeys.Act.FAST to listOf("input_toggle_fast_forward_btn", "input_hold_fast_forward_btn"),
        Hotkeys.Act.REWIND to listOf("input_rewind_btn"),
        Hotkeys.Act.SPEED_DOWN to listOf("input_slowmotion_btn"),
        Hotkeys.Act.PAUSE to listOf("input_pause_toggle_btn"),
        Hotkeys.Act.RESET to listOf("input_reset_btn"),
        Hotkeys.Act.FPS to listOf("input_fps_toggle_btn"),
    )

    /** A RetroArch button value: a key code, or a hat direction for the D-pad; "nul" = none. */
    private fun raButton(v: String?): Int? {
        val s = v?.trim()?.trim('"') ?: return null
        return when (s) {
            "", "nul" -> null
            "h0up" -> KeyEvent.KEYCODE_DPAD_UP
            "h0down" -> KeyEvent.KEYCODE_DPAD_DOWN
            "h0left" -> KeyEvent.KEYCODE_DPAD_LEFT
            "h0right" -> KeyEvent.KEYCODE_DPAD_RIGHT
            else -> s.toIntOrNull()?.takeIf { it > 0 }
        }
    }

    /** RetroArch's "menu toggle gamepad combo" (when no hotkey button opens the menu). */
    private fun raMenuCombo(v: String?): IntArray? = when (v?.trim()?.trim('"')?.toIntOrNull()) {
        1 -> intArrayOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1)
        2 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR)
        3 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT)
        4 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_SELECT)
        5 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_R1)
        6 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1)
        7 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_START)
        8 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_SELECT)
        9 -> intArrayOf(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_BUTTON_SELECT)
        10 -> intArrayOf(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2)
        else -> null
    }

    /**
     * Reads the shortcuts from the emulator's settings file; null = file not readable (or not supported).
     * Blocking (root) – call it off the main thread.
     */
    fun read(ctx: Context, pkg: String, chosen: String? = path(ctx, pkg)): Map<Hotkeys.Act, IntArray>? = when (kindOf(pkg)) {
        Kind.RETROARCH -> chosen?.let { readRetroArch(it) }
        Kind.AZAHAR -> (chosen ?: azaharConfig(pkg))?.let { readAzahar(it) }
        Kind.MELON -> chosen?.let { readMelon(it) }
        Kind.DOLPHIN -> chosen?.let { readDolphin(it) }
        Kind.ARMSX -> chosen?.let { readArmsx(it) }
        Kind.STENZEK -> chosen?.let { readStenzek(it) }
        Kind.PPSSPP -> (chosen ?: ppssppControls(pkg))?.let { readPpsspp(it) }
        Kind.M64 -> chosen?.let { readM64(pkg, it) }
        Kind.FLYCAST -> (chosen ?: flycastMapping(pkg))?.let { readFlycast(it) }
        Kind.THREAD3D -> (chosen ?: defaultPath(pkg))?.let { readThread3d(it) }
        null -> null
    }

    /**
     * Thread3D (from the Cocoon team, 16.12.): settings.txt in its Android/data folder, "pad_save=button_select&button_r1"
     * (older: "select+r"),
     * "pad_ff=select+zr", "none" when unset; ff_button: one button for fast forward on its own.
     */
    private val t3Keys = linkedMapOf(
        Hotkeys.Act.SAVE to "pad_save",
        Hotkeys.Act.LOAD to "pad_load",
        Hotkeys.Act.FAST to "pad_ff",
        Hotkeys.Act.MENU to "pad_menu",
    )

    private fun t3Button(name: String): Int? = when (name.trim().lowercase().removePrefix("button_")) {
        "select" -> KeyEvent.KEYCODE_BUTTON_SELECT; "start" -> KeyEvent.KEYCODE_BUTTON_START
        "a" -> KeyEvent.KEYCODE_BUTTON_A; "b" -> KeyEvent.KEYCODE_BUTTON_B; "x" -> KeyEvent.KEYCODE_BUTTON_X; "y" -> KeyEvent.KEYCODE_BUTTON_Y
        "l", "l1" -> KeyEvent.KEYCODE_BUTTON_L1; "r", "r1" -> KeyEvent.KEYCODE_BUTTON_R1
        "zl", "l2" -> KeyEvent.KEYCODE_BUTTON_L2; "zr", "r2" -> KeyEvent.KEYCODE_BUTTON_R2
        "l3", "thumbl" -> KeyEvent.KEYCODE_BUTTON_THUMBL; "r3", "thumbr" -> KeyEvent.KEYCODE_BUTTON_THUMBR
        "up" -> KeyEvent.KEYCODE_DPAD_UP; "down" -> KeyEvent.KEYCODE_DPAD_DOWN; "left" -> KeyEvent.KEYCODE_DPAD_LEFT; "right" -> KeyEvent.KEYCODE_DPAD_RIGHT
        "home", "mode" -> KeyEvent.KEYCODE_BUTTON_MODE
        else -> null
    }

    private fun t3Combo(v: String?): IntArray? {
        if (v == null || v.isBlank() || v == "none") return null
        // older versions "select+zr", newer "button_select&button_r2"
        val keys = v.split('+', '&').map { t3Button(it) ?: return null }
        return keys.toIntArray().takeIf { it.isNotEmpty() }
    }

    private fun readThread3d(file: String): Map<Hotkeys.Act, IntArray>? {
        val v = keyValues(lines(file, "^(pad_(save|load|ff|menu)|ff_button)=") ?: return null)
        val m = HashMap<Hotkeys.Act, IntArray>()
        t3Keys.forEach { (act, key) -> t3Combo(v[key])?.let { m[act] = it } }
        // fast forward on a button of its own when no combination is set
        if (Hotkeys.Act.FAST !in m) t3Combo(v["ff_button"])?.let { m[Hotkeys.Act.FAST] = it }
        return m
    }

    /** The settings lines matching [pattern], joined into one line (the firmware's root returns the first line only). */
    private fun lines(file: String, pattern: String): List<String>? {
        val out = Root.execLong("[ -r ${q(file)} ] && { grep -E '$pattern' ${q(file)} | tr '\\n' '\\t'; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        return out.substringBefore("@@OK@@").split('\t', '\n').filter { it.isNotBlank() }
    }

    private fun keyValues(l: List<String>): Map<String, String> = l.mapNotNull { line ->
        val i = line.indexOf('=')
        if (i > 0) line.substring(0, i).trim() to line.substring(i + 1).trim() else null
    }.toMap()

    private fun readRetroArch(file: String): Map<Hotkeys.Act, IntArray>? {
        val names = (raKeys.values.flatten() + "input_enable_hotkey_btn" + "input_menu_toggle_gamepad_combo").joinToString("|")
        val v = keyValues(lines(file, "^($names) *=") ?: return null)
        val hot = raButton(v["input_enable_hotkey_btn"])
        val m = HashMap<Hotkeys.Act, IntArray>()
        raKeys.forEach { (act, keys) ->
            val b = keys.firstNotNullOfOrNull { raButton(v[it]) } ?: return@forEach
            m[act] = if (hot != null && hot != b) intArrayOf(hot, b) else intArrayOf(b)
        }
        if (Hotkeys.Act.MENU !in m) raMenuCombo(v["input_menu_toggle_gamepad_combo"])?.let { m[Hotkeys.Act.MENU] = it }
        return m
    }

    /** Azahar: "hotkey_close = engine:gamepad,code:108"; "hotkey_enable" is the button held with the others. */
    private val azKeys = linkedMapOf(
        Hotkeys.Act.EXIT to listOf("hotkey_close"),
        Hotkeys.Act.PAUSE to listOf("hotkey_pause_resume"),
        Hotkeys.Act.SAVE to listOf("hotkey_quicksave"),
        Hotkeys.Act.LOAD to listOf("hotkey_quickload"),
        Hotkeys.Act.FAST to listOf("hotkey_turbo_toggle", "hotkey_turbo_hold"),
        Hotkeys.Act.SWAP to listOf("hotkey_swap"),
        Hotkeys.Act.LAYOUT to listOf("hotkey_cycle_layout"),
    )

    private fun azButton(v: String?): Int? {
        val p = v?.split(',')?.associate { it.substringBefore(':').trim() to it.substringAfter(':', "").trim() } ?: return null
        if (p["engine"] != "gamepad") return null
        return p["code"]?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun readAzahar(file: String): Map<Hotkeys.Act, IntArray>? {
        val v = keyValues(lines(file, "^hotkey_") ?: return null)
        val hot = azButton(v["hotkey_enable"])
        val m = HashMap<Hotkeys.Act, IntArray>()
        azKeys.forEach { (act, keys) ->
            val b = keys.firstNotNullOfOrNull { azButton(v[it]) } ?: return@forEach
            m[act] = if (hot != null && hot != b) intArrayOf(hot, b) else intArrayOf(b)
        }
        return m
    }

    /** melonDS / WatermelonDS: which of its inputs stands for which of Hugminn's actions. */
    private val melonKeys = linkedMapOf(
        Hotkeys.Act.MENU to listOf("PAUSE"),
        Hotkeys.Act.EXIT to listOf("EXIT_GAME"),
        Hotkeys.Act.SAVE to listOf("QUICK_SAVE"),
        Hotkeys.Act.LOAD to listOf("QUICK_LOAD"),
        Hotkeys.Act.FAST to listOf("FAST_FORWARD", "HOLD_FAST_FORWARD"),
        Hotkeys.Act.REWIND to listOf("REWIND"),
        Hotkeys.Act.RESET to listOf("RESET"),
        Hotkeys.Act.SWAP to listOf("SWAP_SCREENS"),
        Hotkeys.Act.LAYOUT to listOf("CYCLE_LAYOUT"),
    )

    /** Dolphin (newer development builds have Android hotkeys): Hotkeys.ini, "Group/Name = `Select` & `Button X`". */
    private val dolKeys = linkedMapOf(
        Hotkeys.Act.MENU to listOf("General/Emulation Menu"),
        Hotkeys.Act.SAVE to listOf("Save State/Save to Selected Slot"),
        Hotkeys.Act.LOAD to listOf("Load State/Load from Selected Slot"),
        Hotkeys.Act.SLOT to listOf("Other State Hotkeys/Increase Selected State Slot"),
        Hotkeys.Act.SLOT_PREV to listOf("Other State Hotkeys/Decrease Selected State Slot"),
        Hotkeys.Act.FAST to listOf("Emulation Speed/Disable Emulation Speed Limit"),
        Hotkeys.Act.SPEED_UP to listOf("Emulation Speed/Increase Emulation Speed"),
        Hotkeys.Act.SPEED_DOWN to listOf("Emulation Speed/Decrease Emulation Speed"),
    )

    /** Dolphin's names for the Android buttons. */
    private val dolNames = mapOf(
        "Button A" to KeyEvent.KEYCODE_BUTTON_A, "Button B" to KeyEvent.KEYCODE_BUTTON_B, "Button C" to KeyEvent.KEYCODE_BUTTON_C,
        "Button X" to KeyEvent.KEYCODE_BUTTON_X, "Button Y" to KeyEvent.KEYCODE_BUTTON_Y, "Button Z" to KeyEvent.KEYCODE_BUTTON_Z,
        "Button L1" to KeyEvent.KEYCODE_BUTTON_L1, "Button R1" to KeyEvent.KEYCODE_BUTTON_R1,
        "Button L2" to KeyEvent.KEYCODE_BUTTON_L2, "Button R2" to KeyEvent.KEYCODE_BUTTON_R2,
        "Button L3" to KeyEvent.KEYCODE_BUTTON_THUMBL, "Button R3" to KeyEvent.KEYCODE_BUTTON_THUMBR,
        "Start" to KeyEvent.KEYCODE_BUTTON_START, "Select" to KeyEvent.KEYCODE_BUTTON_SELECT, "Mode" to KeyEvent.KEYCODE_BUTTON_MODE,
        "Up" to KeyEvent.KEYCODE_DPAD_UP, "Down" to KeyEvent.KEYCODE_DPAD_DOWN,
        "Left" to KeyEvent.KEYCODE_DPAD_LEFT, "Right" to KeyEvent.KEYCODE_DPAD_RIGHT,
    )

    /** Dolphin's trigger and D-pad axes (Android axis numbers) as buttons. */
    private val dolAxes = mapOf(
        "Axis 22+" to KeyEvent.KEYCODE_BUTTON_R2, "Axis 18+" to KeyEvent.KEYCODE_BUTTON_R2,
        "Axis 23+" to KeyEvent.KEYCODE_BUTTON_L2, "Axis 17+" to KeyEvent.KEYCODE_BUTTON_L2,
        "Axis 15+" to KeyEvent.KEYCODE_DPAD_RIGHT, "Axis 15-" to KeyEvent.KEYCODE_DPAD_LEFT,
        "Axis 16+" to KeyEvent.KEYCODE_DPAD_DOWN, "Axis 16-" to KeyEvent.KEYCODE_DPAD_UP,
    )

    /**
     * One Dolphin expression: "@(Select+`Button Y`)" (hotkey form) or "`Select` & `Button Y`"; the first
     * alternative (before "|"), its buttons held together. "+" inside backticks belongs to the name.
     */
    private fun dolCombo(expr: String?): IntArray? {
        val e = expr?.trim()?.ifEmpty { null } ?: return null
        val tokens = ArrayList<String>()
        val cur = StringBuilder()
        var quoted = false
        for (c in e) {
            when {
                c == '`' -> quoted = !quoted
                !quoted && c == '|' -> break
                !quoted && (c == '+' || c == '&') -> { tokens += cur.toString(); cur.clear() }
                !quoted && (c == '@' || c == '(' || c == ')' || c == '!') -> Unit
                else -> cur.append(c)
            }
        }
        tokens += cur.toString()
        val keys = tokens.map { it.trim().substringAfterLast(':') }.filter { it.isNotEmpty() }
            .map { dolNames[it] ?: dolAxes[it] ?: return null }
        return keys.toIntArray().takeIf { it.isNotEmpty() }
    }

    private fun readDolphin(file: String): Map<Hotkeys.Act, IntArray>? {
        val names = dolKeys.values.flatten().joinToString("|")
        val v = keyValues(lines(file, "^($names) *=") ?: return null)
        val m = HashMap<Hotkeys.Act, IntArray>()
        dolKeys.forEach { (act, keys) -> keys.firstNotNullOfOrNull { dolCombo(v[it]) }?.let { m[act] = it } }
        return m
    }

    /** Turns an emulator's action name into one of Hugminn's (null = not one Hugminn shows). */
    fun actOfName(n0: String): Hotkeys.Act? {
        val n = n0.lowercase().replace(" ", "").replace("_", "").replace("-", "")
        return when {
            // slot choice first: "Select Previous Save State Slot" is no saving ("Save State and Select Next Slot" is)
            ("next" in n || "increase" in n || "cycle" in n) && "slot" in n && !n.startsWith("save") -> Hotkeys.Act.SLOT
            ("prev" in n || "decrease" in n) && "slot" in n -> Hotkeys.Act.SLOT_PREV
            "load" in n && ("state" in n || "quick" in n || "selected" in n) && "undo" !in n -> Hotkeys.Act.LOAD
            "save" in n && ("state" in n || "quick" in n || "selected" in n) && "undo" !in n -> Hotkeys.Act.SAVE
            "fastforward" in n || "turbo" in n || "framelimit" in n -> Hotkeys.Act.FAST
            "increase" in n && "speed" in n -> Hotkeys.Act.SPEED_UP
            "decrease" in n && "speed" in n -> Hotkeys.Act.SPEED_DOWN
            "slowdown" in n || "slowmotion" in n || "decreasespeed" in n -> Hotkeys.Act.SPEED_DOWN
            "speedup" in n || "increasespeed" in n -> Hotkeys.Act.SPEED_UP
            "osd" in n || "fps" in n -> Hotkeys.Act.FPS
            "rewind" in n -> Hotkeys.Act.REWIND
            "pausemenu" in n || n == "menu" || "openmenu" in n -> Hotkeys.Act.MENU
            "pause" in n -> Hotkeys.Act.PAUSE
            "reset" in n -> Hotkeys.Act.RESET
            "poweroff" in n || "exit" in n || "quit" in n || "close" in n -> Hotkeys.Act.EXIT
            "screenshot" in n -> null
            else -> null
        }
    }

    /** ARMSX1/2/3: shared preferences "pad.<action>.keycode" (+ ".mod", 0 = none). */
    private fun readArmsx(file: String): Map<Hotkeys.Act, IntArray>? {
        val l = lines(file, "name=.pad\\.[a-z0-9_]+\\.keycode") ?: return null
        val v = HashMap<String, Int>()
        l.forEach { line ->
            val n = Regex("name=\"pad\\.([a-z0-9_]+\\.keycode(\\.mod)?)\"").find(line)?.groupValues?.get(1) ?: return@forEach
            val num = Regex("value=\"(-?\\d+)\"").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
            v[n] = num
        }
        val m = HashMap<Hotkeys.Act, IntArray>()
        v.keys.filter { it.endsWith(".keycode") }.forEach { k ->
            val act = actOfName(k.removeSuffix(".keycode")) ?: return@forEach
            val key = v[k]?.takeIf { it > 0 } ?: return@forEach
            val mod = v["$k.mod"]?.takeIf { it > 0 && it != key }
            // "close game" (back to the list) beats "quit app" for Hugminn's "quit game"
            if (act in m && !(act == Hotkeys.Act.EXIT && "close" in k)) return@forEach
            m[act] = if (mod != null) intArrayOf(mod, key) else intArrayOf(key)
        }
        diag = "ARMSX: " + l.joinToString("\n")
        return m
    }

    /**
     * DuckStation / NetherSX2: shared preferences "Hotkeys/<Name>" as a set of binding strings; the
     * Android key codes inside them ("…Button96…", several joined with & or +) are taken.
     */
    private fun readStenzek(file: String): Map<Hotkeys.Act, IntArray>? {
        val out = Root.execLong("[ -r ${q(file)} ] && { grep -A6 'name=\"Hotkeys/' ${q(file)} | tr '\\n' '\\t'; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        val raw = out.substringBefore("@@OK@@")
        val m = HashMap<Hotkeys.Act, IntArray>()
        Regex("name=\"Hotkeys/([^\"]+)\"(.*?)</set>").findAll(raw.replace('\t', ' ')).forEach { g ->
            val act = actOfName(g.groupValues[1]) ?: return@forEach
            val value = Regex("<string>([^<]*)</string>").find(g.groupValues[2])?.groupValues?.get(1) ?: return@forEach
            // buttons, and the D-pad as its axes (15 = left/right, 16 = up/down); trigger axes go with their button
            val keys = Regex("(Button|[+-]Axis)(\\d+)").findAll(value).mapNotNull { m ->
                val num = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                when (m.groupValues[1]) {
                    "Button" -> num.takeIf { it > 0 }
                    "-Axis" -> when (num) { 15 -> KeyEvent.KEYCODE_DPAD_LEFT; 16 -> KeyEvent.KEYCODE_DPAD_UP; else -> null }
                    else -> when (num) { 15 -> KeyEvent.KEYCODE_DPAD_RIGHT; 16 -> KeyEvent.KEYCODE_DPAD_DOWN; else -> null }
                }
            }.distinct().toList()
            if (keys.isNotEmpty() && act !in m) m[act] = keys.toIntArray()
        }
        diag = "Hotkeys: " + raw.replace('\t', '\n').take(3000)
        Glyphs.note("kürzel: $file – Hotkeys: " + Regex("name=\"Hotkeys/([^\"]+)\"(.*?)</set>").findAll(raw.replace('\t', ' '))
            .joinToString(" | ") { g -> g.groupValues[1] + " = " + Regex("<string>([^<]*)</string>").findAll(g.groupValues[2]).joinToString(" / ") { it.groupValues[1].replace(Regex("[^/]*\\[\\d+\\]/"), "") } })
        return m
    }

    /** PPSSPP's controls.ini (chosen, or found through memstick_dir.txt). Blocking (root). */
    fun controlsPath(ctx: Context, pkg: String): String? = prefs(ctx).getString("path_$pkg", null) ?: ppssppControls(pkg)

    /** PPSSPP: the memory stick folder from memstick_dir.txt, then PSP/SYSTEM/controls.ini there. */
    private fun ppssppControls(pkg: String): String? {
        val dir = Root.exec("cat /data/data/$pkg/files/memstick_dir.txt 2>/dev/null")?.trim()?.ifEmpty { null }
            ?.let { GameTitle.pathOfIntent(it) } ?: "/storage/emulated/0"
        return dir.trimEnd('/') + "/PSP/SYSTEM/controls.ini"
    }

    /** PPSSPP's names in controls.ini ([ControlMapping], "Save State = 10-103:10-109,1-131"). */
    private val ppKeys = linkedMapOf(
        Hotkeys.Act.PAUSE to listOf("Pause"),
        Hotkeys.Act.EXIT to listOf("Exit App"),
        Hotkeys.Act.SAVE to listOf("Save State"),
        Hotkeys.Act.LOAD to listOf("Load State"),
        Hotkeys.Act.SLOT to listOf("Next Slot"),
        Hotkeys.Act.SLOT_PREV to listOf("Previous Slot"),
        Hotkeys.Act.FAST to listOf("Fast-forward", "SpeedToggle"),
        Hotkeys.Act.REWIND to listOf("Rewind"),
        Hotkeys.Act.RESET to listOf("Reset"),
    )

    /** One PPSSPP mapping: the first alternative ("," separates), keys joined by ":" as "device-keycode". */
    private fun ppCombo(v: String?): IntArray? {
        val first = v?.split(',')?.firstOrNull()?.trim()?.ifEmpty { null } ?: return null
        val keys = first.split(':').map { part ->
            val code = part.substringAfter('-', "").toIntOrNull() ?: return null
            if (code < 4000) code else {
                // axes: 4000 + axis * 2 (+1 for the negative direction)
                val a = (code - 4000) / 2; val neg = (code - 4000) % 2 == 1
                when (a) {
                    17, 23 -> KeyEvent.KEYCODE_BUTTON_L2; 18, 22 -> KeyEvent.KEYCODE_BUTTON_R2
                    15 -> if (neg) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                    16 -> if (neg) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
                    else -> return null
                }
            }
        }
        return keys.toIntArray().takeIf { it.isNotEmpty() }
    }

    private fun readPpsspp(file: String): Map<Hotkeys.Act, IntArray>? {
        val names = ppKeys.values.flatten().joinToString("|")
        val l = lines(file, "^($names) *=") ?: return null
        val v = keyValues(l)
        val m = HashMap<Hotkeys.Act, IntArray>()
        ppKeys.forEach { (act, keys) -> keys.firstNotNullOfOrNull { ppCombo(v[it]) }?.let { m[act] = it } }
        diag = "PPSSPP $file: " + l.joinToString("\n")
        return m
    }

    /**
     * M64Plus AE: controller profiles ([Name] … map=command:input,…); one button per function. The
     * functions follow the 20 N64 controls: 20 next slot, 21 save, 22 load, 23 reset, 24 stop, 25 pause,
     * 26 fast forward, 28/29 speed up/down, 32 menu, 35 previous slot. Inputs: key codes, axes negative.
     */
    private val m64Funcs = mapOf(
        20 to Hotkeys.Act.SLOT, 21 to Hotkeys.Act.SAVE, 22 to Hotkeys.Act.LOAD, 23 to Hotkeys.Act.RESET,
        24 to Hotkeys.Act.EXIT, 25 to Hotkeys.Act.PAUSE, 26 to Hotkeys.Act.FAST, 28 to Hotkeys.Act.SPEED_UP,
        29 to Hotkeys.Act.SPEED_DOWN, 32 to Hotkeys.Act.MENU, 35 to Hotkeys.Act.SLOT_PREV,
    )

    private fun m64Input(code: Int): Int? = if (code > 0) code else {
        val axis = (-code - 1) / 2; val pos = (-code) % 2 == 1
        when (axis) {
            17, 23 -> KeyEvent.KEYCODE_BUTTON_L2; 18, 22 -> KeyEvent.KEYCODE_BUTTON_R2
            15 -> if (pos) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            16 -> if (pos) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            else -> null
        }
    }

    private fun readM64(pkg: String, file: String): Map<Hotkeys.Act, IntArray>? {
        val out = Root.execLong("[ -r ${q(file)} ] && { tr '\\n' '\\t' < ${q(file)}; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        // the profile chosen for player 1
        val chosen = Root.exec("grep -o 'name=\"controllerProfile1\">[^<]*' /data/data/$pkg/shared_prefs/${pkg}_preferences.xml")
            ?.substringAfter('>', "")?.trim()?.ifEmpty { null }
        val sections = LinkedHashMap<String, String>()
        var cur = ""
        out.substringBefore("@@OK@@").split('\t').forEach { line ->
            val l = line.trim()
            if (l.startsWith("[") && l.endsWith("]")) cur = l.substring(1, l.length - 1)
            else if (l.startsWith("map=")) sections[cur] = l.removePrefix("map=")
        }
        fun funcs(map: String): Map<Hotkeys.Act, IntArray> {
            val m = HashMap<Hotkeys.Act, IntArray>()
            map.split(',').forEach { p ->
                val cmd = p.substringBefore(':').trim().toIntOrNull() ?: return@forEach
                val input = p.substringAfter(':', "").trim().toIntOrNull() ?: return@forEach
                val act = m64Funcs[cmd] ?: return@forEach
                m64Input(input)?.let { if (act !in m) m[act] = intArrayOf(it) }
            }
            return m
        }
        // the chosen profile; else (a built-in one) the profile with the most functions
        val m = chosen?.let { sections[it] }?.let { funcs(it) } ?: sections.values.map { funcs(it) }.maxByOrNull { it.size } ?: emptyMap()
        diag = "M64Plus AE: Profil=$chosen · ${sections.keys} · " + sections[chosen ?: ""].orEmpty().take(600)
        return m
    }

    private fun readMelon(file: String): Map<Hotkeys.Act, IntArray>? {
        val out = Root.execLong("[ -r ${q(file)} ] && { tr -d '\\n' < ${q(file)}; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        val list = runCatching { org.json.JSONObject(out.substringBefore("@@OK@@")).getJSONArray("inputMapper") }.getOrNull() ?: return null
        val byInput = HashMap<String, IntArray>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            fun combo(a: org.json.JSONObject?): IntArray? {
                a ?: return null
                val t = a.optString("type")
                if (t != "key" && t != "chord") return null
                val k = a.optInt("keyCode", -1).takeIf { it > 0 } ?: return null
                val mod = if (a.has("modifierKeyCode")) a.optInt("modifierKeyCode", -1).takeIf { it > 0 } else null
                return if (mod != null) intArrayOf(mod, k) else intArrayOf(k)
            }
            val c = combo(o.optJSONObject("assignment")) ?: combo(o.optJSONObject("altAssignment")) ?: continue
            byInput[o.optString("input")] = c
        }
        val m = HashMap<Hotkeys.Act, IntArray>()
        melonKeys.forEach { (act, names) -> names.firstNotNullOfOrNull { byInput[it] }?.let { m[act] = it } }
        return m
    }

    /** Takes the shortcuts over; the number found, or -1 when the file could not be read. */
    /**
     * An emulator Hugminn can't read yet: look through its folders (or the chosen file) for lines about
     * shortcuts and keep them for the feedback report – so the next version can read them. Reads only.
     */
    fun scan(ctx: Context, pkg: String) {
        val pat = "hotkey|shortcut|save.?state|load.?state|quick.?save|quick.?load|fast.?forward|turbo|rewind|speed|combo|^map=|^\\[|bind"
        val chosen = prefs(ctx).getString("path_$pkg", null)
        val cmd = if (chosen != null) "grep -n -i -E '$pat' ${q(chosen)} | head -80 | cut -c1-220 | tr '\\n' '\\t'"
        else "for d in /data/data/$pkg /storage/emulated/0/Android/data/$pkg; do " +
            "grep -rIl -i -E '$pat' \"\$d\" 2>/dev/null | grep -v -E '/(cache|code_cache|lib|app_webview|shader[s]?|texture[s]?|graphicPacks|boxart|logs?)/' | head -12 | " +
            "while IFS= read -r f; do printf '== %s\\t' \"\$f\"; grep -i -E '$pat' \"\$f\" | head -25 | cut -c1-220 | tr '\\n' '\\t'; done; done"
        val out = Root.execLong(cmd) ?: "-"
        diag = "$pkg · noch nicht unterstützt · ${chosen ?: "Ordner durchsucht"}\n" + out.replace('\t', '\n')
        remember()
    }

    /** What the last import saw (for the feedback report). */
    @Volatile var diag = ""

    /** The last takeovers and searches, for the feedback report (newest last). */
    private val history = java.util.concurrent.ConcurrentLinkedDeque<String>()

    private fun remember() {
        if (diag.isEmpty()) return
        history.addLast(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()) + " " + diag.take(2500))
        while (history.size > 14) history.pollFirst()
    }

    fun report(): String = history.joinToString("\n\n")

    /**
     * Emulators whose shortcuts change often while one sets them up (Thread3D): read anew at a start when the
     * file changed since the last reading – Hugminn then never works with old ones. Blocking (root).
     */
    fun importIfChanged(ctx: Context, pkg: String) {
        if (kindOf(pkg) != Kind.THREAD3D) return
        val f = fileOf(ctx, pkg) ?: return
        val m = Root.exec("stat -c %Y ${q(f)} 2>/dev/null")?.trim()?.toLongOrNull() ?: return
        if (prefs(ctx).getLong("mtime_$pkg", 0L) == m) return
        val n = runCatching { import(ctx, pkg) }.getOrDefault(-1)
        if (n >= 0) prefs(ctx).edit().putLong("mtime_$pkg", m).apply()
        Glyphs.note("kürzel: $pkg – Datei geändert, neu übernommen ($n)")
    }

    fun import(ctx: Context, pkg: String): Int {
        diag = ""
        // M64Plus AE with Hugminn's layer: its profile holds hidden keys now – the shortcuts are Hugminn's own
        if (M64Layer.active(ctx, pkg)) return Hotkeys.list(ctx, pkg).size
        val file = path(ctx, pkg)
        val m = read(ctx, pkg)
        // nothing found: keep a look at the file for the report (names, folder)
        if (m.isNullOrEmpty() && file != null) diag = "$pkg · $file · " + m?.size + "\n" + (Root.execLong(
            "grep -i -E 'menu|slot|speed|state|device|\\[' ${q(file)} | head -40 | tr '\\n' '\\t'; printf ' ## '; ls -la ${q(file.substringBeforeLast('/'))} | tr '\\n' '\\t'") ?: "-")
            .replace('\t', '\n')
        else diag = "$pkg · $file · ${m?.size}\n" + (m?.entries?.joinToString(" · ") { (a, k) -> "$a=" + Hotkeys.text(k) } ?: "") + "\n" +
            // the lines themselves, so Hugminn can write its own shortcuts in the same form later
            (file?.let { Root.execLong("grep -i -E '^(hotkey|\\[)' ${q(it)} | head -40 | tr '\\n' '\\t'") }?.replace('\t', '\n') ?: "") + "\n" + diag.take(3000)
        remember()
        m ?: return -1
        // nothing found: leave Hugminn's shortcuts as they are
        if (m.isEmpty()) return 0
        Hotkeys.setAll(ctx, pkg, m)
        return m.size
    }

    /**
     * Once after setting up: every installed, supported emulator whose shortcuts were never changed in
     * Hugminn takes them from its own settings.
     */
    fun autoImport(ctx: Context) {
        if (prefs(ctx).getBoolean("autoDone2", false) || !Root.available()) return
        runCatching { detect(ctx) }
    }

    /** What [detect] found. */
    class Found(val emulators: List<String>, val frontends: List<String>, val read: List<String>,
                val notFound: List<String>, val unsupported: List<String>)

    /** A settings file that can lie anywhere (own folder on the SD card …): its name, a word inside, the end of its path. */
    private class Look(val name: String, val marker: String, val tail: String)

    private fun lookFor(pkg: String): Look? = when (kindOf(pkg)) {
        Kind.RETROARCH -> Look("retroarch.cfg", "input_enable_hotkey", "/retroarch.cfg")
        Kind.DOLPHIN -> Look("Hotkeys.ini", "Emulation Speed", "/Config/Hotkeys.ini")
        Kind.PPSSPP -> Look("controls.ini", "ControlMapping", "/PSP/SYSTEM/controls.ini")
        Kind.AZAHAR -> Look("config.ini", "hotkey_close", "/config/config.ini")
        else -> null
    }

    /**
     * Searches internal storage and SD cards for the emulator's settings file (by name, path and a word
     * inside it). Blocking (root, a few seconds).
     */
    fun search(pkg: String): String? {
        val l = lookFor(pkg) ?: return null
        val out = Root.execLong("find /storage/emulated/0 /storage/*-* -maxdepth 7 -type f -name ${q(l.name)} 2>/dev/null | " +
            "grep -F ${q(l.tail)} | while IFS= read -r f; do grep -q -F ${q(l.marker)} \"\$f\" && printf '%s\\t' \"\$f\"; done; echo @@OK@@", 40_000) ?: return null
        return out.substringBefore("@@OK@@").split('\t').map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

    /**
     * Looks at what is installed: emulators and game frontends, and takes the shortcuts over from every
     * emulator Hugminn can read (also ones changed in Hugminn before – it's asked for). Blocking (root).
     */
    fun detect(ctx: Context): Found {
        val pkgs = ctx.packageManager.getInstalledPackages(0).map { it.packageName }
        val emus = pkgs.filter { Apps.typeOf(it) != AppType.APP }.sortedBy { Apps.label(ctx, it).lowercase() }
        val fronts = pkgs.filter { Apps.isFrontend(it) }.sortedBy { Apps.label(ctx, it).lowercase() }
        val read = ArrayList<String>()
        val notFound = ArrayList<String>()
        if (Root.available()) emus.filter { supported(it) }.forEach { e ->
            var n = runCatching { import(ctx, e) }.getOrDefault(-1)
            // file not where expected: look for it on internal storage and the SD cards
            if (n < 0) search(e)?.let { f -> setPath(ctx, e, f); n = runCatching { import(ctx, e) }.getOrDefault(-1) }
            if (n > 0) read += e else if (n < 0) notFound += e
        }
        prefs(ctx).edit().putBoolean("autoDone2", true).apply()
        // the chosen kind of signs in games (Hugminn's or the emulators' own)
        runCatching { EmuOsd.applyPolicy(ctx) }
        return Found(emus, fronts, read, notFound, emus.filter { !supported(it) })
    }

    /** One folder for the file picker: sub-folders (ending in /) first, then files. Blocking (root). */
    fun list(dir: String): List<String>? {
        val out = Root.execLong("cd ${q(dir)} 2>/dev/null && { ls -1pA | tr '\\n' '\\t'; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        val all = out.substringBefore("@@OK@@").split('\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        return all.filter { it.endsWith("/") }.sortedBy { it.lowercase() } + all.filter { !it.endsWith("/") }.sortedBy { it.lowercase() }
    }
}
