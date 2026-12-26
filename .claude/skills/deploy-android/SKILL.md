---
name: deploy-android
description: Deploy the Android app to the Play Store from this Mac. Runs pre-flight checks, creates a version tag, then builds and uploads the bundle with support/scripts/release-android.
user_invocable: true
---

# Deploy Android to Play Store

Orchestrate a release of the Android app. This creates a `v*` tag marking the release, then
`support/scripts/release-android` builds the signed bundle and uploads it to the Play Store Internal
track. Secrets come from the Keychain (`secret get shuttle2 <NAME>`); nothing on GitHub reacts to the tag.

## Steps

### 1. Pre-flight: Git status

Must be on `main`, clean, and in sync with remote.

```bash
# Must be on main
git branch --show-current

# No uncommitted changes
git diff --quiet && git diff --cached --quiet

# No untracked files (excluding known untracked dirs)
git ls-files --others --exclude-standard

# Fetch and verify local matches remote
git fetch origin main
LOCAL=$(git rev-parse HEAD)
REMOTE=$(git rev-parse origin/main)
# LOCAL must equal REMOTE — no unpushed or missing commits
```

**STOP if any check fails.** Tell the user what needs fixing:
- Wrong branch → `git checkout main`
- Uncommitted changes → commit or stash
- Local behind remote → `git pull origin main`
- Local ahead of remote → `git push origin main`

### 2. Pre-flight: Full verify (watermark)

Landings only run a light verify; the full one is recorded as a watermark. Before tagging, the
watermark must cover the commit being released:

```bash
support/scripts/full-verify.sh --covers "$(git rev-parse HEAD)"   # exit 0 = covered
```

It passes when the watermark is `HEAD`, or an ancestor of it with only the changelog files from
step 5 changed since. If it exits non-zero, run the full verify (one wait; takes a while):

```bash
detach start full-verify -- support/scripts/full-verify.sh "$(git rev-parse HEAD)"
detach wait full-verify
```

**STOP if it fails** — it files (or comments on) a `bug` issue naming the step; do not tag. Exit 3 means an
infrastructure problem (lock, worktree, `local.properties`), not a test failure: fix it and rerun.

### 3. Release smoke (blocks the upload)

`release-android` runs `support/scripts/release-smoke.sh` itself, after the bundle builds and before the
upload; there is nothing to run here. It builds the minified release APK, leases a remote-emu lane, and on a
fresh install checks a headless Android Auto browse, a cold start and relaunch, and 10 s of playback,
failing on any crash or ANR. It adds a second Gradle build and a few minutes of emulator time. A failure means the release
build is broken (R8, startup, browse) or no lane came up: nothing is uploaded; read the logs it prints and fix forward.

The only override is `SKIP_RELEASE_SMOKE=1`, and only when `support/scripts/remote-emu.sh status` confirms
host load caused the failure (a rerun on a quiet host is better). Say so to the owner before using it:
a Play upload cannot be recalled.

### 4. Calculate version code

The version scheme is `vYYMMDDNN` where NN is the daily sequence number.

```bash
# Fetch tags
git fetch --tags

# Calculate
YY=$(date +%y)
MM=$(date +%m)
DD=$(date +%d)
BASE_CODE=$((YY * 1000000 + 10#$MM * 10000 + 10#$DD * 100))

# Count existing tags for today to determine revision
TODAY_PATTERN="v${YY}${MM}${DD}"
EXISTING=$(git tag -l "${TODAY_PATTERN}*" 2>/dev/null | wc -l | tr -d ' ')
REV=$((EXISTING + 1))
VERSION_CODE=$((BASE_CODE + REV))
VERSION_NAME="20${YY}.${MM}.${DD}"
TAG="v${VERSION_CODE}"
```

Tell the user: "Version: **$VERSION_NAME** (code: `$VERSION_CODE`, tag: `$TAG`)"

### 5. Generate changelog

Invoke `/generate-changelog` with VERSION_NAME and TAG from step 4.

This builds the entry from the fragments in `android/changelog.d/` (audited against commits since
`SINCE`), updates `android/app/src/main/assets/changelog.json` (in-app changelog), deletes the
consumed fragments and sets `SINCE` to `$TAG`.

Before generating, check `android/changelog.d/SINCE` names the tag this release **replaces** (the last
tag that actually shipped to users). If it disagrees with `git describe`, `SINCE` wins — a tag
can point at a build that was withdrawn.

**The changelog and fragment cleanup must be committed together before creating the tag**, so the
tagged commit includes them:
```bash
git add -A android/app/src/main/assets/changelog.json android/changelog.d android/app/src/main/play/release-notes
git commit -m "docs(app): update changelog for $VERSION_NAME"
```

`/generate-changelog` also writes the Play "What's new" text (`android/app/src/main/play/release-notes/en-US/default.txt`,
500 characters or fewer). Check it exists before tagging: the upload sends it with the internal release.

### 6. Tag, push and release

Confirm with the user before uploading: "Ready to tag `$TAG` and upload to Play internal?"

```bash
git tag "$TAG"
git push origin main
git push origin "$TAG"
```

Run each push as its own bare command. Then build and upload, detached, with one wait:

```bash
detach start release-android -- support/scripts/release-android
detach wait release-android
detach tail release-android 40
```

`release-android --dry-run` builds the bundle without uploading. A "missing secret" failure names the
`secret set shuttle2 <NAME>` command to run.

## Staged rollout

- `support/scripts/play promote --tracks alpha,production --previous supersede [--hold] [--dry-run]` promotes internal in one Play edit (production at 5%). A production build newer than the live alpha/beta builds it is not promoted with would replace them for testers (a 1.0.x hotfix over the rewrite), so it is refused unless `--over-testers`; then upload a newer testing build right after.
- `support/scripts/play rollout 0.2|0.5|complete|halt [--dry-run]` moves the live production release; steps 5% → 20% → 50% → 100%.
- `support/scripts/play rollout-gate` says whether the next step is due: dwell 24h/48h/48h, Play crash < 1.09% and ANR < 0.47% for the new code, crash ≤ 0.3 points above the previous code (Sentry: unavailable for now). It is never due while the change is unpublished, and the dwell counts from the first run that saw the step published (again after a run that saw it halted). `scripts/release-status` runs the same gate (its `actions`), so either one starts the wait once Google has approved a step.
- `promote` carries the release notes to every track it touches. `support/scripts/play notes --version-code N [--dry-run]` sets them on every track already serving N.
- After each promote, run `support/scripts/play status` (read-only; `--track T`, `--json`): it shows the live and pending release per track with Play's review state (the edits API reports an in-review release as completed) and flags one in review over 48h.
- Always `--dry-run` first; `halt` is the same command without the gate.
- A Discord post about the release follows "Discord posts" in `.claude/rules/changelog-curation.md`.

## Error Recovery

- **Test failures:** Investigate and report — never skip tests
- **Tag already exists:** Increment the revision number (NN) and retry
- **Push rejected:** Check if main is behind remote (`git pull origin main`)
- **Changelog JSON invalid:** Show the error, help fix the JSON syntax
