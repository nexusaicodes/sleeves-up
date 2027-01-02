import Shared
import SwiftUI

/// The presence check passing, Android's `PresenceGlimpse`, in the order the gate plays it, inside a
/// panel of raised paper that fades in the moment the reminder card has gone: the brackets breathe in
/// the middle, looking; a face glides in from the start edge and they follow it, close onto it and
/// keep breathing round it for the gate's shortest look, scanning; then (`GlimpseStage.LOCK_AT_MS`) they turn brass,
/// then widen and fade as the face goes, and the brand mark settles in brass where it was, which is the gate's own
/// confirmation. All of it before the line types; the mark then breathes while it does, and stays
/// until the line rises out. Every timing is the gate's or the tour's; standing `still`, the panel
/// holds the settled mark.
struct PresenceGlimpse: View {
    let frame: GlimpseStage.PresenceFrame
    var still = false

    /// The panel's height, the reminder card's visual weight.
    static let panelHeight: CGFloat = 128
    /// How far in from the start edge the face glides as it arrives.
    static let faceGlide: CGFloat = 48

    @Environment(\.self) private var environment

    private var time: GlimpseTime {
        still
            ? .settled
            : GlimpseTime(lockAtMs: Double(GlimpseStage.companion.LOCK_AT_MS), elapsedMs: Double(frame.clockMs))
    }

    var body: some View {
        let time = self.time
        let rules = PresenceCheckRules.shared
        let lockMs = Double(rules.LOCK_MS)
        let brassMs = Double(rules.BRASS_MS)
        let crossfade = MotionCurve.crossfadeMs
        // The brass beat comes first; the face goes and the mark arrives only once it has shown.
        let releaseAt = time.lockAtMs + brassMs
        let entered = MotionCurve.fastOutSlowIn(time.progress(0, crossfade))
        // The brackets find the face halfway through its arrival and close onto it.
        let found = MotionCurve.fastOutSlowIn(time.progress(crossfade / 2, lockMs))
        let lock = time.progress(time.lockAtMs, brassMs)
        let release = MotionCurve.fastOutSlowIn(time.progress(releaseAt, lockMs))
        // The face enters from the start edge: `offset` is mirrored under right-to-left, so this is
        // the right there.
        let from = -Self.faceGlide
        let faceOffset = from * (1 - entered)

        let idleSide = Self.panelHeight - 2 * Spacing.m
        let faceSide = Size.heroIcon * (1 + 2 * Viewfinder.facePadding)
        let side = idleSide + (faceSide - idleSide) * found
        // The gate's breath, one cycle every two `breath`s, kept up round the face they have found,
        // scanning it, until they lock.
        let breathMs = Viewfinder.breath * 1000
        let phase = time.elapsedMs.truncatingRemainder(dividingBy: 2 * breathMs) / breathMs
        let breath = 1 + (Viewfinder.breathScale - 1) * (1 - cos(phase * .pi)) / 2 * (1 - lock)
        let looking = Palette.ink.opacity(Opacity.lookingBrackets)
        let colour = looking.lerp(to: Palette.dayColor, lock, in: environment)

        ZStack {
            if release < 1 {
                Brackets(inset: Viewfinder.strokeWidth / 2)
                    .stroke(colour, style: StrokeStyle(lineWidth: Viewfinder.strokeWidth, lineCap: .round))
                    .frame(width: side, height: side)
                    .scaleEffect(breath * (1 + (Viewfinder.releasedScale - 1) * release))
                    .opacity(1 - release)
                    .offset(x: faceOffset * found)
            }
            Image(systemName: "face.smiling")
                .resizable()
                .scaledToFit()
                .foregroundStyle(Palette.inkMuted)
                .frame(width: Size.heroIcon, height: Size.heroIcon)
                .offset(x: faceOffset)
                .opacity(entered * (1 - time.progress(releaseAt, lockMs)))
            if time.elapsedMs >= releaseAt {
                BrandMark(mode: still ? .still : .settle, color: Palette.dayColor)
                    .frame(width: Size.heroIcon, height: Size.heroIcon)
                    .scaleEffect(1 + (Viewfinder.breathScale - 1) * CGFloat(frame.idle.wave(offsetMs: 0)))
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: Self.panelHeight)
        .background(Palette.paper200, in: RoundedRectangle(cornerRadius: Corner.surface))
        .opacity(frame.shown ? MotionCurve.fastOutSlowIn(Double(frame.panelIn)) : 0)
    }
}
