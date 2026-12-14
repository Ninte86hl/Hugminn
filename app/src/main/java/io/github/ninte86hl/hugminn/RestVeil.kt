package io.github.ninte86hl.hugminn

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Switcher + Control Center on two screens: the half without the buttons rests – where its button hints were
 * ([anchor], hidden meanwhile) it says "Huginn resting · tap or ✚ [arrow]" (L1/R1 stay the Control Center's page keys).
 * Drawn as the window's foreground, so the layout stays as it is.
 */
class RestVeil(ctx: android.content.Context, name: String, arrow: String, private val anchor: android.view.View?, private val host: android.view.View) : Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private val text = "$name · " + t("antippen oder ✚ $arrow", "tap or ✚ $arrow")
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF01F2229.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF; style = Paint.Style.STROKE; strokeWidth = d }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE3E6EC.toInt(); textSize = 14 * d; typeface = Look.font(ctx, Look.pixel(ctx), true)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        // the hints' place: the anchor's box within the window (else the bottom of it)
        var cx = b.exactCenterX(); var cy = b.bottom - 40 * d
        val a = anchor
        if (a != null && a.width > 0 && a.isAttachedToWindow) {
            val pa = IntArray(2); val ph = IntArray(2)
            a.getLocationInWindow(pa); host.getLocationInWindow(ph)
            cx = (pa[0] - ph[0]) + a.width / 2f; cy = (pa[1] - ph[1]) + a.height / 2f
        }
        val w = ink.measureText(text) + 32 * d
        val h = 34 * d
        val r = RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        c.drawRoundRect(r, h / 2, h / 2, pill)
        c.drawRoundRect(r, h / 2, h / 2, edge)
        val fm = ink.fontMetrics
        c.drawText(text, r.left + 16 * d, r.centerY() - (fm.ascent + fm.descent) / 2, ink)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
