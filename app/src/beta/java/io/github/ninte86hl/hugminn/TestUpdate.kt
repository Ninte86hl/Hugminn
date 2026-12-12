package io.github.ninte86hl.hugminn

import android.app.Activity
import android.app.AlertDialog
import android.widget.ProgressBar
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL

/**
 * Test builds only: on opening Hugminn (and from System → "Nach Testversion suchen") look for a newer test build by
 * the repository's tags, download it with progress, and install it through root once confirmed – Hugminn restarts.
 */
object TestUpdate {
    private const val REPO = "Ninte86hl/Hugminn"
    @Volatile private var busy = false

    private fun number(name: String) = Regex("test\\.(\\d+)").find(name)?.groupValues?.get(1)?.toIntOrNull()

    fun check(a: Activity, manual: Boolean) {
        if (busy) return
        busy = true
        Thread {
            try {
                val mine = a.packageManager.getPackageInfo(a.packageName, 0).versionName ?: ""
                val myNo = number(mine) ?: 0
                val c = URL("https://api.github.com/repos/$REPO/git/matching-refs/tags/test-v").openConnection() as HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 20_000; c.setRequestProperty("Accept", "application/vnd.github+json")
                val refs = c.inputStream.bufferedReader().use { it.readText() }
                val newest = Regex("\"ref\"\\s*:\\s*\"refs/tags/(test-v[^\"]+)\"").findAll(refs).map { it.groupValues[1] }.maxByOrNull { number(it) ?: 0 }
                val no = newest?.let { number(it) } ?: 0
                Glyphs.note("testversion: installiert test.$myNo, neueste ${newest ?: "–"}")
                a.runOnUiThread {
                    if (newest == null || no <= myNo) {
                        busy = false
                        if (manual) AlertDialog.Builder(a).setTitle("Keine neuere Testversion").setMessage("Installiert ist test.$myNo – das ist die neueste.").setPositiveButton("OK", null).show()
                    } else AlertDialog.Builder(a).setTitle("Neue Testversion test.$no")
                        .setMessage("Installiert ist test.$myNo. Jetzt laden?")
                        .setPositiveButton("Laden") { _, _ -> download(a, newest, no) }
                        .setNegativeButton("Später") { _, _ -> busy = false }
                        .setOnCancelListener { busy = false }
                        .show()
                }
            } catch (t: Throwable) {
                busy = false
                Glyphs.note("testversion: ✗ $t")
                if (manual) a.runOnUiThread { AlertDialog.Builder(a).setTitle("Suche fehlgeschlagen").setMessage("${t.javaClass.simpleName}: ${t.message}").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun download(a: Activity, tag: String, no: Int) {
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true }
        val txt = TextView(a).apply { text = "0 %" }
        val box = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; val p = (24 * resources.displayMetrics.density).toInt(); setPadding(p, p / 2, p, 0); addView(bar); addView(txt) }
        val dlg = AlertDialog.Builder(a).setTitle("Testversion test.$no wird geladen").setView(box).setCancelable(false).show()
        Thread {
            try {
                val name = tag.removePrefix("test-v")
                val apk = java.io.File(a.cacheDir, "test-update.apk")
                // since test.647 the APK is called hugminn.apk (older test builds: hugminn_test_v<version>.apk)
                fun open(file: String) = (URL("https://github.com/$REPO/releases/download/$tag/$file").openConnection() as HttpURLConnection)
                    .apply { connectTimeout = 15_000; readTimeout = 60_000; instanceFollowRedirects = true }
                val c = open("hugminn.apk").takeIf { runCatching { it.responseCode == 200 }.getOrDefault(false) } ?: open("hugminn_test_v$name.apk")
                val total = c.contentLengthLong
                c.inputStream.use { inp -> apk.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024); var n: Int; var got = 0L; var last = -1
                    while (inp.read(buf).also { n = it } > 0) {
                        out.write(buf, 0, n); got += n
                        val pc = if (total > 0) (got * 100 / total).toInt() else -1
                        if (pc != last) { last = pc; a.runOnUiThread { if (pc >= 0) { bar.isIndeterminate = false; bar.progress = pc; txt.text = "$pc %" } else txt.text = "${got / 1024} KB" } }
                    }
                } }
                apk.setReadable(true, false)
                Glyphs.note("testversion: test.$no geladen (${apk.length() / 1024} KB)")
                a.runOnUiThread {
                    dlg.dismiss()
                    AlertDialog.Builder(a).setTitle("Testversion test.$no installieren?")
                        .setMessage("Hugminn wird dabei geschlossen und startet neu.")
                        .setPositiveButton("Installieren") { _, _ -> install(a, apk) }
                        .setNegativeButton("Abbrechen") { _, _ -> busy = false }
                        .setOnCancelListener { busy = false }
                        .show()
                }
            } catch (t: Throwable) {
                busy = false
                Glyphs.note("testversion: ✗ $t")
                a.runOnUiThread { dlg.dismiss(); AlertDialog.Builder(a).setTitle("Laden fehlgeschlagen").setMessage("${t.javaClass.simpleName}: ${t.message}").setPositiveButton("OK", null).show() }
            }
        }.start()
    }

    private fun install(a: Activity, apk: java.io.File) {
        val pkg = a.packageName
        Thread {
            // installed, then Hugminn opened again (the install ends this process)
            val r = Root.execLong("cp '${apk.absolutePath}' /data/local/tmp/hugminn-test.apk && chmod 644 /data/local/tmp/hugminn-test.apk && " +
                "(pm install -r -d /data/local/tmp/hugminn-test.apk; rm -f /data/local/tmp/hugminn-test.apk; sleep 2; monkey -p $pkg -c android.intent.category.LAUNCHER 1) >/dev/null 2>&1 &", 10_000)
            Glyphs.note("testversion: Installation gestartet · ${r?.trim()}")
        }.start()
    }
}
