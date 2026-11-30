package io.github.ninte86hl.hugminn

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Feedback for development: takes a screenshot (with Hugminn's overlays) plus a text description of
 * everything on screen and uploads both to the private repository Hugminn-Feedback (never to the public one).
 * Needs a GitHub token with write access to the repository's contents (entered in the settings).
 */
object Feedback {
    private const val REPO = "Ninte86hl/Hugminn-Feedback"
    private const val BRANCH = "main"
    @Volatile private var busy = false
    @Volatile private var busySince = 0L

    /** [quick]: upload right away without asking for a description (the game keeps running). */
    fun capture(svc: HugminnService, where: String, quick: Boolean = false) {
        val token = svc.prefs.githubToken
        if (token.isNullOrBlank()) {
            toast(svc, "Feedback: Bitte zuerst in den Hugminn-Einstellungen einen GitHub-Token eintragen")
            return
        }
        // a report that never finished (no network, screenshot refused) must not block the next one forever
        if (busy && android.os.SystemClock.uptimeMillis() - busySince < 60_000) {
            toast(svc, "Feedback: Der letzte Bericht wird noch gesendet")
            return
        }
        busy = true
        busySince = android.os.SystemClock.uptimeMillis()
        toast(svc, "Feedback wird aufgenommen …")
        // the screenshot first, the (slow) description afterwards in the background: it used to block the
        // main thread for seconds, and the screenshot then failed
        val info: () -> String = { runCatching { describe(svc, where) }.getOrElse { "Beschreibung fehlgeschlagen: $it" } }
        svc.takeScreenshot(Display.DEFAULT_DISPLAY, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
            override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                val bmp = hw?.copy(Bitmap.Config.ARGB_8888, false)
                result.hardwareBuffer.close()
                val go: (Bitmap?) -> Unit = { full ->
                    Thread {
                        val p = Pending(token, where, full, info())
                        // no comment box any more: every report goes straight out
                        pending = p; sendPending(svc, if (quick) "[Schnellbericht aus dem Overlay]" else "–")
                    }.start()
                }
                // dual screen: the second screen too, drawn below the first like on the device
                // (Android allows one screenshot per second, hence the short wait)
                val second = Displays.second(svc)
                if (second == null || bmp == null) { go(bmp); return }
                svc.ui.postDelayed({
                    svc.takeScreenshot(second.id, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(r2: AccessibilityService.ScreenshotResult) {
                            val b2 = Bitmap.wrapHardwareBuffer(r2.hardwareBuffer, r2.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                            r2.hardwareBuffer.close()
                            go(if (b2 == null) bmp else stack(bmp, b2))
                        }
                        override fun onFailure(errorCode: Int) { go(bmp) }
                    })
                }, 1100)
            }

            override fun onFailure(errorCode: Int) {
                Thread {
                    val p = Pending(token, where, null, "${info()}\n\nScreenshot fehlgeschlagen (Code $errorCode)")
                    pending = p; sendPending(svc, if (quick) "[Schnellbericht aus dem Overlay]" else "–")
                }.start()
            }
        })
    }

    /** Both screens in one picture: the first on top, the second centred below it, a thin dark gap between. */
    private fun stack(top: Bitmap, bottom: Bitmap): Bitmap {
        val gap = 24
        val out = Bitmap.createBitmap(maxOf(top.width, bottom.width), top.height + gap + bottom.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(0xFF101010.toInt())
        c.drawBitmap(top, ((out.width - top.width) / 2).toFloat(), 0f, null)
        c.drawBitmap(bottom, ((out.width - bottom.width) / 2).toFloat(), (top.height + gap).toFloat(), null)
        return out
    }

    /** Screenshot and report waiting for the user's description. */
    class Pending(val token: String, val where: String, val bmp: Bitmap?, val info: String)
    @Volatile private var pending: Pending? = null

    /** The screenshot is taken; now ask for a short description in a small window of its own. */
    private fun ask(svc: HugminnService, p: Pending) {
        pending = p
        svc.ui.post {
            svc.closeOverlays()
            svc.startApp(android.content.Intent(svc, FeedbackActivity::class.java))
        }
    }

    /** Sends what [ask] collected, with the description on top of the report. */
    fun sendPending(ctx: Context, description: String) {
        val p = pending ?: return
        pending = null
        val head = if (description.isBlank()) "Beschreibung: –" else "Beschreibung:\n${description.trim()}"
        upload(ctx, p.token, p.where, p.bmp, "$head\n\n${p.info}")
    }

    fun cancelPending() {
        if (pending == null) return
        pending = null
        busy = false
    }

    private fun upload(svc: Context, token: String, where: String, bmp: Bitmap?, info: String) {
        val note = UploadNotification(svc)
        note.progress("Feedback wird vorbereitet …", -1)
        thread {
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.GERMANY).format(Date())
                val base = "feedback/${stamp}_$where"
                val image = bmp?.let {
                    val out = ByteArrayOutputStream()
                    it.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    out.toByteArray()
                }
                val text = info.toByteArray()
                val total = (image?.size ?: 0) + text.size
                var done = 0
                var ok = true
                if (image != null) {
                    ok = put(token, "$base.jpg", image, "Feedback screenshot ($where)") { sent ->
                        note.progress("Screenshot wird hochgeladen …", ((done + sent) * 100L / total).toInt())
                    }
                    done += image.size
                }
                ok = put(token, "$base.txt", text, "Feedback info ($where)") { sent ->
                    note.progress("Beschreibung wird hochgeladen …", ((done + sent) * 100L / total).toInt())
                } && ok
                if (ok) note.done("Feedback hochgeladen ✓", "$stamp · $where") else note.failed("Hochladen fehlgeschlagen", "GitHub hat abgelehnt – Token prüfen (Contents: Read and write)")
                (svc as? HugminnService)?.let { FeedbackBubble.uploaded(it, ok) }
            } catch (t: Throwable) {
                note.failed("Hochladen fehlgeschlagen", "${t.javaClass.simpleName}: ${t.message}")
                (svc as? HugminnService)?.let { FeedbackBubble.uploaded(it, false) }
            } finally {
                busy = false
            }
        }
    }

    /** Creates a file through the GitHub contents API. */
    private fun put(token: String, path: String, bytes: ByteArray, message: String, progress: (Int) -> Unit): Boolean {
        val c = URL("https://api.github.com/repos/$REPO/contents/$path").openConnection() as HttpURLConnection
        c.requestMethod = "PUT"
        c.doOutput = true
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("Content-Type", "application/json")
        val body = JSONObject()
            .put("message", message)
            .put("branch", BRANCH)
            .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
            .toString().toByteArray()
        c.setFixedLengthStreamingMode(body.size)
        c.outputStream.use { out ->
            var off = 0
            var lastReport = 0L
            while (off < body.size) {
                val n = minOf(32 * 1024, body.size - off)
                out.write(body, off, n)
                off += n
                val now = System.currentTimeMillis()
                if (now - lastReport > 150 || off == body.size) {
                    lastReport = now
                    progress((off.toLong() * bytes.size / body.size).toInt())
                }
            }
        }
        val code = c.responseCode
        c.disconnect()
        return code in 200..299
    }

    /**
     * Uploads the last error together with the system log (needs root for the log). Runs once per
     * error: after a crash it is sent when Hugminn starts again.
     */
    fun sendErrorLogIfPending(ctx: Context) {
        if (!Crash.pending(ctx)) return
        sendLog(ctx, "fehler")
    }

    /** Uploads device info, the last error and the recent system log. */
    fun sendLog(ctx: Context, where: String) {
        val token = Prefs(ctx).githubToken
        if (token.isNullOrBlank() || busy) return
        busy = true
        val note = UploadNotification(ctx)
        note.progress("Protokoll wird gesammelt …", -1)
        thread {
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.GERMANY).format(Date())
                val base = "feedback/${stamp}_$where"
                val info = buildString {
                    appendLine("Hugminn ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName} · $where")
                    appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
                    appendLine()
                    appendLine(Crash.last(ctx) ?: "Kein Fehler gespeichert.")
                    if (LedFx.diag.isNotEmpty()) { appendLine(); appendLine("LED-Test:"); appendLine(LedFx.diag) }
                }.toByteArray()
                val log = (Root.execLong("logcat -d -b all -v time -t 2500", 45_000)
                    ?: "Systemprotokoll nicht lesbar (kein Root-Dienst).").toByteArray()
                val total = info.size + log.size
                var ok = put(token, "$base.txt", info, "Error report ($where)") { sent ->
                    note.progress("Fehlerbericht wird hochgeladen …", (sent * 100L / total).toInt())
                }
                ok = put(token, "${base}_logcat.txt", log, "System log ($where)") { sent ->
                    note.progress("Systemprotokoll wird hochgeladen …", ((info.size + sent) * 100L / total).toInt())
                } && ok
                if (ok) {
                    Crash.markSent(ctx)
                    note.done("Fehlerbericht hochgeladen ✓", "$stamp · Systemprotokoll ${log.size / 1024} KB")
                } else note.failed("Hochladen fehlgeschlagen", "GitHub hat abgelehnt – Token prüfen (Contents: Read and write)")
            } catch (t: Throwable) {
                note.failed("Hochladen fehlgeschlagen", "${t.javaClass.simpleName}: ${t.message}")
            } finally {
                busy = false
            }
        }
    }

    /** Uploads a text report (e.g. the input test) with the progress notification. */
    fun uploadText(ctx: Context, where: String, text: String) {
        val token = Prefs(ctx).githubToken
        if (token.isNullOrBlank()) {
            android.widget.Toast.makeText(ctx, "Bitte zuerst einen GitHub-Token eintragen", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val note = UploadNotification(ctx)
        note.progress("Bericht wird hochgeladen …", -1)
        thread {
            try {
                val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.GERMANY).format(Date())
                val body = ("Hugminn ${ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName} · $where\n" +
                    "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n\n$text").toByteArray()
                val ok = put(token, "feedback/${stamp}_$where.txt", body, "Report ($where)") { sent ->
                    note.progress("Bericht wird hochgeladen …", (sent * 100L / body.size).toInt())
                }
                if (ok) note.done("Bericht hochgeladen ✓", "$stamp · $where") else note.failed("Hochladen fehlgeschlagen", "Token prüfen")
            } catch (t: Throwable) {
                note.failed("Hochladen fehlgeschlagen", "${t.javaClass.simpleName}: ${t.message}")
            }
        }
    }

    private fun toast(svc: HugminnService, s: String) = svc.ui.post { Toast.makeText(svc, s, Toast.LENGTH_SHORT).show() }

    /** Device, settings and a dump of all windows on screen (ids, texts, bounds). */
    fun describe(svc: HugminnService, where: String): String = buildString {
        appendLine("Hugminn ${svc.packageManager.getPackageInfo(svc.packageName, 0).versionName} · $where")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
        val m = svc.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        appendLine("Bildschirm ${m.width()}x${m.height()} · Dichte ${svc.resources.displayMetrics.density}")
        val pal = Palette(svc)
        appendLine("Dunkelmodus: ${pal.dark} · Tastensymbole: ${svc.prefs.glyphStyle} farbig=${svc.prefs.glyphColored} · Nintendo-Layout: ${Glyphs.nintendoLayout()}")
        appendLine("Statusleiste: ${svc.prefs.statusBar}")
        appendLine()
        append(Displays.describe(svc, svc))
        if (ExternalDisplay.retroidSettings(svc) || Displays.external(svc) != null) runCatching { appendLine(); appendLine(ExternalDisplay.describe()) }
        Displays.beforeOpen.takeIf { it.isNotEmpty() }?.let { appendLine(); append(it) }
        Crash.last(svc)?.let { appendLine(); appendLine("Letzter Fehler:"); appendLine(it) }
        runCatching {
            svc.contentResolver.query(android.provider.Settings.System.CONTENT_URI, arrayOf("name", "value"), null, null, null)?.use { c ->
                val lines = mutableListOf<String>()
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    if (Regex("joystick|led|light", RegexOption.IGNORE_CASE).containsMatchIn(n)) lines += "  $n = ${c.getString(1)}"
                }
                if (lines.isNotEmpty()) { appendLine(); appendLine("LED-Einstellungen:"); lines.forEach { appendLine(it) } }
            }
        }
        // controller / input settings of the firmware (to find switches such as "disable built-in controller")
        runCatching {
            val rx = Regex("gamepad|handle|controller|abxy|button|input|keyboard|key_|joy|trigger|charg|separation|disable", RegexOption.IGNORE_CASE)
            val lines = mutableListOf<String>()
            for ((tbl, uri) in listOf("system" to android.provider.Settings.System.CONTENT_URI, "global" to android.provider.Settings.Global.CONTENT_URI, "secure" to android.provider.Settings.Secure.CONTENT_URI)) {
                runCatching {
                    svc.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { c ->
                        while (c.moveToNext()) {
                            val n = c.getString(0) ?: continue
                            if (rx.containsMatchIn(n)) lines += "  $tbl/$n = ${c.getString(1)}"
                        }
                    }
                }
            }
            Root.exec("getprop | grep -iE 'gamepad|handle|controller|joy|abxy' 2>/dev/null")?.lines()?.filter { it.isNotBlank() }?.forEach { lines += "  prop $it" }
            if (lines.isNotEmpty()) { appendLine(); appendLine("Controller-Einstellungen:"); lines.forEach { appendLine(it) } }
        }
        // every firmware setting (to find unknown switches by comparing a log before and after changing them)
        runCatching {
            val all = mutableListOf<String>()
            for ((tbl, uri) in listOf("system" to android.provider.Settings.System.CONTENT_URI, "global" to android.provider.Settings.Global.CONTENT_URI, "secure" to android.provider.Settings.Secure.CONTENT_URI)) {
                runCatching {
                    svc.contentResolver.query(uri, arrayOf("name", "value"), null, null, null)?.use { c ->
                        while (c.moveToNext()) all += "  $tbl/${c.getString(0)} = ${c.getString(1)?.take(120)}"
                    }
                }
            }
            Root.exec("getprop | grep -iE 'odin|ayn|trig|hall|joy|gamepad|key' 2>/dev/null", 4_000)?.lines()?.filter { it.isNotBlank() }?.forEach { all += "  prop $it" }
            Root.exec("grep -E '^N: Name|^H: Handlers' /proc/bus/input/devices 2>/dev/null", 3_000)?.lines()?.filter { it.isNotBlank() }?.forEach { all += "  input ${it.trim()}" }
            if (all.isNotEmpty()) { appendLine(); appendLine("Alle Einstellungen (${all.size}):"); all.sorted().forEach { appendLine(it) } }
        }
        runCatching { svc.own.diag + svc.own.removeDiag }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { appendLine(); appendLine("Eigener Switcher:"); appendLine(it) }
        appendLine(); appendLine("Spieltitel: ${GameTitle.titles}"); if (GameTitle.diag.isNotEmpty()) appendLine(GameTitle.diag)
        if (Apps.labels(svc).values.any { it.contains("cocoon") }) runCatching { appendLine(); appendLine(cocoon()); appendLine(cocoonRows(svc)) }
        appendLine(); appendLine("Musik: Listener ${Media.listenerInfo} · spielt=${Media.playing} · app=${Media.app} · titel=${Media.title} · cover=${Media.art != null}"); if (Media.diag.isNotEmpty()) appendLine(Media.diag)
        if (FrameRate.diag.isNotEmpty()) { appendLine(); appendLine("FPS (${svc.foregroundPkg}):"); appendLine(FrameRate.diag) }
        if (Wifi.diag.isNotEmpty() || Bt.diag.isNotEmpty()) { appendLine(); appendLine("WLAN/Bluetooth:"); appendLine(Wifi.diag); appendLine(Bt.diag) }
        if (LedFx.diag.isNotEmpty()) { appendLine(); appendLine("LED-Effekte (${LedFx.current()}, Akku-Warnung=${LedFx.lowBattery}):"); appendLine(LedFx.diag) }
        val keys = synchronized(svc.keyLog) { svc.keyLog.toList() }
        val pads = android.view.InputDevice.getDeviceIds().toList().mapNotNull { android.view.InputDevice.getDevice(it) }
            .filter { it.sources and android.view.InputDevice.SOURCE_GAMEPAD == android.view.InputDevice.SOURCE_GAMEPAD || it.isExternal }
            .map { "  ${it.name} (extern=${it.isExternal}, id=${it.id}, vendor=${it.vendorId}, product=${it.productId})" }
        if (pads.isNotEmpty()) { appendLine(); appendLine("Eingabegeräte:"); pads.forEach { appendLine(it) } }
        WakeDiag.report().takeIf { it.isNotEmpty() }?.let { appendLine(); appendLine("Aufwach-Diagnose (20 s nach Bildschirm an):"); appendLine(it) }
        appendLine(); appendLine("Countdown Steuerung: ${svc.guardDiag.ifEmpty { "–" }}")
        appendLine("Eingabegeräte jetzt: ${Device.padList()}")
        runCatching { Bt.batteries(svc) }.getOrNull()?.let { appendLine(); appendLine("Geräte-Akku: $it"); appendLine("  ${Bt.batteryDiag}") }
        if (keys.isNotEmpty()) { appendLine(); appendLine("Letzte Tasten (Hugminn sieht sie):"); keys.forEach { appendLine("  $it") } }
        Glyphs.trace.toList().takeIf { it.isNotEmpty() }?.let { t -> appendLine(); appendLine("Tasten-Umrechnung (roh → Hugminn):"); t.forEach { appendLine("  $it") } }
        val opened = synchronized(svc.windowLog) { svc.windowLog.toList() }
        if (opened.isNotEmpty()) { appendLine(); appendLine("Zuletzt geöffnete Fenster:"); opened.forEach { appendLine("  $it") } }
        appendLine()
        val ws = runCatching { svc.windows }.getOrDefault(emptyList())
        appendLine("${ws.size} Fenster")
        for (w in ws) {
            appendLine("FENSTER type=${w.type} layer=${w.layer} title=${w.title} aktiv=${w.isActive}")
            val root = w.root ?: continue
            appendLine("  Paket: ${root.packageName}")
            dump(root, 1, this, intArrayOf(0))
        }
    }

    private fun dump(n: AccessibilityNodeInfo, depth: Int, sb: StringBuilder, count: IntArray) {
        if (count[0]++ > 2000 || depth > 45) return
        val r = Rect().also(n::getBoundsInScreen)
        sb.append("  ".repeat(depth)).append(n.className?.toString()?.substringAfterLast('.')).append(" id=").append(n.viewIdResourceName)
        n.text?.let { sb.append(" text=\"").append(it.toString().take(40)).append('"') }
        n.contentDescription?.let { sb.append(" desc=\"").append(it.toString().take(40)).append('"') }
        sb.append(' ').append(r.toShortString()).append('\n')
        for (i in 0 until n.childCount) n.getChild(i)?.let { dump(it, depth + 1, sb, count) }
    }

    /**
     * Test builds: how Cocoon keeps its game sessions and artworks (read only, nothing is changed).
     * Its private folder, its folders on the storage, and the files that mention a session.
     */
    private fun cocoon(): String {
        val cmd = Root.script("cocoon", """
P=rip.moth.cocoonshell
echo "== privat /data/data/${'$'}P"
ls -laR /data/data/${'$'}P/shared_prefs /data/data/${'$'}P/databases /data/data/${'$'}P/files 2>/dev/null | head -n 80
echo "== Einstellungen mit session/game/art"
for f in /data/data/${'$'}P/shared_prefs/*.xml; do grep -il "session\|artwork\|media" "${'$'}f" >/dev/null 2>&1 && { echo "-- ${'$'}f"; head -c 1500 "${'$'}f"; echo; }; done
echo "== Datenbanken"
echo "sqlite3: ${'$'}(which sqlite3 2>/dev/null || echo fehlt)"
D=/data/data/${'$'}P/databases/cocoon_db
grep -a -o 'CREATE TABLE [^(]*([^)]*)' "${'$'}D" 2>/dev/null | head -n 40
echo "-- Index/Views"; grep -a -o 'CREATE \(UNIQUE \)\?INDEX [^(]*([^)]*)' "${'$'}D" 2>/dev/null | head -n 20
echo "== Dateien mit session im Namen"
find /data/data/${'$'}P /storage/emulated/0/Android/data/${'$'}P -iname "*session*" 2>/dev/null | head -n 20
for f in ${'$'}(find /data/data/${'$'}P -iname "*session*" -type f 2>/dev/null | head -n 3); do echo "-- ${'$'}f"; head -c 1200 "${'$'}f"; echo; done
echo "== Cocoon-Ordner auf dem Speicher"
for r in /storage/emulated/0 /storage/*-*; do find "${'$'}r" -maxdepth 2 -iname "*cocoon*" 2>/dev/null; done | head -n 10
for c in /storage/*-*/Cocoon /storage/emulated/0/Cocoon; do [ -d "${'$'}c" ] || continue
echo "== Session-Log ${'$'}c"; tail -c 7000 "${'$'}c/cocoon-session-log.txt" 2>/dev/null; echo
echo "== Datenbank-Log (session/game)"; grep -i "session\|insert\|update\|create table" "${'$'}c/cocoon-database-log.txt" 2>/dev/null | tail -n 60
echo "== Start-Log"; tail -n 40 "${'$'}c/launch_debug.log" 2>/dev/null
done
for r in /storage/emulated/0 /storage/*-*; do for c in ${'$'}(find "${'$'}r" -maxdepth 2 -iname "*cocoon*" -type d 2>/dev/null | head -n 2); do echo "-- ${'$'}c"; find "${'$'}c" -maxdepth 4 2>/dev/null | head -n 60; done; done
""".trimIndent() + "\n") ?: return "Cocoon: kein Root"
        val out = Root.execLong(cmd, 15_000) ?: return "Cocoon: keine Antwort"
        return "Cocoon (nur gelesen):\n" + out.take(30_000)
    }

    /**
     * Test builds: a few rows of Cocoon's database, from a copy in Hugminn's cache (the original is not
     * touched): the newest game sessions and the games they belong to, to learn the values Cocoon writes.
     */
    private fun cocoonRows(svc: HugminnService): String = runCatching {
        val dir = java.io.File(svc.cacheDir, "cocoondb").apply { deleteRecursively(); mkdirs() }
        val uid = android.os.Process.myUid()
        val cmd = Root.script("cocoondb", """
D=/data/data/rip.moth.cocoonshell/databases/cocoon_db
O="${'$'}1"; U="${'$'}2"
cp "${'$'}D" "${'$'}O/c.db" && cp "${'$'}D-wal" "${'$'}O/c.db-wal" 2>/dev/null
chown "${'$'}U:${'$'}U" "${'$'}O"/c.db* && chmod 600 "${'$'}O"/c.db* && echo ok
""".trimIndent() + "\n") ?: return@runCatching "Cocoon-Datenbank: kein Root"
        val r = Root.execLong("$cmd ${Root.quote(dir.absolutePath)} $uid", 15_000)
        val f = java.io.File(dir, "c.db")
        if (!f.exists()) return@runCatching "Cocoon-Datenbank: Kopie fehlgeschlagen ($r)"
        val db = android.database.sqlite.SQLiteDatabase.openDatabase(f.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE)
        val sb = StringBuilder("Cocoon-Datenbank (Kopie):\n")
        fun dump(title: String, sql: String) {
            sb.append("== ").append(title).append('\n')
            runCatching {
                db.rawQuery(sql, null).use { c ->
                    while (c.moveToNext()) {
                        for (i in 0 until c.columnCount) {
                            val v = runCatching { c.getString(i) }.getOrNull()
                            if (v != null && v.isNotEmpty()) sb.append("  ").append(c.getColumnName(i)).append('=').append(v.take(160)).append('\n')
                        }
                        sb.append("  --\n")
                    }
                }
            }.onFailure { sb.append("  Fehler: ").append(it.message).append('\n') }
        }
        dump("Anzahl", "SELECT (SELECT count(*) FROM game_sessions) AS sessions, (SELECT count(*) FROM games) AS games, (SELECT count(*) FROM pending_game_sessions) AS pending, (SELECT count(*) FROM retained_game_history) AS retained")
        dump("game_sessions (neueste 3)", "SELECT * FROM game_sessions ORDER BY id DESC LIMIT 3")
        dump("games dazu", "SELECT id, uri, fileName, platformId, playerId, displayName, title, subfolder, heroLocal, logoLocal, boxArtLocal, lastPlayed, playCount, playTimeMinutes, trackPlaytime, hashCrc32 FROM games WHERE id IN (SELECT gameId FROM game_sessions ORDER BY id DESC LIMIT 3)")
        dump("pending_game_sessions", "SELECT * FROM pending_game_sessions ORDER BY updatedAtMs DESC LIMIT 2")
        dump("launcher_game_changes (neueste 3)", "SELECT * FROM launcher_game_changes ORDER BY seq DESC LIMIT 3")
        dump("players RetroArch", "SELECT id, platformId, name, intentPackage FROM players WHERE intentPackage LIKE 'com.retroarch%' LIMIT 6")
        db.close()
        dir.deleteRecursively()
        sb.toString()
    }.getOrElse { "Cocoon-Datenbank: ${it.javaClass.simpleName}: ${it.message}" }

    /**
     * Test builds: writes ONE play session of 5 minutes for the game [pkg] is running into Cocoon's own
     * database, the way Cocoon writes its sessions (table game_sessions, plus the game's totals). Before
     * that the whole database is copied to the SD card (Cocoon/hugminn-backup). Android hides other apps'
     * folders from Hugminn, so the writing runs as root: Hugminn's own code started with app_process
     * ([CocoonDbTool]); afterwards the files get Cocoon's owner back.
     */
    fun cocoonTestSession(svc: HugminnService, pkg: String) {
        fun say(s: String) { Glyphs.note("cocoon-test: $s"); Notice.show(svc, s, corner = true) }
        val rom = GameTitle.romPaths[pkg] ?: return say("Cocoon-Test: kein Spiel erkannt")
        val file = rom.substringAfterLast('/')
        val platform = rom.substringBeforeLast('/').substringAfterLast('/').lowercase()
        val job = java.io.File(svc.cacheDir, "cocoon_job.txt")
        val end = System.currentTimeMillis()
        val tz = java.util.TimeZone.getDefault().getOffset(end) / 60_000
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date(end - 5 * 60_000L))
        job.writeText(listOf(file, platform, pkg, (end - 5 * 60_000L).toString(), end.toString(), "5", day, tz.toString()).joinToString("\n"))
        job.setReadable(true, false)
        val apk = svc.applicationInfo.sourceDir
        val cmd = Root.script("cocoonwrite", """
P=/data/data/rip.moth.cocoonshell
D=${'$'}P/databases
B=""; for c in /storage/*-*/Cocoon /storage/emulated/0/Cocoon; do [ -d "${'$'}c" ] && { B="${'$'}c/hugminn-backup/${'$'}(date +%Y%m%d-%H%M%S)"; break; }; done
echo "start ${'$'}(id)"
[ -n "${'$'}B" ] || { echo "ERGEBNIS kein Cocoon-Ordner"; echo FERTIG; exit 1; }
mkdir -p "${'$'}B" && cp ${'$'}D/cocoon_db* "${'$'}B/" || { echo "ERGEBNIS Sicherung fehlgeschlagen"; echo FERTIG; exit 1; }
echo "Sicherung: ${'$'}B"
O=${'$'}(stat -c %u ${'$'}P)
echo "apk ${'$'}1"
CLASSPATH="${'$'}1" app_process /system/bin io.github.ninte86hl.hugminn.CocoonDbTool "${'$'}2" 2>&1 | tail -n 25
echo "app_process fertig: ${'$'}?"
chown ${'$'}O:${'$'}O ${'$'}D/* 2>/dev/null
ls -ln ${'$'}D | tail -n 3
echo FERTIG
""".trimIndent() + "\n") ?: return say("Cocoon-Test: kein Root")
        // in the background with its own log: copying 9 MB and starting app_process can take a while
        val log = "/data/local/tmp/hugminn_cocoon.log"
        Root.exec("sh -c " + Root.quote("rm -f $log; nohup $cmd ${Root.quote(apk)} ${Root.quote(job.absolutePath)} > $log 2>&1 &"), 5_000)
        var out = ""
        val until = System.currentTimeMillis() + 90_000
        while (System.currentTimeMillis() < until) {
            Thread.sleep(1_000)
            out = Root.execLong("cat $log", 8_000) ?: out
            if (out.contains("FERTIG")) break
        }
        out.lines().filter { it.isNotBlank() }.forEach { Glyphs.note("cocoon-test: ${it.take(200)}") }
        val res = out.lines().firstOrNull { it.startsWith("ERGEBNIS") }?.removePrefix("ERGEBNIS ")
        say("Cocoon-Test: " + (res ?: out.lines().lastOrNull { it.isNotBlank() }?.take(120) ?: "keine Antwort"))
        job.delete()
    }
}

