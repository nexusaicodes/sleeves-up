import Shared
import SwiftUI

/// The first-run naming step. `habit`, the seed created unnamed, is asked its name, and the time its
/// reminder comes around, before anything else is shown. A time another active habit holds is
/// refused, as in the editor; the snooze length stays the default, set later in the editor. Above
/// Continue sits at most one other way in, a ghost with its label underlined (`link`): with
/// `onSignIn` (a fresh install, in a build with sync), signing in, which brings an account's habits
/// (`JoinAccountView`). It steps aside while the keyboard is up, so it never rises into the fields.
struct NameHabitView: View {

    let habits: HabitStore
    /// The unnamed habit to name.
    let habit: StoredHabit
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
    /// The other way in's height, kept clear at the content's foot; the last measured
    /// height holds while the door is hidden, so the fields hold still.
    @State private var otherWayInHeight: CGFloat = 0
    /// The on-screen keyboard is showing; a hardware keyboard never sets it.
    @State private var keyboardUp = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// Another active habit already holding `minute`, reminders-off ones included.
    private func taken(_ minute: Int) -> String? {
        ReminderText.taken(minute: minute, habits: habits, excluding: habit.id)
    }

    /// Android's `NameHabitScreen` in the full-screen message's rhythm: the cycling habit example's
    /// icon, its top at the full-screen anchor as the tour's pages, so the page holds still whatever
    /// its line holds; 24 to the title, 16 to the line under it, 24 to the name field, "Name your
    /// habit" until typed into; then the time button 12 below, a taken time centred under it. The page
    /// scrolls when its text outgrows it. Pinned below: the other way in, if any, 24 above the action,
    /// as the gate's Not now, over the content so the anchor never moves for it; the action 32 from the
    /// sides and 16 above the bottom inset.
    var body: some View {
        // The page scrolls in its own area above the action, clipped there, as sync's pages do.
        VStack(spacing: 0) {
            GeometryReader { proxy in
                ScrollView {
                    CyclingHabitExample { example in
                        message(example)
                            .padding(.top, proxy.size.height * Size.fullScreenAnchor)
                            .padding(.horizontal, Spacing.xxl)
                            .padding(.bottom, otherWayInHeight)
                            .frame(maxWidth: .infinity)
                    }
                }
                .scrollBounceBehavior(.basedOnSize)
                .clipped()
            }
            // The other way in floats over the content's foot rather than taking height from it, so the
            // anchor measures the same height whichever form the page takes; the content ends in room to
            // scroll clear of it. It is gone the moment the keyboard starts up, since a fade would ghost as
            // the page rises, and fades back in as the keyboard leaves.
            // The action's own 24 above it is the gap between the two.
            .overlay(alignment: .bottom) {
                if let onSignIn, !keyboardUp {
                    Button(String(app: "Sign in to sync"), action: onSignIn).buttonStyle(.link)
                        // On the page's paper, so fields scrolling under it at a large text size never
                        // show through.
                        .frame(maxWidth: .infinity)
                        .background(Palette.paper)
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height in
                            if height > 0 { otherWayInHeight = height }
                        }
                        .transition(.asymmetric(insertion: .opacity, removal: .identity))
                }
            }
            .animation(reduceMotion || keyboardUp ? nil : .crossfade, value: keyboardUp)
            Button(action: save) {
                Text("Continue").frame(maxWidth: .infinity)
            }
            .buttonStyle(.fullScreen)
            .fullScreenActionPadding()
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillShowNotification)) { _ in
            keyboardUp = true
        }
        .onReceive(NotificationCenter.default.publisher(for: UIResponder.keyboardWillHideNotification)) { _ in
            keyboardUp = false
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

    private func message(_ example: HabitExample) -> some View {
        VStack(spacing: 0) {
            HabitExampleIcon(example: example)
            Text(String(app: "Let's begin"))
                .font(AppFont.headlineSmall)
                .foregroundStyle(Palette.ink)
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
                .padding(.top, Spacing.xl)
            Text(String(app: "Set up a habit that you want to build."))
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.inkMuted)
                .multilineTextAlignment(.center)
                .padding(.top, Spacing.l)
            VStack(spacing: Spacing.m) {
                HabitNameField(
                    name: $name, saveAttempted: $saveAttempted, refused: $refused, titled: true
                ) { typed in
                    HabitRules.shared.nameProblem(name: typed, activeHabits: habits.active, forId: habit.id)
                }
                ReminderTimeButton(minute: $reminderMinute, taken: taken)
                if let failure {
                    Text(failure)
                        .font(AppFont.bodySmall)
                        .foregroundStyle(Palette.vermilion)
                        .multilineTextAlignment(.center)
                }
            }
            .padding(.top, Spacing.xl)
        }
    }

    private func save() {
        saveAttempted = true
        let typed = HabitRules.shared.nameProblem(name: name, activeHabits: habits.active, forId: habit.id)
        guard refused == nil, typed == nil, taken(reminderMinute) == nil else { return }
        do {
            switch try habits.name(habit.id, name, minute: reminderMinute) {
            case .saved: failure = nil
            case let .rejected(problem): refused = problem
            case let .timeTaken(holder): failure = ReminderText.taken(by: holder)
            case .missing: failure = HabitText.saveFailed
            }
        } catch {
            Diagnostics.record("HabitStore.name", error)
            failure = HabitText.saveFailed
        }
    }
}
