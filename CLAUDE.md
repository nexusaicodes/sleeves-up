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

**`make` lists every command**, and CI and the git hooks run the same ones. A bare verb covers all this machine can do (iOS needs a Mac), a suffix one part. Gradle needs a JDK 21, which `scripts/gradle.sh` finds (Android Studio ships one). Versions, the Spark BOM, R8 and the Kotlin compatibility notes are in [`docs/build-and-ci.md`](docs/build-and-ci.md).

```bash
make setup             # git hooks, and what this machine still lacks
make check             # everything, as CI does: check-android, check-ios, check-scripts
make test              # unit tests: test-android, test-shared (JVM), test-ios (simulator), test-scripts
make lint              # lint-kotlin (ktlint + detekt), lint-swift, lint-scripts
make format            # automatic fixes: format-kotlin, format-swift
make build             # build-android (debug APK), build-ios (simulator)
make build-android-release  # and build-ios-release: what CI adds on a PR into main; `check` builds no release
make install-android   # debug APK onto a device
make release-android   # guarded, signed .aab for Play; from main (needs keystore.properties)
make release-ios TEAM=…  # guarded, signed .ipa for App Store Connect; from main
make outdated          # newer releases of everything pinned
```

Packaging an app needs `SYNC_BASE_URL`. One test class: `make test-shared ARGS='--tests "com.checkin.app.data.ConsistencyStatsTest"'`, or `test-android` for one in `android/`. One Gradle task: `scripts/gradle.sh :app:verifyDocMap` (or `verifyLicenseCoverage`, `verifyMergedManifest`, `verifyPackagedFonts`, `verifyComposableLength`, `verifyVersions`, `lintDebug`; `:shared:verifyIosLicenseCoverage`). A shared change is not done until it compiles for iOS: `scripts/gradle.sh :shared:compileKotlinIosArm64`. The iOS app: `ios/README.md`.

- **Layout.** The Gradle root is the repo root. The Android app is in `android/` but its project path is **`:app`** (APK `app-release.apk`). Beside it: **`shared/`** (`:shared`, Kotlin Multiplatform: `jvm()`, `iosArm64()`, `iosSimulatorArm64()`, no Android target) and **`ios/`** (SwiftUI, generated from `ios/project.yml`, linking `:shared` as `Shared`). The sync server is the separate `sleeves-up-platform` repository (`docs/sync-api.md`). Source paths in this file (`src/…`, `res/…`, `ui/…`) are under `android/`.
- **`build-logic/`** is the included build holding the `verify*` tasks and their tests; `android/build.gradle.kts` configures them. Every plugin and library version is in `gradle/libs.versions.toml`. The configuration cache is on, so no task may read the `Project` while it runs.
- **`:shared` is pure Kotlin**: `commonMain` may use only the standard library, `kotlinx-datetime`, `kotlinx-serialization-json` (the record's and sync's encodings only, in `record/` and `sync/`) and `kotlinx-coroutines-core` (`sync/` only), under the same package names as the app. **`java.*` compiles on the JVM and fails only for iOS**, so build an iOS target before calling a shared change done. The app keeps `java.time` and converts at the boundary.
- **Three identities.** `rootProject.name` `CheckInApp`; `namespace` `com.checkin.app`; `applicationId` `com.nexusai.checkin.app` (shipped, permanent). The launcher is **`com.nexusai.checkin.app/com.checkin.app.MainActivity`**. iOS: `com.nexusai.sleevesup`, app group `group.com.nexusai.sleevesup`.
- **SDKs.** `compileSdk` 37, `targetSdk` 36 (a bump is behaviour work of its own), **`minSdk` 31**. **Never read `POST_NOTIFICATIONS` with a bare `checkSelfPermission`**: below 33 it reports DENIED and every notification goes silently dead. Use `holdsNotificationPermission` in `notify/Notifier.kt`.
- **Tests are pure JVM** (`android/src/test/java/com/checkin/app/`): no Robolectric, no mocking library, **no `androidTest`**. Fakes live in `testing/`, one per seam (`FakeCheckInSessionDao`, `FakeTimeSource`…). `:shared` tests use `kotlin.test` and run on the JVM and iOS. **Kotlin/Native rejects a comma in a backticked test name.** Collect a ViewModel's events on `UnconfinedTestDispatcher(testScheduler)`.
- **Room migrations: no gate catches a broken one.** Install the previous build, seed it, then install over it (`RecordMigrationTest` runs the SQL, not the install). The record has no destructive fallback. Schemas are exported to `android/schemas/` and committed.

