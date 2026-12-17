package io.github.ninte86hl.hugminn

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Rune – the third look of the game-change question (Michel 17.12.): the running game's medium leaves the slot,
 * the new one slides in and clicks home. The medium has its system's outline (NES, SNES, Mega Drive … by region),
 * drawn by Hugminn without names or logos, with the game's cover as its label.
 */
object Rune {
    /**
     * How the medium is drawn: each system's cartridge, card or disc, outline and label after the real ones
     * (label sizes from Cartridge-Label-Templates, CC0; Michel's photos 17.12.) – no makers' logos, seals or ratings.
     */
    enum class Shape(val ratio: Float, val disc: Boolean = false) {
        NES(0.88f), FAMICOM(1.52f), SNES(1.44f), SNES_US(1.44f), MD(1.3f), MD_JP(1.3f), SMS(1.5f), GG(1.06f),
        N64(1.53f), GB(0.88f), GBC(0.88f), GBA(1.69f), DS(0.96f), N3DS(0.96f), HUCARD(0.64f), CART(0.88f),
        PS1(1f, true), PS2(1f, true), SATURN(1f, true), MEGACD(1f, true), DREAMCAST(1f, true), GC(1f, true),
        WII(1f, true), WIIU(1f, true), DISC(1f, true), UMD(0.94f, true)
    }

    private fun dir(rom: String?) = rom?.substringBeforeLast('/', "")?.substringAfterLast('/')?.lowercase() ?: ""

    fun shapeOf(rom: String?): Shape {
        val r = rom?.let { ChangeViews.regionOf(it) }
        return when (dir(rom)) {
            "nes" -> if (r == ChangeViews.Region.JP) Shape.FAMICOM else Shape.NES
            "famicom" -> Shape.FAMICOM
            "snes", "snesmsu1", "snes-msu1" -> if (r == ChangeViews.Region.US) Shape.SNES_US else Shape.SNES
            "sfc", "superfamicom", "satellaview" -> Shape.SNES
            "genesis", "megadrive", "md", "sega32x" -> if (r == ChangeViews.Region.JP) Shape.MD_JP else Shape.MD
            "mastersystem", "sms" -> Shape.SMS
            "gamegear", "gg" -> Shape.GG
            "n64" -> Shape.N64
            "gb" -> Shape.GB
            "gbc" -> Shape.GBC
            "gba" -> Shape.GBA
            "nds", "ndsi", "switch", "psvita", "vita" -> Shape.DS
            "3ds", "n3ds" -> Shape.N3DS
            "pcengine", "pce", "tg16", "supergrafx", "sg1000", "segasg1000" -> Shape.HUCARD
            "psp" -> Shape.UMD
            "psx", "ps1" -> Shape.PS1
            "ps2" -> Shape.PS2
            "saturn" -> Shape.SATURN
            "segacd", "megacd" -> Shape.MEGACD
            "dreamcast", "dc" -> Shape.DREAMCAST
            "gc", "gamecube" -> Shape.GC
            "wii" -> Shape.WII
            "wiiu" -> Shape.WIIU
            "ps3", "pcenginecd", "tgcd", "3do", "neogeocd", "xbox", "xbox360", "pcfx", "cdi", "naomi", "atomiswave" -> Shape.DISC
            else -> Shape.CART
        }
    }

    private fun regionText(rom: String?) = when (rom?.let { ChangeViews.regionOf(it) }) { ChangeViews.Region.US -> "NTSC-U"; ChangeViews.Region.JP -> "NTSC-J"; else -> "PAL" }

    /** The colour of the system's media. */
    private fun systemShell(rom: String?, s: Shape): Int = when (dir(rom)) {
        "tg16" -> 0xFFE6E7EA.toInt()
        else -> when (s) {
            Shape.NES -> 0xFF8E8E93.toInt(); Shape.FAMICOM -> 0xFFB8443E.toInt()
            Shape.SNES -> 0xFFB4B5BB.toInt(); Shape.SNES_US -> 0xFF8B8996.toInt()
            Shape.MD, Shape.MD_JP, Shape.SMS, Shape.GG -> 0xFF1C1D21.toInt()
            Shape.N64 -> 0xFF9C9DA5.toInt(); Shape.GB -> 0xFF909196.toInt(); Shape.GBC -> 0xFF3A3C44.toInt(); Shape.GBA -> 0xFF5A5C64.toInt()
            Shape.DS -> 0xFF3B3D45.toInt(); Shape.N3DS -> 0xFFD2D4D8.toInt(); Shape.HUCARD -> 0xFFE6E7EA.toInt()
            Shape.UMD -> 0xFFEDEEF0.toInt(); Shape.CART -> 0xFF3B3F4A.toInt()
            else -> 0xFFC9CBD1.toInt()
        }
    }

