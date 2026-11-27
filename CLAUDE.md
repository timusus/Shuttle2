# CLAUDE.md

Shuttle Music (internal name S2): a local-first music player for Android and iOS, with local files and streaming via
Jellyfin, Emby, Plex and Subsonic/OpenSubsonic. Android: Android Auto, Chromecast, custom EQ, replay gain, sleep timer,
batch tag editing, Material 3. iOS: SwiftUI over a Kotlin Multiplatform core (`shared/`, `ios/`).

## Working in this repo

Delegation, worker tiers and `worker`/`worker-brief` are in the global `~/.claude/CLAUDE.md`. Repo specifics:

- **Briefs must demand foreground builds.** A headless worker that backgrounds a Gradle build or emulator run ends its run
  there with no commit and no report; a last line reading "waiting on the build" means failure: check `git status` before
  re-briefing.
- **Workers finish with `support/scripts/worker-finish.sh "<message>"`** (flags in its header): lint, changed tests,
  changed screenshot modules, commit. It exits 1 naming the failing tests and keeps `build/worker-finish/last.log`.
  Architecture tests and the iOS compile are land's. The message carries a `Changelog:` trailer or the diff adds a
  fragment (`.claude/rules/changelog.md`). No full suite; no emulator/simulator lease unless a screenshot is needed.
- Iterate with `unit-test --changed-tests` on the files you changed. A failed run is normal: read its log, edit, rerun.
  Never rerun without an edit.
- A logic change (state transition, mapping, ordering, decision rule) ships with a unit test in the same commit. A bug
  fix starts with a failing test.
- Never chain briefs in one job: launch the next worker after reviewing and committing the previous tree.
- Landing (`land`, run as `detach start land --cwd .claude/worktrees/landing -- land <branch>...`), the full-verify watermark and the worker worktree pool (`worktree-pool lease|release|list|slot-of|reap`, devtools):
  `.claude/rules/landing.md`. `full-verify.sh --status` shows how far main is past the watermark; `/deploy-android` runs it
  first when the watermark isn't the release commit. `worktree-report.sh [--prune]` reports and removes disposable worktrees.

## Build commands

