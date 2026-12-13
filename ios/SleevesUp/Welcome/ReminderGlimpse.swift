import Shared
import SwiftUI

/// The habit reminder as the app writes it, Android's `ReminderGlimpse`, drawn in the app's own look
/// rather than the system's: the mark and app name, a title and body from the reminder's own copy for
/// an example habit, and its three actions. It arrives once, as the line starts typing: the card drops
/// in from `Spacing.xxl` above, growing from `arrivalScale` and fading up over `crossfade`, and its
/// rows fill in one after another at the mark's settle stagger, header first and actions last, so the
/// reminder reads as just delivered.
struct ReminderGlimpse: View {
    let time: GlimpseTime

    /// The brand mark in the card's header, at a notification's small-icon size.
    static let iconSize: CGFloat = 16
    /// The card arrives growing from this much of its size, as a banner does.
    static let arrivalScale: CGFloat = 0.94

    var body: some View {
        let arrived = MotionCurve.fastOutSlowIn(time.progress(0, MotionCurve.crossfadeMs))
        let scale = Self.arrivalScale + (1 - Self.arrivalScale) * arrived
        VStack(alignment: .leading, spacing: Spacing.xs) {
            HStack(spacing: Spacing.s) {
                Image("Mark")
                    .resizable()
                    .renderingMode(.template)
                    .scaledToFit()
                    .frame(width: Self.iconSize, height: Self.iconSize)
                    .foregroundStyle(Palette.supportVariant)
                Text(Self.appName)
                    .font(AppFont.bodySmall)
                    .foregroundStyle(Palette.inkMuted)
            }
            .opacity(fillsIn(0))
            Text(NudgeCatalog.title("not_started.t1", habitName: String(app: "Reading")) ?? "")
                .font(AppFont.bodyLargeEmphasis)
                .foregroundStyle(Palette.ink)
                .lineLimit(1)
                .opacity(fillsIn(1))
            Text(NudgeCatalog.body("not_started.b6") ?? "")
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.inkMuted)
                .lineLimit(1)
                .opacity(fillsIn(2))
            HStack(spacing: Spacing.l) {
                ForEach([String(app: "Check In"), String(app: "Snooze"), String(app: "Skip today")], id: \.self) {
                    Text($0).font(AppFont.labelLarge).foregroundStyle(Palette.supportVariant)
                }
            }
            .opacity(fillsIn(3))
        }
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Palette.paper200, in: RoundedRectangle(cornerRadius: Corner.surface))
        .scaleEffect(scale, anchor: .top)
        .offset(y: -Spacing.xxl * (1 - arrived))
        .opacity(arrived)
    }

    /// Row `index` fading up: each starts a stagger after the last, once the card is half in.
    private func fillsIn(_ index: Int) -> Double {
        let stagger = Double(BrandGridMotion.shared.STAGGER_MS)
        return time.progress(MotionCurve.crossfadeMs / 2 + Double(index) * stagger, MotionCurve.quickMs)
    }

    private static var appName: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Sleeves Up"
    }
}
