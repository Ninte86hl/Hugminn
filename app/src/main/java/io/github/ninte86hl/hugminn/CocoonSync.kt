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
    private val loading = HashSet<String>()
    private val waitingSince = HashMap<String, Long>()
    /** The artwork brightened by a tap (stays so for the next games too). */
    private var bright = false

    fun tick(svc: HugminnService) {
        val mode = svc.prefs.cocoonDim
        val other = Displays.second(svc)
        if (mode == 0 || other == null || svc.overlayBusy()) return hide()
        val top = svc.topAppOn(android.view.Display.DEFAULT_DISPLAY)
        val low = svc.topAppOn(other.id)
        fun game(p: String?) = p != null && Apps.typeOf(p) != AppType.APP
        val (pkg, target) = when {
            game(top) && low == null -> top!! to other.id
            game(low) && top == null -> low!! to android.view.Display.DEFAULT_DISPLAY
            else -> return hide()
        }
        val rom = GameTitle.romPaths[pkg]
        // the game is not known yet (no switcher opened): look it up; nothing shown for up to 3 s meanwhile,
        // so the artwork comes at once instead of first a dark screen
        if (rom == null && mode == 1) {
            if (loading.add(pkg)) Thread { try { GameTitle.current(pkg) } finally { svc.ui.post { loading.remove(pkg); tick(svc) } } }.start()
            val first = waitingSince.getOrPut(pkg) { System.currentTimeMillis() }
            if (System.currentTimeMillis() - first < 3_000) return
        } else waitingSince.remove(pkg)
        val key = "$target|${rom ?: pkg}|$mode"
        // the launcher let through (⌂): a small game bar on it instead
        if (key == dismissedKey) return showPill(svc, target, if (target == other.id) android.view.Display.DEFAULT_DISPLAY else other.id, pkg, rom)
        hidePill()
        dismissedKey = null
        if (key == shownKey) return
        val base = rom?.substringAfterLast('/')?.substringBeforeLast('.')
        val platform = rom?.substringBeforeLast('/')?.substringAfterLast('/')?.lowercase()
        if (mode == 1 && base != null && platform != null) {
            val dir = File(svc.cacheDir, "art")
            val hero = File(dir, "hero_$base")
            // once per game (also for older cached ones, which had no icon yet)
            if (!File(dir, "tried2_$base").exists()) {
                // fetch the pictures first (root copies them out of the SD card), then show
                if (loading.add(base)) Thread {
                    try {
                        dir.mkdirs()
                        // the folder the user granted first (no root), else root
                        if (!fromTree(svc, base, platform, dir)) Root.script("cocoonart", ART)?.let { Root.execLong("$it ${Root.quote(base)} ${Root.quote(platform)}", 15_000) }
                            ?.let { Glyphs.note("cocoon-art: ${it.take(160)}") }
                        File(dir, "tried2_$base").writeText("")
                    } finally { svc.ui.post { loading.remove(base); tick(svc) } }
                }.start()
                return
            }
        }
        show(svc, target, key, if (mode == 1 && base != null) File(svc.cacheDir, "art/hero_$base") else null,
            if (mode == 1 && base != null) File(svc.cacheDir, "art/logo_$base") else null)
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
        for (kind in listOf("hero", "logo", "icon")) {
            for (e in listOf("png", "jpg", "jpeg", "webp")) {
                val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, "$root/downloaded_media/$platform/$kind/$base.$e")
                val ok = runCatching {
                    svc.contentResolver.openInputStream(doc)?.use { inp -> File(dir, "${kind}_$base").outputStream().use { inp.copyTo(it) } } != null
                }.getOrDefault(false)
                if (ok) { any = true; break }
            }
        }
        Glyphs.note("cocoon-art (Ordner): $platform/$base → ${if (any) "gefunden" else "nicht gefunden"}")
        return any
    }

    private fun show(svc: HugminnService, display: Int, key: String, hero: File?, logo: File?) {
        hideArt()
        val ctx = Displays.wmFor(svc, display)
        val root = FrameLayout(svc).apply {
            // fully opaque: nothing of the launcher shines through; the artwork itself is dimmed
            setBackgroundColor(0xFF000000.toInt())
        }
        var heroView: ImageView? = null
        hero?.takeIf { it.exists() }?.let { f ->
            runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()?.let { b ->
                root.addView(ImageView(svc).apply { setImageBitmap(b); scaleType = ImageView.ScaleType.CENTER_CROP; alpha = if (bright) 1f else 0.55f; heroView = this },
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            }
        }
        logo?.takeIf { it.exists() }?.let { f ->
            runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()?.let { b ->
                root.addView(ImageView(svc).apply { setImageBitmap(b); scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 1f },
                    FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                        val m = svc.dp(60); setMargins(m, m, m, m)
                    })
            }
        }
        // a tap: the artwork brighter or dimmed again
        root.setOnClickListener {
            bright = !bright
            heroView?.animate()?.alpha(if (bright) 1f else 0.55f)?.setDuration(250)?.start()
        }
        // the launcher symbol: lets the launcher through to start another game (until something changes)
        val pal = Palette(svc)
        root.addView(android.widget.TextView(svc).apply {
            text = "⌂"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0x99000000.toInt()); setStroke(svc.dp(2), pal.primary) }
            setOnClickListener { dismissedKey = key; hideArt(); tick(svc) }
        }, FrameLayout.LayoutParams(svc.dp(56), svc.dp(56), Gravity.BOTTOM or Gravity.END).apply { val m = svc.dp(18); setMargins(m, m, m, m) })
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        root.alpha = 0f
        runCatching { ctx.addView(root, lp); view = root; wm = ctx; shownKey = key; root.animate().alpha(1f).setDuration(200).start() }
            .onFailure { Crash.note(svc, it) }
    }

    fun hide() { hideArt(); hidePill() }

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
                row.setOnClickListener { pillOpen = true; pillRender?.invoke() }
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
        runCatching { w.addView(box, lp); pill = box; pillWm = w; pillKey = key }.onFailure { Crash.note(svc, it) }
    }

    private fun hidePill() {
        val p = pill ?: run { pillKey = null; return }
        pill = null; pillKey = null; pillOpen = false; pillRender = null
        runCatching { pillWm?.removeViewImmediate(p) }
        pillWm = null
    }

    private fun hideArt() {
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
for c in /storage/*-*/Cocoon /storage/emulated/0/Cocoon; do [ -d "${'$'}c/downloaded_media" ] || continue
  for kind in hero logo icon; do
    f=""
    for e in png jpg jpeg webp; do [ -f "${'$'}c/downloaded_media/${'$'}2/${'$'}kind/${'$'}1.${'$'}e" ] && { f="${'$'}c/downloaded_media/${'$'}2/${'$'}kind/${'$'}1.${'$'}e"; break; }; done
    [ -n "${'$'}f" ] || f=${'$'}(ls "${'$'}c"/downloaded_media/*/${'$'}kind/"${'$'}1".* 2>/dev/null | head -n 1)
    [ -n "${'$'}f" ] && cp "${'$'}f" "${'$'}OUT/${'$'}{kind}_${'$'}1" && echo "${'$'}kind: ${'$'}f"
  done
  break
done
chown -R ${'$'}U:${'$'}U "${'$'}OUT" 2>/dev/null
""".trimIndent() + "\n"
}
