---
paths:
  - "android/**/src/test/**"
  - "**/src/androidHostTest/**"
  - "**/src/commonTest/**"
  - "**/src/iosTest/**"
---

# Tests

**Bias toward JVM tests over device tests.** Drive a ViewModel through its public events, or a screen under Robolectric Compose
characterisation, with fakes only at the edges. Device checks (Maestro, `support/maestro/`, `support/scripts/checks/`) are for
platform integration only (`PlaybackService`, Android Auto, SAF, Chromecast, real `AudioManager` focus), and a new one must
explain why it can't run on the JVM; "it's a UI change" is not a reason. There is no `src/androidTest` suite. Which layer a check
belongs in, and when to move a test off Robolectric: `docs/testing/strategy.md`.

- A Room version bump commits the new schema JSON and extends the migration tests in
  `android/mediaprovider/local/src/androidHostTest/.../data/room/migrations/` (`MigrationTestHelper`): add the migration to
  `ALL_MIGRATIONS`; the full-chain test covers it.

**Coroutines:** `kotlinx-coroutines-test` is on the classpath; replace Main with the repo's `MainDispatcherRule`
(`android/app/src/test/java/com/simplecityapps/testing/MainDispatcherRule.kt`, defaults to `UnconfinedTestDispatcher`;
pass a `StandardTestDispatcher(testScheduler)` when execution order matters). Inject dispatchers; never hardcode
`Dispatchers.IO`. There is no Turbine: collect into a list in `backgroundScope` (`flow.toList(results)`) or use
`first()`/`take(n).toList()`. MockK is for edge types only (a `Uri`, a `Context`).

**commonTest/iosTest names:** no `, ; : . / \ < > [ ]` in backticked test names: Kotlin/Native refuses to compile them.
`support/scripts/native-test-names` (run by `worker-finish.sh` and `lint`) catches them.

## `unit-test --changed`

Maps the diff since `--base` (default `origin/main`), uncommitted files included, to Gradle modules under `android/` and `shared/`;
`--dry-run` prints the commands. This is `land`'s selection.

- A changed test, or a main file with exactly one matching `*Test`, runs that class; anything else runs its module whole.
- A main-source or build-file change also runs `:android:app` whole, unless `app_tests_cover_module`
  (`support/scripts/lib/unit-test-modules.sh`) excludes the module. It doesn't chase other dependents: name a sibling you know is
  affected yourself.
- A `buildSrc/`, `gradle/` or root build-file change runs the full suite.
- A `docs/design/**` change, a file containing `@Composable`, or a main-source change in a module with the Roborazzi plugin also
  runs `verifyRoborazziDebug`.

## `unit-test --changed-tests`

The fast iteration step: the same diff mapped to test classes. A changed main file or test helper selects `<Name>Test` and every
`*Test.kt` that mentions its name (a `FooViewModel` also matches on `Foo`).

- A file that maps to no class (a resource, a build script, a screenshot test) runs its whole module. Screenshots are compared only
  under `verifyRoborazziDebug`, which `worker-finish.sh` runs.
- `*BenchmarkTest` classes never run here (`-Ps2.runBenchmarks=true` opts in).
- It doesn't add `:android:app` for a change in another module.

## Compose UI characterisation tests

Robolectric tests of observable UI behaviour, so screens and ViewModels can be re-architected safely.

`robolectric.properties` in each module's test resources sets the SDK, native graphics (so screenshot classes need no
`@GraphicsMode`) and a plain `Application` that bypasses the app graph.

Each screen has three files: `<Screen>Test.kt`, `<Screen>Robot.kt` and `<Screen>Scenarios.kt` (top-level functions building
`ViewState`s with defaults, e.g. `readySongList(songs = ...)`). Copy the shape of an existing trio such as `Search*`.

- **The robot hides selectors, not behaviour:** `setContent(viewState)`, finders, clicks and captured callbacks. Tests compose those
  and assert on user-visible text; no compound assertions like `assertContextMenuComplete()`. When a tag or layout changes, change
  the robot, not the tests.
- **Models** come from `createSong()`, `createGenre()`, `createPlaylist()`... (`creationFunctions.kt` in
  `:android:presentation-testing`); override only what matters for the test.

## Sample Library (screenshots)

Recordings (Roborazzi, catalogue boards) show the invented sample library, never real artists,
albums or songs, and never hand-typed "Artist"/"Album" stand-ins where content is visible.

- **Data and covers:** `:android:fixtures` (`SampleLibrary`: albums, songs, artists, genres,
  playlists, `queue()`, `cover(albumId)`), read from
  `android/fixtures/src/main/resources/sample-library/library.json`. Add it as
  `testImplementation(project(":android:fixtures"))` (designsystem and app also use
  `debugImplementation` plus `releaseCompileOnly`, for the boards and `@Preview`s). To change
  names or covers, edit the manifest and rerun `support/scripts/generate-fake-artwork.py`; the
  contact sheet is
  `docs/design/fake-artwork/contact-sheet.png`.
- **App models:** `SampleSong.toSong()`, `toAlbum()`, `toAlbumArtist()`, `toGenre()`,
  `toPlaylist()` and `sampleSongs(n)` in `app/src/main/.../ui/preview/SamplePreviews.kt` — shared
  by `@Preview`s and tests. Release compiles against `:android:fixtures` but never packages it
  (`releaseCompileOnly`); `check` runs `verifyFixturesNotInReleaseClasspath`, which fails if any
  module's release runtime classpath resolves `:android:fixtures`.
- **Artwork through Coil:** call `SampleArtworkCoil.install(context)` in `@Before` and
  `uninstall()` in `@After`. Songs, albums and album artists named after sample ones then
  load their covers synchronously. Nothing else loads, so other content keeps its placeholder.
  Production image loading is untouched. See `ShellScreenshotTest`.
- **Previews:** wrap a `@Preview` in `S2Preview { }` (designsystem) and pass the sample model as
  `Artwork(model = ...)`; app previews use `S2Preview(artwork = SampleAppCovers)` or
  `SampleArtwork { }` inside their own theme, with models from `ui/preview/SamplePreviews.kt`.
  Covers draw synchronously through `LocalPreviewArtwork`, no Coil; keep fixture data in
  previews out of top-level fields (release has no fixtures).
- **Boards:** `SampleArt(albumId)` for a row naming a sample album, `SampleArt(variant)` for
  generic art matched to the scheme column.

## Robolectric

A KMP module (`s2.kmp-library`) gets Android resources and assets merged into its host tests only
when its `androidHostTest` dependencies declare Robolectric directly (`implementation(libs.robolectric)`);
the convention derives it, so there's no list to update. Room migration tests reading the exported
schemas as assets need it.

Known limitations:

- **FastScroller + DropdownMenu:** The `FastScroller` overlay causes `DropdownMenu` popups to be immediately dismissed under Robolectric. Context menu tests that need dropdowns should render the list *item* composable directly (e.g. `GenreListItem`) rather than the full list.
- **Text field inside a Dialog window:** Compose never goes idle under Robolectric when a `TextField` is focused in a `Dialog`, so the test hangs. Test the dialog's form composable on its own, outside the dialog (see `CreatePlaylistFormTest`), and stop screen-level tests at the step that opens the dialog.
