import Shared
import SwiftUI

/// The Check-In screen for the selected habit: one start/stop control, the open session's time
/// counting up from zero, and the habit's sessions today. Every check-in and check-out goes through
/// the presence gate first. As on Android, the readout is the current session, never the day's
/// total, and nothing here grades a session or a day. The habit's name at the top is the switcher.
/// With every habit archived it asks for one instead (`noActiveHabit`).
struct CheckInView: View {

    let store: SessionStore
    let habits: HabitStore
    let taps: NotificationTaps
    /// Called once a check-out's celebration has gone, so the root can follow it with the widget page.
    var onCelebrationEnded: () -> Void = {}
    /// What each gated write asks first: paid sync's lease and check-out route, or nothing.
    var sync: any SessionSync = NoSync()

    @State private var gateFor: GateAction?
    /// The widget's picker, open while there is a habit to choose.
    @State private var choosing = false
    @State private var celebration: CheckOutCompleted?
    /// A check-out's celebration, waiting for the gate to finish going.
    @State private var pendingCelebration: CheckOutCompleted?
    /// Whether the passed gate is still going; a write sync made wait may finish after it has gone.
    @State private var gateClosing = false
    @State private var failure: String?
    /// A habit sheet to open, which the switcher does.
    @State private var door: HabitDoor?
    @State private var sessionsExpanded = false
    /// The opened list's rows at their natural height, which the list takes up to its cap.
    @State private var rowsHeight: CGFloat = 0
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .title2) private var actionIconSize: CGFloat = 28
    /// The pill's chevron, the 24-point inline icon, as the month arrows draw it.
    @ScaledMetric(relativeTo: .subheadline) private var chevronSize: CGFloat = Size.icon
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private enum GateAction: Identifiable {
        case checkIn, checkOut
        /// A check-in begun from a habit's reminder, and one begun from the widget or its picker:
        /// each recorded as the session's `StartSource`.
        case checkInFromReminder, checkInFromWidget
        /// A check-out asked for from the session reminder, recorded as `ClosedBy.reminderNotification`.
        case checkOutFromReminder
        /// A check-out asked for from the Live Activity, recorded as `ClosedBy.timerNotification`.
        case checkOutFromActivity
        /// A check-out asked for from the home-screen widget, recorded as `ClosedBy.widget`.
        case checkOutFromWidget
        var id: Self { self }

        /// Where a check-in began; nil for a check-out.
        var startSource: StartSource? {
            switch self {
            case .checkIn: .inApp
            case .checkInFromReminder: .nudge
            case .checkInFromWidget: .widget
            default: nil
            }
        }
    }

    var body: some View {
        NavigationStack {
            screen.habitSwitcher(habits, open: $door, title: nothingToCheckInTo ? String(app: "Check In") : nil)
        }
        // A gate whose habit was archived under it is dropped, never left to open for the next habit.
        .onChange(of: nothingToCheckInTo) { _, nothing in
            if nothing { gateFor = nil }
        }
        .onChange(of: taps.pending, initial: true) { _, pending in
            guard pending != nil else { return }
            switch taps.take() {
            case .checkOut:
                // A reminder for a session already closed has nothing left to ask.
                if store.openSession != nil { gateFor = .checkOutFromReminder }
            case .checkOutFromActivity:
                if store.openSession != nil { gateFor = .checkOutFromActivity }
            case .widget:
                fromWidget()
            case .checkIn(let habitId):
                checkInFromReminder(habitId)
            case .reminderSettings:
                door = .switcher
            case nil:
                break
            }
        }
    }

    /// Every habit is archived and no session is open: there is nothing to check in to.
    private var nothingToCheckInTo: Bool { habits.active.isEmpty && store.openSession == nil }

    /// One viewport with the action in thumb reach; on a short screen or at an accessibility text
    /// size the same content scrolls instead, since a fixed layout would clip rather than shrink.
    private var screen: some View {
        GeometryReader { proxy in
            // As on Android, the screen's whole height, its bars included, decides both whether it
            // scrolls and how large the mark is.
            let screenHeight = proxy.size.height + proxy.safeAreaInsets.top + proxy.safeAreaInsets.bottom
            let compact = screenHeight < Self.compactHeight || dynamicTypeSize.isAccessibilitySize
            let mark = markSide(height: screenHeight)
            Group {
                if compact {
                    ScrollView {
                        page(compact: true, markSide: mark).frame(minHeight: proxy.size.height)
                    }
                } else {
                    page(compact: false, markSide: mark).frame(height: proxy.size.height)
                }
            }
        }
        .background(Palette.paper.ignoresSafeArea())
        .sheet(isPresented: $choosing) {
            HabitPickerView(habits: habits.active, onPick: picked, onDismiss: { choosing = false })
        }
        .fullScreenCover(item: $celebration, onDismiss: onCelebrationEnded) { completed in
            CheckOutCelebrationView(completed: completed) { celebration = nil }
        }
        .fullScreenCover(item: $gateFor, onDismiss: {
            gateClosing = false
            celebration = pendingCelebration
            pendingCelebration = nil
        }) { action in
            PresenceGateView(
                title: actionLabel(running: action.startSource == nil),
                onPassed: {
                    gateClosing = true
                    gateFor = nil
                    write(action)
                },
                onDismiss: { gateFor = nil }
            )
        }
    }

    /// The Check-In action's height, the one button labelled in Action label.
    private static let actionHeight: CGFloat = 64

    /// Android's `COMPACT_HEIGHT_THRESHOLD`: below it the screen scrolls.
    private static let compactHeight: CGFloat = 560

    @ViewBuilder private func page(compact: Bool, markSide: CGFloat) -> some View {
        if nothingToCheckInTo { noActiveHabit } else { content(compact: compact, markSide: markSide) }
    }

    /// With every habit archived: the empty state where the gauge stands, over Restore habit and New
    /// habit, the action where Check In stands. New habit keeps the primary's ink, since brass is the
    /// check-in's own colour. A habit is never deleted, so with none active there is always one to restore.
    private var noActiveHabit: some View {
        VStack(spacing: 0) {
            emptyState(
                title: String(app: "No active habit"), message: String(app: "Add a habit or restore one to check in.")
            )
            .padding(Spacing.xl)
            .frame(maxHeight: .infinity)
            problem
            Button(String(app: "Restore habit")) { door = .archived }
                .buttonStyle(.ghost)
                .accessibilityIdentifier("restoreHabit")
            Button { door = .new } label: {
                Text("New habit").frame(maxWidth: .infinity)
            }
            .buttonStyle(AppButtonStyle(kind: .primary, height: Self.actionHeight, font: AppFont.actionLabel))
            .padding(.top, Spacing.xl)
            .accessibilityIdentifier("newHabit")
        }
        .padding(.horizontal, Spacing.gutter)
        .padding(.vertical, Spacing.l)
        .readableWidth()
    }

    /// What went wrong with the last write or read, above the action.
    @ViewBuilder private var problem: some View {
        if let message = failure ?? (store.readFailed ? HistoryText.readFailed : nil) {
            Text(message).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion)
                .multilineTextAlignment(.center)
                .padding(.bottom, Spacing.m)
        }
    }

    /// The free height splits 0.6 above the gauge to 1 below it, Android's weights, so the gauge sits
    /// a little above the middle of the space it has; a scrolling screen takes fixed gaps instead.
    private func content(compact: Bool, markSide: CGFloat) -> some View {
        WeightedColumn {
            Text(Date.now.formatted(.dateTime.weekday(.wide).day().month(.abbreviated).locale(AppLocale.current)))
                .font(AppFont.bodyMediumEmphasis)
                .foregroundStyle(Palette.inkMuted)
            if compact { Spacer().frame(height: Spacing.s) } else { Color.clear.layoutValue(key: Weight.self, value: 0.6) }
            if store.hasEverTracked { gauge(markSide: markSide) } else { welcome }
            if compact { Spacer().frame(height: Spacing.m) } else { Color.clear.layoutValue(key: Weight.self, value: 1) }
            problem
            if !store.todaySessions.isEmpty {
                sessions(scrollsInside: !compact).padding(.bottom, Spacing.m)
            }
            action
        }
        // The date row sits a screen's top inset below the bar, as every tab's first line does.
        .padding(.horizontal, Spacing.gutter)
        .padding(.top, Spacing.l)
        .padding(.bottom, Spacing.l)
        .readableWidth()
    }

    /// The first-run empty state, in place of a gauge that would only ever read zero: the mark at the
    /// hero size and a title, as Android's `EmptyState`, no message, since the action below already
    /// says what to do.
    private var welcome: some View { emptyState(title: String(app: "Ready when you are")) }

    /// `EmptyState` under the brand mark in ink rather than a symbol.
    private func emptyState(title: String, message: String? = nil) -> some View {
        VStack(spacing: 0) {
            BrandMark(color: Palette.ink).frame(width: Size.heroIcon, height: Size.heroIcon)
            Text(title)
                .font(AppFont.titleMedium)
                .foregroundStyle(Palette.ink)
                .padding(.top, Spacing.m)
            if let message {
                Text(message)
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                    .padding(.top, Spacing.xs)
            }
        }
        .multilineTextAlignment(.center)
    }

    /// The brand lattice breathing while a session is open, still at rest, above the open session's
    /// time counting up from its check-in (zero between sessions). The mark says one thing, whether a
    /// session is open; the readout is the current session, never the day's total.
    private func gauge(markSide: CGFloat) -> some View {
        VStack(spacing: Spacing.m) {
            BrandMark(mode: .pulse(running: store.openSession != nil), color: Palette.ink)
                .frame(maxWidth: markSide, maxHeight: markSide)
            TimelineView(.periodic(from: .now, by: 1)) { context in
                let elapsed = store.openSession.map { Clock.nowMs(context.date) - $0.startedAt } ?? 0
                Text(SessionText.live(max(elapsed, 0)))
                    .font(markSide < Self.markMin || dynamicTypeSize.isAccessibilitySize ? AppFont.readoutCompact : AppFont.readout)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .foregroundStyle(Palette.ink)
            }
        }
    }

    /// The mark's side, Android's `SessionTimer` sizing: 26% of the screen's whole height within 150
    /// to 200 points, and 110 on a screen shorter than `compactHeight`. An accessibility text size
    /// steps the readout down a style and scrolls the screen, but leaves the mark its size.
    private func markSide(height: CGFloat) -> CGFloat {
        height < Self.compactHeight ? Self.compactMark : min(max(height * 0.26, Self.markMin), Self.markMax)
    }

    private static let compactMark: CGFloat = 110
    private static let markMin: CGFloat = 150
    private static let markMax: CGFloat = 200

    /// Today's sessions as a pill stating the day once (`n sessions · Xh Ym today`, the open interval
    /// included live), which opens 8 below into the ledger, a tile per session.
    private func sessions(scrollsInside: Bool) -> some View {
        VStack(spacing: Spacing.s) {
            Button {
                withAnimation(reduceMotion ? nil : .expand) { sessionsExpanded.toggle() }
            } label: {
                TimelineView(.periodic(from: .now, by: 1)) { context in
                    HStack(spacing: Spacing.s) {
                        Text(String(app: "\(ReportText.sessions(store.todaySessions.count)) · \(SessionText.short(todayTotal(at: context.date))) today"))
                            .font(AppFont.bodyMedium)
                        Image(systemName: sessionsExpanded ? "chevron.up" : "chevron.down")
                            .font(.system(size: chevronSize, weight: .medium))
                            .accessibilityHidden(true)
                    }
                }
                .foregroundStyle(Palette.inkMuted)
                .padding(.horizontal, Spacing.l)
                .padding(.vertical, Spacing.s)
                .frame(minHeight: Size.minTouchTarget)
                .background(Palette.paper200, in: Capsule())
                .contentShape(Capsule())
            }
            .buttonStyle(.pressed)
            .accessibilityIdentifier("todaySessions")
            .accessibilityHint(sessionsExpanded ? String(app: "Hide today's sessions") : String(app: "Show today's sessions"))
            if sessionsExpanded {
                // As tall as its rows up to the cap, the gap above it inside the cap, scrolling
                // inside itself past it in the one-viewport layout; in full when the whole screen
                // already scrolls. A scroll view takes every point it is offered, so it is given
                // its rows' measured height rather than a maximum.
                if scrollsInside {
                    ScrollView {
                        rows.onGeometryChange(for: CGFloat.self) { $0.size.height } action: { rowsHeight = $0 }
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .frame(height: min(rowsHeight, Self.sessionListMax - Spacing.s))
                    .transition(.opacity)
                } else {
                    rows.transition(.opacity)
                }
            }
        }
    }

    /// "Check in to Gym" for the shown habit, "Check out of Gym" for the running one, or the bare
    /// action while the habit is unnamed.
    private func actionLabel(running: Bool) -> String {
        if running {
            let name = (habits.active + habits.archived).first { $0.id == store.openSession?.habitId }?.name
            return name.map { String(app: "Check out of \($0)") } ?? String(app: "Check Out")
        }
        return habits.selected?.name.map { String(app: "Check in to \($0)") } ?? String(app: "Check In")
    }

    /// Android's `SESSION_LIST_MAX`: the opened list and the gap above it, four 40-point tiles whole
    /// and about half of a fifth, so the cut reads as more to scroll.
    private static let sessionListMax: CGFloat = 200

    /// A tile per session, Android's untitled `RowGroup`: the row 16 in from the tile's sides with 8
    /// above and below it, beyond the row's own 4, so one caption line makes a 40-point tile.
    private var rows: some View {
        let sessions = store.todaySessions
        return VStack(spacing: Spacing.xxs) {
            ForEach(Array(sessions.enumerated()), id: \.element.id) { index, session in
                SessionIntervalRow(session: session)
                    .padding(.horizontal, Spacing.l)
                    .padding(.vertical, Spacing.s)
                    .background(Palette.paper200, in: Corner.tile(first: index == 0, last: index == sessions.count - 1))
            }
        }
    }

    /// The day so far: every completed session, plus the open one's time to `date`.
    private func todayTotal(at date: Date) -> Int64 {
        store.todaySessions.reduce(Int64(0)) { sum, session in
            sum + (session.duration ?? max(Clock.nowMs(date) - session.startedAt, 0))
        }
    }

    /// The start/stop control, coloured by what it does: brass-fill to check in, ink to check out,
    /// animated across the switch so it reads as one control changing state. Never red.
    private var action: some View {
        let running = store.openSession != nil
        let colors = running ? Palette.stopAction : Palette.startAction
        return Button {
            gateFor = running ? .checkOut : .checkIn
        } label: {
            HStack(spacing: Spacing.m) {
                // An open door, hinged left to walk in and right to walk out, as Android's: mirrored for
                // the action, never for the reading direction, so it is held left to right.
                Image(systemName: running ? "door.right.hand.open" : "door.left.hand.open")
                    .font(.system(size: actionIconSize, weight: .semibold))
                    .environment(\.layoutDirection, .leftToRight)
                    .accessibilityHidden(true)
                Text(actionLabel(running: running))
                    .font(AppFont.actionLabel)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            .foregroundStyle(colors.label)
            .frame(maxWidth: .infinity, minHeight: Self.actionHeight)
            .background(colors.fill, in: Capsule())
            .contentShape(Capsule())
            .animation(reduceMotion ? nil : .spring(), value: running)
        }
        .buttonStyle(.pressed)
        .accessibilityIdentifier("sessionAction")
    }

    /// A habit reminder's tap, routed by the rows at the tap: an archived or unknown habit, or one
    /// already running, asks nothing; another habit running says so; otherwise the habit is shown and
    /// the gate opens for it.
    private func checkInFromReminder(_ habitId: String) {
        let habit = (habits.active + habits.archived).first { $0.id == habitId }
        route(TapRouting.shared.forHabit(habit: habit, runningHabitId: habits.runningHabitId), from: .nudge)
    }

    /// The widget's tap, routed by the rows at the tap, so a face drawn before a change cannot ask
    /// for the wrong thing.
    private func fromWidget() {
        route(TapRouting.shared.forWidget(active: habits.active, runningHabitId: habits.runningHabitId), from: .widget)
    }

    /// A habit picked in the widget's picker, routed as its reminder's tap would be.
    private func picked(_ habit: StoredHabit) {
        choosing = false
        route(TapRouting.shared.forHabit(habit: habit, runningHabitId: habits.runningHabitId), from: .widget)
    }

    private func route(_ outcome: TapOutcome, from source: StartSource) {
        if outcome is TapOutcomeCheckOut {
            if store.openSession != nil { gateFor = .checkOutFromWidget }
        } else if outcome is TapOutcomeChooseHabit {
            choosing = true
        } else if outcome is TapOutcomeRunningElsewhere {
            if let name = habits.running.map(HabitText.name) {
                failure = String(app: "You're checked in to \(name). Check out of it first.")
            } else {
                failure = String(app: "You're checked in to another habit. Check out of it first.")
            }
        } else if let checkIn = outcome as? TapOutcomeCheckIn {
            do {
                guard try habits.select(checkIn.habitId) else { return }
                try store.show(habitId: checkIn.habitId)
                failure = nil
                gateFor = source == .nudge ? .checkInFromReminder : .checkInFromWidget
            } catch {
                Diagnostics.record("CheckInView.route", error)
                failure = HabitText.saveFailed
            }
        }
    }

    private func write(_ action: GateAction) {
        Task { await writeAsking(action) }
    }

    /// The gated write, sync asked first. A refusal (a session open on another device, or a
    /// check-out sync could not route) writes nothing; `RefusalNotices` says why.
    private func writeAsking(_ action: GateAction) async {
        do {
            var closed: StoredSession?
            switch action {
            case .checkIn, .checkInFromReminder, .checkInFromWidget:
                switch try await store.checkIn(from: action.startSource ?? .inApp, asking: sync) {
                case .opened:
                    // A skipped tour asked nothing, so the first check-in asks, as Android's gate does.
                    Task { await NotificationAsk.ifUndetermined() }
                case .openElsewhere:
                    return
                default: break
                }
            case .checkOut: closed = try await store.checkOut(closedBy: .inApp, asking: sync)
            case .checkOutFromReminder: closed = try await store.checkOut(closedBy: .reminderNotification, asking: sync)
            case .checkOutFromActivity: closed = try await store.checkOut(closedBy: .timerNotification, asking: sync)
            case .checkOutFromWidget: closed = try await store.checkOut(closedBy: .widget, asking: sync)
            }
            if action.startSource == nil, closed == nil, store.openSession != nil { return }
            try habits.reload()
            // Every gated check-out celebrates, shown once the gate has gone (at once when it went
            // while sync was asked); a close that closed nothing (another closer got there first)
            // does not, and nor does the midnight close.
            if let closed {
                let day = try store.daySummary(habitId: closed.habitId, dateKey: closed.dateKey)
                let completed = CheckOutCompleted(
                    sessionMs: closed.duration ?? 0, dayTotalMs: day.totalMs, daySessionCount: day.count,
                    habitName: (habits.active + habits.archived).first { $0.id == closed.habitId }?.name,
                    raisedAt: Date()
                )
                if gateClosing { pendingCelebration = completed } else { celebration = completed }
            }
            failure = nil
        } catch {
            Diagnostics.record("CheckInView.write", error)
            failure = HabitText.saveFailed
        }
    }
}

/// A column whose fixed children take their own heights and whose `Weight`ed children share the
/// height left over in proportion to their weights, Compose's `Modifier.weight` in a `Column`.
private struct WeightedColumn: Layout {

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        let fixed = heights(subviews, width: width, offered: proposal.height).reduce(0, +)
        return CGSize(width: width, height: max(proposal.height ?? fixed, fixed))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let fixed = heights(subviews, width: bounds.width, offered: bounds.height)
        let free = max(bounds.height - fixed.reduce(0, +), 0)
        let weights = subviews.reduce(CGFloat(0)) { $0 + $1[Weight.self] }
        var y = bounds.minY
        for (index, subview) in subviews.enumerated() {
            let weight = subview[Weight.self]
            let height = weight > 0 ? free * weight / weights : fixed[index]
            subview.place(
                at: CGPoint(x: bounds.midX, y: y), anchor: .top,
                proposal: ProposedViewSize(width: bounds.width, height: height)
            )
            y += height
        }
    }

    /// Each fixed child's height at `width`, offered the column's whole height; zero for a weighted one.
    private func heights(_ subviews: Subviews, width: CGFloat, offered: CGFloat?) -> [CGFloat] {
        subviews.map {
            $0[Weight.self] > 0 ? 0 : $0.sizeThatFits(ProposedViewSize(width: width, height: offered)).height
        }
    }
}

/// A `WeightedColumn` child's share of the free height; zero for a child sized by its content.
private struct Weight: LayoutValueKey {
    static let defaultValue: CGFloat = 0
}
