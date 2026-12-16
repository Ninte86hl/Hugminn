package io.github.ninte86hl.hugminn

import android.net.Uri

/**
 * The game an emulator is running, as far as Android lets us see it (root):
 * 1. the file the frontend handed over when starting the emulator (the task's start intent, "dat=…"),
 * 2. otherwise a game file the emulator has open right now (/proc/<pid>/fd).
 * The file name is cleaned up into a title: "Metroid Fusion (USA).gba" → "Metroid Fusion".
 */
object GameTitle {
    /** package → game title (only for apps where one was found). */
    @Volatile var titles: Map<String, String> = emptyMap()
        private set

    /** The emulator shows its own menu: no game for it any more. */
    fun forget(pkg: String) {
        if (titles.containsKey(pkg)) titles = titles - pkg
        if (romPaths.containsKey(pkg)) romPaths = romPaths - pkg
    }

    /** package → the game file (ROM path) the title came from, where one is known. */
    @Volatile var romPaths: Map<String, String> = emptyMap()
        private set

    /** Hugminn itself started [rom] in [pkg] (game change): known at once, without looking it up. */
    /** The game file Hugminn itself started last per emulator (beats the emulator's own "last played"). */
    private val startedName = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** The start intent's game file per emulator, while the lookup runs. */
    private var datName: String? = null

    /** A launcher start Hugminn stopped and that was cancelled (bridge): its file is not the running game. */
    val declined = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** melonDS's last start time per game file (rom_data.json "lastPlayed"): the one that changed is the game just started. */
    private val melonSeen = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** The game melonDS runs (from its rom_data.json): path and title – the other lookups find nothing for it. */
    private val melonNow = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()

    /** melonDS's running game as found at its last game screen (sets [lastRom]). */
    /** Emulators that keep no game file open (melonDS, Joey64): the game they were last told to start counts. */
    private fun keepsNoFile(pkg: String) = pkg.startsWith("me.magnum.melon") || pkg.startsWith("com.joeysretro.joey64")

    private fun fromMelon(pkg: String): String? = melonNow[pkg]?.let { (p, t) -> lastRom = p; t }

