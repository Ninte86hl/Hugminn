package io.github.ninte86hl.hugminn

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File

/**
 * Cocoon (launcher, rip.moth.cocoonshell) works with Hugminn:
 * - Hugminn records how long games run – also two at once on two screens, which Cocoon's own tracking
 *   cannot – and hands the sessions to Cocoon's play log ([CocoonDbTool], as root).
 * - The unused screen is dimmed with the running game's artwork from Cocoon's media folder ([CocoonArt]).
 * Cocoon's own "Game Session" should be off then, or sessions would count twice.
 */
object CocoonSync {
    const val PKG = "rip.moth.cocoonshell"

    fun installed(ctx: android.content.Context) = runCatching { ctx.packageManager.getPackageInfo(PKG, 0) }.isSuccess

    /** A game being played: emulator, game file, when it started, how long it was on screen. */
    private class Session(val pkg: String, val rom: String, val start: Long) {
        var activeMs = 0L
        var lastSeen = start
    }

    private val open = HashMap<String, Session>()
    private var lastTick = 0L
    private var lastRomCheck = HashMap<String, Long>()
    @Volatile private var busy = false
    private var lastHiddenCheck = 0L

    private fun queueFile(ctx: android.content.Context) = File(ctx.filesDir, "cocoon_queue.txt")

    /** Every few seconds from the service (main thread): which games are on screen, sessions start and end. */
    fun tick(svc: HugminnService) {
        if (!svc.prefs.cocoonSessions || !Root.available()) { open.clear(); return }
        val now = System.currentTimeMillis()
        val step = (now - lastTick).coerceIn(0, 10_000)
        lastTick = now
        // games visible on the screens (an open switcher or Control Center keeps the game behind it)
        val shown = buildSet {
            svc.topAppOn(android.view.Display.DEFAULT_DISPLAY)?.let { add(it) }
            Displays.second(svc)?.let { d -> svc.topAppOn(d.id)?.let { add(it) } }
        }.filter { Apps.typeOf(it) != AppType.APP }
        for (pkg in shown) open[pkg]?.let { it.activeMs += step; it.lastSeen = now }
        if (busy || RetroArch.quitting) return
        // closed games are noticed every 6 s: the root queue is shared with everything else
        if (now - lastHiddenCheck < 6_000 && shown.all { it in open && now - (lastRomCheck[it] ?: 0) <= 60_000 }) return
        lastHiddenCheck = now
        val starting = shown.filter { it !in open || now - (lastRomCheck[it] ?: 0) > 60_000 }
        val hidden = open.keys.filter { it !in shown }
        if (starting.isEmpty() && hidden.isEmpty()) return
        busy = true
        Thread {
            try {
                // new games, and every minute: still the same game? (a new game in the same emulator ends the old session)
                for (pkg in starting) {
                    lastRomCheck[pkg] = System.currentTimeMillis()
                    GameTitle.current(pkg)
                    val rom = GameTitle.romPaths[pkg] ?: continue
                    svc.ui.post {
                        val s = open[pkg]
                        if (s == null) { open[pkg] = Session(pkg, rom, System.currentTimeMillis()); Glyphs.note("cocoon: Sitzung beginnt $pkg ${rom.substringAfterLast('/')}") }
                        else if (s.rom != rom) { finish(svc, s); open[pkg] = Session(pkg, rom, System.currentTimeMillis()) }
                    }
                }
                // games out of sight: closed? (the process is gone)
                for (pkg in hidden) {
                    val alive = !Root.exec("pidof ${Root.quote(pkg)}").isNullOrBlank()
                    if (!alive) svc.ui.post { open.remove(pkg)?.let { finish(svc, it) } }
                }
            } finally { busy = false }
        }.start()
    }

    /**
     * The game in [pkg] changed to [rom] (game change, or an emulator that loads the next game itself): the old
     * session ends now with the minutes it was played and goes to Cocoon, the new one starts counting.
     */
    fun switched(svc: HugminnService, pkg: String, rom: String) {
        if (!svc.prefs.cocoonSessions) return
        val now = System.currentTimeMillis()
        open[pkg]?.takeIf { it.rom != rom }?.let { finish(svc, it); open.remove(pkg) }
        if (open[pkg] == null) { open[pkg] = Session(pkg, rom, now); Glyphs.note("cocoon: Sitzung beginnt $pkg ${rom.substringAfterLast('/')} (Wechsel)") }
        lastRomCheck[pkg] = now
    }

    private val statsCache = HashMap<String, Pair<Long, Triple<Int, Int, Int>?>>()

    /**
     * Today, total (minutes) and sessions this week for the game [pkg] runs, from Cocoon's database plus
     * the running session. Cached a minute; [ready] when a fresh value has come in.
     */
    fun statsOf(svc: HugminnService, pkg: String, ready: () -> Unit): Triple<Int, Int, Int>? {
        val rom = GameTitle.romPaths[pkg] ?: return null
        return statsOfRom(svc, rom, playedMinutes(pkg) ?: 0, ready)
    }

    /** Play time of a game file from Cocoon (today, total, sessions this week) plus [running] minutes of now. */
    fun statsOfRom(svc: HugminnService, rom: String, running: Int, ready: () -> Unit): Triple<Int, Int, Int>? {
        val now = System.currentTimeMillis()
        val cached = statsCache[rom]
        if (cached == null || now - cached.first > 60_000) {
            statsCache[rom] = now to cached?.second
            if (RootHelper.ready()) Thread {
                val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
                val q = listOf(rom.substringAfterLast('/'), rom.substringBeforeLast('/').substringAfterLast('/').lowercase(), day, (now - 7 * 86_400_000L).toString()).joinToString("\n")
                val r = RootHelper.call(RootHelper.OP_COCOON_STATS, q, 5_000)?.second?.trim()?.split(' ')?.mapNotNull { it.toIntOrNull() }
                if (r != null && r.size == 3) svc.ui.post { statsCache[rom] = System.currentTimeMillis() to Triple(r[0], r[1], r[2]); ready() }
            }.start()
        }
        val base = statsCache[rom]?.second
        return if (base == null && running == 0) null else Triple((base?.first ?: 0) + running, (base?.second ?: 0) + running, base?.third ?: 0)
    }

    /** Minutes the game of [pkg] has been played in this session (null: no session). */
    fun playedMinutes(pkg: String): Int? = open[pkg]?.let { (it.activeMs / 60_000).toInt() }

    /** A session ended: into the queue (at least a minute played), then on to Cocoon. */
    private fun finish(svc: HugminnService, s: Session) {
        val minutes = ((s.activeMs + 30_000) / 60_000).toInt()
        Glyphs.note("cocoon: Sitzung endet ${s.rom.substringAfterLast('/')} · ${s.activeMs / 1000} s")
        if (minutes < 1) return
        add(svc, s.pkg, s.rom, s.start, s.lastSeen, minutes)
    }

    /** One session for Cocoon: kept in Hugminn's queue until Cocoon has it. */
    fun add(svc: HugminnService, pkg: String, rom: String, start: Long, end: Long, minutes: Int) {
        val tz = java.util.TimeZone.getDefault().getOffset(start) / 60_000
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(start))
        val file = rom.substringAfterLast('/')
        val platform = rom.substringBeforeLast('/').substringAfterLast('/').lowercase()
        val line = listOf(file, platform, pkg, start, end, minutes, day, tz).joinToString("\t")
        synchronized(this) { queueFile(svc).appendText(line + "\n") }
        flush(svc)
    }

    /** Writes the queue into Cocoon's database, in the order the games ended (background, root). */
    fun flush(svc: HugminnService, then: ((String) -> Unit)? = null) = Thread {
        synchronized(this) {
            val q = queueFile(svc)
            val lines = runCatching { q.readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }
            if (lines.isEmpty()) { then?.invoke("nichts zu schreiben"); return@Thread }
            // next to the root scripts: the root command itself stays short (long ones come back empty)
            val job = File(File(svc.filesDir, "root-scripts").apply { mkdirs() }, "cocoon_job.txt")
            job.writeText((listOf(svc.applicationInfo.sourceDir) + lines).joinToString("\n"))
            job.setReadable(true, false)
            val out = if (RootHelper.ready()) {
                // the helper writes directly (it is root and has the database classes): backup first, owner back after
                val pre = Root.execLong(BACKUP, 30_000).orEmpty()
                val res = RootHelper.call(RootHelper.OP_COCOON, (listOf("-") + lines).joinToString("\n"), 30_000)?.second.orEmpty()
                Root.execLong("O=${'$'}(stat -c %u /data/data/$PKG); chown ${'$'}O:${'$'}O /data/data/$PKG/databases/*", 5_000)
                pre + "\n" + res
            } else {
                val cmd = Root.script("cocoonwrite", SCRIPT) ?: return@Thread
                Root.execLong(cmd, 60_000) ?: ""
            }
            out.lines().filter { it.isNotBlank() }.forEach { Glyphs.note("cocoon: ${it.take(200)}") }
            // written or not found in Cocoon: out of the queue; errors stay for the next attempt
            val done = out.lines().mapNotNull { l -> Regex("^(OK|MISS) (\\d+)").find(l)?.groupValues?.get(2)?.toIntOrNull() }.toSet()
            q.writeText(lines.filterIndexed { i, _ -> i !in done }.joinToString("") { it + "\n" })
            job.delete()
            then?.invoke(out.lines().filter { it.startsWith("OK") || it.startsWith("MISS") || it.startsWith("ERR") }.joinToString("\n").ifBlank { out.takeLast(200) })
        }
    }.start()

    /** Root: Cocoon's database to the SD card, once a day. */
    private val BACKUP = """
D=/data/data/$PKG/databases
for c in /storage/*-*/Cocoon /storage/emulated/0/Cocoon; do [ -d "${'$'}c" ] || continue
  B="${'$'}c/hugminn-backup/${'$'}(date +%Y%m%d)"
  [ -d "${'$'}B" ] || { mkdir -p "${'$'}B" && cp ${'$'}D/cocoon_db* "${'$'}B/" && echo "Sicherung ${'$'}B"; }
  break
done
""".trimIndent()

    /** Root: a backup once a day, then Hugminn's own [CocoonDbTool] through app_process; owner back to Cocoon. */
    private val SCRIPT = """
P=/data/data/$PKG
D=${'$'}P/databases
J="${'$'}(dirname "${'$'}0")/cocoon_job.txt"
APK=${'$'}(sed -n 1p "${'$'}J")
for c in /storage/*-*/Cocoon /storage/emulated/0/Cocoon; do [ -d "${'$'}c" ] || continue
  B="${'$'}c/hugminn-backup/${'$'}(date +%Y%m%d)"
  [ -d "${'$'}B" ] || { mkdir -p "${'$'}B" && cp ${'$'}D/cocoon_db* "${'$'}B/" && echo "Sicherung ${'$'}B"; }
  break
done
O=${'$'}(stat -c %u ${'$'}P)
CLASSPATH="${'$'}APK" app_process /system/bin io.github.ninte86hl.hugminn.CocoonDbTool "${'$'}J" 2>&1 | tail -n 40
chown ${'$'}O:${'$'}O ${'$'}D/* 2>/dev/null
""".trimIndent() + "\n"
}

/**
 * Runs as root through app_process (no app context): writes the sessions of a job file into Cocoon's
 * database the way Cocoon writes its own (game_sessions + the game's totals). Line 1 of the job is the
 * APK, every further line one session: file, system, emulator, start, end, minutes, day, UTC offset.
 * Answers "OK n", "MISS n" (game unknown to Cocoon) or "ERR n …" per session (n counts from 0).
 */
object CocoonDbTool {
    @JvmStatic
    fun main(args: Array<String>) = print(run(File(args[0]).readLines()))

