import CoreGraphics

/// `docs/design-system.md`'s spacing: a 4-point scale and three role values off it, each with one
/// job, for the app and its widgets. Every gap, padding and inset reads one of these by name; a value
/// not here is a question for the design system, not a literal at a call site
/// (`SpacingLiteralsTests`). Sizes, strokes and corners are not spacing.
enum Spacing {
    /// The calendar's cell inset and today-marker gap; the gap between grouped tiles.
    static let xxs: CGFloat = 2
    /// Tight gaps: a label under a figure, between dots.
    static let xs: CGFloat = 4
    /// A screen's bottom inset; a caption's gap; an icon or dot beside its label.
    static let s: CGFloat = 8
    /// A card's content gap; an icon beside a title; a toast's vertical padding.
    static let m: CGFloat = 12
    /// A card's padding; the gap between a screen's sections; a screen's top inset.
    static let l: CGFloat = 16
    /// Full-screen messages and empty states; a donut beside its legend.
    static let xl: CGFloat = 24
    /// A full-screen message's own padding; the celebration's padding.
    static let xxl: CGFloat = 32

    /// The screen gutter only: the sides of every screen, a toast's sides, and the gate's card and
    /// dismiss control from the screen's sides.
    static let gutter: CGFloat = 20
    /// The check-out celebration's dismiss hint, above the bottom safe area.
    static let dismissHintBottom: CGFloat = 48
}

/// `docs/design-system.md`'s sizes that more than one screen reads.
enum Size {
    /// Every tappable thing's minimum.
    static let minTouchTarget: CGFloat = 48
    /// Every inline icon, an icon button's glyph included.
    static let icon: CGFloat = 24
    /// A row icon button's circle, Spark's small icon button on Android.
    static let iconCircle: CGFloat = 32
    /// A hero icon: the welcome tour's, an empty state's.
    static let heroIcon: CGFloat = 56
    /// A box of the sign-in code, at least this tall: it grows with the text.
    static let codeBoxHeight: CGFloat = 56
    /// The widest a box of the sign-in code gets; on a phone the six share the width.
    static let codeBoxMaxWidth: CGFloat = 48
    /// The mark of a celebration: the brand mark after a check-out, the crown after paying for sync.
    static let celebrationMark: CGFloat = 72
    /// The welcome tour's glimpse dot: the week's cells met in the middle, half a cell across.
    static let glimpseDot: CGFloat = 20
    /// A dot: the pager's and the chart legend's.
    static let dot: CGFloat = 8
    /// The ongoing row's pulse and the calendar's today marker.
    static let dotSmall: CGFloat = 5
    /// The presence check's settled mark.
    static let gateMark: CGFloat = 88
    /// The hairline stroke: a rule, a baseline, a field at rest, an outlined button or card.
    static let hairline: CGFloat = 1
    /// The emphasis stroke: a focused field, the calendar's selected day, the line chart's line and the
    /// welcome tour's progress bar.
    static let emphasis: CGFloat = 2
    /// The full-screen anchor: where a full-screen page's icon top sits, as a fraction of the page's
    /// height (Android's `FullScreenMessage(anchorTop = true)`), so the tour's pages and the naming
    /// step keep their icon and title still whatever the text below them holds.
    static let fullScreenAnchor: CGFloat = 0.22
    /// The least a one-line figure shrinks to, as a fraction of its size, where a large text size
    /// outgrows its place: the gauge's clock, a calendar day's number.
    static let shrinkFloor: CGFloat = 0.6
}
