package io.github.ninte86hl.hugminn

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Hugminn's core: takes over the handheld's Home key (it arrives here as KEYCODE_MOVE_HOME from the
 * built-in controller) and turns single, double and long presses into the configured actions.
 * While the Game Switcher or Control Center is open, all controller keys go to them.
 */
class HugminnService : AccessibilityService() {

    companion object {
        @Volatile var instance: HugminnService? = null
        /** Set by the device test while it waits for buttons (Home included). */
        @Volatile var keyProbe: ((Int) -> Unit)? = null
        /** Device test, extra buttons: every key goes here (a copy) and nowhere else – power aside. */
        @Volatile var keyTap: ((KeyEvent) -> Unit)? = null
        /** Sees every key (without taking it): the setup's button test works whichever window has the focus. */
        @Volatile var keyWatch: ((Int) -> Unit)? = null
        /** The setup wizard waits for the switcher / Control Center to be opened ("switcher", "cc"). */
        @Volatile var overlayOpened: ((String) -> Unit)? = null
    }

    val ui = Handler(Looper.getMainLooper())
    lateinit var prefs: Prefs
        private set
    lateinit var own: OwnSwitcher
    /** Last time the app in front showed any window activity (tells a swipe from an app apart). */
    @Volatile private var appEventAt = 0L
    fun appRecentlyInFront() = SystemClock.uptimeMillis() - appEventAt < 2500
    val anySwitcherOpen get() = ::own.isInitialized && own.isOpen

    /** Opens Hugminn's own switcher for the swipe gesture (Android's recents view is underneath). */
    fun openOwnFromSwipe() {
        if (own.isOpen || controlCenter.isOpen) return
        own.open(swipe = true)
    }

