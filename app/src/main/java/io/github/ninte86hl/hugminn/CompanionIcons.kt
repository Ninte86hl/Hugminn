package io.github.ninte86hl.hugminn

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The companion's buttons as a row of big symbols with a word below (Michel 15.12., like the symbol row of a
 * console's pause menu): round in the Modern and dot-matrix styles, rounded squares in Cocoon, Liquid Glass and
 * Pixel. Only the chosen one is filled with the accent and gets a ring; the others plain on the tile colour.
 */
object CompanionIcons {
    enum class Glyph { INFO, APPS, HOME, PAD, GEAR, MENU, SHOT, LAST, SWITCHER, MOON }

    /** The fifth symbol: what it does ("menu", "shot", "last", "switcher" or "app:<package>"). */
    val extras = listOf("menu", "shot", "last", "switcher", "app")
    fun extraName(ctx: android.content.Context, v: String): String = when {
        v == "shot" -> t("Bildschirmfoto", "Screenshot")
        v == "last" -> t("Letzte App", "Last app")
        v == "switcher" -> t("Switcher", "Switcher")
        v.startsWith("app:") -> v.removePrefix("app:").let { p -> runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p) }
        else -> t("Emulator-Menü", "Emulator menu")
    }
    fun extraGlyph(v: String) = when (v) { "shot" -> Glyph.SHOT; "last" -> Glyph.LAST; "switcher" -> Glyph.SWITCHER; else -> Glyph.MENU }

    fun round(svc: HugminnService) = svc.prefs.uiStyle == UiStyle.MODERN || svc.prefs.uiStyle == UiStyle.DOTS

    class Btn(val view: LinearLayout, val outer: FrameLayout, val disc: FrameLayout, val label: TextView, val glyph: GlyphDrawable?, val tile: Boolean = false)

    /** The other look: a tile like the Control Center's (symbol left, word right), three to a row in two rows. */
    fun tileButton(svc: HugminnService, pal: Palette, glyph: Glyph?, app: Drawable?, text: String, act: () -> Unit): Btn {
        val pixel = Look.pixel(svc)
        val g = glyph?.let { GlyphDrawable(it, pal.onSurface, pal.tile) }
        val icon = FrameLayout(svc).apply {
            addView(ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageDrawable(app ?: g) },
                FrameLayout.LayoutParams(svc.dp(if (app != null) 28 else 24), svc.dp(if (app != null) 28 else 24), Gravity.CENTER))
        }
        val label = TextView(svc).apply {
            this.text = text; maxLines = 2; textSize = 14f
            breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            typeface = Look.font(svc, pixel, true); setTextColor(pal.onSurface)
            fitWords(this, 14f)
        }
        val view = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(12), 0, svc.dp(10), 0)
            addView(icon, LinearLayout.LayoutParams(svc.dp(30), svc.dp(30)))
            addView(label, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = svc.dp(10) })
            isClickable = true
            setOnClickListener { act() }
        }
        return Btn(view, icon, icon, label, g, tile = true).also { mark(svc, pal, it, false) }
    }

    /** A word never broken in two: the text gets smaller until its longest word fits the width. */
    fun fitWords(tv: TextView, maxSp: Float) {
        tv.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ ->
            if (r - l == or - ol) return@addOnLayoutChangeListener
            val t = v as TextView
            val room = (r - l - t.paddingLeft - t.paddingRight).toFloat()
            val words = t.text.split(' ', '-').filter { it.isNotEmpty() }
            if (words.isEmpty() || room <= 0) return@addOnLayoutChangeListener
            val p = android.graphics.Paint(t.paint)
            var sp = maxSp
            fun widest(): Float { p.textSize = sp * t.resources.displayMetrics.scaledDensity; return words.maxOf { p.measureText(it) } }
            while (sp > 8f && widest() > room) sp -= 0.5f
            if (sp != t.textSize / t.resources.displayMetrics.scaledDensity) t.post { t.textSize = sp }
        }
    }

    /** One symbol: [discDp] the disc's size; [app] an app's own icon instead of a drawn symbol. */
    fun button(svc: HugminnService, pal: Palette, glyph: Glyph?, app: Drawable?, text: String, discDp: Int, act: () -> Unit): Btn {
        val pixel = Look.pixel(svc)
        val ringGap = svc.dp(5)
        val disc = svc.dp(discDp)
        val g = glyph?.let { GlyphDrawable(it, pal.onSurface, pal.tile) }
        val discView = FrameLayout(svc).apply {
            addView(ImageView(svc).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                if (app != null) setImageDrawable(app) else setImageDrawable(g)
            }, FrameLayout.LayoutParams((disc * if (app != null) 0.66f else 0.5f).toInt(), (disc * if (app != null) 0.66f else 0.5f).toInt(), Gravity.CENTER))
        }
        val outer = FrameLayout(svc).apply { addView(discView, FrameLayout.LayoutParams(disc, disc, Gravity.CENTER)) }
        val label = TextView(svc).apply {
            // two lines at most, broken between words only: a long word (wide pixel fonts) makes the text smaller instead
            this.text = text; gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; maxLines = 2
            breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE
            hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
            textSize = 13f
            fitWords(this, 13f)
            typeface = Look.font(svc, pixel, false); setTextColor(pal.onSurfaceVariant)
        }
        val view = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(outer, LinearLayout.LayoutParams(disc + 2 * ringGap, disc + 2 * ringGap))
            addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, svc.dp(34)).apply { topMargin = svc.dp(2) })
            isClickable = true
            setOnClickListener { act() }
        }
        return Btn(view, outer, discView, label, g).also { mark(svc, pal, it, false) }
    }

    fun mark(svc: HugminnService, pal: Palette, b: Btn, on: Boolean) {
        val pixel = Look.pixel(svc)
        val acc = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary
        if (b.tile) {
            // like a Control Center tile: switched on = filled with the accent
            b.view.background = Look.shape(svc, pixel, if (on) acc else pal.tile, svc.dp(18).toFloat(), if (on) 0 else svc.dp(1), if (on) 0 else (if (pal.tileEdge != 0) pal.tileEdge else pal.outline))
            b.glyph?.set(if (on) onColor(acc) else pal.onSurface, if (on) acc else pal.tile)
            b.label.setTextColor(if (on) onColor(acc) else pal.onSurface)
            return
        }
        val round = round(svc)
        val d = b.disc.layoutParams?.width?.takeIf { it > 0 } ?: svc.dp(56)
        val o = b.outer.layoutParams?.width?.takeIf { it > 0 } ?: (d + svc.dp(10))
        val r = if (round) d / 2f else d * 0.28f
        val ro = if (round) o / 2f else r + (o - d) / 2f
        b.disc.background = Look.shape(svc, pixel, if (on) acc else pal.tile, r, if (on) 0 else svc.dp(1), if (on) 0 else (if (pal.tileEdge != 0) pal.tileEdge else pal.outline))
        b.outer.foreground = if (on) Look.shape(svc, pixel, 0, ro, svc.dp(3), acc) else null
        b.glyph?.set(if (on) onColor(acc) else pal.onSurface, if (on) acc else pal.tile)
        b.label.setTextColor(if (on) pal.onSurface else pal.onSurfaceVariant)
        b.label.typeface = Look.font(svc, pixel, on)
    }

    /** The symbols, drawn on a 24 × 24 grid. */
    class GlyphDrawable(private val g: Glyph, private var ink: Int, private var hole: Int) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun set(ink: Int, hole: Int) { this.ink = ink; this.hole = hole; invalidateSelf() }

        override fun draw(c: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()) / 24f
            c.save()
            c.translate(b.left + (b.width() - 24 * s) / 2f, b.top + (b.height() - 24 * s) / 2f)
            c.scale(s, s)
            fill.color = ink; line.color = ink; line.strokeWidth = 2.4f
            fun rr(l: Float, t: Float, r: Float, bt: Float, rad: Float, p: Paint = fill) = c.drawRoundRect(RectF(l, t, r, bt), rad, rad, p)
            when (g) {
                Glyph.INFO -> { c.drawCircle(12f, 5.5f, 2.1f, fill); rr(10f, 9.5f, 14f, 20.5f, 1.4f) }
                Glyph.APPS -> { rr(3f, 3f, 10.5f, 10.5f, 2f); rr(13.5f, 3f, 21f, 10.5f, 2f); rr(3f, 13.5f, 10.5f, 21f, 2f); rr(13.5f, 13.5f, 21f, 21f, 2f) }
                Glyph.HOME -> c.drawPath(Path().apply { moveTo(12f, 2.5f); lineTo(22f, 11.5f); lineTo(19f, 11.5f); lineTo(19f, 21f); lineTo(14.5f, 21f); lineTo(14.5f, 15f); lineTo(9.5f, 15f); lineTo(9.5f, 21f); lineTo(5f, 21f); lineTo(5f, 11.5f); lineTo(2f, 11.5f); close() }, fill)
                Glyph.PAD -> {
                    val body = Path().apply {
                        moveTo(7f, 6.5f); lineTo(17f, 6.5f); cubicTo(21f, 6.5f, 23.5f, 10f, 22.6f, 13.8f); lineTo(21.6f, 17.6f)
                        cubicTo(21f, 19.8f, 18.2f, 20.4f, 16.8f, 18.6f); lineTo(15f, 16.2f); lineTo(9f, 16.2f); lineTo(7.2f, 18.6f)
                        cubicTo(5.8f, 20.4f, 3f, 19.8f, 2.4f, 17.6f); lineTo(1.4f, 13.8f); cubicTo(0.5f, 10f, 3f, 6.5f, 7f, 6.5f); close()
                    }
                    val holes = Path().apply {
                        addRoundRect(RectF(6.15f, 9.4f, 7.85f, 13.8f), 0.8f, 0.8f, Path.Direction.CW)
                        addRoundRect(RectF(4.8f, 10.75f, 9.2f, 12.45f), 0.8f, 0.8f, Path.Direction.CW)
                        addCircle(16f, 10.6f, 1.3f, Path.Direction.CW); addCircle(18.3f, 12.9f, 1.3f, Path.Direction.CW)
                    }
                    body.op(holes, Path.Op.DIFFERENCE); c.drawPath(body, fill)
                }
                Glyph.GEAR -> {
                    val p = Path()
                    for (i in 0 until 16) {
                        val a = Math.toRadians(i * 22.5 - 90).toFloat()
                        val r = if (i % 2 == 0) 10.5f else 7.8f
                        val x = 12f + r * kotlin.math.cos(a); val y = 12f + r * kotlin.math.sin(a)
                        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                    }
                    p.close(); p.op(Path().apply { addCircle(12f, 12f, 7.6f, Path.Direction.CW) }, Path.Op.UNION)
                    p.op(Path().apply { addCircle(12f, 12f, 3.3f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
                    c.drawPath(p, fill)
                }
                Glyph.MENU -> { line.strokeWidth = 2.8f; c.drawLine(4f, 6.5f, 20f, 6.5f, line); c.drawLine(4f, 12f, 20f, 12f, line); c.drawLine(4f, 17.5f, 20f, 17.5f, line) }
                Glyph.SHOT -> {
                    val body = Path().apply { addRoundRect(RectF(2.5f, 7f, 21.5f, 20f), 3f, 3f, Path.Direction.CW); addRoundRect(RectF(8f, 4f, 16f, 8f), 1.5f, 1.5f, Path.Direction.CW) }
                    body.op(Path().apply { addCircle(12f, 13.5f, 4.2f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
                    c.drawPath(body, fill); c.drawCircle(12f, 13.5f, 2.2f, fill)
                }
                Glyph.LAST -> {
                    line.strokeWidth = 2.6f
                    c.drawLine(4f, 8f, 19f, 8f, line); c.drawLine(15.5f, 4.5f, 19f, 8f, line); c.drawLine(15.5f, 11.5f, 19f, 8f, line)
                    c.drawLine(20f, 16f, 5f, 16f, line); c.drawLine(8.5f, 12.5f, 5f, 16f, line); c.drawLine(8.5f, 19.5f, 5f, 16f, line)
                }
                Glyph.MOON -> {
                    // a crescent: the full disc with a second one cut out of it a little to the upper right
                    val m = Path().apply { addCircle(12f, 12f, 9f, Path.Direction.CW) }
                    m.op(Path().apply { addCircle(16.2f, 8.2f, 7.6f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
                    c.drawPath(m, fill)
                }
                Glyph.SWITCHER -> {
                    line.strokeWidth = 2f; rr(2.5f, 6f, 13.5f, 18f, 2.5f, line)
                    rr(9.5f, 4f, 21.5f, 20f, 2.5f)
                }
            }
            c.restore()
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
