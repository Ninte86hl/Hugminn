# Hugminn – Übergabeprotokoll

Stand: **test.674** (versionCode 1003, versionName `1.14.1-test.674`), 12.12.2026, 20:00.
**Nächster Testbuild: 1004 / `1.14.1-test.675`.**
Offene Tests und To-dos: `docs/OFFENE-TESTS-UND-TODO.md` (gleicher Branch `next`).

---

## Projekt und Arbeitsweise

Hugminn ist eine Android-Overlay-App für Retroid- und AYN-Handhelds: Control Center „Huginn“, Game Switcher „Muninn“, Companion auf dem zweiten Bildschirm. Hugminn ist kein Launcher.

- Nutzer: Michel, kann nicht programmieren, schreibt Deutsch. Antworten auf Deutsch, knapp (Mobil-App).
- **Erst antworten, dann bauen.** Bei „erstmal auswerten“ oder „nichts bauen“ nichts bauen; gebaut wird erst nach seinem OK.
- **Vor Designänderungen ein Mockup zeigen.**
- Tests immer Schritt für Schritt beschreiben; nach jedem Schritt Feedback senden lassen (Hugminns eigenes Protokoll hält nur wenige Minuten).
- Claude schreibt den Code, GitHub Actions baut, Michel testet und lädt Logs und Screenshots über den Feedback-Knopf ins private Feedback-Repo.
- Begriffe: „4:3“ = Pocket Classic, unterer Bildschirm von Thor und Duo; „16:9“ = Pocket 6, Odin 2, oberer Bildschirm von Thor und Duo.
- **Release 1 (1.15.0 „Optik & Bedienung“) und Release 2 (Dual Screen) gehen gemeinsam raus** – erst wenn Dual Screen reibungslos läuft (Entscheidung 12.12.).
- Testgeräte: Retroid Pocket 6 (16:9) und **Retroid Pocket Duo** (Dual Screen: oben 5,5″ 1920×1080 16:9, unten 4,5″ 1280×960 4:3). Dual-Screen-Tests laufen jetzt auf dem Duo statt dem Thor. Auf dem Duo: Launcher Cocoon (auch unten, `ExternalDisplayActivity`), ES-DE installiert; Fokus folgt Touch (Retroid-Einstellung); Tastenstil Nintendo (X/Y getauscht).

## Technik und Werkzeuge

| Was | Wo / Wie |
| --- | --- |
| Code | Repo `Ninte86hl/Hugminn`, lokal `/home/claude/hugminn`; Quellcode `app/src/main/java/io/github/ninte86hl/hugminn` |
| Branches | `main` = Release (Flavor stable, ohne Testwerkzeuge, ohne Internet-Berechtigung); `next` = Testzweig (Flavor beta, Testwerkzeuge in `app/src/beta`) |
| Testbuild | `/tmp/dev.sh <versionCode> <versionName> "<Nachricht>"` (siehe unten) |
| Nur-Test-Code | nach `app/src/beta`; Platzhalter in `app/src/stable`; im gemeinsamen Code `BuildConfig.BETA` |
| Build prüfen | `gh run list -R Ninte86hl/Hugminn -L 2`; Fehler: `gh run view <id> -R Ninte86hl/Hugminn --log-failed \| grep " e: "` |
| Releases | `gh api repos/Ninte86hl/Hugminn/releases` (gh release list geht nicht). APK im Release heißt `hugminn.apk` |
| Feedback | privates Repo `Ninte86hl/hugminn-feedback`, lokal `/home/claude/hugminn-feedback` (`git pull`); `feedback/logs`, `feedback/screenshots`, `feedback/settings`; Dateiname `Datum_Uhrzeit_Gerät_Ort` |
| Wiki | Ordner `wiki/`, jede Seite Deutsch und Englisch; veröffentlicht nur von `main` (wiki.yml) |
| Changelog | `CHANGELOG.md` (1.15.0 wird laufend ergänzt; Änderung löst einen Build aus) |

Lokal kann nicht kompiliert werden (kein Gradle-Netz) – Fehler zeigt erst der GitHub-Build.
Für den Release `next` nach `main` zusammenführen; GitHub baut dann die Fassung stable. **Diese wurde noch nie gebaut** – beim ersten Release-Build auf Fehler achten.

