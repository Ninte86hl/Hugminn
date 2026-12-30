package io.github.ninte86hl.hugminn

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The "Aufpasser": a small root helper that Android asks before every app start (its activity controller).
 * Test stage 1: it only watches and writes the starts to its log – it always says yes, nothing is blocked.
 *
 * Runs in its own process: `app_process` with Hugminn's APK as class path, started by [start].
 * If it dies, Android drops it by itself and every start goes on as normal.
 */
object RaGuard {
    const val LOG = "/data/local/tmp/hugminn-aufpasser.log"
    private const val DESCRIPTOR = "android.app.IActivityController"

    /** Started from Hugminn: (re)starts the helper as root. */
    fun start(ctx: Context) {
        val apk = ctx.applicationInfo.sourceDir
        Thread {
            // wait for Hugminn's own root helper (the firmware service only takes short commands)
            repeat(30) { if (!RootHelper.ready()) Thread.sleep(500) }
            // as a script file: the firmware service only takes short commands
            val sh = Root.script("aufpasser", START.replace("@PKG@", ctx.packageName))
            // leftovers of the RetroArch status test (test.634–638): waiting nc processes
            Root.exec("pkill -f '127.0.0.1 55355'", 3_000)
            val r = sh?.let { Root.execLong(it, 8_000) ?: Root.exec(it, 8_000) }
            Glyphs.note("aufpasser: gestartet → ${r?.trim()?.replace("\n", " | ") ?: "keine Antwort"}")
        }.start()
    }

    private val START = """
L=$LOG
pkill -f 'hugminn[.]RaGuard'; sleep 0.3
touch ${'$'}L; chmod 666 ${'$'}L
APK=${'$'}(pm path @PKG@ | head -n 1 | cut -d: -f2)
CLASSPATH="${'$'}APK" setsid app_process /system/bin io.github.ninte86hl.hugminn.RaGuard </dev/null >/dev/null 2>>${'$'}L &
sleep 1.5
echo "apk=${'$'}APK läuft=${'$'}(pgrep -f 'hugminn[.]RaGuard' | tr '\n' ' ') log=${'$'}(tail -n 2 ${'$'}L | tr '\n' ' ')"
""".trimIndent() + "\n"

    /** When the Aufpasser last said no (Hugminn's own check of Cocoon's start then stays quiet). */
    @Volatile var blockedAt = 0L

    /** Hugminn's side, after a no: RetroArch closed, then the game Cocoon wanted started by Hugminn. */
    fun takeOver(svc: HugminnService, pkg: String, rom: String?, core: String?, title: String?) {
        blockedAt = System.currentTimeMillis()
        if (rom.isNullOrBlank() || core.isNullOrBlank()) { Glyphs.note("aufpasser: Nein, aber Spiel/Core fehlt (rom=$rom core=$core)"); return }
        Glyphs.note("aufpasser: Nein zu Cocoon → schließe RetroArch, starte $title ($core)")
        Root.exec("am force-stop $pkg", 4_000)
        Thread.sleep(400)
        val r = LaunchGuard.startRa(svc, pkg, core, rom)
        GameTitle.setKnown(pkg, rom, title ?: rom.substringAfterLast('/'))
        blockedAt = System.currentTimeMillis()
        Glyphs.note("aufpasser: $title gestartet → $r")
    }

    @Volatile private var starting = 0L
    /**
     * Hugminn looks every 30 s whether the Aufpasser still runs (it can be ended from outside, e.g. when the home app
     * changes) and starts it again – one short root call.
     */
    fun watch(svc: HugminnService) {
        svc.ui.postDelayed(object : Runnable { override fun run() {
            if (System.currentTimeMillis() - starting > 20_000) Thread {
                if (Root.execNow("pgrep -f 'hugminn[.]RaGuard'").isNullOrBlank()) {
                    starting = System.currentTimeMillis()
                    Glyphs.note("aufpasser: lief nicht mehr – starte neu")
                    start(svc)
                }
            }.start()
            svc.ui.postDelayed(this, 30_000)
        } }, 30_000)
    }

    fun stop() { Thread { Root.exec("pkill -f 'hugminn[.]RaGuard'", 3_000) }.start() }

    /** Last lines of the helper's log, for the feedback report. */
    fun tail(): String = Root.exec("tail -n 40 $LOG 2>/dev/null", 3_000) ?: "(kein Log)"

