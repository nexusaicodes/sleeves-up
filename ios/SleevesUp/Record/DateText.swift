import Foundation
import Shared

/// A calendar date in words, by the catalog's date patterns and in the app's language. Always the
/// Gregorian date the record holds, whatever calendar the device is set to.
enum DateText {

    /// A date read alone ("25 Jul 2026").
    static func dateWithYear(_ date: Kotlinx_datetimeLocalDate) -> String {
        format(date, pattern: String(app: "d MMM yyyy"))
    }

    /// A month's heading ("July 2026").
    static func monthYear(_ month: Kotlinx_datetimeYearMonth) -> String {
        format(month.firstDay, pattern: String(app: "MMMM yyyy"))
    }

    /// A day named by its weekday, without its year ("Saturday 25 Jul").
    static func dateWithWeekday(_ date: Kotlinx_datetimeLocalDate) -> String {
        format(date, pattern: String(app: "EEEE d MMM"))
    }

    /// A pattern is fixed per language, as Android's `date_*_pattern` resources are, rather than
    /// derived from the region, so every English device reads "25 Jul 2026".
    static func format(_ date: Kotlinx_datetimeLocalDate, pattern: String) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        guard let day = calendar.date(from: DateComponents(
            year: Int(date.year), month: Int(Clock.monthNumber(date)), day: Int(date.day)
        )) else { return date.description() }
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        formatter.locale = AppLocale.current
        formatter.dateFormat = pattern
        return formatter.string(from: day)
    }
}
