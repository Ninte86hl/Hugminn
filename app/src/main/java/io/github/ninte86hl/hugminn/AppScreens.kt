package io.github.ninte86hl.hugminn

import android.content.Context

/**
 * "Screens per app" (dual-screen devices): whether an app uses one screen or both. With two the
 * companion leaves the other screen alone. DS/3DS emulators use both unless set otherwise; every
 * other app one. Only changes from that are stored (prefs "screens": package → true/false).
 */
object AppScreens {
    /** DS/3DS emulators: they draw on both screens themselves. */
    private val presetPrefixes = listOf("me.magnum.melond", "org.azahar_emu", "org.citra", "io.github.lime3ds", "io.github.borked3ds", "io.github.mandarine3ds", "com.dsemu.drastic", "dev.igawa6.edenduo", "org.thread3d")
    // forks under other package names too (io.github.rfandango.azahar …): by the emulator's name in the package
    private val presetNames = Regex("(?i)melon|azahar|citra|lime3ds|borked3ds|mandarine|drastic|edenduo|thread3d")

    /** Uses both screens unless the user says otherwise (the DS/3DS emulators). */
    fun preset(pkg: String): Boolean = presetPrefixes.any { pkg.startsWith(it) } || presetNames.containsMatchIn(pkg)

    private fun store(ctx: Context) = ctx.getSharedPreferences("screens", Context.MODE_PRIVATE)

    /** Changed by the user (differs from the preset). */
    fun changed(ctx: Context, pkg: String): Boolean = store(ctx).contains(pkg)

    /** true: the app uses both screens. */
    fun two(ctx: Context, pkg: String): Boolean = store(ctx).let { if (it.contains(pkg)) it.getBoolean(pkg, false) else preset(pkg) }

    fun set(ctx: Context, pkg: String, two: Boolean) {
        val e = store(ctx).edit()
        if (two == preset(pkg)) e.remove(pkg) else e.putBoolean(pkg, two)
        e.apply()
        Glyphs.note("bildschirme: $pkg → ${if (two) "zwei" else "einer"}${if (two == preset(pkg)) " (Standard)" else ""}")
        HugminnService.instance?.let { svc -> svc.ui.post { runCatching { CocoonArt.screensChanged(svc, pkg) } } }
    }

    /** Every change back to the presets. */
    fun reset(ctx: Context) {
        store(ctx).edit().clear().apply()
        HugminnService.instance?.let { svc -> svc.ui.post { runCatching { CocoonArt.refresh(svc) } } }
    }
}