From the repo root. Workers compile and run the tests for changed files only; `land` is the one full verify. `unit-test` and `remote-emu.sh install` use [`build-brief`](https://bb.staticvar.dev/) when on PATH.

```bash
./gradlew :android:app:assembleDebug
./support/scripts/unit-test --changed-tests                   # workers: current diff -> test classes (the full verify is land's)
./support/scripts/unit-test playback --tests '*SleepTimerTest*'   # one module / filter
./support/scripts/remote-build.sh -q :android:app:assembleDebug   # Mac unless loaded, else a free WSL box slot
./support/scripts/lint [-F] [--all]                           # KTLint: changed files vs merge-base, --all for the tree
./gradlew :android:app:bundleRelease
```

The by-hand full Android verify command is in `.claude/rules/remote-build.md`; iOS commands in `.claude/rules/ios.md`.

## Modules

- `:android:app` UI, DI setup, presenters, navigation. `:android:playback` ExoPlayer wrapper, PlaybackFacade, PlaybackService, queue.
- `:android:domain` plain Kotlin/JVM: models, queries and sort orders, repository and playback/queue operations interfaces, shared `ui/actions` use cases.
- `:android:mediaprovider:core` MediaProvider interface, MediaImporter, M3U, import worker; `:server` shared paging, sync skeleton, credentials, direct-play formats for Jellyfin/Emby/Plex; `:local` MediaStore/TagLib; `:jellyfin|emby|plex`; `:subsonic` Subsonic/OpenSubsonic (Navidrome): `search3` sync with album-by-album fallback, raw or transcoded streams under the quality cap.
- `:android:downloads` offline; `:android:saf` Storage Access Framework; `:android:trial` Play Billing; `:android:core` utilities, logging, DI qualifiers, Metro worker factory; `:android:networking` Ktor + OkHttp (Darwin on iOS); `:android:imageloader` Coil artwork.
- `:shared` + `ios/`: the iOS composition root and app (`.claude/rules/ios.md`).

## Architecture

- **UI:** Compose + ViewModel with unidirectional data flow (`docs/architecture/compose-viewmodel-udf.md`). Non-trivial action logic goes in use cases (one `operator fun invoke`, injected via Metro; UDF principle #8a). `MainActivity` hosts the shell (`ui/shell`, Navigation 3, `docs/architecture/app-shell.md`). No View-based UI remains.
- **Playback:** the Media3 player (ExoPlayer, or the Cast player while casting) is the source of truth for queue and playback state. Consumers inject `PlaybackOperations` / `QueueOperations` (`:android:domain`); `PlaybackFacade` and `QueueFacade` forward to the player and small `Player.Listener`s (`CastHandover`, `ItemLoader`, `QueueStore`, `CallHold`, `PlaybackSpeedStore`, `WakeModeUpdater`, `QueueStatePublisher`, `PlaylistEditor`, `QueueBuilder`). Collect their flows against a baseline snapshot (`launchCollectingChanges`, `:android:core`).
- **Data:** repositories over Room; MediaProviders return `Flow<FlowEvent>`; MediaImporter coordinates providers.
- **DI:** [Metro](https://zacsweers.github.io/metro/), one `AppScope`; `ShuttleApplication` creates `AppGraph` (`app/di/`). Modules contribute `@ContributesTo(AppScope::class) @BindingContainer`s and `@ContributesBinding`s. Entry points declare a nested `@ContributesTo(AppScope::class) interface Injector` and call `context.appGraph<Injector>().inject(this)`. Workers: nested `@AssistedFactory WorkerInstanceFactory` with `@WorkerKey`. ViewModels (metrox-viewmodel): `@ViewModelKey` + `@ContributesIntoMap(AppScope::class)`, or a nested factory keyed `@ManualViewModelAssistedFactoryKey` / `@ViewModelAssistedFactoryKey` (`SavedStateHandle`); composables use `metroViewModel()` / `assistedMetroViewModel()`.

## Build configuration

Kotlin 2.x, Java 17 with desugaring; the Gradle daemon runs on JDK 21 (pinned in `gradle/gradle-daemon-jvm.properties`). Min SDK 24, target/compile 36. Media3 with local FLAC/Opus decoder AARs in `android/app/libs` (`support/scripts/build-media3-decoders.sh`). Version catalog `gradle/libs.versions.toml`; versions come from git tags `vYYMMDDNN` (code `YYMMDDNN`, name `YYYY.MM.DD`); debug builds use the `.dev` suffix. `gradle.properties` pins the Kotlin daemon to 4g and 6 workers (`remote-build.sh --max-workers` overrides); `:android:app` tests fork twice (2g each).

## Style, branches, tests

- KTLint `android_studio` style (`.editorconfig`); Composables exempt from naming rules. A hook formats Kotlin on edit and `.githooks/pre-commit` runs `ktlint -F` (`SKIP_LINT=1` bypasses).
- Trunk-based on `main`; never commit on the primary checkout (the pre-commit hook refuses; `ALLOW_MAIN_COMMIT=1` overrides). Work on a worktree branch and land with `git push origin HEAD:main`; a hook then fast-forwards the primary. Don't mix unrelated changes into a feature branch. Use `/commit` (conventional commits, module scopes), `/check` only outside a worker (worker-finish runs the same steps); `/verify-ui` after Compose changes.
- A `vYYMMDDNN` tag marks a release; `/deploy-android` then runs `support/scripts/release-android` to build and upload to Google Play internal. External contributors open PRs to `main`; there is no CI, so run `lint` and `unit-test` first.

## Code health (codehealth)

- Before editing a file, run `codehealth here <files>`. It prints what those files already carry: open findings
  by finding unit, the Start here entries naming the file, and its cycle, hidden-coupling group and layer.
  Under 2 s once `build/codehealth/report.json` matches HEAD; the first run after a new commit rebuilds it.
- A repo with `brief=on` in `.claude/codehealth.conf` may print up to five fact lines (`codehealth brief <file>`)
  before your first edit of a file: what reaches it, what it changes with, its tests and times, open findings.
  It prints nothing while the report is rebuilding.
- The same opt-in runs `codehealth edit-check <file>` after each edit of a production file: up to eight
  `path:line:` facts (syntax errors, new imports nothing declares, changed public signatures and the lines that
  call them). It is a parser and an index, not a compiler: nothing printed means it found nothing.
- Before planning work across several files, read **Start here** in `build/codehealth/report.md`.
- Before you commit or land, run `codehealth gate --base origin/main`. Exit 0: nothing new at warning or above.
  Exit 1: your change added a blocking finding. Exit 2: the tool failed, not your change.
- A block states a fact about the diff and the principle it breaks. Whether and how to fix it is your call; a
  `hint` is an optional suggestion. Rerun the gate after a change.
  If the finding is wrong for this site, suppress it with a stated reason:
  `// codehealth-ignore <rule>: <why this site is accepted>` on the line or the one above.
  A bare ignore prints a warning and is itself a finding. Rule-wide choices go in `.claude/codehealth.conf`
  (`disable=<rule>`), old debt in `codehealth baseline`.
- Never work around the gate: no splitting a change to dodge a rule, no editing code just to silence one.
- `build/codehealth/` is generated; don't commit it.
