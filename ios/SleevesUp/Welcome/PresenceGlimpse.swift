import Shared
import SwiftUI

/// The presence check passing, Android's `PresenceGlimpse`, in the order the gate plays it, inside a
/// panel of raised paper: the brackets breathe in the middle, looking; a face glides in from the start
/// edge and they follow it and close onto it; on the line's last letter they turn brass, then widen
/// and fade as the face goes, and the brand mark settles in brass where it was, which is the gate's
/// own confirmation. The mark stays until the line rises out. Every timing is the gate's or the
/// tour's; standing still, the panel holds the settled mark.
struct PresenceGlimpse: View {
    let time: GlimpseTime

    /// The panel's height, the reminder card's visual weight.
    static let panelHeight: CGFloat = 128
    /// How far in from the start edge the face glides as it arrives.
    static let faceGlide: CGFloat = 48

    @Environment(\.self) private var environment
    @Environment(\.layoutDirection) private var layoutDirection

    var body: some View {
        let rules = PresenceCheckRules.shared
        let lockMs = Double(rules.LOCK_MS)
        let brassMs = Double(rules.BRASS_MS)
        let crossfade = MotionCurve.crossfadeMs
        // The brass beat comes first; the face goes and the mark arrives only once it has shown.
        let releaseAt = time.typingMs + brassMs
        let entered = MotionCurve.fastOutSlowIn(time.progress(0, crossfade))
        // The brackets find the face halfway through its arrival and close onto it.
        let found = MotionCurve.fastOutSlowIn(time.progress(crossfade / 2, lockMs))
        let lock = time.progress(time.typingMs, brassMs)
        let release = MotionCurve.fastOutSlowIn(time.progress(releaseAt, lockMs))
        // The face enters from the start edge, which is the right under right-to-left.
        let from = (layoutDirection == .rightToLeft ? 1 : -1) * Self.faceGlide
        let faceOffset = from * (1 - entered)

        let idleSide = Self.panelHeight - 2 * Spacing.m
        let faceSide = Size.heroIcon * (1 + 2 * Viewfinder.facePadding)
        let side = idleSide + (faceSide - idleSide) * found
        // The gate's breath, one cycle every two `breath`s, easing out as the face is found.
        let breathMs = Viewfinder.breath * 1000
        let phase = time.elapsedMs.truncatingRemainder(dividingBy: 2 * breathMs) / breathMs
        let breath = 1 + (Viewfinder.breathScale - 1) * (1 - cos(phase * .pi)) / 2 * (1 - found)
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
                BrandMark(mode: time.isSettled ? .still : .settle, color: Palette.dayColor)
                    .frame(width: Size.heroIcon, height: Size.heroIcon)
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: Self.panelHeight)
        .background(Palette.paper200, in: RoundedRectangle(cornerRadius: Corner.surface))
    }
}
