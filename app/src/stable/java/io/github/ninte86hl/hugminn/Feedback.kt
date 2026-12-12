package io.github.ninte86hl.hugminn

import android.content.Context

/**
 * Release build: no feedback upload (the test tools live in src/beta and are not part of a release –
 * a release has no internet permission). Same calls as the test build's Feedback, doing nothing.
 */
object Feedback {
    fun capture(svc: HugminnService, where: String, quick: Boolean = false) {}
    fun sendErrorLogIfPending(ctx: Context) {}
    fun sendLog(ctx: Context, where: String) {}
}