    /**
     * One medium: the system's outline in [shell] colour with a light upper edge, its label laid out like the real one
     * – the Cocoon icon whole (square) or the ES-DE cover, the game's logo (or name), its main colour, the region.
     * [look] 0 smooth, 1 pixel, 2 dot matrix (drawn small and rastered, like the CC's icons).
     */
    class Medium(ctx: android.content.Context, val shape: Shape, var shell: Int, private val look0: Int, val name: String, val region: String, val tintShell: Boolean,
                 val template: RuneTemplates.Template? = null) : View(ctx) {
        /** The own base picture of the template (a cut-out cartridge or disc), if any. */
        private val base: Bitmap? = template?.base?.let { RuneTemplates.bitmap(ctx, it) }
        private val look = if (base != null && template?.raster == false) 0 else look0
        var label: Bitmap? = null; set(v) { field = v; main = v?.let { CocoonArt.colourOf(it) } ?: main; if (tintShell && v != null) shell = darker(main, 0.25f); redraw() }
        var labelIsCover = false
        var logo: Bitmap? = null; set(v) { field = v; redraw() }
        /** A scan of the real disc (ES-DE physicalmedia): shown as it is, nothing laid over it. */
        var scan: Bitmap? = null; set(v) { field = v; redraw() }
        private var main = 0xFF3A5A8A.toInt()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
        private var small: Bitmap? = null
        private var cache: Bitmap? = null
        val ratio: Float get() = base?.let { it.width.toFloat() / it.height } ?: shape.ratio
        private fun redraw() { small = null; cache = null; invalidate() }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            var w = MeasureSpec.getSize(wSpec); var h = MeasureSpec.getSize(hSpec)
            if (w / ratio > h) w = (h * ratio).toInt() else h = (w / ratio).toInt()
            setMeasuredDimension(w, h)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (width <= 0 || height <= 0) return
            // drawn once into a picture, then only that is moved (smooth animation)
            if (look == 0) {
                val b = cache?.takeIf { it.width == width && it.height == height }
                    ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { paint(Canvas(it), w, h); cache = it }
                c.drawBitmap(b, 0f, 0f, null); return
            }
            // pixel / dots: drawn on a small grid, each cell shown as a square or a dot
            val gw = 44; val gh = maxOf(8, (gw / ratio).toInt())
            val bmp = small ?: Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888).also { paint(Canvas(it), gw.toFloat(), gh.toFloat()); small = it }
            val cw = w / gw; val ch = h / gh
            val q = Paint(Paint.ANTI_ALIAS_FLAG)
            for (y in 0 until gh) for (x in 0 until gw) {
                val px = bmp.getPixel(x, y)
                if (android.graphics.Color.alpha(px) < 100) continue
                q.color = px or 0xFF000000.toInt()
                if (look == 2) c.drawCircle((x + 0.5f) * cw, (y + 0.5f) * ch, minOf(cw, ch) * 0.42f, q)
                else c.drawRect(x * cw, y * ch, (x + 1) * cw + 0.5f, (y + 1) * ch + 0.5f, q)
            }
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { small = null; cache = null }

        // ------------------------------------------------ drawing helpers

        private lateinit var cv: Canvas
        private var ww = 0f; private var hh = 0f
        private fun R(l: Float, t: Float, r: Float, b: Float) = RectF(l * ww, t * hh, r * ww, b * hh)