### Im neuen Chat zuerst einrichten

Die Arbeitsumgebung startet leer (kein `/tmp/dev.sh`, keine Klone, keine Notizen).

1. Repos per `add_repo` holen: `Ninte86hl/Hugminn` (Zugriff push) → `/home/claude/hugminn`, Branch `next` auschecken (`git clone --depth 1 --no-single-branch …`, dann `git checkout next`); `Ninte86hl/hugminn-feedback` (read) → `/home/claude/hugminn-feedback`.
2. `/tmp/dev.sh` anlegen und ausführbar machen:

```bash
#!/bin/bash
# Testbuild: Version (Zeilen mit "// beta") hochzählen, auf next committen, pushen → GitHub baut die Testversion.
# dev.sh <versionCode> <versionName z.B. 1.14.1-test.675> "<Nachricht>"
set -e
cd /home/claude/hugminn
TC=$1; TN=$2; MSG=$3
E="$(git log -1 --format=%ae)"
TR=$'\n\nCo-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>'
git checkout -q next
sed -i -E "s/versionCode = [0-9]+ \/\/ beta/versionCode = $TC \/\/ beta/; s/versionName = \"[^\"]+\" \/\/ beta/versionName = \"$TN\" \/\/ beta/" app/build.gradle.kts
git add -A && git -c user.name=Ninte86hl -c user.email="$E" commit -qm "$MSG$TR"
git push -q origin next
git log --oneline -1; grep "// beta" app/build.gradle.kts
```

3. Neue Notizdatei `/home/claude/notes/later.txt` anlegen (Entscheidungen, Build-Notizen).
4. Nach einem Push etwa 2–3 Minuten warten, dann Build prüfen. Bei Compile-Fehler: beheben, normal committen und pushen (Version bleibt).

## Wichtige Bausteine (Stand test.674)

**Aufpasser (`RaGuard.kt`)** – Root-Helfer per app_process als IActivityController, meldet sich alle 3 s neu an; Hugminn prüft alle 30 s. Log `/data/local/tmp/hugminn-aufpasser.log`. Android löscht beim Start die Extras (ROM, Core), daher liest der Aufpasser:
- **ES-DE-Startskript** (zuerst): `ES-DE/logs/hugminn_game_start.txt` (Zeit, ROM, Name, System), geschrieben von `ES-DE/scripts/game-start/hugminn_game_start.sh` (angelegt von `EsdeScript.kt` auf Knopfdruck). ES-DE übergibt die Argumente shell-escaped → `plain()`. Nötig: in ES-DE „Custom Event Scripts“ an. ES-DE puffert `es_log.txt` (auch im Debug-Modus) – zum Startzeitpunkt nicht lesbar; den Core liest `LaunchGuard.esdeCore` danach aus dem Log (meist nach 100 ms), sonst aus RetroArchs Verlauf.
- Cocoon `launch_debug.log`; ES-DE `es_log.txt` als Rückfall (Zeit aus der Zeile, 15 s).
- Entscheidungen: Hugminn-Start (Pass-Datei) → ja; RetroArch mit anderem Spiel aus bekanntem Launcher → NEIN + Wechselfrage; RetroArch als App mit Spiel → NEIN + „RetroArch läuft schon“; unbekannter Launcher → ja + Notfallweg „RetroArch hat noch ein Spiel offen“ (holt RetroArch vor dem Beenden nach vorne).
- Bei durchgelassenen Starts mit bekanntem Spiel sendet er `ACTION_LAUNCH` → Companion zeigt das Spiel sofort.

**Spielwechsel (`LaunchGuard.kt`)** – Modi normal, ready, parked, stuck. Beenden per Select+Start über den echten Controller (sendevent). Jedes von Hugminn gestartete Spiel kommt sofort in den Verlauf (`History.started`).

**Launcher (`LauncherSupport.kt`)** – Einrichtungsassistent Schritt 9/11 „Welchen Launcher benutzt du?“ (ES-DE, Cocoon, Ein anderer; bei ES-DE Knopf „Skript einrichten“). Einstellungen → System → Launcher: Launcher-Wahl, Unterstützung (Voll/Grund), ES-DE-Skript, „Launcher prüfen“ → „Melden“ öffnet vorausgefülltes **öffentliches** GitHub-Issue (ohne Spielnamen und Logs).

