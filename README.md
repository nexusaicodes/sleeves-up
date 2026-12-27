# Sleeves Up

A personal tracker for Android and iPhone, built around **showing up**. It records time through presence-checked
**check-in / check-out** intervals and shows the record building up. There is no target and no
grade: a day counts because you turned up for it, not because its hours cleared a bar.

## What it does

- **Check in / check out**, each gated by an on-device face check with **device unlock** as the
  fallback. No photo is taken: the camera hardware reports where a face is in frame, as an outline,
  and the app reads only that outline.
- **A day counts if it has a session** — 45 minutes counts exactly as much as nine hours, every day
  of the week. Daily time is the sum of completed intervals. Hours appear in totals, charts and the
  export as a plain quantity: nothing is ranked against your best, and nothing is coloured red.
- **Today counts the moment you check out**, and never shows as missed before then, so the numbers
  only move up during a day.
- **Sessions are immutable** — no editing, deleting or manual entry.
- **A session reminder** every two hours while you're checked in; ignoring it costs nothing. A
  session you forget closes itself at midnight.
- **Habits** — a separate record for each thing you're showing up for. The top-bar switcher picks
  the habit every tab shows; nothing compares one habit with another. One session runs at a time,
  and the switcher stays on its habit until you check out. Habits are archived rather than deleted
  and can be restored, records intact, from the switcher's sheet.
- **Check-in reminders** — on by default, one per habit, around the time you choose, only on a day
  that habit has no session, then again after 10 minutes (10–45, chosen per habit), less often each
  time it is left alone (up to an hour apart), until you check in, skip the day or the day ends. Check In, Snooze and Skip today sit on the reminder; skipping is
  recorded nowhere but the reminder's own schedule. Two habits can't share a reminder time. Turn one
  off like any notification: long-press it, or find the habit's channel under **Habit Reminders** in
  Android's settings for the app.
- **Local first** — Room is the record, CSV export goes via the share sheet, and the free app makes
  no network call. The one paid feature, sync, sends the record over https to its server
  so every device signed in to the account holds the same record (`docs/sync-api.md`). The record, habits, reminder times and snooze lengths travel in Android's own cloud
  backup when the user has it turned on, and in a device-to-device transfer, so a new phone restores
  them.
- **English (UK) and Arabic**, chosen through Android's per-app language setting.

## Tabs

| Tab | What it shows |
| --- | --- |
| **Check In** | Live timer and the check-in/out button, with today's sessions a tap away |
| **History** | Monthly calendar marking every day you showed up; tap a day for its sessions |
| **Reports** | A month or all time: the numbers, days split, daily hours, hours by month, start times, sessions per day, and CSV export of that span |
| **Settings** | Manage habits (names, reminder times, snooze lengths, archive, restore), Sync (in a build that names a server), app language, and About: privacy, feedback, licences |

## Requirements

- Android Studio (ships the JetBrains JDK 21 the Gradle daemon needs)
- A device or emulator on **Android 12+** (min SDK 31, compile SDK 37, target SDK 36)
- **Notifications** permission, asked after the first-run tour; **Camera**, asked at the first check-in

## First build

1. Install Android Studio. The Gradle wrapper fetches its own Gradle (**9.8.2**), and finds the JDK
   Android Studio ships.
2. Name the sync server. Packaging an app fails without an https `SYNC_BASE_URL`, so put one in
   `~/.gradle/gradle.properties`, outside the repo:

   ```properties
   SYNC_BASE_URL=https://sync.invalid
   ```

   A placeholder like this one builds the whole free app; only sync's setup needs a real server.
3. Open the project in Android Studio and Run, or install from the command line:

   ```bash
   export JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
   ./gradlew :app:installDebug -Dorg.gradle.java.installations.paths="$JBR"
   ```
4. Turn on the pre-commit hook, once per clone: `git config core.hooksPath githooks`.