        /** A picture into [dst]: [crop] fills it (cut, top kept), else whole and centred; [circle] round. */
        private fun pic(bmp: Bitmap, dst: RectF, radius: Float, crop: Boolean, circle: Boolean = false, filter: android.graphics.ColorFilter? = null, alpha: Int = 255) {
            val s = if (crop) maxOf(dst.width() / bmp.width, dst.height() / bmp.height) else minOf(dst.width() / bmp.width, dst.height() / bmp.height)
            val bw = bmp.width * s; val bh = bmp.height * s
            val left = dst.left + (dst.width() - bw) / 2
            val top = if (crop && !circle) dst.top else dst.top + (dst.height() - bh) / 2
            val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate(left, top) })
            p.shader = sh; p.color = 0xFFFFFFFF.toInt(); p.colorFilter = filter; p.alpha = alpha
            val area = if (crop) dst else RectF(maxOf(dst.left, left), maxOf(dst.top, top), minOf(dst.right, left + bw), minOf(dst.bottom, top + bh))
            if (circle) cv.drawCircle(dst.centerX(), dst.centerY(), dst.width() / 2, p) else cv.drawRoundRect(area, radius, radius, p)
            p.shader = null; p.colorFilter = null; p.alpha = 255
        }

        /** The label picture: the icon whole (square), the cover cut to fit with its top kept. */
        private fun art(dst: RectF, radius: Float, filter: android.graphics.ColorFilter? = null) {
            val b = label
            if (b == null) { p.color = darker(main, 0.2f); cv.drawRoundRect(dst, radius, radius, p); return }
            pic(b, dst, radius, crop = labelIsCover, filter = filter)
        }

        /** The largest square in [r] at [align] (-1 left/top, 0 centre, 1 right/bottom). */
        private fun square(r: RectF, align: Int = 0): RectF {
            val s = minOf(r.width(), r.height())
            val x = when (align) { -1 -> r.left; 1 -> r.right - s; else -> r.centerX() - s / 2 }
            return RectF(x, r.centerY() - s / 2, x + s, r.centerY() + s / 2)
        }

        /** The game's logo whole in [dst], else its name in [color] as large as fits. */
        private fun logoOrName(dst: RectF, color: Int, rotate: Boolean = false, serif: Boolean = false) {
            val l = logo
            if (rotate) { cv.save(); cv.rotate(90f, dst.centerX(), dst.centerY()); val cx = dst.centerX(); val cy = dst.centerY(); dst.set(cx - dst.height() / 2, cy - dst.width() / 2, cx + dst.height() / 2, cy + dst.width() / 2) }
            if (l != null) pic(l, RectF(dst).apply { inset(dst.width() * 0.04f, dst.height() * 0.06f) }, 0f, crop = false)
            else {
                tp.color = color
                tp.typeface = if (serif) android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD) else android.graphics.Typeface.DEFAULT_BOLD
                var size = dst.height() * 0.4f
                tp.textSize = size
                val maxW = dst.width() * 0.92f
                // one or two lines, as large as fits
                val words = name.split(' ')
                val lines = if (tp.measureText(name) <= maxW || words.size < 2) listOf(name)
                    else { val half = words.size / 2; listOf(words.take(half).joinToString(" "), words.drop(half).joinToString(" ")) }
                while (size > 4f && (lines.maxOf { tp.measureText(it) } > maxW || size * lines.size * 1.15f > dst.height() * 0.9f)) { size *= 0.92f; tp.textSize = size }
                val lh = size * 1.15f
                var y = dst.centerY() - lh * (lines.size - 1) / 2 + size * 0.35f
                tp.textAlign = Paint.Align.CENTER
                lines.forEach { cv.drawText(it, dst.centerX(), y, tp); y += lh }
            }
            if (rotate) cv.restore()
        }

        private fun text(s: String, dst: RectF, color: Int, sizeOfH: Float = 0.32f) {
            tp.color = color; tp.typeface = android.graphics.Typeface.DEFAULT_BOLD; tp.textAlign = Paint.Align.CENTER
            var size = dst.height() * sizeOfH; tp.textSize = size
            while (size > 4f && tp.measureText(s) > dst.width() * 0.9f) { size *= 0.9f; tp.textSize = size }
            cv.drawText(s, dst.centerX(), dst.centerY() + size * 0.35f, tp)
        }

        private fun body(path: Path) {
            p.style = Paint.Style.FILL; p.color = shell
            cv.drawPath(path, p)
            p.shader = android.graphics.LinearGradient(0f, 0f, 0f, hh, intArrayOf(0x38FFFFFF, 0x00FFFFFF, 0x00000000, 0x30000000), floatArrayOf(0f, 0.22f, 0.7f, 1f), Shader.TileMode.CLAMP)
            cv.drawPath(path, p); p.shader = null
            if (dark(shell)) { p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, ww * 0.01f); p.color = lighter(shell, 0.16f); cv.drawPath(path, p); p.style = Paint.Style.FILL }
        }
        private fun trim() = if (dark(shell)) lighter(shell, 0.12f) else darker(shell, 0.14f)
        private fun rect(r: RectF, color: Int, rad: Float = 0f) { p.color = color; cv.drawRoundRect(r, rad, rad, p) }
        private fun hLines(ys: List<Float>, l: Float, r: Float, color: Int = trim()) { val t = maxOf(1f, hh * 0.014f); ys.forEach { rect(RectF(l * ww, it * hh, r * ww, it * hh + t), color) } }
        private fun tri(cx: Float, top: Float, size: Float) {
            p.color = trim(); val s = size * minOf(ww, hh); val t = Path()
            t.moveTo(cx * ww - s, top * hh); t.lineTo(cx * ww + s, top * hh); t.lineTo(cx * ww, top * hh + s * 0.9f); t.close(); cv.drawPath(t, p)
        }

        /** Grey and tinted: Dreamcast's one-colour print, Mega-CD's blue. */
        private fun duotone(tint: Int): android.graphics.ColorFilter {
            val m = android.graphics.ColorMatrix().apply { setSaturation(0f) }
            val r = android.graphics.Color.red(tint) / 255f; val g = android.graphics.Color.green(tint) / 255f; val b = android.graphics.Color.blue(tint) / 255f
            m.postConcat(android.graphics.ColorMatrix(floatArrayOf(r, 0f, 0f, 0f, 30f, 0f, g, 0f, 0f, 30f, 0f, 0f, b, 0f, 30f, 0f, 0f, 0f, 1f, 0f)))
            return android.graphics.ColorMatrixColorFilter(m)
        }

        // ------------------------------------------------ the media

        private fun paint(c: Canvas, w: Float, h: Float) {
            cv = c; ww = w; hh = h
            p.style = Paint.Style.FILL
            val t = template
            if (t != null) {
                layers(t, under = true)
                if (base != null) pic(base, RectF(0f, 0f, w, h), 0f, crop = false) else { cv = c; ww = w; hh = h; own(c, w, h) }
                cv = c; ww = w; hh = h
                layers(t, under = false)
                return
            }
            own(c, w, h)
        }

        /** The template's layers in order (below or above the base). */
        private fun layers(t: RuneTemplates.Template, under: Boolean) {
            for (l in t.layers) {
                if (l.under != under) continue
                val r = RectF(l.x * ww, l.y * hh, (l.x + l.w) * ww, (l.y + l.h) * hh)
                cv.save(); cv.rotate(l.rot, r.centerX(), r.centerY())
                when (l.type) {
                    "img" -> RuneTemplates.bitmap(context, l.file)?.let { pic(it, r, 0f, crop = l.crop) }
                    "rect" -> { p.color = l.color; if (l.round) cv.drawOval(r, p) else cv.drawRoundRect(r, minOf(r.width(), r.height()) * 0.06f, minOf(r.width(), r.height()) * 0.06f, p) }
                    "text" -> text(l.text, r, l.color, 0.7f)
                    "region" -> text(region, r, l.color, 0.7f)
                    "logo" -> logoOrName(r, l.color)
                    "art" -> { val b = label; if (b == null) { p.color = darker(main, 0.2f); if (l.round) cv.drawOval(r, p) else cv.drawRect(r, p) } else pic(b, r, if (l.round) 0f else minOf(r.width(), r.height()) * 0.03f, crop = l.crop || l.round, circle = l.round) }
                }
                cv.restore()
            }
        }

        private fun own(c: Canvas, w: Float, h: Float) {
            if (shape.disc) { disc(); return }
            val path = Path()
            fun pt(x: Float, y: Float) = path.lineTo(x * w, y * h)
            fun mv(x: Float, y: Float) = path.moveTo(x * w, y * h)
            fun qd(x1: Float, y1: Float, x: Float, y: Float) = path.quadTo(x1 * w, y1 * h, x * w, y * h)
            fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) = path.addRoundRect(RectF(l * w, t * h, r * w, b * h), rad * minOf(w, h), rad * minOf(w, h), Path.Direction.CW)
            val u = minOf(w, h)
            val dark = 0xFF141417.toInt()
            when (shape) {
                Shape.NES -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.86f); pt(0.93f, 0.86f); pt(0.93f, 1f); pt(0.07f, 1f); pt(0.07f, 0.86f); pt(0f, 0.86f); path.close()
                    body(path)
                    val lab = R(0.27f, 0.07f, 0.73f, 0.76f)
                    rect(lab, dark, u * 0.02f)
                    if (labelIsCover) art(RectF(lab).apply { inset(u * 0.012f, u * 0.012f) }, u * 0.012f)
                    else {
                        val sq = RectF(lab.left, lab.top, lab.right, lab.top + lab.width()).apply { inset(u * 0.012f, u * 0.012f) }
                        art(sq, u * 0.012f)
                        logoOrName(RectF(lab.left, sq.bottom, lab.right, lab.bottom), 0xFFF2C14E.toInt())
                    }
                    tri(0.5f, 0.79f, 0.035f)
                }
                Shape.FAMICOM -> {
                    mv(0f, 0.1f); qd(0f, 0f, 0.07f, 0f); pt(0.93f, 0f); qd(1f, 0f, 1f, 0.1f); pt(1f, 0.84f); pt(0.96f, 0.84f); pt(0.96f, 1f); pt(0.04f, 1f); pt(0.04f, 0.84f); pt(0f, 0.84f); path.close()
                    body(path)
                    val lab = R(0.08f, 0.1f, 0.92f, 0.74f)
                    rect(lab, 0xFFF2EEE2.toInt(), u * 0.02f)
                    val sq = square(lab, 1).apply { inset(u * 0.015f, u * 0.015f) }
                    art(sq, u * 0.012f)
                    logoOrName(RectF(lab.left, lab.top, sq.left, lab.bottom), 0xFF333333.toInt())
                }
                Shape.SNES -> {
                    rr(0f, 0f, 1f, 1f, 0.05f)
                    body(path)
                    val band = R(0.05f, 0.06f, 0.95f, 0.46f)
                    rect(band, dark, u * 0.04f)
                    val inner = RectF(band).apply { inset(u * 0.02f, u * 0.02f) }
                    val mid = if (labelIsCover && label != null) {
                        val r = (label!!.width.toFloat() / label!!.height).coerceIn(0.7f, 1.6f)
                        val mw = inner.height() * r; RectF(inner.centerX() - mw / 2, inner.top, inner.centerX() + mw / 2, inner.bottom)
                    } else square(inner)
                    art(mid, u * 0.015f)
                    logoOrName(RectF(band.left, band.top, mid.left, band.bottom), 0xFFF2C14E.toInt())
                    text(region, RectF(mid.right, band.top, band.right, band.bottom), 0xFFFFFFFF.toInt(), 0.2f)
                    rect(R(0.14f, 0.56f, 0.86f, 1f), darker(shell, 0.05f))
                    rect(R(0.26f, 0.68f, 0.74f, 0.74f), trim(), u * 0.03f)
                    p.color = trim(); c.drawCircle(0.06f * w, 0.9f * h, u * 0.025f, p); c.drawCircle(0.94f * w, 0.9f * h, u * 0.025f, p)
                }
                Shape.SNES_US -> {
                    rr(0f, 0f, 1f, 1f, 0.02f)
                    body(path)
                    for (i in 0..5) { val y = 0.1f + i * 0.15f; rect(R(0f, y, 0.09f, y + 0.025f), trim()); rect(R(0.91f, y, 1f, y + 0.025f), trim()) }
                    val lab = R(0.12f, 0.04f, 0.88f, 0.5f)
                    rect(lab, dark, u * 0.02f)
                    val red = RectF(lab.right - lab.width() * 0.2f, lab.top, lab.right, lab.bottom).apply { inset(u * 0.012f, u * 0.012f) }
                    rect(red, 0xFFB8302C.toInt(), u * 0.012f)
                    text(region, red, 0xFFFFFFFF.toInt(), 0.14f)
                    val area = RectF(lab.left, lab.top, red.left, lab.bottom).apply { inset(u * 0.012f, u * 0.012f) }
                    if (labelIsCover) art(area, u * 0.012f)
                    else { val sq = square(area, -1); art(sq, u * 0.012f); logoOrName(RectF(sq.right, area.top, area.right, area.bottom), 0xFFF2C14E.toInt()) }
                    rect(R(0.15f, 0.58f, 0.85f, 1f), darker(shell, 0.05f))
                    rect(R(0.28f, 0.7f, 0.72f, 0.75f), trim(), u * 0.03f)
                }
                Shape.MD, Shape.MD_JP -> {
                    if (shape == Shape.MD_JP) { mv(0f, 0.12f); qd(0f, 0f, 0.1f, 0f); pt(0.9f, 0f); qd(1f, 0f, 1f, 0.12f) } else { mv(0f, 0f); pt(1f, 0f) }
                    pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    for (i in 0..3) { val y = 0.2f + i * 0.08f; rect(R(0f, y, 0.03f, y + 0.02f), trim()); rect(R(0.97f, y, 1f, y + 0.02f), trim()) }
                    val lab = R(0.06f, 0.05f, 0.94f, 0.95f)
                    rect(lab, 0xFFF2F2EE.toInt(), u * 0.04f)
                    val inner = RectF(lab).apply { inset(u * 0.02f, u * 0.02f) }
                    val stripW = inner.width() * 0.26f
                    val strip = RectF(inner.right - stripW, inner.top, inner.right, inner.bottom)
                    rect(strip, main)
                    val area = RectF(inner.left, inner.top, strip.left - u * 0.015f, inner.bottom)
                    if (labelIsCover) art(area, u * 0.015f) else art(square(area), u * 0.015f)
                    logoOrName(RectF(strip), 0xFFFFFFFF.toInt(), rotate = true)
                }
                Shape.SMS -> {
                    rr(0f, 0f, 1f, 1f, 0.02f)
                    body(path)
                    val strip = R(0.03f, 0.07f, 0.97f, 0.32f)
                    rect(strip, 0xFFA8262A.toInt(), u * 0.015f)
                    p.color = 0xFF6A1414.toInt(); val gs = strip.height() / 3
                    var gx = strip.left + gs; while (gx < strip.right) { c.drawRect(gx, strip.top, gx + 1f, strip.bottom, p); gx += gs }
                    var gy = strip.top + gs; while (gy < strip.bottom) { c.drawRect(strip.left, gy, strip.right, gy + 1f, p); gy += gs }
                    // the name in white letters, as on the real carts; the logo would not read on the grid
                    tp.color = 0xFFFFFFFF.toInt(); tp.textAlign = Paint.Align.LEFT
                    tp.typeface = android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.BOLD)
                    var size = strip.height() * 0.5f; tp.textSize = size
                    while (size > 4f && tp.measureText(name) > strip.width() * 0.9f) { size *= 0.92f; tp.textSize = size }
                    c.drawText(name, strip.left + strip.width() * 0.05f, strip.centerY() + size * 0.35f, tp)
                    hLines(listOf(0.42f, 0.5f, 0.58f), 0.04f, 0.96f)
                }
                Shape.GG -> {
                    mv(0f, 0.1f); qd(0f, 0f, 0.1f, 0f); pt(0.78f, 0f); pt(0.78f, 0.08f); pt(1f, 0.08f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    val lab = R(0.07f, 0.18f, 0.93f, 0.86f)
                    rect(lab, 0xFF26282E.toInt(), u * 0.05f)
                    val inner = RectF(lab).apply { inset(u * 0.02f, u * 0.02f) }
                    val left = if (labelIsCover && label != null) RectF(inner.left, inner.top, inner.left + inner.height() * (label!!.width.toFloat() / label!!.height).coerceIn(0.6f, 1.2f), inner.bottom) else square(inner, -1)
                    art(left, u * 0.03f)
                    logoOrName(RectF(left.right, inner.top, inner.right, inner.bottom), 0xFFF2C14E.toInt())
                    rect(R(0.3f, 0.9f, 0.7f, 0.96f), trim(), u * 0.03f)
                }
                Shape.N64 -> {
                    mv(0f, 0.2f); qd(0f, 0.1f, 0.06f, 0.08f); pt(0.22f, 0.03f); qd(0.3f, 0f, 0.35f, 0f); pt(0.65f, 0f); qd(0.7f, 0f, 0.78f, 0.03f)
                    pt(0.94f, 0.08f); qd(1f, 0.1f, 1f, 0.2f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    val t = maxOf(1f, w * 0.012f)
                    rect(RectF(0.2f * w, 0.05f * h, 0.2f * w + t, h), trim()); rect(RectF(0.8f * w - t, 0.05f * h, 0.8f * w, h), trim())
                    val lab = R(0.265f, 0.08f, 0.735f, 0.92f)
                    rect(lab, main, u * 0.05f)
                    if (labelIsCover) art(lab, u * 0.05f)
                    else {
                        val sq = RectF(lab.left, lab.top, lab.right, lab.top + lab.width())
                        art(sq, u * 0.05f)
                        logoOrName(RectF(lab.left, sq.bottom, lab.right, lab.bottom), 0xFFFFFFFF.toInt())
                    }
                }
                Shape.GB, Shape.GBC -> {
                    mv(0f, 0f); pt(0.86f, 0f); pt(1f, 0.12f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    rect(R(0.12f, 0.05f, 0.82f, 0.14f), trim(), u * 0.05f)
                    val lab = R(0.13f, 0.19f, 0.87f, 0.77f)
                    rect(lab, trim(), u * 0.03f)
                    val inner = RectF(lab).apply { inset(u * 0.02f, u * 0.02f) }
                    rect(inner, 0xFF1A1A1E.toInt(), u * 0.02f)
                    // the picture whole (Michel 17.12.: "nur das Icon komplett")
                    label?.let { pic(it, inner, u * 0.02f, crop = false) } ?: logoOrName(inner, 0xFFF2C14E.toInt())
                    tri(0.5f, 0.86f, 0.05f)
                }
                Shape.GBA -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.18f); pt(0.97f, 0.18f); pt(0.97f, 1f); pt(0.03f, 1f); pt(0.03f, 0.18f); pt(0f, 0.18f); path.close()
                    body(path)
                    val lab = R(0.14f, 0.25f, 0.86f, 0.86f)
                    rect(lab, main, u * 0.04f)
                    logoOrName(RectF(lab).apply { inset(u * 0.03f, u * 0.03f) }, 0xFFFFFFFF.toInt())
                }
                Shape.DS -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 1f); pt(0.12f, 1f); pt(0f, 0.88f); path.close()
                    body(path)
                    val lab = R(0.07f, 0.06f, 0.93f, 0.9f)
                    rect(lab, 0xFFF4F5F6.toInt(), u * 0.02f)
                    rect(RectF(lab.left, lab.top, lab.right, lab.top + lab.height() * 0.13f), 0xFFE6E8EB.toInt(), u * 0.02f)
                    val area = RectF(lab.left, lab.top + lab.height() * 0.15f, lab.right, lab.bottom).apply { inset(u * 0.02f, u * 0.02f) }
                    if (logo != null) { label?.let { pic(it, area, 0f, crop = true, alpha = 40) }; logoOrName(area, 0xFF333333.toInt()) }
                    else label?.let { pic(it, area, u * 0.02f, crop = labelIsCover) } ?: logoOrName(area, 0xFF333333.toInt())
                }
                Shape.N3DS -> {
                    mv(0f, 0f); pt(0.9f, 0f); pt(1f, 0.08f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    val lab = R(0.06f, 0.05f, 0.94f, 0.92f)
                    rect(lab, 0xFFFFFFFF.toInt(), u * 0.02f)
                    val mid = RectF(lab.left, lab.top + lab.height() * 0.12f, lab.right, lab.bottom - lab.height() * 0.1f)
                    rect(mid, 0xFF1A1A22.toInt())
                    if (labelIsCover) art(mid, 0f) else art(square(mid), u * 0.01f)
                }
                Shape.HUCARD -> {
                    rr(0f, 0f, 1f, 1f, 0.05f)
                    body(path)
                    p.color = 0xFFC8A040.toInt(); var x = 0.08f
                    while (x < 0.92f) { c.drawRect(x * w, 0.015f * h, (x + 0.02f) * w, 0.08f * h, p); x += 0.035f }
                    rect(R(0.04f, 0.1f, 0.96f, 0.45f), 0xFF1A1A1E.toInt(), u * 0.04f)
                    val lab = R(0.04f, 0.48f, 0.96f, 0.92f)
                    rect(lab, main)
                    if (labelIsCover) art(lab, 0f)
                    else { val sq = square(RectF(lab).apply { inset(u * 0.02f, u * 0.02f) }, -1); art(sq, u * 0.02f); logoOrName(RectF(sq.right, lab.top, lab.right, lab.bottom), 0xFFFFFFFF.toInt()) }
                    hLines(listOf(0.95f, 0.965f), 0.4f, 0.6f)
                }
                else -> {
                    rr(0f, 0.06f, 1f, 1f, 0.05f)
                    body(path)
                    val lab = R(0.12f, 0.16f, 0.88f, 0.8f)
                    rect(lab, trim(), u * 0.03f)
                    art(RectF(lab).apply { inset(u * 0.02f, u * 0.02f) }.let { if (labelIsCover) it else square(it) }, u * 0.02f)
                }
            }
        }

        /** A disc: the real disc's scan, else the picture round (or as a card) under the system's plain overlay and the logo. */
        private fun disc() {
            val w = ww; val h = hh
            if (shape == Shape.UMD) { umd(); return }
            val k = if (shape == Shape.GC) 0.84f else 1f
            val cx = w / 2; val cy = h / 2; val r = minOf(w, h) / 2 * k
            val d = RectF(cx - r, cy - r, cx + r, cy + r)
            scan?.let { pic(it, d, 0f, crop = true, circle = true); return }
            cv.save()
            val clip = Path().apply { addCircle(cx, cy, r * 0.985f, Path.Direction.CW) }
            cv.clipPath(clip)
            val filter = when (shape) { Shape.DREAMCAST -> duotone(0xFF4ADAD0.toInt()); Shape.MEGACD -> duotone(0xFF6AB8FF.toInt()); else -> null }
            if (shape == Shape.MEGACD) { p.color = 0xFFC8CAD0.toInt(); cv.drawCircle(cx, cy, r, p) } else { p.color = main; cv.drawCircle(cx, cy, r, p) }
            val b = label
            if (b != null) {
                val ar = b.width.toFloat() / b.height
                if (ar in 0.8f..1.25f) pic(b, d, 0f, crop = true, circle = true, filter = filter, alpha = if (shape == Shape.MEGACD) 200 else 255)
                else {
                    // too tall or wide to go round: a card on the disc in the game's colour
                    val cw = r * 1.1f; val ch = cw / ar
                    val card = if (ar < 1f) RectF(cx - r * 0.9f * ar, cy - r * 0.1f, cx + r * 0.9f * ar, cy - r * 0.1f + r * 1.8f * 0.55f) else RectF(cx - cw / 2, cy + r * 0.05f, cx + cw / 2, cy + r * 0.05f + ch)
                    pic(b, card, r * 0.05f, crop = false, filter = filter)
                }
            }
            // the system's plain marks: bands, caps, strips
            when (shape) {
                Shape.PS2 -> rect(RectF(d.left, cy + r * 0.62f, d.right, d.bottom), 0xFFD0D2D6.toInt())
                Shape.SATURN -> { p.shader = android.graphics.LinearGradient(d.left, 0f, d.right, 0f, intArrayOf(0xFF8A6A2A.toInt(), 0xFFE8C86A.toInt(), 0xFF8A6A2A.toInt()), null, Shader.TileMode.CLAMP); cv.drawRect(d.left, cy + r * 0.5f, d.right, cy + r * 0.64f, p); p.shader = null }
                Shape.MEGACD -> rect(RectF(d.left, cy + r * 0.55f, d.right, d.bottom), 0xFF111111.toInt())
                Shape.DREAMCAST -> rect(RectF(cx - r * 0.26f, cy, cx + r * 0.26f, d.bottom), 0xCC0E3A38.toInt())
                Shape.GC -> rect(RectF(d.left, cy + r * 0.18f, d.right, d.bottom), 0xF0111111.toInt())
                Shape.WIIU -> rect(RectF(d.left, d.top, d.right, cy - r * 0.62f), 0xFFE6E8EB.toInt())
                else -> {}
            }
            // the game's logo (Wii: below the hole)
            val logoBox = if (shape == Shape.WII) RectF(cx - r * 0.6f, cy + r * 0.32f, cx + r * 0.6f, cy + r * 0.75f)
                else if (shape == Shape.WIIU) RectF(cx - r * 0.85f, cy - r * 0.5f, cx - r * 0.1f, cy + r * 0.05f)
                else RectF(cx - r * 0.62f, cy - r * 0.82f, cx + r * 0.62f, cy - r * 0.36f)
            if (logo != null || b == null) logoOrName(logoBox, if (shape == Shape.MEGACD) 0xFF444444.toInt() else 0xFFFFFFFF.toInt())
            cv.restore()
            // rim and hub
            p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, r * 0.03f)
            p.color = when (shape) { Shape.WIIU -> 0xFF2AB8E8.toInt(); else -> 0xFFC8CAD0.toInt() }
            cv.drawCircle(cx, cy, r * 0.985f, p); p.style = Paint.Style.FILL
            val hub = when (shape) { Shape.SATURN -> 0.36f; Shape.DREAMCAST -> 0.3f; Shape.GC -> 0.3f; else -> 0.26f }
            p.color = when (shape) { Shape.PS1 -> 0xFF26272C.toInt(); Shape.MEGACD -> 0xFF4A4C54.toInt(); Shape.WII -> 0xFF7A2A2A.toInt(); Shape.GC -> 0x99D4D6DC.toInt(); else -> 0xFFD4D6DC.toInt() }
            cv.drawCircle(cx, cy, r * hub, p)
            p.color = 0xFF14161A.toInt(); cv.drawCircle(cx, cy, r * 0.11f, p)
        }

        private fun umd() {
            val w = ww; val h = hh
            val path = Path().apply { moveTo(0f, 0f); lineTo(w, 0f); lineTo(w, h * 0.58f); quadTo(w, h, w * 0.5f, h); quadTo(0f, h, 0f, h * 0.58f); close() }
            body(path)
            val cx = w / 2; val cy = h * 0.53f; val r = w * 0.43f
            scan?.let { pic(it, RectF(cx - r, cy - r, cx + r, cy + r), 0f, crop = true, circle = true); return }
            p.color = main; cv.drawCircle(cx, cy, r, p)
            label?.let { pic(it, RectF(cx - r, cy - r, cx + r, cy + r), 0f, crop = true, circle = true) }
            logoOrName(RectF(cx - r * 0.7f, cy - r * 0.9f, cx + r * 0.7f, cy - r * 0.45f), 0xFFFFFFFF.toInt())
            p.color = 0xFFFFFFFF.toInt(); cv.drawCircle(cx, cy, r * 0.38f, p)
        }
    }

    private fun dark(c: Int) = android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c) < 3 * 70
    private fun lighter(c: Int, f: Float) = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) + (255 - android.graphics.Color.red(c)) * f).toInt(),
        (android.graphics.Color.green(c) + (255 - android.graphics.Color.green(c)) * f).toInt(),
        (android.graphics.Color.blue(c) + (255 - android.graphics.Color.blue(c)) * f).toInt())
    private fun darker(c: Int, f: Float) = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) * (1 - f)).toInt(), (android.graphics.Color.green(c) * (1 - f)).toInt(), (android.graphics.Color.blue(c) * (1 - f)).toInt())

    /** A medium for a game, its pictures fetched in the background: disc scan, cover (ES-DE) or icon (Cocoon), logo. */
    private fun medium(svc: HugminnService, pal: Palette, g: ChangeViews.Game): Medium {
        val shape = shapeOf(g.rom)
        val accent = ChangeViews.get(svc, ChangeViews.Mode.RUNE, "shell") == "accent"
        val look = when { pal.dots -> 2; Look.pixel(svc) -> 1; else -> 0 }
        val own = ChangeViews.get(svc, ChangeViews.Mode.RUNE, "templates") == "custom"
        val med = Medium(svc, shape, if (accent) ChangeViews.accent(svc, pal) else systemShell(g.rom, shape), look,
            g.name ?: Apps.label(svc, g.pkg), regionText(g.rom), tintShell = shape == Shape.FAMICOM && !accent,
            template = if (own) RuneTemplates.active(svc, shape.name) else null)
        fun load() {
            val rom = g.rom
            if (rom == null) {
                runCatching { med.label = svc.packageManager.getApplicationIcon(g.pkg).let { d -> Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, 192, 192); d.draw(Canvas(it)) } } }
                return
            }
            if (shape.disc && med.scan == null) CocoonArt.artForRom(svc, rom, "media") { load() }?.let { med.scan = it }
            if (med.label == null) for (k in listOf("cover", "icon")) { val bmp = CocoonArt.artForRom(svc, rom, k) { load() } ?: continue; med.labelIsCover = k == "cover"; med.label = bmp; break }
            if (med.logo == null) for (k in listOf("logo", "marquee")) { val bmp = CocoonArt.artForRom(svc, rom, k) { load() } ?: continue; med.logo = bmp; break }
        }
        load()
        return med
    }

    private fun buzz(svc: HugminnService) = runCatching {
        val vib = if (android.os.Build.VERSION.SDK_INT >= 31) svc.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") svc.getSystemService(android.os.Vibrator::class.java)
        vib?.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_HEAVY_CLICK))
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun top(svc: HugminnService, pal: Palette, b: ChangeViews.Box, old: ChangeViews.Game, new: ChangeViews.Game, animate: Boolean): View = FrameLayout(svc).apply {
        val m = ChangeViews.Mode.RUNE
        ChangeViews.backdrop(this, svc, pal, m, new)
        val pixel = Look.pixel(svc)
        val pad = b.px(5f)
        val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, b.px(4f), pad, 0) }

        // on top: the logo on the left, the details on the right (Michel 17.12.)
        val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(ChangeViews.logoAt(svc, pal, m, b, new, (b.w * 0.42f).toInt(), (b.h * 0.14f).toInt(), Gravity.CENTER_VERTICAL or Gravity.START, 6.5f, false),
            LinearLayout.LayoutParams(0, (b.h * 0.16f).toInt(), 1f))
        if (ChangeViews.on(svc, m, "info")) {
            val info = ChangeViews.text(svc, "", 3.6f, pal.onSurfaceVariant, false, b, 2).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            fun fill() {
                val parts = mutableListOf<String>()
                (ChangeViews.systemName(new.rom) ?: Apps.platform(new.pkg) ?: Apps.label(svc, new.pkg)).let { parts += it }
                val min = new.rom?.let { CocoonSync.statsOfRom(svc, it, 0) { fill() } }?.second ?: 0
                if (min > 0) parts += if (min >= 60) t("${min / 60} h ${min % 60} min gespielt", "${min / 60} h ${min % 60} min played") else t("$min min gespielt", "$min min played")
                info.text = parts.joinToString("\n")
            }
            fill()
            row.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(View(svc).apply { setBackgroundColor(pal.outline) }, LinearLayout.LayoutParams(MATCH, maxOf(1, svc.dp(1))).apply { topMargin = b.px(1.5f) })

        // below: the new game large on a stand (no console, Michel 17.12.), the running one small and faded behind on the left
        val stageW = b.w - 2 * pad
        val stageH = (b.h * 0.72f).toInt()
        val shape = shapeOf(new.rom)
        val disc = shape.disc
        val floorY = (stageH * 0.9f).toInt()
        val fresh = medium(svc, pal, new)
        val medH = minOf(floorY * 0.92f, stageW * 0.58f / fresh.ratio).toInt()
        val medW = (medH * fresh.ratio).toInt()
        val cx = (stageW * 0.6f).toInt()
        val freshTop = floorY - medH
        val stage = FrameLayout(svc).apply { clipChildren = false; clipToPadding = false }
        val showOld = old.rom != null && old.rom != new.rom || (old.rom == null && old.name != null)
        var leaning: Medium? = null
        var chip: View? = null
        val leftCx = (stageW * 0.16f).toInt()
        var oldTop = 0; var oldW = 0; var oldH = 0
        if (showOld) {
            val o = medium(svc, pal, old)
            val r = o.ratio
            oldH = minOf(medH * 0.55f, stageW * 0.24f / r).toInt(); oldW = (oldH * r).toInt()
            oldTop = floorY - oldH - b.px(8f)
            o.rotation = -8f; o.alpha = 0.4f
            if (android.os.Build.VERSION.SDK_INT >= 31) o.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(b.u * 0.6f, b.u * 0.6f, android.graphics.Shader.TileMode.DECAL))
            stage.addView(o, FrameLayout.LayoutParams(oldW, oldH).apply { leftMargin = leftCx - oldW / 2; topMargin = oldTop })
            leaning = o
            val c = LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Look.shape(svc, pixel, pal.tile, b.u * 2)
                setPadding(b.px(2.5f), b.px(1.2f), b.px(3f), b.px(1.2f))
                addView(ChangeViews.pauseMark(svc, b.px(4f)), LinearLayout.LayoutParams(b.px(4f), b.px(4f)))
                addView(ChangeViews.text(svc, t("Pausiert", "Paused"), 3.4f, pal.onSurface, true, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(1.5f) })
            }
            val chipW = b.px(26f)
            stage.addView(c, FrameLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = (leftCx - chipW / 2).coerceAtLeast(0); topMargin = oldTop + oldH + b.px(3f) })
            chip = c
        }
        // the stand: a soft shadow and a thin line in the accent colour
        val shadowW = (medW * 1.3f).toInt(); val shadowH = maxOf(b.px(3f), medH / 12)
        val shadow = View(svc).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
                gradientRadius = shadowW / 2f
                colors = intArrayOf(0x8C000000.toInt(), 0x00000000)
                setShape(android.graphics.drawable.GradientDrawable.OVAL)
            }
        }
        stage.addView(shadow, FrameLayout.LayoutParams(shadowW, shadowH).apply { leftMargin = cx - shadowW / 2; topMargin = floorY - shadowH / 2 })
        val acc = ChangeViews.accent(svc, pal)
        val lineW = (medW * 1.5f).toInt().coerceAtMost(stageW)
        val line = View(svc).apply {
            background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(acc and 0x00FFFFFF, acc, acc and 0x00FFFFFF))
            alpha = 0.55f
        }
        stage.addView(line, FrameLayout.LayoutParams(lineW, maxOf(2, svc.dp(2))).apply { leftMargin = (cx - lineW / 2).coerceAtLeast(0); topMargin = floorY })
        stage.addView(fresh, FrameLayout.LayoutParams(medW, medH).apply { leftMargin = cx - medW / 2; topMargin = freshTop })
        col.addView(stage, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = b.px(2f) })
        addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // the change: the old one lifts and drifts to the left into the background, the new one settles on the stand
        if (animate && ChangeViews.get(svc, m, "anim") == "slide") {
            val ease = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
            fresh.translationY = -stageH * 0.3f; fresh.alpha = 0f
            shadow.scaleX = 0.5f; shadow.alpha = 0.3f; line.alpha = 0.2f
            fun settle() {
                fresh.animate().translationY(0f).alpha(1f).setDuration(300).setInterpolator(ease).withEndAction {
                    buzz(svc)
                    line.animate().alpha(1f).setDuration(120).withEndAction { line.animate().alpha(0.55f).setDuration(400).start() }.start()
                    fresh.animate().translationY(-b.u * 1f).setDuration(70).withEndAction { fresh.animate().translationY(0f).setDuration(110).start() }.start()
                }.start()
                shadow.animate().scaleX(1f).alpha(1f).setDuration(300).setInterpolator(ease).start()
                if (disc) android.animation.ObjectAnimator.ofFloat(fresh, View.ROTATION, 0f, 720f).apply { duration = 1400; interpolator = android.view.animation.DecelerateInterpolator(2f) }.start()
            }
            val o = leaning
            if (o != null) {
                // starts where the new one will stand, full size and clear
                val sc = medH.toFloat() / oldH
                o.rotation = 0f; o.alpha = 1f; o.scaleX = sc; o.scaleY = sc
                o.translationX = (cx - leftCx).toFloat()
                o.translationY = (floorY - medH / 2f) - (oldTop + oldH / 2f)
                chip?.alpha = 0f
                o.post {
                    o.animate().translationX(0f).translationY(0f).rotation(-8f).scaleX(1f).scaleY(1f).alpha(0.4f).setDuration(380).setInterpolator(ease)
                        .withEndAction { chip?.animate()?.alpha(1f)?.setDuration(150)?.start() }.start()
                    o.postDelayed({ settle() }, 160)
                }
            } else fresh.post { settle() }
        } else if (disc && animate) fresh.post { android.animation.ObjectAnimator.ofFloat(fresh, View.ROTATION, 0f, 360f).apply { duration = 1000; interpolator = android.view.animation.DecelerateInterpolator(2f) }.start() }
    }
}
