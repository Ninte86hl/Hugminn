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
    fun quit(svc: HugminnService, pkg: String, waitMs: Long = 6_000, then: (Boolean) -> Unit) {
        Thread {
            val t0 = android.os.SystemClock.uptimeMillis()
            val st = status(pkg)
            // the config may not say it yet (RetroArch writes it only when it quits): try anyway
            if (!st.netCmd) Glyphs.note("retroarch quit · laut Konfiguration aus, versuche trotzdem · $st")
            // the ports RetroArch really listens on (UDP sockets of its uid) – right even if the config is old
            val live = Root.script("ra-ports", PORTS)?.let { Root.execLong("$it ${Root.quote(pkg)}", 4_000) }.orEmpty()
                .split(Regex("\\s+")).mapNotNull { it.toIntOrNull() }
            Glyphs.note("retroarch quit · lauscht auf UDP: ${live.ifEmpty { listOf("nichts") }}")
            if (live.isEmpty()) Root.script("ra-diag", DIAG)?.let { Root.execLong("$it ${Root.quote(pkg)}", 6_000) }?.lines()?.forEach { Glyphs.note("retroarch diag · ${it.take(200)}") }
            // no command port open (this RetroArch build ignores network commands): its keyboard hotkey instead –
            // Esc is "Quit RetroArch" by default; twice, in case "confirm quit" is on
            if (live.isEmpty()) {
                Root.exec("input keyevent KEYCODE_ESCAPE; sleep 0.4; input keyevent KEYCODE_ESCAPE", 4_000)
                Glyphs.note("retroarch quit · Esc gesendet (Tastatur-Hotkey)")
            }
            val ports = (live + st.port).distinct().joinToString(" ")
            val sent = Root.exec("for p in $ports; do echo -n QUIT | timeout 1 toybox nc -u 127.0.0.1 \$p; done; echo sent", 4_000)
            Glyphs.note("retroarch quit · gesendet ($ports) → ${sent?.takeLast(20)} · $st")
            var gone = false
            while (android.os.SystemClock.uptimeMillis() - t0 < waitMs) {
                Thread.sleep(300)
                // gone: the process ended, or its window left (Android may keep the process cached)
                if (!running(pkg) || svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) != pkg) { gone = true; break }
            }
            Glyphs.note("retroarch quit · ${if (gone) "beendet" else "läuft noch"} nach ${android.os.SystemClock.uptimeMillis() - t0} ms")
            svc.ui.post { then(gone) }
        }.start()
    }
}
