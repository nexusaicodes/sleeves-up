import Shared
import SwiftUI

/// A habit's reminder as its editor sets it: on or off (iOS only, rule 1), the time it comes around, any
/// minute of the day, and the snooze length its re-rings keep. `minuteProblem` names another habit
/// already holding the time; while there is one the time stays shown, reminders on or off, since a
/// habit with its reminders off still holds its minute. It is read with the time, and drawn below the
/// group on paper by the caller, where vermilion keeps 4.5:1.
struct ReminderFields: View {

    @Binding var on: Bool
    @Binding var minute: Int
    @Binding var snoozeMinutes: Int
    var minuteProblem: String?

    var body: some View {
        // Brass, not the app-wide ink tint: on the dark theme ink is cream, which swallows the white knob.
        Toggle(isOn: $on) { SettingsLabel("Reminders", icon: "bell") }.tint(Palette.brass)
        if on || minuteProblem != nil {
            DatePicker(selection: ReminderText.time($minute), displayedComponents: .hourAndMinute) {
                SettingsLabel("Around", icon: "alarm")
            }
            .accessibilityHint(minuteProblem ?? "")
        }
        if on {
            // A menu rather than a menu-style picker, whose value the system draws at 17: the value
            // trails in Body and ink-muted, as Android's `SettingRow`.
            LabeledContent {
                Menu {
                    Picker(selection: $snoozeMinutes) {
                        ForEach(ReminderText.snoozeChoices, id: \.self) { minutes in
                            Text(ReminderText.snoozeChoice(minutes)).tag(minutes)
                        }
                    } label: {
                        EmptyView()
                    }
                } label: {
                    HStack(spacing: Spacing.xs) {
                        Text(ReminderText.snoozeChoice(snoozeMinutes))
                        Image(systemName: "chevron.up.chevron.down").imageScale(.small)
                    }
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                }
                .accessibilityLabel(String(app: "Snooze length"))
                .accessibilityValue(ReminderText.snoozeChoice(snoozeMinutes))
            } label: {
                SettingsLabel("Snooze length", icon: "clock.arrow.circlepath")
            }
        }
    }
}

/// The naming step's time, Android's `TimeButton`: a brass button saying when the reminder comes around,
/// as wide as its words, opening the time in a sheet, with a taken time centred 4 under it, or, for one
/// already past today, that it rings from tomorrow. `taken` says which habit holds a minute; nil when it is
/// free.
struct ReminderTimeButton: View {

    @Binding var minute: Int
    let taken: (Int) -> String?

    @State private var picking = false

    var body: some View {
        VStack(spacing: Spacing.xs) {
            Button { picking = true } label: {
                Label(ReminderText.summary(minute: minute), systemImage: "alarm")
            }
            .buttonStyle(.secondary)
            .accessibilityHint(
                [taken(minute), String(app: "Change reminder time")].compactMap(\.self).joined(separator: ". ")
            )
            .accessibilityIdentifier("reminderTime")
            if let problem = taken(minute) {
                Text(problem)
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.vermilion)
                    .multilineTextAlignment(.center)
                    .accessibilityHidden(true)
            } else if ReminderText.startsTomorrow(minute: minute) {
                Text(ReminderText.startsTomorrowText)
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.inkMuted)
                    .multilineTextAlignment(.center)
            }
        }
        .announcesStartsTomorrow(taken(minute) == nil && ReminderText.startsTomorrow(minute: minute))
        .sheet(isPresented: $picking) {
            ReminderTimeSheet(minute: minute, taken: taken) { minute = $0 }
        }
    }
}

/// Picks a reminder time on the system's wheel, Android's `ReminderTimePicker` as a sheet: Cancel keeps
/// the time as it was, Set takes the one shown, and is held while another habit has it, the reason
/// centred under the wheel.
private struct ReminderTimeSheet: View {

