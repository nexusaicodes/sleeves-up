import Shared
import SwiftUI

/// The brass outline of a paid row or card, drawn in its background as Android's `paidEdge`: a faint
/// hairline with a glint running round it (the shared `PaidEdgeMotion`). Under Reduce Motion the hairline
/// stands alone.
struct PaidEdge: View {
    var cornerRadius = PaidEdge.corner

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let motion = PaidEdgeMotion.shared

    var body: some View {
        TimelineView(.animation(paused: reduceMotion)) { context in
            Canvas { canvas, size in
                let edge = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                    .inset(by: Size.hairline / 2)
                    .path(in: CGRect(origin: .zero, size: size))
                canvas.stroke(edge, with: .color(Palette.dayColor.opacity(Opacity.paidEdge)), lineWidth: Size.hairline)
                guard !reduceMotion else { return }
                let seconds = context.date.timeIntervalSinceReferenceDate
                let lapLength = Double(Self.motion.LAP_MS) / 1000
                let lap = Float(seconds.truncatingRemainder(dividingBy: lapLength) / lapLength)
                for step in 0..<Self.motion.STEPS {
                    let start = CGFloat(Self.motion.start(step: step, lap: lap))
                    let end = start + CGFloat(Self.motion.SPAN) / CGFloat(Self.motion.STEPS)
                    var piece = edge.trimmedPath(from: start, to: min(end, 1))
                    if end > 1 { piece.addPath(edge.trimmedPath(from: 0, to: end - 1)) }
                    let strength = Double(Self.motion.strength(step: step))
                    canvas.stroke(piece, with: .color(Palette.dayColor.opacity(strength)), lineWidth: Size.hairline)
                }
            }
        }
        .accessibilityHidden(true)
    }

    /// The corner the system gives a grouped list's row, which it clips to. No SwiftUI shape takes it on:
    /// in a row's background `ConcentricRectangle` and `ContainerRelativeShape` draw square corners.
    static var corner: CGFloat {
        if #available(iOS 26, *) { 26 } else { 10 }
    }
}
