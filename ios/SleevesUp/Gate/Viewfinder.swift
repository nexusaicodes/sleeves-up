import Shared
import SwiftUI

/// The viewfinder drawn over the camera preview, as on Android's `PresenceViewfinder`: four corner
/// brackets. With no face in view they frame a face-sized area in the middle of the screen and
/// breathe, one uniform scale that says only that the gate is looking and fills nothing. A whole face
/// draws them onto it, following it. Once the pass shows they let go of the face: they turn brass,
/// then fade as they widen from where it was, the live preview dims towards the night paper, and the
/// brand mark settles where the idle frame sits, a little above centre. Nothing in the confirmation
/// is drawn over the face, so a face moving out of frame meanwhile leaves no empty box. A thin night-paper
/// halo under each stroke keeps the brackets visible over a white wall. Hidden from VoiceOver: the card under
/// it says the same thing in words. With Reduce Motion, every stage is drawn at rest and moves without
/// animating.
///
/// `face` is in the coordinates of the full-screen preview, which this view also fills.
struct Viewfinder: View {

    let stage: GateStage
    let face: CGRect?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    static let releasedScale: CGFloat = 1.12
    static let breathScale: CGFloat = 0.96
    /// One idle breath, each way.
    static let breath = 1.4
    /// How long the brackets take to follow a moving face.
    private static let follow = 0.2
    /// The brackets sit this fraction of the face's size outside it on every side.
    static let facePadding: CGFloat = 0.18
    /// The bracket stroke, `docs/design-system.md`'s `bracket`.
    static let strokeWidth: CGFloat = 4
    /// The halo under the stroke, with this much showing on each side of it.
    private static let haloWidth: CGFloat = 1.5
    /// The stroke and its halo together.
    private static let haloStrokeWidth = strokeWidth + 2 * haloWidth

    var body: some View {
        GeometryReader { proxy in
            let frame = target(face, in: proxy.size)
            let idle = target(nil, in: proxy.size)
            let looking = stage == .looking
            let color = looking ? Palette.nightInk.opacity(Opacity.lookingBrackets) : Palette.nightBrass
            let lock = Double(PresenceCheckRules.shared.LOCK_MS) / 1000
            let brass = Double(PresenceCheckRules.shared.BRASS_MS) / 1000
            // Only the idle frame breathes, and not under Reduce Motion, where the animator holds one
            // phase rather than cycling unseen.
            let breathing = looking && face == nil && !reduceMotion
            ZStack {
                Palette.nightPaper.opacity(looking ? 0 : Opacity.overlayDim)
                    .animation(reduceMotion ? nil : .fastOutSlowIn(lock), value: stage)
                // Each change animates on its own clock: the brass first, then the fade, with the
                // widening (and the breath settling at rest) spanning both.
                ZStack {
                    Brackets(inset: Self.haloStrokeWidth / 2).stroke(
                        Palette.nightPaper.opacity(Opacity.overlayHalo),
                        style: StrokeStyle(lineWidth: Self.haloStrokeWidth, lineCap: .round)
                    )
                    Brackets(inset: Self.haloStrokeWidth / 2)
                        .stroke(color, style: StrokeStyle(lineWidth: Self.strokeWidth, lineCap: .round))
                }
                .animation(reduceMotion ? nil : .fastOutSlowIn(brass), value: stage)
                // The phases stay fixed while the gate is open, so the cycle never has to restart;
                // `breathing` only holds the scale at rest. Reduce Motion, which does not change
                // mid-check, stops the cycle altogether.
                .phaseAnimator(reduceMotion ? [false] : [false, true]) { content, inhale in
                    content.scaleEffect(breathing && inhale ? Self.breathScale : 1)
                } animation: { _ in
                    .fastOutSlowIn(Self.breath)
                }
                .scaleEffect(looking ? 1 : Self.releasedScale)
                .animation(reduceMotion ? nil : .fastOutSlowIn(brass + lock), value: stage)
                .opacity(looking ? 1 : 0)
                .animation(reduceMotion ? nil : .fastOutSlowIn(lock).delay(brass), value: stage)
                .frame(width: frame.width, height: frame.height)
                .position(x: frame.midX, y: frame.midY)
                .animation(reduceMotion ? nil : .fastOutSlowIn(Self.follow), value: frame)
                if stage == .confirmed {
                    let side = min(Size.gateMark, min(idle.width, idle.height) * 0.45)
                    BrandMark(mode: .settle, color: Palette.nightBrass)
                        .frame(width: side, height: side)
                        .position(x: idle.midX, y: idle.midY)
                }
            }
        }
        .accessibilityHidden(true)
    }

    /// The face, padded, or with none a face-shaped area: most of the width, a little above centre.
    private func target(_ face: CGRect?, in size: CGSize) -> CGRect {
        if let face {
            return face.insetBy(dx: -face.width * Self.facePadding, dy: -face.height * Self.facePadding)
        }
        let width = size.width * 0.72
        let height = min(width * 1.3, size.height * 0.6)
        return CGRect(x: (size.width - width) / 2, y: size.height * 0.42 - height / 2, width: width, height: height)
    }
}

/// The four corners of the frame, inset by `inset` so the stroke never clips (half the halo over the
/// preview, half the stroke where there is none): each an arc with a straight run along both edges,
/// sized from the shorter side so a tall frame keeps square corners.
struct Brackets: Shape {
    let inset: CGFloat

    func path(in rect: CGRect) -> Path {
        let box = rect.insetBy(dx: inset, dy: inset)
        let short = min(box.width, box.height)
        let radius = short * 0.12
        let run = short * 0.24
        let l = box.minX, t = box.minY, r = box.maxX, b = box.maxY
        var path = Path()
        // Each corner: from the end of one run, round the corner, to the end of the other.
        path.move(to: CGPoint(x: l, y: t + run))
        path.addArc(tangent1End: CGPoint(x: l, y: t), tangent2End: CGPoint(x: l + run, y: t), radius: radius)
        path.addLine(to: CGPoint(x: l + run, y: t))
        path.move(to: CGPoint(x: r - run, y: t))
        path.addArc(tangent1End: CGPoint(x: r, y: t), tangent2End: CGPoint(x: r, y: t + run), radius: radius)
        path.addLine(to: CGPoint(x: r, y: t + run))
        path.move(to: CGPoint(x: r, y: b - run))
        path.addArc(tangent1End: CGPoint(x: r, y: b), tangent2End: CGPoint(x: r - run, y: b), radius: radius)
        path.addLine(to: CGPoint(x: r - run, y: b))
        path.move(to: CGPoint(x: l + run, y: b))
        path.addArc(tangent1End: CGPoint(x: l, y: b), tangent2End: CGPoint(x: l, y: b - run), radius: radius)
        path.addLine(to: CGPoint(x: l, y: b - run))
        return path
    }
}