    /** Keeps pictures of the app in front up to date (for the own switcher). */
    private val snapshotTick = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 7000)
            // also with Android's switcher chosen: the combination (switcher + Control Center) is always Hugminn's own
            if (anySwitcherOpen || controlCenter.isOpen) return
            val pkg = foregroundPkg ?: return
            val pm = getSystemService(android.os.PowerManager::class.java)
            if (pm?.isInteractive != true) return
            // the app whose window came last (from the window events): asking Android for the active window
            // here would wait for that app, and keys wait meanwhile, since they pass this thread
            if (windowPkg == pkg && onTopScreen(pkg)) Snapshots.capture(this@HugminnService, pkg)
        }
    }
    lateinit var controlCenter: ControlCenter
        private set
    private var dualMedia: DualMedia? = null
    private var landscape: Landscape? = null
    private val landscapeCheck = Runnable { landscape?.check() }
    private val lastTop = mutableMapOf<Int, String?>()
    /** Two screens: the screen each app was last seen on (switcher badges, also once it lies behind the launcher). */
    val lastScreenOf = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * Two screens: every 15 s a fresh picture of the app on one of the screens (taking turns). Launchers
     * like Cocoon cover both apps on Home, so the moment of opening the switcher is often too late.
     */
    private var snapTurn = 0
    private var snapWhy = ""
    private val dualSnaps = object : Runnable {
        override fun run() {
            ui.removeCallbacks(this)
            ui.postDelayed(this, 15_000)
            val other = Displays.second(this@HugminnService) ?: return
            fun why(s: String) { if (s != snapWhy) { snapWhy = s; Glyphs.note("bildtakt: $s") } }
            if (anySwitcherOpen) return why("Switcher gilt als offen")
            if (::controlCenter.isInitialized && controlCenter.isOpen) return why("Control Center gilt als offen")
            if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return why("Bildschirm aus")
            val id = if (snapTurn++ % 2 == 0) android.view.Display.DEFAULT_DISPLAY else other.id
            val app = topAppOn(id) ?: return why("keine App auf #$id")
            why("läuft")
            Snapshots.capture(this@HugminnService, app, id)
        }
    }

    @Volatile private var dualScreen: Boolean? = null

    /**
     * Dual screen: is [pkg] really what the top screen shows? (After Home the launcher is in front up
     * top, while the last app may still count as "in front" – its card would get the launcher's picture.)
     * Only the windows' titles are compared: asking the app itself could make keys wait.
     */
    private fun onTopScreen(pkg: String): Boolean {
        val dual = dualScreen ?: (Displays.second(this) != null).also { dualScreen = it }
        if (!dual || android.os.Build.VERSION.SDK_INT < 30) return true
        val w = runCatching { windowsOnAllDisplays.get(android.view.Display.DEFAULT_DISPLAY) }.getOrNull()
            ?.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION } ?: return true
        val title = w.title?.toString() ?: return true
        return title == Apps.label(this, pkg)
    }

    /** The app in front on the top screen (null: home screen) – only display 0 counts, not the Thor's lower screen. */
    fun topScreenApp(): String? = topAppOn(android.view.Display.DEFAULT_DISPLAY)

    /** The app in front on screen [id] (null: its launcher, e.g. Cocoon on the Thor's lower screen). */
    /** The newest screen (activity class) of each app, from the window events. */
    val activityOf = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun topAppOn(id: Int): String? {
        // (see pkgOf: the app itself is asked only for a window not known yet)
        if (android.os.Build.VERSION.SDK_INT < 30) return if (id != 0 || homeInFront) null else foregroundPkg
        // the last app known on this screen – unless it has moved to another screen since (Duo: moved game)
        fun last() = lastTop[id]?.takeIf { lastScreenOf[it] == id }
        val wins = runCatching { windowsOnAllDisplays.get(id) }.getOrNull() ?: return last()
        val app = wins.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION } ?: return last()
        val pkg = pkgOf(app) ?: return last()
        // Hugminn's own pause screen (switcher) lies over the app: keep the app
        if (pkg == packageName) return last()
        return (if (Apps.isHome(this, pkg) || pkg.contains("cocoon")) null else pkg).also { lastTop[id] = it; if (it != null) lastScreenOf[it] = id }
    }

    /** The app of each window, by window id (it never changes for a window). */
    private val windowApp = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /**
     * The app a window belongs to. Asking the window itself (root) waits for the app to answer – up to 5 s when it is
     * just starting or closing, and keys pass this thread (Michel 30.12.: the game change hung 5 s, RetroArch's quit
     * keys came late). So it is remembered per window, filled from the window events, and asked only once.
     */
    fun pkgOf(w: android.view.accessibility.AccessibilityWindowInfo): String? {
        windowApp[w.id]?.let { return it }
        val t0 = android.os.SystemClock.uptimeMillis()
        val pkg = runCatching { w.root?.packageName?.toString() }.getOrNull()
        val took = android.os.SystemClock.uptimeMillis() - t0
        if (took > 400) Glyphs.note("fenster: ${pkg ?: "?"} antwortete erst nach $took ms")
        if (pkg != null) rememberWindow(w.id, pkg)
        return pkg
    }

    private fun rememberWindow(id: Int, pkg: String) {
        if (id < 0) return
        if (windowApp.size > 300) windowApp.clear()
        windowApp[id] = pkg
    }

    lateinit var overlay: PerfOverlay
        private set

    private var pendingSingle = false
    /** When Home went down (uptime ms) – the double press is timed from here. */
    private var homeDownAt = 0L
    /** Pocket Duo: scan code of the controller's own double press (F24, Android turns it into Home). */
    private val DUO_DOUBLE = 194
    /** The Duo's double press went on to Retroid: its release goes there too. */
    private var passDuoDouble = false
    /** The Duo's double-press key is down (its release decides: double press, or long press if held). */
    private var duoF24 = false
    /** When Hugminn received that Home down (uptime ms). */
    private var longFired = false
    private var ignoreUp = false
    private val longPress = Runnable {
        longFired = true
        perform(prefs.long)
    }
    private val singlePress = Runnable {
        pendingSingle = false
        // an extra press right after opening (the windows were still coming up) must not close them again
        if ((controlCenter.isOpen || anySwitcherOpen) && android.os.SystemClock.uptimeMillis() - openedAt < 1200) {
            Glyphs.note("home einzeln ignoriert (gerade geöffnet)")
            return@Runnable
        }
        perform(prefs.single)
    }
    /** When a double or long press last opened something (uptime ms). */
    private var openedAt = 0L

    private var lastNight = -1



    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if (lastNight != -1 && night != lastNight) runCatching { overlay.onNightModeChanged() }
        lastNight = night
    }

    override fun onServiceConnected() {
        Root.filesDir = filesDir
        Crash.install(this)
        prefs = Prefs(this)
        prefs.keepOldStyle()
        Apps.chosenHome = prefs.launcherPkg.ifBlank { null }
        // test builds: the "Aufpasser" watches app starts (stage 1: only logs, blocks nothing)
        if (Prefs.dualReady(this)) { RaGuard.start(this); RaGuard.watch(this) }
        AppDrawer.thawLeftover()
        Device.app = applicationContext
        prefs.duoHomeBack()
        DuoFollow.start(this)
        prefs.forgetOld()
        // the Android wallpaper may have changed while Hugminn was off: copy it again in the background
        if (prefs.backdrop == BackdropSource.WALLPAPER) ui.postDelayed({ if (Root.available()) Backdrop.fetchWallpaper(this) { } }, 8_000)
        Lang.init(this)
        watchScreenshots()
        // (pictures of both screens no longer taken)
        ui.postDelayed(cocoonTick, 6_000)
        // Hugminn's own root helper (parallel, full answers); then the controller for RetroArch's quit
        Thread { if (Root.available()) { RootHelper.ensure(this); RetroArch.warmUp(); runCatching { EmuConfig.autoImport(this) } } }.start()
        // Cocoon's start log: the companion and the game-change question as soon as a game is tapped
        LaunchWatch.start(this)
        CocoonMute.reset(this)
        ui.postDelayed(helperWatch, 60_000)
        own = OwnSwitcher(this)
        own.refresh()
        // (no more pictures of the apps: the switcher shows artwork and icons)
        controlCenter = ControlCenter(this)
        dualMedia = DualMedia(this).also { it.start() }
        landscape = Landscape(this)
        NavBar.resume(this)
        Device.refreshLayout(this)
        if (Root.available()) Displays.collectLeds()
        FeedbackBubble.start(this)
        // the tablet view (test builds) is gone for good: a density it left behind goes back to the old value
        Thread {
            val sp = getSharedPreferences("hugminn", MODE_PRIVATE)
            sp.all.keys.filter { it.startsWith("wideRestore") }.forEach { k ->
                val back = sp.getInt(k, -1)
                val id = k.removePrefix("wideRestore").toIntOrNull() ?: 0
                if (back >= 0 && Root.available()) Root.exec(if (back > 0) "wm density $back -d $id" else "wm density reset -d $id")
                sp.edit().remove(k).apply()
            }
            listOf("wideOn", "wideApps", "wideDpi", "wideKeep", "wideOn2", "wideApps2").forEach { sp.edit().remove(it).apply() }
        }.start()
        overlay = PerfOverlay(this)
        instance = this
        if (prefs.overlayOn) ui.post { runCatching { overlay.show() } }
        // Keep the firmware from killing Hugminn in the background: its whitelist, on every start once
        // root answers (it was missing on a Pocket 5 that hadn't run the automatic grants)
        Thread {
            repeat(20) { if (!Root.available()) Thread.sleep(1000) }
            if (Root.available() && !Device.whitelisted(this)) Device.ensureWhitelist(this)
        }.start()
        if (Device.autoGrant(this)) Thread {
            Device.ensureWhitelist(this)
            listOfNotNull(
                android.Manifest.permission.POST_NOTIFICATIONS.takeIf { BuildConfig.BETA },
                android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.ACCESS_FINE_LOCATION,
            ).forEach { perm ->
                if (checkSelfPermission(perm) != android.content.pm.PackageManager.PERMISSION_GRANTED) Root.exec("pm grant $packageName $perm")
            }
        }.start()
        Bt.listenBattery(this)
        // an external controller went away while the built-in controls are off: switch them back on
        runCatching {
            getSystemService(android.hardware.input.InputManager::class.java)?.registerInputDeviceListener(object : android.hardware.input.InputManager.InputDeviceListener {
                // only a real external controller counts: switching the built-in controls off removes
                // Retroid's own controller device, which must not switch them right back on
                val pads = android.view.InputDevice.getDeviceIds().filter { Device.isExternalPad(it) }.toMutableSet()
                override fun onInputDeviceAdded(id: Int) {
                    WakeDiag.note("Eingabegerät neu: ${android.view.InputDevice.getDevice(id)?.name} (id=$id)")
                    if (Device.isExternalPad(id)) pads += id
                }
                override fun onInputDeviceChanged(id: Int) { WakeDiag.note("Eingabegerät geändert: id=$id") }
                override fun onInputDeviceRemoved(id: Int) {
                    WakeDiag.note("Eingabegerät weg: id=$id")
                    if (!pads.remove(id)) return
                    ui.postDelayed({
                        if (Root.available() && !Device.externalPad() && Device.builtinOff(this@HugminnService)) Device.setBuiltin(this@HugminnService, true) {
                            Notice.show(this@HugminnService, t("Controller getrennt – eingebaute Steuerung wieder an", "Controller disconnected – built-in controls back on"))
                        }
                    }, 1500)
                }
            }, ui)
        }
        Thread { runCatching { if (Root.available() && Device.autoGrant(this)) Media.enableListener(this) } }.start()
        Capture.resume(this)
        // test builds: an error from the last run is sent once (only with a token set)
        if (BuildConfig.BETA) Thread { runCatching { Feedback.sendErrorLogIfPending(this) } }.start()
        // the Aufpasser said no to Cocoon's start (RetroArch had another game): close RetroArch, start the new game ourselves
        val guardRx = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                val pkg = i.getStringExtra("pkg") ?: return
                // a start that went through with a known game (ES-DE's script): the companion shows it right away
                if (i.action == RaGuard.ACTION_LAUNCH) {
                    val rom = i.getStringExtra("rom")?.ifBlank { null } ?: return
                    GameTitle.setKnown(pkg, rom, i.getStringExtra("title")?.ifBlank { null } ?: GameTitle.fromPath(rom) ?: rom.substringAfterLast('/').substringBeforeLast('.'))
                    runCatching { CocoonArt.launching(this@HugminnService, pkg) }
                    return
                }
                // a game picked in the emulator's own list (melonDS & co.): a card in the switcher
                if (i.action == RaGuard.ACTION_INTERNAL) {
                    val raw = i.getStringExtra("rom")?.ifBlank { null } ?: return
                    Thread { runCatching {
                        val path = GameTitle.pathOfIntent(raw) ?: raw
                        Glyphs.note("verlauf: $pkg startet selbst ${path.substringAfterLast('/')}")
                        if (path.startsWith("/")) History.fromEmulator(this@HugminnService, pkg, path, GameTitle.fromPath(path))
                        // the companion shows this game (Joey64's library hands its game over in the start itself)
                        GameTitle.setKnown(pkg, path, GameTitle.fromPath(path) ?: path.substringAfterLast('/').substringBeforeLast('.'))
                        ui.postDelayed({ runCatching { CocoonArt.tick(this@HugminnService) } }, 800)
                    } }.start()
                    return
                }
                RaGuard.blockedAt = System.currentTimeMillis()
                // RetroArch opened as an app while a game is parked in it
                // a launcher Hugminn can't read started another game: RetroArch kept the old one – say so
                if (i.action == RaGuard.ACTION_STUCK) { Thread { LaunchGuard.askStuck(this@HugminnService, pkg, i.getStringExtra("rom")?.ifBlank { null }) }.start(); return }
                if (i.action == RaGuard.ACTION_PARKED) { Thread { LaunchGuard.askParked(this@HugminnService, pkg, i.getStringExtra("rom")?.ifBlank { null }) }.start(); return }
                val rom = i.getStringExtra("rom"); val core = i.getStringExtra("core"); val title = i.getStringExtra("title")
                // stage 2: the question (A changes, B / Home keep the old game, which RetroArch never left)
                if (rom.isNullOrBlank()) Glyphs.note("aufpasser: Nein, aber Spiel fehlt (core=$core)")
                // Dolphin & co.: asked, closed and started anew by Hugminn
                else if (RaGuard.bridged(pkg)) Thread { LaunchGuard.askBridged(this@HugminnService, pkg, rom, title?.ifBlank { null }) }.start()
                else if (!core.isNullOrBlank()) Thread { LaunchGuard.askGuarded(this@HugminnService, pkg, rom, core, title) }.start()
                // ES-DE's start script knows no core: from ES-DE's log once written, else RetroArch's own history
                else Thread {
                    val found = LaunchGuard.esdeCore(this@HugminnService, rom)
                    if (found != null) LaunchGuard.askGuarded(this@HugminnService, pkg, rom, found, title)
                    else { Glyphs.note("aufpasser: Core für $rom nicht gefunden – Hinweis statt Wechsel"); LaunchGuard.askStuck(this@HugminnService, pkg, RetroArch.lastContent(pkg)) }
                }.start()
            }
        }
        val guardFilter = android.content.IntentFilter(RaGuard.ACTION_BLOCKED).apply { addAction(RaGuard.ACTION_PARKED); addAction(RaGuard.ACTION_STUCK); addAction(RaGuard.ACTION_LAUNCH); addAction(RaGuard.ACTION_INTERNAL) }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(guardRx, guardFilter, android.content.Context.RECEIVER_EXPORTED)
        else registerReceiver(guardRx, guardFilter)
        // screen off during a video: stop and save it cleanly
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                if (Capture.recording && prefs.recStopOnSleep) Capture.stopRecord(this@HugminnService)
                // nothing of Hugminn left on the lock screen when the screen comes back on
                runCatching { closeOverlays() }
                DuoFollow.screenOff(this@HugminnService)
            }
        }, android.content.IntentFilter(Intent.ACTION_SCREEN_OFF))
        // waking up: if the built-in controls are off and no external controller came back (e.g. it went
        // to sleep with the handheld), switch them on again, so the handheld can always be used
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                WakeDiag.start(this@HugminnService)
                DuoFollow.screenOn(this@HugminnService)
                // AYN with two stick colours: the firmware puts its one colour back on waking
                if (Device.aynSplit(this@HugminnService) && LedFx.current() == LedEffect.NONE && Device.stickLeds(this@HugminnService))
                    LedFx.restoreStatic(this@HugminnService, delayMs = 1500)
                ui.postDelayed({
                    Thread {
                        if (Root.available() && Device.builtinOff(this@HugminnService) && !Device.externalPad())
                            Device.setBuiltin(this@HugminnService, true) {
                                Notice.show(this@HugminnService, t("Kein Controller verbunden – eingebaute Steuerung wieder an", "No controller connected – built-in controls back on"))
                            }
                    }.start()
                }, 2500)
            }
        }, android.content.IntentFilter(Intent.ACTION_SCREEN_ON))
        // Low battery: the sticks pulse red
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                val level = i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val st = i.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                val charging = st == android.os.BatteryManager.BATTERY_STATUS_CHARGING || st == android.os.BatteryManager.BATTERY_STATUS_FULL
                if (level >= 0) Thread { runCatching { LedFx.battery(this@HugminnService, level * 100 / scale, charging) } }.start()
            }
        }, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        // the D-pad read by Hugminn's injector while Select is held (M64Plus AE, Flycast)
        run {
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: Intent) { M64Layer.hatPressed(this@HugminnService, i.getIntExtra("d", -1)) }
            }
            val f = android.content.IntentFilter("$packageName.HAT")
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, android.content.Context.RECEIVER_EXPORTED) else registerReceiver(r, f)
        }
        // monitor on USB-C (Retroid Connect TV): its tile only shows while one is connected
        if (ExternalDisplay.retroidSettings(this)) ExternalDisplay.watch(this)
        // the fan curve on the real scale (15.12.): once, everyone's curve goes to the new standard
        getSharedPreferences("hugminn", MODE_PRIVATE).let { sp ->
            if (!sp.getBoolean("fanCurveV2", false)) { prefs.fanCurve = FanCurve.DEFAULT; sp.edit().putBoolean("fanCurveV2", true).apply() }
        }
        // first start: measure this device's fan (full speed, a few seconds loud); own fan curve chosen last
        // time keeps running – after the test, so the two don't fight over the fan
        if (getSharedPreferences("hugminn", MODE_PRIVATE).getBoolean("fan_measured", false)) {
            if (prefs.fanCustom) Thread { if (FanCurve.available()) FanCurve.start(this) }.start()
        } else ui.postDelayed({
            FanCurve.measure(this) { if (prefs.fanCustom && FanCurve.available()) FanCurve.start(this) }
        }, 15_000)
        // Energiesparen chosen last time: the caps again
        Thread { runCatching { PerfEco.resume(this) } }.start()
        // LED effect chosen last time keeps running
        Thread { runCatching { LedFx.resume(this) } }.start()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        closeOverlays()
        dualMedia?.stop()
        landscape?.hide()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        DuoFollow.stop(this)
        ui.removeCallbacks(dualSnaps)
        ui.removeCallbacks(cocoonTick)
        ui.removeCallbacks(helperWatch)
        LaunchWatch.stop()
        CocoonArt.hide()
        dualMedia?.stop()
        landscape?.hide()
        FeedbackBubble.stop(this)
        if (::overlay.isInitialized) overlay.hide()
        LedFx.stop()
        FanCurve.stop(restoreSmart = true)
        // the clocks free again (the profile stays chosen for the next start)
        runCatching { PerfEco.off(this, forget = false) }
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    /** Package of the app in the foreground (game), for frame rate and overlay. */
    /** RetroArch in front (left: its game goes into the history). */
    @Volatile private var raInFront: String? = null
    @Volatile var foregroundPkg: String? = null
    /** The app whose window came to the front last (games, launchers, anything but Hugminn and the system bar). */
    @Volatile var windowPkg: String? = null
    /** The home screen (launcher) is in front, not an app. */
    @Volatile var homeInFront = false
        private set
    /** Last opened windows (package/class), for finding firmware dialogs in feedback reports. */
    val windowLog: MutableList<String> = mutableListOf()
    // Retroid's game assistant (its overlay pops up over games) is not an app the user switches to
    private val notApps = setOf("com.android.systemui", "com.android.launcher3", "com.google.android.inputmethod.latin", "com.rp.gameassistant")

        override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // the focus moved between the screens: pause the game or let it go on (two screens)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            (event.windowChanges and (AccessibilityEvent.WINDOWS_CHANGE_FOCUSED or AccessibilityEvent.WINDOWS_CHANGE_ACTIVE)) != 0)
            runCatching { GamePause.check(this) }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (pkg != null) rememberWindow(event.windowId, pkg)
            if (pkg != null && pkg != packageName && pkg != "com.android.systemui") windowPkg = pkg
            // the screen it came up on (a start on the lower screen is known before the app is seen in front there)
            if (pkg != null && pkg != packageName && android.os.Build.VERSION.SDK_INT >= 30 && event.displayId >= 0)
                runCatching { CocoonArt.windowShown(this, pkg, event.displayId) }
            // which screen of the app is in front (an emulator's menu or its game): the free screen follows at once
            val cls = event.className?.toString()
            // melonDS opened its game screen: which game (its own list keeps no file open) – for the switcher
            if (pkg != null && cls?.endsWith("EmulatorActivity") == true && activityOf[pkg] != cls) GameTitle.melonStarted(this, pkg)
            // dialogs and pop-ups lie over the screen below them: they change nothing (unknown names keep the known state)
            if (pkg != null && pkg != packageName && cls != null && cls.contains('.') && !cls.startsWith("android.") && activityOf[pkg] != cls
                && !Regex("(?i)dialog|popup|bottomsheet|toast").containsMatchIn(cls.substringAfterLast('.'))
                && (CocoonArt.kindOf(cls) != null || activityOf[pkg] == null)
                // a menu screen reported right after the game screen (Dolphin: MainActivity starts EmulationActivity,
                // the events come in the wrong order): the game stays
                && !(CocoonArt.kindOf(cls) == true && activityOf[pkg]?.let { CocoonArt.kindOf(it) } == false &&
                    android.os.SystemClock.uptimeMillis() - (gameShownAt[pkg] ?: 0L) < 1_500)
                // a menu screen right after a game start was reported (Dolphin started on the lower screen: only its
                // MainActivity, the trampoline, is reported – the game screen's event never comes): the game counts
                && !(CocoonArt.kindOf(cls) == true && CocoonArt.justLaunched(pkg, 4_000))) {
                activityOf[pkg] = cls
                if (CocoonArt.kindOf(cls) == false) gameShownAt[pkg] = android.os.SystemClock.uptimeMillis()
                CocoonArt.activityChanged(this, pkg)
            }
            if (pkg != null && pkg != packageName) {
                val entry = "$pkg/${event.className}"
                synchronized(windowLog) {
                    if (windowLog.firstOrNull()?.endsWith(entry) != true) {
                        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY).format(java.util.Date())
                        windowLog.add(0, "$t  $entry")
                        while (windowLog.size > 25) windowLog.removeAt(windowLog.lastIndex)
                    }
                }
            }
            // RetroArch leaves the front (Home, another app): its loaded game into the switcher's history
            if (pkg != null && pkg != packageName && !pkg.contains("inputmethod", true) && pkg != "com.android.systemui") {
                val ra = raInFront
                if (ra != null && pkg != ra) Thread { History.fromRetroArch(this, ra) }.start()
                raInFront = pkg.takeIf { RetroArch.isRa(it) }
            }
            if (pkg != null && pkg != packageName && pkg !in notApps && !Apps.isHome(this, pkg) && !pkg.contains("inputmethod", true)) {
                if (foregroundPkg != pkg && ::own.isInitialized) { own.touch(pkg); if (pkg != packageName && !Apps.isHome(this, pkg)) History.addApp(this, pkg) }
                // Thread3D's shortcuts read anew whenever its settings file changed (set up there meanwhile)
                if (foregroundPkg != pkg && pkg.startsWith("org.thread3d")) Thread { runCatching { EmuConfig.importIfChanged(this, pkg) } }.start()
                AppProfiles.onForeground(this, pkg)
                foregroundPkg = pkg
                ShortcutFeedback.foreground(this, pkg)
                homeInFront = false
            } else if (pkg != null && Apps.isHome(this, pkg)) {
                // back on the home screen: profiles of the last app end
                AppProfiles.onForeground(this, null)
                ShortcutFeedback.foreground(this, null)
                homeInFront = true
            }
        }
        // an emulator came to the front: maybe Cocoon just started another game in it while one was still open
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) (event.packageName?.toString() ?: topAppOn(android.view.Display.DEFAULT_DISPLAY))?.let { p ->
            if (p != packageName && Apps.typeOf(p) != AppType.APP && SystemClock.uptimeMillis() - guardAt > 2_000) { guardAt = SystemClock.uptimeMillis(); LaunchGuard.check(this, p) }
        }
        // Azahar redraws itself when its design changes: the screen below follows at once
        if (event.packageName?.startsWith("org.azahar_emu") == true && event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED)
            CocoonArt.themeMaybeChanged(this, event.packageName.toString())
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            dualMedia?.kick()
            // a game paused for the app list: on again once its screen has the focus
            runCatching { AppDrawer.checkResume(this) }
            ui.removeCallbacks(focusFollow)
            ui.postDelayed(focusFollow, 700)
            // the companion on the free screen follows at once (show and hide), not only with the next tick
            ui.removeCallbacks(artKick)
            ui.postDelayed(artKick, 150)
            ui.removeCallbacks(landscapeCheck)
            ui.postDelayed(landscapeCheck, 150)
        }
        if (event.packageName?.toString() == foregroundPkg) appEventAt = SystemClock.uptimeMillis()
    }

    private var shotsAt = 0L

    /**
     * Android's own screenshot (Power + Volume down) shows no confirmation while the Control Center or
     * the switcher covers the screen, so Hugminn shows one when a new picture appears meanwhile.
     */
    private fun watchScreenshots() {
        val o = object : android.database.ContentObserver(ui) {
            override fun onChange(selfChange: Boolean, uris: Collection<android.net.Uri>, flags: Int) {
                if (flags and android.content.ContentResolver.NOTIFY_INSERT == 0) return
                if (!::controlCenter.isInitialized || (!controlCenter.isOpen && !anySwitcherOpen)) return
                val now = System.currentTimeMillis()
                if (now - Shot.savedAt < 4_000 || now - shotsAt < 3_000) return
                shotsAt = now
                Notice.show(this@HugminnService, tr("Screenshot gespeichert"))
            }
        }
        runCatching { contentResolver.registerContentObserver(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, o) }
    }

    private val systemKeys = setOf(
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_SYSRQ, KeyEvent.KEYCODE_CAMERA,
    )

    /** Test build: the last key events with their device (to see what an external controller sends). */
    val keyLog = java.util.ArrayDeque<String>()

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (RetroArch.injecting) return false // Hugminn presses RetroArch's quit hotkey: straight to RetroArch
        if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) DuoFollow.volumeKey()
        if (!WakeDiag.active) return onKeyEventInner(event)
        val t0 = android.os.SystemClock.uptimeMillis()
        val r = onKeyEventInner(event)
        WakeDiag.key(event.keyCode, event.action == KeyEvent.ACTION_DOWN, event.eventTime, android.os.SystemClock.uptimeMillis() - t0, r)
        return r
    }

    private fun onKeyEventInner(event: KeyEvent): Boolean {
        if (!::prefs.isInitialized) return false
        if (BuildConfig.BETA) synchronized(keyLog) {
            val dev = event.device
            keyLog.addLast("${java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date())} ${KeyEvent.keyCodeToString(event.keyCode)} ${if (event.action == KeyEvent.ACTION_DOWN) "down" else "up"}${if (event.repeatCount > 0) " r${event.repeatCount}" else ""} · ${dev?.name} (extern=${dev?.isExternal}, quelle=0x${Integer.toHexString(event.source)})")
            while (keyLog.size > 40) keyLog.removeFirst()
        }
        keyWatch?.let { w -> if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) { val c = event.keyCode; ui.post { w(c) } } }
        keyTap?.let { l ->
            if (event.keyCode != KeyEvent.KEYCODE_POWER) { val copy = KeyEvent(event); ui.post { l(copy) }; return true }
        }
        // AYN's own button (Thor): it sends Home, but belongs to AYN – its menu, closing it, screen off
        if (Device.isAynKey(event)) return false
        // the device test asks for the Home button: it goes there instead of opening anything
        keyProbe?.let { probe ->
            if (event.keyCode == KeyEvent.KEYCODE_HOME || event.keyCode == KeyEvent.KEYCODE_MOVE_HOME) {
                if (event.action == KeyEvent.ACTION_UP) ui.post { probe(KeyEvent.KEYCODE_HOME) }
                return true
            }
        }
        // Pocket Classic: the firmware tells single, double and long apart itself – a single press
        // arrives as Back, a double click as one Home (the Backs are swallowed), held as a long Back.
        // Back is on the face buttons and touch anyway, so the button becomes a full Home button.
        if (Device.noSticks && event.keyCode == KeyEvent.KEYCODE_BACK && Device.retroidPad(event.device)) return onClassicKey(event, false)
        // the "close game?" question takes Home on every device (also the Classic's own Home handling)
        if (LaunchGuard.asking && (event.keyCode == KeyEvent.KEYCODE_HOME || event.keyCode == KeyEvent.KEYCODE_MOVE_HOME)) return onHome(event)
        if (Device.noSticks && (event.keyCode == KeyEvent.KEYCODE_HOME || event.keyCode == KeyEvent.KEYCODE_MOVE_HOME)) return onClassicKey(event, true)
        if (event.keyCode == KeyEvent.KEYCODE_MOVE_HOME || event.keyCode == KeyEvent.KEYCODE_HOME) return onHome(event)
        // extra buttons (paddles, M1/M2) – only once the person gave them something to do
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_C || event.keyCode == KeyEvent.KEYCODE_BUTTON_Z) onExtraKey(event)?.let { return it }
        // Retroid's Back button held: an action of its own (switcher on the Duo); a short press stays Back
        if (event.keyCode == KeyEvent.KEYCODE_BACK && !Device.noSticks && (prefs.backLong != Action.NONE || CocoonArt.dismissed) &&
            Device.retroidPad(event.device) && !controlCenter.isOpen && !anySwitcherOpen) return onBackKey(event)
        // an external controller (e.g. 8BitDo over Bluetooth): its Home/Guide button counts as Home
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_MODE && prefs.padHome && event.device?.isExternal == true) return onHome(event, forced = true)
        // the power key closes everything of Hugminn first, so Android's power menu is never hidden behind it
        if (event.keyCode == KeyEvent.KEYCODE_POWER && event.action == KeyEvent.ACTION_DOWN) ui.post { runCatching { closeOverlays() } }
        // the device's own keys always reach Android (volume, power, screenshot with Power + Volume down)
        if (event.keyCode in systemKeys) return false
        // the overlays go by button position (north, west …), the same on every layout
        val ev = Glyphs.logical(event)
        return try {
            when {
                // the "game still open" question (may sit on the other screen, which gets no keys of its own)
                LaunchGuard.asking -> LaunchGuard.onKey(ev)
                comboMode -> comboKey(ev)
                controlCenter.isOpen -> controlCenter.onKey(ev)
                own.isOpen -> own.onKey(ev)
                // Hugminn's app list on the free screen: a game in front on the other screen keeps the buttons
                // there (Duo), so they come to the list from here (the raw key: the list maps the layout itself)
                AppDrawer.isOpen -> AppDrawer.onKey(event)
                // M64Plus AE: Select + button → its hidden function keys (raw codes, as the shortcuts are stored);
                // otherwise a used emulator shortcut only shows its sign
                else -> (StartTiming.key(this, event) == Unit && M64Layer.onKey(this, event) || ShortcutFeedback.take(this, event)).also { if (!it) ShortcutFeedback.onKey(this, event) }
            }
        } catch (t: Throwable) {
            Crash.note(this, t)
            runCatching { closeOverlays() }
            true
        }
    }

    /**
     * The Pocket Duo's own controller (it reports single and double presses itself). An external
     * controller on the Duo – Guide or Home button – goes the normal way with Hugminn's own timing.
     */
    private fun duoPad(e: KeyEvent) = Device.isDuo && Device.retroidPad(e.device)

    private fun onHome(e: KeyEvent, forced: Boolean = false): Boolean {
        // the "close game?" question: Home = to the start screen (the old game stays as it is)
        if (LaunchGuard.asking) { if (e.action == KeyEvent.ACTION_UP) LaunchGuard.toHome(); return true }
        val p = prefs
        // locked (lock screen after waking up): Home stays Android's, nothing of Hugminn opens there
        if (getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) {
            closeOverlays()
            return false
        }
        val overlayOpen = controlCenter.isOpen || anySwitcherOpen
        // Untouched setup and nothing open: let Android handle Home itself (a controller's Guide button
        // has no meaning for Android, so Hugminn performs the single press itself then).
        if (!forced && !overlayOpen && p.single == Action.HOME && p.double == Action.NONE && p.long == Action.NONE) return false
        when (e.action) {
            KeyEvent.ACTION_DOWN -> {
                if (e.repeatCount > 0) return true
                // picture of the game right now, before anything covers it (own switcher)
                if (!overlayOpen && !pendingSingle) foregroundPkg?.let { fg ->
                    if (windowPkg == fg && onTopScreen(fg)) Snapshots.capture(this, fg)
                }
                if (!overlayOpen) Displays.second(this)?.let { topAppOn(android.view.Display.DEFAULT_DISPLAY); topAppOn(it.id) }
                Glyphs.note("home down · Verzögerung ${android.os.SystemClock.uptimeMillis() - e.eventTime} ms · ${e.device?.name} · layout=${if (Glyphs.nintendoLayout()) "retro" else "modern"} · scan=${e.scanCode} · wartet auf zweiten=$pendingSingle · zweimal=${p.double} lange=${p.long} (${p.doubleMs} ms)")
                // Pocket Duo: its controller tells single and double apart itself – a single press arrives as
                // Home (scan code 102) right away, a double press as one short tap of F24 (scan code 194)
                if (duoPad(e) && e.scanCode == DUO_DOUBLE && p.double == Action.RETROID && !overlayOpen) {
                    // left to Retroid: its system opens its own control center from this key
                    ui.removeCallbacks(singlePress)
                    pendingSingle = false
                    passDuoDouble = true
                    return false
                }
                if (duoPad(e) && e.scanCode == DUO_DOUBLE) {
                    // decided on release: held, it is still a long press
                    ui.removeCallbacks(singlePress)
                    pendingSingle = false
                    duoF24 = true
                    longFired = false
                    if (p.long != Action.NONE) ui.postDelayed(longPress, p.longMs.toLong())
                    return true
                }
                if (pendingSingle) {
                    ui.removeCallbacks(singlePress)
                    pendingSingle = false
                    ignoreUp = true
                    perform(p.double)
                    return true
                }
                longFired = false
                homeDownAt = e.eventTime.takeIf { it > 0 } ?: android.os.SystemClock.uptimeMillis()
                if (p.long != Action.NONE) ui.postDelayed(longPress, p.longMs.toLong())
            }
            KeyEvent.ACTION_UP -> {
                if (passDuoDouble && e.scanCode == DUO_DOUBLE) { passDuoDouble = false; return false }
                ui.removeCallbacks(longPress)
                Glyphs.note("home up · scan=${e.scanCode} · lang=$longFired")
                if (duoF24) {
                    duoF24 = false
                    if (!longFired) perform(p.double)
                    longFired = false
                    return true
                }
                when {
                    ignoreUp -> ignoreUp = false
                    longFired -> {}
                    // Duo: the double press comes as a key of its own, a single one needn't wait for a second
                    p.double == Action.NONE || (duoPad(e) && e.scanCode != DUO_DOUBLE) -> perform(p.single)
                    else -> {
                        // The wait for a second press counts from pressing down, not from letting go: some
                        // firmwares (Pocket Duo) hand the release on late, which ate up the time for the second press.
                        val wait = (homeDownAt + p.doubleMs + 120 - android.os.SystemClock.uptimeMillis()).coerceAtLeast(80)
                        Glyphs.note("home up nach ${android.os.SystemClock.uptimeMillis() - homeDownAt} ms · warte noch $wait ms")
                        pendingSingle = true
                        ui.postDelayed(singlePress, wait)
                    }
                }
            }
        }
        return true
    }

    private var classicLong = false
    private val classicLongPress = Runnable { classicLong = true; perform(prefs.long) }

    private fun onClassicKey(e: KeyEvent, double: Boolean): Boolean {
        // lock screen: the button stays Android's
        if (getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) return false
        when (e.action) {
            KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0 && double) {
                // picture of the game right now, before the switcher covers it
                if (!controlCenter.isOpen && !anySwitcherOpen) foregroundPkg?.let { fg ->
                    if (windowPkg == fg && onTopScreen(fg)) Snapshots.capture(this, fg)
                }
                // right away on the press: the firmware's release comes ~80 ms later
                ui.post { perform(prefs.double) }
            } else if (e.repeatCount == 0) {
                classicLong = false
                if (prefs.long != Action.NONE) ui.postDelayed(classicLongPress, prefs.longMs.toLong())
            }
            KeyEvent.ACTION_UP -> {
                ui.removeCallbacks(classicLongPress)
                if (!double && !classicLong) ui.post { perform(prefs.single) }
                classicLong = false
            }
        }
        return true
    }

    private val extraLong = HashMap<Int, Boolean>()

    /** Short and long press of an extra button; null: nothing set, the key goes on to the game. */
    private fun onExtraKey(e: KeyEvent): Boolean? {
        val code = e.keyCode
        val short = prefs.extraKey(code, false)
        val long = prefs.extraKey(code, true)
        if (short == Action.NONE && long == Action.NONE) return null
        when (e.action) {
            KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) {
                extraLong[code] = false
                if (long != Action.NONE) extraLongPress(code)
            }
            KeyEvent.ACTION_UP -> {
                ui.removeCallbacksAndMessages(extraToken(code))
                if (extraLong[code] != true) perform(short)
                extraLong.remove(code)
            }
        }
        return true
    }

    private fun extraToken(code: Int) = "extra$code"

    private var backHeld = false
    // held Back: the companion screen comes back if it was sent away with Home; otherwise the chosen action
    private val backLongPress = Runnable {
        backHeld = true
        if (CocoonArt.dismissed) { Glyphs.note("zurück lang → Begleiter wieder da"); CocoonArt.undismiss(this) } else perform(prefs.backLong)
    }

    private var backDownAt = 0L

    private fun onBackKey(e: KeyEvent): Boolean {
        when (e.action) {
            KeyEvent.ACTION_DOWN -> if (e.repeatCount == 0) {
                backHeld = false; backDownAt = android.os.SystemClock.uptimeMillis()
                Glyphs.note("zurück down · ${e.device?.name} · layout=${if (Glyphs.nintendoLayout()) "retro" else "modern"} · scan=${e.scanCode} · Verzögerung ${backDownAt - e.eventTime} ms")
                ui.postDelayed(backLongPress, prefs.longMs.toLong())
            }
            KeyEvent.ACTION_UP -> {
                Glyphs.note("zurück up nach ${android.os.SystemClock.uptimeMillis() - backDownAt} ms · Verzögerung ${android.os.SystemClock.uptimeMillis() - e.eventTime} ms")
                ui.removeCallbacks(backLongPress)
                if (!backHeld) performGlobalAction(GLOBAL_ACTION_BACK)
                backHeld = false
            }
        }
        return true
    }

    private fun extraLongPress(code: Int): Runnable = Runnable { extraLong[code] = true; perform(prefs.extraKey(code, true)) }.also { r ->
        // tagged, so the release can take it back
        ui.postAtTime(r, extraToken(code), android.os.SystemClock.uptimeMillis() + prefs.longMs)
    }

    /**
     * The lower screen's own home (Quickstep's app mirror, Cocoon's lower part …) in front, so an app
     * there goes into the background. Started a moment after the top one and checked: a start right
     * after another was sometimes dropped.
     */
    /** The chosen launcher on the top screen, by name (a plain "home" intent can end in Android's chooser). */
    private fun topHome(opts: android.os.Bundle) {
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo
        if (home == null || home.packageName == "android") { performGlobalAction(GLOBAL_ACTION_HOME); return }
        runCatching {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setClassName(home.packageName, home.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts)
        }.onFailure { performGlobalAction(GLOBAL_ACTION_HOME) }
    }

    /** The chosen launcher has a view of its own for the second screen (Cocoon …). */
    fun launcherHasLower(): Boolean {
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName ?: return false
        return packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME), 0).any { it.activityInfo.packageName == home }
    }

    /** Only the launcher's view on the second screen (the game on the top screen goes on). */
    fun lowerLauncherOnly(display: Int) = lowerHome(display, 0)

    private fun lowerHome(display: Int, tries: Int, then: (() -> Unit)? = null) {
        ui.postDelayed({
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_SECONDARY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // the lower home of the chosen launcher, else the system's
            val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
            val all = packageManager.queryIntentActivities(i, 0)
            val pick = (all.firstOrNull { it.activityInfo.packageName == home } ?: all.firstOrNull { it.activityInfo.packageName != "android" })?.activityInfo
            if (pick == null) { Glyphs.note("unten kein Startbildschirm gefunden (${all.size})"); then?.invoke(); return@postDelayed }
            i.setClassName(pick.packageName, pick.name)
            val r = runCatching { startActivity(i, android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle()) }
            Glyphs.note("unten Startbildschirm ${i.component?.shortClassName} · ${r.exceptionOrNull() ?: "ok"}")
            // then the top screen (it takes the focus); checked: if an app stayed below, again (top last again)
            ui.postDelayed({ then?.invoke() }, 200)
            if (tries < 2) ui.postDelayed({ if (topAppOn(display) != null) lowerHome(display, tries + 1, then) }, 700)
        }, if (tries == 0) 0 else 0)
    }

    fun perform(a: Action) {
        // the "close game?" question open: Hugminn's Home (also the Classic's, which comes as Back) answers it
        if (a == Action.HOME && LaunchGuard.asking) { Glyphs.note("aktion HOME → Spielwechsel-Frage"); LaunchGuard.toHome(); return }
        Glyphs.note("aktion $a · offen: combo=$comboMode cc=${::controlCenter.isInitialized && controlCenter.isOpen} switcher=$anySwitcherOpen")
        if (a == Action.BOTH || a == Action.SWITCHER || a == Action.CONTROL_CENTER) openedAt = android.os.SystemClock.uptimeMillis()
        // trying out the overlays in the setup: a single press must not leave the wizard
        if (overlayOpened != null && a == Action.HOME) return
        try {
            performUnsafe(a)
        } catch (t: Throwable) {
            // Never let one broken feature take the whole service (and the accessibility permission) down.
            Crash.note(this, t)
            runCatching { closeOverlays() }
        }
    }


    private fun performUnsafe(a: Action) {
        when (a) {
            Action.NONE -> {}
            Action.HOME -> {
                closeOverlays()
                AppDrawer.close()
                // two screens: Android's Home acts on the screen with the focus – Hugminn's Home always
                // brings the chosen launcher to the top screen
                val top = if (prefs.homeOnTop) Displays.onTop(this) else null
                Glyphs.note("startbildschirm · oben=${top != null} (immer oben=${prefs.homeOnTop}) zweiter=${Displays.second(this)?.id}")
                if (top != null) {
                    // the lower screen first, the top one last: the last one started gets the focus, and
                    // the buttons belong on the top screen
                    val other = Displays.second(this)
                    if (other != null) lowerHome(other.id, 0) { topHome(top) } else topHome(top)
                }
                else performGlobalAction(GLOBAL_ACTION_HOME)
            }
            Action.SWITCHER -> when {
                own.isOpen -> own.close(back = true)
                else -> {
                    controlCenter.close()
                    own.open(swipe = false)
                }
            }
            // Hugminn holds the Home button, so Retroid's firmware never saw the double press: send it two Homes it may keep
            // Retroid's control center opens from the controller's own double press (handed on in onHome);
            // with Hugminn's windows open, that press closes them first
            Action.RETROID -> closeOverlays()
            Action.BOTH -> if (comboMode || controlCenter.isOpen || anySwitcherOpen) closeOverlays() else openCombo()
            Action.BOTTOM_SCREEN -> if (Device.dualFeatures && Root.available()) Thread {
                val on = !Device.bottomScreenOn(this)
                Device.setBottomScreen(on) {
                    Notice.show(this, if (on) t("Unterer Bildschirm an", "Lower screen on") else t("Unterer Bildschirm aus", "Lower screen off"), corner = true)
                }
            }.start()
            Action.CONTROL_CENTER -> if (controlCenter.isOpen) controlCenter.close() else controlCenter.open()
            Action.RECENTS -> {
                closeOverlays()
                performGlobalAction(GLOBAL_ACTION_RECENTS)
            }
            Action.SCREENSHOT -> { closeOverlays(); Capture.screenshot(this) }
            Action.RECORD -> { closeOverlays(); Capture.toggleRecord(this) }
            Action.REPLAY -> Capture.saveReplay(this)
            Action.LAST_APP -> {
                closeOverlays()
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                ui.postDelayed({ performGlobalAction(GLOBAL_ACTION_RECENTS) }, 280)
            }
        }
    }

    // ---------- switcher + Control Center on two screens ----------

    /** Both are open together, one per screen; the buttons go to one of them ([comboCc]). */
    var comboMode = false
        private set
    private var comboCc = false

    private fun openCombo() {
        val low = Displays.second(this)?.id ?: return perform(Action.SWITCHER)
        closeOverlays()
        comboMode = true
        comboCc = false
        val ccLow = prefs.ccLower
        comboCcDisplay = if (ccLow) low else android.view.Display.DEFAULT_DISPLAY
        own.open(swipe = false, display = if (ccLow) android.view.Display.DEFAULT_DISPLAY else low)
    }

    private var comboCcDisplay = android.view.Display.DEFAULT_DISPLAY

    /** The switcher's window is up (its list takes a moment): now the Control Center, so both appear together. */
    fun comboBuilt() {
        if (!comboMode) return
        if (!controlCenter.isOpen) controlCenter.open(display = comboCcDisplay)
        Glyphs.note("control center sichtbar")
        comboLook()
    }

    fun comboLook() {
        if (!comboMode) return
        controlCenter.look(comboCc)
        own.look(!comboCc)
    }

    /** A touch on one of the two windows: the buttons go there. */
    fun comboFocus(cc: Boolean) {
        if (!comboMode || comboCc == cc) return
        comboCc = cc
        comboLook()
        if (cc) controlCenter.activate()
    }

    /** A button while both are open: the D-pad crosses over to the other screen at the edge, everything else goes to the active one. */
    fun comboKey(e: KeyEvent): Boolean {
        val ccLow = prefs.ccLower
        if (e.action == KeyEvent.ACTION_DOWN) {
            val toCc = if (ccLow) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            val toSw = if (ccLow) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            if (!comboCc && e.keyCode == toCc && !own.wantsVertical(e.keyCode)) { Glyphs.note("combo → cc"); comboFocus(true); return true }
            if (comboCc && e.keyCode == toSw && controlCenter.atEdge(if (ccLow) -1 else 1)) { Glyphs.note("combo → switcher"); comboFocus(false); return true }
        }
        // in the switcher, L1/R1 are its own (categories) – the Control Center's pages turn while it has the focus
        if (e.action == KeyEvent.ACTION_DOWN) Glyphs.note("combo ${KeyEvent.keyCodeToString(e.keyCode)} → ${if (comboCc) "cc" else "switcher"}")
        // L1/R1 always turn the Control Center's pages (the switcher's categories are on Start)
        val shoulder = e.keyCode == KeyEvent.KEYCODE_BUTTON_L1 || e.keyCode == KeyEvent.KEYCODE_BUTTON_R1
        if (comboCc || shoulder) controlCenter.onKey(e) else own.onKey(e)
        return true
    }

    /** One of the two closed (game started, B, …): the other one goes too. */
    fun comboClosed() {
        if (!comboMode) return
        comboMode = false
        closeOverlays()
    }

    fun closeOverlays() {
        comboMode = false
        if (::controlCenter.isInitialized) controlCenter.close()
        if (::own.isInitialized && own.isOpen) own.close(back = false)
    }

    /** Roots of all windows on screen (the recents view lives in the launcher's window). */
    fun roots(): List<AccessibilityNodeInfo> = runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList())

    /** When an app last showed its game screen (to tell a late menu event from a real return to the menu). */
    private val gameShownAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun startApp(i: Intent) {
        // Hugminn's own start of RetroArch (back to the game …): the Aufpasser lets it through
        if (RetroArch.isRa(i.component?.packageName ?: i.`package` ?: "")) runCatching { RaGuard.pass() }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), Displays.onTop(this))
        } catch (t: Throwable) {
        }
    }

    /** Built-in controls switched off with no external controller yet: a countdown in the middle of the
     *  screen; back on if none is connected within 60 s. The Control Center closes, since it can't be
     *  used without buttons anyway. */
    private var guardRun: Runnable? = null
    @Volatile var guardDiag = ""
    fun guardBuiltinOff() {
        // called from a root callback too: the Control Center may only be closed on the main thread
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { ui.post { guardBuiltinOff() }; return }
        guardRun?.let { ui.removeCallbacks(it) }
        if (::controlCenter.isInitialized) controlCenter.close()
        val end = SystemClock.elapsedRealtime() + 30_000
        val tick = object : Runnable {
            override fun run() {
                val left = ((end - SystemClock.elapsedRealtime() + 999) / 1000).toInt()
                when {
                    Device.externalPad() -> {
                        guardRun = null; Notice.hideSticky(this@HugminnService)
                        guardDiag = "${30 - left} s: controller found · " + Device.padList()
                        Notice.show(this@HugminnService, t("Controller verbunden", "Controller connected"))
                    }
                    !Device.builtinOff(this@HugminnService) -> {
                        guardRun = null; Notice.hideSticky(this@HugminnService)
                        guardDiag = "${30 - left} s: built-in back on (temp_abxy_layout_mode=${Device.sys(this@HugminnService, "temp_abxy_layout_mode")}, no_create=${Device.sys(this@HugminnService, "no_create_gamepad_button_layout")})"
                        Notice.show(this@HugminnService, t("Eingebaute Steuerung ist wieder an", "Built-in controls are back on"))
                    }
                    left <= 0 -> {
                        guardRun = null; Notice.hideSticky(this@HugminnService)
                        if (Root.available()) Device.setBuiltin(this@HugminnService, true) {
                            Notice.show(this@HugminnService, t("Kein Controller verbunden – eingebaute Steuerung wieder an", "No controller connected – built-in controls back on"))
                        }
                    }
                    else -> {
                        Notice.sticky(this@HugminnService, t("Eingebaute Steuerung aus\nJetzt Controller verbinden · $left s", "Built-in controls off\nConnect a controller now · $left s"))
                        ui.postDelayed(this, 1000)
                    }
                }
            }
        }
        guardRun = tick
        tick.run()
    }

    /** Android's task of [pkg] (-1 if unknown), for bringing it back to the front. */
    fun taskOf(pkg: String): Int = if (::own.isInitialized) own.taskOf(pkg) else -1

    /**
     * Two screens: a game started on one screen (e.g. by Cocoon) while the launcher stays on the other –
     * the controller's focus moves to the game, once per start, so its keys do not end up in the launcher.
     */
    private var focusedFor: String? = null
    private val focusFollow = Runnable {
        val other = Displays.second(this) ?: return@Runnable
        if (!prefs.focusFollowsGame || overlayBusy() || !Root.available()) return@Runnable
        val top = topAppOn(android.view.Display.DEFAULT_DISPLAY)
        val low = topAppOn(other.id)
        fun game(p: String?) = p != null && Apps.typeOf(p) != AppType.APP
        val (pkg, target) = when {
            game(low) && top == null -> low!! to other.id
            game(top) && low == null -> top!! to android.view.Display.DEFAULT_DISPLAY
            else -> { focusedFor = null; return@Runnable }
        }
        val key = "$pkg@$target"
        // the dimmed screen right away too, not only with the next 2 s tick
        runCatching { CocoonArt.tick(this) }
        if (key == focusedFor) return@Runnable
        focusedFor = key
        Thread {
            val f = Displays.focusedNow()
            if (f != null && f != target) { Displays.focusTo(target); Glyphs.note("fokus → Bildschirm $target für $pkg (war $f)") }
        }.start()
    }

    private var guardAt = 0L
    private val artKick = Runnable { runCatching { CocoonArt.tick(this) }.onFailure { Crash.note(this, it) } }

    /** Every minute: the root helper still there? Otherwise started again (at most every 30 s). */
    private val helperWatch = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 60_000)
            if (!RootHelper.ready() && Root.availableViaFirmware()) Thread { RootHelper.ensure(this@HugminnService) }.start()
        }
    }

    /** The media companion is on the second screen. */
    fun mediaShowing() = dualMedia?.showing == true
    /** The media companion looks again (after the companion button handed the free screen over). */
    fun mediaKick() { ui.postDelayed({ dualMedia?.kick() }, 50) }

    /** The Control Center or a switcher is open. */
    fun overlayBusy() = controlCenterOpen() || anySwitcherOpen

    /** Cocoon: play sessions and the dimmed unused screen (every 2 s). */
    private val cocoonTick = object : Runnable {
        override fun run() {
            ui.postDelayed(this, 1_000)
            if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return
            runCatching { CocoonSync.tick(this@HugminnService); CocoonArt.tick(this@HugminnService) }.onFailure { Crash.note(this@HugminnService, it) }
        }
    }

    fun controlCenterOpen() = ::controlCenter.isInitialized && controlCenter.isOpen
}
