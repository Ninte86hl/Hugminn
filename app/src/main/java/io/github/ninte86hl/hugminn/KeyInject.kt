package io.github.ninte86hl.hugminn

import android.os.SystemClock
import android.view.InputEvent
import android.view.KeyEvent

/**
 * Started through the root service with app_process (not inside the app): injects one key as if it
 * came from a given controller – device id, source and a repeat count of a held button. `input
 * keyevent` can't do that: its keys come from a virtual keyboard, which emulators with a player map
 * ignore, and never count as held.
 *
 *   app_process … io.github.ninte86hl.hugminn.KeyInject <keycode> <deviceId> <source> <tap|down|up>
 */
object KeyInject {
    // per version: an injector still running from an older Hugminn (with older rules) isn't used
    fun fifo(ctx: android.content.Context): String =
        "/data/local/tmp/hugminn_keys_" + runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode }.getOrDefault(0L)

    @JvmStatic
    fun main(args: Array<String>) {
        // "serve": stays running and reads "<keycode> <device> <source> <mode>" lines from a pipe – a key
        // then takes a few ms instead of the second app_process needs to start
        if (args.firstOrNull() == "serve") { serve(args.getOrNull(1) ?: return); return }
        val code = args.getOrNull(0)?.toIntOrNull() ?: return
        send(code, args.getOrNull(1)?.toIntOrNull() ?: 0, args.getOrNull(2)?.toIntOrNull() ?: 0x501, args.getOrNull(3) ?: "tap", args.getOrNull(4)?.toIntOrNull() ?: -1)
        println("ok")
    }

    private val im by lazy {
        // InputManagerGlobal (Android 14+) or InputManager (before)
        runCatching { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null) }.getOrNull()
            ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
    }
    private val injectMethod by lazy { im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType) }

    /** A key's screen (Android's hidden KeyEvent.setDisplayId): it goes to the focused window there, not the screen with the focus. */
    private val setDisplay by lazy { runCatching { KeyEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }.getOrNull() }

    private fun send(code: Int, device: Int, source: Int, mode0: String, display: Int = -1) {
        // "tap0"/"down0": a fresh press (repeat 0) – Flycast ignores a key that looks held
        val rep = if (mode0.endsWith("0")) 0 else 10
        val mode = mode0.removeSuffix("0")
        val t0 = SystemClock.uptimeMillis()
        fun key(action: Int, repeat: Int) {
            val e = KeyEvent(t0, SystemClock.uptimeMillis(), action, code, repeat, 0, device, 0, 0, source)
            if (display >= 0) runCatching { setDisplay?.invoke(e, display) }
            injectMethod.invoke(im, e, 0)
        }
        // a held button: emulators that want a button held (M64Plus AE's menu, load …) see repeat 10
        if (mode == "tap" || mode == "down") key(KeyEvent.ACTION_DOWN, rep)
        if (mode == "tap") Thread.sleep(60)
        if (mode == "tap" || mode == "up") key(KeyEvent.ACTION_UP, 0)
    }

    // ---- the D-pad while Select is held (it's a hat: no keys Hugminn could see) ----

    /** "hat on <device> <source> <right> <left> <up> <down> <app>" (keys 0 = none) / "hat off". */
    @Volatile private var hatKeys: IntArray? = null
    @Volatile private var hatDev = 0
    @Volatile private var hatSrc = 0
    @Volatile private var hatApp = ""
    @Volatile private var hatMode = "tap0"
    private var hatStarted = false
    private const val LOG = "/data/local/tmp/hugminn_hat.log"

    private fun log(s: String) = runCatching { java.io.File(LOG).appendText("${System.currentTimeMillis()} $s\n") }

    private fun hat(p: List<String>) {
        if (p.getOrNull(1) != "on") { hatKeys = null; return }
        hatDev = p[2].toInt(); hatSrc = p[3].toInt()
        hatKeys = intArrayOf(p[4].toInt(), p[5].toInt(), p[6].toInt(), p[7].toInt())
        hatApp = p.getOrElse(8) { "" }
        hatMode = p.getOrElse(9) { "tap0" }
        if (hatStarted) return
        hatStarted = true
        runCatching { java.io.File(LOG).writeText("") }
        // every input device that has a hat: read its raw events (struct input_event, 24 bytes on 64 bit)
        val devs = runCatching { java.io.File("/proc/bus/input/devices").readText() }.getOrDefault("")
        val handlers = devs.split("\n\n").filter { b -> b.lines().any { it.startsWith("B: ABS=") } }
            .mapNotNull { b -> Regex("event(\\d+)").find(b.lines().firstOrNull { it.startsWith("H: Handlers=") } ?: "")?.value }
        log("hat: Geräte $handlers")
        handlers.forEach { ev -> Thread { readHat("/dev/input/$ev") }.apply { isDaemon = true }.start() }
    }

    private fun readHat(path: String) {
        runCatching {
            java.io.FileInputStream(path).use { inp ->
                val b = ByteArray(24)
                val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                var x = 0; var y = 0
                while (true) {
                    var n = 0
                    while (n < 24) { val r = inp.read(b, n, 24 - n); if (r < 0) return; n += r }
                    val type = bb.getShort(16).toInt(); val code = bb.getShort(18).toInt(); val value = bb.getInt(20)
                    if (type != 3 || (code != 16 && code != 17)) continue
                    val keys = hatKeys
                    // 16 = HAT0X, 17 = HAT0Y; only a new press counts
                    val dir = if (code == 16) { val old = x; x = value; if (value == 0 || value == old) -1 else if (value > 0) 0 else 1 }
                        else { val old = y; y = value; if (value == 0 || value == old) -1 else if (value < 0) 2 else 3 }
                    if (dir < 0 || keys == null) continue
                    val k = keys[dir]
                    if (k > 0) send(k, hatDev, hatSrc, hatMode)
                    log("hat: $path Richtung $dir → Taste $k")
                    if (hatApp.isNotEmpty()) Runtime.getRuntime().exec(arrayOf("am", "broadcast", "-a", "$hatApp.HAT", "-p", hatApp, "--ei", "d", "$dir"))
                }
            }
        }.onFailure { log("hat: $path ✗ $it") }
    }

    private fun serve(fifo: String) {
        java.io.File("$fifo.pid").writeText(android.os.Process.myPid().toString())
        var last = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - last < 30 * 60_000L) {
            // opening blocks until Hugminn writes; a closed writer ends the read, then it opens again
            runCatching {
                java.io.File(fifo).bufferedReader().use { r ->
                    while (true) {
                        val l = r.readLine() ?: break
                        val p = l.trim().split(' ')
                        if (p.firstOrNull() == "hat") { runCatching { hat(p) }; last = SystemClock.uptimeMillis(); continue }
                        val code = p.getOrNull(0)?.toIntOrNull() ?: continue
                        runCatching { send(code, p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrNull(2)?.toIntOrNull() ?: 0x501, p.getOrNull(3) ?: "tap", p.getOrNull(4)?.toIntOrNull() ?: -1) }
                        last = SystemClock.uptimeMillis()
                    }
                }
            }.onFailure { Thread.sleep(500) }
        }
    }
}
