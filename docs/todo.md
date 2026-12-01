# To-do / ideas for later

Not started. In order of priority; the basic version for all AYN and Retroid devices comes first.

## Power-saving mode for light emulators ("Sparen")

Idea: a fourth performance profile next to Normal / Leistung / Hohe Leistung that saves battery for NES, SNES, GB/GBA, Mega Drive and the like.

**Facts (from the PULSE README, keiretrogaming/pulse, GPL-2.0 – ideas only, no code taken):**
- Snapdragon has no programmable watt cap (no real TDP). "TDP" is built from CPU and GPU clock caps.
- CPU: per cluster `/sys/devices/system/cpu/cpufreq/policyN/scaling_max_freq` (kHz), snapped to `scaling_available_frequencies`.
- GPU (Adreno, KGSL): `/sys/class/kgsl/kgsl-3d0/max_pwrlevel` is a level index (0 = fastest). Widen `min_pwrlevel` to the slowest level first, otherwise the cap snaps back.
- Write path: the firmware root service PServerBinder (Hugminn already uses it).

**Step 1 – profile "Sparen":**
- Cap the CPU (big cores more, prime cores almost fully) and set the GPU to a middle level; put everything back when another profile is chosen.
- Fits into the existing per-app profiles (AppProfiles). Automatic per system through the ROM extension that GameTitle already reads (RetroArch with NES/GBA saves, with PS2 not).
- First: a device-test step that reads the real frequency tables (Duo, RP5/RP6, Odin 2, Thor).
- Check whether Retroid's/AYN's own performance mode overwrites the caps when it switches; if so, apply again afterwards.
- Root calls not in hot paths (the root service works serially).

**Step 2 – "Auto-Sparen" with an FPS target:**
- Hugminn measures FPS already. Stable at the target → lower the clocks one step; FPS drops → one step up. Stop chasing unreachable targets.

## RetroAchievements page

Idea: one place inside Hugminn for the running game's achievements, the same for every emulator that supports RetroAchievements (RetroArch, Dolphin, PPSSPP, ARMSX2, Flycast, DuckStation, NetherSX2/AetherSX2, melonDS-based, …), like RetroDualStation.

