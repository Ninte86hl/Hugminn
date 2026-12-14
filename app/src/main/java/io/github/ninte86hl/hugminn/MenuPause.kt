package io.github.ninte86hl.hugminn

import android.accessibilityservice.AccessibilityService
import android.view.KeyEvent

/**
 * A pause for emulators that have none of their own (their menu is what pauses them): Back opens the menu,
 * a still picture of the game lies over it until the pause ends – then Back closes the menu and the picture goes.
 * Like Dolphin's pause through its side menu. Keys stay away from the hidden menu meanwhile.
 */
object MenuPause {
    fun isFor(pkg: String) = pkg.startsWith("com.github.stenzek.duckstation") || pkg.startsWith("xyz.aethersx2") ||
        pkg.startsWith("xyz.nethersx2") || M64Layer.isArmsx(pkg) || pkg.startsWith("me.magnum.melond")

    @Volatile var pausedPkg: String? = null
        private set
    private var uncover: () -> Unit = {}

    fun toggle(svc: HugminnService, pkg: String) {
        if (pausedPkg == pkg) { resume(svc, back = true); return }
        pausedPkg = pkg
        uncover = DolphinMenu.cover(svc) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            Glyphs.note("pause: $pkg – Menü mit Zurück geöffnet, Standbild darüber")
            // the notice after the picture, so it lies on top of it
            svc.ui.postDelayed({ ShortcutFeedback.act(svc, pkg, Hotkeys.Act.PAUSE) }, 150)
        }
    }

    /** Pause over: the menu closed (unless it's gone already), the picture removed. */
    fun resume(svc: HugminnService, back: Boolean) {
        val pkg = pausedPkg ?: return
        pausedPkg = null
        if (back) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        val u = uncover; uncover = {}
        svc.ui.postDelayed({ u() }, if (back) 250 else 0)
        Glyphs.note("pause: $pkg – weiter${if (back) " (Menü mit Zurück zu)" else ""}")
        if (back) svc.ui.postDelayed({ ShortcutFeedback.act(svc, pkg, Hotkeys.Act.PAUSE) }, 300)
        else ShortcutFeedback.pauseEnded(svc, pkg)
    }

    /** While paused: every key but the pause and closing shortcuts is held back from the hidden menu. */
    fun swallow(e: KeyEvent, pkg: String): Boolean = pausedPkg == pkg && e.keyCode != KeyEvent.KEYCODE_BUTTON_SELECT
}