    private fun log(s: String) = runCatching {
        val f = File(LOG)
        if (f.length() > 200_000) f.writeText("")
        f.appendText(SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date()) + " " + s + "\n")
    }

    /** The controller itself, answering Android's calls by hand (same layout as Android's own interface). */
    private class Controller : Binder() {
        init { attachInterface(null, DESCRIPTOR) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) { reply?.writeString(DESCRIPTOR); return true }
            return try {
                data.enforceInterface(DESCRIPTOR)
                when (code) {
                    1 -> { // activityStarting(Intent, String pkg): true = may start
                        val intent = if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data) else null
                        val pkg = data.readString()
                        intent?.setExtrasClassLoader(RaGuard::class.java.classLoader)
                        val full = if (pkg?.contains("retroarch") == true || pkg?.contains("cocoon") == true || pkg != null && bridged(pkg)) {
                            val ex = runCatching { intent?.extras?.let { b -> b.keySet().joinToString { k -> "$k=${b.get(k)}" } } }
                                .getOrElse { "(nicht lesbar: $it)" }
                            " · data=${intent?.dataString} · flags=0x${Integer.toHexString(intent?.flags ?: 0)} · extras: $ex"
                        } else ""
                        log("start → $pkg · ${intent?.component?.className ?: intent?.action}$full")
                        val ok = decide(pkg, intent?.component?.className)
                        // a bridged emulator opens its game screen by itself (a game picked in its own list): tell Hugminn
                        // the game, for the switcher's history (melonDS keeps no file open – this is the only place to see it)
                        if (ok && pkg != null && bridged(pkg) && intent?.component?.className?.let { Regex("(Emulation|Emulator)Activity$|joey64[.]GameStart$").containsMatchIn(it) } == true)
                            runCatching { romIn(intent) }.getOrNull()?.let { tellInternal(pkg, it) }
                        reply?.writeNoException(); reply?.writeInt(if (ok) 1 else 0)
                    }
                    2 -> { data.readString(); reply?.writeNoException(); reply?.writeInt(1) }   // activityResuming
                    3 -> { reply?.writeNoException(); reply?.writeInt(1) }                       // appCrashed: normal handling
                    4 -> { reply?.writeNoException(); reply?.writeInt(0) }                       // appEarlyNotResponding
                    5 -> { // appNotResponding(processName, pid, stats): the emulator Hugminn froze → keep waiting (no dialog)
                        val proc = data.readString()
                        val frozen = runCatching { File(FROZEN).takeIf { System.currentTimeMillis() - it.lastModified() < 600_000 }?.readText()?.trim() }.getOrNull()
                        val wait = frozen != null && frozen.isNotEmpty() && proc?.startsWith(frozen) == true
                        log("reagiert nicht: $proc${if (wait) " → eingefroren von Hugminn, weiter warten" else ""}")
                        reply?.writeNoException(); reply?.writeInt(if (wait) 1 else 0)
                    }
                    6 -> { reply?.writeNoException(); reply?.writeInt(-1) }                      // systemNotResponding: normal handling
                    else -> return super.onTransact(code, data, reply, flags)
                }
                true
            } catch (t: Throwable) {
                log("fehler bei $code: $t"); reply?.writeNoException(); reply?.writeInt(if (code in 4..6) (if (code == 6) -1 else 0) else 1); true
            }
        }
    }

    private var keep: Binder? = null

    /** Hugminn's own start of RetroArch: it touches this file just before (it decided itself already). */
    const val PASS = "/data/local/tmp/hugminn-pass"
    /** The emulator Hugminn froze (app list open): its package – the Aufpasser keeps Android waiting for it. */
    const val FROZEN = "/data/local/tmp/hugminn-frozen"
    const val ACTION_BLOCKED = "io.github.ninte86hl.hugminn.AUFPASSER_BLOCKED"
    /** A game start that goes through (ES-DE's script knows the game): the companion shows it at once. */
    const val ACTION_LAUNCH = "io.github.ninte86hl.hugminn.AUFPASSER_LAUNCH"
    /** A bridged emulator started a game screen itself (its own game list): the game for the switcher's history. */
    const val ACTION_INTERNAL = "io.github.ninte86hl.hugminn.AUFPASSER_INTERNAL"

    private val romEnd = Regex("""\.(?:nds|zip|7z|3ds|cci|cia|cxi|3dsx|iso|rvz|gcm|gcz|wbfs|ciso|wia|z64|n64|v64|ndd|d64)$""", RegexOption.IGNORE_CASE)
    private val romRx = Regex("""((?:content://|/storage/|/sdcard/|/mnt/)[^\s,;)\]}]+?\.(?:nds|zip|7z|3ds|cci|cia|cxi|3dsx|app|iso|rvz|gcm|gcz|wbfs|ciso|wia|elf|dol|nkit\.iso|z64|n64|v64|ndd|d64))(?=[\s,;)\]}]|$)""", RegexOption.IGNORE_CASE)

    /** The game file in a start: its data, else any extra that names one (strings and the text of objects). */
    private fun romIn(intent: Intent): String? {
        // the start's own file: taken whole (names with brackets – "(Europe)" – end the pattern below early)
        intent.dataString?.let { d -> if (romEnd.containsMatchIn(d)) return d; romRx.find(d)?.let { return it.groupValues[1] } }
        val b = intent.extras ?: return null
        val txt = b.keySet().joinToString(" ") { k -> "$k=${runCatching { b.get(k) }.getOrNull()}" }
        return romRx.find(txt)?.groupValues?.get(1)
    }

    private fun tellInternal(pkg: String, rom: String) = Thread { runCatching {
        log("  → Spiel im Emulator: $rom")
        ProcessBuilder("am", "broadcast", "-a", ACTION_INTERNAL, "-p", "io.github.ninte86hl.hugminn", "--es", "pkg", pkg, "--es", "rom", rom)
            .redirectErrorStream(true).start().waitFor()
    } }.start()

    /** Tells Hugminn the game ES-DE's script reported for this start (off the Aufpasser's thread). */
    private fun tellLaunch(pkg: String) = Thread { runCatching {
        val c = esdeScriptLast() ?: return@runCatching
        if (c.rom.isEmpty()) return@runCatching
        ProcessBuilder("am", "broadcast", "-a", ACTION_LAUNCH, "-p", "io.github.ninte86hl.hugminn", "--es", "pkg", pkg,
            "--es", "rom", c.rom, "--es", "title", c.title ?: "").redirectErrorStream(true).start().waitFor()
    } }.start()
    const val ACTION_PARKED = "io.github.ninte86hl.hugminn.AUFPASSER_PARKED"
    /** A launcher Hugminn doesn't know started a game while RetroArch still has one: RetroArch keeps the old game – Hugminn says so. */
    const val ACTION_STUCK = "io.github.ninte86hl.hugminn.AUFPASSER_STUCK"
    @Volatile private var stuckAt = 0L

    /** Hugminn itself starts RetroArch now (back to the game, its menu …): the Aufpasser lets it through. */
    fun pass() { Root.execNow("touch $PASS") }

    /**
     * Stage 1: a start of RetroArch's game screen while RetroArch already has a game loaded and Cocoon asks for
     * another one → no (Hugminn then closes RetroArch and starts the new game itself). Anything unsure → yes.
     */
    private fun decide(pkg: String?, cls: String?): Boolean {
        // RetroArch opened as an app (its icon in the launcher), not by Hugminn, while a game is parked in it:
        // no – Hugminn says so and asks (carry on, or close the game for RetroArch's own menu)
        if (pkg != null && pkg.contains("retroarch") && cls?.endsWith("MainMenuActivity") == true) return runCatching {
            val pass = File(PASS).lastModified()
            if (pass > 0 && System.currentTimeMillis() - pass < 5_000) { log("  → ja: Start von Hugminn"); return true }
            if (launcherLast() != null) return true   // a game start from a known launcher goes this way too
            val pids = pidsOf(pkg)
            val loaded = pids.isNotEmpty() && pids.any { p -> runCatching { File("/proc/$p/maps").useLines { l -> l.any { it.contains("_libretro") } } }.getOrDefault(false) }
            if (!loaded) { log("  → ja: RetroArch-App, kein Spiel geparkt"); return true }
            val cur = raCurrent(pkg)
            log("  → NEIN: RetroArch als App geöffnet, geparkt: ${cur ?: "ein Spiel"}")
            Thread { runCatching {
                ProcessBuilder("am", "broadcast", "-a", ACTION_PARKED, "-p", "io.github.ninte86hl.hugminn", "--es", "pkg", pkg, "--es", "rom", cur ?: "")
                    .redirectErrorStream(true).start().waitFor()
            } }.start()
            false
        }.getOrElse { log("  → ja: Fehler $it"); true }
        // emulators bridged like RetroArch (Dolphin): a start from Cocoon while the emulator runs → no; Hugminn asks,
        // closes it and starts the new game itself on the screen Cocoon wanted (Dolphin fails moving a running game)
        if (pkg != null && bridged(pkg) && cls != null && bridgedEntry.containsMatchIn(cls.substringAfterLast('.'))) return runCatching {
            // not running: a fresh start goes through – and the emulator's own next step of it (its game screen) too
            if (pidsOf(pkg).isEmpty()) {
                runCatching { launcherLast() }.getOrNull()?.takeIf { it.rom.isNotEmpty() }?.let { handled = it.stamp }
                log("  → ja: $pkg läuft nicht"); return true
            }
            // a fresh start from Cocoon not answered yet: Cocoon's, even right after one of Hugminn's own starts
            // (Cocoon or ES-DE – ES-DE can't close a running game itself, so the question matters most there)
            var c = runCatching { launcherLast() }.getOrNull()
            val pass = File(PASS).lastModified()
            val ours = pass > 0 && System.currentTimeMillis() - pass < 5_000
            var tries = 0
            while (c == null && !ours && tries++ < 8) { Thread.sleep(100); c = runCatching { launcherLast() }.getOrNull() }
            if (c == null || c.rom.isEmpty()) { log("  → ja: ${if (ours) "Start von Hugminn" else if (c == null) "kein frischer Cocoon-Start" else "dieser Start wurde schon behandelt"}"); return true }
            handled = c.stamp
            log("  → NEIN: $pkg läuft, ${c.from} will ${c.rom} – Hugminn übernimmt")
            Thread { runCatching {
                ProcessBuilder("am", "broadcast", "-a", ACTION_BLOCKED, "-p", "io.github.ninte86hl.hugminn", "--es", "pkg", pkg,
                    "--es", "rom", c.rom, "--es", "core", "", "--es", "title", c.title ?: "").redirectErrorStream(true).start().waitFor()
            } }.start()
            false
        }.getOrElse { log("  → ja: Fehler $it"); true }
        if (pkg == null || !pkg.contains("retroarch") || cls?.endsWith("RetroActivityFuture") != true) return true
        return runCatching {
            val pass = File(PASS).lastModified()
            if (pass > 0 && System.currentTimeMillis() - pass < 5_000) { log("  → ja: Start von Hugminn"); return true }
            val pids = pidsOf(pkg)
            if (pids.isEmpty()) { log("  → ja: RetroArch weg"); tellLaunch(pkg); return true }
            val loaded = pids.any { p -> runCatching { File("/proc/$p/maps").useLines { l -> l.any { it.contains("_libretro") } } }.getOrDefault(false) }
            if (!loaded) { log("  → ja: RetroArch inaktiv (kein Spiel geladen)"); tellLaunch(pkg); return true }
            // the launcher may write its start log a moment after asking for the start: look again for up to 0.8 s
            var c = launcherLast()
            var tries = 0
            while (c == null && tries++ < 8) { Thread.sleep(100); c = launcherLast() }
            if (c == null) log("  (ES-DE: $esdeWhy)")
            if (c == null || c.rom.isEmpty()) {
                if (c != null) { log("  → ja: dieser Start wurde schon behandelt"); return true }
                // a launcher Hugminn can't read: the start goes through, RetroArch keeps its old game – Hugminn tells the user
                val cur = raCurrent(pkg)
                log("  → ja: unbekannter Launcher (kein lesbares Startprotokoll) – Hinweis, RetroArch hat ${cur ?: "ein Spiel"}")
                if (System.currentTimeMillis() - stuckAt > 10_000) {
                    stuckAt = System.currentTimeMillis()
                    Thread { runCatching {
                        Thread.sleep(600)
                        ProcessBuilder("am", "broadcast", "-a", ACTION_STUCK, "-p", "io.github.ninte86hl.hugminn", "--es", "pkg", pkg, "--es", "rom", cur ?: "")
                            .redirectErrorStream(true).start().waitFor()
                    } }.start()
                }
                return true
            }
            val next = c.rom
            val cur = raCurrent(pkg)
            if (cur != null && cur.substringAfterLast('/') == next.substringAfterLast('/')) { log("  → ja: gleiches Spiel ($cur)"); return true }
            // ES-DE's script knows no core: Hugminn finds it before starting the game (ES-DE's log, RetroArch's history)
            if (c.core == null && c.from != "ES-DE") { log("  → ja: Core nicht lesbar (Hugminn könnte nicht übernehmen)"); return true }
            handled = c.stamp
            log("  → NEIN: RetroArch hat ${cur ?: "ein Spiel"} geladen, ${c.from} will $next (${c.core})")
            Thread { runCatching {
                ProcessBuilder("am", "broadcast", "-a", ACTION_BLOCKED, "-p", "io.github.ninte86hl.hugminn", "--es", "pkg", pkg,
                    "--es", "rom", c.rom, "--es", "core", c.core ?: "", "--es", "title", c.title ?: "").redirectErrorStream(true).start().waitFor()
            } }.start()
            false
        }.getOrElse { log("  → ja: Fehler $it"); true }
    }

    /** Emulators whose game change goes through Hugminn (question, close, start anew): Dolphin for now. */
    fun bridged(pkg: String) = pkg.startsWith("org.dolphinemu") || pkg.contains("azahar") || pkg.startsWith("org.citra") ||
        pkg.startsWith("me.magnum.melon") || pkg.startsWith("org.mupen64plusae") || pkg.startsWith("com.joeysretro.joey64") ||
        pkg.startsWith("org.thread3d")

    /** Their screens a launcher starts: Dolphin/Azahar MainActivity → EmulationActivity, melonDS DefaultIcon (alias) → EmulatorActivity. */
    // (M64Plus AE: launchers start SplashActivity, it goes on to GalleryActivity and GameActivity)
    private val bridgedEntry = Regex("^(MainActivity|EmulationActivity|DefaultIcon|EmulatorActivity|SplashActivity|GalleryActivity|GameActivity|LaunchActivity)$")

    private fun pidsOf(pkg: String): List<String> =
        File("/proc").list()?.filter { it.all(Char::isDigit) }?.filter { p ->
            runCatching { File("/proc/$p/cmdline").readText().substringBefore('\u0000').startsWith(pkg) }.getOrDefault(false)
        } ?: emptyList()

    private val cocoonLogs: List<File> by lazy {
        ((File("/storage").listFiles()?.toList() ?: emptyList()) + File("/storage/emulated/0") + (File("/mnt/media_rw").listFiles()?.toList() ?: emptyList()))
            .map { File(it, "Cocoon/launch_debug.log") }.filter { it.exists() }
    }

    /** A game start read from a launcher's own start log; [rom] empty = a start that already got its answer. */
    private class CocoonStart(val rom: String, val core: String?, val title: String?, val stamp: String, val from: String = "Cocoon")

    // looked up each time (cheap): ES-DE may be set up or its card put in after the Aufpasser started
    private val esdeLogs: List<File> get() =
        ((File("/storage").listFiles()?.toList() ?: emptyList()) + File("/storage/emulated/0") + (File("/mnt/media_rw").listFiles()?.toList() ?: emptyList()))
            .map { File(it, "ES-DE/logs/es_log.txt") }.filter { it.exists() }

    /** The newest fresh game start of a launcher Hugminn can read (Cocoon, ES-DE), or null. */
    /** ES-DE's start script (EsdeScript): time, game file, name, system – written right before ES-DE starts the game. */
    private fun esdeScriptLast(): CocoonStart? {
        val f = esdeLogs.map { File(it.parentFile, "hugminn_game_start.txt") }.filter { it.exists() }.maxByOrNull { it.lastModified() } ?: return null
        val l = f.readLines()
        val at = l.getOrNull(0)?.trim()?.toLongOrNull() ?: return null
        val age = System.currentTimeMillis() / 1000 - at
        if (age > 15 || age < -5) { esdeWhy = "Skript: letzter Start vor $age s"; return null }
        // ES-DE hands the arguments on shell-escaped ("F-Zero\\ \\(Europe\\).zip"): back to the plain name
        fun plain(v: String?) = v?.trim()?.trim('"')?.replace(Regex("""\\(.)"""), "$1")?.ifBlank { null }
        val rom = plain(l.getOrNull(1)) ?: return null
        val stamp = "esde-skript $at $rom"
        if (stamp == handled) return CocoonStart("", null, null, stamp, "ES-DE")
        // the core is in ES-DE's own log once it is written (a moment later) – Hugminn looks it up when needed
        val core = runCatching { esdeLast() }.getOrNull()?.takeIf { it.rom.substringAfterLast('/') == rom.substringAfterLast('/') }?.core
        esdeWhy = "Skript gelesen: ${plain(l.getOrNull(2))}"
        return CocoonStart(rom, core, plain(l.getOrNull(2)), stamp, "ES-DE")
    }

    private fun launcherLast(): CocoonStart? = runCatching { esdeScriptLast() }.getOrNull() ?: listOfNotNull(
        runCatching { cocoonLast() }.getOrNull()?.let { it to (cocoonLogs.maxOfOrNull { f -> f.lastModified() } ?: 0L) },
        runCatching { esdeLast() }.getOrNull()?.let { it to System.currentTimeMillis() },
    ).maxByOrNull { it.second }?.first

    /** Why the last look at ES-DE's log found no start (written to the Aufpasser's log). */
    @Volatile private var esdeWhy = "nicht angesehen"

    /**
     * ES-DE's game start in the last 15 seconds (es_log.txt: "Launching game …", the LIBRETRO and ROM extras).
     * Fresh by the time in the line itself, not the file's time: on the SD card (FUSE) that time can lag behind.
     */
    private fun esdeLast(): CocoonStart? {
        if (esdeLogs.isEmpty()) { esdeWhy = "kein es_log.txt gefunden"; return null }
        val now = System.currentTimeMillis()
        val fmt = SimpleDateFormat("yyyy MMM d HH:mm:ss", Locale.ENGLISH)
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        fun timeOf(line: String): Long? = Regex("^([A-Z][a-z]{2})\\s+(\\d{1,2}) (\\d{2}:\\d{2}:\\d{2})").find(line)?.let { m ->
            runCatching { fmt.parse("$year ${m.groupValues[1]} ${m.groupValues[2]} ${m.groupValues[3]}")?.time }.getOrNull()
        }
        // the newest start over all copies of the log (the same file can be seen under /storage and /mnt/media_rw)
        val found = esdeLogs.mapNotNull { f ->
            runCatching {
                val tail = java.io.RandomAccessFile(f, "r").use { r -> val n = r.length(); val from = maxOf(0L, n - 6_000); r.seek(from); ByteArray((n - from).toInt()).also { r.readFully(it) } }.toString(Charsets.UTF_8)
                val line = tail.lines().lastOrNull { it.contains("Launching game \"") } ?: return@runCatching null
                Triple(tail, line, timeOf(line) ?: f.lastModified())
            }.getOrNull()
        }.maxByOrNull { it.third }
        if (found == null) { esdeWhy = "kein Spielstart im Log (${esdeLogs.joinToString { it.path }})"; return null }
        val (tail, line, at) = found
        val age = (now - at) / 1000
        if (age > 15 || age < -60) { esdeWhy = "letzter Start vor $age s: ${line.substringAfter("Launching game ").take(60)}"; return null }
        val stamp = "esde $line"
        val block = tail.substringAfterLast("Launching game \"")
        // an Android app started from ES-DE (RetroArch itself among them): no game
        if (block.contains("Game entry is an Android app")) { esdeWhy = "Android-App gestartet"; return null }
        if (stamp == handled) return CocoonStart("", null, null, stamp, "ES-DE")
        val title = block.substringBefore('"')
        val lines = block.lines()
        fun extra(name: String): String? {
            val i = lines.indexOfFirst { it.trimEnd().endsWith("Extra name: $name") }
            return if (i < 0) null else lines.getOrNull(i + 1)?.substringAfter("Extra value: ", "")?.trim()?.ifBlank { null }
        }
        val rom = lines.lastOrNull { it.contains("%ROM% expanded: ") }?.substringAfter("%ROM% expanded: ")?.trim()
            ?: extra("ROM")?.takeUnless { it.contains('%') }
        if (rom == null) { esdeWhy = "Start ohne Spieldatei (noch nicht fertig geschrieben?): $title"; return null }
        val core = extra("LIBRETRO")?.substringAfterLast('/')?.substringBefore("_libretro")?.ifBlank { null }
        esdeWhy = "gelesen: $title"
        return CocoonStart(rom, core, title, stamp, "ES-DE")
    }
    /** Cocoon's start that already got its no (a second try of the same start – e.g. RetroArch's own menu – passes). */
    @Volatile private var handled: String? = null

    /** Cocoon's start in the last 5 seconds (its launch log) that was not handled yet, or null. */
    private fun cocoonLast(): CocoonStart? {
        val f = cocoonLogs.maxByOrNull { it.lastModified() } ?: return null
        if (System.currentTimeMillis() - f.lastModified() > 5_000) return null
        val tail = java.io.RandomAccessFile(f, "r").use { r -> val n = r.length(); val from = maxOf(0L, n - 6_000); r.seek(from); ByteArray((n - from).toInt()).also { r.readFully(it) } }.toString(Charsets.UTF_8)
        val block = tail.substringAfterLast("══════ Launch: ", "")
        val stamp = tail.lines().lastOrNull { it.contains("══════ Launch: ") }?.substringBefore("]") ?: return null
        if (stamp == handled) return CocoonStart("", null, null, stamp)
        val rom = block.lines().lastOrNull { it.contains("{file.path} → ") }?.substringAfter("{file.path} → ")?.trim() ?: return null
        val core = block.lines().firstOrNull { it.contains("Player: ") }?.let { coreOfPlayer(it) }
        val title = block.lines().firstOrNull { it.contains("Game: ") }?.substringAfter("Game: ")?.substringBefore(" | ")?.trim()
        return CocoonStart(rom, core, title, stamp)
    }

    /**
     * The RetroArch core in a Cocoon start log's player line, in either form Cocoon writes:
     * "Player: RetroArch (64 bits) - mesen (com.retroarch.aarch64/…)" (before) and
     * "Player: fceumm (RA64) (com.retroarch.aarch64/…)" (since Dec 2026, Michel's log 30.12.).
     */
    fun coreOfPlayer(line: String): String? {
        val p = line.substringAfter("Player: ").substringBeforeLast(" (").trim()
        val core = if (p.contains(" - ")) p.substringAfterLast(" - ") else p.substringBefore(" (")
        return core.trim().takeIf { it.isNotEmpty() && !it.equals("RetroArch", true) && !it.contains(' ') }
    }

    /** RetroArch's newest history entry (what it loaded last). */
    private fun raCurrent(pkg: String): String? = listOf(
        "/storage/emulated/0/Android/data/$pkg/files/playlists/builtin/content_history.lpl", "/storage/emulated/0/RetroArch/playlists/builtin/content_history.lpl",
        "/data/data/$pkg/playlists/builtin/content_history.lpl", "/storage/emulated/0/Android/data/$pkg/files/playlists/content_history.lpl",
        "/data/media/0/Android/data/$pkg/files/playlists/builtin/content_history.lpl").map(::File).firstOrNull { it.exists() }
        ?.let { runCatching { org.json.JSONObject(it.readText()).getJSONArray("items").optJSONObject(0)?.optString("path")?.substringBefore('#') }.getOrNull() }

    /** Entry point of the helper process. */
    @JvmStatic
    fun main(args: Array<String>) {
        log("== Aufpasser startet (uid ${android.os.Process.myUid()}, Stufe 1 – sagt Nein bei RetroArch mit anderem Spiel)")
        try {
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java).invoke(null, "activity") as IBinder
            val am = Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            val ctrlCls = Class.forName("android.app.IActivityController")
            keep = Controller()
            val ctrl = Class.forName("android.app.IActivityController\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, keep)
            am.javaClass.getMethod("setActivityController", ctrlCls, Boolean::class.javaPrimitiveType).invoke(am, ctrl, false)
            log("angemeldet – wartet auf Starts")
            // only one such watcher can exist: another app (e.g. a launcher) may take the place – take it back every 3 s
            val h = android.os.Handler(Looper.getMainLooper())
            var n = 0
            val again = object : Runnable { override fun run() {
                runCatching { am.javaClass.getMethod("setActivityController", ctrlCls, Boolean::class.javaPrimitiveType).invoke(am, ctrl, false) }
                    .onFailure { log("erneut anmelden fehlgeschlagen: ${it.cause ?: it}") }
                if (++n % 200 == 0) log("lebt noch (${n * 3} s)")
                h.postDelayed(this, 3_000)
            } }
            h.postDelayed(again, 3_000)
            Looper.loop()
        } catch (t: Throwable) {
            log("Anmeldung fehlgeschlagen: ${t.cause ?: t}")
        }
    }
}
