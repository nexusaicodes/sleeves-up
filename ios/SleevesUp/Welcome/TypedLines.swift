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
            TypedLine(text: String(app: "Presence check keeps you honest"), element: .presence),
        ]
    }

    /// The shared stage for `lines`, whose timeline the page plays, each line counted in grapheme
    /// clusters (`String.count`), as Android counts them with `BreakIterator`, so an Arabic letter
    /// with its marks types as one.
    static func stage(_ lines: [TypedLine]) -> GlimpseStage {
        GlimpseStage(letterCounts: lines.map { KotlinInt(int: Int32($0.text.count)) })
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

/// The presence glimpse's clock, Android's `GlimpseTime`: `elapsedMs` since the check began, and
/// `lockAtMs`, where on it the brackets turn brass. `settled` is a clock long past every step, which
/// draws the check at its final frame.
struct GlimpseTime {
    let lockAtMs: Double
    let elapsedMs: Double

    /// How far a step starting at `startMs` and lasting `durationMs` has run, 0 to 1, linear.
    func progress(_ startMs: Double, _ durationMs: Double) -> Double {
        min(max((elapsedMs - startMs) / durationMs, 0), 1)
    }

    static let settled = GlimpseTime(lockAtMs: 0, elapsedMs: 1e12)
}

/// The typed page's frame at `elapsedMs`, Android's `TypedLinesContent`: the stage above, its one
/// element playing through the page (`GlimpseStage`), and below it one line at a time, start-aligned,
/// the two centred down the page. The stage always holds all three glimpses, the ones not playing
/// drawn clear, so it stands as tall as the tallest at any text size, each standing on its floor so
/// every line sits the same gap below its glimpse; the line's slot holds all three
/// lines, the untyped ones clear, so it stands as tall as the longest. Neither moves between lines, so
/// the line types on one spot, its breaks balanced (`BalancedLines`).
///
/// Each line is laid out whole and its untyped letters drawn clear, so the text never reflows as it
/// grows, Arabic stays joined while it types right to left, and the paragraph's height is fixed before
/// a letter shows. The line rises out alone, `Spacing.xxl`, fading; the stage moves on its own, and
/// leaves only with the last line.
struct TypedLinesContent: View {
    let lines: [TypedLine]
    let stage: GlimpseStage
    let elapsedMs: Double

    var body: some View {
        let elapsed = Int64(elapsedMs)
        let timeline = stage.timeline
        let frame = timeline.frameAt(elapsedMs: elapsed)
        let line = Int(frame.line)
        let risen = MotionCurve.fastOutSlowIn(Double(frame.rise))
        let ending = line == Int(timeline.lastLine) ? risen : 0
        VStack(alignment: .leading, spacing: Spacing.xl) {
            ZStack(alignment: .bottom) {
                ForEach(Array(lines.enumerated()), id: \.offset) { _, typed in
                    switch typed.element {
                    case .week: WeekGlimpse(frame: stage.week(elapsedMs: elapsed))
                    case .reminder: ReminderGlimpse(frame: stage.card(elapsedMs: elapsed))
                    case .presence: PresenceGlimpse(frame: stage.presence(elapsedMs: elapsed))
                    }
                }
            }
            .frame(maxWidth: .infinity)
            .offset(y: -Spacing.xxl * ending)
            .opacity(1 - ending)
            ZStack(alignment: .topLeading) {
                ForEach(Array(lines.enumerated()), id: \.offset) { index, typed in
                    let current = index == line
                    BalancedLines {
                        Text(Self.typed(typed.text, letters: current ? Int(frame.letters) : 0))
                            .font(AppFont.displaySmall)
                            .multilineTextAlignment(.leading)
                    }
                    .fixedSize(horizontal: false, vertical: true)
                    .offset(y: current ? -Spacing.xxl * risen : 0)
                    .opacity(current ? 1 - risen : 0)
                }
            }
        }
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
                            SettledGlimpse(element: line.element)
                            BalancedLines {
                                Text(line.text)
                                    .font(AppFont.displaySmall)
                                    .foregroundStyle(Palette.ink)
                                    .multilineTextAlignment(.leading)
                            }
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

/// A typed line's text wrapped at the narrowest width that keeps its line count, Android's balanced
/// strategy (`LineBreak.Heading`), which `Text` has no setting for: the lines come out near even, so a
/// phrase is not split to fill the first line and leave a word or two to the next. It takes the whole
/// width offered and sets the text at its leading edge, mirrored under right-to-left.
private struct BalancedLines: Layout {
    /// The balanced width found for the last width offered, kept until the text changes.
    struct Cache {
        var offered: CGFloat = -1
        var balanced: CGFloat = 0
    }

    /// How close the search comes to the narrowest width, in points.
    private static let precision: CGFloat = 0.5

    func makeCache(subviews: Subviews) -> Cache { Cache() }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Cache) -> CGSize {
        guard let text = subviews.first else { return .zero }
        guard let width = proposal.width, width.isFinite else { return text.sizeThatFits(proposal) }
        return CGSize(width: width, height: Self.height(of: text, at: width))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout Cache) {
        guard let text = subviews.first else { return }
        if cache.offered != bounds.width {
            cache = Cache(offered: bounds.width, balanced: Self.balancedWidth(of: text, within: bounds.width))
        }
        text.place(
            at: bounds.origin,
            anchor: .topLeading,
            proposal: ProposedViewSize(width: cache.balanced, height: bounds.height)
        )
    }

    /// The narrowest width that lays the text out no taller than `width` does, found by halving.
    private static func balancedWidth(of text: LayoutSubview, within width: CGFloat) -> CGFloat {
        let height = Self.height(of: text, at: width)
        var narrow: CGFloat = 0
        var wide = width
        while wide - narrow > precision {
            let middle = (narrow + wide) / 2
            if Self.height(of: text, at: middle) > height { narrow = middle } else { wide = middle }
        }
        return wide
    }

    private static func height(of text: LayoutSubview, at width: CGFloat) -> CGFloat {
        text.sizeThatFits(ProposedViewSize(width: width, height: nil)).height
    }
}

/// An element at rest above its line on the still page; decoration only, so VoiceOver passes over it.
private struct SettledGlimpse: View {
    let element: TypedLineElement

    var body: some View {
        Group {
            switch element {
            case .week: WeekGlimpse(frame: GlimpseStage.companion.SettledWeek)
            case .reminder: ReminderGlimpse(frame: GlimpseStage.companion.SettledCard)
            case .presence: PresenceGlimpse(frame: GlimpseStage.companion.SettledPresence, still: true)
            }
        }
        .accessibilityHidden(true)
    }
}
