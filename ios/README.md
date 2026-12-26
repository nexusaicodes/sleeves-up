# iOS

The iOS app (`SleevesUp/`), a SwiftUI app on the shared Kotlin code in [`../shared`](../shared),
which builds for `iosArm64` (devices) and `iosSimulatorArm64` (Apple-silicon simulators) as well as
for the JVM the Android app uses. CLAUDE.md's Key Source Paths lists the shared files.

What it does today: the welcome tour and the naming step for the seed habit; habits, created, renamed, archived,
restored and switched between, with one open session across all of them locking the switcher; the
shown habit's check-in and check-out, each through the presence gate, the open session counting up,
its sessions today, and the close of a forgotten session at its own midnight; and History, the
shown habit's month calendar and the sessions of a tapped day; and Reports, every figure and chart
for one month or all time, exported as CSV through the share sheet; and the open session's "Still
checked in?" reminders, whose Dismiss clears one and whose Check Out action opens the gate; and
each habit's reminder ladder, a first ring at its time and then rings again from one snooze length
on, less often while left alone, until a check-in, Skip today or midnight, with Check In, Snooze and Skip today on the reminder, planned ahead, timed, snoozed and
switched per habit, and replanned by background refresh while the app is not opened; and the open session's Live Activity on the Lock Screen and in the Dynamic Island,
whose Check Out opens the gate; and the home-screen widget, which opens the gate or the habit
picker; and paid sync, against the server every build names (`SYNC_BASE_URL`): its setup flow and the
lease and check-out route around every gated write, as on Android; and Settings, with the Habits link, the Sync row and About (version, what the app collects, the privacy
policy, feedback by email, rating on the App Store and the licences). Every tab re-reads at midnight while the app is open.
It runs on iPhone in portrait and on iPad in every orientation, where each screen is held to a
readable width (`readableWidth`, Android's 600) and History puts the day's sessions in a second
pane when the window is wider than tall; the gate's preview turns with the device. A store whose
read fails says so on its tab (`readFailed`) and is read again on the next switch or return.
Both bundles carry a privacy manifest (`PrivacyInfo.xcprivacy`): no tracking, and the reasons for
the defaults and file-timestamp reads. The app's declares the two things sync sends in the clear,
the email address and the purchase; the widget's collects nothing.

- **`Record/`**: the record, a [GRDB](https://github.com/groue/GRDB.swift) SQLite database with the
  Android app's `sessions` and `app_state` tables and `habits` columns (less Android's `channel_id`),
  and the same SQL (all three databases, table by table: `docs/grdb-architecture.md`). It lives in the app group `group.com.nexusai.sleevesup`'s container
  (`RecordLocation`), where the widget extension can read it; a record an earlier build kept in the
  app's own Application Support is moved there, with its journal, before its first open, and a
  record already in the group is never replaced. `SessionStore` makes every write through the shared `SessionRules`, so a session
  is refused, closed and measured as on Android; `HabitStore` makes every habit write through the
  shared `HabitRules` and `HabitWrites`; `SessionZones` keeps the open session's check-in zone.
  `HistoryStore` reads a month through `DailyAggregates` (Android's daily aggregate query, as the
  shared `DailyAggregate`) and draws each day in the shared `CalendarMonth`'s states. `ReportsStore`
  resolves the scope to one window (`ReportScope.resolve`) and takes every figure from the shared
  `ReportFigures`, reading the window's days and session starts over the identical range. Its
  export writes that window through the shared `csvLines` under `exportFileName`, byte for byte the
  file Android writes, and writes nothing for a window with no completed day.
- **`Gate/`**: the presence gate. `FaceWatcher` runs the front camera with an
  `AVCaptureMetadataOutput` for faces only, so the app receives face bounds and never a frame.
  `PresenceGateView` applies the shared `PresenceCheckRules`, falls back to `DeviceUnlock`
  (`LocalAuthentication`), and with no passcode set says where to set one (iOS rule 6). A pass
  plays the shared confirmation as Android does: shown no sooner than `MIN_LOOKING_MS` after the
  gate opens, then `Viewfinder`'s brackets let go of the face, turning brass and then widening as
  they fade while the preview dims, the brand mark settles where the idle frame sits with a success
  haptic, and the gate hands back after `CONFIRMATION_MS`. The confirmation runs in a
  view-scoped task, so dismissing the gate during it passes nothing. Everything over the preview
  is in the night scheme on night paper at `Opacity.overlayPanel`, with a status scrim at
  `Opacity.overlayDim` behind the status bar, whose symbols stay light in both appearances, and the fallback is Android's
  outlined button with the device's biometry symbol (a lock where the unlock is a passcode alone).
- **`Notify/`**: notifications. `SessionReminders` schedules the open session's reminders two-hourly
  from check-in up to its own midnight (the shared `SessionSchedule.remindersAhead`), only the first
  with a sound, in fixed slots that every read of the record re-syncs, so any close clears them.
  `NotificationTaps` and the `AppDelegate` (at the app's root, beside `SleevesUpApp` and
  `SessionText`, every session's durations and times) turn a tap
  on one, or its Check Out action, into the gate
  on Check-In, recorded as `ClosedBy.REMINDER_NOTIFICATION`. Notifications are asked for once, after
  a finished welcome tour and the naming step; a skipped tour asks at the first check-in instead. `HabitReminders` plans each active habit's
  ladder with the shared `NudgePlan.planLadders` (iOS rule 3) inside 52 of the 64 pending requests
  iOS keeps, and replaces the plan whenever what it reads changes: on open, on return, at midnight,
  after every check-in and check-out and on every reminder response. Each ring is its own request
  (`nudge-<uuid>-<fireAtMs>`, carrying its `dateKey`) in one thread per habit (`habit-<uuid>`), and
  every replan takes out of Notification Center every ring but the newest of each habit still
  ringing today (iOS rule 7). Another habit's session open today holds the re-rings, not the first
  ring, and the ladder resumes one snooze length after the day's last check-out. An ignored ladder
  backs off as on Android (`NudgeConfig.gapMs`: the snooze length, doubling per ring left alone, up
  to an hour), and the plan spaces its re-rings so. `NudgeLedger`
  (`nudges.sqlite`, apart from the record, as Android's `nudges.db`) is scheduler state, never the
  record: the plan and its cut (`plan_meta`, since migration v2), what was shown, for the wording
  rotation and the ladder's anchor, and each Snooze and Skip today (`responses`, v2, kept from the start of yesterday).
  `NudgeCatalog` is Android's English copy under the same frozen keys, and `ReminderSettings` each
  habit's minute, snooze length and on/off by uuid, with the same-minute rule: no two active
  habits, reminders-off ones included, share a minute, and every replan moves a later habit off an
  older one's minute (`resolveClashes`). The habit reminder's category carries Check In, Snooze and
  Skip today and no `.customDismissAction`, so a Clear is a ring left alone; `NotificationResponseRoute.route` turns an answer into what to do,
  and the `AppDelegate`'s async delegate method returns only after it is recorded and replanned, as
  a background launch needs. A tap or Check In shows its habit and opens the gate, as the shared
  `TapRouting.forHabit` decides, and counts as a snooze; Snooze moves the ladder one snooze length
  on and resets its back-off; Skip today ends its day. An answer from a ring that carries no
  `dateKey` (one planned by 1.0) records nothing. `BackgroundRefresh` asks the system to run app
  code six hours on, or five minutes before the plan's cut when that is sooner (every caller of
  `schedule()` reads the cut from the ledger, so none puts back a later request), closing a
  forgotten session and replanning (the identifier is in `SleevesUpInfo.plist`, merged into the
  generated Info.plist). An answer to a reminder runs the same steps (`refresh(responding:)`).
  iOS Settings' link to the app's notification settings opens the Habits screen.
- **`Common/`**: compiled into the app and the widget extension: `RecordLocation`,
  `SessionActivityAttributes`, `WidgetFace`, `OpenDoorIntent`, `Palette` (mudda's colours, Android's `Color.kt`
  values, following the system appearance; the `night*` colours over the camera preview are read
  from each role's dark half) and `Brand.xcassets` (the template `Mark` image).
- **`Theme/`**: the app's look, Android's on iOS's own behaviour: the system tab bar, navigation,
  sheets, lists and swipe-back stay, painted by `AppChrome` (paper bars, ink selection, Outfit
  titles). `AppFont` is Android's type split (Outfit for display, headline and title sizes,
  Manrope for body and label, IBM Plex Sans Arabic for both under Arabic), each style scaling with
  Dynamic Type; the faces are Android's own files in `android/src/main/res/font`, referenced by
  `project.yml` and registered in `UIAppFonts`. `BrandMark` draws the mark from the shared
  `BrandGridMotion`, still, settling or pulsing (the Check-In gauge), and honours Reduce Motion.
  `AppButtonStyle` is the primary (ink), secondary (brass), tertiary (outlined) and ghost set, and
  `Toast` and `.toast(_:)` the snackbar (the page's inverse at `Opacity.snackbar`, sliding down under the navigation bar), `MonthArrow` the month steppers' arrow (with
  `hiddenArrow` for Reports' all time), `EmptyState` the inline empty state (History's day slot,
  an empty Reports scope), `fitsSheetToContent()` a sheet opening at its content's height (the
  switcher's; the editor opens at full height, so the keyboard never resizes it). `Habits/HabitExample` is the cycling habit example the naming
  step's icon and the editor's placeholder share. `Spacing` and `Size` name the design system's spacing
  steps, role values and shared sizes, and `screenPadding()` is a scrolling screen's content padding;
  `Corner`, `Opacity` and `Motion` hold its shapes, alphas and timings. A text-size change while the app runs re-paints the bars already on screen
  (`AppChrome.refreshLiveBars`), since UIKit's appearance proxies reach only new bars. A tap anywhere but a text field puts the keyboard away (`KeyboardDismiss`, one tap on each window), and Return never saves. The Check-In action is brass-fill to check in and ink to check out; nothing
  is ever red, and vermilion marks only errors (a name problem, a failed save or check-in). The
  app-wide tint is ink, which is cream on the dark theme, so a system control that draws white
  over its tint takes a colour of its own: the Reminders switch brass. Settings rows come from
  `SettingsLabel`/`ExternalRow` under `SectionHeader`s, a button row that opens a screen trails a
  `DisclosureChevron`, corners come from `Corner` (surface, cell, chart bar), alphas from
  `Opacity` and the FastOutSlowIn easing from `Animation.fastOutSlowIn`, every value one of
  [`../docs/design-system.md`](../docs/design-system.md)'s tokens.
- **`Live/`**: the open session's Live Activity (iOS rule 4) and the widget's redraw.
  `SessionActivity` starts it at check-in, renames it with the habit and ends it at any close,
  re-synced on every read of the record as the reminders are; it starts once per session per
  install, so a dismissed one, or one ended by iOS's eight-hour limit, stays gone, while an update,
  which ends the old install's activities, starts it again. `SessionActivityAttributes` (compiled
  into the app and the extension) carries the habit's name and the session's span, never a figure.
  **`SleevesUpWidgets/`**, the widget extension, draws it: the habit, a clock the system counts up
  from check-in and stops at the session's midnight, and Check Out, a `sleevesup://session/check-out`
  link that opens the gate, recorded as `ClosedBy.TIMER_NOTIFICATION` (the Live Activity is iOS's
  timer notification). The scheme is registered in `SleevesUpInfo.plist`, so any app can open it:
  the widget and the Live Activity sign their links with a per-install key (`LinkKey`, kept in the
  app group), and the app ignores a link without it. Every gate says what it will write ("Check out
  of Gym") and is dismissed when the app returns after the shared `REQUEST_EXPIRY_MS`, as is a tap
  nobody answered.
  The extension also holds **the home-screen widget** (iOS rule 5), which states `WidgetFace` and
  never a figure: "Check in to <name>" for one active habit, "Check In" for several, "Check out of
  <name>" while a session is open, with the mark at full colour. It reads the record read-only from
  the app group's container and holds one entry, plus one at an open session's day boundary
  (`OpenSessionBoundary`), from which it draws the session closed; the app asks it to redraw (`WidgetRedraw`)
  whenever the open session or the active habits' names change, and after background refresh.
  Its tap, `sleevesup://widget/tap`, is routed in the app by the shared `TapRouting.forWidget`
  from the rows at the tap: the gate for the open session's check-out (recorded as
  `ClosedBy.WIDGET`), the gate for the one habit, or `HabitPickerView` ("Check in to…", names
  only), whose pick is routed as that habit's reminder would be. The widget's kind,
  `CheckInWidget`, is frozen once one is placed.
  From iOS 18 the extension also holds **the Control Center control** (`CheckInControl`, kind
  `CheckInControl`, frozen once placed), which reads the same face and names the same door: its
  button runs `OpenDoorIntent` (in `Common/`, so in both targets), which opens the app and hands
  the app delegate the widget's tap through `DoorTaps`. The intent is not discoverable and the app
  never offers the control. `WidgetRedraw` reloads it beside the widget.
- **`CheckIn/`**: the check-out celebration (`CheckOutCelebration`), raised by every gated
  check-out and never by the midnight close: the mark settling once (Android's schedule, already settled under
  Reduce Motion), the habit, "You showed up", the session's length and the closed session's own day,
  identical at any length, closed by a tap and closed on return after two minutes away. The
  Check-In screen: today's date, the mark breathing while a session is open above the session's
  time (or, until the habit holds any session, the still mark and "Ready when you are"), today's
  sessions behind a pill that states the day once, and the start/stop action, which names the
  habit ("Check in to Gym", "Check out of Gym"). Whether it scrolls and how large the mark is both read
  the screen's whole height, its bars included, as on Android. Below 560 points or at an accessibility text size the screen
  scrolls instead of holding one viewport. The mark is 26% of that height within 150–200 points,
  and 110 below 560 points, as Android's `SessionTimer` sizes it. `SessionIntervalRow`
  is a session as Check-In and History both draw it, a plain caption-size ledger row with tabular
  figures; an open one reads "… – ongoing" with three pulsing dots where its duration will be.
- **`History/`**: the History tab: a month stepper that stops at the current month, the calendar
  (shaded for a completed session whatever it held, faded only outside the record, on the device's
  week start, its cells sized from the viewport between 48 and 80 points), and the tapped day's
  sessions.
- **`Reports/`**: the Reports tab: the Month / All time choice over a month stepper (under all time
  its arrows hidden and its label the span, "Since" the record's first day), an empty state for a
  scope holding no counted day, and six cards (The Numbers, Days Split, Daily Hours, Hours by Month
  under all time, Start Times, Sessions per Day). `ReportCharts` draws the line, bar and ring
  charts from the shared `ChartGeometry`, as Android's are drawn. The last card exports the
  screen's window and opens the share sheet.
- **`Welcome/`**: first run, ordered by the shared `FirstRun.step`: the two-page welcome tour,
  then the naming step, then the notification ask over the app. The tour is Android's: a silent clip
  (`IntroVideo`, Android's own `welcome_intro.mp4` referenced by `project.yml`, on `AVPlayer` in the
  ambient audio category, so it stops no music) edge to edge under a night-paper scrim, then the
  typed page (`TypedLines`), three lines typed out, held and risen out in turn on the shared
  `TypingTimeline`, each under its glimpse (`WeekGlimpse`, `ReminderGlimpse`, `PresenceGlimpse`,
  the last drawing the gate's own `Brackets`), under a segmented `TourProgressBar` and Skip; it ends
  by itself, or tapped forward (the shared `TourTaps`: the reading-start third back, the rest forward, a
  held press pausing), and the naming step rises in. While the app is away, or a finger rests on it, the tour holds, the clip paused and
  the typed page's `TypedClock` stopped, and continues where it was. The clock runs while the page has landed and the scene is active, read in the view's body: a closure set at the first render would hold the scene phase from then, which on a device is still inactive. The status bar is hidden over the clip, and with Reduce
  Motion or VoiceOver the clip is left out and the lines stand still over Get started
  (`WelcomeTour`, `WelcomeTourTests`). The clip is Android's `welcome_intro.mp4`, silent. `SeenPrompts` keeps
  Android's `welcome_seen`, `notifications_asked` and `widget_page_seen` (`habits_swipe_hint_seen`
  is retired and never reused). The widget page is
  not the tour's: it shows once, as a sheet, when `FirstRun.widgetPageOwed` says so (the user has
  checked out of any habit, a day-boundary close aside, and no widget is placed), asked once a
  check-out's celebration has gone and as the app comes to the front. Its Add widget opens the steps
  for placing it, since iOS gives an app no way to add one; finding the widget placed ends the
  question.
- **`Settings/`**: the Settings tab, in Android's three groups: Sync and the language untitled,
  Habits, and About. The Habits link is locked while a session runs (a lock, the reason read to
  VoiceOver). About links to the privacy policy, a feedback email the user reads before sending
  (`Feedback`; with no mail app the address is copied), the App Store's write-a-review page (its
  Apple ID a placeholder until #153) and the licences (`LicensesView`: GRDB, the Kotlin standard library, kotlinx-datetime,
  kotlinx.serialization and the three typefaces, with GRDB's MIT notice from `Licences/` and the
  Apache 2.0 and OFL 1.1 texts the Android app bundles), above the app's name, developer and
  version. The Notifications row, in Habits, opens the app's notification settings in iOS Settings, asks for
  notifications instead when they have never been asked for, and reads Off while they are refused.
  The Language row opens the app's page in iOS Settings, where iOS keeps the per-app
  language; iOS lists one there only while the device has more than one preferred language, so the
  row shows only then.
- **`Sync/`**: paid sync, Android's `sync/` on iOS (`docs/sync-api.md` is the server contract).
  `SyncStore` keeps `sync.sqlite`, Android's `sync.db` table for table (the server's last copy of the
  record, the device id, the cursor and the setup progress), in the app's own container and off
  backup, and the sign-in token in the Keychain, this device only; a fresh `sync.sqlite`
  clears it, since the Keychain outlives a deletion. `LocalRecord` reads and writes the record through the shared `SyncRows`,
  `SyncRunner` runs one round at a time, `SyncSessions` asks the server's lease before a check-in
  and routes a check-out (`SessionStore.checkIn(asking:)`, `checkOut(closedBy:asking:)`, which
  `CheckInView` calls), `HTTPSyncAPI` sends the shared `SyncWire` bodies over `URLSession`, and
  `StorePurchases` sells `sync_lifetime` with StoreKit 2, tied to the account by
  `appAccountToken`. `SyncModel` runs the shared setup flow for `SyncView`; `AppSync` builds it all
  against the server the build names, every runner sharing one queue of rounds (`SyncRounds`);
  `SyncRefusals` says why sync refused a check-in or check-out, as a notification, as on Android. `PushPings` answers the server's ping, a background push
  with no content, with one round; it asks for a device token only after a round that synced, so a
  device without sync never registers, and a ping that launches the app in the background syncs
  through an `AppSync` of its own, replanning as `BackgroundRefresh` does.
