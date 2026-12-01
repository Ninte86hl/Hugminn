package io.github.ninte86hl.hugminn

import android.os.SystemClock
import android.view.KeyEvent

/**
 * Measures (for the report) how long a start and a close take: from pressing A in the launcher, over
 * Cocoon's start log and the emulator's first window, to its game screen; and from the close shortcut to
 * the launcher being back. Only watches – changes nothing.
 */
object StartTiming {
    @Volatile private var pressAt = 0L
    @Volatile private var pressPkg: String? = null

    /** Every key in front of the launcher: A remembered as the possible start. */
    fun key(svc: HugminnService, e: KeyEvent) {
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return
        val fg = svc.foregroundPkg ?: return
        if (Apps.isHome(svc, fg) && (e.keyCode == KeyEvent.KEYCODE_BUTTON_A || e.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == KeyEvent.KEYCODE_ENTER)) {
            pressAt = SystemClock.uptimeMillis(); pressPkg = fg
        }
    }

    /** Cocoon's start log seen ([logAt] = its time stamp, wall clock). */
    fun started(svc: HugminnService, pkg: String, logAt: Long) {
        val t0 = pressAt.takeIf { SystemClock.uptimeMillis() - it < 15_000 } ?: SystemClock.uptimeMillis()
        val logOff = logAt - (System.currentTimeMillis() - (SystemClock.uptimeMillis() - t0))
        val seen = SystemClock.uptimeMillis() - t0
        var front = -1L
        var game = -1L
        fun step() {
            val now = SystemClock.uptimeMillis() - t0
            if (front < 0 && svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) == pkg) front = now
            if (game < 0 && front >= 0 && CocoonSync.inMenu(svc, pkg) == false) game = now
            if ((game >= 0 && now - game > 0) || now > 15_000) {
                Glyphs.note("zeitmessung start: ${if (pressAt == t0) "A gedrückt in $pressPkg 0 ms · " else ""}Cocoon-Startlog ${logOff} ms · erkannt $seen ms · Emulator vorne $front ms · Spielbildschirm $game ms ($pkg)")
                return
            }
            svc.ui.postDelayed({ step() }, 40)
        }
        svc.ui.post { step() }
    }

    /** A close shortcut: until the launcher is in front. */
    fun closing(svc: HugminnService, pkg: String) {
        val t0 = SystemClock.uptimeMillis()
        fun step() {
            val now = SystemClock.uptimeMillis() - t0
            val top = svc.topAppOn(android.view.Display.DEFAULT_DISPLAY)
            if ((top != null && top != pkg) || now > 10_000) {
                Glyphs.note("zeitmessung beenden: Kürzel 0 ms · vorne $top nach $now ms ($pkg)")
                return
            }
            svc.ui.postDelayed({ step() }, 40)
        }
        svc.ui.post { step() }
    }
}
