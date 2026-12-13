import SwiftUI

/// One week of the History calendar, trimmed to a row, Android's `WeekGlimpse`: seven cells in the
/// calendar's shape, labelled with the weekdays from the device's first, filling with the
/// recorded-day brass one after another from the start edge while the line types, each over `quick`.
/// Weekdays rather than dates, so the page shows no record the user has not made. Every day fills: the
/// record has no target, so a full week is a week shown up for, not a goal met.
struct WeekGlimpse: View {
    let time: GlimpseTime

    var body: some View {
        let days = HistoryText.weekdayInitials()
        let step = time.typingMs / Double(days.count)
        HStack(spacing: 0) {
            ForEach(Array(days.enumerated()), id: \.offset) { index, day in
                let shown = time.progress(Double(index) * step, MotionCurve.quickMs)
                Text(day)
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.ink)
                    .frame(maxWidth: .infinity, minHeight: Size.minTouchTarget)
                    .background(
                        Palette.dayColor.opacity(Palette.recordedDayAlpha * shown),
                        in: RoundedRectangle(cornerRadius: Corner.cell)
                    )
                    .padding(Spacing.xxs)
            }
        }
    }
}
