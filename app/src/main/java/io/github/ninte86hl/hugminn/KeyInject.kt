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
        send(code, args.getOrNull(1)?.toIntOrNull() ?: 0, args.getOrNull(2)?.toIntOrNull() ?: 0x501, args.getOrNull(3) ?: "tap")
        println("ok")
    }

    private val im by lazy {
        // InputManagerGlobal (Android 14+) or InputManager (before)
        runCatching { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null) }.getOrNull()
            ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
    }
    private val injectMethod by lazy { im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType) }

    private fun send(code: Int, device: Int, source: Int, mode0: String) {
        // "tap0"/"down0": a fresh press (repeat 0) – Flycast ignores a key that looks held
        val rep = if (mode0.endsWith("0")) 0 else 10
        val mode = mode0.removeSuffix("0")
        val t0 = SystemClock.uptimeMillis()
        fun key(action: Int, repeat: Int) =
            injectMethod.invoke(im, KeyEvent(t0, SystemClock.uptimeMillis(), action, code, repeat, 0, device, 0, 0, source), 0)
        // a held button: emulators that want a button held (M64Plus AE's menu, load …) see repeat 10
        if (mode == "tap" || mode == "down") key(KeyEvent.ACTION_DOWN, rep)
        if (mode == "tap") Thread.sleep(60)
        if (mode == "tap" || mode == "up") key(KeyEvent.ACTION_UP, 0)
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
                        val code = p.getOrNull(0)?.toIntOrNull() ?: continue
                        runCatching { send(code, p.getOrNull(1)?.toIntOrNull() ?: 0, p.getOrNull(2)?.toIntOrNull() ?: 0x501, p.getOrNull(3) ?: "tap") }
                        last = SystemClock.uptimeMillis()
                    }
                }
            }.onFailure { Thread.sleep(500) }
        }
    }
}
