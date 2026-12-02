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
| RX (Write, App → Gerät) | `6E400002-B5A3-F393-E0A9-E50E24DCCA9E` – wird NICHT benötigt |
| TX (Notify, Gerät → App) | `6E400003-B5A3-F393-E0A9-E50E24DCCA9E` |

### Verhalten
- Nach Aktivieren der Notifications (CCCD 0x2902 auf TX) sendet das Gerät
  **unaufgefordert alle ~5 s** einen Statusblock. Kein Befehl nötig.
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
- Kopplungscode: in der Canyon-App per QR-Code-Scan. Code liegt noch nicht vor
  (Ticket bei Canyon offen, Stand 02.12.2026). Format des QR-Inhalts noch unbekannt.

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
| `extension/DataTypes.kt` | `lamp-soc` (Format BATTERY_PERCENT), `lamp-runtime` (Format ELAPSED_TIME, Wert in ms) |
| `extension/EclipsExtension.kt` | Service, startScan/connectDevice, RequestBluetooth |
| `MainActivity.kt` | Berechtigungen anfragen, Kapazität (Ah) und Kopplungscode speichern |

Am Gerät zu prüfen:
- Zeigt Karoo bei leerem `values`-DataPoint „–“?
- Formatiert ELAPSED_TIME die ms-Werte als h:mm?
- Wird `setPin` akzeptiert, obwohl zuerst Variante 2 (Passkey-Bestätigung) kommt?
- Karoo 3 = Android 12 (API 32), Lampe MAC F2:95:80:87:A0:F0; Scan/Discovery/MTU 247 funktionieren.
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