/**
 * Test builds: runs as root through app_process (no app context) and writes one session into Cocoon's
 * database. Arguments: a job file with file name, system, emulator, start, end, minutes, day, UTC offset.
 */
object CocoonDbTool {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            val (file, platform, pkg, start, end, minutes, day, tz) = java.io.File(args[0]).readLines().let {
                Job(it[0], it[1], it[2], it[3].toLong(), it[4].toLong(), it[5].toInt(), it[6], it[7].toInt())
            }
            val db = android.database.sqlite.SQLiteDatabase.openDatabase("/data/data/rip.moth.cocoonshell/databases/cocoon_db", null,
                android.database.sqlite.SQLiteDatabase.OPEN_READWRITE or android.database.sqlite.SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING)
            try {
                val game = db.rawQuery("SELECT id, displayName, platformId, fileName, subfolder, hashCrc32, hashMd5, hashSha1, hiveGameKey FROM games " +
                    "WHERE fileName = ? ORDER BY (platformId = ?) DESC LIMIT 1", arrayOf(file, platform)).use { c ->
                    if (!c.moveToFirst()) null else (0 until c.columnCount).associate { c.getColumnName(it) to c.getString(it) }
                }
                if (game == null) { println("ERGEBNIS Spiel nicht in Cocoon gefunden ($file)"); return }
                val sid = java.util.UUID.randomUUID().toString()
                val v = android.content.ContentValues().apply {
                    put("clientSessionId", sid); put("syncRevision", 1); put("hiveSyncSource", "tracked")
                    put("hiveGameKey", game["hiveGameKey"] ?: "cocoon:$sid"); put("hiveMayResurrect", 0); put("hiveUtcOffsetMinutes", tz)
                    put("gameId", game["id"]!!.toLong()); put("gameName", game["displayName"]); put("platformId", game["platformId"])
                    put("gameFileName", game["fileName"]); put("gameSubfolder", game["subfolder"])
                    put("gameHashCrc32", game["hashCrc32"]); put("gameHashMd5", game["hashMd5"]); put("gameHashSha1", game["hashSha1"])
                    put("emulatorPackage", pkg); put("startTime", start); put("endTime", end); put("durationMinutes", minutes)
                    put("date", day); put("achievementUnlocksJson", "[]")
                }
                db.beginTransaction()
                try {
                    val row = db.insertOrThrow("game_sessions", null, v)
                    db.execSQL("UPDATE games SET lastPlayed = ?, playCount = playCount + 1, playTimeMinutes = playTimeMinutes + ? WHERE id = ?",
                        arrayOf<Any>(start, minutes, game["id"]!!.toLong()))
                    db.setTransactionSuccessful()
                    println("ERGEBNIS $minutes min für ${game["displayName"]} eingetragen (Sitzung $row)")
                } finally { db.endTransaction() }
            } finally { db.close() }
        } catch (t: Throwable) {
            println("ERGEBNIS Fehler: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private data class Job(val file: String, val platform: String, val pkg: String, val start: Long, val end: Long, val minutes: Int, val day: String, val tz: Int)
}
