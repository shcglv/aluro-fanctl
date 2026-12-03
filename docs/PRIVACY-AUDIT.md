# Privacy audit — repository and git history

**Project:** Aluro Fan (`com.aluro.fanctl`)
**Audit date:** 2026-12-03
**Scope:** every file that will be published (tracked files plus the new and
modified files in this change) and the complete git history of `main`.
**Result:** **0 personal-data leaks, 0 secrets, 0 signing artifacts.**

This audit is part of the open-source packaging step and was repeated for
v1.0.1. It is intentionally reproducible: the commands and pattern classes are
listed below so the same checks can be rerun before every later release.

## Summary

| Check | Result |
| --- | --- |
| Files scanned (tracked + new, excluding build output) | 87 (18 binary) |
| Commits scanned (patches, messages, file lists) | 6 (`138ef8a`, `6224c6e`, `9e6497d`, `3cb9c2d`, `d758252`, `8a5226f`) |
| Personal paths / account names | 0 |
| Private network addresses | 0 |
| Personal vehicle / street names | 0 |
| Keys, tokens, passwords, `.env` contents | 0 |
| `.apk` / `.aab` / `.jks` / `.keystore` / `.p12` / `.pem` in history | 0 |
| Commit authors with a personal email | 0 |
| False positives reviewed and dismissed | 15 (2 credential patterns, 13 policy vocabulary) |
| Findings that required a fix | 0 |

`git ls-files --cached --others --exclude-standard` currently returns **88 index
entries**: the 87 files above plus the unstaged deletion of `README.ru.md`, which
has no content on disk and is therefore not scanned. Subtract that deletion (or
run the command after the commit that removes it) to reproduce the 87.

The "working tree" audited here is the complete F7 change that becomes commit 7
of `main`: the Russian `README.md`, the new English `README.en.md`, the deleted
`README.ru.md`, the new `docs/assets/app-icon.png`, the new
`tests/DocsAndBrandTest.java`, the brand cleanup in the sources, strings,
templates and documents, the `CHANGELOG.md` and `SECURITY.md` updates and the
`.gitignore` entry for the local roadmap.

## Method

The audit combines git-level queries with a byte-level scanner over the working
tree. Binary files (the Inter fonts, the launcher PNGs, the README icon and the
four sanitized screenshots) were scanned as raw bytes, not skipped.

### Git-level commands

| Command | What it answers |
| --- | --- |
| `git ls-files` | which files are tracked |
| `git ls-files --cached --others --exclude-standard` | tracked files **plus** new files that would be committed; ignored build output, local roadmaps and the agent coordination directory are excluded |
| `git log --all -p --full-history` | every patch of every commit (text diff, including added and removed lines) |
| `git log --all --format='%B'` | every commit message |
| `git log --all --name-only --pretty=format:` | every path that ever existed in a commit |
| `git show --stat <sha>` | per-commit summary, to confirm no unexpected binary was added |
| `git log --all --format='%h %an <%ae> \| %cn <%ce> \| %s'` | author and committer identity per commit |
| `git status --porcelain -uall` | uncommitted changes in the working tree |
| `git status --porcelain -uall --ignored` | ignored artifacts on disk |
| `git check-ignore -v <path>` | confirms the published images and the new documents are **not** ignored |
| `git remote -v`, `git worktree list` | the configured remote and worktrees |
| `git grep --untracked -n -i -- "<term>"` | repository-wide brand audit over tracked and new files |

### Content scanner

Every candidate file was read as bytes. Binary files were decoded with a
single-byte Latin-1 view so raw UTF-8/UTF-16 fragments would still match; text
files were read as UTF-8. Each file was tested against these pattern classes:

| Pattern class | Why |
| --- | --- |
| absolute Windows user-profile paths | would disclose the local account name |
| POSIX home-directory paths | same, for contributors on Linux/macOS |
| the local Windows account name (case-insensitive, with a negative lookahead for the public handle) | the strongest personal identifier in a local project |
| RFC 1918 private address ranges (`192.168/16`, `10/8`, `172.16/12`) | home/office LAN addresses must never be published |
| private-key blocks | `BEGIN … PRIVATE KEY` markers |
| provider token formats | AWS access key id, GitHub tokens, Slack tokens, OpenAI-style keys, Google API keys |
| credential assignments | `password` / `secret` / `token` / `api_key` followed by a literal-looking value |
| personal vehicle / street vocabulary | car brand names and street/avenue words that would hint at a private vehicle or location |
| signing and build artifact extensions | `.apk`, `.aab`, `.idsig`, `.jks`, `.keystore`, `.p12`, `.pem`, `.env`, `.dex`, `.class`, `.jar` |

