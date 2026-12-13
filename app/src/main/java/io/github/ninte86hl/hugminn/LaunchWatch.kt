package io.github.ninte86hl.hugminn

/**
 * Watches Cocoon's start log (Cocoon/launch_debug.log): a tap on a game there is known at once – with game,
 * file and emulator – while Cocoon's start animation still runs. The companion on the free screen comes up
 * right then, and a start in an emulator that still has another game open is asked about straight away.
 * Through the root helper only (a quick size check every 0.4 s; the log itself is read only when it grew).
 */
object LaunchWatch {
    private var path: String? = null
    private var size = -1L
    private var running = false
    private var lastStamp: String? = null

    /** The last start Cocoon logged: app, when, and whether on the external (lower) screen ("External display: true"). */
    @Volatile private var wantPkg: String? = null
    @Volatile private var wantAt = 0L
    @Volatile private var wantLower = false
    @Volatile private var wantRom: String? = null

    /**
     * The screen Cocoon started [pkg] on (its log, last 60 s): the second screen for "External display: true",
     * else the top one; null when not known (no such start, or one screen only).
     */
    fun wantedDisplay(svc: HugminnService, pkg: String, rom: String? = null): Int? {
        if (pkg != wantPkg || System.currentTimeMillis() - wantAt > 60_000) return null
        // for a given game: only its own start counts (not the one before)
        if (rom != null && wantRom?.substringAfterLast('/') != rom.substringAfterLast('/')) return null
        val sec = Displays.second(svc) ?: return null
        return if (wantLower) sec.id else android.view.Display.DEFAULT_DISPLAY
    }

    fun start(svc: HugminnService) {
        if (running) return
        running = true
        Thread {
            while (running) {
                try {
                    waitForWrite(svc)
                    step(svc)
                } catch (_: InterruptedException) { break } catch (e: Throwable) { Crash.note(svc, e); Thread.sleep(5_000) }
            }
        }.apply { isDaemon = true; name = "hugminn-launchwatch" }.start()
    }

    fun stop() { running = false }

    /** inotifyd not there (or not working): back to looking every 0.4 s. */
    private var polling = false

    /**
     * Waits until Cocoon writes its log: the system tells at once (inotify, through the root helper; a
     * worker of its own waits), so the start is known within a few milliseconds instead of up to 0.4 s.
     */
    private fun waitForWrite(svc: HugminnService) {
        val p = path
        if (polling || p == null || !RootHelper.ready()) { Thread.sleep(400); return }
        val t0 = android.os.SystemClock.uptimeMillis()
        val out = Root.execLong("timeout 20 inotifyd - ${Root.quote(p)}:w 2>/dev/null | head -n 1", 25_000)
        val took = android.os.SystemClock.uptimeMillis() - t0
        if (out.isNullOrBlank() && took < 1_000) { polling = true; Glyphs.note("startlog: inotifyd fehlt – schaue alle 0,4 s") }
    }

