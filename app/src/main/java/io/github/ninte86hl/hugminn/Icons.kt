package io.github.ninte86hl.hugminn

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** Simple line icons drawn in code, so they look the same everywhere and follow the theme colour. */
class IconView(ctx: Context, private val kind: Kind, private val sizeDp: Int = 22) : View(ctx) {
    enum class Kind { WIFI, BLUETOOTH, BOLT, FAN, REFRESH, LED, CAMERA, GEAR, AIRPLANE, MOON, ROTATE, SCREEN, BROOM, GAMEPAD, SUN, SPEAKER, THERMO, PLUG, VIBRATE, LOCK, PALETTE, MOUSE, MUSIC, POWER, BATTERY, PLAY, PAUSE, PREV, NEXT, PIN, LIST, EXPAND, VOL_DOWN, VOL_UP, DIM,
        // Control Center tiles that used to share a symbol (Michel 17.12.)
        SCREEN_ON, LANDSCAPE, SCREEN_BOTTOM, SCREEN_EXT, RAM, KEYMAP, TRIGGER, FACE_BUTTONS, FOCUS, HOME_LOCK, SLIDERS,
        NIGHT, BYPASS, GAUGE, FILM, GPU, WAVE, CHIP, CLOCK, DEVBAT, EQ }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun setColor(c: Int) {
        p.color = c
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = context.dp(sizeDp)
        setMeasuredDimension(s, s)
    }

    /** Hugminn's style: the same symbols as lines (thick for Cocoon, thin for Liquid Glass), square pixels or dots. */
    private val ui: UiStyle = runCatching { Prefs(ctx).uiStyle }.getOrDefault(UiStyle.MODERN)

    /** 0..1: the sun's rays grow with the brightness, the speaker's waves with the volume (a cross at 0); -1 the plain icon. */
    var level = -1f
        set(v) { if (field != v) { field = v; invalidate() } }

    /** 0 lines, 1 pixel blocks (pixel style), 2 dots (dot matrix) – for the media buttons. */
    var grid = 0
        set(v) { field = v; invalidate() }

    /** The style's own form for this icon (only the media buttons have a block/dot version). */
    fun styled(pal: Palette, pixel: Boolean) = apply { grid = if (pal.dots) 2 else if (pixel) 1 else 0 }

    /** Pixel and dot matrix: symbols drawn cell by cell on an 11 × 11 grid, where the scaled-down lines would blur. */
    private val handDrawn = mapOf(
        // four round buttons in a diamond
        Kind.FACE_BUTTONS to listOf(
            "....###....",
            "....#.#....",
            "....###....",
            "...........",
            "###.....###",
            "#.#.....#.#",
            "###.....###",
            "...........",
            "....###....",
            "....#.#....",
            "....###....",
        ),
        // a trigger seen from the side, pressed down
        Kind.TRIGGER to listOf(
            "....######.",
            "...#.....#.",
            "..#......#.",
            ".#.......#.",
            ".#########.",
            "...........",
            ".....#.....",
            ".....#.....",
            "...#####...",
            "....###....",
            ".....#.....",
        ),
        // a controller with a small battery above it
        Kind.DEVBAT to listOf(
            "..######...",
            "..###..##..",
            "..######...",
            "...........",
            ".#########.",
            "#.........#",
            "#.#.....#.#",
            "###...#...#",
            "#.#.....#.#",
            "#.........#",
            ".#########.",
        ),
    )

    /** A crescent moon on the 9×9 grid (dim button). */
    private val crescent = listOf(
        "...###...",
        ".###.....",
        ".##......",
        "##.......",
        "##.......",
        "##......#",
        ".##....##",
        ".#######.",
        "...###...",
    )

