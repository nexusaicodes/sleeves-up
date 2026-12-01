import Shared
import SwiftUI

/// The name field both the editor and the naming step use, with the rule's problem shown only once
/// the name has been edited or a save attempted, so an empty field opens without an error. A
/// refusal from the write is shown until the name is edited.
struct HabitNameField: View {

    @Binding var name: String
    @Binding var showProblem: Bool
    @Binding var refused: NameProblem?
    /// The shared rule, asked of the name as typed.
    let problemFor: (String) -> NameProblem?

    var problem: NameProblem? { refused ?? problemFor(name) }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            TextField("Name", text: $name)
                .textInputAutocapitalization(.sentences)
                .onChange(of: name) {
                    showProblem = true
                    refused = nil
                }
            if showProblem, let problem {
                Text(HabitText.problem(problem)).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion)
            }
        }
    }
}

/// New Habit and Edit Habit, as a sheet: the name, and the habit's reminder. `onSave` performs the
/// name write and returns what it did; the reminder is applied once the name has saved. Save is
/// refused while `minuteProblem` says another habit holds the chosen time, asked again at the save.
struct HabitEditorView: View {

    let title: LocalizedStringKey
    let problemFor: (String) -> NameProblem?
    /// Under the time when another active habit already holds that minute; nil when it is free.
    let minuteProblem: (Int) -> String?
    let onSave: (String) -> HabitStore.Edit?
    let onSaved: (_ reminderOn: Bool, _ reminderMinute: Int, _ snoozeMinutes: Int) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var showProblem = false
    @State private var refused: NameProblem?
    @State private var failure: String?
    @State private var reminderOn: Bool
    @State private var reminderMinute: Int
    @State private var snoozeMinutes: Int

    init(
        title: LocalizedStringKey,
        initialName: String = "",
        reminderOn: Bool = true,
        reminderMinute: Int,
        snoozeMinutes: Int = Int(NudgeConfig.shared.DEFAULT_SNOOZE_MINUTES),
        problemFor: @escaping (String) -> NameProblem?,
        minuteProblem: @escaping (Int) -> String?,
        onSave: @escaping (String) -> HabitStore.Edit?,
        onSaved: @escaping (_ reminderOn: Bool, _ reminderMinute: Int, _ snoozeMinutes: Int) -> Void
    ) {
        self.title = title
        self.problemFor = problemFor
        self.minuteProblem = minuteProblem
        self.onSave = onSave
        self.onSaved = onSaved
        _name = State(initialValue: initialName)
        _reminderOn = State(initialValue: reminderOn)
        _reminderMinute = State(initialValue: reminderMinute)
        _snoozeMinutes = State(initialValue: snoozeMinutes)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    HabitNameField(name: $name, showProblem: $showProblem, refused: $refused, problemFor: problemFor)
                        .onSubmit(save)
                    if let failure { Text(failure).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion) }
                }
                .rowOnPaper()
                Section {
                    ReminderFields(
                        on: $reminderOn, minute: $reminderMinute, snoozeMinutes: $snoozeMinutes,
                        minuteProblem: minuteProblem(reminderMinute)
                    )
                } footer: {
                    Text(ReminderText.ringsAgainNote(snoozeMinutes: snoozeMinutes))
                        .font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                }
                .rowOnPaper()
            }
            .font(AppFont.bodyLarge)
            .screenBackground()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save).disabled(minuteProblem(reminderMinute) != nil)
                }
            }
        }
    }

    private func save() {
        showProblem = true
        guard refused == nil, problemFor(name) == nil, minuteProblem(reminderMinute) == nil else { return }
        switch onSave(name) {
        case .saved:
            onSaved(reminderOn, reminderMinute, snoozeMinutes)
            dismiss()
        case .rejected(let problem): refused = problem
        case .missing: failure = HabitText.missing
        case nil: failure = HabitText.saveFailed
        }
    }
}

/// The naming step's field: the name at headline size on the page with an ink rule under it, as
/// Android's `TitleNameField`, rather than a boxed form field.
private struct TitleNameFieldStyle: TextFieldStyle {
    func _body(configuration: TextField<Self._Label>) -> some View {
        configuration
            .font(AppFont.headlineSmall)
            .foregroundStyle(Palette.ink)
            .padding(.vertical, 8)
            .overlay(alignment: .bottom) { Rectangle().fill(Palette.ink).frame(height: 2) }
    }
}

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
        VStack(alignment: .leading, spacing: 16) {
            Spacer()
            Text("What are you showing up for?").font(AppFont.heading)
            HabitNameField(name: $name, showProblem: $showProblem, refused: $refused) { typed in
                HabitRules.shared.nameProblem(name: typed, activeHabits: habits.active, forId: KotlinLong(value: habit.id))
            }
            .textFieldStyle(TitleNameFieldStyle())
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
        .padding(24)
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
