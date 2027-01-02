import SwiftUI

/// A common habit, as the symbol and the word a screen about to name one shows for it: Android's
/// `HabitExample`. Activities, never targets: "Running", not "Run 5k", since a number would suggest a
/// habit is something to clear.
struct HabitExample: Hashable {
    let symbol: String
    let name: String

    static var all: [HabitExample] {
        [
            HabitExample(symbol: "figure.run", name: String(app: "Running")),
            HabitExample(symbol: "book", name: String(app: "Reading")),
            HabitExample(symbol: "figure.mind.and.body", name: String(app: "Meditation")),
            HabitExample(symbol: "guitars", name: String(app: "Guitar")),
            HabitExample(symbol: "dumbbell", name: String(app: "Gym")),
            HabitExample(symbol: "paintpalette", name: String(app: "Drawing")),
        ]
    }

    /// How long each example shows, Android's `EXAMPLE_DWELL_MS`.
    static let dwell: Duration = .milliseconds(1_800)
}

/// The example on show, advancing every `HabitExample.dwell`, handed to `content`: one source for the
/// symbol and the word, so a screen showing both cannot pair a runner with "Guitar". It holds on the
/// first example under Reduce Motion, since a cycle is motion whatever form it takes.
struct CyclingHabitExample<Content: View>: View {

    @ViewBuilder let content: (HabitExample) -> Content

    var body: some View { Cycling(HabitExample.all, content: content) }
}

/// One of `items` at a time, handed to `content` and moving on every `HabitExample.dwell`, round and
/// round; the first alone under Reduce Motion.
struct Cycling<Item, Content: View>: View {

    private let items: [Item]
    private let content: (Item) -> Content

    @State private var index = 0
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    init(_ items: [Item], @ViewBuilder content: @escaping (Item) -> Content) {
        self.items = items
        self.content = content
    }

    var body: some View {
        content(items[reduceMotion ? 0 : index % items.count])
            .task(id: reduceMotion) {
                guard !reduceMotion else { return }
                while !Task.isCancelled {
                    try? await Task.sleep(for: HabitExample.dwell)
                    if Task.isCancelled { return }
                    withAnimation(.crossfade) { index += 1 }
                }
            }
    }
}

/// An example's symbol at the hero size in ink, crossfading when the example changes, Android's
/// `HabitExampleIcon`.
struct HabitExampleIcon: View {
    let example: HabitExample

    var body: some View {
        ZStack {
            Image(systemName: example.symbol)
                .resizable()
                .scaledToFit()
                .foregroundStyle(Palette.ink)
                .id(example)
                .transition(.opacity)
        }
        .frame(width: Size.heroIcon, height: Size.heroIcon)
        .accessibilityHidden(true)
    }
}
