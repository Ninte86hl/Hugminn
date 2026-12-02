package io.github.ninte86hl.hugminn

import android.content.Context

/**
 * The emulators' own on-screen messages ("State saved", fast forward …) off or on again, so Hugminn's
 * sign is the only one. Changes one setting in the emulator's own file (a backup is kept next to it the
 * first time); the emulator has to be closed for it – it would write its old settings back otherwise.
 * Only the names of the settings are taken from the emulators, no code:
 *  RetroArch retroarch.cfg  video_font_enable · Dolphin Config/GFX.ini [Settings] OnScreenDisplayMessages
 *  PPSSPP PSP/SYSTEM/ppsspp.ini [General] NotificationPos (-1 = none) · DuckStation Display/ShowOSDMessages
 *  NetherSX2 EmuCore/GS/OsdShowMessages (both in their shared preferences)
 */
object EmuOsd {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("emuconfig", Context.MODE_PRIVATE)

    private class Target(val file: String, val edit: (String, Boolean) -> String)

    private fun ini(section: String, key: String, offValue: String, onValue: String) = { text: String, show: Boolean ->
        val v = if (show) onValue else offValue
        val lines = text.split('\n').toMutableList()
        val keyAt = lines.indexOfFirst { it.trim().startsWith("$key ") || it.trim().startsWith("$key=") }
        if (keyAt >= 0) lines[keyAt] = "$key = $v"
        else {
            val sec = lines.indexOfFirst { it.trim() == "[$section]" }
            if (sec >= 0) lines.add(sec + 1, "$key = $v") else { lines += ""; lines += "[$section]"; lines += "$key = $v" }
        }
        lines.joinToString("\n")
    }

    private fun cfg(key: String) = { text: String, show: Boolean ->
        val line = "$key = \"$show\""
        val lines = text.split('\n').toMutableList()
        val at = lines.indexOfFirst { it.trim().startsWith("$key ") || it.trim().startsWith("$key=") }
        if (at >= 0) lines[at] = line else lines.add(lines.indexOfLast { it.isNotBlank() } + 1, line)
        lines.joinToString("\n")
    }

    /** Lines already in the file set ("key = value" or "key=value", as written there); nothing added. */
    private fun lines(vararg kv: Triple<String, String, String>) = { text: String, show: Boolean ->
        text.split('\n').joinToString("\n") { l ->
            val k = l.substringBefore('=').trim()
            val hit = kv.firstOrNull { it.first == k } ?: return@joinToString l
            val sep = if (l.substringBefore('=').endsWith(' ')) " = " else "="
            k + sep + (if (show) hit.third else hit.second)
        }
    }

    /** A file of the emulator's, wherever it keeps it (first found). Blocking (root). */
    private fun find(pkg: String, name: String): String? =
        Root.execLong("find /storage/emulated/0/Android/data/$pkg /data/data/$pkg -name '$name' 2>/dev/null | head -1")?.trim()?.ifEmpty { null }

    private fun xmlBool(key: String) = { text: String, show: Boolean ->
        val line = "<boolean name=\"$key\" value=\"$show\" />"
        val re = Regex("<boolean name=\"${Regex.escape(key)}\" value=\"(true|false)\" ?/>")
        if (re.containsMatchIn(text)) text.replace(re, line) else text.replace("</map>", "    $line\n</map>")
    }

