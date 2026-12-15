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
    enum class Glyph { INFO, APPS, HOME, PAD, GEAR, MENU, SHOT, LAST, SWITCHER, MOON, PLUS, CC, SAVE, LOAD, FAST, REWIND, PAUSE, RESET }

    /**
     * The companion's six places (Michel 15.12.): each empty ("") or holding a symbol – Hugminn's own ("info", "apps",
     * "keys", "set", "dark", "cc", "switcher", "last", "shot"), the emulator's menu ("menu"), an emulator shortcut
     * ("hk:SAVE" …) or an app ("app:<package>"). Stored as one line, "|" between the places.
     */
    const val PLACES = 6
    fun slots(prefs: Prefs): MutableList<String> {
        val raw = prefs.companionSlots ?: run {
            // first time: from the earlier order and fifth symbol
            val extra = prefs.companionExtra
            prefs.companionSymbols.split(',').map { it.trim() }.map { if (it == "extra") extra else it }.joinToString("|")
        }
        // the settings are top right now: their old place becomes free
        val l = raw.split('|').map { it.trim() }.map { if (it == "set") "" else it }.take(PLACES).toMutableList()
        while (l.size < PLACES) l += ""
        return l
    }
    fun saveSlots(prefs: Prefs, l: List<String>) { prefs.companionSlots = l.take(PLACES).joinToString("|") }
    val defaults = listOf("info", "apps", "keys", "menu", "cc", "dark")

    class SlotLook(val glyph: Glyph?, val name: String, val icon: Drawable?)
    fun look(ctx: android.content.Context, spec: String, appsList: Boolean = true, lower: Boolean = true): SlotLook {
        val pm = ctx.packageManager
        return when {
            spec == "info" -> SlotLook(Glyph.INFO, t("Spielinfo", "Game info"), null)
            spec == "apps" -> if (appsList) SlotLook(Glyph.APPS, t("Apps", "Apps"), null) else SlotLook(Glyph.HOME, t("Launcher", "Launcher"), null)
            spec == "keys" -> SlotLook(Glyph.PAD, t("Tasten", "Buttons"), null)
            spec == "set" -> SlotLook(Glyph.GEAR, t("Einstellungen", "Settings"), null)
            spec == "dark" -> SlotLook(Glyph.MOON, if (lower) t("Unterer Bildschirm aus", "Lower screen off") else t("Bildschirm dunkel", "Screen dark"), null)
            spec == "cc" -> SlotLook(Glyph.CC, t("Control Center", "Control Center"), null)
            spec == "switcher" -> SlotLook(Glyph.SWITCHER, t("Switcher", "Switcher"), null)
            spec == "last" -> SlotLook(Glyph.LAST, t("Letzte App", "Last app"), null)
            spec == "shot" -> SlotLook(Glyph.SHOT, t("Bildschirmfoto", "Screenshot"), null)
            spec == "menu" -> SlotLook(Glyph.MENU, t("Emulator-Menü", "Emulator menu"), null)
            spec.startsWith("hk:") -> {
                val a = runCatching { Hotkeys.Act.valueOf(spec.removePrefix("hk:")) }.getOrNull()
                SlotLook(when (a) {
                    Hotkeys.Act.SAVE -> Glyph.SAVE; Hotkeys.Act.LOAD -> Glyph.LOAD; Hotkeys.Act.FAST, Hotkeys.Act.SPEED_UP -> Glyph.FAST
                    Hotkeys.Act.REWIND, Hotkeys.Act.SPEED_DOWN -> Glyph.REWIND; Hotkeys.Act.PAUSE -> Glyph.PAUSE; Hotkeys.Act.RESET -> Glyph.RESET
                    Hotkeys.Act.SWAP -> Glyph.LAST; Hotkeys.Act.MENU -> Glyph.MENU; else -> Glyph.PAD
                }, a?.label ?: spec, null)
            }
            spec.startsWith("app:") -> spec.removePrefix("app:").let { p ->
                SlotLook(null, runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrDefault(p), runCatching { pm.getApplicationIcon(p) }.getOrNull())
            }
            else -> SlotLook(Glyph.PLUS, t("Leer", "Empty"), null)
        }
    }

    class Choice(val spec: String, val name: String, val group: String)
    /** Everything that can go on a place (apps come from their own list). */
    fun choices(ctx: android.content.Context): List<Choice> {
        val hug = t("Hugminn", "Hugminn")
        val emu = t("Emulator · Tastenkürzel", "Emulator · shortcut")
        return listOf("info", "apps", "keys", "dark", "cc", "switcher", "last", "shot").map { Choice(it, look(ctx, it).name, hug) } +
            Choice("menu", look(ctx, "menu").name, t("Emulator · Zurück im Spiel", "Emulator · Back in the game")) +
            listOf(Hotkeys.Act.SAVE, Hotkeys.Act.LOAD, Hotkeys.Act.SLOT, Hotkeys.Act.FAST, Hotkeys.Act.REWIND, Hotkeys.Act.PAUSE,
                Hotkeys.Act.RESET, Hotkeys.Act.FPS, Hotkeys.Act.SWAP, Hotkeys.Act.LAYOUT).map { Choice("hk:${it.name}", it.label, emu) }
    }
    /** Apps with a launcher entry, by name. */
    fun apps(ctx: android.content.Context): List<Pair<String, String>> {
        val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        return ctx.packageManager.queryIntentActivities(main, 0).map { it.activityInfo.packageName to it.loadLabel(ctx.packageManager).toString() }
            .distinctBy { it.first }.filter { it.first != ctx.packageName }.sortedBy { it.second.lowercase() }
    }

    /** How the symbols are drawn in each style. */
    enum class Ink { FILLED, DUO, OUTLINE, PIXEL, DOTS }
    fun inkOf(svc: HugminnService) = when (svc.prefs.uiStyle) {
        UiStyle.PIXEL -> Ink.PIXEL
        UiStyle.DOTS -> Ink.DOTS
        UiStyle.GLASS -> Ink.OUTLINE
        UiStyle.COCOON -> Ink.DUO
        else -> Ink.FILLED
    }

    fun round(svc: HugminnService) = svc.prefs.uiStyle == UiStyle.MODERN || svc.prefs.uiStyle == UiStyle.DOTS

    class Btn(val view: LinearLayout, val outer: FrameLayout, val disc: FrameLayout, val label: TextView, val glyph: GlyphDrawable?, val tile: Boolean = false, val empty: Boolean = false)

    /** The other look: a tile like the Control Center's (symbol left, word right), three to a row in two rows. */
    fun tileButton(svc: HugminnService, pal: Palette, glyph: Glyph?, app: Drawable?, text: String, empty: Boolean = false, act: () -> Unit): Btn {
        val pixel = Look.pixel(svc)
        val g = glyph?.let { GlyphDrawable(it, pal.onSurface, pal.tile, inkOf(svc)) }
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
        return Btn(view, icon, icon, label, g, tile = true, empty = empty).also { mark(svc, pal, it, false) }
    }

    /** A word never broken in two: the text gets smaller until its longest word fits the width. */
    fun fitWords(tv: TextView, maxSp: Float) {
        tv.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ ->
            if (r - l == or - ol) return@addOnLayoutChangeListener
            val t = v as TextView
            val room = (r - l - t.paddingLeft - t.paddingRight).toFloat()
            val words = t.text.split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty() || room <= 0) return@addOnLayoutChangeListener
            val p = android.graphics.Paint(t.paint)
            var sp = maxSp
            fun widest(): Float { p.textSize = sp * t.resources.displayMetrics.scaledDensity; return words.maxOf { p.measureText(it) } }
            while (sp > 8f && widest() > room) sp -= 0.5f
            if (sp != t.textSize / t.resources.displayMetrics.scaledDensity) t.post { t.textSize = sp }
        }
    }

    /** One symbol: [discDp] the disc's size; [app] an app's own icon instead of a drawn symbol. */
    fun button(svc: HugminnService, pal: Palette, glyph: Glyph?, app: Drawable?, text: String, discDp: Int, empty: Boolean = false, act: () -> Unit): Btn {
        val pixel = Look.pixel(svc)
        val ringGap = svc.dp(5)
        val disc = svc.dp(discDp)
        val g = glyph?.let { GlyphDrawable(it, pal.onSurface, pal.tile, inkOf(svc)) }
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
        return Btn(view, outer, discView, label, g, empty = empty).also { mark(svc, pal, it, false) }
    }

    /** A dashed outline, no fill: an empty place while editing. */
    private fun dashed(svc: HugminnService, pal: Palette, r: Float) = android.graphics.drawable.GradientDrawable().apply {
        cornerRadius = r; setColor(0); setStroke(svc.dp(2), pal.onSurfaceVariant, svc.dp(6).toFloat(), svc.dp(4).toFloat())
    }

    fun mark(svc: HugminnService, pal: Palette, b: Btn, on: Boolean, grabbed: Boolean = false) {
        val pixel = Look.pixel(svc)
        val acc = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary
        // picked up to be moved: a little bigger
        b.view.animate().scaleX(if (grabbed) 1.08f else 1f).scaleY(if (grabbed) 1.08f else 1f).setDuration(120).start()
        if (b.empty && !on) {
            if (b.tile) b.view.background = dashed(svc, pal, svc.dp(18).toFloat())
            else { val d = b.disc.layoutParams?.width?.takeIf { it > 0 } ?: svc.dp(56); b.disc.background = dashed(svc, pal, if (round(svc)) d / 2f else d * 0.28f); b.outer.foreground = null }
            b.glyph?.set(pal.onSurfaceVariant, 0)
            b.label.setTextColor(pal.onSurfaceVariant)
            return
        }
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
    class GlyphDrawable(private val g: Glyph, private var ink: Int, private var hole: Int, private val mode: Ink = Ink.FILLED) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        fun set(ink: Int, hole: Int) { this.ink = ink; this.hole = hole; invalidateSelf() }
        private val out = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(c: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()) / 24f
            val x0 = b.left + (b.width() - 24 * s) / 2f
            val y0 = b.top + (b.height() - 24 * s) / 2f
            when (mode) {
                Ink.PIXEL, Ink.DOTS -> {
                    // drawn on a small grid, then shown as square pixels or as round dots (like the style's text)
                    val n = if (mode == Ink.PIXEL) 16 else 14
                    val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ALPHA_8)
                    val bc = Canvas(bmp)
                    bc.scale(n / 24f, n / 24f)
                    fill.isAntiAlias = false; line.isAntiAlias = false
                    shapes(bc, 0xFF000000.toInt(), 2.6f, Paint.Style.FILL)
                    fill.isAntiAlias = true; line.isAntiAlias = true
                    val cell = 24 * s / n
                    out.color = ink
                    for (y in 0 until n) for (x in 0 until n) {
                        if (android.graphics.Color.alpha(bmp.getPixel(x, y)) < 110) continue
                        val cx = x0 + x * cell; val cy = y0 + y * cell
                        if (mode == Ink.PIXEL) c.drawRect(cx, cy, cx + cell + 0.5f, cy + cell + 0.5f, out)
                        else c.drawCircle(cx + cell / 2, cy + cell / 2, cell * 0.4f, out)
                    }
                    bmp.recycle()
                }
                else -> {
                    c.save(); c.translate(x0, y0); c.scale(s, s)
                    when (mode) {
                        // Liquid Glass: thin lines, like the system's own symbols
                        Ink.OUTLINE -> shapes(c, ink, 1.7f, Paint.Style.STROKE)
                        // Cocoon: soft – a light fill with the line on top
                        Ink.DUO -> { shapes(c, (ink and 0x00FFFFFF) or 0x55000000, 2.4f, Paint.Style.FILL); shapes(c, ink, 1.9f, Paint.Style.STROKE) }
                        else -> shapes(c, ink, 2.4f, Paint.Style.FILL)
                    }
                    c.restore()
                }
            }
        }

        /** The symbol on the 24 × 24 grid: [style] FILL draws the shapes filled, STROKE as lines of [w]. */
        private fun shapes(c: Canvas, color: Int, w: Float, style: Paint.Style) {
            fill.style = style; fill.strokeWidth = w; fill.strokeJoin = Paint.Join.ROUND
            fill.color = color; line.color = color; line.strokeWidth = if (style == Paint.Style.STROKE) w + 0.6f else w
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
                Glyph.PLUS -> { rr(10.6f, 4f, 13.4f, 20f, 1.4f); rr(4f, 10.6f, 20f, 13.4f, 1.4f) }
                Glyph.CC -> {
                    rr(3f, 6.4f, 21f, 8.6f, 1.1f); c.drawCircle(15.5f, 7.5f, 3f, fill)
                    rr(3f, 15.4f, 21f, 17.6f, 1.1f); c.drawCircle(8.5f, 16.5f, 3f, fill)
                }
                Glyph.SAVE, Glyph.LOAD -> {
                    line.strokeWidth = 2.6f
                    c.drawLine(12f, 3f, 12f, 14f, line)
                    if (g == Glyph.SAVE) { c.drawLine(7f, 9.5f, 12f, 14.5f, line); c.drawLine(17f, 9.5f, 12f, 14.5f, line) }
                    else { c.drawLine(7f, 7.5f, 12f, 2.5f, line); c.drawLine(17f, 7.5f, 12f, 2.5f, line) }
                    rr(3f, 17.5f, 21f, 21f, 1.5f)
                }
                Glyph.FAST, Glyph.REWIND -> {
                    val p = Path()
                    if (g == Glyph.FAST) { p.moveTo(2.5f, 5f); p.lineTo(12f, 12f); p.lineTo(2.5f, 19f); p.close(); p.moveTo(12f, 5f); p.lineTo(21.5f, 12f); p.lineTo(12f, 19f); p.close() }
                    else { p.moveTo(21.5f, 5f); p.lineTo(12f, 12f); p.lineTo(21.5f, 19f); p.close(); p.moveTo(12f, 5f); p.lineTo(2.5f, 12f); p.lineTo(12f, 19f); p.close() }
                    c.drawPath(p, fill)
                }
                Glyph.PAUSE -> { rr(5.5f, 4f, 10f, 20f, 1.5f); rr(14f, 4f, 18.5f, 20f, 1.5f) }
                Glyph.RESET -> {
                    line.strokeWidth = 2.6f
                    c.drawArc(RectF(4f, 4f, 20f, 20f), -50f, 290f, false, line)
                    c.drawPath(Path().apply { moveTo(13.6f, 1.8f); lineTo(20.6f, 4.4f); lineTo(15.4f, 9.6f); close() }, fill)
                }
                Glyph.SWITCHER -> {
                    line.strokeWidth = 2f; rr(2.5f, 6f, 13.5f, 18f, 2.5f, line)
                    rr(9.5f, 4f, 21.5f, 20f, 2.5f)
                }
            }
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
