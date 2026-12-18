package io.github.ninte86hl.hugminn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Build
import android.provider.Settings

/**
 * Pocket Duo / Thor: the lower screen follows the top one – brightness (keeping its difference) and volume –
 * however the top one was changed: Hugminn's sliders, Android's own slider, the volume keys, an app.
 * (Michel 17.12.: brightness and volume only moved the top screen.)
 */
object DuoFollow {
    private var observer: ContentObserver? = null
    private var receiver: BroadcastReceiver? = null
    private var dualObserver: ContentObserver? = null
    private val applyDual = Runnable {
        val s = HugminnService.instance ?: return@Runnable
        val v = Device.sys(s, "dual_screen_brightness_level")?.trim()?.toIntOrNull() ?: return@Runnable
        if (v == Device.lastOwnDual) return@Runnable
        Thread {
            val raw = Device.bottomBrightnessNow()
            val top = pctOf(Device.brightness(s))
            Glyphs.note("duo: Retroid stellt unten $v ein · Panel unten roh $raw/${Device.bottomRaw(100)} · oben $top %")
            if (v in 0..100) {
                s.prefs.bottomBrightness = v
                s.prefs.bottomOffset = v - top
                lastSet = s.prefs.bottomBrightness
            }
        }.start()
    }
    private var lastBright = -1
    private var lastVol = -1

    private val applyBright = Runnable { val s = HugminnService.instance ?: return@Runnable; bright(s) }
    /** The top screen set on its own (Y: one slider per screen): the lower one stays put meanwhile. */
    @Volatile private var aloneUntil = 0L
    fun topAlone() { aloneUntil = android.os.SystemClock.uptimeMillis() + 1500 }

    /**
     * The lower screen with the top one, like Retroid's Control Center: the same position (top's setting in %,
     * bottom's panel in %; full is full on both), plus the difference set on the lower slider. Right away.
     */
    fun matchSoon(svc: HugminnService, setting: Int = Device.brightness(svc)) {
        val p = (pctOf(setting) + svc.prefs.bottomOffset).coerceIn(0, 100)
        if (p == svc.prefs.bottomBrightness && p == lastSet) return
        lastSet = p
        svc.prefs.bottomBrightness = p
        Device.setBottomBrightness(p)
    }
    private var lastSet = -1
    fun pctOf(setting: Int): Int { val m = HugminnService.instance?.let { Device.brightMax(it) } ?: 255; return Math.round(setting.coerceIn(0, m) * 100f / m) }

    /**
     * The device's volume keys were pressed: the volume they set counts for both screens alike (global again,
     * Michel 17.12.). Other changes (Retroid's own sliders per screen) are left alone.
     */
    @Volatile private var keyAt = 0L
    fun volumeKey() { keyAt = android.os.SystemClock.uptimeMillis() }

    private val applyVol = Runnable { val s = HugminnService.instance ?: return@Runnable; volume(s) }

    fun start(svc: HugminnService) {
        if (!Device.dualFeatures || observer != null) return
        // start alike once (older differences were counted otherwise)
        if (!svc.getSharedPreferences("hugminn", Context.MODE_PRIVATE).getBoolean("bottomOffsetRetroid", false)) { svc.prefs.bottomOffset = 0; svc.getSharedPreferences("hugminn", Context.MODE_PRIVATE).edit().putBoolean("bottomOffsetRetroid", true).apply() }
        lastBright = Device.brightness(svc)
        lastVol = (svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC)
        observer = object : ContentObserver(svc.ui) {
            override fun onChange(selfChange: Boolean) {
                svc.ui.removeCallbacks(applyBright); svc.ui.postDelayed(applyBright, 30)
            }
        }.also { svc.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, it) }
        // Retroid's own Control Center sets the lower screen here: Hugminn takes it over instead of fighting it
        dualObserver = object : ContentObserver(svc.ui) {
            override fun onChange(selfChange: Boolean) { svc.ui.removeCallbacks(applyDual); svc.ui.postDelayed(applyDual, 300) }
        }.also { svc.contentResolver.registerContentObserver(Settings.System.getUriFor("dual_screen_brightness_level"), false, it) }
        receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (i?.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != AudioManager.STREAM_MUSIC) return
                svc.ui.removeCallbacks(applyVol); svc.ui.postDelayed(applyVol, 250)
            }
        }.also {
            val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(it, f, Context.RECEIVER_EXPORTED) else svc.registerReceiver(it, f)
        }
        Glyphs.note("duo: unterer Bildschirm folgt Helligkeit und Lautstärke")
    }

    /**
     * Waking up: the firmware puts the lower screen back to full brightness (Michel 18.12.). Hugminn keeps the
     * lower screen's last value (its own and the one Retroid's slider left on the panel) and sets it again.
     */
    private const val WAKE_KEY = "bottomWakePct"
    fun remember(pct: Int) { HugminnService.instance?.getSharedPreferences("hugminn", Context.MODE_PRIVATE)?.edit()?.putInt(WAKE_KEY, pct)?.apply() }

    fun screenOff(svc: HugminnService) {
        if (!Device.dualFeatures || !(Device.isDuo || Device.isThor)) return
        Thread {
            if (!Root.available()) return@Thread
            // still lit just as the screen goes off: Retroid's own slider may have changed it meanwhile
            if (Device.bottomBrightnessNow() > 0) remember(Device.bottomPct(svc))
        }.start()
    }

    fun screenOn(svc: HugminnService) {
        if (!Device.dualFeatures || !(Device.isDuo || Device.isThor)) return
        val want = svc.getSharedPreferences("hugminn", Context.MODE_PRIVATE).getInt(WAKE_KEY, -1)
        if (want < 0) return
        Thread {
            if (!Root.available()) return@Thread
            val wantRaw = Device.bottomRaw(want)
            val max = Device.bottomRaw(100)
            var fixed = false
            for (delay in listOf(400L, 1100L, 2500L)) {
                try { Thread.sleep(delay) } catch (_: InterruptedException) { return@Thread }
                val now = Device.bottomBrightnessNow()
                // off (0) stays off – the lower screen may be switched off on purpose
                if (now <= 0 || wantRaw < 0) continue
                if (Math.abs(now - wantRaw) > (max / 100).coerceAtLeast(1)) {
                    Glyphs.note("aufwachen: unten $now statt $wantRaw – wieder $want %")
                    Root.exec("echo $wantRaw > /sys/class/backlight/panel1-backlight/brightness")
                    fixed = true
                }
            }
            if (!fixed) Glyphs.note("aufwachen: unten passt ($want %)")
        }.start()
    }

    fun stop(svc: HugminnService) {
        observer?.let { runCatching { svc.contentResolver.unregisterContentObserver(it) } }; observer = null
        receiver?.let { runCatching { svc.unregisterReceiver(it) } }; receiver = null
        dualObserver?.let { runCatching { svc.contentResolver.unregisterContentObserver(it) } }; dualObserver = null
    }

    private fun bright(svc: HugminnService) {
        if (!Root.available()) return
        val top = Device.brightness(svc)
        if (top == lastBright) return
        lastBright = top
        if (android.os.SystemClock.uptimeMillis() < aloneUntil) return
        matchSoon(svc)
    }

    private fun volume(svc: HugminnService) {
        if (!Root.available()) return
        val am = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val idx = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (idx == lastVol) return
        lastVol = idx
        if (android.os.SystemClock.uptimeMillis() - keyAt > 2500) return
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val v = Math.round(idx * 15f / max)
        if (Device.bottomVolume(svc) != v) { Device.setBottomVolume(v); Glyphs.note("duo: Lautstärke unten folgt → $v/15") }
    }
}
