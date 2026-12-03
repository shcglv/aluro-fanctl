# Privacy audit — repository and git history

**Project:** Aluro Fan (`com.aluro.fanctl`)
**Audit date:** 2026-12-03
**Scope:** every file that will be published (tracked files plus the new and
modified files in this change) and the complete git history of `main`.
**Result:** **0 personal-data leaks, 0 secrets, 0 signing artifacts.**

This audit is part of the open-source packaging step. It is intentionally
reproducible: the commands and pattern classes are listed below so the same
checks can be repeated before the public release and before every later release.

## Summary

| Check | Result |
| --- | --- |
| Files scanned (tracked + new, excluding build output) | 83 (17 binary) |
| Commits scanned (patches, messages, file lists) | 3 (`138ef8a`, `6224c6e`, `9e6497d`) |
| Personal paths / account names | 0 |
| Private network addresses | 0 |
| Personal vehicle / street names | 0 |
| Keys, tokens, passwords, `.env` contents | 0 |
| `.apk` / `.aab` / `.jks` / `.keystore` / `.p12` / `.pem` in history | 0 |
| Commit authors with a personal email | 0 |
| False positives reviewed and dismissed | 2 |
| Findings that required a fix | 0 |

## Method

The audit combines git-level queries with a byte-level scanner over the working
tree. Binary files (the Inter fonts, the launcher PNGs and the four sanitized
screenshots) were scanned as raw bytes, not skipped.

### Git-level commands

| Command | What it answers |
| --- | --- |
| `git ls-files` | which files are tracked |
| `git ls-files --cached --others --exclude-standard` | tracked files **plus** new files that would be committed |
| `git log --all -p --full-history` | every patch of every commit (text diff, including added and removed lines) |
| `git log --all --format=%B` | every commit message |
| `git log --all --name-only --pretty=format:` | every path that ever existed in a commit |
| `git show --stat <sha>` | per-commit summary, to confirm no unexpected binary was added |
| `git log --all --format='%h %an <%ae> | %cn <%ce> | %s'` | author and committer identity per commit |
| `git status --porcelain -uall --ignored` | uncommitted and ignored artifacts on disk |
| `git check-ignore -v docs/screenshots/overview-ru.png` | screenshots are **not** ignored and can be committed later |
| `git remote -v`, `git worktree list` | no unexpected remote or worktree |

### Content scanner

Every candidate file was read as bytes. Binary files were decoded with a
single-byte Latin-1 view so raw UTF-8/UTF-16 fragments would still match;
text files were read as UTF-8. Each file was tested against these pattern
classes:

| Pattern class | Why |
| --- | --- |
| absolute Windows user-profile paths | would disclose the local account name |
| POSIX home-directory paths | same, for contributors on Linux/macOS |
| the local Windows account name (case-insensitive) | the strongest personal identifier in a local project |
| RFC 1918 private address ranges (`192.168/16`, `10/8`, `172.16/12`) | home/office LAN addresses must never be published |
| private-key blocks | `BEGIN … PRIVATE KEY` markers |
| provider token formats | AWS access key id, GitHub tokens, Slack tokens, OpenAI-style keys, Google API keys |
| credential assignments | `password` / `secret` / `token` / `api_key` followed by a literal-looking value |
| personal vehicle / street vocabulary | car brand names and street/avenue words that would hint at a private vehicle or location |

The local account name is **not reproduced in this document**: printing the
pattern would itself publish the identifier it protects against. The check is
performed by the maintainer locally with a pattern built from the environment,
and the result is recorded above.

The public GitHub handle used for the project is deliberately allowed. It
appears only in the repository URL, the commit identity and the security
contact; the scanner uses a negative lookahead so the public handle is not
confused with the local account name.

## Findings

Two matches were produced and both are false positives in source code. They are
recorded here rather than silently ignored.

| File and line | Why it matched | Verdict |
| --- | --- | --- |
| `app/src/com/aluro/fanctl/TempReader.java:409` | a `for`-each loop whose iterator variable is named like a credential field (`for (String … : …)`) | false positive — a loop variable, no value |
| `tools/build-fanctl.ps1:616` | an assignment of a freshly generated random string to a variable whose name contains the word "secret" | false positive — the variable holds output of a cryptographic generator, never a hard-coded secret |

The same two source lines appear in the patch text of `git log -p`; no other
match exists in any commit, message or file list.

Nothing was removed or rewritten because there was nothing to remove. The git
history was **not** rewritten, no commit was amended and no force-push was
performed.

## Authorship

All three commits use the same public identity for author and committer:

```text
138ef8a Aluro Fan <shcglv@users.noreply.github.com>
6224c6e Aluro Fan <shcglv@users.noreply.github.com>
9e6497d Aluro Fan <shcglv@users.noreply.github.com>
```

No personal email address, machine name or work account appears in the log. The
repository has no remote configured at audit time and a single worktree.

Commit messages are conventional (`feat(f1)`, `feat(f2)`, `feat(f3)`) and
contain no device names, locations, ticket numbers or personal data.

## History file-list check

Every path that ever existed in a commit was filtered for build and signing
artifacts (`.apk`, `.aab`, `.idsig`, `.dex`, `.class`, `.jar`, `.jks`,
`.keystore`, `.p12`, `.pem`, `.env`). The filter returned **no entries**. The
only binary assets in history are the three Inter font files and the ten
launcher PNGs introduced by `138ef8a`; they were byte-scanned and contain no
personal paths.