- **`Habits/`**: `habitSwitcher`, the centred title of Check-In, History and Reports (the habit's name and a down
  chevron), whose sheet lists the active
  habits by name with the shown one checked (a tap shows it and stays on the tab), titled Habits
  with a pencil at each habit's end opening its editor over the tab and a last New habit row adding
  one, which is then shown (`HabitEditorFor`, the editor both open); the Habits screen, management only (a row opens its editor, New habit adds one,
  and an Archived row, while any habit is archived, opens `ArchivedHabitsView`, each with Restore,
  which returns once the last is restored); the editor with each habit's reminder
  (`ReminderFields`: on or off, iOS only, the time, any minute of the day, and the snooze length, 10 to
  45 minutes) and one bottom row pinned under the form, as Android's: for an existing habit
  Archive at the start, in ink, and Save at the end (Cancel stays in the toolbar). While the
  habit holds the open session, a tap on Archive archives nothing
  and shows the reason just above the row; and the first-run naming step,
  which sets the time too, in one centred row as Android's time button. A time another active habit
  holds is named under the picker and refused at Save; a new habit opens on the nearest free time
  to 10:00, and a habit restored onto a minute taken meanwhile moves to the nearest free time first,
  with a toast saying so. Rows state each habit's reminder time and nothing else.

