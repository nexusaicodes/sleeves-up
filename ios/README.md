# iOS

The iOS app (`SleevesUp/`), a SwiftUI app on the shared Kotlin code in [`../shared`](../shared),
which builds for `iosArm64` (devices) and `iosSimulatorArm64` (Apple-silicon simulators) as well as
for the JVM the Android app uses. CLAUDE.md's Key Source Paths says what each shared package holds.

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
  Android app's tables and triggers, run from the one text in `:shared` (`GRDBMigrationSQL`;
  both databases: `docs/grdb-architecture.md`; every column: `docs/app-data.md`). It lives in the app group `group.com.nexusai.sleevesup`'s container
  (`RecordLocation`), where the widget extension can read it. `SessionStore` makes every write through the shared `SessionRules`, so a session
  is refused, closed and measured as on Android; `HabitStore` makes every habit write through the
  shared `HabitRules` and `HabitWrites`, a habit's reminder minute and snooze length included, no two
  active habits sharing a minute; and `RecordWriter` makes each one transaction, with its outbox
  entry while sync is on. Beside the record are Android's three key-value stores: `SettingsStore`
  (the habit shown, the habits whose reminders are off), `SeenPrompts` and `DeviceStore` (this
  install's id, the account, sync's bookkeeping, the token in the Keychain), the last two in files
  kept off backup (`InstallFile`). A failure the app carries on from goes to `FailureStore` in another
  (`Diagnostics`, in `Common/`), which the feedback email reads.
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
  (`nudge-<habit id>-<day>-<step>`, carrying those three) in one thread per habit (`habit-<habit id>`), and
  every replan takes out of Notification Center every ring but the newest of each habit still
  ringing today (iOS rule 7). Another habit's session open today holds the re-rings, not the first
  ring, and the ladder resumes one snooze length after the day's last check-out. An ignored ladder
  backs off as on Android (`NudgeConfig.gapMs`: the snooze length, doubling per ring left alone,
  up to an hour), and the plan spaces its re-rings so. `ReminderPlan`
  (`reminder-plan.sqlite`, off backup) holds the plan and its cut; every replan settles the rings whose
  instant has passed into the record's `nudges` and `nudge_events`, which hold what was shown, each
  Snooze, Skip today and tap, and sync like the rest of the record.
  `NudgeCatalog` is Android's English copy under the same frozen keys. The habit reminder's category carries Check In, Snooze and
  Skip today and no `.customDismissAction`, so a Clear is a ring left alone; `NotificationResponseRoute.route` turns an answer into what to do,
  and the `AppDelegate`'s async delegate method returns only after it is recorded and replanned, as
  a background launch needs. A tap or Check In shows its habit and opens the gate, as the shared
  `TapRouting.forHabit` decides, and counts as a snooze; Snooze moves the ladder one snooze length
  on and resets its back-off; Skip today ends its day. An answer that does not say which
  ring it was records nothing. `BackgroundRefresh` asks the system to run app
  code six hours on, or five minutes before the plan's cut when that is sooner (every caller of
  `schedule()` reads the cut from the plan, so none puts back a later request), closing a
  forgotten session and replanning (the identifier is in `SleevesUpInfo.plist`, merged into the
  generated Info.plist). An answer to a reminder runs the same steps (`refresh(responding:)`).
  iOS Settings' link to the app's notification settings opens the switcher's sheet.
