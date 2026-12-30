# Hugminn – Offene Tests und To-do

Stand: **test.674** (versionCode 1003), 12.12.2026. Release 1 = 1.15.0 „Optik & Bedienung“, Release 2 = Dual Screen – **beide gehen gemeinsam raus, wenn Dual Screen reibungslos läuft.**

Abhaken (`[x]`), was auf mindestens einem Gerät sauber lief.

## Release 1 (1.15.0)

### RetroArch-Spielwechsel und Aufpasser
- [x] Pocket 6, Cocoon: anderes Spiel → Wechselfrage (A wechselt, B bleibt)
- [x] Pocket 6, ES-DE (mit Startskript): Wechselfrage mit beiden Spielbildern, Wechsel mit richtigem Core (test.652/653)
- [x] RetroArch als App mit Spiel → „RetroArch läuft schon“ (Pocket 6, auch unter ES-DE)
- [x] Notfallweg bei unbekanntem Launcher (Pocket 6, ES-DE ohne Skript)
- [x] Aufpasser läuft nach Launcher-Wechsel weiter („Aufpasser: 1“)
- [x] Trägheit behoben (Pocket 6)
- [ ] Wechselfrage ohne Abdunkeln (test.645) auf 4:3 ansehen
- [ ] Home in der Wechselfrage → Launcher

### Game Switcher (Muninn)
- [x] Zwei Kategorien (Spiele/Apps), öffnet immer mit Spielen (test.656)
- [x] Namen nur an der gewählten Karte
- [x] Pin unten rechts, pro Spiel (test.658)
- [x] Spiele aus ES-DE und anderen Launchern im Verlauf, inaktive Karten starten mit richtigem Spiel und Core
- [x] „(AArch64)“ ausgeblendet
- [ ] Vier Ansichten mit Select (bleibt gespeichert) auf 4:3
- [ ] Emulator ohne Spiel zeigt „bereit“ (unter Apps)
- [ ] Nord beendet / entfernt, West öffnet Optionen

### Launcher
- [x] Assistent Schritt „Welchen Launcher benutzt du?“ (Pocket 6)
- [x] System → Launcher, „Launcher prüfen“, „Melden“ öffnet GitHub-Issue
- [x] Test-Updater funktioniert wieder (ab test.649)
- [ ] Assistent zeigt „Skript eingerichtet ✓“ (test.655)

### Emulator-Kürzel
- [ ] Acht Kürzel in jedem unterstützten Emulator (Speichern, Laden, Beenden, Pause, Neustart, Menü, FPS, Vorspulen)
- [ ] Pause über Standbild bei DuckStation, NetherSX2, ARMSX, melonDS
- [ ] „Emulator-Einstellungen zurückholen“ stellt Sicherungen wieder her

### Control Center, Einstellungen, Sonstiges
- [ ] Neue CC-Elemente, Benachrichtigungsseite, Lüfterkurve mit zehn Punkten
- [ ] Einstellungen: sieben Bereiche plus „Debugging“ (nur Testversion), auf 4:3 nur Symbole
- [ ] Externer Bildschirm: Auflösung und Bildrate wählbar
- [ ] Select + Start führt zurück in die Spieleliste des Launchers

## Release 2 (Dual Screen) – Testgerät Pocket Duo

### Companion
- [x] Artwork erscheint sofort (Cocoon-Start, Hugminn-Wechsel), kein Springen aufs Menü-Icon (test.660)
- [x] App-Companion im Companion-Stil (test.661)
- [x] Knopf „Launcher“ (Cocoon) öffnet nur die untere Ansicht, Spiel läuft weiter
- [x] Medien-Companion: Knopf in der Kopfzeile (test.663)
- [x] melonDS/Azahar im Menü → App-Ansicht „Menü des Emulators“; im Spiel nichts (bestätigt 14.12., test.734)
- [x] Companion kehrt nach Schließen der unteren App zurück (bestätigt 14.12., test.734)
- [x] Einstellungen unter „Companion & Medien“ (Anordnung, Artwork, Helligkeit, Spielzeit, Dunkel nach, Apps auf einem Bildschirm, Knopf auf dem freien Bildschirm) (bestätigt 14.12., bei Erstellung im Companion getestet)

### App-Liste
- [x] Kategorien, vier Ansichten (Raster, Liste, Karussell, Coverflow), kein Flackern (test.673)
- [x] Vibration bei Touch
- [x] Spiel pausiert beim Öffnen, „⏸ Pause“; weiter nach B / wenn oben wieder Fokus (test.669)
- [x] Steuerkreuz sofort nach dem Öffnen (bestätigt 12.12.)
- [x] Schließt bei Home (bestätigt 14.12., test.734)
- [x] Feedback-Knopf bleibt erreichbar (bestätigt 14.12., test.734)
- [x] Pause beim Öffnen (RetroArch oben) wirkt (13.12.)
- [x] Steuerkreuz und Tasten in der Liste bei laufendem Spiel (test.687, 13.12.): Controller bleibt beim Spielbildschirm → Tasten über den Dienst, Steuerkreuz (Achse) per getevent direkt vom Controller
- [x] App-Liste: Pause (RetroArch oben) und Steuerung in der Liste (test.694, 13.12.)
- [x] Dolphin-Brücke: Wechsel oben/unten, Tasten im Spiel unten bei Bildschirm-Fokus „Folgt Touch“ (test.694, 13.12.)
- [x] Dolphin unten gestartet: Companion zeigt Artwork, Menü → Icon, zurück → Artwork (test.695, 13.12.)

### Bildschirme pro App (test.675)
- [x] Seite, Voreinstellung DS/3DS, Filter, Suche, Emulator auf „Ein“ → Artwork, Switcher-Schnellweg, App auf „Zwei“ → kein Icon (13.12.)

