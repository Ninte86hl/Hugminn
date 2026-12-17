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
    private var lastBright = -1
    private var lastVol = -1

    private val applyBright = Runnable { val s = HugminnService.instance ?: return@Runnable; bright(s) }
    private val applyVol = Runnable { val s = HugminnService.instance ?: return@Runnable; volume(s) }

    fun start(svc: HugminnService) {
        if (!Device.dualFeatures || observer != null) return
        lastBright = Device.brightness(svc)
        lastVol = (svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamVolume(AudioManager.STREAM_MUSIC)
        observer = object : ContentObserver(svc.ui) {
            override fun onChange(selfChange: Boolean) {
                svc.ui.removeCallbacks(applyBright); svc.ui.postDelayed(applyBright, 250)
            }
        }.also { svc.contentResolver.registerContentObserver(Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, it) }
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

    fun stop(svc: HugminnService) {
        observer?.let { runCatching { svc.contentResolver.unregisterContentObserver(it) } }; observer = null
        receiver?.let { runCatching { svc.unregisterReceiver(it) } }; receiver = null
    }

    private fun bright(svc: HugminnService) {
        if (!Root.available()) return
        val top = Device.brightness(svc)
        if (top == lastBright) return
        lastBright = top
        val p = (Math.round(top * 100 / 255f) + svc.prefs.bottomOffset).coerceIn(1, 100)
        // Hugminn's own sliders set the lower screen already
        if (p == svc.prefs.bottomBrightness) return
        svc.prefs.bottomBrightness = p
        Device.setBottomBrightness(p)
        Glyphs.note("duo: Helligkeit unten folgt → $p %")
    }

    private fun volume(svc: HugminnService) {
        if (!Root.available()) return
        val am = svc.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val idx = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (idx == lastVol) return
        lastVol = idx
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val v = Math.round(idx * 15f / max)
        if (Device.bottomVolume(svc) != v) { Device.setBottomVolume(v); Glyphs.note("duo: Lautstärke unten folgt → $v/15") }
    }
}
