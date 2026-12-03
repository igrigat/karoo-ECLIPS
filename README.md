# karoo-ECLIPS

Hammerhead Karoo extension for the Canyon ECLIPS lighting system (Bluetooth name "Canyon Power Supply").
ECLIPS stands for *Endless Charge & Lighting Integrated Power System*.
Not an official Canyon or Hammerhead product.

## Data field "ECLIPS"

The extension polls the lamp about every 5 seconds and shows everything in one graphical data field:

| Display | Meaning | Update rate |
|---|---|---|
| **Battery %** | state of charge as reported by the lamp | together with the remaining runtime |
| **Remaining runtime** (h:mm) | estimated light duration at the current consumption: capacity × state of charge ÷ average discharge current over the last 60 s | at most once per minute; during the first minute of discharging and when switching between a value and "–" immediately |
| **Arrow** | green ▲ = battery is charging (hub dynamo or charger), red ▼ = battery is discharging, grey dot = balanced | average of the last ~15 s |
| **USB symbol** | something is plugged into the lamp's USB port (a charger or a device being charged) | with every lamp report (~every 5 s) |

The remaining runtime shows "–" while the battery is not discharging: lights off, the dynamo covers the
consumption, or the lamp is charging. It therefore tells you how long the light lasts without help from the
dynamo (standing still, riding slowly). Whenever discharging starts or stops (lights on/off, charger plugged in or unplugged, dynamo
starts or stops covering the consumption), the averaging restarts, so "–" or a fresh value appears
within seconds. During the first minute of discharging the value follows every lamp report, because
the lamp draws less current while it powers up.

Without a connection to the lamp (no data for more than 15 s) the field shows "–".

## Installation

**Via the Hammerhead Companion app:** open the APK link
`https://github.com/igrigat/karoo-ECLIPS/releases/latest/download/karoo-eclips.apk`
on your phone and share it with the Hammerhead Companion app.

**Via USB:** `adb install karoo-eclips.apk` (APK from the
[latest release](https://github.com/igrigat/karoo-ECLIPS/releases/latest)).

## Setup

The settings screen is in English, or German if the Karoo is set to German.

1. On the Karoo, open the app **"ECLIPS Lamp Battery"** ("ECLIPS Lampen-Akku" in German) and grant the
   Bluetooth permission.
2. Enter the lamp's **pairing code**: according to the ECLIPS manual, the last 6 digits of the serial
   number (including leading zeros). The lamp can only be read once paired.
   The Canyon app can stay connected to the lamp at the same time.
3. Optionally adjust the **battery capacity** (default 3.5 Ah = the ECLIPS battery), then tap **Save**.
4. Karoo → Sensors → Add sensor → **"Canyon Power Supply"**.
5. Add the data field **"ECLIPS"** (category "Canyon ECLIPS") to a page.

## Building

Requires JDK 17, Android SDK 34 and a GitHub token with `read:packages`, because karoo-ext is served from
GitHub Packages. Put the token as `gpr.user`/`gpr.key` into the `gradle.properties` in your Gradle user
home directory.

```sh
./gradlew testDebugUnitTest assembleRelease
```

The release APK is only signed if your own key is configured in the same `gradle.properties`:
`eclips.storeFile`, `eclips.storePassword`, `eclips.keyAlias`, `eclips.keyPassword`.
Without these entries the build produces an unsigned APK.

For a new version, increase `versionCode`/`versionName` in `app/build.gradle.kts` **and** in
`app/manifest.json`. The manifest describes the extension for Karoo app distribution.

## License

Copyright 2026 igrigat

Licensed under the [Apache License, Version 2.0](LICENSE).

Canyon, ECLIPS, Hammerhead, Karoo and SRAM are trademarks of their respective owners. They are used
here only to describe compatibility. This project is not affiliated with, endorsed by or supported by
these companies.
