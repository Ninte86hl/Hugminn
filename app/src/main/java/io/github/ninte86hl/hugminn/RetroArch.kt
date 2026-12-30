package io.github.ninte86hl.hugminn

/**
 * Quitting RetroArch cleanly, so a launcher (Cocoon & co.) can start the next game at once instead of
 * waiting while RetroArch unloads the old one. Uses RetroArch's own network commands (UDP "QUIT" on
 * localhost, sent from the root shell): RetroArch saves its RAM and – if set – the auto save state, then
 * closes like after its own "Quit". Never a force-stop, which can lose in-game saves.
 * Hugminn never starts a game itself: the launcher does, so its game session stays intact.
 */
object RetroArch {
    fun isRa(pkg: String?) = pkg?.startsWith("com.retroarch") == true

    /**
     * RetroArch's own history (content_history.lpl): the core it last ran [rom] with – the core's short name
     * ("mesen"), or null. For games Hugminn has no core for (started elsewhere than Cocoon).
     */
    /** The game file RetroArch started last (top of its own history) – the one it has loaded, if any. */
    fun lastContent(pkg: String): String? = runCatching {
        val out = Root.execLong("for f in /storage/emulated/0/Android/data/$pkg/files/playlists/builtin/content_history.lpl " +
            "/storage/emulated/0/RetroArch/playlists/builtin/content_history.lpl /data/data/$pkg/playlists/builtin/content_history.lpl " +
            "/storage/emulated/0/Android/data/$pkg/files/playlists/content_history.lpl /storage/emulated/0/RetroArch/playlists/content_history.lpl; " +
            "do [ -f \"\$f\" ] && { cat \"\$f\"; break; }; done", 4_000) ?: return@runCatching null
        org.json.JSONObject(out).getJSONArray("items").optJSONObject(0)?.optString("path")?.substringBefore('#')?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * RetroArch's own answer over its command interface (Settings → Network → Network Commands, port 55355):
     * e.g. "GET_STATUS PAUSED snes,F-Zero,crc32=…", "GET_STATUS PLAYING …" or "GET_STATUS CONTENTLESS"; null: no answer.
     * Sent by root's shell (Hugminn itself has no network permission).
     */
    fun status(): String? = runCatching {
        // (timeout: nc keeps waiting on UDP when RetroArch doesn't answer – those waiting ones piled up and slowed the device)
        Root.execLong("timeout 1 sh -c \"printf 'GET_STATUS\\n' | nc -u -w 1 127.0.0.1 55355\" 2>/dev/null | head -n 1", 3_000)?.trim()?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun coreFromHistory(pkg: String, rom: String): String? = runCatching {
        val out = Root.execLong("for f in /storage/emulated/0/Android/data/$pkg/files/playlists/builtin/content_history.lpl " +
            "/storage/emulated/0/RetroArch/playlists/builtin/content_history.lpl /data/data/$pkg/playlists/builtin/content_history.lpl " +
            "/storage/emulated/0/Android/data/$pkg/files/playlists/content_history.lpl /storage/emulated/0/RetroArch/playlists/content_history.lpl; " +
            "do [ -f \"\$f\" ] && { cat \"\$f\"; break; }; done", 4_000) ?: return@runCatching null
        val items = org.json.JSONObject(out).getJSONArray("items")
        val name = rom.substringAfterLast('/')
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            val path = o.optString("path")
            if (path.substringAfterLast('/').substringBefore('#') == name || path == rom) {
                val core = o.optString("core_path").substringAfterLast('/').substringBefore("_libretro").takeIf { it.isNotBlank() && it != "DETECT" }
                Glyphs.note("retroarch: Core für $name aus dem eigenen Verlauf → ${core ?: "?"}")
                return@runCatching core
            }
        }
        Glyphs.note("retroarch: $name nicht im eigenen Verlauf")
        null
    }.getOrNull()

    /** The installed RetroArch (64-bit first). */
    fun installed(ctx: android.content.Context) = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
        .firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null }

