package io.github.ninte86hl.hugminn

/**
 * Started with root through app_process (not inside the app): sets Android's own brightness of one screen.
 * The Duo's lower screen has its own value in Android (display 2), which Hugminn could not reach; it stayed at
 * 1.0, and on waking Android lit the panel with it – full, for a moment, before Hugminn set it back
 * (Michel's log 18.12.: "mBrightnessState=1.0" for display 2). Root may call the hidden API.
 *
 *   app_process … io.github.ninte86hl.hugminn.DisplayBright <displayId> <0..1>
 */
object DisplayBright {
    @JvmStatic
    fun main(args: Array<String>) {
        val id = args.getOrNull(0)?.toIntOrNull() ?: return
        val v = args.getOrNull(1)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: return
        try {
            val g = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)
            g.javaClass.getMethod("setBrightness", Int::class.javaPrimitiveType, Float::class.javaPrimitiveType).invoke(g, id, v)
            val now = runCatching { g.javaClass.getMethod("getBrightness", Int::class.javaPrimitiveType).invoke(g, id) }.getOrNull()
            println("ok $now")
        } catch (t: Throwable) {
            println("fehler ${(t.cause ?: t).javaClass.simpleName}: ${(t.cause ?: t).message}")
        }
    }
}
