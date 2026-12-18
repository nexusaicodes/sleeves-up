import Shared
import SwiftUI

/// The first-run habit setup step. With a `habit`, the seed created unnamed, this asks for its name,
/// and the time its reminder comes around, before anything else is shown. With none, every habit has
/// been archived (`FirstRun.Setup.startOver`): under the same heading the line asks for a new habit,
/// and the page creates one. A time another active habit holds is refused, as in the editor; the snooze length
/// stays the default, set later in the editor. Below the fields a soft rule and "or" lead to at most
/// one other way in: with `onSignIn` (a fresh install, in a build with sync), signing in, which brings
/// an account's habits (`JoinAccountView`), as a quiet ghost; with `onRestore`, the archived list,
/// where restoring a habit opens the app, outlined as the editor's Archive.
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
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// Another active habit already holding the chosen time, reminders-off ones included.
    private var minuteProblem: String? {
        ReminderText.taken(minute: reminderMinute, active: habits.active, excluding: habit?.uuid, settings: settings)
    }

    /// Android's `NameHabitScreen` in the full-screen message's rhythm: the cycling habit example's
    /// icon, its top at the full-screen anchor as the tour's pages, so the page holds still whatever
    /// its line and other way in hold; 24 to the title, 16 to the line under it, 24 to the name field, "Name your habit" until
    /// typed into; then the time row centred as Android's time button, a taken time centred under
    /// it, and the action 32 from the sides and 16 above the bottom inset.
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
                        .onSubmit(save)
                        ReminderFields(
                            on: .constant(true), minute: $reminderMinute, snoozeMinutes: .constant(0),
                            showsToggle: false, showsSnooze: false, minuteProblem: minuteProblem
                        )
                        if let failure { Text(failure).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion) }
                    }
                    .padding(.top, Spacing.xl)
                    if let onSignIn {
                        otherWayIn(String(app: "Already use Sleeves Up? Sign in"), .ghost, onSignIn)
                    } else if let onRestore {
                        otherWayIn(String(app: "Restore habit"), .tertiary, onRestore)
                    }
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, Spacing.xxl)
                .frame(width: proxy.size.width, height: proxy.size.height)
            }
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

    /// A soft rule with "or" at its centre, then a way in other than the habit above: signing in for
    /// someone who already has an account, or restoring an archived habit, in the style given.
    private func otherWayIn(
        _ title: String, _ style: AppButtonStyle, _ action: @escaping () -> Void
    ) -> some View {
        VStack(spacing: Spacing.s) {
            HStack(spacing: Spacing.m) {
                rule
                Text("or").font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                rule
            }
            Button(title, action: action).buttonStyle(style)
        }
        .padding(.top, Spacing.xl)
    }

    private var rule: some View {
        Rectangle().fill(Palette.outline).frame(height: 1).opacity(Opacity.divider)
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
