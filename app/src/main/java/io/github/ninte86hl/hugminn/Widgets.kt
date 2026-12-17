package io.github.ninte86hl.hugminn

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View

/** Round gauge like on the AYN Thor: arc for the load, value and unit in the middle, label on top. */
class RingView(ctx: Context, private val pal: Palette, private val label: String, private val color: Int, private val pixel: Boolean = false) : View(ctx) {
    private var fraction = 0f
    private var value = "–"
    private var unit = ""
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        this.color = pal.surfaceHighest
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        this.color = color
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        this.color = pal.onSurface
    }

    fun setColor(c: Int) {
        arc.color = c
    }

    fun set(fraction: Float, value: String, unit: String) {
        this.fraction = fraction.coerceIn(0f, 1f)
        this.value = value
        this.unit = unit
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val size = minOf(width, height).toFloat()
        val stroke = size * 0.07f
        track.strokeWidth = stroke
        arc.strokeWidth = stroke
        val cx = width / 2f
        val cy = height / 2f
        val r = size / 2f - stroke
        val box = RectF(cx - r, cy - r, cx + r, cy + r)
        if (pal.dots) {
            // ring of dots
            val n = 30
            val dot = Paint(Paint.ANTI_ALIAS_FLAG)
            val lit = Math.round(fraction * n)
            for (i in 0 until n) {
                val a = Math.toRadians((135.0 + 270.0 * i / (n - 1)))
                dot.color = if (i < lit) arc.color else pal.surfaceHighest
                c.drawCircle(cx + (r * Math.cos(a)).toFloat(), cy + (r * Math.sin(a)).toFloat(), stroke * 0.42f, dot)
            }
        } else if (pixel) {
            // 18 square segments instead of a smooth arc
            track.strokeCap = Paint.Cap.BUTT
            arc.strokeCap = Paint.Cap.BUTT
            val n = 18
            val seg = 270f / n
            val lit = Math.round(fraction * n)
            for (i in 0 until n) c.drawArc(box, 135f + i * seg, seg * 0.62f, false, if (i < lit) arc else track)
        } else {
            c.drawArc(box, 135f, 270f, false, track)
            if (fraction > 0f) c.drawArc(box, 135f, 270f * fraction, false, arc)
        }
        val regular = Look.font(context, pixel, false)
        val bold = Look.font(context, pixel, true)
        text.typeface = regular
        text.color = pal.onSurfaceVariant
        text.textSize = size * 0.12f
        c.drawText(label, cx, cy - size * 0.17f, text)
        text.typeface = bold
        text.color = pal.onSurface
        text.textSize = size * 0.21f
        c.drawText(value, cx, cy + size * 0.08f, text)
        text.typeface = regular
        text.color = pal.onSurfaceVariant
        text.textSize = size * 0.11f
        c.drawText(unit, cx, cy + size * 0.25f, text)
    }
}