    private fun target(ctx: Context, pkg: String): Target? = when {
        pkg.startsWith("com.retroarch") -> EmuConfig.path(ctx, pkg)?.let { Target(it, cfg("video_font_enable")) }
        // Dolphin keeps it in Dolphin.ini [Interface] (the file may not exist yet: it's made)
        pkg.startsWith("org.dolphinemu") -> EmuConfig.path(ctx, pkg)?.let { Target(it.substringBeforeLast('/') + "/Dolphin.ini", ini("Interface", "OnScreenDisplayMessages", "False", "True")) }
        pkg.startsWith("org.ppsspp") -> EmuConfig.controlsPath(ctx, pkg)?.let { Target(it.substringBeforeLast('/') + "/ppsspp.ini", ini("General", "NotificationPos", "-1", "4")) }
        pkg.startsWith("com.github.stenzek.duckstation") && EmuConfig.duckIni(pkg) != null -> Target(EmuConfig.duckIni(pkg)!!) { text, show ->
            // messages, and its own status values (FPS, speed, …) and indicators – Hugminn shows its own
            listOf("ShowOSDMessages", "ShowFPS", "ShowSpeed", "ShowResolution", "ShowCPU", "ShowGPU", "ShowGPUStatistics",
                "ShowFrameTimes", "ShowStatusIndicators").fold(text) { t, k ->
                ini("Display", k, "false", if (k == "ShowOSDMessages" || k == "ShowStatusIndicators") "true" else "false")(t, show)
            }
        }
        pkg.startsWith("com.github.stenzek.duckstation") -> Target("/data/data/$pkg/shared_prefs/${pkg}_preferences.xml", xmlBool("Display/ShowOSDMessages"))
        pkg.startsWith("xyz.aethersx2") || pkg.startsWith("xyz.nethersx2") -> Target("/data/data/$pkg/shared_prefs/${pkg}_preferences.xml", xmlBool("EmuCore/GS/OsdShowMessages"))
        // ARMSX2 (PCSX2): its indicators (fast forward, pause …) and messages
        // ARMSX1/2/3: their settings as JSON in one preference (global and per game): messages, speed and FPS off
        M64Layer.isArmsx(pkg) -> Target("/data/data/$pkg/shared_prefs/ARMSX2.xml") { text, show ->
            text.replace(Regex("&quot;(osdShowMessages|osdShowSpeed|osdShowFps)&quot;:(true|false)")) { m ->
                "&quot;${m.groupValues[1]}&quot;:" + (if (show && m.groupValues[1] == "osdShowMessages") "true" else "false")
            }
                // and the OSD of its quick menu ("ui.osdMode": Off), when Hugminn's are on
                .let { t -> if (show) t else t.replace(Regex("(<string name=\"ui\\.osdMode\">)[^<]*(</string>)"), "$1Off$2") }
        }
        // Eden: its FPS counter (Hugminn's own instead)
        pkg.startsWith("dev.eden") -> find(pkg, "config.ini")?.let { Target(it, lines(
            Triple("show_fps\\default", "false", "true"), Triple("show_fps", "false", "true"))) }
        else -> null
    }

    /**
     * Every settings file Hugminn ever changed put back from the copy it kept before its first change
     * (*.hugminn-backup), the emulators closed first. Returns one line per file. Blocking (root).
     */
    fun restoreAll(ctx: Context): List<String> = synchronized(lock) {
        val out = ArrayList<String>()
        val pkgs = ctx.packageManager.getInstalledPackages(0).map { it.packageName }.filter { supported(it) || EmuShortcuts.supported(it) }
        pkgs.forEach { pkg ->
            Root.exec("am force-stop $pkg")
            // the files Hugminn writes, by their known places (searching /data/data isn't allowed to the root service)
            val found = listOfNotNull(runCatching { target(ctx, pkg)?.file }.getOrNull(), runCatching { EmuConfig.fileOf(ctx, pkg) }.getOrNull(),
                runCatching { EmuConfig.path(ctx, pkg) }.getOrNull())
                .distinct().map { "$it.hugminn-backup" }
                .filter { Root.exec("[ -e ${EmuConfig.q(it)} ] && echo J")?.contains("J") == true }
            found.forEach { b ->
                val f = b.removeSuffix(".hugminn-backup")
                val r = Root.execLong("a=\$(stat -c %s ${EmuConfig.q(b)}); c=\$(stat -c %s ${EmuConfig.q(f)} 2>/dev/null || echo 0); cat ${EmuConfig.q(b)} > ${EmuConfig.q(f)} && echo \"\$c → \$a Byte\"")?.trim()
                out += "$pkg: ${f.substringAfterLast('/')} ${r ?: "✗"}"
            }
            prefs(ctx).edit().remove("osd_$pkg").apply()
        }
        out.forEach { Glyphs.note("wiederhergestellt: $it") }
        out
    }

    /** Whether Hugminn can switch this emulator's own messages. */
    fun supported(pkg: String) = listOf("com.retroarch", "org.dolphinemu", "org.ppsspp", "com.github.stenzek.duckstation", "xyz.aethersx2", "xyz.nethersx2",
        "com.armsx", "com.nanodata.armsx", "dev.eden").any { pkg.startsWith(it) }

    /** What Hugminn last set: true = the emulator shows its messages, false = off, null = never changed. */
    fun shown(ctx: Context, pkg: String): Boolean? = prefs(ctx).let { if (it.contains("osd_$pkg")) it.getBoolean("osd_$pkg", true) else null }