The local account name is **not reproduced in this document**: printing the
pattern would itself publish the identifier it protects against. The check is
performed by the maintainer locally with a pattern built from the environment,
and the result is recorded above.

The public GitHub handle used for the project is deliberately allowed. It
appears only in the repository URL, the commit identity and the security
contact; the scanner uses a negative lookahead so the public handle is not
confused with the local account name.

## Findings

Fifteen matches were produced and all of them are false positives in source or
policy text. They are recorded here rather than silently ignored.

| File and line | Why it matched | Verdict |
| --- | --- | --- |
| `app/src/com/aluro/fanctl/TempReader.java:409` | a `for`-each loop whose iterator variable is named like a credential field (`for (String … : …)`) | false positive — a loop variable, no value |
| `tools/build-fanctl.ps1:616` | an assignment of a freshly generated random string to a variable whose name contains the word "secret" | false positive — the variable holds output of a cryptographic generator, never a hard-coded secret |
| `CONTRIBUTING.md:24` and several lines of this audit | the contributor privacy rules and this document itself name the forbidden-content vocabulary classes (the words for private vehicles and street names) | false positive — the policy describes what must not be published |

The two source lines also appear in the patch text of `git log -p`; the history
scan found no other match in any commit, message or file list. No match was
found for personal paths, the local account name, private addresses, keys,
tokens or artifact paths.

Nothing was removed or rewritten because there was nothing to remove. The git
history was **not** rewritten, no commit was amended and no force-push was
performed.

## Authorship

All six commits use the same public identity for author and committer:

```text
138ef8a Aluro Fan <shcglv@users.noreply.github.com>
6224c6e Aluro Fan <shcglv@users.noreply.github.com>
9e6497d Aluro Fan <shcglv@users.noreply.github.com>
3cb9c2d Aluro Fan <shcglv@users.noreply.github.com>
d758252 Aluro Fan <shcglv@users.noreply.github.com>
8a5226f Aluro Fan <shcglv@users.noreply.github.com>
```

No personal email address, machine name or work account appears in the log. The
repository has one remote (`origin`, the public GitHub repository) and a single
worktree at audit time.

Commit messages are conventional (`feat(f1)` … `feat(f6)`, `docs(f4)`) and
contain no device names, locations, ticket numbers or personal data.

## History file-list check

Every path that ever existed in a commit — 85 unique paths — was filtered for
build and signing artifacts (`.apk`, `.aab`, `.idsig`, `.dex`, `.class`, `.jar`,
`.jks`, `.keystore`, `.p12`, `.pem`, `.env`). The filter returned **no
entries**. The only binary assets in history are:

- the three Inter font files and the ten launcher PNGs introduced by
  `138ef8a`;
- the four sanitized screenshots introduced by `d758252`.

All of them were byte-scanned and contain no personal paths. The README icon
`docs/assets/app-icon.png` is new in this change and is audited in the next
section; it enters history with commit 7.

Build output present on disk (`build/`, `out/`) is ignored by `.gitignore` and
was never staged. The release keystore and its credentials live outside the
repository, under the user profile, and are not reachable from any commit.

## Legacy automation action strings in history

The released commits `138ef8a` … `8a5226f` still contain the previous external
automation action strings in `app/src/com/aluro/fanctl/ServicePolicy.java` (and
the matching references in the older README and CHANGELOG text). The F7 change
renames them to `com.aluro.fanctl.action.ACC_OFF` / `ACC_ON` and documents the
rename as breaking in `CHANGELOG.md`.

These strings are a protocol namespace, not a secret and not personal data, so
they are not a leak. They do remain visible in the public git history of the
earlier commits. That history was **not** rewritten: no `filter-repo`, no
amended commit, no force-push. Rewriting published history is an owner decision
and is out of scope for a documentation release; the working tree, the release
notes and the current README no longer mention the old namespace.

## Image assets

### README icon (new in F7)

| File | Bytes | Dimensions | Chunks | Metadata |
| --- | ---: | --- | --- | --- |
| `docs/assets/app-icon.png` | 23,646 | 192×192 | `IHDR, IDAT, IEND` | none |

