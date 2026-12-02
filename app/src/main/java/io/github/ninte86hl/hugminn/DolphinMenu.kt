package io.github.ninte86hl.hugminn

import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Dolphin on Android has no shortcuts for pause, reset and exit – but its side menu has them. Hugminn opens
 * that menu with Dolphin's own menu shortcut (Select + north, written by "Hugminn on") and taps the entry,
 * like a finger would. Only the names of Dolphin's menu entries are used, no code.
 */
object DolphinMenu {
    fun isDolphin(pkg: String) = pkg.startsWith("org.dolphinemu")

    /** Eden (Switch): no shortcuts of its own at all; its left side menu (Back) has pause and exit, its quick settings turbo. */
    fun isEden(pkg: String) = pkg.startsWith("dev.eden")

    private val ids = mapOf(
        Hotkeys.Act.PAUSE to listOf("menu_pause", "menu_unpause", "menu_pause_emulation", "menu_unpause_emulation", "menu_emulation_pause", "menu_emulation_unpause"),
        Hotkeys.Act.RESET to listOf("menu_reset", "menu_reset_emulation"),
        Hotkeys.Act.EXIT to listOf("menu_exit", "menu_quit", "menu_stop", "menu_exit_emulation", "menu_emulation_exit"),
        // Eden: turbo is a switch in its quick settings, reached through this entry
        Hotkeys.Act.FAST to listOf("menu_quick_settings"),
    )
    private val texts = mapOf(
        Hotkeys.Act.PAUSE to listOf("Pause Emulation", "Unpause Emulation", "Emulation pausieren", "Emulation fortsetzen"),
        Hotkeys.Act.RESET to listOf("Reset Emulation", "Emulation zurücksetzen", "Emulation neu starten"),
        Hotkeys.Act.EXIT to listOf("Exit Emulation", "Emulation beenden"),
        Hotkeys.Act.FAST to listOf("Quick Settings", "Schnelleinstellungen"),
    )

    private fun find(svc: HugminnService, pkg: String, a: Hotkeys.Act): AccessibilityNodeInfo? {
        val roots = svc.roots().filter { it.packageName == pkg }
        for (r in roots) {
            for (id in ids.getValue(a)) runCatching { r.findAccessibilityNodeInfosByViewId("$pkg:id/$id") }.getOrNull()
                ?.firstOrNull()?.let { return it }
            for (t in texts.getValue(a)) runCatching { r.findAccessibilityNodeInfosByText(t) }.getOrNull()
                ?.firstOrNull { it.text?.toString()?.trim().equals(t, true) }?.let { return it }
        }
        return null
    }

    /** Any entry of the menu visible: it's open. */
    fun open(svc: HugminnService, pkg: String) = listOf(Hotkeys.Act.PAUSE, Hotkeys.Act.RESET, Hotkeys.Act.EXIT).any { find(svc, pkg, it) != null }

    /** Eden's quick settings sheet on screen. */
    private fun quickOpen(svc: HugminnService, pkg: String) = svc.roots().filter { it.packageName == pkg }
        .any { r -> runCatching { r.findAccessibilityNodeInfosByViewId("$pkg:id/quick_settings_sheet") }.getOrNull()?.isNotEmpty() == true }

    /** Eden's turbo switch in its quick settings (the switch beside the title "Turbo …"). */
    private fun turboSwitch(svc: HugminnService, pkg: String): AccessibilityNodeInfo? {
        for (r in svc.roots().filter { it.packageName == pkg }) {
            val titles = runCatching { r.findAccessibilityNodeInfosByViewId("$pkg:id/switch_title") }.getOrNull() ?: continue
            val t = titles.firstOrNull { it.text?.toString()?.contains("Turbo", true) == true } ?: continue
            val box = t.parent ?: continue
            for (i in 0 until box.childCount) box.getChild(i)?.let { c -> if (c.className?.toString()?.contains("Switch") == true) return c }
        }
        return null
    }

