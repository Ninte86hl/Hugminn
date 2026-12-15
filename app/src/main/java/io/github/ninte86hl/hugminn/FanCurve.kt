package io.github.ninte86hl.hugminn

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import java.io.File

/**
 * Hugminn's own fan curve for the firmware's "custom" fan mode (fan_mode 6): the vendor fan service
 * then stops regulating, and Hugminn sets the fan's PWM duty itself from the CPU temperature.
 * Safety: never below [MIN], full speed from [HOT] °C, and back to Smart when Hugminn stops.
 */
object FanCurve {
    // 12 % of the fan's full duty: the lowest Retroid's own Smart drives it at (~1800 rpm on the Duo), it still starts
    const val MIN = 12
    /** Range of the temperature limit (from there the fan runs at full speed). */
    const val HOT_MIN = 70
    const val HOT_MAX = 95
    /** The temperature limit chosen in the curve editor. */
    @Volatile var hot = 90
    private const val DUTY = "/sys/class/gpio5_pwm2/duty"
    private const val PERIOD = "/sys/class/gpio5_pwm2/period"
    /**
     * No period node (Pocket Duo …): full speed differs per device. 30 000 is the Duo's (Retroid's own 100 %,
     * measured 15.12.); a higher duty seen on another device raises it for good (learned, kept in the prefs).
     */
    private const val DUO_FULL = 30_000
    @Volatile private var learnedFull = 0
    private val NO_PERIOD: Int get() {
        if (learnedFull <= 0) learnedFull = Device.app?.let { it.getSharedPreferences("hugminn", android.content.Context.MODE_PRIVATE).getInt("fan_full_duty", 0) } ?: 0
        return if (learnedFull > 0) learnedFull else DUO_FULL
    }

    @Volatile var measuring = false
        private set

    /**
     * The fan test (once on first start, or when asked): Retroid's own Custom profile at 100 % – what it writes
     * to the PWM node is this device's full speed. Its settings are put back afterwards. Only where the device
     * has no period node (else that says it) and Hugminn's own curve isn't running.
     */
    fun measure(ctx: android.content.Context, force: Boolean = false, then: ((Int?) -> Unit)? = null) {
        val sp = ctx.getSharedPreferences("hugminn", android.content.Context.MODE_PRIVATE)
        if (measuring || (!force && sp.getBoolean("fan_measured", false))) return
        Thread {
            var result: Int? = null
            runCatching {
                if (!Root.available() || !available()) return@runCatching
                if (Root.exec("cat $PERIOD 2>/dev/null")?.trim()?.toIntOrNull() != null) { sp.edit().putBoolean("fan_measured", true).apply(); return@runCatching }
                if (running) { Glyphs.note("lüfter-test: eigene Kurve läuft – später"); return@runCatching }
                measuring = true
                // nothing of Hugminn's holds the fan meanwhile
                stopAgent(); Thread.sleep(300)
                val mode = Device.sys(ctx, "fan_mode"); val speed = Device.sys(ctx, "fan_speed"); val pct = Device.sys(ctx, "fan_speed_percent")
                fun read() = Root.exec("cat $DUTY 2>/dev/null")?.trim()?.toIntOrNull() ?: 0
                fun level(m: String, spd: String?): Int {
                    Root.exec("settings put system fan_speed ${spd ?: speed ?: 100}; settings put system fan_speed_percent ${spd ?: pct ?: 100}; settings put system fan_mode $m")
                    var last = -1; var same = 0; var v = 0
                    for (i in 0 until 20) { Thread.sleep(250); v = read(); if (v == last) { if (++same >= 3) break } else { same = 0; last = v } }
                    return v
                }
                // Retroid writes its duty only when the mode CHANGES: coming from "Automatisch" (already 6) nothing
                // would happen – so first its Smart for a moment
                if (Device.sys(ctx, "fan_mode") == "6") { Root.exec("settings put system fan_mode 4"); Thread.sleep(1_200) }
                var full = level("6", "100")
                val retroidFull = full
                Thread.sleep(1_500)
                val rpmFull = rpm() ?: -1
                // the node takes more than Retroid's 100 %? 50 000 by hand (mode 6) – a clearly faster fan says so
                var rpm50 = -1
                if (full in 1 until 50_000) {
                    Root.exec("settings put system fan_mode 6; echo 50000 > $DUTY")
                    Thread.sleep(3_000)
                    rpm50 = rpm() ?: -1
                    if (rpmFull > 0 && rpm50 > rpmFull * 1.08) full = 50_000
                }
                val sport = level("5", null)
                Root.exec("settings put system fan_speed ${speed ?: 51}; settings put system fan_speed_percent ${pct ?: 51}; settings put system fan_mode ${mode ?: 4}")
                Glyphs.note("lüfter-test: Retroids 100 % → $retroidFull ($rpmFull U/min) · 50000 von Hand → $rpm50 U/min · volle Drehzahl = $full · Sport → $sport · zurück auf fan_mode=$mode")
                if (full > 0) {
                    learnedFull = full; periodCache = 0
                    sp.edit().putInt("fan_full_duty", full).putBoolean("fan_measured", true).apply()
                    result = full
                }
            }.onFailure { Glyphs.note("lüfter-test: fehlgeschlagen – $it") }
            measuring = false
            then?.invoke(result)
        }.start()
    }