No signing key is needed: without `keystore.properties` a release APK takes the debug key, and only
the Play bundle (`:app:bundleRelease`) refuses. The iPhone app's first build is in
[`ios/README.md`](ios/README.md).

## Everyday commands

```bash
export JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:testDebugUnitTest -Dorg.gradle.java.installations.paths="$JBR"  # JVM unit tests
./gradlew :app:assembleDebug     -Dorg.gradle.java.installations.paths="$JBR"  # debug APK
./gradlew :app:installDebug      -Dorg.gradle.java.installations.paths="$JBR"  # install on a device
./gradlew :shared:jvmTest        -Dorg.gradle.java.installations.paths="$JBR"  # shared module's tests
./gradlew :shared:jvmTest        -Dorg.gradle.java.installations.paths="$JBR" --tests "com.checkin.app.data.ConsistencyStatsTest"  # one test class
```

A test in `android/` takes the same `--tests` on `:app:testDebugUnitTest`.

The Android app is in `android/` (Gradle project `:app`). `shared/` is a Kotlin Multiplatform
module holding the pure Kotlin both apps use, and `ios/` is the SwiftUI iPhone app; see
[`ios/README.md`](ios/README.md).

## Names

One product, several names. The code's predates the product's, and the shipped ones are permanent.

| Name | What it names |
| --- | --- |
| **Sleeves Up** | The product: both stores, the app's own text, this repository |
| CheckIn, `com.checkin.app` | The code: types, files and the Kotlin package |
| `CheckInApp` | The Gradle build |
| `com.nexusai.checkin.app` | The Android app's id on Play and on a device |
| `com.nexusai.sleevesup` | The iPhone app's bundle id |
| `:app`, `:shared` | The Gradle projects in `android/` and `shared/` |
| `sleeves-up-platform` | The sync server, a separate repository |

## Checks

```bash
./gradlew check                       # all of these and the unit tests, as CI runs them
./gradlew staticAnalysis              # ktlint + detekt (no baseline: fix or suppress at the site)
./gradlew ktlintFormat                # auto-fix formatting
./gradlew :app:verifyDocMap           # CLAUDE.md and docs/ name only what the sources hold
./gradlew :app:verifyLicenseCoverage  # in-app licence list matches the release classpath
./gradlew :app:verifyMergedManifest   # merged release manifest matches android/merged-manifest-allowlist.txt
./gradlew :app:verifyPackagedFonts    # release APK carries only the app's own res/font typefaces
./gradlew :app:verifyComposableLength # no composable runs past 120 lines, bar the listed exceptions
./gradlew :app:lintDebug              # Android lint
```

CI runs `check` for Android and the iOS app's tests on every PR that is not a draft, each only when a change reaches it. A second workflow submits the
release dependency graph, so Dependabot can raise alerts for Gradle libraries. To report a security problem, see
[SECURITY.md](SECURITY.md).

The pre-commit hook (step 4 of the first build) runs `staticAnalysis` when Kotlin is staged, and always
refuses to commit a keystore, `keystore.properties` or `local.properties`.

## Tech

Kotlin · Jetpack Compose (Spark over Material 3, a fixed ink-and-brass theme, light + dark) · Room via KSP · a
`specialUse` foreground service for the live timer notification · CameraX + Camera2 HAL face
detection · BiometricPrompt fallback · WorkManager · Play Billing and the platform's `HttpURLConnection` for paid sync. MVVM, one reactive `UiState` per screen, manual
DI (`AppContainer`). See [`CLAUDE.md`](CLAUDE.md) for architecture, conventions and non-obvious
behaviour.

## License

Apache License 2.0 — see [`LICENSE`](LICENSE). Third-party licences the app redistributes are listed
in-app under **Settings → Licences**. The list is hand-maintained, and
`./gradlew :app:verifyLicenseCoverage` fails the build if it and the release runtime classpath
disagree in either direction.