- **`Common/`**: compiled into the app and the widget extension: `RecordLocation`, `Diagnostics` (`recorded(…)` in
  place of `try?` wherever a failure would otherwise leave no trace) and `WidgetFailures`,
  `SessionActivityAttributes`, `WidgetFace`, `OpenDoorIntent`, `Palette` (mudda's colours, Android's `Color.kt`
  values, following the system appearance; the `night*` colours over the camera preview are read
  from each role's dark half) and `Brand.xcassets` (the template `Mark` image).
- **`Theme/`**: the app's look, Android's on iOS's own behaviour: the system tab bar, navigation,
  sheets, lists and swipe-back stay, painted by `AppChrome` (paper bars, ink selection, Outfit
  titles). `AppFont` is Android's type split (Outfit for display, headline and title sizes,
  Manrope for body and label, IBM Plex Sans Arabic for both under Arabic and IBM Plex Sans Devanagari under Hindi), each style scaling with
  Dynamic Type; the faces are Android's own files in `android/src/main/res/font`, referenced by
  `project.yml` and registered in `UIAppFonts`. `BrandMark` draws the mark from the shared
  `BrandGridMotion`, still, settling or pulsing (the Check-In gauge), and honours Reduce Motion.
  `AppButtonStyle` is the primary (ink), secondary (brass), tertiary (outlined) and ghost set, 48 tall, with
  `fullScreen` the primary at 56 for the action pinned below a page; `PressedStyle` gives a control that
  draws its own shape the same pressed feedback; and
  `Toast` and `.toast(_:)` the snackbar (the page's inverse, sliding up above the tab bar, or above the action a screen marks `toastFloor()`), `MonthStepper` the month between its two
  arrows (hidden under Reports' all time), `ReadFailed` a tab's line for a failed read, `EmptyState` the inline empty state (History's day slot,
  an empty Reports scope), `fitsSheetToContent()` a sheet opening at its content's height (the
  switcher's; the editor opens at full height, so the keyboard never resizes it). `Habits/HabitExample` is the cycling habit example the naming
  step's icon and the editor's placeholder share. `Common/Spacing.swift` names the design system's spacing
  steps, role values and shared sizes (`Spacing`, `Size`), for the widgets too, and `screenPadding()` is a scrolling screen's content padding;
  `Corner`, `Opacity` and `Motion` hold its shapes, alphas and timings. A text-size change while the app runs re-paints the bars already on screen
  (`AppChrome.refreshLiveBars`), since UIKit's appearance proxies reach only new bars. A tap anywhere but a text field puts the keyboard away (`KeyboardDismiss`, one tap on each window), and Return never saves. The Check-In action is brass-fill to check in and ink to check out; nothing
  is ever red, and vermilion marks only errors (a name problem, a failed save or check-in). The
  app-wide tint is ink, which is cream on the dark theme, so a system control that draws white
  over its tint takes a colour of its own: the Reminders switch brass. Settings rows come from
  `SettingsLabel`/`ExternalRow` under `SectionHeader`s, corners come from `Corner` (surface, cell, chart bar), alphas from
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
  habit ("Check in to Gym", "Check out of Gym"). The action is pinned at the foot, and
  `CheckInColumn` fits the rest above it by the shared `CheckInFit`, as Android's `CheckInLayout`: the mark
  gives way first, then the open list, then that part scrolls. The mark is 26% of the screen's whole height, its
  bars included, within 150–200 points, and 110 below 560 points. `SessionIntervalRow`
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
  kotlinx.serialization and the typefaces, with GRDB's MIT notice from `Licences/` and the
  Apache 2.0 and OFL 1.1 texts the Android app bundles), above the app's name, developer and
  version. The Notifications row, in Habits, opens the app's notification settings in iOS Settings, asks for
  notifications instead when they have never been asked for, and reads Off while they are refused.
  The Language row opens the app's page in iOS Settings, where iOS keeps the per-app
  language; iOS lists one there only while the device has more than one preferred language, so the
  row shows only then.
- **`Sync/`**: paid sync, Android's `sync/` on iOS (`docs/sync-api.md` is the server contract).
  `LocalRecord` holds sync's reads and transactions on the record, by the shared `RecordMerge`, for
  the shared `SyncRunner`, whose rounds `SyncRounds` observes for the screens, and `SyncAccount`, whose
  calls Cancel interrupts through its `ask`; `SyncSessions` asks the shared `LeasedSessionSync` for the server's lease before a check-in
  and routes a check-out (`SessionStore.checkIn(asking:)`, `checkOut(closedBy:asking:)`, which
  `CheckInView` calls), `HTTPSyncTransport` carries the shared `SyncApi`'s requests, and
  `StorePurchases` sells `sync_lifetime` with StoreKit 2, tied to the account by
  `appAccountToken`. `SyncModel` runs the shared setup flow for `SyncView` and tells Settings whether sync is on; `AppSync` builds it all
  against the server the build names, one instance per process;
  `RefusalNotices` says why sync refused a check-in or check-out, as a notification, as on Android. `PushPings` answers the server's ping, a background push
  with no content, with one round; it asks for a device token only after a round that synced, so a
  device without sync never registers.
- **`Habits/`**: `habitSwitcher`, the centred title of Check-In, History and Reports (the habit's name and a down
  chevron), whose sheet lists the active
  habits by name in one outlined card with the shown one ticked (a tap shows it and stays on the tab),
  over a last New habit row adding one, which is then shown, each habit's three dots opening its editor
  (`HabitEditorFor`), and, while any habit is archived, Archived habits under the card opening
  `ArchivedHabitsSheet`, each with a restore button, which closes the sheet and says what came of it
  (`habitSheets` opens them all, over a tab or Settings, one after the other); with every habit archived the app stays open on the last
  one's record, Check-In offering New habit and Restore habit in place of its action; the editor with each habit's reminder
  (the editor's `ReminderFields`: on or off, iOS only, the time, any minute of the day, and the snooze length, 10 to
  45 minutes) and one bottom row pinned under the form, as Android's: for an existing habit
  Archive at the start, in ink, and Save at the end (Cancel stays in the toolbar). While the
  habit holds the open session, a tap on Archive archives nothing
  and shows the reason just above the row; and the first-run naming step,
  which sets the time too, from Android's brass time button (`ReminderTimeButton`), here opening the
  system's wheel in a sheet. A time another active habit
  holds is named under the time and refused at Save; a new habit opens on the nearest free time
  to 10:00, and a habit restored onto a minute taken meanwhile moves to the nearest free time first,
  with a toast saying so. Rows state each habit's reminder time and nothing else.

Copy is English, Modern Standard Arabic, Spanish and Hindi, in one string catalog, `Common/Localizable.xcstrings`,
compiled into the app and the widget extension (the two permission reasons are in
`SleevesUp/InfoPlist.xcstrings`). Each key is the English line, with the Android app's
`values-*` text wherever Android has the same English, Android's plural forms (all six in Arabic)
for every count, and Android's unit letters for durations. `AppLocale.current` is the language iOS
chose for the app in the device's region, with Latin digits, as Android's `nu-latn`; every screen,
widget and date format reads it, and `String(app:)` translates a line built in code. The reminder
copy is looked up by its English line, and `NudgeCatalogTests` checks every language against
Android's. A new user-facing string needs every language in the same commit (`LocalizationTests` fails on
a catalog key without one); build with `SWIFT_EMIT_LOC_STRINGS=YES` to list the keys the compiler
extracts. Reports' line and bar charts mirror under Arabic; the donut and the mark do not.