    /** A duty above what counts as full speed: that device's fans go further – remember it. */
    private fun learn(duty: Int) {
        if (duty <= NO_PERIOD) return
        learnedFull = duty; periodCache = 0
        Device.app?.let { it.getSharedPreferences("hugminn", android.content.Context.MODE_PRIVATE).edit().putInt("fan_full_duty", duty).apply() }
        Glyphs.note("lüfter: volle Drehzahl jetzt $duty (höher gesehen)")
    }
    /** Temperatures of the ten curve points (°C): every 5 degrees. */
    val temps = listOf(40, 45, 50, 55, 60, 65, 70, 75, 80, 85)
    /**
     * Hugminn's own default: quiet while the handheld is cool, rising evenly from 50 °C where games
     * start to heat it up, full speed from 90 °C.
     */
    // on the real scale (Duo: 50 000 = 11 500 rpm, Retroid's own 100 % is only 60 %): quiet like Smart when cool,
    // like Leise…Sport while playing, Retroid's maximum from 75 °C, the reserve beyond only when really hot (15.12.)
    val DEFAULT = listOf(12, 15, 20, 25, 30, 38, 45, 55, 70, 85)
    const val DEFAULT_HOT = 90

    /** The points of earlier versions (for taking over an old curve): four, then eight. */
    private val oldTemps = mapOf(4 to listOf(40, 55, 70, 85), 8 to listOf(35, 42, 49, 56, 63, 70, 77, 84))