    /** Media buttons on a 9×9 grid: true = cell lit. */
    private fun cells(k: Kind): ((Int, Int) -> Boolean)? = when (k) {
        Kind.PLAY -> { r, col -> col >= 2 && col < 2 + (5 - Math.abs(r - 4)) }
        // a push pin: round head, short bar, needle
        Kind.PIN -> { r, col -> (r in 0..3 && col in 2..6 && !(r == 0 && (col == 2 || col == 6))) || (r == 4 && col in 1..7) || (r in 5..8 && col == 4) }
        Kind.PAUSE -> { r, col -> r in 1..7 && (col in 2..3 || col in 5..6) }
        Kind.PREV -> { r, col -> r in 1..7 && (col == 1 || col in (7 - (4 - Math.abs(r - 4)))..6) }
        Kind.NEXT -> { r, col -> r in 1..7 && (col == 7 || col in 2..(1 + (4 - Math.abs(r - 4)))) }
        // the player's other buttons in the same blocks/dots, so the whole row matches
        Kind.VOL_DOWN, Kind.VOL_UP -> { r, col ->
            val speaker = (col in 0..1 && r in 3..5) || (col == 2 && r in 2..6) || (col == 3 && r in 1..7)
            val minus = r == 4 && col in 5..7
            val plus = k == Kind.VOL_UP && col == 6 && r in 3..5
            speaker || minus || plus
        }
        Kind.EXPAND -> { r, col ->
            val edgeR = r == 0 || r == 8
            val edgeC = col == 0 || col == 8
            (edgeR && (col <= 2 || col >= 6)) || (edgeC && (r <= 2 || r >= 6))
        }
        Kind.CAMERA -> { r, col ->
            (r == 1 && col in 3..5) || ((r == 2 || r == 7) && col in 0..8) || ((col == 0 || col == 8) && r in 2..7) ||
                (r in 3..6 && col in 3..5 && !(r in 4..5 && col == 4) && !((r == 3 || r == 6) && (col == 3 || col == 5)))
        }
        Kind.DIM -> { r, col -> crescent[r][col] == '#' }
        else -> null
    }

