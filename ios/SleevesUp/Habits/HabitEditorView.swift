import Shared
import SwiftUI

/// The name field both the editor and the naming step use. Its problem is
/// `HabitRules.shownNameProblem`'s: a blank name only from an attempt to save until the next edit, so
/// a field opened or emptied shows no error, and a name too long or taken as it is typed. A refusal
/// from the write is shown until the name is edited. `titled` draws it as the naming step's
/// field, Android's `TitleNameField`: the name centred at headline size on the page over a rule, a
/// hairline in `outline` at rest, an emphasis-width ink line while focused, vermilion in error.
/// Its placeholder is "Name your habit" in `inkMuted`, and it is as wide as the name limit's worth of
/// lowercase letters at that size plus its padding, so its size says a short name is expected; a
/// wider name scrolls inside it. Otherwise it is the editor's row, its character count trailing, its
/// placeholder the habit example on show.
struct HabitNameField: View {

    @Binding var name: String
    /// Set by the caller's save; cleared by an edit.
    @Binding var saveAttempted: Bool
    @Binding var refused: NameProblem?
    var placeholder = ""
    var titled = false
    /// The shared rule, asked of the name as typed.
    let problemFor: (String) -> NameProblem?

    @FocusState private var focused: Bool
    /// The last problem shown, kept so the line still reads it while it fades out.
    @State private var heldProblem: NameProblem?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// Read so the titled field's width follows a text size change.
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var problem: NameProblem? { refused ?? problemFor(name) }

    private var shownProblem: NameProblem? {
        HabitRules.shared.shownNameProblem(problem: problem, saveAttempted: saveAttempted)
    }