    /**
     * The choice "signs in games": Hugminn's (the same in every emulator – the emulators' own messages off)
     * or each emulator's own (Hugminn's sign off, the messages Hugminn turned off on again). Running
     * emulators are left alone (they'd lose their game); their names come back. Blocking (root).
     */
    fun applyPolicy(ctx: Context, only: Set<String>? = null): List<String> {
        if (!Root.available() || !Prefs(ctx).hugminnChosen) return emptyList()
        val hugminn = Prefs(ctx).shortcutFeedback
        val skipped = ArrayList<String>()
        // a retry: only the emulators that were running last time
        val installed = ctx.packageManager.getInstalledPackages(0).map { it.packageName }.filter { only == null || it in only }
        // Hugminn on: its shortcuts in the emulators; off: their own back
        installed.filter { EmuShortcuts.supported(it) }.forEach { pkg ->
            if (runCatching { EmuShortcuts.set(ctx, pkg, hugminn) }.getOrNull() == "running") skipped += pkg
        }
        installed.filter { supported(it) }.forEach { pkg ->
            val want = !hugminn
            // Hugminn on: always off again (switched on by hand meanwhile); off: back only where Hugminn turned it off
            if (want && shown(ctx, pkg) != false) return@forEach
            val r = runCatching { set(ctx, pkg, want, stop = false) }.getOrElse { it.toString() }
            Glyphs.note("anzeige: $pkg – eigene Meldungen ${if (want) "an" else "aus"}: ${r ?: "✓"}")
            if (r == "running") skipped += pkg
        }
        prefs(ctx).edit().putBoolean("policyPending", skipped.isNotEmpty()).putStringSet("policyPendingPkgs", skipped.toSet()).apply()
        return skipped.distinct()
    }

    /** Emulators that were running at the last change: try again (when the screen in front changes). */
    @Volatile private var busy = false

    fun retryIfPending(ctx: Context) {
        if (!prefs(ctx).getBoolean("policyPending", false) || busy) return
        val pend = prefs(ctx).getStringSet("policyPendingPkgs", null)?.toSet() ?: return
        // still running ones wait for the next change (no rewriting the others again and again)
        if (pend.all { running(it) }) return
        busy = true
        kotlin.concurrent.thread { try { runCatching { applyPolicy(ctx, pend) } } finally { busy = false } }
    }

    /** Is the emulator running (its settings can't be changed then)? Blocking (root). */
    fun running(pkg: String): Boolean {
        if (Root.exec("pidof $pkg").isNullOrBlank()) return false
        // only a background service of it (no window, no game): it's closed for this
        val act = Root.execLong("dumpsys activity activities | grep -c 'ActivityRecord{[^}]* $pkg/'")?.trim()?.toIntOrNull() ?: 1
        if (act == 0) { Root.exec("am force-stop $pkg"); Glyphs.note("anzeige: $pkg lief nur im Hintergrund (ohne Fenster) – geschlossen"); return false }
        return true
    }

    /**
     * Messages on or off. [stop] ends a running emulator first (unsaved progress is lost – asked before).
     * null = done, else what went wrong. Blocking (root).
     */
    private val lock = Any()

    // one at a time: several at once shared one temporary file and wrote each other's half-written text
    fun set(ctx: Context, pkg: String, show: Boolean, stop: Boolean): String? = synchronized(lock) { setLocked(ctx, pkg, show, stop) }

    private fun setLocked(ctx: Context, pkg: String, show: Boolean, stop: Boolean): String? {
        if (!Root.available()) return t("Dafür braucht Hugminn Root.", "Hugminn needs root for this.")
        val tg = target(ctx, pkg) ?: return t("Einstellungsdatei nicht gefunden.", "Settings file not found.")
        if (running(pkg)) { if (!stop) return "running"; Root.exec("am force-stop $pkg; sleep 0.5") }
        val f = EmuConfig.q(tg.file)
        val b64 = Root.execLong("if [ -e $f ]; then [ -r $f ] && { base64 -w 0 $f; echo; echo @@OK@@; } | tr -d '\\n'; else echo @@OK@@; fi") ?: return t("Datei nicht lesbar.", "File not readable.")
        if (!b64.contains("@@OK@@")) return t("Datei nicht lesbar: ", "File not readable: ") + tg.file
        val bytes = runCatching { android.util.Base64.decode(b64.substringBefore("@@OK@@"), android.util.Base64.DEFAULT) }.getOrElse { return it.toString() }
        // never write back a file that came only in part (or not at all)
        val size = Root.exec("[ -e $f ] && stat -c %s $f || echo 0")?.trim()?.toLongOrNull()
        if (size == null || size != bytes.size.toLong()) return "nur zum Teil gelesen (${bytes.size} von $size Byte) – nichts geändert"
        val text = String(bytes)
        val out = tg.edit(text, show)
        if (size > 0 && out.length < text.length / 2) return "Ergebnis zu kurz – nichts geändert"
        val tmp = java.io.File(ctx.cacheDir, "emu-osd-${System.nanoTime()}.tmp")
        runCatching { tmp.writeText(out); tmp.setReadable(true, false) }.onFailure { return it.toString() }
        val ok = Root.execLong("[ -e $f.hugminn-backup ] || [ ! -e $f ] || cp -p $f $f.hugminn-backup; cat '${tmp.absolutePath}' > $f && echo OK")
        tmp.delete()
        if (ok?.contains("OK") != true) return t("Datei konnte nicht geschrieben werden.", "Couldn't write the file.")
        prefs(ctx).edit().putBoolean("osd_$pkg", show).apply()
        return null
    }
}