Copy is English and Modern Standard Arabic, in one string catalog, `Common/Localizable.xcstrings`,
compiled into the app and the widget extension (the two permission reasons are in
`SleevesUp/InfoPlist.xcstrings`). Each key is the English line, with the Android app's
`values-ar` text wherever Android has the same English, Android's plural forms (all six in Arabic)
for every count, and Android's unit letters for durations. `AppLocale.current` is the language iOS
chose for the app in the device's region, with Latin digits, as Android's `nu-latn`; every screen,
widget and date format reads it, and `String(app:)` translates a line built in code. The reminder
copy is looked up by its English line, and `NudgeCatalogTests` checks both languages against
Android's. A new user-facing string needs its Arabic in the same commit (`LocalizationTests` fails on
a catalog key without one); build with `SWIFT_EMIT_LOC_STRINGS=YES` to list the keys the compiler
extracts. Reports' line and bar charts mirror under Arabic; the donut and the mark do not.

The app icon (default, dark and tinted), the launch screen (`LaunchBackground` behind
`LaunchMark`, named by `UILaunchScreen` in `SleevesUpInfo.plist`) and the template `Mark` are
written by `release-assets/src/release_assets/icons.py`, the mark's one source of geometry; regenerate
rather than edit them.

## Building and running the app

Needs a Mac with Xcode, an iOS simulator runtime (`xcodebuild -downloadPlatform iOS`) and
[XcodeGen](https://github.com/yonaskolb/XcodeGen) 2.48.0 (`brew install xcodegen`; CI pins that
release by hash). The Xcode project is generated from `project.yml` and is not checked in. GRDB is
pinned to a revision by `Package.resolved` here, copied into the generated project so Xcode resolves
nothing else (after a deliberate GRDB bump, copy the new file back). Every build names the sync
server, and fails without one (`docs/build-and-ci.md`): `Config/write-sync-config.sh` writes it into
the git-ignored `Config/Sync.xcconfig` once, so Xcode's Run and the commands below need nothing more.

