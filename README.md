# Mining-Bot 2.0.0

Fabric-Mod für **Minecraft 26.3 (Java Edition)**.

Automatischer Strip-Mining-Bot für Diamanten. **Taste M:** Start/Stopp.

## ⬇️ Download

**[Alle Downloads (Mod + Meteor-Addon)](https://github.com/Joni231/minebot/releases/latest)**

Direkt die normale Mod:
**[minebot-2.0.0.jar herunterladen](https://github.com/Joni231/minebot/raw/main/download/minebot-2.0.0.jar)**

(Die Datei liegt im Ordner [`download/`](download/).)

## Meteor-Addon

Du nutzt **[Meteor Client](https://meteorclient.com)**? Dann nimm statt der normalen Mod die **Meteor-Addon-Version** (`minebot-meteor-….jar`, gleicher Download-Link oben unter „Releases“). Im Meteor-Menü findest du sie in der Kategorie **„Mining-Bot“** als Modul **`mining-bot`**. Einschalten öffnet das Menü (Start/Fortsetzen). Ausschalten = Bot stoppt.

Für das Addon brauchst du Meteor Client für 26.3 und die Fabric API im Mods-Ordner. Nicht zusammen mit der normalen Mod benutzen.

## Installieren

1. [Fabric Loader](https://fabricmc.net/use/installer/) für Minecraft 26.3 installieren.
2. [Fabric API](https://modrinth.com/mod/fabric-api) für 26.3 herunterladen.
3. `minebot-2.0.0.jar` und die Fabric-API-Datei in den Ordner `%appdata%\.minecraft\mods` legen.
4. Im Minecraft-Launcher das Fabric-Profil starten.

Benötigt Java 25.

Ausführliche Anleitung: [ANLEITUNG.txt](ANLEITUNG.txt)

## Selbst bauen

```
gradlew.bat build
```

Die fertige Mod liegt danach in `build/libs/`.

> Hinweis: Viele Server verbieten Bots und Client-Hilfen. Nutzung auf eigene Verantwortung.