/** Thick slider: rounded track, filled part with an icon, label and percent inside. Touch drags it. */
class BigSlider(
    ctx: Context,
    private val pal: Palette,
    private val icon: IconView.Kind,
    private val label: String,
    private val max: Int,
    initial: Int,
    private val pixel: Boolean = false,
    /** Vertical: fills from the bottom (for tall tiles). */
    private val vertical: Boolean = false,
    private val onChange: (Int) -> Unit,
) : View(ctx) {
    var value = initial.coerceIn(0, max)
    /** Few fixed steps (volume 0-15): one segment per step and no percent – the slider itself shows it (Michel 17.12.). */
    private val stepped = max <= 20
        private set
    // Same look as the cards: card colour as track, tile colour as fill
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.tile }
    /** Edge of OLED-black and glass tiles, so the slider body stands apart from the background. */
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ctx.resources.displayMetrics.density * 1.5f
        color = pal.tileEdge
    }
    private fun body(c: Canvas, w: Float, h: Float, r: Float) {
        c.drawRoundRect(0f, 0f, w, h, r, r, track)
        if (pal.tileEdge != 0) {
            val i = edge.strokeWidth / 2
            c.drawRoundRect(i, i, w - i, h - i, r - i, r - i, edge)
        }
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.primary }
    private var onFill = pal.onPrimary
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.surfaceHighest }

    /** Colour of the filled part (the Control Center passes its tile colour) and of icon/text on it. */
    fun setAccent(color: Int, on: Int) {
        fill.color = color
        onFill = on
        invalidate()
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val iconView = IconView(ctx, icon, 22)

    /** Changes the value by [percent] of the full range (controller: 5 % per press). */
    fun step(percent: Int) {
        // Snap to the 5 % grid, then one step further (also when the range has few steps, e.g. volume 0-15).
        val dir = Integer.signum(percent)
        if (dir == 0 || max <= 0) return
        // few steps (volume 0-15): one step of the device per press, like its own buttons and Retroid's slider
        if (max <= 20) { setValue(value + dir); return }
        val cur = value * 100f / max
        val target = (Math.round(cur / 5f) * 5 + 5 * dir).coerceIn(0, 100)
        var v = Math.round(target * max / 100f)
        if (v == value) v += dir
        setValue(v)
    }

    /** The device's own value as a share, in 5 % steps (brightness lands on them exactly; volume's 15 levels round to the nearest). */
    private val cut = ctx.dp(2).toFloat()
    private val cutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.surface; alpha = 140 }
    private fun strike(col: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; strokeWidth = ctx2.dp(2).toFloat(); strokeCap = Paint.Cap.ROUND }
    private val ctx2 = ctx
    private fun pct5() = Math.round(value * 100f / max.coerceAtLeast(1) / 5f) * 5

    fun setValue(v: Int) {
        val n = v.coerceIn(0, max)
        if (n == value) return
        value = n
        onChange(n)
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) {
            parent?.requestDisallowInterceptTouchEvent(true)
            val f = if (vertical) 1f - e.y / height else e.x / width
            // in 5 % steps, like the buttons
            if (max <= 20) setValue(Math.round(f.coerceIn(0f, 1f) * max))
            else { val pct = Math.round(f.coerceIn(0f, 1f) * 20f) * 5; setValue(Math.round(pct * max / 100f)) }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        if (vertical) {
            drawVertical(c)
            return
        }
        val h = height.toFloat()
        val w = width.toFloat()
        val r = h / 2f
        val fw = (h + (w - h) * value / max.coerceAtLeast(1).toFloat())
        if (pal.dots) {
            body(c, w, h, r)
            // the dots end before the label, so they never run under the text
            text.textSize = h * 0.36f
            text.typeface = Look.font(context, pixel, true)
            val labelW = text.measureText("$label  100 %") + h * 0.45f + h * 0.4f
            val avail = (w - h * 0.3f - labelW).coerceAtLeast(w * 0.3f)
            val n = if (stepped) max else (avail / (h * 0.42f)).toInt().coerceIn(6, 24)
            val step = avail / n
            val lit = Math.round(value.toFloat() / max.coerceAtLeast(1) * n)
            for (i in 0 until n) c.drawCircle(h * 0.3f + i * step + step / 2, h / 2, h * 0.11f, if (i < lit) fill else dim)
            drawLabel(c, w, h, 0f)
            return
        } else if (pixel) {
            Look.shape(context, true, pal.surfaceHigh, 0f).apply { setBounds(0, 0, w.toInt(), h.toInt()) }.draw(c)
            // filled part as square blocks
            // blocks end before the label, so the text never sits on top of them
            text.textSize = h * 0.36f
            text.typeface = Look.font(context, true, true)
            val labelW = text.measureText("$label  100 %") + h * 0.9f
            val avail = (w - labelW - h * 0.1f).coerceAtLeast(w * 0.3f)
            val n = if (stepped) max else (avail / (h * 0.45f)).toInt().coerceIn(6, 20)
            val gap = h * 0.08f
            val bw = avail / n
            val lit = Math.round(value.toFloat() / max.coerceAtLeast(1) * n)
            for (i in 0 until n) {
                val x = h * 0.1f + i * bw
                c.drawRect(x + gap / 2, h * 0.14f, x + bw - gap / 2, h * 0.86f, if (i < lit) fill else dim)
            }
        } else {
            body(c, w, h, r)
            c.drawRoundRect(0f, 0f, fw, h, r, r, fill)
            // one segment per step: thin cuts across the track
            if (stepped) for (i in 1 until max) {
                val x = h + (w - h) * i / max.toFloat()
                c.drawRect(x - cut / 2, h * 0.3f, x + cut / 2, h * 0.7f, cutPaint)
            }
        }
        // icon inside the filled part
        if (pixel) {
            drawLabel(c, w, h, fw)
            return
        }
        val isz = h * 0.5f
        c.save()
        c.translate(h * 0.25f + (h - isz) / 4f, (h - isz) / 2f)
        val scale = isz / context.dp(22)
        c.scale(scale, scale)
        iconView.setColor(onFill)
        iconView.layout(0, 0, context.dp(22), context.dp(22))
        iconView.draw(c)
        if (stepped && value == 0) c.drawLine(0f, context.dp(22).toFloat(), context.dp(22).toFloat(), 0f, strike(onFill))
        c.restore()
        drawLabel(c, w, h, fw)
    }

    private fun drawVertical(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = minOf(w, h) * 0.28f
        val f = value / max.coerceAtLeast(1).toFloat()
        if (pal.dots) {
            body(c, w, h, r)
            // only between the percent (top) and the icon (bottom), so neither touches the dots
            val top = w * 0.32f + minOf(w * 0.24f, context.dp(16).toFloat()) * 0.4f + context.dp(10)
            val bottom = h - context.dp(22) - w * 0.22f - context.dp(8)
            val n = if (stepped) max else ((bottom - top) / (w * 0.16f)).toInt().coerceAtLeast(6)
            val step = (bottom - top) / n
            val lit = Math.round(f * n)
            val cols = 3
            for (i in 0 until n) for (k in 0 until cols) {
                val x = w / 2 + (k - 1) * w * 0.18f
                c.drawCircle(x, bottom - i * step - step / 2, w * 0.05f, if (i < lit) fill else dim)
            }
        } else if (pixel) {
            Look.shape(context, true, pal.surfaceHigh, 0f).apply { setBounds(0, 0, w.toInt(), h.toInt()) }.draw(c)
            // blocks only between the percent (top) and the icon (bottom), so both stay readable
            val top = w * 0.62f
            val bottom = h - context.dp(22) - w * 0.4f
            val n = if (stepped) max else ((bottom - top) / (w * 0.2f)).toInt().coerceIn(5, 14)
            val gap = w * 0.06f
            val bh = (bottom - top) / n
            val lit = Math.round(f * n)
            for (i in 0 until n) {
                val y = bottom - (i + 1) * bh
                c.drawRect(w * 0.14f, y + gap / 2, w * 0.86f, y + bh - gap / 2, if (i < lit) fill else dim)
            }
        } else {
            body(c, w, h, r)
            val top = h - (w * 0.6f + (h - w * 0.6f) * f)
            c.save()
            c.clipRect(0f, top, w, h)
            c.drawRoundRect(0f, 0f, w, h, r, r, fill)
            c.restore()
            if (stepped) for (i in 1 until max) {
                val y = h - (w * 0.6f + (h - w * 0.6f) * i / max.toFloat())
                c.drawRect(w * 0.3f, y - cut / 2, w * 0.7f, y + cut / 2, cutPaint)
            }
        }
        // icon at the bottom, percent at the top
        val isz = context.dp(22)
        val on = !pixel && !pal.dots && f > 0.12f
        iconView.setColor(if (on) onFill else pal.onSurface)
        iconView.layout(0, 0, isz, isz)
        c.save()
        c.translate((w - isz) / 2f, h - isz - w * 0.22f)
        iconView.draw(c)
        if (stepped && value == 0) c.drawLine(0f, isz.toFloat(), isz.toFloat(), 0f, strike(if (on) onFill else pal.onSurface))
        c.restore()
        if (stepped) return
        text.textSize = minOf(w * 0.24f, context.dp(16).toFloat())
        text.typeface = Look.font(context, pixel, true)
        text.textAlign = Paint.Align.CENTER
        text.color = if (!pixel && !pal.dots && f > 0.85f) onFill else pal.onSurface
        c.drawText("${pct5()} %", w / 2f, w * 0.32f + text.textSize * 0.4f, text)
    }

    private fun drawLabel(c: Canvas, w: Float, h: Float, fw: Float) {
        // label + percent on the right
        text.textSize = h * 0.36f
        text.typeface = Look.font(context, pixel, true)
        text.textAlign = Paint.Align.RIGHT
        val fm = text.fontMetrics
        val baseline = h / 2f - (fm.ascent + fm.descent) / 2f
        text.color = if (!pixel && !pal.dots && fw > w - h * 0.4f) onFill else pal.onSurface
        c.drawText(if (stepped) label else "$label  ${pct5()} %", w - h * 0.45f, baseline, text)
    }
}

