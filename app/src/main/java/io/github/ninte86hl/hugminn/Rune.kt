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
 * the new one slides in and clicks home. The medium is the system's kind (cartridge, disc in a tray, card, UMD),
 * drawn as a plain shape – no console's own design – with the game's cover or icon as its label; a photo of the
 * real medium (ES-DE "physicalmedia") is shown instead when there is one.
 */
object Rune {
    enum class Kind { CART, DISC, CARD, UMD }

    private fun dir(rom: String?) = rom?.substringBeforeLast('/', "")?.substringAfterLast('/')?.lowercase() ?: ""

    fun kindOf(rom: String?): Kind = when (dir(rom)) {
        "psx", "ps1", "ps2", "ps3", "saturn", "dreamcast", "dc", "segacd", "megacd", "pcenginecd", "tgcd", "3do", "neogeocd",
        "gc", "gamecube", "wii", "wiiu", "xbox", "xbox360", "pcfx", "cdi", "naomi" -> Kind.DISC
        "psp" -> Kind.UMD
        "pcengine", "pce", "tg16", "supergrafx", "nds", "3ds", "n3ds", "ndsi", "switch", "psvita", "vita", "sg1000", "segasg1000" -> Kind.CARD
        else -> Kind.CART
    }

    /** The usual colour of the system's media (a plain grey where it varies). */
    private fun systemShell(rom: String?, kind: Kind): Int = when (dir(rom)) {
        "nes", "famicom" -> 0xFF8E8E92.toInt()
        "snes", "sfc", "superfamicom", "snesmsu1", "snes-msu1" -> 0xFF9A9BA3.toInt()
        "n64" -> 0xFF4A4C52.toInt()
        "gb", "gbc" -> 0xFF8F9095.toInt()
        "gba" -> 0xFF5A5C66.toInt()
        "genesis", "megadrive", "md", "sega32x", "mastersystem", "sms", "gamegear", "gg" -> 0xFF1E1F24.toInt()
        "pcengine", "pce", "tg16", "supergrafx" -> 0xFFD8D9DD.toInt()
        "nds", "3ds", "n3ds", "switch", "psvita", "vita" -> 0xFF3A3C44.toInt()
        "neogeo" -> 0xFF2A2B30.toInt()
        else -> when (kind) { Kind.DISC -> 0xFFC9CCD4.toInt(); Kind.UMD -> 0xFF2E3038.toInt(); Kind.CARD -> 0xFF3A3C44.toInt(); Kind.CART -> 0xFF3B3F4A.toInt() }
    }

