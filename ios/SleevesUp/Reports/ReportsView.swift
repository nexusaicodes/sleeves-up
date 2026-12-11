import Shared
import SwiftUI

/// The Reports tab: a Month / All time choice over a month stepper, then every figure and chart for
/// the one window that scope resolves to. A scope holding no counted day is an empty state, never a
/// set of zeros. Every number is a quantity with no direction; only days shown up is the thesis.
struct ReportsView: View {

    let reports: ReportsStore
    let habits: HabitStore

    @State private var sharing: SharedFile?
    @State private var notice: String?

    /// A written export, for the share sheet.
    private struct SharedFile: Identifiable {
        let url: URL
        var id: URL { url }
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.l) {
                    scopeSelector
                    if reports.readFailed { Text(HistoryText.readFailed).font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted) }
                    if reports.loaded {
                        if let figures = reports.figures {
                            cards(figures)
                        } else {
                            emptyScope
                        }
                    }
                }
                .screenPadding()
                .readableWidth()
            }
            .background(Palette.paper.ignoresSafeArea())
            .habitSwitcher(habits)
            .onAppear { act { try reports.reload() } }
            .sheet(item: $sharing) { file in ShareSheet(items: [file.url]) }
            .safeAreaInset(edge: .bottom) {
                if let notice {
                    Toast(text: notice)
                        .task(id: notice) {
                            try? await Task.sleep(for: .seconds(4))
                            self.notice = nil
                        }
                }
            }
        }
    }

    /// The only control on the screen. Under all time there is no month to step from, so the arrows
    /// are hidden (drawn at nothing, inert and silent to VoiceOver) in the same 48-point row, and the
    /// label states the span instead: "Since" the record's first day, or "All time" while it holds
    /// none. The row keeps its height, so the cards below do not move when the choice changes.
    private var scopeSelector: some View {
        VStack(spacing: Spacing.s) {
            Picker("Scope", selection: Binding(
                get: { reports.isAllTime },
                set: { allTime in act { try allTime ? reports.selectAllTime() : reports.selectMonth() } }
            )) {
                Text("Month").tag(false)
                Text("All time").tag(true)
            }
            .pickerStyle(.segmented)
            HStack {
                Button { act { try reports.previousMonth() } } label: { MonthArrow(systemName: "chevron.backward") }
                    .accessibilityLabel("Previous month")
                    .hiddenArrow(reports.isAllTime)
                Spacer()
                Text(scopeHeading).font(AppFont.monthTitle).foregroundStyle(Palette.ink)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button { act { try reports.nextMonth() } } label: { MonthArrow(systemName: "chevron.forward") }
                    .accessibilityLabel("Next month")
                    .disabled(!reports.hasNextMonth)
                    .hiddenArrow(reports.isAllTime)
            }
        }
    }

    /// The stepper's label: the month, or under all time the span it covers.
    private var scopeHeading: String {
        guard reports.isAllTime, let start = reports.trackingStart else { return ReportText.scopeLabel(reports.scope) }
        return ReportText.since(start)
    }

    private var emptyScope: some View {
        EmptyState(
            symbol: "chart.bar",
            title: String(app: "Nothing recorded here"),
            message: ReportText.emptyMessage(reports.scope)
        )
    }

    @ViewBuilder
    private func cards(_ figures: ReportFigures) -> some View {
        NumbersCard(figures: figures)
        SplitCard(figures: figures)
        DailyHoursCard(figures: figures)
        // Two bars or more: one bar states nothing the total above has not already stated.
        if figures.monthlySeries.count > 1 { MonthlyHoursCard(figures: figures) }
        StartTimesCard(figures: figures)
        SessionsPerDayCard(figures: figures)
        // Last, so it never competes with the figures, and only with a window to write: offering it
        // on an empty scope would offer a no-op.
        ReportCard(title: "Export Data") {
            // The screen's one primary, full width, at the in-content 48.
            Button(action: export) {
                Label(String(app: "Export \(ReportText.scopeInline(reports.scope))"), systemImage: "arrow.down.doc")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(AppButtonStyle(kind: .primary, height: Size.minTouchTarget))
        }
    }

    /// Writes the screen's window as CSV and opens the share sheet over it.
    private func export() {
        do {
            switch try reports.export(habitName: habits.selected?.name) {
            case .file(let url):
                sharing = SharedFile(url: url)
                notice = String(app: "CSV ready to share")
            case .nothing:
                notice = String(app: "No completed days to export yet")
            }
        } catch {
            notice = String(app: "Export failed: \(error.localizedDescription)")
        }
    }

    /// A failed read is shown from the store's `readFailed`.
    private func act(_ read: () throws -> Void) {
        try? read()
    }
}

/// The system share sheet over `items`.
private struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]

    /// Tinted ink by hand: SwiftUI's tint does not reach a UIKit controller, which would draw its
    /// controls in system blue.
    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        controller.view.tintColor = Palette.UI.ink
        return controller
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
