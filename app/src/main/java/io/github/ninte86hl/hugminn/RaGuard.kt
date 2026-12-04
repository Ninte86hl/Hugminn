package io.github.ninte86hl.hugminn

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The "Aufpasser": a small root helper that Android asks before every app start (its activity controller).
 * Test stage 1: it only watches and writes the starts to its log – it always says yes, nothing is blocked.
 *
 * Runs in its own process: `app_process` with Hugminn's APK as class path, started by [start].
 * If it dies, Android drops it by itself and every start goes on as normal.
 */
object RaGuard {
    const val LOG = "/data/local/tmp/hugminn-aufpasser.log"
    private const val DESCRIPTOR = "android.app.IActivityController"

    /** Started from Hugminn: (re)starts the helper as root. */
    fun start(ctx: Context) {
        val apk = ctx.applicationInfo.sourceDir
        Thread {
            // wait for Hugminn's own root helper (the firmware service only takes short commands)
            repeat(30) { if (!RootHelper.ready()) Thread.sleep(500) }
            // as a script file: the firmware service only takes short commands
            val sh = Root.script("aufpasser", START.replace("@PKG@", ctx.packageName))
            val r = sh?.let { Root.execLong(it, 8_000) ?: Root.exec(it, 8_000) }
            Glyphs.note("aufpasser: gestartet → ${r?.trim()?.replace("\n", " | ") ?: "keine Antwort"}")
        }.start()
    }

    private val START = """
L=$LOG
pkill -f 'hugminn[.]RaGuard'; sleep 0.3
touch ${'$'}L; chmod 666 ${'$'}L
APK=${'$'}(pm path @PKG@ | head -n 1 | cut -d: -f2)
CLASSPATH="${'$'}APK" setsid app_process /system/bin io.github.ninte86hl.hugminn.RaGuard </dev/null >/dev/null 2>>${'$'}L &
sleep 1.5
echo "apk=${'$'}APK läuft=${'$'}(pgrep -f 'hugminn[.]RaGuard' | tr '\n' ' ') log=${'$'}(tail -n 2 ${'$'}L | tr '\n' ' ')"
""".trimIndent() + "\n"

    fun stop() { Thread { Root.exec("pkill -f 'hugminn[.]RaGuard'", 3_000) }.start() }

    /** Last lines of the helper's log, for the feedback report. */
    fun tail(): String = Root.exec("tail -n 40 $LOG 2>/dev/null", 3_000) ?: "(kein Log)"

    private fun log(s: String) = runCatching {
        val f = File(LOG)
        if (f.length() > 200_000) f.writeText("")
        f.appendText(SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date()) + " " + s + "\n")
    }

    /** The controller itself, answering Android's calls by hand (same layout as Android's own interface). */
    private class Controller : Binder() {
        init { attachInterface(null, DESCRIPTOR) }

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) { reply?.writeString(DESCRIPTOR); return true }
            return try {
                data.enforceInterface(DESCRIPTOR)
                when (code) {
                    1 -> { // activityStarting(Intent, String pkg): true = may start
                        val intent = if (data.readInt() != 0) Intent.CREATOR.createFromParcel(data) else null
                        val pkg = data.readString()
                        intent?.setExtrasClassLoader(RaGuard::class.java.classLoader)
                        val full = if (pkg?.contains("retroarch") == true || pkg?.contains("cocoon") == true) {
                            val ex = runCatching { intent?.extras?.let { b -> b.keySet().joinToString { k -> "$k=${b.get(k)}" } } }
                                .getOrElse { "(nicht lesbar: $it)" }
                            " · data=${intent?.dataString} · flags=0x${Integer.toHexString(intent?.flags ?: 0)} · extras: $ex"
                        } else ""
                        log("start → $pkg · ${intent?.component?.className ?: intent?.action}$full")
                        reply?.writeNoException(); reply?.writeInt(1)
                    }
                    2 -> { data.readString(); reply?.writeNoException(); reply?.writeInt(1) }   // activityResuming
                    3 -> { reply?.writeNoException(); reply?.writeInt(1) }                       // appCrashed: normal handling
                    4 -> { reply?.writeNoException(); reply?.writeInt(0) }                       // appEarlyNotResponding
                    5 -> { reply?.writeNoException(); reply?.writeInt(0) }                       // appNotResponding: normal dialog
                    6 -> { reply?.writeNoException(); reply?.writeInt(-1) }                      // systemNotResponding: normal handling
                    else -> return super.onTransact(code, data, reply, flags)
                }
                true
            } catch (t: Throwable) {
                log("fehler bei $code: $t"); reply?.writeNoException(); reply?.writeInt(if (code in 4..6) (if (code == 6) -1 else 0) else 1); true
            }
        }
    }

    private var keep: Binder? = null

    /** Entry point of the helper process. */
    @JvmStatic
    fun main(args: Array<String>) {
        log("== Aufpasser startet (uid ${android.os.Process.myUid()}, Beobachten – blockiert nichts)")
        try {
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            val sm = Class.forName("android.os.ServiceManager")
            val binder = sm.getMethod("getService", String::class.java).invoke(null, "activity") as IBinder
            val am = Class.forName("android.app.IActivityManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            val ctrlCls = Class.forName("android.app.IActivityController")
            keep = Controller()
            val ctrl = Class.forName("android.app.IActivityController\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, keep)
            am.javaClass.getMethod("setActivityController", ctrlCls, Boolean::class.javaPrimitiveType).invoke(am, ctrl, false)
            log("angemeldet – wartet auf Starts")
            Looper.loop()
        } catch (t: Throwable) {
            log("Anmeldung fehlgeschlagen: ${t.cause ?: t}")
        }
    }
}