**Game Switcher (`OwnSwitcher.kt`)** – nur noch zwei Kategorien (Spiele, Apps; öffnet immer mit Spielen; Emulator ohne Spiel = App). Namen nur an der gewählten Karte (Listenansicht behält Namen). Pin unten rechts (`pinMark`); Pin gehört bei Spielkarten zum Spiel (`pinKey` = `game:<datei>`), sonst zur App. RetroArch-Spiele aus jedem Launcher kommen über RetroArchs `content_history` in den Verlauf. „(AArch64)“ überall ausgeblendet (`Apps.label`; `Apps.rawLabel` für Androids Recents).

**Companion (`CocoonArt` in `CocoonSync.kt`, `DualMedia.kt`)** – Spiele-Companion unverändert im Design. Neu:
- App-Companion im gleichen Stil (Kopfzeile, Icon-Karte, App-Info, Knopf), Einstellung „Apps auf einem Bildschirm: Icon/Nichts“; nicht bei laufender Musik/Video (Medien-Companion).
- Knopf für den freien Bildschirm in allen drei Companions (`launcherButton`): Automatisch = eigene Zweitbildschirm-Ansicht des Launchers, wenn vorhanden (`launcherHasLower`, z. B. Cocoon) → nur unten öffnen; sonst Hugminns App-Liste. Einstellung „Knopf auf dem freien Bildschirm: Automatisch/Launcher/Apps“. Das Spiel oben läuft weiter.
- Companion kehrt zurück, wenn die untere App schließt; springt beim Laden nicht mehr aufs Menü-Icon (`startedAt`).
- Emulatoren auch unter fremden Paketnamen erkannt (`Apps.emulatorNames`, `dualNames`, z. B. `io.github.rfandango.azahar`); „RomList“ zählt als Menü.
- Logzeilen „companion: …“ mit Millisekunden (vorne, wartet, gezeigt, nichts).
- Companion-Optionen auch unter „Companion & Medien“ (Anordnung, Artwork, Helligkeit, Spielzeit, Dunkel nach).

**App-Liste (`AppDrawer.kt`, `AppStrip.kt`)** – auf dem freien Bildschirm. Kategorien Alle/Medien/Spiele/Emulatoren/Tools; vier Ansichten wie im Switcher (Raster, Liste, Karussell, Coverflow; Select rundum). Fenster wird einmal gebaut, nur Teile neu gezeichnet. Nimmt die Tasten ihres Bildschirms (fokussierbar), Glyphen-Leiste mittig (A Öffnen, B Zurück, L1/R1 Kategorie wechseln, Select Ansicht; antippbar), Vibration bei Touch. D-Pad des Duo kommt als Achse (HAT) → abgefangen; Touch-Modus → `requestFocusFromTouch`. Pausiert das Spiel oben beim Öffnen mit dem Pause-Kürzel des Emulators (`RetroArch.pressCombo`, wartet auf Fokuswechsel) und zeigt „⏸ Pause“; fortgesetzt, sobald oben wieder der Fokus liegt (`checkResume` bei jedem Fensterwechsel). Schließt bei Home/Launcher. Feedback-Knopf bleibt oben (`FeedbackBubble.raise`).

**Test-Updater** (`app/src/beta/.../TestUpdate.kt`) lädt `hugminn.apk`, Rückfall alter Name.

## Regeln und Lizenzen

- Nie nach Michels GitHub-Token fragen oder ihn committen. Signaturschlüssel nie committen (`/home/claude/release-key`).
- Feedback-Logs bleiben privat. In öffentlichen Bildern WLAN-Namen abdecken, Spiele-Artwork weichzeichnen.
- Hugminn ändert Emulator- und Launcher-Dateien nur nach ausdrücklicher Aktion des Nutzers, mit Sicherung (`*.hugminn-backup`).
- Diese Sitzung kann auf GitHub keine Branches löschen und nichts in Releases hochladen (Proxy) – so etwas macht Michel.

