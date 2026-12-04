package io.github.ninte86hl.hugminn

import android.accessibilityservice.AccessibilityService
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** An app in Hugminn's own switcher: package and (if known) Android's task id. */
data class RecentApp(val pkg: String, val taskId: Int, val hist: History.Entry? = null)

/**
 * Pictures of the apps as they looked when last seen, taken by Hugminn itself (Android does not hand
 * out its own task snapshots). Kept in memory and as small JPEGs in the cache folder.
 */
object Snapshots {
    private val mem = HashMap<String, Bitmap>()
    @Volatile private var lastShot = 0L

    private fun file(ctx: Context, pkg: String) = File(File(ctx.cacheDir, "snaps").apply { mkdirs() }, "$pkg.jpg")

    /** Apps without a stored picture: not looked for again on every frame (that slowed the switcher down). */
    private val missing = HashSet<String>()

    /** The game each picture shows (emulators): after a game change the old picture is not shown any more. */
    private val gameOf = HashMap<String, String>()
    private fun gameFile(ctx: Context, pkg: String) = File(File(ctx.cacheDir, "snaps").apply { mkdirs() }, "$pkg.game")

    private fun stale(ctx: Context, pkg: String): Boolean {
        val now = GameTitle.titles[pkg] ?: return false
        val was = gameOf.getOrPut(pkg) { runCatching { gameFile(ctx, pkg).readText() }.getOrDefault("") }
        // pictures from before games were noted (or of another game) are not trusted
        return was != now
    }

    fun get(ctx: Context, pkg: String): Bitmap? = synchronized(mem) {
        if (stale(ctx, pkg)) return@synchronized null
        mem[pkg] ?: if (pkg in missing) null else {
            val f = file(ctx, pkg)
            (if (f.exists()) runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull() else null)?.also { mem[pkg] = it } ?: run { missing += pkg; null }
        }
    }

    fun remove(ctx: Context, pkg: String) {
        synchronized(mem) { mem.remove(pkg) }
        runCatching { file(ctx, pkg).delete() }
    }

    /** Screenshot of the screen as it is now, stored for [pkg]; [then] runs on the main thread in any case. */
    fun capture(svc: HugminnService, pkg: String, display: Int = Display.DEFAULT_DISPLAY, then: (() -> Unit)? = null) {
        val now = SystemClock.uptimeMillis()
        // Android allows about one screenshot per second
        if (now - lastShot < 1050) { Glyphs.note("bild $pkg #$display übersprungen (zu kurz nach dem letzten)"); then?.invoke(); return }
        lastShot = now
        var done = false
        val finish = { if (!done) { done = true; then?.invoke() } }
        // never keep the user waiting for long
        svc.ui.postDelayed({ finish() }, 260)
        try {
            svc.takeScreenshot(display, svc.mainExecutor, object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val hw = runCatching { Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace) }.getOrNull()
                    val small = hw?.let { b ->
                        val w = 640
                        val h = (b.height * w / b.width.toFloat()).toInt().coerceAtLeast(1)
                        runCatching { Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), w, h, true) }.getOrNull()
                    }
                    result.hardwareBuffer.close()
                    Glyphs.note("bild $pkg #$display " + if (small != null) "ok ${small.width}x${small.height}" else "leer (hw=${hw != null})")
                    if (small != null) {
                        val game = GameTitle.titles[pkg] ?: ""
                        synchronized(mem) { mem[pkg] = small; missing -= pkg; gameOf[pkg] = game }
                        thread { runCatching { gameFile(svc, pkg).writeText(game) } }
                        thread { runCatching { file(svc, pkg).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) } } }
                    }
                    finish()
                }

                override fun onFailure(errorCode: Int) { Glyphs.note("bild $pkg #$display fehlgeschlagen: Code $errorCode"); finish() }
            })
        } catch (t: Throwable) {
            Glyphs.note("bild $pkg #$display Fehler: $t")
            finish()
        }
    }
}

/**
 * Hugminn's own game switcher (Muninn): a carousel of the recently used apps with their last picture.
 * Android's recents view is not involved at all, so nothing of it can show through.
 */
class OwnSwitcher(private val svc: HugminnService) {
    var isOpen = false
        private set
    var closedAt = 0L
        private set
    private var wm = svc.getSystemService(WindowManager::class.java)
    /** The main screen's window manager: the layout always goes by the main screen (see [Displays.fitted]). */
    private val mainWm = svc.getSystemService(WindowManager::class.java)
    /** What is in the window manager: the root itself, or on another screen a frame that scales it. */
    private var window: View? = null
    private var otherScreen = false
    private var root: FrameLayout? = null
    private var carousel: Carousel? = null
    private var bar: LinearLayout? = null
    /** Dual-screen handhelds: the second screen's window (name, hints, shortcuts) and its window manager. */
    private var lower: LinearLayout? = null
    private var lowerWm: WindowManager? = null
    private lateinit var pal: Palette
    private var apps: List<RecentApp> = emptyList()
    private var sel = 0
    /** Opened by the swipe gesture: Android's recents view lies underneath and must be left properly. */
    private var fromSwipe = false
    /** App that was in front when the switcher opened (null: home screen). */
    private var fromPkg: String? = null
    private var menu: List<Pair<String, () -> Unit>>? = null
    val menuOpen get() = menu != null || help != null
    private var menuSel = 0
    /** -1: the cards have the D-pad; 0…: the button in the bar below that ▼ moved to. */
    private var barFocus = -1
    /** The bar's buttons as drawn last: what each one does (A on the focused one runs it). */
    private var barActs: List<() -> Unit> = emptyList()

    /** What reading Android's task list found (for feedback reports). */
    @Volatile var diag = ""

    /** Recently used apps, newest first; updated as apps come to the front and from Android's task list. */
    private var known: MutableList<RecentApp> = mutableListOf()

    private val hat = HatInput(svc.ui) { code -> runCatching { if (svc.comboMode) svc.comboKey(KeyEvent(KeyEvent.ACTION_DOWN, code)) else key(code) }.onFailure { Crash.note(svc, it) } }

    /** An app came to the front: it moves to the start of the list. */
    fun touch(pkg: String) {
        synchronized(this) {
            val id = known.firstOrNull { it.pkg == pkg }?.taskId ?: -1
            known.removeAll { it.pkg == pkg }
            known.add(0, RecentApp(pkg, id))
        }
    }

    /**
     * Console view: after the open apps the history (last 20 games and apps), each game its own card –
     * also other games of an emulator that is open with another one.
     */
    /** Emulators in Android's list without a game (closed, or RetroArch without a core): shown as apps, their game as an inactive card. */
    @Volatile private var idlePkgs: Set<String> = emptySet()

    private fun withHistory(list: List<RecentApp>): List<RecentApp> {
        if (!svc.prefs.switcherConsole) return list
        val running = list.map { it.pkg }.toSet()
        val playing = running - idlePkgs
        val extra = History.all(svc).filter { e ->
            // the same game as the one running (paths differ: /storage/… vs. /mnt/…): by its file name
            if (e.isGame) !(e.pkg in playing && GameTitle.romPaths[e.pkg]?.substringAfterLast('/') == e.rom?.substringAfterLast('/'))
            else e.pkg !in running && runCatching { svc.packageManager.getApplicationInfo(e.pkg, 0) }.isSuccess
        }.map { RecentApp(it.pkg, -1, it) }
        return list + extra
    }

    fun taskOf(pkg: String): Int = synchronized(this) { known.firstOrNull { it.pkg == pkg }?.taskId ?: -1 }

    /** Reads Android's task list (root) in the background. */
    /** Android's list read again and shown at once (a closed game turns into its inactive card); the selection stays put. */
    private fun reloadShown() = refresh { rebuildShown() }
    private var cardsTop = 0
    private var cardsTopList = 0

    private fun rebuildShown() {
        if (!isOpen) return
        val keep = sel
        val all = withHistory(synchronized(this) { known.toList() })
        if (cat != 0) { allApps = all; apps = filtered(all) } else apps = all
        sel = keep.coerceIn(0, (apps.size - 1).coerceAtLeast(0))
        carousel?.set(apps, sel, animate = false)
        applyHero(); renderBar()
        Glyphs.note("switcher: Liste neu (${apps.size} Karten)")
    }


    fun refresh(then: (() -> Unit)? = null) {
        thread {
            val list = loadTasks()
            // only trust Android's list if it could be read (otherwise keep what Hugminn has seen)
            if (list != null) synchronized(this) { known = list.toMutableList() }
            then?.let { svc.ui.post(it) }
        }
    }

    /**
     * Android's recent tasks, newest first. Each task is read as a whole block of the dump, and its app
     * is taken from the activity it really runs (realActivity / the start intent), not its affinity.
     */
    private fun loadTasks(): List<RecentApp>? {
        val out = Root.execLong("dumpsys activity recents | grep -E 'Recent #|realActivity=|cmp=|dat='") ?: run { diag = "Taskliste: keine Antwort"; return null }
        val starts = Regex("""\* Recent #\d+: Task\{\S+ #(\d+)[^\n]*""").findAll(out).toList()
        if (starts.isEmpty()) { diag = "Taskliste: nicht lesbar"; return null }
        val launchable = Apps.labels(svc).values.toSet()
        val res = mutableListOf<RecentApp>()
        val skipped = mutableListOf<String>()
        val data = mutableListOf<Pair<String, String?>>()
        starts.forEachIndexed { i, m ->
            val block = out.substring(m.range.first, if (i + 1 < starts.size) starts[i + 1].range.first else out.length)
            val head = m.value
            val type = Regex("""type=(\w+)""").find(head)?.groupValues?.get(1)
            if (type != null && type != "standard" && type != "undefined") return@forEachIndexed
            val id = m.groupValues[1].toIntOrNull() ?: -1
            val pkg = Regex("""realActivity=\{?([\w.]+)/""").find(block)?.groupValues?.get(1)
                ?: Regex("""cmp=([\w.]+)/""").find(block)?.groupValues?.get(1)
                ?: Regex("""I=([\w.]+)/""").find(head)?.groupValues?.get(1)
                ?: Regex("""A=\d+:([\w.]+)""").find(head)?.groupValues?.get(1)
                ?: return@forEachIndexed
            if (Apps.isHome(svc, pkg)) return@forEachIndexed
            // Hugminn's helper screens (black pause screen, Wi-Fi password) are not apps to switch to;
            // Hugminn itself counts only with its settings open
            if (pkg == svc.packageName && !block.contains("MainActivity")) return@forEachIndexed
            // apps without their own launcher icon (e.g. a gallery opened from elsewhere) count too;
            // only system parts without a window of their own are left out
            if (pkg !in launchable && (pkg == "com.android.systemui" || pkg.startsWith("com.android.permissioncontroller") ||
                    runCatching { svc.packageManager.getApplicationInfo(pkg, 0) }.isFailure)) { skipped += pkg; return@forEachIndexed }
            if (res.none { it.pkg == pkg }) {
                res += RecentApp(pkg, id)
                data += pkg to Regex("""dat=(\S+)""").find(block)?.groupValues?.get(1)
            }
        }
        // the game titles need a few more root calls: in the background, the list is shown at once
        // just quit with Select+Start: no longer running, even while it is still being closed
        val quitting = res.map { it.pkg }.filter { ShortcutFeedback.closing(it) }.toSet()
        svc.ui.post { carousel?.idle = (carousel?.idle.orEmpty() + quitting) }
        thread {
            // closed apps stay in Android's list: those (and RetroArch without a game) lose the "running" mark – first, it's quick
            val pkgs = res.map { it.pkg }.distinct()
            val alive = Root.execLong("for p in ${pkgs.joinToString(" ") { Root.quote(it) }}; do pidof \"\$p\" >/dev/null && echo \"\$p\"; done; echo END", 4_000)
                ?.lines()?.map { it.trim() }?.takeIf { "END" in it }?.toSet()
            // closed: no "running" mark; RetroArch without a game still runs (mark stays) but counts as emulator, not game
            val closed = if (alive == null) quitting else quitting + pkgs.filter { p -> p !in alive }
            val idle = closed + pkgs.filter { p -> alive != null && p in alive && RetroArch.isRa(p) && !GameTitle.raCore(p) }
            if (pkgs.any { RetroArch.isRa(it) }) Glyphs.note("switcher: RetroArch meldet: ${RetroArch.status() ?: "keine Antwort"}")
            Glyphs.note("switcher: läuft=${alive?.minus("END")?.joinToString() ?: "?"} · geschlossen=${closed.joinToString()} · ohne Spiel=${(idle - closed).joinToString()}")
            svc.ui.post {
                carousel?.idle = closed
                // something stopped or started meanwhile: the game cards and categories follow at once
                if (idle != idlePkgs) { idlePkgs = idle; if (isOpen) rebuildShown() }
            }
            runCatching { GameTitle.update(svc, data) }
            // the games are known now: a category follows (an emulator in its menu moves to Emulators)
            svc.ui.post { if (isOpen && cat != 0) rebuildShown() }
            svc.ui.post { renderTitle(); renderLower(); carousel?.invalidate(); applyHero() } }
        diag = "Taskliste: ${starts.size} Tasks, ${res.size} Apps: ${res.joinToString { it.pkg }}" +
            (if (skipped.isNotEmpty()) "\nÜbergangen: ${skipped.distinct().joinToString()}" else "")
        return res
    }

