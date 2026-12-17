package io.github.ninte86hl.hugminn

import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The two looks of the game-change question on two screens (Michel 15.12., named as the views in RetroDualStation):
 * Showcase – above the running game paused (its hero picture), below the new game's cover and a list of three;
 * Spotlight – above one big card of the new game, below two big buttons and the home bar. Select switches.
 * Everything is measured in hundredths of the screen's short side, so it fits 16:9, 4:3 and near-square screens.
 */
object ChangeViews {
    enum class Mode { SHOWCASE, SPOTLIGHT }

    fun mode(svc: HugminnService) = if (svc.prefs.changeView == "spotlight") Mode.SPOTLIGHT else Mode.SHOWCASE
    fun toggle(svc: HugminnService): Mode {
        val m = if (mode(svc) == Mode.SHOWCASE) Mode.SPOTLIGHT else Mode.SHOWCASE
        svc.prefs.changeView = m.name.lowercase()
        return m
    }
    /** Showcase's picture layout, one further (Start in the question). */
    fun nextLayout(svc: HugminnService): String {
        svc.prefs.showcaseLayout = when (svc.prefs.showcaseLayout) { "frame" -> "band"; "band" -> "split"; else -> "frame" }
        return layoutName(svc.prefs.showcaseLayout)
    }
    fun layoutName(l: String) = when (l) { "band" -> t("Band", "Band"); "split" -> t("Geteilt", "Split"); else -> t("Gerahmt", "Framed") }

    fun name(m: Mode) = if (m == Mode.SHOWCASE) "Showcase" else "Spotlight"

    class Texts(
        val title: String, val warn: String,
        val start: String, val startSub: String,
        val stay: String, val staySub: String,
        val home: String, val homeSub: String,
    )
    class Game(val name: String?, val rom: String?, val pkg: String)

    /** A screen's size in px; one unit = 1 % of its short side. */
    class Box(val w: Int, val h: Int) {
        val u = minOf(w, h) / 100f
        val ratio = w.toFloat() / h
        fun px(n: Float) = (n * u).toInt()
    }

    fun box(svc: HugminnService, display: Int): Box = runCatching {
        val d = svc.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(display)
        val m = android.util.DisplayMetrics().also { d.getRealMetrics(it) }
        // the overlay lies in landscape on these screens; a portrait report is turned round
        Box(maxOf(m.widthPixels, m.heightPixels), minOf(m.widthPixels, m.heightPixels))
    }.getOrElse { Box(1280, 960) }

