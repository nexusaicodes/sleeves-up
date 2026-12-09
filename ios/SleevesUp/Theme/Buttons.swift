import SwiftUI

/// The app's buttons, Spark's rebranded set: `primary` is ink (one per screen), `secondary` brass,
/// `tertiary` outlined and `ghost` text alone, every label in Label (`labelLarge`). Each keeps a
/// 48-point target whatever it looks like: `height` is 56 for the action pinned below a full-screen
/// page (`primary`) and 48 in content. None is ever red: an action is coloured by what it does,
/// never by an outcome.
struct AppButtonStyle: ButtonStyle {

    enum Kind { case primary, secondary, tertiary, ghost }

    var kind: Kind = .primary
    var height: CGFloat = Self.fullScreenHeight
    var font: Font = AppFont.labelLarge

    /// The design system's full-screen button: the tour's, the naming step's.
    static let fullScreenHeight: CGFloat = 56

    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(font)
            .lineLimit(2)
            .multilineTextAlignment(.center)
            .padding(.horizontal, Spacing.xl)
            .frame(minHeight: kind == .ghost ? Size.minTouchTarget : height)
            .foregroundStyle(labelColor)
            .background(fill, in: Capsule())
            .overlay {
                if kind == .tertiary { Capsule().strokeBorder(Palette.outline, lineWidth: 1) }
            }
            .contentShape(Capsule())
            .opacity(isEnabled ? (configuration.isPressed ? Opacity.pressed : 1) : Opacity.disabled)
    }

    private var fill: Color {
        switch kind {
        case .primary: Palette.ink
        case .secondary: Palette.brassFill
        case .tertiary, .ghost: .clear
        }
    }

    private var labelColor: Color {
        switch kind {
        case .primary, .secondary: Palette.paper
        case .tertiary, .ghost: Palette.ink
        }
    }
}

extension ButtonStyle where Self == AppButtonStyle {
    static var primary: AppButtonStyle { AppButtonStyle(kind: .primary) }
    static var secondary: AppButtonStyle { AppButtonStyle(kind: .secondary) }
    static var tertiary: AppButtonStyle { AppButtonStyle(kind: .tertiary, height: Size.minTouchTarget) }
    static var ghost: AppButtonStyle { AppButtonStyle(kind: .ghost) }
}

/// A transient notice drawn over a screen, Android's `AppSnackbar`: the page's inverse (ink filled,
/// paper text, which swap in dark), `Corner.surface`, no border, icon or shadow, the screen's width
/// inside the gutter and 8 above whatever sits below it. The message is start-aligned, 16 in from the
/// sides and 12 from top and bottom, in a row at least 48 tall.
struct Toast: View {
    let text: String

    var body: some View {
        Text(text)
            .font(AppFont.bodyMedium)
            .foregroundStyle(Palette.paper)
            .padding(.horizontal, Spacing.l)
            .padding(.vertical, Spacing.m)
            .frame(maxWidth: .infinity, minHeight: Size.minTouchTarget, alignment: .leading)
            .background(Palette.ink, in: RoundedRectangle(cornerRadius: Corner.surface))
            .padding(.horizontal, Spacing.gutter)
            .padding(.bottom, Spacing.s)
            .readableWidth()
    }
}
