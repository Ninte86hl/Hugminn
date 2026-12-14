package io.github.ninte86hl.hugminn

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/**
 * Switcher + Control Center on two screens: the half without the buttons rests – where its button hints were
 * ([anchor], hidden meanwhile) it says "Huginn resting · tap or ✚ [arrow]" (L1/R1 stay the Control Center's page keys).
 * Drawn as the window's foreground, so the layout stays as it is.
 */
class RestVeil(ctx: android.content.Context, name: String, arrow: String, private val anchor: android.view.View?, private val host: android.view.View) : Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private val text = "$name · " + t("antippen oder ✚ $arrow", "tap or ✚ $arrow")
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette(ctx).onSurface; textSize = 16 * d; typeface = Look.font(ctx, Look.pixel(ctx), true)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        // the hints' place: the anchor's box within the window (else the bottom of it)
        var cx = b.exactCenterX(); var cy = b.bottom - 40 * d
        val a = anchor
        // in the host's own coordinates (the lower screen's window may be scaled to fit)
        if (a != null && a.width > 0 && a.isAttachedToWindow && host is android.view.ViewGroup) runCatching {
            val rect = android.graphics.Rect(0, 0, a.width, a.height)
            (host as android.view.ViewGroup).offsetDescendantRectToMyCoords(a, rect)
            cx = rect.exactCenterX(); cy = rect.exactCenterY()
        }
        // plain words like the hints they stand for – a window scaled down to fit (the lower screen) gets them
        // larger by as much, so they read the same on both screens
        var scale = host.scaleX
        var p = host.parent
        while (p is android.view.View) { scale *= p.scaleX; p = p.parent }
        ink.textSize = 16 * d / scale.coerceIn(0.4f, 1f)
        val w = ink.measureText(text)
        val fm = ink.fontMetrics
        c.drawText(text, cx - w / 2, cy - (fm.ascent + fm.descent) / 2, ink)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
