package io.github.ninte86hl.hugminn

import android.content.Context
import android.view.KeyEvent
import org.json.JSONObject

/**
 * "Hugminn on": Hugminn's own shortcuts written into the emulators' settings, so every emulator reacts
 * to the same Select combinations (and none of its old ones gets in the way). The lines it replaces are
 * kept and put back when Hugminn is switched off. Only the names of the settings are taken from the
 * emulators, no code. Running emulators are left alone (they write their settings back when closed).
 */
object EmuShortcuts {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("emuconfig", Context.MODE_PRIVATE)

    /** The buttons as printed (on the Classic Start and Select send each other's codes). */
    private val sel get() = if (Device.startSelectSwapped) KeyEvent.KEYCODE_BUTTON_START else KeyEvent.KEYCODE_BUTTON_SELECT
    private val start get() = if (Device.startSelectSwapped) KeyEvent.KEYCODE_BUTTON_SELECT else KeyEvent.KEYCODE_BUTTON_START
    private val north get() = if (Glyphs.nintendoLayout()) KeyEvent.KEYCODE_BUTTON_X else KeyEvent.KEYCODE_BUTTON_Y
    private val west get() = if (Glyphs.nintendoLayout()) KeyEvent.KEYCODE_BUTTON_Y else KeyEvent.KEYCODE_BUTTON_X

    /** Hugminn's standard: Select + a button for everything. */
    fun standard(): Map<Hotkeys.Act, IntArray> = mapOf(
        Hotkeys.Act.MENU to intArrayOf(sel, north),
        Hotkeys.Act.EXIT to intArrayOf(sel, start),
        Hotkeys.Act.SAVE to intArrayOf(sel, KeyEvent.KEYCODE_BUTTON_R1),
        Hotkeys.Act.LOAD to intArrayOf(sel, KeyEvent.KEYCODE_BUTTON_L1),
        Hotkeys.Act.SLOT to intArrayOf(sel, KeyEvent.KEYCODE_DPAD_RIGHT),
        Hotkeys.Act.SLOT_PREV to intArrayOf(sel, KeyEvent.KEYCODE_DPAD_LEFT),
        Hotkeys.Act.FAST to intArrayOf(sel, KeyEvent.KEYCODE_BUTTON_R2),
        Hotkeys.Act.REWIND to intArrayOf(sel, KeyEvent.KEYCODE_BUTTON_L2),
        Hotkeys.Act.SPEED_UP to intArrayOf(sel, KeyEvent.KEYCODE_DPAD_UP),
        Hotkeys.Act.SPEED_DOWN to intArrayOf(sel, KeyEvent.KEYCODE_DPAD_DOWN),
        Hotkeys.Act.PAUSE to intArrayOf(sel, KeyEvent.KEYCODE_BUTTON_A),
        Hotkeys.Act.RESET to intArrayOf(sel, KeyEvent.KEYCODE_BUTTON_B),
        Hotkeys.Act.FPS to intArrayOf(sel, west),
    )

    fun supported(pkg: String) = pkg.startsWith("com.retroarch") || pkg.startsWith("org.dolphinemu") || pkg.startsWith("org.azahar_emu")

    /** Whether Hugminn's shortcuts are in this emulator's settings now. */
    fun written(ctx: Context, pkg: String) = prefs(ctx).contains("keysOrig_$pkg")

    // ---- RetroArch (retroarch.cfg; a button is its key code, the D-pad "h0up" …) ----

    private val raNames = mapOf(
        Hotkeys.Act.MENU to "input_menu_toggle_btn", Hotkeys.Act.EXIT to "input_exit_emulator_btn",
        Hotkeys.Act.SAVE to "input_save_state_btn", Hotkeys.Act.LOAD to "input_load_state_btn",
        Hotkeys.Act.SLOT to "input_state_slot_increase_btn", Hotkeys.Act.SLOT_PREV to "input_state_slot_decrease_btn",
        Hotkeys.Act.FAST to "input_toggle_fast_forward_btn", Hotkeys.Act.REWIND to "input_rewind_btn",
        Hotkeys.Act.PAUSE to "input_pause_toggle_btn", Hotkeys.Act.RESET to "input_reset_btn",
    )