    /** "lastPlayed" as a time: a number, or a date in one of the usual forms; 0 when not readable. */
    private fun melonTime(raw: String): Long {
        raw.toLongOrNull()?.let { return it }
        val v = raw.trim('"').replace('\u202F', ' ').replace('\u00A0', ' ')
        runCatching { return java.time.Instant.parse(v).toEpochMilli() }
        for (f in listOf("MMM d, yyyy h:mm:ss a", "MMM d, yyyy HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "EEE MMM dd HH:mm:ss zzz yyyy"))
            runCatching { java.text.SimpleDateFormat(f, java.util.Locale.US).parse(v)?.time }.getOrNull()?.let { return it }
        return 0L
    }

    /**
     * melonDS (Watermelon DS) opened its game screen: it keeps no file open and logs no path, but notes in its
     * rom_data.json when each game was last played – the game whose time changed (or the newest) is the one
     * running. Its card goes to the switcher's history. Off the main thread.
     */
    fun melonStarted(svc: HugminnService, pkg: String) {
        if (!pkg.startsWith("me.magnum.melon")) return
        Thread { runCatching {
            Thread.sleep(1_500)
            val out = Root.execLong("cat /data/data/$pkg/files/rom_data.json", 5_000)?.trim()?.takeIf { it.startsWith("[") } ?: return@runCatching
            val arr = org.json.JSONArray(out)
            val all = (0 until arr.length()).mapNotNull { k -> arr.optJSONObject(k) }
                .filter { it.has("lastPlayed") && !it.isNull("lastPlayed") }
                .map { o -> Triple(o, o.optString("fileName"), o.opt("lastPlayed").toString()) }
            if (all.isEmpty()) { Glyphs.note("melon: kein Spiel mit Startzeit"); return@runCatching }
            val first = melonSeen.isEmpty()
            val changed = if (first) emptyList() else all.filter { melonSeen[it.second] != it.third }
            all.forEach { melonSeen[it.second] = it.third }
            // started by a launcher or by Hugminn: that start knows the game (melonDS notes only games picked in
            // its own list) – nothing changed here means no game was picked in the list
            if (CocoonArt.justLaunched(pkg, 15_000)) { Glyphs.note("melon: Start von außen – Spiel bekannt (${titles[pkg]})"); return@runCatching }
            if (!first && changed.isEmpty()) { Glyphs.note("melon: keine neue Startzeit – Spiel bleibt ${titles[pkg]}"); return@runCatching }
            val pick = (changed.ifEmpty { all }).maxByOrNull { melonTime(it.third) } ?: return@runCatching
            val o = pick.first
            val path = o.optString("uri").ifEmpty { null }?.let { pathOfIntent(it) } ?: return@runCatching
            // the file's name reads better than the cartridge's header name (MARIO KART DS)
            val name = fromPath(path) ?: o.optString("name").ifEmpty { null }
            Glyphs.note("melon: läuft ${name ?: path.substringAfterLast('/')} (zuletzt gespielt ${pick.third}${if (changed.isEmpty()) ", neueste" else ", geändert"})")
            if (declined[pkg] == path.substringAfterLast('/')) return@runCatching
            val title = name ?: path.substringAfterLast('/').substringBeforeLast('.')
            melonNow[pkg] = path to title
            setKnown(pkg, path, title)
            History.fromEmulator(svc, pkg, path, name)
        }.onFailure { Glyphs.note("melon: rom_data.json nicht lesbar – $it") } }.start()
    }

    fun setKnown(pkg: String, rom: String, title: String) {
        declined.remove(pkg)
        if (keepsNoFile(pkg)) melonNow[pkg] = rom to title
        startedName[pkg] = java.net.URLDecoder.decode(rom, "UTF-8").substringAfterLast('/').substringAfterLast("%2F")
        romPaths = romPaths + (pkg to rom)
        titles = titles + (pkg to title)
    }
    /** The game file the last lookup found (set by the lookups, read right after them). */
    private var lastRom: String? = null

    /** What the last search saw (test builds report it). */
    @Volatile var diag = ""

    private val romExt = setOf(
        "gba", "gb", "gbc", "nes", "fds", "sfc", "smc", "n64", "z64", "v64", "nds", "dsi", "3ds", "cia", "cci", "cxi", "zcci", "zcia", "zcxi", "z3dsx", "3dsx", "nro",
        "iso", "cso", "chd", "pbp", "bin", "cue", "img", "ccd", "mds", "m3u", "gcm", "gcz", "rvz", "wbfs", "wia", "ciso", "wad",
        "xci", "nsp", "nca", "md", "gen", "smd", "sms", "gg", "32x", "pce", "sgx", "a26", "a78", "lnx", "ngp", "ngc", "ws", "wsc",
        "vb", "gdi", "cdi", "elf", "wua", "wud", "wux", "rpx", "pkg", "xex", "pup", "psvita", "vpk", "zip", "7z", "j64", "jag", "col", "int", "min", "pce", "sv", "wsx", "dsk", "adf",
    )

    /** Called with the task list (background thread). */
    fun update(svc: HugminnService, tasks: List<Pair<String, String?>>) {
        val res = HashMap<String, String>()
        val roms = HashMap<String, String>()
        val d = StringBuilder()
        for ((pkg, dat) in tasks) {
            if (res.containsKey(pkg)) continue
            if (Apps.typeOf(pkg) == AppType.APP) continue
            d.append(pkg).append(": dat=").append(dat?.take(160)).append('\n')
            // what the emulator has open now beats the start intent (a reused task keeps its first one)
            lastRom = null
            datName = dat?.let { java.net.URLDecoder.decode(it, "UTF-8").substringAfterLast('/') }
            val open = fromOpenFiles(pkg, d)
            // an emulator that keeps its game open and has none open now: in its menus, no game
            // its own menus on screen (game list, start screen): no game – whatever it played before
            // RetroArch: menu and game are one screen – a game runs only while a core is loaded
            val menu = CocoonArt.inMenu(svc, pkg) == true || (pkg.startsWith("com.retroarch") && !raCore(pkg).also { d.append("  RetroArch-Core geladen: ").append(it).append('\n') })
            val title = if (menu) null.also { d.append("  (im eigenen Menü: ").append(svc.activityOf[pkg]).append(")\n") }
                else if (open == null && openChecked && holdsOpen(pkg)) null.also { d.append("  (kein Spiel offen: im Menü)\n") }
                else open ?: (if (keepsNoFile(pkg)) fromMelon(pkg) else null) ?: fromLog(pkg, d) ?: fromRetroArchHistory(pkg, d)
                    ?: fromMelon(pkg)
                    ?: fromCocoonLaunch(pkg, d)?.let { t ->
                        // Cocoon's last start was stopped and cancelled (bridge): the game before it runs
                        if (declined[pkg] != null && lastRom?.substringAfterLast('/')?.substringAfterLast("%2F") == declined[pkg]) {
                            d.append("  (Cocoon-Start abgelehnt – bleibt beim laufenden)\n"); lastRom = romPaths[pkg]; titles[pkg]
                        } else t
                    }
                ?: dat?.let { fromPath(it, folderOk = true)?.also { _ -> pathOfIntent(it)?.let { p -> lastRom = p } } }
            d.append("  → ").append(title).append('\n')
            if (title != null) res[pkg] = title
            if (title != null) lastRom?.let { r -> (pathOfIntent(r) ?: r).let { roms[pkg] = it; d?.append("  ROM: ")?.append(it)?.append('\n') } }
        }
        titles = res
        romPaths = roms
        diag = d.toString()
    }

    /**
     * Looks up the game [pkg] is running right now (for profiles per game) and keeps it in [titles].
     * Only for emulators; takes a few root calls, so call it off the main thread.
     */
    fun current(pkg: String): String? {
        if (Apps.typeOf(pkg) == AppType.APP) return null
        lastRom = null
        val open = fromOpenFiles(pkg)
        if (open == null && openChecked && holdsOpen(pkg)) {
            // in the emulator's menus (no game open): forget the last game
            if (titles.containsKey(pkg)) titles = titles - pkg
            if (romPaths.containsKey(pkg)) romPaths = romPaths - pkg
            return null
        }
        val t = open ?: (if (keepsNoFile(pkg)) fromMelon(pkg) else null) ?: fromLog(pkg, null) ?: fromRetroArchHistory(pkg, null) ?: fromMelon(pkg) ?: titles[pkg]
        if (t != null && titles[pkg] != t) titles = titles + (pkg to t)
        lastRom?.let { r -> (pathOfIntent(r) ?: r).let { p ->
            if (romPaths[pkg] != p) romPaths = romPaths + (pkg to p)
            // the switcher's history: a game started in the emulator itself gets its card as well (known ones go to the top)
            if (open != null && p.startsWith("/")) HugminnService.instance?.let { svc -> runCatching { History.fromEmulator(svc, pkg, p, t) } }
        } }
        return t
    }

    private fun fromOpenFiles(pkg: String, d: StringBuilder? = null): String? {
        openChecked = false
        val out = Root.execLong("ls -l /proc/\$(pidof -s ${Root.quote(pkg)})/fd 2>/dev/null", 3_000) ?: return null
        openChecked = out.contains(" -> ")
        // the largest-looking game file wins; .zip only if nothing else is open
        // only files on the storage (games), not the app's own caches or the system
        // newest first: the highest file number was opened last (after switching games the old
        // file may still be open for a moment)
        val paths = out.lines().mapNotNull { l ->
            val p = l.substringAfter(" -> ", "").takeIf { it.startsWith("/") } ?: return@mapNotNull null
            val fd = l.substringBefore(" -> ").trim().substringAfterLast(' ').toIntOrNull() ?: 0
            fd to p
        }.filter { (_, p) -> storage.any { p.startsWith(it) } && !p.contains("/Android/data/") && !isBios(p) }
            .sortedByDescending { it.first }.map { it.second }.distinct()
        val games = paths.filter { ext(it) in romExt && ext(it) != "zip" && ext(it) != "7z" }
            .ifEmpty { paths.filter { ext(it) == "zip" || ext(it) == "7z" } }
        d?.append("  offene Spieldateien: ")?.append(paths.take(4).joinToString(" | "))?.append('\n')
        if (games.isNotEmpty()) learnedOpen.add(pkg)
        // several games open at once (Eden keeps its whole library open): the one Hugminn started, else the
        // start intent's, else the one the emulator itself last started
        if (games.size > 1) listOfNotNull(startedName[pkg], datName).firstNotNullOfOrNull { n -> games.firstOrNull { it.substringAfterLast('/') == n } }?.let {
            d?.append("  gestartet: ")?.append(it.substringAfterLast('/'))?.append('\n'); lastRom = it; return fromPath(it)
        }
        if (games.size > 1) lastStarted(pkg)?.let { name ->
            games.firstOrNull { it.substringAfterLast('/') == name }?.let { d?.append("  zuletzt gestartet: ")?.append(name)?.append('\n'); lastRom = it; return fromPath(it) }
        }
        return games.firstOrNull()?.let { lastRom = it; fromPath(it) }
    }

    /** RetroArch has a core (and so a game) loaded: a libretro library in its memory. */
    fun raCore(pkg: String): Boolean =
        // every process of RetroArch: the core sits in the game's one, not always the first
        Root.execLong("for p in \$(pidof ${Root.quote(pkg)}); do grep -q '_libretro' /proc/\$p/maps 2>/dev/null && echo CORE; done; echo END", 3_000)
            ?.takeIf { it.contains("END") }?.let { out -> out.contains("CORE").also { Glyphs.note("retroarch: Spiel geladen=$it"); seen(pkg, it) } } ?: true

    /** What RetroArch had loaded when last looked (time, game loaded) – the state from before a new start counts. */
    private val raSeen = java.util.concurrent.ConcurrentHashMap<String, MutableList<Pair<Long, Boolean>>>()
    private fun seen(pkg: String, v: Boolean) { val l = raSeen.getOrPut(pkg) { java.util.Collections.synchronizedList(mutableListOf()) }; l += System.currentTimeMillis() to v; while (l.size > 20) l.removeAt(0) }
    /** Loaded or not at the last look before [at] (within 10 minutes); null: not looked. */
    fun raLoadedBefore(pkg: String, at: Long): Boolean? = raSeen[pkg]?.toList()?.lastOrNull { it.first < at - 300 && it.first > at - 600_000 }?.second

    /** The file name of the game the emulator itself last started ("…_LastPlayed" times in its settings, as Eden keeps them). */
    private fun lastStarted(pkg: String): String? {
        val out = Root.execLong("grep -h '_LastPlayed' /data/data/$pkg/shared_prefs/*.xml 2>/dev/null", 3_000) ?: return null
        return Regex("name=\"([^\"]+)_LastPlayed\" value=\"(\\d+)\"").findAll(out)
            .maxByOrNull { it.groupValues[2].toLongOrNull() ?: 0L }
            ?.groupValues?.get(1)?.let { java.net.URLDecoder.decode(it.replace("+", "%2B"), "UTF-8").substringAfterLast('/') }
    }

    /** The last open-files look reached the app (it runs and its files could be listed). */
    @Volatile private var openChecked = false
    private val learnedOpen = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())
    private val keepsOpen = listOf("org.azahar_emu", "org.citra", "io.github.lime3ds", "io.github.borked3ds", "io.github.mandarine3ds", "org.thread3d",
        "org.dolphinemu", "com.github.stenzek.duckstation", "com.armsx2", "dev.eden", "org.yuzu", "org.sudachi", "org.ppsspp")

    /** Emulators that keep the running game's file open: none open means no game (still in their menus). */
    fun holdsOpen(pkg: String) = pkg in learnedOpen || keepsOpen.any { pkg.startsWith(it) }

    /** BIOS and system files (a GBA core keeps gba_bios.bin open, not the game). */
    private fun isBios(p: String): Boolean {
        val l = p.lowercase()
        return l.contains("/bios/") || l.contains("/system/") || l.substringAfterLast('/').contains("bios")
    }

    private val storage = listOf("/storage/", "/sdcard/", "/mnt/media_rw/", "/mnt/user/")

    /**
     * Most emulators write the file they load into the system log ("Loading content file: …").
     * The newest such line of the app wins.
     */
    private fun fromLog(pkg: String, d: StringBuilder?): String? {
        val exts = romExt.joinToString("|")
        // long commands come back empty from the root service: the search runs as a small script
        val cmd = Root.script("gamelog", "logcat -d -v brief -t 6000 --pid=\$(pidof -s \"\$1\") 2>/dev/null | grep -iE '\\.($exts)([^a-z0-9]|\$)' | tail -n 5\n")
            ?: return null
        val out = Root.execLong("$cmd ${Root.quote(pkg)}", 4_000) ?: return null
        val rx = Regex("""((?:/storage/|/sdcard/|/mnt/|content://)[^"'\n]*?\.(?:$exts))(?=[^A-Za-z0-9]|$)""", RegexOption.IGNORE_CASE)
        val hit = out.lines().asReversed().firstNotNullOfOrNull { l -> rx.findAll(l).lastOrNull()?.groupValues?.get(1) }
        d?.append("  Log: ")?.append(hit ?: out.lines().lastOrNull()?.take(160))?.append('\n')
        return hit?.let { lastRom = it; fromPath(it) }
    }

    /**
     * RetroArch keeps a history of started games; the newest entry is the running one. Two RetroArch apps
     * can share a history or each keep their own: every history found is read, the entries started with
     * this app's own cores count, and the most recently written file wins.
     */
    private fun fromRetroArchHistory(pkg: String, d: StringBuilder?): String? {
        if (!pkg.startsWith("com.retroarch")) return null
        val files = listOf(
            "/storage/emulated/0/RetroArch/playlists/builtin/content_history.lpl",
            "/storage/emulated/0/Android/data/$pkg/files/playlists/builtin/content_history.lpl",
            "/storage/emulated/0/Android/data/$pkg/files/RetroArch/playlists/builtin/content_history.lpl",
            "/data/data/$pkg/playlists/builtin/content_history.lpl",
            "/data/data/$pkg/files/playlists/builtin/content_history.lpl",
            "/data/data/$pkg/files/RetroArch/playlists/builtin/content_history.lpl",
        )
        fun field(e: String, k: String) = Regex("\"$k\"\\s*:\\s*\"([^\"]*)\"").find(e)?.groupValues?.get(1)
        // one small script reads all of them (long commands come back empty from the root service)
        // the paths are built in the script from the package name: a short command
        val list = files.joinToString(" ") { "\"" + it.replace("/$pkg/", "/\$1/") + "\"" }
        val cmd = Root.script("rahist", "for f in $list; do t=\$(stat -c %Y \"\$f\" 2>/dev/null) || continue; echo \"@@FILE \$t \$f\"; head -c 24000 \"\$f\"; echo; done\n")
            ?: return null
        val out = Root.execLong("$cmd ${Root.quote(pkg)}", 4_000) ?: return null
        var best: Pair<Long, String>? = null
        for (part in out.split("@@FILE ").drop(1)) {
            val head = part.substringBefore('\n')
            val time = head.substringBefore(' ').toLongOrNull() ?: 0L
            val f = head.substringAfter(' ')
            if (!part.contains("\"path\"")) continue
            // entries in order (newest first)
            val entries = part.split(Regex("\\}\\s*,\\s*\\{")).filter { it.contains("\"path\"") }
            val mine = entries.firstOrNull { field(it, "core_path")?.contains("/$pkg/") == true }
                // a history only this app writes to (its own folder) without core paths
                ?: entries.firstOrNull()?.takeIf { f.contains("/$pkg/") && field(it, "core_path").isNullOrBlank() }
            d?.append("  RetroArch-Verlauf ")?.append(f.substringBefore("/playlists").takeLast(40))?.append(" (")?.append(time)?.append("): ")
                ?.append(mine?.let { field(it, "path")?.substringAfterLast('/') } ?: "nichts von $pkg")?.append('\n')
            if (mine != null && (best == null || time > best.first)) best = time to mine
        }
        val e = best?.second ?: run { d?.append("  RetroArch-Verlauf: nicht gefunden\n"); return null }
        val path = field(e, "path")?.takeIf { !isBios(it) }
        val label = field(e, "label")
        val fromLabel = label?.takeIf { it.isNotBlank() && it != "N/A" }?.let { clean(it) }
        path?.substringBefore('#')?.let { lastRom = it }
        return fromLabel ?: path?.substringBefore('#')?.let { fromPath(it) }
    }

    /**
     * The game file behind a start intent: a plain path, or a storage document
     * ("content://…/document/69EF-F0AC%3AROMs%2Fn64%2FMario Kart 64.z64" → "/storage/69EF-F0AC/ROMs/n64/Mario Kart 64.z64",
     * "primary:" → /storage/emulated/0) – so the artwork can be found for emulators started that way (Mupen64Plus).
     */
    private var cocoonLog: Pair<Long, List<String>>? = null

    /** "Player: RetroArch (64 bits) - mesen (com.retroarch.aarch64/…Activity)": the package in the last brackets. */
    fun playerOf(line: String): String? = Regex("\\(([A-Za-z0-9_.]+)/").findAll(line).lastOrNull()?.groupValues?.get(1)

    /**
     * Cocoon writes every start into Cocoon/launch_debug.log ("Player: Name (pkg/activity)" then
     * "Resolved file: /storage/…"); the newest start with this app is the game it plays. Works for
     * emulators that get the game as an extra and keep no file open (WatermelonDS).
     */
    private fun fromCocoonLaunch(pkg: String, d: StringBuilder?): String? {
        val now = System.currentTimeMillis()
        val lines = cocoonLog?.takeIf { now - it.first < 3_000 }?.second ?: run {
            val cmd = Root.script("cocoonlaunch", "for f in /storage/*/Cocoon/launch_debug.log /storage/emulated/0/Cocoon/launch_debug.log; do [ -f \"\$f\" ] && grep -E 'Player: |Resolved file: ' \"\$f\" | tail -n 60; done\n")
                ?: return null
            (Root.execLong(cmd, 3_000) ?: "").lines().also { cocoonLog = now to it }
        }
        var player: String? = null
        var hit: String? = null
        // only a start from Cocoon that led to the emulator running now (not one from an earlier run of it)
        val since = (Root.exec("stat -c %Y /proc/\$(pidof -s ${Root.quote(pkg)})")?.trim()?.toLongOrNull() ?: 0L) * 1000 - 60_000
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        var fresh = false
        for (l in lines) {
            if (l.contains("Player: ")) {
                player = playerOf(l)
                val t = Regex("\\[(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)").find(l)?.groupValues?.get(1)?.let { runCatching { fmt.parse(it)?.time }.getOrNull() }
                fresh = t == null || t >= since
            }
            else if (l.contains("Resolved file: ") && player == pkg && fresh) hit = l.substringAfter("Resolved file: ").substringBefore(" (exists")
        }
        d?.append("  Cocoon-Start: ")?.append(hit ?: "nichts")?.append('\n')
        return hit?.takeIf { !isBios(it) }?.let { lastRom = it; fromPath(it) }
    }

    fun pathOfIntent(raw: String): String? {
        val s = Uri.decode(raw.trim().trimEnd('}', ',')).substringBefore('?')
        if (s.startsWith("/")) return s
        if (!s.startsWith("content://")) return null
        val doc = s.substringAfterLast("/document/", "").ifEmpty { s.substringAfterLast("/tree/", "") }.ifEmpty { return null }
        val vol = doc.substringBefore(':', "").ifEmpty { return null }
        val rest = doc.substringAfter(':')
        return (if (vol == "primary") "/storage/emulated/0/" else "/storage/$vol/") + rest
    }

    private fun ext(p: String) = p.substringAfterLast('/').substringAfterLast('.', "").lowercase()

    /** "content://…/primary%3ARoms%2Fgba%2FMetroid%20Fusion%20(USA).gba" → "Metroid Fusion". */
    fun fromPath(raw: String, folderOk: Boolean = false): String? {
        var s = Uri.decode(raw.trim().trimEnd('}', ',')).substringBefore('?')
        s = s.trimEnd('/').substringAfterLast('/').substringAfterLast(':')
        val e = s.substringAfterLast('.', "").lowercase()
        // a game folder (Wii U, PS3 …) has no extension: its name is the title
        if (e in romExt) s = s.substringBeforeLast('.')
        else if (!folderOk || (e.isNotEmpty() && e.length <= 4 && e.all { it.isLetterOrDigit() })) return null
        // a second extension like ".xiso" in "Game.xiso.iso"
        if (s.substringAfterLast('.', "").lowercase() in setOf("xiso", "nkit", "iso", "dec")) s = s.substringBeforeLast('.')
        return clean(s)
    }

    /** "Metroid Fusion (USA) [!]" → "Metroid Fusion". */
    private fun clean(name: String): String? {
        val s = name.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "") // (USA), [!], (Rev 1) …
            .replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()
        return article(fixCaps(s)).takeIf { it.length >= 2 }
    }

