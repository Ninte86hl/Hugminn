package io.github.ninte86hl.hugminn

/**
 * ES-DE writes its start log only seconds after a start – too late for the Aufpasser. Its "game-start" event
 * script runs before the start, though: this small script (put in only when the user presses the button)
 * notes the time, game file, name and system in ES-DE/logs/hugminn_game_start.txt, which the Aufpasser reads.
 * ES-DE needs "Custom Event Scripts" switched on (Other Settings).
 */
object EsdeScript {
    const val FILE = "logs/hugminn_game_start.txt"
    private const val NAME = "hugminn_game_start.sh"

    private fun body(dir: String) = """#!/system/bin/sh
# Hugminn: notes each game start of ES-DE (time, game file, name, system) – Hugminn reads it for its switch question
printf '%s\n%s\n%s\n%s\n' "${'$'}(date +%s)" "${'$'}1" "${'$'}2" "${'$'}3" > "$dir/$FILE"
"""

    /** ES-DE's folder in use (the one whose log was written last), or null. */
    fun folder(): String? = Root.execLong("ls -t /storage/*/ES-DE/logs/es_log.txt /storage/emulated/0/ES-DE/logs/es_log.txt 2>/dev/null | head -n 1", 4_000)
        ?.trim()?.takeIf { it.startsWith("/") }?.substringBefore("/logs/es_log.txt")

    /** The script is in ES-DE's folder in use (root calls). */
    fun present(): Boolean {
        val dir = folder() ?: return false
        return Root.execLong("[ -f ${Root.quote("$dir/scripts/game-start/$NAME")} ] && echo YES", 3_000)?.contains("YES") == true
    }

    /** Puts the script in (an older copy of it is kept as *.hugminn-backup); a short report for the user. */
    fun install(): String {
        if (!Root.available()) return t("Kein Root", "No root")
        val dir = folder() ?: return t("ES-DE-Ordner nicht gefunden (noch nie gestartet?)", "ES-DE folder not found (never started?)")
        val target = "$dir/scripts/game-start/$NAME"
        val tmp = Root.script("esde-game-start", body(dir))?.removePrefix("sh ") ?: return t("Kein Root", "No root")
        val out = Root.execLong(
            "mkdir -p ${Root.quote("$dir/scripts/game-start")} && " +
                "{ [ -f ${Root.quote(target)} ] && cp ${Root.quote(target)} ${Root.quote("$target.hugminn-backup")}; true; } && " +
                "cp ${Root.quote(tmp)} ${Root.quote(target)} && chmod 755 ${Root.quote(target)} 2>/dev/null; [ -f ${Root.quote(target)} ] && echo OK", 6_000)
        Glyphs.note("es-de: Skript → $target: ${out?.trim()}")
        LauncherSupport.esdeScript = out?.contains("OK") == true
        return if (out?.contains("OK") == true) t("Eingerichtet: $target\nIn ES-DE „Custom Event Scripts“ einschalten.", "Set up: $target\nSwitch on “Custom Event Scripts” in ES-DE.")
        else t("Fehlgeschlagen ($target)", "Failed ($target)")
    }
}