```bash
cd ios
Config/write-sync-config.sh https://…   # writes Config/Sync.xcconfig, once
xcodegen generate                        # writes SleevesUp.xcodeproj
mkdir -p SleevesUp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm
cp Package.resolved SleevesUp.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/
open SleevesUp.xcodeproj   # then Run, or build and test from the command line:
xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' test
```

`SleevesUpTests` runs `SessionStore`, `HabitStore` and `HistoryStore` against an in-memory record:
the record's move into the app group's container, one open session, a check-out that closes once, the midnight close in the check-in's zone, the
selection locked to a running habit, archive refusals and where an archive moves the selection, a
restore held to the name rule, a day shading at check-out and per habit, the month stepper and
week start, Reports' window ending at yesterday until today is checked out of, per habit, and its
Month / All time steps, the exported file's name and bytes, the session reminders' instants,
sound and clearing, the Live Activity's start, rename, end and once-per-session-per-install rule, the widget's faces, the first-run prompts, the feedback draft and the bundled licence texts, the celebration's day figures and settle, and the habit reminders' ladder (first rings, re-rings every snooze length, the Hold, Snooze,
Skip today, the budget across five habits, the plan's cut, Notification Center cleanup and the
same-minute reconcile), against a fake notification center, the reminder ledger's migration and
reads, the background refresh's cut-aware request, the routing of every reminder answer, and each
habit's reminder settings. `NudgeCatalogTests` reads Android's `NudgeCatalog.kt` and
`strings.xml` from the repository and fails if the iOS copy drifts from them (the reminder's
action titles and the snooze lengths' plural included), and
`RecordSchemaParityTests` reads the schema Android's Room exports (`android/schemas/`) and fails if
the record's tables, columns, defaults or indexes drift from it, and `sync.sqlite`'s from Android's
`sync.db`. `SyncDevicesTests` runs two devices on one fake server (a close arriving, the record on
the server as the codec wrote it, a device that paid while another set up merging into its record, an open session arriving in its own zone, handover, the checking-in device's close
kept, habit edits, an edit made elsewhere surviving the next device to sync, a second round changing nothing, a joining device's unused seed habit becoming the account's and a join the server cannot answer adopting nothing, a batch that is not a record skipped, two habits archived apart leaving none active, an offline check-in's lease taken later, a revoked token turning sync off, a long history pushed in batches the server takes, a setup left unfinished signing out and one finished never leaving, each round's time or problem kept, paged pulls, sync off until setup
finishes), `PushPingsTests` a ping's round and the token handed over once, `JoinAccountTests` first run's sign-in from the naming page (the account's habits arriving with no merge preview, the purchase step for an account that has not paid, a failing download held and counted with no way back, a relaunch picking it up again, Back before it signing out, and stopping a call under way, an account with no record leaving the habit to name), `SyncScreenTests` the Sync screen opening live while the store has yet to give its price, what each failure says, the wait on a new code, Cancel before setup finishes, and the finished page's last sync and devices, `SyncStoreTests` what sync keeps and forgets (the device id outlives a sign-out, no secret does), and `SyncSessionsTests` the lease and the check-out routes (a revoked token letting another device's session close here, a close whose answer was lost not refused, a refusal's notification and the write that takes it away, a check-out closing the session it asked about). `SleevesUpUITests` drives the real UI, finishing the tour and naming the seed
habit when they are owed. Six tests run every time: the welcome tour playing through to the app, Settings showing the licences, the gate offering device unlock with **Not now** writing nothing,
creating a habit (its snooze length, and a time the seed habit holds refused), switching to it
from the switcher's sheet and archiving it from its editor, History stepping back a month and showing a
tapped day, and Reports switching between Month and All time and opening the share sheet over an
export. A full check-in and
check-out through simulated Face ID, closing the celebration, runs only when the host answers each Face ID prompt, so it is
opt-in:

```bash
xcrun simctl spawn booted notifyutil -s com.apple.BiometricKit.enrollmentChanged 1
xcrun simctl spawn booted notifyutil -p com.apple.BiometricKit.enrollmentChanged   # enrol Face ID
TEST_RUNNER_SIM_FACE_ID_HOST=1 xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' test \
  -only-testing:SleevesUpUITests/GateUITests/testCheckInAndOutThroughDeviceUnlock &
# while it runs, answer each prompt with a match:
while sleep 2; do xcrun simctl spawn booted notifyutil -p com.apple.BiometricKit_Sim.pearl.match; done
```

`StoreScreenshotTests` walks every screen over a seeded record and saves a PNG of each, for the App
Store listing and for checking a layout on a device class nobody has to hand (the iPad, in both
orientations). It skips itself unless its `TEST_RUNNER_STORE_SCREENSHOTS_*` variables are set;
`release-assets/app-store/README.md` has the run.

The UI tests run against the app's own record on the simulator, so they skip themselves if an
earlier run left a session open. If the simulator refuses to launch
the test host ("Application failed preflight checks"), boot a different simulator and use that.

**On the simulator** there is no front camera, so the gate asks for no camera permission and
offers device unlock at once. The
simulator reports device unlock as available whether or not Face ID is enrolled (checked with
`LAContext.canEvaluatePolicy` on Xcode 26.3), so the no-passcode instructions can't be reached
there. The face path and the no-passcode path both need a real device.

**On a device**, sign with your own team on the command line, so nothing about signing is
committed. With a free (personal) team the install stops launching after 7 days, and the first
launch needs the developer trusted under Settings, General, VPN & Device Management. Developer Mode
must be on. `xcodebuild` cannot register an app group for a team that has none, so once per team
open the project in Xcode, choose the team under Signing & Capabilities for both the SleevesUp and
SleevesUpWidgets targets, and let the App Groups capability register `group.com.nexusai.sleevesup`
(tick it if unticked); after that the command line signs with it. The widget extension is a second
App ID, which a free team's limit of ten new App IDs a week counts.

```bash
cd ios
xcodebuild -project SleevesUp.xcodeproj -scheme SleevesUp -destination 'id=<device id>' \
  -allowProvisioningUpdates DEVELOPMENT_TEAM=<team id> CODE_SIGN_STYLE=Automatic build
xcrun devicectl device install app --device <device> <derived data>/Build/Products/Debug-iphoneos/SleevesUp.app
```

`xcodebuild -showdestinations` lists the device id. The face path was checked this way on an
iPhone 15 (iOS 27.2.1, Xcode 26.3): the camera prompt, a face passing with nothing to press, the
10-second device-unlock offer with the camera covered, and **Not now** writing nothing. The
no-passcode instructions have not been seen, since showing them means removing the device's passcode.

GRDB comes in through Swift Package Manager, pinned to an exact version in `project.yml`. It is MIT
licensed and listed on the Licences screen; a new dependency, Swift or Kotlin, gets an entry in
`OpenSourceLibrary.all` and its notice in `Licences/` if its licence asks for one.

Each build first runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode` (a build phase in
`project.yml`), so the Swift code always links the current Kotlin. That phase needs Android
Studio's bundled JetBrains Runtime, the same JDK the Gradle commands use.

Swift sees the shared code through the `Shared` framework. A Kotlin `object` is reached through
`.shared` (`PresenceCheckRules.shared`), a top-level function through its file's `…Kt` class
(`ReportScopeKt.resolve`), and kotlinx-datetime types carry a prefix (`Kotlinx_datetimeLocalDate`).

The bundle ID is `com.nexusai.sleevesup`, the product's name rather than Android's `applicationId`
(`com.nexusai.checkin.app`, which predates the rebrand), and becomes permanent at the first upload
to Apple. The minimum iOS version is 17.0 (Live Activities need 16.1, interactive widgets 17) and
can change in any release.

## Building the shared code for iOS

Needs a Mac with Xcode. From the repo root:

```bash
export JBR="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :shared:linkDebugTestIosSimulatorArm64 -Dorg.gradle.java.installations.paths="$JBR"
./gradlew :shared:iosSimulatorArm64Test          -Dorg.gradle.java.installations.paths="$JBR"
```

The first command compiles the shared code and its tests for the simulator and links the test
binary. The second also runs it, which needs an iOS simulator runtime: install one with
`xcodebuild -downloadPlatform iOS`. The first Kotlin/Native build downloads its toolchain into
`~/.konan`.

The product decisions where iOS can't do what the Android app relies on are in
[`../docs/ios-decisions.md`](../docs/ios-decisions.md), and stated as rules in
[`../docs/ios-rules.md`](../docs/ios-rules.md).

CI's required job runs on Linux and builds neither these targets nor the iOS app. An advisory macOS
job runs the shared iOS tests and this app's unit tests when `shared/`, `ios/` or the Gradle setup
changes, but it is not a required check, so still run the shared iOS tests before merging a change
to `shared/`, and the app's build, unit tests and UI tests before merging a change to `ios/`.
