package io.github.ninte86hl.hugminn

import android.content.Context
import android.view.KeyEvent

/**
 * Reads an emulator's own shortcut settings (through the root service, so `Android/data` works too) and
 * turns them into Hugminn's [Hotkeys]. Hugminn only reads – the emulator's files are never changed.
 * Supported so far: RetroArch (retroarch.cfg; on Android its button numbers are the key codes).
 */
object EmuConfig {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("emuconfig", Context.MODE_PRIVATE)

    fun supported(pkg: String) = pkg.startsWith("com.retroarch")

    /** Where the emulator usually keeps its settings. */
    fun defaultPath(pkg: String): String? = when {
        pkg.startsWith("com.retroarch") -> "/storage/emulated/0/Android/data/$pkg/files/retroarch.cfg"
        else -> null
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
    fun read(ctx: Context, pkg: String, file: String? = path(ctx, pkg)): Map<Hotkeys.Act, IntArray>? {
        if (!supported(pkg) || file == null) return null
        val names = (raKeys.values.flatten() + "input_enable_hotkey_btn" + "input_menu_toggle_gamepad_combo").joinToString("|")
        // one line (the firmware's root returns the first line only): the settings joined by tabs
        val out = Root.execLong("[ -r ${q(file)} ] && { grep -E '^($names) *=' ${q(file)} | tr '\\n' '\\t'; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        val v = HashMap<String, String>()
        out.split('\t', '\n').forEach { line ->
            val i = line.indexOf('=')
            if (i > 0) v[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        val hot = raButton(v["input_enable_hotkey_btn"])
        val m = HashMap<Hotkeys.Act, IntArray>()
        raKeys.forEach { (act, keys) ->
            val b = keys.firstNotNullOfOrNull { raButton(v[it]) } ?: return@forEach
            m[act] = if (hot != null && hot != b) intArrayOf(hot, b) else intArrayOf(b)
        }
        if (Hotkeys.Act.MENU !in m) raMenuCombo(v["input_menu_toggle_gamepad_combo"])?.let { m[Hotkeys.Act.MENU] = it }
        return m
    }

    /** Takes the shortcuts over; the number found, or -1 when the file could not be read. */
    fun import(ctx: Context, pkg: String): Int {
        val m = read(ctx, pkg) ?: return -1
        Hotkeys.setAll(ctx, pkg, m)
        return m.size
    }

    /**
     * Once after setting up: every installed, supported emulator whose shortcuts were never changed in
     * Hugminn takes them from its own settings.
     */
    fun autoImport(ctx: Context) {
        val p = prefs(ctx)
        if (p.getBoolean("autoDone", false) || !Root.available()) return
        val pm = ctx.packageManager
        listOf("com.retroarch", "com.retroarch.aarch64", "com.retroarch.ra32").forEach { pkg ->
            if (runCatching { pm.getPackageInfo(pkg, 0) }.isFailure) return@forEach
            if (Hotkeys.mode(ctx, pkg) != Hotkeys.Mode.COMMON) return@forEach
            runCatching { import(ctx, pkg) }
        }
        p.edit().putBoolean("autoDone", true).apply()
    }

    /** One folder for the file picker: sub-folders (ending in /) first, then files. Blocking (root). */
    fun list(dir: String): List<String>? {
        val out = Root.execLong("cd ${q(dir)} 2>/dev/null && { ls -1pA | tr '\\n' '\\t'; echo @@OK@@; }") ?: return null
        if (!out.contains("@@OK@@")) return null
        val all = out.substringBefore("@@OK@@").split('\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        return all.filter { it.endsWith("/") }.sortedBy { it.lowercase() } + all.filter { !it.endsWith("/") }.sortedBy { it.lowercase() }
    }
}
