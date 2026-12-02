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
    /**
     * What Hugminn sets for now: saving, loading, closing, pause, reset, menu, FPS and fast forward. Slots, speed and
     * rewind come with the Control Center's slot window; until then the emulators keep their own for those.
     */
    val core = setOf(Hotkeys.Act.SAVE, Hotkeys.Act.LOAD, Hotkeys.Act.EXIT, Hotkeys.Act.PAUSE, Hotkeys.Act.RESET,
        Hotkeys.Act.MENU, Hotkeys.Act.FPS, Hotkeys.Act.FAST)

    fun standard(): Map<Hotkeys.Act, IntArray> = all().filterKeys { it in core }

    private fun all(): Map<Hotkeys.Act, IntArray> = mapOf(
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

    fun supported(pkg: String) = pkg.startsWith("com.retroarch") || pkg.startsWith("org.dolphinemu") || pkg.startsWith("org.azahar_emu") || whole(pkg) != null

    /** Emulators whose file is changed as a whole (its earlier state kept as a copy and put back). */
    private fun whole(pkg: String): Int? = when {
        pkg.startsWith("com.armsx") || pkg.startsWith("com.nanodata.armsx") -> 3
        pkg.startsWith("com.github.stenzek.duckstation") && EmuConfig.duckIni(pkg) != null -> 8
        pkg.startsWith("com.github.stenzek.duckstation") || pkg.startsWith("xyz.aethersx2") || pkg.startsWith("xyz.nethersx2") -> 4
        pkg.startsWith("org.ppsspp") -> 5
        pkg.startsWith("me.magnum.melond") -> 6
        pkg.startsWith("com.flycast") -> 7
        else -> null
    }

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
        // the eight set, the others (slots, rewind) left empty until the Control Center's slot window
        raNames.forEach { (act, key) -> m[key] = s[act]?.let { "\"${raValue(it[1])}\"" } ?: "\"nul\"" }
        m["input_hold_fast_forward_btn"] = "\"nul\""
        m["input_fps_toggle_btn"] = "\"nul\""
        m["input_slowmotion_btn"] = "\"nul\""
        // "Confirm quit/close/reset": reset on the first press (closing is Hugminn's own anyway)
        m["quit_press_twice"] = "\"false\""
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
            // not among the eight: empty for now
            val k = s[act] ?: return@associate key to ""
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
        azNames.forEach { (act, key) -> s[act]?.let { m[key] = azValue(text, it[1]) } }
        return m
    }

    // ---- ARMSX1/2/3 (shared preferences: <int name="pad.savestate.keycode" value="103" /> and ".mod") ----

    private val armsxNames = mapOf(
        Hotkeys.Act.SAVE to "savestate", Hotkeys.Act.LOAD to "loadstate",
        Hotkeys.Act.FAST to "fastforwardtoggle", Hotkeys.Act.MENU to "menu",
    )

    private fun armsx(text: String): Pair<String, Set<Hotkeys.Act>> {
        var t = text
        val s = standard()
        fun setInt(name: String, v: Int) {
            val re = Regex("<int name=\"${Regex.escape(name)}\" value=\"-?\\d+\" ?/>")
            val line = "<int name=\"$name\" value=\"$v\" />"
            t = if (re.containsMatchIn(t)) t.replace(re, line) else t.replace("</map>", "    $line\n</map>")
        }
        val done = HashSet<Hotkeys.Act>()
        armsxNames.filterKeys { it in s }.forEach { (act, n) -> setInt("pad.$n.keycode", s.getValue(act)[1]); setInt("pad.$n.keycode.mod", sel); done += act }
        // its other shortcuts: the ones Hugminn knows set to its scheme, the rest freed where they'd clash
        // every combination of Hugminn's scheme counts as taken (Select + A is the pause even where ARMSX has none:
        // ARMSX3's own "close game" there would end the game instead)
        val taken = s.values.map { it.toList() }.toMutableList()
        Regex("<int name=\"pad\\.([a-z0-9_]+)\\.keycode\" value=\"(-?\\d+)\" ?/>").findAll(text).forEach { m ->
            val n = m.groupValues[1]
            if (n in armsxNames.values) return@forEach
            val act = EmuConfig.actOfName(n)
            if (act != null && act != Hotkeys.Act.EXIT && act != Hotkeys.Act.FPS && act !in done && act in s) {
                setInt("pad.$n.keycode", s.getValue(act)[1]); setInt("pad.$n.keycode.mod", sel); done += act
                taken += s.getValue(act).toList()
            } else if (act != null && act !in core) {
                // slots, speed, rewind: empty until the Control Center's slot window
                setInt("pad.$n.keycode", 0); setInt("pad.$n.keycode.mod", 0)
            } else {
                val key = m.groupValues[2].toIntOrNull() ?: 0
                val mod = Regex("<int name=\"pad\\.${Regex.escape(n)}\\.keycode\\.mod\" value=\"(-?\\d+)\"").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (key > 0 && taken.any { it == listOf(mod, key) || it == listOf(key) }) { setInt("pad.$n.keycode", 0); setInt("pad.$n.keycode.mod", 0) }
            }
        }
        // the D-pad is a hat ARMSX can't combine with Select: slot cycling and slow-down on keys of their own,
        // which Hugminn presses for Select + → / ↓ (M64Layer.armsxKeys)
        if (false) Regex("<int name=\"pad\\.([a-z0-9_]+)\\.keycode\" ").findAll(t).map { it.groupValues[1] }.toList().forEach { n ->
            val act = EmuConfig.actOfName(n)
            M64Layer.armsxKeys[act]?.let { k -> setInt("pad.$n.keycode", k); setInt("pad.$n.keycode.mod", 0); done += act!! }
        }
        return t to done
    }

    // ---- DuckStation / NetherSX2 (shared preferences: <set name="Hotkeys/Quick Save"><string>…/Button109 &amp; …/Button103</string></set>) ----

    private fun stenzek(pkg: String, text: String): Pair<String, Set<Hotkeys.Act>>? {
        // the controller's id in front of each button, as the file has it
        val dev = Regex("<string>([^<>/]+)/(\\+?Button|[+-]Axis)\\d+").find(text)?.groupValues?.get(1)
            ?: return null.also { why = "kein Controller-Eintrag (…/Button…) in den Hotkeys: " + Regex("name=\"Hotkeys/[^\"]+\"[^<]*<string>[^<]*").findAll(text).take(3).joinToString(" | ") { it.value } }
        val nether = !pkg.startsWith("com.github.stenzek.duckstation")
        // the ones it surely has (added if missing); every other hotkey of its own that stands for one of
        // Hugminn's actions is set too (menu, reset, rewind, speed, slots – whatever this version names them)
        val sure = mapOf(
            Hotkeys.Act.SAVE to "Quick Save", Hotkeys.Act.LOAD to "Quick Load",
            Hotkeys.Act.FAST to if (nether) "ToggleTurbo" else "ToggleFastForward",
        ) // the pause is Hugminn's own through the menu (MenuPause): its "pause" entries open the menu, so they're the menu
        val names = LinkedHashMap<String, Hotkeys.Act>()
        // one entry per action: never a numbered one ("… Slot 3"), and "… Selected Slot" before any other
        Regex("<set name=\"Hotkeys/([^\"]+)\">").findAll(text).map { it.groupValues[1] }
            .filterNot { it.trim().last().isDigit() }
            .sortedBy { val l = it.lowercase().replace(" ", ""); if ("selected" in l) 0 else if ("slowmotion" in l || "hold" in l) 2 else 1 }
            .forEach { n ->
            val act = EmuConfig.actOfName(n)?.let { if (it == Hotkeys.Act.PAUSE) Hotkeys.Act.MENU else it } ?: return@forEach
            // closing and the FPS stay Hugminn's own
            if (act != Hotkeys.Act.EXIT && act != Hotkeys.Act.FPS && act !in names.values) names[n] = act
        }
        Glyphs.note("kürzel: $pkg – eigene Hotkeys in der Datei: " + Regex("<set name=\"Hotkeys/([^\"]+)\">").findAll(text).joinToString(", ") { it.groupValues[1] })
        sure.forEach { (act, n) -> if (act !in names.values) names[n] = act }
        // DuckStation's slot choice (named so in its menu: Select Next / Previous Save Slot), if not in the file yet
        if (false) mapOf(Hotkeys.Act.SLOT to "SelectNextSaveStateSlot", Hotkeys.Act.SLOT_PREV to "SelectPreviousSaveStateSlot")
            .forEach { (act, n) -> if (act !in names.values) names[n] = act }
        // the D-pad as its axes, the way the file writes it
        fun bind(code: Int) = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> "-Axis16"; KeyEvent.KEYCODE_DPAD_DOWN -> "+Axis16"
            KeyEvent.KEYCODE_DPAD_LEFT -> "-Axis15"; KeyEvent.KEYCODE_DPAD_RIGHT -> "+Axis15"
            // NetherSX2 takes R2 as its button and its axis together (as it records a press itself)
            KeyEvent.KEYCODE_BUTTON_R2 -> if (nether) "Button$code &amp; $dev/+Axis22" else "Button$code"
            else -> "Button$code"
        }
        val s = standard()
        var t = text
        // slots, speed, rewind of its own: empty until the Control Center's slot window
        Regex("<set name=\"Hotkeys/([^\"]+)\">").findAll(text).map { it.groupValues[1] }.toList().forEach { n ->
            val act = EmuConfig.actOfName(n) ?: return@forEach
            if (act !in core && act != Hotkeys.Act.PAUSE) {
                t = t.replace(Regex("\\s*<set name=\"Hotkeys/${Regex.escape(n)}\">.*?</set>", RegexOption.DOT_MATCHES_ALL), "")
                Glyphs.note("kürzel: $pkg – $n geleert (kommt mit dem Slot-Fenster)")
            }
        }
        names.forEach { (n, act) ->
            val k = s[act] ?: return@forEach
            val value = "$dev/Button$sel &amp; $dev/${bind(k[1])}"
            val re = Regex("(<set name=\"Hotkeys/${Regex.escape(n)}\">)(.*?)(</set>)", RegexOption.DOT_MATCHES_ALL)
            t = if (re.containsMatchIn(t)) t.replace(re) { m -> m.groupValues[1] + "\n        <string>$value</string>\n    " + m.groupValues[3] }
            else t.replace("</map>", "    <set name=\"Hotkeys/$n\">\n        <string>$value</string>\n    </set>\n</map>")
        }
        return t to names.values.filter { it in core }.toSet()
    }

    // ---- DuckStation, newer versions (settings.ini, [Hotkeys] "SaveSelectedSaveState = <pad>/Back & <pad>/RightShoulder") ----

    private fun duckIni(text: String): Pair<String, Set<Hotkeys.Act>>? {
        val lines = text.split('\n').toMutableList()
        // the controller's id, as its own pad lines have it
        val dev = Regex("(?m)^\\w+\\s*=\\s*([0-9a-f]{16,})/").find(text)?.groupValues?.get(1)
            ?: return null.also { why = "keine Controller-Zeile ([Pad1]) gefunden" }
        fun name(code: Int) = when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> "A"; KeyEvent.KEYCODE_BUTTON_B -> "B"; KeyEvent.KEYCODE_BUTTON_X -> "X"; KeyEvent.KEYCODE_BUTTON_Y -> "Y"
            KeyEvent.KEYCODE_BUTTON_L1 -> "LeftShoulder"; KeyEvent.KEYCODE_BUTTON_R1 -> "RightShoulder"
            KeyEvent.KEYCODE_BUTTON_L2 -> "+LeftTrigger"; KeyEvent.KEYCODE_BUTTON_R2 -> "+RightTrigger"
            KeyEvent.KEYCODE_BUTTON_START -> "Start"; KeyEvent.KEYCODE_BUTTON_SELECT -> "Back"
            else -> null
        }
        val names = mapOf(
            Hotkeys.Act.SAVE to "SaveSelectedSaveState", Hotkeys.Act.LOAD to "LoadSelectedSaveState",
            Hotkeys.Act.FAST to "ToggleFastForward", Hotkeys.Act.MENU to "OpenPauseMenu", Hotkeys.Act.RESET to "Reset",
        )
        val s = standard()
        var h = lines.indexOfFirst { it.trim() == "[Hotkeys]" }
        if (h < 0) { lines += ""; lines += "[Hotkeys]"; h = lines.lastIndex }
        // its other hotkeys: whatever stands for slots, speed, rewind goes (until the Control Center's slot window);
        // the ones Hugminn sets are written anew
        var i = h + 1
        while (i < lines.size && !lines[i].trim().startsWith("[")) {
            val k = lines[i].substringBefore('=').trim()
            val act = if (k.isEmpty()) null else EmuConfig.actOfName(k)
            if (k in names.values || (act != null && act !in core && act != Hotkeys.Act.PAUSE)) lines.removeAt(i) else i++
        }
        val done = HashSet<Hotkeys.Act>()
        names.forEach { (act, n) ->
            val k = s[act] ?: return@forEach
            val a = name(k[0]) ?: return@forEach; val b = name(k[1]) ?: return@forEach
            lines.add(h + 1, "$n = $dev/$a & $dev/$b"); done += act
        }
        return lines.joinToString("\n") to done
    }

    // ---- PPSSPP (controls.ini, [ControlMapping] "Save State = 10-109:10-103") ----

    private fun ppsspp(text: String): Pair<String, Set<Hotkeys.Act>>? {
        // the controller's number in front of each key, as the file has it
        val dev = Regex("(?m)^[A-Za-z][^=]*=\\s*(\\d+)-\\d+").findAll(text).map { it.groupValues[1] }.groupingBy { it }.eachCount()
            .filterKeys { it != "1" }.maxByOrNull { it.value }?.key ?: "10"
        val names = mapOf(
            Hotkeys.Act.SAVE to "Save State", Hotkeys.Act.LOAD to "Load State",
            Hotkeys.Act.SLOT to "Next Slot", Hotkeys.Act.SLOT_PREV to "Previous Slot",
            Hotkeys.Act.FAST to "SpeedToggle", Hotkeys.Act.REWIND to "Rewind",
            // PPSSPP's "Pause" opens its menu
            Hotkeys.Act.MENU to "Pause", Hotkeys.Act.RESET to "Reset",
        ) + run {
            // a pause without the menu: as PPSSPP names it in the file (once set by hand), else its usual name
            val own = Regex("(?m)^\\s*([^=\\[]*[Pp]ause[^=]*?)\\s*=").findAll(text).map { it.groupValues[1].trim() }.firstOrNull { it != "Pause" }
            Glyphs.note("kürzel: PPSSPP – Zuordnungen in der Datei: " + Regex("(?m)^\\s*([^=\\[#;]+?)\\s*=").findAll(text).map { it.groupValues[1] }.joinToString(", "))
            mapOf(Hotkeys.Act.PAUSE to (own ?: "Pause (no menu)"))
        }
        // written the way PPSSPP records a press itself: a trigger as its key and its axis together, the
        // D-pad as the hat's axis (axis code 4000 + 2·axis, +1 for the negative side)
        fun bind(code: Int): String = when (code) {
            KeyEvent.KEYCODE_BUTTON_R2 -> "$dev-105:$dev-4044"
            KeyEvent.KEYCODE_BUTTON_L2 -> "$dev-104:$dev-4046"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "$dev-4030"
            KeyEvent.KEYCODE_DPAD_LEFT -> "$dev-4031"
            KeyEvent.KEYCODE_DPAD_DOWN -> "$dev-4032"
            KeyEvent.KEYCODE_DPAD_UP -> "$dev-4033"
            else -> "$dev-$code"
        }
        val s = standard()
        val lines = text.split('\n').toMutableList()
        // a file without the section (nothing mapped yet): it's added
        val sec = lines.indexOfFirst { it.trim() == "[ControlMapping]" }.takeIf { it >= 0 }
            ?: run { lines += ""; lines += "[ControlMapping]"; lines.lastIndex }
        names.forEach { (act, n) ->
            // slots also on a keyboard key (device 1), which Hugminn presses for Select + D-pad (M64Layer)
            // not among the eight: the line left empty
            val line = s[act]?.let { k -> "$n = $dev-$sel:${bind(k[1])}" } ?: "$n = "
            // one line per name (PPSSPP may have written one of its own beside Hugminn's)
            // exactly this name ("Pause" is not "Pause (no menu)")
            fun isIt(l: String) = l.contains('=') && l.substringBefore('=').trim() == n
            val at = lines.indexOfFirst { isIt(it) }
            if (at >= 0) { lines[at] = line; var k = lines.size - 1; while (k > at) { if (isIt(lines[k])) lines.removeAt(k); k-- } }
            else lines.add(sec + 1, line)
        }
        // Hugminn's fast forward switches (the held one would hang on R2 alone)
        lines.indexOfFirst { it.trim().startsWith("Fast-forward ") || it.trim().startsWith("Fast-forward=") }.takeIf { it >= 0 }?.let { lines[it] = "Fast-forward = " }
        return lines.joinToString("\n") to names.keys.filter { it in core }.toSet()
    }

    // ---- Flycast (mappings/<controller>.cfg: buttons held together under [combo]) ----

    private fun flycast(text: String): Pair<String, Set<Hotkeys.Act>>? {
        val lines = text.split('\n').toMutableList()
        if (lines.none { it.trim() == "[digital]" }) return null.also { why = "keine [digital]-Belegung in der Datei" }
        val names = EmuConfig.flyNames.filterKeys { it != Hotkeys.Act.EXIT }
        // Hugminn's functions away wherever they are (single buttons or combinations), Select free again
        lines.removeAll { l -> val v = l.substringAfter('=', "").trim(); l.trim().startsWith("bind") &&
            (names.values.any { v.substringAfter(':').substringBefore(':') == it } || v.substringBefore(':').trim() == "$sel") }
        // Flycast's combinations don't fire: each function gets a key the handheld doesn't have (F1…),
        // Hugminn turns Select + button into it while Flycast is in front (M64Layer)
        run {
            val hidden = M64Layer.flyKeys.filterKeys { it in core }.values.map { "$it" }.toSet()
            lines.removeAll { l -> l.trim().startsWith("bind") && l.substringAfter('=', "").trim().substringBefore(':') in hidden }
            // old combinations of Hugminn's (earlier versions) gone, the rest renumbered
            val c = lines.indexOfFirst { it.trim() == "[combo]" }
            if (c >= 0) {
                lines.removeAll { l -> l.trim().startsWith("bind") && l.substringAfter('=', "").trim().startsWith("$sel,") }
                var k = 0; var i = c + 1
                while (i < lines.size && !lines[i].trim().startsWith("[")) { if (lines[i].trim().startsWith("bind")) { lines[i] = "bind$k = " + lines[i].substringAfter('=').trim(); k++ }; i++ }
            }
            val d = lines.indexOfFirst { it.trim() == "[digital]" }
            names.forEach { (act, name) -> M64Layer.flyKeys.filterKeys { it in core }[act]?.let { lines.add(d + 1, "bind = $it:$name") } }
        }
        // the game's own buttons back where a function had taken their place (D-pad, face buttons, Start):
        // Flycast's usual layout for an Android controller, only for what has no button now
        run {
            val d0 = lines.indexOfFirst { it.trim() == "[digital]" }
            val sec = (d0 + 1 until lines.size).takeWhile { !lines[it].trim().startsWith("[") }
            val used = sec.map { lines[it].substringAfter('=', "").trim() }.filter { it.isNotEmpty() }
            val names = used.map { it.substringAfter(':') }.toSet()
            val codes = used.map { it.substringBefore(':') }.toSet()
            listOf(19 to "btn_dpad1_up", 20 to "btn_dpad1_down", 21 to "btn_dpad1_left", 22 to "btn_dpad1_right",
                96 to "btn_a", 97 to "btn_b", 99 to "btn_x", 100 to "btn_y", 102 to "btn_z", 103 to "btn_c", 108 to "btn_start")
                .filter { (c, n) -> n !in names && "$c" !in codes }
                .forEach { (c, n) -> lines.add(d0 + 1, "bind = $c:$n"); Glyphs.note("kürzel: Flycast – Spieltaste wieder belegt: $c → $n") }
        }
        // [digital] numbered without gaps too
        val d = lines.indexOfFirst { it.trim() == "[digital]" }
        var k = 0; var i = d + 1
        while (i < lines.size && !lines[i].trim().startsWith("[")) { if (lines[i].trim().startsWith("bind")) { lines[i] = "bind$k = " + lines[i].substringAfter('=').trim(); k++ }; i++ }
        return lines.joinToString("\n") to names.keys.filter { it in core }.toSet()
    }

    // ---- melonDS / WatermelonDS (controller_config.json; a chord copied from one it already has) ----

    private fun melon(text: String): Pair<String, Set<Hotkeys.Act>>? {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val list = root.optJSONArray("inputMapper") ?: return null
        var tpl: JSONObject? = null
        for (i in 0 until list.length()) {
            val a = list.optJSONObject(i)?.optJSONObject("assignment") ?: continue
            if (a.optString("type") == "chord") { tpl = a; break }
        }
        tpl ?: return null.also { why = "kein Zwei-Tasten-Kürzel als Vorlage – bitte in melonDS eins mit zwei Tasten belegen" }
        val names = mapOf(
            Hotkeys.Act.SAVE to "QUICK_SAVE", Hotkeys.Act.LOAD to "QUICK_LOAD", Hotkeys.Act.FAST to "FAST_FORWARD",
            Hotkeys.Act.REWIND to "REWIND", Hotkeys.Act.RESET to "RESET", Hotkeys.Act.MENU to "PAUSE",
        )
        val s = standard()
        val done = HashSet<Hotkeys.Act>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val act = names.entries.firstOrNull { it.value == o.optString("input") }?.key ?: continue
            // not among the eight (rewind): empty until the Control Center's slot window
            val k = s[act] ?: run { o.put("assignment", JSONObject().put("type", "none")); null } ?: continue
            val a = JSONObject(tpl.toString()).put("keyCode", k[1]).put("modifierKeyCode", sel)
            o.put("assignment", a)
            done += act
        }
        return root.toString(2) to done
    }

    // ---- reading and writing a file ----

    private fun file(ctx: Context, pkg: String) = EmuConfig.fileOf(ctx, pkg)

    private fun readText(file: String): String? {
        val f = EmuConfig.q(file)
        val b64 = Root.execLong("[ -r $f ] && { base64 -w 0 $f; echo; echo @@OK@@; } | tr -d '\\n'") ?: return null
        if (!b64.contains("@@OK@@")) return null
        val bytes = runCatching { android.util.Base64.decode(b64.substringBefore("@@OK@@"), android.util.Base64.DEFAULT) }.getOrNull() ?: return null
        // never write back a file that came only in part
        val size = Root.exec("stat -c %s $f")?.trim()?.toLongOrNull()
        if (size != null && size != bytes.size.toLong()) { Glyphs.note("kürzel: $file nur zum Teil gelesen (${bytes.size} von $size Byte) – nichts geändert"); return null }
        return String(bytes)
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
    /**
     * PPSSPP only acts on a mapping of two keys when "Allow combo mappings" is on (ppsspp.ini, [Control]
     * AllowMappingCombos): on with Hugminn's shortcuts, back to what it was without them.
     */
    private fun ppssppCombos(ctx: Context, controls: String, on: Boolean) {
        val ini = controls.substringBeforeLast('/') + "/ppsspp.ini"
        val text = readText(ini) ?: return
        val lines = text.split('\n').toMutableList()
        val at = lines.indexOfFirst { it.trim().startsWith("AllowMappingCombos") }
        val key = "ppssppCombos_orig"
        if (on) {
            prefs(ctx).edit().putString(key, if (at >= 0) lines[at] else "").apply()
            if (at >= 0) lines[at] = "AllowMappingCombos = True"
            else {
                val sec = lines.indexOfFirst { it.trim() == "[Control]" }
                if (sec >= 0) lines.add(sec + 1, "AllowMappingCombos = True") else { lines += "[Control]"; lines += "AllowMappingCombos = True" }
            }
        } else {
            val orig = prefs(ctx).getString(key, null) ?: return
            if (at >= 0) { if (orig.isEmpty()) lines.removeAt(at) else lines[at] = orig }
            prefs(ctx).edit().remove(key).apply()
        }
        writeText(ctx, ini, lines.joinToString("\n"))
        Glyphs.note("kürzel: PPSSPP Kombi-Belegungen ${if (on) "an" else "zurück"} ($ini)")
    }

    /** What "Hugminn on" would do in this emulator: the file, the actions it can set, or why not. Reads only. */
    class Plan(val file: String?, val acts: Set<Hotkeys.Act>, val problem: String?)

    fun plan(ctx: Context, pkg: String): Plan {
        if (!supported(pkg)) return Plan(null, emptySet(), t("Kürzel-Datei noch unbekannt", "Shortcut file not known yet"))
        val file = file(ctx, pkg) ?: return Plan(null, emptySet(), t("Einstellungsdatei nicht gefunden", "Settings file not found"))
        // already written: what's in it now is Hugminn's
        // (also when already written: what this version would write now, not what an earlier one did)
        val text = readText(file) ?: return Plan(file, emptySet(), t("Datei nicht (ganz) lesbar", "File not (fully) readable"))
        why = ""
        val acts: Set<Hotkeys.Act>? = when (whole(pkg)) {
            3 -> armsx(text).second
            4 -> stenzek(pkg, text)?.second
            5 -> ppsspp(text)?.second
            8 -> duckIni(text)?.second
            6 -> melon(text)?.second
            7 -> flycast(text)?.second
            else -> when {
                pkg.startsWith("org.dolphinemu") -> dolNames.keys
                pkg.startsWith("org.azahar_emu") -> azNames.keys
                else -> raNames.keys
            }
        }
        return if (acts == null) Plan(file, emptySet(), t("Form nicht erkannt", "Form not recognised") + (why.takeIf { it.isNotEmpty() }?.let { " – $it" } ?: ""))
        else Plan(file, acts.filter { it in core }.toSet() - Hotkeys.Act.FPS - Hotkeys.Act.EXIT, null)
    }

    /** A file changed as a whole: its state before kept in Hugminn's own folder, put back when off. */
    @Volatile private var why = ""

    private fun setWhole(ctx: Context, pkg: String, file: String, text: String, w: Int, on: Boolean): String? {
        why = ""
        val copy = java.io.File(ctx.filesDir, "emu-orig/$pkg")
        if (on) {
            val r = when (w) { 3 -> armsx(text); 4 -> stenzek(pkg, text); 5 -> ppsspp(text); 7 -> flycast(text); 8 -> duckIni(text); else -> melon(text) }
                ?: return t("Form der Kürzel nicht erkannt.", "Couldn't tell how the shortcuts are written.").also { Glyphs.note("kürzel: $pkg – Form nicht erkannt · $file · ${why.ifEmpty { text.take(300).replace('\n', ' ') }}") }
            // the state before Hugminn: kept from the first time only
            if (!copy.exists()) { copy.parentFile?.mkdirs(); copy.writeText(text) }
            if (!writeText(ctx, file, r.first)) return t("Datei konnte nicht geschrieben werden.", "Couldn't write the file.")
            // read back: is it really in there?
            val back = readText(file)
            Glyphs.note("kürzel: $pkg nachgelesen: " + if (back == r.first) "✓ wie geschrieben" else "✗ weicht ab (${back?.length} statt ${r.first.length} Zeichen)")
            if (w == 5) runCatching { ppssppCombos(ctx, file, true) }
            if (w == 7) runCatching { flyVirtual(ctx, file, r.first, true) }.onFailure { Glyphs.note("kürzel: Flycast virtuell ✗ $it") }
            prefs(ctx).edit().putString("keysOrig_$pkg", "{}").apply()
            Hotkeys.setAll(ctx, pkg, standard().filterKeys { it in r.second || it == Hotkeys.Act.FPS })
            Glyphs.note("kürzel: Hugminn → $pkg (${r.second.joinToString()})")
        } else {
            if (w == 5) runCatching { ppssppCombos(ctx, file, false) }
            if (w == 7) runCatching { flyVirtual(ctx, file, text, false) }
            // only the shortcuts go back – everything else in the file stays as it is now (the emulator's own
            // set-up, settings changed meanwhile)
            val orig = runCatching { copy.readText() }.getOrNull()
            val back = orig?.let { runCatching { shortcutsBack(w, text, it) }.getOrNull() }
            if (back != null && !writeText(ctx, file, back)) return t("Datei konnte nicht geschrieben werden.", "Couldn't write the file.")
            copy.delete()
            prefs(ctx).edit().remove("keysOrig_$pkg").apply()
            runCatching { EmuConfig.import(ctx, pkg) }
            Glyphs.note("kürzel: Emulator → $pkg")
        }
        return null
    }

    /**
     * Keys Hugminn injects reach Flycast from Android's "Virtual" device, which has its own mapping file
     * next to the controller's: the hidden keys go in there too (an existing one kept aside, back when off).
     */
    private fun flyVirtual(ctx: Context, file: String, ctrl: String, on: Boolean) {
        val v = EmuConfig.q(file.substringBeforeLast('/') + "/Android_Virtual.cfg")
        if (!on) {
            Root.execLong("if [ -e $v.hugminn-backup ]; then cat $v.hugminn-backup > $v && rm $v.hugminn-backup; else rm -f $v; fi")
            Glyphs.note("kürzel: Flycast virtuell zurück"); return
        }
        val ver = Regex("(?m)^\\s*version\\s*=\\s*(\\d+)").find(ctrl)?.groupValues?.get(1) ?: "3"
        val names = EmuConfig.flyNames
        val binds = M64Layer.flyKeys.filterKeys { it in core }.entries.mapIndexedNotNull { i, (act, key) -> names[act]?.let { "bind$i = $key:$it" } }
        val text = (listOf("[combo]", "", "[digital]") + binds + listOf("", "[emulator]", "dead_zone = 10", "mapping_name = Virtual",
            "rumble_power = 100", "saturation = 100", "version = $ver", "")).joinToString("\n")
        val tmp = java.io.File(ctx.cacheDir, "fly-virtual.tmp")
        tmp.writeText(text); tmp.setReadable(true, false)
        val ok = Root.execLong("[ -e $v.hugminn-backup ] || { [ -e $v ] && cp -p $v $v.hugminn-backup; }; cat '${tmp.absolutePath}' > $v && echo OK")
        Glyphs.note("kürzel: Flycast virtuell ${if (ok?.contains("OK") == true) "✓" else "✗"} · ${binds.joinToString(", ")}")
    }

    /** Hugminn's shortcuts written anew in the file as it is now (newest form), without putting anything back. */
    fun refresh(ctx: Context, pkg: String): String? {
        if (!supported(pkg) || !Root.available() || !written(ctx, pkg)) return set(ctx, pkg, true)
        val w = whole(pkg)
        if (w == null) { set(ctx, pkg, false); return set(ctx, pkg, true) }
        val file = file(ctx, pkg) ?: return t("Einstellungsdatei nicht gefunden.", "Settings file not found.")
        if (EmuOsd.running(pkg)) return "running"
        val text = readText(file) ?: return t("Datei nicht lesbar: ", "File not readable: ") + file
        return setWhole(ctx, pkg, file, text, w, true)
    }

    /** The shortcut part of [orig] put into [now]; the rest of [now] stays. */
    private fun shortcutsBack(w: Int, now: String, orig: String): String = when (w) {
        3 -> {
            // ARMSX: every pad.… entry as it was, those Hugminn added gone
            val re = Regex("(?m)^\\s*<int name=\"pad\\.[^\"]+\" value=\"-?\\d+\" ?/>\\s*\\n?")
            val keep = re.replace(now, "")
            val olds = re.findAll(orig).joinToString("") { it.value.let { v -> if (v.endsWith("\n")) v else v + "\n" } }
            keep.replace("</map>", olds + "</map>")
        }
        4 -> {
            // DuckStation / NetherSX2: the Hotkeys/… sets as they were
            val re = Regex("\\s*<set name=\"Hotkeys/[^\"]+\">.*?</set>", RegexOption.DOT_MATCHES_ALL)
            val keep = re.replace(now, "")
            keep.replace("</map>", re.findAll(orig).joinToString("") { it.value } + "\n</map>")
        }
        5 -> {
            // PPSSPP: the [ControlMapping] section as it was
            fun section(t: String): Pair<Int, Int>? {
                val l = t.split('\n'); val a = l.indexOfFirst { it.trim() == "[ControlMapping]" }.takeIf { it >= 0 } ?: return null
                val b = (a + 1 until l.size).firstOrNull { l[it].trim().startsWith("[") } ?: l.size
                return a to b
            }
            val nl = now.split('\n').toMutableList(); val ol = orig.split('\n')
            val ns = section(now); val os = section(orig)
            when {
                ns != null && os != null -> { val repl = ol.subList(os.first, os.second); repeat(ns.second - ns.first) { nl.removeAt(ns.first) }; nl.addAll(ns.first, repl) }
                ns != null -> repeat(ns.second - ns.first) { nl.removeAt(ns.first) }
            }
            nl.joinToString("\n")
        }
        8 -> {
            // DuckStation (settings.ini): the [Hotkeys] section as it was
            fun sec(t: List<String>): IntRange? {
                val a = t.indexOfFirst { it.trim() == "[Hotkeys]" }.takeIf { it >= 0 } ?: return null
                val b = (a + 1 until t.size).firstOrNull { t[it].trim().startsWith("[") } ?: t.size
                return a until b
            }
            val nl = now.split('\n').toMutableList(); val ol = orig.split('\n')
            val ns = sec(nl); val os = sec(ol)
            if (ns != null) repeat(ns.last - ns.first + 1) { nl.removeAt(ns.first) }
            if (os != null) nl.addAll(ns?.first ?: nl.size, ol.subList(os.first, os.last + 1))
            nl.joinToString("\n")
        }
        7 -> {
            // Flycast: [combo] and [digital] as they were
            fun sec(t: List<String>, name: String): IntRange? {
                val a = t.indexOfFirst { it.trim() == "[$name]" }.takeIf { it >= 0 } ?: return null
                val b = (a + 1 until t.size).firstOrNull { t[it].trim().startsWith("[") } ?: t.size
                return a until b
            }
            var nl = now.split('\n').toMutableList(); val ol = orig.split('\n')
            listOf("combo", "digital").forEach { name ->
                val ns = sec(nl, name); val os = sec(ol, name)
                if (ns != null) repeat(ns.last - ns.first + 1) { nl.removeAt(ns.first) }
                if (os != null) { val at = ns?.first ?: (nl.indexOfFirst { it.trim() == "[emulator]" }.takeIf { it >= 0 } ?: nl.size); nl.addAll(at, ol.subList(os.first, os.last + 1)) }
            }
            nl.joinToString("\n")
        }
        else -> {
            // melonDS: the inputMapper list as it was
            val n = JSONObject(now); val o = JSONObject(orig)
            o.optJSONArray("inputMapper")?.let { n.put("inputMapper", it) }
            n.toString(2)
        }
    }

    fun set(ctx: Context, pkg: String, on: Boolean): String? {
        if (!supported(pkg) || !Root.available()) return t("Nicht möglich.", "Not possible.")
        if (on == written(ctx, pkg)) return null
        val file = file(ctx, pkg) ?: return t("Einstellungsdatei nicht gefunden.", "Settings file not found.")
        if (EmuOsd.running(pkg)) return "running"
        val text = readText(file) ?: return t("Datei nicht lesbar: ", "File not readable: ") + file
        whole(pkg)?.let { w -> return setWhole(ctx, pkg, file, text, w, on) }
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