    /** The next choice for a direction: Showcase is a list (▲▼), Spotlight two buttons (◀▶) above the home bar (▼). */
    fun move(m: Mode, sel: Int, code: Int): Int = when (m) {
        Mode.SHOWCASE -> when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> maxOf(0, sel - 1)
            KeyEvent.KEYCODE_DPAD_DOWN -> minOf(2, sel + 1)
            else -> sel
        }
        // left the way back (1), right the start (0)
        Mode.SPOTLIGHT -> when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel == 2) 2 else 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel == 2) 2 else 0
            KeyEvent.KEYCODE_DPAD_DOWN -> 2
            KeyEvent.KEYCODE_DPAD_UP -> if (sel == 2) 0 else sel
            else -> sel
        }
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun text(svc: HugminnService, s: String, size: Float, color: Int, bold: Boolean, b: Box, lines: Int = 1, center: Boolean = false) = TextView(svc).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size * b.u)
        setTextColor(color)
        typeface = Look.font(svc, Look.pixel(svc), bold)
        maxLines = lines
        ellipsize = android.text.TextUtils.TruncateAt.END
        if (center) gravity = Gravity.CENTER
    }

    /** A game picture: the first of [kinds] there is (fetched in the background, shown once it arrives). */
    private fun pic(svc: HugminnService, rom: String?, kinds: List<String>, scale: ImageView.ScaleType, iconPkg: String? = null) = ImageView(svc).apply {
        scaleType = scale
        if (iconPkg != null) runCatching { setImageDrawable(svc.packageManager.getApplicationIcon(iconPkg)) }
        fun load() {
            rom ?: return
            for (k in kinds) CocoonArt.artForRom(svc, rom, k) { load() }?.let { setImageBitmap(it); return }
        }
        load()
    }

    /** The pause sign: two bars on a light round disc. */
    private fun pauseMark(svc: HugminnService, size: Int) = LinearLayout(svc).apply {
        gravity = Gravity.CENTER
        background = rounded(0xEEFFFFFF.toInt(), size / 2f)
        repeat(2) { i ->
            addView(View(svc).apply { background = rounded(0xFF26282C.toInt(), size * 0.03f) },
                LinearLayout.LayoutParams(size / 8, size * 2 / 5).apply { if (i == 1) marginStart = size / 9 })
        }
    }

    private fun accent(svc: HugminnService, pal: Palette) = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary

    // ---------------------------------------------------------------- upper screen

    fun top(svc: HugminnService, pal: Palette, m: Mode, b: Box, old: Game, new: Game): View = FrameLayout(svc).apply {
        setBackgroundColor(0xFF000000.toInt())
        if (m == Mode.SHOWCASE) {
            // the running game, paused: its picture smaller on the style's own background (Michel 17.12.),
            // three layouts – framed in the middle, a wide band on top, or split with the details beside it
            background = Look.ground(svc, pal)
            val pixel = Look.pixel(svc)
            val layout = svc.prefs.showcaseLayout
            val title = old.name ?: t("Laufendes Spiel", "Running game")
            fun picture() = FrameLayout(svc).apply {
                background = Look.shape(svc, pixel, pal.tile, b.u * 3)
                clipToOutline = true
                addView(pic(svc, old.rom, listOf("hero", "icon"), ImageView.ScaleType.CENTER_CROP), FrameLayout.LayoutParams(MATCH, MATCH))
            }
            fun logoOr(name: TextView, wPx: Int, hPx: Int): View = FrameLayout(svc).apply {
                val logo = ImageView(svc).apply { scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
                fun logoLoad() {
                    old.rom ?: return
                    CocoonArt.artForRom(svc, old.rom, "logo") { logoLoad() }?.let { logo.setImageBitmap(it); logo.visibility = View.VISIBLE; name.visibility = View.GONE }
                }
                logoLoad()
                addView(logo, FrameLayout.LayoutParams(wPx, hPx, Gravity.CENTER))
                addView(name, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER))
            }
            val hint = t("angehalten · Auswahl auf dem unteren Bildschirm", "paused · choose on the lower screen")
            when (layout) {
                "band" -> {
                    val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setPadding(b.px(5f), b.px(5f), b.px(5f), b.px(4f)) }
                    col.addView(picture(), LinearLayout.LayoutParams(MATCH, 0, 1f))
                    val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
                    row.addView(pauseMark(svc, b.px(9f)), LinearLayout.LayoutParams(b.px(9f), b.px(9f)))
                    row.addView(text(svc, title, 6f, pal.onSurface, true, b), LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = b.px(3f) })
                    col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(4f) })
                    col.addView(text(svc, hint, 3.6f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1.5f) })
                    addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
                }
                "split" -> {
                    val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(b.px(5f), b.px(5f), b.px(5f), b.px(5f)) }
                    row.addView(picture(), LinearLayout.LayoutParams((b.w * 0.52f).toInt(), MATCH))
                    val info = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(b.px(5f), 0, 0, 0) }
                    info.addView(pauseMark(svc, b.px(10f)), LinearLayout.LayoutParams(b.px(10f), b.px(10f)))
                    info.addView(text(svc, title, 6.5f, pal.onSurface, true, b, 3), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(4f) })
                    info.addView(text(svc, Apps.label(svc, old.pkg), 3.8f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) })
                    info.addView(text(svc, t("angehalten", "paused"), 3.8f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(6f) })
                    info.addView(text(svc, t("Auswahl unten", "choose below"), 3.8f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(MATCH, WRAP))
                    row.addView(info, LinearLayout.LayoutParams(0, MATCH, 1f))
                    addView(row, FrameLayout.LayoutParams(MATCH, MATCH))
                }
                else -> {
                    val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, b.px(4f), 0, b.px(3f)) }
                    val pw = (b.w * 0.56f).toInt()
                    col.addView(picture(), LinearLayout.LayoutParams(pw, 0, 1f))
                    col.addView(pauseMark(svc, b.px(8f)), LinearLayout.LayoutParams(b.px(8f), b.px(8f)).apply { topMargin = b.px(3f) })
                    val name = text(svc, title, 6f, pal.onSurface, true, b, 1, true)
                    col.addView(logoOr(name, (b.w * 0.4f).toInt(), b.px(12f)), LinearLayout.LayoutParams((b.w * 0.8f).toInt(), b.px(12f)).apply { topMargin = b.px(2f) })
                    col.addView(text(svc, hint, 3.6f, pal.onSurfaceVariant, false, b, 1, true), LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = b.px(1f) })
                    addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
                }
            }
            return@apply
        }
        // Spotlight: the new game as one big card that slides in, on the style's own background
        // (a game picture behind it looked restless, Michel 17.12.)
        background = Look.ground(svc, pal)
        val pixel = Look.pixel(svc)
        val cardW = (b.w * 0.86f).toInt()
        val cardH = (b.h * 0.6f).toInt()
        val pad = b.px(4f)
        val card = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Look.shape(svc, pixel, pal.surfaceHigh, b.u * 4)
            elevation = b.u * 2
            setPadding(pad, pad, pad, pad)
            val side = cardH - 2 * pad
            addView(pic(svc, new.rom, listOf("icon"), ImageView.ScaleType.CENTER_CROP, new.pkg).apply {
                background = Look.shape(svc, pixel, pal.tile, b.u * 3); clipToOutline = true
            }, LinearLayout.LayoutParams(side, side))
            addView(LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(b.px(5f), 0, 0, 0)
                addView(text(svc, new.name ?: "", 8f, pal.onSurface, true, b, 2).apply {
                    setAutoSizeTextTypeUniformWithConfiguration(maxOf(1, (b.u * 4).toInt()), maxOf(2, (b.u * 8).toInt()), 1, TypedValue.COMPLEX_UNIT_PX)
                }, LinearLayout.LayoutParams(MATCH, b.px(20f)))
                val facts = text(svc, Apps.platform(new.pkg) ?: "", 4.2f, pal.onSurfaceVariant, false, b, 2)
                fun factsLoad() {
                    new.rom ?: return
                    CocoonArt.factsForRom(svc, new.rom) { factsLoad() }?.let { f -> facts.text = listOfNotNull(Apps.platform(new.pkg), f).joinToString(" · ") }
                }
                factsLoad()
                addView(facts, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) })
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        // the card and, right below it, the running game: one block in the middle of the screen
        val stripH = b.px(15f)
        val block = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        block.addView(card, LinearLayout.LayoutParams(cardW, cardH))
        block.addView(LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Look.shape(svc, pixel, pal.tile, b.u * 3)
            setPadding(b.px(2f), b.px(2f), b.px(3f), b.px(2f))
            addView(pic(svc, old.rom, listOf("icon"), ImageView.ScaleType.CENTER_CROP, old.pkg).apply {
                background = rounded(0x33FFFFFF, b.u * 2); clipToOutline = true
            }, LinearLayout.LayoutParams(stripH - b.px(4f), stripH - b.px(4f)))
            addView(LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL; setPadding(b.px(3f), 0, 0, 0)
                addView(text(svc, old.name ?: t("Laufendes Spiel", "Running game"), 4.2f, pal.onSurface, true, b))
                addView(text(svc, t("⏸ angehalten · wird beim Start beendet", "⏸ paused · closed on start"), 3.4f, 0xFFFFB74D.toInt(), false, b))
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }, LinearLayout.LayoutParams(cardW, stripH).apply { topMargin = b.px(3f) })
        addView(block, FrameLayout.LayoutParams(MATCH, MATCH))
        block.gravity = Gravity.CENTER
        card.translationX = b.w.toFloat()
        card.post { card.animate().translationX(0f).setDuration(380).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start() }
    }

    // ---------------------------------------------------------------- lower screen

    class Bottom(val view: View, val mark: (Int) -> Unit, val note: TextView)

    private class Option(val box: View, val label: TextView, val sub: TextView?, val radius: Float)

    /** A small legend at the bottom edge: button → word. */
    private fun legend(svc: HugminnService, pal: Palette, b: Box, items: List<Pair<Int, String>>) = LinearLayout(svc).apply {
        gravity = Gravity.CENTER_VERTICAL or Gravity.END
        val chipDp = maxOf(14, (b.px(4.6f) / svc.resources.displayMetrics.density).toInt())
        items.forEach { (code, word) ->
            addView(Glyphs.chip(svc, svc.prefs, pal, code, chipDp), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(4f) })
            addView(text(svc, word, 3.4f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(1.5f) })
        }
    }

    fun bottom(svc: HugminnService, pal: Palette, m: Mode, b: Box, old: Game, new: Game, tx: Texts, act: (Int) -> Unit): Bottom {
        val pixel = Look.pixel(svc)
        val acc = accent(svc, pal)
        val options = arrayOfNulls<Option>(3)
        val note = text(svc, "", 3.4f, pal.onSurfaceVariant, false, b, 1).apply { visibility = View.GONE }
        val pad = b.px(5f)
        val other = name(if (m == Mode.SHOWCASE) Mode.SPOTLIGHT else Mode.SHOWCASE)
        val root = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.surface)
            setPadding(pad, pad, pad, b.px(3f))
        }
        fun chipOf(code: Int, sizeUnits: Float) = Glyphs.chip(svc, svc.prefs, pal, code, maxOf(16, (b.px(sizeUnits) / svc.resources.displayMetrics.density).toInt()))

        if (m == Mode.SHOWCASE) {
            val wide = b.ratio >= 1.25f
            val rowH = b.px(if (wide) 15f else 14f)
            val gap = b.px(2.5f)
            fun row(i: Int, code: Int, label: String, sub: String) = LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(b.px(3.5f), 0, b.px(4f), 0)
                addView(chipOf(code, 7f))
                val l = text(svc, label, 4.6f, pal.onSurface, true, b)
                val s = text(svc, sub, 3.2f, pal.onSurfaceVariant, false, b)
                addView(LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(b.px(3f), 0, 0, 0)
                    addView(l); addView(s)
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
                isClickable = true; setOnClickListener { act(i) }
                options[i] = Option(this, l, s, rowH / 2f)
            }
            // the question over the full width
            root.addView(text(svc, tx.title, 6.2f, pal.onSurface, true, b, 2))
            root.addView(text(svc, tx.warn, 3.4f, pal.onSurfaceVariant, false, b, 2), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1.5f) })
            root.addView(note, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1f) })
            root.addView(View(svc), LinearLayout.LayoutParams(1, 0, 1f))
            val list = LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                row(0, KeyEvent.KEYCODE_BUTTON_A, tx.start, tx.startSub).let { addView(it, LinearLayout.LayoutParams(MATCH, rowH)) }
                row(1, KeyEvent.KEYCODE_BUTTON_B, tx.stay, tx.staySub).let { addView(it, LinearLayout.LayoutParams(MATCH, rowH).apply { topMargin = gap }) }
                row(2, KeyEvent.KEYCODE_HOME, tx.home, tx.homeSub).let { addView(it, LinearLayout.LayoutParams(MATCH, rowH).apply { topMargin = gap }) }
            }
            if (wide) {
                // 16:9 and 4:3: the new game's cover on the left, exactly as tall as the list beside it
                val side = 3 * rowH + 2 * gap
                root.addView(LinearLayout(svc).apply {
                    addView(pic(svc, new.rom, listOf("icon"), ImageView.ScaleType.CENTER_CROP, new.pkg).apply {
                        background = Look.shape(svc, pixel, pal.tile, b.u * 4); clipToOutline = true
                    }, LinearLayout.LayoutParams(side, side))
                    addView(list, LinearLayout.LayoutParams(0, side, 1f).apply { marginStart = pad })
                }, LinearLayout.LayoutParams(MATCH, WRAP))
            } else root.addView(list, LinearLayout.LayoutParams(MATCH, WRAP)) // near-square screens: the list over the full width
            root.addView(View(svc), LinearLayout.LayoutParams(1, 0, 1f))
            root.addView(legend(svc, pal, b, listOf(KeyEvent.KEYCODE_BUTTON_START to t("Bild", "Picture"), KeyEvent.KEYCODE_BUTTON_SELECT to other)), LinearLayout.LayoutParams(MATCH, b.px(7f)))
        } else {
            // Spotlight: the question in a box, two big buttons, the home bar along the bottom
            root.addView(LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = Look.shape(svc, pixel, pal.surfaceHigh, b.u * 4)
                setPadding(b.px(5f), b.px(4f), b.px(5f), b.px(4f))
                addView(text(svc, tx.title, 5.8f, pal.onSurface, true, b, 2, true))
                addView(text(svc, tx.warn, 3.4f, pal.onSurfaceVariant, false, b, 2, true), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) })
                note.gravity = Gravity.CENTER
                addView(note, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1f) })
            }, LinearLayout.LayoutParams(MATCH, WRAP))
            root.addView(View(svc), LinearLayout.LayoutParams(1, 0, 1f))
            val btnH = b.px(23f)
            fun big(i: Int, code: Int, label: String) = LinearLayout(svc).apply {
                gravity = Gravity.CENTER
                addView(chipOf(code, 6f))
                val l = text(svc, label, 5.6f, pal.onSurface, true, b)
                addView(l, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(2.5f) })
                isClickable = true; setOnClickListener { act(i) }
                options[i] = Option(this, l, null, b.u * 5)
            }
            root.addView(LinearLayout(svc).apply {
                addView(big(1, KeyEvent.KEYCODE_BUTTON_B, tx.stay), LinearLayout.LayoutParams(0, MATCH, 1f))
                addView(big(0, KeyEvent.KEYCODE_BUTTON_A, tx.start), LinearLayout.LayoutParams(0, MATCH, 1f).apply { marginStart = b.px(4f) })
            }, LinearLayout.LayoutParams(MATCH, btnH))
            root.addView(View(svc), LinearLayout.LayoutParams(1, 0, 1f))
            val homeH = b.px(13f)
            root.addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER
                addView(chipOf(KeyEvent.KEYCODE_HOME, 5.5f))
                val l = text(svc, tx.home, 4.4f, pal.onSurface, true, b)
                addView(l, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(2.5f) })
                isClickable = true; setOnClickListener { act(2) }
                options[2] = Option(this, l, null, homeH / 2f)
            }, LinearLayout.LayoutParams(MATCH, homeH))
            root.addView(legend(svc, pal, b, listOf(KeyEvent.KEYCODE_BUTTON_SELECT to other)), LinearLayout.LayoutParams(MATCH, b.px(7f)).apply { topMargin = b.px(1.5f) })
        }

        val stroke = maxOf(1, svc.dp(1))
        // only the chosen option is coloured; the others plain on the tile colour
        val mark: (Int) -> Unit = { sel ->
            options.forEachIndexed { i, o ->
                o ?: return@forEachIndexed
                val on = i == sel
                o.box.background = Look.shape(svc, pixel, if (on) acc else pal.tile, o.radius, if (on) 0 else stroke, if (on) 0 else pal.outline)
                o.label.setTextColor(if (on) onColor(acc) else pal.onSurface)
                o.sub?.setTextColor(if (on) (onColor(acc) and 0x00FFFFFF) or 0xCC000000.toInt() else pal.onSurfaceVariant)
            }
        }
        return Bottom(root, mark, note)
    }
}
