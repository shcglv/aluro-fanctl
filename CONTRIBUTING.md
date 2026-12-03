# Contributing to Aluro Fan

Thanks for taking the time to improve Aluro Fan. This project controls hardware
that physically cools a head unit, so the bar for safety, honesty and privacy is
higher than for a typical UI app.

## Non-negotiable ground rules

1. **No new permissions.** The manifest must request only
   `FOREGROUND_SERVICE` and `RECEIVE_BOOT_COMPLETED`. `INTERNET`,
   `ACCESS_NETWORK_STATE`, any location permission, `WAKE_LOCK`,
   `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and `sharedUserId` are forbidden.
   `tests/BuildInfoTest` and `tests/FanCoreTest` enforce this and will fail the
   build if the rule is broken.
2. **No network code and no network dependencies.** No HTTP client, no
   analytics, no crash reporting, no ads, no remote config, no auto-updater.
3. **No new runtime dependencies.** No Gradle, no AndroidX, no third-party Java
   libraries, no bundled SDKs. The app is plain Java 8 against the Android
   framework. The only third-party assets are the Inter font files, documented
   in `THIRD_PARTY_NOTICES.md`.
4. **Java 8 language level.** The build uses `javac --release 8`. Do not use
   APIs from newer Android versions; `minSdk` is 29.
5. **No personal data in the repository.** No absolute Windows user paths, no
   account names, no private IP addresses, no personal vehicle/street names, no
   keys, tokens or passwords. Use `$env:USERPROFILE` / `%USERPROFILE%` or
   relative paths in scripts and documentation.
6. **No binary artifacts in git.** APKs, AABs, JKS/keystore files, `.env` files,
   `.dex`, `.class` and build output stay out. See `.gitignore`.
7. **All user-visible text lives in resources.** Add every new label to
   **both** `app/res/values/strings.xml` (English) and
   `app/res/values-ru/strings.xml` (Russian). Hard-coded English or Russian
   strings in Java are rejected by `tests/FanUiAndLayoutTest`.
8. **Safety rules are tested, not assumed.** Any change to thresholds, timing,
   emergency handling, watchdog or manual-mode semantics needs a test in
   `tests/FanCoreTest`.
9. **Do not rewrite published git history.** No force-push to `main`, no
   rebasing of released tags.

## Development setup

Requirements are the same as for a release build:

- JDK 23 or newer (sources still compile with `--release 8`).
- Android SDK with platform `android-33` and build-tools `34.0.0` (`aapt2`,
  `d8`, `zipalign`, `apksigner`).
- Windows PowerShell 5.1 or newer.

Point the environment at your SDK — never at a hard-coded path:

```powershell
$env:ANDROID_HOME = Join-Path $env:USERPROFILE 'AppData\Local\Android\Sdk'
```

`ANDROID_SDK_ROOT` is accepted as a fallback.

## Build and test

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-fanctl.ps1
powershell -NoProfile -ExecutionPolicy Bypass -File tests\run-tests.ps1
```

- Build output: `out\com.aluro.fanctl.apk` (v2 + v3 signed).
- The test runner compiles app sources and tests from scratch, generates
  `R.java` through `aapt2`, and exits non-zero if any suite fails.
