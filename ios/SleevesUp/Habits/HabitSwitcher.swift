import SwiftUI

extension View {
    /// A tab's top bar: the selected habit's name as the switcher, which opens the Habits screen.
    /// While a session runs it shows a lock and says why it will not open. Every tab carries it.
    /// Setting `open` opens the Habits screen from elsewhere, as iOS Settings' link does.
    func habitSwitcher(_ habits: HabitStore, open: Binding<Bool> = .constant(false)) -> some View {
        modifier(HabitSwitcher(habits: habits, open: open))
    }
}

private struct HabitSwitcher: ViewModifier {

    let habits: HabitStore
    @Binding var open: Bool

    @State private var showingHabits = false
    @State private var notice: String?

    func body(content: Content) -> some View {
        content
            .toolbar { ToolbarItem(placement: .principal) { switcher } }
            .navigationBarTitleDisplayMode(.inline)
            .navigationDestination(isPresented: $showingHabits) { HabitsView(habits: habits) }
            .onChange(of: open, initial: true) { _, asked in
                guard asked else { return }
                open = false
                openHabits()
            }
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

    private func openHabits() {
        if habits.isLocked {
            notice = HabitText.switchLocked(habits.selected)
        } else {
            notice = nil
            showingHabits = true
        }
    }

    private var switcher: some View {
        Button(action: openHabits) {
            HStack(spacing: 8) {
                Text(habits.selected.map(HabitText.name) ?? "").font(AppFont.titleLarge).lineLimit(1)
                Image(systemName: habits.isLocked ? "lock.fill" : "arrow.left.arrow.right").font(AppFont.bodySmall)
            }
            .opacity(habits.isLocked ? Opacity.muted : 1)
        }
        .accessibilityIdentifier("habitSwitcher")
        .accessibilityLabel("Habit: \(habits.selected.map(HabitText.name) ?? ""). Switch habit")
    }
}
