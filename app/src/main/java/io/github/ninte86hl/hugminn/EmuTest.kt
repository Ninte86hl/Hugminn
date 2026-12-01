package io.github.ninte86hl.hugminn

import android.graphics.Bitmap
import android.view.InputDevice
import android.view.KeyEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The shortcut test: started in the settings, it runs once a game is in front. Hugminn presses each of
 * the emulator's shortcuts itself (as from the controller) and looks what happened – what it can see:
 * a save file written, the picture standing still, the frame rate going up, the picture jumping, its own
 * FPS display, the emulator closed. Everything else is left for trying by hand. Results into the report.
 */
object EmuTest {
    @Volatile private var armedAt = 0L
    @Volatile var running = false
        private set
    private val results = ArrayList<String>()

    /** Emulators tested since it was started (each once). */
    private val tested = HashSet<String>()

    /** Started in the settings: every emulator that runs a game in the next 30 minutes is tested, each once. */
    fun arm() { armedAt = System.currentTimeMillis(); synchronized(tested) { tested.clear() } }
    val armed get() = System.currentTimeMillis() - armedAt < 30 * 60_000

    /** Last results, for the report. */
    fun report(): String = synchronized(results) { results.joinToString("\n") }

    /** A screen came to the front: an armed test starts once a game has been there for 5 s. */
    fun foreground(svc: HugminnService, pkg: String?) {
        if (!armed || running || pkg == null || Apps.typeOf(pkg) == AppType.APP || synchronized(tested) { pkg in tested }) return
        svc.ui.postDelayed({
            // a game screen, not the emulator's own list or settings (where its screen names tell)
            if (armed && !running && svc.foregroundPkg == pkg && ShortcutFeedback.inGame(svc, pkg) && CocoonArt.inMenu(svc, pkg) != true) {
                synchronized(tested) { tested += pkg }
                Thread { runCatching { run(svc, pkg) }.onFailure { note("Fehler: $it"); running = false } }.start()
            }
        }, 5_000)
    }

    private fun note(s: String) {
        synchronized(results) { results += s }
        Glyphs.note("test: $s")
    }

    // ---- all of them, one after another ----

    @Volatile var auto = false
        private set