## Workflow

- **IMPORTANT — every change ships through `develop`.** `main` holds only what is released; `develop` collects the next release. Each change is its own branch off `develop`, named `feat/`, `fix/`, `refactor/`, `perf/`, `docs/`, `test/` or `chore/` (or `claude/`, as a cloud session names its own), and **its PR targets `develop`, never `main`**, squash-merged. `develop` reaches `main` by a merge commit, never a squash. Only a `hotfix/` branch is cut from `main`; `main` is then merged back into `develop`.
- **Versioning.** Build numbers are the build day, strictly increasing per store: Android's `VERSION_CODE` in `gradle.properties` is `YYYYMMDD`, **never longer** (Play refuses a code far above the last), and iOS's `CURRENT_PROJECT_VERSION` in `ios/project.yml` is `YYYYMMDDNN`, **always with its counter** from `01`; `verifyVersions` holds the form. A release is tagged `android/vX.Y` or `ios/vX.Y`, **once its store has it live**, on the `main` commit the live build came from. Never tag anything else, and never move or reuse a pushed tag.
- **Static analysis**: ktlint plus detekt (`staticAnalysis`) and SwiftLint (`make lint-swift`), with **no baseline**, every Kotlin or Swift compiler warning fails its compile, and so does any Android lint warning. Answer a finding with a fix, or with a site-level `@Suppress` (`swiftlint:disable`) that carries the reason. `ktlintFormat` is the arbiter of style. A guard that reconciles two sets (docs vs tree, licences vs classpath) fails in **both** directions, or says in its own text which one it leaves uncovered; plant the defect and watch it fail before trusting it.
- **Git hooks** (`make setup`): pre-commit lints what is staged (Kotlin, Swift, scripts, workflows) and refuses signing keys, `keystore.properties` and `local.properties`. Pre-push refuses a tag that is misnamed, not on `main`, or not the version its commit builds. **`scripts/` and the hooks have tests** (`scripts/test.sh`): a new rule there gets a case it passes and a defect it refuses.
- **Updates are by hand**: `make outdated` lists them. Read the notes, bump one group at a time, run `make check` and both release builds. Spark goes alone.
- **`verifyDocMap`** fails when a package is missing from Key Source Paths below or a listed one is gone, when a backticked `.kt` or `.swift` path or type name here, in `docs/` or in a skill resolves to nothing, or when a source comment names a `Type.member` that no longer exists. A platform's or library's name goes in `docs/external-names.txt`, where an unused one fails too. It checks names, never values: grep the source for any version, count or SDK level a doc states.
- **Skills** (`.claude/skills/`): `/review-change` reviews a branch or PR in full, copy and parity included, and `/parity` compares one feature on the two apps. Both report, and change nothing until told what to fix. They point at the rules pages for what a page holds.
- **Platform API semantics come from the primary source.** Before building a rule on an API's value range, nullability or guarantee, read the platform's own source or javadoc (AOSP, since `developer.android.com` reference pages fetch empty), or probe the device with a local, never-committed log; never rely on recalled semantics.
- **CI** has one job per app, run only when a change reaches it: **Android** is `make check-android`, **iOS** `make check-ios`, and **Scripts** always runs `make check-scripts`. A PR into `main` also builds each app's release (`make build-android-release`, `make build-ios-release`), and only that PR does. No check is required to merge, so read the result before merging, and run `make check` first. Rulesets, signing and action pinning: [`docs/build-and-ci.md`](docs/build-and-ci.md).

## Architecture

**MVVM: Jetpack Compose drawn with Spark (`com.adevinta.spark`) + Room + a foreground service + CameraX/Camera2 face detection + BiometricPrompt**, with manual DI: `CheckInApplication` holds an `AppContainer`. Each ViewModel exposes **one** `UiState` `StateFlow` over Room `Flow`s and is JVM-tested with fakes. Pure rules live in `:shared` and are used by both apps. The detail is in [`docs/architecture.md`](docs/architecture.md): the Room schema, its migrations, the stores, the service and the gate. What a check-in, a notification check-out and a habit reminder pass through, hop by hop on both apps, is in [`docs/flows.md`](docs/flows.md); a change to a hop changes it too.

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

Every package, by what it holds and the types to start from; `verifyDocMap` holds this list to the tree. What each file does is in its KDoc. A package is under `android/src/main/java/com/checkin/app/`, under `shared/src/commonMain/kotlin/com/checkin/app/` (pure, used by both apps), or split between the two under one name.

