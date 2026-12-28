import Shared
import SwiftUI

/// A titled card on raised paper, as Android's `SectionCard` and `ChartCard` are: the title in
/// ink, an optional subtitle muted under it, and the content 16 below, its parts 8 apart and muted unless
/// they say otherwise.
struct ReportCard<Content: View>: View {

    let title: LocalizedStringKey
    var subtitle: String?
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.l) {
            VStack(alignment: .leading, spacing: 0) {
                Text(title).font(AppFont.titleMedium).foregroundStyle(Palette.ink)
                    .accessibilityAddTraits(.isHeader)
                if let subtitle { Text(subtitle).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted) }
            }
            VStack(alignment: .leading, spacing: Spacing.s) { content }
                .foregroundStyle(Palette.inkMuted)
        }
        .padding(Spacing.l)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.paper200, in: RoundedRectangle(cornerRadius: Corner.surface))
    }
}

private struct StatRow: View {
    let label: LocalizedStringKey
    let value: String

    var body: some View {
        HStack {
            Text(label).foregroundStyle(Palette.inkMuted)
            Spacer()
            Text(value).font(AppFont.bodyMediumEmphasis).monospacedDigit().foregroundStyle(Palette.ink)
        }
        .font(AppFont.bodyMedium)
        .accessibilityElement(children: .combine)
    }
}

/// Totals and averages, stated and left alone. The averages are rows, never rings: the only
/// denominator to fill a ring against is the user's own best.
struct NumbersCard: View {
    let figures: ReportFigures

    // No start date here: the selector above states the span, a month's name or all time's "Since …".
    var body: some View {
        ReportCard(title: "The Numbers") {
            StatRow(label: "Days tracked", value: ReportText.days(figures.totalDays))
            StatRow(label: "Showed up", value: ReportText.days(figures.showedUpDays))
            StatRow(label: "Missed", value: ReportText.days(figures.missedDays))
            Rectangle().fill(Palette.outline.opacity(Opacity.divider))
                .frame(height: Size.hairline).padding(.vertical, Spacing.xs)
            StatRow(label: "Total hours", value: SessionText.short(figures.totalDurationMs))
            StatRow(label: "Total sessions", value: ReportText.sessions(figures.totalSessions))
            StatRow(label: "Hours per tracked day", value: SessionText.short(figures.avgDailyMs))
            StatRow(label: "Sessions per day showed up", value: ReportText.average(figures.avgSessionsPerDay))
        }
    }
}

struct SplitCard: View {
    let figures: ReportFigures

    var body: some View {
        ReportCard(title: "Days Split") {
            HStack(spacing: Spacing.xl) {
                DonutChartView(
                    values: [Int(figures.showedUpDays), Int(figures.missedDays)],
                    colors: [Palette.dayColor, Palette.outline],
                    emptyColor: Palette.outline,
                    description: ReportText.daysSplit(figures)
                )
                Legend(
                    colors: [Palette.dayColor, Palette.outline],
                    labels: [String(app: "Showed up"), String(app: "Missed")],
                    values: [Int(figures.showedUpDays), Int(figures.missedDays)]
                )
            }
        }
    }
}

struct DailyHoursCard: View {
    let figures: ReportFigures

    var body: some View {
        let hours = figures.dailySeries.map { Float($0.durationMs) / Float(ReportText.msPerHour) }
        let average = hours.isEmpty ? 0 : hours.reduce(0, +) / Float(hours.count)
        let days = figures.dailySeries.count
        // The subtitle names the dashed line only while there is one: an average of zero draws none,
        // and a key to a line that is not there sends the eye looking for it.
        let subtitle = average > 0 ? String(app: "\(days) days · dashed line = average") : ReportText.days(days)
        ReportCard(title: "Daily Hours", subtitle: subtitle) {
            LineChartView(values: hours, reference: average, description: String(app: "Daily hours over \(days) days."))
                .frame(height: 140)
            HStack {
                if days == 1 {
                    // One day is drawn as one centred dot, so it takes one centred label rather than
                    // the same date at both ends of an axis that has no span.
                    Spacer()
                    Text(figures.dailySeries.first.map { ReportText.axisDay($0.date) } ?? "")
                    Spacer()
                } else {
                    Text(figures.dailySeries.first.map { ReportText.axisDay($0.date) } ?? "")
                    Spacer()
                    Text(figures.dailySeries.last.map { ReportText.axisDay($0.date) } ?? "")
                }
            }
            .font(AppFont.bodySmall)
            .foregroundStyle(Palette.inkMuted)
            .accessibilityHidden(true)
        }
    }
}