    /**
     * Everything by itself: Hugminn's shortcuts set in every emulator, then each emulator started with
     * the game last played in it, tested, closed, the report sent – and only then the next one. Emulators
     * without a known game (never started from Cocoon or the switcher) are left out. Blocking.
     */
    fun runAll(svc: HugminnService) {
        if (auto || running) return
        auto = true
        try {
            synchronized(results) { results.clear() }
            val games = History.all(svc).filter { it.isGame && History.canStart(it) && Apps.typeOf(it.pkg) != AppType.APP }
                .groupBy { it.pkg }.mapValues { (_, l) -> l.maxByOrNull { it.at }!! }
            // real emulators (not the system's display-cutout overlays, whose names say "emulation")
            val emus = svc.packageManager.getInstalledPackages(0).map { it.packageName }
                .filter { Apps.typeOf(it) != AppType.APP && !it.startsWith("com.android.internal") && svc.packageManager.getLaunchIntentForPackage(it) != null }
                .sortedBy { Apps.label(svc, it).lowercase() }
            Glyphs.note("test: Verlauf ${History.all(svc).size} Einträge: " + History.all(svc).take(20).joinToString(" | ") {
                "${it.pkg.substringAfterLast('.')} spiel=${it.isGame} start=${History.canStart(it)} comp=${it.component != null} core=${it.core != null}" })
            // never played (not in Hugminn's history): a game of the Cocoon library, started the way Cocoon does
            val library = runCatching { CocoonGames.perEmulator() }.getOrDefault(emptyMap())
            val queue = emus.filter { it in games || it in library }
            val left = emus.filter { it !in games && it !in library }
            Glyphs.note("test: Automatik · ${queue.size} Emulatoren: ${queue.joinToString { Apps.label(svc, it) }} · ohne bekanntes Spiel: ${left.joinToString { Apps.label(svc, it) }}")
            Notice.show(svc, t("Automatik-Test: Kürzel werden eingerichtet …", "Automatic test: setting up shortcuts …"), ms = 3_000)
            // closed first, so their settings can be written
            emus.filter { EmuShortcuts.supported(it) || M64Layer.active(svc, it) }.forEach { if (alive(it)) Root.exec("am force-stop $it") }
            Thread.sleep(800)
            runCatching { EmuSetup.apply(svc) }
            queue.forEachIndexed { i, pkg ->
                val e = games[pkg]
                val lib = library[pkg]
                val title = e?.title ?: lib?.title ?: ""
                val name = Apps.label(svc, pkg)
                Notice.show(svc, t("Test ${i + 1}/${queue.size}: $name – $title", "Test ${i + 1}/${queue.size}: $name – $title"), ms = 3_000)
                Thread.sleep(1_500)
                val r = runCatching { if (e != null) History.start(svc, e) else CocoonGames.start(lib!!) }.getOrDefault("?")
                Glyphs.note("test: starte $name mit $title (${if (e != null) "Verlauf" else "Cocoon-Bibliothek"}) → $r")
                // the game in front (not the emulator's own list)
                var waited = 0
                // (ARMSX runs its games in a screen called "Main…": after 8 s in front that counts too)
                while (waited < 25_000 && !(svc.foregroundPkg == pkg && ShortcutFeedback.inGame(svc, pkg) && (CocoonArt.inMenu(svc, pkg) != true || waited > 8_000))) { Thread.sleep(250); waited += 250 }
                if (waited >= 25_000) { note("$name: ✗ Spiel kam nicht nach vorne – übersprungen"); Root.exec("am force-stop $pkg"); return@forEachIndexed }
                // a moment for the game to load
                Thread.sleep(if (DolphinMenu.isDolphin(pkg) || pkg.contains("eden") || pkg.contains("cemu")) 12_000 else 7_000)
                runCatching { run(svc, pkg) }.onFailure { note("$name: Fehler $it"); running = false }
                // closed for sure, then the report
                var w = 0
                while (alive(pkg) && w < 12_000) { Thread.sleep(500); w += 500 }
                if (alive(pkg)) Root.exec("am force-stop $pkg")
                Thread.sleep(1_500)
                svc.ui.post { if (!FeedbackBubble.trigger()) Glyphs.note("test: kein Bericht-Knopf") }
                Notice.show(svc, t("$name fertig – Protokoll wird gesendet", "$name done – sending the report"), ms = 4_000)
                Thread.sleep(15_000)
            }
            Notice.show(svc, t("Automatik-Test fertig (${queue.size} Emulatoren)", "Automatic test done (${queue.size} emulators)") +
                if (left.isNotEmpty()) t(" – ohne Spiel: ", " – no game: ") + left.joinToString { Apps.label(svc, it) } else "", ms = 8_000)
        } finally { auto = false; running = false }
    }

    // ---- what Hugminn can see ----

