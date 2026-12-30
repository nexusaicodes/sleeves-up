# iOS: seven product decisions

Seven of CLAUDE.md's rules rest on Android behaviour that iOS doesn't have. Each one needed a decision
before the iOS app's code was written, because each one changes what the app promises. **The first
five were signed off by the owner on 2026-11-22, the sixth on 2026-11-25 and the seventh on 2026-12-02, each as proposed below.** [`ios-rules.md`](ios-rules.md)
states them as rules; this file keeps the reasoning and the sources.

Every iOS claim below cites Apple's documentation, quoted from the JSON form of
developer.apple.com's documentation pages. Where Apple's docs don't state something, this file says
so, and doesn't rely on it.

## 1. Who controls a habit's reminders

**Android rule.** A notification's opt-out is its channel and nowhere else. Each habit has its own
channel, and no screen in the app holds a notification switch. An in-app opt-out is rejected as a
one-way door: Android has no API to block or lower a channel, so a stored opt-out could never be
handed to the system.

**iOS.** Notification settings are kept per app, with switches per surface (Lock Screen,
Notification Center and so on). Apple's documentation for `UNNotificationSettings` describes no
per-category switch the user can set. It does document a way for the system's Settings screen to
link into the app's own notification settings ("A Boolean value indicating the system displays a
button for in-app notification settings").
([UNNotificationSettings](https://developer.apple.com/documentation/usernotifications/unnotificationsettings))

**Why the Android argument doesn't carry over.** It rests on a system control (the channel) that an
app setting would contradict. On iOS there is no per-habit system control to contradict. The
app-wide switch stays the master: when it is off, nothing posts whatever the app says.

**Decision.** On iOS only, each habit gets a reminder on/off in its editor,
beside its reminder time. The system Settings screen links to it through the in-app
notification-settings button. The app-wide system switch still governs everything. Android keeps
channels and no in-app switch. The divergence is written into `ios-rules.md` as a platform rule, not left
implicit.

**What it costs.** The two apps differ in where the switch lives. That's the platform's difference,
not a new behaviour.

## 2. Closing a forgotten session at midnight

**Android rule.** An inexact alarm wakes a receiver at the session's midnight, which writes the
close, stamped at that midnight (`ClosedBy.DAY_BOUNDARY`).

**iOS.** An app's code cannot be scheduled to run at a set time. Background refresh is a hint: "the
system doesn't guarantee launching the task at the specified date, but only that it won't begin
sooner."
([earliestBeginDate](https://developer.apple.com/documentation/backgroundtasks/bgtaskrequest/earliestbegindate))
A local notification can fire at midnight, but it runs no app code. Apple documents the extension
that can change a notification before it is shown only in terms of remote (push) notifications
([UNNotificationServiceExtension](https://developer.apple.com/documentation/usernotifications/unnotificationserviceextension)),
and this app sends none.

**Decision.** Close the session the next time any of the app's code runs: launch, return to the
foreground, or a background refresh. Stamp it with
`SessionSchedule.dayBoundaryOf`, which is already shared and tested on iOS. The stored record is
**identical** to Android's: same stop instant, same `DAY_BOUNDARY` ending. The zone rule is the same
too: use the zone the session was checked in under.

**What it costs.** Until code runs, the row is open. The widget, which only reads and links no
shared code, is handed the open session's boundary by the app (`OpenSessionBoundary`, in the app
group) and draws the session closed from then on; a Live Activity stops its clock at the same
instant. It also means the check-in screen
must close it before drawing, never draw an open session from yesterday first.

## 3. Reminders that decide when they fire

**Android rule.** One alarm wakes `NudgeDispatcher`, which asks the ladder rules (`NudgeDay`, through
`NudgeEligibility`) at that moment: has this habit had a session today, was the day skipped, was
the habit saved past its minute today, when
did it last ring or get snoozed, is another habit's session today holding it, and which wording is
today's. Each answer sets the next alarm, one gap on: the snooze length after a reset, doubling
with each ring left alone up to an hour (`NudgeConfig.gapMs`).

**iOS.** Local notifications are scheduled requests: "Once scheduled, a notification request remains
active until its trigger condition is met, or you explicitly cancel it."
([Scheduling a notification locally](https://developer.apple.com/documentation/usernotifications/scheduling-a-notification-locally-from-your-app))
Nothing runs when one fires (see decision 2).

**Decision.** Turn the decision from "at fire time" into "at schedule time, revised whenever code
runs":
- Each time app code runs, plan each active habit's ladder with the same rules
  (`NudgePlan.planLadders`, shared): its first ring at its minute on each day the budget reaches,
  then today's live ladders' re-rings, backed off as if each ring is left alone, and, with what is
  left, tomorrow's,
  each with its wording picked then, so tomorrow keeps a ladder even if no code runs overnight.
- A check-in, a Snooze, a Skip today and a tap each run code (decision 7), which replans: a
  check-in or a skip ends that habit's day in the plan, and a snooze or a tap moves its ladder and
  resets its back-off. A Clear runs no code, and needs none: the plan already assumes it.
- The plan reports where it cut (`RingPlan.truncatedAtMs`), and the next background refresh is asked
  for five minutes before that, or in six hours when that is sooner, so a plan is redone before it
  runs dry whenever iOS grants the refresh.
- Reminders for a day the user never opens the app on still fire. They are true whenever the user
  hasn't checked in, which is the only case they're meant for.

**Measured limit.** Apple's pages above state no limit on how many requests can be pending. On an
iPhone 15 running iOS 27.2.1 (2026-11-28), a throwaway app scheduled 200 calendar-triggered
requests, latest-firing first: 64 stayed pending, the 64 firing soonest, and the rest were dropped
without an error. So the plan never relies on the ceiling: the shared `NudgePlan` holds 12 slots for
a session's two-hourly reminders (`SessionSchedule.MAX_REMINDERS_PER_SESSION`) and fills the other
52, half with first rings (at most 14 days ahead) and the rest with re-rings shared round-robin
across the live ladders. Since an ignored ladder backs off (10, 20, 40, then 60 minutes), one
habit with a 10:00 reminder gets 14 days of first rings and both today's and tomorrow's whole
ladders, 44 requests in all (from 05:50 on, both ladders always fit; an earlier minute is cut);
five habits get five days each (25 first rings) and 27 re-rings, six or seven rings each today,
reaching three hours or more past each first ring (`NudgePlanTest`).

**A time zone change waits for the next code run.** Each ring is scheduled as a time interval, so
after a change pending rings keep the old zone's time until the app is opened, a background refresh
runs or a sync ping arrives, and any of them replans in the new zone. Accepted (2026-12-28).
Calendar triggers would follow the new zone by themselves, but nothing runs when a ring fires: the
app takes a ring as shown once its planned instant has passed, so a ring that moved with the zone
would be recorded as shown before it rang, or missed and rung again. Android re-arms on the change.

**What it costs.** An ignored ladder rings only as far as the plan reaches: until midnight or the
plan's end, whichever comes first, unless code runs and extends it. Background refresh is a hint,
so a user who never opens the app may see a long ladder stop early. This is accepted as the
platform's limit. The Hold and a check-in are applied to a plan too, which is exact here, since
every check-in and check-out passes through the app and replans.

## 4. Showing that a session is running

**Android rule.** A foreground service keeps a timer notification up for as long as the session is
open. The platform draws the clock.

**iOS.** A Live Activity fits, with a system-drawn timer, but: "A Live Activity can be active for up
to eight hours unless its app or a person ends it before this limit." After that the system can leave
it on the Lock Screen for up to four more hours, so it "remains on the Lock Screen for a maximum of 12
hours" in all.
([Displaying live data with Live Activities](https://developer.apple.com/documentation/activitykit/displaying-live-data-with-live-activities))

**Decision.** Start a Live Activity at check-in and end it at check-out. A session longer than eight
hours loses it, and the session itself is unaffected: the row stays open and the gauge in the app
keeps counting. The session reminder, every two hours with only the first one alerting, is
scheduled as local notifications at check-in and cancelled at check-out. That covers the gap
exactly as it covers a dismissed timer notification on Android.

**What it costs.** After eight hours nothing on the Lock Screen shows the session is open, except
the reminder notifications.

## 5. What the widget shows

**Android rule.** "Check in to …" cycles through the active habits' names using a `ViewFlipper`, and
the widget shows no figure.

**iOS.** Widgets are redrawn from a timeline under a budget: "WidgetKit uses a budget to distribute
widget reloads over the course of the day", typically "40 to 70 refreshes" a day for a widget the
user often views, with entries "at least about 5 minutes apart."
([Keeping a widget up to date](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date))
A name changing every few seconds can't be built from timeline entries.

**Decision.** With one active habit, "Check in to <name>". With several, a plain "Check In" that
opens the habit picker, which is what Android does with animations off. With a session open, "Check
out of <name>". Never a figure. The rule that matters, that the widget shows no score, carries over
unchanged; only the cycling is dropped.

**What it costs.** Users with several habits don't see their names on the widget.

## 6. A gate with no passcode to fall back on

**Android rule.** The presence gate is never a dead end. When the device has no usable unlock, the
fallback button becomes **Set up screen lock**, which opens `Settings.ACTION_SECURITY_SETTINGS`.

**iOS.** The device-unlock policy covers "biometry, Apple Watch, or the device passcode", and "In
iOS, policy evaluation fails with the error `LAError.Code.passcodeNotSet` if the device passcode
isn't enabled."
([LAPolicy.deviceOwnerAuthentication](https://developer.apple.com/documentation/localauthentication/lapolicy/deviceownerauthentication))
The only Settings link an app is given opens "your app's custom settings in the Settings app".
([openSettingsURLString](https://developer.apple.com/documentation/uikit/uiapplication/opensettingsurlstring))
So there is no link to passcode settings.

**Decision.** With no passcode, the fallback says where to set one: Settings, then Face ID &
Passcode (or Touch ID & Passcode, or Passcode, by the device's biometry). Returning to the app
re-checks, so a passcode set there makes device unlock available at once. **Not now** leaves with
nothing written, as on every gate screen. Opening the app's own Settings page instead was rejected:
it is the wrong page.

**What it costs.** One more step for the user than Android's direct link.

## 7. Alarm-style reminders: actions, dismissal and re-rings

**Android rule.** A habit reminder carries **Check In** (the same as a tap), **Snooze** and **Skip
today**. A ring left alone, or swiped away (Clear all included; the reminder sets no delete intent),
rings again after a gap that starts at the snooze length and doubles with each ring left alone, up
to an hour, until a check-in, Skip today or midnight; a Snooze, a tap or a check-out resets the gap.
Each re-ring replaces the last in place under the same notification id.

**iOS.**
- Actions launch the app in the background: "When the user selects an action, the system launches
  your app in the background and notifies the shared `UNUserNotificationCenter` object, which
  notifies its delegate", and "Always call the completion handler after you finish handling the
  action."
  ([Declaring your actionable notification types](https://developer.apple.com/documentation/usernotifications/declaring-your-actionable-notification-types))
  An action with the foreground option is different: "the system brings the app to the foreground,
  asking the user to unlock the device as needed."
  ([UNNotificationActionOptions.foreground](https://developer.apple.com/documentation/usernotifications/unnotificationactionoptions/foreground))
- A dismissal is reported only on request, and only an explicit one: "The system delivers this
  action only if your app configured the notification's category object with the
  `customDismissAction` option. To trigger this action, the user must explicitly dismiss the
  notification interface."
  ([UNNotificationDismissActionIdentifier](https://developer.apple.com/documentation/usernotifications/unnotificationdismissactionidentifier))
- Pending requests are unique by identifier: "If you use the same identifier when scheduling a new
  notification, the system removes the previously scheduled notification with that identifier and
  replaces it with the new one."
  ([UNNotificationRequest.identifier](https://developer.apple.com/documentation/usernotifications/unnotificationrequest/identifier))
  So a ladder planned ahead under one identifier would keep only its last ring.
- A delivered notification leaves Notification Center when code removes it: "Use this method to
  selectively remove notifications that you no longer want displayed in Notification Center."
  ([removeDeliveredNotifications(withIdentifiers:)](https://developer.apple.com/documentation/usernotifications/unusernotificationcenter/removedeliverednotifications(withidentifiers:)))
  Apple's docs don't say that delivering one request replaces a delivered one with another
  identifier, so the app doesn't rely on it. A thread groups them: "The identifier that groups
  related notifications."
  ([threadIdentifier](https://developer.apple.com/documentation/usernotifications/unnotificationcontent/threadidentifier))

**Decision.**
- The habit reminder's category carries Check In (foreground: it opens the gate, as a tap does),
  Snooze and Skip today (background; neither destructive nor authentication-required, since both
  write only the reminder's own events), and no `.customDismissAction`: a Clear is a ring left alone, as
  a swipe is on Android (changed 2026-12-12, when the ladder began to back off; until then an
  explicit Clear counted as a snooze). A tap or Check In counts as a snooze, so no re-ring lands
  over the gate.
- The delegate uses the async form and returns only after the response is recorded and the plan
  redone, since iOS may suspend a background launch once it returns. That launch runs everything a
  background refresh runs (decision 2), so it also closes a forgotten session.
- Every ring has its own request identifier (`nudge-<habit id>-<day>-<step>`) and carries
  those three. An answer missing one records nothing and opens nothing.
- A habit's rings stack in one thread (`habit-<habit id>`), and every replan removes every delivered
  ring except the newest of each habit still ringing today.
- No time-sensitive interruption level and no AlarmKit: the reminder stays an ordinary
  notification, as on Android.

**What it costs.** Nothing tells a dismissal from a ring not seen, so clearing a ring does not quiet
the next one sooner; it backs off as an unanswered ring does. Until code
runs, a habit's older rings stay in its thread in Notification Center, where Android keeps one
notification per habit.

## Decided

Decisions 1–5 on 2026-11-22, decision 6 on 2026-11-25, decision 7 on 2026-12-02 (its dismissal
revised 2026-12-12).

| # | Decision | Outcome |
|---|---|---|
| 1 | Reminder opt-out per habit | iOS-only in-app switch, linked from system Settings; app-wide switch stays master |
| 2 | Forgotten session at midnight | Close on next code run, stamped at its own midnight; same record as Android |
| 3 | Reminder timing | Plan each ladder ahead within 52 of the measured 64 pending, replan on every code run, refresh before the cut |
| 4 | Running-session display | Live Activity, up to its 8-hour limit; session reminders cover the rest |
| 5 | Widget | One name, or "Check In" with several habits; no cycling, no figures |
| 6 | Gate with no passcode (2026-11-25) | Instructions for setting one, re-checked on return; Not now always |
| 7 | Reminder actions and re-rings (2026-12-02) | Check In, Snooze, Skip today; a tap snoozes, a Clear is a ring left alone (2026-12-12); one id per ring, stacked per habit and cleaned by code |

The pending-notification limit in decision 3 was measured on 2026-11-28: 64 per app.
