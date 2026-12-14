package io.github.ninte86hl.hugminn

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * Switcher + Control Center on two screens: the half without the buttons rests – dimmed, with a small pill
 * in its middle: "… resting · tap or ✚ [arrow]" (L1/R1 stay the Control Center's page keys).
 */
class RestVeil(ctx: android.content.Context, name: String, arrow: String) : Drawable() {
    private val d = ctx.resources.displayMetrics.density
    private val text = "$name · " + t("antippen oder ✚ $arrow", "tap or ✚ $arrow")
    private val dim = Paint().apply { color = 0x8C08090C.toInt() }
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF01F2229.toInt() }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF; style = Paint.Style.STROKE; strokeWidth = d }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFE3E6EC.toInt(); textSize = 14 * d; typeface = Look.font(ctx, Look.pixel(ctx), true)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        c.drawRect(b, dim)
        val w = ink.measureText(text) + 32 * d
        val h = 36 * d
        val r = RectF(b.exactCenterX() - w / 2, b.exactCenterY() - h / 2, b.exactCenterX() + w / 2, b.exactCenterY() + h / 2)
        c.drawRoundRect(r, h / 2, h / 2, pill)
        c.drawRoundRect(r, h / 2, h / 2, edge)
        val fm = ink.fontMetrics
        c.drawText(text, r.left + 16 * d, r.centerY() - (fm.ascent + fm.descent) / 2, ink)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