/** Colour for a load between 0 and 1 in the chosen gauge palette. */
object GaugeColors {
    /** Colours for a graph from 0 to [max] (bottom to top), using [fraction] like the gauges do. */
    fun graph(pal: Palette, palette: GaugePalette, max: Float, min: Float = 0f, fraction: (Float) -> Float): IntArray =
        IntArray(9) { i -> of(pal, palette, fraction(min + (max - min) * i / 8f)) }

    /** Frame time: 16.7 ms (60 FPS) is good, 33 ms and more is bad. */
    fun frameTime(ms: Float) = ((ms - 12f) / 30f).coerceIn(0f, 1f)

    private val eval = android.animation.ArgbEvaluator()
    private fun blend(stops: List<Pair<Float, Int>>, f: Float): Int {
        val x = f.coerceIn(0f, 1f)
        for (i in 1 until stops.size) {
            val (p1, c1) = stops[i]
            val (p0, c0) = stops[i - 1]
            if (x <= p1) return eval.evaluate((x - p0) / (p1 - p0), c0, c1) as Int
        }
        return stops.last().second
    }

    fun of(pal: Palette, palette: GaugePalette, fraction: Float): Int = if (pal.dots) {
        // dot matrix (Nothing look): information carries the one accent colour; the numbers stay white
        pal.primary
    } else when (palette) {
        GaugePalette.TRAFFIC -> blend(listOf(0f to 0xFF4CAF50.toInt(), 0.5f to 0xFF8BC34A.toInt(), 0.7f to 0xFFFFC107.toInt(), 0.85f to 0xFFFF9800.toInt(), 1f to 0xFFF44336.toInt()), fraction)
        GaugePalette.COOL_WARM -> blend(listOf(0f to 0xFF42A5F5.toInt(), 0.5f to 0xFF7E57C2.toInt(), 0.8f to 0xFFEC407A.toInt(), 1f to 0xFFEF5350.toInt()), fraction)
        GaugePalette.ACCENT -> pal.primary
        GaugePalette.MONO -> pal.onSurfaceVariant
    }
}

