<p align="center">
  <img src="docs/assets/app-icon.png" width="128" height="128" alt="Aluro Fan">
</p>

<h1 align="center">Aluro Fan</h1>

<p align="center">
  Quiet fan operation in winter and protection of the head unit from overheating
  in summer.<br>
  Temperature-driven fan control for FYT head units — no cloud and no manual
  sliders.
</p>

[Русский](README.md) | **English**

**[Latest release →](https://github.com/shcglv/aluro-fanctl/releases/latest)** · **[Support](#support-the-project)**

|  |  |
|:--:|:--:|
| <img src="docs/screenshots/overview-ru.png" width="480" alt="Overview"><br>**Overview** | <img src="docs/screenshots/sensors-ru.png" width="480" alt="Sensors"><br>**Sensors** |
| <img src="docs/screenshots/settings-ru.png" width="480" alt="Settings"><br>**Settings** | <img src="docs/screenshots/system-ru.png" width="480" alt="System"><br>**System** |

<sub>Captured on the test head unit and cropped to the app window. The
interface is shown in Russian; the English build uses the same layout.</sub>

[![License: MIT](https://img.shields.io/badge/License-MIT-2ea44f)](LICENSE)
[![Android 10+ · FYT UIS7862/7870](https://img.shields.io/badge/Android-10%2B%20%C2%B7%20FYT%20UIS7862%2F7870-3ddc84)](#compatibility)
[![No Internet permission](https://img.shields.io/badge/No%20Internet%20Permission-yes-2ea44f)](#permissions-and-privacy)
[![Vibe-coded with AI](https://img.shields.io/badge/Vibe--Coded%20with%20AI-yes-8957e5)](#vibe-coded-with-ai)
[![Tests](https://img.shields.io/badge/Tests-7%20suites%20%C2%B7%204%2C845%20checks-brightgreen)](#tests)
[![Support](https://img.shields.io/badge/Support-YooMoney%20%2F%20TON-ea4aaa)](#support-the-project)

- **Package:** `com.aluro.fanctl`
- **Version:** 1.0.1 (versionCode 2)
- **Platform:** Android 10+ (`minSdk 29`, `targetSdk 29`), FYT UIS7862 / UIS7870 family
- **License:** MIT (application), Inter font under SIL OFL 1.1
- **Network access:** none. The app does not request `INTERNET`.

---

## Why the stock fan is noisy (the AMP / REM line)

On many FYT head units the fan output is tied to the same line as the external
amplifier turn-on signal — `REM / AMP_POW`. That line is driven by the stock
`com.syu.ms` service, and in the stock firmware the fan therefore often runs
together with the amplifier power instead of following the SoC temperature: it
makes noise, pulls in dust and wears out even when cooling is not needed.

> [!WARNING]
> **The `AMP / REM` line (`REM / AMP_POW`).** If an external amplifier or an
> active subwoofer is connected to `REM / AMP_POW`, switching the fan off will
> also switch the amplifier off: the sound drops out, clicks appear and the
> audio system behaves incorrectly. If you use an external amplifier on `REM`,
> this app is not recommended — or you have to separate the fan power and
> `REM` in hardware.

The app sends no command at all until you explicitly confirm this warning on
first launch: until then control is blocked entirely, including automatic mode,
autostart and the widget.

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
- **Home-screen widget** — a 2×1 card with the SoC temperature, the fan state
  dot and the current preset; below 110 dp in width (`WidgetSizePolicy`) it
  switches to the compact 1×1 layout automatically. It is refreshed by the
  service, not by wake-up alarms.
- **ACC-aware lifecycle** — reacts to the ignition broadcasts
  `com.aluro.fanctl.action.ACC_OFF` / `ACC_ON` from any automation app, to
  `ACTION_SHUTDOWN` and to `ACTION_SCREEN_ON`, and re-asserts the desired fan
  state every 60 s so the stock service cannot quietly override it.
- **Truly zero network footprint** — no `INTERNET`, no location, no
  `ACCESS_NETWORK_STATE`, no `sharedUserId`, no analytics SDK, no crash
  reporter. Settings live in one private `SharedPreferences` file.
- **Bilingual** — complete English and Russian resources, no hard-coded UI
  strings in Java.

### Widget

The wide 2×1 card shows the SoC temperature, the fan state dot and the current
preset; one tap on the card cycles the preset. Below 110 dp in width
(`WidgetSizePolicy`) the compact 1×1 layout with the temperature and the state
dot is used. The widget is refreshed by the service — there are no periodic
alarms.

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
- **Tests instead of vibes.** 4,845 assertions across seven
  plain-JVM suites cover presets, emergency priority, manual timers, sensor
  classification, ACC transitions, layout profiles, RU/EN string parity, the
  manifest, the AMP / REM consent gate and the public documentation. The suite
  runs without JUnit, Gradle or an emulator.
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

- **Designed for head units on the FYT platform** (`com.syu.ms`) in the
  UIS7862 / UIS7870 family running Android 10 or newer (`minSdk 29`), where the
  fan is driven by module `4`, command `7`.
- **MCU feedback `0x3f7` is resolved at runtime.** Some `ms` builds accept the
  `IModuleCallback` registration, some reject it, and some never send a
  callback. Aluro Fan never guesses: when a real callback arrives the state
  shows `CONFIRMED_ON` / `CONFIRMED_OFF`; without it the state stays
  `SENT_ON` / `SENT_OFF`, and the System screen says "sent, not confirmed".
  This is intentional honesty, not a bug.
- **Non-standard firmware:** module and command IDs are configurable in the
  System screen (defaults `4` / `7`).
- **The stock fan switch** in the firmware settings must stay **enabled**: some
  firmware cuts power to the fan when that switch is off, and no
  application-side command can override a hardware power cut.
- **External automation (optional).** The app accepts `START`, `MANUAL_ON` and
  `MANUAL_OFF` through its exported headless entry point and listens for the
  ignition broadcasts `com.aluro.fanctl.action.ACC_OFF` / `ACC_ON`. These are
  ordinary Android intents: any automation app that knows the ignition state
  can send them. Aluro Fan also works standalone.
- **No root required.** Nothing is mounted read-write; sysfs thermal zones are
  world-readable on these units.

## Install

1. Download `com.aluro.fanctl-v1.0.1.apk` and `SHA256SUMS.txt` from the
   [GitHub Releases page](https://github.com/shcglv/aluro-fanctl/releases).
2. Verify the checksum (optional but recommended):

   ```powershell
   Get-FileHash .\com.aluro.fanctl-v1.0.1.apk -Algorithm SHA256
   ```

3. Copy the APK to the head unit and install it, or use ADB if you have it
   enabled:

   ```powershell
   adb install -r .\com.aluro.fanctl-v1.0.1.apk
   ```

4. Open **Aluro Fan → Overview**, turn **AUTO** on and pick a preset there.
5. Read and accept the **AMP / REM** warning on first launch: until you do, the
   app sends no command at all.
6. Allow background work — see [Background work](#background-work).

The `adb` line above is documentation for head-unit owners who already use ADB.
The build and test scripts in this repository never call ADB.

## Background work

Android 10 itself does not stop a foreground service, but head-unit firmware
often adds its own restrictions. So that control keeps running after boot and
during sleep:

- **Autostart.** Allow Aluro Fan to start at boot in the head-unit settings
  (the firmware's autostart section). The app cannot enable this for you.
- **Battery optimisation and Doze.** In the app open **Settings** → **System
  access** → **Battery optimization settings** and set Aluro Fan to
  "no restrictions". Over ADB the same is done with:

  ```powershell
  adb shell dumpsys deviceidle whitelist +com.aluro.fanctl
  ```

- **Memory cleaner.** Add the `com.aluro.fanctl` package to the firmware's
  whitelist: "memory cleanup" / NoKill / process whitelist. Without it the
  firmware may kill the service at boot or during sleep.
- **Notification.** Do not disable the service notification: it is a foreground
  notification, and without it Android stops the control loop.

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

The `DocsAndBrandTest` suite enumerates the repository with
`git ls-files --cached --others --exclude-standard`, so a full run needs Git and
a real checkout in addition to the JDK and the Android SDK.

Current state: **7/7 suites pass — 4,845 assertions, 0 failed.**

| Suite | What it covers |
| --- | --- |
| `BuildInfoTest` | version/package invariants, manifest ↔ `BuildInfo` consistency, no `INTERNET`/location/`sharedUserId`, exactly two permissions |
| `FanCoreTest` | four presets, emergency priority over manual OFF, `off ≤ on−4`, `emergency ≥ on+6`, fast start (+4 °C/10 s), `minOn`/`minOff`, `NaN`, −15 °C, zone selection, ACC/shutdown policy, session statistics |
| `FanUiAndLayoutTest` | nine screen profiles from 1024×534 to 2400×900, portrait and split-screen, RU/EN key parity, no hard-coded UI strings, no raw service name on the Overview, graph math, widget layout, and the non-exported widget action receiver |
| `RemWarningTest` | the AMP / REM consent gate: boot/auto/manual/watchdog/shutdown blocked without consent, commands delivered after it, the modal dialog and its buttons, honest notification, alert and statistics while blocked, bilingual strings |
| `ResourceAssetTest` | bilingual string integrity, Inter font files, adaptive icon XML, launcher PNG sizes |
| `StatusPresentationTest` | badge/dot/tone mapping for every service state, honest `SENT` vs `CONFIRMED` feedback states |
| `DocsAndBrandTest` | the Russian and English READMEs, the language switcher, the 192×192 icon and the 2×2 screenshot grid, the AMP / REM warning and the AS IS disclaimer, a case-sensitive relative-link check, and a repository-wide brand audit |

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

## Known limitations

- **Thermal zones are vendor-specific.** The test unit exposes 18 zones: six
  priority zones (`soc-thmzone`, `gpu-thmzone`, `cputop-thmzone`,
  `gpuank2-thmzone`, `cluster0-thmzone`, `cluster1-thmzone`), eleven additional
  zones (`prometheus6-tzone0/1`, `prometheus7-thmzone`, `ank0`–`ank5`,
  `osctsen`, `outtsen`) and one ignored battery zone (`sc27xx-fgu`, 65 °C).
  `osctsen` and `outtsen` expose no readable temperature and are shown as
  invalid. This unit runs SELinux in permissive mode; an enforcing build may
  deny an untrusted app access to `/sys/class/thermal` entirely.
- **`0x3f7` was not confirmed on the test unit.** `com.syu.ms` module 4
  connects, the callback registration call returns without an exception, and fan
  commands are sent, but no `0x3f7` confirmation arrived during repeated tests
  observed for several minutes. The UI therefore reports "sent, without
  confirmation"; the physical relay state is not proven, and fan rotation or
  airflow was not observed. On firmware that gates fan power on the stock fan
  switch in the settings, keep that switch enabled.
- **No root path.** The app does not remount partitions, patch system files or
  replace the stock fan application automatically. Installing and uninstalling
  packages is a manual step.
- **One UI language pair.** English and Russian only; other locales fall back to
  English.

## Where it was built and tested

- **Environment:** FYT UIS7862 head unit, 1024×600 display (1024×534 app
  window), Android 10, DUDUOS firmware, Russian locale.
- **v1.0.0:** live validation on this unit — all four sections opened without
  clipped headings or overlapping controls (longer screens scroll), the fan test
  sent the command and the UI returned to its previous state after 5 s, and no
  `FATAL EXCEPTION` or ANR was logged. What did not pass is listed under
  [Known limitations](#known-limitations).
- **v1.0.1:** the same code plus the AMP / REM consent gate; the `versionCode 2`
  build is signed with the v2 + v3 schemes and the same key as v1.0.0.

## Disclaimer

**The application was developed by the author for himself.** It is provided
**"as is" (AS IS)**, without warranty of any kind, express or implied.

The author **accepts no responsibility** for any problems with the head unit,
the amplifier, the fan or other hardware, including an overheated SoC, a failed
fan, a drained battery, a voided warranty or any other damage resulting from the
use of this application.

The author is under **no obligation** to maintain the project, add features or
ship fixes. Always keep a way to reinstall the stock fan application before you
start.

See [`LICENSE`](LICENSE) for the full MIT text. The bundled Inter fonts are
distributed under the SIL Open Font License 1.1 — see
[`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

## Support the project

Aluro Fan is free: the author builds it for himself in his spare time. Donations
are voluntary and do not buy support, features, priority or any warranty — see
the [Disclaimer](#disclaimer).

- **YooMoney** — [donation page](https://yoomoney.ru/fundraise/1LUGCID50GC.261203)
- **TON (GRAM) / USDT (TON)** — `UQCWp90SdULq4eQbAyz6kX-5Eyk4d0kz44n7ob69dX6TAjvq`
  (TON network only)

## Documentation

| Document | Contents |
| --- | --- |
| [README.md](README.md) | русская версия этой страницы |
| [CHANGELOG.md](CHANGELOG.md) | release history, starting with v1.0.0 |
| [CONTRIBUTING.md](CONTRIBUTING.md) | build, test, code style, privacy rules, PR checklist |
| [SECURITY.md](SECURITY.md) | supported versions, private vulnerability reporting, attack surface |
| [docs/PRIVACY-AUDIT.md](docs/PRIVACY-AUDIT.md) | what was scanned in the repository and its git history |
| [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) | Inter font license |
| [LICENSE](LICENSE) | MIT license text |
| [.gitignore](.gitignore) | what never enters the repository |
| [Bug report](.github/ISSUE_TEMPLATE/bug_report.md) | report a reproducible problem |
| [Device report](.github/ISSUE_TEMPLATE/device_report.md) | share thermal zones and `0x3f7` behaviour for a new head unit |

Project home: <https://github.com/shcglv/aluro-fanctl>