    private fun step(svc: HugminnService) {
        if (!RootHelper.ready() || !CocoonSync.installed(svc)) return
        if (svc.getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return
        val p = path ?: Root.exec("ls /storage/*/Cocoon/launch_debug.log /storage/emulated/0/Cocoon/launch_debug.log 2>/dev/null | head -n1", 2_000)
            ?.trim()?.takeIf { it.startsWith("/") }?.also { path = it } ?: return
        val now = Root.exec("stat -c %s ${Root.quote(p)}", 1_500)?.trim()?.toLongOrNull() ?: return
        if (size < 0 || now < size) { size = now; return }          // first look, or a new log: from here on
        if (now == size) return
        // the new part: the start's lines, one per field, tab-separated in one line
        val out = Root.execLong("tail -c +${size + 1} ${Root.quote(p)} | grep -E 'Launch: |Game: |Player: |External display: |Resolved file: |ROM URI: |Intent: |Intent extras: ' | tr '\\n' '\\t'", 2_000) ?: return
        val lines = out.split('\t').map { it.trim() }.filter { it.isNotEmpty() }
        val launch = lines.lastOrNull { it.contains("Launch: ") }
        val resolved = lines.lastOrNull { it.contains("Resolved file: ") }
        // the start written only halfway: read the same part again in a moment
        if (launch != null && (resolved == null || lines.indexOf(resolved) < lines.indexOf(launch))) return
        size = now
        launch ?: return
        val stamp = launch.substringAfter('[').substringBefore(']')
        if (stamp == lastStamp) return
        lastStamp = stamp
        val pkg = lines.lastOrNull { it.contains("Player: ") }?.let { GameTitle.playerOf(it) } ?: return
        val rom = resolved!!.substringAfter("Resolved file: ").substringBefore(" (exists")
        val title = lines.lastOrNull { it.contains("Game: ") }?.substringAfter("Game: ")?.substringBefore(" | ")?.trim()
            ?: launch.substringAfter("Launch: ").trim('═', ' ')
        // ran already before this start (not just started by it): its process is older than the start
        val at = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).parse(stamp)?.time }.getOrNull() ?: System.currentTimeMillis()
        val started = Root.execLong("stat -c %Y /proc/\$(pidof -s ${Root.quote(pkg)}) 2>/dev/null", 3_000)?.trim()?.toLongOrNull()
        val alive = started != null && started * 1000 < at - 3_000
        // into the switcher's history, with everything needed to start it again
        val player = lines.lastOrNull { it.contains("Player: ") }
        val core = player?.substringAfter("Player: ")?.substringBeforeLast(" (")?.substringAfterLast(" - ", "")?.trim()?.ifEmpty { null }
        val intent = lines.lastOrNull { it.contains("Intent: ") && !it.contains("Intent extras") }?.substringAfter("Intent: ")
        fun field(k: String) = intent?.let { Regex("$k=([^,]+)").find(it)?.groupValues?.get(1)?.trim() }
        val comp = intent?.let { Regex("ComponentInfo\\{([^}]+)\\}").find(it)?.groupValues?.get(1) }
        // the screen Cocoon starts it on (two screens: the lower one is its "external display")
        wantPkg = pkg; wantAt = System.currentTimeMillis(); wantRom = rom
        wantLower = lines.lastOrNull { it.contains("External display: ") }?.substringAfter("External display: ")?.trim()?.startsWith("true") == true
        // a game started: its slot counts from 0 again, no fast forward
        ShortcutFeedback.restarted(svc, pkg)
        M64Layer.restarted(pkg)
        History.addGame(svc, History.Entry(pkg, rom, title, core, field("action"), field("data")?.takeIf { it != "null" }, comp,
            lines.lastOrNull { it.contains("Intent extras: ") }?.substringAfter("Intent extras: ")?.trim(),
            lines.lastOrNull { it.contains("ROM URI: ") }?.substringAfter("ROM URI: ")?.trim()))
        Glyphs.note("start erkannt: $title in $pkg${if (alive) " (lief schon)" else ""}")
        // where the companion goes during the start: a fresh start shows where Cocoon starts it; an emulator that
        // runs already changes the game itself and may stay on its screen – that screen then (its next window
        // event corrects it if it moves); RetroArch is restarted by Hugminn on Cocoon's screen (LaunchGuard)
        val want = wantedDisplay(svc, pkg)
        val startOn = if (alive && !RetroArch.isRa(pkg)) svc.lastScreenOf[pkg] else want
        Glyphs.note("start: Cocoon will $pkg auf #${want ?: "?"}${if (alive) ", läuft auf #${svc.lastScreenOf[pkg] ?: "?"}" else ""}")
        startOn?.let { CocoonArt.startScreen(pkg, it) }
        // a fresh start on the lower screen: the buttons follow the game there (they stay with the launcher's screen otherwise)
        val sec = Displays.second(svc)
        if (!alive && sec != null && want == sec.id) Thread { Displays.focusGame(svc, pkg, sec.id) }.start()
        if (!alive) StartTiming.started(svc, pkg, at)
        svc.ui.post {
            // RetroArch keeps its open game (asked about); the others load the new one themselves
            if (alive && RetroArch.isRa(pkg)) LaunchGuard.check(svc, pkg, now = true)
            // Dolphin & co. running: the Aufpasser stops this start, Hugminn asks (the old game is still the one in front)
            else if (alive && RaGuard.bridged(pkg)) Glyphs.note("start: $pkg läuft – Wechsel über Hugminn")
            else {
                // a fresh start: the game shows on the screen until the emulator is there (no Cocoon list in between)
                GameTitle.setKnown(pkg, rom, title)
                if (alive) CocoonSync.switched(svc, pkg, rom)
                CocoonArt.launching(svc, pkg)
            }
        }
    }
}
