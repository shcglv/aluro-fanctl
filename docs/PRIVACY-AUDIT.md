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
| Files scanned (tracked + new, excluding build output) | 79 (13 binary) |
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
tree. Binary files (fonts and PNG launcher icons) were scanned as raw bytes, not
skipped.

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

## `.gitignore` coverage

| Item | Coverage | Note |
| --- | --- | --- |
| APK/AAB and signing artifacts | ignored (`*.apk`, `*.aab`, `*.idsig`) | build output only |
| JKS / keystore / PKCS#12 / PEM | ignored | never created inside the repo by the build |
| `.env` and `.env.*` | ignored | credentials live next to the external keystore |
| `build/`, `out/` | ignored | reproducible output |
| `docs/screenshots/*.png` | **not ignored** | verified with `git check-ignore`; sanitized screenshots must be committable for the v1.0.0 release |
| Local planning notes | ignored | `/ROADMAP_FANCTL.md` is a local-only planning file with machine-specific paths; it is not part of the repository and is excluded so an accidental `git add -A` cannot publish it |

## Residual risks and follow-up

1. **History is immutable by policy.** No leak exists today, so no history
   rewrite is needed or performed. If a leak is ever found in an old commit, the
   remediation requires rewriting history (`git filter-repo`) and a force-push;
   that is an owner decision and must not be done unilaterally.
2. **Screenshots are the next risk surface.** The v1.0.0 release will add
   screenshots to `docs/screenshots/`. Before committing them, the maintainer
   must:
   - crop the head-unit system bar (music, clock, status icons);
   - confirm there are no overlays (navigation, voice assistant, floating
     widgets), no street names, no route tracks and no personal media;
   - check that no notification from another app is visible;
   - keep only the application window.
3. **Re-run before release.** The same commands must be repeated after the final
   F5 commit, including the new screenshots, and the result recorded in the
   release checklist.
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
