# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository. It holds what every session needs; the detail lives in `docs/`, one page per area, each named below. Read the page before changing its area.

## Project Overview

**Sleeves Up**: a native Android and iOS check-in/check-out tracker built around **showing up**, not hours cleared. It records presence-gated intervals, shows what each day held, and counts the days shown up for. The name is a string only (`app_name` and the copy that spells it out). Package, `applicationId`, Gradle build, types and file names all say CheckIn. Its metaphor is glossed once, in the Play listing, and used in the app only by one habit reminder title (the words it must never use are in `docs/product-rules.md`).

**Rules:**
- Net time = sum of completed intervals per day (open intervals excluded). Nothing is ever subtracted from an interval.
- Every day counts — 7 days a week, no weekend or holiday exemption.
- **A day counts because it has a session.** No target, no half-day tier, no deficit: 45 minutes counts exactly as much as nine hours.
- Hours are a **plain quantity with no direction** everywhere (totals, charts, screen-reader text, CSV) — never a ring fill, colour ramp, superlative or comparison with the user's own best.
- **Sessions are immutable** — no edit, delete or manual entry. The one write to a closed row is sync's restamp, when two devices closed the same session apart and every device keeps the close that won (`RecordMerge`).
- Every check-in **and** check-out is gated by a presence check: camera-HAL face detection (offline, no image captured), with **device unlock** as the fallback.
- **Habits are separate records, viewed one at a time**, each with its own sessions, calendar, Reports, CSV, reminder time, snooze length and notification channel. **Nothing compares, ranks or totals two habits.** No two active habits share a reminder minute. **One open session across all habits**; the switcher locks to it while it runs.
- Local first: Room is the record, and CSV export goes via the share sheet. The free app makes no network call; Play's in-app update check is IPC to the Play Store app. **Paid sync** (a one-time Play purchase) is the only network use: the record goes to the sync server over https, only after the user finishes setup. Every app build names that server (`SYNC_BASE_URL`), and packaging one fails without it. The server pings an account's iPhones through APNs to sync (no SDK in the app); Android syncs before each habit reminder instead. The server contract is [`docs/sync-api.md`](docs/sync-api.md). The record rides Android's own backup.

## Build and test

