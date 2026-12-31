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
    /// Nil only when the reminder plan cannot be opened, which costs reminders and nothing else.
    @State private var habitReminders: HabitReminders?
    @State private var settings: SettingsStore?
    @State private var prompts = SeenPrompts()
    @State private var showWidgetPage = false
    @State private var openFailed = false
    /// Paid sync; nil only when it could not be opened (`AppSync.sharedOnDisk`).
    @State private var sync: AppSync?

    init() {
        Diagnostics.install(FailureStore.shared.keep)
        AppChrome.install()
        LinkKey.ensure()
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if let store, let habits, let history, let reports, let settings {
                    Group {
                        let step = firstRunStep(habits)
                        if step == .welcome {
                            WelcomeView { exit in
                                prompts.endWelcome(
                                    asksNotifications: FirstRun.shared.asksNotificationsAfter(exit: exit)
                                )
                            }
                        } else if step == .joinAccount, let sync {
                            JoinAccountView(model: sync.model)
                        } else if step == .nameHabit, let unnamed = habits.needingName {
                            NameHabitView(
                                habits: habits, habit: unnamed,
                                onSignIn: sync.flatMap { sync in
                                    habits.needingNameIsFresh ? { Task { await sync.model.startJoin() } } : nil
                                }
                            )
                        } else {
                            TabView(selection: $tab) {
                                CheckInView(
                                    store: store, habits: habits, taps: delegate.taps,
                                    onCelebrationEnded: { Task { await offerWidgetPage(store, habits) } },
                                    sync: sync?.sessions ?? NoSync()
                                )
                                    .environment(settings)
                                    .tabItem { tabLabel("Check In", "clock") }
                                    .tag(Tab.checkIn)
                                HistoryView(history: history, habits: habits)
                                    .environment(settings)
                                    .tabItem { tabLabel("History", "calendar") }
                                    .tag(Tab.history)
                                ReportsView(reports: reports, habits: habits)
                                    .environment(settings)
                                    .tabItem { tabLabel("Reports", "chart.bar") }
                                    .tag(Tab.reports)
                                SettingsView(habits: habits, sync: sync)
                                    .environment(settings)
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
                            .onChange(of: habits.active.map(\.name)) {
                                recorded("SessionStore.refresh") { try store.refresh() }
                            }
                        }
                    }
                    // On the group rather than the tab view, so a habit named on the naming page still
                    // replans and redraws while no tab is drawn.
                    // Whatever the plan reads: the open session, today's sessions, the habits.
                    .onChange(of: PlanInputs(store, habits, settings)) { replanReminders() }
                    // The widget reads the habits' names and the open session.
                    .onChange(of: WidgetInputs(store, habits), initial: true) { WidgetRedraw.ask() }
                    .task(id: store.openSession?.id) { await closeAtBoundary(store, habits, history, reports) }
                    .task { await followMidnight(store, habits, history, reports) }
                    .onChange(of: habits.selected?.id) { _, id in
                        if let id {
                            recorded("SessionStore.show") { try store.show(habitId: id) }
                            recorded("HistoryStore.show") { try history.show(habitId: id) }
                            recorded("ReportsStore.show") { try reports.show(habitId: id) }
                        }
                    }
                    // An archive or a restore of the habit shown moves where its counting ends.
                    .onChange(of: habits.selected?.archivedAt) {
                        recorded("HistoryStore.reload") { try history.reload() }
                        recorded("ReportsStore.reload") { try reports.reload() }
                    }
                } else if openFailed {
                    RecordFailedView(onRetry: open)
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
            // A record that would not open is tried again on each return.
            if phase == .active, openFailed { open() }
            if phase == .active, let store, let habits, let history, let reports {
                refreshRecorded(store, habits, history, reports)
                sync?.cameToFront()
                Task { await offerWidgetPage(store, habits) }
            }
            if phase == .background { BackgroundRefresh.schedule() }
        }
    }

    private enum Tab: Hashable {
        case checkIn, history, reports, settings
    }

    /// Which first-run step is owed, by the shared `FirstRun`: the tour, an account join begun from
    /// the naming step, the naming step for a habit with no name, then the launch-time notification
    /// ask over the app.
    private func firstRunStep(_ habits: HabitStore) -> FirstRun.Step {
        FirstRun.shared.step(
            seenWelcome: prompts.welcomeSeen,
            habitOwed: KotlinBoolean(bool: habits.needingName != nil),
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
                let placed = recorded("WidgetCenter.getCurrentConfigurations") { try result.get() }
                continuation.resume(returning: placed?.contains { $0.kind == WidgetFace.kind } ?? false)
            }
        }
        if placed {
            prompts.markWidgetPageSeen()
            return
        }
        guard let checkedOut = recorded("SessionStore.hasUserCheckOut", { try store.hasUserCheckOut() }) else { return }
        showWidgetPage = FirstRun.shared.widgetPageOwed(
            seenWidgetPage: prompts.widgetPageSeen, checkedOut: checkedOut, widgetPlaced: false
        )
    }

    /// Opens the record and closes a forgotten session before the first screen is drawn. Does nothing
    /// once it is open, so a failed open can be tried again (`RecordFailedView`).
    private func open() {
        guard store == nil else { return }
        do {
            let stores = try RecordStores.sharedOnDisk()
            let openedHabits = HabitStore(stores: stores)
            let openedStore = SessionStore(stores: stores, reminders: SessionReminders(), activity: SessionActivity())
            let openedHistory = HistoryStore(database: stores.database)
            let openedReports = ReportsStore(database: stores.database)
            habitReminders = recorded("ReminderPlan.open") { try ReminderPlan.sharedOnDisk() }
                .map { HabitReminders(stores: stores, plan: $0) }
            try refresh(openedStore, openedHabits, openedHistory, openedReports)
            sync = AppSync.sharedOnDisk()
            sync?.onApplied = { refreshRecorded(openedStore, openedHabits, openedHistory, openedReports) }
            sync?.cameToFront()
            settings = stores.settings
            habits = openedHabits
            store = openedStore
            history = openedHistory
            reports = openedReports
            openFailed = false
        } catch {
            Diagnostics.record("SleevesUpApp.open", error)
            openFailed = true
        }
    }

    /// Closes a forgotten session, then reads the habits (whose lock that close may have lifted)
    /// and shows the selected one on every tab. Every step runs even when one before it fails, so
    /// one unreadable tab leaves the others current; the first failure is rethrown, any after it recorded.
    private func refresh(
        _ store: SessionStore, _ habits: HabitStore, _ history: HistoryStore, _ reports: ReportsStore
    ) throws {
        var firstError: Error?
        func step(_ place: String, _ read: () throws -> Void) {
            do {
                try read()
            } catch {
                if firstError == nil { firstError = error } else { Diagnostics.record(place, error) }
            }
        }
        step("SessionStore.refresh") { try store.refresh() }
        step("HabitStore.reload") { try habits.reload() }
        if let id = habits.selected?.id {
            step("SessionStore.show") { try store.show(habitId: id) }
            step("HistoryStore.show") { try history.show(habitId: id) }
            step("ReportsStore.show") { try reports.show(habitId: id) }
        }
        step("HistoryStore.reload") { try history.reload() }
        step("ReportsStore.reload") { try reports.reload() }
        replanReminders()
        if let firstError { throw firstError }
    }

    /// `refresh` once the app is open, where each screen says its own failed read.
    private func refreshRecorded(
        _ store: SessionStore, _ habits: HabitStore, _ history: HistoryStore, _ reports: ReportsStore
    ) {
        recorded("SleevesUpApp.refresh") { try refresh(store, habits, history, reports) }
    }

    /// A failed replan leaves the previous plan scheduled, which is still the best answer it has.
    /// The next background refresh is asked for at the cut the replan stored.
    private func replanReminders() {
        recorded("HabitReminders.replan") { try habitReminders?.replan() }
        BackgroundRefresh.schedule()
    }

    /// What the widget's face reads, so any change to it redraws the widget.
    private struct WidgetInputs: Equatable {
        let openSessionId: String?
        let habits: [String]

        @MainActor
        init(_ store: SessionStore, _ habits: HabitStore) {
            openSessionId = store.openSession?.id
            self.habits = habits.active.map { "\($0.id):\($0.name ?? "")" }
        }
    }

    /// What the reminder plan depends on, so any change to it replans.
    private struct PlanInputs: Equatable {
        let openSessionId: String?
        let todaySessions: Int
        let habits: [String]
        let settingsRevision: Int

        @MainActor
        init(_ store: SessionStore, _ habits: HabitStore, _ settings: SettingsStore) {
            openSessionId = store.openSession?.id
            todaySessions = store.todaySessions.count
            self.habits = habits.active.map { "\($0.id):\($0.name ?? ""):\($0.reminderMinute):\($0.snoozeMinutes)" }
            settingsRevision = settings.revision
        }
    }

    /// While the app is open over a session's midnight, closes it there rather than drawing a past
    /// day's session as running. A sleep stalls in the background; the refresh on return covers it.
    private func closeAtBoundary(
        _ store: SessionStore, _ habits: HabitStore, _ history: HistoryStore, _ reports: ReportsStore
    ) async {
        guard let open = store.openSession else { return }
        let waitMs = open.dayBoundary - Clock.nowMs(Date())
        if waitMs > 0 {
            try? await Task.sleep(for: .milliseconds(waitMs))
        }
        if !Task.isCancelled { refreshRecorded(store, habits, history, reports) }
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
                refreshRecorded(store, habits, history, reports)
            }
        }
    }

    /// A tab's item in the outlined glyph Android's tabs draw: the tab bar swaps in a symbol's
    /// `.fill` variant unless told not to.
    private func tabLabel(_ title: LocalizedStringKey, _ symbol: String) -> some View {
        Label(title, systemImage: symbol).environment(\.symbolVariants, .none)
    }
}
