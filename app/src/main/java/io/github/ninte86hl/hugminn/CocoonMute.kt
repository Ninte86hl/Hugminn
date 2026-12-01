package io.github.ninte86hl.hugminn

/**
 * Cocoon stays silent while Hugminn's own screens lie over it (switcher, companion, game change): its
 * navigation sounds and jingles would only confuse. Android's per-app audio switch (app ops, root);
 * back on as soon as none of them is open any more – and always when Hugminn starts.
 */
object CocoonMute {
    private val owners = HashSet<String>()
    private var muted = false

    fun on(svc: HugminnService, who: String) = svc.ui.post {
        owners += who
        apply(svc)
    }

    fun off(svc: HugminnService, who: String) = svc.ui.post {
        owners -= who
        // a moment later: a screen closing and the next one opening do not switch it off and on
        svc.ui.postDelayed({ apply(svc) }, 400)
    }

    /** Hugminn starts: Cocoon's sound on (in case Hugminn stopped while it was off). */
    fun reset(svc: HugminnService) { owners.clear(); muted = true; apply(svc) }

    private fun apply(svc: HugminnService) {
        val want = owners.isNotEmpty()
        if (want == muted || !CocoonSync.installed(svc) || !Root.available()) return
        muted = want
        Thread { Root.exec("appops set ${CocoonSync.PKG} PLAY_AUDIO ${if (want) "ignore" else "allow"}", 3_000) }.start()
    }
}
