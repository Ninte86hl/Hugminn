package io.github.ninte86hl.hugminn

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * Rune – the third look of the game-change question (Michel 17.12., final): the running game on the left (40 %),
 * the new one on the right (60 %), each with its logo and its picture standing on a shiny line with a reflection,
 * like the app list. The picture is Cocoon's icon; with ES-DE the photo of the real cartridge or disc
 * (physicalmedia) when there is one, else the icon, else the cover. Nothing of Hugminn's own is drawn as a medium.
 */
object Rune {
    private fun dir(rom: String?) = rom?.substringBeforeLast('/', "")?.substringAfterLast('/')?.lowercase() ?: ""
    private val discs = setOf("psx", "ps1", "ps2", "ps3", "saturn", "dreamcast", "dc", "segacd", "megacd", "pcenginecd", "tgcd", "3do",
        "neogeocd", "gc", "gamecube", "wii", "wiiu", "xbox", "xbox360", "pcfx", "cdi", "naomi", "atomiswave", "psp")

    /**
     * A game's picture standing on a line, its reflection below fading out. [photo]: a cut-out photo (kept as it is),
     * else an icon or cover (round corners). [spin] turns it (a disc when it settles); the reflection turns along.
     */
    class Shown(ctx: android.content.Context, private val lineColor: Int, private val size: Float = 1f) : View(ctx) {
        var bitmap: Bitmap? = null; set(v) { field = v; face = null; invalidate() }
        var photo = false
        var spin = 0f; set(v) { field = v; invalidate() }
        var glow = 0f; set(v) { field = v; invalidate() }
        private var face: Bitmap? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        private val faceArea = RectF()
        /** Where the picture stands: the top 72 % of the view; the rest is the reflection. */
        val floorFrac = 0.72f

        private fun layoutFace(): RectF? {
            val b = bitmap ?: return null
            val w = width.toFloat(); val h = height * floorFrac
            val s = minOf(w * 0.94f / b.width, h * 0.96f / b.height) * size
            val fw = b.width * s; val fh = b.height * s
            faceArea.set((w - fw) / 2, h - fh, (w + fw) / 2, h)
            return faceArea
        }

        /** The picture once at its size, with round corners unless it is a photo – then only moved and turned. */
        private fun face(r: RectF): Bitmap? {
            val b = bitmap ?: return null
            face?.takeIf { it.width == r.width().toInt().coerceAtLeast(1) && it.height == r.height().toInt().coerceAtLeast(1) }?.let { return it }
            val fw = r.width().toInt().coerceAtLeast(1); val fh = r.height().toInt().coerceAtLeast(1)
            val out = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val sh = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(Matrix().apply { setScale(fw.toFloat() / b.width, fh.toFloat() / b.height) })
            val q = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = sh }
            val rad = if (photo) 0f else minOf(fw, fh) * 0.12f
            c.drawRoundRect(RectF(0f, 0f, fw.toFloat(), fh.toFloat()), rad, rad, q)
            face = out
            return out
        }

        override fun onDraw(c: Canvas) {
            val r = layoutFace() ?: return
            val f = face(r) ?: return
            val floor = height * floorFrac
            // the shiny line
            val lw = width * 0.96f
            p.shader = LinearGradient((width - lw) / 2, 0f, (width + lw) / 2, 0f, intArrayOf(lineColor and 0x00FFFFFF, lineColor, lineColor and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            p.alpha = (140 + 115 * glow).toInt().coerceIn(0, 255)
            c.drawRect((width - lw) / 2, floor, (width + lw) / 2, floor + maxOf(2f, height * 0.006f), p)
            p.shader = null; p.alpha = 255
            // the reflection: mirrored at the line, fading out downwards
            val save = c.saveLayer(0f, floor, width.toFloat(), height.toFloat(), null)
            c.save()
            c.scale(1f, -1f, 0f, floor)
            c.rotate(spin, r.centerX(), r.centerY())
            p.alpha = 90
            c.drawBitmap(f, r.left, r.top, p)
            p.alpha = 255
            c.restore()
            fade.shader = LinearGradient(0f, floor, 0f, height.toFloat(), 0xFFFFFFFF.toInt(), 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawRect(0f, floor, width.toFloat(), height.toFloat(), fade)
            c.restoreToCount(save)
            // the picture
            c.save(); c.rotate(spin, r.centerX(), r.centerY())
            c.drawBitmap(f, r.left, r.top, p)
            c.restore()
        }

        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { face = null }
    }

    /** Fills [shown] with the game's picture (fetched in the background): photo, icon, cover, app icon. */
    private fun load(svc: HugminnService, g: ChangeViews.Game, shown: Shown, photos: Boolean) {
        val rom = g.rom
        if (rom == null) {
            runCatching { shown.bitmap = svc.packageManager.getApplicationIcon(g.pkg).let { d -> Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, 256, 256); d.draw(Canvas(it)) } } }
            return
        }
        if (photos) CocoonArt.artForRom(svc, rom, "media") { svc.ui.post { load(svc, g, shown, photos) } }?.let { shown.photo = true; shown.bitmap = it; return }
        for (k in listOf("icon", "cover")) {
            val b = CocoonArt.artForRom(svc, rom, k) { svc.ui.post { load(svc, g, shown, photos) } } ?: continue
            shown.photo = false; shown.bitmap = b; return
        }
        if (shown.bitmap == null) runCatching { shown.bitmap = svc.packageManager.getApplicationIcon(g.pkg).let { d -> Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { d.setBounds(0, 0, 256, 256); d.draw(Canvas(it)) } } }
    }

