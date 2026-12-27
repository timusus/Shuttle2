# CLAUDE.md

Shuttle Music (internal name S2): a local-first music player for Android and iOS, with local files and streaming via
Jellyfin, Emby, Plex and Subsonic/OpenSubsonic (Navidrome). iOS is SwiftUI over a Kotlin Multiplatform core.

## Working in this repo

- **Run builds and tests in the foreground.** A headless worker that backgrounds a Gradle build or emulator run ends there
  with no commit and no report; a last line reading "waiting on the build" means failure: check `git status` before
  re-briefing.
- Iterate with `unit-test --changed-tests`; never run the full suite. Finish with
  `support/scripts/worker-finish.sh "<message>"` (flags in its header): it lints, runs the changed tests and screenshot
  modules, and commits. On failure it exits 1 naming the tests; the log is `build/worker-finish/last.log`.
- The commit message carries a `Changelog:` trailer or the diff adds a fragment (`.claude/rules/changelog.md`).
- No emulator or simulator lease unless a screenshot is needed.
- One brief per job: review and commit a worker's tree before launching the next.
- Work on a worktree branch, never on `main` (a hook refuses). Branches land only through the shared `land` queue, never by
  pushing to `main` yourself (the one exception is the release commit made by the deploy skill):
  `.claude/rules/landing.md`. There is no CI; external contributors open PRs to `main`.

## Commands

From the repo root.

```bash
./support/scripts/unit-test --changed-tests                       # current diff -> test classes
./support/scripts/unit-test playback --tests '*SleepTimerTest*'   # one module / filter
./support/scripts/remote-build.sh -q :android:app:assembleDebug   # any other Gradle task; picks the Mac or the WSL box
./support/scripts/lint [-F] [--all]                               # KTLint: changed files vs merge-base, --all for the tree
ios/scripts/install-latest.sh                                     # newest origin/main onto the test iPhone, only when asked
```

Other iOS commands: `.claude/rules/ios.md`. Use `/commit` for commits, `/check` only outside a worker, `/verify-ui` after
Compose changes, `/deploy-android` and `/deploy-ios` for releases (tags `vYYMMDDNN` and `ios/vYYMMDDNN`).

## Modules

`settings.gradle` has the full list; `docs/architecture/layering.md` has the layers, which Gradle and
`:android:architecture-tests` enforce.

- `:android:app`: Compose UI, navigation, DI root. `:android:presentation`: ViewModels and use cases shared with iOS;
  their fakes and model factories are in `:android:presentation-testing`. `:android:designsystem`: tokens and components.
- `:android:domain`: models, queries and sort orders, repository and playback/queue interfaces, shared `ui/actions` use cases.
- `:android:playback`: the Media3 player, `PlaybackService`, Cast, DSP. `:android:playback:core`: the playback, queue and
  equaliser logic shared with iOS.
- `:android:mediaprovider:core` importer and M3U; `:local` Room, MediaStore, TagLib; `:server` what the Jellyfin, Emby and Plex
  modules share; `:subsonic`.
- `:shared` and `ios/`: the iOS composition root and app.

## Architecture

- **UI:** ViewModel with unidirectional data flow (`docs/architecture/compose-viewmodel-udf.md`); non-trivial action logic goes
  in use cases with one `operator fun invoke`. The app shell is `ui/shell` (`docs/architecture/app-shell.md`).
- **Playback:** on Android the Media3 player is the source of truth for queue and playback state. Consumers inject
  `PlaybackOperations` / `QueueOperations` from `:android:domain`.
- **DI:** [Metro](https://zacsweers.github.io/metro/), one `AppScope`. Patterns: `.claude/rules/architecture.md`.

## Code health

- `worker-finish` does not run it: before you commit, run `codehealth gate --base origin/main` once. Exit 1 means your change
  added a blocking finding, exit 2 that the tool failed. `land` blocks on the same gate.
- Fix a finding, or if it is wrong for this site, suppress it on the line or the one above with a reason:
  `// codehealth-ignore <rule>: <why this site is accepted>`. Never split or reword code to dodge a rule.
- `codehealth here <files>` is for planning a refactor, not a step before every edit.