    /** An old curve as ten points (same shape); null if its size is unknown. */
    fun widen(old: List<Int>): List<Int>? {
        val f = oldTemps[old.size] ?: return null
        return temps.map { t ->
            when {
                t <= f.first() -> old.first()
                t >= f.last() -> old.last()
                else -> { val i = (0 until f.lastIndex).first { t < f[it + 1] }; (old[i] + (old[i + 1] - old[i]) * (t - f[i]) / (f[i + 1] - f[i])) }
            }.let { (Math.round(it / 5f) * 5).coerceIn(MIN, 100) }
        }
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    @Volatile var currentPct = -1
        private set
    @Volatile var currentTemp = 0f
        private set

    @Volatile private var periodCache = 0
    @Volatile private var periodFromNode = false

    /** How fast the fan turns right now, in percent of full speed (whoever drives it), or null. */
    @Volatile private var diagDone = false

    /** Once: what this device offers about its fan, when the speed can't be read (for the log). */
    fun diag(ctx: android.content.Context) {
        if (diagDone) return
        diagDone = true
        Thread {
            fun run(what: String, cmd: String) {
                val out = runCatching { Root.execLong(cmd, 6_000) }.getOrNull()?.trim()?.lines()?.take(40)?.joinToString(" | ")
                Glyphs.note("lüfter: $what → ${out ?: "(nichts)"}")
            }
            Glyphs.note("lüfter: fan_mode=${Device.sys(ctx, "fan_mode")} fan_speed=${Device.sys(ctx, "fan_speed")} fan_speed_percent=${Device.sys(ctx, "fan_speed_percent")} · eigene Kurve=$running")
            run("PWM", "ls -l $DUTY $PERIOD 2>&1; cat $DUTY $PERIOD 2>&1")
            run("hwmon", "for h in /sys/class/hwmon/hwmon*; do echo \"\$h \$(cat \$h/name 2>/dev/null): \$(ls \$h | grep -iE 'fan|pwm|rpm' | tr '\\n' ' ')\"; done")
            run("sys fan", "find /sys -maxdepth 6 -iname '*fan*' 2>/dev/null | grep -v -E 'fanotify|/fsl' | head -40")
            run("props", "getprop | grep -iE 'fan|cool' | head -20")
            run("pwm-Knoten", "cd /sys/class/gpio5_pwm2/ 2>/dev/null && for f in *; do [ -f \"\$f\" ] && echo \"\$f=\$(cat \$f 2>&1 | head -c 60)\"; done")
            run("fan_controller", "cd /sys/devices/platform/soc/soc:fan_controller 2>/dev/null && for f in \$(ls); do [ -f \"\$f\" ] && echo \"\$f=\$(cat \$f 2>&1 | head -c 60)\" || echo \"\$f/\"; done")
            run("max31760", "ls /sys/module/max31760_fan/ /sys/module/max31760_fan/parameters 2>&1 | head -20; ls /sys/bus/i2c/drivers/ 2>/dev/null | grep -i max")
        }.start()
    }

    /** The fan's real turns per minute (the PWM node's "speed", where the device has it – Duo: yes), else null. */
    @Volatile var lastRpm = -1
        private set

    fun rpm(): Int? {
        val v = Root.exec("cat ${DUTY.substringBeforeLast('/')}/speed 2>/dev/null")?.trim()?.toIntOrNull()
        lastRpm = v ?: -1
        return v
    }

    /** For places that can't wait (the small tile): reads in the background, shows the last reading. */
    fun rpmSoon(then: () -> Unit) { Thread { runCatching { rpm() }; then() }.start() }

    fun speedPct(): Int? {
        if (running && currentPct >= 0) return currentPct
        // (the Duo has no period node: Retroid's full speed is 30 000, see NO_PERIOD)
        if (periodCache <= 0) {
            val node = Root.exec("cat $PERIOD 2>/dev/null")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
            periodFromNode = node != null
            periodCache = node ?: NO_PERIOD
        }
        val duty = Root.exec("cat $DUTY 2>/dev/null")?.trim()?.toIntOrNull() ?: return null
        if (!periodFromNode) learn(duty)
        return (duty * 100 / periodCache).coerceIn(0, 100)
    }

    /** Whether this device has the fan's PWM node (Pocket 6, AYN devices). */
    fun available(): Boolean = Root.exec("cat $DUTY 2>/dev/null")?.trim()?.toIntOrNull() != null

    fun percentFor(points: List<Int>, temp: Float, limit: Int = hot): Int {
        if (temp >= limit) return 100
        val t = temps
        val p = if (temp <= t.first()) points.first().toFloat()
        else if (temp >= t.last()) points.last().toFloat()
        else {
            val i = (0 until t.lastIndex).first { temp < t[it + 1] }
            val f = (temp - t[i]) / (t[i + 1] - t[i])
            points[i] + (points[i + 1] - points[i]) * f
        }
        return p.toInt().coerceIn(MIN, 100)
    }

    /** Starts the curve: custom mode on, then a loop that follows the temperature. */
    fun start(ctx: Context) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        thread = Thread {
            try {
                val period = Root.exec("cat $PERIOD 2>/dev/null")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: NO_PERIOD
                hot = Prefs(app).fanHot
                val first = percentFor(Prefs(app).fanCurve, cpuTemp())
                // custom mode and the first duty in one go (the mode switch alone may spin the fan up)
                Root.exec("settings put system fan_mode 6; ${pin(period * first / 100)}")
                startAgent(app)
                var pct = first
                var loops = 0
                var lastSlams: String? = null
                while (running) {
                    val temp = cpuTemp()
                    currentTemp = temp
                    // the curve test holds the fan where it wants it meanwhile
                    if (forced != null) { Thread.sleep(500); continue }
                    val want = percentFor(Prefs(app).fanCurve, temp, Prefs(app).fanHot)
                    // cool (below the first point, 40 °C): the fan may stop – off under 38 °C, back on from 42 °C
                    // (a band, so it doesn't switch on and off around 40); it restarts with a short push
                    val off = offWhenCool(app) && (temp < OFF_BELOW || (pct == 0 && temp < ON_FROM))
                    pct = when {
                        off -> 0
                        pct == 0 -> maxOf(want, KICK)
                        // change gently (max 5 % per step) so the fan doesn't jump audibly; faster when it gets hot
                        want > pct -> minOf(want, pct + if (temp >= 80) 20 else 5)
                        else -> maxOf(want, pct - 3)
                    }
                    currentPct = pct
                    // re-assert the mode too: the firmware's own fan tile could have changed it
                    Root.exec("[ \"\$(settings get system fan_mode)\" = 6 ] || settings put system fan_mode 6; ${pin(period * pct / 100)}")
                    // now and then: how often the firmware tried its own duty (the agent put ours back)
                    if (++loops % 15 == 0) slams()?.let { sl -> if (sl != lastSlams) { lastSlams = sl; Glyphs.note("lüfter: Firmware-Eingriffe zurückgesetzt: $sl (Anzahl, letzter Wert)") } }
                    Thread.sleep(2_000)
                }
            } catch (_: InterruptedException) {
            } catch (t: Throwable) {
                Crash.note(app, t)
            }
        }.apply { isDaemon = true; name = "hugminn-fan"; start() }
    }

