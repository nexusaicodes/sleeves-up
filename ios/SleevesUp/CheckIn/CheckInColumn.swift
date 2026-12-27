import Shared
import SwiftUI

/// Everything above Check-In's action, fitted to `viewport`, Android's `CheckInLayout`: the date, the
/// gauge, today's pill and its open list, at the sizes they really have, by the shared `CheckInFit`. The
/// free height splits around the gauge, whose mark gives way where the rest leaves it too little; the open
/// list gets what remains, growing upward, so opening it moves nothing under the user's thumb. Where
/// even that is too little the list is whole and the column stands taller than `viewport`, for the
/// scroll view around it. Each child says what it is with `checkInPart(_:)`.
struct CheckInColumn: Layout {

    enum Part {
        case date
        /// The gauge's two parts, the mark sized here and the readout 12 below it.
        case mark, readout
        /// What stands in the gauge's place before the habit's first session.
        case welcome
        case pill, ledger
        fileprivate var isGauge: Bool { self == .mark || self == .readout || self == .welcome }
    }

    let viewport: CGFloat
    /// The mark's side where the height holds it.
    let markSide: CGFloat
    /// The screen's pixels to a point: the shared arithmetic is in whole pixels.
    let displayScale: CGFloat

    /// The mark's least side before it steps down to `compactMark`.
    static let markMin: CGFloat = 150
    static let compactMark: CGFloat = 110
    /// The opened list's most, the gap above it included: four 40-point tiles whole and about half of a
    /// fifth, so the cut reads as more to scroll; and its least, below which the screen scrolls instead.
    static let ledgerMax: CGFloat = 200
    static let ledgerMin: CGFloat = 96

    private static let markToReadout = Spacing.m
    private static let leastAbove = Spacing.s
    private static let leastBelow = Spacing.m

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        return CGSize(width: width, height: arrange(subviews, width: width).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (subview, frame) in zip(subviews, arrange(subviews, width: bounds.width).frames) {
            subview.place(
                at: CGPoint(x: bounds.midX, y: bounds.minY + frame.minY), anchor: .top,
                proposal: ProposedViewSize(width: frame.width, height: frame.height)
            )
        }
    }

    /// Each child's top and the size it is offered, and the column's height.
    private func arrange(_ subviews: Subviews, width: CGFloat) -> (frames: [CGRect], height: CGFloat) {
        func height(_ part: Part) -> CGFloat {
            subviews.first { $0[PartKey.self] == part }?
                .sizeThatFits(ProposedViewSize(width: width, height: nil)).height ?? 0
        }
        let others = height(.date) + height(.pill)
        let least = Self.leastAbove + Self.leastBelow

        var heights: [Part: CGFloat] = [.date: height(.date), .pill: height(.pill), .welcome: height(.welcome)]
        if subviews.contains(where: { $0[PartKey.self] == .mark }) {
            let readout = height(.readout)
            heights[.readout] = readout
            heights[.mark] = points(CheckInFit.shared.markSide(
                wanted: pixels(markSide), room: pixels(viewport - others - least - Self.markToReadout - readout),
                least: pixels(Self.markMin), compact: pixels(Self.compactMark)
            )) + Self.markToReadout
        }
        let fixed = heights.values.reduce(0, +)
        let whole = height(.ledger)
        if whole > 0 {
            heights[.ledger] = min(whole, points(CheckInFit.shared.sessionsLimit(
                room: pixels(viewport - fixed - least), whole: Int32((whole * displayScale).rounded(.up)),
                most: pixels(Self.ledgerMax), least: pixels(Self.ledgerMin)
            )))
        }
        let gaps = CheckInFit.shared.gaugeGaps(
            free: pixels(viewport - fixed - (heights[.ledger] ?? 0)),
            leastAbove: pixels(Self.leastAbove), leastBelow: pixels(Self.leastBelow)
        )

        var y: CGFloat = 0
        var frames: [CGRect] = []
        for (index, subview) in subviews.enumerated() {
            let part = subview[PartKey.self]
            let taken = heights[part] ?? 0
            let isMark = part == .mark
            let side = taken - Self.markToReadout
            frames.append(CGRect(x: 0, y: y, width: isMark ? side : width, height: isMark ? side : taken))
            y += taken
            if part == .date { y += points(gaps.above) }
            let next = index + 1 < subviews.count ? subviews[index + 1][PartKey.self] : nil
            if part.isGauge, next?.isGauge != true { y += points(gaps.below) }
        }
        return (frames, y)
    }

    private func pixels(_ points: CGFloat) -> Int32 { Int32((points * displayScale).rounded(.down)) }
    private func points(_ pixels: Int32) -> CGFloat { CGFloat(pixels) / displayScale }

    fileprivate struct PartKey: LayoutValueKey {
        static let defaultValue = Part.date
    }
}

extension View {
    /// Says what this child of a `CheckInColumn` is.
    func checkInPart(_ part: CheckInColumn.Part) -> some View {
        layoutValue(key: CheckInColumn.PartKey.self, value: part)
    }
}
