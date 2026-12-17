package io.github.ninte86hl.hugminn

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Rune Creator (Michel 17.12.): own templates for Rune's cartridges and discs – an own base picture or Hugminn's
 * drawn medium, with own pictures (maker or system logos …), texts and areas on it, and the places where Rune puts
 * the game's picture, logo and region. Above the preview (drag a layer, pinch to resize), below the tools.
 * Every change is kept at once.
 */
class RuneCreatorActivity : Activity() {
    private val shapes = Rune.Shape.values()
    private var si = 0
    private lateinit var set: RuneTemplates.Set
    private var ti = 0
    private var sel = -1
    private var coverTest = false

    private lateinit var previewHost: FrameLayout
    private lateinit var overlay: Overlay
    private var medium: Rune.Medium? = null
    private lateinit var tools: LinearLayout
    private lateinit var status: TextView

    private val key get() = shapes[si].name
    private val tpl: RuneTemplates.Template get() = set.list[ti]
    private val layer: RuneTemplates.Layer? get() = tpl.layers.getOrNull(sel)

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF15171C.toInt()) }
        previewHost = FrameLayout(this).apply { setBackgroundColor(0xFF22252C.toInt()); setPadding(dp(16f), dp(16f), dp(16f), dp(16f)) }
        overlay = Overlay()
        val previewFrame = FrameLayout(this)
        previewFrame.addView(previewHost, FrameLayout.LayoutParams(-1, -1))
        previewFrame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(previewFrame, LinearLayout.LayoutParams(-1, 0, 0.42f))
        status = TextView(this).apply { setTextColor(0xFF8FA3B8.toInt()); textSize = 12f; setPadding(dp(12f), dp(4f), dp(12f), dp(4f)) }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        tools = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10f), dp(4f), dp(10f), dp(16f)) }
        root.addView(ScrollView(this).apply { addView(tools) }, LinearLayout.LayoutParams(-1, 0, 0.58f))
        setContentView(root)
        loadSystem()
    }

    // ------------------------------------------------------------------ state

    private fun loadSystem() {
        set = RuneTemplates.load(this, key)
        if (set.list.isEmpty()) set.list += RuneTemplates.Template(t("Vorlage 1", "Template 1"))
        ti = set.active.takeIf { it in set.list.indices } ?: 0
        sel = -1
        rebuild()
    }

    private fun save() { RuneTemplates.save(this, key, set); status.text = t("Gespeichert", "Saved") + " · " + info() }
    private fun changed() { save(); refreshPreview() }

    private fun info(): String {
        val use = if (set.active == ti) t("wird in Rune verwendet", "used in Rune") else t("nicht in Rune verwendet", "not used in Rune")
        return "${tpl.name} (${ti + 1}/${set.list.size}) · $use"
    }

    // ------------------------------------------------------------------ preview

    private fun testPicture(cover: Boolean): Bitmap {
        val w = if (cover) 300 else 300; val h = if (cover) 420 else 300
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), 0xFF5AC0F0.toInt(), 0xFF2A3A9A.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p); p.shader = null
        p.color = 0xFFF2C14E.toInt(); c.drawCircle(w / 2f, h * 0.58f, w * 0.18f, p)
        p.color = Color.WHITE; p.textSize = w * 0.11f; p.textAlign = Paint.Align.CENTER; p.isFakeBoldText = true
        c.drawText(t("SPIELBILD", "GAME ART"), w / 2f, h * 0.2f, p)
        return b
    }

    private fun refreshPreview() {
        previewHost.removeAllViews()
        val m = Rune.Medium(this, shapes[si], 0xFF8E8E93.toInt().let { shellOf() }, 0, t("Spielname", "Game name"), "PAL", false, tpl)
        m.labelIsCover = coverTest
        m.label = testPicture(coverTest)
        previewHost.addView(m, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        medium = m
        m.post { overlay.invalidate() }
    }

    private fun shellOf(): Int = when (shapes[si]) {
        Rune.Shape.SNES -> 0xFFB4B5BB.toInt(); Rune.Shape.SNES_US -> 0xFF8B8996.toInt(); Rune.Shape.N64 -> 0xFF9C9DA5.toInt()
        Rune.Shape.MD, Rune.Shape.MD_JP, Rune.Shape.SMS, Rune.Shape.GG -> 0xFF1C1D21.toInt()
        Rune.Shape.GBC, Rune.Shape.DS -> 0xFF3A3C44.toInt(); Rune.Shape.GBA -> 0xFF5A5C64.toInt()
        Rune.Shape.HUCARD, Rune.Shape.UMD, Rune.Shape.N3DS -> 0xFFE6E7EA.toInt(); Rune.Shape.FAMICOM -> 0xFFB8443E.toInt()
        else -> 0xFF8E8E93.toInt()
    }

    /** The selection frame over the preview; dragging moves the chosen layer, two fingers resize it. */
    inner class Overlay : View(this@RuneCreatorActivity) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(2f).toFloat(); color = 0xFF4C8DFF.toInt() }
        private var lastX = 0f; private var lastY = 0f
        private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { layer?.let { scale(it, d.scaleFactor, d.scaleFactor) }; invalidate(); return true }
            override fun onScaleEnd(d: ScaleGestureDetector) { changed() }
        })
        private fun box(): RectF? {
            val m = medium ?: return null
            val l = IntArray(2); val o = IntArray(2); m.getLocationOnScreen(l); getLocationOnScreen(o)
            return RectF((l[0] - o[0]).toFloat(), (l[1] - o[1]).toFloat(), (l[0] - o[0] + m.width).toFloat(), (l[1] - o[1] + m.height).toFloat())
        }
        override fun onDraw(c: Canvas) {
            val b = box() ?: return
            val ly = layer ?: return
            c.save(); val r = RectF(b.left + ly.x * b.width(), b.top + ly.y * b.height(), b.left + (ly.x + ly.w) * b.width(), b.top + (ly.y + ly.h) * b.height())
            c.rotate(ly.rot, r.centerX(), r.centerY()); c.drawRect(r, p); c.restore()
        }
        override fun onTouchEvent(e: MotionEvent): Boolean {
            scaler.onTouchEvent(e)
            val b = box() ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x; lastY = e.y
                    // a touch on a layer chooses it (topmost first)
                    val fx = (e.x - b.left) / b.width(); val fy = (e.y - b.top) / b.height()
                    val hit = tpl.layers.indices.reversed().firstOrNull { i -> val l = tpl.layers[i]; fx in l.x..(l.x + l.w) && fy in l.y..(l.y + l.h) }
                    if (hit != null && hit != sel) { sel = hit; rebuildTools() }
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && !scaler.isInProgress) layer?.let {
                    val dx = (e.x - lastX) / b.width(); val dy = (e.y - lastY) / b.height()
                    follower(it)?.let { a -> a.x += dx; a.y += dy }
                    it.x += dx; it.y += dy; lastX = e.x; lastY = e.y
                    refreshPreview()
                }
                MotionEvent.ACTION_UP -> if (layer != null) changed()
            }
            return true
        }
    }

    /** The game's art that sits in [l]'s window (placed there on import): moves and sizes along with it. */
    private fun follower(l: RuneTemplates.Layer): RuneTemplates.Layer? {
        if (l.type != "img") return null
        val i = tpl.layers.indexOf(l)
        return tpl.layers.getOrNull(i - 1)?.takeIf { it.type == "art" && it.under == l.under && it.x >= l.x - 0.001f && it.y >= l.y - 0.001f && it.x + it.w <= l.x + l.w + 0.001f && it.y + it.h <= l.y + l.h + 0.001f }
    }

    private fun scale(l: RuneTemplates.Layer, fx: Float, fy: Float) {
        follower(l)?.let { a ->
            val cx = l.x + l.w / 2; val cy = l.y + l.h / 2
            a.x = cx + (a.x - cx) * fx; a.y = cy + (a.y - cy) * fy; a.w *= fx; a.h *= fy
        }
        val cx = l.x + l.w / 2; val cy = l.y + l.h / 2
        l.w = (l.w * fx).coerceIn(0.02f, 3f); l.h = (l.h * fy).coerceIn(0.02f, 3f)
        l.x = cx - l.w / 2; l.y = cy - l.h / 2
        refreshPreview()
    }

    // ------------------------------------------------------------------ tools

    private fun rebuild() { refreshPreview(); rebuildTools(); status.text = info() }

    private fun btn(text: String, weight: Float = 1f, accent: Boolean = false, click: () -> Unit) = Button(this).apply {
        this.text = text; isAllCaps = false; textSize = 13f
        setTextColor(if (accent) 0xFF111111.toInt() else 0xFFE8ECF2.toInt())
        background = rounded(if (accent) 0xFF6CCB74.toInt() else 0xFF272B33.toInt(), dp(10f).toFloat())
        minHeight = dp(40f); minimumHeight = dp(40f)
        setOnClickListener { click() }
        layoutParams = LinearLayout.LayoutParams(0, -2, weight).apply { setMargins(dp(3f), dp(3f), dp(3f), dp(3f)) }
    }
    private fun row(vararg views: View) = LinearLayout(this).apply { views.forEach { addView(it) } }
    private fun head(s: String) = TextView(this).apply { text = s; setTextColor(0xFF8FA3B8.toInt()); textSize = 11f; setPadding(dp(6f), dp(12f), 0, dp(2f)) }

    private fun rebuildTools() {
        tools.removeAllViews()
        tools.addView(row(btn("◀", 0.5f) { si = (si - 1 + shapes.size) % shapes.size; loadSystem() },
            TextView(this).apply { text = shapes[si].name; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, -1, 2f) },
            btn("▶", 0.5f) { si = (si + 1) % shapes.size; loadSystem() }))

        tools.addView(head(t("VORLAGE", "TEMPLATE")))
        tools.addView(row(
            btn("◀ ${tpl.name} ▶", 2f) { ti = (ti + 1) % set.list.size; sel = -1; rebuild() },
            btn(t("Neu", "New")) { set.list += RuneTemplates.Template(t("Vorlage ${set.list.size + 1}", "Template ${set.list.size + 1}")); ti = set.list.size - 1; sel = -1; save(); rebuild() },
            btn(t("Kopie", "Copy")) { val c = RuneTemplates.Template.of(tpl.json()).apply { name = "$name +" }; set.list += c; ti = set.list.size - 1; save(); rebuild() }))
        tools.addView(row(
            btn(if (set.active == ti) t("✓ In Rune verwendet", "✓ Used in Rune") else t("In Rune verwenden", "Use in Rune"), 2f, set.active == ti) {
                set.active = if (set.active == ti) -1 else ti; save(); rebuildTools() },
            btn(t("Umbenennen", "Rename")) { ask(t("Name", "Name"), tpl.name) { tpl.name = it; save(); rebuildTools() } },
            btn(t("Löschen", "Delete")) {
                if (set.active == ti) set.active = -1 else if (set.active > ti) set.active--
                set.list.removeAt(ti); if (set.list.isEmpty()) set.list += RuneTemplates.Template(t("Vorlage 1", "Template 1"))
                ti = 0; sel = -1; save(); rebuild() }))

        tools.addView(head(t("GRUNDFORM", "BASE")))
        tools.addView(row(
            btn("Hugminn", 1f, tpl.base.isEmpty()) { tpl.base = ""; changed(); rebuildTools() },
            btn(t("Eigene Grafik …", "Own picture …"), 1f, tpl.base.isNotEmpty()) { pick(REQ_BASE) },
            btn(if (tpl.raster) t("Raster: an", "Raster: on") else t("Raster: aus", "Raster: off")) { tpl.raster = !tpl.raster; changed(); rebuildTools() }))

        tools.addView(head(t("EBENEN (unten = vorne)", "LAYERS (last = front)")))
        if (tpl.layers.isEmpty()) tools.addView(TextView(this).apply { text = t("Noch keine – unten hinzufügen", "None yet – add below"); setTextColor(0xFF8FA3B8.toInt()); setPadding(dp(8f), dp(4f), 0, dp(4f)) })
        tpl.layers.forEachIndexed { i, l ->
            tools.addView(row(btn((if (i == sel) "▶ " else "") + layerName(l) + (if (l.under) t("  · unter Grundform", "  · below base") else ""), 1f, i == sel) { sel = if (sel == i) -1 else i; rebuildTools(); overlay.invalidate() }))
        }

        tools.addView(head(t("HINZUFÜGEN", "ADD")))
        tools.addView(row(
            btn(t("Bild …", "Picture …")) { pick(REQ_IMG) },
            btn(t("Text", "Text")) { ask(t("Text", "Text"), "") { add(RuneTemplates.Layer("text", 0.3f, 0.4f, 0.4f, 0.12f, text = it)) } },
            btn(t("Fläche", "Area")) { add(RuneTemplates.Layer("rect", 0.1f, 0.1f, 0.8f, 0.3f, color = 0xFF141417.toInt())) }))
        tools.addView(row(
            btn(t("Spielbild", "Game art")) { add(RuneTemplates.Layer("art", 0.3f, 0.15f, 0.4f, 0.4f, round = shapes[si].disc, crop = true)) },
            btn(t("Spiel-Logo", "Game logo")) { add(RuneTemplates.Layer("logo", 0.2f, 0.6f, 0.6f, 0.15f, color = Color.WHITE)) },
            btn(t("Region", "Region")) { add(RuneTemplates.Layer("region", 0.7f, 0.1f, 0.2f, 0.1f, color = Color.WHITE)) }))

        val l = layer ?: return
        tools.addView(head(t("AUSGEWÄHLT: ", "SELECTED: ") + layerName(l)))
        val step = 0.01f
        tools.addView(row(btn("←") { follower(l)?.let { it.x -= step }; l.x -= step; changed() }, btn("↑") { follower(l)?.let { it.y -= step }; l.y -= step; changed() }, btn("↓") { follower(l)?.let { it.y += step }; l.y += step; changed() }, btn("→") { follower(l)?.let { it.x += step }; l.x += step; changed() }))
        tools.addView(row(btn(t("Größer", "Bigger")) { scale(l, 1.05f, 1.05f); save() }, btn(t("Kleiner", "Smaller")) { scale(l, 0.95f, 0.95f); save() },
            btn(t("Breiter", "Wider")) { scale(l, 1.05f, 1f); save() }, btn(t("Schmaler", "Narrower")) { scale(l, 0.95f, 1f); save() }))
        tools.addView(row(btn(t("Höher", "Taller")) { scale(l, 1f, 1.05f); save() }, btn(t("Flacher", "Flatter")) { scale(l, 1f, 0.95f); save() },
            btn("⟲ 15°") { l.rot = (l.rot - 15f) % 360f; changed() }, btn("⟳ 15°") { l.rot = (l.rot + 15f) % 360f; changed() }))
        val opts = mutableListOf<View>()
        if (l.type in listOf("rect", "text", "logo", "region")) opts += btn(t("Farbe ▶", "Colour ▶")) {
            val i = COLOURS.indexOf(l.color); l.color = COLOURS[(i + 1) % COLOURS.size]; changed() }
        if (l.type == "text") opts += btn(t("Text …", "Text …")) { ask(t("Text", "Text"), l.text) { l.text = it; changed() } }
        if (l.type == "art" || l.type == "img") opts += btn(if (l.crop) t("Füllen", "Fill") else t("Ganz", "Whole")) { l.crop = !l.crop; changed(); rebuildTools() }
        if (l.type == "art" || l.type == "rect") opts += btn(if (l.round) t("Rund", "Round") else t("Eckig", "Square")) { l.round = !l.round; changed(); rebuildTools() }
        if (opts.isNotEmpty()) tools.addView(row(*opts.toTypedArray()))
        tools.addView(row(
            btn(if (l.under) t("Über Grundform", "Above base") else t("Unter Grundform", "Below base")) { l.under = !l.under; changed(); rebuildTools() },
            btn(t("Nach vorn", "Forward")) { if (sel < tpl.layers.size - 1) { tpl.layers.add(sel + 1, tpl.layers.removeAt(sel)); sel++ }; changed(); rebuildTools() },
            btn(t("Nach hinten", "Back")) { if (sel > 0) { tpl.layers.add(sel - 1, tpl.layers.removeAt(sel)); sel-- }; changed(); rebuildTools() }))
        tools.addView(row(btn(t("Testbild: ", "Test art: ") + (if (coverTest) "Cover" else "Icon")) { coverTest = !coverTest; refreshPreview(); rebuildTools() },
            btn(t("Ebene entfernen", "Remove layer")) { tpl.layers.removeAt(sel); sel = -1; changed(); rebuildTools() }))
    }

    private fun layerName(l: RuneTemplates.Layer) = when (l.type) {
        "img" -> t("Bild", "Picture"); "text" -> t("Text „${l.text}“", "Text “${l.text}”"); "rect" -> t("Fläche", "Area")
        "art" -> t("Spielbild (Platzhalter)", "Game art (placeholder)"); "logo" -> t("Spiel-Logo (Platzhalter)", "Game logo (placeholder)")
        "region" -> t("Region (automatisch)", "Region (automatic)"); else -> l.type
    }

    private fun add(l: RuneTemplates.Layer) { tpl.layers += l; sel = tpl.layers.size - 1; changed(); rebuildTools() }

    private fun ask(title: String, value: String, done: (String) -> Unit) {
        val e = EditText(this).apply { setText(value); setSelection(value.length) }
        AlertDialog.Builder(this).setTitle(title).setView(e)
            .setPositiveButton("OK") { _, _ -> done(e.text.toString()) }.setNegativeButton(t("Abbrechen", "Cancel"), null).show()
    }

    private fun pick(req: Int) {
        runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), req) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        val name = RuneTemplates.importAsset(this, uri) ?: run { status.text = t("Bild konnte nicht gelesen werden", "Picture could not be read"); return }
        when (requestCode) {
            REQ_BASE -> {
                tpl.base = name
                // a see-through window in the picture: the game's art goes there, below the base
                val win = RuneTemplates.bitmap(this, name)?.let { RuneTemplates.window(it) }
                if (win != null && tpl.layers.none { it.type == "art" }) {
                    tpl.layers.add(0, RuneTemplates.Layer("art", win[0], win[1], win[2] - win[0], win[3] - win[1], crop = true, round = shapes[si].disc, under = true))
                    status.text = t("Bildfeld erkannt", "Picture window found")
                }
                changed(); rebuildTools()
            }
            REQ_IMG -> {
                val b = RuneTemplates.bitmap(this, name)
                val ar = b?.let { it.width.toFloat() / it.height } ?: 1f
                val mr = medium?.ratio ?: 1f
                val own = b?.let { RuneTemplates.window(it) }
                val baseWin = RuneTemplates.bitmap(this, tpl.base)?.let { RuneTemplates.window(it) }
                if (own != null && baseWin != null) {
                    // a label with a window into the base's window (Michel 17.12.: NES cart + black label): the label
                    // fills the cart's recess, the game's art sits in the label's window, both below the base
                    val l = RuneTemplates.Layer("img", baseWin[0], baseWin[1], baseWin[2] - baseWin[0], baseWin[3] - baseWin[1], file = name, under = true)
                    val art = tpl.layers.firstOrNull { it.type == "art" } ?: RuneTemplates.Layer("art", 0f, 0f, 0f, 0f, crop = true)
                    tpl.layers.remove(art)
                    art.x = l.x + own[0] * l.w; art.y = l.y + own[1] * l.h; art.w = (own[2] - own[0]) * l.w; art.h = (own[3] - own[1]) * l.h; art.under = true
                    tpl.layers.add(0, art); tpl.layers.add(1, l); sel = 1
                    status.text = t("Etikett ins Fenster gesetzt, Spielbild in sein Fenster", "Label set into the window, game art into its window")
                    changed(); rebuildTools()
                } else if (own != null) {
                    // a picture with a window: the game's art goes into it, below the picture
                    val w = 0.4f; val h = (w * mr / ar).coerceIn(0.05f, 0.95f)
                    val l = RuneTemplates.Layer("img", 0.3f, 0.05f, w, h, file = name)
                    tpl.layers += RuneTemplates.Layer("art", l.x + own[0] * w, l.y + own[1] * h, (own[2] - own[0]) * w, (own[3] - own[1]) * h, crop = true)
                    add(l)
                } else {
                    val w = 0.3f; val h = (w * mr / ar).coerceIn(0.03f, 0.9f)
                    add(RuneTemplates.Layer("img", 0.35f, 0.1f, w, h, file = name))
                }
            }
        }
    }

    companion object {
        private const val REQ_BASE = 71
        private const val REQ_IMG = 72
        private val COLOURS = listOf(0xFFFFFFFF.toInt(), 0xFF141417.toInt(), 0xFFF2C14E.toInt(), 0xFFB8302C.toInt(), 0xFF2A5AC8.toInt(),
            0xFF4AAA6A.toInt(), 0xFF8E8E93.toInt(), 0xFFD0D2D6.toInt(), 0xFFF2EEE2.toInt(), 0xFFA8262A.toInt())
    }
}