/** Thin bar for a load between 0 and 1 (modern: rounded, pixel: blocks). */
class GaugeBar(ctx: Context, private val pal: Palette, private val pixel: Boolean) : View(ctx) {
    private var fraction = 0f
    /** A plain rounded bar also in the dot style (Nothing's status widgets). */
    var solid = false
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.surfaceHighest }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.primary }

    fun set(f: Float, color: Int) {
        fraction = f.coerceIn(0f, 1f)
        fill.color = color
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (pal.dots && !solid) {
            val n = (w / (h * 1.7f)).toInt().coerceAtLeast(6)
            val step = w / n
            val lit = Math.round(fraction * n)
            for (i in 0 until n) c.drawCircle(i * step + step / 2, h / 2, h / 2, if (i < lit) fill else track)
        } else if (pixel) {
            val n = 12
            val bw = w / n
            val lit = Math.round(fraction * n)
            for (i in 0 until n) c.drawRect(i * bw + 1.5f, 0f, (i + 1) * bw - 1.5f, h, if (i < lit) fill else track)
        } else {
            c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, track)
            if (fraction > 0f) c.drawRoundRect(0f, 0f, h + (w - h) * fraction, h, h / 2, h / 2, fill)
        }
    }
}

/**
 * Dot style, a small information tile as a circle (Nothing look): a ring of dots around the value,
 * lit in the accent up to [fraction]; the title small under the value. Draws itself into the largest
 * circle that fits, so it is never cut off or squeezed whatever the screen's shape.
 */
