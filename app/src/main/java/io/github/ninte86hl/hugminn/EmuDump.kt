package io.github.ninte86hl.hugminn

import android.content.Context

/**
 * The settings files of every installed emulator in one zip, for looking into them (test builds send it with the
 * report). Lines with passwords, tokens or user names are blanked. Blocking (root).
 */
object EmuDump {
    private val secret = Regex("(?i)(pass(word|wd)?|token|secret|api_?key|user_?name|login|e-?mail)")

    fun zip(ctx: Context): ByteArray? {
        if (!Root.available()) return null
        val pkgs = ctx.packageManager.getInstalledPackages(0).map { it.packageName }.filter { Apps.typeOf(it) != AppType.APP }
        val files = LinkedHashSet<String>()
        pkgs.forEach { pkg ->
            runCatching { EmuConfig.fileOf(ctx, pkg) }.getOrNull()?.let { files += it }
            runCatching { EmuConfig.path(ctx, pkg) }.getOrNull()?.let { files += it }
            Root.execLong("find /data/data/$pkg/shared_prefs /data/data/$pkg/files /storage/emulated/0/Android/data/$pkg/files " +
                "-maxdepth 4 -type f \\( -name '*.ini' -o -name '*.cfg' -o -name '*.xml' -o -name '*.json' -o -name '*.conf' \\) -size -400k 2>/dev/null | head -60")
                ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { files += it }
        }
        // PPSSPP and RetroArch keep theirs on the card too
        Root.execLong("find /storage -maxdepth 6 -type f \\( -name 'ppsspp.ini' -o -name 'controls.ini' -o -name 'retroarch.cfg' \\) 2>/dev/null | grep -v /proc | head -10")
            ?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { files += it }
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            files.forEach { f ->
                val q = EmuConfig.q(f)
                val b64 = Root.execLong("[ -r $q ] && { base64 -w 0 $q; echo; echo @@OK@@; } | tr -d '\\n'") ?: return@forEach
                if (!b64.contains("@@OK@@")) return@forEach
                val bytes = runCatching { android.util.Base64.decode(b64.substringBefore("@@OK@@"), android.util.Base64.DEFAULT) }.getOrNull() ?: return@forEach
                val text = String(bytes).lines().joinToString("\n") { l -> if (secret.containsMatchIn(l.substringBefore('=').substringBefore('>'))) l.substringBefore('=') + "= (entfernt)" else l }
                z.putNextEntry(java.util.zip.ZipEntry(f.trimStart('/')))
                z.write(text.toByteArray()); z.closeEntry()
            }
        }
        Glyphs.note("einstellungen: ${files.size} Dateien gesammelt, ${out.size() / 1024} KB")
        return out.toByteArray()
    }
}
