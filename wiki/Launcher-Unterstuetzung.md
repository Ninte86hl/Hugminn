# Launcher-Unterstützung

Hugminn ist kein Launcher. Es arbeitet mit dem Launcher zusammen, den du schon benutzt. Wie gut das klappt, hängt davon ab, ob Hugminn erfährt, welches Spiel dein Launcher gerade startet.

## Worum es geht
RetroArch kann immer nur ein Spiel geladen haben. Startest du im Launcher ein neues Spiel, während in RetroArch noch eins läuft, würde RetroArch einfach das alte weiterzeigen. Hugminn passt hier auf:

- **Mit voller Unterstützung** erkennt Hugminn den neuen Start sofort und fragt: **Spiel wechseln** (A) oder **zum Spiel zurück** (B). Mit A beendet Hugminn das alte Spiel sauber und startet das neue mit dem richtigen Core.
- **Mit Grundunterstützung** kennt Hugminn das neue Spiel nicht. Es zeigt dann den Hinweis **„RetroArch hat noch ein Spiel offen“**: weiterspielen oder das alte Spiel beenden und das neue im Launcher noch einmal starten.

In beiden Fällen landen deine RetroArch-Spiele im [Game Switcher](Game-Switcher-DE) und lassen sich dort wieder starten.

## Stand der Launcher

| Launcher | Stand | Hinweis |
| --- | --- | --- |
| Cocoon | ✅ Unterstützt | Funktioniert ohne Einrichtung |
| ES-DE | ✅ Unterstützt | Braucht das ES-DE-Skript, siehe unten |
| Pegasus | 🟡 Grundunterstützung | Noch nicht getestet |
| Daijishō (Legacy) | 🟡 Grundunterstützung | Noch nicht getestet |
| iiSU | 🟡 Grundunterstützung | Noch nicht getestet |
| Argosy | 🟡 Grundunterstützung | Bringt einen eigenen Emulator mit, noch nicht getestet |
| Console Launcher | 🟡 Grundunterstützung | Noch nicht getestet |
| NeoStation | 🟡 Grundunterstützung | Noch nicht getestet |
| Cannoli | 🟡 Grundunterstützung | Schreibt kein Startprotokoll, noch nicht getestet |
| Wave Launcher | 🟡 Grundunterstützung | Noch nicht getestet |
| ZNeko Launcher | 🟡 Grundunterstützung | Noch nicht getestet |
| RetroHrai | 🟡 Grundunterstützung | Noch nicht getestet |
| SLOT. | 🟡 Grundunterstützung | Startet die meisten Spiele selbst, noch nicht getestet |

**Quiver** startet PC-Ports und kein RetroArch, deshalb betrifft es diese Seite nicht.

**✅ Unterstützt:** sofortige Wechselfrage mit beiden Spielen. **🟡 Grundunterstützung:** Hinweis „RetroArch hat noch ein Spiel offen“ – gilt für jeden Launcher, auch wenn er hier nicht steht. „Noch nicht getestet“ heißt: so sollte es laufen, ausprobiert hat es noch niemand.

## ES-DE einrichten
ES-DE schreibt sein eigenes Protokoll erst einige Sekunden nach dem Start. Für die Wechselfrage ist das zu spät. Deshalb legt Hugminn ein kleines Skript in den ES-DE-Ordner, das ES-DE bei jedem Spielstart ausführt und das Spiel sofort an Hugminn meldet.

1. In Hugminn unter **Einstellungen → System → Launcher** bei **ES-DE-Skript** auf **Einrichten** drücken – oder gleich im Einrichtungsassistenten, wenn du dort ES-DE wählst. Hugminn legt die Datei `scripts/game-start/hugminn_game_start.sh` in deinen ES-DE-Ordner. Es ändert dabei keine bestehende Datei.
2. In ES-DE **START → Other Settings → Custom Event Scripts** einschalten.
3. Das Menü ganz verlassen, damit ES-DE die Einstellung speichert.

Ohne diese Einrichtung läuft ES-DE mit Grundunterstützung.

## Dein Launcher fehlt oder funktioniert nicht?
Starte zwei Spiele nacheinander und drück dann unter **Einstellungen → System → Launcher** auf **Launcher prüfen**. Hugminn zeigt, was es von deinem Launcher sieht, und öffnet mit **Melden** ein vorausgefülltes GitHub-Issue – ohne Spielnamen und ohne Logs. Du liest es und schickst es selbst ab.
