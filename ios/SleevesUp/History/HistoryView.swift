import Shared
import SwiftUI

/// The History tab: a month calendar for the selected habit and the sessions of whichever day is
/// tapped. A day is shaded for holding a completed session, whatever it held, and only days outside
/// the record are quieter; nothing here derives a figure beyond restating the rows on screen.
struct HistoryView: View {

    let history: HistoryStore
    let habits: HabitStore

    @Environment(\.horizontalSizeClass) private var widthClass
    /// The area between the bars: the scroll view's size less its insets, so the grid is sized to
    /// what shows. The scroll view is the stack's root, as on every tab, which is what lets the
    /// navigation stack inset its content below the bar.
    @State private var viewport: CGSize = .zero

    var body: some View {
        NavigationStack {
            // On a wide screen the day slot is its own pane, as on Android's expanded width, and
            // costs the grid nothing; otherwise it sits under the grid.
            let twoPane = widthClass == .regular && viewport.width > viewport.height
            let cellHeight = cellHeight(for: viewport.height, slotBelow: !twoPane)
            ScrollView {
                if twoPane {
                    // Halves, as Android's weights, so selecting a day never moves the calendar.
                    HStack(alignment: .top, spacing: Self.spacing * 2) {
                        calendar(cellHeight: cellHeight).frame(maxWidth: .infinity)
                        daySlot.frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(Self.padding)
                } else {
                    VStack(alignment: .leading, spacing: Self.spacing) {
                        calendar(cellHeight: cellHeight)
                        daySlot
                    }
                    .padding(Self.padding)
                    .readableWidth()
                }
            }
            .onGeometryChange(for: CGSize.self) { proxy in
                CGSize(
                    width: proxy.size.width,
                    height: proxy.size.height - proxy.safeAreaInsets.top - proxy.safeAreaInsets.bottom
                )
            } action: { viewport = $0 }
            .background(Palette.paper.ignoresSafeArea())
            .habitSwitcher(habits)
            .onAppear { act { try history.reload() } }
        }
    }

    private func calendar(cellHeight: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: Self.spacing) {
            monthStepper
            CalendarGridView(history: history, cellHeight: cellHeight) { key in
                act { try history.select(key) }
            }
            if history.readFailed { Text(HistoryText.readFailed).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted) }
        }
    }

    private static let padding: CGFloat = 16
    private static let spacing: CGFloat = 16
    private static let stepperHeight: CGFloat = 48
    private static let weekdayHeaderHeight: CGFloat = 20
    /// The slot under the grid, held at its tallest state (a selected day holding nothing) because
    /// the grid is sized before the slot is laid out. Erring high costs grid height; erring low would
    /// push the slot off screen.
    private static let detailSlotHeight: CGFloat = 180

    /// The cell height that fits the month, and the day slot when it sits below, in the real
    /// viewport, as Android's History does: never under a 48-point target (a six-row month may then
    /// scroll slightly) and never over 80, where a cell stops reading as a day and becomes a ribbon.
    private func cellHeight(for viewport: CGFloat, slotBelow: Bool) -> CGFloat {
        let rows = CGFloat(max((history.leadingBlanks + history.days.count + 6) / 7, 1))
        let chrome = Self.padding * 2 + Self.spacing * 2 + Self.stepperHeight + Self.weekdayHeaderHeight
            + (slotBelow ? Self.detailSlotHeight : 0) + CalendarGridView.spacing * rows
        return min(max((viewport - chrome) / rows, 48), 80)
    }

    private var monthStepper: some View {
        HStack {
            Button { act { try history.previousMonth() } } label: { MonthArrow(systemName: "chevron.backward") }
                .accessibilityLabel("Previous month")
            Spacer()
            Text(HistoryText.monthYear(history.month)).font(AppFont.monthTitle).foregroundStyle(Palette.ink)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            Button { act { try history.nextMonth() } } label: { MonthArrow(systemName: "chevron.forward") }
                .accessibilityLabel("Next month")
                .disabled(!history.hasNextMonth)
        }
    }

    /// Nothing selected, a selected day holding nothing (titled with its date, so the tap visibly
    /// landed), or the day's sessions under a count and the sum of the durations printed below it.
    @ViewBuilder
    private var daySlot: some View {
        if let key = history.selectedKey {
            VStack(alignment: .leading, spacing: 8) {
                Text(HistoryText.dateWithWeekday(key)).font(AppFont.titleMedium).foregroundStyle(Palette.ink)
                    .accessibilityAddTraits(.isHeader)
                if history.selectedSessions.isEmpty {
                    Text("No sessions recorded on this day.").foregroundStyle(Palette.inkMuted)
                } else {
                    Text(HistoryText.daySummary(history.selectedSessions))
                        .font(AppFont.labelLarge)
                        .foregroundStyle(Palette.inkMuted)
                    VStack(spacing: 4) {
                        ForEach(history.selectedSessions, id: \.id) { session in
                            SessionIntervalRow(session: session)
                        }
                    }
                }
            }
        } else {
            VStack(alignment: .leading, spacing: 4) {
                Text("No day selected").font(AppFont.titleMedium).foregroundStyle(Palette.ink)
                Text("Tap a day in the calendar to see its sessions.").foregroundStyle(Palette.inkMuted)
            }
        }
    }

    /// A failed read is shown from the store's `readFailed`.
    private func act(_ read: () throws -> Void) {
        try? read()
    }
}

