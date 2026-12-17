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
        NES(0.78f), FAMICOM(1.18f), SNES(1.41f), SNES_US(1.41f), MD(0.82f), MD_JP(0.82f), SMS(1.12f), GG(0.97f),
        N64(1.2f), GB(0.86f), GBA(1.6f), DS(0.88f), HUCARD(1.55f), DISC(1f), UMD(0.9f), CART(0.88f)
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
        var label: Bitmap? = null; set(v) { field = v; small = null; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var small: Bitmap? = null
        val ratio: Float get() = shape.ratio

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            var w = MeasureSpec.getSize(wSpec); var h = MeasureSpec.getSize(hSpec)
            if (w / ratio > h) w = (h * ratio).toInt() else h = (w / ratio).toInt()
            setMeasuredDimension(w, h)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (look == 0) { paint(c, w, h); return }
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

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { small = null }

        private fun picture(c: Canvas, dst: RectF, radius: Float, circle: Boolean = false) {
            val bmp = label
            if (bmp == null) { p.color = darker(shell, 0.3f); if (circle) c.drawCircle(dst.centerX(), dst.centerY(), dst.width() / 2, p) else c.drawRoundRect(dst, radius, radius, p); return }
            val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val s = maxOf(dst.width() / bmp.width, dst.height() / bmp.height)
            val m = Matrix(); m.setScale(s, s)
            m.postTranslate(dst.left + (dst.width() - bmp.width * s) / 2, dst.top + (dst.height() - bmp.height * s) / 2)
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
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.91f); pt(0.88f, 0.91f); pt(0.8f, 1f); pt(0.2f, 1f); pt(0.12f, 0.91f); pt(0f, 0.91f); path.close()
                    body(path); ridges(c, w, h, listOf(0.06f, 0.12f, 0.18f), 0.07f, 0.93f)
                    window(c, w, h, 0.12f, 0.26f, 0.88f, 0.84f)
                }
                Shape.FAMICOM -> {
                    mv(0f, 0.12f); qd(0f, 0f, 0.08f, 0f); pt(0.92f, 0f); qd(1f, 0f, 1f, 0.12f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); window(c, w, h, 0.1f, 0.12f, 0.9f, 0.74f); ridges(c, w, h, listOf(0.82f, 0.88f), 0.1f, 0.9f)
                }
                Shape.SNES -> {
                    mv(0f, 0.18f); qd(0f, 0f, 0.12f, 0f); pt(0.3f, 0f); qd(0.36f, 0f, 0.39f, 0.07f); qd(0.43f, 0.14f, 0.5f, 0.14f)
                    qd(0.57f, 0.14f, 0.61f, 0.07f); qd(0.64f, 0f, 0.7f, 0f); pt(0.88f, 0f); qd(1f, 0f, 1f, 0.18f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); window(c, w, h, 0.12f, 0.22f, 0.88f, 0.72f); ridges(c, w, h, listOf(0.84f), 0.08f, 0.92f)
                }
                Shape.SNES_US -> {
                    rr(0f, 0f, 1f, 1f, 0.05f)
                    body(path); sideRidges(c, w, h, listOf(0.03f, 0.065f, 0.92f, 0.955f), 0.08f, 0.6f)
                    window(c, w, h, 0.14f, 0.1f, 0.86f, 0.66f); ridges(c, w, h, listOf(0.8f, 0.86f), 0.14f, 0.86f)
                }
                Shape.MD, Shape.MD_JP -> {
                    if (shape == Shape.MD_JP) { mv(0f, 0.1f); qd(0f, 0f, 0.12f, 0f); pt(0.88f, 0f); qd(1f, 0f, 1f, 0.1f) }
                    else { mv(0f, 0f); pt(1f, 0f) }
                    pt(1f, 0.12f); pt(0.95f, 0.15f); pt(0.95f, 1f); pt(0.05f, 1f); pt(0.05f, 0.15f); pt(0f, 0.12f); path.close()
                    body(path); ridges(c, w, h, listOf(0.035f, 0.07f), 0.05f, 0.95f)
                    window(c, w, h, 0.12f, 0.2f, 0.88f, 0.95f, frame = false)
                }
                Shape.SMS -> {
                    mv(0f, 0f); pt(1f, 0f); pt(1f, 0.2f); pt(0.94f, 0.2f); pt(0.94f, 1f); pt(0.06f, 1f); pt(0.06f, 0.2f); pt(0f, 0.2f); path.close()
                    body(path); ridges(c, w, h, listOf(0.06f, 0.12f), 0.05f, 0.95f)
                    window(c, w, h, 0.12f, 0.28f, 0.88f, 0.94f, frame = false)
                }
                Shape.GG -> {
                    rr(0f, 0f, 1f, 1f, 0.04f)
                    body(path); window(c, w, h, 0.1f, 0.08f, 0.9f, 0.66f, frame = false)
                    p.color = lighter(shell, 0.12f); c.drawRoundRect(RectF(0.28f * w, 0.76f * h, 0.72f * w, 0.86f * h), h * 0.03f, h * 0.03f, p)
                }
                Shape.N64 -> {
                    mv(0f, 0.33f); qd(0f, 0f, 0.3f, 0f); pt(0.7f, 0f); qd(1f, 0f, 1f, 0.33f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); sideRidges(c, w, h, listOf(0.07f, 0.11f, 0.89f, 0.93f), 0.38f, 0.94f)
                    window(c, w, h, 0.24f, 0.1f, 0.76f, 0.72f)
                }
                Shape.GB -> {
                    mv(0f, 0f); pt(0.84f, 0f); pt(1f, 0.13f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); ridges(c, w, h, listOf(0.06f), 0.08f, 0.74f)
                    window(c, w, h, 0.1f, 0.15f, 0.9f, 0.8f)
                    p.color = darker(shell, 0.2f)
                    val tri = Path(); tri.moveTo(0.42f * w, 0.86f * h); tri.lineTo(0.58f * w, 0.86f * h); tri.lineTo(0.5f * w, 0.94f * h); tri.close(); c.drawPath(tri, p)
                }
                Shape.GBA -> {
                    mv(0f, 0.25f); qd(0f, 0.05f, 0.1f, 0.03f); qd(0.5f, -0.05f, 0.9f, 0.03f); qd(1f, 0.05f, 1f, 0.25f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); window(c, w, h, 0.12f, 0.22f, 0.88f, 0.84f, frame = false)
                }
                Shape.DS -> {
                    mv(0f, 0f); pt(0.82f, 0f); pt(1f, 0.12f); pt(1f, 1f); pt(0f, 1f); path.close()
                    body(path); window(c, w, h, 0.1f, 0.14f, 0.9f, 0.74f, frame = false)
                    contacts(c, w, h, false, 0.84f, 0.95f, 0.1f, 0.9f, 7)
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
                    body(path); ridges(c, w, h, listOf(0.12f, 0.17f), 0.08f, 0.92f)
                    window(c, w, h, 0.1f, 0.24f, 0.9f, 0.86f)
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
        val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(b.px(5f), b.px(4f), b.px(5f), b.px(3f)) }

        // the stage: the medium above, the slot (or tray) in front of its foot
        val shape = shapeOf(new.rom)
        val stageH = (b.h * 0.62f).toInt()
        val medH = (stageH * 0.8f).toInt()
        val slotH = (stageH * 0.18f).toInt()
        // how deep it sits in the slot (Michel's screenshot 17.12.: visibly in, the label still whole)
        val sink = (medH * (if (shape == Shape.DISC || shape == Shape.UMD) 0.12f else 0.14f)).toInt()
        val stage = FrameLayout(svc).apply { clipChildren = false; clipToPadding = false }
        val fresh = medium(svc, pal, new)
        val gone = if (animate && old.rom != null && old.rom != new.rom) medium(svc, pal, old) else null
        val medLp = { FrameLayout.LayoutParams(WRAP, medH, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = stageH - slotH - medH + sink } }
        gone?.let { stage.addView(it, medLp()) }
        stage.addView(fresh, medLp())
        val slotW = (medH * shape.ratio * 1.3f).toInt().coerceIn((b.w * 0.3f).toInt(), (b.w * 0.7f).toInt())
        stage.addView(FrameLayout(svc).apply {
            background = Look.shape(svc, pixel, 0xFF14171F.toInt(), b.u * 2.5f, maxOf(1, svc.dp(1)), 0xFF3A3F4C.toInt())
            elevation = b.u
            addView(View(svc).apply { background = Look.shape(svc, pixel, 0xFF05060A.toInt(), b.u) },
                FrameLayout.LayoutParams((slotW * 0.76f).toInt(), maxOf(2, slotH / 5), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = slotH / 4 })
        }, FrameLayout.LayoutParams(slotW, slotH, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        col.addView(stage, LinearLayout.LayoutParams(MATCH, stageH))

        // below: the logo (or name) and the details
        val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(ChangeViews.logoAt(svc, pal, m, b, new, (b.w * 0.4f).toInt(), (b.h * 0.15f).toInt(), Gravity.CENTER_VERTICAL or Gravity.START, 6.5f, false),
            LinearLayout.LayoutParams(0, (b.h * 0.17f).toInt(), 1f))
        if (ChangeViews.on(svc, m, "info")) {
            val info = ChangeViews.text(svc, "", 3.6f, pal.onSurfaceVariant, false, b, 3).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            fun fill() {
                val parts = mutableListOf<String>()
                (ChangeViews.systemName(new.rom) ?: Apps.platform(new.pkg) ?: Apps.label(svc, new.pkg)).let { parts += it }
                val min = new.rom?.let { CocoonSync.statsOfRom(svc, it, 0) { fill() } }?.second ?: 0
                if (min > 0) parts += if (min >= 60) t("${min / 60} h ${min % 60} min gespielt", "${min / 60} h ${min % 60} min played") else t("$min min gespielt", "$min min played")
                if (old.name != null) parts += t("ersetzt ${old.name} (pausiert)", "replaces ${old.name} (paused)")
                info.text = parts.joinToString("\n")
            }
            fill()
            row.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) })
        addView(col, FrameLayout.LayoutParams(MATCH, MATCH))

        // the change: the old medium rises out, the new one comes down into the slot and clicks
        if (animate && ChangeViews.get(svc, m, "anim") == "slide") {
            val up = -(stageH + b.px(10f)).toFloat()
            fresh.translationY = up
            fun insert() {
                fresh.animate().translationY(0f).setDuration(340).setInterpolator(android.view.animation.AccelerateInterpolator(1.4f))
                    .withEndAction {
                        buzz(svc)
                        // a small bounce as it seats
                        fresh.animate().translationY(-b.u * 1.2f).setDuration(70).withEndAction { fresh.animate().translationY(0f).setDuration(90).start() }.start()
                    }.start()
            }
            if (gone != null) {
                gone.post { gone.animate().translationY(up).alpha(0.2f).setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator(1.4f))
                    .withEndAction { gone.visibility = View.GONE; insert() }.start() }
            } else fresh.post { insert() }
        }
    }
}