    fun open(swipe: Boolean, display: Int = android.view.Display.DEFAULT_DISPLAY) {
        Displays.snapshot(svc, svc, "Switcher")
        if (isOpen) return
        CocoonMute.on(svc, "switcher")
        wm = Displays.wmFor(svc, display)
        otherScreen = display != android.view.Display.DEFAULT_DISPLAY
        shownDisplay = display
        isOpen = true
        HugminnService.overlayOpened?.let { cb -> svc.ui.post { cb("switcher") } }
        fromSwipe = swipe
        val front = svc.windowPkg // from the window events: no waiting for the app in front
        fromPkg = if (swipe) svc.foregroundPkg?.takeIf { svc.appRecentlyInFront() }
            else if (front == null || Apps.isHome(svc, front)) null else svc.foregroundPkg
        // without root there is no task list: the usage history is the best guess (with root it would
        // bring back apps that are long closed)
        if (known.isEmpty() && !Root.available()) Apps.recentPackages(svc).filter { it != svc.packageName && !Apps.isHome(svc, it) && it in Apps.labels(svc).values }
            .take(12).forEach { p -> known += RecentApp(p, -1) }
        fromPkg?.let { touch(it) }
        val show = {
            if (isOpen) {
                // the category chosen last time stays
                cat = svc.getSharedPreferences("switcher", 0).getInt("cat", 0); allApps = emptyList()
                apps = withHistory(synchronized(this) { known.toList() }.let { l ->
                    val f = fromPkg
                    if (f != null && l.any { it.pkg == f }) listOf(l.first { it.pkg == f }) + l.filter { it.pkg != f } else l
                })
                if (cat != 0) { allApps = apps; apps = filtered(apps) }
                sel = 0
                build()
                // the report button on top of the switcher (added later, it would lie under it)
                val shownOn = shownDisplay
                svc.ui.postDelayed({ if (isOpen) FeedbackBubble.place(svc, shownOn) }, 400)
                markScreens()
                // complete the list with Android's tasks (ids for switching, apps opened elsewhere)
                refresh {
                    if (!isOpen) return@refresh
                    val cur = apps.getOrNull(sel)?.pkg
                    apps = withHistory(synchronized(this) { known.toList() }.let { l ->
                        // keep the app in front first even if Android lists it differently
                        val f = fromPkg
                        if (f != null && l.firstOrNull()?.pkg != f && l.any { it.pkg == f }) listOf(l.first { it.pkg == f }) + l.filter { it.pkg != f } else l
                    })
                    if (cat != 0) { allApps = apps; apps = filtered(apps) }
                    sel = apps.indexOfFirst { it.pkg == cur && it.hist == null }.takeIf { it >= 0 } ?: 0
                    carousel?.set(apps, sel, animate = false)
                    applyHero()
                    renderBar()
                    markScreens()
                }
            }
        }
        // the picture of the current app first (before Hugminn covers it)
        // Android's current list first (at most ~0.45 s), so no app that was closed elsewhere shows up
        var shown = false
        val once = { if (!shown) { shown = true; show() } }
        val afterList = {
            // swipe: Android's view is already on screen, cover it at once (the list follows right after)
            if (Root.available() && !swipe) {
                thread {
                    val list = loadTasks()
                    if (list != null) synchronized(this) {
                        known = list.toMutableList()
                        fromPkg?.let { f -> if (known.none { it.pkg == f }) fromPkg = null }
                    }
                    svc.ui.post { once() }
                }
                svc.ui.postDelayed({ once() }, 450)
            } else once()
        }
        val f = fromPkg
        // cover the app with a black screen so it pauses (and goes quiet) while the switcher is open
        // music and videos keep playing: pausing them would only break the flow
        // (not when the switcher lies alone on the other screen: the game stays visible and playable up there)
        val pauseIt = { if (isOpen && !otherScreen && fromPkg != null && svc.prefs.pauseInSwitcher && !Media.playsIn(svc, fromPkg)) PauseActivity.hold(svc, "switcher") }
        // two screens: only photograph the top screen for the app if it really lies there – an app on the
        // lower screen with the focus would get a picture of the top screen; it keeps its last picture
        val onTopScreen = f != null && (Displays.second(svc) == null || svc.topAppOn(android.view.Display.DEFAULT_DISPLAY) == f)
        if (f != null && !swipe && onTopScreen) Snapshots.capture(svc, f) { pauseIt(); afterList() } else { pauseIt(); afterList() }
        // two screens: the app on the lower screen gets a fresh picture too (a second later: Android allows
        // one screenshot per second) – not when the Control Center lies over it
        Displays.second(svc)?.let { other ->
            val low = svc.topAppOn(other.id)
            if (low != null && !svc.comboMode) svc.ui.postDelayed({ if (isOpen && !svc.comboMode) Snapshots.capture(svc, low, other.id) { carousel?.invalidate() } }, 1_100)
        }
    }

    /** Switcher + Control Center on two screens: the one the buttons work in is clear, the other one dimmed. */
    fun look(active: Boolean) {
        val r = root ?: return
        r.animate().cancel()
        r.alpha = 1f
        r.foreground = null
        // no extra frame: the active one shows its selection and the button hints, the other one neither
        carousel?.marked = active
        bar?.visibility = if (active) View.VISIBLE else View.INVISIBLE
    }

    private var shownDisplay = android.view.Display.DEFAULT_DISPLAY

    fun close(back: Boolean) {
        if (!isOpen) return
        CocoonMute.off(svc, "switcher")
        svc.ui.postDelayed({ if (!isOpen) FeedbackBubble.place(svc, FeedbackBubble.home(svc)) }, 300)
        isOpen = false
        svc.ui.post { svc.comboClosed() }
        closedAt = SystemClock.uptimeMillis()
        hat.stop()
        menu = null
        barFocus = -1
        help = null
        val r = root
        root = null
        carousel = null
        heroView = null
        heroFor = null
        titleView = null
        bar = null
        // removed at once: a fade-out left a ghost of the cards over the home screen
        (window ?: r)?.let { runCatching { wm.removeViewImmediate(it) } }
        window = null
        closeLower()
        val under = recentsUnder
        recentsUnder = false
        if (back && (fromSwipe || under)) {
            // Android's recents view is still underneath: back into the app, or home
            val f = fromPkg
            if (f != null) bring(apps.firstOrNull { it.pkg == f } ?: RecentApp(f, -1)) else svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            PauseActivity.release(svc, "switcher", 400)
        } else PauseActivity.release(svc, "switcher", if (back) 0 else 500)
    }