/// The month's grid: weekday initials from the device's week start, then each day in the state
/// the shared `CalendarMonth` gives it.
private struct CalendarGridView: View {

    let history: HistoryStore
    let cellHeight: CGFloat
    let onTap: (String) -> Void

    static let spacing: CGFloat = 4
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

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Corner.cell)
        Button(action: onTap) {
            VStack(spacing: 2) {
                Text(verbatim: "\(day.date.day)")
                    .font(day.today ? AppFont.bodyMediumBold : AppFont.bodyMedium)
                    .foregroundStyle(numberStyle)
                Circle().frame(width: 5, height: 5).opacity(day.today ? 1 : 0)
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

/// A month stepper's arrow at a 48-point target, shared by History and Reports. Its symbols are the
/// backward and forward chevrons, which iOS mirrors under right to left.
struct MonthArrow: View {
    let systemName: String
    @Environment(\.isEnabled) private var isEnabled
    @ScaledMetric(relativeTo: .body) private var size: CGFloat = 17

    var body: some View {
        Image(systemName: systemName)
            .font(.system(size: size, weight: .semibold))
            .foregroundStyle(Palette.ink.opacity(isEnabled ? 1 : Opacity.disabled))
            .frame(width: 48, height: 48)
            .contentShape(Rectangle())
    }
}

/// History's copy and dates, in the app's language with Latin digits.
enum HistoryText {

    static var readFailed: String { String(app: "That didn't load. Try again.") }

    static func monthYear(_ month: HistoryStore.Month) -> String {
        let date = Calendar.current.date(from: DateComponents(year: Int(month.year), month: Int(month.month), day: 1))
        return date?.formatted(.dateTime.month(.wide).year().locale(AppLocale.current)) ?? ""
    }

    static func dateWithWeekday(_ key: String) -> String {
        guard let date = Clock.localDate(key: key),
              let day = Calendar.current.date(
                  from: DateComponents(year: Int(date.year), month: Int(Clock.monthNumber(date)), day: Int(date.day))
              )
        else { return key }
        return day.formatted(.dateTime.weekday(.wide).day().month(.wide).year().locale(AppLocale.current))
    }

    /// The count of the rows shown and the sum of their printed durations; an open session adds to
    /// the count, not the total.
    static func daySummary(_ sessions: [SessionRow]) -> String {
        let total = sessions.reduce(Int64(0)) { $0 + ($1.duration ?? 0) }
        return String(app: "\(ReportText.sessions(sessions.count)) · \(SessionText.short(total))")
    }

    /// Narrow weekday initials in the app's language, starting on the device's week start.
    static func weekdayInitials(_ calendar: Calendar = .current) -> [String] {
        var calendar = calendar
        calendar.locale = AppLocale.current
        let symbols = calendar.veryShortStandaloneWeekdaySymbols
        let start = calendar.firstWeekday - 1
        return Array(symbols[start...] + symbols[..<start])
    }
}
