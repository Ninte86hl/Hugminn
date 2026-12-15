package io.github.ninte86hl.hugminn

/**
 * Frame rate of the game in front, measured from SurfaceFlinger's present times of the layer the
 * game draws into (`dumpsys SurfaceFlinger --latency <layer>`, root). Which layer that is differs per
 * app (SurfaceView, its BLAST child, the window …), so every layer of the app is tried once and the
 * one that really receives pictures is kept. Only simple shell commands are used; counting is done here.
 */
object FrameRate {
    class Result(val fps: Int, val frameTimesMs: List<Float>)

    /** What the last measurement saw (for feedback reports). */
    @Volatile var diag = ""

    private var layerPkg: String? = null
    private var layer: String? = null
    private var layerAt = 0L
    private var emptyRuns = 0
    private val recent = ArrayDeque<Float>()
    private var flipsPrev = -1L
    private var flipsAt = 0L
    private var flipRaw = ""
    private var rawInfo = ""

    /**
     * Fallback when no layer of the game reports present times (e.g. Dolphin): SurfaceFlinger's count of
     * pictures shown on the display. Counts everything on screen, but while a game runs that is the game.
     */
    private fun displayFps(): Int? {
        val out = (Root.exec("service call SurfaceFlinger 1013") ?: Root.execLong("service call SurfaceFlinger 1013", 3_000))
        flipRaw = out?.replace('\n', ' ')?.take(120) ?: "keine Antwort"
        if (out == null) return null
        val v = Regex("Parcel\\(\\s*([0-9a-fA-F]{8})").find(out)?.groupValues?.get(1)?.toLongOrNull(16) ?: return null
        val now = System.nanoTime()
        val prev = flipsPrev; val at = flipsAt
        flipsPrev = v; flipsAt = now
        if (prev < 0 || v < prev || now - at > 30_000_000_000L || now - at < 200_000_000L) return null
        return ((v - prev) * 1_000_000_000.0 / (now - at)).toInt()
    }

    /** Present times (ns) of a layer, newest 130; the command form that is known to work through the root service. */
    private fun presents(layer: String): List<Long>? {
        val out = Root.execLong("dumpsys SurfaceFlinger --latency ${Root.quote(layer)} | awk 'NR>1 { print 0, \$2 }' | tail -n 130", 3_000) ?: return null
        val ls = out.lines().filter { it.isNotBlank() }
        rawInfo = "${ls.size} Zeilen, z.B. ${ls.getOrNull(ls.size / 2)?.take(40)}"
        return out.lines().mapNotNull { it.trim().split(' ').getOrNull(1)?.toLongOrNull() }
            .filter { it in 1 until 9_000_000_000_000_000_000L }.sorted()
    }

    /** Frames within the last second before the newest one, and that newest time. */
    private fun count(p: List<Long>): Pair<Int, Long> {
        val last = p.lastOrNull() ?: return 0 to 0L
        return (p.count { last - it <= 1_000_000_000L } - 1).coerceAtLeast(0) to last
    }

