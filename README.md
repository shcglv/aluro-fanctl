# Aluro Fan

**English** | [Русский](README.ru.md)

[![License: MIT](https://img.shields.io/badge/License-MIT-2ea44f)](LICENSE)
[![Android 10+ · FYT UIS7862/7870](https://img.shields.io/badge/Android-10%2B%20%C2%B7%20FYT%20UIS7862%2F7870-3ddc84)](#compatibility)
[![No Internet permission](https://img.shields.io/badge/No%20Internet%20Permission-yes-2ea44f)](#permissions-and-privacy)
[![Vibe-coded with AI](https://img.shields.io/badge/Vibe--Coded%20with%20AI-yes-8957e5)](#vibe-coded-with-ai)
[![Tests](https://img.shields.io/badge/Tests-5%20suites%20%C2%B7%202%2C599%20checks-brightgreen)](#tests)

**Quiet fan control for FYT Android head units.** Aluro Fan reads the SoC
temperature from the kernel, decides when the cooling fan should run, and talks
to the stock FYT service over Binder — so the cabin stays quiet in winter and
the tablet stays cool in summer, without you touching a slider.

- **Package:** `com.aluro.fanctl`
- **Version:** 1.0.0 (versionCode 1)
- **Platform:** Android 10+ (`minSdk 29`, `targetSdk 29`), FYT UIS7862 / UIS7870 family
- **License:** MIT (application), Inter font under SIL OFL 1.1
- **Network access:** none. The app does not request `INTERNET`.

---

## Why it exists

Many FYT head units have a small fan behind the screen, but the stock firmware
either runs it permanently (noise, dust, wear) or leaves it to a hardware
switch. Aluro Fan makes that fan *temperature-driven*:

- **Winter / quiet driving** — the fan stays off until the SoC really warms up.
- **Summer / traffic jams** — the fan starts earlier and keeps running through
  short temperature dips instead of chattering on and off.
- **Overheating outranks automatic control and a manual "off"** — at the
  emergency threshold the fan is forced on, even during a manual "off". Only an
  explicit **Stop** is a full user override: it clears the overheat alarm, stops
  the control loop and turns the fan off when "Turn off when the service stops"
  is enabled (the default). Ignition-off and shutdown handling also end
  automatic control and clear the latch.

Everything is decided on the device. No account, no cloud, no telemetry, no
ads, no analytics, no web view.

## Features

- **Four presets, one tap each**
  - *Quiet / Winter* — on 64 °C, off 52 °C, poll 5 s, min on 30 s, min off 90 s, start delay 25 s
  - *Standard* (default) — on 58 °C, off 48 °C, poll 5 s, min on 30 s, min off 60 s, start delay 20 s
  - *Hot / Summer* — on 50 °C, off 42 °C, poll 3 s, min on 45 s, min off 30 s, start delay 10 s
  - *Custom* — your own thresholds and timings
- **Overheat protection and watchdog** — emergency threshold is
  `max(configured, onTemp + 6)` (default 80 °C), latched until the temperature
  falls 8 °C below it. A watchdog warns when the fan has been running for five
  minutes but the temperature still sits at `onTemp + 8` or above.
- **Manual control with an honest timer** — "On 15 min" / "Off 15 min" with a
  live countdown. When the timer expires the engine returns to the mode that
  was active before the command (AUTO or STOPPED), never to a silent AUTO.
- **Sensor inspector** — lists every `/sys/class/thermal/thermal_zone*` with its
  type, temperature and classification. Exclude a lying sensor or promote
  another one with one tap. Battery, charger and fuel-gauge zones are ignored by
  default, and negative cold-start temperatures are valid.
- **Real feedback, no invented state** — the UI distinguishes *running* from
  *command sent*, and the System screen shows whether the MCU actually confirmed
  the fan state (`0x3f7`) or whether only the command was sent.
- **Adaptive UI from 1024×600 to ultrawide and portrait** — three layout modes
  (`COMPACT_PORTRAIT`, `LANDSCAPE_STANDARD`, `ULTRAWIDE`), 48 dp touch targets,
  text in `sp`, no clipped card heights, and graceful handling of split-screen
  and font scales up to 1.5×.
- **Session graph** — smoothed temperature curve, dashed thresholds, shaded
  intervals where the fan was on, and a time-weighted session summary
  (on-time %, cycles, min/max).
- **Home-screen widget** — a 2×1 card (resizable to 1×1) with the SoC
  temperature, fan indicator, current preset and one-tap preset cycling. It is
  refreshed by the service, not by wake-up alarms.
- **ACC-aware lifecycle** — reacts to the ignition broadcasts published by Aluro
  Companion (`ACTION_ACC_OFF` / `ACTION_ACC_ON`), to `ACTION_SHUTDOWN` and to
  `ACTION_SCREEN_ON`, and re-asserts the desired fan state every 60 s so the
  stock service cannot quietly override it.
- **Truly zero network footprint** — no `INTERNET`, no location, no
  `ACCESS_NETWORK_STATE`, no `sharedUserId`, no analytics SDK, no crash
  reporter. Settings live in one private `SharedPreferences` file.
- **Bilingual** — complete English and Russian resources, no hard-coded UI
  strings in Java.

## Vibe-coded with AI

This application was written by **AI coding agents** from a human-authored
specification. That is said openly, because you deserve to know what you are
installing — and because "an AI wrote it" is neither a quality claim nor an
excuse.

What that means in practice:

- **No black box.** Every decision that touches the fan lives in plain Java 8
  classes with no Android imports (`FanControllerEngine`, `TempReader`,
  `ServicePolicy`, `LayoutProfile`, `SessionStats`). You can read the rules and
  the tests side by side.
- **No dependency to trust.** No Gradle, no AndroidX, no third-party runtime
  libraries, no analytics, no auto-updater. The APK contains the app, the
  [Inter](https://github.com/rsms/inter) font files and Android framework
  references only.
- **Tests instead of vibes.** 2,599 assertions across five plain-JVM suites
  cover presets, emergency priority, manual timers, sensor classification,
  ACC transitions, layout profiles, RU/EN string parity and the manifest. The
  suite runs without JUnit, Gradle or an emulator.
- **Human review and live validation on a real head unit.** The code and this
  documentation are reviewed by the project maintainer. v1.0.0 was checked on a
  FYT UIS7862 unit running Android 10; the results, including what did not
  pass, are listed under [Known limitations](#known-limitations), and the
  screenshots were privacy-audited. Compatibility with other firmware still has
  to be verified on that firmware.

If you find a bug that an AI should have caught, please open a
[bug report](.github/ISSUE_TEMPLATE/bug_report.md). That is exactly how the
project gets better.

## How it works

```text
 ┌───────────────────────────────────┐
 │ /sys/class/thermal/thermal_zone*  │  kernel sysfs, read-only
 │   type, temp  (milli-°C)          │  read on a background thread
 └────────────────┬──────────────────┘
                  ▼
 ┌───────────────────────────────────┐
 │ TempReader                        │  PRIORITY / IGNORED_BATTERY /
 │   classifies every zone           │  OTHER / INVALID, −40…+150 °C
 └────────────────┬──────────────────┘
                  ▼
 ┌───────────────────────────────────┐
 │ FanControllerEngine               │  pure Java 8 state machine
 │   3-sample smoothing              │  presets, hysteresis (off ≤ on−4),
 │   2-sample confirmation           │  minOn/minOff, start delay,
 │   emergency · watchdog · manual   │  deterministic Clock for tests
 └────────────────┬──────────────────┘
                  ▼
 ┌───────────────────────────────────┐
 │ FanService                        │  foreground service, one worker
 │   tick loop, notification, ACC    │  thread for all sysfs/Binder I/O
 └───────┬───────────────────┬───────┘
         ▼                   ▼
 ┌────────────────┐   ┌──────────────────────────────┐
 │ MsIpc          │   │ 0x3f7 IModuleCallback         │
 │ Binder client  │   │ CONFIRMED_ON/OFF when the MCU │
 │ module 4, cmd 7│   │ answers; SENT_ON/OFF otherwise│
 └───────┬────────┘   └──────────────▲───────────────┘
         ▼                           │
 ┌───────────────────────────────────┴┐
 │ com.syu.ms  (IRemoteToolkit)       │  stock FYT system service
 └────────────────────────────────────┘
```

Decision priority inside the engine, highest first:

1. **Emergency** (`temp ≥ emergency`) — force the fan on, even during a manual
   OFF; the alert clears 8 °C below the threshold.
2. **Watchdog** — warn if `temp ≥ onTemp + 8` for five minutes while the fan is
   supposed to be running. It never silently changes the request.
3. **Manual ON/OFF** — bounded by the 15-minute timer and then restored to the
   pre-command mode.
4. **Automatic** — smoothing, confirmation, hysteresis, `minOn` / `minOff` and
   the start delay; a rise of +4 °C within 10 s skips only the two-sample
   confirmation, never the relay-protection timers.

Missing or non-numeric sensor data (`NaN`, out-of-range) never changes the fan
state; the service reports "waiting for data" instead.

## Compatibility

- **Designed for FYT head units** in the UIS7862 / UIS7870 family running
  Android 10 or newer (`minSdk 29`), where the stock service is
  `com.syu.ms` and the fan is driven by module `4`, command `7`.
- **MCU feedback `0x3f7` is resolved at runtime.** Some `ms` builds accept the
  `IModuleCallback` registration, some reject it, and some never send a
  callback. Aluro Fan never guesses: when a real callback arrives the state
  shows `CONFIRMED_ON` / `CONFIRMED_OFF`; without it the state stays
  `SENT_ON` / `SENT_OFF`, and the System screen says "sent, not confirmed".
  This is intentional honesty, not a bug.
- **Non-standard firmware:** module and command IDs are configurable in the
  System screen (defaults `4` / `7`).
- **DUDUOS:** keep the stock fan switch in the DUDUOS settings **enabled**.
  Some firmware cuts power to the fan when that switch is off, and no
  application-side command can override a hardware power cut.
- **Autostart:** add Aluro Fan to the DUDUOS autostart whitelist and disable
  battery optimisation for it, otherwise Android may kill the foreground
  service after boot or during sleep.
- **Aluro Companion (optional):** Companion can start Aluro Fan through its
  exported headless entry point and broadcasts ignition events
  (`com.aluro.companion.ACTION_ACC_OFF` / `ACTION_ACC_ON`). Integration is
  optional; on the test unit the package-change broadcast was not delivered, so
  see [Known limitations](#known-limitations). Aluro Fan works standalone.
- **No root required.** Nothing is mounted read-write; sysfs thermal zones are
  world-readable on these units.

## Install

1. Download `com.aluro.fanctl-v1.0.0.apk` and `SHA256SUMS.txt` from the
   [GitHub Releases page](https://github.com/shcglv/aluro-fanctl/releases).
2. Verify the checksum (optional but recommended):

   ```powershell
   Get-FileHash .\com.aluro.fanctl-v1.0.0.apk -Algorithm SHA256
   ```

3. Copy the APK to the head unit and install it, or use ADB if you have it
   enabled:

   ```powershell
   adb install -r .\com.aluro.fanctl-v1.0.0.apk
   ```

4. Open **Aluro Fan → Overview**, turn **AUTO** on and pick a preset there.
5. In **Settings**, open the system battery-optimisation and app-settings pages
   and allow the app to run in the background. Autostart (the DUDUOS whitelist)
   is managed in the DUDUOS settings — the app cannot change it.

The `adb` line above is documentation for head-unit owners who already use ADB.
The build and test scripts in this repository never call ADB.

## Build without Gradle

The project deliberately avoids Gradle, AndroidX and third-party libraries. The
build is a PowerShell script that calls the Android SDK command-line tools
directly.

### Requirements

| Component | Version used by the project | Notes |
| --- | --- | --- |
| JDK | 23 or newer | verified with JDK 23.0.1; sources compile with `--release 8` |
| Android SDK build-tools | 34.0.0 | needs `aapt2`, `d8`, `zipalign`, `apksigner` |
| Android platform | `android-33` | provides `android.jar` |
| OS | Windows with PowerShell 5.1+ | the scripts are Windows-first |

Set `ANDROID_HOME` (or `ANDROID_SDK_ROOT`) to your SDK directory, for example:

```powershell
$env:ANDROID_HOME = Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk'
```

### Build the APK

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-fanctl.ps1
```

The script cleans `build\`, compiles resources with `aapt2`, compiles Java with
`javac --release 8`, dexes with `d8`, packs `classes.dex`, aligns with
`zipalign`, signs with **v2 + v3** schemes and verifies both signature blocks.

Output:

```text
out\com.aluro.fanctl.apk
```

Useful parameters: `-OutDir <path>`, `-VersionCode <n>`, `-VersionName <x.y.z>`,
`-Clean:$false` (keep intermediates).

### Signing with your own keystore

The release keystore must live **outside the repository**.

- Path: `$env:ALURO_FANCTL_KEYSTORE`, or by default
  `$env:USERPROFILE\.aluro\aluro-fanctl-release.keystore`.
- Credentials: a `.env` file next to the keystore (`<keystore>.env` or
  `<keystore-directory>\.env`) with:

  ```ini
  ALURO_FANCTL_KEY_ALIAS=aluro-fanctl
  ALURO_FANCTL_STORE_PASS=...
  ALURO_FANCTL_KEY_PASS=...
  ```

- Create a permanent key and its `.env` file with:

  ```powershell
  powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-fanctl.ps1 -CreateReleaseKey
  ```

  Existing keys are never overwritten. Back up the keystore and the `.env`
  file: without them you cannot publish updates for an already installed app.

**Debug fallback:** if no release keystore is found and `-CreateReleaseKey` is
not passed, the script generates a throwaway key under `build\`, signs the APK
with it and prints a loud warning. That APK is for local testing only — it
cannot update a release installation and **must not be distributed**. The
script also refuses to fall back silently when a release keystore exists but
its `.env` file is missing.

`*.jks`, `*.keystore`, `*.p12`, `*.pem`, `.env` and `*.apk` are listed in
[`.gitignore`](.gitignore). Never commit them.

## Tests

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tests\run-tests.ps1
```

The runner compiles every source under `app/src` and `tests` with
`javac --release 8`, generates `R.java` through `aapt2`, runs every test class
that exposes `public static void main(String[])`, prints PASS/FAIL per class and
exits with code 0 only when all suites pass.

Current state: **5/5 suites pass — 2,599 assertions, 0 failed.**

| Suite | What it covers |
| --- | --- |
| `BuildInfoTest` | version/package invariants, manifest ↔ `BuildInfo` consistency, no `INTERNET`/location/`sharedUserId`, exactly two permissions |
| `FanCoreTest` | four presets, emergency priority over manual OFF, `off ≤ on−4`, `emergency ≥ on+6`, fast start (+4 °C/10 s), `minOn`/`minOff`, `NaN`, −15 °C, zone selection, ACC/shutdown policy, session statistics |
| `FanUiAndLayoutTest` | nine screen profiles from 1024×534 to 2400×900, portrait and split-screen, RU/EN key parity, no hard-coded UI strings, no raw service name on the Overview, graph math, widget layout, and the non-exported widget action receiver |
| `ResourceAssetTest` | bilingual string integrity, Inter font files, adaptive icon XML, launcher PNG sizes |
| `StatusPresentationTest` | badge/dot/tone mapping for every service state, honest `SENT` vs `CONFIRMED` feedback states |

Tests never call ADB and never touch a real device; they write only under
`build\` and to OS temporary directories that are removed in `finally`.

## Permissions and privacy

The manifest requests **exactly two** permissions:

| Permission | Why |
| --- | --- |
| `android.permission.FOREGROUND_SERVICE` | keep the fan-control loop and its notification alive while driving |
| `android.permission.RECEIVE_BOOT_COMPLETED` | resume automatic control after the head unit boots (only if AUTO is enabled) |

Deliberately **absent**: `INTERNET`, `ACCESS_NETWORK_STATE`,
`ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`, `WAKE_LOCK`,
`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `sharedUserId`, and any storage or
contacts permission.

- **Data stays on the device.** Settings, sensor selections, the last ACC
  timestamps and the in-memory session ring live in one private
  `SharedPreferences` file (`fanctl`) and RAM. Nothing is uploaded anywhere.
- **No telemetry, no analytics, no crash reporting, no ads.** There is no
  network code in the APK at all.
- **`android:allowBackup="false"`** — settings are not copied into cloud
  backups.
- **Exported components are minimal and documented** — see
  [`SECURITY.md`](SECURITY.md) for the full list and the reasoning.
- The privacy audit of the repository and its full git history is documented in
  [`docs/PRIVACY-AUDIT.md`](docs/PRIVACY-AUDIT.md).

## Screenshots

Captured on a FYT UIS7862 head unit (Android 10, 1024×534 app window at density
1.25 and font scale 1.25), cropped to the app window. The interface is shown in
Russian; the English build uses the same layout.

![Overview: fan state, smoothed SoC temperature, graph and presets](docs/screenshots/overview-ru.png)

![Sensors: zone list with priority and battery classifications](docs/screenshots/sensors-ru.png)

![Settings: thresholds and timings](docs/screenshots/settings-ru.png)

![System: Binder link, 0x3f7 feedback and fan test](docs/screenshots/system-ru.png)

## Known limitations

- **Live validation was performed on one FYT UIS7862 unit.** Android 10,
  1024×600 display with a 1024×534 app window, density 1.25, font scale 1.25,
  Russian locale. All four sections opened without clipped headings or
  overlapping controls (longer screens scroll), the fan test sent the command
  and the UI returned to its previous state after 5 s, and no
  `FATAL EXCEPTION` or ANR was logged. Results that did not pass are listed
  below instead of being hidden.
- **Thermal zones are vendor-specific.** The test unit exposes 18 zones: six
  priority zones (`soc-thmzone`, `gpu-thmzone`, `cputop-thmzone`,
  `gpuank2-thmzone`, `cluster0-thmzone`, `cluster1-thmzone`), eleven additional
  zones (`prometheus6-tzone0/1`, `prometheus7-thmzone`, `ank0`–`ank5`,
  `osctsen`, `outtsen`) and one ignored battery zone (`sc27xx-fgu`, 65 °C).
  `osctsen` and `outtsen` expose no readable temperature and are shown as
  invalid. SoC/CPU/GPU temperatures were readable and mostly in the 37–43 °C
  range in spot checks, and the working-temperature summary followed the hottest
  readable priority zone in spot checks. This unit runs SELinux in permissive
  mode; an enforcing build may deny an untrusted app access to
  `/sys/class/thermal` entirely.
- **`0x3f7` was not confirmed on this unit.** `com.syu.ms` module 4 connects,
  the callback registration call returns without an exception, and fan commands
  are sent, but no `0x3f7` confirmation arrived during repeated tests observed
  for several minutes. The UI therefore reports "sent, without confirmation";
  the physical relay state is not proven, and fan rotation or airflow was not
  observed. On firmware that gates fan power on the stock DUDUOS toggle, keep
  that toggle enabled.
- **The home-screen widget was not exercised on a launcher.** The 2×1 provider
  is registered, but no widget instance was added during validation, so drawing
  and click behaviour on a real launcher remain untested.
- **Aluro Companion did not receive the package-change broadcast.** On the test
  unit, the `PACKAGE_ADDED` / `PACKAGE_REPLACED` intents addressed to
  `com.aluro.companion/.PackageChangeReceiver` were dropped by the system
  (`Background execution not allowed`). Companion displayed `com.aluro.fanctl`
  in its settings, but automatic switching through the broadcast was not
  observed; restarting Companion may be required. Aluro Fan works without
  Companion.
- **No root path.** The app does not remount partitions, patch system files or
  replace `com.duduos.fanctl` automatically. Installing/uninstalling packages is
  a manual step; the stock package was removed manually on the test unit after
  validation.
- **One UI language pair.** English and Russian only; other locales fall back to
  English.

## Disclaimer

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED. You install it on your own hardware and at your own risk. The authors
are not responsible for overheated SoCs, dead fans, drained batteries, voided
warranties or any other damage resulting from the use of this application.
Always keep a way to reinstall the stock fan application before you start.

See [`LICENSE`](LICENSE) for the full MIT text. The bundled Inter fonts are
distributed under the SIL Open Font License 1.1 — see
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Documentation

| Document | Contents |
| --- | --- |
| [CHANGELOG.md](CHANGELOG.md) | release history, starting with v1.0.0 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | build, test, code style, privacy rules, PR checklist |
| [SECURITY.md](SECURITY.md) | supported versions, private vulnerability reporting, attack surface |
| [docs/PRIVACY-AUDIT.md](docs/PRIVACY-AUDIT.md) | what was scanned in the repository and its git history |
| [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) | Inter font license |
| [LICENSE](LICENSE) | MIT license text |
| [Bug report](.github/ISSUE_TEMPLATE/bug_report.md) | report a reproducible problem |
| [Device report](.github/ISSUE_TEMPLATE/device_report.md) | share thermal zones and `0x3f7` behaviour for a new head unit |

Project home: <https://github.com/shcglv/aluro-fanctl>
