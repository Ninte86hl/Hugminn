package io.github.ninte86hl.hugminn

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable

enum class AppType(private val labelDe: String) { APP("App"), RETROARCH("RetroArch"), EMULATOR("Emulator");

    val label get() = tr(labelDe)
}

/** Resolves labels from the recents view to packages and tells apps, RetroArch and emulators apart. */
object Apps {
    /** Emulators, RetroArch and Android games (category or flag "game"): apps a profile makes sense for. */
    fun isGameLike(ctx: android.content.Context, pkg: String): Boolean {
        if (typeOf(pkg) != AppType.APP) return true
        val ai = runCatching { ctx.packageManager.getApplicationInfo(pkg, 0) }.getOrNull() ?: return false
        @Suppress("DEPRECATION")
        return ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME || ai.flags and android.content.pm.ApplicationInfo.FLAG_IS_GAME != 0
    }

    private val platforms = listOf(
        "com.github.stenzek.duckstation" to "PlayStation", "xyz.aethersx2" to "PlayStation 2", "xyz.nethersx2" to "PlayStation 2",
        "com.github.stenzek.aethersx2" to "PlayStation 2", "com.armsx2" to "PlayStation 2", "com.armsx3" to "PlayStation 3",
        "net.rpcs3" to "PlayStation 3", "org.ppsspp" to "PSP", "org.vita3k" to "PS Vita", "ru.vita3k" to "PS Vita",
        "org.dolphinemu" to "GameCube / Wii", "info.cemu" to "Wii U", "org.mupen64plusae" to "Nintendo 64", "com.joeysretro.joey64" to "Nintendo 64",
        "me.magnum.melond" to "Nintendo DS", "com.dsemu.drastic" to "Nintendo DS", "org.citra" to "Nintendo 3DS",
        "io.github.lime3ds" to "Nintendo 3DS", "org.azahar_emu" to "Nintendo 3DS", "io.github.borked3ds" to "Nintendo 3DS",
        "io.github.mandarine3ds" to "Nintendo 3DS", "org.thread3d" to "Nintendo 3DS", "org.yuzu" to "Switch", "dev.eden" to "Switch", "dev.legacy.eden" to "Switch",
        "org.sudachi" to "Switch", "skyline.emu" to "Switch", "io.recompiled.redream" to "Dreamcast", "com.flycast" to "Dreamcast",
        "it.dbtecno.pizzaboy" to "Game Boy", "com.retroarch" to "RetroArch",
        // from the Obtainium Emulation Pack (RJNY)
        "aenu.aps3e" to "PlayStation 3", "net.rpcsx" to "PlayStation 3", "com.nanodata.armsx" to "PlayStation",
        "com.virtualapplications.play" to "PlayStation 2", "org.citron" to "Switch", "io.github.gopher64" to "Nintendo 64",
        "io.wip.pico8" to "PICO-8", "com.izzy2lost.x1box" to "Xbox", "emu.x360mobile" to "Xbox 360", "xendroid" to "Xbox 360",
        "io.navivani.swiff" to "Flash", "org.scummvm" to "ScummVM", "com.droiddeck" to "PC (Steam)",
        "com.winlator" to "PC (Windows)", "app.gamenative" to "PC (Steam)", "gamehub.lite" to "PC",
    )

    /** The system an emulator plays (e.g. DuckStation → PlayStation), or null if unknown. */
    fun platform(pkg: String): String? = platforms.firstOrNull { pkg.startsWith(it.first) }?.second

    private val emulatorPackages = listOf(
        "org.dolphinemu", "org.ppsspp", "xyz.aethersx2", "xyz.nethersx2", "com.github.stenzek.duckstation",
        "me.magnum.melond", "com.dsemu.drastic", "org.citra", "io.github.lime3ds", "org.azahar_emu",
        "io.github.borked3ds", "org.thread3d", "org.yuzu", "dev.eden", "dev.legacy.eden", "org.sudachi", "io.github.mandarine3ds",
        "org.mupen64plusae", "com.joeysretro.joey64", "io.recompiled.redream", "com.flycast", "com.explusalpha", "com.fms.",
        "skyline.emu", "org.vita3k", "info.cemu", "com.swordfish.lemuroid", "org.scummvm", "com.winlator",
        "app.gamenative", "com.github.stenzek.aethersx2", "net.rpcs3", "ru.vita3k", "org.mozilla.dosbox",
        "com.armsx2", "com.armsx3", "com.rfandango", "it.dbtecno.pizzaboy", "com.retroarch",
        // from the Obtainium Emulation Pack (RJNY)
        "aenu.aps3e", "net.rpcsx", "com.nanodata.armsx", "com.virtualapplications.play", "org.citron",
        "io.github.gopher64", "io.wip.pico8", "com.izzy2lost.x1box", "emu.x360mobile", "xendroid",
        "io.navivani.swiff", "gamehub.lite", "org.force9.starboard", "com.droiddeck",
        // further emulators named in Cocoon's emulator catalogue
        "aenu.ax360e", "be.codedreams.pixl8", "com.PceEmu", "com.amigan.droidarcadia", "com.androidemu.", "com.cmodded.winlator",
        "com.emulator.fpse", "com.epsxe.ePSXe", "com.fastemulator.", "com.github.eka2l1", "com.hydra.noods", "com.joeyos.dolphinemu",
        "com.khumam.gbaduo", "com.micewine.emu", "com.nireves333.melonmix", "com.pixelrespawn.linkboy", "com.pizzaemulators.pbds",
        "com.reicast.emulator", "com.seedlessds.app", "com.seleuco.mame4d", "com.simongellis.vvb", "com.sky.SkyEmu", "com.zsnes.superzsnes",
        "come.nanodata.armsx2", "dev.igawa6.edenduo", "dev.lemon.lemon_emulator", "dev.suyu.suyu_emu", "emu.x360.mobile", "emuready.gamehub.lite",
        "io.github.kyannon.gbads", "io.github.pruefsumme.widemelon", "io.github.ptyfyre.mandarine", "me.magnum.melonds", "org.benjisc.android",
        "org.devmiyax.yabasanshioro2", "org.dolphin.ishiirukadark", "org.gamerytb.lemonade", "org.kenjinx.android", "org.mm.j",
        "org.ruffle.android", "rs.ruffle", "org.shiiion.primehack", "org.stratoemu.strato", "org.uoyabause.android", "org.vita3kplus.emulator",
        "paulscode.android.mupen64plusae", "ru.playsoftware.j2meloader", "ru.woesss.j2meloader", "ru.vastness.altmer.iratajaguar",
    )