| Fremder Code | Erlaubt |
| --- | --- |
| stormpanda/better-dual-screen-assistant | kein Code |
| Thor-Wayfinder (PolyForm Strict), Pulse (GPL-2.0), Cocoon-Katalog | nur Fakten |
| RAOfflineProxy (GPL-3), Onion, PixelPlayer (proprietär) | nur Ideen |
| ES-DE Companion (MIT), Cocoon-Einstellungen, esde_android_apps | nur Inspiration |
| Retroid-APKs | nur Analyse |
| GPL-Emulatoren | nur Einstellungsnamen und Dateiformate |
| Launcher-Quellcode (Obtainium-Pack) | nur Fakten, wie sie Spiele starten und protokollieren |

Launcher-Pakete: Cocoon `rip.moth.cocoonshell`, ES-DE `org.es_de.frontend`, Pegasus `org.pegasus_frontend.android`, Daijishō `com.magneticchen.daijishou`, iiSU `com.iisulauncher`, Argosy `com.nendo.argosy`, Console Launcher `com.k2.consolelauncher`, NeoStation `com.neogamelab.neostation`, Cannoli `dev.cannoli.scorza`, Wave `com.ruby.wavelauncher`, ZNeko `com.zneko.launcher`, RetroHrai `com.retrohrai.launcher`, SLOT. `fyi.slot.konkr`.

## Erkenntnisse und Entscheidungen vom 12.12.

- ES-DE: volle Unterstützung nur mit Startskript + „Custom Event Scripts“; ohne → Grundunterstützung.
- Switcher: vier Kategorien haben verwirrt → zwei (Spiele/Apps), öffnet immer mit Spielen.
- Pocket 6: Trägheit behoben (Logs durchgehend nc: 0, Aufpasser: 1).
- RetroArch beendete sich zweimal ~1 s nach einem Wechsel mit bsnes_hd_beta (03:37/03:38); nicht reproduzierbar → geparkt; bei Wiederholung Absturzdaten (logcat -b crash, am_proc_died) in den Feedback-Bericht.
- Duo vergibt den Fokus pro Bildschirm: RetroArch merkt Fokusverlust nicht (`pause_nonactive` wirkungslos). Tasten an einen bestimmten Bildschirm senden (`input gamepad -d 0 …`) verschiebt den Fokus und RetroArch nimmt virtuelle Tasten nicht an → Pausieren nur beim Öffnen der App-Liste.
- Retroids Bildschirm-Fokus (`system/screen_focus_lock`: 0 folgt Touch, 1 fest oben, 2 fest unten; auch als Kachel im CC) entscheidet, wohin die Controller-Tasten gehen – unabhängig von `mTopFocusedDisplayId`. Bei „fest oben“ bleiben die Eingaben beim oberen Bildschirm, auch wenn Android den unteren als fokussiert meldet und das Overlay unten Fensterfokus hat (13.12.: stand versehentlich ab ~01:50 auf 1). `Displays.keysReach()` prüft das. Lösung für Overlays unten: Tasten über den Dienst weiterleiten (wie LaunchGuard/AppDrawer.onKey); das Steuerkreuz des Duo ist eine HAT-Achse und für die Bedienungshilfe unsichtbar → per Root `getevent -l <node>` lesen (AppDrawer.watchHat).
- App-Liste: Anpinnen wieder entfernt (gefiel nicht).
- Für jede App einstellbar, ob sie einen oder zwei Bildschirme nutzt („Bildschirme pro App“) – statt jeden Emulator einzeln einzubauen (geplant).

## Nächste Schritte

1. **„Bildschirme pro App“** (Mockup wurde gezeigt): Seite unter „Companion & Medien“, Ein/Zwei Bildschirme je App, DS/3DS-Emulatoren voreingestellt, Filter Spiele & Emulatoren / Alle Apps, Suche; ersetzt die feste `dualPrefixes`-Liste. Zusätzlich Schnellweg im Switcher-Optionsmenü (West). Nur auf Dual-Screen-Geräten sichtbar.
2. Weitere Dual-Screen-Arbeiten auf dem Duo: Switcher und CC als Einheit über beide Bildschirme; Companion folgt dem Spiel auf den anderen Bildschirm; nach B in der Wechselfrage kein schwarzer Bildschirm.
3. Gerätetests Thor, Odin 2, Pocket Classic (siehe To-do).
4. Einstellungsmenü fertig verschlanken.
5. Release: `next` → `main`, ersten stable-Build prüfen; Wiki geht damit online.
