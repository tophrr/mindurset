<p align="center">
  <img src="assets/icon.png" width="120" alt="Mind-Ur-Set">
</p>

# Mind-Ur-Set

![Android Tests](https://github.com/tophrr/mindurset/actions/workflows/android.yml/badge.svg)
![Worker contract](https://github.com/tophrr/mindurset/actions/workflows/worker.yml/badge.svg)

Mind-Ur-Set is an offline-first Android app for the moment a thought starts repeating itself. It
offers a fifteen-second emotion check-in, a short guided reframe, a journal, and one small thing to do
next. A Companion answers in three modes, grounded in a small written corpus, and the safety ladder
decides when an exercise should stop and a person should be shown a way to reach help.

This repository holds the native Android client and the Cloudflare Worker it talks to. Check-ins,
reflections and actions are stored on the device. The Companion is the only feature that leaves it,
and when a reply does not arrive the app shows a written exercise instead and says so.

## What is in this repository

| Area      | Contents                                                                                                  |
| --------- | --------------------------------------------------------------------------------------------------------- |
| UI        | Jetpack Compose with Material 3, Navigation Compose, a floating pill navigation bar and a modal drawer    |
| State     | One ViewModel per screen exposing a `UiState`, with shared loading, empty and error components            |
| Data      | Room for accounts, check-ins, journals, reframe sessions and messages, actions, safety events, the trusted contact and consent, plus DataStore for the session and preferences |
| Domain    | Repository interfaces and implementations, the risk floor, screening, the ASQ flow, credential validation and PBKDF2 password hashing |
| Identity  | Firebase anonymous sessions that can be linked to an email or Google account without changing the uid, and a passphrase-encrypted backup |
| Companion | A typed client for the Worker behind a frozen response contract, with citations and an offline fallback   |
| Reminders | A daily reminder scheduled with WorkManager, skipped inside the quiet hours the person sets               |
| Worker    | TypeScript on Cloudflare Workers, retrieval over a bundled corpus, an output guardrail and a streaming endpoint |
| DI        | Hilt 2.60.1 through KSP: Room, DataStore, repository, Worker-client and reminder modules under `di/`, with `@HiltViewModel` and `hiltViewModel()` at every screen |

## Module and package structure

The single Gradle module is `:app`, with `applicationId com.mindurset.app`. The Worker is a separate
Node project under `worker/` and no Gradle task touches it.

```text
app/
  build.gradle.kts                       the android app module, namespace com.mindurset.app
  src/main/AndroidManifest.xml
  src/main/java/com/mindurset/app/
    MindUrSetApp.kt                      @HiltAndroidApp application class
    MainActivity.kt                      single activity, resolves the start destination from the session
    di/                                  Hilt modules: database, DataStore, repositories, Worker client, reminder
    data/
      local/                             Room database, entities, daos and migrations
      prefs/                             session, preferences and the app locale
      reminder/                          the WorkManager worker that posts the daily reminder
      remote/                            the Worker client and its DTOs
      repository/                        Auth, CheckIn, Journal, Session, Safety, Backup and Profile
    domain/
      model/                             Emotion, CheckIn, JournalEntry, ReframeSession, SafetyEvent, UserAccount
      auth/                              PasswordHasher (PBKDF2-HMAC-SHA256), ValidateCredentials, identity mapping
      backup/                            the encrypted backup envelope, its cipher and its codec
      usecase/                           pure rules such as the quiet-hours check and the reminder schedule
      repository/Repositories.kt         repository interfaces and the session store
    safety/                              the local risk floor, screening, the ASQ flow and the crisis resources
    ui/
      auth/ home/checkin/ reflection/ profile/ companion/ therapy/ dashboard/ consent/ onboarding/ safety/ info/
                                         one screen and one ViewModel per feature
      menu/AppDrawer.kt                  drawer with every destination
      navigation/                        Routes.kt and MindUrSetNavigation.kt, the NavHost and the bottom bar
      theme/                             Color.kt design tokens and Theme.kt Material 3 colour scheme
      common/UiCommon.kt                 LoadingState, EmptyState and ErrorState
  src/main/res/values/                   English strings
  src/main/res/values-in/                Indonesian strings
  src/test/java/com/mindurset/app/       JVM tests, no Android on the classpath
  src/androidTest/java/com/mindurset/app/ instrumented tests for Room and for the screens
worker/
  src/                                   contract, retrieval, prompts, guardrails, pipeline, stream, mirror
  test/                                  vitest suites, including the contract fixture check
  migrations/                            D1 schema for the mirror
  wrangler.toml                          bindings for AI, Vectorize, D1 and rate limiting
.github/workflows/                       continuous integration for the app and for the Worker
```

## Prerequisites

- **JDK 21 or newer.** The build pins Android Studio's bundled JBR in `gradle.properties` through
  `org.gradle.java.home`. On a machine without Android Studio, add
  `-Dorg.gradle.java.home=/path/to/jdk21` to a `./gradlew` call.
- **Android SDK platform 37** (`compileSdk = 37`), plus build-tools and platform-tools. Point the build
  at it with `local.properties` (`sdk.dir=...`) or `ANDROID_HOME`.
- **A device or emulator on Android 8.0 (API 26) or newer** to install and run the app.
- **Node with a current LTS for the Worker.** Its toolchain is wrangler 4 and vitest, both of which
  refuse old runtimes, so use whatever `npx wrangler --version` is happy with.
- The Gradle wrapper is committed, so no separate Gradle install is needed.

Toolchain for reference: AGP 9.4.1 with built-in Kotlin (there is no `org.jetbrains.kotlin.android`
plugin applied, so do not add one), Kotlin and Compose plugin 2.4.20, KSP 2.3.12, Compose BOM
2026.09.00, Room 2.8.5, DataStore 1.2.1, WorkManager 2.12.0.

## Build, test, install

Run everything from the repository root.

```bash
# Build the debug APK
./gradlew :app:assembleDebug

# Run the JVM unit tests
./gradlew :app:testDebugUnitTest

# Lint and formatting, both blocking in CI
./gradlew :app:lintDebug
./gradlew spotlessCheck

# Build and test in one go, which is what continuous integration runs
./gradlew :app:assembleDebug :app:testDebugUnitTest

# Install onto a connected device or emulator
./gradlew :app:installDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. To sideload it directly:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The Worker has its own toolchain:

```bash
cd worker
npm ci
npx tsc --noEmit
npm test
```

The Worker reads its bindings from `wrangler.toml` and needs `wrangler login` for live inference. With
neither, it serves the written fallback and the app says so.

## Configuration the build expects

The app builds and runs without any account configuration. Two things are worth knowing before you
wonder why a button does nothing.

- **`app/google-services.json` is not committed.** It is client configuration for the Firebase project
  and it is gitignored. The Google services plugin is applied only when the file exists, so a fresh
  clone and every CI runner build the local account path, and anonymous sessions, linking and backup
  are unavailable until you drop your own copy in place.
- **The generation endpoint comes from `BuildConfig.GENERATION_BASE_URL`.** Debug points at
  `127.0.0.1:8787` and takes `-Pmindurset.endpoint=http://<host>:8787` for a handset on the same
  network. Release points at the deployed Worker. Never hardcode a URL, and keep any cleartext
  permission inside `app/src/debug/` only.

## Team

Mind-Ur-Set was built by four people in code, with the product design and the interface prototype
contributed by a fifth. Roles follow what each person actually shipped, not a title list.

| Person             | Handle        | What they own                                                                                     |
| ------------------ | ------------- | ------------------------------------------------------------------------------------------------- |
| Christopher Gijoh  | `@tophrr`     | Project lead. The Android client (Compose, Room, navigation, the safety ladder), the Worker and its contract, continuous integration, the signed release and the project documents |
| Tora Alvaro        | `@toraaxlv`   | The Worker: the typed contract stub, real generation behind it, and the corpus. Also the Companion modes on the client and the crisis-card split |
| Christian Oroh     | `@repyh`      | Safety and Companion work on the client: the reply path with its offline fallback, the offline exercise library, the consent gate split and Today's Action |
| Evan               | `@VANTER25`   | Testing and evidence: the test plan, the safety suite, the Device matrix and the instrumented Room tests |
| Nabeel             |               | Product design and ideation, and the UI and UX: the interface prototype in Figma, the product concept, the launcher icon and the illustrations |

Commit history is the source for this table. Two of the earlier commits are authored under a second git
name for the same person, so a per-name count understates the contribution.

## License

The source code is released under the Apache License 2.0. The full text is in `LICENSE`.
