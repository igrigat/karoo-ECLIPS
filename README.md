# karoo-ECLIPS

Hammerhead-Karoo-Extension für die Canyon-ECLIPS-Beleuchtung („Canyon Power Supply“,
Nordic UART Service). ECLIPS steht für *Endless Charge & Lighting Integrated Power System*.

Die Extension fragt die Lampe alle 5 Sekunden per Bluetooth ab und zeigt alles in einer Kachel **„ECLIPS“**:
- **Lampen-Akku** in %
- **Restlaufzeit** (h:mm) beim aktuellen Verbrauch, gemittelt über 60 s; „–“, solange nicht entladen wird
- **Pfeil**: grün = Akku wird geladen (Nabendynamo oder Ladegerät), rot = Akku wird entladen
- **USB-Symbol**, sobald etwas am USB-Anschluss der Lampe hängt

## Nutzung
1. APK installieren (`adb install app-debug.apk`) und die App „ECLIPS Lampen-Akku“ öffnen.
2. Bluetooth-Berechtigung erteilen, den **Kopplungscode** der Lampe eintragen
   (laut ECLIPS-Anleitung die letzten 6 Ziffern der Seriennummer) und **Speichern** tippen.
3. Canyon-App am Handy trennen.
4. Karoo → Sensoren → Sensor hinzufügen → „Canyon Power Supply“.
5. Datenfeld „ECLIPS“ (Kategorie Canyon ECLIPS) auf eine Seite legen.

## Bauen
Benötigt JDK 17, Android SDK 34 und einen GitHub-Token mit `read:packages`
(karoo-ext kommt aus GitHub Packages) als `gpr.user`/`gpr.key` in `~/.gradle/gradle.properties`.

```sh
./gradlew testDebugUnitTest assembleDebug
```