- **Own page in the Control Center** (next to the notifications page, reached with L1/R1): game, console, progress (e.g. 12/40, points); lists "Erhalten" (with date) and "Ausstehend" (description, points); Dot-Matrix style, controller only.
- **Own unlock notification:** Hugminn's card with badge, name and points, the same over every emulator (the emulators' own pop-ups can then be switched off).
- **Way 1 – online, RetroAchievements Web API:** user name + web API key entered once, kept on the device only. The emulator reports the game to RA; Hugminn asks for the last active game and the achievements with the user's progress, and polls every 30–60 s while a game runs to notice new unlocks (a few seconds late). Works for every RA emulator. Offline: show the last saved state.
- **Way 2 – offline, RAOfflineProxy** (misantronic/RAOfflineProxy, GPL-3.0, alpha): it sits between emulator and RA and knows game and unlocks at once. Its local data/API is not documented – find out from its source where it stores them, once its format is stable.
- **Way 3 – standalone emulators through root (AYN/Retroid firmware root service):** most emulators use rcheevos and write to the log when they load a game and award an achievement. Hugminn already reads logcat as root (GameTitle). So: per emulator, find its log lines for "game loaded / achievement awarded" (device-test step: play, unlock one, collect the lines) → instant notification, offline too, with the achievement list cached from the API. Fallback per emulator: its own files under /data/data (read only, never write; no use of the emulator's stored RA login).
- Open: how RetroDualStation does it (log, API?), so both feel the same.

## Own equalizer

Later: Hugminn's own equalizer instead of opening Retroid's (Retroid's intent action `action_equalizer_config` is used for now).

## Hugminn keyboard as Android's default keyboard

Today PadKeyboard only works inside Hugminn (Wi-Fi password). Goal: a real Android input method usable in every app, simple to use, oriented on the Nintendo Switch keyboard.

**Needed:** an InputMethodService (shows up under on-screen keyboards; with root Hugminn can enable/select it and go back), writing through the InputConnection, Hugminn's key service lets the keys through while the keyboard is open (Home/CC/switcher keep working), OK key label from the field (Search/Go/Next/Send), number pad for number/PIN fields, @ and .com for e-mail/web fields, capital letter at sentence start, no saving in password fields, opens on the screen with the field (Duo/Thor), touch keeps working. No word suggestions/autocorrect.

**Buttons (Switch positions; with Xbox layout the same positions, hints show the device's labels):**
- D-pad / left stick: choose key
- A (right): type · hold: special characters (ä, ß, é …)
- B (bottom): delete · hold: keeps deleting
- Y (left): space
- X (top): numbers & symbols (no permanent number row – letters only by default)
- L / R: cursor left/right
- L2: shift for the next letter · R2: caps lock on/off (works on the Pocket Classic too, which has no stick buttons); the ⇧ key on the keyboard does the same by touch/A
- + (Start): OK / send
- − (Select): edit bar – Markieren (then L/R extend the selection), Alles markieren, Kopieren, Ausschneiden, Einfügen, Rückgängig
- ⌨ key on the keyboard (or hold −): hide the keyboard
- Home: stays with Hugminn
- Kept free on purpose (simple): L3, R3, right stick (not on every device anyway)

## Mouse mode (point & click)

Retroid and AYN firmwares already have their own mouse mode with a shortcut – Hugminn does not build its own pointer.
- Instead: a CC tile "Mausmodus" (and optionally a Hugminn button action) that switches the firmware's mode, showing whether it is on.
- Also in the quick menu (Back held).
- Not on the Pocket Classic (no sticks, no external ports – touch is enough there): no tile, no hotkey.
- First find out how the firmware switches it: a before/after settings snapshot in the device test (like the Thor volume), on a Retroid and an AYN device.

## Quick menu on Back held (like RetroDECK)

Hold the Back button (long press) → a small menu over the game, chosen with the D-pad/stick and A, closed with B. A short press stays a normal Back (sent on release). Every Retroid/AYN device has Back, the Pocket Classic too. On devices with extra buttons (paddles etc.) the menu can also be put on them as a Hugminn button action.
- Tastatur (open the keyboard anywhere)
- Bildschirmfoto
- Lupe (magnify a part of the screen)
- Helligkeit (slider)
- Mausmodus (firmware's own mode; not on the Pocket Classic) – no extra L3 + R3 hotkey needed

External controllers: their Guide/Home button already works like the device's Home in Hugminn (setting "Controller-Home", prefs.padHome, with single/double/long actions) – so "Schnellmenü" as a Home action (e.g. long) covers them. Controllers without a Guide button: optional "Select held ~1.5 s" for external pads only.
Back double press: selectable option, default stays long press (double would delay every Back or send it twice).

No Select or stick combinations, so the emulators' own hotkeys and games stay untouched. Check: whether a firmware already uses Back held for something.

## From the Steam Deck (still open which ones)

FPS limit / refresh rate per game; overlay levels 1–4. (Charge limit exists already.)

## Quit RetroArch cleanly (faster game change in Cocoon & co.)

**Status (2026-11-29): built and working in test builds (test.287–295), NOT decided yet whether it goes into the release.** Network commands do not work on Android (RetroArch opens no UDP port); what works is pressing RetroArch's own quit hotkey (Select + Start or the set one) on the real controller via its input node – closed with saving in ~3–4 s. Setting: Buttons → "RetroArch: Home beendet das Spiel"; switcher X/Y quits RetroArch cleanly. Alternative for the user: two RetroArch installs (com.retroarch.aarch64 + com.retroarch) with systems split – works perfectly with Cocoon. Cocoon developer and libretro were told about the root cause (RetroArch exits on a new launch intent instead of swapping content).

Seen on the Duo (log 2026-11-29): leaving a RetroArch game with Home and starting another game in Cocoon takes ~10–14 s until the new game runs (once even "app not responding"); two old RetroArch tasks stay in Android's list. The wait is RetroArch unloading the old game itself.

- **Way:** RetroArch's network commands (UDP, `QUIT`) close it cleanly – save RAM written, auto save state written, closed in 1–2 s. Hugminn would switch `network_cmd_enable` on in retroarch.cfg (root, one line, only with the user's OK); no force-stop (loses in-game saves).
- **Options:** "Spiel beenden" for RetroArch in the game switcher; per emulator setting "Home beendet das Spiel" (clean quit when leaving to the launcher).
- **Resume:** with RetroArch's "Auto Save State" + "Auto Load State" the game continues where it was. Hugminn shows a hint if they are off (does not change them by itself).
- **Must stay compatible with Cocoon:** Cocoon dims the lower screen only while it records a game session. Whatever Hugminn does must keep Cocoon's session start/end intact (clean quit = normal end, never force-stop; game always started by Cocoon, not by Hugminn). Also: Hugminn must not overwrite the lower screen's brightness while Cocoon dims it (only when the user moves a slider) – test on the Duo.

## External display settings

In Hugminn's settings, applied automatically when a monitor is plugged in (resolution switching itself works since test.307):
- preferred resolution and refresh rate (common modes only)
- which screen the monitor shows (Retroid: persist.sys.mirror.dp.displayid – on the Duo top or bottom screen)
- orientation: landscape/portrait (Retroid: force_landscape_when_output_video; elsewhere Android's rotation per display)
- which built-in screens stay on (Retroid: close_screen_when_output_video, persist.sys.dp_secondary_off; Thor: panel backlights)
- no standby while connected (Retroid: no_auto_sleep_when_output_video)
VRR: not reported for external monitors (Android 16 hasArrSupport = false on the Duo).
- **RetroArch first:** the core reports the exact content rate when a game loads (PAL ~50.0, NTSC ~60.1); RetroArch logs it – Hugminn already reads RetroArch's log as root for the title (GameTitle). Check once with a PAL game whether the line is there (RetroArch log verbosity). Measured FPS only as the fallback for other emulators.
- **Refresh rate follows the game ("VRR" replacement):** Hugminn already measures the game's FPS. Stable ~50 fps for some seconds → monitor to 50 Hz (or 100), stable ~60 → 60 Hz (or 120), back to the normal rate when the game is left. Works for every emulator and region (European GBA games stay 60). No switching on short drops (loading, menus); once per game (on Retroid each switch = 2–3 s black because of the re-plug). First measure whether RetroArch on Android really delivers 50 fps for PAL games on a 60 Hz output. 50 Hz is offered in the menu since test.309.

## Orthogonal design system

See [design-system-plan.md](design-system-plan.md).

## Open tests

See [tests.md](tests.md).

## Cocoon: own game sessions and second-screen artwork (proven 2026-11-30, test.333)

- Writing a session into Cocoon works: as root via `app_process` with Hugminn's own APK (`CocoonDbTool` in the test-only Feedback.kt), table `game_sessions` (+ `games.lastPlayed/playCount/playTimeMinutes`), backup to `SD/Cocoon/hugminn-backup/<time>` first, owner put back to Cocoon's uid afterwards. Shows up in Cocoon's Log pod right away, no restart.
- Root commands must stay short (long ones come back empty): paths go into a job file next to the root scripts.
- Next: Hugminn tracks sessions itself (both screens, two RetroArch apps), a queue file, entries written in the order the games ended, retried on failure; Cocoon's own Game Session off. Game found by ROM file name + system folder (`games.fileName`, `platformId`).
- Unused screen dimmed with the game's artwork: `SD/Cocoon/downloaded_media/<system>/{hero,logo,icon}/<ROM name>.png|jpg` (also `games.heroLocal/logoLocal`).
- Make the test entry robust: the switcher menu misses it while the game title is still being looked up.

## RetroArch quick menu in the game switcher (like RDS)

- Y on a RetroArch card: save state, load state, slot −/+, reset (core restart), RetroArch menu, maybe pause/fast forward.
- Same way as the clean quit: bring RetroArch to the front, then press the hotkey combination on the real controller (`sendevent` to `/dev/input/eventN`, see `RetroArch.quit`). Injected keys from a "virtual" device are ignored by RetroArch.
- The combinations come from `retroarch.cfg` (`input_enable_hotkey_btn`, `input_save_state_btn`, `input_load_state_btn`, `input_state_slot_increase/decrease_btn`, `input_reset_btn`, `input_menu_toggle_btn` …). Missing ones Hugminn could add itself – only while RetroArch is closed, it rewrites the file when it quits.
- No answer from RetroArch this way: its own on-screen message shows whether it worked.
- Later: look again whether something was missed with the network commands (`network_cmd_enable`, port 55355) – with them Hugminn could also ask for the state (`GET_STATUS`) and the current slot.

## Modular Hugminn (planned, after the Cocoon/artwork tests)

Goal: features affect each other less when one fails; load low and even.
1. Every feature a module with the same small shape: switch, start, stop, tick (Cocoon play time, artwork, focus follows the game, clean quit, previews, game titles …). The service only knows the list.
2. Errors stay in the module: each runs behind a guard; a crash is saved with the module's name and only that module pauses; after three in a row it switches itself off and says so.
3. Shared basics instead of every feature asking itself: screen state (what runs where, focus), game info (emulator, ROM, title), the root helper (done: RootHelper, test.342). Modules only read from there.
4. One scheduler instead of many timers (now 2, 7, 15, 60 s); everything sleeps while the screen is off.
5. Settings: status page (each module running / paused / error, switch per module) and "Experimental" (new modules off until proven); the status page goes into the reports too.
Order: framework + shared services, then the new features (Cocoon, artwork, focus, clean quit), then the older ones step by step; a test build after each step, behaviour unchanged.

## Second-screen companion + RetroArch actions (planned, after test.345)

1. Companion (one module instead of DualMedia + CocoonArt side by side): views "music/video" (as now) and "game" (Cocoon artwork + logo, small: game name, play time today, clock, battery); shared: when the screen is free, the shade that falls after a while, tap brightens/dims, ⌂ lets the launcher through, the switcher lies over it. Works without Cocoon too (Thor).
2. RetroArch actions as their own module: key bindings from `retroarch.cfg`, RetroArch in front with the focus (focus back from the companion screen), press the combination, report; save/load state, slot ±, reset, menu.
3. Front ends: buttons in the companion's game view (two screens), a "RetroArch" page in the Control Center (one screen). Both only call the actions module.
   On two screens the user chooses where they appear: in the companion, as a Control Center page, or both (setting; default: companion). One screen: always the Control Center page.
4. Game view (done in test.370, touch): three buttons in the chosen style like the 3DS's Select · Home · Start (Game info · Home · Buttons), ⚙ in the style, small logo, cover on its own colour. Still to do: on ONE screen, with the game paused (switcher/CC page), the same three buttons by controller (D-pad picks, A confirms, B back). On two screens they stay touch only (the controller belongs to the game).
6. External monitor: game on the TV, the handheld's own screen becomes the companion (artwork, game info, buttons, later the RetroArch actions as a touch remote). Also for single-screen handhelds (Pocket 6) with a monitor attached. Test when an external monitor is at hand.
7. The launcher pill is gone (test.376): back to a game only through the switcher ("A Resume game / Resume app"); resuming brings the companion back.
5. Emulator in its own menus (done test.363–369): free screen black with the app's icon and name; Azahar takes its own design (light/dark/black) from its settings at once. Other emulators: later, one by one.

## Game switcher in 3DS home-menu style – next after test.347

- Opens as before (double Home); only the view changes.
- Opens on the last played game: big preview, name, play time; clearly A continue · X quit (clean quit for RetroArch) · Y options.
- L1/R1 or the D-pad move to other open games and apps; games first, apps after (smaller); setting "Games first" on/off.
- Two screens: same layout, big preview on top, companion below.
- The launcher pill (game still running, launcher in front, last game only) stays as a touch shortcut: a tap continues the game. Part of the companion module.

## Other launchers (after Cocoon)

Game start, companion, game-change question and the switcher's history work from Cocoon's start log
(Cocoon/launch_debug.log: game, file, emulator, RetroArch core, intent). No own play time / "last played"
records in Hugminn – the launchers do that better. To check how other launchers can tell Hugminn what they start:
- ES-DE (its log ES-DE/logs/es_log.txt, gamelists, launch commands in es_find_rules / es_systems)
- NeoStation, Daijisho, Beacon, Pegasus, iiSU, Reset Collection and newer ones
- per launcher: is there a log or database with game + emulator + core at start time? Otherwise the
  intent seen at start (Android's activity log via root) as a common fallback.

