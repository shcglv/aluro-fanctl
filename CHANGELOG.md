# Changelog

All notable changes to Aluro Fan are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
the project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Artifacts for a version are published on the
[GitHub Releases page](https://github.com/shcglv/aluro-fanctl/releases). The
live-device validation notes for v1.0.0 are published together with that
release.

## [Unreleased]

### Added

- **Donation section** — ЮMoney and TON/USDT details in both READMEs, plus
  `.github/FUNDING.yml` for the GitHub Sponsor button.

## [1.0.1] — 2026-12-03

Safety and documentation release. On many FYT head units the fan output shares
the amplifier turn-on line, so this version makes that hardware risk explicit
and refuses to send fan commands until the owner acknowledges it.

### Added

- **AMP / REM consent gate** (`FanCommandGate`) — every fan command (module `4`,
  command `7`) now goes through one gate. While `Prefs.KEY_REM_WARNING_ACCEPTED`
  (the `remWarningAccepted` preference) is false the gate sends nothing, and the
  engine marks the observed state unknown instead of claiming a state the MCU
  never received. The flag is re-read on every dispatch, so the block applies to
  boot, automatic control, the watchdog, manual commands, ACC handling,
  shutdown, the five-second test, the widget and the headless entry point
  alike.
- **First-run modal warning** (RU + EN) — explains that on many FYT units the
  fan shares `REM / AMP_POW` with the external amplifier, that turning the fan
  off therefore turns the amplifier off, and that an external amplifier on
  `REM` makes the app unsuitable. The dialog cannot be dismissed by tapping
  outside or with Back; **Continue** stays disabled until the checkbox is
  ticked, and **Exit** closes the app without storing consent. A permanent memo
  stays in the System section after acceptance.
- **Honest blocked state** — while control is blocked the notification says so
  and offers no action buttons, the overheat/watchdog alert is not raised, and
  the session statistics never credit a command that was never sent.
- **Background-work guide** — the README documents autostart, battery
  optimisation / Doze (`adb shell dumpsys deviceidle whitelist`) and the
  firmware memory-cleaner whitelist for FYT head units.
- **`README.en.md`** — the English README moved out of the primary slot; the
  Russian README is now `README.md`.
- **`docs/assets/app-icon.png`** — metadata-free 192×192 PNG for the README
  header.

### Changed

- **README restructure** — Russian is the primary language (`README.md`),
  English is `README.en.md`, the old `README.ru.md` is gone. Both files open
  with the app icon, a centred title, a slogan, the language switcher, a link
  to the latest release, a 2×2 screenshot grid and the badges. The long
  sections follow: the AMP / REM warning, features, how it works,
  compatibility, installation with the background-work guide, the Gradle-free
  build, tests, permissions and privacy, known limitations, the test
  environment, the AS IS disclaimer and the documentation index.
- **Brand cleanup** — the legacy automation action strings moved into this
  app's namespace, the vendor-specific fan-switch wording became generic
  firmware wording, and the public texts consistently say head unit.
- **`versionCode 2` / `versionName 1.0.1`** in the manifest and `BuildInfo`.
- **`docs/PRIVACY-AUDIT.md`** — refreshed for six published commits plus this
  change, with the new icon and the four screenshots in the asset audit.

### Breaking

- **Renamed external automation actions.** The ignition broadcasts are now
  `com.aluro.fanctl.action.ACC_OFF` and `com.aluro.fanctl.action.ACC_ON`; the
  previous strings belonged to another product's namespace. Automation apps
  that still send the old actions are no longer recognised and must be updated
  to the new names.

## [1.0.0] — 2026-12-03

First public release. Open-source rewrite of an earlier closed-source
prototype, built from scratch as a Gradle-free Java 8 application with no
third-party runtime dependencies.

### Added

- **Four fan presets** — *Quiet / Winter* (on 64 °C, off 52 °C, poll 5 s,
  min-on 30 s, min-off 90 s, start delay 25 s), *Standard* (58/48 °C, 5 s,
  30 s / 60 s, 20 s), *Hot / Summer* (50/42 °C, 3 s, 45 s / 30 s, 10 s) and
  *Custom* with user-defined thresholds and timings.
- **Deterministic control engine** (`FanControllerEngine`) — 3-sample moving
  average, 2-sample transition confirmation, hysteresis invariant
  `off ≤ on − 4`, `minOn` / `minOff` relay protection, start delay, rapid-start
  detection (+4 °C within 10 s skips only the confirmation), and an injectable
  clock that makes every rule testable on a plain JVM.
- **Overheat protection that outranks automatic control and a manual OFF** —
  emergency threshold `max(configured, on + 6)`, latched until 8 °C below it; it
  forces the fan on even during a manual OFF. An explicit Stop remains the full
  user override: it clears the latch and stops control. Cooling watchdog
  (`on + 8` °C for 5 minutes) raises an alert without silently changing the
  requested state.
- **Manual override with an honest timer** — ON/OFF for 15 minutes by default,
  live countdown in the UI and notification, and a return to exactly the
  pre-command mode (AUTO or STOPPED) when the timer expires.
- **Sensor inspector** (`TempReader`) — scans every
  `/sys/class/thermal/thermal_zone*`, classifies zones as `PRIORITY`,
  `IGNORED_BATTERY`, `OTHER` or `INVALID`, accepts −40…+150 °C (negative
  cold-start readings included), and lets the owner include or exclude any zone
  in one tap. Battery, charger and fuel-gauge zones are ignored by default.
- **FYT Binder bridge** (`MsIpc`) — binds `com.syu.ms` through
  `IRemoteToolkit` and sends the fan command to module `4`, command `7`
  (configurable), with a package-only fallback intent, Binder death
  recipients and 2 s → 5 s → 15 s → 30 s reconnect backoff.
- **Best-effort `0x3f7` feedback** — `IModuleCallback` registration is
  attempted and never allowed to crash the app. States are honest:
  `CONFIRMED_ON` / `CONFIRMED_OFF` only after a real MCU callback,
  `SENT_ON` / `SENT_OFF` when only the one-way command was accepted.
- **Silent re-assert** — the desired fan state is re-sent every 60 seconds and
  on `ACTION_SCREEN_ON` (toggleable), so the stock service cannot quietly
  override the app.
- **ACC and power lifecycle** — reacts to the external automation intents
  `ACTION_ACC_OFF` / `ACTION_ACC_ON`, to `ACTION_SHUTDOWN` and to
  `ACTION_SCREEN_ON`; optional fan-off on ignition off, or a 30-second cooldown
  that keeps cooling until power disappears.
- **Foreground service** (`FanService`) — all sysfs and Binder I/O on a single
  background `HandlerThread`, high-priority alert notification for real
  overheating or cooling failure, and a compact ongoing control notification
  with On / Off / Stop actions.
- **Adaptive Aluro v2.1 UI** — four sections (Overview, Sensors, Settings,
  System), three layout modes for 1024×534, 1280×720, 2000×1200, ultrawide and
  portrait/split-screen windows, 48 dp touch targets, `sp` text, no clipped
  card heights, correct insets and `onConfigurationChanged` handling.
- **Session graph** (`GraphView` + `SessionStats`) — smoothed curve, dotted
  on/off/alarm thresholds, shaded fan-on intervals, a real time window derived
  from timestamps, and time-weighted statistics (on-time %, cycles, min/max).
- **Home-screen widget** (`FanWidgetProvider`) — 2×1 card resizable to 1×1 with
  temperature, fan dot, current preset and one-tap preset cycling through the
  non-exported `WidgetActionReceiver`; refreshed by the service instead of
  wake-up alarms.
- **Gradle-free, reproducible build** (`tools/build-fanctl.ps1`) —
  `aapt2` → `javac --release 8` → `d8` → `zipalign` → `apksigner`, strict exit
  code checks, v2 + v3 signature verification, manifest version extraction and
  a release-keystore workflow with credentials read from a `.env` file outside
  the repository.
- **Bilingual resources** — complete English (`values/strings.xml`) and Russian
  (`values-ru/strings.xml`) string sets with enforced key parity.
- **Aluro v2.1 icon** — adaptive graphite/cyan launcher icon with generated PNG
  fallbacks for every density, plus the bundled Inter font family.
- **Plain-JVM test suite** — five suites and 2,599 assertions covering the
  engine, sensor reader, service policy, layout profiles, resources, manifest
  and status presentation. No JUnit, Gradle or emulator required.
- **Open-source documentation** — English and Russian READMEs, CONTRIBUTING,
  SECURITY, CHANGELOG, issue templates for bugs and device reports, and a
  documented privacy audit of the repository and its git history.

### Fixed

The following behaviours of the legacy closed-source prototype were corrected:

- A manual ON/OFF command issued while the service was cold now always starts
  the tick loop, so the 15-minute timer and overheat protection stay active.
- Stopping the service now sends an explicit OFF (when configured), cancels the
  alert notification and releases the Binder instead of leaving a stale state.
- Negative cold-start temperatures are no longer discarded as invalid.
- Emergency overheat is evaluated **before** the manual override, so a manual
  OFF can no longer suppress forced cooling.
- Configurations with `off ≥ on` or `off ≥ emergency` are rejected instead of
  producing a permanent on/off cycle at high temperature.
- When a manual timer expires, the engine returns to the previous mode instead
  of silently enabling AUTO.
- All thermal and Binder I/O moved off the main thread; UI reads a single
  smoothed value.
- Connection loss to the system service now resets the state, unlinks Binder
  death recipients and reconnects with exponential backoff.
- Alert notifications are cancelled on stop, ACC-off and recovery instead of
  staying in the shade forever.

### Security

- The manifest requests exactly two permissions — `FOREGROUND_SERVICE` and
  `RECEIVE_BOOT_COMPLETED` — and deliberately omits `INTERNET`,
  `ACCESS_NETWORK_STATE`, location permissions and `sharedUserId`.
- No analytics, telemetry, crash reporting, ads or auto-update mechanism. The
  APK contains no network code.
- `android:allowBackup="false"`; settings live in a private `SharedPreferences`
  file only.
- All `PendingIntent`s use `FLAG_IMMUTABLE`; the exported headless activity
  accepts only START and the two manual controls and downgrades everything else
  to START.
- Widget preset changes are delivered to a dedicated non-exported
  `WidgetActionReceiver` through an immutable `PendingIntent`. The exported
  `FanWidgetProvider` handles only the system widget lifecycle, so another
  application cannot change the user's preset by broadcasting to it.
- Release keystores, `.env` credentials and APKs are excluded from git; the
  build refuses to fall back to a debug key silently when a release keystore is
  present but its credentials are missing.
- Threshold and timing inputs are validated and clamped both in the settings
  layer and in the engine constructor.
- Full repository and git-history privacy audit documented in
  [`docs/PRIVACY-AUDIT.md`](docs/PRIVACY-AUDIT.md).

[Unreleased]: https://github.com/shcglv/aluro-fanctl/compare/v1.0.1...HEAD
[1.0.1]: https://github.com/shcglv/aluro-fanctl/releases/tag/v1.0.1
[1.0.0]: https://github.com/shcglv/aluro-fanctl/releases/tag/v1.0.0