class DotDial(ctx: Context, private val pal: Palette, private val title: String) : View(ctx) {
    private var fraction = 0f
    private var value = "–"
    private var accent = pal.primary
    private var warn = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Look.font(ctx, false, true) }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; letterSpacing = 0.08f }

    fun set(f: Float, v: String, color: Int, warning: Boolean) {
        fraction = f.coerceIn(0f, 1f); value = v; accent = color; warn = warning
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val size = minOf(width, height).toFloat()
        if (size <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val r = size / 2f
        fill.color = pal.tile
        c.drawCircle(cx, cy, r, fill)
        if (warn) { fill.style = Paint.Style.STROKE; fill.strokeWidth = size * 0.025f; fill.color = pal.primary; c.drawCircle(cx, cy, r - fill.strokeWidth / 2, fill); fill.style = Paint.Style.FILL }
        // 24 dots over three quarters of a circle, open at the bottom
        val n = 24
        val ringR = r * 0.78f
        val dotR = (size * 0.032f).coerceAtLeast(1.5f)
        val lit = Math.round(fraction * n)
        for (i in 0 until n) {
            val a = Math.toRadians(135.0 + 270.0 * i / (n - 1))
            dot.color = if (i < lit) accent else pal.surfaceHighest
            c.drawCircle(cx + ringR * Math.cos(a).toFloat(), cy + ringR * Math.sin(a).toFloat(), dotR, dot)
        }
        // value: as large as fits inside the ring
        big.color = if (warn) pal.primary else pal.onSurface
        big.textSize = size * 0.24f
        val maxW = ringR * 1.35f
        while (big.measureText(value) > maxW && big.textSize > 6f) big.textSize -= 1f
        c.drawText(value, cx, cy + big.textSize * 0.30f, big)
        small.color = pal.onSurfaceVariant
        small.textSize = size * 0.085f
        val t = android.text.TextUtils.ellipsize(title.uppercase(), android.text.TextPaint(small), ringR * 1.2f, android.text.TextUtils.TruncateAt.END).toString()
        c.drawText(t, cx, cy + big.textSize * 0.30f + small.textSize * 1.6f, small)
    }
}

/**
 * Dot style, the battery as a standing capsule: segments lit from the bottom up to its charge, the
 * percentage under them. Fits the cell in either shape (taller than wide, or the other way round).
 */
class DotCapsule(ctx: Context, private val pal: Palette) : View(ctx) {
    private var charge = 0f
    private var value = "–"
    private var accent = pal.primary
    private var warn = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Look.font(ctx, false, true) }

    fun set(level: Float, v: String, color: Int, warning: Boolean) {
        charge = level.coerceIn(0f, 1f); value = v; accent = color; warn = warning
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        // the capsule: up to 92 % of the height, half as wide as tall (narrower cells get a slimmer one)
        val h = height * 0.92f
        val w = minOf(h * 0.55f, width * 0.8f)
        val box = RectF((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f)
        fill.color = pal.tile
        c.drawRoundRect(box, w / 2, w / 2, fill)
        if (warn) { fill.style = Paint.Style.STROKE; fill.strokeWidth = w * 0.04f; fill.color = pal.primary; c.drawRoundRect(box, w / 2, w / 2, fill); fill.style = Paint.Style.FILL }
        txt.color = if (warn) pal.primary else pal.onSurface
        txt.textSize = (w * 0.26f).coerceAtMost(h * 0.12f)
        while (txt.measureText(value) > w * 0.85f && txt.textSize > 6f) txt.textSize -= 1f
        val textTop = box.bottom - w * 0.35f - txt.textSize
        // seven segments between the rounded top and the percentage
        val n = 7
        val top = box.top + w * 0.32f
        val bottom = textTop - w * 0.08f
        val gap = (bottom - top) * 0.06f
        val sh = ((bottom - top) - gap * (n - 1)) / n
        val sw = w * 0.5f
        val lit = Math.round(charge * n)
        for (i in 0 until n) {
            val y = bottom - (i + 1) * sh - i * gap
            seg.color = if (i < lit) accent else pal.surfaceHighest
            c.drawRoundRect(RectF(box.centerX() - sw / 2, y, box.centerX() + sw / 2, y + sh), sh / 2, sh / 2, seg)
        }
        c.drawText(value, box.centerX(), box.bottom - w * 0.35f, txt)
    }
}
