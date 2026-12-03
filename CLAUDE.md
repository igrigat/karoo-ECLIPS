# Karoo-Extension: Canyon ECLIPS Akku

ECLIPS = Endless Charge & Lighting Integrated Power System (kein Tippfehler für „Eclipse“).
Im Code durchgängig `Eclips…` / `eclips` verwenden.

Ziel: Hammerhead-Karoo-3-Extension (karoo-ext SDK, Kotlin), die den Akkustand
der Canyon-ECLIPS-Beleuchtung per BLE liest und als Datenfelder anzeigt.

## Gerät (per nRF Connect ermittelt)

- Advertised Name: `Canyon Power Supply`
- Akku: Lupine Li-Ion 7,2 V / 3,5 Ah / 25 Wh (2S), Art.-Nr. 835
- Firmware: Nordic nRF / Zephyr (FW 0.1.2), zusätzlich SMP/MCUmgr-Service (DFU) – NICHT anfassen
- Kein Standard Battery Service (0x180F)

### GATT
| Rolle | UUID |
|---|---|
| Nordic UART Service | `6E400001-B5A3-F393-E0A9-E50E24DCCA9E` |
| RX (Write, App → Gerät) | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` – Befehle, z. B. `0x0E` |
| TX (Notify, Gerät → App) | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` |

### Verhalten
- **Die Lampe sendet nur auf Anfrage.** Ermittelt aus der Canyon-App (Android 8.6.0, `com.canyon.connected`,
  dekompiliert in `/Volumes/Data/Canyon-APK/src`, Klassen `ut4`/`hv4`/`iv4`/`wt4`): Die App aktiviert
  Notifications auf TX, fordert MTU 498 an und schreibt dann **alle 5000 ms das Byte `0x0E`
  (GET_DEVICE_INFO) auf RX**. Darauf antwortet die Lampe mit dem Statusblock (UTF-8).
  Weitere Ein-Byte-Befehle: Frontlicht an `0x03` / aus `0x04`, Rücklicht an `0x05` / aus `0x06`.
  (Frühere Annahme „sendet unaufgefordert“ stammte aus nRF Connect, während die Canyon-App parallel pollte.)
- Abo geht bei jedem Reconnect verloren → CCCD bei jeder Verbindung neu setzen.
- Ein Block ≈ 200 Byte ASCII in EINER Notification (iPhone mit großer MTU).
  Auf Android unbedingt `requestMtu(247)` vor dem Abo; Parser trotzdem
  fragmenttolerant bauen (Puffer, Block beginnt mit `UID:`, endet nach Zeile `VAC2:`).
- **Bonding ist Pflicht** (Test am Karoo, 02.12.2026): Die Lampe fordert direkt nach dem
  Verbinden Kopplung an (Android: `sspRequest pairingVariant 2`, danach `pinRequestCallback`).
  Ohne Code bleibt das CCCD-Abo hängen, nach ~6 s Abbruch (reason 8, Bond-Status 9) →
  Sensor steht dauerhaft auf „Suchen“. Karoo zeigt keinen Android-Kopplungsdialog.
  Lösung im Code: `EclipsBle` fängt `ACTION_PAIRING_REQUEST` ab und sendet `setPin(code)`;
  Code wird in der Settings-Activity eingetragen.
- Kopplungscode: in der Canyon-App per QR-Code-Scan. QR vom Canyon-Service (03.12.2026)
  enthält nur JSON `{"mac":"<MAC>","sn":"<Seriennummer>"}` – MAC passt zur
  Lampe, keine PIN. Laut ECLIPS-Anleitung ist der Kopplungscode = **letzte 6 Ziffern der
  Seriennummer** (führende Nullen gehören dazu). Konkrete Werte NICHT ins Repo (öffentlich!) –
  sie stehen lokal in `GERAET.local.md` (per .gitignore ausgeschlossen).