    private fun raValue(code: Int) = when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> "h0up"
        KeyEvent.KEYCODE_DPAD_DOWN -> "h0down"
        KeyEvent.KEYCODE_DPAD_LEFT -> "h0left"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "h0right"
        else -> code.toString()
    }

    /** Setting → new value. Speed keys are free (RetroArch has none), the FPS is Hugminn's own display. */
    private fun raLines(): Map<String, String> {
        val s = standard()
        val m = LinkedHashMap<String, String>()
        m["input_enable_hotkey_btn"] = "\"${raValue(sel)}\""
        raNames.forEach { (act, key) -> m[key] = "\"${raValue(s.getValue(act)[1])}\"" }
        m["input_hold_fast_forward_btn"] = "\"nul\""
        m["input_fps_toggle_btn"] = "\"nul\""
        m["input_slowmotion_btn"] = "\"nul\""
        // in-game saves to the card every 5 s (Hugminn closes RetroArch behind the home screen)
        m["autosave_interval"] = "\"5\""
        return m
    }

    // ---- Dolphin (Config/Hotkeys.ini, "@(Select+`Button R1`)") ----

    private val dolNames = mapOf(
        Hotkeys.Act.MENU to "General/Emulation Menu",
        Hotkeys.Act.SAVE to "Save State/Save to Selected Slot",
        Hotkeys.Act.LOAD to "Load State/Load from Selected Slot",
        Hotkeys.Act.SLOT to "Other State Hotkeys/Increase Selected State Slot",
        Hotkeys.Act.SLOT_PREV to "Other State Hotkeys/Decrease Selected State Slot",
        Hotkeys.Act.FAST to "Emulation Speed/Disable Emulation Speed Limit",
        Hotkeys.Act.SPEED_UP to "Emulation Speed/Increase Emulation Speed",
        Hotkeys.Act.SPEED_DOWN to "Emulation Speed/Decrease Emulation Speed",
    )

    /** Dolphin's name for a button; triggers and D-pad as axes when the file already uses those. */
    private fun dolName(code: Int, axes: Boolean): String = when (code) {
        KeyEvent.KEYCODE_BUTTON_A -> "Button A"; KeyEvent.KEYCODE_BUTTON_B -> "Button B"
        KeyEvent.KEYCODE_BUTTON_X -> "Button X"; KeyEvent.KEYCODE_BUTTON_Y -> "Button Y"
        KeyEvent.KEYCODE_BUTTON_L1 -> "Button L1"; KeyEvent.KEYCODE_BUTTON_R1 -> "Button R1"
        KeyEvent.KEYCODE_BUTTON_L2 -> if (axes) "Axis 23+" else "Button L2"
        KeyEvent.KEYCODE_BUTTON_R2 -> if (axes) "Axis 22+" else "Button R2"
        KeyEvent.KEYCODE_BUTTON_START -> "Start"; KeyEvent.KEYCODE_BUTTON_SELECT -> "Select"
        KeyEvent.KEYCODE_DPAD_UP -> if (axes) "Axis 16-" else "Up"
        KeyEvent.KEYCODE_DPAD_DOWN -> if (axes) "Axis 16+" else "Down"
        KeyEvent.KEYCODE_DPAD_LEFT -> if (axes) "Axis 15-" else "Left"
        KeyEvent.KEYCODE_DPAD_RIGHT -> if (axes) "Axis 15+" else "Right"
        else -> "Button A"
    }

    private fun dolLines(text: String): Map<String, String> {
        val axes = text.contains("`Axis 2") || text.contains("`Axis 1")
        val s = standard()
        return dolNames.entries.associate { (act, key) ->
            val k = s.getValue(act)
            key to "@(${dolName(k[0], axes)}+`${dolName(k[1], axes)}`)"
        }
    }

    // ---- Azahar (config.ini, "hotkey_quicksave=engine:gamepad,code:103"; the form copied from its own lines) ----

    private val azNames = mapOf(
        Hotkeys.Act.EXIT to "hotkey_close", Hotkeys.Act.PAUSE to "hotkey_pause_resume",
        Hotkeys.Act.SAVE to "hotkey_quicksave", Hotkeys.Act.LOAD to "hotkey_quickload",
        Hotkeys.Act.FAST to "hotkey_turbo_toggle",
    )

    /** One button in the form the file already uses: an existing line's value with only the code changed. */
    private fun azValue(text: String, code: Int): String {
        val tpl = Regex("(?m)^hotkey_[a-z_]+\\s*=\\s*(.*engine:gamepad.*code:-?\\d+.*)$").find(text)?.groupValues?.get(1)?.trim()
        return tpl?.replace(Regex("code:-?\\d+"), "code:$code") ?: "engine:gamepad,code:$code"
    }

    private fun azLines(text: String): Map<String, String> {
        val s = standard()
        val m = LinkedHashMap<String, String>()
        m["hotkey_enable"] = azValue(text, sel)
        azNames.forEach { (act, key) -> m[key] = azValue(text, s.getValue(act)[1]) }
        return m
    }

    // ---- reading and writing a file ----

    private fun file(ctx: Context, pkg: String) = EmuConfig.fileOf(ctx, pkg)

    private fun readText(file: String): String? {
        val f = EmuConfig.q(file)
        val b64 = Root.execLong("[ -r $f ] && { base64 -w 0 $f; echo; echo @@OK@@; } | tr -d '\\n'") ?: return null
        if (!b64.contains("@@OK@@")) return null
        return runCatching { String(android.util.Base64.decode(b64.substringBefore("@@OK@@"), android.util.Base64.DEFAULT)) }.getOrNull()
    }

    private fun writeText(ctx: Context, file: String, text: String): Boolean {
        val f = EmuConfig.q(file)
        val tmp = java.io.File(ctx.cacheDir, "emu-keys.tmp")
        runCatching { tmp.writeText(text); tmp.setReadable(true, false) }.onFailure { return false }
        return Root.execLong("[ -e $f.hugminn-backup ] || cp -p $f $f.hugminn-backup; cat '${tmp.absolutePath}' > $f && echo OK")?.contains("OK") == true
    }

    private fun keyAt(lines: List<String>, key: String) = lines.indexOfFirst {
        val t = it.trim(); t.startsWith("$key ") || t.startsWith("$key=")
    }

    /**
     * Puts "key = value" for each entry, written the way the file writes it ("key=value" without spaces if
     * it does so); a new key goes after the last line of its kind ([near]: their common start). Returns the
     * replaced lines (null = the key wasn't there).
     */
    private fun put(lines: MutableList<String>, values: Map<String, String>, section: String?, near: String? = null): Map<String, String?> {
        val old = LinkedHashMap<String, String?>()
        val tight = near != null && lines.any { it.startsWith(near) && Regex("^[^ =]+=").containsMatchIn(it) }
        values.forEach { (key, v) ->
            val at = keyAt(lines, key)
            old[key] = if (at >= 0) lines[at] else null
            val line = if (tight) "$key=$v" else "$key = $v"
            // Qt's "key\default=true" next to it: not the default any more
            lines.indexOfFirst { it.startsWith("$key\\default") }.takeIf { it >= 0 }?.let { d ->
                old["$key\\default"] = lines[d]; lines[d] = if (tight) "$key\\default=false" else "$key\\default = false"
            }
            val last = near?.let { n -> lines.indexOfLast { it.startsWith(n) } } ?: -1
            if (at >= 0) lines[at] = line
            else if (last >= 0) lines.add(last + 1, line)
            else if (section != null) {
                val sec = lines.indexOfFirst { it.trim() == "[$section]" }
                if (sec >= 0) lines.add(sec + 1, line) else { lines += "[$section]"; lines += line }
            } else lines.add(lines.indexOfLast { it.isNotBlank() } + 1, line)
        }
        return old
    }

    /**
     * Hugminn's shortcuts in ([on]) or the emulator's own back. null = done, "running", or what went
     * wrong. Blocking (root).
     */
    fun set(ctx: Context, pkg: String, on: Boolean): String? {
        if (!supported(pkg) || !Root.available()) return t("Nicht möglich.", "Not possible.")
        if (on == written(ctx, pkg)) return null
        val file = file(ctx, pkg) ?: return t("Einstellungsdatei nicht gefunden.", "Settings file not found.")
        if (EmuOsd.running(pkg)) return "running"
        val text = readText(file) ?: return t("Datei nicht lesbar: ", "File not readable: ") + file
        val lines = text.split('\n').toMutableList()
        val kind = when { pkg.startsWith("org.dolphinemu") -> 1; pkg.startsWith("org.azahar_emu") -> 2; else -> 0 }
        val section = if (kind == 1) "Hotkeys" else null
        if (on) {
            val values = when (kind) { 1 -> dolLines(text); 2 -> azLines(text); else -> raLines() }
            val old = put(lines, values, section, near = if (kind == 2) "hotkey_" else null)
            if (!writeText(ctx, file, lines.joinToString("\n"))) return t("Datei konnte nicht geschrieben werden.", "Couldn't write the file.")
            val j = JSONObject(); old.forEach { (k, v) -> j.put(k, v ?: JSONObject.NULL) }
            prefs(ctx).edit().putString("keysOrig_$pkg", j.toString()).apply()
            val acts = when (kind) { 1 -> dolNames.keys; 2 -> azNames.keys; else -> raNames.keys } + Hotkeys.Act.FPS
            Hotkeys.setAll(ctx, pkg, standard().filterKeys { it in acts })
            Glyphs.note("kürzel: Hugminn → $pkg (${values.size} Zeilen)")
        } else {
            val j = runCatching { JSONObject(prefs(ctx).getString("keysOrig_$pkg", "{}")!!) }.getOrDefault(JSONObject())
            j.keys().forEach { key ->
                val at = keyAt(lines, key)
                val orig = if (j.isNull(key)) null else j.getString(key)
                when {
                    at >= 0 && orig != null -> lines[at] = orig
                    at >= 0 -> lines.removeAt(at)
                    orig != null -> lines.add(lines.indexOfLast { it.isNotBlank() } + 1, orig)
                }
            }
            if (!writeText(ctx, file, lines.joinToString("\n"))) return t("Datei konnte nicht geschrieben werden.", "Couldn't write the file.")
            prefs(ctx).edit().remove("keysOrig_$pkg").apply()
            // the emulator's own shortcuts again
            runCatching { EmuConfig.import(ctx, pkg) }
            Glyphs.note("kürzel: Emulator → $pkg")
        }
        return null
    }
}
