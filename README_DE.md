# Auto Obsidian Surround AirFast 2.0 – Fabric 1.21.11

Experimentelles, **clientseitiges** Mod-Projekt für Minecraft Java **1.21.11**, Fabric Loader **0.19.3**, Fabric API **0.141.6+1.21.11**, Java **21**.

## Funktion

- **G** schaltet die automatische Platzierung ein und aus.
- Vier Obsidianblöcke **seitlich auf Kopfhöhe** (`sideHeightOffset=1`) und ein Dachblock über dem Kopf (`y+2`). So werden **standardmäßig keine Blöcke auf Bodenhöhe** gesetzt und niemals einer unter die Füße. Wer auch die Fußhöhe schützen will, kann `sideHeightOffset=0` wählen (seitliche Blöcke, niemals unter den Füßen).
- **AirPlace zuerst**: versucht für jede freie Zielposition einmal einen direkten Klick in die Luft. Wenn der Server das nicht akzeptiert, versucht die Mod normale, erreichbare Stützflächen. **Das ist kein Anti-Cheat-Bypass**.
- Kein Anklicken des Bodenblocks als Stütze, solange `allowFloorSupport=false`.
- Automatische Obsidian-Hotbar-Auswahl, optional Rückkehr zum ursprünglichen Slot.
- Begrenzte Reichweite und Sichtlinienprüfung; Prüfung von Block- und Entity-Kollisionen.
- Priorisiert nahe Ziele, baut ggf. seitliche Stützen für das Dach.
- Verteilte Platzierungsversuche über Ticks; begrenzte Wiederholungen; Statusmeldungen.

## Wichtige technische Grenze

**Ein Client-Mod allein kann auf einem Server, der AirPlace verbietet, keine frei schwebenden Blöcke erzwingen.** Das erste AirPlace-Paket kann deshalb abgelehnt oder zurückgesetzt werden. Der Code versucht dann gültige Nachbarflächen. Wenn auch diese fehlen, wird die betreffende Position nicht platziert. Einen allgemeinen Anti-Cheat-Bypass gibt es hier nicht. Auf einem eigenen Server könnte ein ausdrücklich erlaubendes serverseitiges Plugin/Mod echte AirPlace-Platzierungen unterstützen.

Der Client kann die Platzierung zunächst *vorhersagen*, bevor der Server sie bestätigt. Darum sind die Statusprüfungen keine beweissichere Serverbestätigung. Beobachte echte Blockzustände nach einigen Ticks.

## Build auf GitHub (empfohlen)

1. [Neues GitHub-Repository erstellen](https://github.com/new), z. B. `auto-surround-airfast`.
2. Dieses ZIP **entpacken** und alle enthaltenen Dateien/Ordner in die Repository-Wurzel laden, auch den versteckten Ordner `.github`.
3. **Commit changes**.
4. Unter **Actions → Build Fabric mod → (grüner Lauf) → Artifacts → AutoSurround-AirFast-JAR** das Ergebnis herunterladen.
5. Das Artifact-ZIP entpacken und die **JAR** (nicht die ZIP) in `~/Library/Application Support/minecraft/mods` kopieren.
6. Fabric API für Minecraft 1.21.11 muss ebenfalls installiert sein.

Zum lokalen Build mit Gradle 9.x und Java 21: `gradle --no-daemon build`.

## Einstellungen

Nach dem ersten Start: `~/Library/Application Support/minecraft/config/auto-obsidian-surround.properties`

| Einstellung | Standard | Bedeutung |
| --- | --- | --- |
| `airPlaceFirst` | `true` | Ununterstützten AirPlace-Versuch pro Block zuerst probieren |
| `sideHeightOffset` | `1` | `1`: Seiten auf Kopfhöhe / nicht auf Boden; `0`: Seiten an Fußhöhe |
| `allowFloorSupport` | `false` | Beim Fallback keine nach oben zeigenden Boden-Oberseiten verwenden |
| `placeDelayTicks` | `0` | Keine zusätzliche Pause, außer Serverbeobachtung; ggf. auf 1–3 erhöhen |
| `rotationLeadTicks` | `1` | Einen Tick nach Blickrichtungsanpassung warten; `0` schneller aber weniger zuverlässig |
| `minConfirmTicks` | `2` | Mindestbeobachtung der Platzierung (Client-Prediction möglich) |
| `confirmTimeoutTicks` | `12` | Wartezeit bis fehlgeschlagene Platzierung erkannt wird |
| `airRejectLimit` | `3` | Ab dann AirPlace für aktuelle Position deaktivieren |
| `maxReach` | `4.4` | Zusätzliche clientseitige Reichweitenobergrenze |
| `roofEnabled` | `true` | Dachblock setzen |
| `buildRoofSupport` | `true` | Zusätzliche seitliche Stützen für das Dach |

Einstellungen werden beim Start geladen. Danach Minecraft neu starten.

## Entwicklungsstand

Die **Projektdateien** sind erstellt und als ZIP strukturell geprüft. Hier ist kein funktionierender Gradle/Minecraft-Abhängigkeits-Download verfügbar, daher konnte ich die neue Version **nicht kompilieren oder in Minecraft testen**. Die `.jar` muss über GitHub Actions gebaut werden. Bei einem roten X bitte die erste Fehlermeldung aus dem *Build*-Schritt schicken.