- Both scripts are safe to run repeatedly; they clean their own `build\`
  intermediates.

Signing for local builds works out of the box: if no release keystore exists,
the build script creates a throwaway debug key under `build\` and warns loudly.
Never distribute such an APK. Maintainers sign releases with a keystore outside
the repository (`ALURO_FANCTL_KEYSTORE` plus a `.env` file); see the README.

**ADB is not used by the build or test scripts.** A maintainer may use it for a
live device check, but never commit device dumps that contain account names,
serial numbers, IP addresses or personal files.

## Project map

| Path | Purpose |
| --- | --- |
| `app/AndroidManifest.xml` | components and the two allowed permissions |
| `app/src/com/aluro/fanctl/FanControllerEngine.java` | pure decision state machine (no Android imports) |
| `app/src/com/aluro/fanctl/TempReader.java` | sysfs thermal-zone reader and classification |
| `app/src/com/aluro/fanctl/ServicePolicy.java` | pure lifecycle/ACC decision mapping |
| `app/src/com/aluro/fanctl/MsIpc.java` | Binder client for `com.syu.ms` and `0x3f7` feedback |
| `app/src/com/aluro/fanctl/FanService.java` | foreground service, tick loop, notifications |
| `app/src/com/aluro/fanctl/MainActivity.java` | four-section adaptive UI |
| `app/src/com/aluro/fanctl/LayoutProfile.java` | pure responsive layout policy |
| `app/src/com/aluro/fanctl/GraphView.java`, `SessionStats.java` | session graph and time-weighted statistics |
| `app/src/com/aluro/fanctl/Prefs.java` | validated `SharedPreferences` access |
| `app/src/com/aluro/fanctl/FanWidgetProvider.java`, `WidgetActionReceiver.java` | widget rendering, plus the non-exported widget-action receiver |
| `app/res/values*/strings.xml` | EN and RU resources (keys must match) |
| `tools/build-fanctl.ps1` | Gradle-free build and signing |
| `tests/` | plain-JVM suites and `run-tests.ps1` |
| `docs/` | privacy audit and, with the release, sanitized screenshots |

## Code style

- Java 8, four-space indent, braces on the same line, no wildcard imports.
- Prefer small pure classes with no Android imports when the logic can be
  tested on a JVM. `FanControllerEngine`, `TempReader`, `ServicePolicy`,
  `LayoutProfile` and `SessionStats` exist for exactly that reason.
- Keep all file and Binder I/O on a background thread. The UI thread must never
  touch `/sys` or a remote Binder.
- All logging goes through `android.util.Log` with the existing tags; never log
  personal data.
- Validate inputs at the boundary and throw `IllegalArgumentException` for
  programmer errors, exactly like the existing constructors do.
- Comments explain *why*, not *what*. Keep Javadoc on public types honest and
  up to date.
- No emoji in source or resource strings; the UI is a driving interface.

## Adding a test

The runner discovers any `tests/*.java` class with
`public static void main(String[])`; a non-zero exit code is a failure. Follow
the existing style:

- use `checkEquals` / `checkTrue` helpers and a `checks` counter;
- print `ClassName: <n> checks passed` at the end;
- build fake sysfs trees in a temporary directory instead of touching the real
  device;
- never depend on system time — inject `FanControllerEngine.Clock`.

## Privacy rules for contributors

Before you push, check that your change does not contain:

- absolute paths that include a Windows account name — use
  `$env:USERPROFILE` or relative paths;
- names or handles of private individuals, personal vehicles, streets or
  locations;
- private network addresses, device serial numbers or VINs;
- API keys, tokens, passwords, signing material or `.env` contents;
- APK, JKS, keystore or `.dex` files;
- unsanitized screenshots (crop to the app window; remove the system bar,
  navigation, overlays, music widgets and any personal information).

Screenshots belong in `docs/screenshots/` and must be published only after the
sanitization checklist in `docs/PRIVACY-AUDIT.md` is satisfied.

## Commit and pull-request conventions

- One logical change per pull request; keep the diff reviewable.
- Commit messages: `type(scope): short imperative summary`, for example
  `fix(engine): keep minOff after manual reset` or `docs(readme): explain 0x3f7`.
  Common types: `feat`, `fix`, `test`, `docs`, `build`, `refactor`, `chore`.
- Reference the issue number in the body when one exists.
- Do not mix formatting-only churn with behaviour changes.

## Pull-request checklist

Copy this into the PR description and tick every line:

- [ ] `tests\run-tests.ps1` passes locally (all suites, exit code 0).
- [ ] `tools\build-fanctl.ps1` produces a v2 + v3 signed APK (exit code 0).
- [ ] No new permissions, no network code, no new dependencies.
- [ ] New user-visible strings exist in both `values/strings.xml` and
      `values-ru/strings.xml`.
- [ ] Safety-relevant behaviour is covered by a test (engine, policy, sensors).
- [ ] I/O is still off the main thread; no blocking Binder calls from the UI.
- [ ] No personal paths, secrets, APKs, keystores or unsanitized screenshots.
- [ ] Documentation updated when behaviour or limits change (README,
      CHANGELOG, SECURITY if the attack surface changes).
- [ ] Commit messages follow the convention and history is not rewritten.

## Reporting device-specific problems

FYT firmware differs between vendors, so device reports are especially valuable:

- **Reproducible bug in the app** — use the
  [bug report template](.github/ISSUE_TEMPLATE/bug_report.md).
- **New head unit, unknown thermal zones or unknown `0x3f7` support** — use the
  [device report template](.github/ISSUE_TEMPLATE/device_report.md). It asks for
  the thermal zone list, the System screen values and a screenshot of the
  Sensors screen.

Please sanitize logs and screenshots before attaching them. `logcat` can contain
account names, file paths and device identifiers from other apps.

## Security issues

Do **not** open a public issue for a vulnerability. Follow
[`SECURITY.md`](SECURITY.md) and use GitHub Security Advisories.

## License

By contributing you agree that your contribution is licensed under the MIT
License, the same terms as the rest of the project (see `LICENSE`).
