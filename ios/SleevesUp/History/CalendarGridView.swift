import Shared
import SwiftUI


/// The month's grid: weekday initials from the device's week start, then each day in the state
/// the shared `CalendarMonth` gives it.
struct CalendarGridView: View {

    let history: HistoryStore
    let cellHeight: CGFloat
    let onTap: (String) -> Void

    static let spacing = Spacing.xs
    private let columns = Array(repeating: GridItem(.flexible(), spacing: Self.spacing), count: 7)

    var body: some View {
        LazyVGrid(columns: columns, spacing: Self.spacing) {
            ForEach(Array(HistoryText.weekdayInitials().enumerated()), id: \.offset) { _, initial in
                Text(initial).font(AppFont.labelSmall).foregroundStyle(Palette.inkMuted).accessibilityHidden(true)
            }
            ForEach(0..<history.leadingBlanks, id: \.self) { _ in Color.clear.frame(height: cellHeight) }
            ForEach(history.days, id: \.dateKey) { day in
                DayCell(
                    day: day,
                    summary: history.summaries[day.dateKey],
                    selected: day.dateKey == history.selectedKey,
                    height: cellHeight
                ) { onTap(day.dateKey) }
            }
        }
    }
}

/// One day. A recorded day takes one fixed tint whatever it held; the selected day is a ring over
/// the cell's own state, never a fill, so it still shows whether the day was recorded.
private struct DayCell: View {

    let day: CalendarDay
    let summary: DailyAggregate?
    let selected: Bool
    let height: CGFloat
    let onTap: () -> Void

    /// The design system's small dot: today's marker.
    private static let todayDot: CGFloat = 5

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Corner.cell)
        Button(action: onTap) {
            VStack(spacing: Spacing.xxs) {
                Text(verbatim: "\(day.date.day)")
                    .font(day.today ? AppFont.bodyMediumBold : AppFont.bodyMedium)
                    .foregroundStyle(numberStyle)
                Circle().frame(width: Self.todayDot, height: Self.todayDot).opacity(day.today ? 1 : 0)
                    .foregroundStyle(Palette.ink)
            }
            .frame(maxWidth: .infinity, minHeight: height)
            .background(day.recorded ? Palette.dayColor.opacity(Palette.recordedDayAlpha) : .clear, in: shape)
            .overlay { if selected { shape.strokeBorder(Palette.ink, lineWidth: 2) } }
            .contentShape(shape)
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("day-\(day.dateKey)")
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    /// Read alone, a cell is the whole date, since the month heading is not announced with it. The
    /// shade carries no hours, so a recorded day's are spoken.
    private var label: String {
        let date = HistoryText.dateWithWeekday(day.dateKey)
        let dated = day.recorded ? summary.map { String(app: "\(date), \(SessionText.short($0.totalDurationMs))") } : nil
        return day.today ? String(app: "\(dated ?? date), today") : dated ?? date
    }

    /// Only days outside the record are quieter, in ink-muted at full strength; an empty past day is
    /// drawn as plainly as any other.
    private var numberStyle: Color {
        day.outsideRecord && !day.today ? Palette.inkMuted : Palette.ink
    }
}