    private fun buzz(svc: HugminnService) = runCatching {
        val vib = if (android.os.Build.VERSION.SDK_INT >= 31) svc.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") svc.getSystemService(android.os.Vibrator::class.java)
        vib?.vibrate(android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_HEAVY_CLICK))
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    /** One side: logo, details (system, play time – each on or off), the picture with its reflection. */
    private class Side(val view: LinearLayout, val shown: Shown)

    private fun side(svc: HugminnService, pal: Palette, b: ChangeViews.Box, g: ChangeViews.Game, running: Boolean, widthFrac: Float, lineColor: Int): Side {
        val m = ChangeViews.Mode.RUNE
        val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val big = !running
        val logoW = (b.w * widthFrac * 0.86f).toInt()
        col.addView(ChangeViews.logoAt(svc, pal, m, b, g, logoW, (b.h * (if (big) 0.15f else 0.11f)).toInt(), Gravity.CENTER, if (big) 6f else 4.6f, false),
            LinearLayout.LayoutParams(MATCH, (b.h * (if (big) 0.17f else 0.13f)).toInt()))
        // the running game's narrow column: system and play time each on its own line, the system shrunk to fit one
        // (Michel 20.12.: "Super Nintendo Entertainment System ·" broke away from "10 min"); the new game: one line
        val info = ChangeViews.text(svc, "", if (big) 3.4f else 3f, pal.onSurfaceVariant, false, b, if (big) 2 else 1, center = true)
        val info2 = ChangeViews.text(svc, "", 3f, pal.onSurfaceVariant, false, b, 1, center = true)
        if (!big) {
            info.maxLines = 1
            info.setAutoSizeTextTypeUniformWithConfiguration(7, maxOf(8, (info.textSize / svc.resources.displayMetrics.scaledDensity).toInt()), 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        fun fill() {
            val sys = if (ChangeViews.on(svc, m, "sys")) (ChangeViews.systemName(g.rom) ?: Apps.platform(g.pkg) ?: Apps.label(svc, g.pkg)) else null
            var time: String? = null
            if (ChangeViews.on(svc, m, "time")) {
                val min = (if (running) CocoonSync.statsOf(svc, g.pkg) { svc.ui.post { fill() } } else g.rom?.let { CocoonSync.statsOfRom(svc, it, 0) { svc.ui.post { fill() } } })?.second ?: 0
                if (min > 0) time = if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
            }
            if (big) { info.text = listOfNotNull(sys, time).joinToString(" · "); info2.visibility = View.GONE }
            else { info.text = sys ?: ""; info2.text = time ?: ""; info2.visibility = if (time == null) View.GONE else View.VISIBLE }
            info.visibility = if (info.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        fill()
        col.addView(info, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(info2, LinearLayout.LayoutParams(MATCH, WRAP))
        col.addView(View(svc), LinearLayout.LayoutParams(MATCH, b.px(1f)))
        // the running game smaller: it stands back (Michel 20.12.)
        val shown = Shown(svc, lineColor, if (running) 0.7f else 1f)
        load(svc, g, shown, ChangeViews.on(svc, m, "photos"))
        col.addView(shown, LinearLayout.LayoutParams(MATCH, 0, 1f))
        return Side(col, shown)
    }

    fun top(svc: HugminnService, pal: Palette, b: ChangeViews.Box, old: ChangeViews.Game, new: ChangeViews.Game, animate: Boolean, bottomBar: View? = null): View = FrameLayout(svc).apply {
        val m = ChangeViews.Mode.RUNE
        ChangeViews.backdrop(this, svc, pal, m, new)
        val pixel = Look.pixel(svc)
        val acc = ChangeViews.accent(svc, pal)
        val outer = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setPadding(b.px(4f), b.px(3.5f), b.px(4f), b.px(2.5f)) }
        val row = LinearLayout(svc).apply { clipChildren = false; clipToPadding = false }
        val showOld = old.rom != new.rom || old.name != new.name
        var oldSide: Side? = null
        var chip: View? = null
        if (showOld) {
            val s = side(svc, pal, b, old, running = true, widthFrac = 0.4f, lineColor = pal.onSurfaceVariant)
            s.view.alpha = 0.55f
            val wrap = FrameLayout(svc).apply { clipChildren = false }
            wrap.addView(s.view, FrameLayout.LayoutParams(MATCH, MATCH))
            val c = LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Look.shape(svc, pixel, pal.tile, b.u * 2)
                setPadding(b.px(2.5f), b.px(1.2f), b.px(3f), b.px(1.2f))
                addView(ChangeViews.pauseMark(svc, b.px(4f)), LinearLayout.LayoutParams(b.px(4f), b.px(4f)))
                addView(ChangeViews.text(svc, t("Pausiert", "Paused"), 3.3f, pal.onSurface, true, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(1.5f) })
            }
            wrap.addView(c, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            // just below the shiny line (Michel 20.12.), wherever that ends up
            s.shown.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ -> c.translationY = s.view.top + top + (bottom - top) * s.shown.floorFrac + b.px(3f) }
            row.addView(wrap, LinearLayout.LayoutParams(0, MATCH, 0.4f))
            row.addView(ChangeViews.text(svc, "➜", 5f, pal.onSurfaceVariant, true, b).apply { alpha = 0.7f; gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(b.px(7f), MATCH))
            oldSide = s; chip = c
        }
        val ns = side(svc, pal, b, new, running = false, widthFrac = if (showOld) 0.6f else 1f, lineColor = acc)
        row.addView(ns.view, LinearLayout.LayoutParams(0, MATCH, if (showOld) 0.6f else 1f))
        outer.addView(row, LinearLayout.LayoutParams(MATCH, 0, 1f))
        bottomBar?.let { outer.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) }) }
        addView(outer, FrameLayout.LayoutParams(MATCH, MATCH))

        val disc = discs.contains(dir(new.rom))
        if (animate && ChangeViews.get(svc, m, "anim") == "slide") {
            val ease = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
            val nv = ns.view
            nv.alpha = 0f; nv.translationY = -b.h * 0.18f
            fun settle() {
                nv.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(ease).withEndAction {
                    buzz(svc)
                    android.animation.ValueAnimator.ofFloat(1f, 0f).apply { duration = 600; addUpdateListener { ns.shown.glow = it.animatedValue as Float } }.start()
                    nv.animate().translationY(-b.u * 0.8f).setDuration(70).withEndAction { nv.animate().translationY(0f).setDuration(110).start() }.start()
                    if (disc && ns.shown.photo) android.animation.ValueAnimator.ofFloat(0f, 720f).apply { duration = 1400; interpolator = android.view.animation.DecelerateInterpolator(2f); addUpdateListener { ns.shown.spin = it.animatedValue as Float } }.start()
                }.start()
            }
            val os = oldSide
            if (os != null) {
                // the running game starts where the new one will stand, then shrinks to the left
                val ov = os.view
                ov.alpha = 1f; chip?.alpha = 0f
                ov.post {
                    ov.translationX = b.w * 0.5f; ov.scaleX = 1.35f; ov.scaleY = 1.35f
                    ov.animate().translationX(0f).scaleX(1f).scaleY(1f).alpha(0.55f).setDuration(380).setInterpolator(ease)
                        .withEndAction { chip?.animate()?.alpha(1f)?.setDuration(150)?.start() }.start()
                    ov.postDelayed({ settle() }, 180)
                }
            } else nv.post { settle() }
        }
    }
}
