# S2 Design Language

Status: design, 2026-09-25; the tokens and most components below are built in `:android:designsystem`, and `component-migration.md` tracks what is still open. Companion to
[`app-shell.md`](../architecture/app-shell.md), which owns layout, navigation and the player state
model; this doc owns how things look, move and are approved.

S2's redesign is **Material 3 Expressive, applied as specified**. Shuttle Podcasts is a reference
for two pieces of plumbing only, its artwork colour extraction and its window-class helpers
(`podcasts/main/mobile/android/core/ui/.../theme/`). Where Podcasts and M3 disagree, M3 wins.

## Sources

Checked 2026-09-25. API facts come from the AARs' bytecode (public/internal, opt-in annotations);
guidance from these pages:

- developer.android.com: [Material Design 3 in Compose](https://developer.android.com/develop/ui/compose/designsystems/material3),
  [window size classes](https://developer.android.com/develop/ui/compose/layouts/adaptive/window-size-classes),
  [use window size classes](https://developer.android.com/develop/ui/compose/layouts/adaptive/use-window-size-classes),
  [canonical layouts](https://developer.android.com/develop/ui/compose/layouts/adaptive/canonical-layouts),
  [fold aware](https://developer.android.com/develop/ui/compose/layouts/adaptive/foldables/make-your-app-fold-aware),
  [material3 releases](https://developer.android.com/jetpack/androidx/releases/compose-material3).
- m3.material.io, the canonical spec, for the owner to read:
  [motion](https://m3.material.io/styles/motion/overview/how-it-works),
  [breakpoints](https://m3.material.io/foundations/layout/applying-layout),
  [panes](https://m3.material.io/foundations/layout/scaffold/panes). These pages render client-side;
  fetching them returned only the title, so nothing below rests on their text alone.
- [Roborazzi](https://github.com/takahirom/roborazzi) README and releases.

### Library baseline

| Need | Where | Status |
|---|---|---|
| `MaterialExpressiveTheme`, emphasized type (15 styles), flexible top bars, `WideNavigationRail`, `ShortNavigationBar`, `SearchBar` | material3 1.4.0 (BOM 2026.09.00) | public, no opt-in |
| `MotionScheme.expressive()`, `Shapes.largeIncreased` / `extraLargeIncreased` / `extraExtraLarge` | 1.4.0: **internal**; 1.5.0-alpha29: public | `MaterialExpressiveTheme` applies the expressive scheme itself in 1.4.0 |
| `ButtonGroup`, `ToggleButton`, `SplitButton`, `Horizontal/VerticalFloatingToolbar`, FAB menu, `LinearWavyProgressIndicator`, `VerticalSlider`, `SegmentedListItem` | **absent from 1.4.0**; 1.5.0-alpha29 | public, no opt-in |
| `MaterialShapes`, `toShape`/`toPath`, `LoadingIndicator`, `ContainedLoadingIndicator`, parts of `MenuKt` and `SliderDefaults` | 1.5.0-alpha29 | `@ExperimentalMaterial3ExpressiveApi` |
| Seeded schemes: `rememberDynamicColorScheme(seed, isDark, style, contrastLevel, specVersion)`, `Contrast.Default/Medium/High`, `SpecVersion.SPEC_2025` | MaterialKolor 5.0.1 | stable, not a dependency |

**Decided (2026-09-25): pin material3 1.5.0-alpha29** over the BOM in `:android:designsystem`
(and the app). The BOM's 1.4.0 lacks most Expressive components. The release freeze means nothing
ships on the alpha until the parity gate, and the pin moves to the first 1.5.0 beta/RC when it
appears. The opt-in for `LoadingIndicator` stays inside `:android:designsystem`;
screens never see it.

## 1. Principles

### Colour

- **Roles, never raw colours.** Every surface and text colour is a `ColorScheme` role. The pairing
  rule from the Compose M3 guide holds: `onX` on `X`, `onXContainer` on `XContainer`.
- **Root scheme = the user's choice.** S2's existing base theme (day/night, light, dark) and accent
  (Neutral, Shuttle blue, Orange, Cyan, Purple, Green, Amber) or Material You dynamic colour on Android 12+.
  Accent schemes are regenerated through MaterialKolor from each accent's seed with
  `SpecVersion.SPEC_2025`, `PaletteStyle.Fidelity` for a colour accent, so brand and artwork schemes have the same
  role structure.
- **Neutral by default (#660).** A user who never picked an accent gets `S2Accent.Neutral`: the Shuttle blue seed in
  `PaletteStyle.Neutral`, so primary and its containers stay a soft slate (HCT chroma about 12) and surfaces near grey
  (chroma under 3), readable at every contrast level. The chrome stays quiet and the album art on the player and
  detail screens supplies the colour. The stored accent is an ordinal: 0, once Shuttle blue, now means Neutral,
  because the legacy settings screen persisted 0 for anyone who opened it; Shuttle blue is 6. A hand-tuned override is allowed per accent where generation distorts the brand
  hue (Podcasts found the coral pushed to brick red at tone 40); the catalogue shows both.
- **Artwork-seeded schemes are nested, not global** (app-shell §5): the player surface and artwork
  detail screens only. Seed = the MaterialKolor-scored swatches of a small bitmap (quantise, then
  rank by chroma and population), off the main thread, cached by artwork key: the first swatch at
  tone 20 or above, so a dark cover seeds from its colour rather than its near-black background,
  else the first. Vibrant accents over TonalSpot neutrals: primary, secondary, tertiary and their
  containers come from a Vibrant scheme so the play disc and seek fill read as the cover's colour;
  surfaces, outlines and inverse roles come from TonalSpot, so the screen doesn't take one hue. The
  player's ground top keeps the primary container's hue at tone 88 and chroma at most 12 in light,
  tone 22 and chroma at most 28 in dark (`quietGround`), eased only as far as text contrast needs. The
  ground stays quieter than the cover; boldness goes to the accent.
- **Brand fallback.** No artwork, extraction failure, or a seed too grey to carry a hue (chroma
  below a threshold picked on the catalogue's low-chroma seed) → the root accent scheme. Never a
  grey scheme and never the stock M3 purple.
- **Contrast.** `contrastLevel` follows the system setting (`UiModeManager.getContrast()`, API 34+)
  mapped to `Contrast.Default / Medium / High`, for root and artwork schemes alike. The theme board
  shows High for each seed.
- **Crossfades, not jumps.** Scheme changes animate per role with the effects spring
  (below) and keep the previous seed until the next one is ready: old → new, never old → default → new.

### Shape

- **Continuous corners.** The intent is for every token in `S2Shapes` (a `Shapes(...)` value in
  `designsystem/theme/S2Theme.kt`) to be a `ContinuousRoundedCornerShape`: Figma's corner smoothing at 0.6, so each corner eases out of its edge
  (G2-style) instead of meeting a circular arc, the way Photos, Files and Android 16's Settings
  draw them. The scale is extraSmall 6, small 10, medium 14, large 20, largeIncreased 24,
  extraLarge 28, extraLargeIncreased 32, extraExtraLarge 48 dp. Components take their default
  shape; overrides go through `MaterialTheme.shapes`, not an inline `RoundedCornerShape`. A shape
  that has to be built in place (an animated radius) uses `ContinuousRoundedCornerShape` directly.
- **No `MaterialShapes` on S2's own controls or content (#659).** The play/pause button is a
  continuous rounded square; settings, empty and error icons sit in the same continuous tonal
  container (`TonalIconContainer`); an artwork placeholder is the type icon centred on the
  artwork's own shape. Album and playlist art is a continuous rounded rectangle from the scale;
  artist images are circles. Text never sits in a novelty shape. The polygon shapes appear only
  where M3 draws them itself (`LoadingIndicator`).
- **Shape morphing where M3 builds it in**: pressed and checked states of `ButtonGroup`,
  `ToggleButton` and `IconButton` shapes (round → square on press, lerped through the continuous
  shape), `LoadingIndicator`. Play ⇄ pause animates its corner radius, not its outline. Not in
  lists (per-row animation on scroll), not on scroll position, not on artwork.

### Motion

- **`S2Theme` passes `MotionScheme.standard()` to `MaterialExpressiveTheme`**, in place of the expressive
  scheme it would otherwise apply; components read `MaterialTheme.motionScheme`. Components should not hard-code a `tween` or `spring`; `FastScroller` and `NowPlayingPanels` still do and are to be moved onto the scheme.
- **Spatial vs effects.** `MotionScheme` has six specs: default, fast and slow for each kind.
  *Spatial* springs move things (position, size, shape morph, sheet settle, pane resize) and barely
  overshoot in the standard scheme. *Effects* springs change colour and opacity and must not
  overshoot. Rule: if it has a position, width or corner radius, spatial; otherwise effects.
- **Speed by distance**: `fast*` for small controls (buttons, toggles, chips), `default*` for
  component-level changes (rows, menus, toolbar in/out), `slow*` for screen-scale moves (sheet
  levels, pane open, scheme crossfade).
- **Gesture-driven motion follows the finger 1:1** (sheet drag, predictive back, reorder) and only
  the settle uses a spring. Progress and seek position are linear with no spring.
- **Reduced motion**: with animator duration scale 0 everything snaps; the catalogue screen has a
  slow-motion toggle to review springs.

### Haptics

Haptics confirm a discrete state change or a gesture's threshold; they never accompany scrolling,
plain navigation taps or anything that already buzzes. Use `LocalHapticFeedback` with a
`HapticFeedbackType` constant, inside the design-system component so screens get it for free.

| Interaction | Feedback |
|---|---|
| Toggle on / off (`S2IconToggleButton`: favourite, shuffle, bar buttons) | `ToggleOn` / `ToggleOff` |
| Primary action group press (`S2ButtonGroup`: Play, Shuffle) | `Confirm` |
| Connected group changes selection (`S2ConnectedButtonGroup`) | `SegmentTick` |
| Seek bar scrub starts / ends | `GestureThresholdActivate` / `GestureEnd` |
| Swipe that crosses its threshold (skip, swipe up for the queue) | `GestureThresholdActivate` |
| Long press into selection or a menu (`combinedClickable`) | `LongPress`, performed by `combinedClickable` itself; don't add another |
| Queue reorder: drag start and drop | `LongPress` / `GestureEnd` |
| Plain taps (navigation, rows, plain icon buttons), scrolling, hold-to-repeat ticks | none |

The seek bar is continuous, so it has no per-tick detents.

### Typography

- **Typeface: Google Sans Flex** (#660), from Google Fonts under the SIL Open Font License 1.1 (no Reserved Font
  Name), bundled as one variable file, `designsystem/src/main/res/font/google_sans_flex.ttf`: the upstream file
  instanced with fontTools to its weight (300 to 800) and optical size (16 to 36) axes, width, grade, roundness and
  slant pinned at their defaults (4.1 MB to 400 KB, about 175 KB compressed). It covers Latin; other scripts fall
  back to the system font. The licence is listed on the in-app licences screen
  (`android/app/aboutlibraries/`). Below Android 8 the variations are ignored and every weight renders regular.
- **Type scale** (`S2Typography.kt`): the M3 sizes and line heights, with more contrast. Display and headline sizes
  (screen titles) use the display cut (optical size 36), weight 500 and 600, tracked 1 to 2 percent tighter; titles
  are weight 500; body keeps 400 and labels 500 with open tracking, no size below M3's. Each of the 15
  **emphasized** styles is its base style a step or two heavier (700, or 500 for body).
- **One emphasized element per region**: the now-playing title (`headlineSmallEmphasized` at every size, over `titleMedium` artist and album
  lines; the artwork, not the type, takes a tall phone's spare height), detail screen titles, the flexible top bar title. Body
  text, rows and metadata are never emphasized.
- **Row hierarchy**: title `rowTitle` (`bodyLarge`) on `onSurface`; secondary line `rowSubtitle` (`bodyMedium`) on
  `onSurfaceVariant`; trailing meta (duration, count) `rowMeta` (`labelMedium`) on `onSurfaceVariant`. Group
  headers `groupHeader` (`titleSmall`) on `primary`.
- **Row density**: two-line list rows are 60 dp with 40 dp artwork, album track rows and numbered rows without art (the Songs tab grouped by album) 56 dp; all grow with large text.
  `MediaRow` draws both lines in `ListItem`'s headline slot, because `ListItem` won't go under 72 dp with supporting content.
- **Home hierarchy** (#660): the small pinned title bar, as on Library; the lead section's header
  `headlineSmall`, every shelf after it `titleLarge`; a Jump back in cell's title one line of `titleSmall`, its kind
  `labelMedium`.

### Semantic tokens

Screens name what a thing is, not which M3 style or dp it happens to use (#753). The tokens live in
`designsystem/theme/` and mirror the iOS app's (`ios/S2/Theme/Spacing.swift`, `Typography.swift`) names
where the apps have the same thing. The `theme-type` board shows the roles, `theme-dimension` the rest.

| Token | Values |
|---|---|
| Type roles, `MaterialTheme.typography.<role>` (`S2TypeRoles.kt`) | `heroTitle` headlineSmall, `heroSubtitle` bodyMedium; `playerTitle` headlineSmallEmphasized, `playerSubtitle` titleMedium; `screenTitle` titleLarge; `leadSectionTitle` headlineSmall, `sectionTitle` titleLarge, `groupHeader` titleSmall; `rowTitle` bodyLarge, `rowSubtitle` bodyMedium, `rowMeta` labelMedium; `tileTitle` titleSmall, `tileSubtitle` bodyMedium; `supporting` bodyMedium; `time` labelMedium |
| `S2Spacing` | `tiny` 2, `xsmall` 4, `small` 8, `smallMedium` 12, `medium` 16, `large` 24, `xlarge` 32 dp |
| `S2IconSize` (`S2Dimensions.kt`) | `small` 16 (inline with text), `medium` 24 (the M3 icon), `hero` 40 dp (state glyph); an icon inside an M3 component keeps that component's size |
| `S2TouchTarget` | `minimum` 48 dp |
| `S2ContentWidth` | `readable` 360 (centred prose), `dialogMinimum` 280, `dialogMaximum` 560, `maximum` 1000 dp (single-pane scrolling content) |

A value a component owns as geometry (the seek track's height, the player controls' sizes, an artwork size)
stays a named constant in that component; a gap, icon, hit area or width a screen picks is a token.
The player's controls are a 72 dp play/pause disc, bare 32 dp skip icons in 48 dp targets and 48 dp
shuffle/repeat toggles with 24 dp icons, so the row reads lighter than the title and artwork. The row spreads to the seek
bar's width, up to 400 dp, with the extra going into the gaps.

### Emphasis and containment

- **Tonal layering, not shadows**: surface container roles (`surfaceContainerLowest` … `Highest`)
  separate regions; shadow elevation only for floating things (FAB, floating toolbar, menus).
- **One high-emphasis action per screen**: a filled primary button (Play on a detail screen) beside
  a tonal secondary (Shuffle) in a `ButtonGroup`; everything else tonal, outlined or text.
- **Lists are uncontained** on `surface`; settings group into `SegmentedListItem` containers;
  cards only for grid tiles and Home shelves.
- **Tonal icon containers mark top-level rows only**: a settings row that opens a section or stands
  for a source gets its icon in a tonal container; the rows under it (a folder, "Add folder") get the
  bare icon, so the containers keep the hierarchy readable.
- **Selection** uses `secondaryContainer` for rows and the checked state of the component; never a
  custom highlight colour.

### Adaptive

- Five width classes from `currentWindowAdaptiveInfoV2()` (Compact < 600, Medium 600–839, Expanded
  840–1199, Large 1200–1599, Extra-large ≥ 1600); the pane rules are in app-shell §2.
- Components adapt by **available width, not device**: they take constraints and a class passed
  down, never read the window themselves (so boards and previews can force any class).
- Text and controls never sit in a separating fold; a fold is a pane boundary.
- Touch targets 48 dp minimum at every class; lists cap line length with a max content width on
  Expanded+ single panes.

## 2. Standard components first

A component is built on the M3 component that exists for the job, with its default colours, shape,
motion and semantics; S2 passes content and parameters, not new visuals. A **composite** arranges M3
components (a song row is a `ListItem` with an `Artwork` leading slot). A **custom** component is
allowed only where M3 has nothing, and each one is listed here with its reason:

| Custom component | Why M3 has nothing |
|---|---|
| `PlayerSheet` | M3 bottom sheets have two states and no nav bar tracking; S2 needs Hidden/Mini/NowPlaying/Queue on one drag with the nav bar and mini player following (app-shell §1) |
| `AppShell` (`app/ui/shell`) | `NavigationSuiteScaffold` has no slot for a sheet between content and nav bar, nor a trailing player pane (app-shell §2) |
| `Artwork` | M3 has no image component; S2 needs a shaped, placeholder-aware, crossfading image with a type-icon placeholder |
| `SeekBar` | M3 `Slider` supplies the thumb, semantics and drag; S2 only replaces its `track` slot with the wavy line that `LinearWavyProgressIndicator` draws, because a wavy *draggable* track does not exist |
| Drag-to-reorder (`sh.calvin.reorderable`, in `QueueList` and `PlaylistDetailScreen`) | `LazyColumn` has no drag-to-reorder; rows stay `ListItem`s with a drag-handle trailing slot |
| `EqualizerCurve` | M3 has no charts; a frequency-response line over the band sliders |
| `FastScroller` (`app/ui/common/components`) | Compose M3 has no scrollbar or fast scroll; long library lists have one today |

Nothing else is custom. A new custom component needs a row here and the owner's approval before
it is built.

## 3. The component list

Every component lives in `:android:designsystem` and gets a board (§4). IDs are the catalogue keys.
"States" are what the board must show; every board also shows light, dark, brand and the warm seed
(the most contrasting of the three fixed artwork seeds, all still selectable in the on-device
catalogue — #553).

### Foundations

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `theme-colour` | `ColorScheme` roles | root accents ×7, dynamic, 1 artwork seed | Default and High contrast; every role swatch with its `on` pair |
| `theme-type` | `Typography` + emphasized | — | all 30 styles and the semantic roles with sample text, at font scale 1.0 and 2.0 |
| `theme-dimension` | `S2Spacing`, `S2IconSize`, `S2TouchTarget`, `S2ContentWidth` | — | static |
| `theme-shape` | `Shapes`, `ContinuousRoundedCornerShape` | scale tokens; continuous against circular corners | static |
| `theme-motion` | `MotionScheme` | 6 specs | curve plots; live in the catalogue screen only |

### Actions

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `button` | `Button`, `FilledTonalButton`, `OutlinedButton`, `TextButton` | XS–XL sizes S2 uses, with and without icon | enabled, pressed, focused, disabled |
| `button-group` | `ButtonGroup` | standard, connected | each button pressed (the morph), checked (connected) |
| `icon-button` | `IconButton`, `FilledIconButton`, `FilledTonalIconButton`, `IconToggleButton` | sizes S2 uses | enabled, pressed, checked, disabled |
| `toolbar-selection` | `HorizontalFloatingToolbar` (compact), docked `FlexibleBottomAppBar` alternative | selection actions, overflow | 1 and many selected, overflow open; floating vs docked side by side; decided: floating (2026-09-25, #382) |

### Navigation and app bars

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `top-bar` | `TopAppBar` (Library, Home, detail), `LargeFlexibleTopAppBar` (Settings root, Paywall), `MediumFlexibleTopAppBar` | title, title + subtitle, actions, back | expanded, collapsed, with overflow menu. No collapsing hero |
| `tab-row` | `PrimaryScrollableTabRow` (`S2TabRow`) | peer sections of one screen (Library), single-select, paired with a pager | selected, unselected, scrolled to the selected tab |
| `nav-bar` | `ShortNavigationBar` | 3 and 4 items | selected per item, badge, pressed |
| `nav-rail` | `WideNavigationRail` | collapsed, expanded | selected, expanding |
| `search` | `SearchBar` with `SearchBarState`, `ExpandedFullScreenSearchBar` (compact), `ExpandedDockedSearchBar` (expanded+) | — | collapsed, focused empty, typing, results, no results |

### Content

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `artwork` | custom (§2) | square rounded, circle (artist), sizes 40 (list rows)/56/grid/hero | loaded, loading, placeholder per media type (song, album, artist, playlist, genre, folder) |
| `row-song` | `ListItem` + `Artwork` | with artwork, with track number (album), with drag handle (see `queue-row`) | default, playing, selected, disabled (missing file), downloading/offline badge |
| `row-album` | `ListItem` | list row | default, selected |
| `row-artist` | `ListItem` | circle artwork | default, selected |
| `row-playlist` | `ListItem` | user, smart playlist | default, selected, empty |
| `row-genre` | `ListItem` | with song count | default, selected |
| `row-folder` | `ListItem` | folder, file | default, selected |
| `grid-tile` | `Card` (outlined/filled) + `Artwork` | album, artist, playlist; Home shelf item | default, pressed, selected, placeholder |
| `section-header` | `ListItem` headline slot, `titleSmall` | with action (See all, or an icon action such as Home shelf play), sticky letter header | default |
| `chip-sort-filter` | `FilterChip`, `InputChip`, sort as `AssistChip` + `DropdownMenu`, read-only info as a `SuggestionChip` | sort field and order, filters (downloaded, source), file facts (format, bit rate, sample rate) | selected, unselected, disabled |
| `fast-scroller` | custom (§2) | alphabet, position | idle, dragging with letter bubble |

### Overlays and feedback

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `menu` | `DropdownMenu` (Expressive menu groups) | overflow, sort | items with icon, divider, checked |
| `song-actions-sheet` | `ModalBottomSheet` + `ListItem`s | song, album, playlist targets | header with artwork, destructive item, long list scrolling |
| `dialog` | `AlertDialog`, `BasicAlertDialog` for forms | confirm, destructive, text input (create playlist), choice list | enabled, confirm disabled, error |
| `state-empty` | composite: `TonalIconContainer` + text + `Button` | per screen message | with and without action |
| `state-loading` | `LoadingIndicator`, `ContainedLoadingIndicator` | full screen, inline, pull to refresh | indeterminate; determinate (import progress) |
| `state-error` | composite like `state-empty` | retry, provider sign-in | — |
| `snackbar` | `Snackbar` in a `SnackbarHost` | message, with action (Undo) | above mini player, above nav bar |

### Player

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `mini-player` | composite: `Artwork`, text, `IconButton`s, `LinearWavyProgressIndicator` | compact (over nav bar), docked (expanded, bottom of content) | playing, paused, buffering, casting |
| `player-controls` | `ButtonGroup` with `ToggleButton` play/pause, `IconButton` prev/next, shuffle and repeat toggles | compact, expanded, tabletop half | playing, paused (corner radius), buffering, shuffle on, repeat one/all |
| `seek-bar` | custom `SeekBar` on `Slider` (§2) | wavy while playing, flat when paused | idle, dragging with time label, buffering |
| `progress` | `LinearWavyProgressIndicator` at zero amplitude (mini player), `S2ProgressBar` | mini player, imports, downloads | determinate, indeterminate; flat, never a wave |
| `player-sheet` | custom `PlayerSheet` (§2) | levels Mini, NowPlaying, Queue | each level; mid-drag frames at e = 0.5 and q = 0.5 |
| `player-pane` | `AppShell` trailing pane | Large+ | now playing, queue, collapsed |
| `queue-row` | `ListItem` + drag handle trailing + reorderable drag | — | current, upcoming, played, dragging, swipe to remove |

### Settings and equalizer

| ID | M3 basis | Variants | States |
|---|---|---|---|
| `setting-row` | `ListItem` / `SegmentedListItem` | link, switch (`Switch`), single choice (dialog), slider (`Slider`), info; tonal or plain icon | enabled, disabled, checked, with summary |
| `eq-band` | `VerticalSlider` | band with frequency and gain labels | 0 dB, boosted, cut, disabled (EQ off) |
| `eq-curve` | custom `EqualizerCurve` (§2) | over the bands | flat, preset, custom |

## 4. The catalogue

### Module

`:android:designsystem` (Android library, Compose), depended on by `:android:app` only:

- `theme/`: `S2Theme` (on `MaterialExpressiveTheme`), `ArtworkTheme`, accent seeds, type and
  shape scales, the contrast mapping.
- `component/`: one file per catalogue ID. Components take plain parameters and slots, never
  ViewModels, repositories or image loaders: `Artwork` takes an image slot, and `:android:app`
  supplies the Coil-backed one.
- `catalog/`: one `@Composable` *board* per ID, rendering the states from §3 in a grid. Boards are
  shared by the screenshot tests and the on-device screen, so both show the same thing.
- It replaces `ui/theme/` and `ui/common/components/` in `:android:app`; those are deleted when the
  module lands.

### Screenshots

- **Roborazzi 1.75.0** (2026-09-21), Gradle plugin `io.github.takahirom.roborazzi`, with
  `roborazzi-compose`. It needs Robolectric ≥ 4.10 in native graphics mode (`graphicsMode=NATIVE` in `robolectric.properties`); the repo is on
  Robolectric 4.17 at `sdk=34`, so no Robolectric bump.
- Why not the existing Paparazzi 2.0.0-alpha05 preview tests in `:android:app`: Paparazzi runs on
  layoutlib, a second rendering stack beside the Robolectric one the characterisation tests use,
  and is an alpha. Roborazzi runs on that same Robolectric stack, can drive interactions (press,
  focus, drag frames) through the Compose test rule, and records GIF/APNG (`recordRoboVideo`)
  for motion evidence. **Decided (2026-09-25):** when the catalogue lands, move the app's preview
  snapshot test to Roborazzi's Compose Preview Scanner support and delete Paparazzi, so the repo has
  one snapshot tool.
- **Matrix per component**: one PNG per {light, dark} × {compact, expanded}. Inside each PNG,
  columns are the two recorded schemes (brand accent, warm seed — the default plus the most
  contrasting of the three fixed artwork seeds; cool and low-chroma stay selectable on-device but
  aren't recorded, #553) and rows are the states. Compact is `w412dp-h915dp`, expanded
  `w1000dp-h720dp`; shell components (`nav-rail`, `player-pane`) add a large `w1280dp-h800dp` board.
- **Output**: `roborazzi { outputDir.set(rootProject.file("docs/design/catalog/images")) }`, files
  `<id>_<light|dark>_<compact|expanded|large>.png`, recorded at a reduced `resizeScale` so a board
  loads on a phone. `recordRoborazziDebug` writes them; full verify runs `verifyRoborazziDebug`.
- **Review pages**: `docs/design/catalog/index.md` plus one `docs/design/catalog/<id>.md` per
  component with its boards inline and the states listed, so the owner reviews on GitHub from a
  phone by tapping through.

### On-device catalogue (motion)

Screenshots cannot show springs, morphs or drags. A **debug-only** `DesignCatalogRoute` (code in
`:android:designsystem` `src/debug` plus a debug entry-provider registration in `:android:app`
`src/debug`, so release builds carry none of it) lists every board live, with:

- toggles for dark, contrast level, font scale, the scheme column (brand or seed, or a seed picked
  from the device's library artwork) and a slow-motion factor for springs;
- interactive demos: press-and-hold on every morphing control, the sheet dragged through its levels,
  the queue reorder, scheme crossfade on a seed change, loading indicator, wavy progress.

It opens from the debug settings screen and by `adb shell am start` with an extra, so a Maestro flow
can open a board for a recording.

## 5. The approval gate (asynchronous, decided 2026-09-25)

`docs/design/catalog/index.md` is the record. One task-list line per component (GitHub renders
task lists as checkboxes; tables do not):

```
- [ ] `row-song`: [boards](row-song.md) · approved: — · boards hash: —
- [x] `button`: [boards](button.md) · approved: 2026-10-02 @ a1b2c3d · boards hash: 9f3e…
```

- **Approval is non-blocking.** Screens may use a catalogue component before its box is ticked;
  building the screen and approving the component are independent. The owner reviews
  `docs/design/catalog/index.md` on their own time, not as a gate any build-order step waits on
  (app-shell §6 build order updated to match). Screens still build their UI only from
  `:android:designsystem` components; a Konsist rule flags
  `androidx.compose.material3` component imports in `ui/screens/**` (theme and token access
  allowed), so a screen cannot slip in an uncatalogued control — catalogued but not yet approved
  is fine, raw Material3 is not. The check is `DesignSystemRules` in `:android:architecture-tests`,
  baselined; [`component-migration.md`](component-migration.md) tracks component status and the
  screens still to migrate.
- **Approve**: the owner ticks the box (on GitHub or by telling a session), and the commit records
  the date, the commit hash and a hash of that component's PNGs.
- **A change to a component flows to every screen that uses it.** Because screens only ever import
  the catalogued component (never a copy), editing `component/<id>.kt` updates every screen using
  it in the same commit; there is nothing to propagate by hand.
- **Changing an approved component re-opens it.** A unit test in `:android:designsystem` compares
  each ticked component's current PNG hash with the recorded one; any mismatch fails the build until
  the box is unticked (hash cleared) in the same commit that re-records the images. The owner then
  reviews the new boards and re-approves — screens already using the component are unaffected while
  its box is unticked; only the recorded-approval date lapses.
- **New components** go through the same line, starting unticked; a custom one also needs its row
  in §2 first.
