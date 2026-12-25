---
paths:
  - "android/**/src/main/**/*.kt"
  - "android/**/src/*Main/**/*.kt"
  - "shared/src/*Main/**/*.kt"
---

# Android and shared Kotlin patterns

- **DI (Metro).** `ShuttleApplication` creates `AppGraph` (`app/di/`); iOS builds `IosAppGraph` in `:shared`. Modules contribute
  `@ContributesTo(AppScope::class) @BindingContainer`s and `@ContributesBinding`s.
  - Android entry points declare a nested `@ContributesTo(AppScope::class) interface Injector` and call
    `context.appGraph<Injector>().inject(this)`.
  - Workers: a nested `@AssistedFactory WorkerInstanceFactory` with `@WorkerKey`.
  - ViewModels (metrox-viewmodel): `@ViewModelKey` + `@ContributesIntoMap(AppScope::class)`, or a nested factory keyed
    `@ManualViewModelAssistedFactoryKey` / `@ViewModelAssistedFactoryKey` (`SavedStateHandle`). Composables use
    `metroViewModel()` / `assistedMetroViewModel()`.
- **Playback.** `PlaybackFacade` and `QueueFacade` forward to the Media3 player (ExoPlayer, or the Cast player while casting).
  New behaviour that reacts to the player is a small `Player.Listener` like `CastHandover`, `ItemLoader` or `QueueStore`, not more
  state in the facades. Collect the playback and queue flows against a baseline snapshot with `launchCollectingChanges`
  (`:android:core`).
- **Data.** Repositories over Room; each `MediaProvider` returns `Flow<FlowEvent>` and `MediaImporter` coordinates them.