    /** A small copy of the screen (without its top band, where Hugminn's own signs are), or null. */
    private fun shot(svc: HugminnService): Bitmap? {
        repeat(3) {
            val l = CountDownLatch(1)
            var bmp: Bitmap? = null
            runCatching {
                svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.mainExecutor, object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(r: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                        runCatching {
                            val hw = Bitmap.wrapHardwareBuffer(r.hardwareBuffer, r.colorSpace)
                            val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            if (sw != null) {
                                val top = (sw.height * 0.18f).toInt()
                                bmp = Bitmap.createScaledBitmap(Bitmap.createBitmap(sw, 0, top, sw.width, sw.height - top), 64, 32, true)
                            }
                        }
                        r.hardwareBuffer.close()
                        l.countDown()
                    }
                    override fun onFailure(code: Int) { l.countDown() }
                })
            }
            l.await(2, TimeUnit.SECONDS)
            bmp?.let { return it }
            Thread.sleep(450)
        }
        return null
    }

    /** How different two pictures are, 0 (same) … 100. */
    private fun diff(a: Bitmap?, b: Bitmap?): Float {
        if (a == null || b == null) return -1f
        var sum = 0L
        for (y in 0 until 32) for (x in 0 until 64) {
            val p = a.getPixel(x, y); val q = b.getPixel(x, y)
            sum += Math.abs(((p shr 16) and 255) - ((q shr 16) and 255)) + Math.abs(((p shr 8) and 255) - ((q shr 8) and 255)) + Math.abs((p and 255) - (q and 255))
        }
        return sum * 100f / (64 * 32 * 3 * 255)
    }

    private fun fps(m: Metrics): Int { m.sample(); Thread.sleep(1_100); return m.sample().fps }

    // ---- pressing ----

    private var device = -1
    private const val SOURCE = 0x501

    fun pad(): Int = InputDevice.getDeviceIds().firstOrNull { id ->
        InputDevice.getDevice(id)?.let { !it.isVirtual && (it.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD } == true
    } ?: -1

    @Volatile private var curPkg = ""

    /**
     * The keys of a shortcut pressed together, held a moment, let go (in order, like a hand). What Hugminn
     * does itself (FPS, closing, Dolphin's pause and reset) it does directly: keys pressed this way reach
     * the emulator, but not Hugminn's own key watch.
     */
    private fun press(svc: HugminnService, keys: IntArray, holdMs: Long = 200, act: Hotkeys.Act? = null) {
        if (act != null && ShortcutFeedback.runOwn(svc, curPkg, act)) { Thread.sleep(400); return }
        keys.forEach { M64Layer.inject(svc, it, device, SOURCE, "down", "test") }
        Thread.sleep(keys.size * 110L + holdMs)
        keys.reversed().forEach { M64Layer.inject(svc, it, device, SOURCE, "up", "test") }
        Thread.sleep(keys.size * 110L + 150)
    }

    private fun combo(svc: HugminnService, pkg: String, a: Hotkeys.Act): IntArray? =
        Hotkeys.comboOf(svc, pkg, a).takeIf { it.isNotEmpty() }
            ?: EmuShortcuts.standard()[a]?.takeIf { a == Hotkeys.Act.FPS || a == Hotkeys.Act.EXIT || (M64Layer.active(svc, pkg) && M64Layer.keysOf(pkg).containsKey(a))
                || (DolphinMenu.isDolphin(pkg) && (a == Hotkeys.Act.PAUSE || a == Hotkeys.Act.RESET)) }

    private fun alive(pkg: String) = !Root.exec("pidof $pkg").isNullOrBlank()

    /** Files the emulator wrote since [marker] (save states first). */
    private fun written(svc: HugminnService, pkg: String, marker: String): List<String> {
        val dirs = mutableListOf("/data/data/$pkg", "/storage/emulated/0/Android/data/$pkg")
        Root.exec("ls -d /storage/*/Android/data/$pkg 2>/dev/null | head -n 3")?.lines()?.filter { it.startsWith("/") }?.let { dirs += it }
        // next to its settings file (Azahar's or PPSSPP's own folder, RetroArch's), and RetroArch's state folder
        EmuConfig.fileOf(svc, pkg)?.let { f -> dirs += f.substringBeforeLast('/').substringBeforeLast('/') }
        EmuSetup.statesDir(svc, pkg)?.let { dirs += it }
        if (RetroArch.isRa(pkg)) EmuConfig.fileOf(svc, pkg)?.let { f ->
            Root.exec("grep -E '^savestate_directory' ${EmuConfig.q(f)}")?.substringAfter('"')?.substringBefore('"')?.takeIf { it.startsWith("/") }?.let { dirs += it }
        }
        val out = Root.execLong("find ${dirs.distinct().joinToString(" ") { EmuConfig.q(it) }} -type f -newer $marker 2>/dev/null | grep -v -i -E 'log|cache|shader|/tmp|\\.tmp|_preferences|crash' | head -n 12 | tr '\\n' '\\t'", 15_000)
        return out?.split('\t')?.map { it.trim() }?.filter { it.startsWith("/") } ?: emptyList()
    }

    // ---- the test ----

    private fun run(svc: HugminnService, pkg: String) {
        running = true
        synchronized(results) { results.clear() }
        device = pad()
        curPkg = pkg
        // where its save states go (found once, remembered)
        if (EmuSetup.statesDir(svc, pkg) == null) runCatching { EmuSetup.findStates(svc, pkg) }
        val name = Apps.label(svc, pkg)
        note("Start: $name ($pkg) · Hugminn im Spiel=${svc.prefs.shortcutFeedback} · Controller=$device")
        Notice.show(svc, t("Kürzel-Test läuft – bitte nichts drücken", "Shortcut test running – please press nothing"), ms = 3_000)
        Thread.sleep(2_500)
        val m = Metrics(svc) { svc.foregroundPkg }
        fun still() = ShortcutFeedback.inGame(svc, pkg)

        // FPS: Hugminn's own display on, then off again
        combo(svc, pkg, Hotkeys.Act.FPS)?.let { k ->
            val before = svc.overlay.isShown
            press(svc, k, act = Hotkeys.Act.FPS); Thread.sleep(600)
            val after = svc.overlay.isShown
            note("FPS: " + if (after != before) "✓ Anzeige umgeschaltet" else "✗ Anzeige unverändert")
            if (after != before) { press(svc, k, act = Hotkeys.Act.FPS); Thread.sleep(400) }
        }

        // pause: the picture stands still (if it moved before), then on again
        combo(svc, pkg, Hotkeys.Act.PAUSE)?.takeIf { still() }?.let { k ->
            val a = shot(svc); Thread.sleep(700); val b = shot(svc)
            val moving = diff(a, b)
            press(svc, k, act = Hotkeys.Act.PAUSE); Thread.sleep(900)
            val c = shot(svc); Thread.sleep(700); val d = shot(svc)
            val paused = diff(c, d)
            note("Pause: " + when {
                paused < 0 || moving < 0 -> "? kein Bildschirmfoto"
                moving < 0.3f -> "? Bild stand schon vorher still (Bewegung ${"%.1f".format(moving)})"
                paused < 0.3f -> "✓ Bild steht (vorher ${"%.1f".format(moving)}, danach ${"%.2f".format(paused)})"
                else -> "✗ Bild läuft weiter (vorher ${"%.1f".format(moving)}, danach ${"%.1f".format(paused)})"
            })
            press(svc, k, act = Hotkeys.Act.PAUSE); Thread.sleep(1_500)
        } ?: note("Pause: – kein Kürzel")

        // fast forward: the frame rate goes up, then back
        combo(svc, pkg, Hotkeys.Act.FAST)?.takeIf { still() }?.let { k ->
            val before = fps(m)
            press(svc, k, act = Hotkeys.Act.FAST); Thread.sleep(700)
            val during = fps(m)
            note("Vorspulen: " + when {
                before <= 0 || during <= 0 -> "? keine Bildrate messbar ($before → $during)"
                during > before * 1.25f -> "✓ $before → $during FPS"
                else -> "? $before → $during FPS (am Bildschirm nicht schneller – bitte selbst ansehen)"
            })
            // a held fast forward stops by itself; a switched one is switched back
            if (!pkg.startsWith("org.ppsspp")) { press(svc, k, act = Hotkeys.Act.FAST); Thread.sleep(700) }
        } ?: note("Vorspulen: – kein Kürzel")

        // save: a file written; then load: the picture jumps back
        val marker = "/data/local/tmp/hugminn_test_mark"
        combo(svc, pkg, Hotkeys.Act.SAVE)?.takeIf { still() }?.let { k ->
            Root.exec("touch $marker; sleep 1")
            press(svc, k, act = Hotkeys.Act.SAVE); Thread.sleep(2_500)
            val files = written(svc, pkg, marker)
            val states = files.filter { Regex("(?i)state|\\.st\\d|\\.ss\\d|\\.ppst|\\.p2s|\\.dst|\\.cst|\\.sav|quick").containsMatchIn(it.substringAfterLast('/')) && !it.endsWith(".srm") }
            note("Speichern: " + when {
                states.isNotEmpty() -> "✓ ${states.first()}"
                files.isNotEmpty() -> "? neue Dateien, keine sicher ein Spielstand: ${files.take(3).joinToString()}"
                else -> "✗ keine Datei geschrieben (oder in einem Ordner, den Hugminn nicht kennt)"
            })
            if (states.isEmpty()) {
                // where it might have gone: everything written anywhere on the cards in the last 2 minutes
                val recent = Root.execLong("find /storage/emulated/0 /storage/*-* /data/data/$pkg -type f -mmin -2 2>/dev/null | grep -v -i -E '/Android/data/io.github|log|cache|thumb|/DCIM/|Screenshots|\\.tmp' | head -n 10 | tr '\\n' '\\t'", 20_000)
                note("   zuletzt geschriebene Dateien: " + (recent?.replace("\t", " · ")?.ifBlank { "keine" } ?: "?"))
            }
        } ?: note("Speichern: – kein Kürzel")
        combo(svc, pkg, Hotkeys.Act.LOAD)?.takeIf { still() }?.let { k ->
            Thread.sleep(2_000)
            val a = shot(svc)
            press(svc, k, act = Hotkeys.Act.LOAD); Thread.sleep(1_200)
            val b = shot(svc)
            val d = diff(a, b)
            note("Laden: " + if (d < 0) "? kein Bildschirmfoto" else if (d > 2f) "✓ Bild sprang (${"%.1f".format(d)}) – bitte selbst prüfen, ob es der Spielstand war" else "? Bild kaum verändert (${"%.1f".format(d)})")
        } ?: note("Laden: – kein Kürzel")

        // menu: the picture changes a lot or another window is in front; closed again the same way
        combo(svc, pkg, Hotkeys.Act.MENU)?.takeIf { still() }?.let { k ->
            val actBefore = svc.activityOf[pkg]
            val a = shot(svc)
            press(svc, k, act = Hotkeys.Act.MENU); Thread.sleep(1_200)
            val b = shot(svc)
            val d = diff(a, b)
            val other = svc.activityOf[pkg] != actBefore
            note("Menü: " + when {
                other -> "✓ anderer Bildschirm (${svc.activityOf[pkg]?.substringAfterLast('.')})"
                d > 6f -> "✓ Bild stark verändert (${"%.1f".format(d)})"
                d < 0 -> "? kein Bildschirmfoto"
                else -> "? kaum verändert (${"%.1f".format(d)}) – öffnet es sich?"
            })
            press(svc, k, act = Hotkeys.Act.MENU); Thread.sleep(1_000)
            if (svc.activityOf[pkg] != actBefore) { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); Thread.sleep(800) }
        } ?: note("Menü: – kein Kürzel")

        // reset: the picture jumps
        combo(svc, pkg, Hotkeys.Act.RESET)?.takeIf { still() }?.let { k ->
            val a = shot(svc)
            press(svc, k, act = Hotkeys.Act.RESET); Thread.sleep(2_000)
            val b = shot(svc)
            val d = diff(a, b)
            note("Neustart: " + if (d < 0) "? kein Bildschirmfoto" else if (d > 3f) "✓ Bild verändert (${"%.1f".format(d)}) – bitte selbst prüfen" else "? kaum verändert (${"%.1f".format(d)})")
        } ?: note("Neustart: – kein Kürzel")

        listOf(Hotkeys.Act.SLOT, Hotkeys.Act.SLOT_PREV, Hotkeys.Act.REWIND, Hotkeys.Act.SPEED_UP, Hotkeys.Act.SPEED_DOWN).forEach { a ->
            note("$a: " + if (combo(svc, pkg, a) != null) "○ von Hand prüfen" else "– kein Kürzel")
        }

        // close last: the emulator is gone after a while (RetroArch saves first)
        combo(svc, pkg, Hotkeys.Act.EXIT)?.takeIf { still() }?.let { k ->
            press(svc, k, act = Hotkeys.Act.EXIT)
            Thread.sleep(if (RetroArch.isRa(pkg)) 8_500 else 4_500)
            note("Beenden: " + if (!alive(pkg)) "✓ geschlossen" else "✗ läuft noch")
        } ?: note("Beenden: – nicht getestet (Spiel nicht mehr vorne)")

        val ok = synchronized(results) { results.count { "✓" in it } }
        val bad = synchronized(results) { results.count { "✗" in it } }
        note("Ende: $ok ✓ · $bad ✗ – Einzelheiten im Protokoll")
        Notice.show(svc, t("Kürzel-Test fertig: $ok ✓ · $bad ✗ – bitte Protokoll senden", "Shortcut test done: $ok ✓ · $bad ✗ – please send the report"), ms = 6_000)
        running = false
    }
}
