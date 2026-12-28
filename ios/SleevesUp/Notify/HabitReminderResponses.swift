import Shared

/// Records a habit reminder's answer, from a background launch as well as a running app. It does
/// everything a background refresh does, since any app code that runs closes a forgotten session
/// (iOS rule 2): the session refresh, the answer and the replan, the widget's redraw, then the next
/// refresh asked for at the new plan's cut, which a snooze moves. It never throws: an answer that
/// cannot be written (before the first unlock after a restart) leaves the planned ladder ringing.
@MainActor
enum HabitReminderResponses {
    static func record(_ kind: NudgeEventKind, habitId: String, ringDay: String, step: Int) {
        recorded("HabitReminderResponses.record") {
            try BackgroundRefresh.refresh(
                responding: .init(kind: kind, habitId: habitId, ringDay: ringDay, step: step)
            )
        }
        BackgroundRefresh.schedule()
    }
}
