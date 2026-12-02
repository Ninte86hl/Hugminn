package io.github.ninte86hl.hugminn

import android.app.Activity

/** The test builds' updater, reached by name (the class TestUpdate is only in test builds). */
class TestUpdateHook(private val inst: Any, private val m: java.lang.reflect.Method) {
    fun check(a: Activity, manual: Boolean) { runCatching { m.invoke(inst, a, manual) } }

    companion object {
        fun find(): TestUpdateHook? = runCatching {
            val c = Class.forName("io.github.ninte86hl.hugminn.TestUpdate")
            TestUpdateHook(c.getField("INSTANCE").get(null)!!, c.getMethod("check", Activity::class.java, Boolean::class.javaPrimitiveType))
        }.getOrNull()
    }
}
