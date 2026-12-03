# Security Policy

## Supported versions

| Version | Supported | Notes |
| --- | --- | --- |
| `1.0.x` | Yes | current release line, security fixes land here |
| `< 1.0` | No | pre-release prototypes, do not use |

Only builds published on the
[GitHub Releases page](https://github.com/shcglv/aluro-fanctl/releases) are
supported. Self-built APKs are welcome, but they are signed with a different
key and are your own responsibility.

## Reporting a vulnerability

**Please do not open a public issue for a security problem.** Use GitHub's
private vulnerability reporting:

<https://github.com/shcglv/aluro-fanctl/security/advisories/new>

That channel is private between you and the maintainer. No personal email
address is published or required.

A useful report includes:

- affected version (`Aluro Fan → System → About`) and Android/FYT firmware
  version;
- a clear description of the impact and the attack path;
- reproduction steps or a proof of concept, if you have one;
- any suggested fix or mitigation;
- whether you want to be credited in the advisory (a public handle only —
  never send personal documents or account credentials).

What to expect: an acknowledgement as soon as possible, an honest assessment of
whether the report is in scope, and a coordinated fix plus advisory when it is.
This is a volunteer, single-maintainer project — there is no bug bounty and no
guaranteed response time, but security reports are not ignored.

Please give the project a reasonable window to ship a fix before public
disclosure.

## Attack surface

Aluro Fan is a local-only application. The relevant facts:

- **No network access.** The manifest does not request `INTERNET` or
  `ACCESS_NETWORK_STATE`, and the codebase contains no HTTP, socket, WebView or
  dynamic-code-loading code. There is no remote endpoint to attack, no update
  channel, no telemetry and no crash uploader.
- **Two permissions only:** `FOREGROUND_SERVICE` and `RECEIVE_BOOT_COMPLETED`.
  No location, storage, contacts, SMS, overlay, accessibility or battery-
  optimisation permissions.
- **No `sharedUserId`, no debuggable release builds, and backups are
  disabled.** `android:allowBackup="false"` keeps the private preferences out of
  cloud backups.
- **All data is local.** Settings, selected thermal zones and the in-memory
  session history live in a private `SharedPreferences` file (`fanctl`) and
  RAM. Nothing is exported or transmitted.

### Exported components

Android requires an explicit `android:exported` value. Every component of the
app is listed below together with what it accepts and whether it is exported:

| Component | Exported | Intent filter | What it does / protection |
| --- | --- | --- | --- |
| `MainActivity` | yes | `MAIN` / `LAUNCHER` | the normal UI; no custom actions, no intent extras are trusted |
| `BootReceiver` | yes | `BOOT_COMPLETED` | starts the foreground service **only** if the user enabled AUTO; ignores every other action; all failures are swallowed |
| `FanWidgetProvider` | yes | `APPWIDGET_UPDATE` | home-screen widget lifecycle only (update, resize, delete, restore); it does **not** handle app-specific actions and only uses immutable `PendingIntent`s |
| `WidgetActionReceiver` | **no** | — | the widget's preset-cycle action only, delivered by an immutable `PendingIntent` created by this app (same-UID delivery); not directly addressable by arbitrary apps — only the widget host can fire that click `PendingIntent` |
| `HeadlessActivity` | yes | none (explicit intent only) | invisible entry point for external automation apps; **allowlisted** — only START, MANUAL_ON and MANUAL_OFF are honoured, everything else (STOP, TEST_5S, ACC events) is downgraded to START |
| `FanService` | **no** | — | the foreground service is not exported and cannot be started by other apps |

All components, exported or not, are listed above. The widget action is
deliberately split from the provider: changing the preset must never be possible
through a component that the system has to export. The click `PendingIntent`
has an explicit component and `FLAG_IMMUTABLE`, so the widget host can fire it
but cannot retarget or rewrite it. The host is trusted to deliver the user's tap,
which is the same trust boundary every home-screen widget relies on; a hostile
host could fire the click without a tap, and the impact is limited to cycling
the preset. Because a `PendingIntent` is sent with the identity of the app that
created it, the non-exported receiver works on Android 10. Arbitrary apps cannot
send a direct broadcast to `WidgetActionReceiver`, and sending the same action
directly to `FanWidgetProvider` only reaches an unhandled lifecycle broadcast and
cannot change a preset.

The headless allowlist is enforced by a pure function
(`ServicePolicy.headlessAction`) and covered by tests, so a third-party app
cannot use the exported activity to force a fan state change beyond the two
documented manual controls or to stop the service.

### Binder interaction

- The app is a **client** of the stock FYT service `com.syu.ms`. It binds with
  an explicit package and sends a fixed command: an interface token, the
  configured module/command ids (defaults `4` / `7`) and an `int[]` of `0` or
  `1`. No application payload strings, file descriptors or parcelable payloads
  are sent; only the fixed Binder interface token (a protocol identifier) and
  empty arrays.
- The `0x3f7` feedback callback is a plain `Binder` that reads only an `int[]`
  / `float[]` payload and compares the first value to `0` or `1`. Every parse
  failure is caught; a malformed callback cannot crash the app or change state
  outside the fan flag.
- Connection loss is handled with Binder death recipients, a state reset and
  bounded reconnect backoff. A hostile or broken `ms` build can at worst make
  the app show "no connection" — it cannot make the app execute code.

### Input handling and crash safety

- Thresholds, timings, module/command ids and manual duration are validated and
  clamped in `Prefs`, and the engine constructor rejects invalid combinations
  (`off > on - 4`, `off >= emergency`).
- Thermal-zone parsing accepts only finite numbers in `−40…+150 °C`; everything
  else is classified `INVALID` and never changes the fan state.
- All sysfs and Binder work runs on a background thread; exceptions are caught
  per operation so a vendor kernel quirk degrades the feature instead of
  crashing the foreground service.
- All `PendingIntent`s use `FLAG_IMMUTABLE`.

### Signing material and secrets

- Release keystores and their `.env` credential files live **outside the
  repository** (`$env:ALURO_FANCTL_KEYSTORE`, default
  `$env:USERPROFILE\.aluro\aluro-fanctl-release.keystore`).
- `.gitignore` excludes `*.jks`, `*.keystore`, `*.p12`, `*.pem`, `.env*` and
  `*.apk`. The repository and its full history have been audited for these
  files — see [`docs/PRIVACY-AUDIT.md`](docs/PRIVACY-AUDIT.md).
- If a release keystore is present but its credentials are missing, the build
  **fails** instead of silently producing a debug-signed APK. The debug fallback
  exists only for machines without a release key and prints a loud warning; such
  APKs must not be distributed.
- A leaked signing key cannot be "rotated" for an already installed package in
  a way that preserves updates. Report it privately and do not publish the key.

## Out of scope

The following are not vulnerabilities in Aluro Fan:

- physical access to the head unit, or a rooted/modified system image;
- a malicious or buggy vendor `com.syu.ms` that ignores commands or reports
  false states (the app is designed to display this honestly);
- the stock fan switch cutting power to the fan;
- denial of service caused by uninstalling the app, clearing data or revoking
  permissions;
- the absence of `0x3f7` confirmation on firmware that does not implement it.

## Hardening advice for users

1. Download APKs and `SHA256SUMS.txt` only from the official
   [GitHub Releases page](https://github.com/shcglv/aluro-fanctl/releases).
2. Verify the checksum before installing.
3. Keep the head unit's ADB disabled when you are not using it.
4. Do not install builds signed by unknown keys over the official package.
5. Keep a copy of the stock fan application so you can roll back.