Gradle needs a **JetBrains JDK 21** daemon (Android Studio's bundled one). Versions, the Spark BOM, R8 and the Kotlin compatibility notes are in [`docs/build-and-ci.md`](docs/build-and-ci.md).

```bash
export JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew check                  -Dorg.gradle.java.installations.paths="$JBR"  # Everything below that verifies, as CI does (needs SYNC_BASE_URL; add -x :shared:iosSimulatorArm64Test to skip the simulator)
./gradlew :app:testDebugUnitTest -Dorg.gradle.java.installations.paths="$JBR"  # JVM unit tests
./gradlew :shared:jvmTest        -Dorg.gradle.java.installations.paths="$JBR"  # shared module's tests, JVM
./gradlew :shared:linkDebugTestIosSimulatorArm64 -Dorg.gradle.java.installations.paths="$JBR"  # shared tests, built for iOS
./gradlew :shared:iosSimulatorArm64Test -Dorg.gradle.java.installations.paths="$JBR"  # ...and run (needs an iOS simulator runtime)
./gradlew :app:assembleDebug     -Dorg.gradle.java.installations.paths="$JBR"  # Build debug APK (needs SYNC_BASE_URL)
./gradlew :app:installDebug      -Dorg.gradle.java.installations.paths="$JBR"  # Install on a device (needs SYNC_BASE_URL)
./gradlew staticAnalysis         -Dorg.gradle.java.installations.paths="$JBR"  # ktlint + detekt
./gradlew :app:verifyLicenseCoverage -Dorg.gradle.java.installations.paths="$JBR"  # licence list vs classpath
./gradlew :app:verifyDocMap          -Dorg.gradle.java.installations.paths="$JBR"  # this file vs the tree
./gradlew :app:verifyMergedManifest  -Dorg.gradle.java.installations.paths="$JBR"  # release manifest vs allowlist
./gradlew :app:verifyPackagedFonts   -Dorg.gradle.java.installations.paths="$JBR"  # release APK fonts vs res/font
./gradlew :app:verifyComposableLength -Dorg.gradle.java.installations.paths="$JBR"  # no composable past 120 lines, bar a list
./gradlew :app:bundleRelease         -Dorg.gradle.java.installations.paths="$JBR"  # Play bundle (needs SYNC_BASE_URL and keystore.properties)
./gradlew :app:lintDebug             -Dorg.gradle.java.installations.paths="$JBR"  # Android lint
./gradlew ktlintFormat           -Dorg.gradle.java.installations.paths="$JBR"  # Auto-fix formatting
```

Single test class: `./gradlew :app:testDebugUnitTest --tests "com.checkin.app.data.ConsistencyStatsTest"`. The iOS app: `ios/generate.sh` writes its Xcode project, `ios/test.sh` runs every iOS test as CI does; see `ios/README.md`.

- **Layout.** The Gradle root is the repo root. The Android app is in `android/` but its project path is still **`:app`** (APK `app-release.apk`). Beside it: **`shared/`** (`:shared`, Kotlin Multiplatform: `jvm()`, `iosArm64()`, `iosSimulatorArm64()`, no Android target) and **`ios/`** (SwiftUI, generated from `ios/project.yml`, linking `:shared` as `Shared`). The sync server is the separate `sleeves-up-platform` repository (`docs/sync-api.md`). Source paths in this file (`src/…`, `res/…`, `ui/…`) are under `android/`.
- **`build-logic/`** is the included build holding the `verify*` tasks and their tests; `android/build.gradle.kts` configures them. Every plugin and library version is in `gradle/libs.versions.toml`. The configuration cache is on, so no task may read the `Project` while it runs.
- **`:shared` is pure Kotlin**: `commonMain` may use only the standard library, `kotlinx-datetime` and `kotlinx-serialization-json` (the record's and sync's encodings only, in `record/` and `sync/`), in the same packages the code had in the app. **`java.*` compiles on the JVM and fails only for iOS**, so build an iOS target before calling a shared change done. The app keeps `java.time` and converts at the boundary.
- **Three identities.** `rootProject.name` `CheckInApp`; `namespace` `com.checkin.app`; `applicationId` `com.nexusai.checkin.app` (shipped, permanent). The launcher is **`com.nexusai.checkin.app/com.checkin.app.MainActivity`**. iOS: `com.nexusai.sleevesup`, app group `group.com.nexusai.sleevesup`.
- **SDKs.** `compileSdk` 37, `targetSdk` 36 (a bump is behaviour work of its own), **`minSdk` 31**. **Never read `POST_NOTIFICATIONS` with a bare `checkSelfPermission`**: below 33 it reports DENIED and every notification goes silently dead. Use `holdsNotificationPermission` in `notify/Notifier.kt`.
- **Tests are pure JVM** (`android/src/test/java/com/checkin/app/`): no Robolectric, no mocking library, **no `androidTest`**. Fakes live in `testing/`, one per seam (`FakeCheckInSessionDao`, `FakeTimeSource`…). `:shared` tests use `kotlin.test` and run on the JVM and iOS. **Kotlin/Native rejects a comma in a backticked test name.** Collect a ViewModel's events on `UnconfinedTestDispatcher(testScheduler)`.
- **Room migrations: no gate catches a broken one.** Install the previous build, seed it, then install over it (`RecordMigrationTest` runs the SQL, not the install). The record has no destructive fallback. Schemas are exported to `android/schemas/` and committed.

## Workflow

- **IMPORTANT — every change ships through `develop`.** `main` holds only what is released; `develop` collects the next release. Each change is its own branch off `develop`, named `feat/`, `fix/`, `refactor/`, `perf/`, `docs/`, `test/` or `chore/`, and **its PR targets `develop`, never `main`**, squash-merged. `develop` reaches `main` by a merge commit, never a squash. Only a `hotfix/` branch is cut from `main`; `main` is then merged back into `develop`.
- **Versioning.** `VERSION_CODE` in `gradle.properties` and `CURRENT_PROJECT_VERSION` in `ios/project.yml` are the build day as `YYYYMMDD` (`YYYYMMDDNN` for a same-day rebuild), strictly increasing per store. A release is tagged `android/vX.Y` or `ios/vX.Y`, **once its store has it live**, on the `main` commit the live build came from. Never tag anything else, and never move or reuse a pushed tag.
- **Static analysis**: ktlint plus detekt (`staticAnalysis`), with **no baseline**, and every Kotlin or Swift compiler warning fails its compile. Answer a finding with a fix, or with a site-level `@Suppress` that carries the reason. `ktlintFormat` is the arbiter of style. A guard that reconciles two sets (docs vs tree, licences vs classpath) fails in **both** directions, or says in its own text which one it leaves uncovered; plant the defect and watch it fail before trusting it.
- **Pre-commit hook** (`git config core.hooksPath githooks`): runs `staticAnalysis` when a `.kt`/`.kts` file is staged, and refuses keystores and `local.properties`. The pre-push hook refuses a tag that is misnamed or not on `main`.
- **`verifyDocMap`** fails when a main-source `.kt` file is not named in **this file** (a `docs/` page does not count), when a backticked `….kt` path here or in `docs/` resolves to nothing, or when a source comment names a `Type.member` that no longer exists. A new file gets a line in Key Source Paths. It checks names, never values: grep the source for any version, count or SDK level a doc states.
- **Platform API semantics come from the primary source.** Before building a rule on an API's value range, nullability or guarantee, read the platform's own source or javadoc (AOSP, since `developer.android.com` reference pages fetch empty), or probe the device with a local, never-committed log; recalled semantics have been wrong twice.
- **CI** has one job per app, run only when a change reaches it: **Android** is `./gradlew check`, **iOS** the shared tests on a simulator and the app's own. No check is required to merge, so read the result before merging, and run `check` (and the iOS tests for a shared or iOS change) first. Rulesets, signing and action pinning: [`docs/build-and-ci.md`](docs/build-and-ci.md).

## Architecture

**MVVM: Jetpack Compose drawn with Spark (`com.adevinta.spark`) + Room + a foreground service + CameraX/Camera2 face detection + BiometricPrompt**, with manual DI: `CheckInApplication` holds an `AppContainer`. Each ViewModel exposes **one** `UiState` `StateFlow` over Room `Flow`s and is JVM-tested with fakes. Pure rules live in `:shared` and are used by both apps. The detail is in [`docs/architecture.md`](docs/architecture.md): the Room schema, its migrations, the stores, the service and the gate.

```
UI (4 tabs + detail screens, Spark) → ViewModel (one UiState) → Repository → Room DAO → SQLite
                                    ↕
                    CheckInService (foreground service: the timer notification only)
                                    ↕
        Presence gate: CameraX preview + Camera2 HAL face metadata → BiometricPrompt fallback
```

- **`record.sqlite`** (Room, version 4; the record's schema 3): `habits`, `sessions`, `session_meta`, `nudges`, `nudge_events`, `outbox` and `sync_position`, with the triggers of shared `RecordSchema` run at every open. Nothing derived is stored: a session's day, length and close come from its start, zone and meta (`RecordDays`). Local state lives in three prefs stores by backup policy: `settings` travels, `onboarding` and `device` never do.
- **The DB row is authoritative.** `CheckInService` only shows the timer notification, and every command reconciles against the row.
- **`PresenceGate` is the single entry point** and the only `CAMERA` request. It has two callers: the root gate in `AppRoot`, for notification and widget taps, and the in-app gate in `AppNavScaffold`.

## Key Source Paths

Packages are under `android/src/main/java/com/checkin/app/`. Files marked **shared** are under `shared/src/commonMain/kotlin/com/checkin/app/` in the same package, and are pure and used by both apps. Each file's KDoc holds its detail.

- **root** — `CheckInApplication` (holds the container), `MainActivity` (`FragmentActivity` for BiometricPrompt; intents, root-gate outcomes).
- **`time/`** — `TimeSource` (clock, zone, `dayTrigger`). Shared: `DayClock` (rollover timing).
- **`data/`** — shared: `ConsistencyStats` (+ `countedThrough`), `MonthSteps`, `SessionRhythm`, `HabitRules`, `HabitWrites` (select/archive/restore rules), `HabitFacts`.
- **`data/local/`** — the record (`record.sqlite`, `docs/app-data.md`). `RecordEntities` (its seven tables as Room entities, `SessionJoin`, `RecordConverters`), `AppDatabase` (`MIGRATION_1_2`, the record migration from 2 or 3, `seedIfEmpty`, `openCheck`), `LegacyStores` (the prefs files the migration folds in, then deletes), `CheckInSession` + `CheckInSessionDao`, `Habit` + `HabitDao` (no delete), `NudgeDao` (nudges and their events), `OutboxDao`. Shared: `DailyAggregate`, `ClosedBy`, `RecordMigration` (today's tables into the record, over a `MigrationSql`; `RecordTables`, the tables and the open's statements, which iOS runs too).
- **`data/repository/`** — `CheckInRepository` (`checkIn`, `checkOut`, `checkOutAt`, `closeOf`), `HabitRepository`, `RecordWriter` (each write one transaction, with its outbox entry while sync is on).
- **`record/`** — shared only: the record of schema 3 (`docs/app-data.md`). `RecordSchema` (the trigger text both apps run), `RecordRows` (its rows and a `ChangeSet`), `RecordValues` (enums by frozen key), `RecordFormats` (day, `HH:MM`, ISO snooze, zone), `Uuid7` (ids), `RecordCodec` (a change set's strict JSON and its validation), `RecordDays` (what is derived, never stored: day, midnight, totals, the selection shown), `NudgeRecord` (a reminder day read from nudges and their events).
- **`sync/`** — paid sync. `DeviceStore` (the `device` store: this install's id, the account, sync's bookkeeping; never backed up), `KeystoreSecretBox` (seals the token under a Keystore key), `SyncApi` (every call a request to a link; `SyncTransport`), `HttpSyncApi` (the transport over `HttpURLConnection`), `LocalRecord` (sync's reads and transactions on the record: apply, join, rejoin, snapshot), `SyncRunner` (a round, setup's upload and download, catching up, leaving), `SyncAccount` (setup's steps, devices, deletion), `SyncSessions` (the lease and the push-first check-out; `SyncRefusals`), `SyncPurchases` (`PlayPurchases`, `PurchaseSettler`). Shared, the platform's contract (`docs/api.md` in the platform repository): `SyncRelations` (link relations), `UriTemplate` (RFC 6570's three forms), `HalDocument` (links, CURIEs, embedded), `SyncProblem` (a refusal's code), `SyncResources` (the representations, `SyncLinks`, request bodies), `RecordMerge` (the per-table merge rules), `AccountJoin` (a joining device's unused habits), `OutboxSplit` (entries and push pages within their limits), `SyncRules` (setup stage from facts, a refusal's round action, the lease).
- **`di/`** — `AppContainer`.
- **`platform/`** — side-effect seams: `KeyValues` (one prefs file as a key-value store), `SettingsStore` (the `settings` store: the habit shown), `SeenPrompts` (the `onboarding` store), `LanguageSettings`, `CsvExporter`, `AppUpdates`; `UpdatePrompt` (pure). Shared: `CsvFormat` (frozen columns).
- **`widget/`** — `CheckInWidgetProvider` (path frozen), `WidgetFace` (pure), `WidgetViews`, `WidgetSync`, `HomeWidgets`; `CheckInTileService` (the Quick Settings tile, the widget's door in the shade, never offered in the app; path frozen).
- **`service/`** — `CheckInService` (timer notification only), `ServiceReconciler` (pure), `ServiceController`.
- **`session/`** — `SessionActions` (gated check-in/out with every side effect), `SessionSync` (what it asks sync first; `Off` when sync is), `SessionLifecycle` (package map in its KDoc), `SessionWatchdog`, `SessionAlarms`, `SessionAlarmReceiver`, `SessionRestoreReceiver`. Shared: `SessionSchedule`, `SessionRules` (the record's invariants), `SessionClock`.
- **`notify/`** — `NotificationChannels`, `HabitChannels`, `HabitSync`, `NotificationIds`, `NotificationSpec`, `NotificationDismissReceiver`, `LaunchExtras`, `NotificationFactory`, `Notifier` (+ `NotificationDelivery`, the pure guard), `StringResolver`.
- **`notify/nudge/`** — habit reminders: `NudgeCatalog`, `NudgeLog` (rings and answers as record rows), `NudgeAlarms` + `NudgeAlarmReceiver`, `NudgeDispatcher` (the only poster), `NudgeResponseReceiver`, `GuardedNudges`, `PostedNudges`, `NudgeWorker` (hourly backstop). Shared: `Nudge`, `NudgeVoice`, `NudgeDay`, `NudgeResponse`, `NudgeConfig`, `NudgeSchedule`, `NudgeEligibility`, `NudgePlan` (iOS's ladder planner).
- **`launch/`** — `TapResolver` (every nudge, widget and picker tap). Shared: `TapRouting`.
- **`ui/`** — `AppRoot` (ranks tour → account join → naming → picker/gate → widget page → nav host), `SplashExit`.
- **`ui/update/`** — `AppUpdateOffer`, `UpdateCheckTurn`.
- **`ui/checkin/`** — `CheckInScreen`, `CheckInViewModel`, `SessionTimer`, `DoorIcons` (the door, its path held once in `values/icon_paths.xml`), `CheckOutSignal` + `CheckOutCelebration`.
- **`ui/history/`** — `HistoryScreen`, `HistoryViewModel`, `CalendarGrid`. Shared: `CalendarMonth`.
- **`ui/reports/`** — `ReportsScreen`, `ReportsCards`, `ReportsViewModel`. Shared: `ReportScope`, `ReportFigures`, `ReportsSeries`.
- **`ui/settings/`** — `SettingsScreen`, `LanguageRow`.
- **`ui/sync/`** — `SyncScreen` (setup step by step, then sync's state, devices and deletion), `SyncViewModel`, `SyncIntro`, `JoinAccountScreen` (first run's sign-in and download).
- **`ui/habits/`** — `HabitsViewModel` (one activity-scoped instance), `HabitsScreen`, `HabitEditorSheet`, `ArchivedHabitsScreen`, `HabitForm`, `NameHabitScreen` (first-run naming), `HabitPickerScreen` (the widget's picker), `HabitNameRow`, `ReminderTimePicker` (the one Material component left), `SnoozeLengthPicker`.
- **`ui/presence/`** — `PresenceGate`, `PresenceCheckSignal`, `CameraDisclosureScreen`, `GateMessageScreen`, `PresenceCheckScreen`, `PresenceViewfinder`, `GateStage`, `PreviewGeometry` (pure), `DeviceUnlock`, `PresenceHardware`, `CameraReadings`. Shared: `FaceBox`, `FaceDetectSupport`, `PresenceCheckRules` (pass and fallback timings).
- **`ui/about/`** — `AboutSection`, `LicensesScreen`, `Feedback`, `OpenSourceLibraries` (hand-maintained licence list), `ExternalLinks` (every outbound intent).
- **`ui/navigation/`** — `Screen` (`allScreens`, the one registry), `AppNavScaffold`, `BottomNavigationBar`, `NavigationGraph`, `HabitSwitcher`, `HabitSwitcherSheet`.
- **`ui/welcome/`** — `WelcomeScreen`, `WelcomePages`, `VideoPlayback`, `TourProgressBar`, `TypedLinesPage`, its glimpses `WeekGlimpse`, `ReminderGlimpse` and `PresenceGlimpse`, and `WidgetPageState`. Shared: `FirstRun`, `TypingTimeline`, `GlimpseStage`, `TourTap` (the playing tour's tap zones and hold).
- **`ui/components/`** — shared building blocks: `EmptyState`, `PageDots`, `BrandGrid`, `ConstrainedContent`, `MonthStepper`, `ActionRow`, `SessionIntervalRow`, `SectionCard`, `ChartCard`, `LocalSnackbarHostState` (+ `AppMessages`, plain messages posted from the scaffold's scope), `AppSnackbar`, `FullScreenMessage`, `HabitExample`, `AnimationsEnabled`, `KeyboardDismiss` (a blank-space tap puts the keyboard away), `MirroredIcon`, `AppIcons`, `AppIconButton`, `ChoiceDialog`, `RowGroup`, `SettingRow`, `SheetHeader`, `DesignTokens` (spacing, size and motion tokens). Shared: `BrandGridMotion`.
- **`ui/components/charts/`** — `DonutChart` + `DonutChartDefaults`, `LineChart`, `BarChart`. Shared: `ChartGeometry`.
- **`ui/theme/`** — `Color`, `Theme` (`CheckInAppTheme`, the only `SparkTheme`), `Type`.
- **`util/`** — `TimeFormat` (every user-facing date, clock and duration), `LatinDigits`, `DisplayLocale`, `AppLanguage`, `AnimationScale`, `RetryBackoff`. Shared: `TimeUnits`, `DurationParts`.

## Rules pages

A rule about one type lives in that type's KDoc, beside the code. What no single type can hold is on five pages; read the page before changing its area.

- [`docs/product-rules.md`](docs/product-rules.md) — the policy no file owns, with its reasons: no daily target, hours without direction, no habit comparison, the binary calendar, flat History, the gauge, no red, no image, the never-dead-end gate, no pause, the widget as a door, no debug branch.
- [`docs/app-data.md`](docs/app-data.md) — the record column by column, its derived values and local stores, and sync on the device case by case (merging, the lease, setup, joining, leaving).
- [`docs/invariants.md`](docs/invariants.md) — rules kept in several places at once: one open session, habit identity (uuid), the reminder ladder, scheduler state, unique reminder minutes, channels as the only opt-out, gated notification check-out, frozen persisted names, the emptied tray.
- [`docs/first-run.md`](docs/first-run.md) — first run's one path, the update offer's turn, the widget page.
- [`docs/ios-rules.md`](docs/ios-rules.md) — eight Android rules that take a different form on iOS, and bind its code. The reasoning is in `docs/ios-decisions.md`.

Languages and Spark are in [`docs/conventions.md`](docs/conventions.md), the network line in [`docs/sync-api.md`](docs/sync-api.md), and the licence and font gates in [`docs/build-and-ci.md`](docs/build-and-ci.md).

## Conventions

Detail and reasoning for each are in [`docs/conventions.md`](docs/conventions.md).

- **Every visual value comes from [`docs/design-system.md`](docs/design-system.md).** A value it does not hold is asked of the owner first, then added there and to both platforms' token files in the same change. Android is the reference look.
- Kotlin official style; Composables PascalCase.
- **Time arithmetic uses named unit constants** (`TimeUnits`), never an inline `60 * 60 * 1000`.
- **`ui/components/`** holds what a second screen would otherwise copy wrongly. Layout private to one screen stays in that screen.
- **One `uiState` per screen**, collected with `collectAsStateWithLifecycle`. Each screen calls `onResumed()` from `LifecycleResumeEffect`. **`dayTrigger` must stay deduped**, and every tick reads `today()`.
- DAO and repository calls are `suspend` or return `Flow`; Room via KSP.
- **The day hue is `dayColor()`**: one colour, never a second colour for a worse day, never an alpha derived from a duration.
- **User-facing dates, clocks and durations are formatted only in `util/TimeFormat`**, which takes a `TimePatterns` with no default. **`date_key` stays ISO.**
- **Typography**: Outfit for display, headline and title, read through `LocalAppTypography`; Manrope for body and label, through Spark's typography; Plex Arabic replaces both under Arabic. Ticking figures need `tabularFigures()`.
- **Reminder naming.** A *session reminder* is the open session's "Still checked in?"; a *habit reminder* is a habit's daily ladder (`notify/nudge/`).
- **String casing** follows the header of `strings.xml`. **A count the user reads goes through `<plurals>`.**
- **Spark** over Material 3 in mudda's palette. `CheckInAppTheme` builds the only `SparkTheme`. Use Spark's buttons, cards and `LeboncoinIcons`, and route icon buttons through `AppIconButton`.
- **The brand mark is generated** by `release-assets/src/release_assets/icons.py` (`uv run --project release-assets icons`), never hand-edited. Store copy, screenshots and the feature graphic are in `release-assets/`.
