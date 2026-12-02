# karoo-ECLIPS

Hammerhead-Karoo-Extension, die den Akkustand der Canyon-ECLIPS-Beleuchtung
(„Canyon Power Supply“, Nordic UART Service) per BLE liest.
ECLIPS steht für *Endless Charge & Lighting Integrated Power System*.

Datenfelder:
- **Lampen-Akku** – Ladezustand in %
- **Licht-Restlaufzeit** – Schätzung aus Kapazität × SOC / mittlerem Strom (60 s)

## Nutzung
1. APK installieren (`adb install app-debug.apk`), App „ECLIPS Lampen-Akku“ öffnen, Bluetooth-Berechtigung erteilen.
2. Canyon-App am Handy trennen.
3. Karoo → Sensoren → Sensor hinzufügen → „Canyon Power Supply“.
4. Datenfelder „Lampen-Akku“ / „Licht-Restlaufzeit“ (Kategorie Canyon ECLIPS) auf eine Seite legen.

## Bauen
Benötigt JDK 17, Android SDK 34 und einen GitHub-Token mit `read:packages`
(karoo-ext kommt aus GitHub Packages) als `gpr.user`/`gpr.key` in `~/.gradle/gradle.properties`.

```sh
./gradlew testDebugUnitTest assembleDebug
```