    @State var minute: Int
    let taken: (Int) -> String?
    let onSet: (Int) -> Void

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: Spacing.s) {
                    DatePicker(
                        String(app: "Reminder Time"), selection: ReminderText.time($minute),
                        displayedComponents: .hourAndMinute
                    )
                    .datePickerStyle(.wheel)
                    .labelsHidden()
                    // Its line is held without a problem, so the sheet never resizes under the wheel.
                    Text(taken(minute) ?? " ")
                        .font(AppFont.bodySmall)
                        .foregroundStyle(Palette.vermilion)
                        .multilineTextAlignment(.center)
                        .accessibilityHidden(taken(minute) == nil)
                }
                .frame(maxWidth: .infinity)
                .screenPadding()
            }
            .scrollBounceBehavior(.basedOnSize)
            .navigationTitle(Text(String(app: "Reminder Time")))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(app: "Set")) {
                        onSet(minute)
                        dismiss()
                    }
                    .disabled(taken(minute) != nil)
                }
            }
            .fitsSheetToContent()
            .screenBackground()
        }
        .presentationDragIndicator(.visible)
        .onChange(of: taken(minute)) { _, problem in
            if let problem { AccessibilityNotification.Announcement(problem).post() }
        }
    }
}

extension View {
    /// Has VoiceOver read `ReminderText.startsTomorrowText` as its line appears, which is in answer to a
    /// choice made elsewhere on the form.
    func announcesStartsTomorrow(_ shown: Bool) -> some View {
        onChange(of: shown) { _, shown in
            if shown { AccessibilityNotification.Announcement(ReminderText.startsTomorrowText).post() }
        }
    }
}

/// How a reminder's time is written and picked, in the app's language with Latin digits.
enum ReminderText {

    static func date(minute: Int) -> Date {
        Calendar.current.date(bySettingHour: minute / 60, minute: minute % 60, second: 0, of: Date()) ?? Date()
    }

    static func minute(of date: Date) -> Int {
        let parts = Calendar.current.dateComponents([.hour, .minute], from: date)
        return (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
    }

    static func clock(_ minute: Int) -> String {
        AppLocale.clock(date(minute: minute))
    }

    /// A reminder's time as a picker takes it: today, at `minute`.
    static func time(_ minute: Binding<Int>) -> Binding<Date> {
        Binding(get: { date(minute: minute.wrappedValue) }, set: { minute.wrappedValue = self.minute(of: $0) })
    }

    /// "Around 10:00". A time, never a figure.
    static func summary(minute: Int) -> String { String(app: "Around \(clock(minute))") }

    /// Under a time already past today: a habit saved with it now is silent until tomorrow.
    static var startsTomorrowText: String { String(app: "Rings tomorrow onwards") }

    /// Whether a habit saved now with its reminder at `minute` first rings tomorrow, the minute being past.
    static func startsTomorrow(minute: Int) -> Bool {
        let nowMs = Clock.nowMs(Date())
        return NudgeSchedule.shared.savedAfterOpening(
            savedAtMs: nowMs, nowMs: nowMs, zone: Clock.kotlinZone(.current), reminderMinute: Int32(minute)
        )
    }

    /// The snooze lengths a habit may choose, ascending (`NudgeConfig.SNOOZE_MINUTES`).
    static var snoozeChoices: [Int] { NudgeConfig.shared.SNOOZE_MINUTES.map(\.intValue) }

    /// A snooze length as a count of minutes ("10 minutes"): a setting's choice, not a duration from
    /// the record, so a plural rather than `SessionText`.
    static func snoozeChoice(_ minutes: Int) -> String { String(app: "\(minutes) minutes") }

    /// Under the time when an active habit of `habits` other than `habitId` already holds `minute`
    /// (reminders-off habits included), naming the holder when it has a name; nil when it is free.
    @MainActor
    static func taken(minute: Int, habits: HabitStore, excluding habitId: String?) -> String? {
        habits.holder(of: minute, excluding: habitId).map(taken(by:))
    }

    static func taken(by holder: StoredHabit) -> String {
        holder.name.map { String(app: "\($0) already has this time") }
            ?? String(app: "Another habit already has this time")
    }
}
