package io.github.ninte86hl.hugminn

import android.graphics.PixelFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A game started from Cocoon in an emulator that still has another game open (RetroArch and others only
 * bring the open one back and ignore the new start). Hugminn notices it from Cocoon's start log and asks:
 * A quit the previous game (then start the new one again), B keep playing it.
 */
object LaunchGuard {
    private var handled: String? = null
    private var view: View? = null
    private var wm: WindowManager? = null
    @Volatile private var busy = false

    /** The emulator [pkg] came to the front: was it just started by Cocoon while it still had a game open? */
    fun check(svc: HugminnService, pkg: String) {
        if (busy || view != null || !CocoonSync.installed(svc) || !Root.available()) return
        busy = true
        Thread {
            try { look(svc, pkg) } catch (e: Throwable) { Crash.note(svc, e) } finally { busy = false }
        }.start()
    }

    private fun look(svc: HugminnService, pkg: String) {
        val cmd = Root.script("lastlaunch",
            "for f in /storage/*/Cocoon/launch_debug.log /storage/emulated/0/Cocoon/launch_debug.log; do [ -f \"\$f\" ] && grep -E 'Launch: |Game: |Player: ' \"\$f\" | tail -n 3; done; " +
                "echo \"ET \$(ps -o etimes= -p \$(pidof -s \$1) 2>/dev/null)\"\n") ?: return
        val out = Root.execLong("$cmd ${Root.quote(pkg)}", 3_000) ?: return
        val lines = out.lines()
        val launch = lines.lastOrNull { it.contains("Launch: ") } ?: return
        val stamp = launch.substringAfter('[').substringBefore(']')
        val at = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).parse(stamp)?.time }.getOrNull() ?: return
        val ago = System.currentTimeMillis() - at
        if (ago !in 0..10_000 || stamp == handled) return
        val player = lines.lastOrNull { it.contains("Player: ") }?.substringAfter("(", "")?.substringBefore('/') ?: return
        if (player != pkg) return
        handled = stamp
        // the emulator ran already before this start: it only came back with its old game
        val running = lines.lastOrNull { it.startsWith("ET") }?.removePrefix("ET")?.trim()?.toLongOrNull() ?: return
        if (running * 1000 < ago + 3_000) return
        val newGame = lines.lastOrNull { it.contains("Game: ") }?.substringAfter("Game: ")?.substringBefore(" | ")?.trim()
            ?: launch.substringAfter("Launch: ").trim('═', ' ')
        val oldGame = GameTitle.titles[pkg]?.takeIf { !it.equals(newGame, ignoreCase = true) }
        if (oldGame == null && GameTitle.titles[pkg] != null) return
        Glyphs.note("doppelstart: $pkg hatte ${oldGame ?: "?"} offen, Cocoon startet $newGame")
        svc.ui.post { ask(svc, pkg, oldGame, newGame) }
    }

    private fun ask(svc: HugminnService, pkg: String, oldGame: String?, newGame: String) {
        hide()
        val pal = Palette(svc)
        val pixel = Look.pixel(svc)
        val display = svc.lastScreenOf[pkg] ?: android.view.Display.DEFAULT_DISPLAY
        val ctx = Displays.wmFor(svc, display)
        val app = Apps.label(svc, pkg)
        fun label(s: String, sp: Float, c: Int, bold: Boolean = false) = TextView(svc).apply {
            text = s; textSize = sp; setTextColor(c); gravity = Gravity.CENTER
            typeface = Look.font(svc, pixel, bold)
        }
        var quitBtn: View? = null
        var stayBtn: View? = null
        var sel = 0
        fun mark() {
            quitBtn?.foreground = if (sel == 0) rounded(0, 999f, svc.dp(3), pal.onSurface) else null
            stayBtn?.foreground = if (sel == 1) rounded(0, 999f, svc.dp(3), pal.primary) else null
        }
        fun quit() {
            hide()
            val done: (Boolean) -> Unit = { _ ->
                Notice.show(svc, t("„${oldGame ?: app}“ beendet – jetzt „$newGame“ noch einmal starten", "“${oldGame ?: app}” closed – now start “$newGame” once more"))
                Unit
            }
            if (RetroArch.isRa(pkg)) RetroArch.quit(svc, pkg, display = display, then = done)
            else Thread { Root.execLong("am force-stop ${Root.quote(pkg)}", 5_000); svc.ui.post { svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); done(true) } }.start()
        }
        fun button(key: Int, text: String, on: Boolean, act: () -> Unit) = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            val fill = if (on) (svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary) else pal.tile
            background = rounded(fill, 999f, if (on) 0 else svc.dp(1), if (on) 0 else pal.outline)
            setPadding(svc.dp(6), 0, svc.dp(18), 0)
            val chip = Glyphs.chip(svc, svc.prefs, pal, key, 26)
            if (on) addView(FrameLayout(svc).apply { background = rounded(pal.surface, 999f); setPadding(svc.dp(2), svc.dp(2), svc.dp(2), svc.dp(2)); addView(chip) }) else addView(chip)
            addView(label(text, 15f, if (on) onColor(fill) else pal.onSurface, on).apply { setPadding(svc.dp(8), 0, 0, 0) })
            isClickable = true
            setOnClickListener { act() }
        }
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(svc.dp(28), svc.dp(22), svc.dp(28), svc.dp(20))
            background = Look.shape(svc, pixel, pal.surfaceHigh, svc.dp(22).toFloat(), svc.dp(1), pal.outline)
            addView(label(t("Noch ein Spiel offen", "A game is still open"), 20f, pal.onSurface, true))
            addView(label(
                if (oldGame != null) t("„$oldGame“ läuft noch in $app. Beenden, damit „$newGame“ starten kann?", "“$oldGame” is still running in $app. Quit it so “$newGame” can start?")
                else t("In $app ist noch ein Spiel offen. Beenden, damit „$newGame“ starten kann?", "$app still has a game open. Quit it so “$newGame” can start?"),
                14f, pal.onSurfaceVariant).apply { setPadding(0, svc.dp(10), 0, svc.dp(18)); maxWidth = svc.dp(460) })
            val row = LinearLayout(svc).apply { gravity = Gravity.CENTER }
            quitBtn = button(KeyEvent.KEYCODE_BUTTON_A, t("Beenden", "Quit"), true) { quit() }
            stayBtn = button(KeyEvent.KEYCODE_BUTTON_B, t("Weiterspielen", "Keep playing"), false) { hide() }
            row.addView(quitBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(48)).apply { marginEnd = svc.dp(12) })
            row.addView(stayBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(48)))
            addView(row)
        }
        val root = object : FrameLayout(svc) {
            override fun dispatchKeyEvent(e: KeyEvent): Boolean {
                if (e.action != KeyEvent.ACTION_DOWN) return true
                when (e.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { sel = 0; mark() }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { sel = 1; mark() }
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (sel == 0) quit() else hide()
                    KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> hide()
                }
                return true
            }
        }.apply { setBackgroundColor(0xB3000000.toInt()); isClickable = true }
        root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        mark()
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { ctx.addView(root, lp); view = root; wm = ctx; root.requestFocus() }.onFailure { Crash.note(svc, it) }
    }

    fun hide() {
        val v = view ?: return
        view = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }
}
