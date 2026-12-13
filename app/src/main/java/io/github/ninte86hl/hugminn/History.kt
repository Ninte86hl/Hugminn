package io.github.ninte86hl.hugminn

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The switcher's history: the last 20 games and apps, newest first, kept across restarts. Games come from
 * Cocoon's start log (file, emulator, RetroArch core and how Cocoon started it, so Hugminn can start them
 * again itself); apps from coming to the front. Each game is its own entry, even several in one emulator.
 */
object History {
    const val MAX = 20

    data class Entry(
        val pkg: String,
        val rom: String? = null,
        val title: String? = null,
        val core: String? = null,
        val action: String? = null,
        val data: String? = null,
        val component: String? = null,
        val extras: String? = null,
        val romUri: String? = null,
        val at: Long = System.currentTimeMillis(),
    ) {
        val isGame get() = rom != null
        fun key() = rom ?: pkg
    }

    @Volatile private var cache: List<Entry>? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("history", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Entry> = cache ?: load(ctx).also { cache = it }

    private fun load(ctx: Context): List<Entry> = runCatching {
        val arr = JSONArray(prefs(ctx).getString("list", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            fun s(k: String) = o.optString(k, "").ifEmpty { null }
            Entry(o.getString("pkg"), s("rom"), s("title")?.let { GameTitle.article(it) }, s("core"), s("action"), s("data"), s("component"), s("extras"), s("romUri"), o.optLong("at"))
        }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, list: List<Entry>) {
        cache = list
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().apply {
                put("pkg", e.pkg); put("at", e.at)
                e.rom?.let { put("rom", it) }; e.title?.let { put("title", it) }; e.core?.let { put("core", it) }
                e.action?.let { put("action", it) }; e.data?.let { put("data", it) }; e.component?.let { put("component", it) }
                e.extras?.let { put("extras", it) }; e.romUri?.let { put("romUri", it) }
            })
        }
        prefs(ctx).edit().putString("list", arr.toString()).apply()
    }

    /** At most 10 games and 10 apps (the newest of each kind; the order stays). */
    private fun capped(list: List<Entry>): List<Entry> {
        val games = list.filter { it.isGame }.take(10).toSet()
        val apps = list.filter { !it.isGame }.take(10).toSet()
        return list.filter { it in games || it in apps }
    }

    /** A game was started (Cocoon's log): to the top; an older entry of the same file goes. */
    @Synchronized fun addGame(ctx: Context, e: Entry) {
        if (e.component != null && e.rom != null && !RetroArch.isRa(e.pkg)) saveTemplate(ctx, e)
        // the same game under another path of the card (/mnt/user/0/… from the emulator, /storage/… from the launcher): one card
        val name = e.rom?.substringAfterLast('/')
        val list = all(ctx).filter { it.key() != e.key() && !(name != null && it.isGame && it.pkg == e.pkg && it.rom?.substringAfterLast('/') == name) }
        save(ctx, capped(listOf(e) + list))
    }

    /** An emulator whose game card was removed: it stays as an inactive emulator card (category Emulators). */
    @Synchronized fun addEmulator(ctx: Context, pkg: String) {
        val list = all(ctx).filter { it.isGame || it.pkg != pkg }
        save(ctx, capped(listOf(Entry(pkg)) + list))
    }

    /** An app came to the front (not emulators: their games are the entries). */
    @Synchronized fun addApp(ctx: Context, pkg: String) {
        if (Apps.typeOf(pkg) != AppType.APP) return
        val list = all(ctx)
        if (list.firstOrNull()?.let { !it.isGame && it.pkg == pkg } == true) return
        save(ctx, capped(listOf(Entry(pkg)) + list.filter { it.isGame || it.pkg != pkg }))
    }

    /** The game in [pkg] seen again (it is played): to the top, the rest of its entry kept. */
    @Synchronized fun touchGame(ctx: Context, rom: String) {
        val list = all(ctx)
        val e = list.firstOrNull { it.rom == rom } ?: return
        if (list.first() === e) return
        save(ctx, listOf(e.copy(at = System.currentTimeMillis())) + list.filter { it !== e })
    }

