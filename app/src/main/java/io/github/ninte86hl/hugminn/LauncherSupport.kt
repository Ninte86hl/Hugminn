package io.github.ninte86hl.hugminn

import android.content.Context
import android.content.Intent

/**
 * Which launcher the person uses and how well Hugminn works with it: full support (the change question with
 * both games – Cocoon, ES-DE with its start script) or basic support (the notice "RetroArch still has a game
 * open"). The check ("Launcher prüfen") looks at what Hugminn can see and reports it as a public GitHub issue –
 * opened in the browser, the person reads it and sends it themselves (no token, no internet permission).
 */
object LauncherSupport {
    const val COCOON = "rip.moth.cocoonshell"
    const val ESDE = "org.es_de.frontend"

    /** The launchers with full support, in the order the setup wizard lists them. */
    val supported = listOf(ESDE to "ES-DE", COCOON to "Cocoon")

    /** Every launcher Hugminn knows (for the report). */
    private val known = mapOf(
        COCOON to "Cocoon", ESDE to "ES-DE", "org.pegasus_frontend.android" to "Pegasus", "com.magneticchen.daijishou" to "Daijishō",
        "com.iisulauncher" to "iiSU", "com.nendo.argosy" to "Argosy", "com.k2.consolelauncher" to "Console Launcher",
        "com.neogamelab.neostation" to "NeoStation", "dev.cannoli.scorza" to "Cannoli", "com.ruby.wavelauncher" to "Wave Launcher",
        "com.zneko.launcher" to "ZNeko Launcher", "com.retrohrai.launcher" to "RetroHrai", "fyi.slot.konkr" to "SLOT.",
    )

    fun installed(ctx: Context, pkg: String) = runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    /** The launcher in use: the one chosen in Hugminn, else Android's home app. */
    fun home(ctx: Context): String? = Prefs(ctx).launcherPkg.ifBlank { null } ?: runCatching {
        ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeIf { it != "android" }
    }.getOrNull()

    /** The launcher the wizard's answer stands for, else the one in use. */
    fun current(ctx: Context): String? = when (Prefs(ctx).launcherKind) {
        "esde" -> ESDE
        "cocoon" -> COCOON
        "other" -> home(ctx)?.takeIf { it != ESDE && it != COCOON }
        else -> home(ctx)
    }

    /** The ES-DE start script is in place (root call: off the main thread). Kept for the settings page. */
    @Volatile var esdeScript: Boolean? = null
    fun checkEsdeScript(): Boolean = (EsdeScript.present()).also { esdeScript = it }

    /** Full support for [pkg]? ES-DE only with its start script (null: not looked yet – counts as full). */
    fun full(pkg: String?): Boolean = when (pkg) {
        COCOON -> true
        ESDE -> esdeScript != false
        else -> false
    }

    fun name(ctx: Context, pkg: String?): String = pkg?.let { known[it] ?: Apps.label(ctx, it) } ?: t("Unbekannt", "Unknown")

    class Report(val pkg: String?, val name: String, val version: String, val full: Boolean, val lines: List<Pair<String, String>>)

    /** Looks at what Hugminn can see of the launcher in use (root calls: off the main thread). */
    fun check(ctx: Context): Report {
        val pkg = home(ctx)
        val name = name(ctx, pkg)
        val version = pkg?.let { runCatching { ctx.packageManager.getPackageInfo(it, 0).versionName }.getOrNull() } ?: "?"
        val lines = mutableListOf<Pair<String, String>>()
        // the start logs Hugminn can read today
        val logs = Root.execLong("ls /storage/*/Cocoon/launch_debug.log /storage/emulated/0/Cocoon/launch_debug.log " +
            "/storage/*/ES-DE/logs/es_log.txt /storage/emulated/0/ES-DE/logs/es_log.txt 2>/dev/null", 4_000).orEmpty()
            .lines().map { it.trim() }.filter { it.startsWith("/") }
        val ownLog = when (pkg) {
            COCOON -> logs.any { it.endsWith("launch_debug.log") }
            ESDE -> logs.any { it.endsWith("es_log.txt") }
            else -> false
        }
        lines += t("Startprotokoll", "Launch log") to (if (ownLog) t("gefunden", "found") else t("nicht gefunden", "not found"))
        if (pkg == ESDE) lines += t("ES-DE-Skript", "ES-DE script") to (if (checkEsdeScript()) t("eingerichtet", "set up") else t("fehlt", "missing"))
        // what the Aufpasser saw at the last starts of RetroArch's game screen (only the kind of answer – no games, no paths)
        val seen = Root.execLong("grep -E '→ (ja|NEIN)' /data/local/tmp/hugminn-aufpasser.log 2>/dev/null | tail -n 40", 4_000).orEmpty()
            .lines().mapNotNull { kind(it) }
        val read = seen.count { it == "wechselfrage" }
        val stuck = seen.count { it == "notfallweg" }
        lines += t("Spielwechsel erkannt", "Game changes recognised") to "$read"
        lines += t("Notfallweg", "Fallback") to "$stuck"
        val full = full(pkg) && (pkg != ESDE || esdeScript == true)
        return Report(pkg, name, version, full, lines)
    }

    /** The kind of the Aufpasser's answer in a log line, without game or path. */
    private fun kind(line: String): String? = when {
        line.contains("NEIN: RetroArch hat") -> "wechselfrage"
        line.contains("unbekannter Launcher") -> "notfallweg"
        line.contains("NEIN: RetroArch als App") -> "app"
        else -> null
    }

    /** The public GitHub issue for [r], ready to send (the person reads it and sends it themselves). */
    fun issueUrl(ctx: Context, r: Report): String {
        val level = if (r.full) "full support" else "basic support"
        val title = "Launcher: ${r.name} ($level)"
        val body = buildString {
            append("**Launcher:** ${r.name}\n")
            append("**Package:** ${r.pkg ?: "?"}\n")
            append("**Version:** ${r.version}\n")
            append("**Device:** ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n")
            append("**Hugminn:** ${runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()}\n")
            append("**Result:** $level\n\n")
            r.lines.forEach { (k, v) -> append("- $k: $v\n") }
            append("\n_Sent from Hugminn's launcher check. No game names, paths or logs included._\n")
        }
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        return "https://github.com/Ninte86hl/Hugminn/issues/new?title=${enc(title)}&body=${enc(body)}"
    }
}
