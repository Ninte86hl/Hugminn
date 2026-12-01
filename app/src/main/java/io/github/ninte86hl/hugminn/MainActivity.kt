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

    override fun onResume() {
        super.onResume()
        // first start: the introduction
        if (!prefs.setupDone) {
            prefs.setupDone = true
            startActivity(Intent(this, SetupActivity::class.java))
        }
        build()
        // opened from the Control Center's "Background & tiles" menu: straight to the picture picker
        if (intent?.getBooleanExtra(EXTRA_PICK_BACKDROP, false) == true) {
            intent.removeExtra(EXTRA_PICK_BACKDROP)
            page = "look"
            build()
            pickBackdrop()
        }
        // Android switches the service off after a crash: bring it back automatically (root only).
        if (HugminnService.instance == null && Root.available() && Device.whitelisted(this)) {
            thread {
                if (Device.restartService(this)) runOnUiThread {
                    Toast.makeText(this, tr("Hugminn wurde neu gestartet"), Toast.LENGTH_SHORT).show()
                    build()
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

    /** The settings tab shown (L1/R1 or touch on the tab bar). */
    private var page: String = "status"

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
        val i = pages.indexOfFirst { it.id == page }.coerceAtLeast(0)
        page = pages[(i + dir + pages.size) % pages.size].id
        build()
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

    private var builtPage: String? = "-"

    private class Page(val id: String, val icon: IconView.Kind, val de: String, val en: String, val subDe: String, val subEn: String)

    private val pages = listOf(
        Page("status", IconView.Kind.GEAR, "Status", "Status", "", ""),
        Page("home", IconView.Kind.GAMEPAD, "Tasten", "Buttons", "", ""),
        Page("controller", IconView.Kind.GAMEPAD, "Controller", "Controller", "", ""),
        Page("cc", IconView.Kind.SCREEN, "Control Center", "Control Center", "", ""),
        Page("switcher", IconView.Kind.REFRESH, "Game Switcher", "Game Switcher", "", ""),
        Page("look", IconView.Kind.PALETTE, "Darstellung", "Appearance", "", ""),
        Page("emus", IconView.Kind.FAN, "Emulatoren", "Emulators", "", ""),
        Page("external", IconView.Kind.SCREEN, "Externer Bildschirm", "External display", "", ""),
        Page("system", IconView.Kind.LOCK, "System", "System", "", ""),
    )

    /** Which page a section belongs to (by its title). */
    private fun pageOf(title: String): String = when (title) {
        "Status" -> "status"
        tr("Home-Taste") -> "home"
        t("Zusatztasten", "Extra buttons"), tr("Tastensymbole"), t("Externer Controller", "External controller") -> "controller"
        tr("Ausprobieren") -> "status"
        t("Tastenkürzel", "Emulator shortcuts"), t("Profile pro App", "Profiles per app"), "Cocoon" -> "emus"
        tr("Darstellung"), t("Hintergrund & Kacheln", "Background & tiles") -> "look"
        "Game Switcher" -> "switcher"
        "Control Center" -> "cc"
        t("Externer Bildschirm", "External display") -> "external"
        else -> "system"
    }

    private fun section(title: String): LinearLayout {
        val cat = pageOf(title)
        val shown = cat == page
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(this@MainActivity, pixel, pal.surfaceHigh, d(20).toFloat())
            setPadding(d(16), d(8), d(16), d(8))
        }
        // sections of other pages are built but never shown
        if (!shown) return box
        content.addView(text(title, 14f, pal.primary, bold = true).apply { setPadding(d(4), d(18), 0, d(6)) })
        content.addView(box)
        return box
    }

    /** Two built-in screens (Duo, Thor): help, notes and button hints go to the lower one. */
    private var dualHelp = false

    /** Notes of the shown page, on the lower screen instead of between the settings. */
    private val pageNotes = ArrayList<String>()

    /** A short note in a section; with two screens it moves to the lower one. */
    private fun note(parent: LinearLayout, s: String) {
        if (dualHelp) { if (parent.parent != null) pageNotes += s; return }
        parent.addView(text(s, 13f, pal.onSurfaceVariant).apply { setPadding(0, d(8), 0, d(6)) })
    }

    /** Tabs whose "Erweitert" part is open. */
    private val expanded = HashSet<String>()

    /**
     * "Erweitert" at the end of a tab: settings needed less often, folded away until A opens them. Rows
     * added to the returned box stay hidden while it is closed. Call it after the tab's main sections.
     */
    private fun advanced(tab: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(this@MainActivity, pixel, pal.surfaceHigh, d(20).toFloat())
            setPadding(d(16), d(8), d(16), d(8))
        }
        if (page != tab) return box
        val open = tab in expanded
        val b = button((if (open) "▾  " else "▸  ") + t("Erweitert", "Advanced")) {
            if (tab in expanded) expanded -= tab else expanded += tab
            build()
        }
        helpOf[b] = t("Erweitert", "Advanced") to t("Seltener gebrauchte Einstellungen. A klappt sie auf oder zu.", "Settings needed less often. A opens or closes them.")
        content.addView(LinearLayout(this).apply { setPadding(0, d(18), 0, d(6)); addView(b) })
        if (open) content.addView(box)
        return box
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


    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun button(label: String, click: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(pal.onPrimaryContainer)
        background = Look.shape(this@MainActivity, pixel, pal.primaryContainer, d(20).toFloat())
        typeface = Look.font(this@MainActivity, pixel, true)
        setPadding(d(16), 0, d(16), 0)
        stateListAnimator = null
        setOnClickListener { click() }
        setOnFocusChangeListener { v, f ->
            v.foreground = if (f) Look.shape(this@MainActivity, pixel, 0, d(20).toFloat(), d(3), pal.primary) else null
            if (f) (helpOf[v] ?: (label to null)).let { (l, sub) -> showHelp(l, sub) }
        }
        buttons += this
    }

    /**
     * One settings row: label on the left, a button showing the value on the right (A or ▶ next value,
     * ◀ the previous one). The explanation [sub] shows in the help panel while the row is selected.
     */
    private fun row(parent: LinearLayout, label: String, sub: String?, value: () -> String, click: () -> Unit) {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(6))
        }
        val col = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        col.addView(text(label, 16f, pal.onSurface))
        // ⓘ: there is an explanation – tap it (or Y on the selected row)
        if (sub != null) col.addView(text("ⓘ", 17f, pal.primary, bold = true).apply {
            setPadding(d(10), d(2), d(10), d(2))
            setOnClickListener { showInfo(label, sub) }
        })
        r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // Changes apply in place: no rebuild, focus and scroll position stay where they are.
        var self: Button? = null
        self = button(value()) {
            click()
            self?.text = value()
            afterChange.forEach { it() }
            showHelp(label, sub)
        }
        self.text = value()
        valueButtons += self
        helpOf[self] = label to sub
        r.setOnClickListener { self.requestFocus(); showHelp(label, sub) }
        r.addView(self)
        parent.addView(r)
        afterChange += { self?.text = value() }
    }

    /** Label and explanation of each focusable button (rows; plain buttons get their own label). */
    private val helpOf = HashMap<Button, Pair<String, String?>>()

    /** Next value – or the previous one while ◀ is pressed. */
    private fun <T> cycle(list: List<T>, cur: T): T = list[(list.indexOf(cur) + if (reverse) -1 else 1).mod(list.size)]

    private val pixel get() = prefs.uiStyle == UiStyle.PIXEL

    private fun build() {
        // Structural changes rebuild the page; keep the scroll position and the focused button.
        // a new page starts at the top; back on the overview the page's row gets the focus again
        val pageChanged = page != builtPage
        builtPage = page
        val oldScroll = if (pageChanged) 0 else scroll?.scrollY ?: 0
        val oldFocus = if (pageChanged) -1 else buttons.indexOfFirst { it.isFocused }
        afterChange.clear()
        valueButtons.clear()
        helpOf.clear()
        pageNotes.clear()
        dualHelp = Displays.second(this) != null
        pal = Palette(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        window.statusBarColor = pal.surface
        window.navigationBarColor = pal.surface
        buttons.clear()
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(20), d(4), d(20), d(20))
        }

        // Header with the logo: only on the status tab
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(this).apply { setImageResource(R.mipmap.ic_launcher) }, LinearLayout.LayoutParams(d(56), d(56)))
        val hc = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(14), 0, 0, 0)
        }
        hc.addView(text("Hugminn", 26f, pal.onSurface, bold = true))
        hc.addView(text(tr("Huginn denkt mit (Control Center) · Muninn erinnert sich (Game Switcher)"), 13f, pal.onSurfaceVariant))
        head.addView(hc)
        if (page == "status") content.addView(head)

        // Status
        val running = HugminnService.instance != null
        val rootOk = Root.available()
        val st = section("Status")
        st.addView(text(if (running) tr("✓ Hugminn ist aktiv") else tr("✕ Hugminn ist noch nicht aktiv"), 16f, pal.onSurface, bold = true).apply {
            setPadding(0, d(6), 0, d(2))
        })
        st.addView(text(
            if (rootOk) tr("Root-Dienst des Handhelds gefunden: Schalter für Leistung, Lüfter, LEDs usw. funktionieren.")
            else tr("Kein Root-Dienst gefunden: Game Switcher und Graphen gehen, Geräteschalter öffnen die Android-Einstellungen."),
            12f, pal.onSurfaceVariant,
        ))
        if (Device.hasWhitelist(this)) {
            val wl = Device.whitelisted(this)
            st.addView(text(
                if (wl) tr("✓ Auf der Hintergrund-Whitelist: Das System beendet Hugminn nicht.")
                else tr("✕ Nicht auf der Hintergrund-Whitelist: Das System kann Hugminn im Hintergrund beenden."),
                13f, pal.onSurface,
            ).apply { setPadding(0, d(8), 0, 0) })
            if (!wl && rootOk) {
                val b = LinearLayout(this).apply { setPadding(0, d(8), 0, d(4)) }
                b.addView(button(tr("Zur Whitelist hinzufügen")) {
                    thread {
                        Device.ensureWhitelist(this)
                        runOnUiThread { build() }
                    }
                })
                st.addView(b)
            }
        }
        // without root the firmware list can't be changed: Android's own "run in the background" exemption helps
        if (!rootOk && !Device.batteryFree(this)) {
            st.addView(text(t("✕ Android darf Hugminn im Hintergrund beenden (Akku-Optimierung). Dann reagiert die Home-Taste zeitweise nicht.",
                "✕ Android may end Hugminn in the background (battery optimisation). The Home button then stops working at times."), 13f, pal.onSurface).apply { setPadding(0, d(8), 0, 0) })
            val b = LinearLayout(this).apply { setPadding(0, d(8), 0, d(4)) }
            b.addView(button(t("Im Hintergrund erlauben", "Allow in the background")) {
                runCatching { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName"))) }
                    .onFailure { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName"))) }
            })
            st.addView(b)
        }
        Crash.last(this)?.let { crash ->
            st.addView(text(t("Letzter Fehler:", "Last error:"), 13f, pal.onSurface, bold = true).apply { setPadding(0, d(10), 0, d(2)) })
            st.addView(text(crash.lines().take(6).joinToString("\n"), 11f, pal.onSurfaceVariant).apply {
                maxLines = 6
                typeface = android.graphics.Typeface.MONOSPACE
            })
            val cb = LinearLayout(this).apply { setPadding(0, d(6), 0, d(4)) }
            cb.addView(button(tr("Fehler löschen")) { Crash.clear(this); build() })
            st.addView(cb)
        }
        if (!running) {
            val b = LinearLayout(this).apply { setPadding(0, d(8), 0, d(4)) }
            b.addView(button(tr("Aktivieren")) { enable(rootOk) })
            st.addView(b)
        }


        // Gestures
        val g = section(tr("Home-Taste"))
        // "switcher + Control Center" only where there are two screens
        // Retroid's own control center: on the Duo (Hugminn presses its quick-settings tile, needs root)
        // (Retroid's control center can't be opened from outside: Retroid's system reacts to the real Home presses only)
        val actions = Action.values().filter { (it != Action.BOTH || Displays.second(this) != null) && it != Action.RETROID && (it != Action.BOTTOM_SCREEN || Device.isDual) }
        if (Device.noSticks) note(g, t("Pocket Classic: Die Taste unter dem Bildschirm ist hier die Home-Taste. Zurück geht über die B-Taste oder per Touch. Den Doppelklick erkennt die Firmware selbst.",
            "Pocket Classic: the button below the screen is the Home button here. Back is on the B button or touch. The firmware detects the double click itself."))
        row(g, tr("Einmal drücken"), t("Was ein kurzer Druck auf die Home-Taste tut. Empfohlen: Startbildschirm – so verhält sich die Taste wie gewohnt.",
            "What a short press of the Home button does. Recommended: Home screen – the button then works as usual."), { prefs.single.label }) { prefs.single = cycle(actions, prefs.single) }
        if (Device.isDuo) note(g, t("Pocket Duo: Retroids eigenes Kontrollcenter kannst du bei „Zweimal drücken“ wählen (dafür muss Retroids Game Assistant an sein). Seine Funktionen gibt es auch als Kacheln im Control Center (Bildschirm-Fokus, unterer Bildschirm, Helligkeit und Lautstärke unten …).",
            "Pocket Duo: Retroid's own control center can be chosen for “Press twice” (Retroid's Game Assistant must be on for it). Its functions are also tiles in the Control Center (screen focus, lower screen, brightness and volume below …)."))
        // Duo: the double press can also stay Retroid's (its own control center)
        val doubleActions = if (Device.isDuo) actions + Action.RETROID else actions
        row(g, tr("Zweimal drücken"), t("Was ein schneller Doppeldruck tut, z. B. Game Switcher oder Control Center. „Nichts“ macht den einfachen Druck ohne Wartezeit.",
            "What a quick double press does, e.g. game switcher or Control Center. “Nothing” makes the single press react without waiting."), { prefs.double.label }) { prefs.double = cycle(doubleActions, prefs.double) }
        if (Displays.second(this) != null) row(g, t("Startbildschirm bei zwei Bildschirmen", "Home with two screens"),
            t("Wohin „Startbildschirm“ führt, wenn oben und unten Apps laufen", "Where “Home” goes when apps run on both screens"),
            { if (prefs.homeOnTop) t("Immer oben", "Always top") else t("Bildschirm mit Fokus", "Screen with focus") }) { prefs.homeOnTop = !prefs.homeOnTop }
        row(g, tr("Lange drücken"), t("Was passiert, wenn du die Home-Taste gedrückt hältst, z. B. Control Center oder unterer Bildschirm an/aus.",
            "What holding the Home button does, e.g. Control Center or lower screen on/off."), { prefs.long.label }) { prefs.long = cycle(actions, prefs.long) }
        // reaction time: both times together (the single values under "Erweitert")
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

        val ga = advanced("home")
        if (!Device.noSticks) row(ga, tr("Zeit für Doppeldruck"), tr("Kürzer = einfacher Druck reagiert schneller"), { "${prefs.doubleMs} ms" }) {
            prefs.doubleMs = cycle(listOf(220, 260, 300, 350, 400, 450, 500), prefs.doubleMs)
        }
        row(ga, tr("Zeit für langen Druck"), t("Wie lange du halten musst, bis es als langer Druck zählt. Kürzer reagiert schneller, länger verhindert versehentliches Auslösen.",
            "How long you hold until it counts as a long press. Shorter reacts faster, longer avoids triggering it by accident."), { "${prefs.longMs} ms" }) {
            prefs.longMs = cycle(listOf(350, 450, 600, 800), prefs.longMs)
        }
        if (Device.noSticks) row(ga, t("Doppelklick testen", "Test the double click"),
            t("Zeigt, was die Taste beim Doppelklick wirklich sendet, und schickt es als Bericht", "Shows what the button really sends on a double click, and sends it as a report"),
            { t("Starten", "Start") }) { startActivity(Intent(this, DeviceTestActivity::class.java).putExtra("double", true)) }
        // RetroArch: Home quits the game cleanly, so the launcher starts the next one without waiting
        val ra = RetroArch.installed(this)
        if (ra != null && Root.available()) row(ga, t("RetroArch: Home beendet das Spiel", "RetroArch: Home quits the game"),
            t("Sauber, mit Speichern – das nächste Spiel aus dem Launcher startet dann ohne Wartezeit. Fortsetzen über RetroArchs „Auto Save/Load State“",
                "Cleanly, with saving – the next game from the launcher then starts without waiting. Resume through RetroArch's “Auto Save/Load State”"),
            { if (prefs.raQuitOnHome) tr("An") else tr("Aus") }) {
            prefs.raQuitOnHome = !prefs.raQuitOnHome
            if (prefs.raQuitOnHome) Thread {
                val st = RetroArch.status(ra)
                val msg = if (st.netCmd) null else RetroArch.enableNetCmd(ra)
                val warn = if (!st.autoSave || !st.autoLoad) t(" Tipp: In RetroArch „Auto Save State“ und „Auto Load State“ einschalten, dann geht es beim nächsten Start dort weiter.",
                    " Tip: switch on “Auto Save State” and “Auto Load State” in RetroArch to continue where you left off.") else ""
                if (msg != null || warn.isNotEmpty()) runOnUiThread { android.widget.Toast.makeText(this, (msg ?: t("Bereit.", "Ready.")) + warn, android.widget.Toast.LENGTH_LONG).show() }
            }.start()
        }

        // extra buttons: back paddles (Odin 2, Pocket 6) or M1/M2 (Nova) – both arrive as C and Z
        val nova = android.os.Build.MODEL.contains("Nova", true)
        val ex = section(t("Zusatztasten", "Extra buttons"))
        note(ex, t("Rückseitentasten, M1/M2 bzw. C/Z (Pocket Classic mit sechs Tasten). Eine belegte Taste erreicht das Spiel nicht mehr – frei gelassen funktioniert sie im Spiel wie bisher.",
            "Back paddles, M1/M2 or C/Z (six-button Pocket Classic). A button with an action no longer reaches the game – left free it works in games as before."))
        for ((code, name) in listOf(KeyEvent.KEYCODE_BUTTON_C to (if (nova) "M1" else if (Device.noSticks) "C" else t("Paddel links", "Left paddle")),
                KeyEvent.KEYCODE_BUTTON_Z to (if (nova) "M2" else if (Device.noSticks) "Z" else t("Paddel rechts", "Right paddle"))))
            for (long in listOf(false, true))
                row(ex, "$name · " + (if (long) tr("Lange drücken") else tr("Einmal drücken")),
                    t("Jede Aktion der Home-Taste ist möglich. Belegt erreicht die Taste das Spiel nicht mehr, „Nichts“ lässt sie dem Spiel.",
                        "Any Home button action is possible. With an action the button no longer reaches the game, “Nothing” leaves it to the game."),
                    { prefs.extraKey(code, long).label }) { prefs.setExtraKey(code, long, cycle(actions, prefs.extraKey(code, long))) }

        val padSec = section(t("Externer Controller", "External controller"))
        row(padSec, t("Home-Taste am Controller", "Home button on a controller"),
            t("Die Home-/Guide-Taste eines Bluetooth- oder USB-Controllers (z. B. 8BitDo) wirkt wie die Home-Taste des Geräts",
                "The Home/Guide button of a Bluetooth or USB controller (e.g. 8BitDo) works like the handheld's Home button"),
            { if (prefs.padHome) tr("An") else tr("Aus") }) { prefs.padHome = !prefs.padHome }

        // starting the overlays without a button: home screen shortcuts and extra app icons for frontends
        val sc = section(t("Verknüpfungen", "Shortcuts"))
        for (sw in listOf(false, true)) row(sc,
            if (sw) t("Spielwechsler auf den Startbildschirm", "Game switcher on the home screen") else t("Control Center auf den Startbildschirm", "Control Center on the home screen"),
            t("Öffnet es per Tippen, ohne Taste", "Opens it with a tap, no button needed"), { t("Hinzufügen", "Add") }) {
            if (!OpenFromOutside.pin(this, sw)) android.widget.Toast.makeText(this,
                t("Dein Launcher unterstützt das nicht – nutze „Als eigene Apps anzeigen“", "Your launcher doesn't support this – use “Show as separate apps”"), android.widget.Toast.LENGTH_LONG).show()
        }
        row(sc, t("Als eigene Apps anzeigen", "Show as separate apps"),
            t("„Hugminn Control Center“ und „Hugminn Spielwechsler“ erscheinen in der App-Liste, z. B. für Cocoon oder ES-DE",
                "“Hugminn Control Center” and “Hugminn Game switcher” appear in the app list, e.g. for Cocoon or ES-DE"),
            { if (OpenFromOutside.appIcons(this)) tr("An") else tr("Aus") }) { OpenFromOutside.setAppIcons(this, !OpenFromOutside.appIcons(this)) }

        // emulator shortcuts for the switcher's help card (Y → Shortcuts)
        val emus = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct().filter { Apps.typeOf(it) != AppType.APP }
            .sortedBy { Apps.label(this, it).lowercase() }
        val hk = section(t("Tastenkürzel", "Emulator shortcuts"))
        note(hk, t("Hugminn zeigt diese Belegung im Spielwechsler (Y → Tastenkürzel). Am Emulator selbst ändert Hugminn nichts – stelle sie dort genauso ein oder passe sie hier an.",
            "Hugminn shows these shortcuts in the game switcher (Y → Shortcuts). It doesn't change the emulator – set it up the same way there, or adjust it here."))
        if (emus.isEmpty()) hk.addView(text(t("Keine Emulatoren gefunden", "No emulators found"), 14f, pal.onSurfaceVariant))
        else {
            hotkeyEmus = emus
            val cur = hotkeyEmu?.takeIf { it in emus } ?: emus.first()
            hotkeyEmu = cur
            row(hk, t("Emulator", "Emulator"), t("◀ ▶ wechselt den Emulator", "◀ ▶ switches the emulator"), { "◀  " + Apps.label(this, hotkeyEmu ?: cur) + "  ▶" }) { switchEmu(1) }
            row(hk, t("Belegung", "Layout"), t("Gängig: Select als Hotkey, wie bei EmuDeck, ROCKNIX oder Batocera", "Common: Select as hotkey, as on EmuDeck, ROCKNIX or Batocera"),
                { Hotkeys.mode(this, hotkeyEmu ?: cur).label }) { val e = hotkeyEmu ?: cur; Hotkeys.setMode(this, e, cycle(Hotkeys.Mode.values().toList(), Hotkeys.mode(this, e))) }
            for (act in Hotkeys.Act.values()) row(hk, act.label, t("Antippen und die Tasten drücken", "Tap, then press the buttons"), { Hotkeys.text(Hotkeys.comboOf(this, hotkeyEmu ?: cur, act)) }) {
                recordKeys(hotkeyEmu ?: cur, act)
            }
        }

        val look = section(tr("Darstellung"))
        row(look, t("Sprache", "Language"), t("Sprache von Hugminn. Automatisch folgt der Sprache des Geräts.", "Hugminn's language. Automatic follows the device language."), { prefs.language.label }) {
            prefs.language = cycle(Language.values().toList(), prefs.language)
            Lang.init(this)
            HugminnService.instance?.overlay?.refresh()
            content.post { build() }
        }
        row(look, tr("Stil"), tr("Gilt überall: Control Center, Game Switcher, Overlay und diese Einstellungen"), { prefs.uiStyle.label }) {
            prefs.uiStyle = cycle(UiStyle.values().toList(), prefs.uiStyle)
            Backdrop.prepareGlass(this) { build() }
            content.post { build() }
        }
        if (Root.available()) row(look, t("Navigationsleiste ausblenden", "Hide the navigation bar"),
            t("Die Leiste bzw. der Gestenstrich unten verschwindet überall. Vom unteren Rand wischen holt sie kurz zurück",
                "The bar or gesture line at the bottom disappears everywhere. Swipe up from the bottom edge to bring it back for a moment"),
            { if (prefs.hideNav) tr("An") else tr("Aus") }) { NavBar.set(this, !prefs.hideNav) }
        if (!(prefs.uiStyle == UiStyle.DOTS)) row(look, tr("Kachelfarbe"), tr("Farbe aktiver Kacheln im Control Center"), { TILE_COLORS[prefs.tileColor] ?: "" }) {
            prefs.tileColor = cycle(TILE_COLORS.keys.toList(), prefs.tileColor)
        }
        row(look, tr("Farbschema"), tr("OLED-Schwarz: echtes Schwarz als Hintergrund, spart auf OLED-Bildschirmen Strom"), { prefs.theme.label }) {
            prefs.theme = cycle(Theme.values().toList(), prefs.theme)
            content.post { build() } // all colours change
        }

        row(look, t("Video-Apps immer quer", "Video apps always landscape"),
            t("YouTube, Netflix, Disney+, Prime Video und Crunchyroll werden komplett quer angezeigt, nicht nur Videos im Vollbild – auch Startseite, Suche und Menüs",
                "YouTube, Netflix, Disney+, Prime Video and Crunchyroll are shown fully in landscape, not only full-screen videos – also home page, search and menus"),
            { if (prefs.landscapeOn) tr("An") else tr("Aus") }) { prefs.landscapeOn = !prefs.landscapeOn }
        row(look, tr("Statusleiste"), t("Was oben in Control Center und Game Switcher steht: Uhrzeit und Akku im gewählten Stil, nichts, oder die normale Android-Leiste.",
            "What the top of the Control Center and the game switcher shows: time and battery in the chosen style, nothing, or Android's normal bar."), { prefs.statusBar.label }) {
            prefs.statusBar = cycle(StatusBar.values().toList(), prefs.statusBar)
            prefs.ccStatusBar = prefs.statusBar
        }

        // Background and tiles of the Control Center and the switcher
        val bgs = section(t("Hintergrund & Kacheln", "Background & tiles"))
        row(bgs, t("Hintergrund", "Background"),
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
            content.post { build() }
        }
        if (prefs.backdrop == BackdropSource.IMAGE) {
            row(bgs, t("Eigenes Bild", "Own picture"), t("Wird in Hugminn kopiert – das Original darfst du danach verschieben oder löschen",
                "Copied into Hugminn – you may move or delete the original afterwards"), { t("Wählen …", "Choose …") }) { pickBackdrop() }
        }
        if (prefs.backdrop == BackdropSource.WALLPAPER) {
            row(bgs, t("Hintergrundbild neu laden", "Reload wallpaper"), t("Nach einem Wechsel des Android-Hintergrundbilds", "After changing the Android wallpaper"),
                { t("Neu laden", "Reload") }) {
                Backdrop.fetchWallpaper(this) { ok ->
                    Toast.makeText(this, if (ok) t("Hintergrundbild übernommen", "Wallpaper taken over") else t("Hintergrundbild konnte nicht gelesen werden", "Couldn't read the wallpaper"), Toast.LENGTH_SHORT).show()
                }
            }
        }

        val la = advanced("look")
        if (Backdrop.source(this) != BackdropSource.STYLE) {
            val dark = Palette(this).dark
            row(la, if (dark) t("Abdunkeln", "Darken") else t("Aufhellen", "Lighten"),
                t("Damit Schrift und Werte auch auf hellen oder bunten Bildern gut lesbar bleiben", "So text and values stay readable on bright or colourful pictures"),
                { "${prefs.backdropDim} %" }) {
                prefs.backdropDim = cycle(listOf(0, 10, 20, 30, 40, 50, 60, 70, 80), prefs.backdropDim)
            }
            row(la, t("Weichzeichnen", "Blur"), t("Lässt das Bild verschwimmen, die Kacheln bleiben scharf", "Blurs the picture, the tiles stay sharp"),
                { listOf(tr("Aus"), t("Leicht", "Light"), t("Mittel", "Medium"), t("Stark", "Strong"))[prefs.backdropBlur.coerceIn(0, 3)] }) {
                prefs.backdropBlur = (prefs.backdropBlur + 1) % 4
                Backdrop.forget()
            }
        }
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

        // Switcher look
        val sw = section("Game Switcher")
        row(sw, tr("Eigene Übersicht"), tr("An: Hugminn zeigt die letzten Apps selbst (mit eigenen Vorschaubildern), Androids Übersicht bleibt zu. Aus: Rahmen über Androids Übersicht"), { if (prefs.ownSwitcher) tr("An") else tr("Aus") }) {
            prefs.ownSwitcher = !prefs.ownSwitcher
        }
        if (Displays.second(this) != null && Prefs.dualReady(this)) {
            row(sw, t("Zweiter Bildschirm", "Second screen"),
                t("Name, Spiel, Tastenhinweise und Tastenkürzel des Emulators unten auf dem zweiten Bildschirm – oben bleibt mehr Platz für die Vorschaubilder",
                    "Name, game, button hints and the emulator's shortcuts on the second screen – more room for the previews up top"),
                { if (prefs.dualSwitcher) tr("An") else tr("Aus") }) { prefs.dualSwitcher = !prefs.dualSwitcher }
            row(sw, t("Player auf dem zweiten Bildschirm", "Player on the second screen"),
                t("Läuft oben Musik oder ein Video (Spotify, YouTube …), zeigt der untere Bildschirm Cover, Titel und Tasten – bei Videos nur den Titel. Den Balken antippen oder ziehen springt",
                    "While music or a video plays up top (Spotify, YouTube …), the lower screen shows cover, title and buttons – for videos only the title. Tap or drag the bar to jump"),
                { if (prefs.dualMedia) tr("An") else tr("Aus") }) { prefs.dualMedia = !prefs.dualMedia }
        }

        row(sw, t("Konsolen-Ansicht", "Console view"), t("Das gewählte Spiel groß mit Cover, Artwork als Hintergrund und Spielzeit – die anderen nur angedeutet. Aus: die bisherige Kartenansicht mit Vorschaubildern.",
            "The selected game big with its cover, artwork as background and play time – the others only hinted. Off: the previous cards with previews."),
            { if (prefs.switcherConsole) tr("An") else tr("Aus") }) { prefs.switcherConsole = !prefs.switcherConsole }
        if (prefs.switcherConsole) {
            row(sw, t("Bild im Switcher", "Picture in the switcher"), t("Welches Artwork aus dem Cocoon- oder ES-DE-Ordner die Spiele zeigen.", "Which artwork from the Cocoon or ES-DE folder the games show."),
                { when (prefs.switcherArt) { 1 -> t("Großes Bild", "Big picture"); 2 -> "Logo"; else -> "Cover" } }) { prefs.switcherArt = cycle(listOf(0, 1, 2), prefs.switcherArt) }
            row(sw, t("Letzten Stand zeigen", "Show the last picture"), t("Das Bildschirmfoto vom letzten Stand klein in der Ecke des gewählten Spiels.", "The screenshot of where you left off, small in the corner of the selected game."),
                { if (prefs.switcherLastShot) tr("An") else tr("Aus") }) { prefs.switcherLastShot = !prefs.switcherLastShot }
        }
        val swa = advanced("switcher")
        row(swa, tr("Auch bei Wischgeste"), tr("Hugminn legt sich automatisch über die Android-Übersicht, egal wie sie geöffnet wird"), { if (prefs.autoSwitcher) tr("An") else tr("Aus") }) {
            prefs.autoSwitcher = !prefs.autoSwitcher
        }
        if (Displays.second(this) != null) row(swa, t("Spielwechsler + Control Center", "Switcher + Control Center"),
            t("Öffnen beide zusammen (Aktion für die Home-Taste): wo das Control Center hinkommt – der Spielwechsler nimmt den anderen Bildschirm. Steuerkreuz über den Rand wechselt zwischen beiden",
                "Open together (an action for the Home button): where the Control Center goes – the switcher takes the other screen. The D-pad past the edge moves between them"),
            { if (prefs.ccLower) t("Control Center unten", "Control Center below") else t("Control Center oben", "Control Center on top") }) { prefs.ccLower = !prefs.ccLower }

        val ccs = section("Control Center")
        row(ccs, t("Spiel pausieren", "Pause the game"), t("Solange Control Center oder Game Switcher offen sind, hält das Spiel dahinter an (auch der Ton) und läuft danach weiter.",
            "While the Control Center or the game switcher is open, the game behind it pauses (sound too) and goes on afterwards."),
            { if (prefs.pauseInCc && prefs.pauseInSwitcher) tr("An") else if (!prefs.pauseInCc && !prefs.pauseInSwitcher) tr("Aus") else t("Teils", "Partly") }) {
            val on = !(prefs.pauseInCc && prefs.pauseInSwitcher)
            prefs.pauseInCc = on; prefs.pauseInSwitcher = on
        }

        note(ccs, t("Kacheln, Reihenfolge, Größen und Seiten stellst du direkt im Control Center ein: dort Y drücken.",
            "Tiles, order, sizes and pages are set right in the Control Center: press Y there."))
        val cca = advanced("cc")
        row(cca, t("Zeilen", "Rows"), t("Wie viele Reihen das Raster des Control Centers hat", "How many rows the Control Center grid has"), { "${prefs.gridRows}" }) {
            prefs.gridRows = cycle(listOf(3, 4, 5, 6), prefs.gridRows)
        }
        row(cca, t("Spalten", "Columns"), t("Automatisch: so viele quadratische Felder, wie auf den Bildschirm passen", "Automatic: as many square cells as fit on the screen"),
            { if (prefs.gridCols == 0) t("Automatisch", "Automatic") else "${prefs.gridCols}" }) {
            prefs.gridCols = cycle(listOf(0, 4, 5, 6, 7, 8, 9, 10), prefs.gridCols)
        }
        row(cca, tr("LED-App"), tr("Wer die Farben der Stick-LEDs einstellt: Hugminn selbst (wie Retroids LED-Fenster) oder eine installierte LED-App"), {
            val cur = prefs.ledApp
            if (cur.isEmpty()) "Hugminn" else Apps.ledApps(this).firstOrNull { it.second == cur }?.first ?: tr("Nicht installiert")
        }) {
            val options = listOf("") + Apps.ledApps(this).map { it.second }
            prefs.ledApp = cycle(options, prefs.ledApp.takeIf { it in options } ?: "")
        }
        if (!(prefs.uiStyle == UiStyle.DOTS)) row(cca, tr("Farben der Anzeigen"), tr("Färbt CPU, GPU, Leistung, RAM und Temperatur nach Auslastung"), { prefs.gaugePalette.label }) {
            prefs.gaugePalette = cycle(GaugePalette.values().toList(), prefs.gaugePalette)
        }

        // Glyphs
        val gl = section(tr("Tastensymbole"))
        val combos = GlyphStyle.values().flatMap { st -> listOf(st to false, st to true) }
        row(gl, tr("Tastensymbole"), t("Wie Hugminn die Tasten zeigt. Automatisch folgt dem Layout des Geräts; „farbig“ in den Farben der Tasten.",
            "How Hugminn shows the buttons. Automatic follows the device's layout; “coloured” in the buttons' colours."),
            { prefs.glyphStyle.label + if (prefs.glyphColored) t(" · farbig", " · coloured") else "" }) {
            val n = cycle(combos, prefs.glyphStyle to prefs.glyphColored)
            prefs.glyphStyle = n.first; prefs.glyphColored = n.second
        }
        val preview = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(8))
        }
        val fillPreview = {
            preview.removeAllViews()
            preview.addView(text(tr("Vorschau:  "), 13f, pal.onSurfaceVariant))
            listOf(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_Y).forEach { k ->
                preview.addView(Glyphs.chip(this, prefs, pal, k), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = d(8) })
            }
            preview.addView(text(if (Glyphs.nintendoLayout()) tr("  (Gerät im Retro-Layout)") else tr("  (Gerät im Modern-Layout)"), 12f, pal.onSurfaceVariant))
        }
        fillPreview()
        afterChange += fillPreview
        gl.addView(preview)

        // Try it
        val t = section(tr("Ausprobieren"))
        val tr = LinearLayout(this).apply { setPadding(0, d(6), 0, d(6)) }
        tr.addView(button(tr("Game Switcher öffnen")) { HugminnService.instance?.perform(Action.SWITCHER) ?: notRunning() })
        tr.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
        tr.addView(button(tr("Control Center öffnen")) { HugminnService.instance?.perform(Action.CONTROL_CENTER) ?: notRunning() })
        t.addView(tr)

        // Cocoon: play sessions and the dimmed unused screen
        if (CocoonSync.installed(this)) {
            val co = section("Cocoon")
            if (Root.available()) row(co, t("Spielzeit an Cocoon geben", "Hand play time to Cocoon"),
                t("Hugminn zeichnet auf, wie lange du spielst – auch zwei Spiele gleichzeitig auf beiden Bildschirmen – und trägt die Sitzungen in Cocoons Log-Pod ein, sobald ein Spiel beendet ist. " +
                    "Schalte dafür in Cocoon die eigene Game Session aus, sonst zählt es doppelt. Vorher sichert Hugminn Cocoons Datenbank einmal am Tag auf die SD-Karte (Cocoon/hugminn-backup).",
                    "Hugminn records how long you play – also two games at once on both screens – and adds the sessions to Cocoon's Log pod once a game is closed. " +
                        "Turn Cocoon's own Game Session off for this, or it counts twice. Hugminn backs up Cocoon's database to the SD card once a day first (Cocoon/hugminn-backup)."),
                { if (prefs.cocoonSessions) tr("An") else tr("Aus") }) { prefs.cocoonSessions = !prefs.cocoonSessions }
            if (Displays.second(this) != null) row(co, t("Fokus folgt dem Spiel", "Focus follows the game"),
                t("Startet Cocoon ein Spiel auf dem anderen Bildschirm, bekommt es sofort den Controller – sonst landen die Tasten im Launcher.",
                    "When Cocoon starts a game on the other screen, it gets the controller right away – otherwise the buttons end up in the launcher."),
                { if (prefs.focusFollowsGame) tr("An") else tr("Aus") }) { prefs.focusFollowsGame = !prefs.focusFollowsGame }
        }

        // the companion on the free second screen: works with any launcher, from a media folder (Cocoon, ES-DE or own)
        if (Displays.second(this) != null) {
            val cp = section(t("Zweiter Bildschirm (Companion)", "Second screen (companion)"))
            row(cp, t("Freier Bildschirm", "Free screen"),
                t("Läuft ein Spiel nur auf einem Bildschirm, zeigt der andere das Artwork, die Spielinfo und die Tasten – unabhängig vom Launcher. Antippen macht ihn schwarz.",
                    "When a game runs on one screen only, the other shows its artwork, game info and buttons – whatever the launcher. A tap turns it black."),
                { when (prefs.cocoonDim) { 1 -> t("Mit Artwork", "With artwork"); 2 -> t("Nur dunkel", "Dark only"); else -> tr("Aus") } }) {
                prefs.cocoonDim = cycle(listOf(0, 1, 2), prefs.cocoonDim)
            }
            row(cp, t("Medien-Ordner", "Media folder"),
                t("Einmal den Ordner wählen, in dem „downloaded_media“ und „gamelists“ liegen: „Cocoon“, „ES-DE“ oder ein eigener mit gleichem Aufbau " +
                    "(downloaded_media/<System>/covers, fanart, marquees … und gamelists/<System>/gamelist.xml). Hugminn liest daraus nur Bilder und Spielinfos, ohne Root.",
                    "Pick the folder that holds “downloaded_media” and “gamelists” once: “Cocoon”, “ES-DE” or your own with the same layout " +
                        "(downloaded_media/<system>/covers, fanart, marquees … and gamelists/<system>/gamelist.xml). Hugminn only reads pictures and game info from it, without root."),
                { if (CocoonArt.hasTree(this)) (android.net.Uri.parse(prefs.cocoonTree).lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')?.ifEmpty { null } ?: t("Erteilt", "Granted")) else t("Wählen", "Choose") }) {
                runCatching {
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), REQ_COCOON)
                }
            }
        }

        // Performance and fan per app
        HugminnService.instance?.let { svc ->
            val profiles = AppProfiles.all(svc)
            val ap = section(t("Profile pro App", "Profiles per app"))
            ap.addView(text(
                t("Im Control Center bei Leistung oder Lüfter „Für … merken“ wählen, während das Spiel läuft – für den ganzen Emulator oder nur dieses Spiel: " +
                    "es startet dann immer mit diesem Profil, danach kommt die vorige Einstellung zurück. Ein Spielprofil geht vor dem des Emulators.",
                    "In the Control Center, choose “Remember for …” under performance or fan while the game runs – for the whole emulator or just this game: " +
                        "it then always starts with that profile, afterwards the previous setting comes back. A game's profile beats the emulator's."),
                12f, pal.onSurfaceVariant,
            ).apply { setPadding(0, d(6), 0, d(6)) })
            row(ap, t("Profil im Launcher", "Profile in the launcher"),
                t("Im Launcher laufen immer die Leistung und der Lüfter unten – spart Akku zwischen den Spielen. Beim Start einer App ohne Profil kommt die vorige Einstellung zurück.",
                    "In the launcher the performance and fan below always apply – saves battery between games. An app without a profile gets the previous setting back."),
                { if (svc.prefs.launcherProfile) tr("An") else tr("Aus") }) { svc.prefs.launcherProfile = !svc.prefs.launcherProfile; content.post { build() } }
            if (svc.prefs.launcherProfile) {
                val sysHome = runCatching {
                    packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
                        ?.activityInfo?.packageName?.takeIf { it != "android" }
                }.getOrNull()
                row(ap, t("Launcher", "Launcher"), t("Die App, die als Startbildschirm zählt", "The app that counts as the home screen"),
                    { svc.prefs.launcherPkg.ifBlank { null }?.let { Apps.label(this, it) }
                        ?: t("Automatisch", "Automatic") + (sysHome?.let { " (${Apps.label(this, it)})" } ?: "") }) {
                    val apps = Apps.labels(this).entries.map { it.key to it.value }.filter { it.second != packageName }
                        .distinctBy { it.second }.sortedBy { it.first.lowercase() }
                    val names = listOf(t("Automatisch", "Automatic") + (sysHome?.let { " (${Apps.label(this, it)})" } ?: "")) + apps.map { it.first }
                    android.app.AlertDialog.Builder(this).setTitle(t("Launcher wählen", "Choose launcher"))
                        .setItems(names.toTypedArray()) { _, i -> svc.prefs.launcherPkg = if (i == 0) "" else apps[i - 1].second; content.post { build() } }
                        .setNegativeButton(t("Abbrechen", "Cancel"), null).show()
                }
                if (Device.sys(svc, Device.perfKey) != null) row(ap, t("Leistung im Launcher", "Performance in the launcher"), null,
                    { Device.perfProfiles[svc.prefs.launcherPerf] ?: svc.prefs.launcherPerf }) {
                    svc.prefs.launcherPerf = cycle(Device.perfProfiles.keys.toList(), svc.prefs.launcherPerf)
                }
                if (Device.sys(svc, "fan_mode") != null) row(ap, t("Lüfter im Launcher", "Fan in the launcher"), null,
                    { Device.fanProfiles[svc.prefs.launcherFan] ?: svc.prefs.launcherFan }) {
                    svc.prefs.launcherFan = cycle(Device.fanProfiles.keys.toList(), svc.prefs.launcherFan)
                }
            }
            if (profiles.isEmpty()) ap.addView(text(t("Noch keine gespeichert", "None saved yet"), 14f, pal.onSurface))
            fun parts(p: AppProfiles.Profile) = listOfNotNull(
                p.perf?.let { Device.perfProfiles[it] ?: it },
                p.fan?.let { t("Lüfter: ", "Fan: ") + (Device.fanProfiles[it] ?: it) },
            ).joinToString(" · ")
            fun remove(key: String) {
                AppProfiles.set(svc, key, "perf", null)
                AppProfiles.set(svc, key, "fan", null)
                content.post { build() }
            }
            // grouped by emulator, so the same game on two systems cannot be mixed up:
            // "DuckStation · PlayStation" – "All games …" – "Crash Bandicoot 2 (only this game)"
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

        // External display: what is connected now; the settings for plugging in follow here
        val ext = section(t("Externer Bildschirm", "External display"))
        if (Device.noSticks) ext.addView(text(t("Der Pocket Classic hat keinen Videoausgang.", "The Pocket Classic has no video output."), 14f, pal.onSurfaceVariant).apply { setPadding(0, d(8), 0, d(8)) })
        else {
            val on = ExternalDisplay.connected(this)
            ext.addView(text(if (on) t("Verbunden: ", "Connected: ") + (ExternalDisplay.label(this) ?: "") else t("Kein Monitor angeschlossen", "No monitor connected"),
                16f, pal.onSurface, bold = true).apply { setPadding(0, d(8), 0, d(4)) })
            note(ext, t("Auflösung und Bildrate stellst du im Control Center unter „Externer Bildschirm“ um – das geht nur, solange ein Monitor angeschlossen ist. " +
                "Feste Vorgaben beim Anstecken (Auflösung, PAL-Spiele, welcher Bildschirm, Ausrichtung) kommen hier als Nächstes dazu.",
                "Resolution and refresh rate are changed in the Control Center under “External display” – only while a monitor is connected. " +
                    "Defaults for plugging in (resolution, PAL games, which screen, orientation) come here next."))
            if (on && Root.available()) row(ext, t("Neu verbinden", "Reconnect"),
                t("Wie das Kabel ab- und wieder anstecken – nach einer Änderung in Retroids „Connect TV“ nötig.",
                    "Like unplugging and plugging in the cable – needed after a change in Retroid's “Connect TV”."),
                { t("Ausführen", "Run") }) { ExternalDisplay.replug(this) { runOnUiThread { build() } } }
        }

        // Backup
        val bk = section(t("Sichern", "Backup"))
        note(bk, 
            t("Alle Einstellungen (Layout, Kacheln, Farben, Profile pro App …) als Datei sichern, zum Beispiel vor einer Neuinstallation.",
                "Save all settings (layout, tiles, colours, profiles per app …) to a file, for example before reinstalling."))
        val bkb = LinearLayout(this).apply { setPadding(0, 0, 0, d(6)) }
        bkb.addView(button(t("Sichern …", "Save …")) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, "hugminn-settings.json"), REQ_EXPORT)
            }
        })
        bkb.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
        bkb.addView(button(t("Wiederherstellen …", "Restore …")) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*"), REQ_IMPORT)
            }
        })
        bk.addView(bkb)

        // Report a problem: a prefilled GitHub issue (nothing is sent by Hugminn itself)
        val bug = section(tr("Fehler melden"))
        note(bug, 
            tr("Öffnet auf GitHub eine neue Fehlermeldung, schon ausgefüllt mit Version, Gerät und dem letzten Fehler. ") +
                tr("Beschreib kurz, was passiert ist, und schick sie ab (dafür brauchst du ein GitHub-Konto)."))
        val lastError = Crash.last(this)
        if (lastError != null) bug.addView(text(tr("Letzter Fehler: ") + lastError.lineSequence().first(), 12f, pal.onSurface).apply { setPadding(0, 0, 0, d(6)) })
        val bb = LinearLayout(this).apply { setPadding(0, 0, 0, d(6)) }
        bb.addView(button(tr("Fehler auf GitHub melden")) { reportBug() })
        if (lastError != null) {
            bb.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
            bb.addView(button(tr("Fehler vergessen")) { Crash.clear(this); build() })
        }
        bug.addView(bb)

        // Feedback upload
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

        // About
        val a = section(tr("Über"))
        val ib = LinearLayout(this).apply { setPadding(0, d(8), 0, d(4)) }
        ib.addView(button(t("Einführung erneut zeigen", "Show the introduction again")) { startActivity(Intent(this, SetupActivity::class.java)) })
        ib.addView(button(t("Gerätetest", "Device test")) { startActivity(Intent(this, DeviceTestActivity::class.java)) })
        a.addView(ib)
        note(a, 
            tr("In der nordischen Sage hat Odin zwei Raben: Huginn (Gedanke) und Muninn (Erinnerung). ") +
                tr("Hugminn vereint beide: das Control Center denkt für dich mit, der Game Switcher merkt sich deine Spiele."))
        a.addView(text("Version ${packageManager.getPackageInfo(packageName, 0).versionName} · ${android.os.Build.MODEL}", 12f, pal.outline).apply {
            setPadding(0, 0, 0, d(6))
        })

        val sv = ScrollView(this).apply {
            setBackgroundColor(pal.surface)
            addView(content)
        }
        scroll = sv
        setContentView(frame(sv))
        sv.post {
            sv.scrollTo(0, oldScroll)
            (buttons.getOrNull(oldFocus)?.takeIf { it.isAttachedToWindow }
                ?: buttons.firstOrNull { it.isAttachedToWindow })?.requestFocus()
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
        if (helpScreen != null) { helpTitle?.parent?.let { (it as View).animate().scaleX(1.03f).scaleY(1.03f).setDuration(90).withEndAction { it.animate().scaleX(1f).scaleY(1f).setDuration(90) } }; return }
        android.app.AlertDialog.Builder(this).setTitle(label).setMessage(sub).setPositiveButton("OK", null).show()
    }

    /** Shows what the selected setting does (side or bottom panel, or the lower screen). */
    /** The last row whose explanation was shown (for the west button after a touch). */
    private var lastHelp: Pair<String, String?>? = null

    private fun showHelp(label: String, sub: String?) {
        if (sub != null) lastHelp = label to sub
        helpTitle?.text = label
        helpBody?.text = sub ?: t("Mit A oder ◀ ▶ ändern.", "Change with A or ◀ ▶.")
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
        return box
    }

    /** The tab bar: L1 · tabs · R1, the current tab highlighted; tabs can be tapped. */
    private fun tabBar(): View {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(16), d(10), d(16), d(6))
        }
        fun chip(s: String) = text(s, 12f, pal.onSurfaceVariant, bold = true).apply {
            background = Look.shape(this@MainActivity, pixel, 0, d(6).toFloat(), d(1), pal.outline)
            setPadding(d(6), d(1), d(6), d(1))
        }
        row.addView(chip("L1"))
        val tabs = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        var curView: View? = null
        pages.forEach { pg ->
            val on = pg.id == page
            val tv = text(t(pg.de, pg.en), 15f, if (on) pal.onPrimary else pal.onSurfaceVariant, bold = on).apply {
                setPadding(d(14), d(5), d(14), d(5))
                if (on) background = Look.shape(this@MainActivity, pixel, pal.primary, d(16).toFloat())
                setOnClickListener { page = pg.id; build() }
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
        row.addView(chip("R1"))
        // the current tab in the middle of the bar
        hs.post { curView?.let { v -> hs.smoothScrollTo((v.left + v.width / 2 - hs.width / 2).coerceAtLeast(0), 0) } }
        return row
    }

    private fun hintBar(): View = text(
        run { val w = if (Glyphs.nintendoLayout()) "Y" else "X"; t("▲▼ wählen  ·  ◀ ▶ / A ändern  ·  $w ⓘ Erklärung  ·  L1 R1 Reiter  ·  B beenden", "▲▼ select  ·  ◀ ▶ / A change  ·  $w ⓘ explanation  ·  L1 R1 tabs  ·  B quit") },
        12f, pal.onSurfaceVariant,
    ).apply { setPadding(d(20), d(4), d(20), d(8)); gravity = Gravity.CENTER_HORIZONTAL }

    /**
     * Tab bar on top, hints at the bottom, the settings in between with the help panel: on a second
     * built-in screen if there is one (Duo, Thor), else beside them (wide) or below them (4:3, square).
     */
    private fun frame(settings: View): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.surface)
        }
        root.addView(tabBar())
        val second = Displays.second(this)?.let { getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(it.id) }
        // not stretched over a wide screen: at most ~600 dp, centred
        val maxW = d(600)
        val centre = android.widget.FrameLayout(this)
        centre.addView(settings, android.widget.FrameLayout.LayoutParams(minOf(maxW, resources.displayMetrics.widthPixels), android.widget.FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER_HORIZONTAL))
        val dual = second != null && openHelpScreen(second)
        if (!dual) {
            closeHelpScreen(); helpTitle = null; helpBody = null
            // lower screen failed: the notes go back on the page
            pageNotes.forEach { content.addView(text(it, 13f, pal.onSurfaceVariant).apply { setPadding(d(4), d(12), d(4), 0) }) }
        }
        root.addView(centre, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        if (!dual) root.addView(hintBar())
        showHelp(t(pages.first { it.id == page }.de, pages.first { it.id == page }.en), t("Wähle eine Einstellung – hier steht, was sie bewirkt.", "Pick a setting – this explains what it does."))
        return root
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
        val cur = pages.first { it.id == page }
        // which tab: dots for all tabs, the current one filled
        box.addView(text(t(cur.de, cur.en) + "   " + pages.joinToString(" ") { if (it.id == page) "●" else "○" }, 13f, pal.primary, bold = true).apply { setPadding(d(4), 0, 0, d(10)) })
        box.addView(helpPanel(true), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val notes = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(d(4), d(14), d(4), d(8)) }
        if (pageNotes.isNotEmpty()) notes.addView(text(t("Gut zu wissen", "Good to know"), 14f, pal.primary, bold = true).apply { setPadding(0, 0, 0, d(4)) })
        pageNotes.forEach { notes.addView(text("•  $it", 14f, pal.onSurfaceVariant).apply { setPadding(0, d(6), 0, 0) }) }
        box.addView(ScrollView(this).apply { isFocusable = false; addView(notes) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        box.addView(hintBar())
        p.setContentView(box)
        p.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(pal.surface))
        if (!p.isShowing) p.show()
        helpScreen = p
        true
    }.getOrDefault(false)

    private fun closeHelpScreen() {
        runCatching { helpScreen?.dismiss() }
        helpScreen = null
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
                    window.decorView.postDelayed({ build() }, 600)
                } else {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    Toast.makeText(this, tr("„Hugminn“ in der Liste einschalten"), Toast.LENGTH_LONG).show()
                }
            }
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
            build()
            return
        }
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK) return
        if (requestCode == REQ_COCOON) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            prefs.cocoonTree = uri.toString()
            // another folder: look for every game's pictures again
            runCatching { java.io.File(cacheDir, "art").deleteRecursively() }
            Toast.makeText(this, t("Zugriff auf den Medien-Ordner erteilt", "Access to the media folder granted"), Toast.LENGTH_SHORT).show()
            build()
            return
        }
        if (requestCode == REQ_BACKDROP) {
            Thread {
                val ok = Backdrop.importImage(this, uri)
                runOnUiThread {
                    if (ok) prefs.backdrop = BackdropSource.IMAGE
                    Toast.makeText(this, if (ok) t("Bild übernommen", "Picture set") else t("Bild konnte nicht geladen werden", "Couldn't load the picture"), Toast.LENGTH_SHORT).show()
                    build()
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
        const val EXTRA_PICK_BACKDROP = "pickBackdrop"
    }

}
