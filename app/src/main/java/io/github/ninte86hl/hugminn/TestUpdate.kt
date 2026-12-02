package io.github.ninte86hl.hugminn

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL

/**
 * Test builds only: look for a newer test build (by the repository's tags – its release list doesn't show them),
 * download it and install it through root. Never while a game runs: it waits for the launcher.
 */
object TestUpdate {
    private const val REPO = "Ninte86hl/Hugminn"
    @Volatile private var busy = false

    fun start(svc: HugminnService) {
        val r = object : Runnable {
            override fun run() {
                Thread { runCatching { check(svc, svc, manual = false) } }.start()
                svc.ui.postDelayed(this, 60 * 60_000L)
            }
        }
        svc.ui.postDelayed(r, 90_000L)
    }

    fun checkNow(ctx: Context) {
        val svc = HugminnService.instance
        check(ctx, svc, manual = true)
    }

    private fun number(name: String) = Regex("test\\.(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull()

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    private fun check(ctx: Context, svc: HugminnService?, manual: Boolean) {
        if (busy) return
        busy = true
        val note = UploadNotification(ctx)
        try {
            val mine = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: return
            val myNo = number(mine) ?: return
            val refs = get("https://api.github.com/repos/$REPO/git/matching-refs/tags/test-v")
            val tags = Regex("\"ref\"\\s*:\\s*\"refs/tags/(test-v[^\"]+)\"").findAll(refs).map { it.groupValues[1] }.toList()
            val newest = tags.maxByOrNull { number(it) ?: 0 }
            val no = newest?.let { number(it) } ?: 0
            Glyphs.note("testversion: installiert test.$myNo, neueste ${newest ?: "–"}")
            if (newest == null || no <= myNo) { if (manual) note.done("Keine neuere Testversion", "Installiert: test.$myNo"); return }
            val name = newest.removePrefix("test-v")
            note.progress("Testversion test.$no wird geladen …", -1)
            val apk = java.io.File(ctx.cacheDir, "test-update.apk")
            val c = URL("https://github.com/$REPO/releases/download/$newest/hugminn_test_v$name.apk").openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 60_000; c.instanceFollowRedirects = true
            val total = c.contentLengthLong
            c.inputStream.use { inp -> apk.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var n: Int; var got = 0L
                while (inp.read(buf).also { n = it } > 0) { out.write(buf, 0, n); got += n; if (total > 0) note.progress("Testversion test.$no wird geladen …", (got * 100 / total).toInt()) }
            } }
            apk.setReadable(true, false)
            Glyphs.note("testversion: test.$no geladen (${apk.length() / 1024} KB)")
            // never in the middle of a game: wait for the launcher (or anything that isn't a game)
            var waited = 0
            while (svc != null && svc.foregroundPkg?.let { ShortcutFeedback.inGame(svc, it) } == true && waited < 6 * 3600) { Thread.sleep(10_000); waited += 10 }
            note.done("Testversion test.$no wird installiert", "Hugminn startet danach neu")
            Thread.sleep(1_500)
            val r = Root.execLong("cp '${apk.absolutePath}' /data/local/tmp/hugminn-test.apk && chmod 644 /data/local/tmp/hugminn-test.apk && pm install -r -d /data/local/tmp/hugminn-test.apk; rm -f /data/local/tmp/hugminn-test.apk", 120_000)
            Glyphs.note("testversion: Installation · ${r?.trim()}")
            if (r?.contains("Success") != true) note.failed("Testversion nicht installiert", r?.trim()?.take(80) ?: "kein Root?")
        } catch (t: Throwable) {
            Glyphs.note("testversion: ✗ $t")
            if (manual) note.failed("Suche fehlgeschlagen", "${t.javaClass.simpleName}: ${t.message}")
        } finally { busy = false }
    }
}
