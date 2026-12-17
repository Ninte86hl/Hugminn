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
    /** How the medium is drawn: a cartridge, card or disc of one system's outline (no names, no logos). */
    enum class Shape(val ratio: Float) {
        // outlines and proportions after the physical-media pictures of the XMB theme for ES-DE (Michel 17.12.), drawn anew
        NES(0.88f), FAMICOM(1.52f), SNES(1.44f), SNES_US(1.44f), MD(1.53f), MD_JP(1.49f), SMS(1.53f), GG(1f),
        N64(1.53f), GB(0.88f), GBA(1.69f), DS(0.96f), HUCARD(1.57f), DISC(1f), UMD(0.94f), CART(0.88f)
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
            "gb", "gbc" -> Shape.GB
            "gba" -> Shape.GBA
            "nds", "3ds", "n3ds", "ndsi", "switch", "psvita", "vita" -> Shape.DS
            "pcengine", "pce", "tg16", "supergrafx", "sg1000", "segasg1000" -> Shape.HUCARD
            "psp" -> Shape.UMD
            "psx", "ps1", "ps2", "ps3", "saturn", "dreamcast", "dc", "segacd", "megacd", "pcenginecd", "tgcd", "3do", "neogeocd",
            "gc", "gamecube", "wii", "wiiu", "xbox", "xbox360", "pcfx", "cdi", "naomi", "atomiswave" -> Shape.DISC
            else -> Shape.CART
        }
    }

    /** The colour of the system's media. */
    private fun systemShell(rom: String?, s: Shape): Int = when (dir(rom)) {
        "gbc" -> 0xFF4A4C56.toInt()
        "3ds", "n3ds" -> 0xFF2E3038.toInt()
        "switch" -> 0xFFD6D8DE.toInt()
        "supergrafx", "pcengine", "pce" -> 0xFFD8D9DD.toInt()
        "tg16" -> 0xFFC9CBD1.toInt()
        "sega32x" -> 0xFF1E1F24.toInt()
        else -> when (s) {
            Shape.NES -> 0xFF8E8E93.toInt(); Shape.FAMICOM -> 0xFFB8443E.toInt()
            Shape.SNES, Shape.SNES_US -> 0xFFA2A3AB.toInt()
            Shape.MD, Shape.MD_JP, Shape.SMS, Shape.GG -> 0xFF1E1F24.toInt()
            Shape.N64 -> 0xFF4C4E55.toInt(); Shape.GB -> 0xFF909196.toInt(); Shape.GBA -> 0xFF5A5C64.toInt()
            Shape.DS -> 0xFF3B3D45.toInt(); Shape.HUCARD -> 0xFFD8D9DD.toInt()
            Shape.DISC -> 0xFF2A2B30.toInt(); Shape.UMD -> 0xFF2E3038.toInt(); Shape.CART -> 0xFF3B3F4A.toInt()
        }
    }

    /**
     * One medium: the system's outline in [shell] colour with a light upper edge, a few ridges, the cover in the label
     * window (Michel 17.12., a mix of flat silhouettes and detail). [look] 0 smooth, 1 pixel, 2 dot matrix (drawn small
     * and rastered, like the CC's icons).
     */
    class Medium(ctx: android.content.Context, val shape: Shape, var shell: Int, val look: Int) : View(ctx) {
        var label: Bitmap? = null; set(v) { field = v; small = null; cache = null; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var small: Bitmap? = null
        val ratio: Float get() = shape.ratio

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            var w = MeasureSpec.getSize(wSpec); var h = MeasureSpec.getSize(hSpec)
            if (w / ratio > h) w = (h * ratio).toInt() else h = (w / ratio).toInt()
            setMeasuredDimension(w, h)
        }

        private var cache: Bitmap? = null
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (width <= 0 || height <= 0) return
            // drawn once into a picture, then only that is moved (Michel 17.12.: the animation stuttered)
            if (look == 0) {
                val b = cache?.takeIf { it.width == width && it.height == height }
                    ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { paint(Canvas(it), w, h); cache = it }
                c.drawBitmap(b, 0f, 0f, null); return
            }
            // pixel / dots: drawn on a small grid, each cell shown as a square or a dot
            val n = 40
            val gw = n; val gh = maxOf(8, (n / ratio).toInt())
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

        private fun picture(c: Canvas, dst: RectF, radius: Float, circle: Boolean = false) {
            val bmp = label
            if (bmp == null) { p.color = darker(shell, 0.3f); if (circle) c.drawCircle(dst.centerX(), dst.centerY(), dst.width() / 2, p) else c.drawRoundRect(dst, radius, radius, p); return }
            val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val s = maxOf(dst.width() / bmp.width, dst.height() / bmp.height)
            val m = Matrix(); m.setScale(s, s)
            // the cover's top stays (its title is there), cut at the foot; discs centred
            m.postTranslate(dst.left + (dst.width() - bmp.width * s) / 2, if (circle) dst.top + (dst.height() - bmp.height * s) / 2 else dst.top)
            sh.setLocalMatrix(m)
            p.shader = sh; p.color = 0xFFFFFFFF.toInt()
            if (circle) c.drawCircle(dst.centerX(), dst.centerY(), dst.width() / 2, p) else c.drawRoundRect(dst, radius, radius, p)
            p.shader = null
        }

        /** The label window: a darker frame (light on dark shells) and the cover inside. */
        private fun window(c: Canvas, w: Float, h: Float, l: Float, t: Float, r: Float, b: Float, frame: Boolean = true) {
            val box = RectF(l * w, t * h, r * w, b * h)
            val rad = minOf(w, h) * 0.03f
            if (frame) {
                p.color = if (dark(shell)) lighter(shell, 0.12f) else darker(shell, 0.18f)
                c.drawRoundRect(box, rad * 1.4f, rad * 1.4f, p)
                val i = minOf(w, h) * 0.025f
                box.inset(i, i)
            }
            picture(c, box, rad)
        }

        private fun trim() = if (dark(shell)) lighter(shell, 0.14f) else darker(shell, 0.16f)
        /** Small notches along both side edges (SNES, Master System). */
        private fun ticks(c: Canvas, w: Float, h: Float, ys: List<Float>) {
            p.color = trim(); val t = maxOf(1f, h * 0.015f)
            ys.forEach { y -> c.drawRect(0f, y * h, w * 0.025f, y * h + t, p); c.drawRect(w * 0.975f, y * h, w, y * h + t, p) }
        }
        private fun arrow(c: Canvas, w: Float, h: Float, cx: Float, top: Float, size: Float) {
            p.color = trim()
            val s = size * minOf(w, h); val tri = Path()
            tri.moveTo(cx * w - s, top * h); tri.lineTo(cx * w + s, top * h); tri.lineTo(cx * w, top * h + s * 0.9f); tri.close(); c.drawPath(tri, p)
        }
        private fun ridges(c: Canvas, w: Float, h: Float, ys: List<Float>, l: Float, r: Float) {
            p.color = if (dark(shell)) lighter(shell, 0.1f) else darker(shell, 0.14f)
            val t = maxOf(1f, h * 0.018f)
            ys.forEach { y -> c.drawRect(l * w, y * h, r * w, y * h + t, p) }
        }
        private fun sideRidges(c: Canvas, w: Float, h: Float, xs: List<Float>, top: Float, bottom: Float) {
            p.color = if (dark(shell)) lighter(shell, 0.1f) else darker(shell, 0.14f)
            val t = maxOf(1f, w * 0.018f)
            xs.forEach { x -> c.drawRect(x * w, top * h, x * w + t, bottom * h, p) }
        }
        private fun contacts(c: Canvas, w: Float, h: Float, vertical: Boolean, a: Float, b: Float, from: Float, to: Float, n: Int) {
            p.color = 0xFFB8A050.toInt()
            val step = (to - from) / n
            for (i in 0 until n) {
                val s0 = from + i * step + step * 0.2f; val s1 = from + (i + 1) * step - step * 0.2f
                if (vertical) c.drawRect(a * w, s0 * h, b * w, s1 * h, p) else c.drawRect(s0 * w, a * h, s1 * w, b * h, p)
            }
        }

        private fun body(path: Path) {
            p.color = shell
            val c = cv!!
            c.drawPath(path, p)
            // a light upper edge, a little shade below
            p.shader = android.graphics.LinearGradient(0f, 0f, 0f, hh, intArrayOf(0x38FFFFFF, 0x00FFFFFF, 0x00000000, 0x2E000000), floatArrayOf(0f, 0.25f, 0.7f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path, p)
            p.shader = null
            if (dark(shell)) { p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, ww * 0.012f); p.color = lighter(shell, 0.16f); c.drawPath(path, p); p.style = Paint.Style.FILL }
        }
        private var cv: Canvas? = null; private var ww = 0f; private var hh = 0f

        private fun paint(c: Canvas, w: Float, h: Float) {
            cv = c; ww = w; hh = h
            p.style = Paint.Style.FILL
            val path = Path()
            fun pt(x: Float, y: Float) = path.lineTo(x * w, y * h)
            fun mv(x: Float, y: Float) = path.moveTo(x * w, y * h)
            fun qd(x1: Float, y1: Float, x: Float, y: Float) = path.quadTo(x1 * w, y1 * h, x * w, y * h)
            fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) = path.addRoundRect(RectF(l * w, t * h, r * w, b * h), rad * minOf(w, h), rad * minOf(w, h), Path.Direction.CW)
            when (shape) {
                Shape.NES -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.86f); pt(0.93f, 0.86f); pt(0.93f, 1f); pt(0.07f, 1f); pt(0.07f, 0.86f); pt(0f, 0.86f); path.close()
                    body(path); window(c, w, h, 0.25f, 0.06f, 0.75f, 0.68f)
                    arrow(c, w, h, 0.5f, 0.75f, 0.07f)
                }
                Shape.FAMICOM -> {
                    mv(0f, 0.1f); qd(0f, 0f, 0.07f, 0f); pt(0.93f, 0f); qd(1f, 0f, 1f, 0.1f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); window(c, w, h, 0.08f, 0.1f, 0.92f, 0.84f, frame = false)
                }
                Shape.SNES, Shape.SNES_US -> {
                    rr(0f, 0f, 1f, 1f, 0.03f)
                    body(path)
                    ticks(c, w, h, listOf(0.08f, 0.12f, 0.16f))
                    window(c, w, h, 0.11f, 0.07f, 0.89f, 0.47f)
                    p.color = trim(); c.drawRoundRect(RectF(0.28f * w, 0.59f * h, 0.72f * w, 0.63f * h), h * 0.02f, h * 0.02f, p)
                    c.drawCircle(0.065f * w, 0.9f * h, h * 0.025f, p); c.drawCircle(0.935f * w, 0.9f * h, h * 0.025f, p)
                }
                Shape.MD, Shape.SMS -> {
                    rr(0f, 0f, 1f, 1f, 0.02f)
                    body(path)
                    p.color = trim(); c.drawRoundRect(RectF(0.05f * w, 0.06f * h, 0.95f * w, 0.17f * h), h * 0.03f, h * 0.03f, p)
                    if (shape == Shape.SMS) ticks(c, w, h, listOf(0.25f, 0.3f))
                    window(c, w, h, 0.08f, 0.25f, 0.92f, 0.92f, frame = false)
                }
                Shape.MD_JP -> {
                    mv(0f, 0.12f); qd(0f, 0f, 0.08f, 0f); pt(0.92f, 0f); qd(1f, 0f, 1f, 0.12f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); window(c, w, h, 0.17f, 0.05f, 0.83f, 0.85f)
                }
                Shape.GG -> {
                    mv(0f, 0.1f); qd(0f, 0f, 0.1f, 0f); pt(0.84f, 0f); pt(0.84f, 0.08f); pt(1f, 0.08f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    p.color = trim(); c.drawRect(0.29f * w, 0.07f * h, 0.66f * w, 0.09f * h, p); c.drawRect(0.29f * w, 0.12f * h, 0.66f * w, 0.14f * h, p)
                    window(c, w, h, 0.08f, 0.21f, 0.92f, 0.92f, frame = false)
                }
                Shape.N64 -> {
                    mv(0f, 0.2f); qd(0f, 0.1f, 0.06f, 0.08f); pt(0.22f, 0.03f); qd(0.3f, 0f, 0.35f, 0f); pt(0.65f, 0f); qd(0.7f, 0f, 0.78f, 0.03f)
                    pt(0.94f, 0.08f); qd(1f, 0.1f, 1f, 0.2f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    p.color = trim(); val t = maxOf(1f, w * 0.015f)
                    c.drawRect(0.22f * w, 0.04f * h, 0.22f * w + t, h, p); c.drawRect(0.78f * w - t, 0.04f * h, 0.78f * w, h, p)
                    window(c, w, h, 0.3f, 0.08f, 0.7f, 0.88f)
                }
                Shape.GB -> {
                    mv(0f, 0f); pt(0.86f, 0f); pt(1f, 0.12f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path)
                    p.color = trim(); c.drawRoundRect(RectF(0.11f * w, 0.05f * h, 0.86f * w, 0.17f * h), h * 0.06f, h * 0.06f, p)
                    window(c, w, h, 0.08f, 0.22f, 0.89f, 0.85f)
                    arrow(c, w, h, 0.5f, 0.88f, 0.06f)
                }
                Shape.GBA -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.18f); pt(0.97f, 0.18f); pt(0.97f, 1f); pt(0.03f, 1f); pt(0.03f, 0.18f); pt(0f, 0.18f); path.close()
                    body(path); window(c, w, h, 0.15f, 0.26f, 0.85f, 0.86f)
                }
                Shape.DS -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 1f); pt(0.11f, 1f); pt(0f, 0.89f); path.close()
                    body(path); window(c, w, h, 0.07f, 0.07f, 0.93f, 0.84f, frame = false)
                }
                Shape.HUCARD -> {
                    rr(0f, 0f, 1f, 1f, 0.07f)
                    body(path); window(c, w, h, 0.07f, 0.1f, 0.8f, 0.9f, frame = false)
                    contacts(c, w, h, true, 0.86f, 0.95f, 0.1f, 0.9f, 8)
                }
                Shape.DISC -> {
                    val cx = w / 2; val cy = h / 2; val r = minOf(w, h) / 2
                    p.color = shell; c.drawCircle(cx, cy, r, p)
                    picture(c, RectF(cx - r * 0.95f, cy - r * 0.95f, cx + r * 0.95f, cy + r * 0.95f), 0f, circle = true)
                    p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h, intArrayOf(0x30FFFFFF, 0x00FFFFFF, 0x24000000), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
                    c.drawCircle(cx, cy, r * 0.95f, p); p.shader = null
                    p.color = 0xFFD4D6DC.toInt(); c.drawCircle(cx, cy, r * 0.3f, p)
                    p.color = 0xFF14171F.toInt(); c.drawCircle(cx, cy, r * 0.13f, p)
                }
                Shape.UMD -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.58f); qd(1f, 1f, 0.5f, 1f); qd(0f, 1f, 0f, 0.58f); path.close()
                    body(path)
                    val cx = w / 2; val cy = h * 0.56f; val r = w * 0.36f
                    picture(c, RectF(cx - r, cy - r, cx + r, cy + r), 0f, circle = true)
                    p.color = 0xFF14171F.toInt(); c.drawCircle(cx, cy, r * 0.18f, p)
                }
                Shape.CART -> {
                    rr(0f, 0.06f, 1f, 1f, 0.05f)
                    body(path); window(c, w, h, 0.12f, 0.16f, 0.88f, 0.8f)
                }
            }
            cv = null
        }
    }

    private fun dark(c: Int) = android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c) < 3 * 70
    private fun lighter(c: Int, f: Float) = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) + (255 - android.graphics.Color.red(c)) * f).toInt(),
        (android.graphics.Color.green(c) + (255 - android.graphics.Color.green(c)) * f).toInt(),
        (android.graphics.Color.blue(c) + (255 - android.graphics.Color.blue(c)) * f).toInt())
    private fun darker(c: Int, f: Float) = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) * (1 - f)).toInt(), (android.graphics.Color.green(c) * (1 - f)).toInt(), (android.graphics.Color.blue(c) * (1 - f)).toInt())

    /** A medium for a game, its cover fetched in the background (always drawn, for one look across all games). */
    private fun medium(svc: HugminnService, pal: Palette, g: ChangeViews.Game): Medium {
        val shape = shapeOf(g.rom)
        val accent = ChangeViews.get(svc, ChangeViews.Mode.RUNE, "shell") == "accent"
        val look = when { pal.dots -> 2; Look.pixel(svc) -> 1; else -> 0 }
        val med = Medium(svc, shape, if (accent) ChangeViews.accent(svc, pal) else systemShell(g.rom, shape), look)
        fun load() {
            val rom = g.rom
            if (rom == null) {
                runCatching { med.label = svc.packageManager.getApplicationIcon(g.pkg).let { d -> Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, 192, 192); d.draw(Canvas(it)) } } }
                return
            }
            for (k in listOf("cover", "icon")) CocoonArt.artForRom(svc, rom, k) { load() }?.let { med.label = it; return }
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
        val disc = shape == Shape.DISC
        val floorY = (stageH * 0.9f).toInt()
        val medH = minOf(floorY * 0.92f, stageW * 0.58f / shape.ratio).toInt()
        val medW = (medH * shape.ratio).toInt()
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
            val r = o.shape.ratio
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
        val fresh = medium(svc, pal, new)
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
