package io.github.ninte86hl.hugminn

import android.content.Context
import android.content.Intent

/**
 * A monitor or TV on USB-C/HDMI, on every device with video output (not the Pocket Classic): whether one
 * is connected (Android's display list; on Retroid also its own broadcast), its resolution and refresh
 * rate, and choosing another mode. On Retroid also the switches of its own "Connect TV" page.
 */
object ExternalDisplay {
    /** Retroid's own report (broadcast/props). */
    @Volatile private var retroidConnected = false

    /** The Pocket Classic has no video output. */
    val supported get() = !Device.noSticks

    fun connected(ctx: Context) = supported && (retroidConnected || Displays.external(ctx) != null)

    /** The monitor as Android sees it. */
    fun display(ctx: Context): android.view.Display? {
        val id = Displays.external(ctx)?.id ?: return null
        return ctx.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(id)
    }

    /** "1920×1080 · 60 Hz" of the mode in use. */
    fun label(ctx: Context): String? = display(ctx)?.mode?.let { "${it.physicalWidth}×${it.physicalHeight} · ${Math.round(it.refreshRate)} Hz" }

    /** Sizes worth offering: 720p, 1080p, 1440p, 2160p – also the ultrawide ones of the same height. */
    private val heights = setOf(720, 1080, 1440, 2160)
    /** Rates worth offering (50 and 100 Hz for PAL games). */
    private val rates = setOf(50, 60, 75, 90, 100, 120, 144, 165, 240)

    fun sizeName(w: Int, h: Int) = when (h) {
        720 -> "720p"; 1080 -> "1080p"; 1440 -> "1440p (2K)"; 2160 -> "2160p (4K)"; else -> "${h}p"
    } + if (w * 9 > h * 17) " · ${w}×$h" else ""

    /** The common modes the monitor offers (sizes and rates above). */
    fun commonModes(ctx: Context): List<android.view.Display.Mode> = modes(ctx).filter { it.physicalHeight in heights && Math.round(it.refreshRate) in rates }

    /** Whether Android reports adaptive refresh (VRR) for the monitor (Android 16+), else null. */
    fun vrr(ctx: Context): Boolean? = runCatching { display(ctx)?.javaClass?.getMethod("hasArrSupport")?.invoke(display(ctx)) as? Boolean }.getOrNull()

    /** The monitor's modes, biggest first, one per size and rate. */
    fun modes(ctx: Context): List<android.view.Display.Mode> = display(ctx)?.supportedModes.orEmpty()
        .distinctBy { Triple(it.physicalWidth, it.physicalHeight, Math.round(it.refreshRate)) }
        .sortedWith(compareByDescending<android.view.Display.Mode> { it.physicalWidth * it.physicalHeight }.thenByDescending { it.refreshRate })

    // the DP connector forced off and back to detection – like pulling the cable and plugging it in
    private const val REPLUG = """for s in /sys/class/drm/card*-DP-*/status; do
  [ -e "${'$'}s" ] || continue
  echo off > "${'$'}s"; sleep 1.5; echo detect > "${'$'}s"; sleep 1
  echo "${'$'}s: ${'$'}(cat "${'$'}s")"
done
"""

    /** Plugs the monitor in anew, in software (root). Blocking – call off the UI thread. */
    fun replugNow(): String {
        val out = Root.script("ext-replug", REPLUG)?.let { Root.execLong(it, 8_000) }.orEmpty()
        Glyphs.note("monitor neu verbunden · ${out.replace('\n', ' ').take(160)}")
        return out
    }

    fun replug(ctx: Context, then: () -> Unit) = Thread { replugNow(); Thread.sleep(1500); then() }.start()