    /** Fan off while the device is cool (below the curve's first point): the person's choice in the editor. */
    const val OFF_BELOW = 38f
    const val ON_FROM = 42f
    private const val KICK = 35
    fun offWhenCool(ctx: Context) = ctx.getSharedPreferences("hugminn", Context.MODE_PRIVATE).getBoolean("fan_off_cool", false)
    fun setOffWhenCool(ctx: Context, on: Boolean) = ctx.getSharedPreferences("hugminn", Context.MODE_PRIVATE).edit().putBoolean("fan_off_cool", on).apply()

    /** Set while the curve test runs: the loop leaves the fan alone. */
    @Volatile private var forced: Int? = null
    @Volatile var testing = false
        private set

    /**
     * Curve test: the fan runs each point's speed for a moment, one after the other, so you hear the
     * curve. [step] is told which point (main thread not guaranteed); the fan then goes back to what it did.
     */
    fun test(points: List<Int>, step: (Int) -> Unit, done: () -> Unit) {
        if (testing) return
        testing = true
        Thread {
            try {
                val period = Root.exec("cat $PERIOD 2>/dev/null")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: NO_PERIOD
                val mode = Root.exec("settings get system fan_mode")?.trim()
                points.forEachIndexed { i, p ->
                    if (!testing) return@forEachIndexed
                    forced = p
                    step(i)
                    Root.exec("settings put system fan_mode 6; ${pin(period * p.coerceIn(MIN, 100) / 100)}")
                    Thread.sleep(1_800)
                }
                forced = null
                // back to what ran before: our curve (its loop takes over again) or the firmware's mode
                if (!running && mode != null && mode != "6" && mode != "null") Root.exec("settings put system fan_mode $mode")
            } catch (_: Throwable) {
            } finally {
                forced = null
                testing = false
                done()
            }
        }.apply { isDaemon = true }.start()
    }

    fun stopTest() { testing = false }

    /** Stops the curve; [restoreSmart] hands the fan back to the firmware (Smart). */
    fun stop(restoreSmart: Boolean) {
        if (!running) return
        running = false
        val t = thread
        t?.interrupt()
        thread = null
        currentPct = -1
        // the agent goes once the curve's last write is done (a write still under way would bring the target back)
        Thread { runCatching { t?.join(3_000); stopAgent() } }.start()
        if (restoreSmart) Thread { Root.exec("settings put system fan_mode 4") }.start()
    }

    fun isRunning() = running

    /*
     * The fan agent (after PULSE, keiretrogaming/pulse): the firmware writes its own duty when something changes
     * (a performance profile, game ↔ home), even in manual mode 6 – the fan spins up until the curve's next step.
     * A small root shell loop holds the duty Hugminn wants: every 120 ms it compares the node with the target and
     * puts it back. It ends by itself when the target file goes (curve stopped) or Hugminn's process is gone.
     */
    private const val TARGET = "/data/local/tmp/hugminn-fan.target"
    private const val SLAMS = "/data/local/tmp/hugminn-fan.slams"

    /** Shell: the duty now, and as the agent's target. */
    private fun pin(duty: Int) = "echo $duty > $TARGET; echo $duty > $DUTY"