Build output present on disk (`build/`, `out/`) is ignored by `.gitignore` and
was never staged. The release keystore and its credentials live outside the
repository, under the user profile, and are not reachable from any commit.

## Screenshot audit (F5 live validation)

Four sanitized screenshots were captured on the FYT UIS7862 test head unit and
are part of the v1.0.0 documentation. At audit time they are untracked (`??` in
`git status`), so the audit was performed **before** the commit that will
publish them.

| File | Bytes | Dimensions | Content |
| --- | ---: | --- | --- |
| `docs/screenshots/overview-ru.png` | 67,600 | 1024×534 | Overview, fan state, temperature, graph, presets |
| `docs/screenshots/sensors-ru.png` | 59,565 | 1024×534 | Sensor list with priority/battery badges |
| `docs/screenshots/settings-ru.png` | 70,497 | 1024×534 | Thresholds and timings |
| `docs/screenshots/system-ru.png` | 66,850 | 1024×534 | Binder link, `0x3f7` state, fan test |

Capture and crop:

- Raw frames were taken with `adb shell screencap -p /sdcard/...` followed by
  `adb pull`; stdout redirection was not used, so no PNG was damaged.
- The display is 1024×600; the FYT `NavigationBar` occupies the bottom 66 px.
  Every published file is an exact 1024×534 crop of the application window, so
  the system bar with clock, media title and status icons is **not present**.
- Third-party overlays inside the frame (`air.StrelkaHUDFREE` speed/volume HUD
  and the `com.aluro.auto` voltage badge) were temporarily hidden with
  `appops set <pkg> SYSTEM_ALERT_WINDOW ignore` during capture and restored to
  `allow` immediately afterwards. No overlay pixels are part of the files.

Visual review of all four files confirmed: no system bar, clock, media or music
title, navigation map, street names, route track, voice assistant, floating
widget, notification, microphone indicator or other personal data. Only the
application window is shown; headings are not clipped.

Byte-level review:

- The PNG chunk sequence is `IHDR, sRGB, gAMA, pHYs, IDAT..., IEND`. There are
  **no `tEXt`, `iTXt`, `zTXt` or `eXIf` chunks**, so no EXIF, author, device,
  software or timestamp metadata is embedded.
- An ASCII scan of the raw bytes found no local account name, Windows profile
  path, private IP address, vehicle or street string.
- The UI language is Russian because the head unit locale is `ru-RU`; this is
  intentional and contains no personal data.

The four files produced no findings. `git check-ignore` confirms they are not
ignored, so they can be committed with the release documentation.

## `.gitignore` coverage

| Item | Coverage | Note |
| --- | --- | --- |
| APK/AAB and signing artifacts | ignored (`*.apk`, `*.aab`, `*.idsig`) | build output only |
| JKS / keystore / PKCS#12 / PEM | ignored | never created inside the repo by the build |
| `.env` and `.env.*` | ignored | credentials live next to the external keystore |
| `build/`, `out/` | ignored | reproducible output |
| `docs/screenshots/*.png` | **not ignored** | verified with `git check-ignore`; the four sanitized screenshots are present and committable for the v1.0.0 release |
| Local planning notes | ignored | `/ROADMAP_FANCTL.md` is a local-only planning file with machine-specific paths; it is not part of the repository and is excluded so an accidental `git add -A` cannot publish it |

## Residual risks and follow-up

1. **History is immutable by policy.** No leak exists today, so no history
   rewrite is needed or performed. If a leak is ever found in an old commit, the
   remediation requires rewriting history (`git filter-repo`) and a force-push;
   that is an owner decision and must not be done unilaterally.
2. **Screenshots were audited before commit.** The four files in
   `docs/screenshots/` are covered by the screenshot audit above: cropped to the
   application window, no system bar, no third-party overlays and no personal
   data. They are still untracked at audit time; the maintainer must ensure the
   release commit stages exactly these four files and no extra image.
3. **Final gate before publication.** The working tree, including the four
   screenshots, has been audited. After the F5 changes are committed, the
   orchestrator should repeat the same commands on that commit and record the
   result. This is a publication gate, not pending screenshot sanitization: the
   images themselves require no further cropping or redaction.
4. **Device reports are user content.** Logs and screenshots attached to GitHub
   issues are outside this repository; the issue templates ask contributors to
   sanitize them before attaching.

## Reproduction notes

The scan is intentionally simple and dependency-free. A maintainer can repeat it
with PowerShell 5.1:

```powershell
# Candidate files: tracked + new, minus ignored build output
$files = @(git ls-files --cached --others --exclude-standard)

# History: patches, messages and every path ever committed
git log --all -p --full-history | Out-String
git log --all --format='%B' | Out-String
git log --all --name-only --pretty=format: | Sort-Object -Unique

# Signing/build artifacts anywhere in history
git log --all --name-only --pretty=format: |
  Select-String -Pattern '\.(apk|aab|jks|keystore|p12|pem|env|idsig|dex|class|jar)$'

# Artifacts on disk that are ignored but must never be staged
git status --porcelain -uall --ignored
```

For the content scan, apply the pattern classes listed above to every candidate
file, reading binaries as raw bytes. A match is only a finding after manual
review: generated values and identifiers in code can look like credentials
without being one, as the two false positives above show.