The app icon (default, dark and tinted), the launch screen (`LaunchBackground` behind
`LaunchMark`, named by `UILaunchScreen` in `SleevesUpInfo.plist`) and the template `Mark` are
written by `release-assets/src/release_assets/icons.py`, the mark's one source of geometry; regenerate
rather than edit them.

## Building and running the app

Needs a Mac with Xcode 26.3, the version CI builds with (another builds with a warning), and an iOS
simulator runtime (`xcodebuild -downloadPlatform iOS`). The Xcode project is generated from
`project.yml` and is not checked in: `generate.sh` writes it with a pinned
[XcodeGen](https://github.com/yonaskolb/XcodeGen), which it downloads once, and copies in
`Package.resolved`, which pins GRDB to a revision (after a deliberate GRDB bump, copy the new file
back). Every build names the sync
server, and fails without one (`docs/build-and-ci.md`): `Config/write-sync-config.sh` writes it into
the git-ignored `Config/Sync.xcconfig` once, so Xcode's Run and the commands below need nothing more.

```bash
ios/Config/write-sync-config.sh https://…   # writes Config/Sync.xcconfig, once
ios/generate.sh                              # writes SleevesUp.xcodeproj; then open it and Run
make build-ios                               # or build it for the simulator
make test-ios                                # every iOS test, as CI does; results in build/tests.xcresult
make release-ios TEAM=<team id>              # from main: the signed .ipa to upload with Transporter
```

`SleevesUpTests` runs `SessionStore`, `HabitStore` and `HistoryStore` against an in-memory record:
one open session, a check-out that closes once, the midnight close in the check-in's zone, the
selection locked to a running habit, archive refusals and where an archive moves the selection, an archived habit's record kept and counted to its archive, a
restore held to the name rule, a day shading at check-out and per habit, the month stepper and
week start, Reports' window ending at yesterday until today is checked out of, per habit, and its
Month / All time steps, the exported file's name and bytes, the session reminders' instants,
sound and clearing, the Live Activity's start, rename, end and once-per-session-per-install rule, the widget's faces, the first-run prompts, the feedback draft and the bundled licence texts, what is kept of a failure, the celebration's day figures and settle, and the habit reminders' ladder (first rings, re-rings every snooze length, the Hold, Snooze,
Skip today, the budget across five habits, the plan's cut, Notification Center cleanup and the
same-minute reconcile), against a fake notification center, the background refresh's cut-aware request and the routing of every reminder answer. `RecordDatabaseTests` reopens
a record: nothing is lost, one habit is seeded once and another install's sync position goes. `NudgeCatalogTests` reads Android's `NudgeCatalog.kt` and
`strings.xml` from the repository and fails if the iOS copy drifts from them (the reminder's
action titles and the snooze lengths' plural included), and
`RecordSchemaParityTests` reads the schema Android's Room exports (`android/schemas/`) and fails if
the record's tables, columns, defaults or indexes drift from it. The sync protocol's own cases are `:shared`'s tests, which run on a simulator too; here `LocalRecordTests`
holds each of sync's transactions to the real schema (what an upload left out, a join and its preview, an open
session in its own zone, a handover, a rejoin keeping a newer edit), `SyncEndToEndTests` runs two devices, each
the app's own stores, on one `FakeSyncServer`, `SyncRoundsTests` what Swift sees of a round, `PushPingsTests` a ping's round and the token handed over once, `JoinAccountTests` first run's sign-in from the naming page (the account's habits arriving with no merge preview, a failing download held and counted with no way back, a relaunch picking it up again, Back before it signing out, an account with no record leaving the habit to name), `SyncScreenTests` the Sync screen's setup, what each failure says, the purchase and its return after a refund, Cancel before setup finishes, and the finished page's status, devices and deletion, `DeviceStoreTests` what sync keeps and forgets (the device id outlives a sign-out, no secret does), and `SyncSessionsTests` a check-in and a check-out that ask sync first (a refusal's notification and the write that takes it away, a slow server's request cancelled at the end of the wait, a database failure letting the write go ahead).