    override fun onDraw(c: Canvas) {
        val lit = if (grid > 0) cells(kind) else null
        if (lit != null) {
            val n = 9
            val cell = width.toFloat() / n
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.color; style = Paint.Style.FILL }
            for (r in 0 until n) for (col in 0 until n) if (lit(r, col)) {
                val x = col * cell
                val y = r * cell
                if (grid == 2) c.drawCircle(x + cell / 2, y + cell / 2, cell * 0.38f, fill)
                else c.drawRect(x + cell * 0.06f, y + cell * 0.06f, x + cell * 0.94f, y + cell * 0.94f, fill)
            }
            return
        }
        val s = width.toFloat()
        // a few symbols too fine for the small grid: drawn by hand, cell by cell
        val hand = if (ui == UiStyle.PIXEL || ui == UiStyle.DOTS || grid > 0) handDrawn[kind] else null
        if (hand != null) {
            val n = hand.size
            val cell = s / n
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.color; style = Paint.Style.FILL }
            val dots = if (grid > 0) grid == 2 else ui == UiStyle.DOTS
            for (y in 0 until n) for (x in 0 until n) {
                if (hand[y][x] != '#') continue
                if (dots) c.drawCircle(x * cell + cell / 2, y * cell + cell / 2, cell * 0.42f, fill)
                else c.drawRect(x * cell + cell * 0.04f, y * cell + cell * 0.04f, x * cell + cell * 0.96f, y * cell + cell * 0.96f, fill)
            }
            return
        }
        if (ui == UiStyle.PIXEL || ui == UiStyle.DOTS || grid > 0) {
            // drawn on a small grid, then shown as square pixels or round dots (like the style's own text)
            val dots = if (grid > 0) grid == 2 else ui == UiStyle.DOTS
            val n = if (sizeDp < 20) (if (dots) 11 else 12) else (if (dots) 14 else 16)
            val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ALPHA_8)
            val col = p.color
            p.isAntiAlias = false
            p.color = 0xFF000000.toInt()
            p.strokeWidth = n * 0.1f
            shapes(Canvas(bmp), n.toFloat())
            p.isAntiAlias = true
            p.color = col
            val cell = s / n
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col; style = Paint.Style.FILL }
            for (y in 0 until n) for (x in 0 until n) {
                if (android.graphics.Color.alpha(bmp.getPixel(x, y)) < 110) continue
                if (dots) c.drawCircle(x * cell + cell / 2, y * cell + cell / 2, cell * 0.46f, fill)
                else c.drawRect(x * cell, y * cell, x * cell + cell + 0.5f, y * cell + cell + 0.5f, fill)
            }
            bmp.recycle()
            return
        }
        p.strokeWidth = s * when (ui) { UiStyle.COCOON -> 0.11f; UiStyle.GLASS -> 0.07f; else -> 0.09f }
        shapes(c, s)
    }

    /** The symbol at size [s] with the paint as set (lines or, on the small grid, unsmoothed). */
    private fun shapes(c: Canvas, s: Float) {
        val m = s / 2f
        /** Units of a 32 grid (the mockup's). */
        fun u(v: Float) = s * v / 32f
        fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) = c.drawRoundRect(RectF(u(l), u(t), u(r), u(b)), u(rad), u(rad), p)
        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) = c.drawLine(u(x1), u(y1), u(x2), u(y2), p)
        fun dot(x: Float, y: Float, r: Float) { p.style = Paint.Style.FILL; c.drawCircle(u(x), u(y), u(r), p); p.style = Paint.Style.STROKE }
        fun box(l: Float, t: Float, r: Float, b: Float) { p.style = Paint.Style.FILL; c.drawRect(u(l), u(t), u(r), u(b), p); p.style = Paint.Style.STROKE }
        val lv = level
        when (kind) {
            Kind.WIFI -> {
                // the signal: one to three arcs (all three without a level)
                val arcs = if (lv < 0) 3 else 1 + Math.round(lv.coerceIn(0f, 1f) * 2)
                for (i in 1..arcs) {
                    val r = s * 0.15f * i + s * 0.02f
                    c.drawArc(RectF(m - r, s * 0.82f - r, m + r, s * 0.82f + r), 225f, 90f, false, p)
                }
                p.style = Paint.Style.FILL
                c.drawCircle(m, s * 0.8f, s * 0.06f, p)
                p.style = Paint.Style.STROKE
            }
            Kind.BLUETOOTH -> c.drawPath(Path().apply {
                moveTo(s * 0.3f, s * 0.32f); lineTo(s * 0.7f, s * 0.68f); lineTo(m, s * 0.86f); lineTo(m, s * 0.14f)
                lineTo(s * 0.7f, s * 0.32f); lineTo(s * 0.3f, s * 0.68f)
            }, p)
            Kind.BOLT -> {
                // the profile: one bolt (saving smaller), two for Leistung, three for Hohe Leistung
                val bolt = Path().apply {
                    moveTo(s * 0.58f, s * 0.1f); lineTo(s * 0.28f, s * 0.56f); lineTo(s * 0.5f, s * 0.56f)
                    lineTo(s * 0.42f, s * 0.9f); lineTo(s * 0.72f, s * 0.44f); lineTo(s * 0.5f, s * 0.44f); close()
                }
                val n = if (lv < 0) 1 else if (lv >= 0.9f) 3 else if (lv >= 0.6f) 2 else 1
                if (n == 1) {
                    if (lv in 0f..0.1f) { c.save(); c.scale(0.75f, 0.75f, m, m); c.drawPath(bolt, p); c.restore() } else c.drawPath(bolt, p)
                } else for (i in 0 until n) {
                    c.save()
                    val sc = if (n == 2) 0.75f else 0.6f
                    val dx = (i - (n - 1) / 2f) * s * (if (n == 2) 0.3f else 0.28f)
                    c.translate(dx, 0f); c.scale(sc, sc, m, m); c.drawPath(bolt, p)
                    c.restore()
                }
            }
            Kind.FAN -> {
                for (i in 0 until 3) {
                    c.save()
                    c.rotate(120f * i, m, m)
                    c.drawPath(Path().apply {
                        moveTo(m, m)
                        cubicTo(s * 0.35f, s * 0.35f, s * 0.38f, s * 0.08f, m, s * 0.1f)
                        cubicTo(s * 0.66f, s * 0.12f, s * 0.62f, s * 0.35f, m, m)
                    }, p)
                    c.restore()
                }
            }
            Kind.REFRESH -> {
                c.drawRoundRect(RectF(s * 0.12f, s * 0.22f, s * 0.88f, s * 0.72f), s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.35f, s * 0.86f, s * 0.65f, s * 0.86f, p)
                c.drawPath(Path().apply {
                    moveTo(s * 0.24f, s * 0.6f); lineTo(s * 0.38f, s * 0.4f); lineTo(s * 0.5f, s * 0.54f)
                    lineTo(s * 0.62f, s * 0.36f); lineTo(s * 0.76f, s * 0.5f)
                }, p)
            }
            Kind.LED -> {
                // a stick seen from above with its light ring: two circles and short glow marks
                c.drawCircle(m, m, s * 0.15f, p)
                c.drawCircle(m, m, s * 0.31f, p)
                for (i in 0 until 4) {
                    c.save()
                    c.rotate(45f + 90f * i, m, m)
                    c.drawLine(m, s * 0.02f, m, s * 0.1f, p)
                    c.restore()
                }
            }
            Kind.CAMERA -> {
                c.drawRoundRect(RectF(s * 0.1f, s * 0.28f, s * 0.9f, s * 0.82f), s * 0.1f, s * 0.1f, p)
                c.drawLine(s * 0.36f, s * 0.18f, s * 0.64f, s * 0.18f, p)
                c.drawCircle(m, s * 0.55f, s * 0.15f, p)
            }
            Kind.AIRPLANE -> c.drawPath(Path().apply {
                moveTo(m, s * 0.1f); lineTo(m, s * 0.75f)
                moveTo(s * 0.12f, s * 0.55f); lineTo(m, s * 0.38f); lineTo(s * 0.88f, s * 0.55f)
                moveTo(s * 0.34f, s * 0.9f); lineTo(m, s * 0.78f); lineTo(s * 0.66f, s * 0.9f)
            }, p)
            Kind.DIM -> {
                // dim the screen: a crescent moon
                val moon = Path().apply { addCircle(m, m, s * 0.36f, Path.Direction.CW) }
                val bite = Path().apply { addCircle(s * 0.68f, s * 0.32f, s * 0.3f, Path.Direction.CW) }
                moon.op(bite, Path.Op.DIFFERENCE)
                c.drawPath(moon, p)
            }
            Kind.MOON -> {
                // "do not disturb" like on Android: a circle with a bar
                c.drawCircle(m, m, s * 0.36f, p)
                c.drawLine(s * 0.3f, m, s * 0.7f, m, p)
            }
            Kind.ROTATE -> {
                c.drawArc(RectF(s * 0.16f, s * 0.16f, s * 0.84f, s * 0.84f), 300f, 280f, false, p)
                c.drawPath(Path().apply { moveTo(s * 0.62f, s * 0.12f); lineTo(s * 0.82f, s * 0.2f); lineTo(s * 0.7f, s * 0.38f) }, p)
            }
            Kind.SCREEN -> {
                c.drawRoundRect(RectF(s * 0.1f, s * 0.2f, s * 0.9f, s * 0.7f), s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.35f, s * 0.86f, s * 0.65f, s * 0.86f, p)
                c.drawLine(m, s * 0.7f, m, s * 0.86f, p)
            }
            Kind.BROOM -> {
                c.drawLine(s * 0.78f, s * 0.12f, s * 0.48f, s * 0.48f, p)
                c.drawPath(Path().apply {
                    moveTo(s * 0.38f, s * 0.42f); lineTo(s * 0.56f, s * 0.58f); lineTo(s * 0.4f, s * 0.9f)
                    lineTo(s * 0.12f, s * 0.66f); close()
                }, p)
            }
            Kind.GAMEPAD -> {
                c.drawRoundRect(RectF(s * 0.06f, s * 0.28f, s * 0.94f, s * 0.76f), s * 0.22f, s * 0.22f, p)
                c.drawLine(s * 0.24f, s * 0.52f, s * 0.4f, s * 0.52f, p)
                c.drawLine(s * 0.32f, s * 0.44f, s * 0.32f, s * 0.6f, p)
                c.drawCircle(s * 0.66f, s * 0.47f, s * 0.03f, p)
                c.drawCircle(s * 0.74f, s * 0.57f, s * 0.03f, p)
            }
            Kind.SUN -> {
                c.drawCircle(m, m, s * 0.17f, p)
                // the brightness: the core fills from the middle outwards
                if (level > 0f) { p.style = Paint.Style.FILL; c.drawCircle(m, m, s * 0.17f * level.coerceIn(0f, 1f), p); p.style = Paint.Style.STROKE }
                for (i in 0 until 8) {
                    c.save()
                    c.rotate(45f * i, m, m)
                    c.drawLine(m, s * 0.06f, m, s * 0.18f, p)
                    c.restore()
                }
            }
            Kind.SPEAKER -> {
                c.drawPath(Path().apply {
                    moveTo(s * 0.12f, s * 0.38f); lineTo(s * 0.3f, s * 0.38f); lineTo(s * 0.52f, s * 0.18f)
                    lineTo(s * 0.52f, s * 0.82f); lineTo(s * 0.3f, s * 0.62f); lineTo(s * 0.12f, s * 0.62f); close()
                }, p)
                if (level == 0f) {
                    // muted: a cross where the waves were
                    c.drawLine(s * 0.64f, s * 0.38f, s * 0.88f, s * 0.62f, p)
                    c.drawLine(s * 0.88f, s * 0.38f, s * 0.64f, s * 0.62f, p)
                } else if (level < 0) {
                    c.drawArc(RectF(s * 0.5f, s * 0.32f, s * 0.74f, s * 0.68f), -60f, 120f, false, p)
                    c.drawArc(RectF(s * 0.5f, s * 0.18f, s * 0.9f, s * 0.82f), -60f, 120f, false, p)
                } else {
                    // the volume: one bar per third (every 5 of the 15 steps)
                    val bars = Math.ceil(level.coerceIn(0f, 1f) * 3.0 - 0.001).toInt().coerceIn(1, 3)
                    for (b in 0 until bars) {
                        val x = s * (0.64f + 0.12f * b); val h = s * (0.1f + 0.1f * b)
                        c.drawLine(x, m - h, x, m + h, p)
                    }
                }
            }
            Kind.VOL_DOWN, Kind.VOL_UP -> {
                // a speaker with − or +, both on the same middle line
                c.drawPath(Path().apply {
                    moveTo(s * 0.08f, s * 0.38f); lineTo(s * 0.24f, s * 0.38f); lineTo(s * 0.46f, s * 0.18f)
                    lineTo(s * 0.46f, s * 0.82f); lineTo(s * 0.24f, s * 0.62f); lineTo(s * 0.08f, s * 0.62f); close()
                }, p)
                c.drawLine(s * 0.62f, m, s * 0.92f, m, p)
                if (kind == Kind.VOL_UP) c.drawLine(s * 0.77f, s * 0.35f, s * 0.77f, s * 0.65f, p)
            }
            Kind.THERMO -> {
                c.drawRoundRect(RectF(s * 0.4f, s * 0.08f, s * 0.6f, s * 0.66f), s * 0.1f, s * 0.1f, p)
                c.drawCircle(m, s * 0.76f, s * 0.15f, p)
            }
            Kind.PLUG -> {
                c.drawRoundRect(RectF(s * 0.28f, s * 0.3f, s * 0.72f, s * 0.62f), s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.4f, s * 0.12f, s * 0.4f, s * 0.3f, p)
                c.drawLine(s * 0.6f, s * 0.12f, s * 0.6f, s * 0.3f, p)
                c.drawLine(m, s * 0.62f, m, s * 0.9f, p)
            }
            Kind.VIBRATE -> {
                c.drawRoundRect(RectF(s * 0.32f, s * 0.14f, s * 0.68f, s * 0.86f), s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.18f, s * 0.36f, s * 0.18f, s * 0.64f, p)
                c.drawLine(s * 0.82f, s * 0.36f, s * 0.82f, s * 0.64f, p)
            }
            Kind.LOCK -> {
                c.drawRoundRect(RectF(s * 0.2f, s * 0.44f, s * 0.8f, s * 0.88f), s * 0.08f, s * 0.08f, p)
                c.drawArc(RectF(s * 0.32f, s * 0.12f, s * 0.68f, s * 0.6f), 180f, 180f, false, p)
            }
            Kind.PALETTE -> {
                c.drawCircle(m, m, s * 0.36f, p)
                p.style = Paint.Style.FILL
                c.drawArc(RectF(s * 0.14f, s * 0.14f, s * 0.86f, s * 0.86f), 90f, 180f, true, p)
                p.style = Paint.Style.STROKE
            }
            Kind.MUSIC -> {
                c.drawCircle(s * 0.32f, s * 0.72f, s * 0.12f, p)
                c.drawCircle(s * 0.7f, s * 0.64f, s * 0.12f, p)
                c.drawLine(s * 0.44f, s * 0.72f, s * 0.44f, s * 0.2f, p)
                c.drawLine(s * 0.82f, s * 0.64f, s * 0.82f, s * 0.14f, p)
                c.drawLine(s * 0.44f, s * 0.2f, s * 0.82f, s * 0.14f, p)
            }
            Kind.POWER -> {
                c.drawArc(RectF(s * 0.16f, s * 0.2f, s * 0.84f, s * 0.88f), 300f, 300f, false, p)
                c.drawLine(m, s * 0.1f, m, s * 0.48f, p)
            }
            Kind.BATTERY -> {
                c.drawRoundRect(RectF(s * 0.1f, s * 0.3f, s * 0.82f, s * 0.7f), s * 0.08f, s * 0.08f, p)
                c.drawLine(s * 0.9f, s * 0.42f, s * 0.9f, s * 0.58f, p)
                if (lv < 0) {
                    c.drawLine(s * 0.24f, s * 0.42f, s * 0.24f, s * 0.58f, p)
                    c.drawLine(s * 0.38f, s * 0.42f, s * 0.38f, s * 0.58f, p)
                } else if (lv > 0.02f) {
                    // the charge: filled as far as it goes
                    p.style = Paint.Style.FILL
                    c.drawRect(s * 0.18f, s * 0.38f, s * 0.18f + s * 0.56f * lv.coerceIn(0f, 1f), s * 0.62f, p)
                    p.style = Paint.Style.STROKE
                }
            }
            Kind.PIN -> {
                c.drawCircle(m, s * 0.3f, s * 0.2f, p)
                c.drawLine(s * 0.18f, s * 0.52f, s * 0.82f, s * 0.52f, p)
                c.drawLine(m, s * 0.52f, m, s * 0.94f, p)
            }
            Kind.PLAY -> c.drawPath(Path().apply { moveTo(s * 0.3f, s * 0.18f); lineTo(s * 0.82f, m); lineTo(s * 0.3f, s * 0.82f); close() }, p)
            Kind.PAUSE -> {
                c.drawLine(s * 0.36f, s * 0.2f, s * 0.36f, s * 0.8f, p)
                c.drawLine(s * 0.64f, s * 0.2f, s * 0.64f, s * 0.8f, p)
            }
            Kind.PREV -> {
                c.drawPath(Path().apply { moveTo(s * 0.8f, s * 0.22f); lineTo(s * 0.34f, m); lineTo(s * 0.8f, s * 0.78f); close() }, p)
                c.drawLine(s * 0.22f, s * 0.22f, s * 0.22f, s * 0.78f, p)
            }
            Kind.NEXT -> {
                c.drawPath(Path().apply { moveTo(s * 0.2f, s * 0.22f); lineTo(s * 0.66f, m); lineTo(s * 0.2f, s * 0.78f); close() }, p)
                c.drawLine(s * 0.78f, s * 0.22f, s * 0.78f, s * 0.78f, p)
            }
            Kind.LIST -> {
                // a playlist: three rows, the last with a small play mark
                c.drawLine(s * 0.16f, s * 0.26f, s * 0.84f, s * 0.26f, p)
                c.drawLine(s * 0.16f, s * 0.5f, s * 0.84f, s * 0.5f, p)
                c.drawLine(s * 0.16f, s * 0.74f, s * 0.5f, s * 0.74f, p)
                c.drawPath(Path().apply { moveTo(s * 0.64f, s * 0.64f); lineTo(s * 0.86f, s * 0.76f); lineTo(s * 0.64f, s * 0.88f); close() }, p)
            }
            Kind.EXPAND -> {
                // full screen: four corners
                val a = s * 0.16f; val b = s * 0.84f; val k = s * 0.22f
                c.drawPath(Path().apply {
                    moveTo(a, a + k); lineTo(a, a); lineTo(a + k, a)
                    moveTo(b - k, a); lineTo(b, a); lineTo(b, a + k)
                    moveTo(b, b - k); lineTo(b, b); lineTo(b - k, b)
                    moveTo(a + k, b); lineTo(a, b); lineTo(a, b - k)
                }, p)
            }
            Kind.MOUSE -> {
                c.drawRoundRect(RectF(s * 0.26f, s * 0.12f, s * 0.74f, s * 0.88f), s * 0.24f, s * 0.24f, p)
                c.drawLine(m, s * 0.12f, m, s * 0.4f, p)
            }
            Kind.GEAR -> {
                c.drawCircle(m, m, s * 0.14f, p)
                c.drawCircle(m, m, s * 0.3f, p)
                for (i in 0 until 8) {
                    c.save()
                    c.rotate(45f * i, m, m)
                    c.drawLine(m, s * 0.08f, m, s * 0.2f, p)
                    c.restore()
                }
            }
            Kind.SCREEN_ON -> {
                rr(3f, 5f, 29f, 22f, 3f); ln(12f, 27f, 20f, 27f); ln(16f, 22f, 16f, 27f)
                c.drawPath(Path().apply { moveTo(u(9f), u(13.5f)); quadTo(u(16f), u(6.5f), u(23f), u(13.5f)); quadTo(u(16f), u(20.5f), u(9f), u(13.5f)); close() }, p)
                dot(16f, 13.5f, 2f)
            }
            Kind.LANDSCAPE -> {
                rr(3f, 12f, 29f, 26f, 3f)
                c.drawArc(RectF(u(9f), u(4f), u(23f), u(16f)), 200f, 140f, false, p)
                ln(23f, 4f, 23f, 8f); ln(23f, 8f, 19f, 8f)
            }
            Kind.SCREEN_BOTTOM -> {
                // two screens like on the device (RetroDualStation's icons): the lower one dotted while it is off
                rr(6f, 3f, 26f, 14f, 2.5f)
                if (lv == 0f) {
                    p.style = Paint.Style.FILL
                    for (x in listOf(6f, 11f, 16f, 21f, 26f)) { c.drawRect(u(x - 1.2f), u(17f), u(x + 1.2f), u(19.4f), p); c.drawRect(u(x - 1.2f), u(26.6f), u(x + 1.2f), u(29f), p) }
                    for (y in listOf(23f)) { c.drawRect(u(4.8f), u(y - 1.2f), u(7.2f), u(y + 1.2f), p); c.drawRect(u(24.8f), u(y - 1.2f), u(27.2f), u(y + 1.2f), p) }
                    p.style = Paint.Style.STROKE
                } else rr(6f, 18f, 26f, 29f, 2.5f)
            }
            Kind.SCREEN_EXT -> {
                rr(3f, 7f, 22f, 21f, 2f); ln(8f, 26f, 17f, 26f); ln(12.5f, 21f, 12.5f, 26f)
                ln(21f, 16f, 29f, 8f); ln(24f, 8f, 29f, 8f); ln(29f, 8f, 29f, 13f)
            }
            Kind.RAM -> {
                rr(4f, 9f, 28f, 22f, 2f)
                for (x in listOf(8f, 13f, 19f, 24f)) ln(x, 22f, x, 26f)
                box(8f, 13f, 13f, 18f); box(19f, 13f, 24f, 18f)
            }
            Kind.KEYMAP -> {
                rr(2f, 10f, 13f, 21f, 3f); rr(19f, 10f, 30f, 21f, 3f)
                ln(13f, 13f, 19f, 13f); ln(17f, 11f, 19f, 13f); ln(19f, 13f, 17f, 15f)
                ln(19f, 19f, 13f, 19f); ln(15f, 17f, 13f, 19f); ln(13f, 19f, 15f, 21f)
            }
            Kind.TRIGGER -> {
                // the controller's top edge with its two triggers, the left one pressed in
                c.drawPath(Path().apply { moveTo(u(3f), u(28f)); lineTo(u(3f), u(20f)); quadTo(u(3f), u(14f), u(9f), u(14f)); lineTo(u(23f), u(14f)); quadTo(u(29f), u(14f), u(29f), u(20f)); lineTo(u(29f), u(28f)) }, p)
                p.style = Paint.Style.FILL_AND_STROKE
                rr(5f, 8f, 12f, 13f, 2f)
                p.style = Paint.Style.STROKE
                rr(20f, 4f, 27f, 13f, 2f)
                ln(8.5f, 2f, 8.5f, 5f)
            }
            Kind.FACE_BUTTONS -> for ((x, y) in listOf(16f to 6f, 26f to 16f, 16f to 26f, 6f to 16f)) c.drawCircle(u(x), u(y), u(3.5f), p)
            Kind.FOCUS -> {
                c.drawPath(Path().apply {
                    moveTo(u(4f), u(10f)); lineTo(u(4f), u(4f)); lineTo(u(10f), u(4f)); moveTo(u(22f), u(4f)); lineTo(u(28f), u(4f)); lineTo(u(28f), u(10f))
                    moveTo(u(28f), u(22f)); lineTo(u(28f), u(28f)); lineTo(u(22f), u(28f)); moveTo(u(10f), u(28f)); lineTo(u(4f), u(28f)); lineTo(u(4f), u(22f))
                }, p)
                dot(16f, 16f, 4f)
            }
            Kind.HOME_LOCK -> {
                c.drawPath(Path().apply { moveTo(u(4f), u(15f)); lineTo(u(16f), u(5f)); lineTo(u(28f), u(15f)); lineTo(u(28f), u(28f)); lineTo(u(4f), u(28f)); close() }, p)
                rr(11f, 18f, 21f, 25f, 1f)
                c.drawArc(RectF(u(13f), u(13f), u(19f), u(19f)), 180f, 180f, false, p)
            }
            Kind.SLIDERS -> {
                ln(4f, 8f, 28f, 8f); ln(4f, 16f, 28f, 16f); ln(4f, 24f, 28f, 24f)
                dot(10f, 8f, 3f); dot(21f, 16f, 3f); dot(14f, 24f, 3f)
            }
            Kind.NIGHT -> {
                val moon = Path().apply { addCircle(u(15f), u(17f), u(11f), Path.Direction.CW) }
                moon.op(Path().apply { addCircle(u(22f), u(11f), u(9f), Path.Direction.CW) }, Path.Op.DIFFERENCE)
                c.drawPath(moon, p)
                ln(26f, 3f, 26f, 9f); ln(23f, 6f, 29f, 6f)
            }
            Kind.BYPASS -> {
                ln(10f, 3f, 10f, 8f); ln(18f, 3f, 18f, 8f)
                c.drawPath(Path().apply { moveTo(u(7f), u(8f)); lineTo(u(21f), u(8f)); lineTo(u(21f), u(13f)); quadTo(u(21f), u(20f), u(14f), u(20f)); quadTo(u(7f), u(20f), u(7f), u(13f)); close() }, p)
                ln(14f, 20f, 14f, 26f); ln(14f, 26f, 26f, 26f); ln(23f, 23f, 26f, 26f); ln(26f, 26f, 23f, 29f)
            }
            Kind.GAUGE -> {
                c.drawArc(RectF(u(4f), u(5f), u(28f), u(29f)), 150f, 240f, false, p)
                // the needle follows the level (power draw), straight up without one
                val a = Math.toRadians(150.0 + 240.0 * (if (lv < 0) 0.5f else lv.coerceIn(0f, 1f)))
                c.drawLine(u(16f), u(17f), u(16f) + u(9f) * Math.cos(a).toFloat(), u(17f) + u(9f) * Math.sin(a).toFloat(), p)
                dot(16f, 17f, 1.8f)
            }
            Kind.FILM -> { rr(3f, 6f, 29f, 26f, 2f); ln(12f, 6f, 12f, 26f); ln(20f, 6f, 20f, 26f) }
            Kind.GPU -> {
                rr(3f, 8f, 29f, 23f, 2f); c.drawCircle(u(12f), u(15.5f), u(4f), p)
                ln(20f, 12f, 25f, 12f); ln(20f, 16f, 25f, 16f); ln(20f, 20f, 25f, 20f); ln(7f, 23f, 7f, 27f)
            }
            Kind.WAVE -> {
                // the refresh rate: a calm wave at 60 Hz, a tight one at 120 Hz
                val waves = if (lv > 0.5f) 6 else 3
                val w = 26f / waves
                c.drawPath(Path().apply {
                    moveTo(u(3f), u(16f))
                    for (i in 0 until waves) { val x = 3f + i * w; quadTo(u(x + w / 2), u(if (i % 2 == 0) 4f else 28f), u(x + w), u(16f)) }
                }, p)
            }
            Kind.CHIP -> {
                rr(9f, 9f, 23f, 23f, 2f)
                for (v in listOf(13f, 19f)) { ln(v, 5f, v, 9f); ln(v, 23f, v, 27f); ln(5f, v, 9f, v); ln(23f, v, 27f, v) }
            }
            Kind.CLOCK -> { c.drawCircle(m, m, u(12f), p); ln(16f, 9f, 16f, 16f); ln(16f, 16f, 21f, 19f) }
            Kind.DEVBAT -> {
                // a controller with a small battery above it
                rr(3f, 13f, 29f, 27f, 7f)
                ln(9f, 18f, 9f, 22f); ln(7f, 20f, 11f, 20f)
                dot(22f, 18.5f, 1.6f); dot(25f, 21.5f, 1.6f)
                rr(10f, 3f, 21f, 9f, 1.5f); ln(23f, 5f, 23f, 7f)
                box(12f, 5f, 16f, 7f)
            }
            Kind.EQ -> {
                ln(8f, 4f, 8f, 28f); ln(16f, 4f, 16f, 28f); ln(24f, 4f, 24f, 28f)
                dot(8f, 20f, 3f); dot(16f, 10f, 3f); dot(24f, 16f, 3f)
            }
        }
    }
}
