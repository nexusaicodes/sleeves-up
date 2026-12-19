import Shared
import SwiftUI

/// The first-run habit setup step. With a `habit`, the seed created unnamed, this asks for its name,
/// and the time its reminder comes around, before anything else is shown. With none, every habit has
/// been archived (`FirstRun.Setup.startOver`): under the same heading the line asks for a new habit,
/// and the page creates one. A time another active habit holds is refused, as in the editor; the
/// snooze length stays the default, set later in the editor. Above Continue sits at most one other
/// way in, a ghost with its label underlined (`link`): with `onSignIn` (a fresh install, in a build
/// with sync), signing in, which brings an account's habits (`JoinAccountView`); with `onRestore`,
/// the archived list, where restoring a habit opens the app. It steps aside while the keyboard is
/// up, so it never rises into the fields.
struct NameHabitView: View {

    let habits: HabitStore
    /// The unnamed habit to name; nil when starting over with none active.
    let habit: HabitRow?
    let settings: ReminderSettings
    /// Starts first run's sign-in; nil when it is not offered.
    var onSignIn: (() -> Void)?
    /// Opens the archived list; nil when it is not offered.
    var onRestore: (() -> Void)?

    @State private var name = ""
    @State private var reminderMinute = Int(NudgeSchedule.shared.DEFAULT_MINUTE)
    @State private var saveAttempted = false
    @State private var refused: NameProblem?
    @State private var failure: String?
    /// The entrance, 0 to 1: the step rises `Spacing.xxl` into place as it fades in over `crossfade`,
    /// the welcome tour's rising lines carried on into the step that follows them. Once per showing,
    /// and not at all under Reduce Motion.
    @State private var entrance: Double = 0
    /// The other way in's height with its 24 gap, kept clear at the content's foot; the last
    /// measured height holds while the door is hidden, so the fields hold still.
    @State private var otherWayInHeight: CGFloat = 0
    /// The on-screen keyboard is showing; a hardware keyboard never sets it.
    @State private var keyboardUp = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// Another active habit already holding the chosen time, reminders-off ones included.
    private var minuteProblem: String? {
        ReminderText.taken(minute: reminderMinute, active: habits.active, excluding: habit?.uuid, settings: settings)
    }

    /// Android's `NameHabitScreen` in the full-screen message's rhythm: the cycling habit example's
    /// icon, its top at the full-screen anchor as the tour's pages, so the page holds still whatever
    /// its line holds; 24 to the title, 16 to the line under it, 24 to the name field, "Name your
    /// habit" until typed into; then the time row centred as Android's time button, a taken time
    /// centred under it. Pinned below: the other way in, if any, 24 above the action, as the gate's
    /// Not now, over the content so the anchor never moves for it; the action 32 from the sides and
    /// 16 above the bottom inset.
    var body: some View {
        CyclingHabitExample { example in
            GeometryReader { proxy in
                VStack(spacing: 0) {
                    // Given its height first, so the anchor holds until the content outgrows the page.
                    Spacer(minLength: 0)
                        .frame(maxHeight: proxy.size.height * Size.fullScreenAnchor)
                        .layoutPriority(1)
                    HabitExampleIcon(example: example)
                    Text(String(app: "Let's begin"))
                        .font(AppFont.headlineSmall)
                        .foregroundStyle(Palette.ink)
                        .multilineTextAlignment(.center)
                        .padding(.top, Spacing.xl)
                    Text(habit == nil
                        ? String(app: "Set up a new habit that you want to build.")
                        : String(app: "Set up a habit that you want to build."))
                        .font(AppFont.bodyMedium)
                        .foregroundStyle(Palette.inkMuted)
                        .multilineTextAlignment(.center)
                        .padding(.top, Spacing.l)
                    VStack(alignment: .leading, spacing: Spacing.l) {
                        HabitNameField(
                            name: $name, saveAttempted: $saveAttempted, refused: $refused, titled: true
                        ) { typed in
                            HabitRules.shared.nameProblem(name: typed, activeHabits: habits.active, forId: habitId)
                        }
                        ReminderFields(
                            on: .constant(true), minute: $reminderMinute, snoozeMinutes: .constant(0),
                            showsToggle: false, showsSnooze: false, minuteProblem: minuteProblem
                        )
                        if let failure { Text(failure).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion) }
                    }
                    .padding(.top, Spacing.xl)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, Spacing.xxl)
                .padding(.bottom, otherWayInHeight)
                .frame(width: proxy.size.width, height: proxy.size.height)
            }
        }
        // The other way in floats over the content's foot rather than joining the inset, so the
        // anchor measures the same height whichever form the page takes; the content keeps clear of
        // it. It fades out while the keyboard is up, which carries the overlay up into the fields.
        .overlay(alignment: .bottom) {
            if (onSignIn != nil || onRestore != nil) && !keyboardUp {
                otherWayIn
                    .padding(.bottom, Spacing.xl)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
                        if height > 0 { otherWayInHeight = height }
                    }
                    .transition(.opacity)
            }
        }
        .animation(reduceMotion ? nil : .crossfade, value: keyboardUp)
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            keyboardUp = true
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            keyboardUp = false
        }
        .safeAreaInset(edge: .bottom) {
            Button(action: save) {
                Text("Continue").frame(maxWidth: .infinity)
            }
            .buttonStyle(.primary)
            .fullScreenActionPadding()
        }
        .readableWidth()
        .opacity(entrance)
        .offset(y: Spacing.xxl * (1 - entrance))
        .background(Palette.paper.ignoresSafeArea())
        .onAppear {
            guard entrance == 0 else { return }
            withAnimation(reduceMotion ? nil : .crossfade) { entrance = 1 }
        }
    }

    /// Signing in or restoring, the same underlined ghost; nothing for a page that offers neither.
    @ViewBuilder private var otherWayIn: some View {
        if let onSignIn {
            Button(String(app: "Already use Sleeves Up? Sign in"), action: onSignIn).buttonStyle(.link)
        } else if let onRestore {
            Button(String(app: "Restore habit"), action: onRestore).buttonStyle(.link)
        }
    }

    private var habitId: KotlinLong? { habit.map { KotlinLong(value: $0.id) } }

    private func save() {
        saveAttempted = true
        let typed = HabitRules.shared.nameProblem(name: name, activeHabits: habits.active, forId: habitId)
        guard refused == nil, typed == nil, minuteProblem == nil else { return }
        guard let habit else { return create() }
        do {
            // The time is stored first: the rename ends the naming step, and the replan it causes
            // must already read the chosen time.
            settings.setMinute(reminderMinute, for: habit.uuid)
            switch try habits.rename(habit.id, to: name) {
            case .saved: failure = nil
            case .rejected(let problem): refused = problem
            case .missing: failure = HabitText.saveFailed
            }
        } catch {
            failure = HabitText.saveFailed
        }
    }

    /// Starting over: a new habit, its time stored once it exists, as the Habits screen's editor does.
    private func create() {
        do {
            switch try habits.create(name: name) {
            case .saved:
                failure = nil
                // Created last, so it is the newest active habit.
                if let created = habits.active.max(by: { $0.id < $1.id }) {
                    settings.setMinute(reminderMinute, for: created.uuid)
                }
            case .rejected(let problem): refused = problem
            case .missing: failure = HabitText.saveFailed
            }
        } catch {
            failure = HabitText.saveFailed
        }
    }
}