The icon was derived from `app/res/mipmap-xxxhdpi/ic_launcher.png` by keeping
the exact `IHDR`/`IDAT`/`IEND` payload and dropping the source's `sRGB`, `gAMA`
and `pHYs` ancillary chunks. The result has no `tEXt`, `iTXt`, `zTXt`, `eXIf`,
`iCCP` or `pHYs` chunk, so it carries no author, device, software, colour-profile
or timestamp metadata. `git check-ignore` confirms it is not ignored and can be
committed.

### Screenshot audit (F5 live validation, published in `d758252`)

Four sanitized screenshots were captured on the FYT UIS7862 test head unit and
are part of the v1.0.0 documentation. They are tracked since commit `d758252`.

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

- The PNG chunk sequence is `IHDR, sRGB, gAMA, pHYs, IDAT..., IEND` (`overview`,
  `settings` and `system` contain two `IDAT` chunks). There are **no `tEXt`,
  `iTXt`, `zTXt` or `eXIf` chunks**, so no EXIF, author, device, software or
  timestamp metadata is embedded. `sRGB`/`gAMA`/`pHYs` are colour and pixel
  density hints only and contain no personal data.
- An ASCII scan of the raw bytes found no local account name, Windows profile
  path, private IP address, vehicle or street string.
- The UI language is Russian because the head unit locale is `ru-RU`; this is
  intentional and contains no personal data.

The four files produced no findings. `git check-ignore` confirms they are not
ignored; they were committed with the v1.0.0 documentation and are reused in
the README header grid.

## `.gitignore` coverage

| Item | Coverage | Note |
| --- | --- | --- |
| APK/AAB and signing artifacts | ignored (`*.apk`, `*.aab`, `*.idsig`) | build output only |
| JKS / keystore / PKCS#12 / PEM | ignored | never created inside the repo by the build |
| `.env` and `.env.*` | ignored | credentials live next to the external keystore |
| `build/`, `out/` | ignored | reproducible output |
| `docs/screenshots/*.png` | **not ignored** | verified with `git check-ignore`; the four sanitized screenshots are published with the release |
| `docs/assets/app-icon.png` | **not ignored** | verified with `git check-ignore`; the metadata-free icon is part of the README header |
| Local planning notes | ignored | `/ROADMAP_FANCTL.md` and `/ROADMAP_V1_0_1.md` are local-only planning files with machine-specific paths; they are not part of the repository and are excluded so an accidental `git add -A` cannot publish them |
| Agent coordination state | ignored | `.agents/` holds local claims, handoffs and the release-notes draft |

## Residual risks and follow-up

1. **History is immutable by policy.** No leak exists today, so no history
   rewrite is needed or performed. If a leak is ever found in an old commit, the
   remediation requires rewriting history (`git filter-repo`) and a force-push;
   that is an owner decision and must not be done unilaterally.
2. **Legacy action strings stay visible in old commits.** They are a protocol
   namespace, not a secret; the rename is handled forward in commit 7 and in the
   v1.0.1 release notes instead of rewriting history.
3. **Final gate before publication.** The working tree audited here becomes
   commit 7. After it is committed, the same commands should be repeated on that
   commit and the result recorded. This is a publication gate, not pending
   sanitization: the images require no further cropping or redaction.
4. **Device reports are user content.** Logs and screenshots attached to GitHub
   issues are outside this repository; the issue templates ask contributors to
   sanitize them before attaching.

## Reproduction notes

The scan is intentionally simple and dependency-free. A maintainer can repeat it
with PowerShell 5.1:

```powershell
# Candidate files: tracked + new, minus ignored build output and local notes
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

# Published images are not ignored
git check-ignore -v docs/screenshots/overview-ru.png docs/screenshots/sensors-ru.png `
  docs/screenshots/settings-ru.png docs/screenshots/system-ru.png docs/assets/app-icon.png
```

For the content scan, apply the pattern classes listed above to every candidate
file, reading binaries as raw bytes. A match is only a finding after manual
review: generated values, loop variables and the policy text itself can look
like credentials or personal data without being either, as the fifteen false
positives above show.

The brand audit for the public texts (no legacy product names, no legacy device
words, honest validation statements, a single test-environment firmware
mention) is enforced on every test run by `tests/DocsAndBrandTest.java`; its
needles are assembled at runtime so the test source itself stays clean for the
repository grep.
