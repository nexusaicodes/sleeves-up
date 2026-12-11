import Shared
import SwiftUI

/// The first-run naming step: the seed habit is created unnamed, and this asks for its name, and the
/// time its reminder comes around, before anything else is shown. A time another active habit holds
/// is refused, as in the editor; the snooze length stays the default, set later in the editor.
struct NameHabitView: View {

    let habits: HabitStore
    let habit: HabitRow
    let settings: ReminderSettings

    @State private var name = ""
    @State private var reminderMinute = Int(NudgeSchedule.shared.DEFAULT_MINUTE)
    @State private var showProblem = false
    @State private var refused: NameProblem?
    @State private var failure: String?

    /// Another active habit already holding the chosen time, reminders-off ones included.
    private var minuteProblem: String? {
        ReminderText.taken(minute: reminderMinute, active: habits.active, excluding: habit.uuid, settings: settings)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.l) {
            Spacer()
            Text("What are you showing up for?").font(AppFont.headlineSmall)
            HabitNameField(name: $name, showProblem: $showProblem, refused: $refused, titled: true) { typed in
                HabitRules.shared.nameProblem(name: typed, activeHabits: habits.active, forId: KotlinLong(value: habit.id))
            }
            .onSubmit(save)
            Text("Add more in the app when you want.").font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
            ReminderFields(
                on: .constant(true), minute: $reminderMinute, snoozeMinutes: .constant(0),
                showsToggle: false, showsSnooze: false, minuteProblem: minuteProblem
            )
            Text("A reminder comes around then on days you haven't checked in yet, and rings again until you check in or skip the day.")
                .font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
            if let failure { Text(failure).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion) }
            Spacer()
            Button(action: save) {
                Text("Continue").frame(maxWidth: .infinity)
            }
            .buttonStyle(.primary)
        }
        .padding(Spacing.xl)
        .readableWidth()
        .background(Palette.paper.ignoresSafeArea())
    }

    private func save() {
        showProblem = true
        let typed = HabitRules.shared.nameProblem(
            name: name, activeHabits: habits.active, forId: KotlinLong(value: habit.id)
        )
        guard refused == nil, typed == nil, minuteProblem == nil else { return }
        do {
            // The time is stored first: the rename ends the naming step, and the replan it causes
            // must already read the chosen time.
            settings.setMinute(reminderMinute, for: habit.uuid)
            switch try habits.rename(habit.id, to: name) {
            case .saved: failure = nil
            case .rejected(let problem): refused = problem
            case .missing: failure = HabitText.missing
            }
        } catch {
            failure = HabitText.saveFailed
        }
    }
}