/// Above this many bars there is no room for a total under each, and the first and last month label
/// the axis instead. VoiceOver hears every month either way.
private let monthLabelsUpTo = 6

struct MonthlyHoursCard: View {
    let figures: ReportFigures

    var body: some View {
        let series = figures.monthlySeries
        let multiYear = Set(series.map { $0.month.year }).count > 1
        let label = { (point: MonthPoint) in ReportText.axisMonth(point.month, multiYear: multiYear) }
        let spoken = series.map { String(app: "\(label($0)) \(SessionText.short($0.durationMs))") }
            .joined(separator: ReportText.listSeparator)
        ReportCard(title: "Hours by Month") {
            BarChartView(
                values: series.map { Float($0.durationMs) / Float(ReportText.msPerHour) },
                description: String(app: "Hours by month: \(spoken)")
            )
            .frame(height: 120)
            Group {
                if series.count <= monthLabelsUpTo {
                    HStack(spacing: 0) {
                        ForEach(Array(series.enumerated()), id: \.offset) { _, point in
                            VStack(spacing: Spacing.xs) {
                                Text(label(point))
                                Text(SessionText.short(point.durationMs))
                                    .font(AppFont.bodySmallEmphasis)
                                    .monospacedDigit()
                                    .foregroundStyle(Palette.ink)
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                } else {
                    HStack {
                        Text(series.first.map(label) ?? "")
                        Spacer()
                        Text(series.last.map(label) ?? "")
                    }
                }
            }
            .font(AppFont.bodySmall)
            .foregroundStyle(Palette.inkMuted)
            .accessibilityHidden(true)
        }
    }
}

struct StartTimesCard: View {
    let figures: ReportFigures

    var body: some View {
        let counts = [StartBucket.morning, .afternoon, .evening].map { Int(figures.startBuckets[$0]?.int32Value ?? 0) }
        let spoken = counts.map(ReportText.sessions)
        ReportCard(title: "Start Times") {
            SplitRow(
                values: counts,
                labels: [String(app: "Morning"), String(app: "Afternoon"), String(app: "Evening")],
                description: String(app: "Start times: \(spoken[0]) in the morning, \(spoken[1]) in the afternoon, \(spoken[2]) in the evening")
            )
        }
    }
}

struct SessionsPerDayCard: View {
    let figures: ReportFigures

    var body: some View {
        let counts = [SessionBand.one, .two, .threePlus].map { Int(figures.sessionBands[$0]?.int32Value ?? 0) }
        let spoken = counts.map(ReportText.days)
        let average = ReportText.average(figures.avgSessionsPerDay)
        ReportCard(title: "Sessions per Day") {
            SplitRow(
                values: counts,
                labels: [ReportText.sessions(1), ReportText.sessions(2), String(app: "3 or more")],
                description: String(app: "Sessions per day: \(spoken[0]) with one session, \(spoken[1]) with two, \(spoken[2]) with three or more. Average \(average).")
            )
        }
    }
}

/// A ring with a legend beside it, in three hues of equal weight: no slice is better than another,
/// so no slice is stronger.
private struct SplitRow: View {
    let values: [Int]
    let labels: [String]
    let description: String

    private let hues = Palette.descriptiveHues

    var body: some View {
        HStack(spacing: Spacing.xl) {
            DonutChartView(values: values, colors: hues, emptyColor: Palette.outline, description: description)
            Legend(colors: hues, labels: labels, values: values)
        }
    }
}

/// The ring's key: a dot, the label muted, and the count in ink. The label takes what the count
/// leaves and wraps into it, so the counts end at one edge in tabular figures, one column.
private struct Legend: View {
    let colors: [Color]
    let labels: [String]
    let values: [Int]

    /// The design system's dot.
    private static let dot = Size.dot

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.s) {
            ForEach(labels.indices, id: \.self) { index in
                HStack(spacing: Spacing.s) {
                    Circle().fill(colors[index]).frame(width: Self.dot, height: Self.dot)
                    Text(labels[index]).foregroundStyle(Palette.inkMuted)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    Text(verbatim: "\(values[index])")
                        .font(AppFont.bodyMediumEmphasis)
                        .monospacedDigit()
                        .lineLimit(1)
                        .fixedSize()
                        .foregroundStyle(Palette.ink)
                }
                .font(AppFont.bodyMedium)
            }
        }
        .accessibilityHidden(true)
    }
}