- Lampe startet mit Variante 2 (PASSKEY_CONFIRMATION). Die beantwortet `EclipsBle`
  bisher nicht (nur PIN/PASSKEY) – Bestätigung bräuchte `setPairingConfirmation`,
  das normalen Apps (ohne BLUETOOTH_PRIVILEGED) verwehrt ist.

### Beispielblock (Licht an)
```
UID: cps_02
Chg: 0, 0
iBat: -797 mA
VBat: 7537 mV
SOC: 66%
USB: 0
FL: 1
RL: 1
BL: 1
Speed: 0 km/h
FW: 0.1.2
Power State: 0
Count: 1046
TPS_COMM_Fail: 0
EEPROM_Ver: 0006
Paired_Conn: 1
VAC1: 0
VAC2: 3086
```

### Garagentest 03.12.2026 10:25–10:32 (Interpretation, teils noch zu bestätigen)
- Lichtmodi am Strom erkennbar (ohne Dynamo): Tagfahrlicht ≈ −350 mA, Abblendlicht ≈ −820 mA,
  Fernlicht ≈ −1300 mA, aus ≈ −5 mA. Moduswechsel selbst erzeugen KEIN Ereignis.
- `Event received: <n>` (vermutet): 137/135 = Licht an, 130 = Dynamo liefert, 134 = Dynamo aus,
  141 = Gerät an USB-Ausgang angesteckt, 142 = abgezogen, 129/138/133 = Ladekabel an/aus (Burst).
- `USB: 1` = irgendetwas am USB-Anschluss (sowohl Ladegerät als auch zu ladendes Gerät).
  Ladegerät: iBat positiv (+340/+800 mA), `Chg: 3, 2`, `Power State: 2`, `VAC1` ≈ 8500–9000.
  Verbraucher am USB: iBat ≈ 150–180 mA negativer als ohne.
- `VAC1` = vermutlich Eingangsspannung (mV); klingt nach Abziehen des Kabels langsam ab.
- `Chg: 3, x` tritt auch bei laufendem Dynamo auf; `Paired_Conn` = Anzahl gekoppelter Geräte (jetzt 2).
- Kachel-Farbe: Karoo meldet dem System fest Nachtmodus (`cmd uimode night` → yes, gesperrt),
  helles/dunkles Karoo-Design ist nur app-intern. Theme-Attribute liefern dunkle Schrift → in der
  Kachel fest `@color/lamp_text` = Weiß (passt zum dunklen Design; helles Design ungeklärt).
  Titel der kombinierten Kachel: „ECLIPS“ (zweispaltig ist mehr zu lang).
- USB-Symbol in der Kachel (rechts neben der Laufzeit): sichtbar bei `USB: 1`, egal ob Verbraucher
  oder Ladegerät – ob die Lampe dabei geladen oder entladen wird, zeigt der Pfeil (Wunsch des Nutzers).
- Kachelgröße: Auto-Size (autoSizeTextType) greift in der Karoo-Darstellung NICHT. ViewConfig zweispaltig:
  view=(238, 142) px, textSize=46 (sp), density 1,875. Größen daher fest aus `config.textSize`:
  Anordnung: Symbole (Pfeil/USB) links, Werte rechtsbündig am Rand wie Karoo-Felder.
  Akku-% 0,44×, Laufzeit 0,27× (+4dp Abstand unten), Symbole 0,75× der %-Schrift (per setViewLayoutWidth/Height, API 31+).
  Prüfen am Schreibtisch: `adb exec-out screencap -p > shot.png` (für echte Werte kurz die
  Vorschau-Daten erzwingen, danach zurücknehmen).
- Restlaufzeit-Logik (EclipsDevice): Wechsel „–“ ↔ Wert sofort melden, sonst max. 1×/min.
  Mittelung (60 s) startet neu, sobald eine Entladung beginnt (vorher ≥ −50 mA, jetzt < −50 mA),
  sonst ziehen Ruhe-/Dynamo-/Ladewerte den ersten Wert hoch (Test 11:03: 15:41 h statt ~2,6 h).
- Parser-Eigenheit: Block gilt bei `VAC2:` als fertig, daher fehlt der VAC2-Wert (unkritisch).

