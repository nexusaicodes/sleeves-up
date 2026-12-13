import Shared
import SwiftUI

/// What moves above a typed line, Android's `TypedLineElement`: each a glimpse of something the app
/// really draws.
enum TypedLineElement {
    /// The History calendar's week filling in (`WeekGlimpse`).
    case week
    /// The habit reminder arriving (`ReminderGlimpse`).
    case reminder
    /// The presence check's brackets locking onto a face (`PresenceGlimpse`).
    case presence
}

/// One typed line and the element drawn above it, which plays while the line types.
struct TypedLine {
    let text: String
    let element: TypedLineElement
}

/// The welcome tour's pages, Android's `WelcomePages.tour`: the clip, then the typed page, when the
/// tour plays; the typed page alone when it stands still (Reduce Motion or VoiceOver), since the clip
/// says nothing in words and a still frame would only stand in the way of the lines.
enum WelcomeTour {

    enum Page: Equatable { case clip, typed }

    static func pages(playing: Bool) -> [Page] { playing ? [.clip, .typed] : [.typed] }

    /// What showing up builds, how habits remind, and what the presence check is for, in that order.
    /// Informational about the camera and asks for nothing: the gate's own disclosure comes before
    /// the camera is asked for. Last, so it leads straight into the naming step.
    static var lines: [TypedLine] {
        [
            TypedLine(text: String(app: "Showing up is what builds consistency"), element: .week),
            TypedLine(text: String(app: "You pick habits, we nudge daily"), element: .reminder),
            TypedLine(text: String(app: "The presence check keeps you honest"), element: .presence),
        ]
    }

    /// The shared timeline for `lines`, each counted in grapheme clusters (`String.count`), as
    /// Android counts them with `BreakIterator`, so an Arabic letter with its marks types as one.
    static func timeline(_ lines: [TypedLine]) -> TypingTimeline {
        TypingTimeline(letterCounts: lines.map { KotlinInt(int: Int32($0.text.count)) })
    }
}

/// The typed page's clock: the time it has played, counted only while it runs. A pause banks what has
/// played and a resume continues from it, so time spent away from the app never counts towards the page.
struct TypedClock: Equatable {
    /// What has played up to the last pause, in milliseconds.
    let bankedMs: Double
    /// When the page last resumed; nil while paused.
    let resumedAt: Date?

    var isRunning: Bool { resumedAt != nil }

    /// What has played by `now`.
    func elapsedMs(at now: Date) -> Double {
        guard let resumedAt else { return bankedMs }
        return bankedMs + max(now.timeIntervalSince(resumedAt) * 1000, 0)
    }

    /// Running from `now`, continuing from what has played; unchanged if already running.
    func resumed(at now: Date) -> TypedClock {
        isRunning ? self : TypedClock(bankedMs: bankedMs, resumedAt: now)
    }

    /// Held at what has played by `now`; unchanged if already paused.
    func paused(at now: Date) -> TypedClock {
        isRunning ? TypedClock(bankedMs: elapsedMs(at: now), resumedAt: nil) : self
    }

    /// Before the page has played at all.
    static let idle = TypedClock(bankedMs: 0, resumedAt: nil)
}

/// A line element's clock, Android's `GlimpseTime`: `elapsedMs` since its line began and how long the
/// line takes to type. `settled` is a clock long past every element's motion, which draws each at its
/// final frame.
struct GlimpseTime {
    let typingMs: Double
    let elapsedMs: Double

    var isSettled: Bool { elapsedMs >= Self.settled.elapsedMs }

    /// How far a step starting at `startMs` and lasting `durationMs` has run, 0 to 1, linear.
    func progress(_ startMs: Double, _ durationMs: Double) -> Double {
        min(max((elapsedMs - startMs) / durationMs, 0), 1)
    }

    static let settled = GlimpseTime(typingMs: 0, elapsedMs: 1e12)
}

/// The typed page's frame at `elapsedMs`, Android's `TypedLinesContent`: one line at a time,
/// start-aligned and centred down the page, under the element that goes with it. The line is laid
/// out whole and its untyped letters drawn clear, so the text never reflows as it grows, Arabic stays
/// joined while it types right to left, and the paragraph's height is fixed before a letter shows.
/// The element plays on the line's own clock and rises out with it, `Spacing.xxl`, fading.
struct TypedLinesContent: View {
    let lines: [TypedLine]
    let timeline: TypingTimeline
    let elapsedMs: Double

    var body: some View {
        let elapsed = Int64(elapsedMs)
        let frame = timeline.frameAt(elapsedMs: elapsed)
        let line = Int(frame.line)
        let risen = MotionCurve.fastOutSlowIn(Double(frame.rise))
        let time = GlimpseTime(
            typingMs: Double(timeline.typingMs(line: Int32(line))),
            elapsedMs: Double(timeline.lineElapsedAt(elapsedMs: elapsed))
        )
        VStack(alignment: .leading, spacing: Spacing.xl) {
            TypedLineGlimpse(element: lines[line].element, time: time)
            Text(Self.typed(lines[line].text, letters: Int(frame.letters)))
                .font(AppFont.displaySmall)
                .multilineTextAlignment(.leading)
                .frame(maxWidth: .infinity, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
        }
        .id(line)
        .offset(y: -Spacing.xxl * risen)
        .opacity(1 - risen)
        .padding(.horizontal, Spacing.xxl)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityHidden(true)
    }

    /// `text` with its first `letters` graphemes in ink and the rest clear.
    private static func typed(_ text: String, letters: Int) -> AttributedString {
        var string = AttributedString(text)
        string.foregroundColor = .clear
        let shown = min(max(letters, 0), text.count)
        let end = string.characters.index(string.startIndex, offsetBy: shown)
        string[string.startIndex..<end].foregroundColor = Palette.ink
        return string
    }
}

/// The typed page standing still, for Reduce Motion or VoiceOver, Android's `StillLinesContent`: every
/// line at once, stacked and readable in one pass, each under its element's settled frame, scrolling
/// where a large text size overflows the page.
struct StillLinesContent: View {
    let lines: [TypedLine]

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.xl) {
                    ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                        VStack(alignment: .leading, spacing: Spacing.xl) {
                            TypedLineGlimpse(element: line.element, time: .settled)
                            Text(line.text)
                                .font(AppFont.displaySmall)
                                .foregroundStyle(Palette.ink)
                                .multilineTextAlignment(.leading)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .padding(.horizontal, Spacing.xxl)
                .padding(.vertical, Spacing.xl)
                .frame(minHeight: proxy.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
    }
}

/// The element drawn above a typed line; decoration only, so VoiceOver passes over it.
private struct TypedLineGlimpse: View {
    let element: TypedLineElement
    let time: GlimpseTime

    var body: some View {
        Group {
            switch element {
            case .week: WeekGlimpse(time: time)
            case .reminder: ReminderGlimpse(time: time)
            case .presence: PresenceGlimpse(time: time)
            }
        }
        .accessibilityHidden(true)
    }
}
