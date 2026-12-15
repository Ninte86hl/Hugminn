package io.github.ninte86hl.hugminn

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** Setup and settings: enable the service, choose what the Home gestures do, pick button glyphs. */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var pal: Palette
    private lateinit var content: LinearLayout
    private val buttons = mutableListOf<Button>()
    private val afterChange = mutableListOf<() -> Unit>()
    private var scroll: ScrollView? = null

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        actionBar?.hide()
        Crash.install(this)
        prefs = Prefs(this)
        prefs.keepOldStyle()
        Lang.init(this)
    }

    /** Test builds only: the updater (null in normal builds). */
    private val testUpdate: TestUpdateHook? by lazy { TestUpdateHook.find() }
    private var testChecked = false

    override fun onResume() {
        super.onResume()
        // test builds: on opening, look once for a newer test build
        if (!testChecked) { testChecked = true; testUpdate?.check(this, manual = false) }
        // first start: the introduction
        if (!prefs.setupDone) {
            prefs.setupDone = true
            startActivity(Intent(this, SetupActivity::class.java))
        }
        if (scroll == null) build() else refresh()
        // opened from the Control Center's "Background & tiles" menu: straight to the picture picker
        if (intent?.getBooleanExtra(EXTRA_PICK_BACKDROP, false) == true) {
            intent.removeExtra(EXTRA_PICK_BACKDROP)
            showPage("look")
            pickBackdrop()
        }
        // Android switches the service off after a crash: bring it back automatically (root only).
        if (HugminnService.instance == null && Root.available() && Device.whitelisted(this)) {
            thread {
                if (Device.restartService(this)) runOnUiThread {
                    Toast.makeText(this, tr("Hugminn wurde neu gestartet"), Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
        }
    }

    private fun d(v: Int) = dp(v)

    private fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        typeface = Look.font(this@MainActivity, pixel, bold)
    }

    /** The settings page shown (L1/R1 or touch on the tab bar; sub-pages via their › row). */
    private var page: String = "keys"

    // ---- emulator shortcuts: L1/R1 switch the emulator, keys are recorded by pressing them ----
    private var hotkeyEmus: List<String> = emptyList()
    private var hotkeyEmu: String? = null

    private fun switchEmu(dir: Int) {
        val l = hotkeyEmus
        if (l.isEmpty()) return
        val step = if (reverse) -dir else dir
        hotkeyEmu = l[((l.indexOf(hotkeyEmu).coerceAtLeast(0) + step) % l.size + l.size) % l.size]
        afterChange.forEach { it() }
    }

    /** Set while ◀ changes a value: [cycle] then goes backwards. */
    private var reverse = false

    /** Value buttons of rows: ◀ ▶ change them in place. */
    private val valueButtons = HashSet<Button>()

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> {
                if (event.repeatCount == 0) switchTab(if (event.keyCode == KeyEvent.KEYCODE_BUTTON_L1) -1 else 1)
                return true
            }
            KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y -> if (Glyphs.logical(event.keyCode) == KeyEvent.KEYCODE_BUTTON_X) {
                // the west button (Y on Nintendo layout, X otherwise): explanation of the selected row,
                // or of the last one looked at (after a touch nothing is focused)
                if (event.repeatCount == 0) ((currentFocus as? Button)?.let { helpOf[it] } ?: lastHelp)?.let { (l, sub) -> if (sub != null) showInfo(l, sub) }
                return true
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val f = currentFocus as? Button
                if (f != null && f in valueButtons) {
                    reverse = event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                    try { f.performClick() } finally { reverse = false }
                    return true
                }
            }
        }
        if (event.action == KeyEvent.ACTION_UP && event.keyCode in setOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1) || (event.action == KeyEvent.ACTION_UP && Glyphs.logical(event.keyCode) == KeyEvent.KEYCODE_BUTTON_X)) return true
        return super.dispatchKeyEvent(event)
    }

    private fun switchTab(dir: Int) {
        val i = pages.indexOfFirst { it.id == mainOf(page) }.coerceAtLeast(0)
        showPage(pages[(i + dir + pages.size) % pages.size].id)
        railOpen(true)
    }

    /** Waits for the buttons of a shortcut: everything held together counts, once they are let go. */
    private fun recordKeys(pkg: String, act: Hotkeys.Act) {
        val held = linkedSetOf<Int>()
        val combo = linkedSetOf<Int>()
        val msg = text(t("Halte die Tasten für „${act.label}“ gleichzeitig gedrückt und lass sie los.", "Hold the buttons for “${act.label}” together, then let go."), 15f, pal.onSurface).apply { setPadding(d(24), d(16), d(24), d(8)) }
        val dlg = android.app.AlertDialog.Builder(this)
            .setTitle(Apps.label(this, pkg))
            .setView(msg)
            .setNeutralButton(t("Nicht belegt", "Not set")) { _, _ -> Hotkeys.setKeys(this, pkg, act, intArrayOf()); afterChange.forEach { it() } }
            .setNegativeButton(t("Abbrechen", "Cancel"), null)
            .create()
        dlg.setOnKeyListener { d, code, e ->
            if (code == KeyEvent.KEYCODE_BACK && combo.isEmpty()) return@setOnKeyListener false
            when (e.action) {
                KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) {
                    held += code; combo += code
                    msg.text = combo.joinToString(" + ") { Hotkeys.name(it) }
                }
                KeyEvent.ACTION_UP -> {
                    held -= code
                    if (held.isEmpty() && combo.isNotEmpty()) {
                        Hotkeys.setKeys(this, pkg, act, combo.toIntArray())
                        afterChange.forEach { it() }
                        d.dismiss()
                    }
                }
            }
            true
        }
        dlg.show()
    }

    private class Page(val id: String, val icon: IconView.Kind, val de: String, val en: String, val parent: String? = null)

    /** The five areas (L1/R1 go through these). */
    private val pages = listOfNotNull(
        Page("keys", IconView.Kind.GAMEPAD, "Tasten", "Buttons"),
        Page("look", IconView.Kind.PALETTE, "Design", "Design"),
        Page("switcher", IconView.Kind.REFRESH, "Game Switcher", "Game Switcher"),
        Page("cc", IconView.Kind.SUN, "Control Center", "Control Center"),
        Page("perf", IconView.Kind.FAN, "Leistung & Lüfter", "Performance & fan"),
        Page("play", IconView.Kind.SCREEN, "Companion & Medien", "Companion & media"),
        Page("system", IconView.Kind.GEAR, "System", "System"),
        // test builds only: the tools for testing and evaluating
        if (Prefs.testBuild()) Page("debug", IconView.Kind.LIST, "Debugging", "Debugging") else null,
    )

    /** Pages behind a › row of an area; B goes back to the area. */
    private val subPages = listOf(
        Page("hotkeys", IconView.Kind.GAMEPAD, "Emulator-Kürzel", "Emulator shortcuts", "keys"),
        Page("lookMore", IconView.Kind.PALETTE, "Anpassen", "Customise", "look"),
        Page("screens", IconView.Kind.SCREEN, "Bildschirme pro App", "Screens per app", "play"),
    )

    private fun pageById(id: String) = pages.firstOrNull { it.id == id } ?: subPages.firstOrNull { it.id == id } ?: pages.first()

    /** The area a page belongs to (itself for an area). */
    private fun mainOf(id: String) = pageById(id).parent ?: pageById(id).id

    /** Which page a section belongs to (by its title). */
    private fun pageOf(title: String): String = when (title) {
        tr("Home-Taste"), t("Zusatztasten", "Extra buttons"), t("Controller & Bildschirme", "Controller & screens") -> "keys"
        t("Tastenkürzel", "Emulator shortcuts") -> "hotkeys"
        tr("Darstellung") -> "look"
        "Game Switcher" -> "switcher"
        "Control Center" -> "cc"
        t("Profile pro App", "Profiles per app"), t("Im Launcher", "In the launcher") -> "perf"
        t("Zweiter Bildschirm (Companion)", "Second screen (companion)"), "Cocoon" -> "play"
        "Debugging", "Feedback an Claude" -> "debug"
        else -> "system"
    }

    /** Every page is built once into its own column; switching only swaps the shown one. */
    private val contents = LinkedHashMap<String, LinearLayout>()

    private fun contentOf(id: String): LinearLayout = contents.getOrPut(id) {
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(4), d(20), d(20))
            val p = pageById(id)
            // sub-page: where you are, and how to get back
            if (p.parent != null) {
                val par = pageById(p.parent)
                addView(text(t(par.de, par.en) + "  ›  " + t(p.de, p.en), 15f, pal.onSurface, bold = true).apply { setPadding(d(4), d(14), 0, 0) })
                addView(text(t("B geht zurück", "B goes back"), 12f, pal.onSurfaceVariant).apply { setPadding(d(4), d(2), 0, 0) })
            }
        }
    }

    /** The page each section box belongs to (for its notes). */
    private val boxPage = HashMap<View, String>()

    private fun section(title: String, pageId: String = pageOf(title)): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(this@MainActivity, pixel, pal.surfaceHigh, d(20).toFloat())
            setPadding(d(16), d(8), d(16), d(8))
        }
        val c = contentOf(pageId)
        c.addView(text(title, 14f, pal.primary, bold = true).apply { setPadding(d(4), d(18), 0, d(6)) })
        c.addView(box)
        boxPage[box] = pageId
        return box
    }

    /** Two built-in screens (Duo, Thor): help, notes and button hints go to the lower one. */
    private var dualHelp = false

    /** Notes per page, on the lower screen instead of between the settings. */
    private val boxNotes = HashMap<View, MutableList<String>>()

    /** The section box of each row's button: its notes show as a quiet tip while the row is selected. */
    private val sectionOf = HashMap<View, View>()

    /** A short note in a section; with two screens it moves to the lower one. */
    private fun note(parent: LinearLayout, s: String) {
        if (dualHelp) { boxNotes.getOrPut(parent) { mutableListOf() } += s; return }
        parent.addView(text(s, 13f, pal.onSurfaceVariant).apply { setPadding(0, d(8), 0, d(6)) })
    }

    /** The › row of a sub-page, per sub-page (it gets the focus back on B). */
    private val linkOf = HashMap<String, Button>()

    /** A row that opens a sub-page (or does something else) instead of changing a value. */
    private fun link(parent: LinearLayout, label: String, sub: String?, value: String = "", target: String? = null, click: (() -> Unit)? = null): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(6))
            isFocusable = false
        }
        r.addView(text(label, 16f, pal.onSurface), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val b = button(if (value.isEmpty()) "›" else "$value  ›") { if (target != null) showPage(target) else click?.invoke() }
        helpOf[b] = label to sub
        if (target != null) linkOf[target] = b
        sectionOf[b] = parent
        r.setOnClickListener { b.performClick() }
        r.isFocusable = false
        r.addView(b)
        parent.addView(r)
        return r
    }

    /**
     * "Mehr" of an area: a › row at the end of the area's last section, the settings needed less often
     * on their own page. Returns the box on that page.
     */
    private fun advanced(area: String, into: LinearLayout, title: String = t("Seltener gebraucht", "Needed less often")): LinearLayout {
        val target = area + "More"
        if (!linkOf.containsKey(target)) link(into, if (area == "look") t("Anpassen", "Customise") else t("Mehr", "More"), t("Seltener gebrauchte Einstellungen", "Settings needed less often"), target = target)
        return section(title, target)
    }

    /** Shows or hides a row whenever a value changes (instead of building the page again). */
    private fun View.showIf(cond: () -> Boolean) {
        visibility = if (cond()) View.VISIBLE else View.GONE
        afterChange += { visibility = if (cond()) View.VISIBLE else View.GONE }
    }

    /** Icon of a line-icon kind as a drawable (for the page list). */
    private fun iconDrawable(kind: IconView.Kind, color: Int, sizeDp: Int): android.graphics.drawable.Drawable {
        val px = d(sizeDp)
        val v = IconView(this, kind, sizeDp).apply { setColor(color) }
        v.measure(View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(px, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, px, px)
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(bmp))
        return android.graphics.drawable.BitmapDrawable(resources, bmp).apply { setBounds(0, 0, px, px) }
    }


    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(pal.onPrimaryContainer)
        background = Look.shape(this@MainActivity, pixel, pal.primaryContainer, d(20).toFloat())
        typeface = Look.font(this@MainActivity, pixel, true)
        setPadding(d(16), 0, d(16), 0)
        stateListAnimator = null
        if (android.os.Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
        setOnClickListener { click() }
        setOnFocusChangeListener { v, f ->
            v.foreground = if (f) Look.shape(this@MainActivity, pixel, 0, d(20).toFloat(), d(3), pal.primary) else null
            if (f) (helpOf[v] ?: (label to null)).let { (l, sub) -> showHelp(l, sub) }
            if (f) showTip(sectionOf[v]?.let { boxNotes[it] })
            // one screen without a help panel: the explanation right under the selected row
            descOf[v]?.visibility = if (f && helpTitle == null) View.VISIBLE else View.GONE
        }
        buttons += this
    }

    /**
     * One settings row: label on the left, a button showing the value on the right (A or ▶ next value,
     * ◀ the previous one). The explanation [sub] shows in the help panel while the row is selected.
     */
    /** The launcher check: what Hugminn sees, again, or report it as a public GitHub issue (opened in the browser). */
    private fun openLauncherCheck() {
        val wait = android.app.AlertDialog.Builder(this).setTitle(t("Launcher prüfen", "Check the launcher")).setMessage(t("Einen Moment …", "One moment …")).show()
        Thread {
            val r = LauncherSupport.check(this)
            runOnUiThread {
                wait.dismiss()
                if (isFinishing) return@runOnUiThread
                val msg = buildString {
                    append("${r.pkg ?: "?"} · ${r.version}\n\n")
                    r.lines.forEach { (k, v) -> append("$k: $v\n") }
                    append("\n" + t("Ergebnis: ", "Result: ") + (if (r.full) t("volle Unterstützung", "full support") else t("Grundunterstützung", "basic support")))
                    append("\n\n" + t("Tipp: vorher zwei Spiele nacheinander starten, dann prüfen.", "Tip: start two games one after the other first, then check."))
                }
                android.app.AlertDialog.Builder(this).setTitle(r.name).setMessage(msg)
                    .setPositiveButton(t("Melden", "Report")) { _, _ ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(LauncherSupport.issueUrl(this, r))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { android.widget.Toast.makeText(this, t("Kein Browser gefunden", "No browser found"), android.widget.Toast.LENGTH_LONG).show() }
                    }
                    .setNeutralButton(t("Erneut prüfen", "Check again")) { _, _ -> openLauncherCheck() }
                    .setNegativeButton(t("Schließen", "Close"), null).show()
                afterChange.forEach { it() }
            }
        }.start()
    }

    private fun row(parent: LinearLayout, label: String, sub: String?, value: () -> String, click: () -> Unit): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(6))
        }
        val col = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        col.addView(text(label, 16f, pal.onSurface))
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        left.addView(col)
        val desc = sub?.let {
            text(it, 12f, pal.onSurfaceVariant).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, d(2), d(12), d(2))
                visibility = View.GONE
            }.also { left.addView(it) }
        }
        r.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // Changes apply in place: no rebuild, focus and scroll position stay where they are.
        var self: Button? = null
        self = button(value()) {
            click()
            self?.text = value()
            afterChange.forEach { it() }
            showHelp(label, sub)
        }
        self.text = value()
        // values that change elsewhere (a check in the background, another row) follow
        afterChange += { runCatching { self?.text = value() } }
        valueButtons += self
        helpOf[self] = label to sub
        if (desc != null) descOf[self] = desc
        sectionOf[self] = parent
        r.setOnClickListener { self.requestFocus(); showHelp(label, sub) }
        r.isFocusable = false
        r.addView(self)
        parent.addView(r)
        afterChange += { self?.text = value() }
        return r
    }

    /** The hidden explanation line under each row (shown while it is selected, one screen only). */
    private val descOf = HashMap<View, TextView>()

    /** Label and explanation of each focusable button (rows; plain buttons get their own label). */
    private val helpOf = HashMap<Button, Pair<String, String?>>()

    /**
     * A small file picker through the root service (so `Android/data` works too, whatever file manager
     * is installed): folders open, a file is chosen; ".." goes up, B closes it.
     */
    private fun browse(dir: String, picked: (String) -> Unit) {
        thread {
            val items = EmuConfig.list(dir)
            runOnUiThread {
                if (items == null) {
                    Toast.makeText(this, t("Ordner nicht lesbar", "Folder not readable"), Toast.LENGTH_SHORT).show()
                    if (dir != "/storage/emulated/0") browse("/storage/emulated/0", picked)
                    return@runOnUiThread
                }
                val up = dir.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
                val names = (if (dir != "/") listOf("..") else emptyList()) + items
                android.app.AlertDialog.Builder(this)
                    .setTitle(dir)
                    .setItems(names.map { if (it == "..") "⬆  .." else if (it.endsWith("/")) "📁  " + it.trimEnd('/') else "📄  $it" }.toTypedArray()) { _, i ->
                        val n = names[i]
                        when {
                            n == ".." -> browse(up, picked)
                            n.endsWith("/") -> browse(dir.trimEnd('/') + "/" + n.trimEnd('/'), picked)
                            else -> picked(dir.trimEnd('/') + "/" + n)
                        }
                    }
                    .setNegativeButton(t("Abbrechen", "Cancel"), null)
                    .show()
            }
        }
    }

    // ---- Screens per app (sub-page of Companion & media, two built-in screens only) ----

    /** Filter of the screens page: false games & emulators, true all apps. */
    private var screensAll = false
    /** Search text of the screens page (part of the app's name). */
    private var screensQuery = ""

    private fun buildScreensPage() {
        class A(val pkg: String, val label: String, val gameLike: Boolean)
        val list = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct()
            .filter { it != packageName && !Apps.isFrontend(it) && !Apps.isHome(this, it) }
            .map { A(it, Apps.label(this, it), Apps.isGameLike(this, it)) }
            .sortedBy { it.label.lowercase() }
        val top = section(t("Bildschirme pro App", "Screens per app"), "screens")
        note(top, t("Zwei Bildschirme: Die App nutzt beide, der Companion lässt den anderen Bildschirm frei. Ein Bildschirm: Auf dem anderen erscheint der Companion. Im Game Switcher geht das auch über West → Optionen.",
            "Two screens: the app uses both, the companion leaves the other screen free. One screen: the companion shows on the other one. In the game switcher this works via West → Options too."))
        row(top, t("Zeigen", "Show"), t("Nur Spiele und Emulatoren oder alle Apps", "Only games and emulators, or all apps"),
            { if (screensAll) t("Alle Apps", "All apps") else t("Spiele & Emulatoren", "Games & emulators") }) { screensAll = !screensAll }
        row(top, t("Suchen", "Search"), t("Nach dem Namen einer App suchen. Leer zeigt wieder alle.", "Search by an app's name. Empty shows all again."),
            { screensQuery.ifEmpty { t("Eingeben", "Type") } }) {
            askSearch(screensQuery) { q -> screensQuery = q; afterChange.forEach { it() } }
        }
        link(top, t("Alle zurücksetzen", "Reset all"), t("DS- und 3DS-Emulatoren wieder zwei Bildschirme, alle anderen Apps einer", "DS and 3DS emulators two screens again, every other app one")) {
            AppScreens.reset(this)
            afterChange.forEach { it() }
            Toast.makeText(this, t("Zurückgesetzt", "Reset"), Toast.LENGTH_SHORT).show()
        }
        val box = section(t("Apps", "Apps"), "screens")
        fun shown(a: A) = (screensAll || a.gameLike) && (screensQuery.isBlank() || a.label.contains(screensQuery.trim(), ignoreCase = true))
        list.forEach { a ->
            row(box, a.label,
                if (AppScreens.preset(a.pkg)) t("Standard: zwei Bildschirme (DS/3DS-Emulator)", "Default: two screens (DS/3DS emulator)") else t("Standard: ein Bildschirm", "Default: one screen"),
                { if (AppScreens.two(this, a.pkg)) t("Zwei", "Two") else t("Ein", "One") }) {
                AppScreens.set(this, a.pkg, !AppScreens.two(this, a.pkg))
            }.showIf { shown(a) }
        }
        box.addView(text(t("Keine passende App", "No matching app"), 14f, pal.onSurface).apply {
            setPadding(0, d(10), 0, d(6))
            showIf { list.none { shown(it) } }
        })
    }

    /**
     * A small search window with Hugminn's own keyboard (controller; Select or ⌨ switches to Android's).
     * [live] gets the text with every letter; A on OK, Start or B closes it.
     */
    private fun askSearch(start: String, live: (String) -> Unit) {
        val input = android.widget.EditText(this).apply {
            setText(start)
            setSelection(text.length)
            hint = t("Name der App", "Name of the app")
            setHintTextColor(pal.onSurfaceVariant)
            setTextColor(pal.onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isSingleLine = true
            showSoftInputOnFocus = false
            background = Look.shape(this@MainActivity, pixel, pal.surface, d(14).toFloat())
            setPadding(d(14), d(12), d(14), d(12))
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) { live(e?.toString() ?: "") }
        })
        var dlg: android.app.Dialog? = null
        val kbd = PadKeyboard(this, pal, input) { dlg?.dismiss() }
        kbd.onHide = {
            val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            if (kbd.visibility == View.VISIBLE) {
                kbd.visibility = View.GONE
                input.showSoftInputOnFocus = true
                input.requestFocus()
                imm?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            } else {
                imm?.hideSoftInputFromWindow(input.windowToken, 0)
                input.showSoftInputOnFocus = false
                kbd.visibility = View.VISIBLE
            }
        }
        val hat = HatInput(android.os.Handler(mainLooper)) { code -> if (kbd.visibility == View.VISIBLE) kbd.onKey(code) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(this@MainActivity, pixel, pal.surfaceHigh, d(24).toFloat())
            setPadding(d(20), d(14), d(20), d(14))
            addView(text(t("Bildschirme pro App – suchen", "Screens per app – search"), 16f, pal.onSurface, bold = true).apply { setPadding(0, 0, 0, d(10)) })
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(text(t("Start oder OK: fertig · B: schließen · Select: Android-Tastatur", "Start or OK: done · B: close · Select: Android keyboard"), 12f, pal.onSurfaceVariant).apply { setPadding(0, d(8), 0, d(10)) })
            addView(kbd, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        val dialog = object : android.app.Dialog(this) {
            override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean = hat.onMotion(ev) || super.dispatchGenericMotionEvent(ev)
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val code = event.keyCode
                if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP && !kbd.back()) dismiss()
                    return true
                }
                if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(event)
                if (kbd.visibility != View.VISIBLE) {
                    if (code == KeyEvent.KEYCODE_BUTTON_SELECT) { if (event.action == KeyEvent.ACTION_UP) kbd.onHide(); return true }
                    return super.dispatchKeyEvent(event)
                }
                if (code == KeyEvent.KEYCODE_BUTTON_START) { if (event.action == KeyEvent.ACTION_UP) dismiss(); return true }
                if (kbd.onKeyEvent(event)) return true
                return if (event.action == KeyEvent.ACTION_UP) true else super.dispatchKeyEvent(event)
            }
        }
        dlg = dialog
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.window?.apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        dialog.setOnDismissListener {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(input.windowToken, 0)
            afterChange.forEach { it() }
        }
        dialog.show()
        input.requestFocus()
    }

    /** Next value – or the previous one while ◀ is pressed. */
    private fun <T> cycle(list: List<T>, cur: T): T = list[(list.indexOf(cur) + if (reverse) -1 else 1).mod(list.size)]

    private val pixel get() = prefs.uiStyle == UiStyle.PIXEL

    /** Settings that change the whole look or which rows exist: only these build everything again. */
    private fun structure(): String = listOf(
        prefs.uiStyle, prefs.theme, prefs.language, HugminnService.instance != null, Root.available(),
        Displays.second(this) != null, CocoonSync.installed(this), ExternalDisplay.connected(this),
        HugminnService.instance?.let { AppProfiles.all(it).size } ?: -1,
    ).joinToString("|")

    private var builtStructure: String? = null

    /** Values and status after coming back (a picker, Android's settings …): no new pages if nothing structural changed. */
    private fun refresh() {
        if (builtStructure != structure()) { build(); return }
        afterChange.forEach { it() }
        fillStatus()
        Displays.second(this)?.let { s -> getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(s.id)?.let { openHelpScreen(it) } }
        showHelp(t(pageById(page).de, pageById(page).en), t("Wähle eine Einstellung – hier steht, was sie bewirkt.", "Pick a setting – this explains what it does."))
    }

    /** Problems only: shown above every page while something needs doing, otherwise hidden. */
    private var statusBox: LinearLayout? = null

    private fun fillStatus() {
        val st = statusBox ?: return
        st.removeAllViews()
        val running = HugminnService.instance != null
        val rootOk = Root.available()
        fun line(s: String) = st.addView(text(s, 14f, pal.onSurface, bold = true).apply { setPadding(0, d(6), 0, d(2)) })
        fun action(label: String, click: () -> Unit) = st.addView(LinearLayout(this).apply { setPadding(0, d(6), 0, d(4)); addView(button(label, click)) })
        if (!running) {
            line(tr("✕ Hugminn ist noch nicht aktiv"))
            action(tr("Aktivieren")) { enable(rootOk) }
        }
        if (Device.hasWhitelist(this) && !Device.whitelisted(this)) {
            line(tr("✕ Nicht auf der Hintergrund-Whitelist: Das System kann Hugminn im Hintergrund beenden."))
            if (rootOk) action(tr("Zur Whitelist hinzufügen")) { thread { Device.ensureWhitelist(this); runOnUiThread { fillStatus() } } }
        }
        if (!rootOk && !Device.batteryFree(this)) {
            line(t("✕ Android darf Hugminn im Hintergrund beenden (Akku-Optimierung). Dann reagiert die Home-Taste zeitweise nicht.",
                "✕ Android may end Hugminn in the background (battery optimisation). The Home button then stops working at times."))
            action(t("Im Hintergrund erlauben", "Allow in the background")) {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    .onFailure { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            }
        }
        Crash.last(this)?.let { crash ->
            line(t("Letzter Fehler:", "Last error:") + " " + crash.lineSequence().first().take(120))
            st.addView(LinearLayout(this).apply {
                setPadding(0, d(6), 0, d(4))
                addView(button(tr("Fehler auf GitHub melden")) { reportBug() })
                addView(View(this@MainActivity), LinearLayout.LayoutParams(d(12), 1))
                addView(button(tr("Fehler löschen")) { Crash.clear(this@MainActivity); fillStatus() })
            })
        }
        st.visibility = if (st.childCount > 0) View.VISIBLE else View.GONE
    }

    /** Shows another page: the built one is swapped in, nothing is built again. */
    private fun showPage(id: String) {
        val from = page
        page = id
        val sv = scroll ?: return
        val c = contents[id] ?: contentOf(id)
        if (sv.getChildAt(0) !== c) {
            sv.removeAllViews()
            (c.parent as? android.view.ViewGroup)?.removeView(c)
            sv.addView(c)
        }
        sv.scrollTo(0, 0)
        updateTabs()
        updateLower()
        showHelp(t(pageById(id).de, pageById(id).en), t("Wähle eine Einstellung – hier steht, was sie bewirkt.", "Pick a setting – this explains what it does."))
        // back from a sub-page: its › row again; otherwise the first row
        val back = linkOf[from]?.takeIf { pageById(from).parent == id }
        sv.post {
            (back ?: firstButton(c))?.requestFocus()
            if (back == null) sv.scrollTo(0, 0)
        }
    }

    private fun firstButton(v: View): Button? {
        if (v is Button && v.visibility == View.VISIBLE) return v
        if (v is android.view.ViewGroup && v.visibility == View.VISIBLE) for (i in 0 until v.childCount) firstButton(v.getChildAt(i))?.let { return it }
        return null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val parent = pageById(page).parent
        if (parent != null && scroll != null) { showPage(parent); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun build() {
        // Built only when something structural changed (style, colours, language …): keep page, scroll and focus.
        val oldScroll = scroll?.scrollY ?: 0
        val oldFocus = buttons.indexOfFirst { it.isFocused }
        builtStructure = structure()
        afterChange.clear()
        valueButtons.clear()
        helpOf.clear()
        descOf.clear()
        boxNotes.clear()
        sectionOf.clear()
        contents.clear()
        boxPage.clear()
        linkOf.clear()
        dualHelp = Displays.second(this) != null
        pal = Palette(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        window.statusBarColor = pal.surface
        hideStatusBar()
        window.navigationBarColor = pal.surface
        buttons.clear()
        // the five areas first, in their order
        pages.forEach { contentOf(it.id) }
        val two = Displays.second(this) != null

        // test builds: the tools for testing and evaluating get their own area (none in releases)
        val dbg: LinearLayout? = if (Prefs.testBuild()) section("Debugging") else null

        // ===== Tasten =====
        val g = section(tr("Home-Taste"))
        val actions = Action.values().filter { (it != Action.BOTH || two) && it != Action.RETROID && (it != Action.BOTTOM_SCREEN || Device.dualFeatures) }
        if (Device.noSticks) note(g, t("Pocket Classic: Die Taste unter dem Bildschirm ist hier die Home-Taste. Zurück geht über die B-Taste oder per Touch. Den Doppelklick erkennt die Firmware selbst.",
            "Pocket Classic: the button below the screen is the Home button here. Back is on the B button or touch. The firmware detects the double click itself."))
        row(g, tr("Einmal drücken"), t("Was ein kurzer Druck auf die Home-Taste tut. Empfohlen: Startbildschirm – so verhält sich die Taste wie gewohnt.",
            "What a short press of the Home button does. Recommended: Home screen – the button then works as usual."), { prefs.single.label }) { prefs.single = cycle(actions, prefs.single) }
        if (Device.isDuo) note(g, t("Pocket Duo: Retroids eigenes Kontrollcenter kannst du bei „Zweimal drücken“ wählen (dafür muss Retroids Game Assistant an sein).",
            "Pocket Duo: Retroid's own control center can be chosen for “Press twice” (Retroid's Game Assistant must be on for it)."))
        val doubleActions = if (Device.isDuo) actions + Action.RETROID else actions
        row(g, tr("Zweimal drücken"), t("Was ein schneller Doppeldruck tut, z. B. Game Switcher oder Control Center. „Nichts“ macht den einfachen Druck ohne Wartezeit.",
            "What a quick double press does, e.g. game switcher or Control Center. “Nothing” makes the single press react without waiting."), { prefs.double.label }) { prefs.double = cycle(doubleActions, prefs.double) }
        row(g, tr("Lange drücken"), t("Was passiert, wenn du die Home-Taste gedrückt hältst, z. B. Control Center oder unterer Bildschirm an/aus.",
            "What holding the Home button does, e.g. Control Center or lower screen on/off."), { prefs.long.label }) { prefs.long = cycle(actions, prefs.long) }
        data class Speed(val name: String, val dbl: Int, val long: Int)
        val speeds = listOf(Speed(t("Schnell", "Fast"), 220, 350), Speed("Normal", 300, 450), Speed(t("Gemütlich", "Relaxed"), 400, 600))
        row(g, t("Reaktionszeit", "Reaction time"),
            t("Wie schnell Doppeldruck und langer Druck erkannt werden. Schnell: kurze Wartezeit, braucht flinke Finger. Gemütlich: verzeiht langsames Drücken.",
                "How quickly double press and long press are recognised. Fast: short wait, needs quick fingers. Relaxed: forgives slow presses."),
            { speeds.firstOrNull { it.dbl == prefs.doubleMs && it.long == prefs.longMs }?.name ?: t("Eigene", "Custom") }) {
            val cur = speeds.indexOfFirst { it.dbl == prefs.doubleMs && it.long == prefs.longMs }.let { if (it < 0) 1 else it }
            val next = speeds[(cur + if (reverse) -1 else 1).mod(speeds.size)]
            prefs.doubleMs = next.dbl; prefs.longMs = next.long
        }
        if (Device.isRetroid && !Device.noSticks) row(g, t("Zurück lange drücken", "Back held"), t("Kurz gedrückt bleibt es Zurück", "A short press stays Back"), { prefs.backLong.label }) { prefs.backLong = cycle(actions, prefs.backLong) }

        // extra buttons: back paddles (Odin 2, Pocket 6) or M1/M2 (Nova) – both arrive as C and Z
        // the device's own extra buttons (none on Pocket 5, G2, Flip 2, Duo, Thor)
        val extra = Device.extraKeys
        val ex = if (extra == null) g else section(t("Zusatztasten", "Extra buttons") +
            (if (extra.whereDe.isNotEmpty()) " (" + extra.c + "/" + extra.z + " " + t(extra.whereDe, extra.whereEn) + ")" else ""), "keys")
        if (extra != null) note(ex, t("Eine belegte Taste erreicht das Spiel nicht mehr – frei gelassen funktioniert sie im Spiel wie bisher.",
            "A button with an action no longer reaches the game – left free it works in games as before."))
        if (extra != null) for ((code, name) in listOf(KeyEvent.KEYCODE_BUTTON_C to extra.c, KeyEvent.KEYCODE_BUTTON_Z to extra.z))
            for (long in listOf(false, true))
                row(ex, "$name · " + (if (long) tr("Lange drücken") else tr("Einmal drücken")),
                    t("Jede Aktion der Home-Taste ist möglich. Belegt erreicht die Taste das Spiel nicht mehr, „Nichts“ lässt sie dem Spiel.",
                        "Any Home button action is possible. With an action the button no longer reaches the game, “Nothing” leaves it to the game."),
                    { prefs.extraKey(code, long).label }) { prefs.setExtraKey(code, long, cycle(actions, prefs.extraKey(code, long))) }
        link(ex, t("Emulator-Kürzel", "Emulator shortcuts"), t("Welche Tasten im Emulator was tun – Hugminn zeigt sie im Game Switcher (Y → Tastenkürzel)",
            "Which buttons do what in the emulator – Hugminn shows them in the game switcher (Y → Shortcuts)"), target = "hotkeys")
        val ga = section(t("Controller & Bildschirme", "Controller & screens"))
        if (two) row(ga, t("Startbildschirm bei zwei Bildschirmen", "Home with two screens"),
            t("Wohin „Startbildschirm“ führt, wenn oben und unten Apps laufen", "Where “Home” goes when apps run on both screens"),
            { if (prefs.homeOnTop) t("Immer oben", "Always top") else t("Bildschirm mit Fokus", "Screen with focus") }) { prefs.homeOnTop = !prefs.homeOnTop }
        if (Device.noSticks && dbg != null) row(dbg, t("Doppelklick testen", "Test the double click"),
            t("Zeigt, was die Taste beim Doppelklick wirklich sendet, und schickt es als Bericht", "Shows what the button really sends on a double click, and sends it as a report"),
            { t("Starten", "Start") }) { startActivity(Intent(this, DeviceTestActivity::class.java).putExtra("double", true)) }
        val padSec = ga
        row(padSec, t("Home-Taste am Controller", "Home button on a controller"),
            t("Die Home-/Guide-Taste eines Bluetooth- oder USB-Controllers (z. B. 8BitDo) wirkt wie die Home-Taste des Geräts",
                "The Home/Guide button of a Bluetooth or USB controller (e.g. 8BitDo) works like the handheld's Home button"),
            { if (prefs.padHome) tr("An") else tr("Aus") }) { prefs.padHome = !prefs.padHome }

        // emulator shortcuts (own page)
        val emus = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct().filter { Apps.typeOf(it) != AppType.APP }
            .sortedBy { Apps.label(this, it).lowercase() }
        val hk = section(t("Tastenkürzel", "Emulator shortcuts"))
        row(hk, t("FPS-Kürzel zeigt", "FPS shortcut shows"),
            t("Was das FPS-Kürzel im Spiel ein- und ausschaltet: nur die Bildrate als kleine Zahl oder die volle Leistungsanzeige mit allen gewählten Werten. Die Ecke ist die der Leistungsanzeige.",
                "What the FPS shortcut switches in a game: just the frame rate as a small number, or the full performance overlay with all chosen values. The corner is the performance overlay's."),
            { if (prefs.fpsKeyFull) t("Leistungsanzeige", "Performance overlay") else t("Nur FPS", "Just FPS") }) { prefs.fpsKeyFull = !prefs.fpsKeyFull }
        row(hk, t("Hugminn im Spiel", "Hugminn in games"),
            t("An: in jedem Emulator dieselben Kürzel (Select + Taste: R1 Speichern, L1 Laden, R2 Vorspulen, Start Beenden, Nord Menü …) und dieselbe kurze Anzeige oben rechts. Hugminn trägt die Kürzel dafür in die Emulatoren ein (zuerst RetroArch und Dolphin; die alten Zeilen merkt es sich) und schaltet deren eigene Meldungen ab. Laufende Emulatoren folgen beim nächsten Mal. Aus: jeder Emulator mit seinen eigenen Kürzeln und Meldungen – Hugminn stellt sie wieder her und bleibt still.",
                "On: the same shortcuts in every emulator (Select + button: R1 save, L1 load, R2 fast forward, Start close, north menu …) and the same short sign top right. Hugminn puts the shortcuts into the emulators (RetroArch and Dolphin first; it keeps the old lines) and turns their own messages off. Running emulators follow next time. Off: each emulator with its own shortcuts and messages – Hugminn puts them back and stays quiet."),
            { if (prefs.shortcutFeedback) tr("An") else tr("Aus") }) {
            prefs.hugminnChosen = true
            prefs.shortcutFeedback = !prefs.shortcutFeedback
            thread {
                val skipped = runCatching { EmuOsd.applyPolicy(this) }.getOrDefault(emptyList())
                runOnUiThread {
                    afterChange.forEach { it() }
                    if (skipped.isNotEmpty()) Toast.makeText(this, t("Läuft gerade, kommt beim nächsten Mal: ", "Running now, follows next time: ") + skipped.joinToString(", ") { Apps.label(this, it) }, Toast.LENGTH_LONG).show()
                }
            }
        }
        link(hk, t("Kürzel einrichten", "Set up shortcuts"),
            t("Sucht auf internem Speicher und SD-Karte die Einstellungen aller installierten Emulatoren, liest ihre Kürzel und zeigt, was Hugminn wo eintragen kann und was es selbst übernimmt. Mit „Übernehmen“ setzt es dann überall Hugminns Kürzel (die alten merkt es sich).",
                "Looks on internal storage and the SD card for the settings of every installed emulator, reads their shortcuts and shows what Hugminn can set where and what it does itself. With “Apply” it then sets Hugminn's shortcuts everywhere (keeping the old ones)."),
            value = t("Prüfen", "Check")) {
            Toast.makeText(this, t("Suche und prüfe … (einige Sekunden)", "Searching and checking … (a few seconds)"), Toast.LENGTH_SHORT).show()
            thread {
                val text = runCatching { EmuSetup.analyze(this) }.getOrElse { it.toString() }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    android.app.AlertDialog.Builder(this)
                        .setTitle(t("Kürzel-Übersicht", "Shortcut overview"))
                        .setMessage(text)
                        .setPositiveButton(t("Jetzt eintragen", "Set them now")) { _, _ ->
                            thread {
                                val skipped = runCatching { EmuSetup.apply(this) }.getOrDefault(emptyList())
                                runOnUiThread {
                                    afterChange.forEach { it() }
                                    Toast.makeText(this, if (skipped.isEmpty()) t("Kürzel gesetzt", "Shortcuts set")
                                        else t("Gesetzt – läuft gerade, kommt beim nächsten Mal: ", "Set – running now, follows next time: ") + skipped.joinToString { Apps.label(this, it) },
                                        Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
                }
            }
        }
        link(hk, t("Emulator-Einstellungen zurückholen", "Restore emulator settings"),
            t("Holt alle Einstellungsdateien zurück, die Hugminn je geändert hat – so, wie sie vor Hugminns erster Änderung waren. Die Emulatoren werden dafür geschlossen.",
                "Puts back every settings file Hugminn ever changed, as it was before Hugminn's first change. The emulators are closed for it."),
            value = t("Zurückholen", "Restore")) {
            android.app.AlertDialog.Builder(this)
                .setTitle(t("Einstellungen zurückholen?", "Restore settings?"))
                .setMessage(t("Alle Emulatoren werden geschlossen (nicht Gespeichertes geht verloren). Danach haben sie wieder ihre Einstellungen von vor Hugminns erster Änderung.",
                    "All emulators are closed (unsaved progress is lost). Afterwards they have their settings from before Hugminn's first change again."))
                .setPositiveButton(t("Zurückholen", "Restore")) { _, _ ->
                    thread {
                        val r = runCatching { EmuOsd.restoreAll(this) }.getOrElse { listOf(it.toString()) }
                        runOnUiThread {
                            android.app.AlertDialog.Builder(this).setTitle(t("Zurückgeholt", "Restored"))
                                .setMessage(if (r.isEmpty()) t("Keine Sicherungen gefunden.", "No copies found.") else r.joinToString("\n"))
                                .setPositiveButton("OK", null).show()
                        }
                    }
                }
                .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
        }
        // test builds: the emulators' settings files to the report folder (for looking into them)
        val dumpUp = runCatching { Class.forName("io.github.ninte86hl.hugminn.Feedback").let { c -> c.getMethod("uploadBytes", android.content.Context::class.java, String::class.java, ByteArray::class.java) to c.getField("INSTANCE").get(null) } }.getOrNull()
        if (dumpUp != null && dbg != null) link(dbg, t("Emulator-Einstellungen senden", "Send emulator settings"),
            t("Packt die Einstellungsdateien aller Emulatoren in eine ZIP und lädt sie zu den Berichten hoch. Passwörter und Anmeldedaten werden vorher entfernt.",
                "Packs every emulator's settings files into a zip and uploads it with the reports. Passwords and sign-ins are removed first."),
            value = t("Senden", "Send")) {
            Toast.makeText(this, t("Einstellungen werden gesammelt …", "Collecting settings …"), Toast.LENGTH_SHORT).show()
            thread {
                val z = EmuDump.zip(this)
                if (z == null) runOnUiThread { Toast.makeText(this, t("Nicht möglich (Root?)", "Not possible (root?)"), Toast.LENGTH_LONG).show() }
                else runCatching { dumpUp.first.invoke(dumpUp.second, this, "Emulatoren", z) }
            }
        }
        if (dbg != null) link(dbg, t("Alles automatisch testen", "Test everything automatically"),
            t("Richtet Hugminns Kürzel in allen Emulatoren ein, startet dann jeden Emulator mit dem Spiel, das du zuletzt darin gespielt hast, testet die Kürzel, schließt ihn, sendet das Protokoll und nimmt den nächsten. Emulatoren ohne bekanntes Spiel (nie aus Cocoon gestartet) werden ausgelassen.",
                "Sets Hugminn's shortcuts in every emulator, then starts each with the game last played in it, tests the shortcuts, closes it, sends the report and goes on with the next. Emulators without a known game are left out."),
            value = t("Starten", "Start")) {
            android.app.AlertDialog.Builder(this)
                .setTitle(t("Alles automatisch testen?", "Test everything automatically?"))
                .setMessage(t("Alle offenen Emulatoren werden dafür geschlossen (nicht Gespeichertes geht verloren). Der Test speichert und lädt in deinen zuletzt gespielten Spielen. Pro Emulator etwa eine Minute – bitte währenddessen nichts drücken.",
                    "All open emulators are closed for it (unsaved progress is lost). The test saves and loads in your last played games. About a minute per emulator – please press nothing meanwhile."))
                .setPositiveButton(t("Starten", "Start")) { _, _ ->
                    val svc = HugminnService.instance
                    if (svc == null) Toast.makeText(this, t("Hugminn-Dienst läuft nicht", "Hugminn service not running"), Toast.LENGTH_LONG).show()
                    else { thread { EmuTest.runAll(svc) }; moveTaskToBack(true) }
                }
                .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
        }
        if (dbg != null) link(dbg, t("Kürzel testen", "Test shortcuts"),
            t("Hugminn drückt im laufenden Spiel jedes Kürzel selbst und schaut, was passiert: Spielstand geschrieben, Bild steht, schneller, Menü, Neustart, beendet. Danach steht das Ergebnis im Protokoll. Der Test speichert und lädt wirklich – am besten mit einem Spiel, bei dem nichts verloren gehen kann.",
                "Hugminn presses every shortcut itself in the running game and looks what happens: save written, picture standing, faster, menu, reset, closed. The result goes into the report. The test really saves and loads – best with a game where nothing can be lost."),
            value = t("Starten", "Start")) {
            EmuTest.arm()
            Toast.makeText(this, t("Starte jetzt nacheinander Spiele in den Emulatoren – jeder wird einmal getestet, 5 Sekunden nach Spielbeginn (30 Minuten lang). Bitte währenddessen nichts drücken.", "Now start games in your emulators one after another – each is tested once, 5 s into the game (for 30 minutes). Please press nothing meanwhile."), Toast.LENGTH_LONG).show()
        }
        if (dbg != null) link(dbg, t("Lüfter neu messen", "Measure the fan again"),
            t("Stellt Retroids Lüfter für ein paar Sekunden auf volle Drehzahl und liest ab, was das für dieses Gerät heißt. Danach ist alles wie vorher; das Ergebnis steht im Protokoll.",
                "Runs Retroid's fan at full speed for a few seconds and reads what that means on this device. Everything is as before afterwards; the result is in the report."),
            value = t("Messen", "Measure")) {
            val own = prefs.fanCustom && FanCurve.isRunning()
            Toast.makeText(this, t("Lüfter wird gemessen – kurz laut, dauert ein paar Sekunden.", "Measuring the fan – loud for a moment, takes a few seconds."), Toast.LENGTH_SHORT).show()
            Thread {
                if (own) FanCurve.stop(restoreSmart = false)
                FanCurve.measure(this, force = true) { full ->
                    if (own && FanCurve.available()) HugminnService.instance?.let { FanCurve.start(it) }
                    runOnUiThread {
                        Toast.makeText(this, if (full != null) t("Volle Drehzahl: $full – steht im Protokoll", "Full speed: $full – in the report")
                            else t("Messung ging nicht – siehe Protokoll", "Measuring didn't work – see the report"), Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
        link(hk, t("Emulatoren & Launcher erkennen", "Find emulators & launchers"),
            t("Sucht installierte Emulatoren und Spiele-Launcher und übernimmt die Tastenkürzel aus allen Emulatoren, die Hugminn lesen kann.",
                "Looks for installed emulators and game launchers and takes the shortcuts over from every emulator Hugminn can read."),
            value = t("Suchen", "Search")) {
            thread {
                val f = runCatching { EmuConfig.detect(this) }.getOrNull()
                runOnUiThread {
                    if (f == null) return@runOnUiThread
                    afterChange.forEach { it() }
                    fun names(l: List<String>) = l.joinToString(", ") { Apps.label(this, it) }.ifEmpty { "–" }
                    android.app.AlertDialog.Builder(this)
                        .setTitle(t("Gefunden", "Found"))
                        .setMessage(t("Emulatoren (${f.emulators.size}): ", "Emulators (${f.emulators.size}): ") + names(f.emulators) +
                            "\n\n" + t("Launcher: ", "Launchers: ") + names(f.frontends) +
                            "\n\n" + t("Tastenkürzel übernommen aus: ", "Shortcuts taken over from: ") + names(f.read) +
                            (if (f.notFound.isNotEmpty()) "\n\n" + t("Einstellungsdatei nicht gefunden – bitte beim Emulator selbst wählen: ", "Settings file not found – please choose it at the emulator: ") + names(f.notFound) else "") +
                            (if (f.unsupported.isNotEmpty()) "\n\n" + t("Noch nicht lesbar (über „Aus Emulator übernehmen“ meldbar): ", "Not readable yet (can be reported via “Take over”): ") + names(f.unsupported) else "") +
                            (if (hotkeyEmus.toSet() != f.emulators.toSet()) "\n\n" + t("Die Liste wird beim nächsten Öffnen der Einstellungen aktualisiert.", "The list updates the next time the settings open.") else ""))
                        .setPositiveButton("OK", null).show()
                }
            }
        }
        note(hk, t("Hugminn zeigt diese Belegung im Spielwechsler (Y → Tastenkürzel). In die Emulatoren eingetragen wird sie mit „Kürzel einrichten“ oben (bei „Hugminn im Spiel“ an).",
            "Hugminn shows these shortcuts in the game switcher (Y → Shortcuts). They go into the emulators with “Set up shortcuts” above (with “Hugminn in games” on)."))
        if (emus.isEmpty()) hk.addView(text(t("Keine Emulatoren gefunden", "No emulators found"), 14f, pal.onSurfaceVariant))
        else {
            hotkeyEmus = emus
            val cur = hotkeyEmu?.takeIf { it in emus } ?: emus.first()
            hotkeyEmu = cur
            row(hk, t("Emulator", "Emulator"), t("◀ ▶ wechselt den Emulator", "◀ ▶ switches the emulator"), { "◀  " + Apps.label(this, hotkeyEmu ?: cur) + "  ▶" }) { switchEmu(1) }
            // the emulator's own settings file: read the shortcuts from there (root, also in Android/data)
            row(hk, t("Einstellungsdatei", "Settings file"), t("Wo der Emulator seine Einstellungen ablegt. Hugminn liest daraus nur die Tastenkürzel, ändert aber nichts.",
                "Where the emulator keeps its settings. Hugminn only reads the shortcuts from it and changes nothing."),
                { EmuConfig.path(this, hotkeyEmu ?: cur)?.substringAfterLast('/') ?: t("Automatisch", "Automatic") }) {
                val e = hotkeyEmu ?: cur
                val start = EmuConfig.path(this, e)?.substringBeforeLast('/') ?: "/storage"
                browse(start) { f -> EmuConfig.setPath(this, e, f); afterChange.forEach { it() } }
            }.showIf { Root.available() }
            row(hk, t("Aus Emulator einlesen", "Read from the emulator"), t("Liest die Tastenkürzel aus der Einstellungsdatei und zeigt sie hier – ändert am Emulator nichts. Eintragen in die Emulatoren: „Kürzel einrichten“ oben.",
                "Reads the shortcuts from the settings file and shows them here – changes nothing in the emulator. Setting them in the emulators: “Set up shortcuts” above."),
                { t("Einlesen", "Read") }) {
                val e = hotkeyEmu ?: cur
                // not read yet: collect what the emulator stores – and offer to report it, so a later version can read it
                if (!EmuConfig.supported(e)) {
                    thread {
                        runCatching { EmuConfig.scan(this, e) }
                        runOnUiThread {
                            android.app.AlertDialog.Builder(this)
                                .setTitle(Apps.label(this, e))
                                .setMessage(t("Diesen Emulator kann Hugminn noch nicht lesen. Möchtest du ihn melden? Dann öffnet sich eine GitHub-Meldung mit den gefundenen Einstellungszeilen – du kannst sie vor dem Absenden prüfen.",
                                    "Hugminn can't read this emulator yet. Do you want to report it? A GitHub report opens with the settings lines found – you can check them before sending."))
                                .setPositiveButton(t("Melden", "Report")) { _, _ -> reportEmulator(e) }
                                .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
                        }
                    }
                    return@row
                }
                thread {
                    val n = runCatching { EmuConfig.import(this, e) }.getOrDefault(-1)
                    runOnUiThread {
                        afterChange.forEach { it() }
                        Toast.makeText(this, if (n < 0) t("Einstellungsdatei nicht lesbar – bitte den richtigen Ordner wählen", "Settings file not readable – please pick the right folder")
                            else t("$n Tastenkürzel übernommen", "$n shortcuts taken over"), Toast.LENGTH_LONG).show()
                    }
                }
            }.showIf { Root.available() }
            // M64Plus AE: one button per function only – Hugminn's Select layer makes it like the others
            row(hk, t("Select-Kürzel einrichten", "Set up Select shortcuts"),
                t("M64Plus AE kennt nur einzelne Tasten. Hugminn legt die Funktionen im Controller-Profil auf unsichtbare Tasten (vorher Sicherung) und übersetzt Select + Taste dorthin – wie bei den anderen Emulatoren. Menü: Select + Nord. M64Plus AE vorher schließen.",
                    "M64Plus AE only knows single buttons. Hugminn puts its functions on invisible keys in the controller profile (backup first) and turns Select + button into them – like the other emulators. Menu: Select + north. Close M64Plus AE first."),
                { if (M64Layer.active(this, hotkeyEmu ?: cur)) t("Eingerichtet", "Set up") else t("Einrichten", "Set up") }) {
                val e = hotkeyEmu ?: cur
                thread {
                    val err = runCatching { M64Layer.install(this, e) }.getOrElse { it.toString() }
                    Glyphs.note("m64 einrichten: " + (err ?: "ok"))
                    runOnUiThread {
                        afterChange.forEach { it() }
                        Toast.makeText(this, err ?: t("Eingerichtet – Menü mit Select + Nord", "Set up – menu with Select + north"), Toast.LENGTH_LONG).show()
                    }
                }
            }.showIf { M64Layer.isM64(hotkeyEmu ?: cur) && Root.available() }
            // the emulator's own messages ("State saved" …) – off, so only Hugminn's sign shows
            row(hk, t("Eigene Meldungen des Emulators", "The emulator's own messages"),
                t("Schaltet die Bildschirm-Meldungen des Emulators selbst ab (z. B. „Spielstand gespeichert“), damit nur Hugminns Anzeige erscheint. Hugminn ändert dafür eine Einstellung in der Datei des Emulators (vorher Sicherung); der Emulator wird dazu beendet.",
                    "Turns the emulator's own on-screen messages off (e.g. “State saved”), so only Hugminn's sign shows. Hugminn changes one setting in the emulator's file for it (backup first); the emulator is closed for it."),
                { if (EmuOsd.shown(this, hotkeyEmu ?: cur) == false) tr("Aus") else tr("An") }) {
                val e = hotkeyEmu ?: cur
                val show = EmuOsd.shown(this, e) == false
                fun apply(stop: Boolean): Unit { thread {
                    val err = runCatching { EmuOsd.set(this, e, show, stop) }.getOrElse { it.toString() }
                    runOnUiThread {
                        if (err == "running") {
                            android.app.AlertDialog.Builder(this).setTitle(Apps.label(this, e))
                                .setMessage(t("Der Emulator läuft noch. Hugminn beendet ihn dafür – nicht gespeicherter Fortschritt geht verloren.", "The emulator is still running. Hugminn closes it for this – unsaved progress is lost."))
                                .setPositiveButton(t("Beenden und ändern", "Close and change")) { _, _ -> apply(true) }
                                .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
                            return@runOnUiThread
                        }
                        afterChange.forEach { it() }
                        Toast.makeText(this, err ?: (if (show) t("Meldungen des Emulators wieder an", "Emulator messages on again") else t("Meldungen des Emulators aus", "Emulator messages off")), Toast.LENGTH_LONG).show()
                    }
                } }
                apply(false)
            }.showIf { !prefs.shortcutFeedback && Root.available() && EmuOsd.supported(hotkeyEmu ?: cur) }
            row(hk, t("Belegung", "Layout"), t("Gängig: Select als Hotkey, wie bei EmuDeck, ROCKNIX oder Batocera", "Common: Select as hotkey, as on EmuDeck, ROCKNIX or Batocera"),
                { Hotkeys.mode(this, hotkeyEmu ?: cur).label }) { val e = hotkeyEmu ?: cur; Hotkeys.setMode(this, e, cycle(Hotkeys.Mode.values().toList(), Hotkeys.mode(this, e))) }
            for (act in Hotkeys.Act.values()) row(hk, act.label, t("Antippen und die Tasten drücken", "Tap, then press the buttons"), { Hotkeys.text(Hotkeys.comboOf(this, hotkeyEmu ?: cur, act)) }) {
                recordKeys(hotkeyEmu ?: cur, act)
            }.showIf { act in Hotkeys.actsOf(hotkeyEmu ?: cur) } // only what this emulator offers
        }

        // ===== Design =====
        val look = section(tr("Darstellung"))
        row(look, tr("Stil"), tr("Gilt überall: Control Center, Game Switcher, Overlay und diese Einstellungen"), { prefs.uiStyle.label }) {
            prefs.uiStyle = cycle(UiStyle.values().toList(), prefs.uiStyle)
            Backdrop.prepareGlass(this) { build() }
            content.post { build() }
        }
        row(look, tr("Farbschema"), tr("OLED-Schwarz: echtes Schwarz als Hintergrund, spart auf OLED-Bildschirmen Strom"), { prefs.theme.label }) {
            prefs.theme = cycle(Theme.values().toList(), prefs.theme)
            content.post { build() } // all colours change
        }
        row(look, tr("Statusleiste"), t("Was oben in Control Center und Game Switcher steht: Uhrzeit und Akku im gewählten Stil, nichts, oder die normale Android-Leiste.",
            "What the top of the Control Center and the game switcher shows: time and battery in the chosen style, nothing, or Android's normal bar."), { prefs.statusBar.label }) {
            prefs.statusBar = cycle(StatusBar.values().toList(), prefs.statusBar)
            prefs.ccStatusBar = prefs.statusBar
        }
        row(look, t("Hintergrund", "Background"),
            t("Was hinter Control Center und Game Switcher liegt. Android-Hintergrundbild braucht Root", "What lies behind the Control Center and the game switcher. The Android wallpaper needs root"),
            { prefs.backdrop.label }) {
            val options = BackdropSource.values().filter { it != BackdropSource.WALLPAPER || Root.available() }
            val next = cycle(options, prefs.backdrop)
            prefs.backdrop = next
            when (next) {
                BackdropSource.IMAGE -> if (!Backdrop.imageFile(this).exists()) pickBackdrop()
                BackdropSource.WALLPAPER -> Backdrop.fetchWallpaper(this) { ok ->
                    if (!ok) Toast.makeText(this, t("Hintergrundbild konnte nicht gelesen werden", "Couldn't read the wallpaper"), Toast.LENGTH_LONG).show()
                }
                BackdropSource.STYLE -> Unit
            }
        }
        row(look, t("Eigenes Bild", "Own picture"), t("Wird in Hugminn kopiert – das Original darfst du danach verschieben oder löschen",
            "Copied into Hugminn – you may move or delete the original afterwards"), { t("Wählen …", "Choose …") }) { pickBackdrop() }
            .showIf { prefs.backdrop == BackdropSource.IMAGE }
        row(look, t("Hintergrundbild neu laden", "Reload wallpaper"), t("Nach einem Wechsel des Android-Hintergrundbilds", "After changing the Android wallpaper"),
            { t("Neu laden", "Reload") }) {
            Backdrop.fetchWallpaper(this) { ok ->
                Toast.makeText(this, if (ok) t("Hintergrundbild übernommen", "Wallpaper taken over") else t("Hintergrundbild konnte nicht gelesen werden", "Couldn't read the wallpaper"), Toast.LENGTH_SHORT).show()
            }
        }.showIf { prefs.backdrop == BackdropSource.WALLPAPER }
        note(look, t("Die Farbe aktiver Kacheln stellst du direkt im Control Center ein: dort Y drücken.",
            "The colour of active tiles is set right in the Control Center: press Y there."))

        val la = advanced("look", look, t("Hintergrund & Kacheln", "Background & tiles"))
        val dark = pal.dark
        row(la, if (dark) t("Abdunkeln", "Darken") else t("Aufhellen", "Lighten"),
            t("Damit Schrift und Werte auch auf hellen oder bunten Bildern gut lesbar bleiben", "So text and values stay readable on bright or colourful pictures"),
            { "${prefs.backdropDim} %" }) {
            prefs.backdropDim = cycle(listOf(0, 10, 20, 30, 40, 50, 60, 70, 80), prefs.backdropDim)
        }.showIf { Backdrop.source(this) != BackdropSource.STYLE }
        row(la, t("Weichzeichnen", "Blur"), t("Lässt das Bild verschwimmen, die Kacheln bleiben scharf", "Blurs the picture, the tiles stay sharp"),
            { listOf(tr("Aus"), t("Leicht", "Light"), t("Mittel", "Medium"), t("Stark", "Strong"))[prefs.backdropBlur.coerceIn(0, 3)] }) {
            prefs.backdropBlur = (prefs.backdropBlur + 1) % 4
            Backdrop.forget()
        }.showIf { Backdrop.source(this) != BackdropSource.STYLE }
        row(la, t("Kacheln", "Tiles"),
            t("OLED-Schwarz: tiefschwarze Kacheln (nur im dunklen Farbschema). Glas: durchscheinend, am schönsten mit Hintergrundbild",
                "OLED black: pitch-black tiles (dark colour schemes only). Glass: see-through, nicest with a background picture"),
            { prefs.tileStyle.label }) {
            prefs.tileStyle = cycle(TileStyle.values().toList(), prefs.tileStyle)
        }
        row(la, t("Auswahl-Markierung", "Selection mark"),
            t("Wie das gewählte Element beim Steuern mit dem Steuerkreuz markiert wird. Automatisch: Ecken beim Stil Cocoon, sonst Rahmen",
                "How the selected element is marked when steering with the D-pad. Automatic: corners in the Cocoon style, otherwise a frame"),
            { prefs.focusStyle.label }) {
            prefs.focusStyle = cycle(FocusStyle.values().toList(), prefs.focusStyle)
        }
        val gl = section(tr("Tastensymbole"), "lookMore")
        // per style: plain or coloured; retro (also automatic on a retro device) has its own colour sets below
        val combos = GlyphStyle.values().flatMap { st -> listOf(st to false, st to true) }
        row(gl, tr("Tastensymbole"), t("Wie Hugminn die Tasten zeigt. Automatisch folgt dem Layout des Geräts; „farbig“ in den Farben der Tasten.",
            "How Hugminn shows the buttons. Automatic follows the device's layout; “coloured” in the buttons' colours."),
            { prefs.glyphStyle.label + if (!Glyphs.retroShown(prefs) && prefs.glyphColored) t(" · farbig", " · coloured") else "" }) {
            // retro: the colour comes from the colour set, so the style alone is enough
            var n = cycle(combos, prefs.glyphStyle to prefs.glyphColored)
            if (n.first == prefs.glyphStyle && Glyphs.retroShown(prefs)) n = cycle(combos, n)
            prefs.glyphStyle = n.first; prefs.glyphColored = n.second
            content.post { build() } // every button hint shows the new glyphs
        }
        // the Classic sets (with C and Z) only on the Pocket Classic
        val sets = RetroColors.values().filter { !it.classic || Device.noSticks }
        row(gl, t("Retro-Farben", "Retro colours"), t("Die Tasten wie bei einer echten Konsole: SNES bunt, Game Boy lila-rot, GameCube grün/rot/grau" +
                (if (Device.noSticks) ", Pocket Classic hell oder schwarz – mit C und Z" else "") + ".",
            "The buttons like on a real console: SNES colourful, Game Boy purple-red, GameCube green/red/grey" +
                (if (Device.noSticks) ", Pocket Classic light or black – with C and Z" else "") + "."),
            { prefs.retroColors.label }) {
            prefs.retroColors = cycle(sets, prefs.retroColors.takeIf { it in sets } ?: RetroColors.SNES)
            content.post { build() }
        }.showIf { Glyphs.retroShown(prefs) }
        val preview = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(8))
        }
        val fillPreview = {
            preview.removeAllViews()
            preview.addView(text(tr("Vorschau:  "), 13f, pal.onSurfaceVariant))
            (if (Device.noSticks && Glyphs.retroShown(prefs)) listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_C, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_Z)
                else listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y)).forEach { k ->
                preview.addView(Glyphs.chip(this, prefs, pal, k), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = d(8) })
            }
            preview.addView(text(if (Glyphs.nintendoLayout()) tr("  (Gerät im Retro-Layout)") else tr("  (Gerät im Modern-Layout)"), 12f, pal.onSurfaceVariant))
        }
        fillPreview()
        var glyphKey = Triple(prefs.glyphStyle, prefs.glyphColored, prefs.retroColors)
        // only when the glyphs really changed
        afterChange += { if (glyphKey != Triple(prefs.glyphStyle, prefs.glyphColored, prefs.retroColors)) { glyphKey = Triple(prefs.glyphStyle, prefs.glyphColored, prefs.retroColors); fillPreview() } }
        gl.addView(preview)

        // ===== Switcher & Control Center =====
        val sw = section("Game Switcher")
        // the ROM folder: games from the switcher's history get read access to it, as Cocoon grants it
        row(sw, t("ROM-Ordner freigeben", "Grant the ROM folder"),
            t("Den Ordner mit deinen Spielen wählen (wie bei Cocoon, z. B. „ROMs“ auf der SD-Karte). Damit startet Hugminn Spiele aus dem Switcher direkt im Emulator.",
                "Choose the folder with your games (as in Cocoon, e.g. “ROMs” on the SD card). Then Hugminn starts games from the switcher straight in the emulator."),
            { prefs.romTree?.let { android.net.Uri.parse(it).lastPathSegment?.substringAfterLast(':')?.ifEmpty { null } ?: t("Erteilt", "Granted") } ?: t("Wählen", "Choose") }) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION), REQ_ROMS)
            }
        }
        row(sw, t("Bild im Switcher", "Picture in the switcher"), t("Welches Artwork aus dem Medien-Ordner (Cocoon, ES-DE …) die Spiele zeigen.", "Which artwork from the media folder (Cocoon, ES-DE …) the games show."),
            { when (prefs.switcherArt) { 1 -> t("Großes Bild", "Big picture"); 2 -> "Logo"; else -> "Cover" } }) { prefs.switcherArt = cycle(listOf(0, 1, 2), prefs.switcherArt) }
        if (two && Prefs.dualReady(this)) row(sw, t("Zweiter Bildschirm", "Second screen"),
            t("Name, Spiel, Tastenhinweise und Tastenkürzel des Emulators unten auf dem zweiten Bildschirm – oben bleibt mehr Platz für die Vorschaubilder",
                "Name, game, button hints and the emulator's shortcuts on the second screen – more room for the previews up top"),
            { if (prefs.dualSwitcher) tr("An") else tr("Aus") }) { prefs.dualSwitcher = !prefs.dualSwitcher }
        val ccs = section("Control Center")
        link(ccs, t("Control Center anpassen", "Arrange the Control Center"),
            t("Öffnet das Control Center zum Bearbeiten: Kacheln, Reihenfolge, Größen, Seiten, Raster und Kachelfarbe stellst du dort direkt ein.",
                "Opens the Control Center for editing: tiles, order, sizes, pages, grid and tile colour are set right there."),
            value = t("Öffnen", "Open")) {
            val svc = HugminnService.instance
            if (svc == null) notRunning() else svc.controlCenter.openForEditing()
        }
        row(ccs, t("Spiel pausieren", "Pause the game"), t("Solange Control Center oder Game Switcher offen sind, hält das Spiel dahinter an (auch der Ton) und läuft danach weiter.",
            "While the Control Center or the game switcher is open, the game behind it pauses (sound too) and goes on afterwards."),
            { if (prefs.pauseInCc && prefs.pauseInSwitcher) tr("An") else if (!prefs.pauseInCc && !prefs.pauseInSwitcher) tr("Aus") else t("Teils", "Partly") }) {
            val on = !(prefs.pauseInCc && prefs.pauseInSwitcher)
            prefs.pauseInCc = on; prefs.pauseInSwitcher = on
        }
        if (two) row(ccs, t("Spielwechsler + Control Center", "Switcher + Control Center"),
            t("Öffnen beide zusammen: wo das Control Center hinkommt. Der Switcher nimmt den anderen Bildschirm.", "When both open together: where the Control Center goes. The switcher takes the other screen."),
            { if (prefs.ccLower) t("Control Center unten", "Control Center below") else t("Control Center oben", "Control Center on top") }) { prefs.ccLower = !prefs.ccLower }
        val swa = sw
        row(swa, t("RetroArch schnell beenden", "Quit RetroArch fast"),
            t("Auf eigenes Risiko: RetroArch wird sofort geschlossen, ohne zu warten, bis es gespeichert hat – im Switcher und mit Select + Start. Der Spielstand im Spiel seit dem letzten Speichern kann verloren gehen; Savestates nicht.",
                "At your own risk: RetroArch closes at once, without waiting for it to save – in the switcher and with Select + Start. The in-game save since the last save can be lost; save states are not."),
            { if (prefs.raFastQuit) tr("An") else tr("Aus") }) { prefs.raFastQuit = !prefs.raFastQuit }
        if (prefs.uiStyle != UiStyle.DOTS) row(ccs, tr("Farben der Anzeigen"), tr("Färbt CPU, GPU, Leistung, RAM und Temperatur nach Auslastung"), { prefs.gaugePalette.label }) {
            prefs.gaugePalette = cycle(GaugePalette.values().toList(), prefs.gaugePalette)
        }
        row(ccs, tr("LED-App"), tr("Wer die Farben der Stick-LEDs einstellt: Hugminn selbst (wie Retroids LED-Fenster) oder eine installierte LED-App"), {
            val cur = prefs.ledApp
            if (cur.isEmpty()) "Hugminn" else Apps.ledApps(this).firstOrNull { it.second == cur }?.first ?: tr("Nicht installiert")
        }) {
            val options = listOf("") + Apps.ledApps(this).map { it.second }
            prefs.ledApp = cycle(options, prefs.ledApp.takeIf { it in options } ?: "")
        }

        // ===== Spielen =====
        val cp = section(t("Zweiter Bildschirm (Companion)", "Second screen (companion)"))
        if (two) row(cp, t("Spiele-Companion", "Game companion"),
            t("Läuft ein Spiel nur auf einem Bildschirm, zeigt der andere das Artwork, die Spielinfo und die Tasten – unabhängig vom Launcher. Antippen macht ihn schwarz.",
                "When a game runs on one screen only, the other shows its artwork, game info and buttons – whatever the launcher. A tap turns it black."),
            { when (prefs.cocoonDim) { 1 -> t("Mit Artwork", "With artwork"); 2 -> t("Nur dunkel", "Dark only"); else -> tr("Aus") } }) {
            prefs.cocoonDim = cycle(listOf(0, 1, 2), prefs.cocoonDim)
        }
        // the companion's own options (also on its ⚙ card), here too – all in one place
        if (two) {
            fun redrawCompanion() { HugminnService.instance?.let { runCatching { CocoonArt.refresh(it) } } }
            row(cp, t("Anordnung", "Layout"), t("Bild und Infos untereinander oder nebeneinander", "Picture and facts stacked or side by side"),
                { if (prefs.cocoonArtLayout == 1) t("Seitlich", "Side by side") else t("Mittig", "Centred") }) { prefs.cocoonArtLayout = 1 - prefs.cocoonArtLayout; redrawCompanion() }
                .showIf { prefs.cocoonDim == 1 }
            val kinds = listOf(t("Szene", "Scene"), t("Cover", "Cover"), t("Logo", "Logo"))
            row(cp, t("Artwork", "Artwork"), t("Welches Bild des Spiels gezeigt wird", "Which of the game's pictures is shown"),
                { kinds[prefs.cocoonArtKind.coerceIn(0, 2)] }) { prefs.cocoonArtKind = cycle(listOf(0, 1, 2), prefs.cocoonArtKind); redrawCompanion() }
                .showIf { prefs.cocoonDim == 1 }
            val lvl = listOf(t("Hell", "Bright"), t("Mittel", "Medium"), t("Dunkel", "Dark"))
            row(cp, t("Helligkeit", "Brightness"), t("Wie hell das Bild leuchtet", "How bright the picture is"),
                { lvl[prefs.cocoonArtLevel.coerceIn(0, 2)] }) { prefs.cocoonArtLevel = cycle(listOf(0, 1, 2), prefs.cocoonArtLevel); redrawCompanion() }
                .showIf { prefs.cocoonDim == 1 }
            row(cp, t("Spielzeit", "Time played"), t("Wie lange du gerade spielst", "How long you've been playing"),
                { if (prefs.cocoonShowTime) tr("An") else tr("Aus") }) { prefs.cocoonShowTime = !prefs.cocoonShowTime; redrawCompanion() }
                .showIf { prefs.cocoonDim == 1 }
            val afters = listOf(5, 10, 15, 30, 60, 0)
            row(cp, t("Bildschirm aus nach", "Screen off after"), t("Der Bildschirm geht aus, bis du ihn antippst", "The screen goes off until you tap it"),
                { if (prefs.cocoonShadeAfter == 0) t("Nie", "Never") else "${prefs.cocoonShadeAfter} s" }) { prefs.cocoonShadeAfter = cycle(afters, prefs.cocoonShadeAfter) }
            row(cp, t("Knopf auf dem freien Bildschirm", "Button on the free screen"),
                t("Automatisch: die eigene Ansicht deines Launchers für den zweiten Bildschirm, wenn er eine hat (Cocoon), sonst Hugminns App-Liste. Das Spiel läuft weiter.",
                    "Automatic: your launcher's own view for the second screen if it has one (Cocoon), else Hugminn's app list. The game goes on."),
                { when (prefs.companionButton) { 1 -> t("Launcher", "Launcher"); 2 -> t("Apps", "Apps"); else -> t("Automatisch", "Automatic") } }) {
                prefs.companionButton = cycle(listOf(0, 1, 2), prefs.companionButton); redrawCompanion()
            }
            row(cp, t("Infos beim Namen", "Facts by the name"), t("System, Publisher und Genre neben dem Spielnamen im Begleiter.", "System, publisher and genre next to the game's name in the companion."),
                { if (prefs.companionFacts) tr("An") else tr("Aus") }) { prefs.companionFacts = !prefs.companionFacts; redrawCompanion() }
            row(cp, t("Symbole auswählen und anordnen", "Choose and order the symbols"), t("Welche Symbole der Begleiter zeigt und in welcher Reihenfolge. Die Einstellungen bleiben immer dabei.", "Which symbols the companion shows, and in which order. The settings always stay."),
                { "${CompanionIcons.order(prefs).size} / 6" }) { editSymbols { redrawCompanion() } }
            row(cp, t("Symbole", "Symbols"), t("Eine Reihe mit sechs runden bzw. abgerundeten Symbolen, oder zwei Reihen Kacheln wie im Control Center.", "One row of six round or rounded symbols, or two rows of tiles like the Control Center's."),
                { if (prefs.companionTiles) t("Kacheln", "Tiles") else t("Reihe", "Row") }) { prefs.companionTiles = !prefs.companionTiles; redrawCompanion() }
            row(cp, t("Spiel pausieren", "Pause the game"),
                t("Das Spiel hält an, solange die Tasten auf dem anderen Bildschirm liegen (Begleiter, App-Liste, andere App).", "The game pauses while the buttons are on the other screen (companion, app list, another app)."),
                { if (prefs.pauseOnFocus) tr("An") else tr("Aus") }) { prefs.pauseOnFocus = !prefs.pauseOnFocus }
            row(cp, t("Spielwechsel-Frage", "Game-change question"),
                t("Showcase: oben das angehaltene Spiel, unten Cover und Liste. Spotlight: oben das neue Spiel als Karte, unten große Tasten. Select wechselt auch in der Frage.",
                    "Showcase: the paused game above, cover and list below. Spotlight: the new game as a card above, big buttons below. Select switches in the question too."),
                { if (prefs.changeView == "spotlight") "Spotlight" else "Showcase" }) { prefs.changeView = if (prefs.changeView == "spotlight") "showcase" else "spotlight" }
            // the fifth symbol of the companion: an action or an app of one's own
            row(cp, t("Fünftes Symbol", "Fifth symbol"),
                t("Das Symbol rechts im Begleiter: Emulator-Menü (Zurück im Spiel), Bildschirmfoto, letzte App, Switcher oder eine App deiner Wahl.",
                    "The symbol on the right of the companion: emulator menu (Back in the game), screenshot, last app, switcher or an app of your choice."),
                { CompanionIcons.extraName(this, prefs.companionExtra) }) {
                val cur = if (prefs.companionExtra.startsWith("app:")) "app" else prefs.companionExtra
                val next = CompanionIcons.extras[(CompanionIcons.extras.indexOf(cur) + 1) % CompanionIcons.extras.size]
                if (next != "app") { prefs.companionExtra = next; redrawCompanion() }
                else {
                    // every app with a launcher entry, by name
                    val main = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    val apps = packageManager.queryIntentActivities(main, 0).map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                        .distinctBy { it.first }.filter { it.first != packageName }.sortedBy { it.second.lowercase() }
                    android.app.AlertDialog.Builder(this).setTitle(t("App für das fünfte Symbol", "App for the fifth symbol"))
                        .setItems(apps.map { it.second }.toTypedArray()) { _, w -> prefs.companionExtra = "app:${apps[w].first}"; redrawCompanion(); afterChange.forEach { it() } }
                        .setNegativeButton(t("Abbrechen", "Cancel")) { _, _ -> prefs.companionExtra = "menu"; redrawCompanion(); afterChange.forEach { it() } }
                        .show()
                }
            }
            row(cp, t("Apps auf einem Bildschirm", "Apps on one screen"),
                t("Läuft eine App nur auf einem Bildschirm, zeigt der andere ihr Icon und einen Knopf zum Launcher.",
                    "When an app runs on one screen only, the other shows its icon and a button to the launcher."),
                { if (prefs.companionApps) t("Icon", "Icon") else t("Nichts", "Nothing") }) { prefs.companionApps = !prefs.companionApps; redrawCompanion() }
            link(cp, t("Bildschirme pro App", "Screens per app"),
                t("Für jede App: ein oder zwei Bildschirme. Mit zwei lässt der Companion den anderen Bildschirm frei. DS- und 3DS-Emulatoren sind schon auf zwei gestellt.",
                    "For each app: one or two screens. With two the companion leaves the other screen free. DS and 3DS emulators are already set to two."),
                target = "screens")
            buildScreensPage()
        }
        row(cp, t("Medien-Ordner", "Media folder"),
            t("Der Ordner von Cocoon oder ES-DE (mit „downloaded_media“ und „gamelists“). Hugminn holt daraus Bilder und Spielinfos.", "Cocoon's or ES-DE's folder (with “downloaded_media” and “gamelists”). Hugminn takes pictures and game info from it."),
            { if (CocoonArt.hasTree(this)) (android.net.Uri.parse(prefs.cocoonTree).lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifEmpty { null } ?: t("Erteilt", "Granted")) else t("Wählen", "Choose") }) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQ_COCOON)
            }
        }
        if (two && Prefs.dualReady(this)) row(cp, t("Medien-Companion", "Media companion"),
            t("Läuft oben Musik oder ein Video, zeigt der untere Bildschirm Cover, Titel und Tasten.", "While music or a video plays up top, the lower screen shows cover, title and buttons."),
            { if (prefs.dualMedia) tr("An") else tr("Aus") }) { prefs.dualMedia = !prefs.dualMedia }
        if (CocoonSync.installed(this)) {
            val co = section("Cocoon")
            if (Root.available()) row(co, t("Spielzeit an Cocoon geben", "Hand play time to Cocoon"),
                t("Trägt deine Spielzeit in Cocoons Log-Pod ein, auch bei zwei Spielen gleichzeitig. Cocoons eigene Game Session dafür ausschalten, sonst zählt es doppelt.", "Adds your play time to Cocoon's Log pod, also for two games at once. Turn Cocoon's own Game Session off for this, or it counts twice."),
                { if (prefs.cocoonSessions) tr("An") else tr("Aus") }) { prefs.cocoonSessions = !prefs.cocoonSessions }
            // "Focus follows the game" is always on now (the focus tile in the Control Center for anything else)
        }

        // Performance and fan per app (own page)
        HugminnService.instance?.let { svc ->
            val profiles = AppProfiles.all(svc)
            val ls = section(t("Im Launcher", "In the launcher"))
            val ap = section(t("Profile pro App", "Profiles per app"))
            note(ap, t("Im Control Center bei Leistung oder Lüfter „Für … merken“ wählen, während das Spiel läuft. Es startet dann immer mit diesem Profil.", "In the Control Center, choose “Remember for …” under performance or fan while the game runs. It then always starts with that profile."))
            row(ls, t("Profil im Launcher", "Profile in the launcher"),
                t("Im Launcher laufen immer die Leistung und der Lüfter unten – spart Akku zwischen den Spielen. Beim Start einer App ohne Profil kommt die vorige Einstellung zurück.",
                    "In the launcher the performance and fan below always apply – saves battery between games. An app without a profile gets the previous setting back."),
                { if (svc.prefs.launcherProfile) tr("An") else tr("Aus") }) { svc.prefs.launcherProfile = !svc.prefs.launcherProfile }
            if (Device.sys(svc, Device.perfKey) != null) row(ls, t("Leistung im Launcher", "Performance in the launcher"), null,
                { Device.perfProfiles[svc.prefs.launcherPerf] ?: svc.prefs.launcherPerf }) {
                svc.prefs.launcherPerf = cycle(Device.perfProfiles.keys.toList(), svc.prefs.launcherPerf)
            }.showIf { svc.prefs.launcherProfile }
            if (Device.sys(svc, "fan_mode") != null) row(ls, t("Lüfter im Launcher", "Fan in the launcher"), null,
                { Device.fanProfiles[svc.prefs.launcherFan] ?: svc.prefs.launcherFan }) {
                svc.prefs.launcherFan = cycle(Device.fanProfiles.keys.toList(), svc.prefs.launcherFan)
            }.showIf { svc.prefs.launcherProfile }
            if (profiles.isEmpty()) ap.addView(text(t("Noch keine gespeichert", "None saved yet"), 14f, pal.onSurface).apply { setPadding(0, d(10), 0, d(6)) })
            fun parts(p: AppProfiles.Profile) = listOfNotNull(
                p.perf?.let { Device.perfProfiles[it] ?: it },
                p.fan?.let { t("Lüfter: ", "Fan: ") + (Device.fanProfiles[it] ?: it) },
            ).joinToString(" · ")
            fun remove(key: String) {
                AppProfiles.set(svc, key, "perf", null)
                AppProfiles.set(svc, key, "fan", null)
                content.post { build() }
            }
            profiles.keys.groupBy { AppProfiles.pkgOf(it) }.toSortedMap(compareBy { Apps.label(this, it).lowercase() }).forEach { (pkg, keys) ->
                val name = Apps.label(this, pkg)
                val kind = Apps.platform(pkg) ?: Apps.typeOf(pkg).takeIf { it != AppType.APP }?.label
                ap.addView(text(listOfNotNull(name, kind).joinToString(" · "), 14f, pal.primary, bold = true).apply { setPadding(0, d(14), 0, d(2)) })
                profiles[pkg]?.let { p ->
                    row(ap, if (Apps.typeOf(pkg) == AppType.APP) t("Diese App", "This app") else t("Alle Spiele (Emulator-Profil)", "All games (emulator profile)"),
                        parts(p), { t("Entfernen", "Remove") }) { remove(pkg) }
                }
                keys.filter { it != pkg }.sortedBy { AppProfiles.titleOf(it)?.lowercase() }.forEach { key ->
                    val game = AppProfiles.titleOf(key) ?: return@forEach
                    row(ap, game, t("Nur dieses Spiel in $name · ", "Only this game in $name · ") + parts(profiles.getValue(key)), { t("Entfernen", "Remove") }) { remove(key) }
                }
            }
        }

        if (HugminnService.instance == null) section(t("Profile pro App", "Profiles per app")).addView(
            text(t("Erst wenn Hugminn aktiv ist.", "Only once Hugminn is active."), 14f, pal.onSurfaceVariant).apply { setPadding(0, d(8), 0, d(8)) })

        // ===== System =====
        val sys = section("System")
        // test builds: try release 1 (no dual-screen features) on a dual-screen device too
        if (dbg != null) row(dbg, t("Dual-Screen-Funktionen (Release 2)", "Dual-screen features (release 2)"),
            t("Aus: Hugminn verhält sich wie Release 1 – Switcher, Control Center, Spielwechsel und Begleiter nur auf dem oberen Bildschirm. Danach Hugminn einmal schließen und neu öffnen.",
                "Off: Hugminn behaves like release 1 – switcher, Control Center, game change and companion on the top screen only. Close and reopen Hugminn afterwards."),
            { if (getSharedPreferences("hugminn", MODE_PRIVATE).getBoolean("dualOn", true)) tr("An") else tr("Aus") }) {
            val sp = getSharedPreferences("hugminn", MODE_PRIVATE); sp.edit().putBoolean("dualOn", !sp.getBoolean("dualOn", true)).apply()
            HugminnService.instance?.let { s -> s.ui.post { runCatching { s.closeOverlays() } } }
        }
        // test builds: look for a newer test build (the class is only in those)
        if (testUpdate != null) link(sys, t("Nach Testversion suchen", "Look for a test build"),
            t("Sucht die neueste Testversion. Ist sie neuer, wird sie mit Fortschritt geladen; installiert wird erst nach deiner Bestätigung. Beim Öffnen von Hugminn wird automatisch gesucht.",
                "Looks for the newest test build. If it's newer it downloads with progress; it installs only once you confirm. Opening Hugminn looks automatically."),
            value = t("Suchen", "Look")) { testUpdate?.check(this, manual = true) }
        row(sys, t("Sprache", "Language"), t("Sprache von Hugminn. Automatisch folgt der Sprache des Geräts.", "Hugminn's language. Automatic follows the device language."), { prefs.language.label }) {
            prefs.language = cycle(Language.values().toList(), prefs.language)
            Lang.init(this)
            HugminnService.instance?.overlay?.refresh()
            content.post { build() }
        }
        if (Root.available()) row(sys, t("Navigationsleiste ausblenden", "Hide the navigation bar"),
            t("Die Leiste bzw. der Gestenstrich unten verschwindet überall. Vom unteren Rand wischen holt sie kurz zurück",
                "The bar or gesture line at the bottom disappears everywhere. Swipe up from the bottom edge to bring it back for a moment"),
            { if (prefs.hideNav) tr("An") else tr("Aus") }) { NavBar.set(this, !prefs.hideNav) }
        row(sys, t("Video-Apps immer quer", "Video apps always landscape"),
            t("YouTube, Netflix, Disney+, Prime Video und Crunchyroll werden komplett quer angezeigt, nicht nur Videos im Vollbild – auch Startseite, Suche und Menüs",
                "YouTube, Netflix, Disney+, Prime Video and Crunchyroll are shown fully in landscape, not only full-screen videos – also home page, search and menus"),
            { if (prefs.landscapeOn) tr("An") else tr("Aus") }) { prefs.landscapeOn = !prefs.landscapeOn }
        // the launcher: which one counts as the home screen, how well Hugminn works with it, ES-DE's start script, the check
        val lch = section(t("Launcher", "Launcher"), "system")
        val sysHome = runCatching {
            packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName?.takeIf { it != "android" }
        }.getOrNull()
        row(lch, t("Launcher", "Launcher"), t("Die App, die als Startbildschirm zählt", "The app that counts as the home screen"),
            { prefs.launcherPkg.ifBlank { null }?.let { Apps.label(this, it) }
                ?: t("Automatisch", "Automatic") + (sysHome?.let { " (${Apps.label(this, it)})" } ?: "") }) {
            val apps = Apps.labels(this).entries.map { it.key to it.value }.filter { it.second != packageName }
                .distinctBy { it.second }.sortedBy { it.first.lowercase() }
            val names = listOf(t("Automatisch", "Automatic") + (sysHome?.let { " (${Apps.label(this, it)})" } ?: "")) + apps.map { it.first }
            android.app.AlertDialog.Builder(this).setTitle(t("Launcher wählen", "Choose launcher"))
                .setItems(names.toTypedArray()) { _, i ->
                    prefs.launcherPkg = if (i == 0) "" else apps[i - 1].second
                    prefs.launcherKind = when (LauncherSupport.home(this)) { LauncherSupport.ESDE -> "esde"; LauncherSupport.COCOON -> "cocoon"; else -> "other" }
                    afterChange.forEach { it() }
                }
                .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
        }
        row(lch, t("Unterstützung", "Support"), t("Voll: Wechselfrage mit beiden Spielen. Grund: Hinweis „RetroArch hat noch ein Spiel offen“.",
            "Full: the change question with both games. Basic: the notice “RetroArch still has a game open”."),
            { if (LauncherSupport.full(LauncherSupport.current(this))) t("Voll", "Full") else t("Grund", "Basic") }) { openLauncherCheck() }
        row(lch, t("ES-DE-Skript", "ES-DE script"),
            t("Meldet Hugminn sofort, welches Spiel ES-DE startet. In ES-DE muss „Custom Event Scripts“ an sein (START → Other Settings).",
                "Tells Hugminn at once which game ES-DE starts. ES-DE needs “Custom Event Scripts” on (START → Other Settings)."),
            { when (LauncherSupport.esdeScript) { true -> t("Eingerichtet", "Set up"); false -> t("Einrichten", "Set up now"); null -> "…" } }) {
            Thread { val r = EsdeScript.install(); runOnUiThread { android.widget.Toast.makeText(this, r, android.widget.Toast.LENGTH_LONG).show(); afterChange.forEach { it() } } }.start()
        }.showIf { LauncherSupport.current(this) == LauncherSupport.ESDE }
        link(lch, t("Launcher prüfen", "Check the launcher"),
            t("Zeigt, was Hugminn von deinem Launcher sieht, und meldet ihn auf Wunsch öffentlich auf GitHub. Vorher am besten zwei Spiele nacheinander starten.",
                "Shows what Hugminn sees of your launcher and, if you like, reports it publicly on GitHub. Best start two games one after the other first."),
            value = t("Prüfen", "Check")) { openLauncherCheck() }
        if (LauncherSupport.esdeScript == null && LauncherSupport.current(this) == LauncherSupport.ESDE)
            Thread { LauncherSupport.checkEsdeScript(); runOnUiThread { afterChange.forEach { it() } } }.start()
        // external display: only while one is plugged in
        if (!Device.noSticks && ExternalDisplay.connected(this)) {
            val ext = section(t("Externer Bildschirm", "External display"))
            ext.addView(text(t("Verbunden: ", "Connected: ") + (ExternalDisplay.label(this) ?: ""), 16f, pal.onSurface, bold = true).apply { setPadding(0, d(8), 0, d(4)) })
            note(ext, t("Auflösung und Bildrate stellst du im Control Center unter „Externer Bildschirm“ um.",
                "Resolution and refresh rate are changed in the Control Center under “External display”."))
            if (Root.available()) row(ext, t("Neu verbinden", "Reconnect"),
                t("Wie das Kabel ab- und wieder anstecken – nach einer Änderung in Retroids „Connect TV“ nötig.",
                    "Like unplugging and plugging in the cable – needed after a change in Retroid's “Connect TV”."),
                { t("Ausführen", "Run") }) { ExternalDisplay.replug(this) { runOnUiThread { refresh() } } }
        }
        val bk = section(t("Sichern & Hilfe", "Backup & help"))
        note(bk, t("Alle Einstellungen (Layout, Kacheln, Farben, Profile pro App …) als Datei sichern, zum Beispiel vor einer Neuinstallation.",
            "Save all settings (layout, tiles, colours, profiles per app …) to a file, for example before reinstalling."))
        val bkb = LinearLayout(this).apply { setPadding(0, d(6), 0, d(6)) }
        bkb.addView(button(t("Sichern …", "Save …")) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "hugminn-settings.json"), REQ_EXPORT)
            }
        })
        bkb.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
        bkb.addView(button(t("Wiederherstellen …", "Restore …")) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQ_IMPORT)
            }
        })
        bk.addView(bkb)
        note(bk, tr("Öffnet auf GitHub eine neue Fehlermeldung, schon ausgefüllt mit Version, Gerät und dem letzten Fehler. ") +
            tr("Beschreib kurz, was passiert ist, und schick sie ab (dafür brauchst du ein GitHub-Konto)."))
        bk.addView(LinearLayout(this).apply { setPadding(0, 0, 0, d(6)); addView(button(tr("Fehler auf GitHub melden")) { reportBug() }) })
        val sh = section(t("Verknüpfungen", "Shortcuts"))
        for (swi in listOf(false, true)) row(sh,
            if (swi) t("Spielwechsler auf den Startbildschirm", "Game switcher on the home screen") else t("Control Center auf den Startbildschirm", "Control Center on the home screen"),
            t("Öffnet es per Tippen, ohne Taste", "Opens it with a tap, no button needed"), { t("Hinzufügen", "Add") }) {
            if (!OpenFromOutside.pin(this, swi)) Toast.makeText(this,
                t("Dein Launcher unterstützt das nicht – nutze „Als eigene Apps anzeigen“", "Your launcher doesn't support this – use “Show as separate apps”"), Toast.LENGTH_LONG).show()
        }
        row(sh, t("Als eigene Apps anzeigen", "Show as separate apps"),
            t("„Hugminn Control Center“ und „Hugminn Spielwechsler“ erscheinen in der App-Liste, z. B. für Cocoon oder ES-DE",
                "“Hugminn Control Center” and “Hugminn Game switcher” appear in the app list, e.g. for Cocoon or ES-DE"),
            { if (OpenFromOutside.appIcons(this)) tr("An") else tr("Aus") }) { OpenFromOutside.setAppIcons(this, !OpenFromOutside.appIcons(this)) }

        // Feedback upload (test builds only)
        if (BuildConfig.BETA) {
        val fb = section("Feedback an Claude")
        fb.addView(text(
            "Drücke Select, während der Game Switcher oder das Control Center offen ist: Hugminn lädt einen Screenshot " +
                "und eine Beschreibung des Bildschirms in das private Repository Hugminn-Feedback hoch. Dafür braucht Hugminn einen eigenen " +
                "GitHub-Token mit Schreibrecht: Repository Hugminn-Feedback, Berechtigung „Contents: Read and write“.",
            12f, pal.onSurfaceVariant,
        ).apply { setPadding(0, d(6), 0, d(6)) })
        val hasToken = !prefs.githubToken.isNullOrBlank()
        fb.addView(text(if (hasToken) "✓ Token eingetragen" else "✕ Kein Token eingetragen", 15f, pal.onSurface, bold = true))
        val fbb = LinearLayout(this).apply { setPadding(0, d(8), 0, d(6)) }
        fbb.addView(button("Token aus Zwischenablage einfügen") {
            val cm = getSystemService(android.content.ClipboardManager::class.java)
            val t = cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
            if (t != null && (t.startsWith("github_pat_") || t.startsWith("ghp_"))) {
                prefs.githubToken = t
                Toast.makeText(this, "Token gespeichert", Toast.LENGTH_SHORT).show()
            } else Toast.makeText(this, "In der Zwischenablage ist kein GitHub-Token", Toast.LENGTH_LONG).show()
            build()
        })
        if (hasToken) {
            fbb.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
            fbb.addView(button("Token entfernen") { prefs.githubToken = null; build() })
        }
        fb.addView(fbb)
        if (hasToken) {
            fb.addView(text(
                "Fehler werden automatisch mit dem Systemprotokoll hochgeladen, nach einem Absturz beim nächsten Start.",
                12f, pal.onSurfaceVariant,
            ))
            val lb = LinearLayout(this).apply { setPadding(0, d(8), 0, d(6)) }
            lb.addView(button("Protokoll jetzt hochladen") {
                Feedback.sendLog(this, "protokoll")
                Toast.makeText(this, "Wird hochgeladen – siehe Benachrichtigung", Toast.LENGTH_SHORT).show()
            })
            fb.addView(lb)
        }
        }


        // About: logo, version, introduction and device test
        val a = section(tr("Über"))
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, d(8), 0, d(4)) }
        head.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(d(48), d(48)))
        head.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(12), 0, 0, 0)
            addView(text("Hugminn", 20f, pal.onSurface, bold = true))
            addView(text("Version ${packageManager.getPackageInfo(packageName, 0).versionName} · ${android.os.Build.MODEL}", 12f, pal.onSurfaceVariant))
        })
        a.addView(head)
        val ib = LinearLayout(this).apply { setPadding(0, d(8), 0, d(4)) }
        ib.addView(button(t("Einführung erneut zeigen", "Show the introduction again")) { startActivity(Intent(this, SetupActivity::class.java)) })
        ib.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
        ib.addView(button(t("Gerätetest", "Device test")) { startActivity(Intent(this, DeviceTestActivity::class.java)) })
        a.addView(ib)
        // test builds: the update also here, where one looks for the version
        if (testUpdate != null) link(a, t("Nach Testversion suchen", "Look for a test build"), t("Sucht die neueste Testversion.", "Looks for the newest test build."),
            value = t("Suchen", "Look")) { testUpdate?.check(this, manual = true) }
        // test builds: the technical analysis of the device (for supporting new devices)
        if (dbg != null) link(dbg, t("Geräteanalyse", "Device analysis"),
            t("Prüft alles, was Hugminn auf diesem Gerät braucht (Root-Dienst, Bildschirme, LEDs, Lüfter, Tasten), und erstellt einen Bericht für die Unterstützung neuer Geräte.",
                "Checks everything Hugminn needs on this device (root service, screens, LEDs, fan, buttons) and makes a report for supporting new devices."),
            value = t("Starten", "Start")) { startActivity(Intent(this, DeviceTestActivity::class.java)) }
        note(a, tr("In der nordischen Sage hat Odin zwei Raben: Huginn (Gedanke) und Muninn (Erinnerung). ") +
            tr("Hugminn vereint beide: das Control Center denkt für dich mit, der Game Switcher merkt sich deine Spiele."))

        // a section that ended up empty on this device: away with it and its title
        boxPage.keys.filter { (it as LinearLayout).childCount == 0 }.forEach { box ->
            val p = box.parent as? LinearLayout ?: return@forEach
            p.getChildAt(p.indexOfChild(box) - 1)?.visibility = View.GONE
            box.visibility = View.GONE
        }
        if (pageById(page).id != page) page = "keys"
        content = contentOf(page)
        val sv = ScrollView(this).apply {
            setBackgroundColor(pal.surface)
            addView(content)
        }
        scroll = sv
        setContentView(frame(sv))
        fillStatus()
        sv.post {
            sv.scrollTo(0, oldScroll)
            (buttons.getOrNull(oldFocus)?.takeIf { it.isAttachedToWindow }
                ?: firstButton(content))?.requestFocus()
            sv.scrollTo(0, oldScroll)
        }
    }

    // ---- frame: tab bar, the settings, the help panel and the button hints ----

    private var helpTitle: TextView? = null
    private var helpBody: TextView? = null
    private var helpScreen: android.app.Presentation? = null

    /** The explanation of one setting as a small window (ⓘ or Y); with a second screen it is shown there too. */
    private fun showInfo(label: String, sub: String) {
        showHelp(label, sub)
        if (helpTitle != null) { helpTitle?.parent?.let { (it as View).animate().scaleX(1.03f).scaleY(1.03f).setDuration(90).withEndAction { it.animate().scaleX(1f).scaleY(1f).setDuration(90) } }; return }
        android.app.AlertDialog.Builder(this).setTitle(label).setMessage(sub).setPositiveButton("OK", null).show()
    }

    /** Shows what the selected setting does (side or bottom panel, or the lower screen). */
    /** The last row whose explanation was shown (for the west button after a touch). */
    private var lastHelp: Pair<String, String?>? = null

    private fun showHelp(label: String, sub: String?) {
        if (sub != null) lastHelp = label to sub
        helpTitle?.text = label
        helpBody?.text = sub ?: t("Mit A oder ◀ ▶ ändern.", "Change with A or ◀ ▶.")
        showTip(null)
    }

    private var helpTip: TextView? = null

    /** A note of the selected row's group, quietly under its explanation (lower screen only). */
    private fun showTip(notes: List<String>?) {
        val tv = helpTip ?: return
        if (notes.isNullOrEmpty()) { tv.visibility = View.GONE; return }
        tv.text = notes.joinToString("\n\n")
        tv.visibility = View.VISIBLE
    }

    private fun helpPanel(big: Boolean): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(this@MainActivity, pixel, pal.surfaceHigh, d(20).toFloat())
            setPadding(d(16), d(12), d(16), d(12))
        }
        val title = text("", if (big) 20f else 15f, pal.onSurface, bold = true)
        val body = text("", if (big) 16f else 13f, pal.onSurfaceVariant).apply { setPadding(0, d(6), 0, 0) }
        box.addView(title)
        box.addView(body)
        helpTitle = title
        helpBody = body
        helpTip = if (!big) null else text("", 14f, pal.onSurfaceVariant).apply {
            alpha = 0.75f
            setPadding(0, d(14), 0, 0)
            visibility = View.GONE
            box.addView(this)
        }
        return box
    }

    /** The tab bar: L1 · tabs · R1, the current tab highlighted; tabs can be tapped. */
    private fun tabBar(): View {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(16), d(10), d(16), d(6))
        }
        row.addView(keyChip("L1"))
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        var curView: View? = null
        pages.forEach { pg ->
            val on = pg.id == mainOf(page)
            val tv = text(t(pg.de, pg.en), 15f, if (on) pal.onPrimary else pal.onSurfaceVariant, bold = on).apply {
                setPadding(d(14), d(5), d(14), d(5))
                if (on) background = Look.shape(this@MainActivity, pixel, pal.primary, d(16).toFloat())
                setOnClickListener { showPage(pg.id) }
            }
            if (on) curView = tv
            tabs.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = d(4) })
        }
        val hs = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            addView(tabs)
        }
        row.addView(hs, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = d(6); marginEnd = d(6) })
        row.addView(keyChip("R1"))
        // the current tab in the middle of the bar
        hs.post { curView?.let { v -> hs.smoothScrollTo((v.left + v.width / 2 - hs.width / 2).coerceAtLeast(0), 0) } }
        return row
    }

    /** The button hints with the glyphs of the chosen style and layout (like in the switcher). */
    private fun hintBar(): View = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        setPadding(d(16), d(4), d(16), d(8))
        val sz = 20
        fun gap(w: Int) = addView(View(this@MainActivity), LinearLayout.LayoutParams(d(w), 1))
        fun label(s: String) = addView(text(s, 12f, pal.onSurfaceVariant).apply { setPadding(d(5), 0, 0, 0); maxLines = 1 })
        fun chip(code: Int) = addView(Glyphs.chip(this@MainActivity, prefs, pal, code, sz))
        // like the Control Center: D-pad, west, confirm, back (L1/R1 already stand at the areas)
        chip(KeyEvent.KEYCODE_DPAD_LEFT); label(t("Wählen", "Select")); gap(18)
        chip(KeyEvent.KEYCODE_BUTTON_X); label(t("Erklärung", "Explanation")); gap(18)
        chip(KeyEvent.KEYCODE_BUTTON_A); label(t("Ändern", "Change")); gap(18)
        chip(KeyEvent.KEYCODE_BUTTON_B); label(t("Zurück", "Back"))
    }

    /**
     * Tab bar on top, hints at the bottom, the settings in between with the help panel: on a second
     * built-in screen if there is one (Duo, Thor), else beside them (wide) or below them (4:3, square).
     */
    private fun frame(settings: View): View {
        areaTiles.clear()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.surface)
        }
        val second = Displays.second(this)?.let { getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(it.id) }
        val dual = second != null && openHelpScreen(second)
        val wDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        // one screen (Pocket 6, Nova, Classic …): the areas as a list on the left, like Cocoon's settings
        val rail = !dual && wDp >= 560
        // 16:9 and wider: names beside the icons, no title above; 4:3 and squarer: icons only, the name as a title
        val dm = resources.displayMetrics
        railWide = rail && dm.widthPixels.toFloat() / dm.heightPixels >= 1.6f
        tabHolder = null
        // two screens: the areas are tiles below, up here only the area's name in the middle
        if (!rail && !dual) {
            val tabs = android.widget.FrameLayout(this)
            tabs.addView(tabBar())
            tabHolder = tabs
            root.addView(tabs)
        }
        // problems only (service off, whitelist, last error): above every page
        statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(this@MainActivity, pixel, pal.surfaceHigh, d(20).toFloat())
            setPadding(d(16), d(8), d(16), d(8))
        }
        root.addView(statusBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = d(20); marginEnd = d(20); topMargin = d(6); bottomMargin = d(6) })
        // not stretched over a wide screen: at most ~600 dp, centred
        val body = LinearLayout(this).apply { gravity = Gravity.CENTER_HORIZONTAL }
        if (rail) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(d(12), d(8), d(10), d(8))
            }
            col.addView(keyChip("L1"), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = d(14); bottomMargin = d(4) })
            pages.forEach { col.addView(areaRow(it), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(4) }) }
            col.addView(keyChip("R1"), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = d(14); topMargin = d(8) })
            // only the icons; the names come out over the settings for a moment (L1/R1, a tap) –
            // the settings themselves never move or get laid out again
            railView = ScrollView(this).apply {
                isFocusable = false
                isVerticalScrollBarEnabled = false
                isFillViewport = true // the column in the middle of the height
                setBackgroundColor(pal.surface)
                addView(col)
            }
        } else railView = null
        val area = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // the area's name: in the middle of the screen, whether the column is open or not
        if ((rail && !railWide) || dual) {
            val title = text("", 20f, pal.onSurface, bold = true).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(d(20), d(10), d(20), d(2)) }
            railTitle = title
            root.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        } else railTitle = null
        area.addView(settings, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        if (rail) {
            val stack = android.widget.FrameLayout(this)
            stack.addView(area, android.widget.FrameLayout.LayoutParams(android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.widget.FrameLayout.LayoutParams.MATCH_PARENT).apply { leftMargin = d(if (railWide) RAIL_WIDE else RAIL_NARROW); rightMargin = d(16) })
            stack.addView(railView, android.widget.FrameLayout.LayoutParams(d(if (railWide) RAIL_WIDE else RAIL_NARROW), android.widget.FrameLayout.LayoutParams.MATCH_PARENT))
            body.addView(stack, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
            railOpen(false)
        } else body.addView(area, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT).apply { marginStart = d(4); marginEnd = d(4) })
        if (!dual) { closeHelpScreen(); helpTitle = null; helpBody = null }
        if (!dual) {
            // no lower screen: the notes stay on their pages
            boxNotes.forEach { (box, l) -> l.forEach { (box as LinearLayout).addView(text(it, 13f, pal.onSurfaceVariant).apply { setPadding(0, d(8), 0, d(6)) }) } }
        }
        root.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        if (!dual) root.addView(hintBar())
        styleTiles()
        showHelp(t(pageById(page).de, pageById(page).en), t("Wähle eine Einstellung – hier steht, was sie bewirkt.", "Pick a setting – this explains what it does."))
        return root
    }

    private fun keyChip(s: String): View = Glyphs.chip(this, prefs, pal, if (s == "L1") KeyEvent.KEYCODE_BUTTON_L1 else KeyEvent.KEYCODE_BUTTON_R1, 20)


    /** The area tiles shown (left column or lower screen) – restyled on a page change, not rebuilt. */
    private var railView: ScrollView? = null
    private var railWide = false

    /** Names in the left column: always on a wide screen, never on a 4:3 one (the title names the area there). */
    private fun railOpen(@Suppress("UNUSED_PARAMETER") on: Boolean) {
        if (railView == null) return
        areaTiles.filter { it.list }.forEach { it.label?.visibility = if (railWide) View.VISIBLE else View.GONE }
    }

    private class AreaTile(val id: String, val box: View, val icon: IconView, val label: TextView?, val list: Boolean = false)

    /** One area as a list entry (one screen, like Cocoon): icon and name; a tap opens it. */
    private fun areaRow(pg: Page): View {
        val icon = IconView(this, pg.icon, 22)
        val label = text(t(pg.de, pg.en), 15f, pal.onSurfaceVariant, bold = true).apply { setPadding(d(12), 0, 0, 0); maxLines = 2 }
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(16), d(9), d(12), d(9))
            isFocusable = false
            addView(icon)
            addView(label)
            setOnClickListener { showPage(pg.id); railOpen(true) }
        }
        areaTiles += AreaTile(pg.id, row, icon, label, list = true)
        return row
    }
    private val areaTiles = mutableListOf<AreaTile>()
    private var railTitle: TextView? = null

    /** One area as a tile: icon (and name); a tap opens the area. Not focusable – L1/R1 switch areas. */
    private fun areaTile(pg: Page, iconDp: Int, withLabel: Boolean): View {
        val icon = IconView(this, pg.icon, iconDp)
        val box = android.widget.FrameLayout(this).apply {
            isFocusable = false
            addView(icon, android.widget.FrameLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            setOnClickListener { showPage(pg.id) }
        }
        if (!withLabel) { areaTiles += AreaTile(pg.id, box, icon, null); return box }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setOnClickListener { showPage(pg.id) }
        }
        col.addView(box, LinearLayout.LayoutParams(d(iconDp * 2), d(iconDp * 2)))
        val label = text(t(pg.de, pg.en), 11f, pal.onSurfaceVariant, bold = true).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, d(6), 0, 0)
            maxLines = 2
        }
        col.addView(label)
        areaTiles += AreaTile(pg.id, box, icon, label)
        return col
    }

    private fun styleTiles() {
        val main = mainOf(page)
        areaTiles.forEach { tl ->
            val on = tl.id == main
            tl.box.background = if (tl.list) (if (on) Look.shape(this, pixel, pal.primaryContainer, d(14).toFloat()) else null)
                else Look.shape(this, pixel, if (on) pal.primaryContainer else pal.surfaceHigh, d(16).toFloat(), if (on) d(3) else 0, pal.primary)
            tl.icon.setColor(if (on) pal.primary else pal.onSurfaceVariant)
            tl.label?.setTextColor(if (on) (if (tl.list) pal.onPrimaryContainer else pal.onSurface) else pal.onSurfaceVariant)
        }
        val cur = pageById(page)
        railTitle?.text = (if (cur.parent != null) t(pageById(main).de, pageById(main).en) + "  ›  " else "") + t(cur.de, cur.en)
    }

    /** The help on the lower screen (Duo, Thor): a presentation window there. */
    private fun openHelpScreen(d2: android.view.Display): Boolean = runCatching {
        // keep the window on a tab change: closing and reopening it lets the launcher flash through
        val old = helpScreen
        val p = if (old != null && old.isShowing && old.display.displayId == d2.displayId) old
            else { closeHelpScreen(); android.app.Presentation(this, d2).apply { window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface)) } }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.surface)
            setPadding(d(20), d(16), d(20), d(4))
        }
        // the areas as tiles: tap one to open it (L1/R1 on the controller)
        areaTiles.removeAll { it.label != null }
        val tiles = LinearLayout(this).apply { gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; setPadding(0, 0, 0, d(8)) }
        tiles.addView(keyChip("L1"), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(20); marginEnd = d(6) })
        pages.forEach { tiles.addView(areaTile(it, 24, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        tiles.addView(keyChip("R1"), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = d(20); marginStart = d(6) })
        box.addView(tiles, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        // where you are (only on a sub-page)
        val header = text("", 13f, pal.primary, bold = true).apply { setPadding(d(4), 0, 0, d(8)) }
        box.addView(header)
        // the explanation of the selected row (with its group's tip), scrolling if long
        val panel = helpPanel(true)
        box.addView(ScrollView(this).apply { isFocusable = false; addView(panel) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        lowerHeader = header
        updateLower()
        styleTiles()
        box.addView(hintBar())
        p.setContentView(box)
        p.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        if (!p.isShowing) p.show()
        helpScreen = p
        true
    }.getOrDefault(false)

    private var tabHolder: android.widget.FrameLayout? = null
    private var lowerHeader: TextView? = null

    /** The tab bar again (small) – the pages themselves stay. */
    private fun updateTabs() {
        styleTiles()
        val h = tabHolder ?: return
        h.removeAllViews()
        h.addView(tabBar())
    }

    /** The lower screen's header and notes for the shown page – the window itself stays. */
    private fun updateLower() {
        val cur = pageById(page)
        val main = mainOf(page)
        lowerHeader?.text = if (cur.parent != null) t(pageById(main).de, pageById(main).en) + "  ›  " + t(cur.de, cur.en) else ""
        lowerHeader?.visibility = if (cur.parent != null) View.VISIBLE else View.GONE
    }

    private fun closeHelpScreen() {
        runCatching { helpScreen?.dismiss() }
        helpScreen = null
    }

    /** No Android status bar inside Hugminn's settings (a swipe from the top brings it back for a moment). */
    private fun hideStatusBar() {
        if (android.os.Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(android.view.WindowInsets.Type.statusBars())
        } else @Suppress("DEPRECATION") window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar()
    }

    override fun onPause() {
        super.onPause()
        closeHelpScreen()
    }

    private fun notRunning() = Toast.makeText(this, tr("Bitte zuerst Hugminn aktivieren"), Toast.LENGTH_SHORT).show()

    private fun enable(rootOk: Boolean) {
        if (!rootOk) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, tr("„Hugminn“ in der Liste einschalten"), Toast.LENGTH_LONG).show()
            return
        }
        thread {
            val ok = Device.enableService(this)
            Device.grantExtras(this)
            Device.ensureWhitelist(this)
            runOnUiThread {
                if (ok) {
                    window.decorView.postDelayed({ refresh() }, 600)
                } else {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    Toast.makeText(this, tr("„Hugminn“ in der Liste einschalten"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** A GitHub report for an emulator Hugminn can't read yet, with what [EmuConfig.scan] found. */
    private fun reportEmulator(pkg: String) {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        val emuVersion = runCatching { packageManager.getPackageInfo(pkg, 0).versionName }.getOrNull() ?: "?"
        val body = buildString {
            appendLine(t("**Emulator, dessen Tastenkürzel Hugminn lesen soll**", "**Emulator whose shortcuts Hugminn should read**"))
            appendLine("- ${Apps.label(this@MainActivity, pkg)} · `$pkg` · $emuVersion")
            appendLine("- Hugminn $version · ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}")
            appendLine()
            appendLine(t("<!-- Welche Kürzel hast du im Emulator eingestellt? -->", "<!-- Which shortcuts did you set in the emulator? -->"))
            appendLine()
            appendLine(t("**Gefundene Einstellungen**", "**Settings found**"))
            appendLine("```")
            appendLine(EmuConfig.diag.take(5000))
            appendLine("```")
        }
        val uri = android.net.Uri.parse("https://github.com/Ninte86hl/Hugminn/issues/new").buildUpon()
            .appendQueryParameter("title", t("Emulator-Kürzel: ", "Emulator shortcuts: ") + Apps.label(this, pkg))
            .appendQueryParameter("body", body.take(6500))
            .build()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            Toast.makeText(this, tr("Kein Browser gefunden"), Toast.LENGTH_LONG).show()
        }
    }

    private fun reportBug() {
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        val error = Crash.last(this)
        val body = buildString {
            appendLine(t("**Was ist passiert?**", "**What happened?**"))
            appendLine()
            appendLine(t("<!-- Kurz beschreiben: was hast du gemacht, was ist passiert, was hättest du erwartet? -->",
                "<!-- Briefly: what did you do, what happened, what did you expect? -->"))
            appendLine()
            appendLine(t("**Gerät**", "**Device**"))
            appendLine("- Hugminn $version")
            appendLine("- ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}")
            appendLine("- Style: ${prefs.uiStyle.name.lowercase()} · Root service: ${if (Root.available()) "yes" else "no"} · Language: ${prefs.language.name.lowercase()}")
            if (error != null) {
                appendLine()
                appendLine(t("**Letzter Fehler**", "**Last error**"))
                appendLine("```")
                appendLine(error.lines().take(18).joinToString("\n"))
                appendLine("```")
            }
        }
        val uri = android.net.Uri.parse("https://github.com/Ninte86hl/Hugminn/issues/new").buildUpon()
            .appendQueryParameter("title", tr("Fehler: "))
            .appendQueryParameter("body", body.take(6000))
            .build()
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            Toast.makeText(this, tr("Kein Browser gefunden"), Toast.LENGTH_LONG).show()
        }
    }


    @Deprecated("Deprecated in Java")
    /** Lets the user pick a picture for the background (copied in, see [Backdrop.importImage]). */
    /** The companion's symbols: on/off and order (▲ ▼), the settings always on. */
    private fun editSymbols(done: () -> Unit) {
        val on = prefs.companionSymbols.split(',').map { it.trim() }.filter { it in CompanionIcons.keys }.distinct().toMutableList()
        val all = (on + CompanionIcons.keys.filter { it !in on }).toMutableList()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(20), d(8), d(12), d(8)) }
        fun render() {
            list.removeAllViews()
            all.forEachIndexed { i, k ->
                list.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(android.widget.CheckBox(this@MainActivity).apply {
                        isChecked = k in on || k == "set"; isEnabled = k != "set"
                        setOnCheckedChangeListener { _, c -> if (c) on += k else on -= k }
                    })
                    addView(text(CompanionIcons.keyName(this@MainActivity, k), 15f, pal.onSurface), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(Button(this@MainActivity).apply { text = "▲"; isEnabled = i > 0; setOnClickListener { all.add(i - 1, all.removeAt(i)); render() } }, LinearLayout.LayoutParams(d(48), d(44)))
                    addView(Button(this@MainActivity).apply { text = "▼"; isEnabled = i < all.size - 1; setOnClickListener { all.add(i + 1, all.removeAt(i)); render() } }, LinearLayout.LayoutParams(d(48), d(44)))
                })
            }
        }
        render()
        android.app.AlertDialog.Builder(this).setTitle(t("Symbole im Begleiter", "Companion symbols")).setView(list)
            .setPositiveButton("OK") { _, _ -> prefs.companionSymbols = all.filter { it in on || it == "set" }.joinToString(","); afterChange.forEach { it() }; done() }
            .setNeutralButton(t("Zurücksetzen", "Reset")) { _, _ -> prefs.companionSymbols = CompanionIcons.keys.joinToString(","); afterChange.forEach { it() }; done() }
            .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
    }

    private fun pickBackdrop() {
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_BACKDROP)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_BACKDROP && resultCode != RESULT_OK && !Backdrop.imageFile(this).exists()) {
            // nothing picked and no picture yet: back to the style's own background
            prefs.backdrop = BackdropSource.STYLE
            refresh()
            return
        }
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_ROMS) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                .recoverCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.romTree = uri.toString()
            Toast.makeText(this, t("ROM-Ordner freigegeben", "ROM folder granted"), Toast.LENGTH_SHORT).show()
            refresh()
            return
        }
        if (requestCode == REQ_COCOON) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.cocoonTree = uri.toString()
            // another folder: look for every game's pictures again
            runCatching { java.io.File(cacheDir, "art").deleteRecursively() }
            Toast.makeText(this, t("Zugriff auf den Medien-Ordner erteilt", "Access to the media folder granted"), Toast.LENGTH_SHORT).show()
            refresh()
            return
        }
        if (requestCode == REQ_BACKDROP) {
            Thread {
                val ok = Backdrop.importImage(this, uri)
                runOnUiThread {
                    if (ok) prefs.backdrop = BackdropSource.IMAGE
                    Toast.makeText(this, if (ok) t("Bild übernommen", "Picture set") else t("Bild konnte nicht geladen werden", "Couldn't load the picture"), Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }.start()
            return
        }
        when (requestCode) {
            REQ_EXPORT -> Toast.makeText(this,
                if (Backup.export(this, uri)) t("Einstellungen gesichert", "Settings saved") else t("Sichern fehlgeschlagen", "Saving failed"),
                Toast.LENGTH_LONG).show()
            REQ_IMPORT -> {
                val n = Backup.import(this, uri)
                if (n < 0) Toast.makeText(this, t("Keine Hugminn-Sicherung", "Not a Hugminn backup"), Toast.LENGTH_LONG).show()
                else {
                    prefs = Prefs(this)
                    Lang.init(this)
                    HugminnService.instance?.let { svc -> runCatching { svc.overlay.refresh() } }
                    Toast.makeText(this, t("$n Einstellungen wiederhergestellt", "$n settings restored"), Toast.LENGTH_LONG).show()
                    build()
                }
            }
        }
    }

    companion object {
        internal const val REQ_EXPORT = 41
        internal const val REQ_IMPORT = 42
        internal const val REQ_BACKDROP = 43
        internal const val REQ_COCOON = 44
        internal const val REQ_ROMS = 45
        const val EXTRA_PICK_BACKDROP = "pickBackdrop"
        private const val RAIL_NARROW = 76
        private const val RAIL_WIDE = 250
    }

}
