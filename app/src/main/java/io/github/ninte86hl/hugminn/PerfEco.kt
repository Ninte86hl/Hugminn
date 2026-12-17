package io.github.ninte86hl.hugminn

import android.content.Context

/**
 * "Energiesparen": a performance profile below Retroid's Normal (which has none). The firmware stays on Normal;
 * Hugminn caps every CPU cluster at ~55 % and the GPU at ~45 % of their top clock, snapped to a real step of
 * each (the envelope PULSE's Power Saving uses, keiretrogaming/pulse). Android still clocks down below that
 * by itself; the cap only takes the peaks away – less heat, quieter fan, longer battery.
 *
 * The firmware may write its own limits back (a profile change, thermal): a light check every 5 s puts the
 * caps back while the profile is on. Off (another profile, Hugminn stopping) gives everything back; a reboot
 * does that anyway.
 */
object PerfEco {
    const val KEY = "eco"
    private const val CPU_SHARE = 0.55
    private const val GPU_SHARE = 0.45
    private const val KGSL = "/sys/class/kgsl/kgsl-3d0"

    @Volatile var active = false
        private set
    @Volatile private var holder: Thread? = null
    /** One cap/free at a time, and a cap only while still on (a quick switch away mustn't be capped afterwards). */
    private val lock = Any()
    private fun cap(): String? = synchronized(lock) { if (!active) null else Root.execLong(script(true), 8_000) }

    fun wanted(ctx: Context) = ctx.getSharedPreferences("hugminn", Context.MODE_PRIVATE).getBoolean("perfEco", false)
    private fun remember(ctx: Context, on: Boolean) =
        ctx.getSharedPreferences("hugminn", Context.MODE_PRIVATE).edit().putBoolean("perfEco", on).apply()

    /** The shell that caps (or, [on] false, frees) every cluster and the GPU. */
    private fun script(on: Boolean): String = if (on) """
        for p in /sys/devices/system/cpu/cpufreq/policy*; do
          max=${'$'}(cat ${'$'}p/cpuinfo_max_freq 2>/dev/null) || continue
          want=${'$'}((max * ${(CPU_SHARE * 100).toInt()} / 100)); best=
          for f in ${'$'}(cat ${'$'}p/scaling_available_frequencies 2>/dev/null); do [ ${'$'}f -le ${'$'}want ] && { [ -z "${'$'}best" ] || [ ${'$'}f -gt ${'$'}best ]; } && best=${'$'}f; done
          [ -z "${'$'}best" ] && best=${'$'}want
          [ "${'$'}(cat ${'$'}p/scaling_max_freq)" = "${'$'}best" ] || echo ${'$'}best > ${'$'}p/scaling_max_freq
          echo "${'$'}{p##*/} ${'$'}best"
        done
        n=${'$'}(cat $KGSL/num_pwrlevels 2>/dev/null)
        fl=${'$'}(cat $KGSL/gpu_available_frequencies 2>/dev/null); first=${'$'}{fl%% *}; last=${'$'}{fl##* }
        # (levels count from the top clock: only when the list runs from high to low, as on Adreno)
        if [ -n "${'$'}n" ] && [ -n "${'$'}first" ] && [ "${'$'}first" -gt "${'$'}last" ]; then
          top=${'$'}(cat $KGSL/max_clock_mhz 2>/dev/null); want=${'$'}((top * ${(GPU_SHARE * 100).toInt()} / 100)); lvl=0; i=0
          for f in ${'$'}fl; do mhz=${'$'}((f / 1000000)); [ ${'$'}mhz -gt ${'$'}want ] && lvl=${'$'}((i + 1)); i=${'$'}((i + 1)); done
          [ ${'$'}lvl -ge ${'$'}n ] && lvl=${'$'}((n - 1))
          [ "${'$'}(cat $KGSL/max_pwrlevel)" = "${'$'}lvl" ] || echo ${'$'}lvl > $KGSL/max_pwrlevel
          echo "gpu ${'$'}lvl/${'$'}n"
        fi
    """.trimIndent() else """
        for p in /sys/devices/system/cpu/cpufreq/policy*; do cat ${'$'}p/cpuinfo_max_freq > ${'$'}p/scaling_max_freq 2>/dev/null; done
        [ -f $KGSL/max_pwrlevel ] && echo 0 > $KGSL/max_pwrlevel
        echo frei
    """.trimIndent()

    /** On: Retroid's Normal underneath, the caps on top, held. */
    fun on(ctx: Context) {
        val app = ctx.applicationContext
        remember(app, true)
        active = true
        Thread {
            runCatching {
                // Normal underneath – the fan kept as it is (the firmware switches it to Smart with every profile)
                if (Device.sys(app, Device.perfKey) != "0") { Device.applyPerf("0") {}; Thread.sleep(300) }
                if (!active) return@runCatching
                val out = cap()?.trim()?.lines()?.joinToString(" · ")
                Glyphs.note("leistung: Energiesparen an · $out")
                HugminnService.instance?.let { s -> s.ui.post { runCatching { s.controlCenter.refreshFromOutside() } } }
            }
            hold(app)
        }.start()
    }

    /** Off: the limits go back to the chips' own (before another profile is set). */
    fun off(ctx: Context, forget: Boolean = true) {
        if (forget) remember(ctx.applicationContext, false)
        if (!active) return
        active = false
        holder?.interrupt(); holder = null
        synchronized(lock) { runCatching { Root.execLong(script(false), 8_000) } }
        Glyphs.note("leistung: Energiesparen aus – Takte wieder frei")
    }

    private fun hold(app: Context) {
        holder?.interrupt()
        holder = Thread {
            try {
                while (active) {
                    Thread.sleep(5_000)
                    if (!active) break
                    // Retroid's profile back on Normal, the caps back on (quiet when nothing moved)
                    if (!active) break
                    if (Device.sys(app, Device.perfKey) != "0") Device.applyPerf("0") {}
                    cap()
                }
            } catch (_: InterruptedException) {}
        }.apply { isDaemon = true; name = "hugminn-eco"; start() }
    }

    /** Hugminn starting: the profile chosen last time again. */
    fun resume(ctx: Context) { if (wanted(ctx) && Root.available()) on(ctx) }
}