    /** One medium: the shape in [shell] colour, the label picture inside; or the medium's own photo. */
    class Medium(ctx: android.content.Context, val kind: Kind, var shell: Int, val pixel: Boolean) : View(ctx) {
        var label: Bitmap? = null; set(v) { field = v; invalidate() }
        var photo: Bitmap? = null; set(v) { field = v; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val r = RectF()

        /** Width : height of the whole shape. */
        val ratio: Float get() = photo?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: when (kind) { Kind.CART -> 0.88f; Kind.DISC -> 1f; Kind.CARD -> 1.15f; Kind.UMD -> 0.9f }

        override fun onMeasure(wSpec: Int, hSpec: Int) {
            var w = MeasureSpec.getSize(wSpec); var h = MeasureSpec.getSize(hSpec)
            if (w / ratio > h) w = (h * ratio).toInt() else h = (w / ratio).toInt()
            setMeasuredDimension(w, h)
        }

        private fun rad(x: Float) = if (pixel) x * 0.25f else x

        private fun drawPicture(c: Canvas, bmp: Bitmap, dst: RectF, radius: Float, circle: Boolean = false) {
            val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            // centre crop
            val s = maxOf(dst.width() / bmp.width, dst.height() / bmp.height)
            val m = Matrix(); m.setScale(s, s)
            m.postTranslate(dst.left + (dst.width() - bmp.width * s) / 2, dst.top + (dst.height() - bmp.height * s) / 2)
            sh.setLocalMatrix(m)
            p.shader = sh
            if (circle) c.drawCircle(dst.centerX(), dst.centerY(), dst.width() / 2, p) else c.drawRoundRect(dst, radius, radius, p)
            p.shader = null
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            p.style = Paint.Style.FILL
            photo?.let { ph ->
                val s = minOf(w / ph.width, h / ph.height)
                val dw = ph.width * s; val dh = ph.height * s
                c.drawBitmap(ph, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), p)
                return
            }
            val lab = label
            val dark = 0xFF14171F.toInt()
            when (kind) {
                Kind.CART -> {
                    // the body with a grip ridge on top, the label inset in the upper two thirds
                    p.color = shell
                    path.reset(); r.set(0f, h * 0.06f, w, h); path.addRoundRect(r, rad(w * 0.05f), rad(w * 0.05f), Path.Direction.CW); c.drawPath(path, p)
                    p.color = lighter(shell, 0.12f)
                    r.set(-w * 0.0f, 0f, w, h * 0.12f); c.drawRoundRect(r, rad(h * 0.06f), rad(h * 0.06f), p)
                    for (i in 0..4) { p.color = darker(shell, 0.18f); r.set(w * 0.08f, h * (0.84f + i * 0.028f), w * 0.92f, h * (0.85f + i * 0.028f)); c.drawRect(r, p) }
                    val d = RectF(w * 0.1f, h * 0.18f, w * 0.9f, h * 0.78f)
                    if (lab != null) drawPicture(c, lab, d, rad(w * 0.025f)) else { p.color = darker(shell, 0.25f); c.drawRoundRect(d, rad(w * 0.025f), rad(w * 0.025f), p) }
                }
                Kind.DISC -> {
                    val cx = w / 2; val cy = h / 2; val rr = minOf(w, h) / 2
                    p.color = 0xFFC9CCD4.toInt(); c.drawCircle(cx, cy, rr, p)
                    val d = RectF(cx - rr * 0.9f, cy - rr * 0.9f, cx + rr * 0.9f, cy + rr * 0.9f)
                    if (lab != null) drawPicture(c, lab, d, 0f, circle = true) else { p.color = shell; c.drawCircle(cx, cy, rr * 0.9f, p) }
                    p.color = 0xFFC9CCD4.toInt(); c.drawCircle(cx, cy, rr * 0.26f, p)
                    p.color = dark; c.drawCircle(cx, cy, rr * 0.16f, p)
                }
                Kind.CARD -> {
                    p.color = shell
                    r.set(0f, 0f, w, h); c.drawRoundRect(r, rad(w * 0.07f), rad(w * 0.07f), p)
                    val d = RectF(w * 0.08f, h * 0.08f, w * 0.92f, h * 0.76f)
                    if (lab != null) drawPicture(c, lab, d, rad(w * 0.04f)) else { p.color = darker(shell, 0.25f); c.drawRoundRect(d, rad(w * 0.04f), rad(w * 0.04f), p) }
                    p.color = 0xFFB8A050.toInt()
                    for (i in 0..7) { r.set(w * (0.12f + i * 0.1f), h * 0.84f, w * (0.18f + i * 0.1f), h * 0.94f); c.drawRect(r, p) }
                }
                Kind.UMD -> {
                    // flat top, round bottom; the disc seen through the window
                    p.color = shell
                    path.reset()
                    path.moveTo(0f, 0f); path.lineTo(w, 0f); path.lineTo(w, h * 0.6f)
                    path.quadTo(w, h, w * 0.5f, h); path.quadTo(0f, h, 0f, h * 0.6f); path.close()
                    c.drawPath(path, p)
                    val cx = w / 2; val cy = h * 0.56f; val rr = w * 0.36f
                    val d = RectF(cx - rr, cy - rr, cx + rr, cy + rr)
                    if (lab != null) drawPicture(c, lab, d, 0f, circle = true) else { p.color = 0xFFC9CCD4.toInt(); c.drawCircle(cx, cy, rr, p) }
                    p.color = dark; c.drawCircle(cx, cy, rr * 0.18f, p)
                }
            }
        }
    }

    private fun lighter(c: Int, f: Float) = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) + (255 - android.graphics.Color.red(c)) * f).toInt(),
        (android.graphics.Color.green(c) + (255 - android.graphics.Color.green(c)) * f).toInt(),
        (android.graphics.Color.blue(c) + (255 - android.graphics.Color.blue(c)) * f).toInt())
    private fun darker(c: Int, f: Float) = android.graphics.Color.rgb(
        (android.graphics.Color.red(c) * (1 - f)).toInt(), (android.graphics.Color.green(c) * (1 - f)).toInt(), (android.graphics.Color.blue(c) * (1 - f)).toInt())

    /** A medium for a game, its label and photo fetched in the background. */
    private fun medium(svc: HugminnService, pal: Palette, g: ChangeViews.Game): Medium {
        val kind = kindOf(g.rom)
        val accent = ChangeViews.get(svc, ChangeViews.Mode.RUNE, "shell") == "accent"
        val med = Medium(svc, kind, if (accent) ChangeViews.accent(svc, pal) else systemShell(g.rom, kind), Look.pixel(svc))
        fun load() {
            val rom = g.rom
            if (rom == null) {
                runCatching { med.label = (svc.packageManager.getApplicationIcon(g.pkg)).let { d -> android.graphics.Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, 192, 192); d.draw(Canvas(it)) } } }
                return
            }
            CocoonArt.artForRom(svc, rom, "media") { load() }?.let { med.photo = it; med.requestLayout(); return }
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
        val kind = kindOf(new.rom)
        val stageH = (b.h * 0.62f).toInt()
        val medH = (stageH * 0.84f).toInt()
        val slotH = (stageH * 0.2f).toInt()
        val sink = (medH * (if (kind == Kind.DISC) 0.08f else 0.22f)).toInt() // how deep it sits in the slot
        val stage = FrameLayout(svc).apply { clipChildren = false; clipToPadding = false }
        val fresh = medium(svc, pal, new)
        val gone = if (animate && old.rom != null && old.rom != new.rom) medium(svc, pal, old) else null
        val medLp = { FrameLayout.LayoutParams(WRAP, medH, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = stageH - slotH - medH + sink } }
        gone?.let { stage.addView(it, medLp()) }
        stage.addView(fresh, medLp())
        val slotW = (b.w * (if (kind == Kind.DISC) 0.5f else 0.46f)).toInt()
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
            val info = ChangeViews.text(svc, "", 3.8f, pal.onSurfaceVariant, false, b, 2).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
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
