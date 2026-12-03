# Changelog

All notable changes to Aluro Fan are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and
the project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

Artifacts for a version are published on the
[GitHub Releases page](https://github.com/shcglv/aluro-fanctl/releases). The
live-device validation notes for v1.0.0 are published together with that
release.

## [Unreleased]

Nothing yet. Work on the next version happens on `main` after the v1.0.0
release; see the issue tracker for planned changes.

## [1.0.0] — 2026-12-03

First public release. Open-source rewrite of the closed-source
`com.duduos.fanctl` prototype, built from scratch as a Gradle-free Java 8
application with no third-party runtime dependencies.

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
- **ACC and power lifecycle** — reacts to `ACTION_ACC_OFF` / `ACTION_ACC_ON`
  from Aluro Companion, `ACTION_SHUTDOWN` and `ACTION_SCREEN_ON`; optional
  fan-off on ignition off, or a 30-second cooldown that keeps cooling until
  power disappears.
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

[Unreleased]: https://github.com/shcglv/aluro-fanctl/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/shcglv/aluro-fanctl/releases/tag/v1.0.0
