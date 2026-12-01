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

    /** The overview, one block per emulator. */
    fun analyze(ctx: Context): String {
        val pkgs = ctx.packageManager.getInstalledPackages(0).map { it.packageName }
            .filter { Apps.typeOf(it) != AppType.APP }.sortedBy { Apps.label(ctx, it).lowercase() }
        val sb = StringBuilder()
        pkgs.forEach { pkg ->
            // the file where expected, else searched for
            if (EmuConfig.supported(pkg) && EmuConfig.read(ctx, pkg) == null) EmuConfig.search(pkg)?.let { EmuConfig.setPath(ctx, pkg, it) }
            val own = runCatching { EmuConfig.read(ctx, pkg) }.getOrNull()
            val plan = runCatching { EmuShortcuts.plan(ctx, pkg) }.getOrElse { EmuShortcuts.Plan(null, emptySet(), it.toString()) }
            val m64 = M64Layer.active(ctx, pkg)
            val dolphin = DolphinMenu.isDolphin(pkg)
            val sets = when {
                m64 -> M64Layer.fkeys.keys.toSet() - Hotkeys.Act.EXIT
                else -> plan.acts
            }
            val byHugminn = buildList {
                add(Hotkeys.Act.EXIT); add(Hotkeys.Act.FPS)
                if (dolphin) { add(Hotkeys.Act.PAUSE); add(Hotkeys.Act.RESET) }
            }
            val missing = order.filter { it !in sets && it !in byHugminn }
            sb.append("■ ").append(Apps.label(ctx, pkg)).append('\n')
            plan.file?.let { sb.append("   ").append(t("Datei: ", "File: ")).append(it).append('\n') }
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
            if (EmuShortcuts.written(ctx, pkg)) runCatching { EmuShortcuts.set(ctx, pkg, false) }
            runCatching { EmuShortcuts.set(ctx, pkg, true) }
        }
        skipped += EmuOsd.applyPolicy(ctx)
        return skipped.distinct().also { Glyphs.note("einrichten: gesetzt · läuft noch: ${it.joinToString()}") }
    }
}