- **root** — `MainActivity` (every intent, and what the root gate decided) and `CheckInApplication` (holds the container).
- **`time/`** — the clock, the zone and the day's rollover: `TimeSource`; shared `DayClock`.
- **`data/`** — shared: the rules over the record and the habits (`ConsistencyStats`, `SessionRhythm`, `HabitRules`, `HabitWrites`) and `HabitDraft`, a habit as its form holds it.
- **`data/local/`** — the record in Room (`docs/app-data.md`): `AppDatabase` (its migrations and `seedIfEmpty`), the entities and DAOs, `LegacyStores`. Shared: `RecordMigration`, `DailyAggregate`, `ClosedBy`.
- **`data/repository/`** — the one gateway to each table: `CheckInRepository`, `HabitRepository`, over `RecordWriter` (each write one transaction, with its outbox entry while sync is on).
- **`record/`** — shared: the record of schema 3 as both apps read and write it. `RecordSchema` (the triggers), `RecordDays` (what is derived, never stored), `RecordCodec` (a change set's JSON), `NudgeRecord`.
- **`sync/`** — paid sync, written once in `:shared`. The app's side: `HttpSyncTransport`, `LocalRecord`, `DeviceStore` (never backed up), `SyncPurchases`, `SyncSessions` (the session layer's door to it). Shared: the platform's contract (`docs/api.md` in the platform repository), its client `SyncApi`, `ServerMessage` (the server's words for a refusal the build does not know), `SyncRunner` (a round, setup's upload and download, leaving), `SyncAccount` (setup's steps, joining, devices, deletion) and `LeasedSessionSync` (the lease, the push-first check-out) over ports each app implements (`SyncRecord`, `SyncStore`, `SyncTransport`, `SyncEffects`), and the pure rules, `RecordMerge`, `AccountJoin`, `OutboxSplit`, `SyncSetupRules`, `SignInCode`, `CodeWait`.
- **`di/`** — `AppContainer`, where everything is built.
- **`diagnostics/`** — shared: `FailureLog`, the failures the feedback email lists (a type and a code, never a message).
- **`platform/`** — seams over Android's side effects: `Diagnostics` (`guarded`, the broad catch that records), `KeyValues` and the stores on it (`SettingsStore`, `SeenPrompts`), `LanguageSettings`, `CsvExporter`, `AppUpdates`. Shared: `CsvFormat` (frozen columns).
- **`widget/`** — the home-screen widget and the Quick Settings tile: `CheckInWidgetProvider` and `CheckInTileService` (paths frozen), `WidgetFace` (all it may show), `WidgetUpdater`.
- **`service/`** — `CheckInService`, the timer notification only, with `ServiceController` and `ServiceReconciler`.
- **`session/`** — what happens to a session: `SessionActions` (gated check-in and check-out with every side effect), `CheckOutSignal` (the check-out the root celebrates), `SessionLifecycle` (package map in its KDoc), `SessionWatchdog`, `SessionAlarms`. Shared: `SessionRules` (the record's invariants), `SessionSchedule`, `SessionClock`.
- **`notify/`** — notifications: `Notifier` (guarded posting; the package map in its KDoc), `NotificationChannels`, `HabitChannels`, `HabitFollower`, `NotificationIds`.
- **`notify/nudge/`** — habit reminders: `NudgeDispatcher` (the only poster), `GuardedNudges` (what everything outside calls), `NudgeWork` (what it guards), `NudgeAlarms`, `NudgeLog`, `NudgeCatalog`. Shared: `NudgeDay` (the ladder), `NudgeEligibility`, `NudgeSchedule`, `NudgeConfig`, `NudgeVoice`, `NudgePlan` (iOS's planner).
- **`launch/`** — every nudge, widget and picker tap: `TapResolver`, `PresenceCheckSignal` (the gate the root is asked to show). Shared: `TapRouting`, `GateExpiry`.
- **`ui/`** — `AppRoot` (draws one surface at a time), `RootSurface` (ranks them: tour → account join → naming → picker/gate → widget page → nav host) and `SplashExit`.
- **`ui/update/`** — the in-app update offer: `AppUpdateOffer`, `UpdateCheckTurn`.
- **`ui/checkin/`** — the Check-In tab and the check-out celebration: `CheckInScreen`, `CheckInLayout` (how it fits a viewport), `CheckInViewModel`. Shared: `CheckInFit`.
- **`ui/history/`** — the History tab: `HistoryScreen`, `HistoryLayout` (how it fits a viewport), `HistoryViewModel`. Shared: `CalendarMonth`.
- **`ui/reports/`** — the Reports tab: `ReportsScreen`, `ReportsViewModel`. Shared: `ReportScope`, `ReportFigures`, `ReportsSeries`.
- **`ui/settings/`** — the Settings tab: `SettingsScreen`, `LanguageRow`.
- **`ui/sync/`** — sync's setup and state: `SyncScreen`, `SyncViewModel`, `JoinAccountScreen` (first run's sign-in).
- **`ui/habits/`** — managing, naming and picking habits: `HabitsViewModel` (one activity-scoped instance), `HabitEventSnackbars`, `HabitEditorSheet`, `HabitForm` (the one save rule), `NameHabitScreen`, `HabitPickerScreen` (the widget's), `ReminderTimePicker` (the one Material component).
- **`ui/presence/`** — the gate: `PresenceGate`, `PresenceCheckScreen` (over `PresenceCheckState`, `FaceCamera` and `PresenceCheckContent`), `DeviceUnlock`, `PresenceHardware`. Shared: `PresenceCheckRules` (pass and fallback timings), `FaceDetectSupport`, `FaceBox`.
- **`ui/about/`** — `OpenSourceLibraries` (the hand-maintained licence list), `ExternalLinks` (every outbound intent), `Feedback`.
- **`ui/navigation/`** — `Screen` (`allScreens`, the one registry), `AppNavScaffold`, `NavigationGraph`, `HabitSwitcher`, `HabitDrawer` (the sheet the switcher and the archived habits share).
- **`ui/welcome/`** — the tour and the widget page: `WelcomeScreen`, `WelcomeTour` (how it moves), `WelcomePages`, `TypedLinesPage`, `WidgetPageState`. Shared: `FirstRun` (first run's order), `TypingTimeline`, `GlimpseStage`, `TourTaps`.
- **`ui/components/`** — building blocks several screens share, `DesignTokens` (spacing, size and motion) first. Shared: `BrandGridMotion`, `PaidEdgeMotion`.
- **`ui/components/charts/`** — `DonutChart`, `LineChart`, `BarChart`. Shared: `ChartGeometry`.
- **`ui/theme/`** — `CheckInAppTheme` (the only `SparkTheme`), and the colours and type it is built from.
- **`util/`** — `TimeFormat` (every user-facing date, clock and duration), `LatinDigits`, `AppLanguage`, `AnimationScale`. Shared: `TimeUnits`, `DurationParts`.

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
- **A comment says what the code cannot**: a reason, an outside constraint, a trap. Short, no history, and nothing that a change elsewhere would make untrue.
- **Time arithmetic uses named unit constants** (`TimeUnits`), never an inline `60 * 60 * 1000`.
- **`ui/components/`** holds what a second screen would otherwise copy wrongly. Layout private to one screen stays in that screen.
- **One `uiState` per screen**, collected with `collectAsStateWithLifecycle`. Each screen calls `onResumed()` from `LifecycleResumeEffect`. **`dayTrigger` must stay deduped**, and every tick reads `today()`.
- DAO and repository calls are `suspend` or return `Flow`; Room via KSP.
- **The day hue is `dayColor()`**: one colour, never a second colour for a worse day, never an alpha derived from a duration.
- **User-facing dates, clocks and durations are formatted only in `util/TimeFormat`**, which takes a `TimePatterns` with no default. **`date_key` stays ISO.**
- **Typography**: Outfit for display, headline and title, read through `LocalAppTypography`; Manrope for body and label, through Spark's typography; Plex Arabic replaces both under Arabic, and Plex Devanagari under Hindi. Ticking figures need `tabularFigures()`.
- **Reminder naming.** A *session reminder* is the open session's "Still checked in?"; a *habit reminder* is a habit's daily ladder (`notify/nudge/`).
- **String casing** follows the header of `strings.xml`. **A count the user reads goes through `<plurals>`.**
- **Spark** over Material 3 in mudda's palette. `CheckInAppTheme` builds the only `SparkTheme`. Use Spark's buttons, cards and `LeboncoinIcons`, and route icon buttons through `AppIconButton` (a habit sheet's row through `RowIconButton`).
- **The brand mark is generated** by `release-assets/src/release_assets/icons.py` (`uv run --project release-assets icons`), never hand-edited. Store copy, screenshots and the feature graphic are in `release-assets/`.
