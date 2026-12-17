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
 * Showcase – above the running game paused, below the new game's cover and a list of three;
 * Spotlight – above the new game, below two big buttons and the home bar. Select switches, Start opens the
 * view's settings (layout, picture, logo, details … – each view its own, Michel 17.12.).
 * Everything is measured in hundredths of the screen's short side, so it fits 16:9, 4:3 and near-square screens.
 */
object ChangeViews {
    // Saga (was Showcase), Edda (was Spotlight), Rune – Norse names like Huginn and Muninn (Michel 17.12.);
    // the stored values stay "showcase" / "spotlight"
    enum class Mode { SHOWCASE, SPOTLIGHT, RUNE }

    fun mode(svc: HugminnService) = when (svc.prefs.changeView) { "spotlight" -> Mode.SPOTLIGHT; "rune" -> Mode.RUNE; else -> Mode.SHOWCASE }
    fun next(m: Mode) = Mode.values()[(m.ordinal + 1) % Mode.values().size]
    fun toggle(svc: HugminnService): Mode {
        val m = next(mode(svc))
        svc.prefs.changeView = m.name.lowercase()
        return m
    }
    fun name(m: Mode) = when (m) { Mode.SHOWCASE -> "Saga"; Mode.SPOTLIGHT -> "Edda"; Mode.RUNE -> "Rune" }
    /** What the view looks like, for the settings row under its name. */
    fun subtitle(m: Mode) = when (m) {
        Mode.SHOWCASE -> t("großes Bild", "big picture")
        Mode.SPOTLIGHT -> t("Box und Infos", "box and details")
        Mode.RUNE -> t("Modul wird eingelegt", "the cartridge goes in")
    }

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
        else -> when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (sel == 2) 2 else 1
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (sel == 2) 2 else 0
            KeyEvent.KEYCODE_DPAD_DOWN -> 2
            KeyEvent.KEYCODE_DPAD_UP -> if (sel == 2) 0 else sel
            else -> sel
        }
    }

    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    internal fun text(svc: HugminnService, s: String, size: Float, color: Int, bold: Boolean, b: Box, lines: Int = 1, center: Boolean = false) = TextView(svc).apply {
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
    internal fun pauseMark(svc: HugminnService, size: Int) = LinearLayout(svc).apply {
        gravity = Gravity.CENTER
        background = rounded(0xEEFFFFFF.toInt(), size / 2f)
        repeat(2) { i ->
            addView(View(svc).apply { background = rounded(0xFF26282C.toInt(), size * 0.03f) },
                LinearLayout.LayoutParams(size / 8, size * 2 / 5).apply { if (i == 1) marginStart = size / 9 })
        }
    }

    internal fun accent(svc: HugminnService, pal: Palette) = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary

    // ---------------------------------------------------------------- what each view shows (Michel 17.12.)

    /** One setting of the view: its choices (value to label); on/off ones are "1"/"0". */
    class Setting(val key: String, val label: String, val choices: List<Pair<String, String>>, val def: String, val only: Mode? = null)

    private fun onOff() = listOf("1" to t("An", "On"), "0" to t("Aus", "Off"))
    fun settings(m: Mode): List<Setting> = listOf(
        // kept short (Michel 17.12.): the view itself says what kind of picture – Showcase scenes (hero, else fanart,
        // else screenshot), Spotlight boxes (cover, else icon); the logo comes by itself (logo, else marquee, else name)
        Setting("logoside", t("Logo-Seite", "Logo side"), listOf("left" to t("links", "left"), "right" to t("rechts", "right")), "left", Mode.SHOWCASE),
        Setting("boxfmt", t("Box-Format", "Box shape"), listOf("system" to t("Nach System", "By system"), "image" to t("Wie das Bild", "As the picture")), "system", Mode.SPOTLIGHT),
        Setting("info", t("Infos", "Details"), onOff(), "1"),
        Setting("strip", t("Leiste mit dem laufenden Spiel", "Bar with the running game"), onOff(), "1", Mode.SPOTLIGHT),
        Setting("anim", t("Animation", "Animation"), listOf("slide" to t("An", "On"), "off" to t("Aus", "Off")), "slide", Mode.SPOTLIGHT),
    ).filter { it.only == null || it.only == m }.let { l ->
        if (m != Mode.RUNE) l.filter { it.key != "shell" } else listOf(
            Setting("templates", t("Vorlagen", "Templates"), listOf("custom" to t("Eigene", "Own"), "hugminn" to "Hugminn"), "custom", Mode.RUNE),
            Setting("shell", t("Gehäusefarbe", "Shell colour"), listOf("system" to t("Wie das System", "Like the system"), "accent" to t("Akzentfarbe", "Accent colour")), "system", Mode.RUNE),
            Setting("info", t("Infos", "Details"), onOff(), "1", Mode.RUNE),
            Setting("anim", t("Animation", "Animation"), listOf("slide" to t("An", "On"), "off" to t("Aus", "Off")), "slide", Mode.RUNE),
        )
    }

    /** What is no longer chosen: fixed (play time and hint go with "Infos"). */
    private fun fixed(svc: HugminnService, m: Mode, key: String): String? = when (key) {
        "image" -> if (m == Mode.SHOWCASE) "hero" else "cover"
        "logo" -> "logo"; "name" -> "1"; "size" -> "m"; "back" -> "design"
        "time", "hint" -> get(svc, m, "info")
        else -> null
    }

    private fun prefs(svc: HugminnService) = svc.getSharedPreferences("hugminn", android.content.Context.MODE_PRIVATE)
    fun get(svc: HugminnService, m: Mode, key: String): String {
        val st = settings(m).firstOrNull { it.key == key }
        if (st == null) fixed(svc, m, key)?.let { return it }
        val def = st?.def ?: ""
        // the layout chosen before the settings came (Start / settings row of test.842)
        val old = if (key == "layout" && m == Mode.SHOWCASE) svc.prefs.showcaseLayout else def
        val v = prefs(svc).getString("cv_${m.name.lowercase()}_$key", old) ?: old
        // a value of an earlier build that this view no longer offers: its default
        return if (st != null && st.choices.none { it.first == v }) (if (st.choices.any { it.first == old }) old else def) else v
    }
    internal fun on(svc: HugminnService, m: Mode, key: String) = get(svc, m, key) == "1"
    fun step(svc: HugminnService, m: Mode, st: Setting, dir: Int) {
        val i = st.choices.indexOfFirst { it.first == get(svc, m, st.key) }.coerceAtLeast(0)
        val n = st.choices.size
        prefs(svc).edit().putString("cv_${m.name.lowercase()}_${st.key}", st.choices[((i + dir) % n + n) % n].first).apply()
    }
    fun reset(svc: HugminnService, m: Mode) {
        val e = prefs(svc).edit()
        settings(m).forEach { e.remove("cv_${m.name.lowercase()}_${it.key}") }
        if (m == Mode.SHOWCASE) svc.prefs.showcaseLayout = "frame"
        e.apply()
    }
    fun valueLabel(svc: HugminnService, m: Mode, st: Setting) = st.choices.firstOrNull { it.first == get(svc, m, st.key) }?.second ?: ""

    /** The picture kinds to try for a choice: the chosen one first, then the others in the usual order. */
    private fun imageKinds(choice: String): List<String> = when (choice) {
        "none" -> emptyList()
        // scenes
        "hero" -> listOf("hero", "fanart", "screenshot", "titlescreen")
        "fanart" -> listOf("fanart", "hero", "screenshot", "titlescreen")
        "screenshot" -> listOf("screenshot", "titlescreen", "hero", "fanart")
        "titlescreen" -> listOf("titlescreen", "screenshot", "hero", "fanart")
        // boxes
        "cover" -> listOf("cover", "icon")
        "icon" -> listOf("icon", "cover")
        else -> listOf("hero", "fanart", "screenshot", "titlescreen")
    }

    /** Screenshots and title screens come in the console's own small size: scaled up sharp, pixel for pixel. */
    private fun sharp(v: ImageView, kind: String) {
        if (kind == "screenshot" || kind == "titlescreen") (v.drawable as? android.graphics.drawable.BitmapDrawable)?.let { it.isFilterBitmap = false; it.setAntiAlias(false); v.invalidate() }
    }

    /** The usual shape of a system's box (width : height), for covers of uneven scans; null unknown (then the picture's). */
    fun boxRatio(rom: String?): Float? {
        val dir = rom?.substringBeforeLast('/', "")?.substringAfterLast('/')?.lowercase() ?: return null
        return when (dir) {
            "nes", "famicom", "fds" -> 0.73f
            "snes", "sfc", "superfamicom", "snesmsu1", "snes-msu1", "satellaview" -> 1.4f
            "n64" -> 1.38f
            "gb", "gbc", "gba", "virtualboy" -> 1f
            "nds", "3ds", "n3ds", "ndsi" -> 0.89f
            "switch" -> 0.6f; "psp" -> 0.58f; "psvita", "vita" -> 0.78f
            "psx", "ps1", "saturn", "dreamcast", "dc", "segacd", "megacd", "pcenginecd", "tgcd", "3do", "neogeocd" -> 1f
            "ps2", "gc", "gamecube", "wii", "wiiu", "xbox", "xbox360" -> 0.7f
            "ps3" -> 0.86f
            "genesis", "megadrive", "md", "mastersystem", "sms", "sega32x", "segasg1000", "sg1000" -> 0.7f
            "gamegear", "gg", "lynx", "ngp", "ngpc", "wonderswan", "wsc", "ws" -> 0.83f
            "arcade", "fbneo", "mame", "neogeo", "cps1", "cps2", "cps3" -> 0.7f
            else -> null
        }
    }

    /** A frame of a fixed shape (width : height) as large as fits [maxW] × [maxH]; its children fill it. */
    private class BoxFrame(ctx: android.content.Context, var ratio: Float, val maxW: Int, val maxH: Int) : FrameLayout(ctx) {
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            var w = maxW; var h = (w / ratio).toInt()
            if (h > maxH) { h = maxH; w = (h * ratio).toInt() }
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }

    /** The game's box: its cover (or icon) in the system's shape, or the picture's own; nothing cut off but scan edges. */
    private fun boxView(svc: HugminnService, pal: Palette, m: Mode, b: Box, g: Game, maxW: Int, maxH: Int): BoxFrame {
        val pixel = Look.pixel(svc)
        val kinds = imageKinds(get(svc, m, "image"))
        val bySystem = get(svc, m, "boxfmt") == "system"
        val frame = BoxFrame(svc, (if (bySystem) boxRatio(g.rom) else null) ?: 0.72f, maxW, maxH)
        frame.background = Look.shape(svc, pixel, pal.tile, b.u * 2.5f); frame.clipToOutline = true; frame.elevation = b.u * 2
        val img = ImageView(svc).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        fun load() {
            val rom = g.rom
            if (rom == null || kinds.isEmpty()) { runCatching { img.setImageDrawable(svc.packageManager.getApplicationIcon(g.pkg)) }; frame.ratio = 1f; frame.requestLayout(); return }
            for (k in kinds) CocoonArt.artForRom(svc, rom, k) { load() }?.let { bmp ->
                img.setImageBitmap(bmp)
                // an icon is square; a cover takes the system's shape (or its own)
                val own = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                frame.ratio = if (k == "icon") 1f else if (bySystem) boxRatio(rom) ?: own else own
                if (k == "icon") frame.background = Look.shape(svc, pixel, pal.tile, b.u * 5)
                frame.requestLayout(); return
            }
        }
        load()
        frame.addView(img, FrameLayout.LayoutParams(MATCH, MATCH))
        return frame
    }

    /** A game picture of the first kind there is; [got] says which one came (hero/fanart are scenes, cover is a box). */
    internal fun art(svc: HugminnService, rom: String?, kinds: List<String>, scale: ImageView.ScaleType, got: (String) -> Unit = {}) = ImageView(svc).apply {
        scaleType = scale
        fun load() {
            rom ?: return
            for (k in kinds) CocoonArt.artForRom(svc, rom, k) { load() }?.let { setImageBitmap(it); sharp(this, k); got(k); return }
        }
        load()
    }

    /** The game's logo (or marquee, as chosen; the other when one is missing), else its name if wanted. */
    private fun logoOrName(svc: HugminnService, pal: Palette, m: Mode, b: Box, g: Game, nameSize: Float, lines: Int, center: Boolean, color: Int = pal.onSurface): FrameLayout = FrameLayout(svc).apply {
        val choice = get(svc, m, "logo")
        val name = text(svc, g.name ?: t("Laufendes Spiel", "Running game"), nameSize, color, true, b, lines, center)
        name.visibility = if (on(svc, m, "name") || choice == "off") View.VISIBLE else View.INVISIBLE
        val logo = ImageView(svc).apply { scaleType = if (center) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.FIT_START; visibility = View.GONE }
        if (choice != "off") {
            val kinds = if (choice == "marquee") listOf("marquee", "logo") else listOf("logo", "marquee")
            fun load() {
                g.rom ?: return
                for (k in kinds) CocoonArt.artForRom(svc, g.rom, k) { load() }?.let { logo.setImageBitmap(it); logo.visibility = View.VISIBLE; name.visibility = View.GONE; return }
            }
            load()
        }
        addView(logo, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(name, FrameLayout.LayoutParams(MATCH, WRAP, if (center) Gravity.CENTER else Gravity.CENTER_VERTICAL or Gravity.START))
    }

    /** Emulator · system (· play time), as switched on. */
    private fun infoLine(svc: HugminnService, m: Mode, g: Game, running: Boolean, view: TextView, extra: String? = null, withTime: Boolean = true) {
        fun fill() {
            val parts = mutableListOf<String>()
            if (on(svc, m, "info")) {
                // the system written out, as it was called in the game's region (Michel 17.12.); else the emulator's platform
                (systemName(g.rom) ?: Apps.platform(g.pkg) ?: Apps.label(svc, g.pkg)).let { parts += it }
            }
            if (withTime && on(svc, m, "time")) {
                val st = if (running) CocoonSync.statsOf(svc, g.pkg) { fill() } else g.rom?.let { CocoonSync.statsOfRom(svc, it, 0) { fill() } }
                st?.second?.takeIf { it > 0 }?.let { min -> parts += if (min >= 60) t("${min / 60} h ${min % 60} min gespielt", "${min / 60} h ${min % 60} min played") else t("$min min gespielt", "$min min played") }
            }
            extra?.let { parts += it }
            view.text = parts.joinToString(" · ")
            view.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
        }
        fill()
    }

    /** A picture in its own proportions (a hero is about 3 : 1): as wide as it is given, as tall as the picture asks, at most [maxH]. */
    /**
     * A frame as tall as its picture (the first child), at least its minimum height; shades, logo and signs on top
     * take that size – they would stretch it to the whole screen otherwise (Michel's Duo screenshots 17.12.).
     */
    private class FitFirst(ctx: android.content.Context) : FrameLayout(ctx) {
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val first = getChildAt(0)
            var h = minimumHeight
            if (first is RatioImage) { first.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); h = maxOf(h, first.measuredHeight) }
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }

    private class RatioImage(ctx: android.content.Context, val maxH: Int) : ImageView(ctx) {
        init { scaleType = ScaleType.CENTER_CROP }
        override fun onMeasure(wSpec: Int, hSpec: Int) {
            val w = MeasureSpec.getSize(wSpec)
            val d = drawable
            val r = if (d != null && d.intrinsicWidth > 0) d.intrinsicHeight.toFloat() / d.intrinsicWidth else 1240f / 3840f
            setMeasuredDimension(w, (w * r).toInt().coerceAtMost(maxH))
        }
    }
    private fun ratioArt(svc: HugminnService, rom: String?, kinds: List<String>, maxH: Int, got: (String) -> Unit = {}) = RatioImage(svc, maxH).apply {
        fun load() {
            rom ?: return
            for (k in kinds) CocoonArt.artForRom(svc, rom, k) { load() }?.let { setImageBitmap(it); sharp(this, k); requestLayout(); got(k); return }
        }
        load()
    }

    /** A soft shade from [edge] (Gravity.TOP / BOTTOM) into the picture: logo and text stay readable without a box. */
    private fun shade(svc: HugminnService, edge: Int) = View(svc).apply {
        background = android.graphics.drawable.GradientDrawable(
            if (edge == Gravity.TOP) android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP else android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0x00000000, 0x00000000, 0xB0000000.toInt()))
    }

    /** The logo (or marquee, or name) at one of six places: [grav] = vertical or horizontal gravity; free, no box. */
    internal fun logoAt(svc: HugminnService, pal: Palette, m: Mode, b: Box, g: Game, maxW: Int, maxH: Int, grav: Int, nameSize: Float, onPicture: Boolean): FrameLayout = FrameLayout(svc).apply {
        val choice = get(svc, m, "logo")
        val name = text(svc, g.name ?: t("Laufendes Spiel", "Running game"), nameSize, if (onPicture) 0xFFFFFFFF.toInt() else pal.onSurface, true, b, 2).apply {
            gravity = grav
            if (onPicture) setShadowLayer(b.u * 1.2f, 0f, b.u * 0.3f, 0xCC000000.toInt())
            visibility = if (on(svc, m, "name") || choice == "off") View.VISIBLE else View.INVISIBLE
        }
        val logo = ImageView(svc).apply { adjustViewBounds = true; maxWidth = maxW; maxHeight = maxH; scaleType = ImageView.ScaleType.FIT_CENTER; visibility = View.GONE }
        if (choice != "off") {
            val kinds = if (choice == "marquee") listOf("marquee", "logo") else listOf("logo", "marquee")
            fun load() {
                g.rom ?: return
                for (k in kinds) CocoonArt.artForRom(svc, g.rom, k) { load() }?.let { logo.setImageBitmap(it); logo.visibility = View.VISIBLE; name.visibility = View.GONE; return }
            }
            load()
        }
        addView(logo, FrameLayout.LayoutParams(WRAP, WRAP, grav))
        addView(name, FrameLayout.LayoutParams(maxW, WRAP, grav))
    }

    internal enum class Region { EU, US, JP }

    /** The game's region by its file name's tags – (Europe), (USA), (Japan) …; several or none: the device's own. */
    internal fun regionOf(rom: String): Region {
        val name = rom.substringAfterLast('/')
        val tags = Regex("\\(([^)]*)\\)").findAll(name).joinToString(",") { it.groupValues[1] }.lowercase()
        val eu = Regex("\\b(europe|eur|e|pal|germany|france|spain|italy|uk|australia|sweden|netherlands)\\b").containsMatchIn(tags)
        val us = Regex("\\b(usa|us|u|canada|ntsc-u)\\b").containsMatchIn(tags)
        val jp = Regex("\\b(japan|jpn|j|ntsc-j)\\b").containsMatchIn(tags)
        val own = when (java.util.Locale.getDefault().country.uppercase()) { "US", "CA", "MX", "BR" -> Region.US; "JP" -> Region.JP; else -> Region.EU }
        val found = listOfNotNull(Region.EU.takeIf { eu }, Region.US.takeIf { us }, Region.JP.takeIf { jp })
        return if (found.size == 1) found[0] else if (own in found || found.isEmpty()) own else found[0]
    }

    /** The system written out under its name in the game's region (Mega Drive / Genesis, Famicom …); null unknown. */
    fun systemName(rom: String?): String? {
        rom ?: return null
        val dir = rom.substringBeforeLast('/', "").substringAfterLast('/').lowercase().takeIf { it.isNotEmpty() } ?: return null
        val r = regionOf(rom)
        fun by(eu: String, us: String, jp: String) = when (r) { Region.EU -> eu; Region.US -> us; Region.JP -> jp }
        return when (dir) {
            "nes" -> by("Nintendo Entertainment System", "Nintendo Entertainment System", "Famicom")
            "famicom" -> "Famicom"; "fds" -> "Famicom Disk System"
            "snes", "snesmsu1", "snes-msu1" -> by("Super Nintendo Entertainment System", "Super Nintendo Entertainment System", "Super Famicom")
            "sfc", "superfamicom" -> "Super Famicom"; "satellaview" -> "Satellaview"
            "n64" -> "Nintendo 64"; "gb" -> "Game Boy"; "gbc" -> "Game Boy Color"; "gba" -> "Game Boy Advance"; "virtualboy" -> "Virtual Boy"
            "nds" -> "Nintendo DS"; "3ds", "n3ds" -> "Nintendo 3DS"; "gc", "gamecube" -> "Nintendo GameCube"; "wii" -> "Wii"; "wiiu" -> "Wii U"; "switch" -> "Nintendo Switch"
            "genesis", "megadrive", "md" -> by("Sega Mega Drive", "Sega Genesis", "Sega Mega Drive")
            "segacd", "megacd" -> by("Sega Mega-CD", "Sega CD", "Sega Mega-CD")
            "sega32x" -> by("Sega Mega Drive 32X", "Sega Genesis 32X", "Sega Super 32X")
            "mastersystem", "sms" -> by("Sega Master System", "Sega Master System", "Sega Mark III")
            "gamegear", "gg" -> "Sega Game Gear"; "saturn" -> "Sega Saturn"; "dreamcast", "dc" -> "Sega Dreamcast"; "sg1000", "segasg1000" -> "Sega SG-1000"
            "pcengine", "pce", "tg16" -> by("PC Engine", "TurboGrafx-16", "PC Engine")
            "pcenginecd", "tgcd" -> by("PC Engine CD-ROM²", "TurboGrafx-CD", "PC Engine CD-ROM²")
            "supergrafx" -> "PC Engine SuperGrafx"
            "psx", "ps1" -> "PlayStation"; "ps2" -> "PlayStation 2"; "ps3" -> "PlayStation 3"; "psp" -> "PlayStation Portable"; "psvita", "vita" -> "PlayStation Vita"
            "neogeo" -> "Neo Geo"; "neogeocd" -> "Neo Geo CD"; "ngp" -> "Neo Geo Pocket"; "ngpc" -> "Neo Geo Pocket Color"
            "arcade", "fbneo", "mame", "cps1", "cps2", "cps3" -> "Arcade"
            "atari2600" -> "Atari 2600"; "atari7800" -> "Atari 7800"; "lynx" -> "Atari Lynx"; "jaguar" -> "Atari Jaguar"
            "wonderswan", "ws" -> "WonderSwan"; "wsc", "wonderswancolor" -> "WonderSwan Color"; "3do" -> "3DO"; "xbox" -> "Xbox"
            else -> systemOf(rom)
        }
    }

    /** The system of a game file, by its folder (ES-DE / Cocoon names); null unknown. */
    fun systemOf(rom: String?): String? {
        val dir = rom?.substringBeforeLast('/', "")?.substringAfterLast('/')?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return when (dir) {
            "nes", "famicom" -> "NES"; "snes", "sfc", "superfamicom" -> "SNES"; "n64" -> "N64"; "gb" -> "Game Boy"; "gbc" -> "Game Boy Color"
            "gba" -> "GBA"; "nds" -> "DS"; "3ds", "n3ds" -> "3DS"; "gc", "gamecube" -> "GameCube"; "wii" -> "Wii"; "wiiu" -> "Wii U"; "switch" -> "Switch"
            "psx", "ps1" -> "PlayStation"; "ps2" -> "PS2"; "psp" -> "PSP"; "psvita" -> "PS Vita"
            "genesis", "megadrive", "md" -> "Mega Drive"; "mastersystem", "sms" -> "Master System"; "gamegear", "gg" -> "Game Gear"
            "segacd", "megacd" -> "Mega-CD"; "sega32x" -> "32X"; "saturn" -> "Saturn"; "dreamcast", "dc" -> "Dreamcast"
            "pcengine", "pce", "tg16" -> "PC Engine"; "neogeo" -> "Neo Geo"; "arcade", "mame", "fbneo" -> "Arcade"
            "atari2600" -> "Atari 2600"; "lynx" -> "Lynx"; "ngp", "ngpc" -> "Neo Geo Pocket"; "wonderswan", "wsc" -> "WonderSwan"
            else -> if (dir.length <= 4) dir.uppercase() else null
        }
    }

    /** The background chosen: the style's own, or the game's hero (blurred or as it is) darkened. */
    internal fun backdrop(root: FrameLayout, svc: HugminnService, pal: Palette, m: Mode, g: Game) {
        root.background = Look.ground(svc, pal)
        val back = get(svc, m, "back")
        if (back == "design") return
        root.addView(art(svc, g.rom, listOf("hero", "fanart"), ImageView.ScaleType.CENTER_CROP).apply {
            if (back == "blur" && android.os.Build.VERSION.SDK_INT >= 31) setRenderEffect(android.graphics.RenderEffect.createBlurEffect(40f, 40f, android.graphics.Shader.TileMode.CLAMP))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(View(svc).apply { setBackgroundColor(if (back == "blur") 0x8C000000.toInt() else 0xB3000000.toInt()) }, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // ---------------------------------------------------------------- upper screen

    fun top(svc: HugminnService, pal: Palette, m: Mode, b: Box, old: Game, new: Game, animate: Boolean = true): View =
        if (m == Mode.RUNE) Rune.top(svc, pal, b, old, new, animate) else topClassic(svc, pal, m, b, old, new, animate)

    private fun topClassic(svc: HugminnService, pal: Palette, m: Mode, b: Box, old: Game, new: Game, animate: Boolean): View = FrameLayout(svc).apply {
        val g = if (m == Mode.SHOWCASE) old else new
        backdrop(this, svc, pal, m, g)
        val pixel = Look.pixel(svc)
        // one layout each now (Michel 17.12.): Showcase the library page, Spotlight the card
        val layout = if (m == Mode.SHOWCASE) "library" else "card"
        val kinds = imageKinds(get(svc, m, "image"))
        val size = when (get(svc, m, "size")) { "s" -> 0.8f; "l" -> 1.2f; else -> 1f }
        val showcase = m == Mode.SHOWCASE
        val hint = if (!on(svc, m, "hint")) null
            else if (showcase) t("pausiert · Auswahl auf dem unteren Bildschirm", "paused · choose on the lower screen")
            else null
        // the big pause sign sits in the middle of a scene (hero, fanart); on a cover or without a picture a small one goes with the hint
        val bigPause = pauseMark(svc, b.px(16f)).apply { visibility = View.GONE }
        val smallPause = pauseMark(svc, b.px(6f)).apply { visibility = if (showcase) View.VISIBLE else View.GONE }
        fun picture(dark: Boolean = showcase): FrameLayout = FrameLayout(svc).apply {
            background = Look.shape(svc, pixel, pal.tile, b.u * 3)
            clipToOutline = true
            addView(art(svc, g.rom, kinds, ImageView.ScaleType.CENTER_CROP) { k ->
                if (showcase && k != "cover") { bigPause.visibility = View.VISIBLE; smallPause.visibility = View.GONE }
            }, FrameLayout.LayoutParams(MATCH, MATCH))
            if (dark) addView(View(svc).apply { setBackgroundColor(0x33000000) }, FrameLayout.LayoutParams(MATCH, MATCH))
            if (showcase) addView(bigPause, FrameLayout.LayoutParams(b.px(16f), b.px(16f), Gravity.CENTER))
            if (get(svc, m, "extra") == "icon") addView(art(svc, g.rom, listOf("icon", "cover"), ImageView.ScaleType.CENTER_CROP).apply {
                background = Look.shape(svc, pixel, pal.tile, b.u * 1.5f); clipToOutline = true
            }, FrameLayout.LayoutParams(b.px(13f), b.px(13f), Gravity.TOP or Gravity.START).apply { setMargins(b.px(2.5f), b.px(2.5f), 0, 0) })
        }
        val hasPic = kinds.isNotEmpty()
        val info = text(svc, "", 3.8f, pal.onSurfaceVariant, false, b, 2)
        // a hint row: small pause sign (when no scene shows it) + the hint
        fun hintRow(center: Boolean, short: String? = null): View? {
            if (hint == null && !showcase) return null
            return LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL or (if (center) Gravity.CENTER_HORIZONTAL else Gravity.START)
                addView(smallPause, LinearLayout.LayoutParams(b.px(6f), b.px(6f)))
                if (hint != null) addView(text(svc, short ?: hint, 3.6f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(2f) })
                else addView(text(svc, t("pausiert", "paused"), 3.6f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(2f) })
            }
        }
        // Spotlight: the running game, closed on start – a bar below (or one line in Band)
        val strip = !showcase && on(svc, m, "strip")
        fun stripView(w: Int): View {
            val stripH = b.px(13f)
            return LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Look.shape(svc, pixel, pal.tile, b.u * 3)
                setPadding(b.px(2f), b.px(1.5f), b.px(3f), b.px(1.5f))
                addView(art(svc, old.rom, listOf("icon", "cover"), ImageView.ScaleType.CENTER_CROP).apply {
                    background = rounded(0x33FFFFFF, b.u * 2); clipToOutline = true
                    if (old.rom == null) runCatching { setImageDrawable(svc.packageManager.getApplicationIcon(old.pkg)) }
                }, LinearLayout.LayoutParams(stripH - b.px(3f), stripH - b.px(3f)))
                addView(LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(b.px(3f), 0, 0, 0)
                    addView(text(svc, old.name ?: t("Laufendes Spiel", "Running game"), 4f, pal.onSurface, true, b))
                    addView(text(svc, t("⏸ pausiert · wird beim Start beendet", "⏸ paused · closed on start"), 3.3f, 0xFFFFB74D.toInt(), false, b))
                }, LinearLayout.LayoutParams(0, WRAP, 1f))
            }.also { it.layoutParams = LinearLayout.LayoutParams(w, stripH).apply { topMargin = b.px(3f) } }
        }
        // Spotlight's status: start, last played, play time
        fun startBar(): LinearLayout {
            val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            val acc = accent(svc, pal)
            row.addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = Look.shape(svc, pixel, acc, b.u * 2)
                setPadding(b.px(3f), b.px(1.5f), b.px(4f), b.px(1.5f))
                addView(text(svc, "▶", 3.6f, onColor(acc), true, b))
                addView(text(svc, t("Starten", "Start"), 4.2f, onColor(acc), true, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(2f) })
            })
            if (on(svc, m, "time")) {
                fun stat(label: String): TextView {
                    val v = text(svc, "", 4f, pal.onSurface, false, b)
                    row.addView(LinearLayout(svc).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(b.px(6f), 0, 0, 0)
                        addView(text(svc, label.uppercase(), 2.7f, pal.onSurfaceVariant, true, b)); addView(v)
                    })
                    return v
                }
                val last = stat(t("Zuletzt gespielt", "Last played"))
                val total = stat(t("Spielzeit", "Play time"))
                fun fill() {
                    val st = g.rom?.let { CocoonSync.statsOfRom(svc, it, 0) { fill() } }
                    last.text = when { st == null -> "–"; st.first > 0 -> t("Heute", "Today"); st.third > 0 -> t("Diese Woche", "This week"); st.second > 0 -> t("Früher", "Earlier"); else -> t("Noch nie", "Never") }
                    val min = st?.second ?: 0
                    total.text = if (min >= 60) "${min / 60} h ${min % 60} min" else t("$min Minuten", "$min minutes")
                }
                fill()
            }
            return row
        }
        val block: View
        when (layout) {
            "shelf" -> {
                // Spotlight, shelf: the box large in the middle, the logo and details below, the running game at the foot
                val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(b.px(4f), b.px(4f), b.px(4f), b.px(3f)) }
                if (hasPic) col.addView(boxView(svc, pal, m, b, g, (b.w * 0.6f).toInt(), (b.h * 0.5f * size).toInt()), LinearLayout.LayoutParams(WRAP, WRAP))
                col.addView(logoOrName(svc, pal, m, b, g, 6.5f, 1, true), LinearLayout.LayoutParams((b.w * 0.6f).toInt(), b.px(16f)).apply { topMargin = b.px(3f) })
                infoLine(svc, m, g, false, info)
                info.gravity = Gravity.CENTER
                col.addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1f) })
                col.addView(View(svc), LinearLayout.LayoutParams(1, 0, 1f))
                if (strip) col.addView(stripView((b.w * 0.6f).toInt()))
                block = col
            }
            "card", "store" -> {
                // Spotlight, card / store: the box on the left, logo, details and the start bar beside it;
                // store: a darkened scene of the game behind it all
                val store = layout == "store"
                val cardW = (b.w * 0.9f).toInt()
                val cardH = (b.h * 0.66f).toInt()
                val card = FrameLayout(svc).apply {
                    background = Look.shape(svc, pixel, pal.surfaceHigh, b.u * 4); clipToOutline = true; elevation = b.u * 2
                    if (store) {
                        addView(art(svc, g.rom, listOf("hero", "fanart", "screenshot"), ImageView.ScaleType.CENTER_CROP), FrameLayout.LayoutParams(MATCH, MATCH))
                        addView(View(svc).apply { setBackgroundColor(0x99000000.toInt()) }, FrameLayout.LayoutParams(MATCH, MATCH))
                    }
                    val pad = b.px(4f)
                    addView(LinearLayout(svc).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(pad, pad, pad, pad)
                        if (hasPic) addView(boxView(svc, pal, m, b, g, (cardW * 0.36f * size).toInt(), cardH - 2 * pad), LinearLayout.LayoutParams(WRAP, WRAP))
                        addView(LinearLayout(svc).apply {
                            orientation = LinearLayout.VERTICAL; setPadding(if (hasPic) b.px(5f) else 0, 0, 0, 0)
                            addView(logoAt(svc, pal, m, b, g, (cardW * 0.46f).toInt(), (cardH * 0.34f).toInt(), Gravity.CENTER_VERTICAL or Gravity.START, 7f, store), LinearLayout.LayoutParams(MATCH, (cardH * 0.36f).toInt()))
                            infoLine(svc, m, g, false, info, withTime = false)
                            if (store) info.setTextColor(0xDDFFFFFF.toInt())
                            addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1f) })
                            addView(startBar(), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(4f) })
                        }, LinearLayout.LayoutParams(0, WRAP, 1f))
                    }, FrameLayout.LayoutParams(MATCH, MATCH))
                }
                block = LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    addView(card, LinearLayout.LayoutParams(cardW, cardH))
                    if (strip) addView(stripView(cardW))
                }
            }
            "library" -> {
                // the picture set in from the edges with round corners, only the pause sign on it; below it the logo on
                // one side and, beside it behind a thin line, status, play time and details (Michel 17.12.)
                val left = get(svc, m, "logoside") != "right"
                val withInfo = on(svc, m, "info") || on(svc, m, "time") || on(svc, m, "hint")
                val side = b.px(5f)
                val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setPadding(side, b.px(5f), side, b.px(3f)) }
                val head = FitFirst(svc).apply { background = Look.shape(svc, pixel, pal.tile, b.u * 3); clipToOutline = true }
                if (hasPic) head.addView(ratioArt(svc, g.rom, kinds, (b.h * 0.56f * size).toInt()) { k ->
                    if (k != "cover") { bigPause.visibility = View.VISIBLE; smallPause.visibility = View.GONE }
                }, FrameLayout.LayoutParams(MATCH, WRAP))
                else head.minimumHeight = (b.h * 0.3f).toInt()
                // no pause sign on the picture: "Pausiert" below says it (Michel 17.12.)
                col.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
                val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
                val logoW = if (withInfo) 0.4f else 1f
                val logo = logoAt(svc, pal, m, b, g, (b.w * 0.4f).toInt(), (b.h * 0.2f).toInt(),
                    Gravity.CENTER_VERTICAL or (if (!withInfo) Gravity.CENTER_HORIZONTAL else if (left) Gravity.START else Gravity.END), 7f, false)
                val logoLp = LinearLayout.LayoutParams(0, (b.h * 0.22f).toInt(), logoW)
                val infoCol = LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL
                    val status = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
                    status.addView(LinearLayout(svc).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        background = Look.shape(svc, pixel, pal.tile, b.u * 2)
                        setPadding(b.px(3f), b.px(1.5f), b.px(4f), b.px(1.5f))
                        addView(pauseMark(svc, b.px(5f)), LinearLayout.LayoutParams(b.px(5f), b.px(5f)))
                        addView(text(svc, t("Pausiert", "Paused"), 4.2f, pal.onSurface, true, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(2f) })
                    })
                    if (on(svc, m, "time")) {
                        val total = text(svc, "", 4f, pal.onSurface, false, b)
                        status.addView(LinearLayout(svc).apply {
                            orientation = LinearLayout.VERTICAL; setPadding(b.px(5f), 0, 0, 0)
                            addView(text(svc, t("SPIELZEIT", "PLAY TIME"), 2.7f, pal.onSurfaceVariant, true, b)); addView(total)
                        })
                        fun fill() {
                            val min = CocoonSync.statsOf(svc, g.pkg) { fill() }?.second ?: 0
                            total.text = if (min >= 60) "${min / 60} h ${min % 60} min" else t("$min Minuten", "$min minutes")
                        }
                        fill()
                    }
                    addView(status, LinearLayout.LayoutParams(MATCH, WRAP))
                    infoLine(svc, m, g, true, info, null, withTime = false)
                    addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) })
                    if (on(svc, m, "hint")) addView(text(svc, t("Auswahl auf dem unteren Bildschirm", "Choose on the lower screen"), 3.4f, pal.onSurfaceVariant, false, b),
                        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(0.5f) })
                }
                val line = View(svc).apply { setBackgroundColor(pal.outline) }
                val lineLp = LinearLayout.LayoutParams(maxOf(1, svc.dp(1)), (b.h * 0.16f).toInt()).apply { marginStart = b.px(4f); marginEnd = b.px(4f) }
                if (!withInfo) row.addView(logo, logoLp)
                else if (left) { row.addView(logo, logoLp); row.addView(line, lineLp); row.addView(infoCol, LinearLayout.LayoutParams(0, WRAP, 0.6f)) }
                else { row.addView(infoCol, LinearLayout.LayoutParams(0, WRAP, 0.6f)); row.addView(line, lineLp); row.addView(logo, logoLp) }
                col.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(3f) })
                block = col
            }
            "band" -> {
                // a wide picture on top, the logo on a plate across its lower edge, the details below
                val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(b.px(5f), b.px(4f), b.px(5f), b.px(3f)) }
                // the picture whole (its own proportions), the logo on its lower edge over a soft shade – no box
                val head = FitFirst(svc).apply { background = Look.shape(svc, pixel, pal.tile, b.u * 3); clipToOutline = true }
                if (hasPic) {
                    head.addView(ratioArt(svc, g.rom, kinds, (b.h * 0.6f * size).toInt()) { k ->
                        if (showcase && k != "cover") { bigPause.visibility = View.VISIBLE; smallPause.visibility = View.GONE }
                    }, FrameLayout.LayoutParams(MATCH, WRAP))
                    head.addView(shade(svc, Gravity.BOTTOM), FrameLayout.LayoutParams(MATCH, MATCH))
                    if (showcase) head.addView(bigPause, FrameLayout.LayoutParams(b.px(16f), b.px(16f), Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { topMargin = b.px(6f) })
                } else head.minimumHeight = b.px(20f)
                head.addView(logoAt(svc, pal, m, b, g, (b.w * 0.42f).toInt(), (b.h * 0.18f).toInt(), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 6.5f, hasPic),
                    FrameLayout.LayoutParams(MATCH, MATCH).apply { setMargins(b.px(4f), b.px(3f), b.px(4f), b.px(3f)) })
                col.addView(head, LinearLayout.LayoutParams(MATCH, WRAP))
                infoLine(svc, m, g, showcase, info, if (!showcase && strip) t("ersetzt ${old.name ?: t("das laufende Spiel", "the running game")} (pausiert)", "replaces ${old.name ?: "the running game"} (paused)") else null)
                info.gravity = Gravity.CENTER
                col.addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2.5f) })
                hintRow(true)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1.5f) }) }
                block = col
            }
            "split" -> if (showcase) {
                // the picture on the left, logo and details on the right
                val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(b.px(5f), b.px(5f), b.px(5f), b.px(5f)) }
                if (hasPic) row.addView(picture(), LinearLayout.LayoutParams((b.w * 0.48f * size).toInt(), (b.h * 0.8f).toInt()))
                // the logo in the middle of the right half (Michel 17.12.), the details centred below it
                val side = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(if (hasPic) b.px(5f) else 0, 0, 0, 0) }
                side.addView(logoOrName(svc, pal, m, b, g, 6.5f, 3, true), LinearLayout.LayoutParams(MATCH, b.px(24f)))
                infoLine(svc, m, g, true, info)
                info.gravity = Gravity.CENTER
                side.addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(3f) })
                hintRow(true, t("pausiert · Auswahl unten", "paused · choose below"))?.let { side.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(4f) }) }
                row.addView(side, LinearLayout.LayoutParams(0, MATCH, 1f))
                block = row
            } else {
                // Store: the hero darkened as a card, the cover and the logo in front of it
                val cardW = (b.w * 0.86f).toInt()
                val cardH = (b.h * 0.56f * size).toInt().coerceAtMost((b.h * 0.7f).toInt())
                val card = FrameLayout(svc).apply {
                    background = Look.shape(svc, pixel, pal.surfaceHigh, b.u * 4); clipToOutline = true; elevation = b.u * 2
                    if (hasPic) { addView(art(svc, g.rom, kinds.filter { it != "cover" }.ifEmpty { kinds }, ImageView.ScaleType.CENTER_CROP), FrameLayout.LayoutParams(MATCH, MATCH))
                        addView(View(svc).apply { setBackgroundColor(0x80000000.toInt()) }, FrameLayout.LayoutParams(MATCH, MATCH)) }
                    val pad = b.px(4f)
                    addView(LinearLayout(svc).apply {
                        gravity = Gravity.CENTER_VERTICAL; setPadding(pad, pad, pad, pad)
                        val side = cardH - 2 * pad
                        addView(art(svc, g.rom, listOf("cover", "icon"), ImageView.ScaleType.CENTER_CROP).apply {
                            background = Look.shape(svc, pixel, pal.tile, b.u * 2.5f); clipToOutline = true
                            if (g.rom == null) runCatching { setImageDrawable(svc.packageManager.getApplicationIcon(g.pkg)) }
                        }, LinearLayout.LayoutParams((side * 0.8f).toInt(), side))
                        addView(LinearLayout(svc).apply {
                            orientation = LinearLayout.VERTICAL; setPadding(b.px(5f), 0, 0, 0)
                            addView(logoOrName(svc, pal, m, b, g, 7f, 2, false, if (hasPic) 0xFFFFFFFF.toInt() else pal.onSurface), LinearLayout.LayoutParams(MATCH, (side * 0.45f).toInt()))
                            infoLine(svc, m, g, false, info)
                            if (hasPic) info.setTextColor(0xDDFFFFFF.toInt())
                            addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(2f) })
                        }, LinearLayout.LayoutParams(0, WRAP, 1f))
                    }, FrameLayout.LayoutParams(MATCH, MATCH))
                }
                block = LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    addView(card, LinearLayout.LayoutParams(cardW, cardH))
                    if (strip) addView(stripView(cardW))
                }
            }
            else -> if (showcase) {
                // framed in the middle: the picture, the logo below it, the details and the hint
                val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(b.px(4f), b.px(4f), b.px(4f), b.px(3f)) }
                if (hasPic) {
                    // the picture whole, in its own proportions
                    val pw = (b.w * 0.56f * size).toInt()
                    col.addView(FitFirst(svc).apply {
                        background = Look.shape(svc, pixel, pal.tile, b.u * 3); clipToOutline = true
                        addView(ratioArt(svc, g.rom, kinds, (b.h * 0.5f).toInt()) { k -> if (k != "cover") { bigPause.visibility = View.VISIBLE; smallPause.visibility = View.GONE } }, FrameLayout.LayoutParams(MATCH, WRAP))
                        addView(View(svc).apply { setBackgroundColor(0x33000000) }, FrameLayout.LayoutParams(MATCH, MATCH))
                        addView(bigPause, FrameLayout.LayoutParams(b.px(16f), b.px(16f), Gravity.CENTER))
                        if (get(svc, m, "extra") == "icon") addView(art(svc, g.rom, listOf("icon", "cover"), ImageView.ScaleType.CENTER_CROP).apply {
                            background = Look.shape(svc, pixel, pal.tile, b.u * 1.5f); clipToOutline = true
                        }, FrameLayout.LayoutParams(b.px(13f), b.px(13f), Gravity.TOP or Gravity.START).apply { setMargins(b.px(2.5f), b.px(2.5f), 0, 0) })
                    }, LinearLayout.LayoutParams(pw, WRAP))
                }
                col.addView(logoOrName(svc, pal, m, b, g, 6.5f, 1, true), LinearLayout.LayoutParams((b.w * 0.7f).toInt(), b.px(13f)).apply { topMargin = b.px(3f) })
                infoLine(svc, m, g, true, info)
                info.gravity = Gravity.CENTER
                col.addView(info, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1.5f) })
                hintRow(true)?.let { col.addView(it, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = b.px(1.5f) }) }
                block = col
            } else {
                // Card: the hero as a card, the logo on a shade along its lower edge, the details beside it
                val cardW = (b.w * 0.8f * size).toInt().coerceAtMost((b.w * 0.92f).toInt())
                val cardH = (b.h * 0.56f * size).toInt().coerceAtMost((b.h * 0.7f).toInt())
                val card = FrameLayout(svc).apply {
                    background = Look.shape(svc, pixel, pal.surfaceHigh, b.u * 4); clipToOutline = true; elevation = b.u * 2
                    // the picture whole in its own proportions, a soft shade at its foot instead of a grey box
                    if (hasPic) { addView(ratioArt(svc, g.rom, kinds, cardH), FrameLayout.LayoutParams(MATCH, WRAP)); addView(shade(svc, Gravity.BOTTOM), FrameLayout.LayoutParams(MATCH, MATCH)) }
                    else minimumHeight = cardH / 2
                    val shadeH = (cardH * 0.36f).toInt()
                    addView(LinearLayout(svc).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(b.px(4f), b.px(1.5f), b.px(4f), b.px(1.5f))
                        addView(logoOrName(svc, pal, m, b, g, 6.5f, 1, false, if (hasPic) 0xFFFFFFFF.toInt() else pal.onSurface), LinearLayout.LayoutParams(0, MATCH, 1.3f))
                        infoLine(svc, m, g, false, info)
                        info.gravity = Gravity.END or Gravity.CENTER_VERTICAL
                        if (hasPic) info.setTextColor(0xDDFFFFFF.toInt())
                        addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
                    }, FrameLayout.LayoutParams(MATCH, shadeH, Gravity.BOTTOM))
                }
                block = LinearLayout(svc).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    addView(card, LinearLayout.LayoutParams(cardW, WRAP))
                    if (strip) addView(stripView(cardW))
                }
            }
        }
        addView(block, FrameLayout.LayoutParams(MATCH, MATCH))
        // Spotlight: the new game comes in (slides from the right, fades, or simply is there)
        if (!showcase && animate) when (get(svc, m, "anim")) {
            "slide" -> { block.translationX = b.w.toFloat(); block.post { block.animate().translationX(0f).setDuration(380).setInterpolator(android.view.animation.DecelerateInterpolator(1.6f)).start() } }
            "fade" -> { block.alpha = 0f; block.post { block.animate().alpha(1f).setDuration(300).start() } }
        }
    }

    // ---------------------------------------------------------------- settings on the lower screen

    /** The settings of the view, on the lower screen (gear or Start); every change shows above at once. */
    class Panel(val view: View, val onKey: (Int) -> Unit)

    fun panel(svc: HugminnService, pal: Palette, b: Box, changed: () -> Unit, switched: () -> Unit, close: () -> Unit): Panel {
        val pixel = Look.pixel(svc)
        val m = mode(svc)
        val acc = accent(svc, pal)
        val list = settings(m)
        val pad = b.px(4f)
        val root = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(pal.surface); setPadding(pad, pad, pad, b.px(2.5f)) }
        root.addView(LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(text(svc, t("Ansicht anpassen · ${name(m)}", "Adjust the view · ${name(m)}"), 5.2f, pal.onSurface, true, b), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(Glyphs.chip(svc, svc.prefs, pal, KeyEvent.KEYCODE_BUTTON_L1, maxOf(16, (b.px(5f) / svc.resources.displayMetrics.density).toInt())))
            addView(text(svc, name(next(m)), 3.4f, pal.onSurfaceVariant, false, b), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = b.px(1.5f); marginEnd = b.px(1.5f) })
            addView(Glyphs.chip(svc, svc.prefs, pal, KeyEvent.KEYCODE_BUTTON_R1, maxOf(16, (b.px(5f) / svc.resources.displayMetrics.density).toInt())))
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        val scroll = android.widget.ScrollView(svc).apply { isVerticalScrollBarEnabled = false }
        val rows = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(rows)
        root.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { topMargin = b.px(2.5f) })
        val rowH = b.px(11f)
        val values = ArrayList<TextView>()
        val boxes = ArrayList<View>()
        var sel = 0
        fun mark() {
            boxes.forEachIndexed { i, v ->
                v.background = Look.shape(svc, pixel, pal.tile, b.u * 2.5f, if (i == sel) maxOf(2, svc.dp(2)) else 0, if (i == sel) acc else 0)
            }
            boxes.getOrNull(sel)?.let { v -> scroll.post { scroll.smoothScrollTo(0, (v.top - rowH).coerceAtLeast(0)) } }
        }
        fun refresh() { list.forEachIndexed { i, st -> values[i].text = "◀ ${valueLabel(svc, m, st)} ▶" } }
        fun change(i: Int, dir: Int) {
            if (i == list.size) { reset(svc, m); refresh(); changed(); return }
            step(svc, m, list[i], dir); refresh(); changed()
        }
        list.forEachIndexed { i, st ->
            val v = text(svc, "", 4f, acc, true, b)
            values += v
            val row = LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(b.px(3.5f), 0, b.px(3.5f), 0)
                addView(text(svc, st.label, 4f, pal.onSurface, false, b), LinearLayout.LayoutParams(0, WRAP, 1f))
                addView(v)
                isClickable = true; setOnClickListener { sel = i; mark(); change(i, 1) }
            }
            boxes += row
            rows.addView(row, LinearLayout.LayoutParams(MATCH, rowH).apply { if (i > 0) topMargin = b.px(1.5f) })
        }
        val resetRow = LinearLayout(svc).apply {
            gravity = Gravity.CENTER; isClickable = true
            addView(text(svc, t("Zurücksetzen", "Reset"), 4f, pal.onSurfaceVariant, true, b))
            setOnClickListener { sel = list.size; mark(); change(list.size, 1) }
        }
        boxes += resetRow
        rows.addView(resetRow, LinearLayout.LayoutParams(MATCH, rowH).apply { topMargin = b.px(1.5f) })
        root.addView(legend(svc, pal, b, listOf(KeyEvent.KEYCODE_BUTTON_A to t("ändern", "change"), KeyEvent.KEYCODE_BUTTON_B to t("fertig", "done"))), LinearLayout.LayoutParams(MATCH, b.px(7f)).apply { topMargin = b.px(1.5f) })
        refresh(); mark()
        return Panel(root) { code ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> { sel = (sel - 1).coerceAtLeast(0); mark() }
                KeyEvent.KEYCODE_DPAD_DOWN -> { sel = (sel + 1).coerceAtMost(list.size); mark() }
                KeyEvent.KEYCODE_DPAD_LEFT -> change(sel, -1)
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> change(sel, 1)
                KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1 -> switched()
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_START -> close()
            }
        }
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

    fun bottom(svc: HugminnService, pal: Palette, m: Mode, b: Box, old: Game, new: Game, tx: Texts, gear: () -> Unit, act: (Int) -> Unit): Bottom {
        val pixel = Look.pixel(svc)
        val acc = accent(svc, pal)
        val options = arrayOfNulls<Option>(3)
        val note = text(svc, "", 3.4f, pal.onSurfaceVariant, false, b, 1).apply { visibility = View.GONE }
        val pad = b.px(5f)
        val other = name(next(m))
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
            root.addView(legend(svc, pal, b, listOf(KeyEvent.KEYCODE_BUTTON_START to t("Ansicht", "View"), KeyEvent.KEYCODE_BUTTON_SELECT to other)), LinearLayout.LayoutParams(MATCH, b.px(7f)))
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
            root.addView(legend(svc, pal, b, listOf(KeyEvent.KEYCODE_BUTTON_START to t("Ansicht", "View"), KeyEvent.KEYCODE_BUTTON_SELECT to other)), LinearLayout.LayoutParams(MATCH, b.px(7f)).apply { topMargin = b.px(1.5f) })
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
        // the gear in the top right corner: the view's settings (Start does the same)
        val frame = FrameLayout(svc)
        frame.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
        frame.addView(IconView(svc, IconView.Kind.GEAR, maxOf(18, (b.px(5.5f) / svc.resources.displayMetrics.density).toInt())).apply {
            setColor(pal.onSurfaceVariant); isClickable = true; setOnClickListener { gear() }
            setPadding(b.px(2f), b.px(2f), b.px(2f), b.px(2f))
        }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, b.px(1f), b.px(1f), 0) })
        return Bottom(frame, mark, note)
    }
}
