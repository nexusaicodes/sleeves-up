import Shared
import SwiftUI

/// A habit's reminder as its editor and the naming step set it: on or off (iOS only, rule 1), the
/// time it comes around, held to `NudgeSchedule.minuteRange` by the picker itself rather than by
/// moving a visible choice afterwards, and, in the editor, the snooze length its re-rings keep.
/// `minuteProblem` names another habit already holding the time; while there is one the time stays
/// shown, reminders on or off, since a habit with its reminders off still holds its minute. In the
/// editor's grouped list the problem is drawn below the group on paper by the caller
/// (`problemInline` false), where vermilion keeps 4.5:1, and read with the time.
struct ReminderFields: View {

    @Binding var on: Bool
    @Binding var minute: Int
    @Binding var snoozeMinutes: Int
    /// The naming step sets only the time; the on/off and the snooze length are the editor's.
    var showsToggle = true
    var showsSnooze = true
    var minuteProblem: String?
    /// Whether the problem is drawn here, under the time, or by the caller below the group.
    var problemInline = true

    var body: some View {
        // Brass, not the app-wide ink tint: on the dark theme ink is cream, which swallows the white knob.
        if showsToggle {
            Toggle(isOn: $on) { rowLabel("Reminders", icon: "bell") }.tint(Palette.brass)
        }
        if on || !showsToggle || minuteProblem != nil {
            DatePicker(selection: time, in: ReminderText.allowedTimes, displayedComponents: .hourAndMinute) {
                rowLabel("Around", icon: "clock")
            }
            .accessibilityHint(problemInline ? "" : minuteProblem ?? "")
            if problemInline, let minuteProblem {
                Text(minuteProblem).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion)
            }
        }
        if on && showsSnooze {
            // A menu rather than a menu-style picker, whose value the system draws at 17: the value
            // trails in Body and ink-muted, as Android's `SettingRow`.
            LabeledContent {
                Menu {
                    Picker(selection: $snoozeMinutes) {
                        ForEach(ReminderText.snoozeChoices, id: \.self) { minutes in
                            Text(ReminderText.ringsAgainChoice(minutes)).tag(minutes)
                        }
                    } label: {
                        EmptyView()
                    }
                } label: {
                    HStack(spacing: Spacing.xs) {
                        Text(ReminderText.ringsAgainChoice(snoozeMinutes))
                        Image(systemName: "chevron.up.chevron.down").imageScale(.small)
                    }
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                }
                .accessibilityLabel(String(app: "Rings again"))
                .accessibilityValue(ReminderText.ringsAgainChoice(snoozeMinutes))
            } label: {
                rowLabel("Rings again", icon: "clock.arrow.circlepath")
            }
        }
    }

    /// A row's label, led by its icon in the editor (Android's `ClockOutline` and `ClockArrow`); the
    /// naming step's single time row has none.
    @ViewBuilder
    private func rowLabel(_ title: LocalizedStringKey, icon: String) -> some View {
        if showsToggle { SettingsLabel(title, icon: icon) } else { Text(title) }
    }

    private var time: Binding<Date> {
        Binding(get: { ReminderText.date(minute: minute) }, set: { minute = ReminderText.minute(of: $0) })
    }
}

/// How a reminder's time is written and picked, in the app's language with Latin digits.
enum ReminderText {

    static var range: ClosedRange<Int> {
        let minutes = NudgeSchedule.shared.minuteRange
        return Int(minutes.start)...Int(minutes.endInclusive)
    }

    /// Today's instants at the earliest and latest allowed minute, for the picker's range.
    static var allowedTimes: ClosedRange<Date> { date(minute: range.lowerBound)...date(minute: range.upperBound) }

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

    /// A habit's row: "Around 10:00", or that its reminders are off. A time, never a figure.
    static func summary(on: Bool, minute: Int) -> String {
        on ? String(app: "Around \(clock(minute))") : String(app: "Reminders off")
    }

    static var rangeNote: String { String(app: "Between \(clock(range.lowerBound)) and \(clock(range.upperBound))") }

    /// The snooze lengths a habit may choose, ascending (`NudgeConfig.SNOOZE_MINUTES`).
    static var snoozeChoices: [Int] { NudgeConfig.shared.SNOOZE_MINUTES.map(\.intValue) }

    /// A snooze length as a count of minutes ("10 minutes"): a setting's choice, not a duration from
    /// the record, so a plural rather than `SessionText`.
    static func snoozeChoice(_ minutes: Int) -> String { String(app: "\(minutes) minutes") }

    /// A snooze length as the editor's Rings again value ("About every 10 minutes"), as Android's row.
    static func ringsAgainChoice(_ minutes: Int) -> String { String(app: "About every \(snoozeChoice(minutes))") }

    /// The editor's footer: the allowed range, then how often an unanswered reminder rings again.
    /// "About", since a planned ring can land late, as Android's inexact one does.
    static func ringsAgainNote(snoozeMinutes: Int) -> String {
        String(app: "\(rangeNote). Rings again about every \(snoozeChoice(snoozeMinutes)) until you check in or skip the day.")
    }

    /// Under the time when another habit in `active` other than `habitUuid` already holds `minute`
    /// (reminders-off habits included), naming the holder when it has a name; nil when it is free.
    static func taken(
        minute: Int, active: [HabitRow], excluding habitUuid: String?, settings: ReminderSettings
    ) -> String? {
        settings.clash(minute: minute, among: active.map(\.uuid), excluding: habitUuid).map { holder in
            if let name = active.first(where: { $0.uuid == holder })?.name {
                return String(app: "\(name) already has this time")
            }
            return String(app: "Another habit already has this time")
        }
    }
}
