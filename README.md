# ECLIPS Gauge

Battery and runtime gauge for the Canyon ECLIPS lighting system on Hammerhead Karoo
(Bluetooth name "Canyon Power Supply").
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
| **Light bulb** | yellow = lights on, grey = lights off, hidden = unknown | with every lamp report and right after switching |

The remaining runtime shows "–" while the battery is not discharging: lights off, the dynamo covers the
consumption, or the lamp is charging. It therefore tells you how long the light lasts without help from the
dynamo (standing still, riding slowly). Whenever discharging starts or stops (lights on/off, charger plugged in or unplugged, dynamo
starts or stops covering the consumption), the averaging restarts, so "–" or a fresh value appears
within seconds. During the first minute of discharging the value follows every lamp report, because
the lamp draws less current while it powers up.

Without a connection to the lamp (no data for more than 15 s) the field shows "–".

The lamp does not report whether its lights are actually on, so the light bulb is derived from the
battery current. While the hub dynamo is charging, the current says nothing about the lights; the field
then keeps the last known state.

## Switching the lights

**Tap the "ECLIPS" field** to switch front and rear light on or off together. A short message confirms
the result, or reports that the lamp is not connected.

Switching off from the Karoo locks the light outputs, the same state the lamp uses when it goes to sleep:
the handlebar button cannot switch them on again, but turning the front wheel wakes the lamp as usual
(daytime running light). Switching on from the Karoo also starts in daytime running mode; use the
handlebar button for low or high beam.

If you have SRAM AXS shifters with bonus buttons or Blips, the Bonus Actions **"ECLIPS light on/off"**,
**"ECLIPS light on"** and **"ECLIPS light off"** can be assigned to them in the Karoo controller settings.

## Installation

**Via the Hammerhead Companion app:** open the APK link
`https://github.com/igrigat/karoo-ECLIPS/releases/latest/download/karoo-eclips.apk`
on your phone and share it with the Hammerhead Companion app.

**Via USB:** `adb install karoo-eclips.apk` (APK from the
[latest release](https://github.com/igrigat/karoo-ECLIPS/releases/latest)).

## Setup

The settings screen is in English, or German if the Karoo is set to German.

1. On the Karoo, open the app **"ECLIPS Gauge"** and grant the
   Bluetooth permission.
2. Enter the lamp's **pairing code**: according to the ECLIPS manual, the last 6 digits of the serial
   number (including leading zeros). The lamp can only be read once paired.
   The Canyon app can stay connected to the lamp at the same time.
3. Optionally adjust the **battery capacity** (default 3.5 Ah = the ECLIPS battery), then tap **Save**.
4. Karoo → Sensors → Add sensor → **"Canyon Power Supply"**.
5. Add the data field **"ECLIPS"** (category "ECLIPS Gauge") to a page.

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

## Feedback & Contributing

Bug reports, ideas and pull requests are welcome in the
[issues](https://github.com/igrigat/karoo-ECLIPS/issues).

Feedback from other ECLIPS owners is especially helpful, because the lamp's protocol is not documented:
Does the field work with your lamp and firmware? Do the runtime and the light status match what you see
on the bike? If something looks wrong, describe what the lamp was doing at the time (lights on/off,
riding, charging) and, if possible, attach a log (`adb logcat -s EclipsBle EclipsDevice EclipsExtension`).

## Support

If ECLIPS Gauge lights up your rides, a coffee (or an energy gel) is much appreciated!

[![Buy me a coffee](https://img.shields.io/badge/Buy%20me%20a-Coffee-1f6feb?style=for-the-badge&logo=buymeacoffee&logoColor=white&labelColor=555555)](https://buymeacoffee.com/igrigat)
[![PayPal](https://img.shields.io/badge/PayPal-Me-1f6feb?style=for-the-badge&logo=paypal&logoColor=white&labelColor=555555)](https://paypal.me/Grigat)
[![GitHub stars](https://img.shields.io/github/stars/igrigat/karoo-ECLIPS?style=for-the-badge&logo=github&label=Stars&color=1f6feb&labelColor=555555)](https://github.com/igrigat/karoo-ECLIPS/stargazers)

Using ECLIPS Gauge regularly? A ⭐ on GitHub costs nothing and helps other ECLIPS riders find it.

## License

Copyright 2026 igrigat

Licensed under the [Apache License, Version 2.0](LICENSE).

Canyon, ECLIPS, Hammerhead, Karoo and SRAM are trademarks of their respective owners. They are used
here only to describe compatibility. This project is not affiliated with, endorsed by or supported by
these companies.