If the simulator refuses to launch
the test host ("Application failed preflight checks"), use another:
`DESTINATION='platform=iOS Simulator,arch=arm64,name=iPhone 17' make test-ios`.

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
`OpenSourceLibrary.all` (`verifyIosLicenseCoverage` fails without one) and its notice in `Licences/` if its licence asks for one.

Each build first runs Gradle's `:shared:embedAndSignAppleFrameworkForXcode` (a build phase in
`project.yml`), so the Swift code always links the current Kotlin. That phase finds a
JDK 21 as every other command does (`scripts/gradle.sh`).

Swift sees the shared code through the `Shared` framework. A Kotlin `object` is reached through
`.shared` (`PresenceCheckRules.shared`), a top-level function through its file's `…Kt` class
(`ReportScopeKt.resolve`), and kotlinx-datetime types carry a prefix (`Kotlinx_datetimeLocalDate`).

How a `suspend` function behaves across that line:

- **An exception that leaves a Kotlin function not marked `@Throws` ends the app.** Every `suspend`
  function Swift can reach is `@Throws(Exception::class)`, and Swift calls it with `try await`. The
  Kotlin exception is under `KotlinException` in the `NSError`'s user info.
- **Cancelling a Swift task does not cancel the Kotlin call it waits on.** The call runs to its end, so
  a wait is bounded in Kotlin (`withTimeoutOrNull`), and a call the user can abandon is cancelled from
  the Kotlin side.
- **A Swift class can implement a Kotlin interface**, `suspend` functions as `async throws`. A
  `@MainActor` class conforms with `@preconcurrency`, which stops the app when Kotlin calls it off the
  main thread, so the Kotlin that calls one runs on `Dispatchers.Main`.
- **A Swift error thrown to Kotlin stays itself** when it comes back out through `@Throws`, as when a
  GRDB `DatabaseError` crosses a round. A Kotlin `Throwable` handed to Swift as a value is not unwrapped.

The bundle ID is `com.nexusai.sleevesup`, the product's name rather than Android's `applicationId`
(`com.nexusai.checkin.app`, which predates the rebrand), and becomes permanent at the first upload
to Apple. The minimum iOS version is 17.0 (Live Activities need 16.1, interactive widgets 17) and
can change in any release.

## Building the shared code for iOS

Needs a Mac with Xcode. From the repo root:

```bash
scripts/gradle.sh :shared:linkDebugTestIosSimulatorArm64
scripts/gradle.sh :shared:iosSimulatorArm64Test
```

The first command compiles the shared code and its tests for the simulator and links the test
binary. The second also runs it, which needs an iOS simulator runtime: install one with
`xcodebuild -downloadPlatform iOS`. The first Kotlin/Native build downloads its toolchain into
`~/.konan`.

The product decisions where iOS can't do what the Android app relies on are in
[`../docs/ios-decisions.md`](../docs/ios-decisions.md), and stated as rules in
[`../docs/ios-rules.md`](../docs/ios-rules.md).

CI's iOS job runs the shared iOS tests and this app's unit tests on a Mac when `ios/`, `shared/`, the
Gradle setup or what iOS takes from `android/` changes. No CI check is required to merge, so read its
result first, or run the shared iOS tests before merging a change
to `shared/`, and the app's build and unit tests before merging a change to `ios/`.
