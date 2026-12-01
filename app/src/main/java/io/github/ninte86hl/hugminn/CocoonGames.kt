package io.github.ninte86hl.hugminn

/**
 * Games of the Cocoon library and how Cocoon starts them – read from Cocoon's own database on the device
 * (its players: start arguments with {file.path} / {file.uri}, or package, activity and action). Used by
 * the shortcut test to start a game in each emulator, also one never played. Blocking (root).
 */
object CocoonGames {
    class Game(val title: String, val uri: String, val args: String, val pkg: String, val activity: String, val action: String)

    /** For each emulator package the game to use (the last played, else any). */
    fun perEmulator(): Map<String, Game> {
        val out = RootHelper.call(RootHelper.OP_COCOON_GAMES, "", 20_000)?.second ?: return emptyMap()
        val m = LinkedHashMap<String, Game>()
        out.lines().forEach { l ->
            val f = l.split('\t'); if (f.size < 9) return@forEach
            // the player takes this kind of file (RetroArch cores, for one)
            if (f[7].isNotEmpty() && runCatching { !Regex(f[7]).containsMatchIn(f[8]) }.getOrDefault(false)) return@forEach
            val args = f[2].replace('\u0001', '\n')
            val pkg = f[3].ifEmpty { Regex("-n\\s+([\\w.]+)/").find(args)?.groupValues?.get(1) ?: "" }
            // games that need more than the file (tags) are left out
            if (pkg.isEmpty() || f[1].isEmpty() || args.contains("{tags.")) return@forEach
            if (pkg !in m) m[pkg] = Game(f[0], f[1], args, pkg, f[4], f[5])
        }
        return m
    }

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Starts it the way Cocoon does. "OK" when started. */
    fun start(g: Game): String {
        val path = GameTitle.pathOfIntent(g.uri) ?: g.uri
        val cmd = if (g.args.isNotBlank()) {
            "am start " + g.args.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ") { line ->
                val l = line.replace("{file.path}", path).replace("{file.uri}", g.uri).replace("{file.mime}", "*/*")
                val parts = l.split(Regex("\\s+"), limit = if (l.startsWith("--e") || l.startsWith("-e ")) 3 else 2)
                if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(" ") + " " + q(parts.last())
            }
        } else {
            val comp = if (g.activity.isNotEmpty()) "-n ${q(g.pkg + "/" + g.activity)}" else "-p ${q(g.pkg)}"
            "am start $comp -a ${q(g.action.ifEmpty { "android.intent.action.VIEW" })} -d ${q(g.uri)} -f 0x10000000"
        }
        val script = Root.script("cocoonstart", "$cmd >/dev/null 2>&1 && echo OK || echo FAIL\n") ?: return "NOROOT"
        Glyphs.note("test: Start wie Cocoon: ${cmd.take(400)}")
        return Root.execLong(script, 8_000)?.trim()?.lines()?.lastOrNull() ?: "?"
    }
}