### Feldbedeutung (soweit bekannt)
- `SOC` – Ladezustand in % (vom Gerät berechnet, stabil unter Last) → Hauptwert
- `iBat` – Akkustrom mA, negativ = Entladung (Licht aus ≈ −11 mA, an ≈ −800 mA)
- `VBat` – Akkuspannung mV
- `FL` / `RL` – Front-/Rücklicht an (1) / aus (0)
- `USB`, `Chg` – Ladekabel / Ladestatus
- `Count` – vermutlich Verbindungszähler; `BL`, `VAC1`, `VAC2` – unklar, ignorieren

## Extension-Design

Datenfelder:
1. **Lampen-Akku %** – `SOC`
2. **Licht-Restlaufzeit** – `Kapazität_Ah × SOC / |iBat|`, iBat gleitend über ~60 s mitteln;
   bei |iBat| < 50 mA „–“ anzeigen. Kapazität in Einstellungen (Default 3,5 Ah).

Ablauf:
1. Lampe ist ein Karoo-Sensor (`scansDevices="true"`): Koppeln über Karoo → Sensoren →
   Hinzufügen; Scan per Name. Karoo speichert die Geräte-UID `eclips-<MAC>` und ruft
   `connectDevice` auf – keine eigene MAC-Auswahl nötig. Settings-Activity nur für
   Berechtigungen + Kapazität.
2. Verbinden → `requestMtu(247)` → Service Discovery → CCCD auf TX aktivieren.
3. Blöcke puffern, Zeilen `Key: Value` parsen, Werte als Stream an die DataTypes geben.
4. Auto-Reconnect mit Backoff; keine Daten > 15 s → Feld zeigt „–“ / Searching.
5. Hinweis: Lampe erlaubt evtl. nur eine Central-Verbindung – Canyon-App muss getrennt sein.

## Hinweise für die Umsetzung
- Vorlage: offizielles Repo `hammerheadnav/karoo-ext` (Sample-App, `KarooExtension`-Service,
  `extension_info.xml`, DataTypeImpl/Streams). API dort nachlesen, nicht raten.
- Abhängigkeit kommt aus GitHub Packages (GitHub-Token nötig).
- BLE-Permissions je nach Android-Version des Karoo (BLUETOOTH_SCAN/CONNECT bzw. Location).
- Installation: Karoo per USB, `adb install`; Logs via `adb logcat`.
- Zum Testen ohne Rad: kleiner Fake-Peripheral (z. B. nRF Connect „Advertiser/Server“)
  oder Unit-Tests für den Parser mit obigem Beispielblock.

## Projektstand / Umsetzung

Repo: https://github.com/igrigat/karoo-ECLIPS (dieser Ordner ist der Checkout).
Paket `io.github.igrigat.karooeclips`, Extension-ID `eclips`, karoo-ext 1.1.10, AGP 8.6.1, Kotlin 2.0.

| Datei | Inhalt |
|---|---|
| `core/StatusParser.kt` | fragmenttoleranter Blockparser (Block fertig bei `VAC2:` oder nächstem `UID:`) |
| `core/EclipsStatus.kt` | geparste Werte (SOC, iBat, VBat, FL, RL, USB, FW) |
| `core/RuntimeEstimator.kt` | iBat-Mittel über 60 s → Restlaufzeit in ms, null bei > −50 mA |
| `ble/EclipsBle.kt` | Scan nach Name, GATT-Session: connect → MTU 247 → discover → CCCD |
| `extension/EclipsDevice.kt` | Karoo-Device: Reconnect (2→30 s Backoff), Watchdog 15 s „–“, 30 s Neuverbindung |
| `extension/DataTypes.kt` | `lamp-soc` (BATTERY_PERCENT), `lamp-runtime` (TIME_TO_DESTINATION, ms auf Minuten gerundet, 1×/min), `lamp-combined` (grafisch: % + h:mm) |
| `extension/LampState.kt` | prozessweiter StateFlow, aus dem die kombinierte Kachel liest |
| `extension/EclipsExtension.kt` | Service, startScan/connectDevice, RequestBluetooth |
| `MainActivity.kt` | Berechtigungen anfragen, Kapazität (Ah) und Kopplungscode speichern |

