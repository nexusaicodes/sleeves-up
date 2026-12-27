import Shared
import SwiftUI

extension View {
    /// A tab's top bar: the selected habit's name as the switcher, which opens the switcher's sheet
    /// (`habitSheets`). While a session runs it shows a lock and says why it will not open. Every
    /// habit's tab carries it. Setting `open` opens one of the sheets from elsewhere, as iOS Settings'
    /// link does the switcher's. A `title` stands in the switcher's place: Check-In's, while there is no
    /// habit to check in to.
    func habitSwitcher(
        _ habits: HabitStore, open: Binding<HabitDoor?> = .constant(nil), title: String? = nil
    ) -> some View {
        modifier(HabitSwitcher(habits: habits, open: open, title: title))
    }
}

private struct HabitSwitcher: ViewModifier {

    let habits: HabitStore
    @Binding var open: HabitDoor?
    let title: String?

    @State private var door: HabitDoor?
    @ScaledMetric(relativeTo: .subheadline) private var iconSize: CGFloat = Size.icon

    func body(content: Content) -> some View {
        content
            .toolbar {
                if title == nil { ToolbarItem(placement: .principal) { switcher } }
            }
            .navigationTitle(title ?? "")
            .navigationBarTitleDisplayMode(.inline)
            .habitSheets(habits, open: $door)
            .onChange(of: open?.id, initial: true) { _, _ in
                guard let asked = open else { return }
                open = nil
                door = asked
            }
    }

    private var switcher: some View {
        Button { door = .switcher } label: {
            HStack(spacing: Spacing.s) {
                Text(habits.selected.map(HabitText.name) ?? "").font(AppFont.titleLarge).lineLimit(1)
                // A down chevron: the title opens a choice, as a photo album's or an account's does.
                Image(systemName: habits.isLocked ? "lock" : "chevron.down")
                    .font(AppFont.bodyMedium)
                    .imageScale(.large)
                    .frame(width: iconSize, height: iconSize)
            }
            .opacity(habits.isLocked ? Opacity.muted : 1)
        }
        .accessibilityIdentifier("habitSwitcher")
        .accessibilityLabel("Habit: \(habits.selected.map(HabitText.name) ?? ""). Switch habit")
    }
}

/// The switcher's sheet: one outlined card of the active habits by
/// name alone (no times, as the widget's picker) and a last row, New habit; under the card, while any
/// habit is archived, Archived habits with their number. A habit's name shows it on every tab and its
/// three dots open its editor. The shown habit's whole row is filled as well as ticked. Nothing in it
/// ranks or totals them.
struct HabitSwitcherSheet: View {

    let habits: HabitStore
    let onPick: (StoredHabit) -> Void
    let onEdit: (StoredHabit) -> Void
    let onAdd: () -> Void
    let onArchived: () -> Void

    var body: some View {
        HabitDrawer("Habits") {
            HabitDrawerCard {
                ForEach(habits.active, id: \.id) { habit in
                    habitRow(habit, shown: habit.id == habits.selected?.id)
                    HabitDrawerDivider()
                }
                // Last, under the thumb: adding is one more row of the habits.
                Button(action: onAdd) {
                    HStack(spacing: Spacing.m) {
                        HabitDrawerIcon("plus")
                        Text("New habit").foregroundStyle(Palette.ink)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(Spacing.l)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.pressed)
                .accessibilityIdentifier("newHabit")
            }
            if !habits.archived.isEmpty { archivedLink }
        }
    }

    private func habitRow(_ habit: StoredHabit, shown: Bool) -> some View {
        HStack(spacing: 0) {
            Button {
                onPick(habit)
            } label: {
                HStack(spacing: Spacing.m) {
                    Text(HabitText.name(habit)).foregroundStyle(Palette.ink)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    // Held in place on every row, so every name has the same width to wrap in.
                    HabitDrawerIcon("checkmark.circle.fill").opacity(shown ? 1 : 0)
                }
                .padding([.leading, .vertical], Spacing.l)
                .padding(.trailing, Spacing.xs)
                .contentShape(Rectangle())
            }
            .buttonStyle(.pressed)
            // VoiceOver hears the tick as the selected trait, so the label stays the name alone.
            .accessibilityAddTraits(shown ? .isSelected : [])
            CircleIconButton("ellipsis", label: String(app: "Edit \(HabitText.name(habit))")) { onEdit(habit) }
                .padding(.trailing, Spacing.s)
                .accessibilityIdentifier("editHabit")
        }
        .background(shown ? Palette.paper200 : .clear)
    }

    /// Muted and only as wide as its words, so it stays quieter than the card.
    private var archivedLink: some View {
        Button(action: onArchived) {
            HStack(spacing: Spacing.s) {
                Image(systemName: "archivebox").imageScale(.large).accessibilityHidden(true)
                Text("Archived habits (\(habits.archived.count))")
            }
            .foregroundStyle(Palette.inkMuted)
            .padding(.horizontal, Spacing.l)
            .frame(minHeight: Size.minTouchTarget)
            .contentShape(Rectangle())
        }
        .buttonStyle(.pressed)
        .padding(.top, Spacing.s)
        .accessibilityIdentifier("archivedHabits")
    }
}
