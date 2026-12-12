# Launcher support

Hugminn is not a launcher. It works alongside the launcher you already use. How well that goes depends on whether Hugminn learns which game your launcher is starting.

## What this is about
RetroArch can only have one game loaded at a time. If you start a new game in your launcher while RetroArch still has one open, RetroArch would simply keep showing the old one. Hugminn watches for this:

- **With full support** Hugminn spots the new start at once and asks: **Change game** (A) or **Back to the game** (B). With A, Hugminn closes the old game cleanly and starts the new one with the right core.
- **With basic support** Hugminn doesn't know the new game. It shows **"RetroArch still has a game open"**: carry on, or close the old game and start the new one again in your launcher.

Either way, your RetroArch games show up in the [Game Switcher](Game-Switcher) and can be started again from there.

## Launcher status

| Launcher | Status | Note |
| --- | --- | --- |
| Cocoon | ✅ Supported | Works without setup |
| ES-DE | ✅ Supported | Needs the ES-DE script, see below |
| Pegasus | 🟡 Basic support | Not tested yet |
| Daijishō (Legacy) | 🟡 Basic support | Not tested yet |
| iiSU | 🟡 Basic support | Not tested yet |
| Argosy | 🟡 Basic support | Comes with its own emulator, not tested yet |
| Console Launcher | 🟡 Basic support | Not tested yet |
| NeoStation | 🟡 Basic support | Not tested yet |
| Cannoli | 🟡 Basic support | Writes no launch log, not tested yet |
| Wave Launcher | 🟡 Basic support | Not tested yet |
| ZNeko Launcher | 🟡 Basic support | Not tested yet |
| RetroHrai | 🟡 Basic support | Not tested yet |
| SLOT. | 🟡 Basic support | Plays most games itself, not tested yet |

**Quiver** starts PC ports, not RetroArch, so this page doesn't apply to it.

**✅ Supported:** instant change question with both games. **🟡 Basic support:** the "RetroArch still has a game open" notice – this applies to every launcher, even one not listed here. "Not tested yet" means: this is how it should work, but nobody has tried it yet.

## Setting up ES-DE
ES-DE writes its own log only a few seconds after a start – too late for the change question. So Hugminn puts a small script into the ES-DE folder that ES-DE runs on every game start and that tells Hugminn the game right away.

1. In Hugminn, go to **Settings → System → Launcher** and press **Set up now** next to **ES-DE script** – or do it right in the setup wizard when you pick ES-DE there. Hugminn puts the file `scripts/game-start/hugminn_game_start.sh` into your ES-DE folder. It doesn't change any existing file.
2. In ES-DE, switch on **START → Other Settings → Custom Event Scripts**.
3. Leave the menu completely so ES-DE saves the setting.

Without this setup, ES-DE runs with basic support.

## Your launcher is missing or doesn't work?
Start two games one after the other, then press **Check the launcher** under **Settings → System → Launcher**. Hugminn shows what it sees of your launcher and, with **Report**, opens a pre-filled GitHub issue – no game names, no logs. You read it and send it yourself.