### Spielwechsel-Brücke (13.12.)
- [x] Dolphin (test.690–695); im Emulator gestartetes Spiel aus dem Switcher startbar (test.703: Dolphin öffnet die Datei als /mnt/user/0/…)
- [x] Azahar: Wechselfrage aus Cocoon und Switcher, Abbrechen ohne Switcher, im Emulator gestartete Spiele im Switcher, Companion im Spiel aus / im Menü Icon (test.696–701)
- [x] Abbrechen holt den Emulator unverändert nach vorn, kein Emulator-Menü dazwischen (test.707, 13.12.)
- [ ] ES-DE: Brücke für Dolphin/Azahar/melonDS (test.715) – braucht ES-DE-Startskript; Startweg aus früherem Cocoon-Start (ohne den: KEIN EINTRAG)
- [x] Watermelon DS: Wechselfrage aus Cocoon und Switcher, Abbrechen, Artwork; im Emulator gewählte Spiele über rom_data.json (lastPlayed) im Switcher (test.696–714, 13.12.)
- [x] Spiel-Pause über halbtransparentes Hugminn-Fenster (GamePause, test.726): pausiert bei offener App-Liste und wenn eine App auf dem anderen Bildschirm den Fokus hat; weiter per Tippen aufs Fenster. RetroArch bestätigt 13.12.; Dolphin pausiert korrekt, aber ANR „Application does not have a focused window“ (Fenster war nicht fokussierbar) → test.732: Pause-Fenster fokussierbar, schluckt Tasten, Fokus danach zurück auf den anderen Bildschirm – bestätigt 13.12. (kein ANR mehr). test.733: Fenster endet 500 ms verzögert (Dolphin lief bei Home kurz weiter); Switcher „nach vorne“ prüft beide Bildschirme länger, Shell-Start mit Aufpasser-Freigabe (RetroArch fragte fälschlich nach Spielwechsel) – testen. test.734: Switcher-Pause-Fenster wurde beim Wechsel zu anderer App durch das gleichzeitig schließende CC sofort beendet → RetroArch kurz wach und gleich wieder weg → RetroArch-Absturz (SIGSEGV, 2× im Protokoll 14.12.). Jetzt gilt die späteste Freigabe – bestätigt 14.12. (kein Absturz, keine falsche Frage, kein ANR im Protokoll). CC-Kachel heißt seit test.735 wie bei Retroid: „Focus Mode“ mit Auto-lock / Top screen / Bottom screen (Michel 14.12.). test.736: Focus-Mode-Hinweis jetzt auf dem Spielbildschirm (oben verdeckte ihn der Companion); Berührung im Companion gibt die Tasten nach 0,3 s ans Spiel zurück, nur die App-Liste behält sie (Wunsch Michel 14.12.) – bestätigt 14.12. test.737: Pause-Fenster ohne Schließ-Animation (blendet 0,1 s aus, dann zu; vorher „Bild wegschieben“) – bestätigt 14.12. test.738: Tippen aufs Pause-Fenster bei offener App-Liste schließt die Liste (Tasten gingen an beide) – bestätigt 14.12. test.739: Pause-Fenster in den 5 Stilen (Modern, Pixel, Punktmatrix, Cocoon, Liquid Glass) nach Mockup – Modern/Pixel/Punktmatrix/Cocoon ok (Screenshots 14.12.); Glass schlecht lesbar → test.740: dunkles Glas + Unschärfe; Unschärfe zu stark (Michel) → test.741 ohne Unschärfe; Michel: lieber wie CC-Kacheln → test.742: Glass-Karte wie CC-Kachel (Farbverlauf, Rauchglas, heller Rand, Pause-Kreis in Akzentfarbe) – bestätigt 14.12.; alle 5 Stile fertig. Glass bleibt heller abgedunkelt (Michel: muss nicht überall gleich sein). test.743: Pause-Kürzel zeigt das Pause-Fenster (lässt Berührungen durch, Hinweis „Weiter mit demselben Kürzel“; weg bei Kürzel, Neustart, Menü-Kürzel, Beenden, Spiel verlassen – kommt wieder, wenn das Spiel noch pausiert vorne ist; weicht Hugminns eigener Pause); Kürzel-Hinweise (Gespeichert, Geladen, Vorspulen, FPS, Neustart) und Vorspul-Abzeichen im Stil – bestätigt 14.12. Geplant 14.12.: Test Spielewechsler mit weiteren Emulatoren (ARMSX2 u. a.) auf dem Pocket 6 und ES-DE-Brücke. Idee Michel 14.12.: Pause-Anzeige (Schleier ohne Fokus) auch beim Pause-Kürzel zeigen; ggf. übrige Kürzel-Overlays im selben Design. M64Plus AE lief hinter dem Fenster weiter, dazu ANR von Hugminn (Spielbildschirm ohne fokussiertes Fenster): ab test.727 Pause über die eigene Taste F8 (Hugminns Tastenebene, an den Bildschirm des Spiels geschickt) und Schleier als Overlay ohne Fokus – bestätigt 13.12. (Pause an/aus je nach Fokus, kein ANR; braucht eingerichtete Select-Kürzel, sonst keine Pause); test.728: Pause-Anzeige verschwindet, wenn das Spiel nicht mehr vorne ist (Home/Launcher), M64Plus AE bekommt die Pausetaste bei Rückkehr (1,2 s verzögert); Freigabe-Taste 500 ms verzögert, damit Home bei offener Liste das Spiel nicht kurz laufen lässt – bestätigt 13.12. (test.731); danach Design in den 5 Stilen (Mockup: Design-Canvas „Hugminn – Spiel pausiert“)