    private fun startAgent(ctx: Context) {
        runCatching {
            val f = java.io.File(ctx.filesDir, "fanpin.sh")
            f.writeText("""
                D=$DUTY
                T=$TARGET
                S=$SLAMS
                P=${android.os.Process.myPid()}
                [ -f ${'$'}T.pid ] && kill ${'$'}(cat ${'$'}T.pid) 2>/dev/null
                echo ${'$'}${'$'} > ${'$'}T.pid
                echo "0 -" > ${'$'}S; chmod 644 ${'$'}S
                n=0
                while [ -d /proc/${'$'}P ] && [ -f ${'$'}T ]; do
                  w=; read -r w < ${'$'}T
                  if [ -n "${'$'}w" ]; then
                    d=; read -r d < ${'$'}D
                    if [ "${'$'}d" != "${'$'}w" ]; then echo "${'$'}w" > ${'$'}D; n=${'$'}((n + 1)); echo "${'$'}n ${'$'}d" > ${'$'}S; fi
                  fi
                  sleep 0.12
                done
                rm -f ${'$'}T.pid
            """.trimIndent() + "\n")
            f.setReadable(true, false)
            Root.exec("setsid sh ${f.absolutePath} </dev/null >/dev/null 2>&1 &")
            Glyphs.note("lüfter: Halter gestartet (hält die Ansteuerung alle 120 ms)")
        }.onFailure { Glyphs.note("lüfter: Halter ging nicht – $it") }
    }

    /** Ends the agent for sure: no target, and the process itself. */
    private fun stopAgent() = Root.exec("rm -f $TARGET; [ -f $TARGET.pid ] && kill \$(cat $TARGET.pid) 2>/dev/null; rm -f $TARGET.pid")

    /** How often the firmware wrote its own duty while the curve held it (for the log): "count lastValue". */
    fun slams(): String? = Root.exec("cat $SLAMS 2>/dev/null")?.trim()

    /**
     * Shell lines that put the automatic curve's fan back at once (custom mode, its current duty) – for right
     * after something the firmware answers by switching the fan (a performance profile change). Null when the
     * curve doesn't run.
     */
    fun holdLine(): String? {
        if (!running || currentPct < 0) return null
        val period = if (periodCache > 0) periodCache else NO_PERIOD
        return "settings put system fan_mode 6; ${pin(period * currentPct / 100)}"
    }

    private fun cpuTemp(): Float {
        var max = 0f
        File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }?.forEach { z ->
            val type = runCatching { File(z, "type").readText().trim() }.getOrNull() ?: return@forEach
            if (!type.startsWith("cpu-") && !type.startsWith("cpuss-")) return@forEach
            val v = runCatching { File(z, "temp").readText().trim().toFloat() }.getOrNull() ?: return@forEach
            val c = if (v > 1000) v / 1000f else v
            if (c in 1f..150f && c > max) max = c
        }
        return max
    }
}

/** Draws the fan curve (temperature → speed) in the chosen style; the selected point is highlighted. */
class FanCurveView(ctx: Context, private val pal: Palette) : View(ctx) {
    var points: List<Int> = emptyList()
        set(v) { field = v; invalidate() }
    var selected = 0
        set(v) { field = v; invalidate() }
    var liveTemp = 0f
        set(v) { field = v; invalidate() }
    /** Full speed from here (°C); selected when [selected] is past the last point. */
    var limit = FanCurve.hot
        set(v) { field = v; invalidate() }
    /** Touch: a point was dragged to a new speed (index, percent) or the limit moved (index = points.size, °C). */
    var onTouchChange: ((Int, Int) -> Unit)? = null

