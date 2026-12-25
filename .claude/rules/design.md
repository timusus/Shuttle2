---
paths:
  - "android/app/**/ui/**"
  - "android/designsystem/**"
  - "ios/S2/Components/**"
  - "ios/S2/Features/**"
  - "ios/S2/Theme/**"
---

# Design

For any UI design, critique or parity work use the global `mobile-design` skill (HIG, Material 3
Expressive, adaptive layouts, native surfaces, evaluation rubric). This file holds the Shuttle facts it
defers to. If the skill and these docs disagree, the docs win; file a `/note` if a doc looks wrong.

## Ground truth

| What | Where |
|---|---|
| Android design language (M3 Expressive spec, tokens, component list, approval gate) | `docs/design/design-language.md` |
| iOS design language (HIG-first tokens, glass, motion) | `docs/design/ios-design-language.md` |
| App shell, navigation, player state model, layout tiers | `docs/architecture/app-shell.md` |
| Android tokens and components | `android/designsystem/.../theme/`, `.../component/`, debug `catalog/` |
| iOS tokens and components | `ios/S2/Theme/`, `ios/S2/Components/` |
| Goldens (per component and per screen) | `docs/design/catalog/**`, `docs/design/<screen>/**` |
| Layout tiers in code | Android `ui/shell/adaptive/ShellLayout.kt`; iOS `ios/S2/Theme/LayoutTier.swift` |
| Competitor teardown, feature-expectations checklist, anti-patterns | `docs/design/competitors.md` |

Tokens: `S2Theme`, `S2Spacing`, `S2Shapes`, `S2Preview` (Android); `Spacing` (iOS). Screens never use
literal `dp`/`Color(0x…)`/`Font.system(size:)`.

## Shuttle principles

- **Artwork colour is the signature.** Shuttle pioneered theming the app from album-art colours and was
  known for it; it is the brand's one owned idea. Spend boldness there first and keep it more refined
  than competitors' copies (judge side by side in critiques).
- Artwork schemes are Vibrant accents over TonalSpot neutrals, with the player ground top capped in tone and chroma
  (`quietGround`): the ground stays quieter than the cover, boldness goes to the accent.
- Artwork-derived colour on media screens beats dynamic colour (dynamic colour for chrome only).
- iOS is the current quality reference for intent; Android's usual gap is screens bypassing the design
  system, so most Android polish is moving screens onto tokens.
- Whole-app audits load `docs/design/competitors.md` for the feature-expectations pass; shape and
  critique cite it too (shape's Reference step as prior art, critiques for its anti-patterns), not
  only whole-app audits.
- Native-surface state: `PlaybackService` (Android) and `PlaybackSystemCoordinator` (iOS) own the media
  session; Android Auto, Cast and the AirPlay picker are present; predictive back is on (targetSdk 36 —
  verify the animations); CarPlay is present (`ios/S2/Platform/CarPlay/`); Wear/watchOS are absent; the Android QS tile (`PlaybackTileService`) only toggles play/pause; widgets are Glance
  `NowPlayingWidget` (Android) / `S2Widgets` (iOS); shortcuts are `IntentPerformers`.

Capturing screenshots for an audit or an issue: `docs/testing/screenshot-evidence.md`. File findings with `/note` (label `design`).