    /**
     * The article back to the front, as the game is called: "Legend of Zelda, The - A Link to the Past"
     * → "The Legend of Zelda - A Link to the Past" (also Der/Die/Das, Le/La/Les, El/Los/Las, Il …).
     */
    fun article(name: String): String {
        val m = Regex("""^(.+?), (The|A|An|Der|Die|Das|Le|La|Les|L'|El|Los|Las|Il|Lo|Gli|I)(\s*[-:–].*)?$""").find(name) ?: return name
        val (base, art, rest) = m.destructured
        return (if (art.endsWith("'")) "$art$base" else "$art $base") + rest
    }

    private val smallWords = setOf("OF", "A", "AN", "TO", "IN", "ON", "AT", "BY", "OR", "THE", "AND", "FOR")
    private val commonShort = setOf("THE", "AND", "FOR", "NOT", "ARE", "YOU", "ONE", "TWO", "NEW", "BIG", "ALL", "OUT", "WAR", "MAN", "SKY", "SEA", "DAY", "AGE", "RUN")
    private val roman = Regex("^[IVXLC]+$")

    /**
     * Words written in capitals get normal case ("THE LEGEND OF ZELDA" → "The Legend of Zelda"),
     * abbreviations and numerals stay (HD, DX, 3D, II, NBA).
     */
    private fun fixCaps(title: String): String {
        val words = title.split(' ')
        return words.mapIndexed { i, w ->
            val letters = w.filter { it.isLetter() }
            if (letters.isEmpty() || letters.any { it.isLowerCase() }) return@mapIndexed w
            val core = letters.uppercase()
            when {
                roman.matches(core) && core.length <= 4 -> w
                i > 0 && core in smallWords -> w.lowercase()
                core.length >= 4 || core in commonShort -> w.lowercase().replaceFirstChar { it.uppercase() }
                else -> w
            }
        }.joinToString(" ")
    }
}