### Offen (14.12.)
- [x] Joey64 (com.joeysretro.joey64, Michel 15.12.): als N64-Emulator erkannt; MainActivity = Spiel, LauncherActivity = Menü; Spielwechsel über die Brücke wie M64Plus AE; Spiel-Pause über das Pause-Fenster (Joey64 pausiert in onPause selbst) – test.779 prüfen (Companion, Wechselfrage, Pause, Switcher-Verlauf). Hugminns Kürzel nicht (Joey64 hat eigene Hotkeys). test.782: Spiel aus Joey64s Bibliothek (Start über GameStart mit content-URI) → Aufpasser meldet Spiel, Companion + Verlauf; N64-Endungen im ROM-Muster; test.783 Klammern im Dateinamen – bestätigt 15.12. test.784 bestätigt 15.12. test.785: Spielwechsel-Frage (Duo): Abbrechen zurück zur letzten Ansicht (Spiel/App/Launcher), nur gewählte Taste eingefärbt – bestätigt 15.12. test.786: Frage aus dem Switcher pausiert das laufende Spiel (Dolphin, M64, Joey64 …) – prüfen. test.787: Spielwechsel-Frage zwei Ansichten Showcase (oben angehaltenes Spiel als Hero, unten Cover + Liste ▲▼) und Spotlight (oben Karte des neuen Spiels, unten zwei Tasten + Startbildschirm-Leiste), Select wechselt, Maße in Teilen der kurzen Seite (16:9, 4:3, fast quadratisch) – Richtung bestätigt 15.12. test.788: Feinschliff (Showcase: Frage volle Breite, Cover so hoch wie die Liste, A/B/Home-Symbole statt Bilder, kürzere Zeilentexte, Verlauf statt grauer Abdunklung; Spotlight: Karte + laufendes Spiel mittig als Block, größere Tasten) – prüfen. test.789: Begleiter-Symbolreihe (rund: Modern/Punktmatrix; abgerundet: Cocoon/Glass/Pixel; nur Auswahl gefüllt + Ring), fünftes Symbol frei belegbar in Einstellungen → Begleiter (Emulator-Menü per Zurück, Bildschirmfoto, letzte App, Switcher, App) – prüfen. Symbolreihe Optik bestätigt 15.12. test.790: Begleiter per Steuerkreuz/Stick (Auto-lock: Berührung lässt Tasten unten, B gibt sie ans Spiel; Auswahl erst nach Steuerkreuz/Stick/A eingefärbt) – prüfen. test.791: Auto-lock: Fokus unten auf dem Begleiter pausiert das Spiel; App-Liste zurück → Tasten bleiben im Begleiter, Spiel bleibt angehalten (nur bei Top screen zurück ans Spiel) – prüfen. test.792: Szene (Hero/Fanart) komplett im eigenen Format über die Breite, Infos in einer Zeile darunter (S1); Begleiter-Einstellungen scrollbar + neu: Beim Dunkelwerden (Licht aus), Focus Mode, Spiel pausieren, Fünftes Symbol, Spielwechsel-Frage (auch in der App) – prüfen. test.793: sechstes Symbol „Abdunkeln“ (Mond), Antippen außerhalb der Symbole dunkelt nicht mehr ab – prüfen. test.794: nur noch „Unterer Bildschirm aus“ (Beleuchtung aus, Einstellung „Beim Dunkelwerden“ entfernt; „Bildschirm aus nach“) – prüfen. Szene komplett bestätigt (Metroid Fusion Hero). test.795: offenes Fenster (Info/Tasten/Einstellungen) markiert sein Symbol; Symbole auf einer Linie, Beschriftung bricht nur zwischen Wörtern (lange Wörter werden kleiner, Punktmatrix-Schrift) – prüfen. test.796: Symbole als echte Aussparungen (Glass: Mond/Zahnrad/Controller), zweite Ansicht „Kacheln“ 2×3 wie CC-Kacheln (Einstellung Symbole: Reihe/Kacheln, ▲▼ wechselt Reihe) – Screenshots aller Stile 15.12. test.797: Symbole je Stil (Modern gefüllt, Cocoon weich zweifarbig, Glass dünne Linien, Pixel Pixel, Punktmatrix Punkte); „Emulator-Menü“ nicht mehr getrennt – Screenshots 15.12. test.798: Name/Infos über dem breiten Bild, Infos abschaltbar, Symbole auswählen/anordnen (App-Einstellungen, Einstellungen bleibt immer), feineres Pixel-/Punkt-Raster – prüfen. test.799: sechs frei belegbare Plätze (Hugminn-Symbole, Emulator-Menü, Emulator-Kürzel, Apps, leer); Nord/lange tippen/„Anpassen“ im Kopf = Bearbeiten (A wählen, Nord anfassen + Steuerkreuz verschieben, West leeren, B fertig); App-Einstellungen „Plätze im Begleiter“ – prüfen. test.800: Anpassen-Anzeige im Kopf (Muninn · Anpassen + Tastensymbole Wählen/Verschieben/Leeren/Fertig), Bild tritt zurück – prüfen. test.801: Einstellungen fest oben rechts (Zahnrad, auch Start), nicht mehr als Platz (alter Platz wird frei), „Plätze anpassen“ in den Einstellungen – prüfen. test.802: Fehler behoben – ein leerer Platz zog die Symbolreihe nach oben (leere Ansicht nahm die ganze Höhe) – prüfen. test.803: Begleiter-Einstellungen pausieren das Spiel, Werte mit A/◀▶ ohne Neuzeichnen (erst beim Schließen); CC-Symbol: CC über dem Spiel, Spiel pausiert, Begleiter bleibt – bestätigt 15.12. test.804: CC zu bzw. Einstellungen zu → Tasten zurück ans Spiel, läuft weiter; Zahnrad mit ▲ aus der Reihe wählbar; Einstellungen in Tabs (Ansicht · Symbole · Spiel & Bildschirm, L1/R1) – prüfen. test.805: Tabs im CC-Stil (Pille zwischen L1/R1, Punkte); Fokus auf dem Begleiter (Auto-lock) pausiert jetzt wirklich (Fenster-Fokus des Begleiters + System-Fokus); CC-Symbol bei offenem CC schließt es nur (vorher sofort wieder Pause) – Pause + CC bestätigt 16.12. test.806: Tab-Kopf fest über der scrollenden Liste (verrutschte beim Wechseln/Scrollen), Symbolreihe nicht markiert solange ein Fenster offen ist – bestätigt 16.12. test.807: Einstellungen/Platz-Auswahl groß, Symbolreihe solange ausgeblendet – bestätigt 16.12. test.808: Thread3D (org.thread3d.app, 3DS) als Emulator, Nintendo 3DS, nutzt beide Bildschirme (kein Begleiter über seinem unteren Bild), Spieltitel aus offener Datei – prüfen; Begleiter kam nach 5 s zurück (MainActivity galt als Menü). test.809: Thread3D Menü/Spiel aus offener Datei, Begleiter weg sobald der Emulator selbst ein Fenster unten hat; Cocoon-Brücke (VIEW content:// → .LaunchActivity) mit Wechselfrage – bestätigt 16.12. (Begleiter bleibt weg, gleiches Spiel → zurück, anderes → Frage → Start). Abbrechen bestätigt 16.12. (bleibt im Launcher). test.810: Wechselbild nach dem Brücken-Start verschwindet sobald Android den Emulator als vorne meldet (Thread3D wartete die vollen 5 s) – prüfen. test.811–813: Thread3D-Dateien im Log; Kürzel in Android/data/org.thread3d.app/files/settings.txt (pad_save=select+r, pad_load=select+l, pad_ff=select+zr, pad_menu=none, ff_button=r3). test.814: Hugminn liest sie – Speichern/Laden/FPS bestätigt 17.12. test.815: neues Format „button_select&button_r2“ (Vorspulen wurde als R3 gelesen), Menü über Zurück wie bei Azahar (Thread3D hat kein Menü-Kürzel) – prüfen. 17.12.: Vorspulen ging nicht, weil Thread3D keine analogen Trigger liest → Retroid-Einstellung Trigger auf „Both“ (trigger_input_mode=2) löst es. test.816: Thread3D-Kürzel werden automatisch neu übernommen, sobald sich settings.txt geändert hat (beim Wechsel zu Thread3D) – bestätigt 17.12., alle Thread3D-Kürzel gehen. test.817: Vorspul-Zeichen und per Kürzel eingeschaltete FPS-Anzeige nur, solange das Spiel wirklich vorne ist (Thread3Ds unteres Fenster meldete es nach Home weiter als vorne) – FPS bestätigt 17.12. test.818: CC-FPS-Kachel wie WLAN/Bluetooth – A schaltet das Overlay, Nord öffnet sein Menü – prüfen. test.819: FPS-Kürzel schaltet standardmäßig das Leistungs-Overlay (= CC-Kachel); Kürzel-Tasten in Switcher/CC/Begleiter und als Text im gewählten Tastenstil (Modern LB/RT, Retro L/ZR, alternativ L1/R2 bzw. ✕○□△; X/Y nach Lage – im Retro-Layout waren sie vertauscht) – prüfen. Später: App-Begleiter (showApp) und DualMedia nutzen noch den alten Launcher-Knopf. Joey64 hält keine Datei offen → gemeldetes Spiel bleibt das laufende (wie melonDS), sonst Wechselfrage beim selben Spiel aus Cocoon („Vorheriges Spiel“ leer) – prüfen. — bestätigt 15.12. (Pause bei App-Liste ok; Wechselfrage: Abbrechen holt Aufgabe nach vorne, Bestätigen startet neues Spiel; Bibliothek → Icon; Artwork im Companion)
- [x] Energiesparen (test.773, Michel 15.12.: nur dieses, kein Automatisch-Leistungsprofil): neue Stufe unter Normal; Retroid bleibt auf Normal, Hugminn deckelt CPU-Cluster auf ~55 % und GPU auf ~45 % (nächster echter Takt, nach PULSE Power Saving), prüft alle 5 s nach; auch in Profilen pro Emulator/Spiel und für den Launcher wählbar. Messen: gleiches Spiel Normal vs. Energiesparen (Watt, °C, Lüfter, FPS) — bestätigt 15.12.: Grenzen 902/1286/1459 MHz, GPU 7/10; Mario Kart 64 flüssig, ~1,7 W gegenüber 2,0 W bei Normal. Hinweis Michel: FPS-Zahl im 120-Hz-Modus wenig aussagekräftig (evtl. später prüfen) → test.774: auf zwei Bildschirmen zählt die FPS-Messung nach PULSE (gameLayerOnly) die Bildwechsel der Spiel-Ebene statt des ganzen Displays (test.775 nach Build-Fix: MK64 PAL 25 FPS – plausibel). test.776: Spielwechsel für M64Plus AE (Cocoon startet SplashActivity; Wechsel lief nicht über Hugminn, M64 zeigte eigenen Dialog) → M64Plus AE in die Brücke wie Dolphin/Azahar/melonDS. test.777: Abbrechen fand die Aufgabe von M64Plus AE nicht (Switcher-Liste alt) → startete M64 neu über SplashActivity (Galerie, Spiel unbekannt, „hängt“); jetzt Aufgabe aus Androids Liste. test.778: Wechselfrage unten (Duo): Titel „<neues Spiel> starten?“, darunter was beendet wird, A „Ja, starten“, Startbildschirm als eigener Knopf hervorgehoben (Michel 15.12.) — bestätigt 15.12.; test.780: Hinweis in zwei Zeilen statt umbrochen. Log 15:46: Profilwechsel → Firmware stellt Lüfter auf Smart, Hugminn nach 100 ms zurück, Halter setzte 22× Ansteuerung zurück; Energiesparen setzte Normal ohne Lüfter-Schutz (Smart sichtbar bis Kurve) → test.781: auch Energiesparen mit Lüfter-Schutz
- [x] CC flackert beim Wechsel Cocoon → Liquid Glass – bestätigt behoben 14.12. (Ursache: Hintergrundbild nicht lesbar, trotzdem zweites Neuzeichnen; test.751: zweites Neuzeichnen nur noch, wenn das Hintergrundbild wirklich neu geladen wurde; Zeitmessung im Log)
- [x] Lüfter-Drehzahl fehlt bei Retroids Profilen (Smart …): PWM-Knoten leer, aber system/fan_speed_percent hat den Wert (Log 07:03: 51) → test.752 nahm ihn als Ersatz: steht fest auf 51 % (kein Live-Wert, Michel) → zurückgenommen; test.753: Duo hat duty (6000), aber kein period → Prozent fehlten; test.754 rechnet mit 50 000 wie die Kurve, zweite Diagnose (pwm-Knoten, fan_controller, max31760): kein Drehzahlsensor lesbar (max31760-Treiber ohne hwmon); Retroid Custom 100 % = duty 30 000 (Hugminn zeigte 60 % bei Skala 50 000) → test.755: Skala 30 000 ohne period-Knoten (Anzeige und eigene Kurve) – erwartet: Smart kühl ~20 %, Leise ~50 %, Sport ~83 %, Custom 100 % – prüfen. Michel: Geräte (Pocket 5 … Thor) haben evtl. andere Höchstwerte → test.756: period-Knoten wenn vorhanden, sonst 30 000; höhere gesehene Werte werden gelernt. test.757: Lüftertest beim ersten Start (Wunsch Michel): Retroids Custom 100 % und Sport kurz einstellen, Ansteuerung ablesen, Einstellungen zurück; Ergebnis = volle Drehzahl des Geräts (nur ohne period-Knoten) – prüfen; test.758: „Lüfter neu messen“ unter Debugging – bestätigt 15.12. (Custom 100 % → 30000, Sport → 25000). Duo hat echte Drehzahl im Knoten gpio5_pwm2/speed (5280 bei Leise) → test.759 zeigt U/min im Lüfter-Element und in der kleinen Kachel (statt fan_speed-Einstellung) — bestätigt 15.12. test.759: Aus 0 %/0, Smart 20 %/1800, Leise 50 %/5100, Sport 83 %/8340–9240 U/min. test.760: Profil „Eigene Kurve“ heißt jetzt „Automatisch“ (Editor: „Lüfter automatisch“), Grundkurve unverändert (Michel 15.12.). test.761: Option „Unter 40 °C aus“ im Kurven-Editor (Select): aus unter 38 °C, wieder an ab 42 °C mit kurzem Anschub (35 %) – prüfen. test.762: „Automatisch“ ist Standard (fanCustom vorgegeben an, Startbildschirm-Lüfter „Automatisch“ statt „Leise“), unabhängig vom Leistungsprofil; wer ein anderes Profil wählt, behält es. test.763: Lüfterprofil wird bei Auswahl sofort übernommen, auch „Automatisch“; Kurven-Editor nur noch über Nord (Kachel und Element). Michel: Leistungsprofil-Wechsel ändert auch das Lüfterprofil (Firmware) → test.764 stellt das gewählte Lüfterprofil danach wieder her (nicht bei App-Profilen mit eigenem Lüfter). test.765: bei „Automatisch“ wird Modus 6 + aktuelle Ansteuerung im selben Befehl direkt nach dem Leistungsprofil gesetzt (mehrfach), Prüfung alle 100 ms – gegen kurzes Anspringen. Log 13:28: Firmware stellt bei jedem Leistungswechsel auf Smart (4). Nach PULSE (keiretrogaming/pulse 2.0.4): Firmware schreibt auch in Modus 6 eigene Ansteuerung → test.767: Lüfter-Halter (Root-Shell, alle 120 ms Ansteuerung zurück), Firmware-Eingriffe im Log; Lüftertest vergleicht U/min bei Retroids 100 % mit 50000 von Hand (PULSE nimmt 50000 als Skala). test.770 Messung 15.12.: Retroids 100 % = 30000 → 8040 U/min, 50000 von Hand → 11490 U/min ⇒ volle Drehzahl 50000 (Retroid nutzt max. 60 %); gespeichert. test.771: neue Standardkurve 12/15/20/25/30/38/45/55/70/85 % (40…85 °C), Minimum 12 %, einmalig für alle gesetzt (Michel 15.12.). Offen: Halter beim Leistungswechsel prüfen. test.772: Leistungsanzeige (FPS-Overlay) kann „Lüfter“ zeigen: % und U/min live

### Offen auf Dual Screen
- [ ] Switcher und CC als Einheit über beide Bildschirme – Mockup 14.12.: https://claude.ai/artifact/Di38vq5rgumxqPH8qyG5xX (Heute / A ein Rahmen / B Switcher oben, CC unten / C ein Fokus, andere Hälfte gedimmt); Michel 14.12.: C, Namen bleiben je Fenster (Huginn/Muninn), keine Abdunklung: test.746 – statt der Tastenleiste steht im Fenster ohne Fokus „Huginn/Muninn ruht · antippen oder ✚ ▲/▼“ – ansehen
- [x] Spiel unten starten → Companion oben, ohne Verzögerung (test.678, 13.12.)
- [x] Wechsel: Spiel unten → neues oben: Bilder oben, Frage unten, altes beendet in 1,3 s, neues startet oben (test.679, 13.12.)
- [x] Wechsel oben → unten und unten → oben: neues Spiel auf dem Bildschirm, den Cocoon wollte („External display“ im Startlog), Companion gegenüber (test.680, 13.12.)
- DS/3DS-Emulator im Ein-Bildschirm-Modus: entfällt (test.701, Absprache 13.12.: auf Dual-Geräten im Spiel immer beide Bildschirme, Companion nur im Emulator-Menü; wer es anders will: „Bildschirme pro App“ → Ein)
- [x] Spiel unten und Launcher oben → Companion oben (test.678)
- [x] Nach B in der Wechselfrage kein schwarzer oberer Bildschirm (bestätigt 14.12., test.734)
- [x] Wechselfrage auf beiden Bildschirmen (Duo) (bestätigt 14.12., test.738: oben→unten und unten→oben)

## Geräte

| Gerät | Bildschirm | Offen |
| --- | --- | --- |
| Retroid Pocket 6 | 16:9 | Wechselfrage 4:3-Test entfällt; sonst Release-1-Punkte oben |
| Retroid Pocket Duo | 16:9 oben, 4:3 unten | Dual-Screen-Punkte oben |
| AYN Thor | 16:9 oben, 4:3 unten | Punkt 5 (Home → Launcher), Punkt 6 (A → Companion zeigt neues Spiel) |
| AYN Odin 2 | 16:9 | Spielwechsel und Aufpasser |
| Retroid Pocket Classic | 4:3 | Wechselfrage mit zweizeiligen Namen; Home-Taste (einmal Launcher, doppelt Switcher, lang CC) mit Aufpasser |

## Launcher

Testablauf je Launcher: als Standard einstellen → RetroArch-Spiel starten → Home → anderes RetroArch-Spiel starten → Home → RetroArch-App öffnen → Feedback. Danach „Launcher prüfen“ → „Melden“.

| Launcher | Stand |
| --- | --- |
| Cocoon | ✅ Unterstützt |
| ES-DE | ✅ Unterstützt (mit Startskript) |
| Pegasus, Daijishō, iiSU, Argosy, Console Launcher, NeoStation, Cannoli, Wave, ZNeko, RetroHrai, SLOT. | 🟡 Grundunterstützung, nicht getestet |

Quiver startet PC-Ports, braucht keinen Test. Wiki-Seiten „Launcher-Unterstützung“ / „Launcher Support“ liegen auf `next`.

## To-do

### Als Nächstes
- Spielwechsel als Brücke Launcher ↔ Emulator (Absprache 13.12.): immer für alle unterstützten Emulatoren an, keine Einstellung (Michel 16:54 – gerade für ES-DE, das laufende Spiele nicht beenden kann). Zuerst Dolphin (stürzt ab, wenn Cocoon ein laufendes Spiel auf den anderen Bildschirm holt; Log 01:59). Ablauf: Aufpasser blockiert Cocoons Start → Wechselfrage → Beenden-Kürzel, nach Wartezeit hartes Beenden → neues Spiel aus Cocoons Startdaten (History) auf dem gewünschten Bildschirm (`--display`, LaunchWatch.wantedDisplay). Danach Emulator für Emulator dazunehmen und einzeln testen.
- Dual Screen: Switcher + CC als Einheit, Companion-Verhalten bei Bildschirmwechsel

### Einstellungsmenü verschlanken (Rest)
- Tasten: Reaktionszeit „Eigene“ und „Eigene Meldungen“ unter „Seltener“; Emulator-Zeilen zu „Kürzel eines Emulators ansehen“
- Design: Hintergrund-Zeile als Frage (Android-Hintergrund übernehmen, Eigenes Bild, Einfarbig)
- CC: Spiel pausieren nur An/Aus mit Hinweis; LED-App zu Leistung & Lüfter, nur wenn installiert
- Leistung & Lüfter: „Im Launcher“ in einer Zeile; neue Profil-Ansicht mit „Profil anlegen“ (Launcher-Wahl ist schon unter System)
- Medien- und ROM-Ordner in den Einrichtungsassistenten
- Funktionstest in den Einrichtungsassistenten; Geräteanalyse getrennt in Debugging

### Release 2 – Ideen
- Medien-Companion angleichen (zwei Anordnungen, Dimmen, YouTube-Suche, Zufall/Wiederholen)
- Spiele-Companion: „Komplettlösung auf YouTube“ (Spielname + System + walkthrough)

### Effizienz
- Empfänger sauber abmelden, Bilder kleiner laden, LED-Farbe nur bei Spielwechsel
- takeOver entfernen, `Displays.snapshot` nur in Testversion, Aufpasser und Root-Helfer zusammenlegen

### Geparkt
- Pause geht nach B in der Wechselfrage verloren
- RetroArch-Netzwerkbefehle bleiben nicht gespeichert
- Cocoon Enhanced Device Access kollidiert mit der Pause
- Artwork-Fehler bei ARMSX1 und Eden
- RetroArch beendet sich gelegentlich ~1 s nach Wechsel (bsnes_hd_beta, 12.12. 03:37/03:38) – bei Wiederholung Absturzdaten erfassen
- Später geplant: Retroids Zusatzbildschirm (Aufsteck-Screen) für Pocket 5/6/Nova und Odin 2 unterstützen. Dann gilt dort dieselbe Regel wie auf dem Duo: DS/3DS im Spiel auf beiden Bildschirmen, Companion nur im Emulator-Menü. Unterer Bildschirm aus + Bildschirmwechsel per Emulator-Kürzel ist Sache des Nutzers, nicht von Hugminn.
- Emulator einfrieren (SIGSTOP) statt Pause beim Öffnen der App-Liste: getestet 13.12. (test.719), verworfen – Hugminns Bedienungshilfe-Abfragen an die eingefrorene App hängen (Hugminn „reagiert nicht“, wurde neu gestartet, Liste ohne Eingaben), Dolphins Ton kam nach dem Auftauen nicht zurück. Code bleibt aus (AppDrawer.FREEZE). Unter Linux (RetroDualStation) unproblematisch.
- Laufende App auf den anderen Bildschirm verschieben: schon getestet, unzuverlässig und unsicher – nicht wieder vorschlagen
- Spiel pausieren bei jedem Fokuswechsel (Duo): mit RetroArch nicht machbar (Fokus pro Bildschirm, virtuelle Tasten ignoriert)

- test.820: CC-Hinweistexte (Lüfterkurve, WLAN/BT, Profile …) im gewählten Tastenstil. test.821: Leistungskachel – Balken gegen den Höchsttakt des Chips, „bis … GHz“ = echte Grenze des Profils, Energiesparen-Kappe kann nach schnellem Wechsel nicht mehr nachträglich greifen, CC aktualisiert nach automatischem Spielprofil – prüfen.
- test.822: Duo – unterer Bildschirm folgt Helligkeit/Lautstärke überall (Android-Regler, Lautstärketasten, Apps); Firmware-Rücksetzen der unteren Helligkeit wird geloggt und korrigiert – prüfen.
- test.823: Duo-Helligkeit – unten folgt dem echten Pegel des oberen Panels (Android-Kurve), alter Unterschied einmal auf 0; einzeln (Y) gesetzter Unterschied bleibt – prüfen.
- test.825: Duo – Hugminn schreibt dual_screen_brightness_level mit (wie Retroids CC) und übernimmt Änderungen aus Retroids CC; Log-Zeile „duo: Retroid stellt unten …“ zeigt die Skala – prüfen.
- test.826: Duo-Helligkeit wie Retroid (gleiche Reglerstellung, voll = voll), sofort ohne Verzögerung, nur neuester Wert wird geschrieben – prüfen.
- test.827: Helligkeit – Höchstwert wie Android/Retroid (Duo 216 statt 255), volle Helligkeit zeigt 100 % – prüfen.
- test.828: Duo-Lautstärke – Hardwaretasten und normaler CC-Regler setzen oben+unten gleich (global), erweiterte Ansicht einzeln, Retroids eigene Regler werden nicht mehr überschrieben – prüfen.
- test.829: Lautstärke unten im CC in derselben %-Skala wie oben (gleicher Wert = gleiche Anzeige) – prüfen.
- test.830: Regler zeigen den genauen Anteil des Gerätewerts (wie Retroid): Lautstärke in 15 Stufen (1 Stufe pro Druck), Helligkeit oben /216, unten /100 – prüfen.
- test.831: Anzeige in 5er-Schritten aus dem Gerätewert (Helligkeit exakt, Lautstärke 1 Stufe pro Druck, gerundet) – prüfen.
- test.832: Helligkeit unten zeigt Retroids Wert direkt (auch 0 % = niedrigste Stufe) – prüfen.
- test.833: Helligkeit unten wird vom Panel selbst gelesen (Retroids unterer Regler schreibt nur das Panel) – prüfen.
- test.834: Lautstärke-Regler ohne %, 15 Segmente (eins pro Stufe), Lautsprecher-Wellen wachsen mit (Kreuz bei 0), Sonnenstrahlen wachsen mit der Helligkeit; Helligkeit behält % – prüfen (alle Stile, waagerecht/senkrecht).
- test.835: CC-Symbole – jede Kachel eigenes Symbol (Bildschirm an/Querformat/unten/extern, RAM, Tastenzuordnung, Trigger, Tastenlayout, Focus, Home-Sperre, Android, Nachtlicht, Direktstrom, Watt, FPS, GPU, Bildrate, CPU, Spielzeit, Geräte-Akku, Equalizer); Zustand im Symbol (WLAN-Signal, Leistungs-Blitze, Bildrate-Welle, Akku-Füllung, Watt-Zeiger); Sonne füllt sich von innen, Lautsprecher 1–3 Pegelbalken; alle Symbole im Stil (Cocoon dicker, Glass dünner, Pixel/Punkte auf Raster); Lautstärke-Regler ohne Segmente – prüfen in allen 5 Stilen.
- test.836: Kachelnamen nicht mehr winzig (mind. 13 sp, lange Namen zweizeilig), Zustand 13 sp, Punkte der Punktmatrix-Symbole größer – prüfen.
- test.838: Punktmatrix – eingeschaltete Kacheln bleiben dunkel ohne Rand, Name weiß, Symbol+Zustand weiß bzw. Akzent bei Ausnahmen (Aufnahme, Flugmodus, Nicht stören, Bildschirm an, Leistung, Direktstrom, Maus, Tastenzuordnung, Home-Sperre); neue Symbole Unterer Bildschirm (zwei Screens, unten gepunktet wenn aus), Trigger, Geräte-Akku – prüfen.
- test.840: Switcher ohne Hero-Hintergrund (Design-Hintergrund, Einstellung switcherHero=aus); Log für Home/Zurück mit Gerät, Layout und Verzögerung – Retro vs. Modern vergleichen.
- test.841: Home/Zurück auch im Modern-Layout schnell (Controller heißt dort Xbox Wireless Controller, vendor 0x2022 – Duo-Doppeldruck wird erkannt); Spielwechsel Spotlight oben mit Design-Hintergrund statt Hero – prüfen.
- test.842: Showcase oben mit kleinerem Bild auf Design-Hintergrund, drei Layouts (Gerahmt/Band/Geteilt) unter Einstellungen → Begleiter → Showcase-Bild – prüfen.
- test.843: Spielwechsel-Frage – Start schaltet das Showcase-Bild direkt um (Gerahmt/Band/Geteilt), Legende unten zeigt Start = Bild – prüfen.
- test.844: Spielwechsel-Frage – Start/Zahnrad öffnet „Ansicht anpassen“ (je Showcase/Spotlight: Layout, Bild Hero/Fanart/Cover/kein, Größe, Logo/Marquee/aus, Name, Icon, Infos, Spielzeit, Hinweis, Leiste, Hintergrund Design/unscharf/Hero, Animation, Zurücksetzen), Vorschau oben live, L1/R1 wechselt Ansicht; Pause groß mittig nur bei Hero/Fanart, sonst klein beim Hinweis; Spotlight-Layouts Karte/Band/Store – prüfen.
- test.846: Spielwechsel – neues Standard-Layout „Bibliothek“ (Hero ungeschnitten über volle Breite, Logo frei an 6 Positionen, Dazu Icon/Cover vorne, Statusleiste Angehalten/Starten + Zuletzt gespielt + Spielzeit); Band/Karte ohne grauen Kasten, Heroes überall ungeschnitten – prüfen.
- test.848: Showcase nur Szenen (Hero/Fanart/Screenshot/Titelbild, Screenshots pixelscharf); Spotlight nur Boxen (Cover/Icon) mit Layouts Regal/Karte/Store und Box-Format nach System oder Bild; ES-DE-Ordnernamen (megadrive, snes-msu1, arcade, 3ds) werden gefunden; Screenshots/Titelbilder aus Cocoon und ES-DE – prüfen auf Duo (nur Cocoon) und Pocket 6 (Cocoon+ES-DE).
- test.850: Showcase Bibliothek fest – Bild eingerückt mit runden Ecken (nur Pause darauf), darunter Logo links/rechts (Logo-Seite) und Infos daneben (Infos/Spielzeit/Hinweis an/aus); Layouts nur noch Bibliothek/Gerahmt/Geteilt; Geteilt mit Logo mittig rechts; Spotlight nur Karte – prüfen.
- test.851: Panel ausgedünnt – Showcase: Layout, Logo-Seite, Infos; Spotlight: Box-Format, Infos, Leiste, Animation an/aus. Bild automatisch (Showcase Hero→Fanart→Screenshot→Titelbild, Spotlight Cover→Icon), Logo→Marquee→Name, Hintergrund Design – prüfen.
- test.852: Showcase nur Bibliothek (Layout-Feld weg), kein Pausezeichen auf dem Bild, „Pausiert“ statt „Angehalten“; Infozeile = Systemname ausgeschrieben je Region (Mega Drive/Genesis, NES/Famicom, SNES/Super Famicom, Mega-CD/Sega CD, PC Engine/TurboGrafx …) statt Emulator – prüfen.
- test.853: Neue Ansicht Rune (Modul/Disc/Karte/UMD gezeichnet, Label Cover→Icon, physicalmedia-Foto falls da; altes Medium raus, neues rein + Vibration; Gehäusefarbe System/Akzent). Umbenannt: Showcase→Saga, Spotlight→Edda; Switcher Coverflow→Sleipnir, Liste→Urd. Select: Saga→Edda→Rune – prüfen.
- test.854: Switcher-Ansichten Draupnir (Karussell), Sleipnir, Valhalla (Raster), Urd – prüfen.
- test.855: Rune mit System-Konturen (NES/Famicom, SNES EU/JP/US, Mega Drive/JP, Master System, Game Gear, N64, GB, GBA, DS, HuCard, Disc, UMD), Systemfarbe, Lichtkante, Rillen, Cover im Etikettfenster; Pixel/Punktmatrix gerastert; tiefer im Schacht, Infos 3 Zeilen – prüfen.
- test.856: Rune neu angeordnet (Logo+Infos oben, altes Medium schräg links mit Pausiert, neues rechts im Schacht unten; Animation altes→links, neues rein) und Konturen nach XMB-Vorlage (Seitenverhältnisse, keine erfundenen Rillen) – prüfen.
- test.857: Rune ohne Schacht/Konsole: neues Spiel groß auf Standfläche (Schatten + Akzentlinie), altes klein/blass/unscharf links; Etiketten oben ausgerichtet; Medien vorgezeichnet (flüssig); Discs drehen sich an – prüfen.
- test.858: Rune-Etiketten je System nach echten Maßen (CC0) und Fotos: NES/Famicom/SNES PAL·JP·US/MD/MD-JP/SMS/GG/N64/GB/GBC/GBA/DS/3DS/HuCard; Discs PS1/PS2/Saturn/Mega-CD/Dreamcast/GC/Wii/Wii U/UMD mit neutralen Overlays, Disc-Scan (physicalmedia) zuerst; Icon ganz, Cover oben bündig, Logo/Name, Region – prüfen.
- test.859: Rune Creator (Einstellungen → Rune Creator): eigene Vorlagen je System mit eigener Grundform (Bildfeld automatisch), Bildern, Texten, Flächen, Platzhaltern Spielbild/Logo/Region; in Rune „Vorlagen: Eigene/Hugminn“ – prüfen. SVG noch nicht.
- (test.860 abgebrochen, nicht veröffentlicht) Rune Creator: Fenster auch am Rand erkannt (NES-Aussparung); Bild mit Fenster in die Grundform → Etikett füllt Grundform-Fenster, Spielbild in dessen Fenster (Michel: NES-Modul + schwarzes NES-Etikett + Cocoon-Icon); Spielbild wandert beim Verschieben/Skalieren mit – prüfen.
- test.861: Rune endgültig: altes Spiel links 40 % (blass, Logo, Pausiert), neues rechts 60 % (Logo), Bild auf Linie mit Spiegelung wie App-Liste; Cocoon-Icon, bei ES-DE Medienfoto (Modul/Disc, dreht an) sonst Icon/Cover; Schalter System/Spielzeit/Medienfotos/Animation; Rune auf einem Bildschirm (16:9/4:3) mit Leiste B/A/Home. Creator, Vorlagen, gezeichnete Medien entfernt – prüfen.
- test.862: Duo/Thor: Helligkeit unten nach dem Aufwachen wieder auf den letzten Wert (Firmware setzte 100 %); Wert beim Ausschalten vom Panel gemerkt (auch Retroid-Regler) – prüfen.
- test.863: Duo: Helligkeit unten nach Aufwachen alle 20 ms für 3 s gehalten (kürzerer Blitz); Feedback zeigt Android-Helligkeit je Bildschirm (Ursache suchen) – prüfen.
- test.864 ✓ (Michel 18.12.: kein Aufblitzen mehr): Duo: Androids eigene Helligkeit für den unteren Bildschirm (Display 2, stand auf 1.0) per Root (app_process DisplayBright) auf Hugminns Wert gesetzt → kein Aufblitzen beim Aufwachen; Log „Android-Wert für Bildschirm 2“ – prüfen.
- test.865: Rune: altes Spiel 70 % der Größe, System und Spielzeit beim alten in eigenen Zeilen (System passt sich an), „Pausiert“ direkt unter der Linie; Duo-Aufwach-Zähler im Log – prüfen.
- test.866: Spielwechsel RetroArch: Core aus Cocoons neuem Startlog-Format („Player: fceumm (RA64) (…)“) gelesen, sonst aus RetroArchs Verlauf – neues Spiel startet wieder nach dem Beenden; Aufpasser übernimmt wieder – prüfen.
- test.867: RetroArch-Wechsel: Fensterabfrage gemerkt (kein 5-s-Hänger mehr, Log „fenster: … antwortete erst nach“), Beenden ohne Restwartezeit, neues Spiel wird nicht mehr durch Fokus auf den Begleiter pausiert, Start aus dem Switcher auf den Bildschirm des alten Spiels – prüfen.
