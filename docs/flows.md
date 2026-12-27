# Flows

Where a check-in, a check-out and a reminder go, one hop at a time, each with the type that holds it. Open the type for its rules; this page holds only the order. A change that adds, removes or reorders a hop changes this page with it.

## Check-in from the Check In tab

1. **The button.** Android: `CheckInScreen` calls `CheckInViewModel.requestCheckIn`, which sets the pending action. iOS: `CheckInView` sets its gate action.
2. **The gate.** Android: `AppNavScaffold` draws `PresenceGate` over the tabs, which asks for the camera and notifications and shows `PresenceCheckScreen`. iOS: `CheckInView` presents `PresenceGateView`. Both pass by the shared `PresenceCheckRules`, or by device unlock (`DeviceUnlock`).
3. **The pass.** Android: `CheckInViewModel.onAuthSuccess` hands the habit the button named to `SessionActions.checkIn`, which runs on the application scope. iOS: `CheckInView` closes the gate and starts the write in a task.
4. **Sync asked first.** Unless a session is already open here, `SessionSync` says whether the check-in may be made, and under which session id: `SyncSessions` takes the account's lease while sync is on, and answers at once while it is off. A refusal writes nothing and is said by `SyncRefusals`. The same names on iOS.
5. **The write.** Android: `CheckInRepository.checkIn` asks the shared `SessionRules` about the open session and inserts the row through `RecordWriter`: one transaction, with an outbox entry while sync is on. iOS: `SessionStore.checkIn`, through its own `RecordWriter`.
6. **Sync told.** `SessionSync.afterCheckIn` asks `SyncRunner` for a round. The same on iOS.
7. **The timer.** Android: `SessionActions` starts `CheckInService` through `ServiceController`; the service posts the timer notification, then reads the row for the habit's name. iOS: `SessionStore`, re-reading the record, starts the Live Activity (`SessionActivity`). iOS does this and step 8 before step 6.
8. **The session's alarms.** Android: `SessionLifecycle.arm` sets the session reminder and the day-boundary close through `SessionAlarms`. iOS: `SessionReminders` schedules every session reminder at once; the day boundary closes when app code next runs (iOS rule 2).
9. **Habit reminders.** Android: `PostedNudges` takes the habit's reminder out of the tray, then `NudgeRearm`, which is `GuardedNudges`, re-arms the alarm. iOS: `SleevesUpApp` sees the session change and `HabitReminders` replans.
10. **The screens.** Android: Room re-emits, which redraws `CheckInViewModel`'s state, and the widget through `WidgetUpdater`. iOS: the stores are observed, and `WidgetRedraw` asks for the widget.

A check-out from the same button takes the same gate, then `SessionActions.checkOut` and the flow below from its step 5; iOS joins at the same step.

## Check-out from the notification

1. **The action.** Android: the timer's Check Out, built by `CheckInService`, or the session reminder's, built by `SessionLifecycle`. Its intent carries a `LaunchExtras` extra to the unexported alias in front of `MainActivity`. iOS: the Live Activity's button is a link signed by `LinkKey`, which `SleevesUpApp` verifies; the session reminder's action reaches `AppDelegate`, read by `NotificationResponseRoute`.
2. **The request.** Android: `MainActivity` consumes the extra and raises `PresenceCheckSignal` with the reason, which names how the session will be recorded as closed (`ClosedBy`). iOS: `NotificationTaps` holds the request, and `CheckInView` takes it, dropping it when nothing is open. A request nobody answers is dropped by the shared `GateExpiry` when the app next comes to the front.
3. **The gate.** Android: `AppRoot` draws `PresenceGate` in place of the whole app; only a first-run step still owed comes before it. iOS: `CheckInView` presents `PresenceGateView`.
4. **The pass.** Android: `MainActivity` calls `SessionActions.checkOut` with the reason's `ClosedBy`, then clears the signal. iOS: `CheckInView` calls `SessionStore.checkOut` with it.
5. **Sync asked first.** `SessionSync.beforeCheckOut` answers for the open row. A session begun on this device closes now; one begun on another closes once the server holds the close, at the instant it was sent, or is refused, said by `SyncRefusals`. The same on iOS.
6. **The write.** Android: `SessionLifecycle` closes the row through `CheckInRepository` and cancels both alarms in one locked step. Nothing further happens when another closer won. iOS: `SessionStore` closes the row, and the same re-read clears its reminders and ends the Live Activity.
7. **Sync told.** `SessionSync.afterCheckOut` asks for a round. The same on iOS.
8. **The timer goes.** Android: `ServiceController.stop` has `CheckInService` read the row through `ServiceReconciler` and take itself down with its notification and the session reminder. iOS: done in step 6.
9. **Habit reminders.** The open session was holding other habits' re-rings. Android: `NudgeRearm` re-arms the alarm. iOS: `HabitReminders` replans.
10. **The celebration.** Android: `CheckOutCelebrator`, the `CheckOutListener`, reads the day's figures and raises `CheckOutSignal`; `AppRoot` draws `CheckOutCelebration` over whatever is showing. iOS: `CheckInView` shows `CheckOutCelebrationView` once the gate has gone. The tabs and the widget follow the record as after a check-in.

