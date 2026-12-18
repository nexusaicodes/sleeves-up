import Shared
import SwiftUI

/// The first-run naming step: the seed habit is created unnamed, and this asks for its name, and the
/// time its reminder comes around, before anything else is shown. A time another active habit holds
/// is refused, as in the editor; the snooze length stays the default, set later in the editor.
/// With `onSignIn` (a fresh install, in a build with sync), a soft rule and "or" below the fields lead
/// to signing in instead, which brings an account's habits (`JoinAccountView`).
struct NameHabitView: View {

    let habits: HabitStore
    let habit: HabitRow
    let settings: ReminderSettings
    /// Starts first run's sign-in; nil when it is not offered.
    var onSignIn: (() -> Void)?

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
        ReminderText.taken(minute: reminderMinute, active: habits.active, excluding: habit.uuid, settings: settings)
    }

    /// Android's `NameHabitScreen` in the full-screen message's rhythm: the cycling habit example's
    /// icon, 24 to the title, 16 to the line under it, 24 to the name field, "Name your habit" until
    /// typed into; then the time row centred as Android's time button, a taken time centred under
    /// it, and the action 32 from the sides and 16 above the bottom inset.
    var body: some View {
        CyclingHabitExample { example in
            VStack(spacing: 0) {
                Spacer()
                HabitExampleIcon(example: example)
                Text("Let's begin")
                    .font(AppFont.headlineSmall)
                    .foregroundStyle(Palette.ink)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.xl)
                Text("Set up a habit that you want to build.")
                    .font(AppFont.bodyMedium)
                    .foregroundStyle(Palette.inkMuted)
                    .multilineTextAlignment(.center)
                    .padding(.top, Spacing.l)
                VStack(alignment: .leading, spacing: Spacing.l) {
                    HabitNameField(
                        name: $name, saveAttempted: $saveAttempted, refused: $refused, titled: true
                    ) { typed in
                        HabitRules.shared.nameProblem(name: typed, activeHabits: habits.active, forId: KotlinLong(value: habit.id))
                    }
                    .onSubmit(save)
                    ReminderFields(
                        on: .constant(true), minute: $reminderMinute, snoozeMinutes: .constant(0),
                        showsToggle: false, showsSnooze: false, minuteProblem: minuteProblem
                    )
                    if let failure { Text(failure).font(AppFont.bodySmall).foregroundStyle(Palette.vermilion) }
                }
                .padding(.top, Spacing.xl)
                if let onSignIn { signInInstead(onSignIn) }
                Spacer()
            }
            .padding(.horizontal, Spacing.xxl)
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

    /// A soft rule with "or" at its centre, then the quiet way in for someone who already has an account.
    private func signInInstead(_ onSignIn: @escaping () -> Void) -> some View {
        VStack(spacing: Spacing.s) {
            HStack(spacing: Spacing.m) {
                rule
                Text("or").font(AppFont.bodySmall).foregroundStyle(Palette.inkMuted)
                rule
            }
            Button("Already use Sleeves Up? Sign in", action: onSignIn).buttonStyle(.ghost)
        }
        .padding(.top, Spacing.xl)
    }

    private var rule: some View {
        Rectangle().fill(Palette.outline).frame(height: 1).opacity(Opacity.divider)
    }

    private func save() {
        saveAttempted = true
        let typed = HabitRules.shared.nameProblem(
            name: name, activeHabits: habits.active, forId: KotlinLong(value: habit.id)
        )
        guard refused == nil, typed == nil, minuteProblem == nil else { return }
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
}