    /** Tries every layer of [pkg] and keeps the one with the most recent pictures. */
    private fun findLayer(pkg: String): String? {
        val now = System.currentTimeMillis()
        if (pkg == layerPkg && now - layerAt < 15_000) return layer
        val list = Root.execLong("dumpsys SurfaceFlinger --list | grep -F ${Root.quote(pkg)}", 4_000)
        if (list == null) { diag = tsDiag + " · Ebenenliste: keine Antwort"; return null }
        val names = list.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("ActivityRecord") && !it.contains("InputSink") }
            .sortedBy { if (it.contains("(BLAST)")) 0 else if (it.startsWith("SurfaceView")) 1 else 2 }.take(14)
        val lines = HashMap<String, Int>(); var raw = ""
        val rows = names.map { n -> val p = presents(n); lines[n] = p?.size ?: -1; if (raw.isEmpty() && n.contains("(BLAST)")) raw = rawInfo; val c = p?.let { count(it) } ?: (0 to 0L); Triple(c.first, c.second, n) }
        val best = rows.maxWithOrNull(compareBy({ it.first }, { it.second }))
        diag = tsDiag + " · Ebenen: " + (if (rows.isEmpty()) "keine (Liste: ${list.replace('\n', ' ').take(200)})" else rows.joinToString { "${it.third.takeLast(60)}=${it.first}/${lines[it.third]}" } + " · BLAST roh: $raw")
        layerPkg = pkg
        layer = best?.takeIf { it.first > 0 || it.second > 0 }?.third
        layerAt = now
        return layer
    }

    // ---- SurfaceFlinger TimeStats: how often the display really presents a new picture ----
    // (technique as used by PULSE: enable TimeStats, read the global presentToPresent histogram, clear)
    @Volatile private var tsOn = false
    private var tsFails = 0
    private var tsDiag = ""
    private var tsEmpty = 0
    private var tsEnable: String? = null

    private val TS = """dumpsys SurfaceFlinger --timestats -dump -maxlayers 24 2>/dev/null | awk -v P="${'$'}1" -v D="${'$'}2" '
/layerName =/ { done(); g = 0; mine = index(${'$'}0, P) > 0; lf = 0; lh = ""; next }
g == 0 && mine && /present2present histogram/ { ph = 1; next }
g == 0 && mine && ph == 1 { ph = 0; lh = ${'$'}0 }
g != 0 && ${'$'}1 == "displayRefreshRate" { rr = ${'$'}3 + 0 }
g != 0 && /presentToPresent histogram/ { h = 1; next }
g != 0 && h == 1 { h = 0; for (i = 1; i <= NF; i++) { split(${'$'}i, a, "="); ms = a[1] + 0; c = a[2] + 0; if (c > 0 && ms < 100) { k++; bm[k] = ms; bc[k] = c } } }
g == 0 && mine && ${'$'}1 == "totalFrames" { lf = ${'$'}3 + 0; if (lf > blf) cand = 1; else cand = 0 }
g == 0 && mine && cand && ${'$'}1 == "averageFPS" { blf = lf; bla = ${'$'}3 + 0 }
BEGIN { g = 1 }
# two screens (Duo): the display cadence also counts the other screen, so the game layer histogram wins (no quote marks in here: the program sits in single quotes)
function done() { if (D == 1 && mine && lh != "" && lf > mlf) { mlf = lf; mh = lh } }
END {
  done()
  if (D == 1 && mh != "") { k = 0; n2 = split(mh, ff, " "); for (i = 1; i <= n2; i++) { split(ff[i], a, "="); ms = a[1] + 0; c = a[2] + 0; if (c > 0 && ms < 100) { k++; bm[k] = ms; bc[k] = c } } }
  # the histogram counts whole milliseconds (16.7 ms lands in "16"): put every interval back on the
  # real refresh steps of the display, otherwise 60 FPS on a 120 Hz screen reads as 62-64
  v = (rr > 0) ? 1000 / rr : 0
  for (j = 1; j <= k; j++) { ms = bm[j]; if (v > 0) { q = int((ms + 0.5) / v + 0.5); if (q < 1) q = 1; ms = q * v } n += bc[j]; sum += ms * bc[j]; if (ms > w) w = ms }
  f = (sum > 0) ? 1000 * n / sum : 0; if (rr > 0 && f > rr) f = rr; printf "TS %d %.1f %d %d %.1f %d", n, f, w, blf, bla, rr }'
dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1
"""

    /** FPS from TimeStats, or null when it has nothing (then the layer method below is used). */
    private fun timeStats(pkg: String): Int? {
        if (tsFails > 20) return null
        if (!tsOn) {
            tsEnable = Root.exec("sh -c " + Root.quote("dumpsys SurfaceFlinger --timestats -enable >/dev/null 2>&1; dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1; echo ok"))
            tsOn = true
            return null
        }
        val cmd = Root.script("fps", TS) ?: return null
        val dual = HugminnService.instance?.let { Displays.second(it) } != null
        val out = Root.exec("$cmd ${Root.quote(pkg)} ${if (dual) 1 else 0}", 4_000)
        val p = out?.trim()?.split(' ')
        tsDiag = "TimeStats: ${out ?: "keine Antwort"} (an: $tsEnable, Skript: $cmd, root liest ${Root.exec("sh -c " + Root.quote("wc -c < ${cmd.removePrefix("sh ")}"))} Byte)"
        if (p == null || p.size < 6 || p[0] != "TS") { if (++tsFails > 20) tsDiag += " → abgeschaltet"; diag = tsDiag; return null }
        val frames = p[1].toIntOrNull() ?: 0
        val fps = p[2].toFloatOrNull() ?: 0f
        val layerFrames = p[4].toIntOrNull() ?: 0
        val layerFps = p[5].toFloatOrNull() ?: 0f
        p.getOrNull(6)?.toIntOrNull()?.takeIf { it in 30..240 }?.let { refresh = it }
        tsFails = 0
        // nothing at all for a while: TimeStats may have been switched off meanwhile, so switch it on again
        if (frames == 0) { if (++tsEmpty >= 4) { tsEmpty = 0; tsOn = false } } else tsEmpty = 0
        diag = tsDiag
        // average over the last ~2 seconds so the number doesn't jump
        val ms = if (frames > 0 && fps > 0) frames * 1000f / fps else 0f
        if (frames == 0) win.clear() else { win.addLast(frames to ms); while (win.size > 4) win.removeFirst() }
        val n2 = win.sumOf { it.first }; val ms2 = win.sumOf { it.second.toDouble() }.toFloat()
        return when {
            n2 >= 5 && ms2 > 0 -> snap(n2 * 1000f / ms2)
            layerFrames >= 5 && layerFps > 0 -> snap(layerFps)
            else -> 0
        }
    }

    private val win = ArrayDeque<Pair<Int, Float>>()

    /** Games run at fixed rates (25, 30, 50, 60 …): a value just next to one is that rate. */
    private val rates = floatArrayOf(20f, 24f, 25f, 30f, 40f, 45f, 48f, 50f, 60f, 72f, 90f, 100f, 120f)
    /** Display refresh rate (60 or 120 Hz mode), from TimeStats. */
    @Volatile var refresh = 60
        private set

    private fun snap(v: Float): Int {
        // what the display can show: its rate and whole fractions of it (120 Hz: 120, 60, 40, 30, 24 …),
        // plus the usual game rates (25/50 run unevenly on a 60/120 Hz screen)
        val hz = refresh.toFloat()
        val cands = (rates.filter { it <= hz + 0.5f } + (1..6).map { hz / it }).filter { it >= 12f }
        if (v >= hz * 0.97f) return refresh
        val r = cands.minByOrNull { kotlin.math.abs(it - v) } ?: return Math.round(v)
        return if (kotlin.math.abs(r - v) <= r * 0.04f) r.toInt() else Math.round(v)
    }

    /** Switches TimeStats off again when nothing measures any more. */
    fun stop() {
        if (!tsOn) return
        tsOn = false
        // synchronous: a late "disable" must never land after the next "enable"
        Root.exec("sh -c " + Root.quote("dumpsys SurfaceFlinger --timestats -disable >/dev/null 2>&1; dumpsys SurfaceFlinger --timestats -clear >/dev/null 2>&1"))
    }

    fun sample(pkg: String?): Result? {
        if (pkg == null || !Root.available()) return null
        val ts = timeStats(pkg)
        if (ts != null) {
            val shown = ts.coerceIn(0, 240)
            if (shown > 0) { recent.addLast(1000f / shown); while (recent.size > 60) recent.removeFirst() }
            return Result(shown, recent.toList())
        }
        val l = findLayer(pkg)
        if (l == null) {
            val f = displayFps()
            diag = diag.substringBefore(" · Messung") + " · Messung: Bildwechsel-Zähler → ${f ?: "?"} ($flipRaw)"
            val shown = (f ?: 0).coerceIn(0, 240)
            if (shown > 0) { recent.addLast(1000f / shown); while (recent.size > 60) recent.removeFirst() }
            return Result(shown, recent.toList())
        }
        flipsPrev = -1
        val (fps, lastNs) = count(presents(l) ?: return null)
        val last = lastNs.toDouble()
        // no new picture for a while: the game is paused (or drawing elsewhere now)
        val stale = last <= 0 || System.nanoTime() - last > 1_500_000_000.0
        if (stale || fps == 0) {
            if (++emptyRuns >= 3) layerAt = 0 // look for the layer again
        } else emptyRuns = 0
        val shown = if (stale) 0 else fps.coerceIn(0, 240)
        if (shown > 0) { recent.addLast(1000f / shown); while (recent.size > 60) recent.removeFirst() }
        diag = diag.substringBefore(" · Messung") + " · Messung: ${l.take(70)} → $fps (${if (stale) "steht" else "läuft"})"
        return Result(shown, recent.toList())
    }
}
