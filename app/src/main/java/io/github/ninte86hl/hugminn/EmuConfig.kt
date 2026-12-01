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

    private enum class Kind { RETROARCH, AZAHAR, MELON, DOLPHIN }

    private fun kindOf(pkg: String) = when {
        pkg.startsWith("com.retroarch") -> Kind.RETROARCH
        pkg.startsWith("org.azahar_emu") -> Kind.AZAHAR
        pkg.startsWith("me.magnum.melond") -> Kind.MELON
        pkg.startsWith("org.dolphinemu") -> Kind.DOLPHIN
        else -> null
    }

    fun supported(pkg: String) = kindOf(pkg) != null

    /** Which of Hugminn's actions the emulator has a shortcut for at all; null = not known (show all). */
    fun acts(pkg: String): Set<Hotkeys.Act>? = when (kindOf(pkg)) {
        Kind.RETROARCH -> raKeys.keys + Hotkeys.Act.RESET
        Kind.AZAHAR -> azKeys.keys
        Kind.MELON -> melonKeys.keys
        Kind.DOLPHIN -> dolKeys.keys
        null -> null
    }

    /** Where the emulator usually keeps its settings (Azahar: in the folder chosen there, found on reading). */
    fun defaultPath(pkg: String): String? = when (kindOf(pkg)) {
        Kind.RETROARCH -> "/storage/emulated/0/Android/data/$pkg/files/retroarch.cfg"
        Kind.MELON -> "/data/data/$pkg/files/controller_config.json"
        Kind.DOLPHIN -> "/storage/emulated/0/Android/data/$pkg/files/Config/Hotkeys.ini"
        else -> null
    }

    /** Azahar's user folder (often on the SD card), from its own preferences. Blocking (root). */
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
        null -> null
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
        val pat = "hotkey|shortcut|save.?state|load.?state|quick.?save|quick.?load|fast.?forward|turbo|rewind|speed|combo"
        val chosen = prefs(ctx).getString("path_$pkg", null)
        val cmd = if (chosen != null) "grep -n -i -E '$pat' ${q(chosen)} | head -80 | cut -c1-220 | tr '\\n' '\\t'"
        else "for d in /data/data/$pkg /storage/emulated/0/Android/data/$pkg; do " +
            "for f in \$(grep -rIl -i -E '$pat' \"\$d\" 2>/dev/null | grep -v -E '/(cache|code_cache|lib|app_webview|shader[s]?|texture[s]?)/' | head -12); do " +
            "printf '== %s\\t' \"\$f\"; grep -i -E '$pat' \"\$f\" | head -25 | cut -c1-220 | tr '\\n' '\\t'; done; done"
        val out = Root.execLong(cmd) ?: "-"
        diag = "$pkg · noch nicht unterstützt · ${chosen ?: "Ordner durchsucht"}\n" + out.replace('\t', '\n')
    }

    /** What the last import saw (for the feedback report). */
    @Volatile var diag = ""

    fun import(ctx: Context, pkg: String): Int {
        val file = path(ctx, pkg)
        val m = read(ctx, pkg)
        // nothing found: keep a look at the file for the report (names, folder)
        if (m.isNullOrEmpty() && file != null) diag = "$pkg · $file · " + m?.size + "\n" + (Root.execLong(
            "grep -i -E 'menu|slot|speed|state|device|\\[' ${q(file)} | head -40 | tr '\\n' '\\t'; printf ' ## '; ls -la ${q(file.substringBeforeLast('/'))} | tr '\\n' '\\t'") ?: "-")
            .replace('\t', '\n')
        else diag = "$pkg · $file · ${m?.size}"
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
        val p = prefs(ctx)
        if (p.getBoolean("autoDone2", false) || !Root.available()) return
        val pm = ctx.packageManager
        pm.getInstalledPackages(0).map { it.packageName }.filter { supported(it) }.forEach { pkg ->
            if (Hotkeys.mode(ctx, pkg) != Hotkeys.Mode.COMMON) return@forEach
            runCatching { import(ctx, pkg) }
        }
        p.edit().putBoolean("autoDone2", true).apply()
    }

    /** What [detect] found. */
    class Found(val emulators: List<String>, val frontends: List<String>, val read: List<String>)

    /**
     * Looks at what is installed: emulators and game frontends, and takes the shortcuts over from every
     * emulator Hugminn can read (also ones changed in Hugminn before – it's asked for). Blocking (root).
     */
    fun detect(ctx: Context): Found {
        val pkgs = ctx.packageManager.getInstalledPackages(0).map { it.packageName }
        val emus = pkgs.filter { Apps.typeOf(it) != AppType.APP }.sortedBy { Apps.label(ctx, it).lowercase() }
        val fronts = pkgs.filter { Apps.isFrontend(it) }.sortedBy { Apps.label(ctx, it).lowercase() }
        val read = if (!Root.available()) emptyList() else emus.filter { supported(it) && runCatching { import(ctx, it) }.getOrDefault(-1) > 0 }
        prefs(ctx).edit().putBoolean("autoDone2", true).apply()
        return Found(emus, fronts, read)
    }

    /** One folder for the file picker: sub-folders (ending in /) first, then files. Blocking (root). */
    fun list(dir: String): List<String>? {
        val out = Root.execLong("cd ${q(dir)} 2>/dev/null && { ls -1pA | tr '\\n' '\\t'; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        val all = out.substringBefore("@@OK@@").split('\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        return all.filter { it.endsWith("/") }.sortedBy { it.lowercase() } + all.filter { !it.endsWith("/") }.sortedBy { it.lowercase() }
    }
}
