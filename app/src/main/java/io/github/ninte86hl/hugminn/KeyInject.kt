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
    @JvmStatic
    fun main(args: Array<String>) {
        val code = args.getOrNull(0)?.toIntOrNull() ?: return
        val device = args.getOrNull(1)?.toIntOrNull() ?: 0
        val source = args.getOrNull(2)?.toIntOrNull() ?: 0x501
        val mode = args.getOrNull(3) ?: "tap"
        // InputManagerGlobal (Android 14+) or InputManager (before)
        val im = runCatching { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null) }.getOrNull()
            ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)
        val inject = im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        val t0 = SystemClock.uptimeMillis()
        fun send(action: Int, repeat: Int) {
            val e = KeyEvent(t0, SystemClock.uptimeMillis(), action, code, repeat, 0, device, 0, 0, source)
            inject.invoke(im, e, 0)
        }
        // a held button: emulators that want a button held (M64Plus AE's menu, load …) see repeat 10
        if (mode == "tap" || mode == "down") send(KeyEvent.ACTION_DOWN, 10)
        if (mode == "tap") Thread.sleep(60)
        if (mode == "tap" || mode == "up") send(KeyEvent.ACTION_UP, 0)
        println("ok")
    }
}
