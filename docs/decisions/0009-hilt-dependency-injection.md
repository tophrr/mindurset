# 0009 — Hilt replaces the manual dependency container

- **Status:** Accepted
- **Date:** 1 December 2026
- **Related:** `gradle/libs.versions.toml`, `AGENTS.md` (toolchain pins), `README.md` (DI row)

## Context

The course checklist requires that every dependency is injected and that no ViewModel instantiates
its own collaborators. The app met that only in spirit: `di/AppContainer.kt` built the whole graph by
hand and `LocalAppContainer` handed it to composables, while each screen wrote its own
`viewModel { ... }` factory. The same checklist requires a `StateFlow` UI state on every screen; four
ViewModels still used Compose `mutableStateOf` or exposed a cold flow.

## Decision

1. **Hilt 2.60.1 with KSP** (not kapt) is the dependency-injection mechanism. The version lives in
   `gradle/libs.versions.toml` with the other pins.
2. **`MindUrSetApp` is `@HiltAndroidApp`** and `MainActivity` is `@AndroidEntryPoint`. Every ViewModel
   under `ui/` is `@HiltViewModel` with an `@Inject constructor`; screens obtain them with
   `hiltViewModel()`. There are no hand-written ViewModel factories.
3. **The graph is declared in modules**, not a container: `di/DatabaseModule` (Room and DAOs),
   `di/DataStoreModule` (session, preferences, locale and draft stores), `di/RepositoryModule`
   (interface-to-implementation bindings), `di/RemoteModule` (Worker generation client),
   `di/ReminderModule` (WorkManager scheduler) and `di/AppModule` (clock, dispatchers, scopes and the
   qualifiers the ViewModels already took as parameters). `@Singleton` matches what the old container
   kept for the process.
4. **Screen arguments come from `SavedStateHandle`**, which Navigation populates for `entryId` and the
   preselected emotion. Test-only clocks, id generators and coroutine scopes stay constructor
   parameters so JVM tests keep control without an Android dispatcher.
5. **`di/AppContainer.kt` and `LocalAppContainer` are deleted.** The debug/demo seed and the reminder
   worker read their dependencies through narrow Hilt entry points, because both run outside a
   ViewModel.
6. **Draft persistence moves behind repository interfaces.** `CheckInDraftRepository` and
   `JournalDraftRepository` live in `domain/repository/` with implementations in
   `data/repository/`; no `ui/` file imports `data.local` afterwards.
7. **WorkManager keeps its scheduler and worker behaviour.** The worker reads `PreferencesStore`
   through a Hilt entry point rather than `@HiltWorker`, because the scheduler is already injected
   into `SettingsViewModel` and a `HiltWorkerFactory` would add a second initialisation path for no
   behavioural gain.

Hilt 2.59 was tried first, as it is the first line that supports AGP 9 built-in Kotlin. Its bundled
`kotlin-metadata-jvm` stops at Kotlin metadata 2.3.0 and rejected this module (Kotlin 2.4.20), so the
version is 2.60.1, which accepts metadata 2.4.

## Consequences

- A missing binding now fails at build time instead of at runtime, and a screen can no longer build
  its own collaborators.
- One more annotation processor runs in the build (Hilt's KSP processor, plus the Hilt Gradle
  plugin). Clean builds are slower and the generated factories are not visible in source; a missing
  binding is diagnosed from the KSP error rather than from a container file.
- The Hilt version is tied to Kotlin metadata support. It must move with the Kotlin pin, not
  independently, which is why it is recorded in the toolchain table.
- The reminder still schedules through the same `WorkManagerReminderScheduler` and the same
  `EvaluateReminderDelivery` rule; `ReminderScheduleTest` continues to cover the schedule.

## Alternatives considered

- **Keep the manual container for one more release.** It works and is cheap to read, but it is the
  exact checklist item, and the factories are duplicated per screen.
- **Koin.** It could meet the same requirement, but the course material and the checked examples use
  Hilt, and Hilt gives compile-time graph validation.
- **kapt instead of KSP.** kapt runs a stub-generating Java annotation pass over Compose-heavy code;
  KSP is already in the build for Room.
- **`@HiltWorker` plus `HiltWorkerFactory`.** Rejected for this change: it would replace the existing
  scheduler path, and the brief requires the reminder behaviour to stay exactly as it is.

## What this does not decide

- Whether the demo seed should keep using an entry point or move to a dedicated injectable seeder
  object. It is debug/demo-only code and does not reach a release APK.
- Whether other non-ViewModel entry points (for example a future widget or tile) should share one
  entry point instead of narrow ones.