    /**
     * Play time of one game from Cocoon's database (read only): lines file, system, today's day, a week
     * ago in ms → "today total times-this-week" in minutes / count, empty when Cocoon does not know it.
     */
    fun stats(lines: List<String>): String {
        val (file, platform, day) = Triple(lines[0], lines[1], lines[2])
        val weekAgo = lines[3].toLong()
        val db = android.database.sqlite.SQLiteDatabase.openDatabase("/data/data/${CocoonSync.PKG}/databases/cocoon_db", null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
        try {
            val g = db.rawQuery("SELECT id, playTimeMinutes FROM games WHERE fileName = ? ORDER BY (platformId = ?) DESC LIMIT 1", arrayOf(file, platform)).use { c ->
                if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null
            } ?: return ""
            val today = db.rawQuery("SELECT COALESCE(SUM(durationMinutes),0) FROM game_sessions WHERE gameId = ? AND date = ?", arrayOf(g.first.toString(), day)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }
            val week = db.rawQuery("SELECT COUNT(*) FROM game_sessions WHERE gameId = ? AND startTime > ?", arrayOf(g.first.toString(), weekAgo.toString())).use { c -> if (c.moveToFirst()) c.getLong(0) else 0 }
            return "$today ${g.second} $week"
        } finally { db.close() }
    }

    /**
     * For each emulator one game of the library with what Cocoon starts it with (read only): one line per
     * game, tab-separated – game name, its file (uri), the player's start arguments, package, activity,
     * action; the last played first.
     */
    fun games(): String {
        val db = android.database.sqlite.SQLiteDatabase.openDatabase("/data/data/${CocoonSync.PKG}/databases/cocoon_db", null,
            android.database.sqlite.SQLiteDatabase.OPEN_READONLY)
        val sb = StringBuilder()
        try {
            // every player Cocoon knows, with one game of its system: one it plays already first, else the last
            // played of that system – so an emulator gets a game even where another is the system's default
            db.rawQuery("SELECT g.displayName, g.uri, COALESCE(p.amStartArguments, ''), COALESCE(p.intentPackage, ''), COALESCE(p.intentActivity, ''), " +
                "COALESCE(p.intentAction, ''), COALESCE(g.lastPlayed, 0), COALESCE(p.acceptedFilenameRegex, ''), g.fileName " +
                "FROM players p JOIN games g ON g.id = (SELECT g2.id FROM games g2 WHERE g2.platformId = p.platformId AND g2.isHidden = 0 " +
                "ORDER BY (g2.playerId = p.id) DESC, (g2.lastPlayed IS NULL), g2.lastPlayed DESC, g2.playCount DESC LIMIT 1) " +
                "ORDER BY COALESCE(g.lastPlayed, 0) DESC", null).use { c ->
                while (c.moveToNext()) sb.append((0 until 9).joinToString("\t") { (c.getString(it) ?: "").replace('\t', ' ').replace("\n", "\u0001") }).append('\n')
            }
        } finally { db.close() }
        return sb.toString()
    }

    /** The job's lines (line 1: the APK, ignored) → one answer line per session. Also used by [RootHelper]. */
    fun run(lines: List<String>): String {
        val sb = StringBuilder()
        fun println(s: String) { sb.append(s).append('\n') }
        val jobs = lines.drop(1).filter { it.isNotBlank() }
        val db = try {
            android.database.sqlite.SQLiteDatabase.openDatabase("/data/data/${CocoonSync.PKG}/databases/cocoon_db", null,
                android.database.sqlite.SQLiteDatabase.OPEN_READWRITE or android.database.sqlite.SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
        } catch (t: Throwable) { println("ERR -1 ${t.javaClass.simpleName}: ${t.message}"); return sb.toString() }
        try {
            jobs.forEachIndexed { i, line ->
                try {
                    val f = line.split('\t')
                    val (file, platform, pkg) = Triple(f[0], f[1], f[2])
                    val start = f[3].toLong(); val end = f[4].toLong(); val minutes = f[5].toInt(); val day = f[6]; val tz = f[7].toInt()
                    val game = db.rawQuery("SELECT id, displayName, platformId, fileName, subfolder, hashCrc32, hashMd5, hashSha1, hiveGameKey FROM games " +
                        "WHERE fileName = ? ORDER BY (platformId = ?) DESC LIMIT 1", arrayOf(file, platform)).use { c ->
                        if (!c.moveToFirst()) null else (0 until c.columnCount).associate { c.getColumnName(it) to c.getString(it) }
                    }
                    if (game == null) { println("MISS $i $file"); return@forEachIndexed }
                    val sid = java.util.UUID.randomUUID().toString()
                    val v = android.content.ContentValues().apply {
                        put("clientSessionId", sid); put("syncRevision", 1); put("hiveSyncSource", "tracked")
                        put("hiveGameKey", game["hiveGameKey"] ?: "cocoon:$sid"); put("hiveMayResurrect", 0); put("hiveUtcOffsetMinutes", tz)
                        put("gameId", game["id"]!!.toLong()); put("gameName", game["displayName"]); put("platformId", game["platformId"])
                        put("gameFileName", game["fileName"]); put("gameSubfolder", game["subfolder"])
                        put("gameHashCrc32", game["hashCrc32"]); put("gameHashMd5", game["hashMd5"]); put("gameHashSha1", game["hashSha1"])
                        put("emulatorPackage", pkg); put("startTime", start); put("endTime", end); put("durationMinutes", minutes)
                        put("date", day); put("achievementUnlocksJson", "[]")
                    }
                    db.beginTransaction()
                    try {
                        val row = db.insertOrThrow("game_sessions", null, v)
                        db.execSQL("UPDATE games SET lastPlayed = ?, playCount = playCount + 1, playTimeMinutes = playTimeMinutes + ? WHERE id = ?",
                            arrayOf<Any>(start, minutes, game["id"]!!.toLong()))
                        db.setTransactionSuccessful()
                        println("OK $i $minutes min ${game["displayName"]} (Sitzung $row)")
                    } finally { db.endTransaction() }
                } catch (t: Throwable) {
                    println("ERR $i ${t.javaClass.simpleName}: ${t.message}")
                }
            }
        } finally { db.close() }
        return sb.toString()
    }
}

/**
 * Two screens: while a game runs on one screen and the other shows only the launcher, that one is
 * dimmed – with the game's artwork from Cocoon's media folder (hero picture, logo on top) if wanted.
 * A tap on it lets the launcher through again until something changes.
 */
@SuppressLint("StaticFieldLeak")
object CocoonArt {
    private var view: View? = null
    private var wm: WindowManager? = null
    /** What is shown: screen + game file (null: nothing). */
    private var shownKey: String? = null
    private var dismissedKey: String? = null

    /** The switcher resumed a game: the companion screen may show again. */
    private var pendingPkg: String? = null
    private var pendingAt = 0L

    /** Cocoon starts a game in [pkg] (from its start log): the companion comes up now, not when the emulator shows. */
    /** When a launcher reported a start (per app): while loading, its own loading/menu screen doesn't count. */
    private val startedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** A game start of [pkg] was reported within the last [ms] (launcher log, Hugminn's own start). */
    fun justLaunched(pkg: String, ms: Long): Boolean = startedAt[pkg]?.let { System.currentTimeMillis() - it < ms } == true

    fun launching(svc: HugminnService, pkg: String) {
        startedAt[pkg] = System.currentTimeMillis()
        GamePause.started(pkg)
        traceAt = System.currentTimeMillis(); lastTrace = ""; Glyphs.note("companion: Start gemeldet $pkg")
        pendingPkg = pkg; pendingAt = System.currentTimeMillis()
        dismissedKey = null; shownKey = null
        AppDrawer.forget(pkg)
        runCatching { tick(svc) }
    }

    /** The screen each app last put a window up on (its window events) and when: a start's screen before the app is seen in front. */
    private val windowOn = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()

    /** [pkg] put a window up on [display] (window event): a start just reported goes to the right screen at once. */
    fun windowShown(svc: HugminnService, pkg: String, display: Int) {
        val before = windowOn[pkg]?.first
        windowOn[pkg] = display to System.currentTimeMillis()
        if (pkg == pendingPkg && before != display) { Glyphs.note("companion: Start von $pkg auf #$display"); runCatching { tick(svc) } }
    }

    /** A launcher said where it starts [pkg] (Cocoon's log): the companion goes to the other screen right away. */
    fun startScreen(pkg: String, display: Int) { windowOn[pkg] = display to System.currentTimeMillis() }

    /** The screen a start just reported shows on: the screen its window came up on since then, else the top one. */
    private fun pendingScreen(pkg: String): Int = windowOn[pkg]?.takeIf { it.second >= pendingAt - 1_000 }?.first ?: android.view.Display.DEFAULT_DISPLAY

    /** The game changed under the same app (game change by Hugminn): draw the companion anew. */
    /** The screen of the companion when its window has the input focus, else null. */
    fun windowFocusedOn(): Int? = view?.takeIf { it.isAttachedToWindow && it.hasWindowFocus() }?.display?.displayId

    /** The screen the companion is shown on right now, null when none. */
    fun shownOn(): Int? = view?.takeIf { it.isAttachedToWindow }?.display?.displayId

    fun refresh(svc: HugminnService) { shownKey = null; dismissedKey = null; runCatching { tick(svc) } }

    /** A short word on what a shortcut does (companion's button list). */
    private fun actHelp(a: Hotkeys.Act): String? = when (a) {
        Hotkeys.Act.MENU -> t("Öffnet das Menü des Emulators", "Opens the emulator's menu")
        Hotkeys.Act.EXIT -> t("Beendet das Spiel und geht zurück zum Launcher", "Closes the game, back to the launcher")
        Hotkeys.Act.SAVE -> t("Speichert genau diesen Moment", "Saves this very moment")
        Hotkeys.Act.LOAD -> t("Lädt den gespeicherten Moment", "Loads the saved moment")
        Hotkeys.Act.FAST -> t("Spielt schneller, noch einmal: normal", "Plays faster; again: normal")
        Hotkeys.Act.PAUSE -> t("Hält das Spiel an und lässt es weiterlaufen", "Pauses and resumes the game")
        Hotkeys.Act.RESET -> t("Startet das Spiel von vorne", "Starts the game over")
        Hotkeys.Act.FPS -> t("Zeigt die Bilder pro Sekunde", "Shows the frames per second")
        else -> null
    }

    /** The companion was sent away with Home (a held Back brings it back). */
    val dismissed get() = dismissedKey != null
    fun undismiss(svc: HugminnService) { if (dismissedKey != null) { dismissedKey = null; svc.ui.postDelayed({ runCatching { tick(svc) } }, 600) } }
    private val loading = HashSet<String>()
    private val waitingSince = HashMap<String, Long>()


    // timing in the log: what is in front since when, and what the companion did (only changes are written)
    private var traceFront: String? = null
    private var traceAt = 0L
    private var lastTrace = ""
    /** The Control Center was opened by the companion's symbol: the game is paused, the companion stays. */
    @Volatile var ccFromCompanion = false
    @Volatile private var ccGame = -1
    fun ccClosed(svc: HugminnService) {
        if (!ccFromCompanion) return
        ccFromCompanion = false
        GamePause.release(svc, "cc")
        // the game goes on by itself: the buttons back to its screen (else the companion's focus keeps it paused)
        val d = ccGame
        if (d >= 0) Thread { runCatching { Thread.sleep(250); if (Displays.keysReach(svc, d) && Displays.focusedNow() != d) Displays.focusTo(d) } }.start()
    }

    private fun trace(state: String) {
        if (state == lastTrace) return
        lastTrace = state
        Glyphs.note("companion: $state (+${System.currentTimeMillis() - traceAt} ms)")
    }

    fun tick(svc: HugminnService) {
        // game paused while another app on the other screen has the focus (test)
        runCatching { GamePause.check(svc) }
        val mode = svc.prefs.cocoonDim
        val other = Displays.second(svc)
        if (mode == 0 || other == null) { trace("aus"); return hide() }
        // the Control Center opened from the companion's symbol: the companion stays (else the launcher shows through)
        if (svc.overlayBusy() && !(ccFromCompanion && svc.controlCenterOpen() && !svc.anySwitcherOpen)) { trace("Switcher/CC offen"); return hide() }
        val top = svc.topAppOn(android.view.Display.DEFAULT_DISPLAY)
        val low = svc.topAppOn(other.id)
        // Hugminn's app list is open on the free screen: nothing over it
        // a game paused for the app list: on again once its screen has the focus
        AppDrawer.checkResume(svc)
        // back at the launcher (Home …): the app list closes by itself
        if (AppDrawer.isOpen && svc.topAppOn(AppDrawer.gameDisplay) == null) { AppDrawer.close(); trace("App-Liste zu (Launcher)") }
        // (the companion stays until the list is there: no launcher showing in between)
        if (AppDrawer.isOpen) { trace("App-Liste offen"); if (AppDrawer.shown) { hideArt(); hidePill() }; return }
        // the launcher's own view below (companion button): away until an app started there closes, or the top changes
        if (launcherBelow) {
            if (top != launcherBelowTop) launcherBelow = false
            else if (low != null) { lowerAppSince = true; trace("unten: $low"); return hide() }
            else if (lowerAppSince) launcherBelow = false
            else { trace("unten: Launcher"); return hide() }
        }
        if ("$top|$low" != traceFront) {
            traceFront = "$top|$low"
            if (System.currentTimeMillis() - pendingAt > 8_000) { traceAt = System.currentTimeMillis(); lastTrace = "" }
            Glyphs.note("companion: vorne oben=$top unten=$low")
        }
        fun game(p: String?) = p != null && Apps.typeOf(p) != AppType.APP
        // a game Cocoon is just starting (its start log): the free screen already shows it during the start
        if (game(top) || game(low)) pendingPkg = null
        val pend = pendingPkg?.takeIf { System.currentTimeMillis() - pendingAt < 8_000 && !dualCapable(svc, it) }
        val (pkg, target) = when {
            game(top) && low == null -> top!! to other.id
            // a game started on the lower screen (Cocoon, ES-DE …): the launcher on top gets the companion
            game(low) && (top == null || Apps.isFrontend(top)) -> low!! to android.view.Display.DEFAULT_DISPLAY
            // the start's screen: known from its first window (Cocoon can start on the lower screen); the other one gets the companion
            pend != null -> pend to (if (pendingScreen(pend) == other.id) android.view.Display.DEFAULT_DISPLAY else other.id)
            // an app alone on the top screen: its icon below (unless switched off, or the media companion shows it)
            top != null && low == null && top != svc.packageName && svc.prefs.companionApps -> {
                // set to two screens (Screens per app): the other screen belongs to it
                if (dualCapable(svc, top)) { trace("nichts: $top nutzt beide Bildschirme (Einstellung)"); return hide() }
                if (svc.mediaShowing()) { trace("nichts: Medien-Companion zeigt $top"); return hide() }
                val k = "${other.id}|$top|app"
                if (k != shownKey) { trace("gezeigt: App-Icon · $top auf #${other.id}"); hideArt(); showApp(svc, Displays.wmFor(svc, other.id), k, top, android.view.Display.DEFAULT_DISPLAY) }
                return
            }
            else -> { trace("nichts: kein Spiel allein vorne"); return hide() }
        }
        // the emulator's own menus (by its screen in front): icon and name at once, no game
        // RetroArch: menu and game are one screen – a game only while a core is loaded (looked up in the background)
        // a start just reported with its game (Cocoon, ES-DE's script): the emulator's loading screen is no menu
        val starting = System.currentTimeMillis() - (startedAt[pkg] ?: 0L) < 6_000 && GameTitle.romPaths[pkg] != null
        val menu = !starting && (inMenu(svc, pkg) == true || (RetroArch.isRa(pkg) && raLoaded(svc, pkg) == false))
        // apps that draw on both screens themselves (DS/3DS emulators in dual mode): no artwork, no pill
        // the game moved to the other screen: the companion follows it (and asks anew about both screens)
        val gameDisplay = if (target == other.id) android.view.Display.DEFAULT_DISPLAY else other.id
        if (seenOn.put(pkg, gameDisplay).let { it != null && it != gameDisplay }) {
            dualUse.remove(pkg); changedAt[pkg] = System.currentTimeMillis()
            Glyphs.note("companion: $pkg jetzt auf #$gameDisplay, Companion auf #$target")
        }
        if (!menu && dualCapable(svc, pkg) && usesBothNow(svc, pkg, gameDisplay)) { trace("nichts: $pkg nutzt beide Bildschirme"); return hide() }
        // the emulator draws on the other screen itself (its own window there, e.g. Thread3D's lower 3DS screen): leave it free
        if (drawsOn(svc, pkg, target)) { trace("nichts: $pkg zeichnet selbst auf #$target"); return hide() }
        // just went from the menu into a game: find out which one first (keep what is shown meanwhile)
        if (starting) needsFresh.remove(pkg)
        if (!menu && pkg in needsFresh) {
            trace("wartet: welches Spiel nach dem Menü ($pkg)")
            if (loading.add(pkg)) Thread { try { GameTitle.current(pkg) } finally { svc.ui.post { loading.remove(pkg); needsFresh.remove(pkg); tick(svc) } } }.start()
            return
        }
        val rom = if (menu) null else GameTitle.romPaths[pkg]
        // the game is not known yet (no switcher opened): look it up; nothing shown for up to 3 s meanwhile,
        // so the artwork comes at once instead of first a dark screen
        if (rom == null && !menu && mode == 1) {
            if (loading.add(pkg)) Thread { try { GameTitle.current(pkg) } finally { svc.ui.post { loading.remove(pkg); tick(svc) } } }.start()
            val first = waitingSince.getOrPut(pkg) { System.currentTimeMillis() }
            trace("wartet: Spiel unbekannt ($pkg)")
            if (System.currentTimeMillis() - first < 1_500) return
        } else waitingSince.remove(pkg)
        // an emulator that keeps its game open: look again now and then, so leaving the game for its menus shows
        if (rom != null && inMenu(svc, pkg) == null && GameTitle.holdsOpen(pkg) && System.currentTimeMillis() - (rechecked[pkg] ?: 0L) > 5_000 && loading.add(pkg)) {
            rechecked[pkg] = System.currentTimeMillis()
            Thread { try { GameTitle.current(pkg) } finally { svc.ui.post { loading.remove(pkg); if (GameTitle.romPaths[pkg] != rom) tick(svc) } } }.start()
        }
        val key = "$target|${rom ?: pkg}|$mode"
        // the launcher let through (⌂): a small game bar on it instead
        // ⌂ let the launcher through: nothing more is shown there (back to the game: the switcher)
        if (key == dismissedKey) { trace("weggeschickt (⌂)"); hidePill(); hideArt(); return }
        hidePill()
        dismissedKey = null
        if (key == shownKey) return
        val base = rom?.substringAfterLast('/')?.substringBeforeLast('.')
        val platform = rom?.substringBeforeLast('/')?.substringAfterLast('/')?.lowercase()
        if (mode == 1 && base != null && platform != null) {
            val dir = File(svc.cacheDir, "art")
            val hero = File(dir, "hero_$base")
            // once per game (also for older cached ones, which had no icon yet)
            if (!File(dir, "tried6_$base").exists()) {
                trace("wartet: Bilder für $base")
                // fetch the pictures first (root copies them out of the SD card), then show
                if (loading.add(base)) Thread {
                    try {
                        dir.mkdirs()
                        // the folder the user granted first (no root), else root
                        if (!fromTree(svc, base, platform, dir)) Root.script("cocoonart", ART)?.let { Root.execLong("$it ${Root.quote(base)} ${Root.quote(platform)}", 15_000) }
                            ?.let { Glyphs.note("cocoon-art: ${it.take(160)}") }
                        File(dir, "tried6_$base").writeText("")
                    } finally { svc.ui.post { loading.remove(base); tick(svc) } }
                }.start()
                return
            }
        }
        trace("gezeigt: " + (if (rom == null) "Icon${if (menu) " (Menü)" else ""}" else if (mode == 1 && base != null) "Artwork $base" else "dunkel") + " · $pkg auf #$target")
        show(svc, target, key, pkg, rom, if (target == other.id) android.view.Display.DEFAULT_DISPLAY else other.id, mode == 1 && base != null)
    }

    private val bitmaps = android.util.LruCache<String, android.graphics.Bitmap>(12)

    /** The strongest colour of a picture (a few samples), kept a little bright: for glows and the stick LEDs. */
    fun colourOf(b: android.graphics.Bitmap): Int = runCatching {
        val small = android.graphics.Bitmap.createScaledBitmap(b, 12, 12, true)
        var best = 0; var score = -1f
        val hsv = FloatArray(3)
        for (y in 0 until 12) for (x in 0 until 12) {
            val p = small.getPixel(x, y)
            android.graphics.Color.colorToHSV(p, hsv)
            val sc = hsv[1] * (0.35f + hsv[2]) * (if (hsv[2] < 0.2f) 0.2f else 1f)
            if (sc > score) { score = sc; best = p }
        }
        android.graphics.Color.colorToHSV(best, hsv); hsv[1] = hsv[1].coerceAtLeast(0.6f); hsv[2] = 1f
        android.graphics.Color.HSVToColor(hsv)
    }.getOrDefault(0)

    /** Stick LEDs "game colour": the colour of the game in front (none: 0). Called every 2 s. */
    fun ledTick(svc: HugminnService) {
        if (svc.prefs.ledEffect != LedEffect.GAME) return
        val other = Displays.second(svc)
        val pkg = listOfNotNull(svc.topAppOn(android.view.Display.DEFAULT_DISPLAY), other?.let { svc.topAppOn(it.id) })
            .firstOrNull { Apps.typeOf(it) != AppType.APP }
        // the game not known yet: look it up once
        if (pkg != null && GameTitle.romPaths[pkg] == null && loading.add("led:$pkg")) Thread { try { GameTitle.current(pkg) } finally { svc.ui.post { loading.remove("led:$pkg") } } }.start()
        LedFx.gameColor = pkg?.let { artFor(svc, it, "icon") {} }?.let { colourOf(it) } ?: 0
    }

    /**
     * A game's picture ("hero", "icon" or "logo") for the game switcher: from the cache, else fetched in
     * the background (granted folder, else root) and [ready] called on the main thread when it is there.
     */
    fun artFor(svc: HugminnService, pkg: String, kind: String, ready: () -> Unit): android.graphics.Bitmap? =
        GameTitle.romPaths[pkg]?.let { artForRom(svc, it, kind, ready) }

    /** The picture of [kind] ("icon", "hero", "logo") for a game file; null while it is fetched ([ready] then). */
    fun artForRom(svc: HugminnService, rom: String, kind: String, ready: () -> Unit): android.graphics.Bitmap? {
        val base = rom.substringAfterLast('/').substringBeforeLast('.')
        val platform = rom.substringBeforeLast('/').substringAfterLast('/').lowercase()
        val key = "${kind}_$base"
        bitmaps.get(key)?.let { return it }
        val dir = File(svc.cacheDir, "art")
        val f = File(dir, key)
        if (f.exists()) {
            val opts = BitmapFactory.Options().apply { inSampleSize = if (kind == "hero" || kind == "fanart") 2 else 1 }
            return runCatching { BitmapFactory.decodeFile(f.path, opts) }.getOrNull()?.also { bitmaps.put(key, it) }
        }
        if (File(dir, "tried6_$base").exists() || !loading.add(base)) return null
        Thread {
            try {
                dir.mkdirs()
                if (!fromTree(svc, base, platform, dir)) Root.script("cocoonart", ART)?.let { Root.execLong("$it ${Root.quote(base)} ${Root.quote(platform)}", 15_000) }
                File(dir, "tried6_$base").writeText("")
            } finally { svc.ui.post { loading.remove(base); ready() } }
        }.start()
        return null
    }

    /** The user granted the Cocoon folder (and the grant is still there). */
    fun hasTree(ctx: android.content.Context): Boolean {
        val t = Prefs(ctx).cocoonTree ?: return false
        return ctx.contentResolver.persistedUriPermissions.any { it.uri.toString() == t && it.isReadPermission }
    }

    /** Hero and logo through the granted folder (Storage Access Framework, no root). False: nothing found that way. */
    private fun fromTree(svc: HugminnService, base: String, platform: String, dir: File): Boolean {
        if (!hasTree(svc)) return false
        val tree = android.net.Uri.parse(svc.prefs.cocoonTree)
        val root = android.provider.DocumentsContract.getTreeDocumentId(tree)
        var any = false
        // Cocoon's names first, then ES-DE's (same layout: downloaded_media/<system>/<type>/<game>.png)
        // fanart, marquee and cover on their own too: the game-change view lets each be chosen (Michel 17.12.)
        val kinds = mapOf("hero" to listOf("hero", "fanart"), "logo" to listOf("logo", "marquees"), "icon" to listOf("icon", "covers", "3dboxes"),
            "fanart" to listOf("fanart", "hero"), "marquee" to listOf("marquees", "logo"), "cover" to listOf("covers", "3dboxes"),
            "screenshot" to listOf("screenshot_gameplay", "screenshots"), "titlescreen" to listOf("screenshot_title", "titlescreens"), "media" to listOf("physicalmedia"))
        for ((kind, folders) in kinds) {
            for (e in folders.flatMap { f -> listOf("png", "jpg", "jpeg", "webp").map { f to it } }) {
                val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "$root/downloaded_media/$platform/${e.first}/$base.${e.second}")
                val ok = runCatching {
                    // into a temporary file first: a picture read while it is still being copied came out half (black)
                    val tmp = File(dir, ".tmp_${kind}_$base")
                    (svc.contentResolver.openInputStream(doc)?.use { inp -> tmp.outputStream().use { inp.copyTo(it) } } != null) && tmp.renameTo(File(dir, "${kind}_$base"))
                }.getOrDefault(false)
                if (ok) { any = true; break }
            }
        }
        Glyphs.note("cocoon-art (Ordner): $platform/$base → ${if (any) "gefunden" else "nicht gefunden"}")
        return any
    }

    /** Game facts from Cocoon's game list (year, publisher …), read once per game through the granted folder. */
    private val facts = HashMap<String, List<String>>()

    /** Year · publisher (first line of the game list's facts) for the game switcher; [ready] once read. */
    private val factWaiters = HashMap<String, MutableList<() -> Unit>>()
    fun factsFor(svc: HugminnService, pkg: String, ready: () -> Unit): String? =
        GameTitle.romPaths[pkg]?.let { factsForRom(svc, it, ready) }

    fun factsForRom(svc: HugminnService, rom: String, ready: () -> Unit): String? {
        facts[rom]?.let { return it.firstOrNull() }
        factWaiters.getOrPut(rom) { mutableListOf() }.add(ready)
        if (factWaiters[rom]!!.size == 1) Thread {
            val r = runCatching { readFacts(svc, rom) }.getOrDefault(emptyList())
            svc.ui.post { facts[rom] = r; factWaiters.remove(rom)?.forEach { it() } }
        }.start()
        return null
    }

    private fun factsOf(svc: HugminnService, rom: String?): List<String> {
        rom ?: return emptyList()
        facts[rom]?.let { return it }
        facts[rom] = emptyList()
        Thread {
            val r = runCatching { readFacts(svc, rom) }.getOrDefault(emptyList())
            Glyphs.note("cocoon-art: Spielinfo ${rom.substringAfterLast('/')} → ${r.ifEmpty { listOf("nichts") }}")
            if (r.isNotEmpty()) svc.ui.post { facts[rom] = r; if (shownKey != null) { val k = shownKey; shownKey = null; dismissedKey = null; k?.let { tick(svc) } } }
        }.start()
        return emptyList()
    }

    /** gamelist.xml (EmulationStation style) under Cocoon/gamelists/<system>/: the entry of this file. */
    private fun readFacts(svc: HugminnService, rom: String): List<String> {
        if (!hasTree(svc)) return emptyList()
        val tree = android.net.Uri.parse(svc.prefs.cocoonTree)
        val root = android.provider.DocumentsContract.getTreeDocumentId(tree)
        val platform = rom.substringBeforeLast('/').substringAfterLast('/').lowercase()
        val file = rom.substringAfterLast('/')
        val xml = listOf("$root/gamelists/$platform/gamelist.xml", "$root/gamelists/$platform.xml", "$root/gamelists/$platform/$platform.xml").firstNotNullOfOrNull { id ->
            runCatching { svc.contentResolver.openInputStream(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
        } ?: return emptyList()
        val esc = Regex.escape(file.replace("&", "&amp;"))
        val game = Regex("<game[^>]*>(?:(?!</game>).)*?<path>[^<]*$esc</path>(?:(?!</game>).)*</game>", RegexOption.DOT_MATCHES_ALL).find(xml)?.value
            ?: Regex("<game[^>]*>(?:(?!</game>).)*?" + Regex.escape(file.substringBeforeLast('.')) + "(?:(?!</game>).)*</game>", RegexOption.DOT_MATCHES_ALL).find(xml)?.value
            ?: return emptyList()
        fun tag(n: String) = Regex("<$n>([^<]*)</$n>").find(game)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.replace("&amp;", "&")?.replace("&apos;", "'")?.replace("&quot;", "\"")
        Regex("<desc>([^<]*)</desc>").find(game)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { d ->
            descs[rom] = d.replace("&#xA;", "\n").replace("&#10;", "\n").replace("&#xD;", "").replace("&#13;", "").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&apos;", "'").replace("&quot;", "\"").replace("&amp;", "&")
        }
        val year = tag("releasedate")?.take(4)?.takeIf { it.all(Char::isDigit) }
        return listOfNotNull(listOfNotNull(year, tag("publisher") ?: tag("developer")).joinToString(" · ").ifEmpty { null }, tag("genre"))
    }

    /** The shade that falls after a while without a touch (battery, OLED); a touch lifts it. */
    private val shadeDown = Runnable { shade?.let { dimStep = 1; it.isClickable = true; it.animate().alpha(1f).setDuration(800).withEndAction { HugminnService.instance?.let { s -> light(s, false) } }.start() } }
    private var shade: View? = null

    /** The steps of the shade, from bright to (almost) off. */
    private val DIM = floatArrayOf(0f, 1f)
    private var dimStep = 0
    private var dimDown = true

    /** Shade to [i]; from the middle on it catches the taps (the buttons under it can't be seen well). */
    /** The lower screen's light, switched off while the companion there is dark (a tap wakes it). */
    @Volatile private var lightOff = false
    private fun light(svc: HugminnService, on: Boolean) {
        if (on == !lightOff) return
        if (!on && (shadeDisplay == android.view.Display.DEFAULT_DISPLAY || shadeDisplay < 0)) return
        lightOff = !on
        Root.run("echo ${if (on) 0 else if (Device.isThor) 4 else 1} > /sys/class/backlight/panel1-backlight/bl_power")
        Glyphs.note("companion: Beleuchtung unten ${if (on) "an" else "aus"}")
    }
    @Volatile private var shadeDisplay = -1

    private fun setDim(svc: HugminnService, i: Int) {
        light(svc, i == 0)
        val sh = shade ?: return
        sh.animate().alpha(DIM[i]).setDuration(260).start()
        sh.isClickable = i >= 1
        svc.ui.removeCallbacks(shadeDown)
        val after = svc.prefs.cocoonShadeAfter
        if (i == 0 && after > 0) svc.ui.postDelayed(shadeDown, after * 1000L)
    }

    private fun wake(svc: HugminnService) {
        light(svc, true)
        dimStep = 0; dimDown = true; shade?.isClickable = false
        shade?.animate()?.alpha(0f)?.setDuration(200)?.start()
        svc.ui.removeCallbacks(shadeDown)
        val after = svc.prefs.cocoonShadeAfter
        if (after > 0) svc.ui.postDelayed(shadeDown, after * 1000L)
    }

    private fun show(svc: HugminnService, display: Int, key: String, pkg: String, rom: String?, gameDisplay: Int, art: Boolean) {
        hideArt()
        val ctx = Displays.wmFor(svc, display)
        if (rom == null) return showApp(svc, ctx, key, pkg, gameDisplay)
        val pal = Palette(svc)
        val base = rom?.substringAfterLast('/')?.substringBeforeLast('.')
        val dir = File(svc.cacheDir, "art")
        fun bmp(kind: String) = if (art && base != null) File(dir, "${kind}_$base").takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() } else null
        val levels = floatArrayOf(1f, 0.7f, 0.45f)
        fun level() = levels[svc.prefs.cocoonArtLevel.coerceIn(0, 2)]
        var keyHandler: ((android.view.KeyEvent) -> Boolean)? = null
        // a touch: the choice is shown again only once the D-pad or the stick is used
        var onTouch: (() -> Unit)? = null
        // the stick and a D-pad that arrives as a hat: like the D-pad's keys
        val hat = HatInput(svc.ui) { code -> if (code != 0) keyHandler?.invoke(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)) }
        // Auto-lock: a touch here leaves the buttons on this screen (Michel 15.12.) – D-pad and stick pick the symbols,
        // B (with nothing open) hands them back to the game, as does a touch on the game's screen
        val root = object : FrameLayout(svc) {
            override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean = keyHandler?.invoke(event) ?: super.dispatchKeyEvent(event)
            override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean = if (hat.onMotion(event)) true else super.dispatchGenericMotionEvent(event)
            override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) onTouch?.invoke()
                return super.dispatchTouchEvent(ev)
            }
        }.apply { background = Look.ground(svc, pal) }
        val style = svc.prefs.uiStyle
        val pixel = style == UiStyle.PIXEL
        val face = Look.font(svc, pixel, false)
        val bold = Look.font(svc, pixel, true)
        // a narrow lower screen (Thor 1240 px): everything a little smaller, so less is cut short
        val scr = svc.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(display)
            ?.let { d -> android.util.DisplayMetrics().also { @Suppress("DEPRECATION") d.getRealMetrics(it) } }
        val ts = if (scr != null && scr.widthPixels / scr.density < 600) 0.82f else 1f
        fun label(t: String, sp: Float, c: Int, isBold: Boolean = false, lines: Int = 1) = android.widget.TextView(svc).apply {
            text = t; textSize = sp * ts; setTextColor(c); maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END
            typeface = if (isBold) bold else face
        }
        val onGround = if (Backdrop.active(svc)) pal.onSurface else pal.onSurfaceVariant
        // in the game switcher's look: its header, the picture as a card with a thin frame, the hints below
        val head = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(svc.dp(24), svc.dp(12), svc.dp(24), 0) }
        head.addView(label("Muninn", 18f, 0xFF2F7DF0.toInt(), true))
        head.addView(label("  ·  " + t("Begleiter", "Companion"), 14f, onGround), android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        svc.getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it >= 0 }?.let {
            head.addView(label("$it %", 13f, onGround).apply { setPadding(0, 0, svc.dp(12), 0) })
        }
        head.addView(android.widget.TextClock(svc).apply { format24Hour = "HH:mm"; format12Hour = "h:mm"; textSize = 15f; setTextColor(pal.onSurface); typeface = bold })
        root.addView(head, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        // the picture: scene (big picture), cover or logo – as a card
        val kind = svc.prefs.cocoonArtKind.coerceIn(0, 2)
        val picBmp = when (kind) { 1 -> bmp("icon") ?: bmp("hero"); 2 -> bmp("logo") ?: bmp("icon"); else -> bmp("hero") ?: bmp("icon") }
        val r = svc.dp(20).toFloat()
        val pic = ImageView(svc).apply {
            if (picBmp != null) setImageBitmap(picBmp) else runCatching { svc.packageManager.getApplicationIcon(pkg) }.getOrNull()?.let { setImageDrawable(it) }
            scaleType = if (picBmp == null || kind == 2) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            if (picBmp == null || kind == 2) setPadding(svc.dp(24), svc.dp(24), svc.dp(24), svc.dp(24))
            background = Look.shape(svc, pixel, pal.tile, r)
            clipToOutline = true
            foreground = rounded(0, r, svc.dp(2), pal.primary)
            alpha = level()
        }
        val title = GameTitle.titles[pkg] ?: Apps.label(svc, pkg)
        // the system (from the game's folder: snes → SNES), then year, publisher, genre – no emulator
        val system = rom?.substringBeforeLast('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() && it.length <= 12 }?.uppercase()
        val facts = if (svc.prefs.companionFacts) (listOfNotNull(system) + factsOf(svc, rom)).distinct() else emptyList()
        val played = CocoonSync.playedMinutes(pkg)?.takeIf { it > 0 && svc.prefs.cocoonShowTime }
        fun playedText(m: Int) = if (m < 60) t("Gespielt: $m Min.", "Played: $m min") else t("Gespielt: ${m / 60} Std. ${m % 60} Min.", "Played: ${m / 60} h ${m % 60} min")
        // the size of the screen the companion lies on (not the main screen's: the Thor's lower one is 1240 wide)
        val dm = android.util.DisplayMetrics().also { m ->
            val disp = svc.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(display)
            if (disp != null) @Suppress("DEPRECATION") disp.getRealMetrics(m) else m.setTo(svc.resources.displayMetrics)
        }
        val side = svc.prefs.cocoonArtLayout == 1
        // the symbol row at the bottom: its disc size follows the screen (short side), the rest of the screen above it
        val discDp = ((minOf(dm.widthPixels, dm.heightPixels) / dm.density) * 0.12f).toInt().coerceIn(44, 64)
        // the symbols: a row of six, or two rows of three tiles like the Control Center's (setting)
        val tiles = svc.prefs.companionTiles
        val barSpace = if (tiles) svc.dp(2 * 56 + 8 + 16) else svc.dp(discDp + 10 + 36 + 14)
        // a scene (Cocoon's hero, ES-DE's fanart) is wide: shown whole in its own shape, the facts in one line below (Michel 15.12.)
        val wide = kind == 0 && picBmp != null && picBmp.width > picBmp.height * 1.15f
        val body = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER; orientation = if (side && !wide) android.widget.LinearLayout.HORIZONTAL else android.widget.LinearLayout.VERTICAL }
        if (wide) {
            val availW = dm.widthPixels - svc.dp(56)
            val availH = dm.heightPixels - svc.dp(54) - barSpace - svc.dp(if (played != null) 84 else 60)
            val ratio = picBmp!!.width.toFloat() / picBmp.height
            var w = availW.toFloat(); var h = w / ratio
            if (h > availH) { h = availH.toFloat(); w = h * ratio }
            pic.scaleType = ImageView.ScaleType.FIT_XY
            pic.setPadding(0, 0, 0, 0)
            // name (and facts) above the picture (Michel 15.12.)
            val line = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            line.addView(label(title, 20f, pal.onSurface, true))
            if (facts.isNotEmpty()) line.addView(label(facts.joinToString(" · "), 12.5f, onGround).apply { setPadding(svc.dp(14), 0, 0, 0) },
                android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(line, android.widget.LinearLayout.LayoutParams(w.toInt(), android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = svc.dp(12) })
            body.addView(pic, android.widget.LinearLayout.LayoutParams(w.toInt(), h.toInt()))
            played?.let { body.addView(label(playedText(it), 13f, onGround), android.widget.LinearLayout.LayoutParams(w.toInt(), android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = svc.dp(6) }) }
        } else if (side) {
            // picture left, the facts right of it
            val ps = (minOf(dm.widthPixels * 0.44f, dm.heightPixels * 0.58f)).toInt()
            body.addView(pic, android.widget.LinearLayout.LayoutParams(ps, ps))
            val col = android.widget.LinearLayout(svc).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(svc.dp(26), 0, 0, 0) }
            col.addView(label(title, 21f, pal.onSurface, true, lines = 3))
            // the facts as capsules, two to a row (nothing cut off)
            facts.take(4).chunked(2).forEachIndexed { n, pair -> col.addView(android.widget.LinearLayout(svc).apply {
                setPadding(0, svc.dp(if (n == 0) 12 else 6), 0, 0)
                pair.forEach { f -> addView(label(f, 12f, pal.onSurface).apply {
                    background = rounded(pal.tile, 999f, svc.dp(1), pal.outline); setPadding(svc.dp(10), svc.dp(3), svc.dp(10), svc.dp(3))
                }, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = svc.dp(6) }) }
            }) }
            played?.let { col.addView(label(playedText(it), 13f, onGround).apply { setPadding(0, svc.dp(14), 0, 0) }) }
            body.addView(col, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        } else {
            // centred: name, facts, the picture, the time played
            body.addView(label(title, 20f, pal.onSurface, true, lines = 2).apply { gravity = Gravity.CENTER })
            if (facts.isNotEmpty()) body.addView(label(facts.joinToString(" · "), 12f, onGround).apply { gravity = Gravity.CENTER; setPadding(0, svc.dp(4), 0, svc.dp(12)) })
            // the scene (a wide picture) in the screen's own shape; cover and logo square
            if (kind == 0 && picBmp != null) {
                val h = (dm.heightPixels * 0.46f)
                val w = minOf(dm.widthPixels * 0.78f, h * dm.widthPixels / dm.heightPixels.toFloat())
                body.addView(pic, android.widget.LinearLayout.LayoutParams(w.toInt(), (w * dm.heightPixels / dm.widthPixels).toInt().coerceAtMost(h.toInt())))
            } else {
                val ps = (minOf(dm.widthPixels * 0.5f, dm.heightPixels * 0.46f)).toInt()
                body.addView(pic, android.widget.LinearLayout.LayoutParams(ps, ps))
            }
            played?.let { body.addView(label(playedText(it), 13f, onGround).apply { gravity = Gravity.CENTER; setPadding(0, svc.dp(10), 0, 0) }) }
        }
        root.addView(body, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(svc.dp(28), svc.dp(54), svc.dp(28), barSpace) })
        // the game info, the buttons and the settings: one at a time, as a card over the picture
        // the cards like the Control Center's tiles in the chosen design
        fun card() = Look.shape(svc, pixel, pal.tile, svc.dp(22).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else svc.dp(1), if (pal.tileEdge != 0) pal.tileEdge else pal.outline)
        val infoBox = android.widget.LinearLayout(svc).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(svc.dp(18), svc.dp(14), svc.dp(18), svc.dp(14)) }
        val info = android.widget.ScrollView(svc).apply { visibility = View.GONE; background = card(); isClickable = true; isVerticalScrollBarEnabled = true; addView(infoBox) }
        root.addView(info, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(svc.dp(14), svc.dp(54), svc.dp(14), barSpace) })
        val keys = android.widget.LinearLayout(svc).apply {
            orientation = android.widget.LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE
            setPadding(svc.dp(26), svc.dp(18), svc.dp(26), svc.dp(18)); background = card(); isClickable = true
        }
        root.addView(keys, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { bottomMargin = svc.dp(30) })
        val panel = android.widget.LinearLayout(svc).apply {
            orientation = android.widget.LinearLayout.VERTICAL; isClickable = true
            setPadding(svc.dp(20), svc.dp(14), svc.dp(20), svc.dp(14))
        }
        // the settings scroll (ten of them do not fit every lower screen)
        val panelBox = android.widget.ScrollView(svc).apply { isClickable = true; addView(panel) }
        // the card: a fixed head (the tabs, or the picker's title) over the scrolling rows – the head never scrolls away
        val panelHead = FrameLayout(svc)
        val panelCard = android.widget.LinearLayout(svc).apply {
            orientation = android.widget.LinearLayout.VERTICAL; visibility = View.GONE; background = card(); isClickable = true
            addView(panelHead, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(panelBox, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // the rows start at index 1 of [panel]: index 0 is an empty stand-in (the head lives in [panelHead])
        fun headTo(v: View?) { panelHead.removeAllViews(); v?.let { panelHead.addView(it) }; panel.addView(View(svc), 0, android.widget.LinearLayout.LayoutParams(1, 0)) }
        var open = ""
        var remark: (() -> Unit)? = null
        // settings changed while open: the companion is drawn again once they close (not while one switches through them)
        var dirty = false
        var redrawLater: () -> Unit = {}
        var editingNow: () -> Boolean = { false }
        // the settings (and the picker) take the whole screen below the header: the symbols step aside meanwhile
        var barHidden: (Boolean) -> Unit = {}
        fun showSheet(which: String, fill: () -> Unit) {
            svc.ui.post { remark?.invoke() }
            // the game pauses while the settings (or the picker) are open
            val next = if (open == which) "" else which
            if (next == "set" || next == "pick") { if (svc.prefs.pauseOnFocus && svc.topAppOn(gameDisplay) == pkg) GamePause.hold(svc, "sheet", pkg, gameDisplay) }
            else {
                GamePause.release(svc, "sheet")
                if ((open == "set" || open == "pick") && dirty) { dirty = false; svc.ui.post { redrawLater() } }
                // the settings shut: the game goes on – the buttons back to its screen (not while the places are edited)
                if ((open == "set" || open == "pick") && !editingNow()) Thread { runCatching { Thread.sleep(200); if (Displays.keysReach(svc, gameDisplay) && Displays.focusedNow() != gameDisplay) Displays.focusTo(gameDisplay) } }.start()
            }
            infoBox.removeAllViews(); keys.removeAllViews()
            info.visibility = View.GONE; keys.visibility = View.GONE; panelCard.visibility = View.GONE; body.visibility = View.VISIBLE
            barHidden(false)
            if (open == which) { open = ""; return }
            open = which; fill()
            when (which) {
                "info" -> { info.scrollTo(0, 0); info.visibility = View.VISIBLE; body.visibility = View.INVISIBLE }
                "keys" -> { info.scrollTo(0, 0); info.visibility = View.VISIBLE; body.visibility = View.INVISIBLE }
                "set", "pick" -> { panelCard.visibility = View.VISIBLE; body.visibility = View.INVISIBLE; barHidden(true) }
            }
        }
        fun row(k: String, v: String) = android.widget.LinearLayout(svc).apply {
            setPadding(0, svc.dp(3), 0, svc.dp(3))
            addView(label(k, 12f, pal.onSurfaceVariant, lines = 2), android.widget.LinearLayout.LayoutParams(svc.dp(if (pixel || pal.dots) 200 else 170), android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(label(v, 13f, pal.onSurface, true, lines = 2), android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        // the six places below (Michel 15.12.): each empty or holding a symbol – Hugminn's own, an emulator shortcut or an app;
        // a row of round/rounded symbols, or tiles in two rows. North (or a long touch) edits them, like the Control Center's grid
        val bar = android.widget.LinearLayout(svc).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL }
        val tileR = 999f
        val btns = mutableListOf<CompanionIcons.Btn>()
        val btnSlot = mutableListOf<Int>()
        var editing = false
        editingNow = { editing }
        var grabbed = false
        // the settings' symbol top right, picked with ▲ from the row
        var gearSel = false
        var sel = 0
        var panelSel = 0
        var focused = false
        // the choice coloured only after the D-pad or the stick was used here (not after a touch)
        var keyed = false
        fun ring(on: Boolean, r: Float, c: Int): android.graphics.drawable.Drawable? =
            if (!on) null else rounded(0, r, svc.dp(3), c)
        var headHook: () -> Unit = {}
        var gearHook: () -> Unit = {}
        fun mark() {
            headHook(); gearHook()
            // the symbol of the sheet that is open stays marked (shows what is open); else the D-pad's choice
            val openAt = if (open.isEmpty() || open == "pick") -1 else btns.indexOfFirst { it.view.tag == open }
            val pickAt = if (open == "pick") sel else -1
            btns.forEachIndexed { i, b ->
                val chosen = (keyed || editing) && (focused || editing) && open.isEmpty() && i == sel && !gearSel
                CompanionIcons.mark(svc, pal, b, i == openAt || i == pickAt || chosen, grabbed && i == sel)
            }
            // the sheet's rows (the first child is the heading)
            for (i in 1 until panel.childCount) panel.getChildAt(i).foreground = ring(focused && panelCard.visibility == View.VISIBLE && i == panelSel + 1, svc.dp(10).toFloat(), pal.primary)
            if (panelCard.visibility == View.VISIBLE) panel.getChildAt(panelSel + 1)?.let { c -> panelBox.post { panelBox.smoothScrollTo(0, (c.top - svc.dp(40)).coerceAtLeast(0)) } }
        }
        // like the Home key: the launcher in its normal view (to start another app on this screen too)
        val appsList = when (svc.prefs.companionButton) { 1 -> false; 2 -> true; else -> !svc.launcherHasLower() }
        val lower = display != android.view.Display.DEFAULT_DISPLAY
        var openPick: ((Int) -> Unit)? = null
        var fillSettings: () -> Unit = {}
        var buildBar: () -> Unit = {}
        fun openInfo() {
            showSheet("info") {
                infoBox.addView(label(title, 18f, pal.onSurface, true, lines = 2).apply { setPadding(0, 0, 0, svc.dp(6)) })
                factsOf(svc, rom).takeIf { it.isNotEmpty() }?.let { infoBox.addView(row(t("Jahr · Publisher · Genre", "Year · Publisher · Genre"), it.joinToString(" · "))) }
                infoBox.addView(row(t("Emulator · System", "Emulator · System"), listOfNotNull(Apps.label(svc, pkg), Apps.platform(pkg)).distinct().joinToString(" · ")))
                CocoonSync.playedMinutes(pkg)?.takeIf { it > 0 }?.let { infoBox.addView(row(t("Gespielt", "Played"), t("$it min", "$it min"))) }
                rom?.let { descs[it] }?.let { d ->
                    infoBox.addView(label(d, 14f, pal.onSurface, lines = 200).apply { setPadding(0, svc.dp(12), 0, 0); setLineSpacing(0f, 1.15f) })
                }
            }
        }
        fun openKeys() {
            // like the game info: a card over everything, each shortcut with its glyphs, its name and a word on what it does
            showSheet("keys") {
                infoBox.addView(label(t("Tasten im Spiel", "In-game buttons"), 18f, pal.onSurface, true).apply { setPadding(0, 0, 0, svc.dp(8)) })
                val list = Hotkeys.list(svc, pkg)
                if (list.isEmpty()) infoBox.addView(label(t("Für diesen Emulator sind keine Tasten hinterlegt.", "No buttons known for this emulator."), 13f, pal.onSurfaceVariant, lines = 2))
                list.forEach { (act, combo) ->
                    val row = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, svc.dp(5), 0, svc.dp(5)) }
                    val chips = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
                    combo.forEachIndexed { i, k ->
                        if (i > 0) chips.addView(label("+", 12f, pal.onSurfaceVariant).apply { setPadding(svc.dp(3), 0, svc.dp(3), 0) })
                        chips.addView(Glyphs.comboChip(svc, svc.prefs, pal, k, 24))
                    }
                    row.addView(chips, android.widget.LinearLayout.LayoutParams(svc.dp(100), android.widget.LinearLayout.LayoutParams.WRAP_CONTENT))
                    row.addView(android.widget.LinearLayout(svc).apply {
                        orientation = android.widget.LinearLayout.VERTICAL
                        addView(label(act.label, 14f, pal.onSurface, true))
                        actHelp(act)?.let { addView(label(it, 12f, pal.onSurfaceVariant, lines = 2)) }
                    }, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    infoBox.addView(row)
                }
            }
        }
        /** What a place's symbol does. */
        fun runSlot(spec: String, v: View) {
            when {
                spec == "info" -> openInfo()
                spec == "apps" -> launcherAct(svc, v, appsList)
                spec == "keys" -> openKeys()
                spec == "set" -> showSheet("set") { fillSettings() }
                spec == "dark" -> { dimStep = 1; setDim(svc, 1) }
                // the Control Center open already (its symbol touched again): it closes, the game goes on
                spec == "cc" && svc.controlCenterOpen() -> svc.perform(Action.CONTROL_CENTER)
                spec == "cc" -> {
                    // over the game, which pauses meanwhile; the companion stays below
                    ccFromCompanion = true; ccGame = gameDisplay
                    svc.perform(Action.CONTROL_CENTER)
                    if (svc.prefs.pauseOnFocus) GamePause.hold(svc, "cc", pkg, gameDisplay, giveBack = false)
                }
                spec == "switcher" -> svc.perform(Action.SWITCHER)
                spec == "last" -> svc.perform(Action.LAST_APP)
                spec == "shot" -> svc.perform(Action.SCREENSHOT)
                // the emulator's own menu: Back on the game's screen (RetroArch, Dolphin, DuckStation, M64Plus …)
                spec == "menu" -> Thread { Displays.focusTo(gameDisplay); Thread.sleep(150); Root.exec("input -d $gameDisplay keyevent 4", 3_000); Glyphs.note("companion: Emulator-Menü (Zurück auf #$gameDisplay)") }.start()
                spec.startsWith("app:") -> svc.packageManager.getLaunchIntentForPackage(spec.removePrefix("app:"))?.let { i ->
                    // on the companion's own screen
                    val opts = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(v.display?.displayId ?: display).toBundle()
                    runCatching { svc.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK), opts) }.onFailure { svc.startApp(i) }
                }
                spec.startsWith("hk:") -> {
                    // the emulator's own shortcut, pressed on the game's screen (as set up in Hugminn's settings for this emulator)
                    val act = runCatching { Hotkeys.Act.valueOf(spec.removePrefix("hk:")) }.getOrNull() ?: return
                    val combo = Hotkeys.comboOf(svc, pkg, act)
                    if (combo.isEmpty()) { Notice.show(svc, t("${act.label}: für ${Apps.label(svc, pkg)} nicht belegt", "${act.label}: not set for ${Apps.label(svc, pkg)}"), corner = true, display = display); return }
                    Thread {
                        Displays.focusTo(gameDisplay); Thread.sleep(150)
                        if (RetroArch.pressCombo(svc, combo, gameDisplay, act.label)) svc.ui.post { runCatching { ShortcutFeedback.act(svc, pkg, act) } }
                    }.start()
                }
            }
        }
        fun button(slot: Int, glyph: CompanionIcons.Glyph?, text: String, app: android.graphics.drawable.Drawable? = null, keepDark: Boolean = false, empty: Boolean = false, act: (View) -> Unit): View {
            lateinit var bt: CompanionIcons.Btn
            val go = { act(bt.view); if (!keepDark) wake(svc) }
            bt = if (tiles) CompanionIcons.tileButton(svc, pal, glyph, app, text, empty) { go() } else CompanionIcons.button(svc, pal, glyph, app, text, discDp, empty) { go() }
            // a long touch: edit the places, this one chosen
            bt.view.setOnLongClickListener { editing = true; grabbed = false; buildBar(); sel = btnSlot.indexOf(slot).coerceAtLeast(0); mark(); wake(svc); true }
            btns += bt; btnSlot += slot
            return bt.view
        }
        fun blp() = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        // while editing the header changes: "Muninn · Anpassen" and the buttons with their symbols instead of battery and clock
        val headSub = head.getChildAt(1) as? android.widget.TextView
        val legendMove = label("", 12f, onGround)
        val legend = android.widget.LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE
            fun item(code: Int, word: android.widget.TextView) {
                addView(Glyphs.chip(svc, svc.prefs, pal, code, 18), android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = svc.dp(12) })
                addView(word.apply { setPadding(svc.dp(5), 0, 0, 0) })
            }
            item(android.view.KeyEvent.KEYCODE_BUTTON_A, label(t("Wählen", "Pick"), 12f, onGround))
            item(android.view.KeyEvent.KEYCODE_BUTTON_Y, legendMove)
            item(android.view.KeyEvent.KEYCODE_BUTTON_X, label(t("Leeren", "Clear"), 12f, onGround))
            item(android.view.KeyEvent.KEYCODE_BUTTON_B, label(t("Fertig", "Done"), 12f, onGround))
        }
        head.addView(legend)
        fun headFor(edit: Boolean) {
            headSub?.text = "  ·  " + if (edit) t("Anpassen", "Customise") else t("Begleiter", "Companion")
            for (k in 2 until head.childCount) head.getChildAt(k).let { if (it !== legend) it.visibility = if (edit) View.GONE else View.VISIBLE }
            legend.visibility = if (edit) View.VISIBLE else View.GONE
            legendMove.text = if (grabbed) t("Ablegen", "Put down") else t("Verschieben", "Move")
            // the picture steps back while the places are edited
            body.animate().alpha(if (edit) 0.3f else 1f).setDuration(150).start()
        }
        headHook = { headFor(editing) }
        buildBar = {
            bar.removeAllViews(); bar.orientation = android.widget.LinearLayout.HORIZONTAL; btns.clear(); btnSlot.clear()
            val views = CompanionIcons.slots(svc.prefs).mapIndexed { i, spec ->
                if (spec.isEmpty()) {
                    // empty: a gap – while editing a dashed place with a plus
                    if (editing) button(i, CompanionIcons.Glyph.PLUS, t("Leer", "Empty"), empty = true) { openPick?.invoke(i) } else View(svc)
                } else {
                    val lk = CompanionIcons.look(svc, spec, appsList, lower)
                    button(i, lk.glyph, lk.name, lk.icon, keepDark = spec == "dark") { v -> if (editing) openPick?.invoke(i) else runSlot(spec, v) }.also { it.tag = spec }
                }
            }
            if (tiles) {
                // two rows of three
                bar.orientation = android.widget.LinearLayout.VERTICAL
                views.chunked(3).forEachIndexed { n, three ->
                    bar.addView(android.widget.LinearLayout(svc).apply {
                        three.forEachIndexed { k, v -> addView(v, android.widget.LinearLayout.LayoutParams(0, svc.dp(56), 1f).apply { if (k > 0) marginStart = svc.dp(8) }) }
                    }, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, svc.dp(56)).apply { if (n > 0) topMargin = svc.dp(8) })
                }
            } else views.forEach { v ->
                // an empty place: a gap of the same width, but no height (a bare view would take the whole screen's height)
                bar.addView(v, if (v.tag == null && btns.none { it.view === v }) android.widget.LinearLayout.LayoutParams(0, 1, 1f) else blp())
            }
            sel = sel.coerceIn(0, (btns.size - 1).coerceAtLeast(0))
            mark()
        }
        buildBar()
        sel = btns.indexOfFirst { it.view.tag == "apps" }.coerceAtLeast(0)
        // the settings: always top right (Michel 15.12.) – a touch, or Start
        val gearInk = CompanionIcons.GlyphDrawable(CompanionIcons.Glyph.GEAR, pal.onSurface, 0, CompanionIcons.inkOf(svc))
        val gearView = android.widget.ImageView(svc).apply {
            setImageDrawable(gearInk); setPadding(svc.dp(7), svc.dp(7), svc.dp(7), svc.dp(7))
            isClickable = true
            setOnClickListener { showSheet("set") { fillSettings() }; wake(svc) }
        }
        head.addView(gearView, android.widget.LinearLayout.LayoutParams(svc.dp(38), svc.dp(38)).apply { marginStart = svc.dp(10) })
        val gearAcc = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary
        gearHook = {
            val on = gearSel && keyed && open.isEmpty() && !editing
            gearView.background = if (on) Look.shape(svc, pixel, gearAcc, 999f) else null
            gearInk.set(if (on) onColor(gearAcc) else if (open == "set") gearAcc else pal.onSurface, 0)
        }
        root.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(svc.dp(10), 0, svc.dp(10), svc.dp(8)) })
        fun option(name: String, help: String, value: () -> String, next: () -> Unit) = android.widget.LinearLayout(svc).apply {
            tag = name
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = svc.dp(50); setPadding(svc.dp(6), svc.dp(3), svc.dp(6), svc.dp(3))
            addView(android.widget.LinearLayout(svc).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                addView(label(name, 14f, pal.onSurface))
                addView(label(help, 11f, pal.onSurfaceVariant, lines = 2))
            }, android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val v = label("", 14f, pal.primary, true).apply { setPadding(svc.dp(24), 0, 0, 0) }
            addView(v)
            fun upd() { v.text = "‹  ${value()}  ›" }
            upd(); isClickable = true; setOnClickListener { next(); upd(); wake(svc) }
        }
        panel.addView(label(t("Begleiter", "Companion"), 17f, pal.onSurface, true).apply { setPadding(svc.dp(6), 0, 0, svc.dp(6)) })
        val kinds = listOf(t("Szene", "Scene"), t("Cover", "Cover"), t("Logo", "Logo"))
        val lvlNames = listOf(t("Hell", "Bright"), t("Mittel", "Medium"), t("Dunkel", "Dark"))
        val afters = listOf(5, 10, 15, 30, 60, 0)
        fun afterName(s: Int) = if (s == 0) t("Nie", "Never") else "$s s"
        fun redraw() { svc.ui.post { shownKey = null; tick(svc) } }
        // while the settings are open: remembered, drawn once they close
        fun later() { dirty = true }
        redrawLater = { redraw() }
        panel.addView(option(t("Anordnung", "Layout"), t("Bild und Infos untereinander oder nebeneinander", "Picture and facts stacked or side by side"), { if (svc.prefs.cocoonArtLayout == 1) t("Seitlich", "Side by side") else t("Mittig", "Centred") }) {
            svc.prefs.cocoonArtLayout = 1 - svc.prefs.cocoonArtLayout; later()
        })
        panel.addView(option(t("Artwork", "Artwork"), t("Welches Bild des Spiels gezeigt wird", "Which of the game's pictures is shown"), { kinds[svc.prefs.cocoonArtKind.coerceIn(0, 2)] }) {
            svc.prefs.cocoonArtKind = (svc.prefs.cocoonArtKind + 1) % 3; later()
        })
        panel.addView(option(t("Spielzeit", "Time played"), t("Wie lange du gerade spielst", "How long you've been playing"), { if (svc.prefs.cocoonShowTime) tr("An") else tr("Aus") }) {
            svc.prefs.cocoonShowTime = !svc.prefs.cocoonShowTime; later()
        })
        panel.addView(option(t("Helligkeit", "Brightness"), t("Wie hell das Bild leuchtet", "How bright the picture is"), { lvlNames[svc.prefs.cocoonArtLevel.coerceIn(0, 2)] }) {
            svc.prefs.cocoonArtLevel = (svc.prefs.cocoonArtLevel + 1) % 3; pic.animate().alpha(level()).setDuration(200).start()
        })
        panel.addView(option(t("Bildschirm aus nach", "Screen off after"), t("Der Bildschirm geht aus, bis du ihn antippst", "The screen goes off until you tap it"), { afterName(svc.prefs.cocoonShadeAfter) }) {
            svc.prefs.cocoonShadeAfter = afters[(afters.indexOf(svc.prefs.cocoonShadeAfter) + 1) % afters.size]
        })
        // which screen the controller works on (Retroid's own setting, as in the Control Center)
        if (Device.sys(svc, "screen_focus_lock") != null) panel.addView(option("Focus Mode", t("Wohin die Tasten gehen – davon hängt ab, ob der Begleiter mit dem Steuerkreuz geht", "Where the buttons go – the companion takes the D-pad only where they come"),
            { Device.focusModes[Device.sys(svc, "screen_focus_lock")?.trim() ?: "0"] ?: "Auto-lock" }) {
            val ks = Device.focusModes.keys.toList()
            val next = ks[(ks.indexOf(Device.sys(svc, "screen_focus_lock")?.trim() ?: "0") + 1) % ks.size]
            Device.setSys("screen_focus_lock", next) { svc.ui.post { later() } }
        })
        panel.addView(option(t("Infos", "Facts"), t("System, Publisher, Genre beim Namen", "System, publisher, genre next to the name"),
            { if (svc.prefs.companionFacts) tr("An") else tr("Aus") }) { svc.prefs.companionFacts = !svc.prefs.companionFacts; later() })
        panel.addView(option(t("Plätze anpassen", "Customise the places"), t("Was auf den sechs Plätzen liegt und in welcher Reihenfolge (auch mit Nord)", "What is on the six places, and in which order (also with north)"),
            { "›" }) { editing = true; grabbed = false; keyed = true; gearSel = false; showSheet("set") {}; buildBar() })
        panel.addView(option(t("Symbole", "Symbols"), t("Eine Reihe mit sechs, oder zwei Reihen Kacheln wie im Control Center", "One row of six, or two rows of tiles like the Control Center's"),
            { if (svc.prefs.companionTiles) t("Kacheln", "Tiles") else t("Reihe", "Row") }) { svc.prefs.companionTiles = !svc.prefs.companionTiles; later() })
        panel.addView(option(t("Spiel pausieren", "Pause the game"), t("Wenn die Tasten auf dem anderen Bildschirm liegen (Begleiter, App-Liste, andere App)", "When the buttons are on the other screen (companion, app list, another app)"),
            { if (svc.prefs.pauseOnFocus) tr("An") else tr("Aus") }) { svc.prefs.pauseOnFocus = !svc.prefs.pauseOnFocus })
        panel.addView(option(t("Spielwechsel-Frage", "Game-change question"), t("Saga, Edda oder Rune (Select wechselt auch in der Frage)", "Saga, Edda or Rune (Select switches in the question too)"),
            { ChangeViews.name(ChangeViews.mode(svc)) }) { ChangeViews.toggle(svc) })
        // the settings' rows, put back whenever the settings open (the picker uses the same card)
        // the settings in tabs (L1 / R1, or a touch on a tab), like the Control Center's pages
        val settingsViews = (1 until panel.childCount).map { panel.getChildAt(it) }
        val tabs = listOf(
            t("Ansicht", "View") to listOf(t("Anordnung", "Layout"), t("Artwork", "Artwork"), t("Infos", "Facts"), t("Spielzeit", "Time played"), t("Helligkeit", "Brightness")),
            t("Symbole", "Symbols") to listOf(t("Plätze anpassen", "Customise the places"), t("Symbole", "Symbols")),
            t("Spiel & Bildschirm", "Game & screen") to listOf(t("Spiel pausieren", "Pause the game"), "Focus Mode", t("Bildschirm aus nach", "Screen off after"), t("Spielwechsel-Frage", "Game-change question")),
        )
        var settingsTab = 0
        var showTab: (Int) -> Unit = {}
        showTab = { tab ->
            settingsTab = (tab + tabs.size) % tabs.size
            panel.removeAllViews(); panelSel = 0
            // the tab's name in a filled pill between L1 and R1, the dots below – as in the Control Center's menus
            val n = tabs.size
            val tabAcc = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary
            val tabHead = android.widget.LinearLayout(svc).apply {
                orientation = android.widget.LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, svc.dp(14), 0, svc.dp(8))
                addView(android.widget.LinearLayout(svc).apply {
                    gravity = Gravity.CENTER
                    addView(Glyphs.chip(svc, svc.prefs, pal, android.view.KeyEvent.KEYCODE_BUTTON_L1, 22).apply { setOnClickListener { showTab(settingsTab - 1); remark?.invoke() } })
                    addView(label(tabs[settingsTab].first, 15f, onColor(tabAcc), true).apply {
                        gravity = Gravity.CENTER; setPadding(svc.dp(18), 0, svc.dp(18), 0); minWidth = svc.dp(140)
                        background = Look.shape(svc, pixel, tabAcc, svc.dp(16).toFloat())
                    }, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(36)).apply { marginStart = svc.dp(12); marginEnd = svc.dp(12) })
                    addView(Glyphs.chip(svc, svc.prefs, pal, android.view.KeyEvent.KEYCODE_BUTTON_R1, 22).apply { setOnClickListener { showTab(settingsTab + 1); remark?.invoke() } })
                })
                addView(android.widget.LinearLayout(svc).apply {
                    gravity = Gravity.CENTER; setPadding(0, svc.dp(7), 0, 0)
                    for (k in 0 until n) addView(View(svc).apply {
                        background = Look.shape(svc, pixel, if (k == settingsTab) tabAcc else pal.outline, svc.dp(99).toFloat())
                        setOnClickListener { showTab(k); remark?.invoke() }
                    }, android.widget.LinearLayout.LayoutParams(svc.dp(if (k == settingsTab) 16 else 6), svc.dp(6)).apply { marginStart = svc.dp(3); marginEnd = svc.dp(3) })
                })
            }
            headTo(tabHead)
            val names = tabs[settingsTab].second
            settingsViews.filter { (it.tag as? String) in names }.sortedBy { names.indexOf(it.tag as String) }
                .forEach { v -> (v.parent as? android.view.ViewGroup)?.removeView(v); panel.addView(v) }
            panelBox.scrollTo(0, 0)
        }
        fillSettings = { showTab(settingsTab) }
        // what goes on a place: Hugminn's symbols, the emulator's, an app, or nothing
        openPick = { slot ->
            sel = btnSlot.indexOf(slot).coerceAtLeast(0)
            val cur = CompanionIcons.slots(svc.prefs)[slot]
            fun choose(spec: String) {
                val l = CompanionIcons.slots(svc.prefs); l[slot] = spec; CompanionIcons.saveSlots(svc.prefs, l)
                showSheet("pick") {}
                buildBar(); sel = btnSlot.indexOf(slot).coerceAtLeast(0); mark()
            }
            fun heading(text: String) = label(text, 17f, pal.onSurface, true).apply { setPadding(svc.dp(6), 0, 0, svc.dp(6)) }
            showSheet("pick") {
                panel.removeAllViews(); panelSel = 0
                headTo(heading(t("Platz ${slot + 1}", "Place ${slot + 1}")).apply { setPadding(svc.dp(26), svc.dp(14), 0, svc.dp(6)) })
                CompanionIcons.choices(svc).forEach { c -> panel.addView(option(c.name, c.group, { if (c.spec == cur) "✓" else "" }) { choose(c.spec) }) }
                panel.addView(option(t("App …", "App …"), t("Eine App mit ihrem eigenen Icon", "An app with its own icon"), { if (cur.startsWith("app:")) CompanionIcons.look(svc, cur).name else "" }) {
                    panel.removeAllViews(); panelSel = 0
                    headTo(heading(t("App für Platz ${slot + 1}", "App for place ${slot + 1}")).apply { setPadding(svc.dp(26), svc.dp(14), 0, svc.dp(6)) })
                    CompanionIcons.apps(svc).forEach { (ap, name) -> panel.addView(option(name, "", { if (cur == "app:$ap") "✓" else "" }) { choose("app:$ap") }) }
                    panelBox.scrollTo(0, 0); mark()
                })
                panel.addView(option(t("Leer", "Empty"), t("Der Platz bleibt frei", "The place stays free"), { if (cur.isEmpty()) "✓" else "" }) { choose("") })
            }
            panelBox.scrollTo(0, 0); mark()
        }
        // the same size as the game info and the buttons
        root.addView(panelCard, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(svc.dp(14), svc.dp(54), svc.dp(14), barSpace) })
        barHidden = { h ->
            bar.visibility = if (h) View.GONE else View.VISIBLE
            (panelCard.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { it.bottomMargin = if (h) svc.dp(14) else barSpace; panelCard.layoutParams = it }
        }
        // the shade on top of everything, falls after the chosen time
        val sh = View(svc).apply { setBackgroundColor(0xFF000000.toInt()); alpha = 0f }
        root.addView(sh, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        shade = sh; shadeDisplay = display
        dimStep = 0; dimDown = true
        // a tap: one step darker, down to (almost) off; from there each tap one step brighter again
        val step = View.OnClickListener {
            panelCard.visibility = View.GONE
            // one tap: completely black; the next: the artwork again
            dimStep = if (dimStep == 0) 1 else 0
            setDim(svc, dimStep)
        }
        // the screen goes dark only by its symbol (or after the chosen time); a touch elsewhere does nothing
        sh.setOnClickListener(step)
        sh.isClickable = false
        // controller: once a touch has put the focus on this screen, D-pad picks, A confirms, B goes back
        // (B with nothing open hands the controller back to the game)
        root.viewTreeObserver.addOnWindowFocusChangeListener { has -> focused = has; mark() }
        onTouch = { if (keyed) { keyed = false; mark() } }
        remark = { mark() }
        keyHandler = handler@{ ev ->
            // by position (north, west …), the same on every layout
            val code = Glyphs.logical(ev.keyCode)
            val pad = android.view.KeyEvent.isGamepadButton(code) || code in intArrayOf(android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_BACK)
            if (!pad) return@handler false
            if (ev.action != android.view.KeyEvent.ACTION_DOWN) return@handler true
            if (sh.alpha > 0.5f) { setDim(svc, 0); dimStep = 0; wake(svc); return@handler true }
            // L1 / R1: the settings' tabs
            if (open == "set" && (code == android.view.KeyEvent.KEYCODE_BUTTON_L1 || code == android.view.KeyEvent.KEYCODE_BUTTON_R1)) {
                showTab(settingsTab + if (code == android.view.KeyEvent.KEYCODE_BUTTON_R1) 1 else -1); mark(); wake(svc); return@handler true
            }
            // Start: the settings (top right) open or shut
            if (code == android.view.KeyEvent.KEYCODE_BUTTON_START && !editing) {
                if (open == "set") showSheet("set") {} else { if (open.isNotEmpty()) showSheet(open) {}; showSheet("set") { fillSettings() } }
                mark(); wake(svc); return@handler true
            }
            val sheetOpen = panelCard.visibility == View.VISIBLE || info.visibility == View.VISIBLE
            // north: customise the places (again: pick the chosen one up to move it, or put it down)
            if (!sheetOpen && code == android.view.KeyEvent.KEYCODE_BUTTON_Y) {
                if (!editing) { editing = true; grabbed = false; keyed = true; buildBar() } else { grabbed = !grabbed; mark() }
                wake(svc); return@handler true
            }
            if (editing && !sheetOpen) {
                // all six places are there while editing: the index is the place
                val cols = if (tiles) 3 else CompanionIcons.PLACES
                val to = when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT -> if (sel % cols > 0) sel - 1 else null
                    android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel % cols < cols - 1 && sel + 1 < btns.size) sel + 1 else null
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> if (tiles && sel >= 3) sel - 3 else null
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> if (tiles && sel + 3 < btns.size) sel + 3 else null
                    else -> null
                }
                when (code) {
                    android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN -> if (to != null) {
                        if (grabbed) {
                            val l = CompanionIcons.slots(svc.prefs); val a = l[sel]; l[sel] = l[to]; l[to] = a; CompanionIcons.saveSlots(svc.prefs, l)
                            sel = to; buildBar()
                        } else { sel = to; mark() }
                    }
                    android.view.KeyEvent.KEYCODE_BUTTON_X -> { val l = CompanionIcons.slots(svc.prefs); l[sel] = ""; CompanionIcons.saveSlots(svc.prefs, l); grabbed = false; buildBar() }
                    android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER ->
                        if (grabbed) { grabbed = false; mark() } else openPick?.invoke(sel)
                    android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_BACK ->
                        if (grabbed) { grabbed = false; mark() } else { editing = false; buildBar(); sel = 0; keyed = false; mark() }
                }
                wake(svc); return@handler true
            }
            // the first D-pad press only shows where the choice is
            val dir = code == android.view.KeyEvent.KEYCODE_DPAD_LEFT || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == android.view.KeyEvent.KEYCODE_DPAD_UP || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN
            val ok = code == android.view.KeyEvent.KEYCODE_BUTTON_A || code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER
            if ((dir || ok) && !keyed && panelCard.visibility != View.VISIBLE && info.visibility != View.VISIBLE) { keyed = true; focused = true; mark(); wake(svc); return@handler true }
            if (dir) keyed = true
            val inPanel = panelCard.visibility == View.VISIBLE
            when (code) {
                // in the settings ◀ ▶ switch the chosen one's value (like A)
                android.view.KeyEvent.KEYCODE_DPAD_LEFT -> if (gearSel && !inPanel) Unit else if (!inPanel) sel = (sel - 1).coerceAtLeast(0) else if (open == "set") panel.getChildAt(panelSel + 1)?.performClick()
                android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> if (gearSel && !inPanel) Unit else if (!inPanel) sel = (sel + 1).coerceAtMost(btns.size - 1) else if (open == "set") panel.getChildAt(panelSel + 1)?.performClick()
                android.view.KeyEvent.KEYCODE_DPAD_UP -> when {
                    inPanel -> panelSel = (panelSel - 1).coerceAtLeast(0)
                    info.visibility == View.VISIBLE -> info.smoothScrollBy(0, -svc.dp(90))
                    gearSel -> Unit
                    tiles && (btnSlot.getOrNull(sel) ?: 0) >= 3 -> btnSlot.getOrNull(sel)?.let { btnSlot.indexOf(it - 3) }?.takeIf { it >= 0 }?.let { sel = it }
                    // from the (top) row up to the settings' symbol
                    else -> gearSel = true
                }
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> when {
                    inPanel -> panelSel = (panelSel + 1).coerceAtMost(panel.childCount - 2)
                    info.visibility == View.VISIBLE -> info.smoothScrollBy(0, svc.dp(90))
                    gearSel -> gearSel = false
                    tiles -> btnSlot.getOrNull(sel)?.let { btnSlot.indexOf(it + 3) }?.takeIf { it >= 0 }?.let { sel = it }
                }
                android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER ->
                    if (inPanel) panel.getChildAt(panelSel + 1)?.performClick()
                    else if (gearSel) { showSheet("set") { fillSettings() }; panelSel = 0 }
                    else { btns.getOrNull(sel)?.view?.performClick(); panelSel = 0 }
                android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_BACK -> when {
                    inPanel -> { showSheet(open) {}; if (editing) mark() }
                    open.isNotEmpty() -> showSheet(open) {}
                    else -> Thread { Displays.focusTo(gameDisplay) }.start()
                }
            }
            mark(); wake(svc)
            true
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // exactly that screen's size (a window from the main screen's context took its width)
            width = dm.widthPixels; height = dm.heightPixels
        }
        addWindow(svc, ctx, root, lp, key)
    }

    private fun addWindow(svc: HugminnService, ctx: WindowManager, root: View, lp: WindowManager.LayoutParams, key: String) {
        CocoonMute.on(svc, "companion")
        root.alpha = 0f
        runCatching { ctx.addView(root, lp); view = root; wm = ctx; shownKey = key; root.animate().alpha(1f).setDuration(200).start(); wake(svc); FeedbackBubble.raise(svc) }
            .onFailure { Crash.note(svc, it) }
    }

    private fun mix(a: Int, b: Int, t: Float): Int = android.graphics.Color.rgb(
        (android.graphics.Color.red(a) * (1 - t) + android.graphics.Color.red(b) * t).toInt(),
        (android.graphics.Color.green(a) * (1 - t) + android.graphics.Color.green(b) * t).toInt(),
        (android.graphics.Color.blue(a) * (1 - t) + android.graphics.Color.blue(b) * t).toInt())

    private val bgOf = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** The gamelist's description of each game file. */
    private val descs = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var recolor: ((Int) -> Unit)? = null

    private var themePkg: String? = null
    private var themeSvc: HugminnService? = null
    private val themeRead = Runnable { val p = themePkg; val sv = themeSvc; if (p != null && sv != null) refreshColour(sv, p) }

    /** Something happened in Azahar while its menu screen is shown below: read its design again (a moment later, once). */
    fun themeMaybeChanged(svc: HugminnService, pkg: String) {
        if (recolor == null || view == null) return
        themePkg = pkg; themeSvc = svc
        svc.ui.removeCallbacks(themeRead)
        svc.ui.postDelayed(themeRead, 250)
    }

    /** Azahar's design may have changed (its settings): read it again and colour the screen shown. */
    private fun refreshColour(svc: HugminnService, pkg: String) {
        if (!pkg.startsWith("org.azahar_emu")) return
        Thread {
            val c = azaharBackground(svc, pkg) ?: return@Thread
            val before = bgOf.put(pkg, c)
            if (before != c) svc.ui.post { recolor?.invoke(c) }
        }.start()
    }
    private fun textOn(c: Int): Int {
        val l = 0.299 * android.graphics.Color.red(c) + 0.587 * android.graphics.Color.green(c) + 0.114 * android.graphics.Color.blue(c)
        return if (l > 150) 0xFF1B1B1F.toInt() else 0xFFFFFFFF.toInt()
    }

    /**
     * Azahar's own design (for now only Azahar): its settings say light, dark or system, and whether dark has
     * black backgrounds. Its background colours: light #FEFBFF, dark #1B1B1F, black.
     */
    private fun azaharBackground(svc: HugminnService, pkg: String): Int? {
        val cmd = Root.script("apptheme", "grep -oE 'name=\"(ThemeMode|BlackBackgrounds)\" value=\"[^\"]*\"' \"/data/data/\$1/shared_prefs/\$1_preferences.xml\" | tr '\\n' ' '\n") ?: return null
        val out = Root.exec("$cmd $pkg") ?: ""
        fun v(k: String) = Regex("name=\"$k\" value=\"([^\"]*)\"").find(out)?.groupValues?.get(1)
        val mode = v("ThemeMode")?.toIntOrNull() ?: -1
        val black = v("BlackBackgrounds") == "true"
        val night = when (mode) {
            1 -> false
            2 -> true
            else -> svc.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val c = when { !night -> 0xFFFEFBFF.toInt(); black -> 0xFF000000.toInt(); else -> 0xFF1B1B1F.toInt() }
        if (bgOf[pkg] != c) Glyphs.note("app-farbe $pkg: Modus=$mode schwarz=$black → #${Integer.toHexString(c).takeLast(6)}")
        return c
    }

    /** The emulator is in its own menus (no game): black, its icon and name in the middle, nothing else (like WatermelonDS does it). */
    /** The launcher's own view is on the free screen (companion button): the companion keeps away until an app there closes again. */
    private var launcherBelow = false
    /** The free screen is taken by the launcher's view or Hugminn's app list (the media companion keeps away too). */
    val freeScreenBusy get() = launcherBelow || AppDrawer.isOpen
    private var lowerAppSince = false
    private var launcherBelowTop: String? = null

    /**
     * The companion's button on the free screen: the launcher's own view for that screen (Cocoon …), else
     * Hugminn's app list – either way the game on the other screen goes on. Settable (automatic, launcher, apps).
     */
    fun launcherButton(svc: HugminnService, pal: Palette): View = android.widget.LinearLayout(svc).apply {
        val apps = when (svc.prefs.companionButton) { 1 -> false; 2 -> true; else -> !svc.launcherHasLower() }
        gravity = Gravity.CENTER_VERTICAL
        val px = svc.prefs.uiStyle == UiStyle.PIXEL
        background = Look.shape(svc, px, pal.primary, svc.dp(20).toFloat())
        setPadding(svc.dp(14), 0, svc.dp(16), 0)
        addView(android.widget.TextView(svc).apply {
            text = if (apps) "▦  " + t("Apps", "Apps") else "⌂  " + t("Launcher", "Launcher"); textSize = 14f; setTextColor(pal.onPrimary); typeface = Look.font(svc, px, true)
        })
        isClickable = true
        setOnClickListener { launcherAct(svc, this, apps) }
    }

    /** The launcher (or app list) button's job: the list on the companion's own screen, or the launcher's view there. */
    fun launcherAct(svc: HugminnService, v: View, apps: Boolean) {
            // touch feedback: a short click
            runCatching {
                val vib = if (android.os.Build.VERSION.SDK_INT >= 31) svc.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
                else @Suppress("DEPRECATION") svc.getSystemService(android.os.Vibrator::class.java)
                vib?.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_CLICK))
            }
            val d = Displays.second(svc)?.id ?: return
            svc.mediaKick()
            // the list on the companion's own screen (the top one when the game runs below)
            if (apps) { AppDrawer.open(svc, v.display?.displayId ?: d); return }
            launcherBelow = true; lowerAppSince = false; launcherBelowTop = svc.topAppOn(android.view.Display.DEFAULT_DISPLAY)
            hide()
            svc.lowerLauncherOnly(d)
    }

    /**
     * An app (or an emulator in its menus, or a two-screen app without a game) on the other screen: in the
     * companion's look – header, the app's icon and name, below App info and the launcher button.
     */
    private fun showApp(svc: HugminnService, ctx: WindowManager, key: String, pkg: String, gameDisplay: Int) {
        val pal = Palette(svc)
        val px = svc.prefs.uiStyle == UiStyle.PIXEL
        val face = Look.font(svc, px, false)
        val bold = Look.font(svc, px, true)
        fun label(s: String, sp: Float, c: Int, b: Boolean = false) = android.widget.TextView(svc).apply {
            text = s; textSize = sp; setTextColor(c); typeface = if (b) bold else face; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val onGround = if (Backdrop.active(svc)) pal.onSurface else pal.onSurfaceVariant
        val root = FrameLayout(svc).apply { background = Look.ground(svc, pal); isClickable = true }  // taps stay here (the launcher lies under it)
        // header like the switcher's: "Muninn · Begleiter", battery and clock
        val head = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(svc.dp(24), svc.dp(12), svc.dp(24), 0) }
        head.addView(label("Muninn", 18f, 0xFF2F7DF0.toInt(), true))
        head.addView(label("  ·  " + t("Begleiter", "Companion"), 14f, onGround), android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        svc.getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it >= 0 }?.let {
            head.addView(label("$it %", 13f, onGround).apply { setPadding(0, 0, svc.dp(12), 0) })
        }
        head.addView(android.widget.TextClock(svc).apply { format24Hour = "HH:mm"; format12Hour = "h:mm"; textSize = 15f; setTextColor(pal.onSurface); typeface = bold })
        root.addView(head, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        // the app: its icon on a card, the name below
        val col = android.widget.LinearLayout(svc).apply { orientation = android.widget.LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val card = FrameLayout(svc).apply {
            background = Look.shape(svc, px, pal.tile, svc.dp(26).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else 0, pal.tileEdge)
        }
        runCatching { svc.packageManager.getApplicationIcon(pkg) }.getOrNull()?.let { ic ->
            card.addView(ImageView(svc).apply { setImageDrawable(ic) }, FrameLayout.LayoutParams(svc.dp(96), svc.dp(96), Gravity.CENTER))
        }
        col.addView(card, android.widget.LinearLayout.LayoutParams(svc.dp(150), svc.dp(150)))
        col.addView(label(Apps.label(svc, pkg), 22f, pal.onSurface, true).apply { gravity = Gravity.CENTER; setPadding(0, svc.dp(14), 0, 0) })
        col.addView(label(if (Apps.typeOf(pkg) != AppType.APP) t("Menü des Emulators", "The emulator's menu") else t("läuft auf dem anderen Bildschirm", "runs on the other screen"),
            13f, onGround).apply { gravity = Gravity.CENTER; setPadding(0, svc.dp(4), 0, 0) })
        root.addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { setMargins(svc.dp(20), svc.dp(50), svc.dp(20), svc.dp(70)) })
        // below: App info on the left, the launcher button on the right
        val bar = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(android.widget.TextView(svc).apply {
            text = "ⓘ  " + t("App-Info", "App info"); textSize = 14f; setTextColor(pal.onSurface); typeface = face
            background = Look.shape(svc, px, pal.tile, svc.dp(20).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else 0, pal.tileEdge)
            gravity = Gravity.CENTER_VERTICAL; setPadding(svc.dp(14), 0, svc.dp(16), 0)
            isClickable = true
            setOnClickListener {
                svc.startApp(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$pkg"))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(40)))
        bar.addView(View(svc), android.widget.LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(launcherButton(svc, pal), android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(40)))
        root.addView(bar, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, svc.dp(40), Gravity.BOTTOM).apply { setMargins(svc.dp(18), 0, svc.dp(18), svc.dp(16)) })
        // the shade on top: falls after the chosen time, a tap lifts it
        val sh = View(svc).apply { setBackgroundColor(0xFF000000.toInt()); alpha = 0f }
        root.addView(sh, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        shade = sh
        dimStep = 0; dimDown = true
        sh.setOnClickListener { wake(svc) }
        wake(svc)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        addWindow(svc, ctx, root, lp, key)
    }

    fun hide() { hideArt(); hidePill() }

    private val gameScreen = Regex("(?i)emulat|game|retroactivity|nativeactivity|sdlactivity|ppsspp|player")
    private val menuScreen = Regex("(?i)main|gallery|library|home|launcher|defaulticon|setting|browser|splash|menu|picker|romlist|gamelist")

    /** true: the emulator shows its own menus; false: a game; null: unknown (its screen names tell nothing). */
    // ARMSX1/2/3 show menu and game in the same screen ("Main"): its name tells nothing there (the open game file does)
    // Thread3D likewise (MainActivity for both)
    fun inMenu(svc: HugminnService, pkg: String): Boolean? = if (pkg.contains("armsx") || pkg.startsWith("org.thread3d")) null else svc.activityOf[pkg]?.let { kindOf(it) }

    /** true: a menu screen, false: a game screen, null: the name tells nothing. */
    fun kindOf(cls: String): Boolean? {
        // Joey64: its MainActivity IS the game (the library is LauncherActivity)
        if (cls.contains("joeysretro.joey64")) return !cls.endsWith(".MainActivity") && !cls.endsWith(".GameStart")
        val c = cls.substringAfterLast('.')
        return when { gameScreen.containsMatchIn(c) -> false; menuScreen.containsMatchIn(c) -> true; else -> null }
    }

    private val lastKind = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val needsFresh = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val changedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var kickSvc: HugminnService? = null
    private val kick = Runnable { kickSvc?.let { runCatching { tick(it) }.onFailure { e -> Crash.note(it, e) } } }

    /** The app changed screens (menu ↔ game): ask anew whether it draws on both screens, and update at once. */
    fun activityChanged(svc: HugminnService, pkg: String) {
        val kind = inMenu(svc, pkg)
        // menu to menu (main list ↔ settings): the screen below stays as it is, only its colour may change
        if (kind == true && lastKind[pkg] == true) { lastKind[pkg] = true; refreshColour(svc, pkg); return }
        if (kind == null) lastKind.remove(pkg) else lastKind[pkg] = kind
        dualUse.remove(pkg)
        changedAt[pkg] = System.currentTimeMillis()
        if (inMenu(svc, pkg) == false) needsFresh.add(pkg) else needsFresh.remove(pkg)
        if (inMenu(svc, pkg) == true) refreshColour(svc, pkg)
        Glyphs.note("bildschirm: $pkg → ${svc.activityOf[pkg]?.substringAfterLast('.')} (${when (inMenu(svc, pkg)) { true -> "Menü"; false -> "Spiel"; null -> "?" }})")
        // in its own menu: the game it had before is gone at once (the switcher shows no old artwork for a moment)
        if (inMenu(svc, pkg) == true) GameTitle.forget(pkg)
        kickSvc = svc
        svc.ui.removeCallbacks(kick)
        svc.ui.postDelayed(kick, 120)
    }

    private val dualUse = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Boolean>>()

    /** "Screens per app": set to two screens (DS/3DS emulators unless changed). The others need no window check (faster start). */
    private fun dualCapable(svc: HugminnService, pkg: String) = AppScreens.two(svc, pkg)

    /**
     * Uses [pkg] both screens right now? Set to two screens (DS/3DS emulators unless changed): in a game always –
     * on a device with two screens nobody plays them on one (that is for single-screen devices, which have no
     * companion); their menus are caught before (the companion shows there). No window check any more (faster).
     */
    @Suppress("UNUSED_PARAMETER")
    private fun usesBothNow(svc: HugminnService, pkg: String, gameDisplay: Int) = true

    /** [pkg] has a window of its own on [display] (not Hugminn's overlays). */
    private fun drawsOn(svc: HugminnService, pkg: String, display: Int): Boolean = runCatching {
        svc.windowsOnAllDisplays.get(display)?.any { w ->
            w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY &&
                w.root?.let { r -> (r.packageName?.toString() == pkg).also { runCatching { r.recycle() } } } == true
        } == true
    }.getOrDefault(false)

    /** The screen each game was last seen on (it can be moved to the other one). */
    private val seenOn = HashMap<String, Int>()

    /** Screens per app changed: decide anew at once. */
    fun screensChanged(svc: HugminnService, pkg: String) {
        dualUse.remove(pkg)
        refresh(svc)
    }
    private val rechecked = HashMap<String, Long>()
    private val raState = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Boolean>>()

    /** RetroArch has a game loaded (cached, refreshed every 2 s off the main thread); null until first known. */
    private fun raLoaded(svc: HugminnService, pkg: String): Boolean? {
        val c = raState[pkg]
        if (c == null || System.currentTimeMillis() - c.first > 2_000) {
            raState[pkg] = System.currentTimeMillis() to (c?.second ?: false)
            Thread {
                val now = runCatching { GameTitle.raCore(pkg) }.getOrDefault(true)
                val before = c?.second
                raState[pkg] = System.currentTimeMillis() to now
                if (before != now) svc.ui.post { runCatching { tick(svc) } }
            }.start()
        }
        return c?.second
    }

    /**
     * Does [pkg] have a window of its own on [display] (e.g. the DS lower screen as a presentation under
     * Cocoon's screen)? Asked as root from the window list (by the app's user id), at most every 4 s;
     * until the first answer the app counts as using both, so nothing flashes up.
     */
    private fun usesBoth(svc: HugminnService, pkg: String, gameDisplay: Int): Boolean {
        val now = System.currentTimeMillis()
        val c = dualUse[pkg]
        // right after a change of screens look every second (the second screen comes a moment after the game)
        val every = if (now - (changedAt[pkg] ?: 0L) < 8_000) 1_000 else 4_000
        if (c == null || now - c.first > every) {
            dualUse[pkg] = now to (c?.second ?: true)
            Thread {
                val uid = runCatching { svc.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
                // WatermelonDS (the dual-screen melonDS) always draws the DS's lower screen there
                val both = if (pkg.contains("melondualds") || pkg.contains("edenduo")) true else if (uid == null) false else {
                    // the session shows the app as u0a10123 on some systems, u0a123 on others
                    val app = uid % 100_000
                    // a window of the app on any screen other than the game's own (the game may be on the lower one;
                    // the Thor's lower panel may not be the screen the companion uses)
                    val cmd = Root.script("dualuse4", "dumpsys window windows | grep -E \"mSession=Session\\{[^ ]* [0-9]+:u[0-9]+a(\$2|\$3)\\}\" | grep -oE \"mDisplayId=[0-9]+\" | cut -d= -f2 | sort -u | grep -cvx \"\$1\"\n")
                    (cmd?.let { Root.exec("$it $gameDisplay $app ${app - 10_000}") }?.trim()?.toIntOrNull() ?: 0) > 0
                }
                val before = dualUse[pkg]?.second
                dualUse[pkg] = System.currentTimeMillis() to both
                if (before != both || c == null) { Glyphs.note("beide Bildschirme: $pkg (Spiel auf #$gameDisplay) → $both"); svc.ui.post { tick(svc) } }
                else if (System.currentTimeMillis() - (changedAt[pkg] ?: 0L) < 8_000) { kickSvc = svc; svc.ui.removeCallbacks(kick); svc.ui.postDelayed(kick, 1_000) }
            }.start()
        }
        return dualUse[pkg]?.second ?: true
    }

    // ---- the game bar on the launcher: folded to a small pill in the middle, opens on a tap, folds again by itself

    private var pill: FrameLayout? = null
    private var pillWm: WindowManager? = null
    private var pillKey: String? = null
    private var pillOpen = false
    private val fold = Runnable { if (pillOpen) { pillOpen = false; pillRender?.invoke() } }
    private var pillRender: (() -> Unit)? = null

    private fun showPill(svc: HugminnService, display: Int, gameDisplay: Int, pkg: String, rom: String?) {
        val key = "$display|$pkg|$rom"
        if (key == pillKey && pill != null) return
        hidePill()
        val base = rom?.substringAfterLast('/')?.substringBeforeLast('.')
        val icon = base?.let { File(svc.cacheDir, "art/icon_$it") }?.takeIf { it.exists() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
        val pal = Palette(svc)
        val name = GameTitle.titles[pkg] ?: Apps.label(svc, pkg)
        val where = if (gameDisplay == android.view.Display.DEFAULT_DISPLAY) "▲" else "▼"
        val box = FrameLayout(svc)
        fun bg(r: Int) = android.graphics.drawable.GradientDrawable().apply { cornerRadius = r.toFloat(); setColor(0xF0121619.toInt()); setStroke(svc.dp(1), (pal.primary and 0x00FFFFFF) or 0x77000000) }
        fun label(t: String, sp: Float, c: Int, bold: Boolean = false) = android.widget.TextView(svc).apply {
            text = t; textSize = sp; setTextColor(c); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        fun iconView(size: Int) = ImageView(svc).apply {
            if (icon != null) setImageBitmap(icon) else setBackgroundColor(pal.primary)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, size * 0.28f) } }
            layoutParams = android.widget.LinearLayout.LayoutParams(size, size)
        }
        fun button(t: String, primary: Boolean, act: () -> Unit) = android.widget.TextView(svc).apply {
            text = t; textSize = 14f; typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setTextColor(if (primary) 0xFF0F1A18.toInt() else 0xFFFFFFFF.toInt())
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = svc.dp(24).toFloat(); setColor(if (primary) pal.primary else 0x1AFFFFFF) }
            setPadding(svc.dp(16), 0, svc.dp(16), 0)
            minHeight = svc.dp(46)
            setOnClickListener { act() }
            layoutParams = android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(46)).apply { marginStart = svc.dp(8) }
        }
        val render = {
            box.removeAllViews()
            val row = android.widget.LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            if (!pillOpen) {
                row.background = bg(svc.dp(28))
                row.setPadding(svc.dp(6), svc.dp(6), svc.dp(18), svc.dp(6))
                row.addView(iconView(svc.dp(44)))
                row.addView(label(name, 14f, 0xFFFFFFFF.toInt(), true).apply { setPadding(svc.dp(10), 0, svc.dp(8), 0); maxWidth = svc.dp(260) })
                row.addView(label(where, 12f, pal.primary))
                // a tap brings the artwork back
                row.setOnClickListener { dismissedKey = null; hidePill(); tick(svc) }
            } else {
                row.background = bg(svc.dp(22))
                row.setPadding(svc.dp(12), svc.dp(10), svc.dp(10), svc.dp(10))
                row.addView(iconView(svc.dp(52)))
                val col = android.widget.LinearLayout(svc).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(svc.dp(12), 0, svc.dp(4), 0) }
                col.addView(label(name, 16f, 0xFFFFFFFF.toInt(), true).apply { maxWidth = svc.dp(220) })
                val min = CocoonSync.playedMinutes(pkg)
                col.addView(label("$where " + (if (gameDisplay == android.view.Display.DEFAULT_DISPLAY) t("läuft oben", "running on top") else t("läuft unten", "running below")) +
                    (if (min != null) " · $min min" else ""), 12f, 0xFFA9B4B8.toInt()))
                row.addView(col)
                row.addView(button(t("Artwork", "Artwork"), true) { dismissedKey = null; pillOpen = false; hidePill(); tick(svc) })
                row.addView(button(t("Zum Spiel", "To the game"), false) { pillOpen = false; pillRender?.invoke(); Thread { Displays.focusTo(gameDisplay) }.start() })
                row.setOnClickListener { pillOpen = false; pillRender?.invoke() }
                // folds again by itself
                svc.ui.removeCallbacks(fold)
                svc.ui.postDelayed(fold, 6_000)
            }
            box.addView(row, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
        pillRender = render
        render()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = svc.dp(14) }
        val w = Displays.wmFor(svc, display)
        // Cocoon's launcher: the pill sits at the top in the middle, between its profile and status capsules
        if (homeIsCocoon(svc)) { lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; lp.y = svc.dp(8) }
        runCatching { w.addView(box, lp); pill = box; pillWm = w; pillKey = key }.onFailure { Crash.note(svc, it) }
    }

    private fun homeIsCocoon(svc: HugminnService) = runCatching {
        svc.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName == CocoonSync.PKG
    }.getOrDefault(false)

    private fun hidePill() {
        val p = pill ?: run { pillKey = null; return }
        pill = null; pillKey = null; pillOpen = false; pillRender = null
        runCatching { pillWm?.removeViewImmediate(p) }
        pillWm = null
    }

    private fun hideArt() {
        HugminnService.instance?.let { CocoonMute.off(it, "companion"); light(it, true); GamePause.release(it, "sheet") }
        shade = null; recolor = null
        val v = view ?: run { shownKey = null; return }
        view = null
        shownKey = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }

    /** Root: hero and logo of a game out of Cocoon's media folder into Hugminn's cache (args: name, system). */
    private val ART = """
OUT="${'$'}(dirname "${'$'}0")/../../cache/art"
mkdir -p "${'$'}OUT"
U=${'$'}(stat -c %u "${'$'}OUT/..")
got=""
# Cocoon first, then ES-DE for what Cocoon lacks (before, ES-DE was never looked at once Cocoon's folder existed)
for c in /storage/*-*/Cocoon /storage/emulated/0/Cocoon /storage/*-*/ES-DE /storage/emulated/0/ES-DE; do [ -d "${'$'}c/downloaded_media" ] || continue
  # ES-DE names some systems differently from Cocoon (Michel's Pocket 6, 17.12.)
  # (both ways: the ROM folder may carry either name)
  alt=""; case "${'$'}2" in genesis) alt=megadrive;; megadrive) alt=genesis;; snesmsu1) alt=snes-msu1;; snes-msu1) alt=snesmsu1;; fbneo|mame) alt=arcade;; arcade) alt=fbneo;; n3ds) alt=3ds;; 3ds) alt=n3ds;; esac
  for kind in hero logo icon fanart marquee cover screenshot titlescreen media; do
    f=""
    case ${'$'}kind in hero) alts="hero fanart";; logo) alts="logo marquees";; fanart) alts="fanart hero";; marquee) alts="marquees logo";; cover) alts="covers 3dboxes";; screenshot) alts="screenshot_gameplay screenshots";; titlescreen) alts="screenshot_title titlescreens";; media) alts="physicalmedia";; *) alts="icon covers 3dboxes";; esac
    for sys in "${'$'}2" ${'$'}alt; do for a in ${'$'}alts; do for e in png jpg jpeg webp; do [ -f "${'$'}c/downloaded_media/${'$'}sys/${'$'}a/${'$'}1.${'$'}e" ] && { f="${'$'}c/downloaded_media/${'$'}sys/${'$'}a/${'$'}1.${'$'}e"; break 3; }; done; done; done
    [ -n "${'$'}f" ] || f=${'$'}(ls "${'$'}c"/downloaded_media/*/${'$'}kind/"${'$'}1".* 2>/dev/null | head -n 1)
    case " ${'$'}got " in *" ${'$'}kind "*) continue;; esac
    [ -n "${'$'}f" ] && cp "${'$'}f" "${'$'}OUT/.tmp_${'$'}{kind}_${'$'}1" && mv -f "${'$'}OUT/.tmp_${'$'}{kind}_${'$'}1" "${'$'}OUT/${'$'}{kind}_${'$'}1" && echo "${'$'}kind: ${'$'}f" && got="${'$'}got ${'$'}kind"
  done
done
chown -R ${'$'}U:${'$'}U "${'$'}OUT" 2>/dev/null
""".trimIndent() + "\n"
}
