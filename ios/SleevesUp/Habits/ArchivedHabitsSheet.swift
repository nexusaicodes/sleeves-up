import Shared
import SwiftUI

/// The archived habits in the switcher's own card, each a name with a restore button, over a note that
/// they keep their records. Reached from the switcher's sheet, and from Check-In while every habit is
/// archived. `onRestore` closes the sheet before it restores, so the toast saying what came of it is
/// never under the sheet.
struct ArchivedHabitsSheet: View {

    let habits: HabitStore
    let onRestore: (StoredHabit) -> Void

    var body: some View {
        HabitDrawer("Archived habits") {
            HabitDrawerCard {
                ForEach(habits.archived, id: \.id) { habit in
                    if habit.id != habits.archived.first?.id { HabitDrawerDivider() }
                    HStack(spacing: 0) {
                        Text(HabitText.name(habit)).foregroundStyle(Palette.ink)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .padding([.leading, .vertical], Spacing.l)
                        CircleIconButton(
                            "arrow.uturn.backward", label: String(app: "Restore \(HabitText.name(habit))")
                        ) {
                            onRestore(habit)
                        }
                        .padding(.trailing, Spacing.s)
                        .accessibilityIdentifier("restoreArchived")
                    }
                    // As tall as the switcher's rows, whose tick gives them their height.
                    .frame(minHeight: Size.icon + 2 * Spacing.l)
                }
            }
            Text("Archived habits keep their records and send no reminders.")
                .font(AppFont.bodySmall)
                .foregroundStyle(Palette.inkMuted)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, Spacing.l)
                .padding(.top, Spacing.s)
        }
    }
}