    /** Brings an app (its existing task) to the front. */
    private fun bring(a: RecentApp) {
        // a paused player stays paused (Prime Video would start again by itself)
        thread { runCatching { Media.keepPaused(svc, a.pkg) } }
        var moved = false
        if (a.taskId > 0) moved = runCatching {
            svc.getSystemService(ActivityManager::class.java).moveTaskToFront(a.taskId, 0)
            true
        }.getOrDefault(false)
        val launch = svc.packageManager.getLaunchIntentForPackage(a.pkg)
        if (!moved) launch?.let { svc.startApp(it.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)) }
        // check: if the app did not come up, ask the system shell (root) to start it
        svc.ui.postDelayed({
            if (svc.foregroundPkg != a.pkg && launch?.component != null && Root.available()) {
                Root.run("am start -n ${launch.component!!.flattenToShortString()} -f 0x10200000")
            }
        }, 450)
    }

    private fun openSelected() {
        val a = apps.getOrNull(sel) ?: return
        a.hist?.let { startFromHistory(it); return }
        val same = !fromSwipe && !recentsUnder && a.pkg == fromPkg
        // back into a game: its companion screen comes back too (if ⌂ had let the launcher through)
        CocoonArt.undismiss(svc)
        close(back = false)
        // the app is already underneath: just uncover it
        if (same) { PauseActivity.release(svc, "switcher", 0); return }
        // a game's emulator that was closed meanwhile (Android still lists it): started again with its last game,
        // the way it was started (to the front alone would open it without a game)
        val last = if (Apps.typeOf(a.pkg) == AppType.APP) null
            else History.all(svc).filter { it.pkg == a.pkg && it.isGame }.maxByOrNull { it.at }
        if (last == null) { Glyphs.note("switcher: ${a.pkg} nach vorne"); bring(a); return }
        thread {
            val alive = !Root.exec("pidof ${Root.quote(a.pkg)}", 2_000).isNullOrBlank()
            Glyphs.note("switcher: ${a.pkg} ${if (alive) "läuft – nach vorne" else "geschlossen – neu mit ${last.title}"}")
            svc.ui.post { if (alive) bring(a) else startFromHistory(last, closeFirst = false) }
        }
    }

    /** A card from the history: start the game (asked about if its emulator has another one open) or open the app. */
    private fun startFromHistory(e0: History.Entry, closeFirst: Boolean = true) {
        if (closeFirst) close(back = false)
        if (!e0.isGame) { svc.packageManager.getLaunchIntentForPackage(e0.pkg)?.let { svc.startApp(it) }; return }
        // RetroArch without a known core: RetroArch's own history knows it
        if (RetroArch.isRa(e0.pkg) && e0.core == null && e0.rom != null) {
            thread { val c = RetroArch.coreFromHistory(e0.pkg, e0.rom); svc.ui.post { startFromHistory(e0.copy(core = c ?: "?"), closeFirst = false) } }
            return
        }
        val e = if (e0.core == "?") e0.copy(core = null) else e0
        if (!History.canStart(e) || !Root.available()) {
            Glyphs.note("verlauf: ${e.title} nicht startbar (Core=${e.core}, Start=${e.component})")
            Notice.show(svc, t("Spiel kann von hier nicht gestartet werden", "This game can't be started from here")); return
        }
        // the new game's picture and name until it's there
        if (!RetroArch.isRa(e.pkg) || Root.exec("pidof ${Root.quote(e.pkg)}", 1_000).isNullOrBlank())
            LaunchCover.showArt(svc, e.pkg, e.rom!!, e.title ?: e.rom.substringAfterLast('/'))
        thread {
            val alive = !Root.exec("pidof ${Root.quote(e.pkg)}", 2_000).isNullOrBlank()
            if (alive && RetroArch.isRa(e.pkg)) { svc.ui.post { LaunchGuard.askSwitch(svc, e.pkg, e) }; return@thread }
            // another emulator still open (in its menu, or a rest of the last game): closed first –
            // a running one takes no new game file (Dolphin opened its old state and went back)
            if (alive) {
                Glyphs.note("verlauf: ${e.pkg} läuft noch – erst schließen, dann ${e.title}")
                Root.execLong("am force-stop ${Root.quote(e.pkg)}", 5_000)
                Thread.sleep(400)
            }
            val r = History.start(svc, e)
            Glyphs.note("verlauf: starte ${e.title} in ${e.pkg} → $r")
            svc.ui.post {
                if (r == "OK") {
                    GameTitle.setKnown(e.pkg, e.rom!!, e.title ?: e.rom.substringAfterLast('/'))
                    if (alive && RetroArch.isRa(e.pkg)) CocoonSync.switched(svc, e.pkg, e.rom)
                    History.addGame(svc, e.copy(at = System.currentTimeMillis()))
                    CocoonArt.launching(svc, e.pkg)
                } else if (r == "NOGRANT") Notice.show(svc, t("Bitte den ROM-Ordner freigeben: Einstellungen → Game Switcher", "Please grant the ROM folder: Settings → Game Switcher"))
                else Notice.show(svc, t("Spiel konnte nicht gestartet werden", "Could not start the game"))
            }
        }
    }

    private fun closeSelected() {
        val a = apps.getOrNull(sel) ?: return
        // a history card: out of the history
        a.hist?.let { e ->
            History.remove(svc, e)
            // a game card gone: its emulator stays as an inactive card under Emulators (unless it is open anyway)
            if (e.isGame && apps.none { it.pkg == e.pkg && it.hist == null }) History.addEmulator(svc, e.pkg)
            apps = apps.filter { it !== a }
            sel = sel.coerceAtMost((apps.size - 1).coerceAtLeast(0))
            carousel?.set(apps, sel, animate = true)
            applyHero(); renderBar()
            return
        }
        if (Hotkeys.isPinned(svc, a.pkg)) {
            Notice.show(svc, t("Angeheftet – lösen über Optionen", "Pinned – unpin in Options"), corner = true)
            return
        }
        if (!Root.available()) {
            svc.startApp(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
            close(back = false)
            return
        }
        // RetroArch: clean quit (saves), if its network commands are on; otherwise as before
        if (RetroArch.isRa(a.pkg)) { raQuit(a, fallback = true); return }
        dropCard(a)
    }

    /**
     * RetroArch: QUIT over its network commands, then the card goes. Only for the game in front – in the
     * background Android pauses RetroArch and it reads no commands (and starting it again would reload).
     */
    private fun raQuit(a: RecentApp, fallback: Boolean = false) {
        // RetroArch without a game (no core loaded): nothing to save – closed at once like any other app
        Thread {
            val game = !svc.prefs.raFastQuit && runCatching { GameTitle.raCore(a.pkg) }.getOrDefault(true)
            svc.ui.post {
                if (game) raQuitGame(a, fallback)
                else {
                    Glyphs.note("switcher: RetroArch ohne Spiel – gleich geschlossen")
                    Thread { Root.execLong("am force-stop ${Root.quote(a.pkg)}", 5_000) }.start()
                    dropCard(a)
                }
            }
        }.start()
    }

    private fun raQuitGame(a: RecentApp, fallback: Boolean) {
        // the card goes at once (the game counts as closed from now on); the quitting itself happens in the
        // background, under the switcher. RetroArch only takes its quit keys while it is in front: there it goes,
        // and the switcher lets the keys through meanwhile (no focus).
        val wasFront = svc.windowPkg == a.pkg && (a.pkg == fromPkg && !fromSwipe && !recentsUnder)
        synchronized(this) { known.removeAll { it.pkg == a.pkg } }
        if (a.pkg == fromPkg) fromPkg = null
        apps = apps.filter { it.pkg != a.pkg || it.hist != null }
        sel = sel.coerceAtMost((apps.size - 1).coerceAtLeast(0))
        carousel?.set(apps, sel, animate = true)
        applyHero(); renderBar()
        if (isOpen) focusable(false)
        // silent while it saves and closes (it plays on for a moment once the pause screen is gone)
        Thread { Root.execNow("appops set ${Root.quote(a.pkg)} PLAY_AUDIO ignore") }.start()
        PauseActivity.release(svc, "switcher", 0)
        if (!wasFront) bring(a)
        Notice.debug(svc, t("RetroArch wird beendet …", "Quitting RetroArch …"))
        Thread {
            Thread.sleep(if (wasFront) 300 else 1_200)
            RetroArch.quit(svc, a.pkg, display = svc.lastScreenOf[a.pkg] ?: android.view.Display.DEFAULT_DISPLAY) { ok ->
                if (isOpen) focusable(true)
                // sound back on for its next start
                Thread { Root.exec("appops set ${Root.quote(a.pkg)} PLAY_AUDIO allow", 3_000) }.start()
                if (ok || fallback) {
                    // the process is gone (or has to go anyway): its card in Android's recents too
                    removeTask(a)
                    Snapshots.remove(svc, a.pkg)
                    Notice.debug(svc, if (ok) t("RetroArch sauber beendet", "RetroArch quit cleanly") else t("RetroArch hat nicht reagiert – geschlossen", "RetroArch did not respond – closed"))
                    // the game comes back at once as an inactive card (from the history)
                    svc.ui.postDelayed({ if (isOpen) reloadShown() }, 300)
                } else Notice.show(svc, t("Spiel konnte nicht beendet werden", "Could not close the game"), corner = true)
            }
        }.start()
    }

    /** The switcher's window takes the focus (normal) or lets it to the app under it (while Hugminn quits it). */
    private fun focusable(on: Boolean) {
        // with the Control Center on the other screen: that one too
        if (svc.comboMode) runCatching { svc.controlCenter.focusable(on) }
        val w = window ?: return
        (w.layoutParams as? WindowManager.LayoutParams)?.let { lp ->
            lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { wm.updateViewLayout(w, lp) }
        }
    }

    private fun dropCard(a: RecentApp) {
        // a normal app wiped away: out of the history too (else it came back as a "recent" card)
        if (a.hist?.isGame != true && Apps.typeOf(a.pkg) == AppType.APP)
            History.all(svc).filter { !it.isGame && it.pkg == a.pkg }.forEach { History.remove(svc, it) }
        // only this card: the emulator's games in the history stay (all of RetroArch's games share its package)
        val live = a.hist == null
        if (cat != 0) allApps = allApps.filter { if (live) !(it.pkg == a.pkg && it.hist == null) else it !== a }
        removeTask(a)
        Snapshots.remove(svc, a.pkg)
        synchronized(this) { known.removeAll { it.pkg == a.pkg } }
        if (a.pkg == fromPkg) fromPkg = null
        apps = apps.filter { if (live) !(it.pkg == a.pkg && it.hist == null) else it !== a }
        sel = sel.coerceAtMost((apps.size - 1).coerceAtLeast(0))
        carousel?.set(apps, sel, animate = true)
        renderBar()
        // a game closed: it comes back as an inactive card (from the history) a moment later
        if (live && Apps.typeOf(a.pkg) != AppType.APP) svc.ui.postDelayed({ if (isOpen) reloadShown() }, 900)
    }

    /**
     * The app in front on each screen, from the window list – instant, no root (the root task list made
     * every move wait behind other root work). package → display.
     */
    private fun frontApps(): Map<String, Int> {
        val other = Displays.second(svc) ?: return emptyMap()
        val m = LinkedHashMap<String, Int>()
        svc.topAppOn(android.view.Display.DEFAULT_DISPLAY)?.let { m[it] = android.view.Display.DEFAULT_DISPLAY }
        svc.topAppOn(other.id)?.let { if (it !in m) m[it] = other.id }
        return m
    }

    /** Android's recents view was opened underneath (to remove cards): leave it like after a swipe. */
    private var recentsUnder = false
    /** The apps of the switcher, newest first (Control Center: "last played"). */
    fun recentPackages(): List<String> = synchronized(this) { known.map { it.pkg } }

    /** What removing apps did (for feedback reports). */
    @Volatile var removeDiag = ""

    private fun removeTaskCode(): Int? = runCatching {
        Class.forName("android.app.IActivityTaskManager\$Stub").getDeclaredField("TRANSACTION_removeTask").apply { isAccessible = true }.getInt(null)
    }.getOrNull()

    private fun stillListed(pkg: String) = loadTasks()?.any { it.pkg == pkg }

    /**
     * Ends the app and removes its card from Android's recents view as well: first through the system
     * (root), checked against Android's list; if the card is still there, Hugminn removes it in
     * Android's own view, hidden behind the switcher.
     */
    private fun removeTask(a: RecentApp) {
        thread {
            val id = a.taskId.takeIf { it > 0 } ?: loadTasks()?.firstOrNull { it.pkg == a.pkg }?.taskId ?: -1
            val log = StringBuilder("${a.pkg} (Task $id):")
            if (id > 0) {
                val code = removeTaskCode()
                if (code != null) log.append(" service call $code → ${Root.exec("service call activity_task $code i32 $id")}")
                else log.append(" (Android 16)")
                if (stillListed(a.pkg) == true) log.append(" | am stack remove → ${Root.exec("am stack remove $id 2>&1")}")
            }
            Root.exec("am force-stop ${a.pkg}")
            val still = stillListed(a.pkg) == true
            log.append(if (still) " → noch in Androids Liste, entferne in Androids Ansicht" else " → entfernt")
            removeDiag = (removeDiag + "\n" + log).takeLast(1500)
            if (still) svc.ui.post { dismissInRecents(Apps.label(svc, a.pkg)) }
        }
    }

    /** Opens Android's recents view under the switcher and swipes the app's card away there. */
    private fun dismissInRecents(label: String) {
        if (!isOpen) return
        recentsUnder = true
        if (findPanel() == null) svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        var tries = 0
        val look = object : Runnable {
            override fun run() {
                if (!isOpen) return
                val card = findPanel()?.let { p -> (0 until p.childCount).mapNotNull { p.getChild(it) } }
                    ?.firstOrNull { it.contentDescription?.toString() == label }
                if (card != null) {
                    val dismiss = card.actionList.firstOrNull {
                        it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS.id ||
                            it.label?.toString()?.contains(Regex("schließen|close|dismiss|entfernen", RegexOption.IGNORE_CASE)) == true
                    }
                    val ok = dismiss != null && card.performAction(dismiss.id)
                    removeDiag += "\nAndroids Ansicht: Karte \"$label\" ${if (ok) "entfernt" else "gefunden, aber nicht entfernbar (${card.actionList.joinToString { it.label?.toString() ?: it.id.toString() }})"}"
                } else if (++tries < 20) svc.ui.postDelayed(this, 100)
                else removeDiag += "\nAndroids Ansicht: Karte \"$label\" nicht gefunden"
            }
        }
        svc.ui.postDelayed(look, 250)
    }

    private fun findPanel(): AccessibilityNodeInfo? {
        for (r in svc.roots()) {
            r.findAccessibilityNodeInfosByViewId("${r.packageName}:id/overview_panel").firstOrNull()?.let { return it }
        }
        return null
    }

    private fun openMenu() {
        val a = apps.getOrNull(sel) ?: return
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (Apps.typeOf(a.pkg) != AppType.APP && Hotkeys.list(svc, a.pkg).isNotEmpty())
            items += t("Tastenkürzel", "Shortcuts") to { showHelp(a.pkg) }
        val pinned = Hotkeys.isPinned(svc, a.pkg)
        items += (if (pinned) t("Lösen", "Unpin") else t("Anheften", "Pin")) to {
            Hotkeys.setPinned(svc, a.pkg, !pinned)
            Notice.show(svc, if (!pinned) t("Angeheftet – wird nicht mehr geschlossen", "Pinned – no longer closed") else t("Gelöst", "Unpinned"), corner = true)
            renderBar()
        }
        items += tr("App-Info") to {
            close(back = false)
            svc.startApp(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
        }
        if (Root.available() && apps.size > 1) items += tr("Alle anderen schließen") to {
            val keep = Hotkeys.pinned(svc)
            apps.filter { it.pkg != a.pkg && it.pkg !in keep }.forEach { o ->
                removeTask(o)
                Snapshots.remove(svc, o.pkg)
                synchronized(this) { known.removeAll { it.pkg == o.pkg } }
            }
            apps = apps.filter { it.pkg == a.pkg || it.pkg in keep }
            sel = apps.indexOfFirst { it.pkg == a.pkg }.coerceAtLeast(0)
            carousel?.set(apps, sel, animate = true)
        }
        menu = items
        menuSel = 0
        renderBar()
    }

    // ---------- input ----------

    fun onKey(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) key(e.keyCode)
        return true
    }

    private fun key(code: Int) {
        if (help != null) {
            if (code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_BUTTON_X || code == KeyEvent.KEYCODE_BUTTON_A) hideHelp()
            return
        }
        val m = menu
        if (m != null) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {}
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_BUTTON_L1 -> menuSel = (menuSel - 1).coerceAtLeast(0)
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_BUTTON_R1 -> menuSel = (menuSel + 1).coerceAtMost(m.lastIndex)
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    val run = m.getOrNull(menuSel)?.second
                    menu = null
                    renderBar()
                    run?.invoke()
                    return
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_X -> menu = null
            }
            renderBar()
            return
        }
        // ▼ moves into the bar of buttons, ◀ ▶ pick one there, A presses it, ▲ goes back to the cards
        if (barFocus >= 0) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { barFocus = (barFocus - 1).coerceAtLeast(0); renderBar(); return }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { barFocus = (barFocus + 1).coerceAtMost((barActs.size - 1).coerceAtLeast(0)); renderBar(); return }
                KeyEvent.KEYCODE_DPAD_UP -> { barFocus = -1; carousel?.marked = true; renderBar(); return }
                KeyEvent.KEYCODE_DPAD_DOWN -> return
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { barActs.getOrNull(barFocus)?.invoke(); return }
            }
        } else if ((code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) && carousel?.vertical == true &&
            carousel?.neighbour(if (code == KeyEvent.KEYCODE_DPAD_DOWN) 1 else -1, sel)?.let { n -> jump(n); true } == true) {
            return
        } else if (code == KeyEvent.KEYCODE_DPAD_DOWN && barActs.isNotEmpty() && (svc.prefs.switcherConsole || lower != null)) {
            barFocus = barActs.indexOf(resumeAct).takeIf { it >= 0 } ?: 0
            carousel?.marked = false
            renderBar(); return
        }
        when (code) {
            // grid: ◀ ▶ stay in the row (no jumping to the next row); elsewhere along the line
            KeyEvent.KEYCODE_DPAD_LEFT -> if (carousel?.isGrid == true) carousel?.sideways(-1, sel)?.let { jump(it) } else move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (carousel?.isGrid == true) carousel?.sideways(1, sel)?.let { jump(it) } else move(1)
            // the category: Start (L1/R1 belong to the Control Center's pages)
            KeyEvent.KEYCODE_BUTTON_START -> category(1)
            KeyEvent.KEYCODE_BUTTON_SELECT -> nextView()
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> openSelected()
            // north closes/removes (pressed less often – no removing by mistake), west opens the options
            KeyEvent.KEYCODE_BUTTON_Y -> closeSelected()
            KeyEvent.KEYCODE_BUTTON_X -> openMenu()
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> close(back = true)
        }
    }

    // ---------- categories (L1/R1): all · games · apps ----------

    private var cat = 0
    private var allApps: List<RecentApp> = emptyList()

    // an emulator without a game counts as an app
    // a running emulator is a game card only while a game is known to run in it (its menu: Emulators)
    private fun isGameCard(a: RecentApp) = a.hist?.isGame == true ||
        (a.hist == null && Apps.typeOf(a.pkg) != AppType.APP && a.pkg !in idlePkgs && GameTitle.titles[a.pkg] != null)

    /** An emulator without a game: running in its menu, or an inactive emulator card. */
    private fun isEmuCard(a: RecentApp) = !isGameCard(a) && Apps.typeOf(a.pkg) != AppType.APP

    // categories: 0 all · 1 games · 2 emulators · 3 apps
    private fun filtered(list: List<RecentApp>): List<RecentApp> = when (cat) {
        1 -> list.filter { isGameCard(it) }
        2 -> list.filter { isEmuCard(it) }
        3 -> list.filter { !isGameCard(it) && !isEmuCard(it) }
        else -> list
    }

    private fun catName() = when (cat) { 1 -> t("Spiele", "Games"); 2 -> t("Emulatoren", "Emulators"); 3 -> t("Apps", "Apps"); else -> t("Alle", "All") }

    private fun category(d: Int) {
        // always from the full list (Android's tasks + history) – a filtered list as the base lost the other kinds
        val all = withHistory(synchronized(this) { known.toList() })
        allApps = all
        cat = ((cat + d) % 4 + 4) % 4
        svc.getSharedPreferences("switcher", 0).edit().putInt("cat", cat).apply()
        val cur = apps.getOrNull(sel)
        apps = filtered(all)
        sel = apps.indexOfFirst { it.pkg == cur?.pkg && it.hist?.rom == cur.hist?.rom }.takeIf { it >= 0 } ?: 0
        carousel?.set(apps, sel, animate = true)
        applyHero(); renderBar()
    }

    // ---------- views (Select): 2D carousel · 3D cover flow · grid · list ----------

    private fun nextView() {
        val c = carousel ?: return
        if (!c.console) return
        c.view = (c.view + 1) % 4
        svc.getSharedPreferences("switcher", 0).edit().putInt("view", c.view).apply()
        c.set(apps, sel, animate = false)
        renderBar()
    }

    private fun jump(n: Int) {
        if (n == sel || n !in apps.indices) return
        sel = n
        carousel?.set(apps, sel, animate = true)
        applyHero()
        renderBar()
    }

    /** Two screens: each card shows whether its app lies on the top or the bottom screen. */
    private fun markScreens() {
        // no longer shown (the cards stay calm); kept for later
        if (true) return
        val other = Displays.second(svc) ?: return
        // apps behind the launcher (Cocoon covers both screens): the screen they were last seen on
        carousel?.screenOf = (svc.lastScreenOf + frontApps()).mapValues { if (it.value == other.id) 2 else 1 }
    }

    private fun move(d: Int) {
        // endless: past the last card it goes on with the first (and the other way round)
        val sz = apps.size.coerceAtLeast(1)
        val n = ((sel + d) % sz + sz) % sz
        if (n == sel) return
        sel = n
        carousel?.set(apps, sel, animate = true)
        applyHero()
        renderBar()
    }

    // ---------- shortcut help ----------

    private var help: View? = null

    /** A card with the emulator's shortcuts, drawn with the controller's button symbols. */
    private fun showHelp(pkg: String) {
        val r = root ?: return
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(svc.dp(24), svc.dp(18), svc.dp(24), svc.dp(16))
            background = Look.shape(svc, Look.pixel(svc), pal.surfaceHigh, svc.dp(24).toFloat())
            elevation = svc.dp(12).toFloat()
        }
        val head = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(svc).apply { setImageDrawable(Apps.icon(svc, pkg)) }, LinearLayout.LayoutParams(svc.dp(32), svc.dp(32)))
        head.addView(text(Apps.label(svc, pkg) + " · " + t("Tastenkürzel", "Shortcuts"), 18f, pal.onSurface, bold = true).apply { setPadding(svc.dp(12), 0, 0, 0) })
        card.addView(head)
        val rows = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; setPadding(0, svc.dp(12), 0, svc.dp(8)) }
        for ((act, keys) in Hotkeys.list(svc, pkg)) {
            val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, svc.dp(5), 0, svc.dp(5)) }
            val chips = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            keys.forEachIndexed { i, k ->
                if (i > 0) chips.addView(text(if (k == KeyEvent.KEYCODE_DPAD_RIGHT) "/" else "+", 14f, pal.onSurfaceVariant).apply { setPadding(svc.dp(6), 0, svc.dp(6), 0) })
                chips.addView(Glyphs.chip(svc, svc.prefs, pal, k, 26))
            }
            row.addView(chips, LinearLayout.LayoutParams(svc.dp(150), LinearLayout.LayoutParams.WRAP_CONTENT))
            row.addView(text(act.label, 15f, pal.onSurface), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            rows.addView(row)
        }
        card.addView(rows)
        val note = if (Hotkeys.mode(svc, pkg) == Hotkeys.Mode.COMMON)
            t("Gängige Belegung (Select als Hotkey) – im Emulator kann sie anders eingestellt sein. Anpassen: Hugminn-Einstellungen → Tastenkürzel.",
                "Common layout (Select as hotkey) – the emulator may be set up differently. Change: Hugminn settings → Shortcuts.")
        else t("Eigene Belegung aus den Hugminn-Einstellungen.", "Own layout from Hugminn's settings.")
        card.addView(text(note, 12f, pal.onSurfaceVariant).apply { maxLines = 3 })
        card.addView(LinearLayout(svc).apply {
            gravity = Gravity.END; setPadding(0, svc.dp(10), 0, 0)
            addView(hint(KeyEvent.KEYCODE_BUTTON_B, tr("Zurück")))
        })
        val w = (r.width * 0.55f).toInt().coerceAtLeast(svc.dp(420))
        r.addView(card, FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        help = card
    }

    private fun hideHelp() {
        help?.let { root?.removeView(it) }
        help = null
    }

    // ---------- views ----------

    private fun build() {
        pal = Palette(svc)
        val m = mainWm.currentWindowMetrics
        val statusH = m.windowInsets.getInsets(android.view.WindowInsets.Type.statusBars()).top.takeIf { it > 0 } ?: svc.dp(24)
        val mode = svc.prefs.statusBar
        val r = object : FrameLayout(svc) {
            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = hat.onMotion(event) || super.dispatchGenericMotionEvent(event)
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                // left behind by a close that went wrong: remove it instead of swallowing keys
                if (!isOpen || root !== this) { runCatching { wm.removeViewImmediate(window ?: this) }; return false }
                if (svc.comboMode) { svc.comboKey(Glyphs.logical(event)); return true }
                if (event.action == KeyEvent.ACTION_DOWN) runCatching { key(Glyphs.logical(event.keyCode)) }.onFailure { Crash.note(svc, it) }
                return true
            }
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) svc.comboFocus(cc = false)
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            background = Look.ground(svc, pal)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val top = if (mode == StatusBar.HIDDEN) 0 else statusH
        if (mode == StatusBar.OVERLAY) r.addView(StatusBand(svc, pal, "Muninn · Game Switcher"), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, statusH))
        val barH = svc.dp(76)
        val c = Carousel(svc, pal,
            onTap = { i -> if (i == sel) openSelected() else { sel = i; carousel?.set(apps, sel, true); applyHero(); renderBar() } },
            onScroll = { i -> sel = i; carousel?.set(apps, sel, true); applyHero(); renderBar() },
            onSwipeUp = { i -> sel = i; closeSelected() },
        )
        // header like the Control Center's: "Muninn · Game Switcher", clock and battery on the right
        val headH = svc.dp(50)
        val head = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(28), svc.dp(14), svc.dp(28), 0)
        }
        head.addView(text("Muninn", 20f, 0xFF2F7DF0.toInt(), bold = true)) // blue, like its shortcut icon
        // on a picture the grey texts of the ground would drown: they take the full text colour there
        val picture = Backdrop.active(svc)
        val onGround = if (picture) pal.onSurface else pal.onSurfaceVariant
        head.addView(text("  ·  Game Switcher", 15f, onGround), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (mode != StatusBar.OVERLAY) {
            val bm = svc.getSystemService(android.os.BatteryManager::class.java)
            val pct = bm?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (pct >= 0) head.addView(text("$pct %", 14f, onGround).apply { setPadding(0, 0, svc.dp(14), 0) })
            head.addView(android.widget.TextClock(svc).apply {
                format24Hour = "HH:mm"
                format12Hour = "h:mm"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(pal.onSurface)
                typeface = Look.font(svc, Look.pixel(svc), true)
            })
        }
        r.addView(head, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, headH, Gravity.TOP).apply { topMargin = top })
        // the game the selected emulator is running, above the cards
        val titleH = svc.dp(if (svc.prefs.switcherConsole) 56 else 44)
        val tv = text("", if (svc.prefs.switcherConsole) 19f else 22f, pal.onSurface, bold = true).apply {
            gravity = Gravity.CENTER; setPadding(svc.dp(24), 0, svc.dp(24), 0)
            // the name in the middle, up to two lines
            if (svc.prefs.switcherConsole) { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 0.95f) }
        }
        r.addView(tv, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, titleH, Gravity.TOP).apply { topMargin = top + headH })
        titleView = tv
        // console style: a second line under the title (emulator · system · year · publisher)
        val subH = if (svc.prefs.switcherConsole) svc.dp(22) else 0
        if (subH > 0) {
            val st = text("", 13f, pal.onSurfaceVariant).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(svc.dp(24), 0, svc.dp(24), 0) }
            r.addView(st, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, subH, Gravity.TOP).apply { topMargin = top + headH + titleH - svc.dp(6) })
            subView = st
        }
        r.addView(c, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
            topMargin = top + headH + titleH + subH
            cardsTop = topMargin; cardsTopList = top + headH
            bottomMargin = barH
        })
        val b = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(24), 0, svc.dp(10), 0)
        }
        if (picture) {
            // on a picture the bottom bar sits on a calm capsule, like the Control Center's hints
            b.background = Look.capsule(svc, pal)
            r.addView(b, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, barH - svc.dp(14), Gravity.BOTTOM).apply {
                leftMargin = svc.dp(16); rightMargin = svc.dp(16); bottomMargin = svc.dp(8)
            })
        } else r.addView(b, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, barH, Gravity.BOTTOM))
        val sysTop = if (mode == StatusBar.SYSTEM) statusH else 0
        val lp = WindowManager.LayoutParams(
            m.bounds.width(), m.bounds.height() - sysTop,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                // music/video plays behind: the switcher does not take the focus, some players (Crunchyroll)
                // stop as soon as they lose it. The buttons still reach the switcher through Hugminn.
                (if (Media.playsIn(svc, fromPkg)) WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            y = sysTop
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        // opened by swipe: appear at once (Android's view is underneath); otherwise a very short fade
        r.alpha = if (fromSwipe) 1f else 0f
        val w: View = if (!otherScreen) r else Displays.fitted(svc, r, m.bounds.width(), m.bounds.height() - sysTop, wm, 0xFF000000.toInt()).also {
            lp.width = WindowManager.LayoutParams.MATCH_PARENT; lp.height = WindowManager.LayoutParams.MATCH_PARENT; lp.y = 0
        }
        wm.addView(w, lp)
        window = w
        if (!fromSwipe) r.animate().alpha(1f).setDuration(90).start()
        r.requestFocus()
        root = r
        carousel = c
        Glyphs.note("switcher sichtbar")
        if (svc.comboMode) svc.comboBuilt()
        bar = b
        // dual screen: name, hints and shortcuts move to the second screen, the cards get the room
        // on the lower screen itself there is no room for the info pane – it would cover the cards
        if (!otherScreen && openLower()) {
            // room for the small hint capsule at the bottom; 16:9 a bit narrower, so the corner marks fit
            (c.layoutParams as? FrameLayout.LayoutParams)?.let { it.bottomMargin = svc.dp(58); c.layoutParams = it }
            c.wide = 0.60f
            c.tall = 0.84f
        }
        if (svc.prefs.switcherConsole) {
            c.console = true
            c.view = svc.getSharedPreferences("switcher", 0).getInt("view", 0).coerceIn(0, 3)
            val kind = when (svc.prefs.switcherArt) { 1 -> "hero"; 2 -> "logo"; else -> "icon" }
            c.logoOnly = kind == "logo"
            c.lastShot = svc.prefs.switcherLastShot
            c.coverOf = { a ->
                val rom = a.hist?.rom
                when {
                    rom != null -> CocoonArt.artForRom(svc, rom, kind) { carousel?.invalidate() }
                    a.hist != null || Apps.typeOf(a.pkg) == AppType.APP -> null
                    else -> CocoonArt.artFor(svc, a.pkg, kind) { carousel?.invalidate() }
                }
            }
            // no play time here: the switcher stays calm (the companion screen shows it)
            // one picture only (no artwork background as well): calmer, and lighter on the device
        }
        c.set(apps, sel, animate = false)
        renderBar()
        applyHero()
    }

    private var heroView: ImageView? = null
    private var heroFor: String? = null

    /** Console style: the background follows the selected game (crossfade). */
    private fun applyHero() {
        val hv = heroView ?: return
        val pkg = apps.getOrNull(sel)?.pkg
        val b = pkg?.takeIf { Apps.typeOf(it) != AppType.APP }?.let { p -> CocoonArt.artFor(svc, p, "hero") { if (isOpen) applyHero() } }
        val key = if (b != null) "$pkg" else null
        if (key == heroFor) return
        heroFor = key
        hv.animate().cancel()
        if (b == null) { hv.animate().alpha(0f).setDuration(200).start(); return }
        hv.animate().alpha(0f).setDuration(110).withEndAction { hv.setImageBitmap(b); hv.animate().alpha(1f).setDuration(220).start() }.start()
    }

    // ---------- second screen (AYN Thor and other dual-screen handhelds) ----------

    /** Opens the window on the second screen; false if there is none (or it may not be used). */
    private fun openLower(): Boolean {
        // together with the Control Center the other screen is taken
        if (!svc.prefs.dualSwitcher || svc.comboMode) return false
        val info = Displays.second(svc) ?: return false
        val display = svc.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(info.id) ?: return false
        return runCatching {
            // a display context of the accessibility service: its window manager may add overlays there
            val dwm = svc.createDisplayContext(display).getSystemService(WindowManager::class.java)
            val v = LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                background = Look.ground(svc, pal)
                setPadding(svc.dp(28), svc.dp(24), svc.dp(28), svc.dp(20))
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { fitInsetsTypes = 0; layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
            dwm.addView(v, lp)
            lower = v
            lowerWm = dwm
            true
        }.onFailure { Crash.note(svc, it) }.getOrDefault(false)
    }

    private fun closeLower() {
        val v = lower ?: return
        lower = null
        runCatching { lowerWm?.removeViewImmediate(v) }
        lowerWm = null
    }

    /**
     * The second screen – "look up top, operate down here":
     * top: the app's icon, name, game and "2 of 3"; middle: the emulator's shortcuts; bottom: the pin, in a field of its own, only as big as it needs.
     * The button hints stay small on the top screen.
     */
    private fun renderLower() {
        val v = lower ?: return
        v.removeAllViews()
        val a = apps.getOrNull(sel)
        val m = menu
        val picture = Backdrop.active(svc)
        val onGround = if (picture) pal.onSurface else pal.onSurfaceVariant
        if (a == null) {
            v.addView(text("Muninn", 18f, 0xFF2F7DF0.toInt(), bold = true).apply { setPadding(0, 0, 0, svc.dp(14)) })
            v.addView(text(tr("Keine offenen Apps"), 24f, pal.onSurface, bold = true))
            v.addView(text(tr("Starte ein Spiel, dann taucht es hier auf"), 15f, onGround))
            v.addView(View(svc), LinearLayout.LayoutParams(1, 0, 1f))
            return
        }
        // --- top: the app
        val head = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(svc).apply { setImageDrawable(Apps.icon(svc, a.pkg)) }, LinearLayout.LayoutParams(svc.dp(64), svc.dp(64)))
        head.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(svc.dp(16), 0, 0, 0)
            addView(text(Apps.label(svc, a.pkg), 24f, pal.onSurface, bold = true))
            GameTitle.titles[a.pkg]?.let { addView(text(it, 16f, pal.onSurface)) }
            addView(text(t("${Apps.typeOf(a.pkg).label} · ${sel + 1} von ${apps.size}", "${Apps.typeOf(a.pkg).label} · ${sel + 1} of ${apps.size}"), 14f, onGround))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        v.addView(head)
        // --- middle: the emulator's shortcuts (music/video has its own player outside the switcher)
        val middle = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        if (m == null) {
            val emu = Apps.typeOf(a.pkg) != AppType.APP
            val keys = if (emu) runCatching { Hotkeys.list(svc, a.pkg) }.getOrDefault(emptyList()) else emptyList()
            if (keys.isNotEmpty()) middle.addView(shortcutCard(keys, onGround), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        v.addView(middle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = svc.dp(12); bottomMargin = svc.dp(12) })
        // --- bottom: the pin, a field of its own (tap to pin or unpin; Y → options does the same)
        val pinned = Hotkeys.isPinned(svc, a.pkg)
        val pin = LinearLayout(svc).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Look.shape(svc, Look.pixel(svc), if (pinned) pal.primaryContainer else pal.tile, svc.dp(18).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else 0, pal.tileEdge)
            setPadding(svc.dp(14), svc.dp(8), svc.dp(16), svc.dp(8))
            addView(IconView(svc, IconView.Kind.PIN, 18).styled(pal, Look.pixel(svc)).apply { setColor(if (pinned) pal.onPrimaryContainer else pal.onSurface) },
                LinearLayout.LayoutParams(svc.dp(20), svc.dp(20)))
            addView(text(if (pinned) t("Angeheftet – bleibt im Switcher", "Pinned – stays in the switcher") else t("Anheften", "Pin"), 14f,
                if (pinned) pal.onPrimaryContainer else pal.onSurface, bold = pinned).apply { setPadding(svc.dp(10), 0, 0, 0) })
            setOnClickListener { Hotkeys.setPinned(svc, a.pkg, !pinned); renderBar() }
        }
        v.addView(pin, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** The emulator's shortcuts as a card made like the tiles; two columns when there are many. */
    private fun shortcutCard(keys: List<Pair<Hotkeys.Act, IntArray>>, onGround: Int): View {
        val card = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.shape(svc, Look.pixel(svc), pal.tile, svc.dp(22).toFloat(), if (pal.tileEdge != 0) svc.dp(1) else 0, pal.tileEdge)
            setPadding(svc.dp(16), svc.dp(10), svc.dp(12), svc.dp(8))
        }
        card.addView(text(t("Tastenkürzel", "Shortcuts"), 15f, pal.onSurface, bold = true).apply { setPadding(0, 0, 0, svc.dp(4)) })
        val two = keys.size > 5
        val cols = LinearLayout(svc)
        val columns = if (two) listOf(keys.take((keys.size + 1) / 2), keys.drop((keys.size + 1) / 2)) else listOf(keys)
        columns.forEach { part ->
            val col = LinearLayout(svc).apply { orientation = LinearLayout.VERTICAL }
            for ((act, combo) in part) {
                val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, svc.dp(2), svc.dp(6), svc.dp(2)) }
                val chips = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
                combo.forEachIndexed { i, k ->
                    if (i > 0) chips.addView(text(if (k == KeyEvent.KEYCODE_DPAD_RIGHT) "/" else "+", 12f, onGround).apply { setPadding(svc.dp(3), 0, svc.dp(3), 0) })
                    chips.addView(Glyphs.chip(svc, svc.prefs, pal, k, if (two) 20 else 22))
                }
                row.addView(chips, LinearLayout.LayoutParams(svc.dp(if (two) 96 else 130), LinearLayout.LayoutParams.WRAP_CONTENT))
                row.addView(text(act.label, if (two) 12f else 14f, pal.onSurface).apply { maxLines = 2 }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                col.addView(row)
            }
            cols.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(cols)
        return card
    }

    private fun text(s: String, sizeSp: Float, color: Int, bold: Boolean = false) = TextView(svc).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Look.font(svc, Look.pixel(svc), bold)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private val resumeAct: () -> Unit = { openSelected() }

    /**
     * Two screens with the Control Center: ▲/▼ belong to the switcher while they move between the cards and the bar
     * (▲ out of the bar, ▼ into it); otherwise they move over to the Control Center.
     */
    fun wantsVertical(code: Int) = menu == null && help == null && when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> barFocus >= 0 || (carousel?.vertical == true && carousel?.neighbour(-1, sel) != null)
        KeyEvent.KEYCODE_DPAD_DOWN -> barFocus < 0 && barActs.isNotEmpty()
        else -> false
    }

    /**
     * One button of the bar below, in the tile look of the design: [on] = filled like a switched-on tile (the main one),
     * [focused] = the D-pad is on it (frame), [danger] = a red edge (closes things).
     */
    private fun barButton(key: Int?, label: String, on: Boolean, focused: Boolean, danger: Boolean = false, small: Boolean = false, act: () -> Unit) = LinearLayout(svc).apply {
        gravity = Gravity.CENTER_VERTICAL
        val wdp = svc.resources.displayMetrics.widthPixels / svc.resources.displayMetrics.density
        val large = !small && wdp >= 630
        val h = svc.dp(if (small) 34 else if (large) 48 else 42)
        val fillOn = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary
        val pixel = Look.pixel(svc)
        val r = h / 2f
        val edge = if (danger) 0xFFE5484D.toInt() else pal.tileEdge
        background = when {
            on -> rounded(fillOn, 999f)
            pal.dots && !danger -> DotOutline(pal.tile, r, svc.dp(2).toFloat(), pal.outline)
            pixel -> Look.shape(svc, true, pal.tile, svc.dp(8).toFloat(), svc.dp(2), if (danger) edge else pal.outline)
            else -> rounded(pal.tile, 999f, if (edge != 0) svc.dp(if (danger) 2 else 1) else 0, edge)
        }
        if (focused) foreground = rounded(0, 999f, svc.dp(3), if (on) pal.onSurface else pal.primary)
        setPadding(svc.dp(if (key != null) 6 else 16), 0, svc.dp(if (large) 18 else 14), 0)
        if (key != null) {
            val chip = Glyphs.chip(svc, svc.prefs, pal, key, if (small) 18 else if (large) 28 else 24)
            // on a filled button the glyph sits on a dark round, so it never vanishes in the fill
            if (on) addView(FrameLayout(svc).apply {
                background = rounded(pal.surface, 999f); setPadding(svc.dp(2), svc.dp(2), svc.dp(2), svc.dp(2))
                addView(chip)
            }) else addView(chip)
        }
        addView(text(label, if (small) 12f else if (large) 16f else 14f, if (on) onColor(fillOn) else pal.onSurface, bold = on).apply { maxLines = 1; setPadding(svc.dp(if (key != null) 8 else 0), 0, 0, 0) })
        isClickable = true
        setOnClickListener { act() }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, h).apply { marginStart = svc.dp(5); marginEnd = svc.dp(5) }
    }

    /** The normal bar: switch · resume · quit · options · back – the same buttons in every view. */
    private fun mainButtons(b: LinearLayout, a: RecentApp, small: Boolean) {
        val acts = mutableListOf<Pair<Int?, Pair<String, () -> Unit>>>()
        acts += KeyEvent.KEYCODE_BUTTON_A to (resumeLabel(a) to resumeAct)
        acts += KeyEvent.KEYCODE_BUTTON_Y to ((if (a.hist != null) t("Entfernen", "Remove") else t("Beenden", "Quit")) to { closeSelected() })
        acts += KeyEvent.KEYCODE_BUTTON_X to (t("Optionen", "Options") to { openMenu() })
        acts += KeyEvent.KEYCODE_BUTTON_B to (tr("Zurück") to { close(back = true) })
        barActs = acts.map { it.second.second }
        if (barFocus > barActs.lastIndex) barFocus = barActs.lastIndex
        acts.forEachIndexed { i, (k, la) ->
            b.addView(barButton(k, la.first, on = la.second === resumeAct, focused = i == barFocus, small = small, act = la.second))
        }
    }

    /** "Resume game" for emulators, "Resume app" for everything else. */
    private fun resumeLabel(a: RecentApp?) = if (a?.hist != null) (if (a.hist.isGame) t("Spiel starten", "Start game") else t("App öffnen", "Open app"))
        else if (a != null && Apps.typeOf(a.pkg) != AppType.APP) t("Spiel fortsetzen", "Resume game") else t("App fortsetzen", "Resume app")

    /** The main hint (A: resume) as a capsule in the tile colour, so it stands out from the others. */
    private fun mainHint(label: String, small: Boolean = false, big: Boolean = false) = LinearLayout(svc).apply {
        gravity = Gravity.CENTER_VERTICAL
        val wdp = svc.resources.displayMetrics.widthPixels / svc.resources.displayMetrics.density
        val large = big && wdp >= 630
        val fill = svc.prefs.tileColor.takeIf { it != 0 } ?: if (pal.dots) pal.onSurface else pal.primary
        background = rounded(fill, 999f)
        setPadding(svc.dp(4), svc.dp(3), svc.dp(if (large) 18 else 14), svc.dp(3))
        addView(Glyphs.chip(svc, svc.prefs, pal, KeyEvent.KEYCODE_BUTTON_A, if (small) 20 else if (large) 30 else 24))
        addView(text(label, if (large) 16f else if (small) 12f else 14f, onColor(fill), bold = true).apply { maxLines = 1; setPadding(svc.dp(8), 0, 0, 0) })
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = svc.dp(if (large) 22 else 14) }
    }

    private fun hint(key: Int, label: String, small: Boolean = false, big: Boolean = false) = LinearLayout(svc).apply {
        gravity = Gravity.CENTER_VERTICAL
        val wdp = svc.resources.displayMetrics.widthPixels / svc.resources.displayMetrics.density
        val large = big && wdp >= 630
        addView(Glyphs.chip(svc, svc.prefs, pal, key, if (small) 20 else if (large) 30 else 24))
        if (large) {
            addView(text(label, 16f, pal.onSurface).apply { maxLines = 1; setPadding(svc.dp(9), 0, svc.dp(22), 0) })
            return@apply
        }
        // narrow 4:3 screens (Pocket Nova): smaller labels and gaps, so the app name keeps its room
        val w = svc.resources.displayMetrics.widthPixels / svc.resources.displayMetrics.density
        val narrow = small || w < 720
        // even narrower (Pocket Classic, 620 dp)
        val tiny = !small && w < 630
        addView(text(label, if (tiny) 11f else if (narrow) 12f else 13f, if (Backdrop.active(svc) || small) pal.onSurface else pal.onSurfaceVariant).apply {
            maxLines = 1
            setPadding(svc.dp(if (tiny) 4 else if (narrow) 5 else 7), 0, svc.dp(if (tiny) 9 else if (narrow) 12 else 16), 0)
        })
    }

    /** See-through capsule (glass look) for the hints on the top screen of dual-screen handhelds. */
    private fun glassCapsule(): android.graphics.drawable.Drawable {
        val fill = if (pal.tileStyle == TileStyle.GLASS) pal.tile
            else (pal.surface and 0x00FFFFFF) or ((if (pal.dark) 150 else 190) shl 24)
        val edge = if (pal.dark) android.graphics.Color.argb(70, 255, 255, 255) else android.graphics.Color.argb(110, 255, 255, 255)
        return rounded(fill, 999f, svc.dp(1), edge)
    }

    private var titleView: TextView? = null

    /** Shows the game of the selected card (if Hugminn could find out which one it is). */
    private var subView: TextView? = null

    private fun systemName(sys: String): String = when (sys.lowercase()) {
        "nes", "famicom" -> "NES"; "fds" -> "Famicom Disk System"; "snes", "sfc" -> "SNES"; "n64" -> "Nintendo 64"
        "gb" -> "Game Boy"; "gbc" -> "Game Boy Color"; "gba" -> "Game Boy Advance"; "nds" -> "Nintendo DS"; "n3ds", "3ds" -> "Nintendo 3DS"
        "gc", "gamecube", "ngc" -> "GameCube"; "wii" -> "Wii"; "switch" -> "Switch"
        "psx", "ps1" -> "PlayStation"; "ps2" -> "PlayStation 2"; "psp" -> "PSP"; "psvita", "vita" -> "PS Vita"
        "megadrive", "genesis", "md" -> "Mega Drive"; "mastersystem", "sms" -> "Master System"; "gamegear", "gg" -> "Game Gear"
        "saturn" -> "Saturn"; "dreamcast", "dc" -> "Dreamcast"; "arcade", "mame", "fbneo" -> "Arcade"
        else -> sys.uppercase()
    }

    private fun renderTitle() {
        val tv = titleView ?: return
        val sa = apps.getOrNull(sel)
        val pkg = sa?.pkg
        val h = sa?.hist
        val console = svc.prefs.switcherConsole
        val game = if (h != null) (if (h.isGame) h.title ?: h.rom?.substringAfterLast('/')?.substringBeforeLast('.') else null) else pkg?.let { GameTitle.titles[it] }
        // console style: apps show their own name as the title too
        val title = game ?: if (console && pkg != null) Apps.label(svc, pkg) else null
        tv.text = title ?: ""
        // the list shows the names in its rows: no title above it (nothing twice), the rows get the room
        val listView = carousel?.let { it.console && it.view == 3 } == true
        tv.visibility = if (title == null || menu != null || listView) View.INVISIBLE else View.VISIBLE
        subView?.visibility = if (listView) View.INVISIBLE else View.VISIBLE
        carousel?.let { c -> (c.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            val want = if (listView) cardsTopList else cardsTop
            if (lp.topMargin != want && want > 0) { lp.topMargin = want; c.layoutParams = lp }
        } }
        val st = subView ?: return
        if (pkg == null || menu != null) { st.text = ""; return }
        val parts = mutableListOf<String>()
        if (game != null) {
            parts += Apps.label(svc, pkg)
            (h?.rom ?: GameTitle.romPaths[pkg])?.substringBeforeLast('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { parts += systemName(it) }
            (if (h?.rom != null) CocoonArt.factsForRom(svc, h.rom) { if (isOpen) renderTitle() } else CocoonArt.factsFor(svc, pkg) { if (isOpen) renderTitle() })?.let { parts += it }
        } else parts += Apps.typeOf(pkg).label
        if (h != null) parts += if (h.isGame) t("zuletzt gespielt", "recently played") else t("zuletzt benutzt", "recently used")
        if (Hotkeys.isPinned(svc, pkg)) parts += t("angeheftet", "pinned")
        st.text = parts.joinToString(" · ")
    }

    private fun renderBar() {
        renderTitle()
        renderLower()
        val b = bar ?: return
        b.removeAllViews()
        // with a second screen the bar up here becomes a small see-through capsule with the button
        // hints only ("look up top, a small reminder"); the options menu still uses the full bar
        if (lower != null) {
            val compact = menu == null
            (b.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                if (compact) {
                    lp.width = FrameLayout.LayoutParams.WRAP_CONTENT; lp.height = svc.dp(42)
                    lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; lp.bottomMargin = svc.dp(10)
                } else {
                    lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.height = svc.dp(62)
                    lp.gravity = Gravity.BOTTOM; lp.bottomMargin = svc.dp(8)
                }
                b.layoutParams = lp
            }
            b.background = glassCapsule()
            b.setPadding(svc.dp(if (compact) 16 else 24), 0, svc.dp(if (compact) 2 else 10), 0)
            if (compact) {
                val a = apps.getOrNull(sel)
                if (a == null) b.addView(hint(KeyEvent.KEYCODE_BUTTON_B, tr("Zurück"), small = true))
                else {
                    b.background = null
                    mainButtons(b, a, small = true)
                }
                return
            }
        }
        val m = menu
        val a = apps.getOrNull(sel)
        if (m != null) {
            // the options as the same row of buttons (◀ ▶ pick, A runs, B back); scrolls along when they don't fit
            menuSel = menuSel.coerceIn(0, (m.size - 1).coerceAtLeast(0))
            b.gravity = Gravity.CENTER
            val row = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            m.forEachIndexed { i, (label, run) ->
                val danger = label == tr("Alle anderen schließen") || label == t("Spiel sauber beenden", "Quit game cleanly")
                row.addView(barButton(null, label, on = i == menuSel, focused = false, danger = danger && i != menuSel, small = lower != null) {
                    menu = null; renderBar(); run()
                })
            }
            row.addView(barButton(KeyEvent.KEYCODE_BUTTON_B, tr("Zurück"), on = false, focused = false, small = lower != null) { menu = null; renderBar() })
            val scroll = android.widget.HorizontalScrollView(svc).apply { isHorizontalScrollBarEnabled = false; addView(row) }
            b.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            scroll.post { row.getChildAt(menuSel)?.let { c -> scroll.smoothScrollTo((c.left - (scroll.width - c.width) / 2).coerceAtLeast(0), 0) } }
            return
        }
        if (a == null) {
            b.addView(LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                // an empty category says which one it is – and Start still leads on to the next
                addView(text(if (cat != 0) t("Nichts unter „${catName()}“", "Nothing under “${catName()}”") else tr("Keine offenen Apps"), 17f, pal.onSurface, bold = true))
                addView(text(tr("Starte ein Spiel, dann taucht es hier auf"), 12f, pal.onSurfaceVariant))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            b.addView(hint(KeyEvent.KEYCODE_BUTTON_START, catName()).apply { isClickable = true; setOnClickListener { category(1) } })
            b.addView(hint(KeyEvent.KEYCODE_BUTTON_B, tr("Zurück")))
            return
        }
        if (svc.prefs.switcherConsole) {
            // console style: the hints as in the Control Center's footer – small glyphs with their words, each one tappable
            b.gravity = Gravity.CENTER
            barActs = emptyList(); barFocus = -1
            // wide-but-not-huge screens and the pixel font: smaller words, so all hints fit in one line
            val narrow = svc.resources.displayMetrics.let { it.widthPixels / it.density } < 1000 || Look.pixel(svc)
            fun fh(k: Int, s: String, act: (() -> Unit)?) = b.addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                // a bit larger, the dot matrix most (its dotted glyphs read small)
                addView(Glyphs.chip(svc, svc.prefs, pal, k, if (pal.dots) 30 else 26))
                addView(text(s, if (narrow) 11f else 13f, if (Backdrop.active(svc)) pal.onSurface else pal.onSurfaceVariant).apply {
                    maxLines = 1; setPadding(svc.dp(if (narrow) 4 else 6), 0, svc.dp(if (narrow) 9 else 16), 0)
                })
                if (act != null) { isClickable = true; setOnClickListener { act() } }
            })
            // the same fixed order as the Control Center: ✚ · A · B · north · west · Start · Select
            fh(KeyEvent.KEYCODE_DPAD_LEFT, tr("Navigieren"), null)
            fh(KeyEvent.KEYCODE_BUTTON_A, resumeLabel(a)) { resumeAct() }
            fh(KeyEvent.KEYCODE_BUTTON_B, tr("Zurück")) { close(back = true) }
            fh(KeyEvent.KEYCODE_BUTTON_Y, if (a.hist != null) t("Entfernen", "Remove") else t("Beenden", "Quit")) { closeSelected() }
            fh(KeyEvent.KEYCODE_BUTTON_X, t("Optionen", "Options")) { openMenu() }
            // Thor and Pocket Classic: the line is full – category and view work without their hints
            val slim = Device.isThor || Device.noSticks
            if (!slim) fh(KeyEvent.KEYCODE_BUTTON_START, catName()) { category(1) }
            // the hints name what is chosen now (no extra notice): category on Start, view on Select
            if (!slim) fh(KeyEvent.KEYCODE_BUTTON_SELECT, when (carousel?.view) { 1 -> t("3D-Coverflow", "3D cover flow"); 2 -> t("Raster", "Grid"); 3 -> t("Liste", "List"); else -> t("Karussell", "Carousel") }) { nextView() }
            return
        }
        b.gravity = Gravity.CENTER_VERTICAL
        b.addView(ImageView(svc).apply { setImageDrawable(Apps.icon(svc, a.pkg)) }, LinearLayout.LayoutParams(svc.dp(40), svc.dp(40)))
        b.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(svc.dp(12), 0, 0, 0)
            // the name, and right next to it a pin in the style's look when the app is pinned
            addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(Apps.label(svc, a.pkg), 17f, pal.onSurface, bold = true).apply { maxLines = 1 },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 0f))
                if (Hotkeys.isPinned(svc, a.pkg)) addView(IconView(svc, IconView.Kind.PIN, 16).styled(pal, Look.pixel(svc)).apply { setColor(pal.primary) },
                    LinearLayout.LayoutParams(svc.dp(18), svc.dp(18)).apply { marginStart = svc.dp(8) })
            })
            addView(text(t("${Apps.typeOf(a.pkg).label} · ${sel + 1} von ${apps.size}", "${Apps.typeOf(a.pkg).label} · ${sel + 1} of ${apps.size}"), 12f, pal.onSurfaceVariant))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        if (apps.size > 1 && svc.resources.displayMetrics.let { it.widthPixels / it.density } >= 630) b.addView(hint(KeyEvent.KEYCODE_DPAD_LEFT, tr("Wechseln")))
        b.addView(hint(KeyEvent.KEYCODE_BUTTON_A, resumeLabel(a)))
        b.addView(hint(KeyEvent.KEYCODE_BUTTON_Y, tr("Schließen")))
        b.addView(hint(KeyEvent.KEYCODE_BUTTON_X, tr("Optionen")))
        b.addView(hint(KeyEvent.KEYCODE_BUTTON_B, tr("Zurück")))
    }

    /** The cards: the selected one large in the middle, the others smaller to the sides. */
    private class Carousel(
        ctx: Context,
        private val pal: Palette,
        private val onTap: (Int) -> Unit,
        private val onScroll: (Int) -> Unit,
        private val onSwipeUp: (Int) -> Unit,
    ) : View(ctx) {
        private var apps: List<RecentApp> = emptyList()
        private var pos = 0f
        /** Switcher + Control Center: the selection only shows where the buttons are. */
        var marked = true
            set(v) { field = v; invalidate() }
        private var anim: android.animation.ValueAnimator? = null
        private val style = Prefs(ctx).uiStyle
        private val pixel = style == UiStyle.PIXEL
        private val dots = style == UiStyle.DOTS
        private val cocoon = style == UiStyle.COCOON
        private val radius = ctx.dp(if (dots) 10 else if (cocoon) 22 else 18).toFloat()
        /** Cocoon: every card sits in a white frame. */
        private val framePad = if (cocoon) ctx.dp(8).toFloat() else 0f
        private val unit = ctx.dp(3).toFloat()
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.tile }
        private val dim = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            when {
                dots -> {
                    strokeWidth = ctx.dp(3).toFloat()
                    color = pal.onSurface
                    strokeCap = Paint.Cap.ROUND
                    pathEffect = android.graphics.DashPathEffect(floatArrayOf(0.1f, ctx.dp(8).toFloat()), 0f)
                }
                pixel -> { isAntiAlias = false; strokeWidth = unit; color = pal.onSurface }
                cocoon -> { strokeWidth = ctx.dp(4).toFloat(); color = pal.primary }
                else -> { strokeWidth = ctx.dp(2).toFloat(); color = (pal.onSurface and 0x00FFFFFF) or 0xAA000000.toInt() }
            }
        }
        /** Two screens: package → 1 top, 2 bottom (a small mark on the card). */
        var screenOf: Map<String, Int> = emptyMap()
            set(v) { field = v; invalidate() }
        private val badgeFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC000000.toInt() }
        private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = ctx.resources.displayMetrics.scaledDensity * 11f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

        private val labelPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (Backdrop.active(ctx)) pal.onSurface else pal.onSurfaceVariant
            textAlign = Paint.Align.CENTER
            textSize = ctx.resources.displayMetrics.scaledDensity * 13f
            typeface = Look.font(ctx, pixel, false)
        }
        private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.onSurfaceVariant
            textAlign = Paint.Align.CENTER
            textSize = ctx.resources.displayMetrics.scaledDensity * 20f
            typeface = Look.font(ctx, pixel, false)
        }
        private val icons = HashMap<String, android.graphics.drawable.Drawable?>()
        /** Share of the width the selected card may take: more when the bar sits on a second screen. */
        var wide = 0.56f

        /** Corner brackets around the selected card (when chosen): made anew per card, so they settle in once. */
        private var corners: CornerFrame? = null
        private var cornersFor = -1
        override fun verifyDrawable(who: android.graphics.drawable.Drawable) = who === corners || super.verifyDrawable(who)

        private fun drawMark(c: Canvas, i: Int, o: RectF, r: Float) {
            if (!pal.focusCorners) return
            if (cornersFor != i || corners == null) {
                cornersFor = i
                corners = CornerFrame(if (cocoon) pal.primary else pal.onSurface, r, context.dp(4).toFloat()).also { it.callback = this }
            }
            val cf = corners ?: return
            cf.setBounds(o.left.toInt(), o.top.toInt(), o.right.toInt(), o.bottom.toInt())
            cf.draw(c)
        }

        fun set(list: List<RecentApp>, selected: Int, animate: Boolean) {
            apps = list
            anim?.cancel()
            // grid and list: the frame goes straight to the new card (gliding through the numbers in between
            // made it hop over the cards on the way)
            if (!animate || vertical) {
                pos = selected.toFloat()
                invalidate()
                return
            }
            anim = android.animation.ValueAnimator.ofFloat(pos, selected.toFloat()).apply {
                // the console views glide calmer (a cover flow that rushes is hard to follow)
                duration = if (console) 380 else 220
                interpolator = android.view.animation.DecelerateInterpolator(2f)
                addUpdateListener { pos = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        private fun shape(r: RectF): Path = if (pixel) pixelPath(r, unit, 3) else Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) }

        /** Card frame of item [i] for the current scroll position. */
        /** Height share of the cards: taller when the bar sits on a second screen. */
        var tall = 0.70f

        /**
         * The picture inside a preview without black bars (letterbox/pillarbox), so a 4:3 or 8:7 game
         * gets a card in its own shape. Measured once per preview.
         */
        private val content = java.util.WeakHashMap<Bitmap, Rect>()

        private fun contentOf(b: Bitmap): Rect = content.getOrPut(b) {
            fun dark(c: Int) = (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) < 3 * 22
            // a line is a bar when (almost) every sample on it is near black
            fun rowDark(y: Int): Boolean { var n = 0; for (k in 0 until 24) if (dark(b.getPixel((b.width * (k + 0.5f) / 24).toInt(), y))) n++; return n >= 22 }
            fun colDark(x: Int): Boolean { var n = 0; for (k in 0 until 24) if (dark(b.getPixel(x, (b.height * (k + 0.5f) / 24).toInt()))) n++; return n >= 22 }
            runCatching {
                var l = 0; var r = b.width - 1; var t = 0; var btm = b.height - 1
                val maxX = (b.width * 0.3f).toInt(); val maxY = (b.height * 0.3f).toInt()
                while (l < maxX && colDark(l)) l++
                while (r > b.width - 1 - maxX && colDark(r)) r--
                while (t < maxY && rowDark(t)) t++
                while (btm > b.height - 1 - maxY && rowDark(btm)) btm--
                if (r - l < b.width / 3 || btm - t < b.height / 3) Rect(0, 0, b.width, b.height) else Rect(l, t, r + 1, btm + 1)
            }.getOrDefault(Rect(0, 0, b.width, b.height))
        }

        /** Shape of a card: the game's own (snapped to 1:1, 8:7, 4:3, 3:2 or 16:9), else 16:9. */
        private fun aspectOf(i: Int): Float {
            val shot = apps.getOrNull(i)?.let { Snapshots.get(context, it.pkg) } ?: return 16f / 9f
            val c = contentOf(shot)
            val a = (c.width().toFloat() / c.height().coerceAtLeast(1)).coerceIn(1f, 16f / 9f)
            return floatArrayOf(1f, 8f / 7f, 4f / 3f, 3f / 2f, 16f / 9f).minByOrNull { abs(it - a) }!!.let { if (abs(it - a) / it < 0.05f) it else a }
        }

        /** Console style: the selected game as a big cover, the others only hinted (no pictures). */
        var console = false
        var coverOf: (RecentApp) -> Bitmap? = { null }
        var infoOf: (String) -> String? = { null }
        /** The picture is a logo: fitted on the card instead of filling it. */
        var logoOnly = false
        /** The last picture small in the corner of the selected game. */
        var lastShot = false

        private fun fitInto(b: Bitmap, r: RectF, pad: Float): RectF {
            val avail = RectF(r).apply { inset(r.width() * pad, r.height() * pad) }
            val s = min(avail.width() / b.width, avail.height() / b.height)
            val w = b.width * s; val h = b.height * s
            return RectF(avail.centerX() - w / 2, avail.centerY() - h / 2, avail.centerX() + w / 2, avail.centerY() + h / 2)
        }
        private val infoPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = ctx.resources.displayMetrics.scaledDensity * 14f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
        }
        private val ghost = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat(); color = 0x66FFFFFF }
        private val ghostFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14FFFFFF }
        private val thumbEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat(); color = 0xDDFFFFFF.toInt() }

        /** How much wider than the square slot a card may grow: wide pictures (large image) up to 1.45×. */
        private fun wideOf(i: Int): Float {
            if (logoOnly || i !in apps.indices) return 1f
            val b = coverOf(apps[i]) ?: return 1f
            return (b.width / b.height.toFloat()).coerceIn(1f, 1.45f)
        }

        private fun consoleBig() = min(height * 0.86f, width * 0.40f)

        private fun consoleFrame(i: Int): Pair<RectF, Float> {
            val big = consoleBig()
            val flow = view == 1
            val small = if (flow) 0.62f else 0.5f
            val gap = context.dp(if (flow) 4 else 26).toFloat()
            val d = i - pos
            val ad = abs(d)
            val scale = if (ad <= 1f) 1f - (1f - small) * ad else small
            // the selected card may be wider; the neighbours move aside for it
            val lo = kotlin.math.floor(pos).toInt(); val t = pos - lo
            val fc = wideOf(lo) * (1f - t) + wideOf(lo + 1) * t
            val first = big * fc / 2f + gap + big * small / 2f
            val next = if (flow) big * small * 0.38f else big * small + gap
            val off = if (ad <= 1f) ad * first else first + (ad - 1f) * next
            val cx = width / 2f + Math.signum(d) * off
            val cy = height * 0.46f
            val s2 = big * scale / 2f
            val w2 = s2 * (1f + (wideOf(i) - 1f) * max(0f, 1f - ad))
            return RectF(cx - w2, cy - s2, cx + w2, cy + s2) to scale
        }

        // ---- look: a glow in the cover's colour, shadow and reflection, a system plate, a small pop
        var factsOf: (String) -> String? = { null }
        var systemOf: (String) -> String? = { null }
        private val glowColors = HashMap<Bitmap, Int>()
        private var glow = 0
        private var glowAnim: android.animation.ValueAnimator? = null
        private var glowFor: String? = null
        private var pop = 1f
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt(); setShadowLayer(ctx.dp(18).toFloat(), 0f, ctx.dp(10).toFloat(), 0xAA000000.toInt()) }
        private val reflectPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fadePaint = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
        private val platePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val plateText = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE; textSize = ctx.resources.displayMetrics.scaledDensity * 11f; typeface = android.graphics.Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER
        }
        private val factPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xDDFFFFFF.toInt(); textAlign = Paint.Align.CENTER; textSize = ctx.resources.displayMetrics.scaledDensity * 12f
            setShadowLayer(6f, 0f, 1f, 0xCC000000.toInt())
        }
        private val camera = android.graphics.Camera()
        private val badgeRing = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        /** The emulator's icon as a round mark on the covers. */
        var badges = false
        private val tilt = android.graphics.Matrix()

        /** The cover's strongest colour (a few samples, once per picture). */
        private fun colourOf(b: Bitmap): Int = glowColors.getOrPut(b) {
            runCatching {
                val small = Bitmap.createScaledBitmap(b, 12, 12, true)
                var best = 0xFF4A6FA5.toInt(); var score = -1f
                val hsv = FloatArray(3)
                for (y in 0 until 12) for (x in 0 until 12) {
                    val p = small.getPixel(x, y)
                    android.graphics.Color.colorToHSV(p, hsv)
                    val sc = hsv[1] * (0.35f + hsv[2]) * (if (hsv[2] < 0.2f) 0.2f else 1f)
                    if (sc > score) { score = sc; best = p }
                }
                android.graphics.Color.colorToHSV(best, hsv); hsv[2] = hsv[2].coerceIn(0.45f, 0.85f)
                android.graphics.Color.HSVToColor(hsv)
            }.getOrDefault(0xFF4A6FA5.toInt())
        }

        private fun systemColour(sys: String): Int = when (sys.lowercase()) {
            "nes", "fds", "famicom" -> 0xFFC0392B.toInt(); "snes", "sfc" -> 0xFF6C5CE7.toInt()
            "gb" -> 0xFF7A8B3A.toInt(); "gbc" -> 0xFF8E44AD.toInt(); "gba" -> 0xFF3F51B5.toInt()
            "n64" -> 0xFF2E8B57.toInt(); "nds" -> 0xFF607D8B.toInt(); "psx", "ps1" -> 0xFF546E7A.toInt()
            "megadrive", "genesis", "md" -> 0xFF263238.toInt(); else -> 0xFF37474F.toInt()
        }

        private fun selectedChanged(pkg: String?, cover: Bitmap?) {
            // also when the cover arrives later for the same game
            val key = "$pkg|${cover != null}"
            if (key == glowFor) return
            val samePkg = glowFor?.substringBefore('|') == pkg
            glowFor = key
            if (!samePkg) android.animation.ValueAnimator.ofFloat(0.96f, 1.03f, 1f).apply {
                duration = 260; addUpdateListener { pop = it.animatedValue as Float; invalidate() }; start()
            }
        }

        /** Apps in the list that aren't running any more (no play mark, no frame). */
        var idle: Set<String> = emptySet()
            set(v) { field = v; invalidate() }
        /** Which view: 0 carousel, 1 3D cover flow, 2 grid, 3 list (console style only). */
        var view = 0
            set(v) { field = v; scrollY = 0f; scrollFor = -1; invalidate() }
        /** Grid and list move up and down too. */
        val vertical get() = console && view >= 2
        private val runEdge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dp(2).toFloat(); color = pal.primary }
        private var scrollY = 0f
        private var scrollFor = -1
        private var scrollAnim: android.animation.ValueAnimator? = null
        private val selIdx get() = Math.round(pos).coerceIn(0, (apps.size - 1).coerceAtLeast(0))

        /** Grid: the card's shape by its picture – portrait, 1:1 or 3:2. */
        private fun tileAspect(i: Int): Float {
            val b = if (logoOnly) null else coverOf(apps[i]) ?: return 1f
            if (b == null) return 1.5f
            val a = b.width / b.height.toFloat()
            return if (a < 0.85f) 0.72f else if (a < 1.25f) 1f else 1.5f
        }

        /** Where each card lies in the grid or the list (before scrolling). */
        private fun tiles(): List<RectF> {
            val out = ArrayList<RectF>(apps.size)
            val m = context.dp(24).toFloat()
            if (view == 3) {
                // four rows fill the height (more scroll)
                val g = context.dp(10).toFloat()
                val rh = ((height - m - g * 3) / 4f).coerceAtLeast(context.dp(64).toFloat())
                val w = min(width - 2 * m, context.dp(900).toFloat())
                val x = (width - w) / 2f
                for (i in apps.indices) out += RectF(x, m / 2 + i * (rh + g), x + w, m / 2 + i * (rh + g) + rh)
                return out
            }
            // the tile size that lets the cards fill the room best: tried with 1, 2, 3 … rows, the largest wins
            // (wide 16:9 screens: one big row; 4:3: two rows) – then laid out row by row
            val g = context.dp(16).toFloat()
            val avgA = if (apps.isEmpty()) 1f else apps.indices.map { tileAspect(it) }.average().toFloat()
            var rh = context.dp(110).toFloat()
            for (rows in 1..apps.size.coerceAtLeast(1)) {
                val perRow = (apps.size + rows - 1) / rows
                val byH = (height - m - g * (rows - 1)) / rows
                val byW = (width - 2 * m - g * (perRow - 1)) / (perRow * avgA)
                rh = maxOf(rh, minOf(byH, byW))
            }
            rh = rh.coerceAtMost(height - m)
            var row = ArrayList<Pair<Int, Float>>(); var y = m / 2; var used = 0f
            fun flush() {
                if (row.isEmpty()) return
                val total = row.sumOf { it.second.toDouble() }.toFloat() + g * (row.size - 1)
                var x = (width - total) / 2f
                for ((_, w) in row) { out += RectF(x, y, x + w, y + rh); x += w + g }
                y += rh + g; row = ArrayList(); used = 0f
            }
            for (i in apps.indices) {
                val w = rh * tileAspect(i)
                if (row.isNotEmpty() && used + g + w > width - 2 * m) flush()
                used += (if (row.isEmpty()) 0f else g) + w
                row += i to w
            }
            flush()
            return out
        }

        val isGrid get() = console && view == 2

        /** Grid: the card left (-1) or right (1) in the same row; null at the row's end (the frame stays). */
        fun sideways(dir: Int, cur: Int): Int? {
            val t = tiles(); val me = t.getOrNull(cur) ?: return null
            return t.indices.filter { t[it].top == me.top && (t[it].centerX() - me.centerX()) * dir > 0 }.minByOrNull { abs(t[it].centerX() - me.centerX()) }
        }

        /** The card above (-1) or below (1) the selected one, nearest in the row; null at the edge. */
        fun neighbour(dir: Int, cur: Int): Int? {
            if (!vertical || apps.isEmpty()) return null
            if (view == 3) return (cur + dir).takeIf { it in apps.indices }
            val t = tiles(); val me = t.getOrNull(cur) ?: return null
            val rows = t.map { it.top }.distinct().sorted()
            val r = rows.indexOf(me.top) + dir
            val y = rows.getOrNull(r) ?: return null
            return t.indices.filter { t[it].top == y }.minByOrNull { abs(t[it].centerX() - me.centerX()) }
        }

        private fun keepVisible(t: List<RectF>) {
            val i = selIdx
            if (i == scrollFor || i !in t.indices) return
            scrollFor = i
            val r = t[i]; val pad = context.dp(12).toFloat()
            val max = ((t.maxOfOrNull { it.bottom } ?: 0f) + pad - height).coerceAtLeast(0f)
            val target = when {
                r.top - scrollY < pad -> r.top - pad
                r.bottom - scrollY > height - pad -> r.bottom - height + pad
                else -> scrollY
            }.coerceIn(0f, max)
            if (target == scrollY) return
            scrollAnim?.cancel()
            scrollAnim = android.animation.ValueAnimator.ofFloat(scrollY, target).apply {
                duration = 200; interpolator = android.view.animation.DecelerateInterpolator(2f)
                addUpdateListener { scrollY = it.animatedValue as Float; invalidate() }; start()
            }
        }

        private fun tileRect(i: Int): RectF? = tiles().getOrNull(i)?.let { RectF(it).apply { offset(0f, -scrollY) } }

        private val listName = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.onSurface; textSize = ctx.resources.displayMetrics.scaledDensity * 18f; typeface = Look.font(ctx, pixel, true)
        }
        private val listSub = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = pal.onSurfaceVariant; textSize = ctx.resources.displayMetrics.scaledDensity * 13f; typeface = Look.font(ctx, pixel, false)
        }
        private val rowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = (pal.tile and 0x00FFFFFF) or 0xCC000000.toInt() }

        /** One picture (cover, or the icon on a tile) clipped into [r]. */
        private fun drawPicture(c: Canvas, i: Int, r: RectF, rad: Float) {
            val a = apps[i]
            val cover = coverOf(a)
            c.save(); c.clipPath(Path().apply { addRoundRect(r, rad, rad, Path.Direction.CW) })
            if (cover != null && !logoOnly) {
                // centre-cropped into the card
                val sr = cover.width / cover.height.toFloat(); val rr = r.width() / r.height()
                val src = if (sr > rr) { val w = cover.height * rr; Rect(((cover.width - w) / 2).toInt(), 0, ((cover.width + w) / 2).toInt(), cover.height) }
                    else { val h = cover.width / rr; Rect(0, ((cover.height - h) / 2).toInt(), cover.width, ((cover.height + h) / 2).toInt()) }
                c.drawBitmap(cover, src, r, bmpPaint)
            } else if (cover != null) { c.drawRect(r, cardFill); c.drawBitmap(cover, null, fitInto(cover, r, 0.12f), bmpPaint) }
            else {
                c.drawRect(r, cardFill)
                val icon = icons.getOrPut(a.pkg) { Apps.icon(context, a.pkg) }
                val s = min(r.width(), r.height()) * 0.5f
                icon?.setBounds((r.centerX() - s / 2).toInt(), (r.centerY() - s / 2).toInt(), (r.centerX() + s / 2).toInt(), (r.centerY() + s / 2).toInt())
                icon?.draw(c)
            }
            c.restore()
        }

        private fun playMark(c: Canvas, r: RectF, ps: Float) {
            val px = r.left + ps * 0.5f + context.dp(5); val py = r.top + ps * 0.5f + context.dp(5)
            badgeRing.color = 0x99000000.toInt(); c.drawCircle(px, py, ps / 2, badgeRing)
            badgeRing.color = pal.primary
            c.drawPath(Path().apply { moveTo(px - ps * 0.14f, py - ps * 0.22f); lineTo(px + ps * 0.24f, py); lineTo(px - ps * 0.14f, py + ps * 0.22f); close() }, badgeRing)
        }

        /** Grid and list: every card at once, the selected one marked; scrolls to keep it in sight. */
        private fun drawTiles(c: Canvas) {
            val t = tiles()
            keepVisible(t)
            val cur = selIdx
            selectedChanged(apps.getOrNull(cur)?.pkg, null)
            val rad = context.dp(if (view == 3) 14 else 16).toFloat()
            for (i in apps.indices) {
                val r = RectF(t[i]).apply { offset(0f, -scrollY) }
                if (r.bottom < 0 || r.top > height) continue
                val a = apps[i]
                val running = a.hist == null && a.pkg !in idle
                if (view == 3) {
                    c.drawRoundRect(r, rad, rad, rowFill)
                    val th = r.height() - context.dp(10)
                    // bigger rows, bigger writing
                    val k = (r.height() / context.dp(84)).coerceIn(1f, 1.6f)
                    listName.textSize = context.resources.displayMetrics.scaledDensity * 18f * k
                    listSub.textSize = context.resources.displayMetrics.scaledDensity * 13f * k
                    val tr = RectF(r.left + context.dp(5), r.top + context.dp(5), r.left + context.dp(5) + th, r.bottom - context.dp(5))
                    drawPicture(c, i, tr, rad * 0.6f)
                    val tx = tr.right + context.dp(14)
                    val avail = r.right - tx - context.dp(14)
                    val name = a.hist?.title ?: GameTitle.titles[a.pkg] ?: Apps.label(context, a.pkg)
                    c.drawText(TextUtils.ellipsize(name, listName, avail, TextUtils.TruncateAt.END).toString(), tx, r.centerY() - context.dp(2), listName)
                    val sub = (if (running) "▶ " else "") + Apps.label(context, a.pkg)
                    listSub.color = if (running) pal.primary else pal.onSurfaceVariant
                    c.drawText(TextUtils.ellipsize(sub, listSub, avail, TextUtils.TruncateAt.END).toString(), tx, r.centerY() + listSub.textSize + context.dp(2), listSub)
                    if (running) c.drawRoundRect(r, rad, rad, runEdge)
                } else {
                    drawPicture(c, i, r, rad)
                    if (i != cur) { dim.color = 0x55000000; c.drawRoundRect(r, rad, rad, dim) }
                    if (running) { c.drawRoundRect(r, rad, rad, runEdge); playMark(c, r, (min(r.width(), r.height()) * 0.2f).coerceAtLeast(context.dp(18).toFloat())) }
                }
                if (i == cur && marked) {
                    val g = context.dp(5).toFloat()
                    val o = RectF(r).apply { inset(-g, -g) }
                    if (pal.focusCorners) drawMark(c, i, o, rad + g) else c.drawRoundRect(o, rad + g, rad + g, edge)
                }
            }
        }

        private fun drawConsole(c: Canvas) {
            if (view >= 2) { drawTiles(c); return }
            val order = apps.indices.sortedByDescending { abs(it - pos) }
            val rr = context.dp(26).toFloat()
            val selPkg = apps.getOrNull(Math.round(pos).coerceIn(0, (apps.size - 1).coerceAtLeast(0)))?.pkg
            selectedChanged(selPkg, null)
            // where in the list: dots at the bottom (instead of "3 of 5")
            if (apps.size > 1) {
                val dr = context.dp(4).toFloat(); val step = context.dp(16).toFloat()
                val x0 = width / 2f - (apps.size - 1) * step / 2f
                val y0 = height - context.dp(12).toFloat()
                for (k in apps.indices) {
                    dotPaint.color = if (k == Math.round(pos)) android.graphics.Color.WHITE else 0x55FFFFFF
                    c.drawCircle(x0 + k * step, y0, dr, dotPaint)
                }
            }
            for (i in order) {
                val (box, scale) = consoleFrame(i)
                if (i == liftIndex && lift < 0f) box.offset(0f, lift)
                if (box.right < 0 || box.left > width) continue
                val pkg = apps[i].pkg
                val hist = apps[i].hist
                val near = abs(i - pos) < 0.5f
                val cover = coverOf(apps[i])
                // the card takes the cover's own shape (a portrait box stays whole), inside the square slot
                val r0 = if (cover != null && !logoOnly) {
                    val a = (cover.width / cover.height.toFloat()).coerceIn(0.6f, 1.8f)
                    if (a < 1f) RectF(box.centerX() - box.height() * a / 2, box.top, box.centerX() + box.height() * a / 2, box.bottom)
                    else { val h2 = min(box.height(), box.width() / a) / 2; val w2 = h2 * a; RectF(box.centerX() - w2, box.centerY() - h2, box.centerX() + w2, box.centerY() + h2) }
                } else box
                val r = if (near) RectF(r0).apply { val dx = width() * (pop - 1f) / 2; val dy = height() * (pop - 1f) / 2; inset(-dx, -dy) } else r0
                // the others lean back a little (cover flow)
                val d = i - pos
                c.save()
                if (!near && view == 1) {
                    camera.save(); camera.rotateY(if (d > 0) -52f else 52f); camera.getMatrix(tilt); camera.restore()
                    tilt.preTranslate(-r.centerX(), -r.centerY()); tilt.postTranslate(r.centerX(), r.centerY())
                    c.concat(tilt)
                }
                val path = Path().apply { addRoundRect(r, rr * scale, rr * scale, Path.Direction.CW) }
                if (near) {
                    c.drawRoundRect(r, rr, rr, shadowPaint)
                    // a soft reflection on the floor
                    if (cover != null && !logoOnly) {
                        val rh = r.height() * 0.28f
                        val rf = RectF(r.left, r.bottom + context.dp(6), r.right, r.bottom + context.dp(6) + r.height())
                        val layer = c.saveLayer(rf.left, rf.top, rf.right, rf.top + rh, null)
                        c.save(); c.scale(1f, -1f, rf.centerX(), rf.centerY())
                        reflectPaint.alpha = 90
                        c.drawBitmap(cover, null, rf, reflectPaint)
                        c.restore()
                        fadePaint.shader = android.graphics.LinearGradient(0f, rf.top, 0f, rf.top + rh, 0x88000000.toInt(), 0x00000000, android.graphics.Shader.TileMode.CLAMP)
                        c.drawRect(rf.left, rf.top, rf.right, rf.top + rh, fadePaint)
                        c.restoreToCount(layer)
                    }
                }
                c.save(); c.clipPath(path)
                if (cover != null) {
                    if (logoOnly) { c.drawRect(r, cardFill); val fit = fitInto(cover, r, 0.12f); c.drawBitmap(cover, null, fit, bmpPaint) }
                    else c.drawBitmap(cover, null, r, bmpPaint)
                } else {
                    c.drawRect(r, cardFill)
                    val icon = icons.getOrPut(pkg) { Apps.icon(context, pkg) }
                    val s = r.height() * 0.42f
                    icon?.setBounds((r.centerX() - s / 2).toInt(), (r.centerY() - s / 2).toInt(), (r.centerX() + s / 2).toInt(), (r.centerY() + s / 2).toInt())
                    icon?.draw(c)
                }
                // the others: smaller and dimmed, their name below
                if (!near) {
                    val k = ((1f - scale) / 0.5f).coerceIn(0f, 1f)
                    dim.color = ((k * 130).toInt() shl 24)
                    c.drawRect(r, dim)
                }
                c.restore()
                // running now: a thin frame in the design's colour around the card
                val running = hist == null && pkg !in idle
                if (running) c.drawRoundRect(r, rr * scale, rr * scale, runEdge)
                // running now (a live task, not just history): a play mark in the upper left corner, in the design's colour
                if (running) {
                    val ps = (r.width() * (if (near) 0.16f else 0.2f)).coerceAtLeast(context.dp(18).toFloat())
                    val px = r.left + ps * 0.5f + context.dp(6); val py = r.top + ps * 0.5f + context.dp(6)
                    badgeRing.color = 0x99000000.toInt(); c.drawCircle(px, py, ps / 2, badgeRing)
                    badgeRing.color = pal.primary
                    val tri = Path().apply {
                        moveTo(px - ps * 0.14f, py - ps * 0.22f); lineTo(px + ps * 0.24f, py); lineTo(px - ps * 0.14f, py + ps * 0.22f); close()
                    }
                    c.drawPath(tri, badgeRing)
                }
                // the emulator's own icon on a round mark at the lower right corner (games only)
                if (badges && Apps.typeOf(pkg) != AppType.APP) {
                    val bs = (r.width() * (if (near) 0.22f else 0.26f)).coerceAtLeast(context.dp(22).toFloat())
                    val cx = r.right - bs * 0.32f; val cy = r.bottom - bs * 0.32f
                    badgeRing.color = 0xFF1B1F27.toInt(); c.drawCircle(cx, cy, bs / 2 + context.dp(3), badgeRing)
                    badgeRing.color = android.graphics.Color.WHITE; c.drawCircle(cx, cy, bs / 2, badgeRing)
                    val ic = icons.getOrPut(pkg) { Apps.icon(context, pkg) }
                    val isz = bs * 0.72f
                    ic?.setBounds((cx - isz / 2).toInt(), (cy - isz / 2).toInt(), (cx + isz / 2).toInt(), (cy + isz / 2).toInt())
                    ic?.draw(c)
                }
                c.restore()
                if (!near) {
                    // cover flow: the cards overlap, so no names under them (the title above names the chosen one)
                    if (view != 1) {
                        // the name within the card's own width, up to two lines (never into the neighbour's)
                        val w = (box.width() - context.dp(6)).toInt().coerceAtLeast(1)
                        val lay = android.text.StaticLayout.Builder.obtain(hist?.title ?: Apps.label(context, pkg), 0, (hist?.title ?: Apps.label(context, pkg)).length, labelPaint, w)
                            .setAlignment(android.text.Layout.Alignment.ALIGN_NORMAL).setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build()
                        c.save(); c.translate(box.centerX(), box.bottom + labelPaint.textSize * 0.6f); lay.draw(c); c.restore()
                    }
                    continue
                }
                if (marked) {
                    val g = context.dp(7).toFloat()
                    if (pal.focusCorners) drawMark(c, i, RectF(r).apply { inset(-g, -g) }, rr + g)
                    else c.drawRoundRect(RectF(r).apply { inset(-g / 2, -g / 2) }, rr + g / 2, rr + g / 2, edge)
                }
                // where you left off: the last picture small at the corner (optional)
                if (lastShot && hist == null) Snapshots.get(context, pkg)?.let { shot ->
                    val tw = r.width() * 0.46f
                    val th = tw * 9f / 16f
                    val tr = RectF(r.right - tw * 0.8f, r.bottom - th * 0.7f, r.right - tw * 0.8f + tw, r.bottom - th * 0.7f + th)
                    val tp = Path().apply { addRoundRect(tr, context.dp(8).toFloat(), context.dp(8).toFloat(), Path.Direction.CW) }
                    c.save(); c.clipPath(tp)
                    val cr = contentOf(shot)
                    c.drawBitmap(shot, cr, tr, bmpPaint)
                    c.restore()
                    c.drawRoundRect(tr, context.dp(8).toFloat(), context.dp(8).toFloat(), thumbEdge)
                }
                if (hist == null) screenOf[pkg]?.let { sc ->
                    val label = if (sc == 2) t("▼ Unten", "▼ Bottom") else t("▲ Oben", "▲ Top")
                    val p = context.dp(6).toFloat()
                    val w = badgeText.measureText(label) + p * 2
                    val h = badgeText.textSize + p * 1.4f
                    // top right: the play mark has the top left
                    val br = RectF(r.right - p * 1.5f - w, r.top + p * 1.5f, r.right - p * 1.5f, r.top + p * 1.5f + h)
                    c.drawRoundRect(br, h / 2, h / 2, badgeFill)
                    c.drawText(label, br.left + p, br.bottom - p * 0.9f, badgeText)
                }
                // play time under the cover
                infoOf(pkg)?.let { c.drawText(it, box.centerX(), box.bottom + infoPaint.textSize * 2.1f, infoPaint) }
            }
        }

        private fun frame(i: Int): Pair<RectF, Float> {
            if (console) return consoleFrame(i)
            val h = height * tall
            // the slot every card sits in: 16:9, as wide as allowed
            val w = min(h * 16f / 9f, width * wide)
            // the card in the game's own shape: narrower shapes may use the full height
            val a = aspectOf(i)
            val cw = min(w, h * a)
            val ch = cw / a
            val gap = context.dp(22).toFloat()
            val d = i - pos
            val ad = abs(d)
            val small = 0.66f
            val scale = if (ad <= 1f) 1f - (1f - small) * ad else small
            // distance of the centres: selected to neighbour, then neighbour to neighbour
            val first = w / 2f + gap + w * small / 2f
            val next = w * small + gap
            val off = if (ad <= 1f) ad * first else first + (ad - 1f) * next
            val cx = width / 2f + Math.signum(d) * off
            val cy = height * 0.47f
            return RectF(cx - cw * scale / 2f, cy - ch * scale / 2f, cx + cw * scale / 2f, cy + ch * scale / 2f) to scale
        }

        override fun onDraw(c: Canvas) {
            if (apps.isEmpty()) {
                c.drawText(tr("Keine offenen Apps"), width / 2f, height / 2f, emptyPaint)
                return
            }
            if (console) { drawConsole(c); return }
            val order = apps.indices.sortedByDescending { abs(it - pos) }
            for (i in order) {
                val (r, scale) = frame(i)
                if (i == liftIndex && lift < 0f) r.offset(0f, lift)
                if (r.right < 0 || r.left > width) continue
                if (cocoon) {
                    val o = RectF(r).apply { inset(-framePad * scale, -framePad * scale) }
                    c.drawRoundRect(o, radius + framePad, radius + framePad, cardFill)
                }
                val path = shape(r)
                val shot = Snapshots.get(context, apps[i].pkg)
                c.save()
                c.clipPath(path)
                if (shot != null) {
                    // the picture without black bars, centre-cropped into the card
                    val cr = contentOf(shot)
                    val sr = cr.width() / cr.height().toFloat()
                    val rr = r.width() / r.height()
                    val src = if (sr > rr) {
                        val w = cr.height() * rr
                        Rect((cr.centerX() - w / 2).toInt(), cr.top, (cr.centerX() + w / 2).toInt(), cr.bottom)
                    } else {
                        val h = cr.width() / rr
                        Rect(cr.left, (cr.centerY() - h / 2).toInt(), cr.right, (cr.centerY() + h / 2).toInt())
                    }
                    c.drawBitmap(shot, src, r, bmpPaint)
                } else {
                    c.drawRect(r, cardFill)
                    val icon = icons.getOrPut(apps[i].pkg) { Apps.icon(context, apps[i].pkg) }
                    val s = r.height() * 0.36f
                    icon?.setBounds((r.centerX() - s / 2).toInt(), (r.centerY() - s / 2).toInt(), (r.centerX() + s / 2).toInt(), (r.centerY() + s / 2).toInt())
                    icon?.draw(c)
                }
                // the cards at the side are dimmed
                val k = ((1f - scale) / (1f - 0.66f)).coerceIn(0f, 1f)
                if (k > 0f) {
                    dim.color = (pal.surface and 0x00FFFFFF) or ((k * 120).toInt() shl 24)
                    c.drawRect(r, dim)
                }
                c.restore()
                // which screen the app lies on
                screenOf[apps[i].pkg]?.let { sc ->
                    val label = if (sc == 2) t("▼ Unten", "▼ Bottom") else t("▲ Oben", "▲ Top")
                    val p = context.dp(6).toFloat()
                    val w = badgeText.measureText(label) + p * 2
                    val h = badgeText.textSize + p * 1.4f
                    val br = RectF(r.left + p * 1.5f, r.top + p * 1.5f, r.left + p * 1.5f + w, r.top + p * 1.5f + h)
                    if (br.right < r.right) {
                        c.drawRoundRect(br, h / 2, h / 2, badgeFill)
                        c.drawText(label, br.left + p, br.bottom - p * 0.9f, badgeText)
                    }
                }
                if (abs(i - pos) < 0.5f) {
                    if (!marked) {}
                    else if (pal.focusCorners) {
                        // corner brackets just outside the card (outside the white frame in Cocoon)
                        val g = context.dp(7).toFloat() + framePad
                        drawMark(c, i, RectF(r).apply { inset(-g, -g) }, radius + g)
                    } else if (cocoon) {
                        val o = RectF(r).apply { inset(-framePad - edge.strokeWidth / 2, -framePad - edge.strokeWidth / 2) }
                        c.drawRoundRect(o, radius + framePad + edge.strokeWidth / 2, radius + framePad + edge.strokeWidth / 2, edge)
                    } else c.drawPath(shape(r), edge)
                }
                else {
                    // name under the card, only for the part of the card that is on screen
                    val pad = context.dp(12).toFloat()
                    val left = r.left.coerceAtLeast(pad)
                    val right = r.right.coerceAtMost(width - pad)
                    if (right - left > context.dp(40)) {
                        val label = TextUtils.ellipsize(Apps.label(context, apps[i].pkg), labelPaint, right - left, TextUtils.TruncateAt.END).toString()
                        c.drawText(label, (left + right) / 2f, r.bottom + labelPaint.textSize * 1.5f, labelPaint)
                    }
                }
            }
        }

        private var downX = 0f
        private var downY = 0f
        private var downPos = 0f
        private var downScroll = 0f
        private var mode = 0 // 0 undecided, 1 scrolling, 2 swiping a card up
        private var lift = 0f
        private var liftIndex = -1

        /** Distance between two neighbouring cards (for dragging). */
        private fun pitch(): Float {
            if (console) { val big = consoleBig(); return big * 0.5f + context.dp(26) }
            val h = height * tall
            val w = min(h * 16f / 9f, width * wide)
            return w * 0.66f + context.dp(22)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anim?.cancel()
                    downX = e.x; downY = e.y; downPos = pos; mode = 0
                    liftIndex = if (vertical) -1 else apps.indices.firstOrNull { frame(it).first.contains(e.x, e.y) } ?: -1
                    downScroll = scrollY
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    val dy = e.y - downY
                    val slop = context.dp(10)
                    if (mode == 0 && (abs(dx) > slop || abs(dy) > slop)) mode = if (abs(dy) > abs(dx) && dy < 0 && liftIndex >= 0) 2 else 1
                    if (mode == 1 && vertical) {
                        val max = ((tiles().maxOfOrNull { it.bottom } ?: 0f) + context.dp(12) - height).coerceAtLeast(0f)
                        scrollAnim?.cancel(); scrollY = (downScroll - dy).coerceIn(0f, max); invalidate()
                    } else if (mode == 1 && apps.isNotEmpty()) {
                        pos = (downPos - dx / pitch()).coerceIn(-0.3f, apps.size - 0.7f)
                        invalidate()
                    } else if (mode == 2) {
                        lift = dy.coerceAtMost(0f)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    when (mode) {
                        0 -> if (e.actionMasked == MotionEvent.ACTION_UP) apps.indices.firstOrNull { (if (vertical) tileRect(it) else frame(it).first)?.contains(e.x, e.y) == true }?.let(onTap)
                        1 -> if (!vertical) onScroll(Math.round(pos).coerceIn(0, (apps.size - 1).coerceAtLeast(0)))
                        2 -> {
                            val i = liftIndex
                            if (-lift > height * 0.18f && i >= 0) onSwipeUp(i)
                            lift = 0f
                            liftIndex = -1
                            invalidate()
                        }
                    }
                    mode = 0
                }
            }
            return true
        }
    }
}
