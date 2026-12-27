import SwiftUI

/// The bar at the top of the playing tour, Android's `TourProgressBar`: one segment a page, `Spacing.xs`
/// apart, each filling over exactly that page's length, square-ended at the `emphasis` stroke. Ink over
/// `outline` at `divider` on paper; above the clip, the night scheme's ink over its outline, crossing
/// between them as far as `overVideo` says (0 on paper, 1 over the clip). `progress` gives each
/// segment's fill, 0 to 1, and `visibility` fades the whole bar. Under right-to-left the segments run,
/// and each fills, from the right, as the page reads.
struct TourProgressBar: View, Animatable {

    let progress: [Double]
    var visibility: Double
    var overVideo: Double

    /// The bar's thickness: the `emphasis` stroke.
    static let height = Size.emphasis

    nonisolated var animatableData: AnimatablePair<Double, Double> {
        get { AnimatablePair(visibility, overVideo) }
        set { visibility = newValue.first; overVideo = newValue.second }
    }

    @Environment(\.layoutDirection) private var layoutDirection

    var body: some View {
        Canvas { context, size in
            let shown = min(max(visibility, 0), 1)
            let segments = progress.count
            guard shown > 0, segments > 0 else { return }
            let environment = context.environment
            let track = Palette.outline.lerp(to: Palette.nightOutline, overVideo, in: environment)
            let fill = Palette.ink.lerp(to: Palette.nightInk, overVideo, in: environment)
            let gap = Spacing.xs
            let width = (size.width - gap * CGFloat(segments - 1)) / CGFloat(segments)
            let rtl = layoutDirection == .rightToLeft
            for segment in 0..<segments {
                let start = CGFloat(segment) * (width + gap)
                let left = rtl ? size.width - start - width : start
                context.fill(
                    Path(CGRect(x: left, y: 0, width: width, height: size.height)),
                    with: .color(track.opacity(Opacity.divider * shown))
                )
                let filled = width * CGFloat(min(max(progress[segment], 0), 1))
                context.fill(
                    Path(CGRect(x: rtl ? left + width - filled : left, y: 0, width: filled, height: size.height)),
                    with: .color(fill.opacity(shown))
                )
            }
        }
        .frame(height: Self.height)
        .frame(maxWidth: .infinity)
        .accessibilityHidden(true)
    }
}
