package io.github.ninte86hl.hugminn

import android.view.KeyEvent

/**
 * Home pressed by mistake: the launcher comes up, and a second Home brings back what was there before – as long
 * as nothing else was done in the launcher meanwhile. A pill says so for a few seconds ("⌂ Zurück zu …").
 */
object HomeReturn {
    @Volatile private var target: String? = null

    /** The launcher came to the front; [prev] was in front before it. */
    fun launcherShown(svc: HugminnService, prev: String?) {
        if (prev == null || prev == svc.packageName || Apps.isHome(svc, prev) || Apps.isFrontend(prev)) return
        // closed by Hugminn's own exit shortcut: nothing to go back to
        if (ShortcutFeedback.closing(prev)) { target = null; return }
        target = prev
        val name = GameTitle.titles[prev] ?: Apps.label(svc, prev)
        Glyphs.note("home-zurück: bereit für $prev")
        Notice.show(svc, "⌂  " + t("Zurück zu ", "Back to ") + name.let { if (it.length > 32) it.take(31) + "…" else it }, ms = 5000)
    }

    /** Something else happened (another app in front, a key in the launcher): Home is plain Home again. */
    fun forget() { target = null }

    fun onKey(e: KeyEvent) {
        if (e.action == KeyEvent.ACTION_DOWN && e.keyCode != KeyEvent.KEYCODE_HOME && e.keyCode != KeyEvent.KEYCODE_MOVE_HOME) target = null
    }

    /** Home was pressed: true if it went back to the app instead. */
    fun home(svc: HugminnService): Boolean {
        val pkg = target ?: return false
        target = null
        if (!svc.homeInFront) return false
        val task = runCatching { svc.own.taskOf(pkg) }.getOrDefault(-1)
        val ok = task >= 0 && runCatching { svc.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(task, 0); true }.getOrDefault(false)
        Glyphs.note("home-zurück: $pkg (Task $task) · ${if (ok) "✓" else "✗"}")
        return ok
    }
}
