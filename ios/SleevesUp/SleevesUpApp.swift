import Shared
import SwiftUI
import UserNotifications
import WidgetKit

@main
struct SleevesUpApp: App {

    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @Environment(\.scenePhase) private var scenePhase
    @State private var tab = Tab.checkIn
    @State private var store: SessionStore?
    @State private var habits: HabitStore?
    @State private var history: HistoryStore?
    @State private var reports: ReportsStore?
    /// Nil only when the reminder ledger cannot be opened, which costs reminders and nothing else.
    @State private var habitReminders: HabitReminders?
    @State private var reminderSettings = ReminderSettings()
    @State private var prompts = SeenPrompts()
    @State private var showWidgetPage = false
    @State private var openFailed = false
    /// The archived list pushed over the setup page when no habit is active, and its notices.
    @State private var showingArchived = false
    @State private var archivedNotice: String?
    /// Paid sync; nil only when it could not be opened (`AppSync.open`).
    @State private var sync: AppSync?

    init() {
        AppChrome.install()
        LinkKey.ensure()
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if let store, let habits, let history, let reports {
                    Group {
                        let step = firstRunStep(habits)
                        if step == .welcome {
                            WelcomeView { exit in
                                prompts.endWelcome(asksNotifications: FirstRun.shared.asksNotificationsAfter(exit: exit))
                            }
                        } else if step == .joinAccount, let sync {
                            JoinAccountView(model: sync.model)
                        } else if step == .nameHabit, let unnamed = habits.needingName {
                            NameHabitView(
                                habits: habits, habit: unnamed, settings: reminderSettings,
                                onSignIn: sync.flatMap { sync in
                                    habits.needingNameIsFresh ? { Task { await sync.model.startJoin() } } : nil
                                }
                            )
                        } else if step == .nameHabit {
                            // Starting over with no habit active: the archived list is pushed over the
                            // page, and restoring a habit leaves the step, opening the app on Check-In
                            // with that habit (the selection's, by `HabitWrites.takesSelection`).
                            NavigationStack {
                                NameHabitView(
                                    habits: habits, habit: nil, settings: reminderSettings,
                                    onRestore: habits.archived.isEmpty ? nil : { showingArchived = true }
                                )
                                .toolbar(.hidden, for: .navigationBar)
                                .navigationDestination(isPresented: $showingArchived) {
                                    ArchivedHabitsView(habits: habits, notice: $archivedNotice) { tab = .checkIn }
                                        .environment(reminderSettings)
                                }
                            }
                            .onDisappear { showingArchived = false }
                        } else {
                            TabView(selection: $tab) {
                                CheckInView(
                                    store: store, habits: habits, taps: delegate.taps,
                                    onCelebrationEnded: { Task { await offerWidgetPage(store, habits) } },
                                    sync: sync?.sessions ?? NoSync()
                                )
                                    .environment(reminderSettings)
                                    .tabItem { tabLabel("Check In", "clock") }
                                    .tag(Tab.checkIn)
                                HistoryView(history: history, habits: habits)
                                    .environment(reminderSettings)
                                    .tabItem { tabLabel("History", "calendar") }
                                    .tag(Tab.history)
                                ReportsView(reports: reports, habits: habits)
                                    .environment(reminderSettings)
                                    .tabItem { tabLabel("Reports", "chart.bar") }
                                    .tag(Tab.reports)
                                SettingsView(habits: habits, sync: sync)
                                    .environment(reminderSettings)
                                    .tabItem { tabLabel("Settings", "gearshape") }
                                    .tag(Tab.settings)
                            }
                            .environment(prompts)
                            // A notification's request is acted on from Check-In.
                            .onChange(of: delegate.taps.pending, initial: true) { _, pending in
                                if pending != nil { tab = .checkIn }
                            }
                            .task { BackgroundRefresh.schedule() }
                            .task(id: step == .askNotifications) {
                                if step == .askNotifications {
                                    await NotificationAsk.ifUndetermined()
                                    prompts.markNotificationsAsked()
                                }
                            }
                            .task { await offerWidgetPage(store, habits) }
                            .sheet(isPresented: $showWidgetPage, onDismiss: prompts.markWidgetPageSeen) {
                                WidgetPageView { showWidgetPage = false }
                            }
                            // A rename of the running habit reaches its Live Activity.
                            .onChange(of: habits.active.map(\.name)) { try? store.refresh() }
                        }
                    }
                    // On the group rather than the tab view, so an archive that empties the habits, or a
                    // habit made on the setup page, still replans and redraws while no tab is drawn.
                    // Whatever the plan reads: the open session, today's sessions, the habits.
                    .onChange(of: PlanInputs(store, habits, reminderSettings)) { replanReminders() }
                    // The widget reads the habits' names and the open session.
                    .onChange(of: WidgetInputs(store, habits), initial: true) { WidgetRedraw.ask() }
                    .task(id: store.openSession?.id) { await closeAtBoundary(store, habits, history, reports) }
                    .task { await followMidnight(store, habits, history, reports) }
                    .onChange(of: habits.selected?.id) { _, id in
                        if let id {
                            try? store.show(habitId: id)
                            try? history.show(habitId: id)
                            try? reports.show(habitId: id)
                        }
                    }
                } else if openFailed {
                    Text("Sleeves Up couldn't open its record.").padding(Spacing.l)
                }
            }
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.ink)
            .tint(Palette.ink)
            .background(Palette.paper.ignoresSafeArea())
            .environment(\.locale, AppLocale.current)
            .onReceive(NotificationCenter.default.publisher(for: UIContentSizeCategory.didChangeNotification)) { _ in
                AppChrome.refreshLiveBars()
            }
            .onAppear { KeyboardDismiss.installOnWindows() }
            .onReceive(NotificationCenter.default.publisher(for: UIWindow.didBecomeKeyNotification)) { note in
                if let window = note.object as? UIWindow { KeyboardDismiss.install(on: window) }
            }
            .task { open() }
            .onOpenURL { url in
                // Any app can open the scheme; only this install's widget and Live Activity sign it.
                guard let link = LinkKey.verified(url) else { return }
                if link == SessionActivityLink.checkOut { delegate.taps.receive(.checkOutFromActivity) }
                if link == WidgetFace.tap { delegate.taps.receive(.widget) }
            }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { delegate.taps.expireIfStale(nowMs: Clock.nowMs(Date())) }
            if phase == .active, let store, let habits, let history, let reports {
                try? refresh(store, habits, history, reports)
                sync?.sessions.syncSoon()
                Task { await offerWidgetPage(store, habits) }
            }
            if phase == .background { BackgroundRefresh.schedule() }
        }
    }

    private enum Tab: Hashable {
        case checkIn, history, reports, settings
    }

    /// Which first-run step is owed, by the shared `FirstRun`: the tour, an account join begun from
    /// the naming step, the habit setup step (a habit to name, or none active), then the launch-time
    /// notification ask over the app.
    private func firstRunStep(_ habits: HabitStore) -> FirstRun.Step {
        let setup = FirstRun.shared.setupKind(unnamed: habits.needingName != nil, activeCount: Int32(habits.active.count))
        return FirstRun.shared.step(
            seenWelcome: prompts.welcomeSeen,
            habitOwed: KotlinBoolean(bool: setup != nil),
            askedNotifications: prompts.notificationsAsked,
            joiningAccount: KotlinBoolean(bool: sync?.model.joining ?? false)
        )
    }

    /// Shows the widget page when the shared `FirstRun.widgetPageOwed` says so: once a check-out's
    /// celebration has gone, so the first check-out is followed by it, and as the app comes to the
    /// front, for a first check-out whose celebration was never seen out; never over a tap's gate or
    /// picker. Finding the widget placed marks the page seen, ending the question.
    private func offerWidgetPage(_ store: SessionStore, _ habits: HabitStore) async {
        guard prompts.welcomeSeen, !prompts.widgetPageSeen, !showWidgetPage,
              firstRunStep(habits) == .none, delegate.taps.pending == nil
        else { return }
        let placed = await withCheckedContinuation { continuation in
            WidgetCenter.shared.getCurrentConfigurations { result in
                continuation.resume(returning: (try? result.get())?.contains { $0.kind == WidgetFace.kind } ?? false)
            }
        }
        if placed {
            prompts.markWidgetPageSeen()
            return
        }
        guard let checkedOut = try? store.hasUserCheckOut() else { return }
        showWidgetPage = FirstRun.shared.widgetPageOwed(
            seenWidgetPage: prompts.widgetPageSeen, checkedOut: checkedOut, widgetPlaced: false
        )
    }

    /// Opens the record and closes a forgotten session before the first screen is drawn.
    private func open() {
        guard store == nil else { return }
        do {
            let database = try RecordDatabase.sharedOnDisk()
            let openedHabits = HabitStore(database: database)
            let openedStore = SessionStore(database: database, reminders: SessionReminders(), activity: SessionActivity())
            let openedHistory = HistoryStore(database: database)
            let openedReports = ReportsStore(database: database)
            habitReminders = (try? NudgeLedger.sharedOnDisk()).map {
                HabitReminders(record: database, ledger: $0, settings: reminderSettings)
            }
            try refresh(openedStore, openedHabits, openedHistory, openedReports)
            sync = AppSync.open(database: database, sessions: openedStore, settings: reminderSettings) {
                try? refresh(openedStore, openedHabits, openedHistory, openedReports)
            }
            PushPings.live = sync
            habits = openedHabits
            store = openedStore
            history = openedHistory
            reports = openedReports
        } catch {
            openFailed = true
        }
    }

    /// Closes a forgotten session, then reads the habits (whose lock that close may have lifted)
    /// and shows the selected one on every tab. Every step runs even when one before it fails, so
    /// one unreadable tab leaves the others current, and the first failure is rethrown.
    private func refresh(
        _ store: SessionStore, _ habits: HabitStore, _ history: HistoryStore, _ reports: ReportsStore
    ) throws {
        var firstError: Error?
        func step(_ read: () throws -> Void) {
            do { try read() } catch { firstError = firstError ?? error }
        }
        step { try store.refresh() }
        step { try habits.reload() }
        if let id = habits.selected?.id {
            step { try store.show(habitId: id) }
            step { try history.show(habitId: id) }
            step { try reports.show(habitId: id) }
        }
        step { try history.reload() }
        step { try reports.reload() }
        replanReminders()
        if let firstError { throw firstError }
    }

    /// A failed replan leaves the previous plan scheduled, which is still the best answer it has.
    /// The next background refresh is asked for at the cut the replan stored.
    private func replanReminders() {
        _ = try? habitReminders?.replan()
        BackgroundRefresh.schedule()
    }

    /// What the widget's face reads, so any change to it redraws the widget.
    private struct WidgetInputs: Equatable {
        let openSessionId: Int64?
        let habits: [String]

        @MainActor
        init(_ store: SessionStore, _ habits: HabitStore) {
            openSessionId = store.openSession?.id
            self.habits = habits.active.map { "\($0.id):\($0.name ?? "")" }
        }
    }

    /// What the reminder plan depends on, so any change to it replans.
    private struct PlanInputs: Equatable {
        let openSessionId: Int64?
        let todaySessions: Int
        let habits: [String]
        let settingsRevision: Int

        @MainActor
        init(_ store: SessionStore, _ habits: HabitStore, _ settings: ReminderSettings) {
            openSessionId = store.openSession?.id
            todaySessions = store.todaySessions.count
            self.habits = habits.active.map { "\($0.uuid):\($0.name ?? "")" }
            settingsRevision = settings.revision
        }
    }

    /// While the app is open over a session's midnight, closes it there rather than drawing a past
    /// day's session as running. A sleep stalls in the background; the refresh on return covers it.
    private func closeAtBoundary(
        _ store: SessionStore, _ habits: HabitStore, _ history: HistoryStore, _ reports: ReportsStore
    ) async {
        guard let open = store.openSession else { return }
        let waitMs = store.dayBoundary(of: open) - Clock.nowMs(Date())
        if waitMs > 0 {
            try? await Task.sleep(for: .milliseconds(waitMs))
        }
        if !Task.isCancelled { try? refresh(store, habits, history, reports) }
    }

    /// While the app is open, re-reads every tab when the day changes, so today's list and the
    /// calendar's today roll over at midnight. `DayClock` caps each wait, since a sleep stalls in the
    /// background and the zone can change; the refresh on return covers the rest.
    private func followMidnight(
        _ store: SessionStore, _ habits: HabitStore, _ history: HistoryStore, _ reports: ReportsStore
    ) async {
        var day = Clock.dateKey(Date(), in: .current)
        while !Task.isCancelled {
            let waitMs = DayClock.shared.millisUntilNextMidnight(
                nowMs: Clock.nowMs(Date()), zone: Clock.kotlinZone(.current)
            )
            try? await Task.sleep(for: .milliseconds(max(waitMs, 1)))
            let next = Clock.dateKey(Date(), in: .current)
            if next != day, !Task.isCancelled {
                day = next
                try? refresh(store, habits, history, reports)
            }
        }
    }

    /// A tab's item in the outlined glyph Android's tabs draw: the tab bar swaps in a symbol's
    /// `.fill` variant unless told not to.
    private func tabLabel(_ title: LocalizedStringKey, _ symbol: String) -> some View {
        Label(title, systemImage: symbol).environment(\.symbolVariants, .none)
    }
}
