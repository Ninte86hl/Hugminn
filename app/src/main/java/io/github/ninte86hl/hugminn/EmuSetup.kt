package io.github.ninte86hl.hugminn

import android.content.Context

/**
 * "Set up shortcuts": every installed emulator looked at – its settings file found (where expected, else
 * searched for on internal storage and the SD cards), its own shortcuts read, and what Hugminn would set
 * there worked out – as one overview; then, when confirmed, set. Blocking (root).
 */
object EmuSetup {
    private val order = listOf(
        Hotkeys.Act.MENU, Hotkeys.Act.SAVE, Hotkeys.Act.LOAD, Hotkeys.Act.SLOT, Hotkeys.Act.SLOT_PREV, Hotkeys.Act.FAST,
        Hotkeys.Act.REWIND, Hotkeys.Act.SPEED_UP, Hotkeys.Act.SPEED_DOWN, Hotkeys.Act.PAUSE, Hotkeys.Act.RESET,
    )

    fun actName(a: Hotkeys.Act): String = when (a) {
        Hotkeys.Act.MENU -> t("Menü", "Menu"); Hotkeys.Act.SAVE -> t("Speichern", "Save"); Hotkeys.Act.LOAD -> t("Laden", "Load")
        Hotkeys.Act.SLOT -> t("Platz vor", "Next slot"); Hotkeys.Act.SLOT_PREV -> t("Platz zurück", "Previous slot")
        Hotkeys.Act.FAST -> t("Vorspulen", "Fast forward"); Hotkeys.Act.REWIND -> t("Zurückspulen", "Rewind")
        Hotkeys.Act.SPEED_UP -> t("Tempo +", "Speed +"); Hotkeys.Act.SPEED_DOWN -> t("Tempo −", "Speed −")
        Hotkeys.Act.PAUSE -> t("Pause", "Pause"); Hotkeys.Act.RESET -> t("Neustart", "Reset")
        Hotkeys.Act.EXIT -> t("Beenden", "Close"); Hotkeys.Act.FPS -> "FPS"
        else -> a.name
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("emuconfig", Context.MODE_PRIVATE)

    /** The save state folder found for this emulator (remembered), or null. */
    fun statesDir(ctx: Context, pkg: String): String? = prefs(ctx).getString("states_$pkg", null)

    /**
     * Where the emulator keeps its save states: the usual folder (next to its settings, in its own
     * folders), else a folder named like "states" in its folders or on the cards, the one with the most
     * recent files. Remembered for the test. Blocking (root).
     */
    fun findStates(ctx: Context, pkg: String): String? {
        val cfg = EmuConfig.fileOf(ctx, pkg)
        val own = listOf("/storage/emulated/0/Android/data/$pkg/files", "/data/data/$pkg/files", "/data/data/$pkg")
        val cand = ArrayList<String>()
        if (RetroArch.isRa(pkg) && cfg != null)
            Root.exec("grep -E '^savestate_directory' ${EmuConfig.q(cfg)}")?.substringAfter('"')?.substringBefore('"')?.takeIf { it.startsWith("/") }?.let { cand += it }
        cfg?.let { val up = it.substringBeforeLast('/').substringBeforeLast('/'); cand += listOf("$up/states", "$up/StateSaves", "$up/PPSSPP_STATE", "$up/savestates", "$up/sstates") }
        own.forEach { o -> cand += listOf("$o/states", "$o/savestates", "$o/sstates", "$o/StateSaves", "$o/state") }
        val known = cand.distinct().joinToString(" ") { EmuConfig.q(it) }
        Root.execLong("for d in $known; do [ -d \"\$d\" ] && ls -A \"\$d\" | grep -q . && { echo \"\$d\"; break; }; done")?.trim()?.lines()?.firstOrNull { it.startsWith("/") }
            ?.let { prefs(ctx).edit().putString("states_$pkg", it).apply(); return it }
        // searched for: folders named like save states in its own folders and on the cards
        val label = Apps.label(ctx, pkg).substringBefore(' ').lowercase()
        val out = Root.execLong("find ${own.joinToString(" ") { EmuConfig.q(it) }} /storage/emulated/0 /storage/*-* -maxdepth 6 -type d " +
            "\\( -iname '*state*' -o -iname 'sstates' \\) 2>/dev/null | grep -v -i cache | head -n 40 | tr '\\n' '\\t'", 40_000)
        val dirs = out?.split('\t')?.map { it.trim() }?.filter { it.startsWith("/") }.orEmpty()
            .filter { it.contains(pkg) || it.lowercase().contains(label) || !it.contains("/Android/data/") }
        val best = dirs.firstOrNull { it.contains(pkg) } ?: dirs.firstOrNull { it.lowercase().contains(label) }
        best?.let { prefs(ctx).edit().putString("states_$pkg", it).apply() }
        return best
    }

    /** The overview, one block per emulator. */
    fun analyze(ctx: Context): String {
        val pkgs = ctx.packageManager.getInstalledPackages(0).map { it.packageName }
            .filter { Apps.typeOf(it) != AppType.APP }.sortedBy { Apps.label(ctx, it).lowercase() }
        val sb = StringBuilder()
        pkgs.forEach { pkg ->
            // the file where expected, else searched for
            if (EmuConfig.supported(pkg) && EmuConfig.read(ctx, pkg) == null) EmuConfig.search(pkg)?.let { EmuConfig.setPath(ctx, pkg, it) }
            val own = runCatching { EmuConfig.read(ctx, pkg) }.getOrNull()
            // for switching their own on-screen messages off: their settings that look like it
            if (!EmuOsd.supported(pkg) && Apps.typeOf(pkg) == AppType.EMULATOR) runCatching {
                val hits = Root.execLong("for f in /data/data/$pkg/shared_prefs/*.xml /data/data/$pkg/files/*.cfg /data/data/$pkg/files/*.ini " +
                    "/storage/emulated/0/Android/data/$pkg/files/*.cfg /storage/emulated/0/Android/data/$pkg/files/*.ini /storage/emulated/0/Android/data/$pkg/files/*/*.ini; do " +
                    "[ -f \"\$f\" ] && grep -iHE 'osd|fps|overlay|notif|message|show_?stat|framerate|speed_?ind' \"\$f\" | head -40; done 2>/dev/null | cut -c1-220")
                if (!hits.isNullOrBlank()) Glyphs.note("anzeige: $pkg – Einstellungen: " + hits.lines().joinToString(" | ") { it.substringAfterLast('/') })
                // ARMSX keeps its settings as JSON in one preference: the display ones out of it
                if (M64Layer.isArmsx(pkg)) Root.execLong("cat /data/data/$pkg/shared_prefs/*.xml 2>/dev/null | grep -oiE '&quot;[a-z0-9_]*(fps|osd|show|overlay|indicator|stat|hud|speed)[a-z0-9_]*&quot;:[^,}]*' | sort -u | head -60")
                    ?.takeIf { it.isNotBlank() }?.let { Glyphs.note("anzeige: $pkg – JSON: " + it.replace("&quot;", "").lines().joinToString(" | ")) }
            }
            val plan = runCatching { EmuShortcuts.plan(ctx, pkg) }.getOrElse { EmuShortcuts.Plan(null, emptySet(), it.toString()) }
            val m64 = M64Layer.active(ctx, pkg)
            val dolphin = DolphinMenu.isDolphin(pkg)
            val sets = when {
                m64 -> M64Layer.keysOf(pkg).keys.toSet() - Hotkeys.Act.EXIT
                else -> plan.acts
            }
            val byHugminn = buildList {
                add(Hotkeys.Act.EXIT); add(Hotkeys.Act.FPS)
                if (dolphin) { add(Hotkeys.Act.PAUSE); add(Hotkeys.Act.RESET) }
                if (MenuPause.isFor(pkg)) add(Hotkeys.Act.PAUSE)
            }
            // only the eight for now (slots, speed, rewind come with the Control Center's slot window)
            val missing = order.filter { it in EmuShortcuts.core && it !in sets && it !in byHugminn }
            sb.append("■ ").append(Apps.label(ctx, pkg)).append('\n')
            plan.file?.let { sb.append("   ").append(t("Datei: ", "File: ")).append(it).append('\n') }
            val states = runCatching { findStates(ctx, pkg) }.getOrNull()
            sb.append("   ").append(t("Spielstände: ", "Save states: ")).append(states ?: t("nicht gefunden", "not found")).append('\n')
            if (!own.isNullOrEmpty()) sb.append("   ").append(t("Eigene Kürzel: ", "Own shortcuts: "))
                .append(own.entries.sortedBy { order.indexOf(it.key) }.joinToString { actName(it.key) + " " + Hotkeys.text(it.value) }).append('\n')
            when {
                m64 -> sb.append("   ").append(t("Über Hugminns Select-Ebene: ", "Through Hugminn's Select layer: "))
                plan.problem != null && !m64 -> sb.append("   ✗ ").append(plan.problem).append('\n').append("   ")
                else -> sb.append("   ").append(t("Hugminn trägt ein: ", "Hugminn sets: "))
            }
            if (sets.isNotEmpty()) sb.append(order.filter { it in sets }.joinToString { actName(it) }).append('\n') else if (plan.problem == null || m64) sb.append("–\n")
            sb.append("   ").append(t("Macht Hugminn selbst: ", "Hugminn does itself: ")).append(byHugminn.joinToString { actName(it) }).append('\n')
            if (missing.isNotEmpty()) sb.append("   ").append(t("Nicht möglich: ", "Not possible: ")).append(missing.joinToString { actName(it) }).append('\n')
            sb.append('\n')
        }
        val text = sb.toString().trimEnd()
        Glyphs.note("einrichten: Übersicht\n$text")
        return text
    }

    /** Sets them (Hugminn on everywhere); the emulators running now follow next time. */
    fun apply(ctx: Context): List<String> {
        val p = Prefs(ctx)
        p.hugminnChosen = true
        p.shortcutFeedback = true
        val skipped = ArrayList<String>()
        // written before: put back and written anew, so the newest form counts
        ctx.packageManager.getInstalledPackages(0).map { it.packageName }.filter { EmuShortcuts.supported(it) }.forEach { pkg ->
            if (EmuOsd.running(pkg)) { skipped += pkg; return@forEach }
            // newest form, from the file as it is now (nothing of the emulator's own set-up put back)
            runCatching { EmuShortcuts.refresh(ctx, pkg) }
                .onSuccess { r -> if (r != null) Glyphs.note("einrichten: $pkg – $r") }
                .onFailure { e -> Glyphs.note("einrichten: $pkg ✗ $e · ${e.stackTrace.take(4).joinToString(" < ")}") }
        }
        skipped += EmuOsd.applyPolicy(ctx)
        return skipped.distinct().also { Glyphs.note("einrichten: gesetzt · läuft noch: ${it.joinToString()}") }
    }
}