Am Gerät zu prüfen:
- Zeigt Karoo bei leerem `values`-DataPoint „–“?
- Formatiert ELAPSED_TIME die ms-Werte als h:mm?
- Wird `setPin` akzeptiert, obwohl zuerst Variante 2 (Passkey-Bestätigung) kommt?
- Karoo 3 = Android 12 (API 32); Scan/Discovery/MTU 247 funktionieren (MAC der eigenen Lampe: `GERAET.local.md`).
- Kopplung mit dem Code funktioniert (03.12.2026: Bond-Status 12, CCCD-Abo aktiv). Danach kamen aber
  30 s lang keine geparsten Blöcke → Watchdog-Reconnect. Diagnose: `EclipsDevice` loggt die ersten
  10 Rohdaten-Pakete pro Verbindung („Rohdaten … B“).
- Test 03.12.2026 09:16: mehrfach verbunden + gebondet + „Notifications aktiv“, aber **0 Rohdaten-Pakete**
  → Lampe sendet an den Karoo nichts. Hypothesen: (a) TX nur Indicate statt Notify, (b) Lampe braucht
  einen Befehl/Handshake auf RX (vermutlich sendet ihn die Canyon-App), (c) Handy/Canyon-App war
  parallel verbunden. → Ursache war (b), siehe „Verhalten“. `EclipsBle` pollt jetzt alle 5 s mit `0x0E`
  Garagentest 03.12.2026 09:32 erfolgreich: Block alle 5 s, SOC 59→58 %, Restlaufzeit plausibel.
  Rad dreht → Nabendynamo lädt mit, daher echte `iBat: 0 mA`-Werte bei Licht an (nicht herausfiltern!).
  Beim Moduswechsel sendet die Lampe zusätzlich `Event received: <n>` (19 B) – wird ignoriert.
- Build 09:36: Restlaufzeit ohne Sekunden + nur 1×/min, neue kombinierte Kachel mit Pfeil
  (grün ▲ iBat-Mittel 15 s > +50 mA = lädt, rot ▼ < −50 mA = entlädt, grauer Punkt dazwischen). Garagentest steht aus;
  für die neue Kachel muss der Sensor evtl. entfernt und neu hinzugefügt werden (Karoo speichert die
  Datentypen beim Koppeln).
- Zu (b): Beim ursprünglichen nRF-Connect-Test war das iPhone mit der Lampe gekoppelt, die Canyon-App
  kann also schon einen Startbefehl geschickt haben (iOS teilt sich die BLE-Verbindung zwischen Apps).
  Die Annahme „kein Befehl nötig“ ist damit unbelegt.
- **Testablauf:** Rad steht in der Garage, Entwicklung im Büro → am Karoo nie mit Kabel testen.
  Installieren per USB, Test in der Garage, danach anstecken und `adb logcat -d` aus dem Puffer
  lesen (Puffer vorher mit `adb logcat -G 16M` vergrößern, gilt bis zum Neustart).
- Achtung: „App is scanning too frequently“ – Android blockt > 5 Scan-Starts / 30 s still.

## Build-Umgebung (Mac mini)

Alles unter `/Volumes/Data/Android` (Systemplatte ist klein):
`jdk17` (Temurin), `sdk` (cmdline-tools, platform-tools, android-34, build-tools 34),
`gradle` (GRADLE_USER_HOME, enthält `gradle.properties` mit `gpr.user`/`gpr.key`).

```sh
source /Volumes/Data/Android/env.sh
./gradlew testDebugUnitTest      # Parser-/Laufzeit-Tests
./gradlew assembleDebug          # APK: app/build/outputs/apk/debug/
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb logcat -s EclipsBle EclipsDevice EclipsExtension
```