    /** A network command to RetroArch on its default port (from the app; root sends from the shell in [quit]). */
    fun send(cmd: String) = kotlin.concurrent.thread {
        runCatching {
            java.net.DatagramSocket().use { s ->
                val b = cmd.toByteArray()
                s.send(java.net.DatagramPacket(b, b.size, java.net.InetAddress.getByName("127.0.0.1"), 55355))
            }
        }
    }

    class Status(val cfg: String?, val netCmd: Boolean, val port: Int, val autoSave: Boolean, val autoLoad: Boolean, val saveOnExit: Boolean = true) {
        override fun toString() = "cfg=$cfg netCmd=$netCmd port=$port autoSave=$autoSave autoLoad=$autoLoad saveOnExit=$saveOnExit"
    }

    // the newest retroarch.cfg among the usual places (root sees Android/data under /data/media too)
    private const val STATUS = """f=${'$'}(ls -t /data/media/0/Android/data/${'$'}1/files/retroarch.cfg /storage/emulated/0/Android/data/${'$'}1/files/retroarch.cfg /data/data/${'$'}1/retroarch.cfg /data/data/${'$'}1/files/retroarch.cfg /data/media/0/RetroArch/retroarch.cfg /storage/emulated/0/RetroArch/retroarch.cfg 2>/dev/null | head -n 1)
[ -z "${'$'}f" ] && f=${'$'}(find /data/media/0/Android/data/${'$'}1 /data/data/${'$'}1 /data/media/0/RetroArch -maxdepth 4 -name retroarch.cfg 2>/dev/null | head -n 1)
[ -n "${'$'}f" ] || { echo "F="; exit 0; }
echo "F=${'$'}f"
grep -E '^(network_cmd_enable|network_cmd_port|savestate_auto_save|savestate_auto_load|config_save_on_exit) ' "${'$'}f"
"""

    // UDP ports owned by the app's uid, from /proc/net/udp(6): local "ADDR:PORT" (hex) in column 2, uid in column 8
    private const val PORTS = """u=${'$'}(stat -c %u /data/data/${'$'}1 2>/dev/null)
[ -n "${'$'}u" ] || exit 0
cat /proc/net/udp /proc/net/udp6 2>/dev/null | while read sl local rem st tx tr re uid rest; do
  [ "${'$'}uid" = "${'$'}u" ] && echo ${'$'}((16#${'$'}{local##*:}))
done
"""

    // why nothing listens: RetroArch's uid, its sockets, and what RetroArch itself logged about config and commands
    private const val DIAG = """u=${'$'}(stat -c %u /data/data/${'$'}1 2>/dev/null); p=${'$'}(pidof ${'$'}1)
echo "uid=${'$'}u pid=${'$'}p udp=${'$'}(cat /proc/net/udp /proc/net/udp6 2>/dev/null | grep -c .)"
cat /proc/net/udp /proc/net/udp6 2>/dev/null | grep -E " ${'$'}u " | head -n 5
[ -n "${'$'}p" ] && ls -l /proc/${'$'}p/fd 2>/dev/null | grep -c socket
logcat -d -v brief 2>/dev/null | grep -iE 'retroarch' | grep -iE 'config|command|network|cmd' | tail -n 12
"""

    /** Set while Hugminn presses RetroArch's hotkey: Hugminn's key handling lets those presses through. */
    @Volatile var injecting = false