    var body: some View {
        if titled {
            content.frame(maxWidth: titledWidth).frame(maxWidth: .infinity)
        } else {
            content
        }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: Spacing.xs) {
            field
                .textInputAutocapitalization(.sentences)
                // Return only puts the keyboard away: the screen's own button saves.
                .submitLabel(.done)
                // A fixed name for VoiceOver: the placeholder cycles through the habit examples.
                .accessibilityLabel(titled ? Text("Habit name") : Text("Name"))
                .focused($focused)
                .onChange(of: name) {
                    saveAttempted = false
                    refused = nil
                }
            if titled {
                // Laid out with or without a problem, so the line's space is held and nothing
                // beneath the field moves as a problem comes and goes.
                // Centred under the centred title, as on Android.
                Text(heldProblem.map(HabitText.problem) ?? " ")
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.vermilion)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, Spacing.l)
                    .frame(maxWidth: .infinity)
                    .opacity(shownProblem == nil ? 0 : 1)
                    .animation(problemFade, value: shownProblem)
                    .accessibilityHidden(shownProblem == nil)
            } else {
                VStack(alignment: .leading, spacing: 0) {
                    if let shownProblem {
                        Text(HabitText.problem(shownProblem))
                            .font(AppFont.bodySmall)
                            .foregroundStyle(Palette.vermilion)
                            .transition(.opacity)
                    }
                }
                .animation(problemFade, value: shownProblem)
            }
        }
        .onChange(of: shownProblem, initial: true) { _, now in
            if let now { heldProblem = now }
        }
    }

    /// How a problem and the colours it brings come and go: over `quick`, at once under Reduce Motion.
    private var problemFade: Animation? { reduceMotion ? nil : .quick }

    @ViewBuilder
    private var field: some View {
        if titled {
            TextField("Habit name", text: $name, prompt: Text("Name your habit").foregroundStyle(Palette.inkMuted))
                .font(AppFont.headlineSmall)
                .foregroundStyle(Palette.ink)
                .multilineTextAlignment(.center)
                .padding(Spacing.l)
                .overlay(alignment: .bottom) {
                    Rectangle().fill(ruleColor).frame(height: focused || shownProblem != nil ? 2 : 1)
                        .animation(problemFade, value: shownProblem)
                }
        } else {
            HStack(spacing: Spacing.s) {
                TextField("Name", text: $name, prompt: Text(verbatim: placeholder).foregroundStyle(Palette.inkMuted))
                // The shared rule's count, code points of the normalised name, so the count and a too-long
                // refusal agree.
                Text(verbatim: "\(HabitRules.shared.normalise(name: name).unicodeScalars.count)/\(HabitRules.shared.MAX_NAME_LENGTH)")
                    .font(AppFont.bodySmall)
                    .monospacedDigit()
                    .foregroundStyle(shownProblem == nil ? Palette.inkMuted : Palette.vermilion)
                    .animation(problemFade, value: shownProblem)
                    .accessibilityHidden(true)
            }
        }
    }

    /// The name limit's worth of lowercase letters in the titled field's face, plus its padding.
    private var titledWidth: CGFloat {
        _ = dynamicTypeSize
        let font = AppFont.uiFont(display: true, size: 24, weight: .regular, textStyle: .title1)
        let sample = String(repeating: "n", count: Int(HabitRules.shared.MAX_NAME_LENGTH)) as NSString
        return ceil(sample.size(withAttributes: [.font: font]).width) + Spacing.l * 2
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
    /// the open session, when a tap archives nothing and shows it instead.
    struct Archive {
        let refusal: () -> String?
        let perform: () -> Void
    }

    let title: LocalizedStringKey
    let problemFor: (String) -> NameProblem?
    /// Under the time when another active habit already holds that minute; nil when it is free.
    let minuteProblem: (Int) -> String?
    /// Writes the habit with the name, minute and snooze length given; nil when the write failed.
    let onSave: (_ name: String, _ reminderMinute: Int, _ snoozeMinutes: Int) -> HabitStore.Edit?
    /// Hears the habit saved and whether its reminders are on.
    let onSaved: (HabitRow, _ reminderOn: Bool) -> Void
    /// Nil for a new habit.
    let archive: Archive?

    @Environment(\.dismiss) private var dismiss
    @State private var name: String
    @State private var saveAttempted = false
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
        onSave: @escaping (_ name: String, _ reminderMinute: Int, _ snoozeMinutes: Int) -> HabitStore.Edit?,
        onSaved: @escaping (HabitRow, _ reminderOn: Bool) -> Void,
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
                    CyclingHabitExample { example in
                        HabitNameField(
                            name: $name, saveAttempted: $saveAttempted, refused: $refused,
                            placeholder: example.name, problemFor: problemFor
                        )
                    }
                    if let failure { Text(failure).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion) }
                } header: {
                    // A group's label: Body in ink-muted above the tiles, as Android's `RowGroup`.
                    Text("Name").font(AppFont.bodyMedium).foregroundStyle(Palette.inkMuted).textCase(nil)
                }
                .rowOnPaper()
                Section {
                    ReminderFields(
                        on: $reminderOn, minute: $reminderMinute, snoozeMinutes: $snoozeMinutes,
                        minuteProblem: minuteProblem(reminderMinute)
                    )
                } footer: {
                    // A taken time sits below the group on paper, where vermilion keeps 4.5:1.
                    if let taken = minuteProblem(reminderMinute) {
                        Text(verbatim: taken).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion)
                    }
                }
                .rowOnPaper()
            }
            .font(AppFont.bodyMedium)
            // Full height from the start, as the system's own editors open: a sheet fitted to its
            // content re-snaps once it has been measured, and resizes again when the keyboard rises
            // under it.
            .presentationDetents([.large])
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
        saveAttempted = true
        guard refused == nil, problemFor(name) == nil, minuteProblem(reminderMinute) == nil else { return }
        switch onSave(name, reminderMinute, snoozeMinutes) {
        case let .saved(habit, _):
            onSaved(habit, reminderOn)
            dismiss()
        case .rejected(let problem): refused = problem
        case let .timeTaken(holder): failure = ReminderText.taken(by: holder)
        case .missing, nil: failure = HabitText.saveFailed
        }
    }
}
