import BackgroundTasks
import Foundation
import Shared

/// Runs app code while the app is not opened, so a user who stays away still has reminders planned
/// ahead and a forgotten session still closes at its own midnight (iOS rules 2 and 3). The system
/// decides when, if ever, it runs; each run asks for the next one, by the cut the last plan stored.
enum BackgroundRefresh {

    /// Listed under `BGTaskSchedulerPermittedIdentifiers` in `ios/SleevesUpInfo.plist`.
    static let identifier = "com.nexusai.sleevesup.refresh"

    /// The latest a refresh is asked for after now: often enough to keep first rings days ahead
    /// pending, rarely enough to cost nothing. A plan cut sooner asks for sooner.
    static let interval: TimeInterval = 6 * 60 * 60

    /// How long before the plan's cut a refresh is asked for, so the plan is redone before it runs dry.
    static let beforeCut: TimeInterval = 5 * 60

    /// The soonest a refresh is asked for, however close or past the cut.
    static let soonest: TimeInterval = 60

    /// Registers the handler. Must run before launch finishes.
    static func register() {
        // Delivered on the main queue, so the work runs on the main actor, where the stores live.
        BGTaskScheduler.shared.register(forTaskWithIdentifier: identifier, using: .main) { task in
            let succeeded = MainActor.assumeIsolated { () -> Bool in
                // The refresh stores the new plan's cut first, so the request below asks for it.
                let succeeded = (recorded("BackgroundRefresh.refresh") { try refresh() } ?? nil) != nil
                schedule()
                return succeeded
            }
            task.setTaskCompleted(success: succeeded)
        }
    }

    /// When the next refresh may begin: `interval` from now, or `beforeCut` ahead of the plan's cut
    /// when that is sooner, never sooner than `soonest` from now.
    static func earliestBegin(nowMs: Int64, cutMs: Int64?) -> Date {
        var atMs = nowMs + Int64(interval * 1000)
        if let cutMs { atMs = min(atMs, cutMs - Int64(beforeCut * 1000)) }
        return Clock.date(ms: max(atMs, nowMs + Int64(soonest * 1000)))
    }

    /// Asks for the next refresh at the stored plan's cut. Every caller asks for the same instant, so
    /// a submit, which replaces the pending request, never puts back a later one. A refusal
    /// (simulator, Background App Refresh off) costs only the request.
    @MainActor
    static func schedule() {
        let request = BGAppRefreshTaskRequest(identifier: identifier)
        request.earliestBeginDate = earliestBegin(
            nowMs: Clock.nowMs(Date()),
            cutMs: recorded("ReminderPlan.cutMs") { try ReminderPlan.sharedOnDisk().cutMs() } ?? nil
        )
        recorded("BackgroundRefresh.schedule") { try BGTaskScheduler.shared.submit(request) }
    }

    /// A reminder's answer, and the ring it is to.
    struct Answer {
        let kind: NudgeEventKind
        let habitId: String
        let ringDay: String
        let step: Int
    }

    /// Closes a forgotten session, re-syncs the open session's reminders and Live Activity, records
    /// `responding` if given, replans the
    /// habits' reminders and redraws the widget. The one sequence a background refresh and a
    /// reminder's background action both run. Every step runs even when one before it fails, and the
    /// first failure is rethrown, a second recorded. Returns the new plan's cut.
    @MainActor
    @discardableResult
    static func refresh(responding: Answer? = nil) throws -> Int64? {
        let stores = try RecordStores.sharedOnDisk()
        var firstError: Error?
        do {
            try SessionStore(stores: stores, reminders: SessionReminders(), activity: SessionActivity()).refresh()
        } catch {
            firstError = error
        }
        var cut: Int64?
        do {
            let reminders = HabitReminders(stores: stores, plan: try ReminderPlan.sharedOnDisk())
            if let answer = responding {
                cut = try reminders.respond(
                    answer.kind, habitId: answer.habitId, ringDay: answer.ringDay, step: answer.step
                )
            } else {
                cut = try reminders.replan()
            }
        } catch {
            if firstError == nil { firstError = error } else { Diagnostics.record("BackgroundRefresh.replan", error) }
        }
        // A forgotten session closed here changes the widget's face.
        WidgetRedraw.ask()
        if let firstError { throw firstError }
        return cut
    }
}
