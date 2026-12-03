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
            Entry(o.getString("pkg"), s("rom"), s("title"), s("core"), s("action"), s("data"), s("component"), s("extras"), s("romUri"), o.optLong("at"))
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
        val list = all(ctx).filter { it.key() != e.key() }
        save(ctx, capped(listOf(e) + list))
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

    @Synchronized fun remove(ctx: Context, e: Entry) = save(ctx, all(ctx).filter { it.key() != e.key() })

    /** Can Hugminn start this game itself (RetroArch with its core, or Cocoon's start known)? */
    fun canStart(e: Entry) = e.rom != null && ((RetroArch.isRa(e.pkg) && e.core != null) || e.component != null)

    /**
     * Starts a game from the history (root): RetroArch with the core, other emulators the way Cocoon
     * started them (action, data, its ROM uri extra). "OK" when started.
     */
    fun start(svc: HugminnService, e: Entry): String {
        val rom = e.rom ?: return "NOROM"
        if (RetroArch.isRa(e.pkg) && e.core != null) return LaunchGuard.startRa(svc, e.pkg, e.core, rom)
        val comp = e.component ?: return "NOSTART"
        val parts = mutableListOf("am start -n ${Root.quote(comp)}")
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