    private val style = Prefs(ctx).uiStyle
    private val dots = style == UiStyle.DOTS
    private val pixel = style == UiStyle.PIXEL
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.dp(3).toFloat()
        color = pal.primary
        if (dots) { strokeCap = Paint.Cap.ROUND; pathEffect = android.graphics.DashPathEffect(floatArrayOf(0.1f, ctx.dp(7).toFloat()), 0f); strokeWidth = ctx.dp(4).toFloat() }
        if (pixel) isAntiAlias = false
    }
    private val grid = Paint().apply { color = pal.surfaceHighest; strokeWidth = ctx.dp(1).toFloat() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.onSurfaceVariant
        textSize = ctx.resources.displayMetrics.scaledDensity * 11f
        typeface = Look.font(ctx, pixel, false)
        textAlign = Paint.Align.CENTER
    }

    private val tMin = 35f
    private val tMax = 95f

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (points.size != FanCurve.temps.size) return false
        val pad = context.dp(28).toFloat()
        // room on the left for "100 %", on the right for the limit's label
        val padL = context.dp(52).toFloat()
        val padR = context.dp(40).toFloat()
        val w = width - padL - padR
        val h = height - pad * 2
        fun x(t: Float) = padL + (t - tMin) / (tMax - tMin) * w
        if (e.action == android.view.MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            // nearest point, or the limit line
            val xs = FanCurve.temps.map { x(it.toFloat()) } + x(limit.toFloat())
            selected = xs.indices.minByOrNull { Math.abs(xs[it] - e.x) } ?: 0
        }
        if (e.action == android.view.MotionEvent.ACTION_DOWN || e.action == android.view.MotionEvent.ACTION_MOVE) {
            if (selected >= points.size) {
                val t = tMin + (e.x - padL) / w * (tMax - tMin)
                onTouchChange?.invoke(selected, (Math.round(t / 5f) * 5).coerceIn(FanCurve.HOT_MIN, FanCurve.HOT_MAX))
            } else {
                val p = ((pad + h - e.y) / h * 100f).coerceIn(0f, 100f)
                onTouchChange?.invoke(selected, (Math.round(p / 5f) * 5).coerceIn(FanCurve.MIN, 100))
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        if (points.size != FanCurve.temps.size) return
        val pad = context.dp(28).toFloat()
        // room on the left for "100 %", on the right for the limit's label
        val padL = context.dp(52).toFloat()
        val padR = context.dp(40).toFloat()
        val w = width - padL - padR
        val h = height - pad * 2
        fun x(t: Float) = padL + (t - tMin) / (tMax - tMin) * w
        fun y(p: Float) = pad + h - p / 100f * h
        // grid: 0/50/100 % and the temperatures
        for (p in listOf(0, 50, 100)) {
            c.drawLine(padL, y(p.toFloat()), padL + w, y(p.toFloat()), grid)
            text.textAlign = Paint.Align.RIGHT
            c.drawText("$p %", padL - context.dp(6), y(p.toFloat()) + text.textSize / 3, text)
        }
        text.textAlign = Paint.Align.CENTER
        for (t in FanCurve.temps.filterIndexed { i, _ -> i % 2 == 0 }) c.drawText("$t°", x(t.toFloat()), pad + h + text.textSize * 1.5f, text)
        // the limit: full speed from here
        run {
            val lx = x(limit.toFloat())
            val sel = selected >= points.size
            dot.color = if (sel) pal.onSurface else pal.primary
            dot.strokeWidth = context.dp(if (sel) 3 else 2).toFloat()
            c.drawLine(lx, pad, lx, pad + h, dot)
            text.color = if (sel) pal.onSurface else pal.onSurfaceVariant
            text.textAlign = Paint.Align.RIGHT
            c.drawText(t("max ab $limit°", "max from $limit°"), minOf(lx + text.measureText("max ab 95°") / 2, width.toFloat() - 2), pad + h + text.textSize * 1.5f, text)
            text.textAlign = Paint.Align.CENTER
            text.color = pal.onSurfaceVariant
        }
        // the curve (as the fan follows it)
        val path = Path()
        var first = true
        var t = tMin
        while (t <= tMax) {
            val px = x(t)
            val py = y(FanCurve.percentFor(points, t, limit).toFloat())
            if (first) { path.moveTo(px, py); first = false } else path.lineTo(px, py)
            t += 0.5f
        }
        c.drawPath(path, line)
        // the points (beyond the limit they no longer count)
        FanCurve.temps.forEachIndexed { i, temp ->
            if (temp >= limit) return@forEachIndexed
            val px = x(temp.toFloat())
            val py = y(points[i].toFloat().coerceAtLeast(FanCurve.MIN.toFloat()))
            val r = context.dp(if (i == selected) 9 else 6).toFloat()
            dot.color = if (i == selected) pal.onSurface else pal.primary
            if (pixel) c.drawRect(px - r, py - r, px + r, py + r, dot) else c.drawCircle(px, py, r, dot)
            if (i == selected) c.drawText("${points[i]} %", px, py - r - context.dp(6), text.apply { color = pal.onSurface })
            text.color = pal.onSurfaceVariant
        }
        // where the temperature is right now
        if (liveTemp > 0) {
            val px = x(liveTemp.coerceIn(tMin, tMax))
            dot.color = pal.onSurfaceVariant
            c.drawLine(px, pad, px, pad + h, dot.apply { strokeWidth = context.dp(1).toFloat() })
            c.drawText(t("jetzt ${liveTemp.toInt()}°", "now ${liveTemp.toInt()}°"), px, pad - context.dp(8), text)
        }
    }
}
