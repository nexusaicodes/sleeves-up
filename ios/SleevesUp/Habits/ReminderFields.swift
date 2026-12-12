import Shared
import SwiftUI

/// A habit's reminder as its editor and the naming step set it: on or off (iOS only, rule 1), the
/// time it comes around, any minute of the day, and, in the editor, the snooze length its re-rings keep.
/// `minuteProblem` names another habit already holding the time; while there is one the time stays
/// shown, reminders on or off, since a habit with its reminders off still holds its minute. It is
/// read with the time. The naming step's time is one centred row, "Around" beside the picker as
/// Android's time button, the problem centred 4 under it; in the editor's grouped list the problem is
/// drawn below the group on paper by the caller, where vermilion keeps 4.5:1.
struct ReminderFields: View {

    @Binding var on: Bool
    @Binding var minute: Int
    @Binding var snoozeMinutes: Int
    /// The naming step sets only the time; the on/off and the snooze length are the editor's.
    var showsToggle = true
    var showsSnooze = true
    var minuteProblem: String?

    var body: some View {
        // Brass, not the app-wide ink tint: on the dark theme ink is cream, which swallows the white knob.
        if showsToggle {
            Toggle(isOn: $on) { SettingsLabel("Reminders", icon: "bell") }.tint(Palette.brass)
        }
        if !showsToggle {
            centredTime
        } else if on || minuteProblem != nil {
            DatePicker(selection: time, displayedComponents: .hourAndMinute) {
                SettingsLabel("Around", icon: "clock")
            }
            .accessibilityHint(minuteProblem ?? "")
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
                SettingsLabel("Rings again", icon: "clock.arrow.circlepath")
            }
        }
    }

    /// The naming step's time: "Around" and the picker side by side, centred, and a taken time
    /// centred under them.
    private var centredTime: some View {
        VStack(spacing: Spacing.xs) {
            HStack(spacing: Spacing.s) {
                Text("Around").accessibilityHidden(true)
                DatePicker("Around", selection: time, displayedComponents: .hourAndMinute)
                    .labelsHidden()
                    .accessibilityHint(minuteProblem ?? "")
            }
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.ink)
            if let minuteProblem {
                Text(minuteProblem)
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.vermilion)
                    .multilineTextAlignment(.center)
                    .accessibilityHidden(true)
            }
        }
        .frame(maxWidth: .infinity)
    }

    private var time: Binding<Date> {
        Binding(get: { ReminderText.date(minute: minute) }, set: { minute = ReminderText.minute(of: $0) })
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

    /// A habit's row: "Around 10:00", or that its reminders are off. A time, never a figure.
    static func summary(on: Bool, minute: Int) -> String {
        on ? String(app: "Around \(clock(minute))") : String(app: "Reminders off")
    }

    /// The snooze lengths a habit may choose, ascending (`NudgeConfig.SNOOZE_MINUTES`).
    static var snoozeChoices: [Int] { NudgeConfig.shared.SNOOZE_MINUTES.map(\.intValue) }

    /// A snooze length as a count of minutes ("10 minutes"): a setting's choice, not a duration from
    /// the record, so a plural rather than `SessionText`.
    static func snoozeChoice(_ minutes: Int) -> String { String(app: "\(minutes) minutes") }

    /// A snooze length as the editor's Rings again value ("After 10 minutes, then less often"), as Android's row.
    static func ringsAgainChoice(_ minutes: Int) -> String {
        String(app: "After \(snoozeChoice(minutes)), then less often")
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