    /** Game frontends (Cocoon, ES-DE, Daijishō …): like a home screen, never an app to switch to. */
    private val frontends = listOf(
        "rip.moth.cocoonshell", "org.es_de.frontend", "com.nendo.argosy", "dev.cannoli.scorza", "com.k2.consolelauncher",
        "com.magneticchen.daijishou", "com.iisulauncher", "com.neogamelab.neostation", "org.pegasus_frontend.android",
        "com.retrohrai.launcher",
    )

    fun isFrontend(pkg: String?) = pkg != null && frontends.any { pkg.startsWith(it) }

    private val emulatorNames = Regex("(?i)azahar|citra|lime3ds|borked3ds|mandarine3ds|melond|drastic|ppsspp|duckstation|aethersx2|nethersx2|armsx2|flycast|mupen64|joey64|thread3d|vita3k|winlator")

    fun typeOf(pkg: String?): AppType = when {
        pkg == null -> AppType.APP
        pkg.startsWith("com.retroarch") -> AppType.RETROARCH
        // (not Android's own display-cutout overlays, whose names say "emulation")
        pkg.startsWith("com.android.") -> AppType.APP
        emulatorPackages.any { pkg.startsWith(it) } || Regex("emu(lator)?\\b|\\.emu").containsMatchIn(pkg) -> AppType.EMULATOR
        // forks under other package names (io.github.rfandango.azahar …): known emulator names in the package
        emulatorNames.containsMatchIn(pkg) -> AppType.EMULATOR
        else -> AppType.APP
    }

    @Volatile private var homePkg: String? = null
    @Volatile private var homeAt = 0L

    /**
     * Launchers never count as apps to switch to: Android's own and the home app the user set
     * (Cocoon, ES-DE, Daijisho …).
     */
    /** The launcher chosen in the settings (counts as home screen too). */
    @Volatile var chosenHome: String? = null

    fun isHome(ctx: Context, pkg: String?): Boolean {
        if (pkg == null) return false
        if (pkg == chosenHome) return true
        if (isFrontend(pkg)) return true
        // "launcher" in the name means a home screen – except for game apps like Droiddeck (Windows/Steam games)
        if (pkg.contains("launcher", true) && typeOf(pkg) == AppType.APP) return true
        val now = System.currentTimeMillis()
        if (now - homeAt > 30_000) {
            homePkg = runCatching {
                ctx.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo?.packageName?.takeIf { it != "android" }
            }.getOrNull()
            homeAt = now
        }
        return pkg == homePkg
    }

    @Volatile private var labelCache: Map<String, String> = emptyMap()

    /** Launcher label → package for all launchable apps. */
    fun labels(ctx: Context): Map<String, String> {
        if (labelCache.isEmpty()) {
            val pm = ctx.packageManager
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            labelCache = pm.queryIntentActivities(i, 0).associate { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        }
        return labelCache
    }

    /** Installed apps that control the stick LEDs (Bifrost, AmbiLuma …): label to package, sorted by name. */
    fun ledApps(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val rx = Regex("bifrost|ambi ?luma|\\bled\\b", RegexOption.IGNORE_CASE)
        return pm.queryIntentActivities(i, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { (label, pkg) -> pkg.startsWith("com.moonbench.bifrost") || rx.containsMatchIn(label) || rx.containsMatchIn(pkg) }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
    }

    /** Name of an app as the launcher shows it. */
    /** The label exactly as Android shows it (to find the app in Android's own recents screen). */
    fun rawLabel(ctx: Context, pkg: String): String =
        labels(ctx).entries.firstOrNull { it.value == pkg }?.key
            ?: runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    fun label(ctx: Context, pkg: String): String =
        (labels(ctx).entries.firstOrNull { it.value == pkg }?.key
            ?: runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg))
            // "RetroArch (AArch64)" → "RetroArch": the build in brackets is too much information anywhere in Hugminn
            .let { l -> if (RetroArch.isRa(pkg)) l.replace(Regex("\\s*\\(.*\\)\\s*$"), "").ifBlank { l } else l }

    fun icon(ctx: Context, pkg: String?): Drawable? = pkg?.let {
        try {
            ctx.packageManager.getApplicationIcon(it)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** Most recently resumed packages, newest first (needs usage access; empty otherwise). */
    fun recentPackages(ctx: Context): List<String> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val now = System.currentTimeMillis()
        val events = try {
            usm.queryEvents(now - 6 * 3600_000L, now)
        } catch (t: Throwable) {
            return emptyList()
        }
        val order = LinkedHashMap<String, Long>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) order[e.packageName] = e.timeStamp
        }
        return order.entries.sortedByDescending { it.value }.map { it.key }
    }
}