    /** For the report: the menu's entries (id · text) as Dolphin shows them. */
    private fun dump(svc: HugminnService, pkg: String): String {
        val out = ArrayList<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 30 || out.size > 60) return
            val id = n.viewIdResourceName?.substringAfter(":id/")
            if (id != null || !n.text.isNullOrBlank()) out += "${id ?: "-"}·${n.text ?: ""}${if (n.isClickable) "·k" else ""}"
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        svc.roots().filter { it.packageName == pkg }.forEach { walk(it, 0) }
        return out.joinToString(" | ")
    }

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isClickable) c = c.parent
        return (c ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** Select + north into Dolphin: its menu opens (or closes). */
    private fun toggleMenu(svc: HugminnService, e: KeyEvent) {
        val north = if (Glyphs.nintendoLayout()) KeyEvent.KEYCODE_BUTTON_X else KeyEvent.KEYCODE_BUTTON_Y
        val sel = KeyEvent.KEYCODE_BUTTON_SELECT
        M64Layer.inject(svc, sel, e.deviceId, e.source, "down", "dolphin: Menü")
        // held for a moment each (Dolphin looks at the buttons once per frame – a tap can fall between two)
        M64Layer.inject(svc, north, e.deviceId, e.source, "down", "dolphin: Menü")
        M64Layer.inject(svc, north, e.deviceId, e.source, "up", "dolphin: Menü")
        M64Layer.inject(svc, sel, e.deviceId, e.source, "up", "dolphin: Menü")
    }

    /**
     * A still of the game laid over the screen while Hugminn works in the menu, so the menu isn't seen.
     * [then] runs once it's up (or after a short wait if no still could be taken). Returns the remover.
     */
    fun cover(svc: HugminnService, then: () -> Unit): () -> Unit {
        var view: android.view.View? = null
        var started = false
        val go = { if (!started) { started = true; then() } }
        val remove: () -> Unit = { svc.ui.post { view?.let { v -> runCatching { svc.getSystemService(android.view.WindowManager::class.java).removeView(v) } }; view = null }; Unit }
        runCatching {
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.mainExecutor, object : android.accessibilityservice.AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(shot: android.accessibilityservice.AccessibilityService.ScreenshotResult) {
                    val bmp = android.graphics.Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace)
                    shot.hardwareBuffer.close()
                    if (bmp != null && !started) runCatching {
                        val iv = android.widget.ImageView(svc).apply { setImageBitmap(bmp); scaleType = android.widget.ImageView.ScaleType.FIT_XY }
                        val lp = android.view.WindowManager.LayoutParams(
                            android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
                            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                            android.graphics.PixelFormat.OPAQUE,
                        ).apply {
                            fitInsetsTypes = 0
                            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        }
                        svc.getSystemService(android.view.WindowManager::class.java).addView(iv, lp)
                        view = iv
                    }
                    go()
                }
                override fun onFailure(code: Int) { Glyphs.note("dolphin: Standbild nicht möglich ($code)"); go() }
            })
        }.onFailure { go() }
        svc.ui.postDelayed({ go() }, 400)
        return remove
    }

    /** Pause, reset or exit through the menu. [failed] runs (on the main thread) when the entry wasn't found. */
    fun run(svc: HugminnService, pkg: String, a: Hotkeys.Act, e: KeyEvent, still: Boolean, done: () -> Unit, failed: () -> Unit) {
        if (!still) { Thread { work(svc, pkg, a, e, failed) { svc.ui.post(done) } }.start(); return }
        var uncover: () -> Unit = {}
        uncover = cover(svc) { Thread { work(svc, pkg, a, e, failed) { svc.ui.postDelayed({ uncover(); done() }, if (isEden(pkg)) 80 else 250) } }.start() }
    }

    private fun work(svc: HugminnService, pkg: String, a: Hotkeys.Act, e: KeyEvent, failed: () -> Unit, finish: () -> Unit) {
        run {
            // open it, unless it's open already (a toggle would close it)
            // Dolphin opens its menu with Back; its menu shortcut as the second way
            if (!open(svc, pkg)) {
                svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                var t = 0
                while (t < 8 && !open(svc, pkg)) { Thread.sleep(100); t++ }
                Glyphs.note("dolphin: Menü mit Zurück · offen=${open(svc, pkg)}")
                if (!open(svc, pkg) && isDolphin(pkg)) toggleMenu(svc, e)
            }
            var n: AccessibilityNodeInfo? = null
            val until = System.currentTimeMillis() + 2500
            val fast = isEden(pkg)
            while (n == null && System.currentTimeMillis() < until) { Thread.sleep(if (fast) 50 else 120); n = find(svc, pkg, a) }
            if (n == null) {
                Glyphs.note("dolphin: Menüeintrag für $a nicht gefunden · " + dump(svc, pkg).take(1500))
                finish()
                svc.ui.post(failed)
                return@run
            }
            val ok = svc.ui.let { val l = java.util.concurrent.CountDownLatch(1); var r = false; it.post { r = click(n); l.countDown() }; l.await(); r }
            Glyphs.note("dolphin: $a über das Menü · ${n.viewIdResourceName ?: n.text} · klick=$ok")
            Thread.sleep(if (fast) 120 else 450)
            // Eden's turbo: in the quick settings the entry led to – its switch, then both sheets closed
            if (a == Hotkeys.Act.FAST) {
                var sw: AccessibilityNodeInfo? = null
                val u2 = System.currentTimeMillis() + 2000
                while (sw == null && System.currentTimeMillis() < u2) { Thread.sleep(50); sw = turboSwitch(svc, pkg) }
                val ok2 = sw?.let { s -> svc.ui.let { val l = java.util.concurrent.CountDownLatch(1); var r = false; it.post { r = click(s); l.countDown() }; l.await(); r } } ?: false
                Glyphs.note("eden: Turbo-Schalter · klick=$ok2")
                Thread.sleep(80)
                var k = 0
                while (k < 4 && (quickOpen(svc, pkg) || open(svc, pkg))) { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); Thread.sleep(120); k++ }
                finish(); return@run
            }
            if (a == Hotkeys.Act.EXIT) { svc.ui.postDelayed({ svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); finish() }, 900); return@run }
            // the menu still open: close it again
            if (open(svc, pkg)) svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            // until the menu is really gone
            var t = 0
            while (t < 10 && open(svc, pkg)) { Thread.sleep(80); t++ }
            finish()
        }
    }
}
