import Shared
import SwiftUI

/// The habit reminder as the app writes it, Android's `ReminderGlimpse`, drawn in the app's own look
/// rather than the system's: the mark and app name, a title and body from the reminder's own copy for
/// an example habit, and its three actions. It grows out of the week's brass dot, the dot widening
/// into the card over `crossfade` while its brass gives way to the card's paper and its corners to the
/// card's, and its rows fill in one after another at the mark's settle stagger, header first and
/// actions last, so the reminder reads as just delivered. It floats a little while its line types.
/// Once the line has held, Check In is pressed and held (a solid capsule of the label's brass behind
/// it, the label turning paper and pressed in), and the card slides up and out with the line.
struct ReminderGlimpse: View {
    let frame: GlimpseStage.CardFrame

    @Environment(\.self) private var environment

    /// The brand mark in the card's header, at a notification's small-icon size.
    static let iconSize: CGFloat = 16
    /// Check In's label pressed in, as far as a press shrinks it.
    static let pressedScale: CGFloat = 0.96

    var body: some View {
        let grown = MotionCurve.fastOutSlowIn(Double(frame.morph))
        let out = MotionCurve.fastOutSlowIn(Double(frame.out))
        let press = MotionCurve.fastOutSlowIn(Double(frame.press))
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
            .opacity(row(0))
            Text(NudgeCatalog.title("not_started.t1", habitName: String(app: "Reading")) ?? "")
                .font(AppFont.bodyLargeEmphasis)
                .foregroundStyle(Palette.ink)
                .lineLimit(1)
                .opacity(row(1))
            Text(NudgeCatalog.body("not_started.b6") ?? "")
                .font(AppFont.bodyMedium)
                .foregroundStyle(Palette.inkMuted)
                .lineLimit(1)
                .opacity(row(2))
            HStack(spacing: Spacing.l) {
                Text(String(app: "Check In"))
                    .font(AppFont.labelLarge)
                    .foregroundStyle(Palette.supportVariant)
                    .overlay {
                        // The label in paper over the pressed pill, fading in with it.
                        Text(String(app: "Check In"))
                            .font(AppFont.labelLarge)
                            .foregroundStyle(Palette.paper200)
                            .opacity(press)
                    }
                    .background(
                        Capsule()
                            .fill(Palette.supportVariant.opacity(press))
                            .padding(.horizontal, -Spacing.s)
                            .padding(.vertical, -Spacing.xxs)
                    )
                    .scaleEffect(1 - (1 - Self.pressedScale) * press)
                ForEach([String(app: "Snooze"), String(app: "Skip today")], id: \.self) {
                    Text($0).font(AppFont.labelLarge).foregroundStyle(Palette.supportVariant)
                }
            }
            .opacity(row(3))
        }
        .padding(Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            GeometryReader { proxy in
                let dot = Size.glimpseDot
                RoundedRectangle(cornerRadius: dot / 2 + (Corner.surface - dot / 2) * grown)
                    .fill(Palette.dayColor.lerp(to: Palette.paper200, grown, in: environment))
                    .frame(
                        width: dot + (proxy.size.width - dot) * grown,
                        height: dot + (proxy.size.height - dot) * grown
                    )
                    // From the week's dot, which rests at the row's middle on the stage's floor.
                    .position(
                        x: proxy.size.width / 2,
                        y: proxy.size.height - WeekGlimpse.rowHeight / 2
                            + (WeekGlimpse.rowHeight - proxy.size.height) / 2 * CGFloat(grown)
                    )
            }
        }
        .offset(y: -Spacing.xxs * CGFloat(frame.idle.wave(offsetMs: 0)) - Spacing.xxl * out)
        .opacity(frame.shown ? 1 - out : 0)
    }

    /// Row `index` fading up once the card is half grown.
    private func row(_ index: Int) -> Double {
        Double(frame.rows[index].floatValue)
    }

    private static var appName: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? "Sleeves Up"
    }
}