The day-boundary close shares none of this: `SessionAlarmReceiver` hands it to `SessionLifecycle.onDayBoundaryFired`, with no gate, no sync asked first and no celebration.

## A habit reminder

Android decides each ring when it is due. iOS plans every ring ahead, since a due notification runs no code there.

1. **The next instant.** Android: `NudgeDispatcher` reads the active habits and today's record, the shared `NudgeEligibility` picks the next ring's instant, and `NudgeAlarms` sets the one alarm. `HabitFollower` re-arms at the process start and on every change to the habits; every check-in and check-out re-arms too. iOS: `HabitReminders.replan` has the shared `NudgePlan` lay out each habit's rings and schedules them all, whenever app code runs; `BackgroundRefresh` asks to run again before the plan runs dry.
2. **It is due.** Android: `NudgeAlarmReceiver` calls `GuardedNudges.runPass`; `NudgeWorker` runs the same pass hourly, for an alarm that was lost. iOS: the system shows the scheduled notification.
3. **Catching up.** Android: `NudgeCatchUp` lets sync bring in another device's check-in, for a few seconds at most. iOS: the server's ping has done this ahead of time (`PushPings`), and a round that brought anything replans.
4. **The ring.** Android: `NudgeDispatcher.runOnce` asks `NudgeEligibility` which habits ring now, `NudgeVoice` words each from `NudgeCatalog`, `Notifier` posts it, `NudgeLog` records it, posted or refused, and the next alarm is armed. iOS: the wording was chosen with the plan, and the next replan records the rings whose instant has passed.
5. **The answer.** Snooze and Skip today run without opening the app. Android: `NudgeResponseReceiver` calls `GuardedNudges.respond`, and `NudgeDispatcher` records the answer, clears the reminder and re-arms. iOS: `AppDelegate` passes it to `HabitReminderResponses`, which records it and replans. A swipe reaches nothing on either app: it is a ring left alone.
6. **The tap, or Check In.** Android: `MainActivity` hands the habit to `TapResolver`, which reads the rows, has `NudgeResponses` clear the reminder and record the tap as a snooze, then asks the shared `TapRouting`. iOS: `AppDelegate` gives `NotificationTaps` the habit and records the tap, and `CheckInView` asks `TapRouting`.
7. **The gate.** For a check-in the habit is selected first. Android: `TapResolver` raises `PresenceCheckSignal` with the habit, `AppRoot` draws `PresenceGate`, and the pass calls `SessionActions.checkIn` from `MainActivity`. iOS: `CheckInView` presents `PresenceGateView`. From here it is the check-in above, from step 4.

The widget's button and the Quick Settings tile enter at step 6 through `TapResolver.widgetTapped`, with no reminder to clear, and may open the habit picker (`HabitPickerScreen`) ahead of the gate; on iOS the widget and the Control Center control reach the same `NotificationTaps`.
