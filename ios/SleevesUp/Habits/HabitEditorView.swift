import Shared
import SwiftUI

/// The name field both the editor and the naming step use, with the rule's problem shown only once
/// the name has been edited or a save attempted, so an empty field opens without an error. A
/// refusal from the write is shown until the name is edited. `titled` draws it as the naming step's
/// field, Android's `TitleNameField`: the name centred at headline size on the page over a rule, a
/// hairline in `outline` at rest, an emphasis-width ink line while focused, vermilion in error.
/// Its placeholder is "Name your habit" in `inkMuted`, and it is as wide as the name limit's worth of
/// lowercase letters at that size plus its padding, so its size says a short name is expected; a
/// wider name scrolls inside it. Otherwise it is the editor's row, its character count trailing, its
/// placeholder the habit example on show.
struct HabitNameField: View {

    @Binding var name: String
    @Binding var showProblem: Bool
    @Binding var refused: NameProblem?
    var placeholder = ""
    var titled = false
    /// The shared rule, asked of the name as typed.
    let problemFor: (String) -> NameProblem?

    @FocusState private var focused: Bool
    /// Read so the titled field's width follows a text size change.
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var problem: NameProblem? { refused ?? problemFor(name) }

    private var shownProblem: NameProblem? { showProblem ? problem : nil }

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
                // A fixed name for VoiceOver: the placeholder cycles through the habit examples.
                .accessibilityLabel(titled ? Text("Habit name") : Text("Name"))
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
            TextField("Habit name", text: $name, prompt: Text("Name your habit").foregroundStyle(Palette.inkMuted))
                .font(AppFont.headlineSmall)
                .foregroundStyle(Palette.ink)
                .multilineTextAlignment(.center)
                .padding(Spacing.l)
                .overlay(alignment: .bottom) {
                    Rectangle().fill(ruleColor).frame(height: focused || shownProblem != nil ? 2 : 1)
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
                    CyclingHabitExample { example in
                        HabitNameField(
                            name: $name, showProblem: $showProblem, refused: $refused,
                            placeholder: example.name, problemFor: problemFor
                        )
                    }
                    .onSubmit(save)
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
            .fitsSheetToContent()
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
        case .missing: failure = HabitText.saveFailed
        case nil: failure = HabitText.saveFailed
        }
    }
}