    /** A game started (by Hugminn or seen in RetroArch): to the top – an entry of the same file is kept, else a new one. */
    @Synchronized fun started(ctx: Context, pkg: String, rom: String, core: String?) {
        val name = rom.substringAfterLast('/')
        val known = all(ctx).firstOrNull { it.isGame && it.rom?.substringAfterLast('/') == name }
        if (known != null) { known.rom?.let { touchGame(ctx, it) }; return }
        val title = GameTitle.fromPath(rom) ?: name.substringBeforeLast('.')
        addGame(ctx, Entry(pkg, rom, title, core))
        Glyphs.note("verlauf: Spiel aufgenommen: $title")
    }

    /**
     * A game running in an emulator that was started in the emulator itself (not by a launcher – its file is open):
     * a card too. To start it again later Hugminn takes how the launcher last started a game in this emulator and
     * swaps the file (same folder only); without such a start the card has no way to start (it still shows).
     */
    /**
     * A way to start [rom] in [pkg]: how a launcher last started a game of the same folder there, with the file
     * swapped (plain and URL-encoded). null: no such start known.
     */
    /**
     * How a launcher last started a game in each emulator (one per emulator and folder), kept apart from the cards:
     * removing a card or the 10-games cap doesn't lose it.
     */
    private fun templates(ctx: Context): List<Entry> = runCatching {
        val arr = JSONArray(prefs(ctx).getString("starts", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            fun s(k: String) = o.optString(k, "").ifEmpty { null }
            Entry(o.getString("pkg"), s("rom"), null, null, s("action"), s("data"), s("component"), s("extras"), s("romUri"), o.optLong("at"))
        }
    }.getOrDefault(emptyList())

    private fun folderOf(p: String) = p.substringBeforeLast('/').split('/').takeLast(2)

    private fun saveTemplate(ctx: Context, e: Entry) {
        val list = listOf(e) + templates(ctx).filter { !(it.pkg == e.pkg && folderOf(it.rom ?: "") == folderOf(e.rom!!)) }
        val arr = JSONArray()
        list.take(30).forEach { t ->
            arr.put(JSONObject().apply {
                put("pkg", t.pkg); put("at", t.at); t.rom?.let { put("rom", it) }
                t.action?.let { put("action", it) }; t.data?.let { put("data", it) }; t.component?.let { put("component", it) }
                t.extras?.let { put("extras", it) }; t.romUri?.let { put("romUri", it) }
            })
        }
        prefs(ctx).edit().putString("starts", arr.toString()).apply()
    }

    fun derived(ctx: Context, pkg: String, rom: String, title: String?): Entry? {
        val name = rom.substringAfterLast('/')
        // the same folder – by its last two names: the emulator's open file may show another mount of the card
        // (/mnt/media_rw/… or /mnt/user/0/… for /storage/…)
        fun folder(p: String) = folderOf(p)
        // first use: the launcher starts still on the cards become the templates
        if (templates(ctx).isEmpty()) all(ctx).filter { it.isGame && it.component != null && it.rom != null && !RetroArch.isRa(it.pkg) }.reversed().forEach { saveTemplate(ctx, it) }
        val t = templates(ctx).firstOrNull { it.pkg == pkg && it.component != null && it.rom != null && folder(it.rom) == folder(rom) }
            ?: all(ctx).firstOrNull { it.isGame && it.pkg == pkg && it.component != null && it.rom != null &&
                folder(it.rom) == folder(rom) && it.rom.substringAfterLast('/') != name } ?: return null
        // the same game as the template: its start as it is
        if (t.rom!!.substringAfterLast('/') == name) return t.copy(title = title ?: GameTitle.fromPath(t.rom), at = System.currentTimeMillis())
        val old = t.rom!!.substringAfterLast('/')
        val path = t.rom.substringBeforeLast('/') + "/" + name
        fun swap(v: String?): String? = v?.replace(old, name)?.replace(android.net.Uri.encode(old), android.net.Uri.encode(name))
            ?.replace(old.replace(" ", "%20"), name.replace(" ", "%20"))
        return Entry(pkg, path, title ?: GameTitle.fromPath(rom), null, t.action, swap(t.data), t.component, swap(t.extras), swap(t.romUri))
    }

    /** A card without a way to start (seen in its emulator before any launcher start): one derived now, if possible. */
    fun withStart(ctx: Context, e: Entry): Entry {
        if (!e.isGame || e.component != null || RetroArch.isRa(e.pkg)) return e
        val d = derived(ctx, e.pkg, e.rom!!, e.title)
        Glyphs.note("verlauf: ${e.title} ohne Startweg – ${if (d != null) "abgeleitet aus einem Launcher-Start im selben Ordner" else "kein Launcher-Start im selben Ordner"} · ${e.rom}")
        return d?.copy(at = e.at) ?: e
    }

    @Synchronized fun fromEmulator(ctx: Context, pkg: String, rom: String, title: String?) {
        if (RetroArch.isRa(pkg)) return
        val name = rom.substringAfterLast('/')
        val known = all(ctx).firstOrNull { it.isGame && it.rom?.substringAfterLast('/') == name }
        if (known != null && known.component == null) derived(ctx, pkg, rom, title ?: known.title)?.let { addGame(ctx, it); Glyphs.note("verlauf: ${known.title}: Startweg ergänzt"); return }
        if (known != null) { known.rom?.let { touchGame(ctx, it) }; return }
        val e = derived(ctx, pkg, rom, title) ?: Entry(pkg, rom, title ?: GameTitle.fromPath(rom))
        addGame(ctx, e)
        Glyphs.note("verlauf: im Emulator gestartet: ${e.title ?: name} (${if (e.component != null) "startbar wie zuletzt aus dem Launcher" else "ohne Startweg"}) · $rom")
    }

    /**
     * RetroArch leaves the front with a game loaded (any launcher – ES-DE, Pegasus & co. – or RetroArch's own menu):
     * its game from RetroArch's own history becomes a card too, with the core so Hugminn can start it again.
     * Root calls: call it off the main thread.
     */
    fun fromRetroArch(svc: HugminnService, pkg: String) = runCatching {
        if (!RetroArch.isRa(pkg) || !GameTitle.raCore(pkg)) return@runCatching
        val rom = RetroArch.lastContent(pkg) ?: return@runCatching
        val name = rom.substringAfterLast('/')
        if (all(svc).any { it.isGame && it.rom?.substringAfterLast('/') == name }) { started(svc, pkg, rom, null); return@runCatching }
        started(svc, pkg, rom, RetroArch.coreFromHistory(pkg, rom))
    }.onFailure { Glyphs.note("verlauf: RetroArch-Spiel nicht lesbar: $it") }

    @Synchronized fun remove(ctx: Context, e: Entry) = save(ctx, all(ctx).filter { it.key() != e.key() })

    /** Can Hugminn start this game itself (RetroArch with its core, or Cocoon's start known)? */
    fun canStart(e: Entry) = e.rom != null && ((RetroArch.isRa(e.pkg) && e.core != null) || e.component != null)

    /**
     * Starts a game from the history (root): RetroArch with the core, other emulators the way Cocoon
     * started them (action, data, its ROM uri extra). "OK" when started.
     */
    /** The tree a SAF document address lies in (…/tree/<id>/document/… → …/tree/<id>). */
    private fun treeOf(u: String): String? = Regex("^(content://[^/]+/tree/[^/]+)").find(u)?.groupValues?.get(1)

    /** The granted ROM folder covers this game file: same tree, or a folder above it. */
    fun covered(ctx: Context, u: String): Boolean {
        val mine = ctx.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { java.net.URLDecoder.decode(it.uri.toString(), "UTF-8") }
        val want = treeOf(u)?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: return false
        return mine.any { m -> want == m || want.startsWith(m.trimEnd('/') + "%2F") || want.startsWith(m.trimEnd('/') + "/") || (m.endsWith(":") && want.startsWith(m)) }
    }

    private fun startGranted(svc: HugminnService, e: Entry, comp: String, rom: String, display: Int? = null): String {
        val u = e.romUri ?: e.data!!
        if (!covered(svc, u)) { Glyphs.note("verlauf: ROM-Ordner nicht freigegeben – ${treeOf(u)}"); return "NOGRANT" }
        val ex = e.extras.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "none" }
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        val pkg = comp.substringBefore('/')
        // the whole tree for the emulator, as Cocoon grants it ("Granting tree URI permissions")
        treeOf(u)?.let { t -> runCatching { svc.grantUriPermission(pkg, android.net.Uri.parse(t), flags) }.onFailure { Glyphs.note("verlauf: Freigabe für $pkg: $it") } }
        runCatching { svc.grantUriPermission(pkg, android.net.Uri.parse(u), flags) }
        val i = android.content.Intent(e.action ?: android.content.Intent.ACTION_VIEW).apply {
            component = android.content.ComponentName.unflattenFromString(comp)
            e.data?.takeIf { it != "null" }?.let { data = android.net.Uri.parse(it) }
            if ("uri" in ex && e.romUri != null) putExtra("uri", e.romUri)
            if ("AutoStartFile" in ex) putExtra("AutoStartFile", e.romUri ?: rom)
            if ("bootPath" in ex) putExtra("bootPath", e.romUri ?: rom)
            if ("resumeState" in ex) putExtra("resumeState", true)
            if ("android.intent.extra.STREAM" in ex) putExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri.parse(e.romUri ?: "file://$rom"))
            addFlags(flags or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        Glyphs.note("verlauf: Start mit Freigabe ${e.pkg} · Zusätze=${ex.joinToString().ifEmpty { "keine" }} · Datei=$u")
        val opts = display?.let { d -> runCatching { android.app.ActivityOptions.makeBasic().setLaunchDisplayId(d).toBundle() }.getOrNull() } ?: Displays.onTop(svc)
        return runCatching { svc.startActivity(i, opts); "OK" }.getOrElse { Glyphs.note("verlauf: Start ✗ $it"); "FAIL" }
    }

    fun start(svc: HugminnService, e: Entry, display: Int? = null): String {
        val rom = e.rom ?: return "NOROM"
        if (RetroArch.isRa(e.pkg) && e.core != null) return LaunchGuard.startRa(svc, e.pkg, e.core, rom)
        val comp = e.component ?: return "NOSTART"
        // content:// game files: started by Hugminn itself with read access for the emulator, as Cocoon does it –
        // possible once the ROM folder is granted to Hugminn too (a start as root can't hand that access on)
        val uris = listOfNotNull(e.data?.takeIf { it.startsWith("content://") }, e.romUri?.takeIf { it.startsWith("content://") })
        if (uris.isNotEmpty()) return startGranted(svc, e, comp, rom, display)
        val parts = mutableListOf("am start${display?.let { " --display $it" } ?: ""} -n ${Root.quote(comp)}")
        e.action?.let { parts += "-a ${Root.quote(it)}" }
        e.data?.takeIf { it != "null" }?.let { parts += "-d ${Root.quote(it)}" }
        val ex = e.extras.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "none" }
        // the game file the way each emulator wants it (the extras' names as Cocoon's start log lists them)
        if ("uri" in ex && e.romUri != null) parts += "--es uri ${Root.quote(e.romUri)}"
        if ("AutoStartFile" in ex) parts += "--es AutoStartFile ${Root.quote(e.romUri ?: rom)}" // Dolphin
        if ("bootPath" in ex) parts += "--es bootPath ${Root.quote(e.romUri ?: rom)}" // DuckStation
        if ("resumeState" in ex) parts += "--ez resumeState true"
        if ("android.intent.extra.STREAM" in ex) parts += "--eu android.intent.extra.STREAM ${Root.quote(e.romUri ?: "file://$rom")}" // ARMSX3
        Glyphs.note("verlauf: Startbefehl ${e.pkg} · Zusätze=${ex.joinToString().ifEmpty { "keine" }} · Adresse=${if (e.data != null && e.data != "null") "ja" else "nein"} · Datei=${e.romUri ?: rom}\n  ${parts.joinToString(" ")}")
        // the game file as content:// – handed on with read permission (as Cocoon grants it), started as root
        parts += "-f 0x10000041"
        // long commands into a small script (the firmware's root service drops long ones)
        val cmd = Root.script("histstart", parts.joinToString(" ") + " >/dev/null 2>&1 && echo OK || echo FAIL\n") ?: return "NOROOT"
        return Root.execLong(cmd, 6_000)?.trim()?.lines()?.lastOrNull() ?: "?"
    }
}
