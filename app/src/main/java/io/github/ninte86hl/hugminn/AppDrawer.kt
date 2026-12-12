package io.github.ninte86hl.hugminn

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Two screens: Hugminn's own app list on the free screen ("Apps" button of the companion). Tapping an app
 * starts it on that screen, the game on the other one goes on. Quick start row (apps pinned with a long
 * press), five tabs (all, media, games, emulators, tools), grid or list. For touch.
 */
object AppDrawer {
    private var view: View? = null
    private var wm: WindowManager? = null
    @Volatile var isOpen = false
        private set

    private class App(val pkg: String, val label: String, val icon: Drawable?, val cat: Int)

    private const val ALL = 0; private const val MEDIA = 1; private const val GAMES = 2; private const val EMUS = 3; private const val TOOLS = 4
    private var tab = ALL
    private var focusFirst = true

    /** Back to the companion; the buttons go back to the app on the top screen. */
    private fun back(svc: HugminnService) {
        close()
        runCatching { CocoonArt.refresh(svc) }
        val top = svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) ?: return
        val task = svc.taskOf(top)
        if (task > 0) runCatching { svc.getSystemService(android.app.ActivityManager::class.java).moveTaskToFront(task, 0) }
    }
    private var apps: List<App> = emptyList()

    private fun pins(svc: HugminnService): Set<String> = svc.getSharedPreferences("drawer", 0).getStringSet("pins", emptySet()) ?: emptySet()
    private fun setPin(svc: HugminnService, pkg: String, on: Boolean) {
        val s = pins(svc).toMutableSet(); if (on) s += pkg else s -= pkg
        svc.getSharedPreferences("drawer", 0).edit().putStringSet("pins", s).apply()
    }
    private fun listView(svc: HugminnService) = svc.getSharedPreferences("drawer", 0).getBoolean("list", false)
    private fun setListView(svc: HugminnService, on: Boolean) = svc.getSharedPreferences("drawer", 0).edit().putBoolean("list", on).apply()

    /** Every app with a start screen (not Hugminn, not launchers), with its tab (root-free, off the main thread). */
    private fun load(svc: HugminnService): List<App> {
        val pm = svc.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .filter { it.packageName != svc.packageName && !Apps.isHome(svc, it.packageName) }
            .map { ai ->
                val cat = when {
                    Apps.typeOf(ai.packageName) != AppType.APP -> EMUS
                    ai.category == ApplicationInfo.CATEGORY_GAME -> GAMES
                    ai.category == ApplicationInfo.CATEGORY_AUDIO || ai.category == ApplicationInfo.CATEGORY_VIDEO || ai.category == ApplicationInfo.CATEGORY_IMAGE -> MEDIA
                    else -> TOOLS
                }
                App(ai.packageName, Apps.label(svc, ai.packageName), runCatching { pm.getApplicationIcon(ai) }.getOrNull(), cat)
            }.sortedBy { it.label.lowercase() }
    }

    fun open(svc: HugminnService, display: Int) {
        close()
        isOpen = true
        focusFirst = true
        CocoonArt.hide()
        Thread {
            val list = runCatching { load(svc) }.getOrDefault(emptyList())
            svc.ui.post { apps = list; if (isOpen) show(svc, display) }
        }.start()
    }

    fun close() {
        isOpen = false
        val v = view ?: return
        view = null
        runCatching { wm?.removeViewImmediate(v) }
        wm = null
    }

    private fun show(svc: HugminnService, display: Int) {
        view?.let { runCatching { wm?.removeViewImmediate(it) } }
        val pal = Palette(svc)
        val px = svc.prefs.uiStyle == UiStyle.PIXEL
        val face = Look.font(svc, px, false)
        val bold = Look.font(svc, px, true)
        fun label(s: String, sp: Float, c: Int, b: Boolean = false) = TextView(svc).apply {
            text = s; textSize = sp; setTextColor(c); typeface = if (b) bold else face; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val onGround = if (Backdrop.active(svc)) pal.onSurface else pal.onSurfaceVariant
        var first: View? = null
        // controller: what has the focus gets a ring in the design's colour
        fun View.selectable(r: Int, isFirst: Boolean = false): View {
            isFocusable = true
            setOnFocusChangeListener { v, has -> v.foreground = if (has) Look.shape(svc, px, 0, svc.dp(r).toFloat(), svc.dp(2), pal.primary) else null }
            if (isFirst && first == null) first = this
            return this
        }
        // the controller works only the list while it is open (its window takes the buttons of this screen)
        val root = object : LinearLayout(svc) {
            override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
                val code = Ui.logical(e.keyCode)
                val mine = code in setOf(android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER,
                    android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent.KEYCODE_BUTTON_L1, android.view.KeyEvent.KEYCODE_BUTTON_R1,
                    android.view.KeyEvent.KEYCODE_BUTTON_SELECT, android.view.KeyEvent.KEYCODE_BUTTON_Y)
                if (!mine) return super.dispatchKeyEvent(e)
                if (e.action != android.view.KeyEvent.ACTION_UP) return true
                when (code) {
                    android.view.KeyEvent.KEYCODE_BUTTON_A, android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> findFocus()?.performClick()
                    android.view.KeyEvent.KEYCODE_BUTTON_B, android.view.KeyEvent.KEYCODE_BACK -> back(svc)
                    android.view.KeyEvent.KEYCODE_BUTTON_L1 -> { tab = (tab + 4) % 5; focusFirst = true; show(svc, display) }
                    android.view.KeyEvent.KEYCODE_BUTTON_R1 -> { tab = (tab + 1) % 5; focusFirst = true; show(svc, display) }
                    android.view.KeyEvent.KEYCODE_BUTTON_SELECT -> { setListView(svc, !listView(svc)); focusFirst = true; show(svc, display) }
                    android.view.KeyEvent.KEYCODE_BUTTON_Y -> findFocus()?.performLongClick()
                }
                return true
            }
        }.apply {
            orientation = LinearLayout.VERTICAL; background = Look.ground(svc, pal); isClickable = true
            setPadding(svc.dp(18), svc.dp(10), svc.dp(18), svc.dp(12))
        }
        // header: "Muninn · Apps", battery and clock
        val head = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label("Muninn", 18f, 0xFF2F7DF0.toInt(), true))
        head.addView(label("  ·  Apps", 14f, onGround), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        svc.getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it >= 0 }?.let {
            head.addView(label("$it %", 13f, onGround).apply { setPadding(0, 0, svc.dp(12), 0) })
        }
        head.addView(android.widget.TextClock(svc).apply { format24Hour = "HH:mm"; format12Hour = "h:mm"; textSize = 15f; setTextColor(pal.onSurface); typeface = bold })
        root.addView(head)

        fun start(a: App) {
            val i = svc.packageManager.getLaunchIntentForPackage(a.pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) ?: return
            val r = runCatching { svc.startActivity(i, android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()) }
            Glyphs.note("apps: ${a.pkg} auf #$display · ${r.exceptionOrNull() ?: "ok"}")
            if (r.isFailure) Notice.show(svc, t("${a.label} startet nicht auf diesem Bildschirm", "${a.label} won't start on this screen"), corner = true)
            else close()
        }
        val pinned = pins(svc)
        fun tile(a: App, size: Int, withName: Boolean): View = FrameLayout(svc).apply {
            val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            col.addView(ImageView(svc).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(svc.dp(size), svc.dp(size)))
            if (withName) col.addView(label(a.label, 11f, pal.onSurface).apply { gravity = Gravity.CENTER; setPadding(0, svc.dp(3), 0, 0) },
                LinearLayout.LayoutParams(svc.dp(size + 22), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            // pinned: the pin at the icon's lower right, like the switcher's
            if (a.pkg in pinned) addView(FrameLayout(svc).apply {
                background = Look.shape(svc, px, 0xCC000000.toInt(), svc.dp(10).toFloat())
                addView(IconView(svc, IconView.Kind.PIN, 12).styled(pal, px).apply { setColor(pal.primary) }, FrameLayout.LayoutParams(svc.dp(12), svc.dp(12), Gravity.CENTER))
            }, FrameLayout.LayoutParams(svc.dp(20), svc.dp(20), Gravity.TOP or Gravity.END).apply { topMargin = svc.dp(size - 14) })
            isClickable = true
            setOnClickListener { start(a) }
            setOnLongClickListener { setPin(svc, a.pkg, a.pkg !in pinned); show(svc, display); true }
        }.selectable(12, isFirst = true)

        // quick start: the pinned apps (gone while none is pinned)
        val quick = apps.filter { it.pkg in pinned }
        if (quick.isNotEmpty()) {
            root.addView(label(t("Schnellstart", "Quick start"), 12f, onGround).apply { setPadding(0, svc.dp(8), 0, svc.dp(4)) })
            val row = LinearLayout(svc)
            quick.forEach { row.addView(tile(it, 44, true), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = svc.dp(8) }) }
            root.addView(HorizontalScrollView(svc).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }

        // the five tabs
        val names = listOf(t("Alle", "All"), t("Medien", "Media"), t("Spiele", "Games"), t("Emulatoren", "Emulators"), "Tools")
        val tabs = LinearLayout(svc).apply { setPadding(0, svc.dp(8), 0, svc.dp(6)) }
        names.forEachIndexed { i, n ->
            val on = i == tab
            tabs.addView(label(n, 13f, if (on) pal.onPrimary else onGround, on).apply {
                gravity = Gravity.CENTER; setPadding(svc.dp(12), svc.dp(5), svc.dp(12), svc.dp(5))
                if (on) background = Look.shape(svc, px, pal.primary, svc.dp(14).toFloat())
                isClickable = true; setOnClickListener { tab = i; focusFirst = true; show(svc, display) }
            }.selectable(14), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = svc.dp(4) })
        }
        root.addView(HorizontalScrollView(svc).apply { isHorizontalScrollBarEnabled = false; addView(tabs) })

        // the apps of the tab: grid (6 across) or list
        val shown = if (tab == ALL) apps else apps.filter { it.cat == tab }
        val body = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        if (shown.isEmpty()) body.addView(label(t("Keine Apps in dieser Kategorie", "No apps in this category"), 13f, onGround).apply { setPadding(0, svc.dp(16), 0, 0) })
        else if (listView(svc)) shown.forEach { a ->
            body.addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(svc.dp(4), svc.dp(6), svc.dp(4), svc.dp(6))
                addView(ImageView(svc).apply { setImageDrawable(a.icon) }, LinearLayout.LayoutParams(svc.dp(32), svc.dp(32)))
                addView(label(a.label, 15f, pal.onSurface).apply { setPadding(svc.dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (a.pkg in pinned) addView(IconView(svc, IconView.Kind.PIN, 16).styled(pal, px).apply { setColor(pal.primary) }, LinearLayout.LayoutParams(svc.dp(18), svc.dp(18)))
                isClickable = true
                setOnClickListener { start(a) }
                setOnLongClickListener { setPin(svc, a.pkg, a.pkg !in pinned); show(svc, display); true }
            }.selectable(10, isFirst = true))
        } else shown.chunked(6).forEach { chunk ->
            val r = LinearLayout(svc).apply { setPadding(0, svc.dp(4), 0, svc.dp(4)) }
            chunk.forEach { r.addView(tile(it, 40, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
            repeat(6 - chunk.size) { r.addView(View(svc), LinearLayout.LayoutParams(0, 1, 1f)) }
            body.addView(r)
        }
        root.addView(ScrollView(svc).apply { isVerticalScrollBarEnabled = false; addView(body) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // below: back to the companion, grid ⇄ list, the hint for pinning
        val bar = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, svc.dp(8), 0, 0) }
        fun pill(s: String, act: () -> Unit) = label(s, 14f, pal.onSurface).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(svc.dp(14), 0, svc.dp(16), 0)
            background = Look.shape(svc, px, pal.tile, svc.dp(20).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else 0, pal.tileEdge)
            isClickable = true; setOnClickListener { act() }
        }.selectable(20)
        bar.addView(pill("‹  " + t("Zurück", "Back")) { back(svc) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(40)))
        bar.addView(pill(if (listView(svc)) t("Raster", "Grid") else t("Liste", "List")) { setListView(svc, !listView(svc)); show(svc, display) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, svc.dp(40)).apply { marginStart = svc.dp(8) })
        bar.addView(label(t("A öffnen · B zurück · L1/R1 Reiter · Select Ansicht · Y/lang: anheften", "A open · B back · L1/R1 tabs · Select view · Y/long: pin"), 11f, onGround).apply { gravity = Gravity.END },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(bar)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        val w = Displays.wmFor(svc, display)
        runCatching { w.addView(root, lp); view = root; wm = w }.onFailure { Crash.note(svc, it); isOpen = false }
        // the controller starts on the first app (again after a tab change)
        if (focusFirst || root.findFocus() == null) root.post { first?.requestFocus() }
        focusFirst = false
    }
}
