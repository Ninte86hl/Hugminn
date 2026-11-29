# Open tests per device

Tests that are still open. Tick them off (`[x]`) or delete them when done, and add new ones with the test build they came with.
Last updated: 2026-11-30, test.315.

## All devices (AYN and Retroid)

- [ ] **test.310, settings with tabs:** L1/R1 change tabs (Status, Tasten, Control Center, Game Switcher, Darstellung, Emulatoren, Externer Bildschirm, System); ◀ ▶ change a value both ways, A as before; help for the selected setting beside (16:9), below (4:3/square) or on the lower screen (Duo/Thor); emulator shortcuts: ◀ ▶ switch the emulator; all settings still reachable; touch works.
- [ ] **test.313, settings sorted:** tab Controller (extra buttons, glyphs, external controller); "Erweitert" on Tasten, Control Center, Game Switcher, Darstellung; Reaktionszeit; one row each for pause, status bar, glyph style + colour.
- [ ] **test.314/315, settings on two screens (Duo/Thor):** notes, explanation and button hints on the lower screen; Y without a popup; no launcher flash on tab changes (confirmed on the Duo, test.315).
- [ ] **test.286, Anbernic removed:** lighting (LED window), performance and fan profiles, closing apps in the switcher. All should work as before.
- [ ] **CC sliders:** all sliders snap to and show 5 % steps.
- [ ] **CC volume slider, Y:** popup with Ton / Vibration / Lautlos.
- [ ] **CC notifications page:** L1 from page 1. A opens, Y dismisses, X clears all.
- [ ] **CC switcher L1/R1:** from the game switcher, L1/R1 turn the Control Center page.
- [ ] **CC add picker:** tabs Anzeigen, Regler, Verbindung, Bildschirm, Leistung, Steuerung, Medien & Apps, Weitere.
- [ ] **New tiles:** Zuletzt gespielt, Akku-Spielzeit, Nachtlicht (root), Audio-Ausgang (A opens the output dialog), Uhr with date.
- [ ] **Status elements:** "stats" in 2×1 / 4×1 / 2×2 / 2×3, "statsgraph", "statsfps". Temperature and warnings in red.
- [ ] **Tile sizes:** perf/fan in 2×1, 2×2 and 3×2.
- [ ] **Dot-Matrix design:** dot circle (small gauges), capsule (battery), pill (wide 1-row tiles), red value and frame on warnings. Please send a screenshot.
- [ ] **Default layout per screen shape:** reset the layout and check 16:9 (wide), 4:3 and ≈1:1.
- [ ] **Fan curve:** 10 points, X = Hugminn's default curve, Y = test run (1.8 s per point), touch editing, labels not cut off.

## Retroid Pocket Duo

- [ ] **Home with Cocoon** as the launcher: top Cocoon, bottom its own home, focus ends on top. (Quickstep confirmed.)
- [ ] **Switcher badges:** ▲ Oben / ▼ Unten on the cards are correct.
- [ ] **Switcher previews:** an app on the bottom screen shows its own picture, not the top screen.
- [ ] **Brightness:** the global slider keeps the difference between top and bottom (offset); Y popup sets top and bottom on their own.

## AYN Thor

- [x] Lower screen backlight found (panel1-backlight), dims and switches off/on (test.282)
- [x] Brightness bottom: slider follows, Y popup, lower screen on/off tile (test.283)
- [ ] **test.285, volume bottom:** the global volume slider takes the lower screen along, Y sets top and bottom on their own, tiles "Lautstärke unten" and "Lautstärke oben + unten".
- [ ] **Lower screen off:** touch still reacts while the screen is off (no touch lock known on the Thor yet). Find a way if needed.
- [ ] **Home with two screens** as on the Duo (top launcher, bottom its home).

## Retroid Pocket 6 (and other single-screen Retroids)

- [ ] **Home:** single / double / long press as before (reference device for the Duo).

## External monitor (all devices except the Pocket Classic)

- [x] **test.299:** tile "Externer Bildschirm" appears when a monitor is plugged in and shows resolution · Hz.
- [x] **test.307:** only common sizes/rates, two steps; Automatic works. On Retroid Android's way is ignored even after re-plugging – Retroid's own values are needed (test.308 goes there directly). VRR: Android reports none for the monitor.
- [x] **Resolution and refresh rate on Retroid (Duo, test.305):** Hugminn writes Retroid's dp values and re-plugs the DP connector in software; 75 Hz and 144 Hz confirmed.
- [ ] **Resolution and refresh rate on AYN:** Android's display command (+ re-plug) – not tested yet.
- [ ] **"Neu verbinden"** after a change in Retroid's Connect TV.
- [ ] **Duo/Thor with a monitor:** the monitor is not taken for the lower screen (Home, brightness, badges still on the built-in lower screen).
- [ ] Retroid: Connect TV switches still in the menu.
