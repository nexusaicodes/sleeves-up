import SwiftUI

/// One session as Check-In's today list and History's selected day both draw it, Android's
/// `SessionIntervalRow`: a plain ledger row at caption size, the clock range, then the duration in a
/// column of its own, or a pulse for the open session. Its figures are tabular, so the times stack
/// into columns. Nothing in it ticks and nothing grades the session.
struct SessionIntervalRow: View {

    let session: StoredSession

    /// The duration column: wide enough for "12h 59m" in either language at the default size, and
    /// growing with Dynamic Type to twice that. The duration always keeps its full width; only the
    /// range gives way.
    @ScaledMetric(relativeTo: .caption) private var durationColumn: CGFloat = 60

    var body: some View {
        HStack(spacing: Spacing.s) {
            Text(SessionText.range(session))
                .font(AppFont.bodySmall)
                .lineLimit(1)
                .truncationMode(.tail)
                .frame(maxWidth: .infinity, alignment: .leading)
            Group {
                if let duration = session.duration {
                    Text(SessionText.short(duration)).font(AppFont.bodySmallEmphasis).lineLimit(1).fixedSize()
                } else {
                    // The range already ends in "ongoing"; a second live number would compete with
                    // the gauge, so the open row's column carries a pulse and no text.
                    OngoingPulse()
                }
            }
            .frame(minWidth: min(durationColumn, 120), alignment: .trailing)
            .layoutPriority(1)
        }
        .monospacedDigit()
        .foregroundStyle(Palette.ink)
        .padding(.vertical, Spacing.xs)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("sessionRow")
    }
}

/// Three dots fading in turn, Android's `OngoingPulse`: the open session's sign in a table row.
/// Solid under Reduce Motion, still distinct from a duration.
private struct OngoingPulse: View {

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let dots = 3
    private static let cycle = 0.6
    private static let stagger = 0.2

    var body: some View {
        TimelineView(.animation(paused: reduceMotion)) { context in
            HStack(spacing: Spacing.xs) {
                ForEach(0..<Self.dots, id: \.self) { dot in
                    Circle()
                        .fill(Palette.ink)
                        .frame(width: Size.dotSmall, height: Size.dotSmall)
                        .opacity(reduceMotion ? 1 : alpha(dot, context.date.timeIntervalSinceReferenceDate))
                }
            }
        }
        .accessibilityHidden(true)
    }

    /// Each dot runs from `Opacity.pulseFloor` to 1 and back, one cycle out and one back, eased, a
    /// stagger after the one before.
    private func alpha(_ dot: Int, _ seconds: Double) -> Double {
        let t = (seconds - Double(dot) * Self.stagger).truncatingRemainder(dividingBy: 2 * Self.cycle)
        let phase = (t < 0 ? t + 2 * Self.cycle : t) / Self.cycle
        let progress = MotionCurve.fastOutSlowIn(phase <= 1 ? phase : 2 - phase)
        return Opacity.pulseFloor + (1 - Opacity.pulseFloor) * progress
    }
}
