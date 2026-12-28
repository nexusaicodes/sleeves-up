import Shared
import SwiftUI

/// The month's grid: weekday initials from the device's week start, then each day in the state
/// the shared `CalendarMonth` gives it.
struct CalendarGridView: View {

    let history: HistoryStore
    let cellHeight: CGFloat
    let onTap: (String) -> Void

    // No gap between cells: each draws its shape inset, so a tap between two shapes still lands on a day.
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 0), count: 7)

    var body: some View {
        LazyVGrid(columns: columns, spacing: 0) {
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

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Corner.cell)
        Button(action: onTap) {
            VStack(spacing: Spacing.xxs) {
                Text(verbatim: "\(day.date.day)")
                    .font(day.today ? AppFont.bodyMediumBold : AppFont.bodyMedium)
                    .foregroundStyle(numberStyle)
                    // Two digits outgrow a seventh of the width at the accessibility sizes.
                    .lineLimit(1)
                    .minimumScaleFactor(Size.shrinkFloor)
                if day.today {
                    Circle().fill(Palette.ink).frame(width: Size.dotSmall, height: Size.dotSmall)
                }
            }
            .frame(maxWidth: .infinity, minHeight: height - 2 * Spacing.xxs)
            .background(day.recorded ? Palette.dayColor.opacity(Palette.recordedDayAlpha) : .clear, in: shape)
            .overlay { if selected { shape.strokeBorder(Palette.ink, lineWidth: Size.emphasis) } }
            .padding(Spacing.xxs)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressed)
        .accessibilityIdentifier("day-\(day.dateKey)")
        .accessibilityLabel(label)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    /// Read alone, a cell is the whole date, since the month heading is not announced with it. The
    /// shade carries no hours, so a recorded day's are spoken.
    private var label: String {
        let date = HistoryText.dateWithWeekday(day.dateKey)
        let dated = day.recorded
            ? summary.map { String(app: "\(date), \(SessionText.short($0.totalDurationMs))") }
            : nil
        return day.today ? String(app: "\(dated ?? date), today") : dated ?? date
    }

    /// Only days outside the record are quieter, in ink-muted at full strength; an empty past day is
    /// drawn as plainly as any other.
    private var numberStyle: Color {
        day.outsideRecord && !day.today ? Palette.inkMuted : Palette.ink
    }
}
