import Shared
import SwiftUI

/// The name field both the editor and the naming step use, with the rule's problem shown only once
/// the name has been edited or a save attempted, so an empty field opens without an error. A
/// refusal from the write is shown until the name is edited. `titled` draws it as the naming step's
/// field, Android's `TitleNameField`: the name centred at headline size on the page over a rule, a
/// hairline in `outline` at rest, an emphasis-width ink line while focused, vermilion in error.
struct HabitNameField: View {

    @Binding var name: String
    @Binding var showProblem: Bool
    @Binding var refused: NameProblem?
    var titled = false
    /// The shared rule, asked of the name as typed.
    let problemFor: (String) -> NameProblem?

    @FocusState private var focused: Bool

    var problem: NameProblem? { refused ?? problemFor(name) }

    private var shownProblem: NameProblem? { showProblem ? problem : nil }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            field
                .textInputAutocapitalization(.sentences)
                .focused($focused)
                .onChange(of: name) {
                    showProblem = true
                    refused = nil
                }
            if let shownProblem {
                Text(HabitText.problem(shownProblem))
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.vermilion)
                    .padding(.horizontal, titled ? Spacing.l : 0)
            }
        }
    }

    @ViewBuilder
    private var field: some View {
        if titled {
            TextField("Habit name", text: $name, prompt: Text("Habit name").foregroundStyle(Palette.inkMuted))
                .font(AppFont.headlineSmall)
                .foregroundStyle(Palette.ink)
                .multilineTextAlignment(.center)
                .padding(Spacing.l)
                .overlay(alignment: .bottom) {
                    Rectangle().fill(ruleColor).frame(height: focused || shownProblem != nil ? 2 : 1)
                }
        } else {
            // Inside a habit's editor, so the habit goes without saying.
            TextField("Name", text: $name, prompt: Text("Name").foregroundStyle(Palette.inkMuted))
        }
    }

    private var ruleColor: Color {
        if shownProblem != nil { return Palette.vermilion }
        return focused ? Palette.ink : Palette.outline
    }
}

/// New Habit and Edit Habit, as a sheet: the name, and the habit's reminder, over one bottom row
/// pinned under the form, as Android's: Archive at the start for an existing habit, Save at the
/// end. Cancel stays in the toolbar and discards the edits. `onSave` performs the name write and
/// returns what it did; the reminder is applied once the name has saved. Save is refused while
/// `minuteProblem` says another habit holds the chosen time, asked again at the save.
struct HabitEditorView: View {

    /// The editor's Archive button. `refusal` is the shared rule: non-nil while the habit holds
    /// the open session or is the last active one, when a tap archives nothing and shows it instead.
    struct Archive {
        let refusal: () -> String?
        let perform: () -> Void
    }

    let title: LocalizedStringKey
    let problemFor: (String) -> NameProblem?
    /// Under the time when another active habit already holds that minute; nil when it is free.
    let minuteProblem: (Int) -> String?
    let onSave: (String) -> HabitStore.Edit?
    let onSaved: (_ reminderOn: Bool, _ reminderMinute: Int, _ snoozeMinutes: Int) -> Void
    /// Nil for a new habit.
    let archive: Archive?

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var showProblem = false
    @State private var refused: NameProblem?
    @State private var failure: String?
    @State private var reminderOn: Bool
    @State private var reminderMinute: Int
    @State private var snoozeMinutes: Int
    /// Set by a refused Archive tap; the reason itself is asked again on every draw.
    @State private var archiveTapped = false

    init(
        title: LocalizedStringKey,
        initialName: String = "",
        reminderOn: Bool = true,
        reminderMinute: Int,
        snoozeMinutes: Int = Int(NudgeConfig.shared.DEFAULT_SNOOZE_MINUTES),
        problemFor: @escaping (String) -> NameProblem?,
        minuteProblem: @escaping (Int) -> String?,
        onSave: @escaping (String) -> HabitStore.Edit?,
        onSaved: @escaping (_ reminderOn: Bool, _ reminderMinute: Int, _ snoozeMinutes: Int) -> Void,
        archive: Archive? = nil
    ) {
        self.title = title
        self.problemFor = problemFor
        self.minuteProblem = minuteProblem
        self.onSave = onSave
        self.onSaved = onSaved
        self.archive = archive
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
                        minuteProblem: minuteProblem(reminderMinute), problemInline: false
                    )
                } footer: {
                    // A taken time sits below the group on paper, where vermilion keeps 4.5:1.
                    VStack(alignment: .leading, spacing: Spacing.s) {
                        if let taken = minuteProblem(reminderMinute) {
                            Text(verbatim: taken).foregroundStyle(Palette.vermilion)
                        }
                        Text(ReminderText.ringsAgainNote(snoozeMinutes: snoozeMinutes)).foregroundStyle(Palette.inkMuted)
                    }
                    .font(AppFont.bodySmall)
                }
                .rowOnPaper()
            }
            .font(AppFont.bodyLarge)
            .screenBackground()
            .safeAreaInset(edge: .bottom) { actionRow }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            }
        }
    }

    /// The sheet's bottom row on its paper, inside the screen gutter: Archive at the leading
    /// edge in the tertiary (outlined) style with the archive box, ink like any action since nothing
    /// is destroyed, and Save at the trailing edge in the primary style with a check, both at the
    /// in-place 48. A refused archive's reason sits as a caption directly above the row once Archive
    /// has been tapped.
    private var actionRow: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            if archiveTapped, let refusal = archive?.refusal() {
                Text(verbatim: refusal).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
            }
            HStack(spacing: Spacing.s) {
                if let archive {
                    Button { archiveTap(archive) } label: { Label("Archive", systemImage: "archivebox") }
                        .buttonStyle(.tertiary)
                }
                Spacer(minLength: 0)
                Button(action: save) { Label("Save", systemImage: "checkmark") }
                    .buttonStyle(AppButtonStyle(kind: .primary, height: Size.minTouchTarget))
                    .disabled(minuteProblem(reminderMinute) != nil)
            }
        }
        .padding(.horizontal, Spacing.gutter)
        .padding(.vertical, Spacing.s)
        .background(Palette.paper.ignoresSafeArea(edges: .bottom))
    }

    /// Archives and closes the sheet, with no confirmation: the record is kept and Restore brings the
    /// habit back. While the shared rule refuses, the tap archives nothing and shows the reason.
    private func archiveTap(_ archive: Archive) {
        if let refusal = archive.refusal() {
            archiveTapped = true
            AccessibilityNotification.Announcement(refusal).post()
            return
        }
        archive.perform()
        dismiss()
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