    // Android key code → Linux button code of the controller
    private val BTN = mapOf(
        android.view.KeyEvent.KEYCODE_BUTTON_A to 304, android.view.KeyEvent.KEYCODE_BUTTON_B to 305,
        android.view.KeyEvent.KEYCODE_BUTTON_X to 307, android.view.KeyEvent.KEYCODE_BUTTON_Y to 308,
        android.view.KeyEvent.KEYCODE_BUTTON_L1 to 310, android.view.KeyEvent.KEYCODE_BUTTON_R1 to 311,
        android.view.KeyEvent.KEYCODE_BUTTON_L2 to 312, android.view.KeyEvent.KEYCODE_BUTTON_R2 to 313,
        android.view.KeyEvent.KEYCODE_BUTTON_SELECT to 314, android.view.KeyEvent.KEYCODE_BUTTON_START to 315,
        android.view.KeyEvent.KEYCODE_BUTTON_MODE to 316, android.view.KeyEvent.KEYCODE_BUTTON_THUMBL to 317,
        android.view.KeyEvent.KEYCODE_BUTTON_THUMBR to 318,
    )

    /** The built-in controller (a real gamepad, not a virtual device). */
    private fun padName(): String? = android.view.InputDevice.getDeviceIds().toList().mapNotNull { id: Int -> android.view.InputDevice.getDevice(id) }
        .filter { d: android.view.InputDevice -> !d.isVirtual && (d.sources and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD && !d.name.contains("Virtual", true) }
        .sortedBy { if (Device.retroidPad(it) || it.name.contains("AYN", true) || it.name.contains("Odin", true)) 0 else 1 }
        .firstOrNull()?.name

    // the /dev/input node of the device named $1
    private const val NODE = """for d in /sys/class/input/event*; do
  [ "${'$'}(cat ${'$'}d/device/name 2>/dev/null)" = "${'$'}1" ] && { echo /dev/input/${'$'}{d##*/}; exit 0; }
done
"""

    /** Reads RetroArch's config (root). */
    fun status(pkg: String): Status {
        val out = Root.script("ra-status", STATUS)?.let { Root.execLong("$it ${Root.quote(pkg)}", 5_000) }.orEmpty()
        fun v(k: String) = Regex("^$k\\s*=\\s*\"?([^\"\\n]*)\"?", RegexOption.MULTILINE).find(out)?.groupValues?.get(1)?.trim()
        return Status(
            Regex("^F=(.+)$", RegexOption.MULTILINE).find(out)?.groupValues?.get(1)?.trim(),
            v("network_cmd_enable") == "true",
            v("network_cmd_port")?.toIntOrNull() ?: 55355,
            v("savestate_auto_save") == "true",
            v("savestate_auto_load") == "true",
            v("config_save_on_exit") != "false",
        )
    }

    fun running(pkg: String) = Root.exec("pidof ${Root.quote(pkg)}")?.isNotBlank() == true

    /**
     * Switches RetroArch's network commands on in its config. Only while RetroArch is closed – it writes
     * its config back when it quits. The file is rewritten in place (owner and rights stay RetroArch's).
     * Returns a message for the user.
     */
    fun enableNetCmd(pkg: String): String {
        if (running(pkg)) return t("RetroArch läuft noch (auch im Hintergrund). Im Game Switcher die RetroArch-Karte mit X schließen, dann den Schalter aus- und wieder einschalten.",
            "RetroArch is still running (maybe in the background). Close its card in the game switcher with X, then switch this off and on again.")
        val out = Root.script("ra-enable", ENABLE)?.let { Root.execLong("$it ${Root.quote(pkg)}", 8_000) }.orEmpty()
        Glyphs.note("retroarch einrichten · ${out.replace('\n', ' ').take(400)}")
        return if (status(pkg).netCmd) t("Sauberes Beenden eingerichtet", "Clean quit set up")
        else t("Konnte nicht eingeschaltet werden", "Could not be switched on")
    }

    // network commands on, port 55355, in every retroarch.cfg found; rewritten in place (owner stays RetroArch's)
    private const val ENABLE = """for f in ${'$'}(find /data/media/0/Android/data/${'$'}1 /data/data/${'$'}1 /data/media/0/RetroArch -maxdepth 4 -name retroarch.cfg 2>/dev/null); do
  grep -v -E '^(network_cmd_enable|network_cmd_port) ' "${'$'}f" > /data/local/tmp/hugminn-ra.cfg || continue
  echo 'network_cmd_enable = "true"' >> /data/local/tmp/hugminn-ra.cfg
  echo 'network_cmd_port = "55355"' >> /data/local/tmp/hugminn-ra.cfg
  cat /data/local/tmp/hugminn-ra.cfg > "${'$'}f"
  echo "${'$'}f: ${'$'}(grep -E '^network_cmd_(enable|port) ' "${'$'}f" | tr '\n' ' ')"
done
rm -f /data/local/tmp/hugminn-ra.cfg
"""

    /**
     * Sends QUIT and waits until RetroArch has gone (up to [waitMs]). RetroArch must still be in front:
     * in the background Android pauses it and it reads no commands. [then] gets true when it closed.
     * Runs on its own thread; [then] on the UI thread.
     */
    /** The controller's input node (cached; looked up past the root queue). */
    /** The built-in controller's /dev/input node (root), e.g. to read its D-pad axis directly. */
    fun padNode(): String? = nodeFor(padName())

    fun nodeFor(pad: String?): String? {
        pad ?: return null
        nodeOf?.takeIf { it.first == pad }?.let { return it.second }
        val sc = Root.script("ra-node", NODE) ?: return null
        return Root.execNow("$sc ${Root.quote(pad)}")?.trim()?.lines()?.firstOrNull()
            ?.takeIf { it.startsWith("/dev/input/") }?.also { nodeOf = pad to it }
    }

    /** Looks the controller up ahead of time (service start), so a quit does not wait for it. */
    fun warmUp() = Thread { runCatching { nodeFor(padName()) } }.start()

    /**
     * Presses an emulator shortcut on the real controller (sendevent), on the screen [display] (the focus is
     * moved there first). Only face, shoulder and Start/Select buttons. Root; off the main thread.
     */
    fun pressCombo(svc: HugminnService, combo: IntArray, display: Int, what: String): Boolean {
        if (combo.isEmpty() || !combo.all { it in BTN }) { Glyphs.note("taste $what: kein passendes Kürzel (${Hotkeys.text(combo)})"); return false }
        val node = nodeFor(padName())?.takeIf { it.startsWith("/dev/input/") } ?: run { Glyphs.note("taste $what: kein Controller"); return false }
        val focused = Displays.focusedNow()
        // the keys go to the screen with the focus: moved there first, and waited for (up to 1 s)
        if (focused != display) {
            Displays.focusTo(display)
            for (i in 0 until 10) { Thread.sleep(100); if (Displays.focusedNow() == display) break }
            Thread.sleep(120)
        }
        val codes = combo.map { BTN.getValue(it) }
        injecting = true
        try {
            Root.execNow(codes.joinToString("; ") { "sendevent $node 1 $it 1; sendevent $node 0 0 0" } + "; sleep 0.15; " +
                codes.reversed().joinToString("; ") { "sendevent $node 1 $it 0; sendevent $node 0 0 0" })
            Thread.sleep(200)
        } finally { injecting = false }
        Glyphs.note("taste $what: ${Hotkeys.text(combo)} auf Bildschirm $display (Fokus vorher $focused)")
        return true
    }

    /** A quit is under way: other root work (Cocoon play time) waits, the root queue is serial. */
    @Volatile var quitting = false
    private var nodeOf: Pair<String, String>? = null

    fun quit(svc: HugminnService, pkg: String, waitMs: Long = 9_000, display: Int = android.view.Display.DEFAULT_DISPLAY, inBackground: Boolean = false, then: (Boolean) -> Unit) {
        Thread {
            quitting = true
            try {
                val t0 = android.os.SystemClock.uptimeMillis()
                // first and fast: RetroArch's own quit hotkey on the real controller. Its network commands
                // open no port on Android, and every second of waiting lets it fall behind the launcher again.
                val combo = Hotkeys.comboOf(svc, pkg, Hotkeys.Act.EXIT).takeIf { k -> k.isNotEmpty() && k.all { it in BTN } }
                    ?: intArrayOf(android.view.KeyEvent.KEYCODE_BUTTON_SELECT, android.view.KeyEvent.KEYCODE_BUTTON_START)
                val pad = padName()
                val node = nodeFor(pad)
                var gone = false
                // keys go to the screen with the focus: RetroArch on the lower screen, the focus still on top
                // (the launcher there) → a touch in the corner of RetroArch's screen moves the focus over
                val focused = Displays.focusedNow()
                if (display != android.view.Display.DEFAULT_DISPLAY && focused != display) { Displays.focusTo(display); Thread.sleep(250) }
                Glyphs.note("retroarch quit · vorne: ${svc.windowPkg} · Bildschirm $display, Fokus vorher $focused · Hotkey ${Hotkeys.text(combo)} an $pad → $node")
                if (!node.isNullOrBlank() && node.startsWith("/dev/input/")) {
                    val codes = combo.map { BTN.getValue(it) }
                    fun press() = codes.joinToString("; ") { "sendevent $node 1 $it 1; sendevent $node 0 0 0" } + "; sleep 0.15; " +
                        codes.reversed().joinToString("; ") { "sendevent $node 1 $it 0; sendevent $node 0 0 0" }
                    injecting = true
                    // once, past the root queue; a second press only if RetroArch is still there ("confirm quit"
                    // asks for it) – otherwise it landed in the launcher behind it (Cocoon opened its menu on Start)
                    Root.execNow(press())
                    var still = true
                    for (i in 0 until 12) { Thread.sleep(100); if (Root.execNow("pidof ${Root.quote(pkg)}").isNullOrBlank()) { still = false; break } }
                    if (still && svc.windowPkg == pkg) Root.execNow(press())
                    gone = !still
                    // the last events may still be on their way (RetroArch already gone: the new game need not wait for them)
                    if (still) { Thread.sleep(300); injecting = false }
                }
                // in case its network commands do work after all (no waiting for an answer)
                if (!gone) Thread { Root.execNow("echo -n QUIT | timeout 1 toybox nc -u 127.0.0.1 55355") }.start()
                // RetroArch needs a few seconds to save and close: counted from the key press
                val t1 = android.os.SystemClock.uptimeMillis()
                var again = false
                // saving can take a while (some cores far longer than others): up to 20 s; after 5 s without
                // effect the hotkey once more (a press may have been swallowed)
                while (!gone && android.os.SystemClock.uptimeMillis() - t1 < maxOf(waitMs, 20_000)) {
                    Thread.sleep(150)
                    if (Root.execNow("pidof ${Root.quote(pkg)}").isNullOrBlank()) { gone = true; break }
                    if (!again && android.os.SystemClock.uptimeMillis() - t1 > 5_000 && !node.isNullOrBlank() && node.startsWith("/dev/input/") && svc.windowPkg == pkg) {
                        again = true
                        val codes = combo.map { BTN.getValue(it) }
                        Glyphs.note("retroarch quit · noch da nach 5 s, Hotkey noch einmal")
                        injecting = true
                        Root.execNow(codes.joinToString("; ") { "sendevent $node 1 $it 1; sendevent $node 0 0 0" } + "; sleep 0.15; " +
                            codes.reversed().joinToString("; ") { "sendevent $node 1 $it 0; sendevent $node 0 0 0" })
                        injecting = false
                    }
                }
                Glyphs.note("retroarch quit · ${if (gone) "beendet" else "läuft noch"} nach ${android.os.SystemClock.uptimeMillis() - t0} ms")
                // [inBackground]: at once on this thread – a busy main thread would hold up the next game by seconds
                if (inBackground) then(gone) else svc.ui.post { then(gone) }
            } finally { quitting = false; svc.ui.postDelayed({ injecting = false }, 300) }
        }.start()
    }
}