    /**
     * Sets the mode Android uses for the monitor (root, Android's own display command); null = back to the
     * monitor's preferred one. [then] gets the command's answer.
     */
    fun setMode(ctx: Context, m: android.view.Display.Mode?, then: (String) -> Unit) {
        val id = Displays.external(ctx)?.id ?: return
        Thread {
            val retroid = retroidSettings(ctx)
            fun now() = display(ctx)?.mode
            fun hit(): Boolean = m == null || now()?.let { c -> c.physicalWidth == m.physicalWidth && c.physicalHeight == m.physicalHeight && Math.round(c.refreshRate) == Math.round(m.refreshRate) } == true
            fun note(step: String) = Glyphs.note("monitor $step · ${Displays.external(ctx)?.let { "#${it.id}" } ?: "weg"} · ${label(ctx)} · ${if (hit()) "passt" else "passt nicht"}")
            // 1) Android's own way – the same on every device. On Retroid its own values must not overrule it:
            //    "adaptive" there, so after re-plugging the monitor takes Android's choice
            val android = (if (retroid) "setprop persist.vendor.dp.select 0; " else "") +
                if (m == null) "cmd display clear-user-preferred-display-mode $id"
                else "cmd display set-user-preferred-display-mode ${m.physicalWidth} ${m.physicalHeight} ${m.refreshRate} $id"
            val out = Root.exec("$android 2>&1; echo rc=$?", 5_000).orEmpty()
            Glyphs.note("monitor modus (Android) · $android → ${out.take(80)}")
            if (!retroid || m == null) { Thread.sleep(1500); note("nach Android") }
            // Retroid ignores Android's choice (tested on the Duo: still 60 Hz after re-plugging) – straight to its values
            if (!retroid && !hit()) { replugNow(); Thread.sleep(2000); note("nach Neuverbinden") }
            if (retroid && m == null) { replugNow(); Thread.sleep(2000); note("nach Neuverbinden") }
            // 2) still not there and it is a Retroid: its own values, then plugged in anew once more
            var way = "Android"
            if (!hit() && retroid && m != null) {
                way = "Retroid"
                Root.exec("setprop persist.vendor.dp.hdisplay ${m.physicalWidth}; setprop persist.vendor.dp.vdisplay ${m.physicalHeight}; " +
                    "setprop persist.vendor.dp.fps ${Math.round(m.refreshRate)}; setprop persist.vendor.dp.select 1", 5_000)
                replugNow(); Thread.sleep(2000); note("nach Retroid-Werten")
            }
            Glyphs.note("monitor ergebnis · Weg=$way · ${if (hit()) "ok" else "nicht übernommen"}")
            then(if (hit()) "rc=0 $way" else "nicht übernommen")
        }.start()
    }

    /** Retroid's own settings for video output (1 = on). */
    val switches get() = listOf(
        "no_auto_sleep_when_output_video" to t("Kein Standby", "No auto sleep"),
        "force_landscape_when_output_video" to t("Querformat erzwingen", "Force landscape"),
        "close_screen_when_output_video" to t("Handheld-Bildschirm aus", "Handheld screen off"),
    )

    /** Reads the state once (service start), then follows Retroid's broadcasts. */
    /** Context for the log (set when watching starts). */
    private var hugCtx: Context? = null

    fun watch(svc: HugminnService) {
        hugCtx = svc
        Thread { refresh() }.start()
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.hasExtra("is_connected")) retroidConnected = i.getBooleanExtra("is_connected", false)
                else Thread { refresh() }.start()
            }
        }
        val f = android.content.IntentFilter().apply {
            addAction("com.ro.action.HDMI_OR_DP_STATUS_CHANGED")
            addAction("com.ro.action.DISPLAY_PORT_STATUS_CHANGED")
            addAction("com.ro.action.HDMI_STATUS_CHANGED")
        }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) svc.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else svc.registerReceiver(r, f)
        }
    }

    fun refresh() {
        if (!Root.available()) return
        val out = Root.exec("getprop sys.dp.isconnect; getprop persist.sys.hdmiisconnect") ?: return
        retroidConnected = out.lines().any { it.trim() == "1" || it.trim().equals("true", true) }
    }

    /** For feedback logs: everything the video output depends on (to learn what Retroid writes for each resolution). */
    fun describe(): String {
        if (!Root.available()) return "Externer Bildschirm: kein Root"
        val body = "getprop | grep -iE 'dp|hdmi|videomode|mirror|rds|secondary_off|display' | grep -viE 'bluetooth|adb'\n" +
            "settings list system | grep -iE 'output|dp_|hdmi|extern|resolution'\n" +
            "settings list global | grep -iE 'display|hdmi|dp_'\n" +
            "cmd display get-user-preferred-display-mode 2>&1 | head -n 3\n" +
            "for f in /sys/class/drm/*/modes /sys/class/drm/*/status; do [ -e \"\$f\" ] && echo \"\$f: \$(head -c 300 \$f | tr '\\n' ' ')\"; done\n"
        return "Externer Bildschirm (Retroid meldet verbunden=$retroidConnected, VRR=${hugCtx?.let { vrr(it) }}):\n" +
            (hugCtx?.let { "Handheld Settings: ${retroidActivities(it).joinToString(", ") { a -> a.substringAfterLast('.') }}\n" } ?: "") +
            (Root.script("ext-describe", body)?.let { Root.execLong(it, 8_000) } ?: "-")
    }

    /** Retroid's settings app is installed (it has no launcher entry, so ask the package manager). */
    fun retroidSettings(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo("com.rp.settings", 0); true }.getOrDefault(false)

    /** Retroid's equalizer (Handheld Settings), if this device has it. */
    fun equalizerIntent(ctx: Context): Intent? = Intent("action_equalizer_config").takeIf {
        it.resolveActivity(ctx.packageManager) != null
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Exported screens of Retroid's "Handheld Settings" (com.rp.settings), for the log and to find Connect TV. */
    fun retroidActivities(ctx: Context): List<String> = runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo("com.rp.settings", android.content.pm.PackageManager.GET_ACTIVITIES).activities
            .orEmpty().filter { it.exported }.map { it.name }
    }.getOrDefault(emptyList())

    /** Retroid's Connect TV page in "Handheld Settings" (its own name for it), or the app's first screen. */
    fun settingsIntent(ctx: Context): Intent? {
        if (!retroidSettings(ctx)) return null
        val acts = retroidActivities(ctx)
        val tv = acts.firstOrNull { n -> listOf("tv", "connect", "output", "hdmi", "display").any { n.substringAfterLast('.').contains(it, true) } }
        val target = tv ?: ctx.packageManager.getLaunchIntentForPackage("com.rp.settings")?.component?.className ?: acts.firstOrNull() ?: return null
        return Intent().setClassName("com.rp.settings", target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
